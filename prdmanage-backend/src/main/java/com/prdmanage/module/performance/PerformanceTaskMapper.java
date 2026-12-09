package com.prdmanage.module.performance;

import static com.prdmanage.module.performance.PerformanceEvaluationRules.taskCandidate;
import static com.prdmanage.module.performance.PerformanceEvaluationRules.taskCompleted;
import static com.prdmanage.module.performance.PerformanceEvaluationRules.taskOverdueDays;
import static com.prdmanage.module.performance.PerformanceEvaluationRules.taskPool;

import com.prdmanage.module.access.ObjectScopePolicy.SqlScope;
import com.prdmanage.module.performance.PerformanceEvaluationRules.AssessmentPeriod;
import com.prdmanage.module.performance.PerformanceMapper.SqlQuery;
import com.prdmanage.module.performance.PerformanceTypes.Person;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class PerformanceTaskMapper {

    private static final String TOTALS = """
            , work AS (
                SELECT p.user_id,t.planned_end_date,
                       CASE WHEN t.status='COMPLETED' THEN t.actual_end_date END AS effective_actual_date
                FROM people p JOIN t_rd_task_participant owner ON owner.user_id=p.user_id AND owner.role='OWNER'
                JOIN t_rd_task t ON t.id=owner.task_id
                WHERE (t.status IN ('NOT_STARTED','IN_PROGRESS','ON_HOLD')
                    OR (t.status='COMPLETED' AND t.actual_end_date IS NOT NULL))
                    AND %s AND (%s)
            ), evaluated AS (
                SELECT user_id,%s AS completed,%s AS overdue_days
                FROM work WHERE %s
            ), task_totals AS (
                SELECT user_id,COUNT(*) AS total_count,
                       COUNT(CASE WHEN completed THEN 1 END) AS completed_count,
                       COUNT(CASE WHEN completed AND overdue_days>0 THEN 1 END) AS overdue_completed_count,
                       COUNT(CASE WHEN NOT completed THEN 1 END) AS incomplete_count,
                       COUNT(CASE WHEN NOT completed AND overdue_days>0 THEN 1 END) AS overdue_incomplete_count,
                       SUM(overdue_days) AS overdue_days
                FROM evaluated GROUP BY user_id
            ), adjustments AS (
                SELECT a.user_id,SUM(a.adjustment_score) AS adjustment_score
                FROM people p JOIN t_performance_adjustment a ON a.user_id=p.user_id
                WHERE a.assessment_month=:compactMonth AND a.module_type='RD_PROJECT'
                GROUP BY a.user_id
            )
            SELECT p.user_id,p.user_no,p.display_name,p.department_name,p.status,p.employment_status,
                   COALESCE(t.total_count,0) AS total_count,COALESCE(t.completed_count,0) AS completed_count,
                   COALESCE(t.overdue_completed_count,0) AS overdue_completed_count,
                   COALESCE(t.incomplete_count,0) AS incomplete_count,
                   COALESCE(t.overdue_incomplete_count,0) AS overdue_incomplete_count,
                   COALESCE(t.overdue_days,0) AS overdue_days,COALESCE(a.adjustment_score,0.0) AS adjustment_score
            FROM people p LEFT JOIN task_totals t ON t.user_id=p.user_id
            LEFT JOIN adjustments a ON a.user_id=p.user_id
            ORDER BY p.display_name,p.user_id
            """;

    private final JdbcClient jdbc;

    PerformanceTaskMapper(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<TaskAggregate> totals(SqlQuery people, AssessmentPeriod period, SqlScope taskScope) {
        var parameters = new HashMap<>(people.parameters());
        parameters.putAll(taskScope.parameters());
        parameters.put("compactMonth", period.compactMonth());
        parameters.put("monthStart", period.monthStart());
        parameters.put("statEndDate", period.statEndDate());
        parameters.put("taskCreationLimitUtc", period.taskCreationLimitUtc());
        String actual = "effective_actual_date";
        String taskTotals = TOTALS.formatted(taskCandidate("t"), taskScope.predicate(), taskCompleted(actual),
                taskOverdueDays(actual, "planned_end_date"), taskPool(actual));
        return jdbc.sql(PerformanceMapper.peopleCte(people) + taskTotals).params(parameters)
                .query(TaskAggregate.class).list();
    }

    record TaskAggregate(long userId, String userNo, String displayName, String departmentName, String status,
                         String employmentStatus, int totalCount, int completedCount, int overdueCompletedCount,
                         int incompleteCount, int overdueIncompleteCount, long overdueDays, BigDecimal adjustmentScore) {
        Person person() {
            return new Person(userId, userNo, displayName, departmentName, status, employmentStatus);
        }
    }
}
