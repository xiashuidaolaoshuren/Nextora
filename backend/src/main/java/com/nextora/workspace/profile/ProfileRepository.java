package com.nextora.workspace.profile;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.nextora.workspace.profile.ProfileDtos.*;

@Repository
public class ProfileRepository {

    private final JdbcClient jdbc;

    public ProfileRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Profile> find(UUID userId) {
        return jdbc.sql(
                        """
                                SELECT hong_kong_permanent_resident, work_permission, sponsorship_to_start, visa_status,
                                       permission_valid_until, restriction_notes, full_time_experience_months,
                                       salary_floor_hkd_monthly, desired_level, updated_at
                                FROM candidate_profile WHERE user_id = :u
                                """)
                .param("u", userId)
                .query(
                        (rs, rowNum) ->
                                new Profile(
                                        (Boolean) rs.getObject("hong_kong_permanent_resident"),
                                        rs.getString("work_permission"),
                                        (Boolean) rs.getObject("sponsorship_to_start"),
                                        rs.getString("visa_status"),
                                        dateToString(rs.getDate("permission_valid_until")),
                                        rs.getString("restriction_notes"),
                                        loadGraduationDates(userId),
                                        (Integer) rs.getObject("full_time_experience_months"),
                                        loadLanguages(userId),
                                        loadDistricts(userId),
                                        loadWorkModes(userId),
                                        loadEmploymentTypes(userId),
                                        loadTargetRoles(userId),
                                        rs.getString("desired_level"),
                                        (Integer) rs.getObject("salary_floor_hkd_monthly"),
                                        rs.getTimestamp("updated_at").toInstant()))
                .optional();
    }

    void upsert(UUID userId, Profile p) {
        jdbc.sql(
                        """
                                INSERT INTO candidate_profile
                                (user_id, hong_kong_permanent_resident, work_permission, sponsorship_to_start, visa_status,
                                 permission_valid_until, restriction_notes, full_time_experience_months,
                                 salary_floor_hkd_monthly, desired_level)
                                VALUES (:u, :pr, :wp, :sts, :visa, :valid, :restr, :months, :floor, :level)
                                ON CONFLICT (user_id) DO UPDATE SET
                                    hong_kong_permanent_resident = EXCLUDED.hong_kong_permanent_resident,
                                    work_permission = EXCLUDED.work_permission,
                                    sponsorship_to_start = EXCLUDED.sponsorship_to_start,
                                    visa_status = EXCLUDED.visa_status,
                                    permission_valid_until = EXCLUDED.permission_valid_until,
                                    restriction_notes = EXCLUDED.restriction_notes,
                                    full_time_experience_months = EXCLUDED.full_time_experience_months,
                                    salary_floor_hkd_monthly = EXCLUDED.salary_floor_hkd_monthly,
                                    desired_level = EXCLUDED.desired_level,
                                    updated_at = NOW()
                                """)
                .param("u", userId)
                .param("pr", p.hongKongPermanentResident())
                .param("wp", p.workPermission())
                .param("sts", p.sponsorshipToStart())
                .param("visa", p.visaStatus())
                .param("valid", parseDate(p.permissionValidUntil()))
                .param("restr", p.restrictionNotes())
                .param("months", p.fullTimeExperienceMonths())
                .param("floor", p.salaryFloorHkdMonthly())
                .param("level", p.desiredLevel())
                .update();
    }

    void deleteGraduationDates(UUID userId) {
        jdbc.sql("DELETE FROM candidate_education_entry WHERE user_id = :u")
                .param("u", userId)
                .update();
    }

    void insertGraduationDates(UUID userId, List<PatchProfileRequest.GraduationDateInput> entries) {
        int pos = 0;
        for (var e : entries) {
            jdbc.sql(
                            """
                                    INSERT INTO candidate_education_entry
                                    (user_id, position, degree_level, status, grad_year, grad_month, grad_day)
                                    VALUES (:u, :pos, :level, :status, :year, :month, :day)
                                    """)
                    .param("u", userId)
                    .param("pos", pos++)
                    .param("level", e.degreeLevel())
                    .param("status", e.status())
                    .param("year", e.year())
                    .param("month", e.month())
                    .param("day", e.day())
                    .update();
        }
    }

    void deleteLanguages(UUID userId) {
        jdbc.sql("DELETE FROM candidate_language WHERE user_id = :u")
                .param("u", userId)
                .update();
    }

