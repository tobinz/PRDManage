package com.prdmanage.module.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.module.integration.OaFieldCaptureService;
import com.prdmanage.module.integration.OaFieldRow;
import com.prdmanage.module.issue.IssueMapper.Stored;
import com.prdmanage.module.issue.OaIssueSourceMapper.Applied;
import com.prdmanage.module.issue.OaIssueSourceMapper.Flags;
import com.prdmanage.module.issue.OaIssueSourceMapper.Mapping;
import com.prdmanage.module.issue.OaIssueSourceMapper.Product;
import com.prdmanage.module.issue.OaIssueSourceMapper.Result;
import com.prdmanage.module.issue.OaIssueSourceMapper.Source;
import com.prdmanage.module.performance.review.ReviewOaFactMapper;
import com.prdmanage.module.system.OperationAudit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class OaLaggingReplayUnitTest {
    private static final long RUN = 1L;
    private static final CurrentUser ACTOR = new CurrentUser(2L, "TEST", "测试管理员", true);
    private static final OaSyncSettingsService.Settings CONFIG = new OaSyncSettingsService.Settings(
            true, "http://127.0.0.1:8877/TuShu/getWorkflowInfo", "2026-11-20", 20, 3L, 0L, "BSCM04");
    private final OaSyncRunMapper runs = mock(OaSyncRunMapper.class);
    private final OaIssueSyncApplier applier = mock(OaIssueSyncApplier.class);
    private final AtomicReference<Runnable> scheduled = new AtomicReference<>();

    @Test
    void processesFetchedItemsBeforeCountingAndReplayingMissedDanhs() {
        var service = service(List.of("OLD-1", "OLD-2"));
        runScheduled(service);
        var order = inOrder(runs, applier);
        order.verify(runs).applying(RUN, 3, 2);
        order.verify(applier, times(2)).apply(eq(RUN), eq(ACTOR), eq(CONFIG), any(), any(), isNull());
        order.verify(applier).laggingDanhs(Set.of("LIVE"));
        order.verify(runs).replaying(RUN, 2);
        order.verify(applier).applyLagging(eq(RUN), eq(ACTOR), eq(CONFIG), eq("OLD-1"), any(), isNull());
        order.verify(applier).applyLagging(eq(RUN), eq(ACTOR), eq(CONFIG), eq("OLD-2"), any(), isNull());
        order.verify(runs).finish(RUN, null);
    }

    @Test
    void oa009EmptyResponseOnlyReplaysLocalDocuments() {
        runScheduled(service(List.of("OLD-1"), true));
        var order = inOrder(runs, applier);
        order.verify(runs).applying(RUN, 0, 0);
        order.verify(applier).laggingDanhs(Set.of());
        order.verify(runs).replaying(RUN, 1);
        order.verify(applier).applyLagging(eq(RUN), eq(ACTOR), eq(CONFIG), eq("OLD-1"), any(), isNull());
        order.verify(runs).finish(RUN, null);
        verify(applier, never()).apply(eq(RUN), any(), any(), any(), any(), any());
    }

    @Test
    void oa009ReplayFailuresAreIsolatedByDocumentAndIgnoreRetries() {
        for (boolean malformed : List.of(false, true)) {
            var sources = mock(OaIssueSourceMapper.class);
            var capture = mock(OaFieldCaptureService.class);
            var facts = mock(ReviewOaFactMapper.class);
            var actual = applierWithEvidence(sources, capture, facts);
            var failed = new HashMap<String, List<Integer>>();
            when(sources.failedReplay(eq(RUN), any())).thenAnswer(call -> failed.containsKey(call.getArgument(1)));
            doAnswer(call -> {
                OaIssueBatch.Item item = call.getArgument(1);
                assertThat(failed.put(item.danh(), item.numbers())).isNull();
                return null;
            }).when(sources).fail(eq(RUN), any(), eq("REPLAY"), any(), any());
            for (String danh : List.of("OLD-1", "OLD-2")) {
                var raw = JsonNodeFactory.instance.arrayNode();
                raw.addObject().put("DANH", danh);
                when(sources.laggingRawRows(danh)).thenReturn(Optional.of(
                        malformed ? JsonNodeFactory.instance.objectNode() : raw));
                when(sources.find(danh, false)).thenThrow(new IllegalStateException("重放失败样本"));
            }
            for (String danh : List.of("OLD-1", "OLD-2", "OLD-2", "OLD-1")) {
                actual.applyLagging(RUN, ACTOR, CONFIG, danh, new OaWorkflowClient.Token(), null);
            }
            List<Integer> expected = malformed ? List.of() : List.of(1);
            assertThat(failed).containsExactlyInAnyOrderEntriesOf(Map.of("OLD-1", expected, "OLD-2", expected));
            verify(sources, times(2)).fail(eq(RUN), any(), eq("REPLAY"), any(), any());
            verifyNoInteractions(capture, facts);
        }
    }

    @Test
    void oa009SkipsDuplicateReceiptsBeforeAnyReservation() {
        var capture = mock(OaFieldCaptureService.class);
        var sources = mock(OaIssueSourceMapper.class);
        var facts = mock(ReviewOaFactMapper.class);
        var actual = applierWithEvidence(sources, capture, facts);
        var raw = JsonNodeFactory.instance.arrayNode();
        raw.addObject().put("DANH", "LIVE");
        raw.addObject().put("DANH", "LIVE");
        var evidence = List.of(new OaFieldRow(1, Map.of(), false), new OaFieldRow(2, Map.of(), false));
        var lines = OaFieldRow.forDocument(evidence, List.of(1, 2));
        var token = mock(OaWorkflowClient.Token.class);
        when(token.lines(List.of(1, 2))).thenReturn(lines);
        when(capture.already("BSCM04", RUN, "LIVE", lines, false)).thenReturn(true);
        var groups = actual.group(raw, token);
        assertThat(groups).hasSize(1);
        actual.apply(RUN, ACTOR, CONFIG, groups.getFirst(), token, null);
        verify(capture).already("BSCM04", RUN, "LIVE", lines, false);
        verify(capture, never()).save(eq("BSCM04"), eq(RUN), any(), org.mockito.ArgumentMatchers.anyLong(), any());
        verifyNoInteractions(sources, facts);
    }

    private OaIssueSyncApplier applierWithEvidence(OaIssueSourceMapper sources, OaFieldCaptureService capture,
                                                   ReviewOaFactMapper facts) {
        var actual = new OaIssueSyncApplier(null, null, null, sources, null, null, null, transactions(), mock(OperationAudit.class));
        ReflectionTestUtils.setField(actual, "capture", capture);
        ReflectionTestUtils.setField(actual, "reviewFacts", facts);
        return actual;
    }

    @Test
    void stopsBeforeTheNextReplayItemWhenCancelled() {
        var service = service(List.of("OLD-1", "OLD-2"));
        doAnswer(invocation -> {
            service.cancel(RUN, ACTOR);
            return null;
        }).when(applier).applyLagging(eq(RUN), eq(ACTOR), eq(CONFIG), eq("OLD-1"), any(), isNull());
        runScheduled(service);
        verify(runs).replaying(RUN, 2);
        verify(applier, never()).applyLagging(eq(RUN), eq(ACTOR), eq(CONFIG), eq("OLD-2"), any(), isNull());
        verify(runs).finish(RUN, "同步已中断");
    }

    @Test
    void keepsOriginalBatchCountWhenThereIsNoLaggingSource() {
        runScheduled(service(List.of()));
        verify(runs, never()).replaying(eq(RUN), anyInt());
        verify(runs).finish(RUN, null);
    }

    @Test
    void savesLaggingMappingInTimestampPreservingModeAndSkipsAnAlreadyUpgradedSource() {
        var sources = mock(OaIssueSourceMapper.class);
        var mapper = mock(IssueMapper.class);
        var actual = new OaIssueSyncApplier(null, mapper, null, sources, null, null, null, transactions(), mock(OperationAudit.class));
        var capture = mock(OaFieldCaptureService.class);
        var facts = mock(ReviewOaFactMapper.class);
        ReflectionTestUtils.setField(actual, "capture", capture);
        ReflectionTestUtils.setField(actual, "reviewFacts", facts);
        var token = new OaWorkflowClient.Token();
        var rows = JsonNodeFactory.instance.arrayNode();
        rows.addObject().put("DANH", "OLD-1");
        var item = OaIssueBatch.group(rows, token).getFirst();
        var applied = new Applied(null, null, null, Product.NONE);
        var flags = new Flags(false, false, false, false);
        var source = new Source(4L, item.digest(), applied, flags, false, false, 4, Mapping.EMPTY);
        var issue = mock(Stored.class);
        when(issue.id()).thenReturn(4L);
        when(issue.issueNo()).thenReturn("OLD-1");
        when(issue.status()).thenReturn(IssueTypes.Status.CLOSED);
        when(mapper.read(eq(4L), anyBoolean())).thenReturn(Optional.of(issue));
        when(sources.find(eq("OLD-1"), anyBoolean())).thenReturn(Optional.of(source));
        when(sources.laggingRawRows("OLD-1")).thenReturn(Optional.of(rows), Optional.empty());
        actual.applyLagging(RUN, ACTOR, CONFIG, "OLD-1", token, null);
        actual.applyLagging(RUN, ACTOR, CONFIG, "OLD-1", token, null);
        verify(sources).save(false, 4L, item, item.digest(), applied, Mapping.EMPTY, flags, true);
        verify(sources).count(RUN, Result.UPDATED, false);
        verify(sources, never()).count(RUN, Result.UNCHANGED, false);
        verifyNoInteractions(capture, facts);
    }

    @Test
    void firstSkipCountsOnceAndTheNextRunCanCountTheSameDocument() {
        var sources = mock(OaIssueSourceMapper.class);
        var actual = applierWithEvidence(sources, mock(OaFieldCaptureService.class), mock(ReviewOaFactMapper.class));
        var token = new OaWorkflowClient.Token();
        when(sources.laggingRawRows(any())).thenReturn(Optional.empty());
        for (String key : List.of("A", "B", "B", "A")) actual.applyLagging(RUN, ACTOR, CONFIG, key, token, null);
        actual.applyLagging(RUN + 1, ACTOR, CONFIG, "A", new OaWorkflowClient.Token(), null);
        verify(sources, times(2)).count(RUN, Result.UNCHANGED, false);
        verify(sources).count(RUN + 1, Result.UNCHANGED, false);
    }

    @Test
    void failedReplayTransactionCanRetryWithoutConsumingItsDocument() {
        var token = new OaWorkflowClient.Token();
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        Runnable action = () -> {
            if (attempts.incrementAndGet() == 1) throw new IllegalStateException("模拟回滚");
        };
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> token.replayOnce(RUN, "A", action))
                .isInstanceOf(IllegalStateException.class);
        token.replayOnce(RUN, "A", action);
        token.replayOnce(RUN, "A", action);
        assertThat(attempts.get()).isEqualTo(2);
    }

    @Test
    void excludesFetchedDanhsAndRecordsMalformedRowsAsReplayFailure() {
        var sources = mock(OaIssueSourceMapper.class);
        var actual = new OaIssueSyncApplier(null, null, null, sources, null, null, null, transactions(), mock(OperationAudit.class));
        when(sources.laggingDanhs()).thenReturn(List.of("OLD-1", "LIVE", "OLD-2"));
        assertThat(actual.laggingDanhs(Set.of("LIVE"))).containsExactly("OLD-1", "OLD-2");
        when(sources.laggingRawRows("OLD-1")).thenReturn(Optional.of(JsonNodeFactory.instance.objectNode()));
        actual.applyLagging(RUN, ACTOR, CONFIG, "OLD-1", new OaWorkflowClient.Token(), null);
        verify(sources).fail(eq(RUN), any(), eq("REPLAY"), eq("ITEM_WRITE_FAILED"), any());
    }

    private OaSyncRunService service(List<String> lagging) {
        return service(lagging, false);
    }

    private OaSyncRunService service(List<String> lagging, boolean empty) {
        var client = mock(OaWorkflowClient.class);
        var settings = mock(OaSyncSettingsService.class);
        var executor = mock(ExecutorService.class);
        when(executor.submit(any(Runnable.class))).thenAnswer(invocation -> {
            scheduled.set(invocation.getArgument(0));
            return mock(Future.class);
        });
        when(settings.validatedForRun(null)).thenReturn(CONFIG);
        when(runs.create(ACTOR.id(), CONFIG)).thenReturn(RUN);
        var rows = JsonNodeFactory.instance.arrayNode();
        if (!empty) {
            rows.addObject().put("DANH", "LIVE");
            rows.addObject().put("DANH", "LIVE");
            rows.addObject();
        }
        when(client.fetch(eq(CONFIG), any())).thenReturn(rows);
        when(applier.group(eq(rows), any())).thenReturn(OaIssueBatch.group(rows, new OaWorkflowClient.Token()));
        when(applier.laggingDanhs(empty ? Set.of() : Set.of("LIVE"))).thenReturn(lagging);
        return new OaSyncRunService(runs, settings, client, applier, executor, mock(OperationAudit.class), transactions(),
                mock(com.prdmanage.module.performance.review.ReviewCoverageReconciler.class));
    }

    private void runScheduled(OaSyncRunService service) {
        service.start(ACTOR, null);
        scheduled.get().run();
    }

    private static TransactionTemplate transactions() {
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        return new TransactionTemplate(manager);
    }
}
