package com.prdmanage.module.presales;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.prdmanage.common.BusinessClock;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.module.integration.*;
import com.prdmanage.module.issue.OaSyncRunMapper;
import com.prdmanage.module.issue.OaWorkflowClient;
import com.prdmanage.module.performance.review.ReviewOaFactMapper;
import java.util.concurrent.*;
import org.springframework.transaction.support.TransactionTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "PRD_PRESALES_IT", matches = "true")
class SupportScopeIntegrationTest {
    @LocalServerPort int port;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    private final HttpClient http = HttpClient.newHttpClient();
    private String token;
    private static final String BASE = "/presales-supports";

    private String send(String path, Object body, int expected) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + path));
        if (token != null) builder.header("Authorization", "Bearer " + token);
        if (body != null) builder.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
        var result = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(result.statusCode()).as(path).isEqualTo(expected);
        return result.body();
    }

    private JsonNode data(String path, Object body) throws Exception {
        return json.readTree(send(path, body, 200)).path("data");
    }

    private JsonNode legacy(String userId, String flow, String title) throws Exception {
        String number = "LEGACY-" + UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO t_presales_support(workflow_type,support_no,title,status,proposed_by,proposed_on,
                      requirement_html,create_time,update_time)
                VALUES (?,?,?,'UNASSIGNED',?,CURRENT_DATE,'<p>legacy</p>',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                """).params(flow, number, title, userId).update();
        String id = jdbc.sql("SELECT id FROM t_presales_support WHERE support_no=?").param(number).query(String.class).single();
        var item = data(BASE + "/" + id + "?workflowType=" + flow, null);
        assertThat(item.path("hasOaSource").isBoolean()).isTrue();
        assertThat(item.path("hasOaSource").booleanValue()).isFalse();
        return item;
    }

    private Map<String,String> key(JsonNode row) {
        return Map.of("id", row.path("id").asText(), "version", row.path("version").asText());
    }

    @Test
    void enforcesWorkflowAcrossPagingExportsAndAtomicBatch() throws Exception {
        assertThat(jdbc.sql("SELECT DATABASE()").query(String.class).single()).isEqualTo("prdmanage_presales_it");
        String tag = "scope" + UUID.randomUUID().toString().substring(0, 8);
        String password = UUID.randomUUID().toString();
        jdbc.sql("""
                INSERT INTO t_user(user_no,display_name,department_id,password_hash,status,is_system_admin,create_time,update_time)
                SELECT ?,?,id,?,'ACTIVE',TRUE,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3) FROM t_department WHERE dept_no='ROOT'
                """).params(tag, tag, new BCryptPasswordEncoder().encode(password)).update();
        token = data("/auth/login", Map.of("userNo", tag, "password", password)).path("accessToken").asText();
        String query = "?workflowType=COM04";
        String userId = jdbc.sql("SELECT id FROM t_user WHERE user_no=?").param(tag).query(String.class).single();
        for (var workflow : PresalesTypes.Workflow.values()) {
            String scoped = "?workflowType=" + workflow;
            var rejected = send(BASE + scoped, Map.of("title", "Lifecycle " + workflow, "requirementHtml", "<p>service</p>",
                    "hasOaSource", false, "source", "OA"), 409);
            assertThat(rejected).contains("OA_SOURCE_READ_ONLY");
            var item = legacy(userId, workflow.name(), "Lifecycle " + workflow);
            String route = BASE + "/" + item.path("id").asText();
            assertThat(data(route + "/workflow-type", null).asText()).isEqualTo(workflow.name());
            for (String action : List.of("ASSIGN", "RESOLVE", "RETURN", "RESOLVE", "CLOSE")) {
                var fields = new java.util.HashMap<String, Object>();
                fields.put("version", item.get("version").asText());
                fields.put("action", action);
                switch (action) {
                    case "ASSIGN" -> fields.put("participants", List.of(Map.of("role", "OWNER", "userId", userId)));
                    case "RESOLVE" -> fields.put("solutionHtml", "<p>done</p>");
                    case "RETURN" -> fields.put("reason", "verify");
                }
                item = data(route + "/transitions" + scoped, fields);
                assertThat(item.path("workflowType").asText()).isEqualTo(workflow.name());
            }
            assertThat(item.path("status").asText()).isEqualTo("CLOSED");
        }
        var first = legacy(userId, "COM04", tag + "-A");
        var second = legacy(userId, "COM04", tag + "-B");
        for (int i = 1; i <= 9; i++) legacy(userId, "COM04", tag + "-extra-" + i);
        assertThat(send(BASE, Map.of("title", tag + "-C", "requirementHtml", "<p>old</p>"), 409))
                .contains("OA_SOURCE_READ_ONLY");
        var old = legacy(userId, "SER01", tag + "-C");
        var page = data(BASE + query + "&q=" + tag + "&pageSize=10", null).path("items");
        assertThat(page).allMatch(row -> row.path("hasOaSource").isBoolean() && !row.path("hasOaSource").asBoolean());
        assertThat(first.path("workflowType").asText()).isEqualTo("COM04");
        assertThat(data(BASE + query + "&q=" + tag + "&pageSize=10", null).path("total").asInt()).isEqualTo(11);
        assertThat(data(BASE + query + "&q=" + tag + "&pageNum=2", null).path("items").size()).isOne();
        assertThat(data(BASE + "?q=" + tag, null).path("total").asInt()).isOne();
        send(BASE + "/" + old.get("id").asText() + query, null, 404);
        send(BASE + "?workflowType=BSCM04", null, 422);
        var csv = send(BASE + "/exports", Map.of("filters", Map.of("workflowType", "COM04", "q", tag),
                "format", "CSV", "scope", "FILTERED_ALL"), 200);
        assertThat(csv).contains(tag + "-A", tag + "-B", tag + "-extra-9").doesNotContain(tag + "-C");
        String batch = BASE + "/batch-status" + query;
        for (var other : List.of(key(old), key(first), Map.of("id", key(second).get("id"), "version", "99"))) {
            int expected = other.equals(key(old)) ? 404 : other.equals(key(first)) ? 422 : 409;
            send(batch, Map.of("items", List.of(key(first), other), "targetStatus", "RESOLVED",
                    "completionDateMode", "TODAY"), expected);
            assertThat(data(BASE + "/" + key(first).get("id") + query, null).get("status").asText()).isEqualTo("UNASSIGNED");
        }
        var result = data(batch, Map.of("items", List.of(key(first), key(second)),
                "targetStatus", "RESOLVED", "completionDateMode", "TODAY"));
        assertThat(result.path("changedCount").asInt()).isEqualTo(2);
    }

    @Test
    void fieldHistoryRequiresTheExactSourceAndAnActiveAccount() throws Exception {
        assertThat(jdbc.sql("SELECT DATABASE()").query(String.class).single()).isEqualTo("prdmanage_presales_it");
        String name = "history" + UUID.randomUUID().toString().substring(0, 8);
        String password = UUID.randomUUID().toString();
        jdbc.sql("""
                INSERT INTO t_user(user_no,display_name,department_id,password_hash,status,is_system_admin,create_time,update_time)
                SELECT ?,?,id,?,'ACTIVE',FALSE,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3) FROM t_department WHERE dept_no='ROOT'
                """).params(name, name, new BCryptPasswordEncoder().encode(password)).update();
        token = null;
        token = data("/auth/login", Map.of("userNo", name, "password", password)).path("accessToken").asText();
        var uid = jdbc.sql("SELECT id FROM t_user WHERE user_no=?").param(name).query(String.class).single();
        var id = legacy(uid, "SER01", name).path("id").asText();
        var other = legacy(uid, "SER01", name + "B").path("id").asText();
        for (var object : List.of(id, other)) {
            jdbc.sql("""
                    INSERT INTO t_presales_oa_source(support_id,danh,raw_rows,synced_at,content_hash,applied_values)
                    VALUES (?,?,JSON_ARRAY(),UTC_TIMESTAMP(3),REPEAT('0',64),JSON_OBJECT())
                    """).params(object, name + object).update();
        }
        String path = BASE + "/" + id + "/oa-source";
        String batches = path + "/batches";
        String query = "?workflowType=SER01";
        assertThat(data(batches + query, null).path("total").asInt()).isZero();
        jdbc.sql("""
                INSERT INTO t_presales_oa_sync_run(started_by,config_snapshot,status,stage,started_at,finished_at,
                    raw_row_count,total_count,created_count)
                VALUES (?,JSON_OBJECT(),'SUCCEEDED','DONE',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),1,1,1)
                """).param(uid).update();
        var run = jdbc.sql("SELECT id FROM t_presales_oa_sync_run WHERE started_by=?").param(uid).query(Long.class).single();
        jdbc.sql("""
                INSERT INTO t_oa_field_batch(workflow_type,run_id,support_run_id,origin,dispatch_at,received_at)
                VALUES ('SER01',?,?,'MANUAL',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                """).params(run, run).update();
        jdbc.sql("""
                INSERT INTO t_oa_field_document(workflow_type,run_id,danh_key,support_id,row_count,captured_at)
                VALUES ('SER01',?,?,?,1,UTC_TIMESTAMP(3))
                """).params(run, name + id, id).update();
        var fields = com.prdmanage.module.integration.OaFieldCatalog.fields("SER01");
        String columns = fields.stream().map(f -> f.column()+"_kind").collect(java.util.stream.Collectors.joining(","));
        jdbc.sql("INSERT INTO t_oa_field_ser01(workflow_type,run_id,danh_key,source_line,detail_no,danh," + columns
                + ") VALUES ('SER01',?,?,1,1,'009-private','STRING'" + ",'MISSING'".repeat(fields.size()-1) + ")")
                .params(run, name + id).update();
        String suffix = "/batches/" + run + "/rows";
        var rows = data(path + suffix + query, null);
        assertThat(rows.required("nodeCheck").isNull()).isTrue();
        assertThat(rows.toString()).contains("009-private");
        assertThat(data(path + suffix + query + "&pageNum=2", null).required("items").size()).isZero();
        assertThat(send(BASE + "/" + other + "/oa-source" + suffix + query, null, 404)).doesNotContain("009-private");
        assertThat(send(path + suffix + "?workflowType=SER02", null, 404)).doesNotContain("009-private");
        send(batches, null, 422);
        send(batches + query + "&pageSize=9", null, 422);
        assertThat(send(path + "/acknowledge" + query, Map.of("contentHash","0".repeat(64)), 409))
                .contains("OA_SOURCE_READ_ONLY").doesNotContain("009-private");
        jdbc.sql("UPDATE t_user SET status='DISABLED' WHERE id=?").param(uid).update();
        assertThat(send(path + suffix + query, null, 401)).doesNotContain("009-private");
        assertThat(send(batches + query, null, 401)).doesNotContain("009-private");
    }

    @Autowired OaPresalesSyncApplier applier;
    @Autowired OaPresalesSettingsService settings;

    @Test
    void concurrentSupportCallbacksReserveOnceAndStaleCallbacksNeverReserve() throws Exception {
        assertThat(jdbc.sql("SELECT DATABASE()").query(String.class).single()).isEqualTo("prdmanage_presales_it");
        var expected = supportReservationDelta(false, false);
        assertThat(expected).containsEntry("CUSTOMER", 1L);
        assertThat(supportReservationDelta(true, false)).isEqualTo(expected);
        assertThat(supportReservationDelta(false, true)).isNotEmpty().allSatisfy((key, delta) -> assertThat(delta).isZero());
    }

    private Map<String,Long> supportReservationDelta(boolean race, boolean stale) throws Exception {
        var actor = jdbc.sql("""
                SELECT id,user_no,display_name,is_system_admin AS system_admin FROM t_user
                WHERE is_system_admin=1 AND status='ACTIVE' ORDER BY id LIMIT 1
                """).query(CurrentUser.class).single();
        String key = "SER" + UUID.randomUUID().toString().substring(0, 10);
        var row = Map.of("DANH",key,"SHENQRQ","2026-12-01","KEHMC",key+"客户","KEFXQMS","验收",
                "SHENQR",key+"申请人","RENWCLR",key+"工程师");
        var data = OaFieldDecoder.decode(json,"SER01",json.writeValueAsBytes(Map.of("code","0","data",List.of(row))));
        var runs = OaSyncRunMapper.forPresales(jdbc, clock, json);
        var config = settings.get(PresalesTypes.Workflow.SER01);
        long run = tx.execute(status -> runs.createSupport(actor.id(), config));
        var token = new OaWorkflowClient.Token();
        token.bind(runs.batches(), run);
        runs.fetching(run);
        runs.batches().dispatch("SER01", run);
        runs.batches().received("SER01", run, 1);
        org.springframework.test.util.ReflectionTestUtils.setField(token, "rows", data.rows());
        var item = OaPresalesBatch.group(data.business(), token).getFirst();
        runs.applying(run, 1, 1);
        Runnable callback = () -> applier.apply(runs, run, actor, item, token, applier.newCache());
        var before = supportSequences();
        if (stale) {
            tx.executeWithoutResult(status -> runs.finish(run, "服务重启，同步中断"));
            org.assertj.core.api.Assertions.assertThatThrownBy(callback::run).isInstanceOf(IllegalStateException.class);
            assertThat(runs.supportRun(run, "SER01").processedCount()).isZero();
        } else {
            if (race) raceSupport(callback);
            else callback.run();
            tx.executeWithoutResult(status -> runs.finish(run, null));
            callback.run();
            assertThat(runs.supportRun(run, "SER01").status()).isEqualTo("SUCCEEDED");
            assertThat(runs.supportRun(run, "SER01").createdCount()).isOne();
            assertThat(jdbc.sql("SELECT COUNT(*) FROM t_presales_oa_source WHERE workflow_type='SER01' AND danh=?")
                    .param(key).query(Integer.class).single()).isOne();
            for (String table : List.of("t_review_observation","t_oa_field_document","t_oa_field_ser01")) {
                assertThat(jdbc.sql("SELECT COUNT(*) FROM " + table + " WHERE workflow_type='SER01' AND run_id=?")
                        .param(run).query(Integer.class).single()).isOne();
            }
        }
        var result = supportSequences();
        result.replaceAll((name, value) -> value - before.get(name));
        return result;
    }

    private static void raceSupport(Runnable callback) throws Exception {
        var barrier = new CyclicBarrier(2);
        Callable<Void> worker = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            callback.run();
            return null;
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(worker);
            var second = pool.submit(worker);
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);
        }
    }

    private Map<String, Long> supportSequences() {
        var values = new java.util.HashMap<String,Long>();
        jdbc.sql("SELECT sequence_key,next_value FROM t_number_sequence WHERE sequence_key IN ('CUSTOMER','OA_PROJECT')")
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getLong(2))).list()
                .forEach(entry -> values.put(entry.getKey(), entry.getValue()));
        return values;
    }

    @Autowired TransactionTemplate tx;
    @Autowired OaFieldCaptureService receipts;
    @Autowired ReviewOaFactMapper observations;
    @Autowired BusinessClock clock;
    @Autowired OaSyncRunMapper issueRuns;

    @Test
    void replayNeverExplainsMissingResponseRows() {
        assertThat(jdbc.sql("SELECT DATABASE()").query(String.class).single()).isEqualTo("prdmanage_presales_it");
        for (int received : List.of(1, 2)) {
            tx.executeWithoutResult(status -> {
                String sample = UUID.randomUUID().toString();
                jdbc.sql("""
                        INSERT INTO t_oa_sync_run(started_by,config_snapshot,status,stage,started_at,raw_row_count,total_count)
                        SELECT MIN(id),JSON_OBJECT('sample',?),'RUNNING','REPLAYING',UTC_TIMESTAMP(3),?,3
                        FROM t_user WHERE is_system_admin=1
                        """).params(sample, received).update();
                long run = jdbc.sql("SELECT id FROM t_oa_sync_run WHERE config_snapshot->>'$.sample'=?")
                        .param(sample).query(Long.class).single();
                jdbc.sql("""
                        INSERT INTO t_oa_field_batch(workflow_type,run_id,issue_run_id,origin,dispatch_at,received_at)
                        VALUES('BSCM04',?,?,'MANUAL',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                        """).params(run,run).update();
                issueRuns.fail(run, "live", List.of(1), "", "APPLY", "TEST", "测试", "[]");
                issueRuns.fail(run, "local", List.of(1), "", "REPLAY", "TEST", "测试", "[]");
                assertThat(issueRuns.finish(run, "服务重启，同步中断")).isTrue();
                var result = issueRuns.get(run);
                assertThat(result.batchError()).contains("服务重启").doesNotContain("已核实未处理");
                assertThat(result.batchError().contains("对账不一致")).isEqualTo(received == 2);
                status.setRollbackOnly();
            });
        }
    }

    private void verifyInterruptedReceipts(long run) {
        var runs = OaSyncRunMapper.forPresales(jdbc, clock, json);
        for (String reason : List.of("测试普通异常", "服务重启，同步中断", "同步已中断", "管理员 测试 已手动停止同步")) {
            tx.executeWithoutResult(status -> {
                jdbc.sql("UPDATE t_presales_oa_sync_run SET raw_row_count=4,total_count=2 WHERE id=?")
                        .param(run).update();
                boolean manual = reason.startsWith("管理员");
                if (manual) runs.stopping(run, reason);
                assertThat(runs.finish(run, manual ? "同步已中断" : reason)).isTrue();
                var result = runs.supportRun(run, "SER01");
                assertThat(result.status()).isEqualTo("FAILED");
                assertThat(result.batchError()).contains(reason);
                if (reason.startsWith("测试")) {
                    assertThat(result.batchError()).contains("对账不一致").doesNotContain("已核实未处理");
                } else {
                    assertThat(result.batchError()).contains("已核实未处理 2 行").doesNotContain("对账不一致");
                }
                status.setRollbackOnly();
            });
        }
        tx.executeWithoutResult(status -> {
            // All items are already accounted for. Even a genuine restart cannot explain a phantom row.
            jdbc.sql("UPDATE t_presales_oa_sync_run SET raw_row_count=3 WHERE id=?").param(run).update();
            assertThat(runs.finish(run, "服务重启，同步中断")).isTrue();
            assertThat(runs.supportRun(run, "SER01").batchError()).contains("服务重启", "对账不一致");
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> runs.fetching(run))
                    .isInstanceOf(IllegalStateException.class);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> runs.applying(run, 2, 1))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(runs.supportRun(run, "SER01").rawRowCount()).isEqualTo(3);
            assertThat(runs.supportRun(run, "SER01").stage()).isEqualTo("DONE");
            status.setRollbackOnly();
        });
        tx.executeWithoutResult(status -> {
            jdbc.sql("UPDATE t_presales_oa_sync_run SET stage='FETCHING',total_count=NULL WHERE id=?")
                    .param(run).update();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> runs.applying(run, 3, 1))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(runs.supportRun(run, "SER01").rawRowCount()).isEqualTo(2);
            status.setRollbackOnly();
        });
    }

    private void verifyVariantChecks(long run) {
        var runs = OaSyncRunMapper.forPresales(jdbc, clock, json);
        String edit = "UPDATE t_oa_field_ser01 SET %s WHERE run_id=? AND source_line=1";
        for (String change : List.of(
                "nodename_kind='MISSING',nodename=NULL",
                "nodename_kind='STRING',nodename='01其他'",
                "qicr='1',qicr_kind='NUMBER'",
                "qicr='1 ',qicr_kind='STRING'")) {
            tx.executeWithoutResult(status -> {
                jdbc.sql(edit.formatted(change)).param(run).update();
                assertThat(runs.finish(run, null)).isTrue();
                assertThat(runs.supportRun(run, "SER01").status()).as(change).isEqualTo("FAILED");
                assertThat(runs.supportRun(run, "SER01").batchError()).contains("对账不一致");
                status.setRollbackOnly();
            });
        }
        tx.executeWithoutResult(status -> {
            jdbc.sql("""
                    UPDATE t_oa_field_variant SET value_text='同一节点'
                    WHERE workflow_type='SER01' AND run_id=? AND source_line=1 AND field_key='nodename'
                    """).param(run).update();
            assertThat(runs.finish(run, null)).isTrue();
            assertThat(runs.supportRun(run, "SER01").status()).isEqualTo("FAILED");
            status.setRollbackOnly();
        });
        tx.executeWithoutResult(status -> {
            assertThat(runs.finish(run, null)).isTrue();
            assertThat(runs.supportRun(run, "SER01").status()).isEqualTo("SUCCEEDED");
            status.setRollbackOnly();
        });
    }

    @Test
    void concurrentReceiptsCommitExactlyOnceAndOnlyAnInterruptionExplainsGaps() throws Exception {
        assertThat(jdbc.sql("SELECT DATABASE()").query(String.class).single()).isEqualTo("prdmanage_presales_it");
        String number = "RACE-" + UUID.randomUUID();
        long user = jdbc.sql("SELECT MIN(id) FROM t_user WHERE is_system_admin=1").query(Long.class).single();
        jdbc.sql("""
                INSERT INTO t_presales_support(workflow_type,support_no,title,status,proposed_by,proposed_on,
                                              requirement_html,create_time,update_time)
                VALUES('SER01',?,?,'UNASSIGNED',?,CURRENT_DATE,'<p>test</p>',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                """).params(number, number, user).update();
        long id = jdbc.sql("SELECT id FROM t_presales_support WHERE support_no=?").param(number).query(Long.class).single();
        jdbc.sql("""
                INSERT INTO t_presales_oa_source(support_id,danh,raw_rows,synced_at,content_hash,applied_values)
                VALUES(?,?,JSON_ARRAY(),UTC_TIMESTAMP(3),REPEAT('0',64),JSON_OBJECT())
                """).params(id,number).update();
        jdbc.sql("""
                INSERT INTO t_presales_oa_sync_run(started_by,config_snapshot,status,stage,started_at,raw_row_count,total_count)
                VALUES(?,JSON_OBJECT('sample',?),'RUNNING','APPLYING',UTC_TIMESTAMP(3),2,1)
                """).params(user,number).update();
        long run = jdbc.sql("SELECT id FROM t_presales_oa_sync_run WHERE config_snapshot->>'$.sample'=?")
                .param(number).query(Long.class).single();
        jdbc.sql("""
                INSERT INTO t_oa_field_batch(workflow_type,run_id,support_run_id,origin,dispatch_at,received_at)
                VALUES('SER01',?,?,'MANUAL',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                """).params(run,run).update();
        try {
            var row = Map.of("danh",number,"NODENAME","01其他","nodename","00结束","qicr","1","QICR","1");
            var data = OaFieldDecoder.decode(json,"SER01",json.writeValueAsBytes(Map.of("code","0","data",List.of(row,row))));
            var lines = OaFieldRow.forDocument(data.rows(),List.of(1,2));
            var barrier = new CyclicBarrier(2);
            Callable<Integer> apply = () -> {
                assertThat(receipts.already("SER01",run,number,lines,false)).isFalse();
                barrier.await(10,TimeUnit.SECONDS);
                return tx.execute(status -> {
                    if (receipts.already("SER01",run,number,lines,true)) return 0;
                    receipts.save("SER01",run,number,id,lines);
                    observations.observe("SER01",number,id,run,data.business());
                    jdbc.sql("UPDATE t_presales_oa_sync_run SET unchanged_count=unchanged_count+1 WHERE id=?")
                            .param(run).update();
                    return 1;
                });
            };
            try (var pool = Executors.newFixedThreadPool(2)) {
                var a = pool.submit(apply);
                var b = pool.submit(apply);
                assertThat(a.get(20,TimeUnit.SECONDS) + b.get(20,TimeUnit.SECONDS)).isOne();
            }
            assertThat(jdbc.sql("SELECT unchanged_count FROM t_presales_oa_sync_run WHERE id=?")
                    .param(run).query(Integer.class).single()).isOne();
            assertThat(jdbc.sql("SELECT COUNT(*) FROM t_review_observation WHERE workflow_type='SER01' AND run_id=?")
                    .param(run).query(Integer.class).single()).isOne();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> receipts.already("SER01",run,number,
                    lines.subList(0,1),false)).isInstanceOf(IllegalStateException.class);
            verifyInterruptedReceipts(run);
            verifyVariantChecks(run);
            tx.executeWithoutResult(status -> {
                assertThat(OaFieldReconciliation.check(jdbc,json,false,run,null).consistent()).isTrue();
                jdbc.sql("UPDATE t_presales_oa_sync_run SET raw_row_count=3 WHERE id=?").param(run).update();
                assertThat(OaFieldReconciliation.check(jdbc,json,false,run,null).consistent()).isFalse();
                assertThat(OaFieldReconciliation.check(jdbc,json,false,run,"同步已中断").consistent()).isFalse();
                jdbc.sql("UPDATE t_presales_oa_sync_run SET raw_row_count=1 WHERE id=?").param(run).update();
                assertThat(OaFieldReconciliation.check(jdbc,json,false,run,"同步已中断").consistent()).isFalse();
                status.setRollbackOnly();
            });
        } finally {
            jdbc.sql("UPDATE t_presales_oa_sync_run SET status='FAILED',stage='DONE',finished_at=UTC_TIMESTAMP(3) WHERE id=?")
                    .param(run).update();
        }
    }
}
