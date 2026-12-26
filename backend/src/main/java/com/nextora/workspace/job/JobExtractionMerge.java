package com.nextora.workspace.job;

import com.nextora.workspace.llm.ExtractionDraft;
import com.nextora.workspace.llm.ExtractionDraft.Condition;
import com.nextora.workspace.llm.ExtractionDraft.Quoted;
import com.nextora.workspace.llm.ExtractionDraft.Requirement;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import static com.nextora.workspace.job.JobDtos.*;

/** Pure extraction merge: Candidate-owned values win, unverified values never become live. */
final class JobExtractionMerge {
    private JobExtractionMerge() {}

    static final List<String> LIST_KEYS = List.of(
            "languageRequirements", "workRightsRestrictions", "graduationConditions", "experienceCaps", "requirements");
    private static final Set<String> POSTER_TYPES = Set.of("employer", "recruiter", "unknown");
    private static final Set<String> WORK_MODES = Set.of("onsite", "hybrid", "remote");
    private static final Set<String> EMPLOYMENT_TYPES = Set.of("full_time", "part_time", "contract", "temporary", "internship");
    private static final Set<String> EXPERIENCE_LEVELS = Set.of("entry", "junior", "mid", "senior", "lead");
    private static final Set<String> PRIORITIES = Set.of("must_have", "nice_to_have");

    record Result(
            JobFields fields,
            Map<String, String> origins,
            List<JobReviewView> reviews,
            List<String> legacy,
            List<LanguageRequirementView> languageRequirements,
            List<WorkRightsRestrictionView> workRightsRestrictions,
            List<GraduationConditionView> graduationConditions,
            List<ExperienceCapView> experienceCaps,
            List<JobRequirementView> requirements,
            long requirementsRevision,
            boolean needsReview,
            String status) {}

    static Result merge(Job current, ExtractionDraft draft) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("title", current.title());
        values.put("hiringCompany", current.hiringCompany());
        values.put("posterName", current.posterName());
        values.put("posterType", current.posterType());
        values.put("district", current.district());
        values.put("workMode", current.workMode());
        values.put("salaryMinHkdMonthly", current.salaryMinHkdMonthly());
        values.put("salaryMaxHkdMonthly", current.salaryMaxHkdMonthly());
        values.put("deadline", current.deadline());
        values.put("employmentType", current.employmentType());
        values.put("experienceLevel", current.experienceLevel());
        Map<String, String> origins = new LinkedHashMap<>(current.fieldOrigins());
        List<String> legacy = new ArrayList<>(current.legacyAmbiguousFields());
        List<JobReviewView> reviews = new ArrayList<>();
        int[] accepted = {0};
        String raw = current.rawText();

        scalar(values, origins, legacy, reviews, accepted, raw, "title", draft.title(),
                current.title(), current.fieldOrigins().get("title"), v -> v != null && !v.isBlank());
        scalar(values, origins, legacy, reviews, accepted, raw, "hiringCompany", draft.hiringCompany(),
                current.hiringCompany(), current.fieldOrigins().get("hiringCompany"), v -> v != null && !v.isBlank());
        scalar(values, origins, legacy, reviews, accepted, raw, "posterName", draft.posterName(),
                current.posterName(), current.fieldOrigins().get("posterName"), v -> v != null && !v.isBlank());
        scalar(values, origins, legacy, reviews, accepted, raw, "posterType", draft.posterType(),
                current.posterType(), current.fieldOrigins().get("posterType"), POSTER_TYPES::contains);
        scalar(values, origins, legacy, reviews, accepted, raw, "district", draft.district(),
                current.district(), current.fieldOrigins().get("district"), v -> v != null && !v.isBlank());
        scalar(values, origins, legacy, reviews, accepted, raw, "workMode", draft.workMode(),
                current.workMode(), current.fieldOrigins().get("workMode"), WORK_MODES::contains);
        scalar(values, origins, legacy, reviews, accepted, raw, "salaryMinHkdMonthly", draft.salaryMinHkdMonthly(),
                current.salaryMinHkdMonthly(), current.fieldOrigins().get("salaryMinHkdMonthly"), v -> v != null && v >= 0);
        scalar(values, origins, legacy, reviews, accepted, raw, "salaryMaxHkdMonthly", draft.salaryMaxHkdMonthly(),
                current.salaryMaxHkdMonthly(), current.fieldOrigins().get("salaryMaxHkdMonthly"), v -> v != null && v >= 0);
        scalar(values, origins, legacy, reviews, accepted, raw, "deadline", draft.deadline(),
                current.deadline(), current.fieldOrigins().get("deadline"), JobExtractionMerge::isIsoDate);
        scalar(values, origins, legacy, reviews, accepted, raw, "employmentType", draft.employmentType(),
                current.employmentType(), current.fieldOrigins().get("employmentType"), EMPLOYMENT_TYPES::contains);
        scalar(values, origins, legacy, reviews, accepted, raw, "experienceLevel", draft.experienceLevel(),
                current.experienceLevel(), current.fieldOrigins().get("experienceLevel"), EXPERIENCE_LEVELS::contains);

