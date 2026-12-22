package com.nextora.workspace.matching;

import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.evidence.EvidenceService;
import com.nextora.workspace.job.JobDtos.ExperienceCapView;
import com.nextora.workspace.job.JobDtos.GraduationConditionView;
import com.nextora.workspace.job.JobDtos.Job;
import com.nextora.workspace.job.JobDtos.JobAssessmentSnapshot;
import com.nextora.workspace.job.JobDtos.JobSummary;
import com.nextora.workspace.job.JobDtos.LanguageRequirementView;
import com.nextora.workspace.job.JobDtos.WorkRightsRestrictionView;
import com.nextora.workspace.job.JobService;
import com.nextora.workspace.profile.ProfileDtos.Profile;
import com.nextora.workspace.profile.ProfileService;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.nextora.workspace.matching.MatchDtos.*;

@Service
public class MatchService {

    static final ZoneId HK_ZONE = ZoneId.of("Asia/Hong_Kong");

    private final JobService jobService;
    private final ProfileService profileService;
    private final EvidenceService evidenceService;
    private final EvidenceFitService evidenceFitService;
    private final OwnerWorkGate ownerWorkGate;
    private final Clock clock;

    public MatchService(
            JobService jobService,
            ProfileService profileService,
            EvidenceService evidenceService,
            EvidenceFitService evidenceFitService,
            OwnerWorkGate ownerWorkGate,
            Clock clock) {
        this.jobService = jobService;
        this.profileService = profileService;
        this.evidenceService = evidenceService;
        this.evidenceFitService = evidenceFitService;
        this.ownerWorkGate = ownerWorkGate;
        this.clock = clock;
    }

    public MatchView get(UUID jobId) {
        record Snapshot(Job job, Profile profile, FitView fit, Instant assessedAt) {}
        Snapshot snapshot = ownerWorkGate.inOwnerTransaction(() -> {
            Job job = jobService.find(jobId);
            Profile profile = profileService.get();
            var presence = evidenceService.confirmedPresence();
            return new Snapshot(job, profile, evidenceFitService.view(job, presence), clock.instant());
        });

        return project(snapshot.job(), snapshot.profile(), snapshot.fit(), snapshot.assessedAt());
    }

    /** Build a match from an already captured export snapshot, using the same injected instant. */
    public MatchView forExport(
            Job job, Profile profile, EvidenceService.ConfirmedPresence presence, Instant assessedAt) {
        FitView fit = evidenceFitService.view(job, presence);
        return project(job, profile, fit, assessedAt);
    }

    private MatchView project(Job job, Profile profile, FitView fit, Instant assessedAt) {
        LocalDate assessmentDate = assessedAt.atZone(HK_ZONE).toLocalDate();
        List<EligibilityCheckView> eligibility = evaluate(
                job.id(),
                job.workRightsRestrictions(),
                job.languageRequirements(),
                job.graduationConditions(),
                job.deadline(),
                job.experienceCaps(),
                job.reviews(),
                job.rawText(),
                profile,
                assessmentDate);

        List<PreferenceComparisonView> preferences = List.of(
                PreferenceComparisons.compareDistrict(job.district(), profile),
                PreferenceComparisons.compareWorkMode(job.workMode(), profile),
                PreferenceComparisons.compareSalary(job.salaryMinHkdMonthly(), job.salaryMaxHkdMonthly(), profile),
                PreferenceComparisons.compareEmploymentType(job.employmentType(), profile),
                PreferenceComparisons.compareDesiredLevel(job.experienceLevel(), profile));

        return new MatchView(
                job.id(),
                RULES_VERSION,
                assessedAt,
                assessmentDate,
                eligibility,
                preferences,
                fit);
    }

