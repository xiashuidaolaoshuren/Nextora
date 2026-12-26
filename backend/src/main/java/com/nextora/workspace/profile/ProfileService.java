package com.nextora.workspace.profile;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.ResourceNotFoundException;
import com.nextora.workspace.common.api.JsonOptional;
import com.nextora.workspace.common.api.ValidationFailure;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static com.nextora.workspace.profile.ProfileDtos.*;

@Service
public class ProfileService {

    private final CurrentUser currentUser;
    private final OwnerWorkGate ownerWorkGate;
    private final ProfileRepository repository;

    public ProfileService(CurrentUser currentUser, OwnerWorkGate ownerWorkGate, ProfileRepository repository) {
        this.currentUser = currentUser;
        this.ownerWorkGate = ownerWorkGate;
        this.repository = repository;
    }

    public Profile get() {
        return ownerWorkGate.inOwnerTransaction(
                () -> repository.find(currentUser.userId()).orElseGet(ProfileService::emptyProfile));
    }

    public void deleteAllForOwner(UUID owner) {
        if (!currentUser.userId().equals(owner)) throw new ResourceNotFoundException();
        repository.deleteAll(owner);
    }

    public Profile patch(PatchProfileRequest request) {
        UUID userId = currentUser.userId();
        return ownerWorkGate.inOwnerTransaction(() -> {
            ProfileFieldValidator.validate(request);
            Profile current = repository.find(userId).orElseGet(ProfileService::emptyProfile);
            Profile merged = new Profile(
                    merge(request.hongKongPermanentResident(), current.hongKongPermanentResident()),
                    merge(request.workPermission(), current.workPermission()),
                    merge(request.sponsorshipToStart(), current.sponsorshipToStart()),
                    merge(request.visaStatus(), current.visaStatus()),
                    merge(request.permissionValidUntil(), current.permissionValidUntil()),
                    merge(request.restrictionNotes(), current.restrictionNotes()),
                    current.graduationDates(),
                    merge(request.fullTimeExperienceMonths(), current.fullTimeExperienceMonths()),
                    current.languages(),
                    current.preferredDistricts(),
                    current.workModes(),
                    current.preferredEmploymentTypes(),
                    current.targetRoles(),
                    merge(request.desiredLevel(), current.desiredLevel()),
                    merge(request.salaryFloorHkdMonthly(), current.salaryFloorHkdMonthly()),
                    current.updatedAt());
            repository.upsert(userId, merged);
            applyGraduationDates(userId, request.graduationDates());
            applyLanguages(userId, request.languages());
            applyList(userId, request.preferredDistricts(), repository::deletePreferredDistricts, repository::insertPreferredDistricts);
            applyList(userId, request.workModes(), repository::deleteWorkModes, repository::insertWorkModes);
            applyList(userId, request.preferredEmploymentTypes(), repository::deletePreferredEmploymentTypes, repository::insertPreferredEmploymentTypes);
            applyList(userId, request.targetRoles(), repository::deleteTargetRoles, repository::insertTargetRoles);
            return repository.find(userId).orElseGet(ProfileService::emptyProfile);
        });
    }

    public Profile applyWorkRightsStatement(String statementId) {
        WorkRightsStatements.Facts facts = WorkRightsStatements.factsFor(statementId);
        if (facts == null) {
            throw new ValidationFailure(List.of(new FieldError("statementId", "UNSUPPORTED_VALUE")));
        }
        UUID userId = currentUser.userId();
        return ownerWorkGate.inOwnerTransaction(() -> {
            Profile current = repository.find(userId).orElseGet(ProfileService::emptyProfile);
            Profile merged = new Profile(
                    statementValue(facts.hongKongPermanentResident(), current.hongKongPermanentResident()),
                    statementValue(facts.workPermission(), current.workPermission()),
                    statementValue(facts.sponsorshipToStart(), current.sponsorshipToStart()),
                    current.visaStatus(),
                    current.permissionValidUntil(),
                    current.restrictionNotes(),
                    current.graduationDates(),
                    current.fullTimeExperienceMonths(),
                    current.languages(),
                    current.preferredDistricts(),
                    current.workModes(),
                    current.preferredEmploymentTypes(),
                    current.targetRoles(),
                    current.desiredLevel(),
                    current.salaryFloorHkdMonthly(),
                    current.updatedAt());
            repository.upsert(userId, merged);
            return repository.find(userId).orElseGet(ProfileService::emptyProfile);
        });
    }

    private static <T> T statementValue(T stated, T current) {
        return stated != null ? stated : current;
    }

    private void applyList(
            UUID userId,
            JsonOptional<List<String>> patch,
            Consumer<UUID> delete,
            BiConsumer<UUID, List<String>> insert) {
        if (!patch.isDefined()) {
            return;
        }
        delete.accept(userId);
        if (patch.value() != null) {
            insert.accept(userId, patch.value());
        }
    }

    private void applyLanguages(UUID userId, JsonOptional<List<PatchProfileRequest.LanguageAbilityInput>> patch) {
        if (!patch.isDefined()) {
            return;
        }
        repository.deleteLanguages(userId);
        if (patch.value() != null) {
            repository.insertLanguages(userId, patch.value());
        }
    }

    private void applyGraduationDates(
            UUID userId, JsonOptional<List<PatchProfileRequest.GraduationDateInput>> patch) {
        if (!patch.isDefined()) {
            return;
        }
        repository.deleteGraduationDates(userId);
        if (patch.value() != null) {
            repository.insertGraduationDates(userId, patch.value());
        }
    }

    private static <T> T merge(JsonOptional<T> opt, T current) {
        if (!opt.isDefined()) {
            return current;
        }
        return opt.value();
    }

    static Profile emptyProfile() {
        return new Profile(
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                null,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null,
                null,
                null);
    }
}
