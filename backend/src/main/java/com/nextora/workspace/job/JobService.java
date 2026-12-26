package com.nextora.workspace.job;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.JsonOptional;
import com.nextora.workspace.common.api.ResourceNotFoundException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.nextora.workspace.job.JobDtos.*;

@Service
public class JobService {

    private final CurrentUser currentUser;
    private final OwnerWorkGate ownerWorkGate;
    private final JobRepository repository;

    public JobService(CurrentUser currentUser, OwnerWorkGate ownerWorkGate, JobRepository repository) {
        this.currentUser = currentUser;
        this.ownerWorkGate = ownerWorkGate;
        this.repository = repository;
    }

    public List<JobSummary> list() {
        return ownerWorkGate.inOwnerTransaction(() -> repository.listSummaries(currentUser.userId()));
    }

    public List<JobAssessmentSnapshot> listAssessmentSnapshots() {
        return ownerWorkGate.inOwnerTransaction(() -> repository.listAssessmentSnapshots(currentUser.userId()));
    }

    /** Full owner Jobs captured together for a portable export. */
    public List<Job> exportAll() {
        UUID owner = currentUser.userId();
        return ownerWorkGate.inOwnerTransaction(() -> repository.listSummaries(owner).stream()
                .map(summary -> repository.findFull(owner, summary.id())
                        .orElseThrow(ResourceNotFoundException::new))
                .toList());
    }

    public Optional<JobSummary> summary(UUID jobId) {
        if (jobId == null) {
            return Optional.empty();
        }
        return ownerWorkGate.inOwnerTransaction(() -> repository.findSummary(currentUser.userId(), jobId));
    }

    public Job find(UUID jobId) {
        return ownerWorkGate.inOwnerTransaction(() -> repository
                .findFull(currentUser.userId(), jobId)
                .orElseThrow(ResourceNotFoundException::new));
    }

    public RequirementsSnapshot requirementsSnapshot(UUID jobId) {
        if (!repository.existsForOwner(currentUser.userId(), jobId)) {
            throw new ResourceNotFoundException();
        }
        Job job = find(jobId);
        return new RequirementsSnapshot(job.requirementsRevision(), job.requirements());
    }

    public CreateJobResult create(CreateJobRequest request) {
        JobFieldValidator.validateCreate(request);
        UUID userId = currentUser.userId();
        UUID jobId = UUID.randomUUID();
        String duplicateKey = request.rawText() != null ? JobTextPolicy.duplicateKey(request.rawText()) : null;
        JobTextPolicy.SanitizeResult sanitized =
                request.rawText() != null
                        ? JobTextPolicy.sanitize(request.rawText())
                        : new JobTextPolicy.SanitizeResult(null, List.of());
        JobFields fields = request.fields();
        Map<String, String> origins = originsFromFields(fields);
        recordListOrigins(origins, "requirements", request.requirements());
        recordListOrigins(origins, "languageRequirements", request.languageRequirements());
        recordListOrigins(origins, "workRightsRestrictions", request.workRightsRestrictions());
        recordListOrigins(origins, "graduationConditions", request.graduationConditions());
        recordListOrigins(origins, "experienceCaps", request.experienceCaps());

        return ownerWorkGate.inOwnerTransaction(() -> {
            List<JobSummary> dupes = repository.findDuplicatesByKey(userId, duplicateKey, jobId);
            repository.insertJob(
                    userId,
                    jobId,
                    request.rawText(),
                    request.sourceUrl(),
                    sanitized.sanitizedText(),
                    duplicateKey,
                    sanitized.notices(),
                    fields,
                    origins);
            repository.insertLanguageBatch(userId, jobId, request.languageRequirements());
            repository.insertWorkRightsBatch(userId, jobId, request.workRightsRestrictions());
            repository.insertGraduationBatch(userId, jobId, request.graduationConditions());
            repository.insertExperienceCapBatch(userId, jobId, request.experienceCaps());
            repository.insertRequirementsBatch(userId, jobId, request.requirements());
            Job job = repository.findFull(userId, jobId).orElseThrow();
            return new CreateJobResult(job, dupes);
        });
    }

