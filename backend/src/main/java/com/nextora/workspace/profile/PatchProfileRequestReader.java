package com.nextora.workspace.profile;

import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.JsonOptional;
import com.nextora.workspace.common.api.ValidationFailure;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class PatchProfileRequestReader {

    private static final Set<String> ALLOWED = Set.of(
            "hongKongPermanentResident",
            "workPermission",
            "sponsorshipToStart",
            "visaStatus",
            "permissionValidUntil",
            "restrictionNotes",
            "graduationDates",
            "fullTimeExperienceMonths",
            "languages",
            "preferredDistricts",
            "workModes",
            "preferredEmploymentTypes",
            "targetRoles",
            "salaryFloorHkdMonthly",
            "desiredLevel");

    private PatchProfileRequestReader() {}

    static PatchProfileRequest read(byte[] body, ObjectMapper mapper) {
        if (body == null || body.length == 0) {
            return new PatchProfileRequest(
                    null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        }
        JsonNode root = mapper.readTree(body);
        List<FieldError> errors = new ArrayList<>();
        root.propertyNames().forEach(
                name -> {
                    if (!ALLOWED.contains(name)) {
                        errors.add(new FieldError(name, "READ_ONLY"));
                    }
                });
        if (!errors.isEmpty()) {
            throw new ValidationFailure(errors);
        }
        return new PatchProfileRequest(
                booleanOpt(root, "hongKongPermanentResident"),
                textOpt(root, "workPermission"),
                booleanOpt(root, "sponsorshipToStart"),
                textOpt(root, "visaStatus"),
                textOpt(root, "permissionValidUntil"),
                textOpt(root, "restrictionNotes"),
                readGraduationDates(root.get("graduationDates")),
                intOpt(root, "fullTimeExperienceMonths"),
                readLanguages(root.get("languages")),
                readTextList(root.get("preferredDistricts")),
                readTextList(root.get("workModes")),
                readTextList(root.get("preferredEmploymentTypes")),
                readTextList(root.get("targetRoles")),
                intOpt(root, "salaryFloorHkdMonthly"),
                textOpt(root, "desiredLevel"));
    }

    private static JsonOptional<List<String>> readTextList(JsonNode node) {
        if (node == null || node.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (node.isNull()) {
            return JsonOptional.ofNull();
        }
        List<String> list = new ArrayList<>();
        for (JsonNode item : node) {
            list.add(item.isNull() ? null : item.asString());
        }
        return JsonOptional.of(list);
    }

    private static JsonOptional<List<PatchProfileRequest.LanguageAbilityInput>> readLanguages(JsonNode node) {
        if (node == null || node.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (node.isNull()) {
            return JsonOptional.ofNull();
        }
        List<PatchProfileRequest.LanguageAbilityInput> list = new ArrayList<>();
        for (JsonNode item : node) {
            list.add(new PatchProfileRequest.LanguageAbilityInput(
                    textOrNull(item, "language"), textOrNull(item, "level")));
        }
        return JsonOptional.of(list);
    }

    private static JsonOptional<List<PatchProfileRequest.GraduationDateInput>> readGraduationDates(JsonNode node) {
        if (node == null || node.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (node.isNull()) {
            return JsonOptional.ofNull();
        }
        List<PatchProfileRequest.GraduationDateInput> list = new ArrayList<>();
        for (JsonNode item : node) {
            list.add(
                    new PatchProfileRequest.GraduationDateInput(
                            textOrNull(item, "degreeLevel"),
                            textOrNull(item, "status"),
                            intOrNull(item, "year"),
                            intOrNull(item, "month"),
                            intOrNull(item, "day")));
        }
        return JsonOptional.of(list);
    }

    private static String textOrNull(JsonNode item, String name) {
        JsonNode node = item.get(name);
        return node == null || node.isNull() ? null : node.asString();
    }

    private static Integer intOrNull(JsonNode item, String name) {
        JsonNode node = item.get(name);
        return node == null || node.isNull() ? null : node.asInt();
    }

    private static JsonOptional<Boolean> booleanOpt(JsonNode root, String name) {
        JsonNode node = root.get(name);
        if (node == null || node.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (node.isNull()) {
            return JsonOptional.ofNull();
        }
        return JsonOptional.of(node.asBoolean());
    }

    private static JsonOptional<String> textOpt(JsonNode root, String name) {
        JsonNode node = root.get(name);
        if (node == null || node.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (node.isNull()) {
            return JsonOptional.ofNull();
        }
        return JsonOptional.of(node.asString());
    }

    private static JsonOptional<Integer> intOpt(JsonNode root, String name) {
        JsonNode node = root.get(name);
        if (node == null || node.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (node.isNull()) {
            return JsonOptional.ofNull();
        }
        return JsonOptional.of(node.asInt());
    }
}
