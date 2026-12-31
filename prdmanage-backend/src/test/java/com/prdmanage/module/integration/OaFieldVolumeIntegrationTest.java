package com.prdmanage.module.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryType;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Dedicated disposable browser schema, with volume.cjs --serve on loopback. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "PRD_OA_VOLUME_IT", matches = "true")
class OaFieldVolumeIntegrationTest {
    @org.springframework.test.context.DynamicPropertySource
    static void guard(org.springframework.test.context.DynamicPropertyRegistry registry) {
        assertThat(System.getenv("PRD_DB_NAME")).isEqualTo("prdmanage_review_e2e7");
        assertThat(System.getenv("PRD_DB_HOST")).isEqualTo("127.0.0.1");
        assertThat(System.getenv("PRD_DB_PORT")).isEqualTo("23437");
        assertThat(System.getenv("PRD_REDIS_HOST")).isEqualTo("127.0.0.1");
        assertThat(System.getenv("PRD_REDIS_PORT")).isEqualTo("26437");
        assertThat(System.getenv("PRD_OA_ALLOWED_URLS")).isEqualTo("http://127.0.0.1:28999/TuShu/getWorkflowInfo");
        assertThat(System.getenv("PRD_JDBC_URL")).isNull();
    }

    @LocalServerPort int port;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    private final HttpClient http = HttpClient.newHttpClient();
    private static final String FIXTURE = "http://127.0.0.1:28999";
    private static final String INIT = "/oa-sync/field-initialization";
    private static final String DATE = "2026-12-01";
    private String token;