    public Job patch(UUID jobId, PatchJobRequest request) {
        UUID userId = currentUser.userId();

        return ownerWorkGate.inOwnerTransaction(() -> {
            // Read and merge under the owner gate so a concurrent removal cannot interleave.
            Job current = repository.findFull(userId, jobId).orElseThrow(ResourceNotFoundException::new);
            JobFields currentFields = toFields(current);
            JobFieldValidator.validatePatch(request, currentFields);
            JobFields merged =
                    request.fields().isDefined()
                            ? mergePatchScalars(currentFields, request.fields().value())
                            : currentFields;
            Map<String, String> origins = new LinkedHashMap<>(current.fieldOrigins());
            Map<String, String> previousOrigins = current.fieldOrigins();
            if (request.fields().isDefined() && request.fields().value() != null) {
                applyFieldOriginsPatch(request.fields().value(), origins, previousOrigins);
            }
            List<JobReviewView> reviews = new ArrayList<>(current.reviews());
            List<String> legacy = new ArrayList<>(current.legacyAmbiguousFields());
            if (request.fields().isDefined() && request.fields().value() != null) {
                PatchJobFields p = request.fields().value();
                removeReview(reviews, legacy, "title", p.title());
                removeReview(reviews, legacy, "hiringCompany", p.hiringCompany());
                removeReview(reviews, legacy, "posterName", p.posterName());
                removeReview(reviews, legacy, "posterType", p.posterType());
                removeReview(reviews, legacy, "district", p.district());
                removeReview(reviews, legacy, "workMode", p.workMode());
                removeReview(reviews, legacy, "salaryMinHkdMonthly", p.salaryMinHkdMonthly());
                removeReview(reviews, legacy, "salaryMaxHkdMonthly", p.salaryMaxHkdMonthly());
                removeReview(reviews, legacy, "deadline", p.deadline());
                removeReview(reviews, legacy, "employmentType", p.employmentType());
                removeReview(reviews, legacy, "experienceLevel", p.experienceLevel());
            }
            long revision = current.requirementsRevision();
            if (request.requirements().isDefined()) {
                origins.put("requirements", editedOrigin(previousOrigins.get("requirements")));
                removeResolvedListReviews(reviews, legacy, "requirements");
                revision = applyRequirementsPatch(userId, jobId, request.requirements(), revision);
            }
            if (request.languageRequirements().isDefined()) {
                origins.put("languageRequirements", editedOrigin(previousOrigins.get("languageRequirements")));
                removeResolvedListReviews(reviews, legacy, "languageRequirements");
                repository.deleteLanguageRequirements(userId, jobId);
                if (request.languageRequirements().value() != null) {
                    repository.insertLanguageBatch(userId, jobId, request.languageRequirements().value());
                }
            }
            if (request.workRightsRestrictions().isDefined()) {
                origins.put("workRightsRestrictions", editedOrigin(previousOrigins.get("workRightsRestrictions")));
                removeResolvedListReviews(reviews, legacy, "workRightsRestrictions");
                repository.deleteWorkRightsRestrictions(userId, jobId);
                if (request.workRightsRestrictions().value() != null) {
                    repository.insertWorkRightsBatch(userId, jobId, request.workRightsRestrictions().value());
                }
            }
            if (request.graduationConditions().isDefined()) {
                origins.put("graduationConditions", editedOrigin(previousOrigins.get("graduationConditions")));
                removeResolvedListReviews(reviews, legacy, "graduationConditions");
                repository.deleteGraduationConditions(userId, jobId);
                if (request.graduationConditions().value() != null) {
                    repository.insertGraduationBatch(userId, jobId, request.graduationConditions().value());
                }
            }
            if (request.experienceCaps().isDefined()) {
                origins.put("experienceCaps", editedOrigin(previousOrigins.get("experienceCaps")));
                removeResolvedListReviews(reviews, legacy, "experienceCaps");
                repository.deleteExperienceCaps(userId, jobId);
                if (request.experienceCaps().value() != null) {
                    repository.insertExperienceCapBatch(userId, jobId, request.experienceCaps().value());
                }
            }
            if (request.dismissReviewIds().isDefined() && request.dismissReviewIds().value() != null) {
                Set<UUID> dismiss = Set.copyOf(request.dismissReviewIds().value());
                reviews.removeIf(review -> "needs_review".equals(review.reviewState())
                        && review.itemId() != null
                        && dismiss.contains(review.itemId()));
            }
            int updated = repository.updateScalarsAndOrigins(
                    userId,
                    jobId,
                    merged.title(),
                    merged.hiringCompany(),
                    merged.posterName(),
                    merged.posterType(),
                    merged.district(),
                    merged.workMode(),
                    merged.salaryMinHkdMonthly(),
                    merged.salaryMaxHkdMonthly(),
                    merged.deadline(),
                    merged.employmentType(),
                    merged.experienceLevel(),
                    origins,
                    reviews,
                    legacy,
                    revision);
            if (updated == 0) {
                throw new ResourceNotFoundException();
            }
            return repository.findFull(userId, jobId).orElseThrow();
        });
    }

