package com.prdmanage.module.system;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.regex.Pattern;

record UserEmployment(Status status, LocalDate hireDate, LocalDate departureDate) {

    static final UserEmployment DEFAULT = new UserEmployment(Status.IN_SERVICE, null, null);
    private static final Pattern DATE_FORMAT = Pattern.compile("[1-9][0-9]{3}-[0-9]{2}-[0-9]{2}");

    enum Status {
        IN_SERVICE, LEFT
    }

    UserEmployment merge(String statusValue, String hireValue, String departureValue) {
        if (statusValue == null) {
            if (SystemChecks.text(hireValue) != null || SystemChecks.text(departureValue) != null) {
                throw SystemChecks.field("employmentStatus", "填写人事日期时请选择在职状态");
            }
            return this;
        }
        Status normalized = status(statusValue);
        LocalDate hire = date(hireValue, "hireDate");
        LocalDate departure = date(departureValue, "departureDate");
        if (departure != null && normalized == Status.IN_SERVICE) {
            throw SystemChecks.field("departureDate", "在职人员的离职日期应为空");
        }
        if (departure != null && hire != null && departure.isBefore(hire)) {
            throw SystemChecks.field("departureDate", "离职日期不得早于入职日期");
        }
        return new UserEmployment(normalized, hire, departure);
    }

    JsonNode changesFrom(UserEmployment before) {
        if (equals(before)) return null;
        var summary = JsonNodeFactory.instance.objectNode();
        var fields = summary.putArray("changedFields");
        if (before.status != status) {
            fields.add("employmentStatus");
            summary.put("statusBefore", before.status.name()).put("statusAfter", status.name());
        }
        if (!Objects.equals(before.hireDate, hireDate)) fields.add("hireDate");
        if (!Objects.equals(before.departureDate, departureDate)) fields.add("departureDate");
        return summary;
    }

    private static Status status(String value) {
        try {
            return Status.valueOf(value.strip());
        } catch (IllegalArgumentException error) {
            throw SystemChecks.field("employmentStatus", "在职状态应为在职或离职");
        }
    }

    private static LocalDate date(String value, String field) {
        if (value == null || value.isBlank()) return null;
        if (!DATE_FORMAT.matcher(value).matches()) {
            throw SystemChecks.field(field, "请输入 YYYY-MM-DD 格式的有效日期");
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException error) {
            throw SystemChecks.field(field, "请输入 YYYY-MM-DD 格式的有效日期");
        }
    }
}