        resolveAttributionAndSalary(values, origins, legacy, reviews, current, draft, raw, accepted);

        List<LanguageRequirementView> languages = current.languageRequirements();
        List<WorkRightsRestrictionView> workRights = current.workRightsRestrictions();
        List<GraduationConditionView> graduation = current.graduationConditions();
        List<ExperienceCapView> caps = current.experienceCaps();
        List<JobRequirementView> requirements = current.requirements();

        List<Condition> conditions = draft.conditions() == null ? List.of() : draft.conditions();
        if (isProtected(current, "languageRequirements")) {
            preserveListReview(current, reviews, "languageRequirements", legacy, conditions, Set.of("language"));
        } else {
            languages = processLanguages(current.languageRequirements(), conditions, raw, reviews, accepted);
            origins.remove("languageRequirements");
        }
        if (isProtected(current, "workRightsRestrictions")) {
            preserveListReview(current, reviews, "workRightsRestrictions", legacy, conditions, Set.of("work_rights"));
        } else {
            workRights = processWorkRights(current.workRightsRestrictions(), conditions, raw, reviews, accepted);
            origins.remove("workRightsRestrictions");
        }
        if (isProtected(current, "graduationConditions")) {
            preserveListReview(current, reviews, "graduationConditions", legacy, conditions, Set.of("graduation"));
        } else {
            graduation = processGraduation(current.graduationConditions(), conditions, raw, reviews, accepted);
            origins.remove("graduationConditions");
        }
        if (isProtected(current, "experienceCaps")) {
            preserveListReview(current, reviews, "experienceCaps", legacy, conditions, Set.of("experience_cap"));
        } else {
            caps = processExperienceCaps(current.experienceCaps(), conditions, raw, reviews, accepted);
            origins.remove("experienceCaps");
        }
        if (isProtected(current, "requirements")) {
            preserveRequirementsReview(current, reviews, legacy, draft.requirements());
        } else {
            requirements = processRequirements(current.requirements(), draft.requirements(), raw, reviews, accepted);
            origins.remove("requirements");
        }
        for (Condition condition : conditions) {
            if (!Set.of("language", "work_rights", "graduation", "experience_cap").contains(condition.kind())) {
                reviews.add(reviewOnly("conditions", Map.of("kind", String.valueOf(condition.kind()),
                        "text", String.valueOf(condition.text())), condition.quote(), raw, "UNSUPPORTED_CONDITION"));
            }
        }

