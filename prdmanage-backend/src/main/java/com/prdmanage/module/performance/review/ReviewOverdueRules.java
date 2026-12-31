package com.prdmanage.module.performance.review;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

final class ReviewOverdueRules {
    private ReviewOverdueRules() {}

    static int days(LocalDate planned, LocalDate completed, LocalDate cutoff) {
        if (planned==null || !planned.isBefore(cutoff)) return 0;
        LocalDate end = completed == null || completed.isAfter(cutoff) ? cutoff : completed;
        LocalDate start = cutoff.withDayOfMonth(1);
        if (!planned.isBefore(start)) start=planned.plusDays(1);
        return end.isBefore(start) ? 0 : (int) ChronoUnit.DAYS.between(start,end)+1;
    }
}
