package com.nextora.workspace.cv;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.ConflictException;
import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.JsonOptional;
import com.nextora.workspace.common.api.RequestFailure;
import com.nextora.workspace.common.api.ResourceNotFoundException;
import com.nextora.workspace.common.api.ValidationFailure;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;

@Service
public class CvService implements SmartInitializingSingleton {
    private final CurrentUser currentUser;
    private final OwnerWorkGate gate;
    private final CvFileStore files;
    private final CvContentReader content;
    private final CvTextExtractor extractor;
    private final CvRepository repository;

    CvService(CurrentUser currentUser, OwnerWorkGate gate, CvRepository repository, CvFileStore files,
              @Value("${nextora.cv.scratch:${user.home}/.nextora/cv-scratch}") String scratch) {
        this.currentUser = currentUser;
        this.gate = gate;
        this.repository = repository;
        this.files = files;
        this.content = new CvContentReader(files);
        this.extractor = new CvTextExtractor(Path.of(scratch));
    }

    @Override
    public void afterSingletonsInstantiated() {
        UUID owner = currentUser.userId();
        try {
            files.reconcile(owner, (epoch, key) -> repository.referencesFile(owner, epoch, key));
            extractor.reconcileScratch();
        } catch (IOException | DataAccessException e) {
            throw new IllegalStateException("CV storage recovery could not complete");
        }
    }

    void retryParserCleanup() {
        extractor.reapStopped();
    }

    CvDtos.Available upload(MultipartFile file, String label, UUID parent) {
        if (file.isEmpty()) throw invalid("file", "BLANK");
        if (file.getSize() > CvFileStore.MAX_BYTES) throw tooLarge();
        String name = file.getOriginalFilename();
        if (name == null || name.isBlank() || name.length() > 255 || name.equals(".") || name.equals("..")
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf(':') >= 0
                || name.codePoints().anyMatch(cp -> Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT)) {
            throw invalid("file", "INVALID_FILENAME");
        }
        int dot = name.lastIndexOf('.');
        String suffix = dot > 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        if (!List.of("pdf", "doc", "docx").contains(suffix)) throw unsupported();
        UUID owner = currentUser.userId();
        long epoch = gate.inOwnerTransaction(() -> {
            if (parent != null) requireAvailable(owner, parent);
            return gate.currentEpoch();
        });
        UUID id = UUID.randomUUID();
        UUID key = files.newKey();
        try (var in = file.getInputStream(); var staged = files.stage(owner, epoch, key, in)) {
            var extraction = extractor.extract(staged.path(), suffix);
            if (extraction.format() == null) throw unsupported();
            staged.place();
            try {
                return gate.inOwnerTransaction(() -> {
                    if (gate.currentEpoch() != epoch) throw new ConflictException("CV_UPLOAD_STALE");
                    if (parent != null) requireAvailable(owner, parent);
                    return repository.insert(owner, epoch, id, key, name, label, parent, extraction);
                });
            } catch (RuntimeException e) {
                // A failed commit can have an unknown outcome. Don't unlink a committed file.
                try {
                    if (!repository.referencesFile(owner, epoch, key)) {
                        Files.deleteIfExists(files.original(owner, epoch, key));
                    }
                } catch (IOException | DataAccessException cleanup) {
                    // Startup reconciliation will retry against committed references.
                }
                if (e instanceof ResourceNotFoundException || e instanceof ConflictException) throw e;
                if (e instanceof DataAccessException
                        || e instanceof TransactionException) throw storageUnavailable();
                throw e;
            }
        } catch (CvFileStore.SizeLimit e) {
            throw tooLarge();
        } catch (IOException e) {
            throw storageUnavailable();
        }
    }