        for (int index = 0; index < reviews.size(); index++) {
            JobReviewView review = reviews.get(index);
            if (review.itemId() == null && LIST_KEYS.contains(review.field())
                    && review.proposal() instanceof Map<?, ?> proposal
                    && (proposal.containsKey("kind") || proposal.containsKey("text"))) {
                UUID synthetic = UUID.nameUUIDFromBytes((current.id() + ":" + review.field() + ":" + index)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                reviews.set(index, new JobReviewView(review.field(), review.origin(), review.reviewState(),
                        review.quoteStatus(), review.quote(), review.span(), review.reasonCode(), synthetic,
                        review.proposal()));
            }
        }

        long revision = current.requirementsRevision();
        if (!sameRequirementMembership(current.requirements(), requirements)) revision++;
        boolean neededReview = accepted[0] == 0 || reviews.stream().anyMatch(r -> "needs_review".equals(r.reviewState()));
        JobFields fields = new JobFields(
                (String) values.get("title"), (String) values.get("hiringCompany"), (String) values.get("posterName"),
                (String) values.get("posterType"), (String) values.get("district"), (String) values.get("workMode"),
                (Integer) values.get("salaryMinHkdMonthly"), (Integer) values.get("salaryMaxHkdMonthly"),
                (String) values.get("deadline"), (String) values.get("employmentType"), (String) values.get("experienceLevel"));
        return new Result(fields, origins, List.copyOf(reviews), List.copyOf(legacy), languages, workRights,
                graduation, caps, requirements, revision, neededReview, neededReview ? "needs_review" : "extracted");
    }

    private static <T> void scalar(Map<String, Object> values, Map<String, String> origins, List<String> legacy,
                                   List<JobReviewView> reviews, int[] accepted, String raw, String key, Quoted<T> quoted,
                                   T current, String currentOrigin, Predicate<T> valid) {
        boolean isLegacy = legacy.contains(key);
        boolean isProtected = "manual".equals(currentOrigin) || "user_edited".equals(currentOrigin) || isLegacy;
        T proposed = quoted == null ? null : quoted.value();
        String quote = quoted == null ? null : quoted.quote();
        if (proposed == null) {
            if (!isProtected) {
                values.put(key, null);
                origins.remove(key);
            }
            return;
        }
        if (isProtected) {
            if (!Objects.equals(current, proposed)) {
                reviews.add(reviewOnly(key, proposed, quote, raw, isLegacy ? "LEGACY_AMBIGUOUS" : "CANDIDATE_PROTECTED"));
            }
            return;
        }
        SourceQuoteVerifier.Verification verification = SourceQuoteVerifier.verify(raw, quote);
        String invalidReason = invalidReason(key, proposed, valid, quote, verification);
        if (invalidReason != null) {
            values.put(key, null);
            origins.remove(key);
            reviews.add(reviewOnly(key, proposed, quote, raw, invalidReason));
            return;
        }
        values.put(key, proposed);
        origins.put(key, "extracted");
        accepted[0]++;
        reviews.add(new JobReviewView(key, "extracted", "accepted", "verified", quote,
                new SourceSpanView(verification.span().start(), verification.span().end()), null, null, null));
    }

    private static <T> String invalidReason(String key, T value, Predicate<T> valid, String quote,
                                            SourceQuoteVerifier.Verification verification) {
        if (!valid.test(value)) return "INVALID_EXTRACTED_VALUE";
        if (!supportsValue(key, value, quote)) return "QUOTE_MISMATCHES_VALUE";
        return verification.verified() ? null : "UNVERIFIED_QUOTE";
    }

