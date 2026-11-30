package com.nextora.workspace.job;

import com.nextora.workspace.common.api.JsonOptional;

public record PatchJobFields(
        JsonOptional<String> title,
        JsonOptional<String> hiringCompany,
        JsonOptional<String> posterName,
        JsonOptional<String> posterType,
        JsonOptional<String> district,
        JsonOptional<String> workMode,
        JsonOptional<Integer> salaryMinHkdMonthly,
        JsonOptional<Integer> salaryMaxHkdMonthly,
        JsonOptional<String> deadline,
        JsonOptional<String> employmentType,
        JsonOptional<String> experienceLevel) {

    public PatchJobFields {
        if (title == null) title = JsonOptional.absent();
        if (hiringCompany == null) hiringCompany = JsonOptional.absent();
        if (posterName == null) posterName = JsonOptional.absent();
        if (posterType == null) posterType = JsonOptional.absent();
        if (district == null) district = JsonOptional.absent();
        if (workMode == null) workMode = JsonOptional.absent();
        if (salaryMinHkdMonthly == null) salaryMinHkdMonthly = JsonOptional.absent();
        if (salaryMaxHkdMonthly == null) salaryMaxHkdMonthly = JsonOptional.absent();
        if (deadline == null) deadline = JsonOptional.absent();
        if (employmentType == null) employmentType = JsonOptional.absent();
        if (experienceLevel == null) experienceLevel = JsonOptional.absent();
    }
}
