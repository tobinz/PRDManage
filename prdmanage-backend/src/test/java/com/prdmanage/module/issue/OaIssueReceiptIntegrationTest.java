package com.prdmanage.module.issue;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.module.integration.OaFieldDecoder;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "PRD_OA_SYNC_IT", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext
class OaIssueReceiptIntegrationTest {
    @Autowired JdbcClient db;
    @Autowired ObjectMapper json;
    @Autowired OaIssueSyncApplier applier;
    @Autowired OaSyncRunMapper runs;
    @Autowired OaSyncSettingsService settings;
    @Autowired TransactionTemplate tx;
    private CurrentUser actor;
    private OaSyncSettingsService.Settings config;

    @DynamicPropertySource
    static void guard(DynamicPropertyRegistry properties) {
        assertThat(System.getenv("PRD_DB_NAME")).isEqualTo("prdmanage_oa_it");
        assertThat(System.getenv("PRD_JDBC_URL")).isNull();
        assertThat(System.getenv("PRD_DB_HOST")).isEqualTo("127.0.0.1");
        assertThat(System.getenv("PRD_REDIS_HOST")).isEqualTo("127.0.0.1");
        assertThat(System.getenv("PRD_DB_PORT")).matches("[0-9]+").isNotEqualTo("13327");
        assertThat(System.getenv("PRD_REDIS_PORT")).matches("[0-9]+").isNotEqualTo("16327");
        properties.add("PRD_OA_SCHEDULER_ENABLED", () -> "false");
        properties.add("prdmanage.oa-sync.allowed-urls", () -> "http://127.0.0.1:28999/TuShu/getWorkflowInfo");
    }

    @BeforeEach
    void identity() {
        assertThat(db.sql("SELECT DATABASE()").query(String.class).single()).isEqualTo("prdmanage_oa_it");
        actor = db.sql("""
                SELECT id,user_no,display_name,is_system_admin AS system_admin FROM t_user
                WHERE is_system_admin=1 AND status='ACTIVE' ORDER BY id LIMIT 1
                """).query(CurrentUser.class).single();
        config = settings.get();
    }

    private record Work(long run, OaWorkflowClient.Token token, List<OaIssueBatch.Item> items) {}

    private Work prepare(List<String> keys) throws Exception {
        var rows = keys.stream().map(key -> Map.of("DANH", key, "SHENQRQ", "2026-12-01",
                "KEHMC", key + "客户", "XIANGXMS", "验收样本", "SHENQR", key + "申请人",
                "CHANPXH", key + "型号", "WENTCLGCS", key + "工程师", "RENWULX", "问题")).toList();
        var data = OaFieldDecoder.decode(json, "BSCM04", json.writeValueAsBytes(Map.of("code","0","data",rows)));
        long run = tx.execute(status -> runs.create(actor.id(), config));
        var token = new OaWorkflowClient.Token();
        token.bind(runs.batches(), run);
        runs.fetching(run);
        runs.batches().dispatch("BSCM04", run);
        runs.batches().received("BSCM04", run, rows.size());
        ReflectionTestUtils.setField(token, "rows", data.rows());
        var items = applier.group(data.business(), token);
        runs.applying(run, rows.size(), items.size());
        return new Work(run, token, items);
    }

    private void finish(long run) {
        tx.executeWithoutResult(status -> assertThat(runs.finish(run, null)).isTrue());
        assertThat(runs.get(run).status()).isEqualTo("SUCCEEDED");
    }

    private void apply(Work work, OaIssueBatch.Item item) {
        applier.apply(work.run(), actor, config, item, work.token(), applier.newCache());
    }

    private static void race(Runnable task) throws Exception {
        var ready = new CyclicBarrier(2);
        java.util.concurrent.Callable<Void> work = () -> {
            ready.await(10, TimeUnit.SECONDS);
            task.run();
            return null;
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(work);
            var right = pool.submit(work);
            left.get(20, TimeUnit.SECONDS);
            right.get(20, TimeUnit.SECONDS);
        }
    }