    private static boolean supportsValue(String key, Object value, String quote) {
        if (quote == null) return false;
        String lower = quote.toLowerCase(java.util.Locale.ROOT);
        if (Set.of("title", "hiringCompany", "posterName", "district").contains(key)) {
            return value instanceof String text && quote.contains(text);
        }
        if ("posterType".equals(key)) {
            return switch (String.valueOf(value)) {
                case "employer" -> lower.contains("employer") || lower.contains("hiring company")
                        || quote.contains("僱主") || quote.contains("雇主");
                case "recruiter" -> lower.contains("recruit") || lower.contains("agency")
                        || lower.contains("headhunter") || lower.contains("staffing")
                        || lower.contains("on behalf of")
                        || quote.contains("招聘機構") || quote.contains("招聘机构")
                        || quote.contains("獵頭") || quote.contains("猎头")
                        || quote.contains("人才顧問") || quote.contains("人才顾问")
                        || quote.contains("人力資源顧問") || quote.contains("人力资源顾问")
                        || quote.contains("代客戶") || quote.contains("代客户");
                case "unknown" -> lower.contains("unknown");
                default -> false;
            };
        }
        if ("workMode".equals(key)) {
            return switch (String.valueOf(value)) {
                case "onsite" -> lower.contains("onsite") || lower.contains("on-site") || lower.contains("office")
                        || lower.contains("in-person")
                        || quote.contains("現場") || quote.contains("现场")
                        || quote.contains("實體") || quote.contains("实体")
                        || quote.contains("辦公室") || quote.contains("办公室");
                case "hybrid" -> lower.contains("hybrid") || quote.contains("混合");
                case "remote" -> lower.contains("remote") || lower.contains("work from home")
                        || lower.contains("wfh")
                        || quote.contains("遙距") || quote.contains("遥距")
                        || quote.contains("遠程") || quote.contains("远程")
                        || quote.contains("在家工作");
                default -> false;
            };
        }
        if ("employmentType".equals(key)) {
            return switch (String.valueOf(value)) {
                case "full_time" -> lower.contains("full-time") || lower.contains("full time")
                        || quote.contains("全職") || quote.contains("全职");
                case "part_time" -> lower.contains("part-time") || lower.contains("part time")
                        || quote.contains("兼職") || quote.contains("兼职");
                case "contract" -> lower.contains("contract") || quote.contains("合約")
                        || quote.contains("合约") || quote.contains("合同");
                case "temporary" -> lower.contains("temporary") || lower.contains("temp")
                        || quote.contains("臨時") || quote.contains("临时") || quote.contains("短期");
                case "internship" -> lower.contains("internship") || lower.contains("intern")
                        || quote.contains("實習") || quote.contains("实习");
                default -> false;
            };
        }
        if ("experienceLevel".equals(key)) {
            return switch (String.valueOf(value)) {
                case "entry" -> lower.contains("entry") || lower.contains("graduate")
                        || quote.contains("應屆") || quote.contains("应届")
                        || quote.contains("見習") || quote.contains("见习")
                        || quote.contains("入門") || quote.contains("入门");
                case "junior" -> lower.contains("junior")
                        || quote.contains("初級") || quote.contains("初级");
                case "mid" -> lower.contains("mid")
                        || quote.contains("中級") || quote.contains("中级");
                case "senior" -> lower.contains("senior")
                        || quote.contains("資深") || quote.contains("资深")
                        || quote.contains("高級") || quote.contains("高级");
                case "lead" -> lower.contains("lead")
                        || quote.contains("主管") || quote.contains("首席");
                default -> false;
            };
        }
        if ("deadline".equals(key)) {
            try {
                return LocalDate.parse(String.valueOf(value)).equals(JobConditionParser.uniqueExplicitDate(quote));
            } catch (DateTimeParseException e) {
                return false;
            }
        }
        if (value instanceof Integer number) {
            return quote.replace(",", "").contains(String.valueOf(number));
        }
        return true;
    }

    private static void resolveAttributionAndSalary(Map<String, Object> values, Map<String, String> origins,
                                                     List<String> legacy, List<JobReviewView> reviews, Job current,
                                                     ExtractionDraft draft, String raw, int[] accepted) {
        if ("recruiter".equals(values.get("posterType"))
                && values.get("posterName") != null
                && Objects.equals(values.get("posterName"), values.get("hiringCompany"))
                && !isProtected(current, "hiringCompany")) {
            Object company = values.get("hiringCompany");
            values.put("hiringCompany", null);
            origins.remove("hiringCompany");
            reviews.removeIf(r -> "hiringCompany".equals(r.field()) && "accepted".equals(r.reviewState()));
            if (accepted[0] > 0) accepted[0]--;
            String quote = draft.hiringCompany() == null ? null : draft.hiringCompany().quote();
            reviews.add(reviewOnly("hiringCompany", company, quote, raw, "AMBIGUOUS_ATTRIBUTION"));
        }
        Integer min = (Integer) values.get("salaryMinHkdMonthly");
        Integer max = (Integer) values.get("salaryMaxHkdMonthly");
        if (min != null && max != null && min > max) {
            for (String key : List.of("salaryMinHkdMonthly", "salaryMaxHkdMonthly")) {
                if (isProtected(current, key)) continue;
                Object proposed = values.get(key);
                values.put(key, null);
                origins.remove(key);
                reviews.removeIf(r -> key.equals(r.field()) && "accepted".equals(r.reviewState()));
                if (accepted[0] > 0) accepted[0]--;
                Quoted<Integer> quoted = key.equals("salaryMinHkdMonthly") ? draft.salaryMinHkdMonthly() : draft.salaryMaxHkdMonthly();
                reviews.add(reviewOnly(key, proposed, quoted == null ? null : quoted.quote(), raw, "INVALID_SALARY_RANGE"));
            }
        }
    }