    private long applyRequirementsPatch(
            UUID userId,
            UUID jobId,
            JsonOptional<List<PatchJobRequest.PatchJobRequirementInput>> reqPatch,
            long revision) {
        List<PatchJobRequest.PatchJobRequirementInput> items = reqPatch.value();
        List<JobRequirementView> existing = repository.loadRequirements(userId, jobId);
        Map<UUID, JobRequirementView> byId = new LinkedHashMap<>();
        for (var e : existing) {
            byId.put(e.id(), e);
        }
        if (items == null) {
            repository.deleteRequirements(userId, jobId);
            return existing.isEmpty() ? revision : revision + 1;
        }
        boolean changed = false;
        List<UUID> keep = new ArrayList<>();
        int pos = 0;
        for (var item : items) {
            if (item.id() != null) {
                if (!byId.containsKey(item.id())) {
                    throw new ResourceNotFoundException();
                }
                JobRequirementView old = byId.get(item.id());
                boolean rowChanged = !old.text().equals(item.text()) || !old.priority().equals(item.priority());
                if (!old.text().equals(item.text())) {
                    changed = true;
                }
                repository.updateRequirement(userId, item.id(), item.text(), item.priority(), pos++,
                        rowChanged ? "user_edited" : old.origin());
                keep.add(item.id());
            } else {
                UUID newId = UUID.randomUUID();
                repository.insertRequirement(userId, jobId, newId, pos++, item.text(), item.priority());
                changed = true;
                keep.add(newId);
            }
        }
        for (var e : existing) {
            if (!keep.contains(e.id())) {
                repository.deleteRequirementById(userId, e.id());
                changed = true;
            }
        }
        return changed ? revision + 1 : revision;
    }

    public void deleteAllForOwner(UUID owner) {
        if (!currentUser.userId().equals(owner)) throw new ResourceNotFoundException();
        repository.deleteAll(owner);
    }

    public DuplicateCheckResponse duplicateCheck(DuplicateCheckRequest request) {
        JobFieldValidator.validateDuplicateCheck(request.rawText());
        return ownerWorkGate.inOwnerTransaction(() -> {
            String key = JobTextPolicy.duplicateKey(request.rawText());
            List<JobSummary> dupes = repository.findDuplicatesByKey(currentUser.userId(), key, null);
            return new DuplicateCheckResponse(dupes);
        });
    }

    private static JobFields toFields(Job job) {
        return new JobFields(
                job.title(),
                job.hiringCompany(),
                job.posterName(),
                job.posterType(),
                job.district(),
                job.workMode(),
                job.salaryMinHkdMonthly(),
                job.salaryMaxHkdMonthly(),
                job.deadline(),
                job.employmentType(),
                job.experienceLevel());
    }

