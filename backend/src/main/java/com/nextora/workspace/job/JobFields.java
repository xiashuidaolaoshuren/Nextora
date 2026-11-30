package com.nextora.workspace.job;

public record JobFields(
        String title,
        String hiringCompany,
        String posterName,
        String posterType,
        String district,
        String workMode,
        Integer salaryMinHkdMonthly,
        Integer salaryMaxHkdMonthly,
        String deadline,
        String employmentType,
        String experienceLevel) {}
