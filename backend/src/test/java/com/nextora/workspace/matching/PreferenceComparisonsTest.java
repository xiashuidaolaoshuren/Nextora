package com.nextora.workspace.matching;

import com.nextora.workspace.profile.ProfileDtos.GraduationDateView;
import com.nextora.workspace.profile.ProfileDtos.Profile;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PreferenceComparisonsTest {

    @Test
    void categoricalPreferencesCompareWithoutGeographicOrLevelInference() {
        var prof = new Profile(
                null, null, null, null, null, null,
                List.of(new GraduationDateView("bachelor", "completed", 2025, 6, 1)),
                36,
                List.of(),
                List.of("Central", "Kwun Tong"),
                List.of("hybrid", "remote"),
                List.of("full_time"),
                List.of("Software Engineer"),
                "junior",
                null,
                null);

        // District EN/ZH alias match, mismatch, and unrecognized -> unknown
        assertThat(PreferenceComparisons.compareDistrict("中環", prof).status()).isEqualTo("match");
        assertThat(PreferenceComparisons.compareDistrict("Wan Chai", prof).status()).isEqualTo("mismatch");
        assertThat(PreferenceComparisons.compareDistrict("Hong Kong Island", prof).status()).isEqualTo("unknown");

        var profWithUnrecognized = new Profile(
                null, null, null, null, null, null, List.of(), null, List.of(),
                List.of("Central", "Tai Koo Shing"),
                List.of(), List.of(), List.of(), null, null, null);
        assertThat(PreferenceComparisons.compareDistrict("Wan Chai", profWithUnrecognized).status()).isEqualTo("unknown");

        // Work mode
        assertThat(PreferenceComparisons.compareWorkMode("hybrid", prof).status()).isEqualTo("match");
        assertThat(PreferenceComparisons.compareWorkMode("onsite", prof).status()).isEqualTo("mismatch");
        assertThat(PreferenceComparisons.compareWorkMode(null, prof).status()).isEqualTo("unknown");

        // Employment type
        assertThat(PreferenceComparisons.compareEmploymentType("full_time", prof).status()).isEqualTo("match");
        assertThat(PreferenceComparisons.compareEmploymentType("contract", prof).status()).isEqualTo("mismatch");

        // Desired level (never inferred from graduation/experience when null)
        assertThat(PreferenceComparisons.compareDesiredLevel("junior", prof).status()).isEqualTo("match");
        assertThat(PreferenceComparisons.compareDesiredLevel("senior", prof).status()).isEqualTo("mismatch");

        var profNoDesiredLevel = new Profile(
                null, null, null, null, null, null,
                List.of(new GraduationDateView("bachelor", "completed", 2025, 6, 1)),
                36,
                List.of(), List.of(), List.of(), List.of(), List.of(), null, null, null);
        assertThat(PreferenceComparisons.compareDesiredLevel("entry", profNoDesiredLevel).status()).isEqualTo("unknown");
    }

    @Test
    void salaryFloorComparisonHandlesBoundsStraddlingAndIncompleteRanges() {
        var prof = new Profile(
                null, null, null, null, null, null, List.of(), null,
                List.of(), List.of(), List.of(), List.of(), List.of(), null, 25000, null);

        // Exact equal floor -> match
        assertThat(PreferenceComparisons.compareSalary(25000, 25000, prof).status()).isEqualTo("match");
        // Min above floor -> match
        assertThat(PreferenceComparisons.compareSalary(26000, 32000, prof).status()).isEqualTo("match");
        // Max below floor -> mismatch
        assertThat(PreferenceComparisons.compareSalary(18000, 24000, prof).status()).isEqualTo("mismatch");
        // Max equals floor, min below -> straddling -> unknown
        assertThat(PreferenceComparisons.compareSalary(20000, 25000, prof).status()).isEqualTo("unknown");
        // Straddling -> unknown
        assertThat(PreferenceComparisons.compareSalary(20000, 30000, prof).status()).isEqualTo("unknown");
        // Incomplete (min only or max only) -> unknown
        assertThat(PreferenceComparisons.compareSalary(26000, null, prof).status()).isEqualTo("unknown");
        assertThat(PreferenceComparisons.compareSalary(null, 24000, prof).status()).isEqualTo("unknown");

        // Missing profile floor -> unknown
        var noFloor = new Profile(
                null, null, null, null, null, null, List.of(), null,
                List.of(), List.of(), List.of(), List.of(), List.of(), null, null, null);
        assertThat(PreferenceComparisons.compareSalary(30000, 35000, noFloor).status()).isEqualTo("unknown");
    }
}
