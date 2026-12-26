package com.nextora.workspace.workspace;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.cv.CvExportMetadata;
import com.nextora.workspace.cv.CvExportSnapshot;
import com.nextora.workspace.cv.CvService;
import com.nextora.workspace.evidence.EvidenceDtos;
import com.nextora.workspace.evidence.EvidenceService;
import com.nextora.workspace.job.JobDtos;
import com.nextora.workspace.job.JobService;
import com.nextora.workspace.llm.LlmCallLog;
import com.nextora.workspace.llm.LlmGateway;
import com.nextora.workspace.matching.MatchService;
import com.nextora.workspace.matching.MatchDtos;
import com.nextora.workspace.profile.ProfileDtos;
import com.nextora.workspace.profile.ProfileService;
import com.nextora.workspace.tracker.ApplicationDtos;
import com.nextora.workspace.tracker.ApplicationService;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Captures one immutable, owner-scoped portable export. It does not provide restore or import. */
@Service
public class WorkspaceExportService {
    public record Entry(String name, byte[] bytes) {}

    public record PreparedExport(
            UUID owner,
            long generation,
            Instant exportedAt,
            CvExportSnapshot cvSnapshot,
            List<Entry> entries) {}

    public record Resource(String name, String entry) {}

    public record Manifest(
            int formatVersion,
            Instant exportedAt,
            List<Resource> resources,
            Map<UUID, String> cvFiles) {}

    public record ApplicationHistory(
            UUID applicationId,
            List<ApplicationDtos.ApplicationEventView> events) {}

    private final CurrentUser currentUser;
    private final OwnerWorkGate gate;
    private final ObjectMapper json;
    private final Clock clock;
    private final ProfileService profiles;
    private final JobService jobs;
    private final ApplicationService applications;
    private final EvidenceService evidence;
    private final MatchService matches;
    private final LlmGateway gateway;
    private final CvService cvs;

    public WorkspaceExportService(
            CurrentUser currentUser,
            OwnerWorkGate gate,
            ObjectMapper json,
            Clock clock,
            ProfileService profiles,
            JobService jobs,
            ApplicationService applications,
            EvidenceService evidence,
            MatchService matches,
            LlmGateway gateway,
            CvService cvs) {
        this.currentUser = currentUser;
        this.gate = gate;
        this.json = json;
        this.clock = clock;
        this.profiles = profiles;
        this.jobs = jobs;
        this.applications = applications;
        this.evidence = evidence;
        this.matches = matches;
        this.gateway = gateway;
        this.cvs = cvs;
    }

    public PreparedExport prepare() {
        UUID owner = currentUser.userId();
        return gate.inOwnerTransaction(() -> {
            long generation = gate.currentEpoch();
            Instant exportedAt = clock.instant();
            CvExportSnapshot cvSnapshot = cvs.beginExport(owner, generation);
            try {
                ProfileDtos.Profile profile = profiles.get();
                List<JobDtos.Job> ownJobs = jobs.exportAll();
                List<ApplicationDtos.ApplicationView> ownApplications = applications.list(null, false);
                List<ApplicationHistory> histories = ownApplications.stream()
                        .map(application -> new ApplicationHistory(
                                application.id(), applications.events(application.id())))
                        .toList();
                List<EvidenceDtos.Item> ownEvidence = evidence.list();
                var presence = evidence.confirmedPresence();
                List<MatchDtos.MatchView> ownMatches = ownJobs.stream()
                        .map(job -> matches.forExport(job, profile, presence, exportedAt))
                        .toList();
                List<LlmCallLog> calls = gateway.callLog();

                List<Entry> entries = new ArrayList<>();
                entries.add(entry("profile.json", profile));
                entries.add(entry("jobs.json", ownJobs));
                entries.add(entry("applications.json", ownApplications));
                entries.add(entry("application-events.json", histories));
                entries.add(entry("evidence.json", ownEvidence));
                entries.add(entry("matches.json", ownMatches));
                entries.add(entry("cv-versions.json", cvSnapshot.versions()));
                entries.add(entry("model-calls.json", calls));

                Map<UUID, String> cvFiles = new LinkedHashMap<>();
                for (CvExportMetadata version : cvSnapshot.versions()) {
                    if (version.fileEntry() != null) cvFiles.put(version.id(), version.fileEntry());
                }
                List<Resource> resources = List.of(
                        new Resource("profile", "profile.json"),
                        new Resource("jobs", "jobs.json"),
                        new Resource("applications", "applications.json"),
                        new Resource("application-events", "application-events.json"),
                        new Resource("evidence", "evidence.json"),
                        new Resource("matches", "matches.json"),
                        new Resource("cv-versions", "cv-versions.json"),
                        new Resource("model-calls", "model-calls.json"));
                byte[] manifest = bytes(new Manifest(1, exportedAt, resources, cvFiles));
                List<Entry> withManifest = new ArrayList<>(entries.size() + 1);
                withManifest.add(new Entry("manifest.json", manifest));
                withManifest.addAll(entries);
                return new PreparedExport(owner, generation, exportedAt, cvSnapshot, List.copyOf(withManifest));
            } catch (RuntimeException e) {
                cvSnapshot.close();
                throw e;
            }
        });
    }

    private Entry entry(String name, Object value) {
        return new Entry(name, bytes(value));
    }

    private byte[] bytes(Object value) {
        try {
            return json.writeValueAsBytes(value);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Portable export JSON could not be encoded");
        }
    }
}
