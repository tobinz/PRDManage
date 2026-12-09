package com.prdmanage.module.system;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prdmanage.common.BusinessClock;
import com.prdmanage.common.PageResult;
import com.prdmanage.module.access.TargetType;
import com.prdmanage.module.export.ExportResource;
import com.prdmanage.module.system.SecurityAuditDtos.AuditRow;
import com.prdmanage.module.system.SecurityAuditDtos.Filter;
import com.prdmanage.module.system.SecurityAuditMapper.Row;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class SecurityAuditService {
    private static final Set<String> EMPLOYMENT_FIELDS = Set.of("employmentStatus", "hireDate", "departureDate");
    private static final Set<String> EMPLOYMENT_STATES = Set.of("IN_SERVICE", "LEFT");
    private static final Set<String> CHANGE_KINDS = Set.of("OWNERS", "SOURCE", "REVIEW_FLAGS");
    private static final Set<String> HISTORICAL_DATE_SOURCES = Set.of(
            "实际完成日期", "预计完成日期", "要求完成日期", "归档日期", "申请日期");
    private static final Set<String> EXPORT_FORMATS = Set.of("CSV", "XLSX");
    private static final Set<String> EXPORT_SCOPES = Set.of("CURRENT_PAGE", "FILTERED_ALL");
    private static final Set<String> GANTT_FORMATS = Set.of("PNG", "PDF");
    private static final Set<String> FAILURE_TARGETS = Set.of("OA_SYNC_RUN", "PRESALES_OA_SYNC_RUN", "RD_PROJECT_IMPORT_RUN");
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_-]+");
    private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final Pattern ID = Pattern.compile("[1-9][0-9]{0,18}");

    private final SecurityAuditMapper mapper;
    private final ObjectMapper json;

    SecurityAuditService(SecurityAuditMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<AuditRow> list(Filter filter, SystemChecks.Page page) {
        int total = mapper.count(filter);
        var rows = mapper.list(filter, page).stream().map(row -> new AuditRow(row.id(), row.actorId(),
                row.actorName(), row.targetType(), row.targetId(), row.action(), row.createTime(),
                row.requestId(), metadata(row))).toList();
        return new PageResult<>(rows, total, page.number(), page.size());
    }

    static Filter filter(Long actorId, String type, String action, String fromDate, String toDate) {
        var from = date(fromDate, "fromDate");
        var to = date(toDate, "toDate");
        if (from != null && to != null && to.isBefore(from)) {
            throw SystemChecks.field("toDate", "结束日期不能早于起始日期");
        }
        return new Filter(actorId, code(type, 32, "targetType"), code(action, 40, "action"),
                from == null ? null : utcStart(from), to == null ? null : utcStart(to.plusDays(1)));
    }

    private Map<String, Object> metadata(Row row) {
        JsonNode source = summary(row);
        if (source == null || !source.isObject()) return Map.of();
        var data = new LinkedHashMap<String, Object>();
        switch (row.targetType()) {
            case "USER" -> {
                if ("UPDATE".equals(row.action())) projectEmployment(data, source);
            }
            case "COMMENT" -> {
                if (Set.of("CREATE", "UPDATE", "DELETE").contains(row.action())) projectComment(data, source);
            }
            case "ISSUE", "PRESALES_SUPPORT" -> {
                if ("ISSUE".equals(row.targetType()) && "HISTORICAL_DATE".equals(row.action())) {
                    projectHistoricalDates(data, source);
                } else if (Set.of("CREATE", "OA_UPDATE").contains(row.action())) {
                    projectOa(data, source, row.targetType());
                }
            }
            case "EXPORT" -> {
                if ("EXPORT_REQUESTED".equals(row.action())) projectExport(data, source);
            }
            case "RD_PROJECT" -> projectRd(data, source, row.action());
            case "RD_TASK" -> {
                if ("HISTORICAL_DATE".equals(row.action())) projectHistoricalDates(data, source);
            }
            default -> {
                if (FAILURE_TARGETS.contains(row.targetType()) && "FAILURE_EXPORT_REQUESTED".equals(row.action())) {
                    text(data, source, "format", "XLSX"::equals);
                }
            }
        }
        return data;
    }

    private JsonNode summary(Row row) {
        if (row.summary() == null) return null;
        try {
            return json.readTree(row.summary());
        } catch (JsonProcessingException ignored) {
            return null;
        }
    }

    private static void projectEmployment(Map<String, Object> data, JsonNode source) {
        var fields = list(source, "changedFields", EMPLOYMENT_FIELDS);
        if (!fields.isEmpty()) data.put("changedFields", fields);
        if (fields.contains("employmentStatus")) {
            text(data, source, "statusBefore", EMPLOYMENT_STATES::contains);
            text(data, source, "statusAfter", EMPLOYMENT_STATES::contains);
        }
    }

    private static void projectComment(Map<String, Object> data, JsonNode source) {
        text(data, source, "objectType", value -> Arrays.stream(TargetType.values()).anyMatch(t -> t.name().equals(value)));
        putId(data, "objectId", id(source.get("objectId")));
    }

    private static void projectOa(Map<String, Object> data, JsonNode source, String targetType) {
        String runId = id(source.get("runId"));
        if (runId == null && "PRESALES_SUPPORT".equals(targetType)) runId = id(source.get("oaRunId"));
        if (runId == null) return;
        data.put("runId", runId);
        var kinds = list(source, "changeKinds", CHANGE_KINDS);
        if (!kinds.isEmpty()) data.put("changeKinds", kinds);
    }

    private static void projectHistoricalDates(Map<String, Object> data, JsonNode source) {
        text(data, source, "cutoffDate", DATE.asMatchPredicate());
        for (String field : List.of("actual", "expected")) {
            String sourceKey = field + "DateSource";
            if (!HISTORICAL_DATE_SOURCES.contains(source.path(sourceKey).asText(""))) continue;
            String beforeKey = field + "CompletionDateBefore";
            if (source.path(beforeKey).isNull()) data.put(beforeKey, "—");
            else text(data, source, beforeKey, DATE.asMatchPredicate());
            text(data, source, field + "CompletionDateAfter", DATE.asMatchPredicate());
            text(data, source, sourceKey, HISTORICAL_DATE_SOURCES::contains);
        }
    }

    private static void projectExport(Map<String, Object> data, JsonNode source) {
        text(data, source, "resource", value -> ExportResource.fromPath(value) != null);
        text(data, source, "format", EXPORT_FORMATS::contains);
        text(data, source, "scope", EXPORT_SCOPES::contains);
        var count = source.path("rowCount");
        if (count.isIntegralNumber() && count.canConvertToInt() && count.intValue() >= 0) {
            data.put("rowCount", count.intValue());
        }
    }

    private static void projectRd(Map<String, Object> data, JsonNode source, String action) {
        switch (action) {
            case "GANTT_EXPORT_REQUESTED" -> text(data, source, "format", GANTT_FORMATS::contains);
            case "GANTT_PRINT_REQUESTED" -> text(data, source, "format", "PRINT"::equals);
            case "IMPORT_RECALCULATE" -> putId(data, "runId", id(source.get("runId")));
            default -> { return; }
        }
        if (data.containsKey("format")) putId(data, "packageId", id(source.get("packageId")));
    }

    private static void text(Map<String, Object> data, JsonNode source, String key, Predicate<String> allowed) {
        var value = source.path(key);
        if (value.isTextual() && allowed.test(value.textValue())) data.put(key, value.textValue());
    }

    private static void putId(Map<String, Object> data, String key, String value) {
        if (value != null) data.put(key, value);
    }

    private static String id(JsonNode node) {
        if (node == null || !(node.isTextual() || node.isIntegralNumber())) return null;
        String value = node.asText();
        if (!ID.matcher(value).matches()) return null;
        try {
            return Long.toString(Long.parseLong(value));
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private static List<String> list(JsonNode source, String key, Set<String> allowed) {
        var list = new ArrayList<String>();
        var values = source.path(key);
        if (values.isArray()) {
            values.forEach(value -> {
                if (value.isTextual() && allowed.contains(value.textValue()) && !list.contains(value.textValue())) {
                    list.add(value.textValue());
                }
            });
        }
        return list;
    }

    private static String code(String value, int limit, String field) {
        if (value == null) return null;
        if (value.length() > limit || !CODE.matcher(value).matches()) {
            throw SystemChecks.field(field, "筛选编码格式不正确");
        }
        return value;
    }

    private static LocalDate date(String value, String field) {
        if (value == null) return null;
        try {
            if (DATE.matcher(value).matches()) {
                var date = LocalDate.parse(value);
                if (date.getYear() >= 1000) return date;
            }
        } catch (DateTimeParseException ignored) {
            // Return the common field error below.
        }
        throw SystemChecks.field(field, "日期须采用 YYYY-MM-DD 格式");
    }

    private static LocalDateTime utcStart(LocalDate date) {
        return LocalDateTime.ofInstant(date.atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant(), ZoneOffset.UTC);
    }
}
