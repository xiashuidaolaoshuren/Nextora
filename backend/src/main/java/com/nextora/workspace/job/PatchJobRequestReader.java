package com.nextora.workspace.job;

import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.JsonOptional;
import com.nextora.workspace.common.api.ValidationFailure;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class PatchJobRequestReader {

    private PatchJobRequestReader() {}

    static PatchJobRequest read(byte[] body, ObjectMapper mapper) {
        if (body == null || body.length == 0) {
            return new PatchJobRequest(
                    JsonOptional.absent(),
                    JsonOptional.absent(),
                    JsonOptional.absent(),
                    JsonOptional.absent(),
                    JsonOptional.absent(),
                    JsonOptional.absent(),
                    JsonOptional.absent());
        }
        JsonNode root = mapper.readTree(body);
        JsonOptional<PatchJobFields> fields = readFields(root.get("fields"));
        JsonOptional<List<CreateJobRequest.LanguageRequirementInput>> langs = readLanguageReqs(root.get("languageRequirements"));
        JsonOptional<List<CreateJobRequest.WorkRightsRestrictionInput>> workRights = readWorkRights(root.get("workRightsRestrictions"));
        JsonOptional<List<CreateJobRequest.GraduationConditionInput>> gradConditions = readGraduationConditions(root.get("graduationConditions"));
        JsonOptional<List<CreateJobRequest.ExperienceCapInput>> expCaps = readExperienceCaps(root.get("experienceCaps"));
        JsonOptional<List<PatchJobRequest.PatchJobRequirementInput>> reqs = readRequirements(root.get("requirements"));
        JsonOptional<List<UUID>> dismiss = readDismissReviewIds(root.get("dismissReviewIds"));
        return new PatchJobRequest(fields, langs, workRights, gradConditions, expCaps, reqs, dismiss);
    }

    private static JsonOptional<List<UUID>> readDismissReviewIds(JsonNode node) {
        if (node == null || node.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (node.isNull()) {
            return JsonOptional.ofNull();
        }
        if (!node.isArray()) {
            throw new ValidationFailure(List.of(new FieldError("dismissReviewIds", "INVALID_TYPE")));
        }
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < node.size(); i++) {
            JsonNode item = node.get(i);
            if (!item.isString()) {
                throw new ValidationFailure(List.of(new FieldError("dismissReviewIds[" + i + "]", "INVALID_TYPE")));
            }
            String value = item.asString();
            try {
                UUID id = UUID.fromString(value);
                if (!id.toString().equalsIgnoreCase(value)) throw new IllegalArgumentException();
                ids.add(id);
            } catch (IllegalArgumentException e) {
                throw new ValidationFailure(List.of(new FieldError("dismissReviewIds[" + i + "]", "INVALID_UUID")));
            }
        }
        return JsonOptional.of(ids);
    }

    private static JsonOptional<PatchJobFields> readFields(JsonNode node) {
        if (node == null || node.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (node.isNull()) {
            return JsonOptional.ofNull();
        }
        PatchJobFields f = new PatchJobFields(
                fieldOpt(node, "title"),
                fieldOpt(node, "hiringCompany"),
                fieldOpt(node, "posterName"),
                fieldOpt(node, "posterType"),
                fieldOpt(node, "district"),
                fieldOpt(node, "workMode"),
                intOpt(node, "salaryMinHkdMonthly"),
                intOpt(node, "salaryMaxHkdMonthly"),
                fieldOpt(node, "deadline"),
                fieldOpt(node, "employmentType"),
                fieldOpt(node, "experienceLevel"));
        return JsonOptional.of(f);
    }

    private static JsonOptional<String> fieldOpt(JsonNode parent, String name) {
        JsonNode n = parent.get(name);
        if (n == null || n.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (n.isNull()) {
            return JsonOptional.ofNull();
        }
        return JsonOptional.of(n.asString());
    }

    private static JsonOptional<Integer> intOpt(JsonNode parent, String name) {
        JsonNode n = parent.get(name);
        if (n == null || n.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (n.isNull()) {
            return JsonOptional.ofNull();
        }
        return JsonOptional.of(n.asInt());
    }

    private static JsonOptional<List<CreateJobRequest.LanguageRequirementInput>> readLanguageReqs(JsonNode node) {
        if (node == null || node.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (node.isNull()) {
            return JsonOptional.ofNull();
        }
        List<CreateJobRequest.LanguageRequirementInput> list = new ArrayList<>();
        for (JsonNode item : node) {
            list.add(new CreateJobRequest.LanguageRequirementInput(
                    textOrNull(item, "language"),
                    textOrNull(item, "level"),
                    textOrNull(item, "quotedSentence")));
        }
        return JsonOptional.of(list);
    }

    private static JsonOptional<List<PatchJobRequest.PatchJobRequirementInput>> readRequirements(JsonNode node) {
        if (node == null || node.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (node.isNull()) {
            return JsonOptional.ofNull();
        }
        List<PatchJobRequest.PatchJobRequirementInput> list = new ArrayList<>();
        for (JsonNode item : node) {
            UUID id = item.hasNonNull("id") ? UUID.fromString(item.get("id").asString()) : null;
            list.add(new PatchJobRequest.PatchJobRequirementInput(
                    id, item.get("text").asString(), item.get("priority").asString()));
        }
        return JsonOptional.of(list);
    }

    private static String textOrNull(JsonNode item, String name) {
        JsonNode n = item.get(name);
        if (n == null || n.isNull()) {
            return null;
        }
        return n.asString();
    }

    private static Integer intOrNull(JsonNode item, String name, String fieldPath) {
        JsonNode n = item.get(name);
        if (n == null || n.isNull()) {
            return null;
        }
        if (!n.isIntegralNumber()) {
            throw new ValidationFailure(List.of(new FieldError(fieldPath, "INVALID_TYPE")));
        }
        return n.asInt();
    }

    private static Boolean boolOrNull(JsonNode item, String name, String fieldPath) {
        JsonNode n = item.get(name);
        if (n == null || n.isNull()) {
            return null;
        }
        if (!n.isBoolean()) {
            throw new ValidationFailure(List.of(new FieldError(fieldPath, "INVALID_TYPE")));
        }
        return n.asBoolean();
    }

    private static void requireArrayAndObjects(JsonNode node, String field) {
        if (!node.isArray()) {
            throw new ValidationFailure(List.of(new FieldError(field, "INVALID_TYPE")));
        }
        for (int i = 0; i < node.size(); i++) {
            if (!node.get(i).isObject()) {
                throw new ValidationFailure(List.of(new FieldError(field + "[" + i + "]", "INVALID_TYPE")));
            }
        }
    }

    private static JsonOptional<List<CreateJobRequest.WorkRightsRestrictionInput>> readWorkRights(JsonNode node) {
        if (node == null || node.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (node.isNull()) {
            return JsonOptional.ofNull();
        }
        requireArrayAndObjects(node, "workRightsRestrictions");
        List<CreateJobRequest.WorkRightsRestrictionInput> list = new ArrayList<>();
        for (JsonNode item : node) {
            list.add(new CreateJobRequest.WorkRightsRestrictionInput(
                    textOrNull(item, "kind"),
                    textOrNull(item, "timing"),
                    textOrNull(item, "quotedSentence")));
        }
        return JsonOptional.of(list);
    }

    private static JsonOptional<List<CreateJobRequest.GraduationConditionInput>> readGraduationConditions(JsonNode node) {
        if (node == null || node.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (node.isNull()) {
            return JsonOptional.ofNull();
        }
        requireArrayAndObjects(node, "graduationConditions");
        List<CreateJobRequest.GraduationConditionInput> list = new ArrayList<>();
        for (int i = 0; i < node.size(); i++) {
            JsonNode item = node.get(i);
            String prefix = "graduationConditions[" + i + "]";
            list.add(new CreateJobRequest.GraduationConditionInput(
                    boolOrNull(item, "acceptsExpected", prefix + ".acceptsExpected"),
                    textOrNull(item, "windowKind"),
                    intOrNull(item, "relativeMonths", prefix + ".relativeMonths"),
                    intOrNull(item, "cohortYear", prefix + ".cohortYear"),
                    textOrNull(item, "dateFrom"),
                    textOrNull(item, "dateTo"),
                    textOrNull(item, "degreeLevel"),
                    textOrNull(item, "referenceDate"),
                    textOrNull(item, "referenceEvent"),
                    textOrNull(item, "quotedSentence")));
        }
        return JsonOptional.of(list);
    }

    private static JsonOptional<List<CreateJobRequest.ExperienceCapInput>> readExperienceCaps(JsonNode node) {
        if (node == null || node.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (node.isNull()) {
            return JsonOptional.ofNull();
        }
        requireArrayAndObjects(node, "experienceCaps");
        List<CreateJobRequest.ExperienceCapInput> list = new ArrayList<>();
        for (int i = 0; i < node.size(); i++) {
            JsonNode item = node.get(i);
            String prefix = "experienceCaps[" + i + "]";
            list.add(new CreateJobRequest.ExperienceCapInput(
                    intOrNull(item, "maxMonths", prefix + ".maxMonths"),
                    textOrNull(item, "scope"),
                    textOrNull(item, "quotedSentence")));
        }
        return JsonOptional.of(list);
    }
}
