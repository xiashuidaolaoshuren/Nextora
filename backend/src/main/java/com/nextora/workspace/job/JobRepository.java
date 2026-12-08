package com.nextora.workspace.job;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.nextora.workspace.job.JobDtos.*;

@Repository
public class JobRepository {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    public JobRepository(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    boolean existsForOwner(UUID userId, UUID jobId) {
        Long count = jdbc.sql("SELECT COUNT(*) FROM job WHERE user_id = :u AND id = :id")
                .param("u", userId)
                .param("id", jobId)
                .query(Long.class)
                .single();
        return count != null && count > 0;
    }

    Optional<JobSummary> findSummary(UUID userId, UUID jobId) {
        return jdbc.sql(
                        """
                                SELECT id, title, hiring_company, poster_name, poster_type, district, work_mode,
                                       salary_min_hkd_monthly, salary_max_hkd_monthly, deadline, employment_type,
                                       experience_level, status, created_at, updated_at
                                FROM job WHERE user_id = :u AND id = :id
                                """)
                .param("u", userId)
                .param("id", jobId)
                .query((rs, rowNum) -> toSummary(rs))
                .optional();
    }

    List<JobSummary> listSummaries(UUID userId) {
        return jdbc.sql(
                        """
                                SELECT id, title, hiring_company, poster_name, poster_type, district, work_mode,
                                       salary_min_hkd_monthly, salary_max_hkd_monthly, deadline, employment_type,
                                       experience_level, status, created_at, updated_at
                                FROM job WHERE user_id = :u
                                ORDER BY created_at DESC, id DESC
                                """)
                .param("u", userId)
                .query((rs, rowNum) -> toSummary(rs))
                .list();
    }

    List<JobAssessmentSnapshot> listAssessmentSnapshots(UUID userId) {
        record JobRow(JobSummary summary, String rawText) {}
        List<JobRow> rows = jdbc.sql(
                        """
                                SELECT id, title, hiring_company, poster_name, poster_type, district, work_mode,
                                       salary_min_hkd_monthly, salary_max_hkd_monthly, deadline, employment_type,
                                       experience_level, status, created_at, updated_at,
                                       CASE WHEN EXISTS (
                                                SELECT 1 FROM job_language_requirement c WHERE c.user_id = job.user_id AND c.job_id = job.id AND c.origin NOT IN ('manual', 'user_edited')
                                            ) OR EXISTS (
                                                SELECT 1 FROM job_work_rights_restriction c WHERE c.user_id = job.user_id AND c.job_id = job.id AND c.origin NOT IN ('manual', 'user_edited')
                                            ) OR EXISTS (
                                                SELECT 1 FROM job_graduation_condition c WHERE c.user_id = job.user_id AND c.job_id = job.id AND c.origin NOT IN ('manual', 'user_edited')
                                            ) OR EXISTS (
                                                SELECT 1 FROM job_experience_cap c WHERE c.user_id = job.user_id AND c.job_id = job.id AND c.origin NOT IN ('manual', 'user_edited')
                                            )
                                            THEN raw_text ELSE NULL END AS cond_raw_text
                                FROM job WHERE user_id = :u
                                ORDER BY created_at DESC, id DESC
                                """)
                .param("u", userId)
                .query((rs, rowNum) -> new JobRow(toSummary(rs), rs.getString("cond_raw_text")))
                .list();
        if (rows.isEmpty()) {
            return List.of();
        }

        Map<UUID, List<LanguageRequirementView>> langsByJob = new LinkedHashMap<>();
        jdbc.sql(
                        """
                                SELECT job_id, id, language, level, quoted_sentence, origin
                                FROM job_language_requirement WHERE user_id = :u ORDER BY job_id, position
                                """)
                .param("u", userId)
                .query(rs -> {
                    UUID jid = (UUID) rs.getObject("job_id");
                    langsByJob.computeIfAbsent(jid, k -> new ArrayList<>()).add(new LanguageRequirementView(
                            (UUID) rs.getObject("id"),
                            rs.getString("language"),
                            rs.getString("level"),
                            rs.getString("quoted_sentence"),
                            rs.getString("origin")));
                });

        Map<UUID, List<WorkRightsRestrictionView>> wrByJob = new LinkedHashMap<>();
        jdbc.sql(
                        """
                                SELECT job_id, id, kind, timing, quoted_sentence, origin
                                FROM job_work_rights_restriction WHERE user_id = :u ORDER BY job_id, position
                                """)
                .param("u", userId)
                .query(rs -> {
                    UUID jid = (UUID) rs.getObject("job_id");
                    wrByJob.computeIfAbsent(jid, k -> new ArrayList<>()).add(new WorkRightsRestrictionView(
                            (UUID) rs.getObject("id"),
                            rs.getString("kind"),
                            rs.getString("timing"),
                            rs.getString("quoted_sentence"),
                            rs.getString("origin")));
                });

        Map<UUID, List<GraduationConditionView>> gradByJob = new LinkedHashMap<>();
        jdbc.sql(
                        """
                                SELECT job_id, id, accepts_expected, window_kind, relative_months, cohort_year, date_from, date_to,
                                       degree_level, reference_date, reference_event, quoted_sentence, origin
                                FROM job_graduation_condition WHERE user_id = :u ORDER BY job_id, position
                                """)
                .param("u", userId)
                .query(rs -> {
                    UUID jid = (UUID) rs.getObject("job_id");
                    gradByJob.computeIfAbsent(jid, k -> new ArrayList<>()).add(new GraduationConditionView(
                            (UUID) rs.getObject("id"),
                            rs.getBoolean("accepts_expected"),
                            rs.getString("window_kind"),
                            (Integer) rs.getObject("relative_months"),
                            (Integer) rs.getObject("cohort_year"),
                            dateToString(rs.getDate("date_from")),
                            dateToString(rs.getDate("date_to")),
                            rs.getString("degree_level"),
                            dateToString(rs.getDate("reference_date")),
                            rs.getString("reference_event"),
                            rs.getString("quoted_sentence"),
                            rs.getString("origin")));
                });

        Map<UUID, List<ExperienceCapView>> expByJob = new LinkedHashMap<>();
        jdbc.sql(
                        """
                                SELECT job_id, id, max_months, scope, quoted_sentence, origin
                                FROM job_experience_cap WHERE user_id = :u ORDER BY job_id, position
                                """)
                .param("u", userId)
                .query(rs -> {
                    UUID jid = (UUID) rs.getObject("job_id");
                    expByJob.computeIfAbsent(jid, k -> new ArrayList<>()).add(new ExperienceCapView(
                            (UUID) rs.getObject("id"),
                            rs.getInt("max_months"),
                            rs.getString("scope"),
                            rs.getString("quoted_sentence"),
                            rs.getString("origin")));
                });

        List<JobAssessmentSnapshot> result = new ArrayList<>(rows.size());
        for (JobRow row : rows) {
            UUID jid = row.summary().id();
            result.add(new JobAssessmentSnapshot(
                    row.summary(),
                    row.rawText(),
                    langsByJob.getOrDefault(jid, List.of()),
                    wrByJob.getOrDefault(jid, List.of()),
                    gradByJob.getOrDefault(jid, List.of()),
                    expByJob.getOrDefault(jid, List.of())));
        }
        return result;
    }

    List<JobSummary> findDuplicatesByKey(UUID userId, String duplicateKey, UUID excludeJobId) {
        if (duplicateKey == null) {
            return List.of();
        }
        String sql =
                """
                        SELECT id, title, hiring_company, poster_name, poster_type, district, work_mode,
                               salary_min_hkd_monthly, salary_max_hkd_monthly, deadline, employment_type,
                               experience_level, status, created_at, updated_at
                        FROM job WHERE user_id = :u AND duplicate_key = :key
                        """
                        + (excludeJobId == null ? "" : " AND id <> :exclude")
                        + " ORDER BY created_at DESC";
        var stmt = jdbc.sql(sql).param("u", userId).param("key", duplicateKey);
        if (excludeJobId != null) {
            stmt = stmt.param("exclude", excludeJobId);
        }
        return stmt.query((rs, rowNum) -> toSummary(rs)).list();
    }

    void deleteOwned(UUID userId, UUID jobId) {
        try {
            jdbc.sql("DELETE FROM job WHERE user_id = :u AND id = :id")
                    .param("u", userId)
                    .param("id", jobId)
                    .update();
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            if (ex.getMessage() != null && ex.getMessage().contains("application_job_fk")) {
                throw new com.nextora.workspace.common.api.ConflictException("JOB_HAS_APPLICATIONS");
            }
            throw ex;
        }
    }

    Optional<Job> findFull(UUID userId, UUID jobId) {
        return jdbc.sql(
                        """
                                SELECT raw_text, source_url, sanitized_text, status, title, hiring_company, poster_name,
                                       poster_type, district, work_mode, salary_min_hkd_monthly, salary_max_hkd_monthly,
                                       deadline, employment_type, experience_level, field_origins, requirements_revision,
                                       created_at, updated_at
                                FROM job WHERE user_id = :u AND id = :id
                                """)
                .param("u", userId)
                .param("id", jobId)
                .query(
                        (rs, rowNum) -> {
                            Map<String, String> origins = readOrigins(rs.getString("field_origins"));
                            return new Job(
                                    jobId,
                                    rs.getString("raw_text"),
                                    rs.getString("source_url"),
                                    rs.getString("sanitized_text"),
                                    rs.getString("status"),
                                    rs.getString("title"),
                                    rs.getString("hiring_company"),
                                    rs.getString("poster_name"),
                                    rs.getString("poster_type"),
                                    rs.getString("district"),
                                    rs.getString("work_mode"),
                                    (Integer) rs.getObject("salary_min_hkd_monthly"),
                                    (Integer) rs.getObject("salary_max_hkd_monthly"),
                                    dateToString(rs.getDate("deadline")),
                                    rs.getString("employment_type"),
                                    rs.getString("experience_level"),
                                    origins,
                                    rs.getLong("requirements_revision"),
                                    loadSanitizations(userId, jobId),
                                    loadLanguageReqs(userId, jobId),
                                    loadWorkRights(userId, jobId),
                                    loadGraduation(userId, jobId),
                                    loadExperienceCaps(userId, jobId),
                                    loadRequirements(userId, jobId),
                                    rs.getTimestamp("created_at").toInstant(),
                                    rs.getTimestamp("updated_at").toInstant());
                        })
                .optional();
    }

    void insertJob(
            UUID userId,
            UUID jobId,
            String rawText,
            String sourceUrl,
            String sanitizedText,
            String duplicateKey,
            List<JobTextPolicy.SanitizationNotice> notices,
            JobFields applied,
            Map<String, String> fieldOrigins) {
        jdbc.sql(
                        """
                                INSERT INTO job (user_id, id, raw_text, source_url, sanitized_text, duplicate_key, status,
                                    title, hiring_company, poster_name, poster_type, district, work_mode,
                                    salary_min_hkd_monthly, salary_max_hkd_monthly, deadline, employment_type,
                                    experience_level, field_origins, requirements_revision)
                                VALUES (:u, :id, :raw, :url, :san, :dup, 'manual', :title, :hc, :pn, :pt, :dist, :wm,
                                    :smin, :smax, :dl, :et, :xl, CAST(:origins AS jsonb), 1)
                                """)
                .param("u", userId)
                .param("id", jobId)
                .param("raw", rawText)
                .param("url", sourceUrl)
                .param("san", sanitizedText)
                .param("dup", duplicateKey)
                .param("title", applied != null ? applied.title() : null)
                .param("hc", applied != null ? applied.hiringCompany() : null)
                .param("pn", applied != null ? applied.posterName() : null)
                .param("pt", applied != null ? applied.posterType() : null)
                .param("dist", applied != null ? applied.district() : null)
                .param("wm", applied != null ? applied.workMode() : null)
                .param("smin", applied != null ? applied.salaryMinHkdMonthly() : null)
                .param("smax", applied != null ? applied.salaryMaxHkdMonthly() : null)
                .param("dl", parseDate(applied != null ? applied.deadline() : null))
                .param("et", applied != null ? applied.employmentType() : null)
                .param("xl", applied != null ? applied.experienceLevel() : null)
                .param("origins", writeOrigins(fieldOrigins))
                .update();
        int pos = 0;
        if (notices != null) {
            for (var n : notices) {
                jdbc.sql(
                                """
                                        INSERT INTO job_sanitization_notice
                                        (user_id, job_id, position, start_offset, end_offset, reason)
                                        VALUES (:u, :id, :pos, :s, :e, :r)
                                        """)
                        .param("u", userId)
                        .param("id", jobId)
                        .param("pos", pos++)
                        .param("s", n.start())
                        .param("e", n.end())
                        .param("r", n.reason())
                        .update();
            }
        }
    }

    int updateScalarsAndOrigins(
            UUID userId,
            UUID jobId,
            String title,
            String hiringCompany,
            String posterName,
            String posterType,
            String district,
            String workMode,
            Integer salaryMin,
            Integer salaryMax,
            String deadline,
            String employmentType,
            String experienceLevel,
            Map<String, String> fieldOrigins,
            Long requirementsRevision) {
        var stmt = jdbc.sql(
                        """
                                UPDATE job SET title = :title, hiring_company = :hc, poster_name = :pn,
                                    poster_type = :pt, district = :dist, work_mode = :wm,
                                    salary_min_hkd_monthly = :smin, salary_max_hkd_monthly = :smax, deadline = :dl,
                                    employment_type = :et, experience_level = :xl, field_origins = CAST(:origins AS jsonb),
                                    requirements_revision = :rev, updated_at = NOW()
                                WHERE user_id = :u AND id = :id
                                """)
                .param("u", userId)
                .param("id", jobId)
                .param("title", title)
                .param("hc", hiringCompany)
                .param("pn", posterName)
                .param("pt", posterType)
                .param("dist", district)
                .param("wm", workMode)
                .param("smin", salaryMin)
                .param("smax", salaryMax)
                .param("dl", parseDate(deadline))
                .param("et", employmentType)
                .param("xl", experienceLevel)
                .param("origins", writeOrigins(fieldOrigins))
                .param("rev", requirementsRevision);
        return stmt.update();
    }

    void deleteRequirements(UUID userId, UUID jobId) {
        jdbc.sql("DELETE FROM job_requirement WHERE user_id = :u AND job_id = :id")
                .param("u", userId)
                .param("id", jobId)
                .update();
    }

    void insertRequirement(UUID userId, UUID jobId, UUID id, int position, String text, String priority) {
        jdbc.sql(
                        """
                                INSERT INTO job_requirement (user_id, job_id, id, position, text, priority, origin)
                                VALUES (:u, :jid, :id, :pos, :text, :pri, 'manual')
                                """)
                .param("u", userId)
                .param("jid", jobId)
                .param("id", id)
                .param("pos", position)
                .param("text", text)
                .param("pri", priority)
                .update();
    }

    void updateRequirement(UUID userId, UUID id, String text, String priority, int position) {
        jdbc.sql(
                        """
                                UPDATE job_requirement SET text = :text, priority = :pri, position = :pos
                                WHERE user_id = :u AND id = :id
                                """)
                .param("u", userId)
                .param("id", id)
                .param("text", text)
                .param("pri", priority)
                .param("pos", position)
                .update();
    }

    void deleteRequirementById(UUID userId, UUID id) {
        jdbc.sql("DELETE FROM job_requirement WHERE user_id = :u AND id = :id")
                .param("u", userId)
                .param("id", id)
                .update();
    }

    void deleteLanguageRequirements(UUID userId, UUID jobId) {
        jdbc.sql("DELETE FROM job_language_requirement WHERE user_id = :u AND job_id = :id")
                .param("u", userId)
                .param("id", jobId)
                .update();
    }

    void deleteWorkRightsRestrictions(UUID userId, UUID jobId) {
        jdbc.sql("DELETE FROM job_work_rights_restriction WHERE user_id = :u AND job_id = :id")
                .param("u", userId)
                .param("id", jobId)
                .update();
    }

    void deleteGraduationConditions(UUID userId, UUID jobId) {
        jdbc.sql("DELETE FROM job_graduation_condition WHERE user_id = :u AND job_id = :id")
                .param("u", userId)
                .param("id", jobId)
                .update();
    }

    void deleteExperienceCaps(UUID userId, UUID jobId) {
        jdbc.sql("DELETE FROM job_experience_cap WHERE user_id = :u AND job_id = :id")
                .param("u", userId)
                .param("id", jobId)
                .update();
    }

    void insertLanguageRequirement(
            UUID userId, UUID jobId, UUID id, int pos, String language, String level, String quoted) {
        jdbc.sql(
                        """
                                INSERT INTO job_language_requirement
                                (user_id, job_id, id, position, language, level, quoted_sentence, origin)
                                VALUES (:u, :jid, :id, :pos, :lang, :lvl, :q, 'manual')
                                """)
                .param("u", userId)
                .param("jid", jobId)
                .param("id", id)
                .param("pos", pos)
                .param("lang", language)
                .param("lvl", level)
                .param("q", quoted)
                .update();
    }

    void insertRequirementsBatch(UUID userId, UUID jobId, List<CreateJobRequest.JobRequirementInput> requirements) {
        if (requirements == null) {
            return;
        }
        int pos = 0;
        for (var r : requirements) {
            insertRequirement(userId, jobId, UUID.randomUUID(), pos++, r.text(), r.priority());
        }
    }

    void insertLanguageBatch(UUID userId, UUID jobId, List<CreateJobRequest.LanguageRequirementInput> list) {
        if (list == null) {
            return;
        }
        int pos = 0;
        for (var r : list) {
            insertLanguageRequirement(userId, jobId, UUID.randomUUID(), pos++, r.language(), r.level(), r.quotedSentence());
        }
    }

    void insertWorkRightsBatch(UUID userId, UUID jobId, List<CreateJobRequest.WorkRightsRestrictionInput> list) {
        if (list == null) {
            return;
        }
        int pos = 0;
        for (var r : list) {
            jdbc.sql(
                            """
                                    INSERT INTO job_work_rights_restriction
                                    (user_id, job_id, id, position, kind, timing, quoted_sentence, origin)
                                    VALUES (:u, :jid, :id, :pos, :kind, :timing, :q, 'manual')
                                    """)
                    .param("u", userId)
                    .param("jid", jobId)
                    .param("id", UUID.randomUUID())
                    .param("pos", pos++)
                    .param("kind", r.kind())
                    .param("timing", r.timing())
                    .param("q", r.quotedSentence())
                    .update();
        }
    }

    void insertGraduationBatch(UUID userId, UUID jobId, List<CreateJobRequest.GraduationConditionInput> list) {
        if (list == null) {
            return;
        }
        int pos = 0;
        for (var r : list) {
            jdbc.sql(
                            """
                                    INSERT INTO job_graduation_condition
                                    (user_id, job_id, id, position, accepts_expected, window_kind, relative_months,
                                     cohort_year, date_from, date_to, degree_level, reference_date, reference_event,
                                     quoted_sentence, origin)
                                    VALUES (:u, :jid, :id, :pos, :ae, :wk, :rm, :cy, :df, :dt, :dl, :rd, :re, :q, 'manual')
                                    """)
                    .param("u", userId)
                    .param("jid", jobId)
                    .param("id", UUID.randomUUID())
                    .param("pos", pos++)
                    .param("ae", Boolean.TRUE.equals(r.acceptsExpected()))
                    .param("wk", r.windowKind())
                    .param("rm", r.relativeMonths())
                    .param("cy", r.cohortYear())
                    .param("df", parseDate(r.dateFrom()))
                    .param("dt", parseDate(r.dateTo()))
                    .param("dl", r.degreeLevel())
                    .param("rd", parseDate(r.referenceDate()))
                    .param("re", r.referenceEvent())
                    .param("q", r.quotedSentence())
                    .update();
        }
    }

    void insertExperienceCapBatch(UUID userId, UUID jobId, List<CreateJobRequest.ExperienceCapInput> list) {
        if (list == null) {
            return;
        }
        int pos = 0;
        for (var r : list) {
            jdbc.sql(
                            """
                                    INSERT INTO job_experience_cap
                                    (user_id, job_id, id, position, max_months, scope, quoted_sentence, origin)
                                    VALUES (:u, :jid, :id, :pos, :mm, :scope, :q, 'manual')
                                    """)
                    .param("u", userId)
                    .param("jid", jobId)
                    .param("id", UUID.randomUUID())
                    .param("pos", pos++)
                    .param("mm", r.maxMonths())
                    .param("scope", r.scope())
                    .param("q", r.quotedSentence())
                    .update();
        }
    }

    private List<SanitizationNoticeView> loadSanitizations(UUID userId, UUID jobId) {
        return jdbc.sql(
                        """
                                SELECT start_offset, end_offset, reason FROM job_sanitization_notice
                                WHERE user_id = :u AND job_id = :id ORDER BY position
                                """)
                .param("u", userId)
                .param("id", jobId)
                .query(
                        (rs, rowNum) ->
                                new SanitizationNoticeView(
                                        rs.getInt("start_offset"), rs.getInt("end_offset"), rs.getString("reason")))
                .list();
    }

    private List<LanguageRequirementView> loadLanguageReqs(UUID userId, UUID jobId) {
        return jdbc.sql(
                        """
                                SELECT id, language, level, quoted_sentence, origin FROM job_language_requirement
                                WHERE user_id = :u AND job_id = :id ORDER BY position
                                """)
                .param("u", userId)
                .param("id", jobId)
                .query(
                        (rs, rowNum) ->
                                new LanguageRequirementView(
                                        (UUID) rs.getObject("id"),
                                        rs.getString("language"),
                                        rs.getString("level"),
                                        rs.getString("quoted_sentence"),
                                        rs.getString("origin")))
                .list();
    }

    private List<WorkRightsRestrictionView> loadWorkRights(UUID userId, UUID jobId) {
        return jdbc.sql(
                        """
                                SELECT id, kind, timing, quoted_sentence, origin FROM job_work_rights_restriction
                                WHERE user_id = :u AND job_id = :id ORDER BY position
                                """)
                .param("u", userId)
                .param("id", jobId)
                .query(
                        (rs, rowNum) ->
                                new WorkRightsRestrictionView(
                                        (UUID) rs.getObject("id"),
                                        rs.getString("kind"),
                                        rs.getString("timing"),
                                        rs.getString("quoted_sentence"),
                                        rs.getString("origin")))
                .list();
    }

    private List<GraduationConditionView> loadGraduation(UUID userId, UUID jobId) {
        return jdbc.sql(
                        """
                                SELECT id, accepts_expected, window_kind, relative_months, cohort_year, date_from, date_to,
                                       degree_level, reference_date, reference_event, quoted_sentence, origin
                                FROM job_graduation_condition
                                WHERE user_id = :u AND job_id = :id ORDER BY position
                                """)
                .param("u", userId)
                .param("id", jobId)
                .query(
                        (rs, rowNum) ->
                                new GraduationConditionView(
                                        (UUID) rs.getObject("id"),
                                        rs.getBoolean("accepts_expected"),
                                        rs.getString("window_kind"),
                                        (Integer) rs.getObject("relative_months"),
                                        (Integer) rs.getObject("cohort_year"),
                                        dateToString(rs.getDate("date_from")),
                                        dateToString(rs.getDate("date_to")),
                                        rs.getString("degree_level"),
                                        dateToString(rs.getDate("reference_date")),
                                        rs.getString("reference_event"),
                                        rs.getString("quoted_sentence"),
                                        rs.getString("origin")))
                .list();
    }

    private List<ExperienceCapView> loadExperienceCaps(UUID userId, UUID jobId) {
        return jdbc.sql(
                        """
                                SELECT id, max_months, scope, quoted_sentence, origin FROM job_experience_cap
                                WHERE user_id = :u AND job_id = :id ORDER BY position
                                """)
                .param("u", userId)
                .param("id", jobId)
                .query(
                        (rs, rowNum) ->
                                new ExperienceCapView(
                                        (UUID) rs.getObject("id"),
                                        rs.getInt("max_months"),
                                        rs.getString("scope"),
                                        rs.getString("quoted_sentence"),
                                        rs.getString("origin")))
                .list();
    }

    List<JobRequirementView> loadRequirements(UUID userId, UUID jobId) {
        return jdbc.sql(
                        """
                                SELECT id, text, priority, origin FROM job_requirement
                                WHERE user_id = :u AND job_id = :id ORDER BY position
                                """)
                .param("u", userId)
                .param("id", jobId)
                .query(
                        (rs, rowNum) ->
                                new JobRequirementView(
                                        (UUID) rs.getObject("id"),
                                        rs.getString("text"),
                                        rs.getString("priority"),
                                        rs.getString("origin")))
                .list();
    }

    private JobSummary toSummary(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new JobSummary(
                (UUID) rs.getObject("id"),
                rs.getString("title"),
                rs.getString("hiring_company"),
                rs.getString("poster_name"),
                rs.getString("poster_type"),
                rs.getString("district"),
                rs.getString("work_mode"),
                (Integer) rs.getObject("salary_min_hkd_monthly"),
                (Integer) rs.getObject("salary_max_hkd_monthly"),
                dateToString(rs.getDate("deadline")),
                rs.getString("employment_type"),
                rs.getString("experience_level"),
                rs.getString("status"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private Map<String, String> readOrigins(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (JacksonException e) {
            return Map.of();
        }
    }

    private String writeOrigins(Map<String, String> origins) {
        try {
            return objectMapper.writeValueAsString(origins != null ? origins : Map.of());
        } catch (JacksonException e) {
            return "{}";
        }
    }

    private static Date parseDate(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        return Date.valueOf(iso);
    }

    private static String dateToString(Date d) {
        return d == null ? null : d.toLocalDate().toString();
    }
}