    private static boolean isProtected(Job job, String key) {
        String origin = job.fieldOrigins().get(key);
        return "manual".equals(origin) || "user_edited".equals(origin) || job.legacyAmbiguousFields().contains(key);
    }

    private static void preserveListReview(Job current, List<JobReviewView> reviews, String key, List<String> legacy,
                                           List<Condition> conditions, Set<String> families) {
        if (!legacy.contains(key)) return;
        List<Map<String, String>> proposals = new ArrayList<>();
        for (Condition c : conditions) {
            if (families.contains(c.kind())) {
                Map<String, String> p = new LinkedHashMap<>();
                p.put("kind", String.valueOf(c.kind()));
                p.put("text", String.valueOf(c.text()));
                proposals.add(p);
            }
        }
        if (!proposals.isEmpty()) {
            reviews.add(new JobReviewView(key, "extracted", "needs_review", "none", null, null,
                    "LEGACY_AMBIGUOUS", null, proposals));
        }
    }

    private static void preserveRequirementsReview(Job current, List<JobReviewView> reviews, List<String> legacy,
                                                   List<Requirement> requirements) {
        if (!legacy.contains("requirements") || requirements == null || requirements.isEmpty()) return;
        List<Map<String, String>> proposals = requirements.stream().map(r -> {
            Map<String, String> p = new LinkedHashMap<>();
            p.put("text", String.valueOf(r.text()));
            p.put("priority", String.valueOf(r.priority()));
            return p;
        }).toList();
        reviews.add(new JobReviewView("requirements", "extracted", "needs_review", "none", null, null,
                "LEGACY_AMBIGUOUS", null, proposals));
    }

    private static List<LanguageRequirementView> processLanguages(List<LanguageRequirementView> existing,
            List<Condition> conditions, String raw, List<JobReviewView> reviews, int[] accepted) {
        List<LanguageRequirementView> result = new ArrayList<>();
        Set<UUID> used = new HashSet<>();
        Set<JobConditionParser.Language> added = new HashSet<>();
        Set<String> suggested = new HashSet<>();
        for (Condition c : conditions) {
            if (!"language".equals(c.kind())) continue;
            SourceQuoteVerifier.Verification v = SourceQuoteVerifier.verify(raw, c.quote());
            JobConditionParser.Languages read = v.verified()
                    ? JobConditionParser.languages(c.text(), c.quote())
                    : new JobConditionParser.Languages(List.of(), "UNVERIFIED_QUOTE");
            // The model may repeat one quote once per language, so rows and suggestions are kept unique.
            for (JobConditionParser.Language language : read.languages()) {
                if (!added.add(language)) continue;
                UUID id = null;
                for (LanguageRequirementView old : existing) {
                    if (!used.contains(old.id()) && language.language().equals(old.language())
                            && language.level().equals(old.level())) {
                        id = old.id(); break;
                    }
                }
                if (id == null) id = UUID.randomUUID(); else used.add(id);
                result.add(new LanguageRequirementView(id, language.language(), language.level(), c.quote(), "extracted"));
                reviews.add(accepted("languageRequirements", id, c.quote(), v));
                accepted[0]++;
            }
            if (read.unresolvedReason() != null && suggested.add(String.valueOf(c.quote()))) {
                reviews.add(reviewOnly("languageRequirements", conditionProposal(c), c.quote(), raw,
                        read.unresolvedReason()));
            }
        }
        return List.copyOf(result);
    }

