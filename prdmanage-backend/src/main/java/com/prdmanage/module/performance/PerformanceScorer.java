package com.prdmanage.module.performance;

import static com.prdmanage.module.performance.PerformanceEvaluationRules.deduction;

import com.prdmanage.module.performance.PerformanceEvaluationRules.AssessmentPeriod;
import com.prdmanage.module.performance.PerformanceTaskMapper.TaskPenaltyRow;
import com.prdmanage.module.performance.PerformanceTypes.Issue;
import com.prdmanage.module.performance.PerformanceTypes.Totals;
import java.math.BigDecimal;
import java.math.BigInteger;

final class PerformanceScorer {

    private static final BigDecimal ZERO = new BigDecimal("0.0");
    private static final BigDecimal BASE = new BigDecimal("30.0");
    static final BigDecimal MAX_FINAL = BASE.multiply(BigDecimal.TWO);
    private static final BigDecimal NO_OVERDUE_BONUS = new BigDecimal("5.0");

    private PerformanceScorer() {
    }

    static Score calculate(int applied, int completed, long overdueDays) {
        BigDecimal deduction = deduction(overdueDays);
        BigDecimal punctual = completed > 0 && overdueDays == 0 ? NO_OVERDUE_BONUS : ZERO;
        int applicationSteps = Math.min(5, Math.max(0, (applied - 30) / 5));
        BigDecimal applicationBonus = BigDecimal.valueOf(applicationSteps).setScale(1);
        BigDecimal score = BASE.subtract(deduction).add(punctual).add(applicationBonus).max(ZERO);
        return new Score(BASE, deduction, punctual, applicationBonus, score);
    }

    static Score calculate(Totals totals) {
        return calculate(totals.appliedCount(), totals.completedCount(), totals.overdueDays());
    }

    static BigDecimal taskScore(long overdueDays) {
        return BASE.subtract(deduction(overdueDays)).max(ZERO);
    }

    static TaskScore calculateTask(long overdueDays) {
        return new TaskScore(BASE, BigInteger.valueOf(overdueDays), deduction(overdueDays), taskScore(overdueDays));
    }

    static String taskDeductionNote(AssessmentPeriod period, TaskPenaltyRow row, BigDecimal deduction) {
        var firstOverdueDay = row.plannedEndDate().plusDays(1);
        var start = firstOverdueDay.isBefore(period.monthStart()) ? period.monthStart() : firstOverdueDay;
        var end = row.completed() ? row.actualEndDate() : period.statEndDate();
        String kind = row.completed() ? "逾期完成" : "逾期未完成";
        return "%s：%s 至 %s（含首尾）共 %d 天，扣 %s 分"
                .formatted(kind, start, end, row.overdueDays(), deduction.toPlainString());
    }

    static BigDecimal finalScore(BigDecimal rawScore, BigDecimal adjustmentScore) {
        return rawScore.add(adjustmentScore).max(ZERO).min(MAX_FINAL).setScale(1);
    }

    static String deductionNote(AssessmentPeriod period, Issue issue, BigDecimal deduction) {
        boolean fromMonthStart = issue.expectedCompletionDate().isBefore(period.monthStart());
        String kind = issue.completed() ? "逾期完成" : "逾期未完成";
        String end = issue.completed() ? "实际完成 " + issue.actualCompletionDate() : cutoffNote(period);
        String start = fromMonthStart ? "考核月初 " + period.monthStart() : "预计完成 " + issue.expectedCompletionDate();
        return "%s%s：%s − %s = %d 天，%d × 0.5 = %s 分".formatted(kind, fromMonthStart ? "（当月起算）" : "",
                end, start, issue.overdueDays(), issue.overdueDays(), deduction.toPlainString());
    }

    private static String cutoffNote(AssessmentPeriod period) {
        String label = period.statEndDate().isBefore(period.monthEnd()) ? "统计截止" : "考核月末";
        return label + " " + period.statEndDate();
    }

    record Score(BigDecimal baseScore, BigDecimal overdueDeduction, BigDecimal noOverdueBonus,
                 BigDecimal applicationBonus, BigDecimal score) {
    }

    record TaskScore(BigDecimal baseScore, BigInteger overdueDays, BigDecimal overdueDeduction, BigDecimal score) {
    }
}
