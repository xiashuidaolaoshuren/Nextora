package com.nextora.workspace.profile;

import java.util.Map;

/**
 * Published situation statements and the exact work-rights facts each one states outright.
 * A null fact in a row is untouched by that statement; nothing is ever inferred or cleared.
 */
final class WorkRightsStatements {

    record Facts(Boolean hongKongPermanentResident, String workPermission, Boolean sponsorshipToStart) {}

    static final String HK_PERMANENT_RESIDENT = "hk_permanent_resident";
    static final String NON_RESIDENT_WITH_WORK_PERMISSION = "non_resident_with_work_permission";
    static final String NON_RESIDENT_NEEDS_SPONSORSHIP = "non_resident_needs_sponsorship";
    static final String OTHER_OR_NOT_SURE = "other_or_not_sure";

    private static final Map<String, Facts> TABLE = Map.of(
            HK_PERMANENT_RESIDENT, new Facts(true, "yes", false),
            NON_RESIDENT_WITH_WORK_PERMISSION, new Facts(false, "yes", false),
            NON_RESIDENT_NEEDS_SPONSORSHIP, new Facts(false, null, true),
            OTHER_OR_NOT_SURE, new Facts(null, null, null));

    private WorkRightsStatements() {}

    static Facts factsFor(String statementId) {
        return statementId == null ? null : TABLE.get(statementId);
    }
}