    private static List<WorkRightsRestrictionView> processWorkRights(List<WorkRightsRestrictionView> existing,
            List<Condition> conditions, String raw, List<JobReviewView> reviews, int[] accepted) {
        List<WorkRightsRestrictionView> result = new ArrayList<>();
        Set<UUID> used = new HashSet<>();
        for (Condition c : conditions) {
            if (!"work_rights".equals(c.kind())) continue;
            SourceQuoteVerifier.Verification v = SourceQuoteVerifier.verify(raw, c.quote());
            JobConditionParser.Parsed parsed = v.verified()
                    ? JobConditionParser.parse("work_rights", c.text(), c.quote()) : new JobConditionParser.Parsed(null, "UNVERIFIED_QUOTE");
            if (!parsed.parsed() || !(parsed.value() instanceof JobConditionParser.WorkRights wr)) {
                reviews.add(reviewOnly("workRightsRestrictions", conditionProposal(c), c.quote(), raw, parsed.reasonCode()));
                continue;
            }
            UUID id = null;
            for (WorkRightsRestrictionView old : existing) {
                if (!used.contains(old.id()) && wr.kind().equals(old.kind()) && Objects.equals(old.timing(), null)) {
                    id = old.id(); break;
                }
            }
            if (id == null) id = UUID.randomUUID(); else used.add(id);
            result.add(new WorkRightsRestrictionView(id, wr.kind(), null, c.quote(), "extracted"));
            reviews.add(accepted("workRightsRestrictions", id, c.quote(), v));
            accepted[0]++;
        }
        return List.copyOf(result);
    }

    private static List<GraduationConditionView> processGraduation(List<GraduationConditionView> existing,
            List<Condition> conditions, String raw, List<JobReviewView> reviews, int[] accepted) {
        List<GraduationConditionView> result = new ArrayList<>();
        Set<UUID> used = new HashSet<>();
        for (Condition c : conditions) {
            if (!"graduation".equals(c.kind())) continue;
            SourceQuoteVerifier.Verification v = SourceQuoteVerifier.verify(raw, c.quote());
            JobConditionParser.Parsed parsed = v.verified()
                    ? JobConditionParser.parse("graduation", c.text(), c.quote()) : new JobConditionParser.Parsed(null, "UNVERIFIED_QUOTE");
            if (!parsed.parsed() || !(parsed.value() instanceof JobConditionParser.Graduation g)) {
                reviews.add(reviewOnly("graduationConditions", conditionProposal(c), c.quote(), raw, parsed.reasonCode()));
                continue;
            }
            UUID id = null;
            for (GraduationConditionView old : existing) {
                if (!used.contains(old.id()) && g.windowKind().equals(old.windowKind())
                        && Objects.equals(g.cohortYear(), old.cohortYear()) && Objects.equals(g.relativeMonths(), old.relativeMonths())
                        && Objects.equals(g.dateFrom(), old.dateFrom()) && Objects.equals(g.dateTo(), old.dateTo())) {
                    id = old.id(); break;
                }
            }
            if (id == null) id = UUID.randomUUID(); else used.add(id);
            result.add(new GraduationConditionView(id, g.acceptsExpected(), g.windowKind(), g.relativeMonths(),
                    g.cohortYear(), g.dateFrom(), g.dateTo(), g.degreeLevel(), g.referenceDate(), g.referenceEvent(),
                    c.quote(), "extracted"));
            reviews.add(accepted("graduationConditions", id, c.quote(), v));
            accepted[0]++;
        }
        return List.copyOf(result);
    }

