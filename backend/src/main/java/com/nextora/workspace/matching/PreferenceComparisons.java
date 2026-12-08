package com.nextora.workspace.matching;

import com.nextora.workspace.profile.ProfileDtos.Profile;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.nextora.workspace.matching.MatchDtos.PreferenceComparisonView;

final class PreferenceComparisons {

    private static final Map<String, String> DISTRICT_ALIASES = Map.ofEntries(
            Map.entry("central", "central"),
            Map.entry("中環", "central"),
            Map.entry("中环", "central"),
            Map.entry("admiralty", "admiralty"),
            Map.entry("金鐘", "admiralty"),
            Map.entry("金钟", "admiralty"),
            Map.entry("wan chai", "wan_chai"),
            Map.entry("wanchai", "wan_chai"),
            Map.entry("灣仔", "wan_chai"),
            Map.entry("湾仔", "wan_chai"),
            Map.entry("causeway bay", "causeway_bay"),
            Map.entry("銅鑼灣", "causeway_bay"),
            Map.entry("铜锣湾", "causeway_bay"),
            Map.entry("quarry bay", "quarry_bay"),
            Map.entry("鰂魚涌", "quarry_bay"),
            Map.entry("鲗鱼涌", "quarry_bay"),
            Map.entry("tsim sha tsui", "tsim_sha_tsui"),
            Map.entry("tst", "tsim_sha_tsui"),
            Map.entry("尖沙咀", "tsim_sha_tsui"),
            Map.entry("mong kok", "mong_kok"),
            Map.entry("mongkok", "mong_kok"),
            Map.entry("旺角", "mong_kok"),
            Map.entry("kwun tong", "kwun_tong"),
            Map.entry("觀塘", "kwun_tong"),
            Map.entry("观塘", "kwun_tong"),
            Map.entry("sha tin", "sha_tin"),
            Map.entry("shatin", "sha_tin"),
            Map.entry("沙田", "sha_tin"),
            Map.entry("tsuen wan", "tsuen_wan"),
            Map.entry("荃灣", "tsuen_wan"),
            Map.entry("荃湾", "tsuen_wan"),
            Map.entry("kwai chung", "kwai_chung"),
            Map.entry("葵涌", "kwai_chung"),
            Map.entry("cyberport", "cyberport"),
            Map.entry("數碼港", "cyberport"),
            Map.entry("数码港", "cyberport"));

    private PreferenceComparisons() {}

    static PreferenceComparisonView compareDistrict(String jobDistrict, Profile profile) {
        List<String> preferred = profile.preferredDistricts() == null ? List.of() : profile.preferredDistricts();
        if (jobDistrict == null || jobDistrict.isBlank()) {
            return new PreferenceComparisonView("district", "unknown", "JOB_VALUE_MISSING", "preferredDistricts", null, preferred.isEmpty() ? null : preferred);
        }
        if (preferred.isEmpty()) {
            return new PreferenceComparisonView("district", "unknown", "PROFILE_PREFERENCE_MISSING", "preferredDistricts", jobDistrict, null);
        }
        String normJob = normalizeDistrict(jobDistrict);
        if (normJob == null) {
            return new PreferenceComparisonView("district", "unknown", "UNRECOGNIZED_DISTRICT", "preferredDistricts", jobDistrict, preferred);
        }
        boolean anyUnrecognizedPref = false;
        List<String> normPrefs = new ArrayList<>();
        for (String p : preferred) {
            String np = normalizeDistrict(p);
            if (np == null) {
                anyUnrecognizedPref = true;
            } else {
                normPrefs.add(np);
                if (np.equals(normJob)) {
                    return new PreferenceComparisonView("district", "match", "PREFERENCE_MATCH", "preferredDistricts", jobDistrict, preferred);
                }
            }
        }
        if (anyUnrecognizedPref) {
            return new PreferenceComparisonView("district", "unknown", "UNRECOGNIZED_DISTRICT", "preferredDistricts", jobDistrict, preferred);
        }
        return new PreferenceComparisonView("district", "mismatch", "PREFERENCE_MISMATCH", "preferredDistricts", jobDistrict, preferred);
    }