    CvDtos.Available patch(UUID id, JsonOptional<String> label, Boolean archived) {
        UUID owner = currentUser.userId();
        return gate.inOwnerTransaction(() -> {
            requireAvailable(owner, id);
            var current = (CvDtos.Available) repository.find(owner, id).orElseThrow();
            String nextLabel = label.isDefined() ? label.value() : current.label();
            String nextState = archived == null ? current.lifecycle() : archived ? "archived" : "active";
            return repository.updateMetadata(owner, id, nextLabel, nextState);
        });
    }

    CvContentReader.Download download(UUID id) {
        UUID owner = currentUser.userId();
        return content.read(owner, () -> gate.inOwnerTransaction(() -> {
            requireAvailable(owner, id);
            return content.admit(repository.file(owner, id));
        }));
    }

    boolean removeOriginalIfIdle(UUID owner, CvRepository.FileRef ref) throws IOException {
        if (content.reading(ref.key())) return false;
        files.remove(owner, ref.epoch(), ref.key());
        return true;
    }

    List<CvDtos.View> list() {
        return repository.list(currentUser.userId());
    }

    CvDtos.View find(UUID id) {
        return repository.find(currentUser.userId(), id).orElseThrow(ResourceNotFoundException::new);
    }

    void setDefault(UUID id) {
        UUID owner = currentUser.userId();
        gate.inOwnerTransaction(() -> {
            if (id != null && !"active".equals(lifecycle(owner, id))) throw new ConflictException("CV_UNAVAILABLE");
            repository.setDefault(owner, id);
            return null;
        });
    }

    public record SuggestionSource(UUID owner, long epoch, UUID cvVersionId, String text) {
        @Override public String toString() { return "SuggestionSource[redacted]"; }
    }

    /** Capture a snapshot, then invoke the caller after the gate releases. Admit again for each retry. */
    public <T> T withSuggestionAdmission(UUID id, Function<SuggestionSource, T> dispatch) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("CV suggestion admission must start outside a transaction");
        }
        UUID owner = currentUser.userId();
        var source = gate.inOwnerTransaction(() -> {
            requireAvailable(owner, id);
            String text = repository.readyText(owner, id).orElseThrow(() -> new ConflictException("CV_TEXT_UNAVAILABLE"));
            return new SuggestionSource(owner, gate.currentEpoch(), id, text);
        });
        return dispatch.apply(source);
    }

    /** Run the local write atomically with the availability check, or discard the reply. */
    public boolean publishIfAvailable(SuggestionSource source, Runnable write) {
        UUID owner = currentUser.userId();
        if (!owner.equals(source.owner())) return false;
        return gate.inOwnerTransaction(() -> {
            if (gate.currentEpoch() != source.epoch() || repository.readyText(owner, source.cvVersionId()).isEmpty()) {
                return false;
            }
            write.run();
            return true;
        });
    }

    /** Validate a new pin inside the caller's owner-guarded write. */
    public UUID getSelectableVersion(UUID id) {
        requireAvailable(currentUser.userId(), id);
        return id;
    }

    private String lifecycle(UUID owner, UUID id) {
        return repository.lifecycle(owner, id).orElseThrow(ResourceNotFoundException::new);
    }

    private void requireAvailable(UUID owner, UUID id) {
        String state = lifecycle(owner, id);
        if (!"active".equals(state) && !"archived".equals(state)) {
            throw new ConflictException("CV_UNAVAILABLE");
        }
    }

    static ValidationFailure invalid(String field, String code) {
        return new ValidationFailure(List.of(new FieldError(field, code)));
    }

    static RequestFailure unsupported() {
        return new RequestFailure(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "CV_UNSUPPORTED_FORMAT");
    }

    static RequestFailure tooLarge() {
        return new RequestFailure(HttpStatus.PAYLOAD_TOO_LARGE, "CV_TOO_LARGE");
    }

    static RequestFailure storageUnavailable() {
        return new RequestFailure(HttpStatus.SERVICE_UNAVAILABLE, "CV_STORAGE_UNAVAILABLE");
    }
}
