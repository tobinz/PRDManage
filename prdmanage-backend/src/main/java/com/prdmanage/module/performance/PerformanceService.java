package com.prdmanage.module.performance;

import static com.prdmanage.module.performance.PerformanceEvaluationRules.ADJUSTMENT_MODULE;
import static com.prdmanage.module.performance.PerformanceEvaluationRules.deduction;
import static com.prdmanage.module.performance.PerformanceEvaluationRules.peopleScope;
import static com.prdmanage.module.performance.PerformanceTypes.*;

import com.prdmanage.common.BusinessClock;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.common.PageResult;
import com.prdmanage.module.access.ObjectKey;
import com.prdmanage.module.access.ObjectScopePolicy;
import com.prdmanage.module.access.ObjectScopePolicy.SqlScope;
import com.prdmanage.module.access.TargetType;
import com.prdmanage.module.performance.PerformanceEvaluationRules.AssessmentPeriod;
import com.prdmanage.module.performance.PerformanceMapper.Aggregate;
import com.prdmanage.module.performance.PerformanceMapper.PeopleFilter;
import com.prdmanage.module.performance.PerformanceMapper.PenaltyRow;
import com.prdmanage.module.system.SystemChecks;
import com.prdmanage.module.system.permission.PermissionService;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class PerformanceService {

    private static final String MODULE = "PERFORMANCE";

    private final PerformanceMapper mapper;
    private final PermissionService permissions;
    private final ObjectScopePolicy access;
    private final BusinessClock clock;

    PerformanceService(PerformanceMapper mapper, PermissionService permissions, ObjectScopePolicy access,
                       BusinessClock clock) {
        this.mapper = mapper;
        this.permissions = permissions;
        this.access = access;
        this.clock = clock;
    }

    public MonthPage list(CurrentUser actor, String month, String q, boolean includeInactive, int pageNum, int pageSize) {
        var period = period(month);
        var page = SystemChecks.page(pageNum, pageSize);
        var filter = people(actor, q, includeInactive, null);
        int count = mapper.countPeople(filter);
        var items = page.offset() < count ? rows(actor, period, filter, page.offset(), page.size()) : List.<Row>of();
        return new MonthPage(period.month(), items, count, pageNum, pageSize);
    }

    public ScoreDetail scoreDetail(CurrentUser actor, long userId, String month) {
        var period = period(month);
        var filter = people(actor, null, true, userId);
        var scope = issueScope(actor);
        var entries = mapper.totals(filter, period, scope, 0, 1);
        var byPerson = entries.stream().findFirst().orElseThrow(SystemChecks::notFound);
        boolean adjustmentScopeAllowed = mapper.personInScope(userId, peopleScope(permissions, actor,
                ADJUSTMENT_MODULE, "u"));
        boolean adjustmentsVisible = permissions.hasAction(actor, ADJUSTMENT_MODULE, "VIEW") && adjustmentScopeAllowed;
        var penalties = mapper.penalties(userId, period, scope).stream()
                .map(row -> penalty(period, row, adjustmentsVisible)).toList();
        var calculation = score(byPerson.totals());
        var adjustmentScore = byPerson.adjustmentScore();
        var adjustments = adjustmentsVisible ? visibleAdjustments(actor, userId, period.compactMonth())
                : List.<ScoreAdjustment>of();
        return new ScoreDetail(period.month(), period.statEndDate(), userId, byPerson.displayName(),
                calculation, penalties, adjustmentScore, PerformanceScorer.finalScore(calculation.score(), adjustmentScore),
                PerformanceScorer.MAX_FINAL, byPerson.adjustmentCount(), adjustmentsVisible, adjustmentScopeAllowed,
                adjustments);
    }

    private static Penalty penalty(AssessmentPeriod period, PenaltyRow row, boolean adjustmentsVisible) {
        var issue = row.issue();
        var value = deduction(issue.overdueDays());
        return new Penalty(issue, value, PerformanceScorer.deductionNote(period, issue, value), row.adjustmentScore(),
                adjustmentsVisible ? row.adjustmentId() : null);
    }

    private List<ScoreAdjustment> visibleAdjustments(CurrentUser actor, long userId, String compactMonth) {
        return mapper.scoreAdjustments(userId, compactMonth).stream()
                .map(row -> row.withBusinessVisibility(canReadBusiness(actor, row))).toList();
    }

    private boolean canReadBusiness(CurrentUser actor, ScoreAdjustment row) {
        return row.businessId() != null && row.businessName() != null
                && permissions.hasAction(actor, row.moduleType(), "VIEW")
                && access.mayRead(actor, new ObjectKey(TargetType.valueOf(row.moduleType()), row.businessId()));
    }

    public PageResult<Issue> issues(CurrentUser actor, long userId, String month, String metricName, int pageNum, int pageSize) {
        var period = period(month);
        var metric = Metric.parse(metricName);
        var page = SystemChecks.page(pageNum, pageSize);
        mapper.person(people(actor, null, true, userId)).orElseThrow(SystemChecks::notFound);
        var scope = issueScope(actor);
        int count = mapper.countIssues(userId, period, scope, metric);
        var items = page.offset() < count ? mapper.issues(userId, period, scope, metric, page) : List.<Issue>of();
        return new PageResult<>(items, count, pageNum, pageSize);
    }

    public List<Row> export(CurrentUser actor, String month, String q, boolean includeInactive, long offset, int limit) {
        return rows(actor, period(month), people(actor, q, includeInactive, null), offset, limit);
    }

    private List<Row> rows(CurrentUser actor, AssessmentPeriod period, PeopleFilter filter, long offset, int limit) {
        return mapper.totals(filter, period, issueScope(actor), offset, limit).stream().map(PerformanceService::row).toList();
    }

    private AssessmentPeriod period(String month) {
        return AssessmentPeriod.of(month, clock.businessDate());
    }

    private PeopleFilter people(CurrentUser actor, String q, boolean includeInactive, Long userId) {
        return new PeopleFilter(SystemChecks.text(q), includeInactive, peopleScope(permissions, actor, MODULE, "u"), userId);
    }

    private SqlScope issueScope(CurrentUser actor) {
        return access.scope(actor, TargetType.ISSUE, "i");
    }

    private static Row row(Aggregate aggregate) {
        var totals = aggregate.totals();
        var rawScore = score(totals).score();
        var adjustmentScore = aggregate.adjustmentScore();
        return new Row(aggregate.person(), totals.appliedCount(), totals.carriedOverCount(), totals.totalCount(),
                totals.completedCount(), totals.overdueCompletedCount(), totals.incompleteCount(), totals.overdueIncompleteCount(),
                rawScore, adjustmentScore, PerformanceScorer.finalScore(rawScore, adjustmentScore));
    }

    private static PerformanceScorer.Score score(Totals totals) {
        return PerformanceScorer.calculate(totals.appliedCount(), totals.completedCount(), totals.overdueDays());
    }
}