    private static String normalizeDistrict(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return DISTRICT_ALIASES.get(raw.trim().toLowerCase(Locale.ROOT));
    }

    static PreferenceComparisonView compareWorkMode(String jobWorkMode, Profile profile) {
        return compareInList("work_mode", "workModes", jobWorkMode, profile.workModes());
    }

    static PreferenceComparisonView compareEmploymentType(String jobEmploymentType, Profile profile) {
        return compareInList("employment_type", "preferredEmploymentTypes", jobEmploymentType, profile.preferredEmploymentTypes());
    }

    static PreferenceComparisonView compareDesiredLevel(String jobExperienceLevel, Profile profile) {
        String desired = profile.desiredLevel();
        if (jobExperienceLevel == null || jobExperienceLevel.isBlank()) {
            return new PreferenceComparisonView("desired_level", "unknown", "JOB_VALUE_MISSING", "desiredLevel", null, desired);
        }
        if (desired == null || desired.isBlank()) {
            return new PreferenceComparisonView("desired_level", "unknown", "PROFILE_PREFERENCE_MISSING", "desiredLevel", jobExperienceLevel, null);
        }
        if (jobExperienceLevel.equals(desired)) {
            return new PreferenceComparisonView("desired_level", "match", "PREFERENCE_MATCH", "desiredLevel", jobExperienceLevel, desired);
        }
        return new PreferenceComparisonView("desired_level", "mismatch", "PREFERENCE_MISMATCH", "desiredLevel", jobExperienceLevel, desired);
    }

    private static PreferenceComparisonView compareInList(
            String dimension, String profileField, String jobValue, List<String> profileValues) {
        List<String> list = profileValues == null ? List.of() : profileValues;
        if (jobValue == null || jobValue.isBlank()) {
            return new PreferenceComparisonView(dimension, "unknown", "JOB_VALUE_MISSING", profileField, null, list.isEmpty() ? null : list);
        }
        if (list.isEmpty()) {
            return new PreferenceComparisonView(dimension, "unknown", "PROFILE_PREFERENCE_MISSING", profileField, jobValue, null);
        }
        if (list.contains(jobValue)) {
            return new PreferenceComparisonView(dimension, "match", "PREFERENCE_MATCH", profileField, jobValue, list);
        }
        return new PreferenceComparisonView(dimension, "mismatch", "PREFERENCE_MISMATCH", profileField, jobValue, list);
    }

    static PreferenceComparisonView compareSalary(Integer min, Integer max, Profile profile) {
        Integer floor = profile.salaryFloorHkdMonthly();
        if (min == null && max == null) {
            return new PreferenceComparisonView("salary", "unknown", "JOB_VALUE_MISSING", "salaryFloorHkdMonthly", null, floor);
        }
        if (min == null || max == null) {
            Map<String, Integer> partial = min != null ? Map.of("min", min) : Map.of("max", max);
            return new PreferenceComparisonView("salary", "unknown", "INCOMPLETE_SALARY_RANGE", "salaryFloorHkdMonthly", partial, floor);
        }
        Map<String, Integer> jobRange = Map.of("min", min, "max", max);
        if (floor == null) {
            return new PreferenceComparisonView("salary", "unknown", "PROFILE_PREFERENCE_MISSING", "salaryFloorHkdMonthly", jobRange, null);
        }
        if (min >= floor) {
            return new PreferenceComparisonView("salary", "match", "PREFERENCE_MATCH", "salaryFloorHkdMonthly", jobRange, floor);
        }
        if (max < floor) {
            return new PreferenceComparisonView("salary", "mismatch", "PREFERENCE_MISMATCH", "salaryFloorHkdMonthly", jobRange, floor);
        }
        return new PreferenceComparisonView("salary", "unknown", "SALARY_RANGE_STRADDLES_FLOOR", "salaryFloorHkdMonthly", jobRange, floor);
    }
}