    public List<JobListEntry> listJobs() {
        record ListSnapshot(List<JobAssessmentSnapshot> jobs, Profile profile, Instant assessedAt,
                            java.util.Map<UUID, FitSummaryView> fitSummaries) {}
        ListSnapshot snapshot = ownerWorkGate.inOwnerTransaction(() -> {
            List<JobAssessmentSnapshot> jobs = jobService.listAssessmentSnapshots();
            var presence = evidenceService.confirmedPresence();
            return new ListSnapshot(
                    jobs,
                    profileService.get(),
                    clock.instant(),
                    evidenceFitService.summaries(jobs, presence));
        });

        LocalDate assessmentDate = snapshot.assessedAt().atZone(HK_ZONE).toLocalDate();
        Profile profile = snapshot.profile();
        return snapshot.jobs().stream()
                .map(j -> toListEntry(j, profile, assessmentDate, snapshot.fitSummaries().get(j.summary().id())))
                .toList();
    }

    private static List<EligibilityCheckView> evaluate(
            java.util.UUID jobId,
            List<WorkRightsRestrictionView> workRights,
            List<LanguageRequirementView> languages,
            List<GraduationConditionView> graduation,
            String deadline,
            List<ExperienceCapView> experienceCaps,
            List<com.nextora.workspace.job.JobDtos.JobReviewView> reviews,
            String rawText,
            Profile profile,
            LocalDate assessmentDate) {
        List<EligibilityCheckView> rows = new ArrayList<>();
        rows.addAll(EligibilityRules.evaluateWorkRights(workRights, rawText, profile));
        rows.addAll(EligibilityRules.evaluateLanguages(languages, rawText, profile));
        rows.addAll(EligibilityRules.evaluateGraduation(graduation, deadline, rawText, profile, assessmentDate));
        rows.addAll(EligibilityRules.evaluateExperienceCaps(experienceCaps, rawText, profile));
        if (reviews != null) {
            for (var review : reviews) {
                if (!"needs_review".equals(review.reviewState()) || review.itemId() == null
                        || !(review.proposal() instanceof java.util.Map<?, ?> proposal)) continue;
                Object kind = proposal.get("kind");
                if (kind == null) continue;
                String dimension = String.valueOf(kind);
                if (!List.of("work_rights", "language", "graduation", "experience_cap").contains(dimension)) continue;
                rows.removeIf(row -> dimension.equals(row.dimension())
                        && "JOB_CONDITION_NOT_STATED".equals(row.reasonCode()));
                String reason = review.reasonCode() == null ? "JOB_CONDITION_UNRECOGNIZED" : review.reasonCode();
                rows.add(new EligibilityCheckView(dimension, "unknown", reason, null, review.itemId(),
                        "extracted", review.quoteStatus(), null, null, null, null, null));
            }
        }
        return List.copyOf(rows);
    }

    private static JobListEntry toListEntry(
            JobAssessmentSnapshot j, Profile profile, LocalDate assessmentDate, FitSummaryView fitSummary) {
        JobSummary s = j.summary();
        List<EligibilityCheckView> checks = evaluate(
                s.id(),
                j.workRightsRestrictions(),
                j.languageRequirements(),
                j.graduationConditions(),
                s.deadline(),
                j.experienceCaps(),
                j.reviews(),
                j.rawText(),
                profile,
                assessmentDate);
        int conflicts = 0;
        int unknowns = 0;
        for (EligibilityCheckView c : checks) {
            if ("fail".equals(c.status())) {
                conflicts++;
            } else if ("unknown".equals(c.status())) {
                unknowns++;
            }
        }
        return new JobListEntry(
                s.id(),
                s.title(),
                s.hiringCompany(),
                s.posterName(),
                s.posterType(),
                s.district(),
                s.workMode(),
                s.salaryMinHkdMonthly(),
                s.salaryMaxHkdMonthly(),
                s.deadline(),
                s.employmentType(),
                s.experienceLevel(),
                s.status(),
                s.createdAt(),
                s.updatedAt(),
                new EligibilitySummaryView(conflicts, unknowns, RULES_VERSION, assessmentDate),
                fitSummary);
    }
}