    @Test
    void concurrentCallbacksReserveOneSetOfNumbersAndRejectExpiredBatches() throws Exception {
        var expected = reservationDelta(false);
        assertThat(expected).containsEntry("CUSTOMER", 1L).containsEntry("OA_HARDWARE", 1L);
        assertThat(reservationDelta(true)).isEqualTo(expected);
        var stale = prepare(List.of("STALE" + UUID.randomUUID().toString().substring(0,10)));
        tx.executeWithoutResult(status -> runs.finish(stale.run(), "服务重启，同步中断"));
        var before = sequences();
        assertThatThrownBy(() -> apply(stale, stale.items().getFirst())).isInstanceOf(IllegalStateException.class);
        assertThat(sequences()).isEqualTo(before);
        assertThat(runs.get(stale.run()).processedCount()).isZero();
    }

    private Map<String, Long> reservationDelta(boolean concurrent) throws Exception {
        var key = "ID" + UUID.randomUUID().toString().substring(0, 10);
        var work = prepare(List.of(key));
        var before = sequences();
        Runnable callback = () -> apply(work, work.items().getFirst());
        if (concurrent) race(callback);
        else callback.run();
        finish(work.run());
        callback.run();
        assertThat(runs.get(work.run()).processedCount()).isOne();
        assertThat(runs.get(work.run()).createdCount()).isOne();
        assertThat(db.sql("SELECT COUNT(*) FROM t_issue i JOIN t_issue_oa_source s ON s.issue_id=i.id WHERE s.danh=?")
                .param(key).query(Integer.class).single()).isOne();
        for (String table : List.of("t_review_observation","t_oa_field_document","t_oa_field_bscm04")) {
            assertThat(db.sql("SELECT COUNT(*) FROM " + table + " WHERE workflow_type='BSCM04' AND run_id=?")
                    .param(work.run()).query(Integer.class).single()).isOne();
        }
        var result = sequences();
        result.replaceAll((name, value) -> value - before.get(name));
        return result;
    }

    private Map<String, Long> sequences() {
        var values = new java.util.HashMap<String, Long>();
        db.sql("SELECT sequence_key,next_value FROM t_number_sequence WHERE sequence_key IN ('CUSTOMER','OA_PROJECT','OA_HARDWARE')")
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getLong(2))).list()
                .forEach(entry -> values.put(entry.getKey(), entry.getValue()));
        return values;
    }

    @Test
    void reorderedConcurrentReplaysCountOneUpgradeAndOneFirstSkip() throws Exception {
        var prefix = UUID.randomUUID().toString().substring(0, 10);
        var first = prefix + "A";
        var second = prefix + "B";
        var live = prepare(List.of(first, second));
        live.items().forEach(item -> apply(live, item));
        finish(live.run());
        assertThat(db.sql("UPDATE t_issue_oa_source SET mapping_version=5 WHERE danh=?").param(first).update()).isOne();

        var work = prepare(List.of());
        long run = work.run();
        runs.replaying(run, 2);
        race(() -> applier.applyLagging(run, actor, config, first, work.token(), applier.newCache()));
        for (var key : List.of(second, first, second)) {
            applier.applyLagging(run, actor, config, key, work.token(), applier.newCache());
        }
        finish(run);
        var result = runs.get(run);
        assertThat(result.totalCount()).isEqualTo(2);
        assertThat(result.processedCount()).isEqualTo(2);
        assertThat(result.updatedCount()).isOne();
        assertThat(result.unchangedCount()).isOne();
        assertThat(result.rawRowCount()).isZero();
        var late = new OaWorkflowClient.Token();
        late.bind(runs.batches(), run);
        assertThatThrownBy(() -> applier.applyLagging(run, actor, config, second, late, applier.newCache()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("重放批次");
        assertThat(runs.get(run)).isEqualTo(result);
        for (String table : List.of("t_review_observation","t_oa_field_document","t_oa_field_bscm04")) {
            assertThat(db.sql("SELECT COUNT(*) FROM " + table + " WHERE workflow_type='BSCM04' AND run_id=?")
                    .param(run).query(Integer.class).single()).isZero();
        }
    }
}
