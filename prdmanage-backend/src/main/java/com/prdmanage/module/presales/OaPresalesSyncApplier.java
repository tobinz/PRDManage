package com.prdmanage.module.presales;

import static com.prdmanage.module.issue.OaSyncRunMapper.Result.*;

import com.prdmanage.common.ApiException;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.common.OaExpectedDate;
import com.prdmanage.module.integration.OaFieldCaptureService;
import com.prdmanage.module.integration.OaFieldRow;
import com.prdmanage.module.issue.OaIssueReferences;
import com.prdmanage.module.issue.OaIssueReferences.Cache;
import com.prdmanage.module.issue.OaSyncRunMapper;
import com.prdmanage.module.issue.OaWorkflowClient.Token;
import com.prdmanage.module.presales.OaPresalesBatch.Item;
import com.prdmanage.module.presales.OaPresalesSourceMapper.Source;
import com.prdmanage.module.presales.PresalesMapper.Stored;
import com.prdmanage.module.system.OperationAudit;
import com.prdmanage.module.system.SecurityAuditEvents;
import com.prdmanage.module.system.SecurityAuditEvents.OaChange;
import java.sql.SQLException;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class OaPresalesSyncApplier {
    @org.springframework.beans.factory.annotation.Autowired
    private com.prdmanage.module.performance.review.ReviewOaFactMapper reviewFacts;
    @org.springframework.beans.factory.annotation.Autowired
    private OaFieldCaptureService capture;
    private static final Logger LOG = LoggerFactory.getLogger(OaPresalesSyncApplier.class);
    private static final int ATTEMPTS = 3;
    private final PresalesMapper supports;
    private final PresalesRelations relations;
    private final PresalesService service;
    private final OaPresalesSourceMapper sources;
    private final OaIssueReferences references;
    private final OaPresalesMerge merge;
    private final TransactionTemplate writes;
    private final OperationAudit audit;

    OaPresalesSyncApplier(PresalesMapper supports, PresalesRelations relations, PresalesService service,
                          OaPresalesSourceMapper sources, OaIssueReferences references,
                          OaPresalesMerge merge, TransactionTemplate transaction, OperationAudit audit) {
        this.supports = supports;
        this.relations = relations;
        this.service = service;
        this.sources = sources;
        this.references = references;
        this.merge = merge;
        this.audit = audit;
        writes = new TransactionTemplate(transaction.getTransactionManager());
        writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    Cache newCache() {
        return references.newCache();
    }

    // Only the terminal transaction may expose a new date. Unfinished batches lose these candidates.
    record PendingDate(long id, long priorVersion, String hash, OaExpectedDate before, OaExpectedDate after) {}

    void publishDates(long run, CurrentUser actor, List<PendingDate> dates) {
        for (var date : dates) {
            sources.publishDate(date);
            audit.record(actor.id(), "PRESALES_SUPPORT", date.id(), "OA_EXPECTED_DATE",
                    SecurityAuditEvents.oaSummary(run, Set.of(OaChange.SOURCE))
                            .put("expectedState", date.after().state()));
        }
    }

    PendingDate apply(OaSyncRunMapper runs, long run, CurrentUser actor, Item item, Token token, Cache cache) {
        token.check();
        var input = new Input(runs, run, actor, item, token, cache, item.digest(), item.lines(token));
        if (!OaPresalesBatch.validDanh(item.danh())) {
            fail(input, "GROUP", "INVALID_DANH", "OA 单号为空或超过 64 个字符");
            return null;
        }
        if (input.lines().stream().anyMatch(line -> line.row().rejected())) {
            fail(input, "GROUP", "OA_FIELD_CONFLICT", "来源字段冲突或无法无损保存");
            return null;
        }
        return OaFieldCaptureService.withDocument(item.workflow().name(), run, item.danh(), () -> applyDocument(input));
    }

    private PendingDate applyDocument(Input input) {
        try {
            return retry(input);
        } catch (CancellationException | OaFieldCaptureService.ExpiredBatch cancelled) {
            throw cancelled;
        } catch (RuntimeException failure) {
            var error = describe(failure);
            fail(input, "APPLY", error.code(), error.reason());
            return null;
        }
    }

    private PendingDate retry(Input input) {
        for (int attempt = 1; ; attempt++) {
            input.token().check();
            if (already(input, false)) return null;
            capture.beforeReservation(input.item().workflow().name(), input.run(), input.item().danh());
            try {
                var seen = peek(input.item());
                if (!input.item().legacy() && seen.support() == null && input.item().date("SHENQRQ").value() == null) {
                    fail(input, "GROUP", "INVALID_PROPOSED_DATE", "申请日期无效或存在冲突");
                    return null;
                }
                var reserved = unchanged(input, seen) || seen.historicalClosure() ? null : merge.reserve(input.cache(), input.item(),
                        seen.support(), seen.source(), input.token());
                return writes.execute(tx -> {
                    var item = input.item();
                    var previous = seen.previousDate();
                    var expected = item.serviceDate() ? OaExpectedDate.resolve(item.rows(), previous.date()) : null;
                    write(input, seen, reserved, item.serviceDate() ? previous : null);
                    // Keep the original project → support → source → run lock order. Cancellation
                    // can still mark the run while business validation or auditing is in progress.
                    if (already(input, true)) {
                        tx.setRollbackOnly();
                        input.cache().invalidate();
                        return null;
                    }
                    long id = seen.source()==null ? sources.find(item.workflow(),item.danh(),false).orElseThrow().supportId()
                            : seen.source().supportId();
                    capture.save(item.workflow().name(), input.run(), item.danh(), id, input.lines());
                    reviewFacts.observe(item.workflow().name(),item.danh(),id,input.run(),item.rows(),expected);
                    input.token().check();
                    if (expected == null || expected.equals(previous)) return null;
                    return new PendingDate(id, seen.support() == null ? -1 : seen.support().version(),
                            input.hash(), previous, expected);
                });
            } catch (RuntimeException failure) {
                if (failure instanceof CancellationException) throw failure;
                if (already(input, false)) {
                    input.cache().invalidate();
                    return null;
                }
                if (attempt >= ATTEMPTS || !retryable(failure)) throw failure;
                input.cache().invalidate();
            }
        }
    }

    private boolean already(Input input, boolean locked) {
        Item item = input.item();
        return capture.already(item.workflow().name(), input.run(), item.danh(), input.lines(), locked)
                || sources.failed(input.run(), item);
    }

    private Seen peek(Item item) {
        var source = sources.find(item.workflow(), item.danh(), false).orElse(null);
        var support = source == null ? null : supports.read(source.supportId(), false).orElseThrow(PresalesRules::notFound);
        return new Seen(source, support);
    }

    private void write(Input input, Seen seen, OaPresalesMerge.Prepared prepared, OaExpectedDate expected) {
        input.token().check();
        if (unchanged(input, seen)) {
            verify(input.item(), seen);
            countUnchanged(input, seen);
            return;
        }
        boolean frozen = seen.historicalClosure();
        var project = frozen ? null : merge.project(input.actor(), input.cache(), input.item(), seen.support(), seen.source(), prepared);
        verify(input.item(), seen);
        String number = number(input.item(), seen.support());
        var currentOwners = seen.support() == null ? List.<Long>of() : relations.owners(seen.support().id());
        var change = frozen ? merge.frozen(input.item(), seen.support(), seen.source(), currentOwners, number, expected)
                : merge.merge(input.actor(), input.cache(), input.item(), seen.support(), seen.source(),
                        project, currentOwners, prepared, number, expected);
        input.token().check();
        save(input, seen, change, frozen);
    }

    private void save(Input input, Seen seen, OaPresalesMerge.Change change, boolean frozen) {
        var support = seen.support();
        boolean insert = support == null;
        long id = insert ? service.createFromOa(input.item().workflow(), input.actor(), change.write(), input.run()) : support.id();
        boolean businessAudit = insert || (frozen
                ? service.updateFrozenFromOa(input.actor(), support, change.write(), input.run())
                : service.updateFromOa(input.actor(), support, change.write(), input.run()));
        sources.applyExtras(id, support, change, seen.source(), businessAudit);
        sources.save(insert, id, input.item(), input.hash(), change.applied(), change.mapping(),
                change.pendingCustomer(), change.pendingConflict());
        if (!businessAudit) auditSourceChange(input, seen.source(), change);
        input.runs().count(input.run(), insert ? CREATED : UPDATED, change.pendingCustomer() || change.pendingConflict());
    }

    private void auditSourceChange(Input input, Source before, OaPresalesMerge.Change change) {
        var kinds = EnumSet.noneOf(OaChange.class);
        if (input.item().serviceDate() || !before.hash().equals(input.hash()) || !before.applied().equals(change.applied())
                || !before.mapping().equals(change.mapping())) kinds.add(OaChange.SOURCE);
        if (before.pendingCustomer() != change.pendingCustomer() || before.pendingConflict() != change.pendingConflict()
                || before.reviewedHash() != null) kinds.add(OaChange.REVIEW_FLAGS);
        if (!kinds.isEmpty()) auditMissingChange(input, before.supportId(), kinds);
    }

    private void countUnchanged(Input input, Seen seen) {
        var source = seen.source();
        var support = seen.support();
        sources.refreshSupplemental(support.id(), input.item());
        var owners = relations.owners(support.id());
        boolean unreviewed = !input.hash().equals(source.reviewedHash()) && sources.hasManualDivergence(support, owners, source);
        if (unreviewed && sources.flagManualDivergence(support.id())) {
            auditMissingChange(input, support.id(), Set.of(OaChange.REVIEW_FLAGS));
        }
        input.runs().count(input.run(), UNCHANGED, unreviewed || source.pending());
    }

    private void auditMissingChange(Input input, long supportId, Set<OaChange> changes) {
        audit.record(input.actor().id(), "PRESALES_SUPPORT", supportId, "OA_UPDATE",
                SecurityAuditEvents.oaSummary(input.run(), changes));
    }

    private void verify(Item item, Seen seen) {
        var support = seen.support() == null ? null : supports.read(seen.support().id(), true).orElse(null);
        var source = sources.find(item.workflow(), item.danh(), true).orElse(null);
        if (!Objects.equals(support, seen.support()) || !Objects.equals(source, seen.source())) {
            throw PresalesRules.versionConflict();
        }
    }

    private String number(Item item, Stored support) {
        if (support != null && item.danh().equals(support.supportNo())) return support.supportNo();
        Long occupied = supports.idByNumber(item.danh(), item.workflow());
        if (occupied == null) return item.danh();
        if (support != null) return support.supportNo();
        throw numberConflict();
    }

    private static boolean unchanged(Input input, Seen seen) {
        return seen.source() != null && input.hash().equals(seen.source().hash())
                && (!input.item().serviceDate() || seen.previousDate().equals(
                        OaExpectedDate.resolve(input.item().rows(), seen.previousDate().date())))
                && input.item().danh().equals(seen.support().supportNo());
    }

    private static boolean retryable(RuntimeException failure) {
        return failure instanceof ConcurrencyFailureException || failure instanceof OaIssueReferences.RetryArchive
                || failure instanceof DuplicateKeyException duplicate && PresalesMapper.numberConflict(duplicate)
                || failure instanceof ApiException api && "VERSION_CONFLICT".equals(api.errorCode());
    }

    private static ApiException numberConflict() {
        return new ApiException(HttpStatus.CONFLICT, "OA_SUPPORT_NO_CONFLICT", "OA 单号已被其他售前记录占用");
    }

    private static Failure describe(RuntimeException failure) {
        if (failure instanceof DuplicateKeyException duplicate && PresalesMapper.numberConflict(duplicate)) failure = numberConflict();
        if (failure instanceof ApiException api) return new Failure(api.errorCode(), api.getMessage());
        String reason = "售前记录、档案或来源写入失败";
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                reason += "（数据库错误 " + sql.getErrorCode() + "，SQLState " + sql.getSQLState() + "）";
                break;
            }
        }
        return new Failure("ITEM_WRITE_FAILED", reason);
    }

    private void fail(Input input, String stage, String code, String reason) {
        var item = input.item();
        try {
            boolean recorded = Boolean.TRUE.equals(writes.execute(tx -> {
                input.token().check();
                sources.lockFailureRun(input.run(), item.workflow());
                if (sources.failed(input.run(), item)) return false;
                if (OaPresalesBatch.validDanh(item.danh()) && input.lines().stream().noneMatch(line -> line.row().rejected())
                        && capture.already(item.workflow().name(), input.run(), item.danh(), input.lines(), false)) {
                    return false;
                }
                input.runs().fail(input.run(), item.danh(), item.numbers(), String.join("、",
                                item.values(item.workflow() == PresalesTypes.Workflow.BSAL05 ? "SHENQRQ" : "GUIDRQ")),
                        stage, code, reason, item.rows().toString());
                return true;
            }));
            if (recorded) LOG.warn("OA presales sync {} item failed stage={} errorCode={}", input.run(), stage, code);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException failure) {
            throw new IllegalStateException("无法保存失败明细和计数，已停止处理本批", failure);
        }
    }

    private record Seen(Source source, Stored support) {
        OaExpectedDate previousDate() {
            var mapping = source == null ? OaPresalesSourceMapper.Mapping.EMPTY : source.mapping();
            return new OaExpectedDate(mapping.expectedState(), mapping.trustedDate());
        }

        boolean historicalClosure() {
            return OaPresalesLifecycle.historicallyClosed(support, source);
        }
    }
    private record Input(OaSyncRunMapper runs, long run, CurrentUser actor, Item item, Token token, Cache cache,
                         String hash, List<OaFieldRow.Line> lines) {}
    private record Failure(String code, String reason) {}
}
