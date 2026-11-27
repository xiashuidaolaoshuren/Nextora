package com.nextora.workspace.job;

import com.nextora.workspace.common.api.JsonOptional;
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
                    JsonOptional.absent());
        }
        JsonNode root = mapper.readTree(body);
        JsonOptional<PatchJobFields> fields = readFields(root.get("fields"));
        JsonOptional<List<CreateJobRequest.LanguageRequirementInput>> langs = readLanguageReqs(root.get("languageRequirements"));
        JsonOptional<List<PatchJobRequest.PatchJobRequirementInput>> reqs = readRequirements(root.get("requirements"));
        return new PatchJobRequest(fields, langs, JsonOptional.absent(), JsonOptional.absent(), JsonOptional.absent(), reqs);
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
}
