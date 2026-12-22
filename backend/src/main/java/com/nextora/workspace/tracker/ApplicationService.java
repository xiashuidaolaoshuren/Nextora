package com.nextora.workspace.tracker;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.ResourceNotFoundException;
import com.nextora.workspace.cv.CvService;
import com.nextora.workspace.job.JobDtos.JobSummary;
import com.nextora.workspace.job.JobService;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

import static com.nextora.workspace.tracker.ApplicationDtos.ApplicationEventView;
import static com.nextora.workspace.tracker.ApplicationDtos.ApplicationView;
import static com.nextora.workspace.tracker.ApplicationDtos.CreateApplicationRequest;

@Service
public class ApplicationService {

    private final CurrentUser currentUser;
    private final OwnerWorkGate ownerWorkGate;
    private final ApplicationRepository repository;
    private final JobService jobs;
    private final CvService cvs;

    public ApplicationService(
            CurrentUser currentUser,
            OwnerWorkGate ownerWorkGate,
            ApplicationRepository repository,
            JobService jobs,
            CvService cvs) {
        this.currentUser = currentUser;
        this.ownerWorkGate = ownerWorkGate;
        this.repository = repository;
        this.jobs = jobs;
        this.cvs = cvs;
    }

    public ApplicationView create(CreateApplicationRequest request) {
        UUID userId = currentUser.userId();
        UUID id = UUID.randomUUID();
        return ownerWorkGate.inOwnerTransaction(() -> {
            JobSummary job = jobs.summary(request.jobId()).orElseThrow(ResourceNotFoundException::new);
            UUID pin = request.submittedCvVersionId() == null ? null : cvs.getSelectableVersion(request.submittedCvVersionId());
            repository.insert(userId, id, request.jobId(), request.deadline(), request.notes(), pin);
            return repository.find(userId, id, job).orElseThrow();
        });
    }

    public ApplicationView find(UUID applicationId) {
        UUID userId = currentUser.userId();
        return ownerWorkGate.inOwnerTransaction(() -> {
            UUID jobId = repository.findJobId(userId, applicationId).orElseThrow(ResourceNotFoundException::new);
            JobSummary job = jobs.summary(jobId).orElseThrow(ResourceNotFoundException::new);
            return repository.find(userId, applicationId, job).orElseThrow(ResourceNotFoundException::new);
        });
    }

    public List<ApplicationView> list(String status, boolean descending) {
        UUID userId = currentUser.userId();
        return ownerWorkGate.inOwnerTransaction(
                () ->
                        repository.listIds(userId, status, descending).stream()
                                .map(
                                        id -> {
                                            UUID jobId = repository.findJobId(userId, id).orElseThrow();
                                            JobSummary job = jobs.summary(jobId).orElseThrow();
                                            return repository.find(userId, id, job).orElseThrow();
                                        })
                                .toList());
    }

    public ApplicationView patch(UUID applicationId, PatchApplicationRequest request) {
        UUID userId = currentUser.userId();
        return ownerWorkGate.inOwnerTransaction(() -> {
            ApplicationView current = find(applicationId);
            String deadline =
                    request.deadline().isDefined() ? request.deadline().value() : current.deadline();
            String notes = request.notes().isDefined() ? request.notes().value() : current.notes();
            UUID pin = current.submittedCvVersionId();
            if (request.submittedCvVersionId().isDefined()) {
                UUID requested = request.submittedCvVersionId().value();
                pin = requested == null ? null : cvs.getSelectableVersion(requested);
            }
            repository.updateMetadata(userId, applicationId, deadline, notes, pin);
            UUID jobId = repository.findJobId(userId, applicationId).orElseThrow();
            JobSummary job = jobs.summary(jobId).orElseThrow();
            return repository.find(userId, applicationId, job).orElseThrow();
        });
    }

    /** Purge-only delete, called inside the workspace purge transaction after its gate admits it. */
    public void deleteAllForOwner(UUID owner) {
        if (!currentUser.userId().equals(owner)) throw new ResourceNotFoundException();
        repository.deleteAll(owner);
    }

    public List<ApplicationEventView> events(UUID applicationId) {
        UUID userId = currentUser.userId();
        return ownerWorkGate.inOwnerTransaction(() -> {
            if (!repository.exists(userId, applicationId)) {
                throw new ResourceNotFoundException();
            }
            return repository.events(userId, applicationId);
        });
    }
}
