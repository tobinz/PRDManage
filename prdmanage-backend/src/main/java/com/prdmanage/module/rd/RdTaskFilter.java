package com.prdmanage.module.rd;

import com.fasterxml.jackson.databind.JsonNode;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.module.access.ObjectAccessService;
import com.prdmanage.module.access.ObjectKey;
import com.prdmanage.module.access.ObjectScopePolicy.SqlScope;
import com.prdmanage.module.access.TargetType;
import com.prdmanage.module.performance.PerformanceTaskSelection;
import com.prdmanage.module.performance.PerformanceTaskSelection.Assessment;
import com.prdmanage.module.rd.RdTypes.Role;
import com.prdmanage.module.rd.RdTypes.TaskStatus;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import org.springframework.util.MultiValueMap;
import org.springframework.util.NumberUtils;

record RdTaskFilter(String q, Long projectId, Long packageId, Long ownerId, Set<TaskStatus> statuses,
                    LocalDate plannedEndBefore, boolean mine, boolean includeArchived,
                    boolean overdue, boolean superOverdue, LocalDate completedFrom, LocalDate completedTo,
                    Long participantId, Role participantRole, boolean unpackaged, boolean unassignedOwner,
                    boolean visibleProjectOnly, boolean activeProjectOnly, boolean abnormalOnly,
                    Assessment assessment) {
    private static final String MONTH = "assessmentMonth";
    private static final String METRIC = "assessmentMetric";
    private static final String OWNER = "ownerId";

    RdTaskFilter {
        statuses = Set.copyOf(statuses);
        if (RdChecks.after(completedFrom, completedTo)) {
            throw RdChecks.field("completedTo", "完成截止日不能早于完成起始日");
        }
    }

    static RdTaskFilter gantt(long projectId, Long packageId) {
        return new RdTaskFilter(null, projectId, packageId, null, Set.of(), null, false, true,
                false, false, null, null, null, null, false, false, false, false, false, null);
    }

    static boolean parseAbnormalOnly(String value) {
        if ("true".equalsIgnoreCase(value)) return true;
        if ("false".equalsIgnoreCase(value)) return false;
        throw RdChecks.field("abnormalOnly", "请提供布尔筛选值");
    }

    static Set<TaskStatus> parseStatuses(String value) {
        if (value == null || value.isBlank()) return Set.of();
        var statuses = EnumSet.noneOf(TaskStatus.class);
        try {
            for (var part : value.split(",", -1)) {
                statuses.add(TaskStatus.valueOf(part.strip()));
            }
        } catch (IllegalArgumentException invalid) {
            throw RdChecks.field("status", "不支持该筛选值");
        }
        return statuses;
    }

    static RdTaskFilter fromExport(JsonNode input) {
        var owner = input != null && (input.has(MONTH) || input.has(METRIC))
                ? assessmentOwner(exportText(input, MONTH), exportText(input, METRIC), exportText(input, OWNER))
                : new OwnerFilter(RdQueries.id(input, OWNER), null);
        return new RdTaskFilter(RdQueries.text(input, "q"), RdQueries.id(input, "projectId"),
                RdQueries.id(input, "packageId"), owner.id(),
                parseStatuses(RdQueries.text(input, "status")), RdQueries.date(input, "plannedEndBefore"),
                RdQueries.flag(input, "mine"), false, RdQueries.flag(input, "overdue"),
                RdQueries.flag(input, "superOverdue"), RdQueries.date(input, "completedFrom"),
                RdQueries.date(input, "completedTo"), RdQueries.id(input, "participantId"),
                RdQueries.enumValue(input, "participantRole", Role.class), RdQueries.flag(input, "unpackaged"),
                RdQueries.flag(input, "unassignedOwner"), RdQueries.flag(input, "visibleProjectOnly"),
                RdQueries.flag(input, "activeProjectOnly"), RdQueries.flag(input, "abnormalOnly"), owner.assessment());
    }

    static OwnerFilter ownerFromQuery(MultiValueMap<String, String> input) {
        if (input.containsKey(MONTH) || input.containsKey(METRIC)) {
            return assessmentOwner(singleParam(input, MONTH), singleParam(input, METRIC), singleParam(input, OWNER));
        }
        var value = input.getFirst(OWNER);
        return new OwnerFilter(value == null || value.isEmpty() ? null : ownerId(value), null);
    }

    private static OwnerFilter assessmentOwner(String month, String metric, String owner) {
        var assessment = Assessment.parse(month, metric);
        if (owner == null || !owner.matches("[1-9][0-9]{0,18}")) {
            throw RdChecks.field(OWNER, "考核筛选须提供十进制正整数责任人标识");
        }
        return new OwnerFilter(ownerId(owner), assessment);
    }

    private static Long ownerId(String value) {
        try {
            long ownerId = NumberUtils.parseNumber(value, Long.class);
            if (ownerId > 0) return ownerId;
        } catch (NumberFormatException ignored) {
            // Use the same field error for invalid and out-of-range IDs.
        }
        throw RdChecks.field(OWNER, "责任人标识须为有效的正整数");
    }

    private static String singleParam(MultiValueMap<String, String> input, String field) {
        var values = input.get(field);
        if (values == null) return null;
        if (values.size() != 1) throw RdChecks.field(field, "该筛选参数只能提供一个值");
        return values.getFirst();
    }

    private static String exportText(JsonNode input, String field) {
        var value = input.get(field);
        if (value == null) return null;
        if (!value.isTextual()) throw RdChecks.field(field, "请提供单个文本筛选值");
        return value.textValue();
    }

    record OwnerFilter(Long id, Assessment assessment) {}

    RdQueries listQuery(CurrentUser actor, ObjectAccessService access, LocalDate businessDate, int superOverdueDays,
                        PerformanceTaskSelection assessments) {
        var assessmentScope = assessment == null ? null : assessments.scope(actor, ownerId, assessment, businessDate);
        if (projectId != null) access.requireReadable(actor, new ObjectKey(TargetType.RD_PROJECT, projectId));
        return query(actor, access, businessDate, superOverdueDays, assessmentScope);
    }

    RdQueries query(CurrentUser actor, ObjectAccessService access, LocalDate businessDate, int superOverdueDays) {
        return query(actor, access, businessDate, superOverdueDays, null);
    }

    private RdQueries query(CurrentUser actor, ObjectAccessService access, LocalDate businessDate, int superOverdueDays,
                            SqlScope assessmentScope) {
        var query = new RdQueries();
        query.scope(access.scope(actor, TargetType.RD_TASK, "t"));
        query.projectVisible(access.scope(actor, TargetType.RD_PROJECT, "p"));
        query.sourceVisible(access.scope(actor, TargetType.ISSUE, "issue"));
        if ((!includeArchived && assessmentScope == null) || visibleProjectOnly || activeProjectOnly) {
            query.where("tree.archived=0");
        }
        if (visibleProjectOnly || activeProjectOnly) query.where("(" + query.projectVisibility() + ")");
        if (activeProjectOnly) query.where("p.status<>'CLOSED'");
        if (q != null && !q.isBlank()) {
            query.where("(t.name LIKE :search ESCAPE '!' OR t.task_no LIKE :search ESCAPE '!')", "search", RdQueries.like(q));
        }
        if (projectId != null) query.where("t.project_id=:project", "project", projectId);
        if (packageId != null) query.where("t.package_id=:package", "package", packageId);
        if (unpackaged) query.where("t.package_id IS NULL");
        if (!statuses.isEmpty()) {
            query.where("t.status IN (:statuses)", "statuses", statuses.stream().map(TaskStatus::name).toList());
        }
        if (plannedEndBefore != null) query.where("t.planned_end_date<:before", "before", plannedEndBefore);
        if (abnormalOnly) query.where(RdTaskSql.ABNORMAL);
        workDates(query, businessDate, superOverdueDays);
        people(query, actor);
        if (assessmentScope != null) query.wherePrefixedScope(assessmentScope, "assessment_");
        return query;
    }

    private void people(RdQueries query, CurrentUser actor) {
        if (ownerId != null) {
            query.where("""
                    EXISTS(SELECT 1 FROM t_rd_task_participant owner
                    WHERE owner.task_id=t.id AND owner.user_id=:owner AND owner.role='OWNER')
                    """, "owner", ownerId);
        }
        if (unassignedOwner) {
            query.where("""
                    NOT EXISTS(SELECT 1 FROM t_rd_task_participant owner
                    WHERE owner.task_id=t.id AND owner.role='OWNER')
                    """);
        }
        if (participantId != null) {
            String role = participantRole == null ? "" : " AND participant.role='" + participantRole.name() + "'";
            query.where("""
                    EXISTS(SELECT 1 FROM t_rd_task_participant participant
                    WHERE participant.task_id=t.id AND participant.user_id=:participant
                    """ + role + ")", "participant", participantId);
        }
        if (mine && actor != null) {
            query.where("""
                    EXISTS(SELECT 1 FROM t_rd_task_participant participant
                    WHERE participant.task_id=t.id AND participant.user_id=:currentUser)
                    """, "currentUser", actor.id());
        }
    }

    private void workDates(RdQueries query, LocalDate businessDate, int superOverdueDays) {
        if (overdue || superOverdue) {
            query.where(RdTaskSql.OVERDUE, "businessDate", businessDate);
        }
        if (superOverdue) {
            query.where("DATEDIFF(:businessDate, t.planned_end_date)>:superOverdueDays",
                    "superOverdueDays", superOverdueDays);
        }
        if (completedFrom != null || completedTo != null) query.where("t.status='COMPLETED'");
        if (completedFrom != null) {
            query.where(RdTaskSql.COMPLETION_DATE + ">=:completedFrom", "completedFrom", completedFrom);
        }
        if (completedTo != null) {
            query.where(RdTaskSql.COMPLETION_DATE + "<=:completedTo", "completedTo", completedTo);
        }
    }

    static String order(String sort, boolean defaultSortOrder) {
        if (sort == null || sort.isBlank()) {
            return defaultSortOrder ? "t.sort_order ASC, t.id ASC" : "t.update_time DESC, t.id DESC";
        }
        if (sort.equalsIgnoreCase("sortOrder,ASC")) return "t.sort_order ASC, t.id ASC";
        return RdQueries.order(sort, Map.of("updateTime", "t.update_time", "taskNo", "t.task_no", "name", "t.name",
                "plannedEndDate", "t.planned_end_date", "plannedStartDate", "t.planned_start_date",
                "status", "t.status", "sortOrder", "t.sort_order"), "t");
    }
}
