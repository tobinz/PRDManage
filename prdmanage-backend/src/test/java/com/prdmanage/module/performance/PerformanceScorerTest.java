package com.prdmanage.module.performance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.prdmanage.module.performance.PerformanceEvaluationRules.AssessmentPeriod;
import com.prdmanage.module.performance.PerformanceTypes.Issue;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PerformanceScorerTest {

    @ParameterizedTest
    @CsvSource({
            "0,0,0,0.0,0.0,0.0,30.0",
            "30,1,0,0.0,5.0,0.0,35.0",
            "34,1,0,0.0,5.0,0.0,35.0",
            "35,1,0,0.0,5.0,1.0,36.0",
            "54,1,0,0.0,5.0,4.0,39.0",
            "55,1,0,0.0,5.0,5.0,40.0",
            "60,1,0,0.0,5.0,5.0,40.0",
            "35,1,7,3.5,0.0,1.0,27.5",
            "35,1,100,50.0,0.0,1.0,0.0"
    })
    void appliesScoringBoundaries(int applied, int completed, long overdueDays, String deduction, String punctual,
                                String application, String score) {
        var result = PerformanceScorer.calculate(applied, completed, overdueDays);
        assertThat(result.baseScore().toPlainString()).isEqualTo("30.0");
        assertThat(result.overdueDeduction().toPlainString()).isEqualTo(deduction);
        assertThat(result.noOverdueBonus().toPlainString()).isEqualTo(punctual);
        assertThat(result.applicationBonus().toPlainString()).isEqualTo(application);
        assertThat(result.score().toPlainString()).isEqualTo(score);
    }

    @Test
    void capsPeriodAtMonthEndAndRecognizesUnstartedMonths() {
        LocalDate today = LocalDate.of(2026, 11, 15);
        var current = AssessmentPeriod.of(null, today);
        assertThat(current.month()).isEqualTo("2026-11");
        assertThat(current.monthEnd()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(current.statEndDate()).isEqualTo(today);
        assertThat(current.started()).isTrue();
        var history = AssessmentPeriod.of("202402", today);
        assertThat(history.compactMonth()).isEqualTo("202402");
        assertThat(history.statEndDate()).isEqualTo(LocalDate.of(2024, 2, 29));
        assertThat(history.started()).isTrue();
        var future = AssessmentPeriod.of("2026-12", today);
        assertThat(future.statEndDate()).isEqualTo(today);
        assertThat(future.started()).isFalse();
        assertThatThrownBy(() -> AssessmentPeriod.of("2026-13", today)).hasMessageContaining("YYYY-MM");
        assertThatThrownBy(() -> AssessmentPeriod.of("2026-2", today)).hasMessageContaining("YYYY-MM");
    }

    @ParameterizedTest
    @CsvSource({"27.5,-35.0,0.0", "30.0,35.0,60.0", "31.5,2.1,33.6", "31.5,-2.1,29.4"})
    void boundsFinalScore(String score, String adjustment, String expected) {
        assertThat(PerformanceScorer.finalScore(new BigDecimal(score), new BigDecimal(adjustment)))
                .isEqualTo(new BigDecimal(expected));
    }

    @ParameterizedTest
    @CsvSource({"0,30.0", "1,29.5", "2,29.0", "60,0.0", "61,0.0"})
    void tasksUseOnlyBaseScoreAndDailyDeduction(long overdueDays, String expected) {
        assertThat(PerformanceScorer.taskScore(overdueDays)).isEqualTo(new BigDecimal(expected));
    }

    @ParameterizedTest
    @CsvSource({
            "2026-11-15,2026-10-25,2026-11-03,true,2,逾期完成（当月起算）：实际完成 2026-11-03 − 考核月初 2026-11-01",
            "2026-11-15,2026-11-05,2026-11-09,true,4,逾期完成：实际完成 2026-11-09 − 预计完成 2026-11-05",
            "2026-11-15,2026-10-25,2026-11-22,false,14,逾期未完成（当月起算）：统计截止 2026-11-15 − 考核月初 2026-11-01",
            "2026-12-01,2026-11-25,,false,5,逾期未完成：考核月末 2026-11-30 − 预计完成 2026-11-25"
    })
    void explainsPenalty(String today, String expected, String actual, boolean completed, int days, String prefix) {
        var period = AssessmentPeriod.of("2026-11", LocalDate.parse(today));
        var issue = new Issue(1, "ISS-1", "工单", "RESOLVED", period.monthStart(), LocalDate.parse(expected),
                actual == null ? null : LocalDate.parse(actual), days, completed);
        var deduction = PerformanceEvaluationRules.deduction(days);
        assertThat(PerformanceScorer.deductionNote(period, issue, deduction))
                .isEqualTo("%s = %d 天，%d × 0.5 = %s 分".formatted(prefix, days, days, deduction));
    }
}
