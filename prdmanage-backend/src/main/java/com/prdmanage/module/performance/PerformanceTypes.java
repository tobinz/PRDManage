package com.prdmanage.module.performance;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.prdmanage.module.system.SystemChecks;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;

final class PerformanceTypes {

    private PerformanceTypes() {
    }

    enum Metric {
        APPLIED("applied"),
        CARRIED_OVER("NOT applied"),
        TOTAL("TRUE"),
        COMPLETED("completed"),
        OVERDUE_COMPLETED("completed AND overdue_days > 0"),
        INCOMPLETE("NOT completed"),
        OVERDUE_INCOMPLETE("NOT completed AND overdue_days > 0");

        final String predicate;

        Metric(String predicate) {
            this.predicate = predicate;
        }

        static Metric parse(String value) {
            try {
                return valueOf(value);
            } catch (IllegalArgumentException failure) {
                throw SystemChecks.field("metric", "请选择有效的考核指标");
            }
        }

        String count() {
            return "COUNT(CASE WHEN " + predicate + " THEN issue_id END)";
        }
    }

    record Person(long userId, String userNo, String displayName, String departmentName, String status,
                  String employmentStatus) {
    }

    record Totals(int appliedCount, int carriedOverCount, int totalCount, int completedCount,
                  int overdueCompletedCount, int incompleteCount, int overdueIncompleteCount, long overdueDays) {
    }

    record Row(@JsonUnwrapped Person person, int appliedCount, int carriedOverCount, int totalCount,
               int completedCount, int overdueCompletedCount, int incompleteCount, int overdueIncompleteCount,
               BigDecimal score, BigDecimal adjustmentScore, BigDecimal finalScore) {
    }

    record TaskRow(@JsonUnwrapped Person person, int totalCount, int completedCount, int overdueCompletedCount,
                   int incompleteCount, int overdueIncompleteCount, BigDecimal score, BigDecimal adjustmentScore,
                   BigDecimal finalScore) {
    }

    record MonthPage<T>(String month, List<T> items, int total, int pageNum, int pageSize) {
    }

    enum Dimension {
        ISSUE, TASK, TOTAL;

        static Dimension parse(String value) {
            try {
                return valueOf(value);
            } catch (IllegalArgumentException failure) {
                throw SystemChecks.field("dimension", "请选择有效的绩效分析维度");
            }
        }
    }

    record AnalysisQuery(String month, Dimension dimension, List<Long> trendUserIds, Long compareUserId,
                         boolean includeInactive, boolean includeDeparted) {
        private static final int MAX_TREND_PEOPLE = 20;

        static AnalysisQuery parse(String month, String dimension, List<String> trendUserIds, String compareUserId,
                                   boolean includeInactive, boolean includeDeparted) {
            var trendIds = new LinkedHashSet<Long>();
            for (String id : trendUserIds) {
                trendIds.add(positiveId(id, "trendUserIds"));
                if (trendIds.size() > MAX_TREND_PEOPLE) {
                    throw SystemChecks.field("trendUserIds", "绩效走势最多可选择 20 人");
                }
            }
            Long compareId = compareUserId == null ? null : positiveId(compareUserId, "compareUserId");
            return new AnalysisQuery(month, Dimension.parse(dimension), List.copyOf(trendIds), compareId,
                    includeInactive, includeDeparted);
        }

        private static long positiveId(String value, String field) {
            if (value.matches("[1-9][0-9]{0,18}")) {
                try {
                    return Long.parseLong(value);
                } catch (NumberFormatException failure) {
                    throw SystemChecks.field(field, "人员 ID 超出有效范围");
                }
            }
            throw SystemChecks.field(field, "人员 ID 应为正整数的十进制字符串");
        }
    }

    record Point(String month, BigDecimal score) {
    }

    record Trend(Person person, List<Point> points) {
    }

    record Comparison(Person person, List<Point> current, List<Point> previous) {
    }

    record Analysis(Dimension dimension, LocalDate statEndDate, boolean futureMonth, List<String> trendMonths,
                    List<Trend> trends, Comparison comparison) {
    }

    record Issue(long id, String issueNo, String title, String status, LocalDate proposedOn,
                 LocalDate expectedCompletionDate, LocalDate actualCompletionDate, int overdueDays,
                 @JsonIgnore boolean completed) {
    }

    record Penalty(@JsonUnwrapped Issue issue, BigDecimal deduction, String deductionNote,
                   BigDecimal adjustmentScore, Long adjustmentId) {
    }

    record ScoreAdjustment(long id, String assessmentMonth, String moduleType, Long businessId,
                           String businessNo, String businessName, boolean businessReadable, BigDecimal adjustmentScore,
                           String description, long adjustedBy, String adjustedByName, LocalDate adjustedOn) {

        ScoreAdjustment withBusinessVisibility(boolean readable) {
            return new ScoreAdjustment(id, assessmentMonth, moduleType, businessId, businessNo,
                    readable ? businessName : null, readable, adjustmentScore, description, adjustedBy, adjustedByName, adjustedOn);
        }
    }

    enum AdjustmentDimension {
        ISSUE("a.module_type IN ('ISSUE','PRESALES_SUPPORT','OTHER')"),
        TASK("a.module_type='RD_PROJECT'");

        final String predicate;

        AdjustmentDimension(String predicate) {
            this.predicate = predicate;
        }

        static AdjustmentDimension parse(String value) {
            try {
                return valueOf(value);
            } catch (IllegalArgumentException failure) {
                throw SystemChecks.field("dimension", "请选择需求与BUG或研发任务维度");
            }
        }
    }

    record MonthlyAdjustments(String month, AdjustmentDimension dimension, long userId, String displayName,
                              BigDecimal adjustmentScore, int adjustmentCount, boolean adjustmentsVisible,
                              boolean adjustmentScopeAllowed, List<ScoreAdjustment> items) {
    }

    record ScoreDetail(String month, LocalDate statEndDate, long userId, String displayName,
                       @JsonUnwrapped PerformanceScorer.Score calculation, List<Penalty> penalties,
                       BigDecimal adjustmentScore, BigDecimal finalScore, BigDecimal maxFinalScore,
                       int adjustmentCount, boolean adjustmentsVisible, boolean adjustmentScopeAllowed,
                       List<ScoreAdjustment> adjustments) {
    }

    record TaskPenalty(long id, String taskNo, String name, String status, boolean archived, boolean completed,
                       LocalDate plannedEndDate, LocalDate actualEndDate, int overdueDays, BigDecimal deduction,
                       String deductionNote) {
    }

    record TaskScoreDetail(String month, LocalDate statEndDate, long userId, String displayName,
                           @JsonUnwrapped PerformanceScorer.TaskScore calculation, boolean tasksVisible,
                           List<TaskPenalty> penalties, BigDecimal adjustmentScore, BigDecimal finalScore,
                           BigDecimal maxFinalScore, int adjustmentCount, boolean adjustmentsVisible,
                           boolean adjustmentScopeAllowed, List<ScoreAdjustment> adjustments) {
    }
}