    void insertLanguages(UUID userId, List<PatchProfileRequest.LanguageAbilityInput> entries) {
        int pos = 0;
        for (var e : entries) {
            jdbc.sql(
                            """
                                    INSERT INTO candidate_language (user_id, position, language, level)
                                    VALUES (:u, :pos, :lang, :lvl)
                                    """)
                    .param("u", userId)
                    .param("pos", pos++)
                    .param("lang", e.language())
                    .param("lvl", e.level())
                    .update();
        }
    }

    void deletePreferredDistricts(UUID userId) {
        deleteTextChild("candidate_preferred_district", userId);
    }

    void insertPreferredDistricts(UUID userId, List<String> values) {
        insertTextChild("candidate_preferred_district", "district", userId, values);
    }

    void deleteWorkModes(UUID userId) {
        deleteTextChild("candidate_work_mode", userId);
    }

    void insertWorkModes(UUID userId, List<String> values) {
        insertTextChild("candidate_work_mode", "work_mode", userId, values);
    }

    void deletePreferredEmploymentTypes(UUID userId) {
        deleteTextChild("candidate_preferred_employment_type", userId);
    }

    void insertPreferredEmploymentTypes(UUID userId, List<String> values) {
        insertTextChild("candidate_preferred_employment_type", "employment_type", userId, values);
    }

    void deleteTargetRoles(UUID userId) {
        deleteTextChild("candidate_target_role", userId);
    }

    void insertTargetRoles(UUID userId, List<String> values) {
        insertTextChild("candidate_target_role", "role", userId, values);
    }

    private void deleteTextChild(String table, UUID userId) {
        jdbc.sql("DELETE FROM " + table + " WHERE user_id = :u")
                .param("u", userId)
                .update();
    }

    private void insertTextChild(String table, String column, UUID userId, List<String> values) {
        int pos = 0;
        for (String value : values) {
            jdbc.sql(
                            "INSERT INTO " + table + " (user_id, position, " + column + ")"
                                    + " VALUES (:u, :pos, :value)")
                    .param("u", userId)
                    .param("pos", pos++)
                    .param("value", value)
                    .update();
        }
    }

    List<GraduationDateView> loadGraduationDates(UUID userId) {
        return jdbc.sql(
                        """
                                SELECT degree_level, status, grad_year, grad_month, grad_day
                                FROM candidate_education_entry
                                WHERE user_id = :u ORDER BY position
                                """)
                .param("u", userId)
                .query(
                        (rs, rowNum) ->
                                new GraduationDateView(
                                        rs.getString("degree_level"),
                                        rs.getString("status"),
                                        rs.getInt("grad_year"),
                                        rs.getInt("grad_month"),
                                        (Integer) rs.getObject("grad_day")))
                .list();
    }

    List<LanguageAbilityView> loadLanguages(UUID userId) {
        return jdbc.sql(
                        """
                                SELECT language, level FROM candidate_language
                                WHERE user_id = :u ORDER BY position
                                """)
                .param("u", userId)
                .query((rs, rowNum) -> new LanguageAbilityView(rs.getString("language"), rs.getString("level")))
                .list();
    }

    List<String> loadDistricts(UUID userId) {
        return textColumn(userId, "SELECT district FROM candidate_preferred_district");
    }

    List<String> loadWorkModes(UUID userId) {
        return textColumn(userId, "SELECT work_mode FROM candidate_work_mode");
    }

    List<String> loadEmploymentTypes(UUID userId) {
        return textColumn(userId, "SELECT employment_type FROM candidate_preferred_employment_type");
    }

    List<String> loadTargetRoles(UUID userId) {
        return textColumn(userId, "SELECT role FROM candidate_target_role");
    }

    private List<String> textColumn(UUID userId, String select) {
        return jdbc.sql(select + " WHERE user_id = :u ORDER BY position")
                .param("u", userId)
                .query(String.class)
                .list();
    }

    void deleteAll(UUID userId) {
        jdbc.sql("DELETE FROM candidate_profile WHERE user_id = :u").param("u", userId).update();
    }

    private static String dateToString(Date d) {
        return d == null ? null : d.toLocalDate().toString();
    }

    private static Date parseDate(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        return Date.valueOf(iso);
    }
}
