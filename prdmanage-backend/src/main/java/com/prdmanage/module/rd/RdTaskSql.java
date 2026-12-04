package com.prdmanage.module.rd;

/** Shared predicates for task lists, exports and progress summaries. Task alias is t. */
public final class RdTaskSql {
    public static final String COMPLETED = "t.status IN ('COMPLETED','CANCELLED')";
    public static final String UNCOMPLETED = "t.status IN ('NOT_STARTED','IN_PROGRESS','ON_HOLD')";
    public static final String OVERDUE = UNCOMPLETED + " AND t.planned_end_date<:businessDate";
    public static final String COMPLETION_DATE = "COALESCE(t.actual_end_date," + auditDate("COMPLETE") + ")";
    public static final String END_DATE = "CASE WHEN t.status='COMPLETED' THEN " + COMPLETION_DATE
            + " WHEN t.status='CANCELLED' THEN COALESCE(" + auditDate("CANCEL") + ",t.actual_end_date) END";

    static final String ABNORMAL = """
            (NOT EXISTS (SELECT 1 FROM t_rd_task_participant owner WHERE owner.task_id=t.id AND owner.role='OWNER')
             OR NOT EXISTS (SELECT 1 FROM t_rd_task_participant reviewer WHERE reviewer.task_id=t.id AND reviewer.role='REVIEWER')
             OR t.planned_end_date IS NULL
             OR (%s AND t.actual_end_date IS NOT NULL)
             OR (t.status='COMPLETED' AND t.actual_end_date IS NULL)
             OR (%s AND EXISTS (
                 SELECT 1 FROM t_rd_task_participant participant LEFT JOIN t_user u ON u.id=participant.user_id
                 WHERE participant.task_id=t.id AND participant.role IN ('OWNER','REVIEWER','ASSISTANT')
                   AND (u.id IS NULL OR u.employment_status='LEFT')
             )))
            """.formatted(UNCOMPLETED, UNCOMPLETED).strip();

    static final String COUNTS = """
            COUNT(*) AS task_count,
            COUNT(CASE WHEN t.status='NOT_STARTED' THEN 1 END) AS not_started_count,
            COUNT(CASE WHEN t.status='IN_PROGRESS' THEN 1 END) AS in_progress_count,
            COUNT(CASE WHEN t.status='ON_HOLD' THEN 1 END) AS on_hold_count,
            COUNT(CASE WHEN t.status='CANCELLED' THEN 1 END) AS cancelled_count,
            COUNT(CASE WHEN %s THEN 1 END) AS completed_count,
            COUNT(CASE WHEN %s THEN 1 END) AS uncompleted_count
            """.formatted(COMPLETED, UNCOMPLETED);
    static final String PROGRESS_COUNTS = COUNTS + ",COUNT(CASE WHEN " + OVERDUE + " THEN 1 END) AS overdue_count";

    private RdTaskSql() {
    }

    private static String auditDate(String action) {
        return """
                DATE(CONVERT_TZ((SELECT MAX(audit_log.create_time)
                    FROM t_operation_log audit_log
                    WHERE audit_log.target_type='RD_TASK' AND audit_log.target_id=t.id
                      AND audit_log.action='%s'),'+00:00','+08:00'))
                """.formatted(action).strip();
    }
}