    private JsonNode call(String path, Object body, int status) throws Exception {
        boolean control = path.startsWith("/__fixture/");
        String base = control ? FIXTURE : "http://127.0.0.1:" + port + "/api";
        var b = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(35));
        if (!control && token != null) b.header("Authorization","Bearer " + token);
        if (body != null) b.header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
        var response = http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).as(path).isEqualTo(status);
        var result = json.readTree(response.body());
        return control ? result : result.required("data");
    }

    private long metric(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    private long space() {
        return metric("""
                SELECT COALESCE(SUM(DATA_LENGTH+INDEX_LENGTH),0) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME LIKE 't_oa_field_%'
                """);
    }

    private static String root(String flow) {
        return flow.equals("BSCM04") ? "/oa-sync" : "/oa-sync/presales";
    }

    private static String query(String flow) {
        return flow.equals("BSCM04") ? "" : "?workflowType="+flow;
    }

    private void mode(String mode) throws Exception {
        call("/__fixture/mode", Map.of("mode",mode),200);
    }

    private JsonNode daily(String flow) throws Exception {
        String path = root(flow) + "/runs";
        var run = call(path + query(flow), Map.of(), 202);
        for (int i=0;i<3000;i++) {
            var state = call(path+"/"+run.required("runId").asText()+query(flow),null,200);
            if (state.hasNonNull("finishedAt")) return state;
            Thread.sleep(200);
        }
        throw new AssertionError("Daily synchronization timed out");
    }

    private void verify(String flow, long id, int lines, int nulls, int missing) {
        var fields = OaFieldCatalog.fields(flow);
        var table = OaFieldCatalog.table(flow);
        String from = " FROM "+table+" WHERE workflow_type='"+flow+"' AND run_id="+id;
        assertThat(metric("SELECT COUNT(*)"+from)).isEqualTo(lines);
        for (var kind : Map.of("NULL",nulls,"MISSING",missing).entrySet()) {
            String sum = String.join("+", fields.stream().map(f -> {
                String k = f.column()+"_kind";
                if ("MISSING".equals(kind.getKey())) return "("+k+"='MISSING')";
                return "("+k+"='NULL' OR ("+k+"='STRING' AND "+f.column()+" REGEXP '^[[:space:]]*$'))";
            }).toList());
            assertThat(metric("SELECT SUM("+sum+")"+from)).as(flow+" "+kind.getKey()).isEqualTo(kind.getValue().longValue());
        }
        assertThat(metric("SELECT COUNT(DISTINCT danh_key)"+from)).isEqualTo(lines-("BSCM04".equals(flow)?1:0));
        String key = jdbc.sql("SELECT danh_key"+from+" LIMIT 1").query(String.class).single();
        var plan = jdbc.sql("EXPLAIN SELECT *"+from+" AND danh_key=? ORDER BY detail_no LIMIT 10")
                .param(key).query((rs,n) -> rs.getString("key")).single();
        System.out.printf("009 plan flow=%s key=%s rows=%d%n",flow,plan,lines);
        assertThat(plan).isNotBlank();
    }

    @Test
    void actualFirstAndDailyRunsAgreeAndProtocolFailuresCannotSucceed() throws Exception {
        assertThat(jdbc.sql("SELECT DATABASE()").query(String.class).single()).isEqualTo("prdmanage_review_e2e7");
        assertThat(System.getenv("PRD_DB_PORT")).isEqualTo("23437");
        assertThat(System.getenv("PRD_REDIS_PORT")).isEqualTo("26437");
        assertThat(System.getenv("PRD_OA_SCHEDULER_ENABLED")).isEqualTo("false");
        var password = UUID.randomUUID().toString();
        var user = "vol" + UUID.randomUUID().toString().substring(0,10);
        jdbc.sql("""
                INSERT INTO t_user(user_no,display_name,department_id,password_hash,status,is_system_admin,create_time,update_time)
                SELECT ?,?,id,?,'ACTIVE',1,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3) FROM t_department WHERE dept_no='ROOT'
                """).params(user,user,new BCryptPasswordEncoder().encode(password)).update();
        token = call("/auth/login",Map.of("userNo",user,"password",password),200).required("accessToken").asText();
        mode("volume");
        var counts = Map.of("COM04",new int[]{135,99,0},"SER01",new int[]{919,3979,1},
                "BSAL05",new int[]{7,7,0},"BSCM04",new int[]{1768,3604,0},"SER02",new int[]{34,141,0});
        var versions = new LinkedHashMap<String,String>();
        var current = call(INIT,null,200);
        for (var i : current.required("items")) {
            String flow = i.required("workflowType").asText();
            versions.put(flow, i.required("version").asText());
            if (current.required("complete").asBoolean()) continue;
            assertThat(i.required("state").asText()).isIn("NEW","RETRYABLE");
            String path = root(flow)+"/settings"+query(flow);
            var prior = call(path,null,200);
            var config = json.createObjectNode().put("enabled",true).put("version",prior.required("version").asText())
                    .put("startDate",DATE).put("timeoutSeconds",5).put("endpointUrl",FIXTURE+"/TuShu/getWorkflowInfo");
            if ("BSCM04".equals(flow)) config.put("priorityItemId",prior.required("priorityItemId").asText());
            call(path,config,200);
        }
        jdbc.sql("SET SESSION information_schema_stats_expiry=0").update();
        long previous = space();
        var heaps = ManagementFactory.getMemoryPoolMXBeans().stream().filter(p -> p.getType()==MemoryType.HEAP).toList();
        heaps.forEach(java.lang.management.MemoryPoolMXBean::resetPeakUsage);
        long start = System.nanoTime();
        var result = current.required("complete").asBoolean() ? current : call(INIT, Map.of("versions",versions),202);
        for (int attempt=0;attempt<3600 && result.path("items").findValuesAsText("state").contains("RUNNING");attempt++) {
            Thread.sleep(250);
            result = call(INIT,null,200);
        }
        System.out.printf("009 initial ms=%d heapPeakSum=%d spaceBefore=%d spaceAfter=%d%n",
                (System.nanoTime()-start)/1_000_000,heaps.stream().mapToLong(p->p.getPeakUsage().getUsed()).sum(),previous,space());
        assertThat(result.required("complete").asBoolean()).as(result.toString()).isTrue();
        for (var i : result.required("items")) {
            String flow = i.required("workflowType").asText();
            var expected = counts.get(flow);
            assertThat(i.required("requestDate").isNull()).isTrue();
            assertThat(i.required("capturedRowCount").asInt()).isEqualTo(expected[0]);
            verify(flow,i.required("runId").asLong(),expected[0],expected[1],expected[2]);
        }
        assertThat(call(INIT, Map.of("versions",versions),200)).isEqualTo(result);
        mode("repeat");
        for (var i : result.required("items")) {
            String flow = i.required("workflowType").asText();
            var run = daily(flow);
            assertThat(run.required("status").asText()).as(flow).isEqualTo("SUCCEEDED");
            var expected = counts.get(flow);
            verify(flow,run.required("runId").asLong(),expected[0],expected[1],expected[2]);
            assertThat(metric("""
                    SELECT COUNT(*) FROM t_review_observation a JOIN t_review_observation b
                      ON a.workflow_type=b.workflow_type AND a.danh=b.danh AND a.fact_id=b.fact_id
                     WHERE a.workflow_type='%s' AND a.run_id=%d AND b.run_id=%d
                    """.formatted(flow,i.required("runId").asLong(),run.required("runId").asLong())))
                    .isEqualTo(expected[0]-(flow.equals("BSCM04")?1:0));
        }
        assertThat(call(INIT,null,200)).isEqualTo(result);
        for (var test : List.of("long","below","limit","oversize","timeout","http","code","invalid","duplicate",
                "truncated","bad-data","trailing","empty")) {
            mode(test);
            var run = daily("SER01");
            boolean ok = Set.of("long","below","limit","empty").contains(test);
            assertThat(run.required("status").asText()).as(test).isEqualTo(ok ? "SUCCEEDED" : "FAILED");
            System.out.printf("009 protocol=%s status=%s%n",test,run.required("status").asText());
            if (!ok) assertThat(metric("SELECT COUNT(*) FROM t_oa_field_ser01 WHERE run_id="
                    +run.required("runId").asLong())).isZero();
        }
    }
}