    private static JobFields mergePatchScalars(JobFields current, PatchJobFields patch) {
        if (patch == null) {
            return current;
        }
        return new JobFields(
                mergeScalar(patch.title(), current.title()),
                mergeScalar(patch.hiringCompany(), current.hiringCompany()),
                mergeScalar(patch.posterName(), current.posterName()),
                mergeScalar(patch.posterType(), current.posterType()),
                mergeScalar(patch.district(), current.district()),
                mergeScalar(patch.workMode(), current.workMode()),
                mergeScalar(patch.salaryMinHkdMonthly(), current.salaryMinHkdMonthly()),
                mergeScalar(patch.salaryMaxHkdMonthly(), current.salaryMaxHkdMonthly()),
                mergeScalar(patch.deadline(), current.deadline()),
                mergeScalar(patch.employmentType(), current.employmentType()),
                mergeScalar(patch.experienceLevel(), current.experienceLevel()));
    }

    private static <T> T mergeScalar(JsonOptional<T> opt, T current) {
        if (!opt.isDefined()) {
            return current;
        }
        return opt.value();
    }

    private static void applyFieldOriginsPatch(
            PatchJobFields p, Map<String, String> origins, Map<String, String> previousOrigins) {
        applyOrigin("title", p.title(), origins, previousOrigins);
        applyOrigin("hiringCompany", p.hiringCompany(), origins, previousOrigins);
        applyOrigin("posterName", p.posterName(), origins, previousOrigins);
        applyOrigin("posterType", p.posterType(), origins, previousOrigins);
        applyOrigin("district", p.district(), origins, previousOrigins);
        applyOrigin("workMode", p.workMode(), origins, previousOrigins);
        applyOrigin("salaryMinHkdMonthly", p.salaryMinHkdMonthly(), origins, previousOrigins);
        applyOrigin("salaryMaxHkdMonthly", p.salaryMaxHkdMonthly(), origins, previousOrigins);
        applyOrigin("deadline", p.deadline(), origins, previousOrigins);
        applyOrigin("employmentType", p.employmentType(), origins, previousOrigins);
        applyOrigin("experienceLevel", p.experienceLevel(), origins, previousOrigins);
    }

    private static <T> void applyOrigin(
            String key, JsonOptional<T> opt, Map<String, String> origins, Map<String, String> previousOrigins) {
        if (!opt.isDefined()) return;
        origins.put(key, editedOrigin(previousOrigins.get(key)));
    }

    private static String editedOrigin(String previous) {
        return "extracted".equals(previous) ? "user_edited" : "manual";
    }

    private static void removeReview(
            List<JobReviewView> reviews, List<String> legacy, String key, JsonOptional<?> supplied) {
        if (!supplied.isDefined()) return;
        reviews.removeIf(review -> key.equals(review.field()));
        legacy.remove(key);
    }

    private static void removeResolvedListReviews(List<JobReviewView> reviews, List<String> legacy, String key) {
        // Accepted reviews point at replaced list row IDs, and null-itemId reviews represent list-level
        // legacy ambiguity; individual pending suggestions (needs_review with itemId != null) survive
        // until explicitly dismissed via dismissReviewIds.
        reviews.removeIf(review -> key.equals(review.field())
                && (!"needs_review".equals(review.reviewState()) || review.itemId() == null));
        legacy.remove(key);
    }

    private static Map<String, String> originsFromFields(JobFields fields) {
        Map<String, String> m = new LinkedHashMap<>();
        if (fields == null) {
            return m;
        }
        recordScalar("title", fields.title(), m);
        recordScalar("hiringCompany", fields.hiringCompany(), m);
        recordScalar("posterName", fields.posterName(), m);
        recordScalar("posterType", fields.posterType(), m);
        recordScalar("district", fields.district(), m);
        recordScalar("workMode", fields.workMode(), m);
        recordScalar("salaryMinHkdMonthly", fields.salaryMinHkdMonthly(), m);
        recordScalar("salaryMaxHkdMonthly", fields.salaryMaxHkdMonthly(), m);
        recordScalar("deadline", fields.deadline(), m);
        recordScalar("employmentType", fields.employmentType(), m);
        recordScalar("experienceLevel", fields.experienceLevel(), m);
        return m;
    }

    private static void recordScalar(String name, Object value, Map<String, String> m) {
        if (value != null) {
            m.put(name, "manual");
        }
    }

    private static void recordListOrigins(Map<String, String> m, String name, Object supplied) {
        if (supplied != null) {
            m.put(name, "manual");
        }
    }
}
