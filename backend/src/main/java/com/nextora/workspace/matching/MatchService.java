package com.nextora.workspace.matching;

import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.job.JobDtos.Job;
import com.nextora.workspace.job.JobDtos.JobAssessmentSnapshot;
import com.nextora.workspace.job.JobDtos.JobSummary;
import com.nextora.workspace.job.JobService;
import com.nextora.workspace.profile.ProfileDtos.Profile;
import com.nextora.workspace.profile.ProfileService;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static com.nextora.workspace.matching.MatchDtos.*;

@Service
public class MatchService {

    static final ZoneId HK_ZONE = ZoneId.of("Asia/Hong_Kong");

    private final JobService jobService;
    private final ProfileService profileService;
    private final OwnerWorkGate ownerWorkGate;
    private final Clock clock;

    public MatchService(
            JobService jobService,
            ProfileService profileService,
            OwnerWorkGate ownerWorkGate,
            Clock clock) {
        this.jobService = jobService;
        this.profileService = profileService;
        this.ownerWorkGate = ownerWorkGate;
        this.clock = clock;
    }

    public MatchView get(UUID jobId) {
        record Snapshot(Job job, Profile profile, Instant assessedAt) {}
        Snapshot snapshot = ownerWorkGate.inOwnerTransaction(() -> {
            Job job = jobService.find(jobId);
            Profile profile = profileService.get();
            return new Snapshot(job, profile, clock.instant());
        });

        LocalDate assessmentDate = snapshot.assessedAt().atZone(HK_ZONE).toLocalDate();
        Job job = snapshot.job();
        Profile profile = snapshot.profile();
        List<EligibilityCheckView> eligibility = List.of(
                EligibilityRules.evaluateWorkRights(job.workRightsRestrictions(), job.rawText(), profile),
                EligibilityRules.evaluateLanguages(job.languageRequirements(), job.rawText(), profile),
                EligibilityRules.evaluateGraduation(job.graduationConditions(), job.deadline(), job.rawText(), profile, assessmentDate),
                EligibilityRules.evaluateExperienceCaps(job.experienceCaps(), job.rawText(), profile));

        List<PreferenceComparisonView> preferences = List.of(
                PreferenceComparisons.compareDistrict(job.district(), profile),
                PreferenceComparisons.compareWorkMode(job.workMode(), profile),
                PreferenceComparisons.compareSalary(job.salaryMinHkdMonthly(), job.salaryMaxHkdMonthly(), profile),
                PreferenceComparisons.compareEmploymentType(job.employmentType(), profile),
                PreferenceComparisons.compareDesiredLevel(job.experienceLevel(), profile));

        return new MatchView(
                job.id(),
                RULES_VERSION,
                snapshot.assessedAt(),
                assessmentDate,
                eligibility,
                preferences);
    }

    public List<JobListEntry> listJobs() {
        record ListSnapshot(List<JobAssessmentSnapshot> jobs, Profile profile, Instant assessedAt) {}
        ListSnapshot snapshot = ownerWorkGate.inOwnerTransaction(() -> new ListSnapshot(
                jobService.listAssessmentSnapshots(),
                profileService.get(),
                clock.instant()));

        LocalDate assessmentDate = snapshot.assessedAt().atZone(HK_ZONE).toLocalDate();
        Profile profile = snapshot.profile();
        return snapshot.jobs().stream()
                .map(j -> toListEntry(j, profile, assessmentDate))
                .toList();
    }

    private static JobListEntry toListEntry(
            JobAssessmentSnapshot j, Profile profile, LocalDate assessmentDate) {
        JobSummary s = j.summary();
        List<EligibilityCheckView> checks = List.of(
                EligibilityRules.evaluateWorkRights(j.workRightsRestrictions(), j.rawText(), profile),
                EligibilityRules.evaluateLanguages(j.languageRequirements(), j.rawText(), profile),
                EligibilityRules.evaluateGraduation(j.graduationConditions(), s.deadline(), j.rawText(), profile, assessmentDate),
                EligibilityRules.evaluateExperienceCaps(j.experienceCaps(), j.rawText(), profile));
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
                new EligibilitySummaryView(conflicts, unknowns, RULES_VERSION, assessmentDate));
    }
}
