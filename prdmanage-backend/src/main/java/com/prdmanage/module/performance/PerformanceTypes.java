package com.prdmanage.module.performance;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.prdmanage.module.system.SystemChecks;
import java.math.BigDecimal;
import java.time.LocalDate;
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

    record Person(long userId, String userNo, String displayName, String departmentName, String status) {
    }

    record Totals(int appliedCount, int carriedOverCount, int totalCount, int completedCount,
                  int overdueCompletedCount, int incompleteCount, int overdueIncompleteCount, long overdueDays) {
    }

    record Row(@JsonUnwrapped Person person, int appliedCount, int carriedOverCount, int totalCount,
               int completedCount, int overdueCompletedCount, int incompleteCount, int overdueIncompleteCount,
               BigDecimal score, BigDecimal adjustmentScore, BigDecimal finalScore) {
    }

    record MonthPage(String month, List<Row> items, int total, int pageNum, int pageSize) {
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

    record ScoreDetail(String month, LocalDate statEndDate, long userId, String displayName,
                       @JsonUnwrapped PerformanceScorer.Score calculation, List<Penalty> penalties,
                       BigDecimal adjustmentScore, BigDecimal finalScore, BigDecimal maxFinalScore,
                       int adjustmentCount, boolean adjustmentsVisible, boolean adjustmentScopeAllowed,
                       List<ScoreAdjustment> adjustments) {
    }
}