    private static List<ExperienceCapView> processExperienceCaps(List<ExperienceCapView> existing,
            List<Condition> conditions, String raw, List<JobReviewView> reviews, int[] accepted) {
        List<ExperienceCapView> result = new ArrayList<>();
        Set<UUID> used = new HashSet<>();
        for (Condition c : conditions) {
            if (!"experience_cap".equals(c.kind())) continue;
            SourceQuoteVerifier.Verification v = SourceQuoteVerifier.verify(raw, c.quote());
            JobConditionParser.Parsed parsed = v.verified()
                    ? JobConditionParser.parse("experience_cap", c.text(), c.quote()) : new JobConditionParser.Parsed(null, "UNVERIFIED_QUOTE");
            if (!parsed.parsed() || !(parsed.value() instanceof JobConditionParser.ExperienceCap cap)) {
                reviews.add(reviewOnly("experienceCaps", conditionProposal(c), c.quote(), raw, parsed.reasonCode()));
                continue;
            }
            UUID id = null;
            for (ExperienceCapView old : existing) {
                if (!used.contains(old.id()) && old.maxMonths() == cap.maxMonths() && cap.scope().equals(old.scope())) {
                    id = old.id(); break;
                }
            }
            if (id == null) id = UUID.randomUUID(); else used.add(id);
            result.add(new ExperienceCapView(id, cap.maxMonths(), cap.scope(), c.quote(), "extracted"));
            reviews.add(accepted("experienceCaps", id, c.quote(), v));
            accepted[0]++;
        }
        return List.copyOf(result);
    }

    private static List<JobRequirementView> processRequirements(List<JobRequirementView> existing,
            List<Requirement> draftRequirements, String raw, List<JobReviewView> reviews, int[] accepted) {
        List<JobRequirementView> result = new ArrayList<>();
        Set<UUID> used = new HashSet<>();
        if (draftRequirements != null) {
            for (Requirement r : draftRequirements) {
                Map<String, String> proposal = new LinkedHashMap<>();
                proposal.put("text", String.valueOf(r.text()));
                proposal.put("priority", String.valueOf(r.priority()));
                SourceQuoteVerifier.Verification v = SourceQuoteVerifier.verify(raw, r.quote());
                if (r.text() == null || r.text().isBlank() || !PRIORITIES.contains(r.priority())) {
                    reviews.add(reviewOnly("requirements", proposal, r.quote(), raw, "INVALID_EXTRACTED_VALUE"));
                    continue;
                }
                if (!v.verified()) {
                    reviews.add(reviewOnly("requirements", proposal, r.quote(), raw, "UNVERIFIED_QUOTE"));
                    continue;
                }
                UUID id = null;
                for (JobRequirementView old : existing) {
                    if (!used.contains(old.id()) && r.text().equals(old.text())) { id = old.id(); break; }
                }
                if (id == null) id = UUID.randomUUID(); else used.add(id);
                result.add(new JobRequirementView(id, r.text(), r.priority(), "extracted"));
                reviews.add(accepted("requirements", id, r.quote(), v));
                accepted[0]++;
            }
        }
        return List.copyOf(result);
    }

    private static boolean sameRequirementMembership(List<JobRequirementView> before, List<JobRequirementView> after) {
        Set<String> a = new HashSet<>();
        Set<String> b = new HashSet<>();
        for (var r : before) a.add(r.id() + "\u0000" + r.text());
        for (var r : after) b.add(r.id() + "\u0000" + r.text());
        return a.equals(b);
    }

    private static JobReviewView accepted(String field, UUID itemId, String quote, SourceQuoteVerifier.Verification v) {
        return new JobReviewView(field, "extracted", "accepted", "verified", quote,
                new SourceSpanView(v.span().start(), v.span().end()), null, itemId, null);
    }

    private static JobReviewView reviewOnly(String field, Object proposal, String quote, String raw, String reason) {
        SourceQuoteVerifier.Verification v = SourceQuoteVerifier.verify(raw, quote);
        SourceSpanView span = v.verified() ? new SourceSpanView(v.span().start(), v.span().end()) : null;
        return new JobReviewView(field, "extracted", "needs_review", v.status(), v.quote(), span,
                reason, null, proposal);
    }

    private static Map<String, String> conditionProposal(Condition c) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("kind", String.valueOf(c.kind()));
        p.put("text", String.valueOf(c.text()));
        return p;
    }

    private static boolean isIsoDate(String value) {
        try {
            LocalDate.parse(value);
            return true;
        } catch (DateTimeParseException | NullPointerException e) {
            return false;
        }
    }
}
