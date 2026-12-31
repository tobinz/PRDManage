package com.prdmanage.module.presales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.prdmanage.common.BusinessClock;
import com.prdmanage.module.integration.OaFieldCaptureService;
import com.prdmanage.module.integration.OaFieldDecoder;
import com.prdmanage.module.integration.OaFieldRow;
import com.prdmanage.module.performance.review.ReviewCoverageReconciler;
import com.prdmanage.module.system.OperationAudit;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.AopTestUtils;

@EnabledIfEnvironmentVariable(named = "PRD_PRESALES_IT", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext
class PresalesOaSyncIntegrationTest {
    private static final String SCHEMA = "prdmanage_presales_it";
    private static final String SUPPORT = "/presales-supports";
    private static final String SALES_SYNC = "/oa-sync/presales";
    private static final String ISSUE_SYNC = "/oa-sync";
    private static final ObjectMapper FIXTURE_JSON = new ObjectMapper();
    private static final Map<String, JsonNode> LAST_REQUEST = new ConcurrentHashMap<>();
    private static final Map<String, List<JsonNode>> REMOTE = new ConcurrentHashMap<>();
    private static final Map<String, String> COMPARISON_DATES = new ConcurrentHashMap<>();
    private static HttpServer fixture;
    private static ExecutorService fixtureWorkers;
    private static Path files;
    private static volatile CyclicBarrier gate;

    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired BusinessClock clock;
    @Autowired OaPresalesScheduleAdapter scheduled;
    @Autowired OaPresalesSyncRunService runs;
    @Autowired OaFieldCaptureService capture;
    @SpyBean ReviewCoverageReconciler coverage;
    @SpyBean OperationAudit writes;
    @LocalServerPort int port;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final String password = UUID.randomUUID().toString();
    private final String tag = UUID.randomUUID().toString().substring(0, 8);
    private String admin;
    private String reader;
    private String readerId;
    private String adminId;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) throws IOException {
        assertThat(System.getenv("PRD_DB_NAME")).isEqualTo(SCHEMA);
        int mysql = isolatedPort("PRD_DB_PORT", 13327);
        int redis = isolatedPort("PRD_REDIS_PORT", 16327);
        files = Files.createTempDirectory("prdmanage-presales-it-");
        startFixture();
        String prefix = "presales-it-" + UUID.randomUUID() + ":";
        properties.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:" + mysql + "/" + SCHEMA
                + "?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
        properties.add("spring.data.redis.host", () -> "127.0.0.1");
        properties.add("spring.data.redis.port", () -> redis);
        properties.add("prdmanage.redis-prefix", () -> prefix);
        properties.add("prdmanage.files.root", files::toString);
        properties.add("prdmanage.files.cleanup-interval", () -> "PT24H");
        properties.add("prdmanage.oa-sync.allowed-urls", PresalesOaSyncIntegrationTest::endpoint);
    }

    private static int isolatedPort(String key, int formalPort) {
        assertThat(System.getenv(key)).as(key).matches("[1-9][0-9]{0,4}");
        int port = Integer.parseInt(System.getenv(key));
        assertThat(port).isBetween(1024, 65535).isNotEqualTo(formalPort);
        return port;
    }

    private static String endpoint() {
        return "http://127.0.0.1:" + fixture.getAddress().getPort() + "/TuShu/getWorkflowInfo";
    }

    private static void startFixture() throws IOException {
        fixture = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fixtureWorkers = Executors.newFixedThreadPool(2);
        fixture.setExecutor(fixtureWorkers);
        fixture.createContext("/TuShu/getWorkflowInfo", exchange -> {
            try (exchange) {
                var request = FIXTURE_JSON.readTree(exchange.getRequestBody());
                String flow = request.path("wftype").asText();
                LAST_REQUEST.put(flow, request);
                boolean validDate = COMPARISON_DATES.containsKey(flow)
                        ? !request.has("date") || COMPARISON_DATES.get(flow).equals(request.path("date").asText())
                        : List.of("COM04", "BSAL05", "SER02").contains(flow)
                            || "2026-11-27".equals(request.path("date").asText());
                boolean valid = exchange.getRequestMethod().equals("POST") && REMOTE.containsKey(flow) && validDate;
                var both = gate;
                if (valid && both != null) {
                    try {
                        both.await(8, TimeUnit.SECONDS);
                    } catch (Exception failure) {
                        valid = false;
                    }
                }
                byte[] body = FIXTURE_JSON.writeValueAsBytes(Map.of("code", valid ? "0" : "-1",
                        "data", REMOTE.getOrDefault(flow, List.of())));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        fixture.start();
    }

    @BeforeAll
    void logInUsers() throws Exception {
        assertThat(value("SELECT DATABASE()")).isEqualTo(SCHEMA);
        String hash = new BCryptPasswordEncoder().encode(password);
        String adminName = "ps-admin-" + tag;
        String readerName = "ps-reader-" + tag;
        adminId = user(adminName, hash, true);
        readerId = user(readerName, hash, false);
        admin = login(adminName);
        reader = login(readerName);
    }

    @BeforeEach
    void resetFixture() {
        gate = null;
        REMOTE.clear();
        LAST_REQUEST.clear();
        COMPARISON_DATES.clear();
    }

    @AfterAll
    void releaseFixtureAndFiles() throws IOException {
        if (fixture != null) fixture.stop(0);
        if (fixtureWorkers != null) fixtureWorkers.shutdownNow();
        if (files != null) {
            try (var paths = Files.walk(files)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    @Test
    void managesManualSupportImagesAttachmentsCollaborationAndExports() throws Exception {
        var support = manualWithFiles();
        String id = support.path("id").asText();
        var assigned = transition(support, "ASSIGN", Map.of("participants", owners(readerId)), 200);
        assertThat(assigned.path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(assigned.path("owners").get(0).path("userId").asText()).isEqualTo(readerId);
        assertThat(assigned.path("assignedOn").asText()).isEqualTo(clock.businessDate().toString());
        assertThat(assigned.path("assignedBy").asText()).isEqualTo(readerId);
        transition(assigned, "RESOLVE", Map.of("solutionHtml", ""), 422);
        var resolved = transition(assigned, "RESOLVE", Map.of("solutionHtml", "<p>本地意见</p>",
                "reportHtml", "<p>本地报告</p>"), 200);
        var dated = write("POST", SUPPORT + "/" + id, reader, Map.of("version", resolved.path("version").asText(),
                "actualCompletionDate", clock.businessDate().toString()), 200);
        var returned = transition(dated, "RETURN", Map.of("reason", "补充信息"), 200);
        assertThat(returned.path("resolvedBy").isNull()).isTrue();
        assertThat(returned.path("actualCompletionDate").isNull()).isTrue();
        var solvedAgain = transition(returned, "RESOLVE", Map.of("solutionHtml", "<p>再次处理</p>"), 200);
        var closed = transition(solvedAgain, "CLOSE", Map.of(), 200);
        assertThat(closed.path("closedBy").asText()).isEqualTo(readerId);
        assertThat(closed.path("transitions").size()).isEqualTo(5);
        assertCollaboration(closed);
        String list = SUPPORT + "?q=" + url(support.path("title").asText()) + "&status=CLOSED&sort=title,ASC";
        var page = write("GET", list, reader, null, 200);
        assertThat(page.path("total").asInt()).isOne();
        assertThat(page.path("items").get(0).path("owners").get(0).path("userId").asText()).isEqualTo(readerId);
        assertExport(support, "CSV");
        assertExport(support, "XLSX");
    }

    private JsonNode manualWithFiles() throws Exception {
        var imageIds = List.of(upload("PRESALES_REQUIREMENT_IMAGE", true), upload("PRESALES_SOLUTION_IMAGE", true),
                upload("PRESALES_REPORT_IMAGE", true));
        String attachment = upload("PRESALES_ATTACHMENT", false);
        var data = json.createObjectNode().put("title", tag + "售前人工录入")
                .put("requirementHtml", rich(imageIds.get(0))).put("solutionHtml", rich(imageIds.get(1)))
                .put("reportHtml", rich(imageIds.get(2))).put("rdProjectId", "0").put("integrationProjectId", 0)
                .putNull("productId").put("deviceModelId", "").put("softwareProductId", "0");
        data.putArray("requirementImageFileIds").add(imageIds.get(0));
        data.putArray("solutionImageFileIds").add(imageIds.get(1));
        data.putArray("reportImageFileIds").add(imageIds.get(2));
        data.putArray("attachmentFileIds").add(attachment);
        assertThat(write("POST", SUPPORT, reader, data, 409).path("errorCode").asText()).isEqualTo("OA_SOURCE_READ_ONLY");
        var support = seeded("SER01", reader, readerId, null, data);
        assertThat(support.path("supportNo").asText()).startsWith("OLD-");
        assertThat(support.path("attachments").size()).isEqualTo(4);
        assertThat(support.path("proposedBy").asText()).isEqualTo(readerId);
        for (String field : List.of("rdProjectId", "integrationProjectId", "productId", "deviceModelId", "softwareProductId")) {
            assertThat(support.path(field).isNull()).as(field).isTrue();
        }
        for (String id : imageIds) assertThat(binary("/files/" + id + "/preview", reader, null, "GET").statusCode()).isEqualTo(200);
        assertThat(binary("/files/" + attachment + "/content", null, null, "GET").statusCode()).isEqualTo(401);
        assertThat(binary("/files/" + attachment + "/content", reader, null, "GET").statusCode()).isEqualTo(200);
        return support;
    }

    // V36-style hand-created rows must be seeded, never recreated through the OA-only entry.
    private JsonNode seeded(String flow, String token, String proposer, String oldDate, Object fields) throws Exception {
        String number = "OLD-" + UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO t_presales_support(workflow_type,support_no,title,status,proposed_by,proposed_on,
                      requirement_html,expected_completion_date,create_time,update_time)
                VALUES (?,?,?,'UNASSIGNED',?,?,'<p>旧资料</p>',?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                """).params(flow, number, number, proposer, clock.businessDate(), oldDate).update();
        String id = value("SELECT id FROM t_presales_support WHERE support_no=?", number);
        ObjectNode body = json.valueToTree(fields);
        return write("POST", SUPPORT + "/" + id + "?workflowType=" + flow, token, body.put("version", "0"), 200);
    }

    @Test
    void legacyDatesRemainPhysicalOnlyAndCannotBeSetOrCleared() throws Exception {
        for (String flow : List.of("SER01","SER02")) {
            var support = seeded(flow, reader, readerId, "2026-01-10", Map.of("title", tag + "手工记录" + flow));
            String id = support.path("id").asText();
            assertThat(support.path("expectedCompletionDate").isNull()).isTrue();
            String query = "?workflowType=" + flow;
            String filter = query + "&q=" + support.path("supportNo").asText();
            for (String range : List.of("&expectedFrom=2026-01-10","&expectedTo=2026-01-10","&overdue=true")) {
                assertThat(write("GET", SUPPORT + filter + range, reader, null, 200).path("total").asInt()).isZero();
            }
            var input = json.createObjectNode().put("version", support.path("version").asText());
            for (String date : java.util.Arrays.asList("2026-12-15", "", null)) {
                write("POST", SUPPORT + "/" + id + query, reader, input.put("expectedCompletionDate", date), 422);
            }
            assertThat(value("SELECT expected_completion_date FROM t_presales_support WHERE id=?", id)).isEqualTo("2026-01-10");
            assertThat(write("GET", SUPPORT + "/" + id + query, reader, null, 200).path("version")).isEqualTo(support.path("version"));
        }
    }

    @Test
    void everyOaWorkflowRejectsTransitionsMixedBatchesAndAttachmentEdits() throws Exception {
        String number = "READONLY-" + tag;
        for (String flow : List.of("COM04","SER01","BSAL05","SER02")) {
            String query = "?workflowType=" + flow;
            String settings = SALES_SYNC + "/settings" + query;
            var previous = write("GET", settings, admin, null, 200);
            write("POST", settings, admin, Map.of("enabled", true, "endpointUrl", endpoint(),
                    "startDate", "2026-11-27", "timeoutSeconds", 16, "version", previous.path("version").asText()), 200);
            REMOTE.put(flow, List.of(sales(number, tag + "只读验收", "验收人" + tag)
                    .put("YONGHMC", tag + "只读验收").put("KEHUMC", tag + "只读验收")
                    .put("RENWUMC","只读任务").put("RUANJSSNR","只读施工").put("KEHXQMS","只读售后")));
            var manual = seeded(flow, reader, readerId, null, Map.of("title",tag + "手工对照" + flow));
            var options = Map.of("mode","DEFAULT");
            assertThat(runSupported(query, options).path("createdCount").asInt()).isOne();
            var page = write("GET", SUPPORT + query + "&q=" + number, reader, null, 200);
            var item = page.path("items").get(0);
            assertThat(item.path("hasOaSource").asBoolean()).isTrue();
            String path = SUPPORT + "/" + item.path("id").asText();
            var rawDetail = binary(path + query, admin, null, "GET");
            String payload = new String(rawDetail.body(), StandardCharsets.UTF_8);
            assertThat(payload.split("hasOaSource", -1)).hasSize(2);
            var original = data(rawDetail, 200);
            var source = write("GET", path + "/oa-source" + query, admin, null, 200);
            String version = item.path("version").asText();
            assertThat(original.path("hasOaSource").asBoolean()).isTrue();
            var selected = List.of(Map.of("id", manual.path("id").asText(), "version", manual.path("version").asText()),
                    Map.of("id", item.path("id").asText(), "version", version));
            for (String token : List.of(reader,admin)) {
                var writes = Map.of(
                        path + query, Map.of("version",version, "hasOaSource", false, "attachmentFileIds", List.of(), "participants", owners(readerId)),
                        path + "/transitions" + query, Map.of("version",version, "action","ASSIGN","participants",owners(readerId)),
                        SUPPORT + "/batch-status" + query, Map.of("items",selected,"targetStatus","CLOSED","completionDateMode","TODAY"),
                        path + "/oa-source/acknowledge" + query, Map.of("contentHash",source.path("contentHash").asText()));
                for (var entry : writes.entrySet()) {
                    assertThat(write("POST",entry.getKey(),token,entry.getValue(),409).path("errorCode").asText())
                            .as(entry.getKey()).isEqualTo("OA_SOURCE_READ_ONLY");
                }
            }
            assertThat(write("GET", path + query, admin, null, 200)).isEqualTo(original);
            assertThat(write("GET", path + "/oa-source" + query, admin, null, 200)).isEqualTo(source);
            assertThat(write("GET", SUPPORT + "/" + manual.path("id").asText() + query, reader, null, 200)).isEqualTo(manual);
            assertThat(runSupported(query, options).path("unchangedCount").asInt()).isOne();
        }
    }

    @Test
    void policy008RecordsTheCorrectCompletionAndReclassifiesRepeatedNumbers() throws Exception {
        String number="A008-"+tag;
        for(String[] data:new String[][]{
            {"COM04","03检查确认","JIHUAWCRQ","TJRQ02"},
            {"BSAL05","08到货验收","JIHRJDZRQ","TIJSJ"},
            {"SER01","05E 费用承担部门审批","YUJWCRQ","TJRQ05D"},
            {"SER02","00归档","YUJWCRQ","TJRQ05"}
        }) {
            String flow=data[0],query="?workflowType="+flow;
            String settings=SALES_SYNC+"/settings"+query;
            var previous=write("GET",settings,admin,null,200);
            write("POST",settings,admin,Map.of("enabled",true,"endpointUrl",endpoint(),
                "startDate","2026-11-27","timeoutSeconds",16,"version",previous.path("version").asText()),200);
            var row=json.createObjectNode().put("DANH",number).put("SHENQRQ","2026-12-01")
                .put("RENWUMC","任务").put("RUANJSSNR","安装").put("KEHXQMS","现场").put("KEFXQMS","售前")
                .put("NODENAME",data[1]).put(data[2],"2026-12-10").put(data[3],"2026-12-12");
            REMOTE.put(flow,List.of(row));
            var run=runSupported(query,Map.of("mode","DEFAULT"));
            assertThat(value("""
                SELECT CONCAT(f.quality,':',f.completion_field,':',f.plan_on,':',DATE(f.completed_at+INTERVAL 8 HOUR))
                FROM t_review_observation o JOIN t_review_oa_fact f ON f.id=o.fact_id
                WHERE o.workflow_type=? AND o.run_id=? AND o.danh=?
                """,flow,run.path("runId").asText(),number)).isEqualTo("DONE:"+data[3]+":2026-12-10:2026-12-12");
            REMOTE.put(flow,List.of(row.deepCopy().put("NODENAME",flow.equals("SER02")?"00结束":"01其他")));
            var second=runSupported(query,Map.of("mode","DEFAULT"));
            assertThat(value("""
                SELECT f.quality FROM t_review_observation o JOIN t_review_oa_fact f ON f.id=o.fact_id
                WHERE o.workflow_type=? AND o.run_id=? AND o.danh=?
                """,flow,second.path("runId").asText(),number)).isEqualTo("UNASSIGNED");
        }
    }

    @Test
    void scheduledImportUsesServiceDatesOnFirstArrival() throws Exception {
        var day = jdbc.sql("SELECT COALESCE(MAX(business_date),DATE('2026-12-01')) FROM t_oa_schedule_round")
                .query(java.time.LocalDate.class).single().plusDays(1);
        jdbc.sql("""
                INSERT INTO t_oa_schedule_round (business_date,planned_at,schedule_version,authorized_by,state)
                VALUES (?,UTC_TIMESTAMP(3),1,?,'RUNNING')
                """).params(day, adminId).update();
        long round = Long.parseLong(value("SELECT id FROM t_oa_schedule_round WHERE business_date=?", day));
        for (String flow : List.of("COM04","BSAL05","BSCM04","SER01","SER02")) {
            jdbc.sql("INSERT INTO t_oa_schedule_item(round_id,workflow_type,date_kind,state) VALUES(?,?,?,?)")
                    .params(round, flow, flow.equals("BSAL05") ? "APPLY" : "ARCHIVE",
                            flow.startsWith("SER") ? "PENDING" : "SKIPPED").update();
        }
        var actor = new com.prdmanage.common.CurrentUser(Long.parseLong(adminId), "ps-admin-" + tag, tag, true);
        String number = "SCHEDULE-" + tag;
        for (String flow : List.of("SER01", "SER02")) {
            String query = "?workflowType=" + flow;
            String settings = SALES_SYNC + "/settings" + query;
            var previous = write("GET", settings, admin, null, 200);
            write("POST", settings, admin, Map.of("enabled", true, "endpointUrl", endpoint(),
                    "startDate", "2026-11-27", "timeoutSeconds", 16, "version", previous.path("version").asText()), 200);
            REMOTE.put(flow, List.of(json.createObjectNode().put("DANH", number)
                    .put("SHENQRQ", "2026-12-01").put("YUJWCRQ", "2026-12-15").put("LIUCZT","未归档")
                    .put("KEFXQMS", "定时售前").put("KEHXQMS", "定时售后")));
            assertThat(scheduled.snapshot(flow).starter().start(actor, round)).isTrue();
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> value(
                    "SELECT state FROM t_oa_schedule_item WHERE round_id=? AND workflow_type=?", round, flow).equals("SUCCEEDED"));
            var page = write("GET", SUPPORT + query + "&q=" + number, admin, null, 200);
            assertThat(page.path("total").asInt()).isOne();
            var first = page.path("items").get(0);
            assertThat(first.path("expectedCompletionDate").asText()).isEqualTo("2026-12-15");
            assertThat(first.path("proposerName").asText()).isEqualTo("来源未提供");
            assertThat(runSupported(query, Map.of("mode","DEFAULT")).path("unchangedCount").asInt()).isOne();
        }
    }

    @Test
    void replaysBothServiceDatesIncludingClearsInvalidValuesAndOldForms() throws Exception {
        String number = "DATE-" + tag;
        for (String flow : List.of("SER01","SER02")) {
            String query = "?workflowType=" + flow;
            String settings = SALES_SYNC + "/settings" + query;
            var previous = write("GET", settings, admin, null, 200);
            write("POST", settings, admin, Map.of("enabled", true, "endpointUrl", endpoint(),
                    "startDate", "2026-11-27", "timeoutSeconds", 16, "version", previous.path("version").asText()), 200);
            var incoming = sales(number, tag + "日期核对", "测试员" + tag).put("LIUCZT", "已归档")
                    .put("GUIDRQ", "2026-12-18").put("YONGHMC", tag + "日期核对")
                    .put("FUWRY", "测试员" + tag).put("KEHXQMS", "日期验收")
                    .put("NODENAME", "00结束").put("TJRQ05", "2026-12-17").put("TJRQ05D", "2026-12-17");
            incoming.remove("YUJWCRQ");
            var options = Map.of("mode", "DEFAULT");
            REMOTE.put(flow, List.of(incoming));
            assertThat(runSupported(query, options).path("createdCount").asInt()).isOne();
            String id = value("SELECT id FROM t_presales_support WHERE support_no=? AND workflow_type=?", number, flow);
            String path = SUPPORT + "/" + id;
            var original = write("GET", path + query, admin, null, 200);
            assertThat(original.path("expectedCompletionDate").isNull()).isTrue();
            assertThat(original.path("status").asText()).isEqualTo("CLOSED");
            long version = original.path("version").asLong();
            String last = null;
            for (String input : List.of("2026-12-15","2026-12-16","2026-12-16","absent","2026-02-30","conflict","clear","2026-02-30","2026-12-15")) {
                ObjectNode row = incoming.deepCopy();
                if (input.equals("clear")) row.putNull("YUJWCRQ");
                else if (!input.equals("absent")) row.put("yujwcrq", input.equals("conflict") ? "2026-12-16" : input);
                REMOTE.put(flow, input.equals("conflict")
                        ? List.of(row, row.deepCopy().put("yujwcrq","2026-12-15")) : List.of(row));
                var result = runSupported(query, options);
                String expected = input.startsWith("2026-12") ? input : input.equals("clear") ? null : last;
                if (!java.util.Objects.equals(expected, last)) version++;
                var detail = write("GET", path + query, admin, null, 200);
                assertThat(detail.path("expectedCompletionDate").asText(null)).as("%s %s", flow, input).isEqualTo(expected);
                assertThat(detail.path("version").asLong()).isEqualTo(version);
                assertThat(detail.path("actualCompletionDate")).isEqualTo(original.path("actualCompletionDate"));
                assertThat(detail.path("proposedOn")).isEqualTo(original.path("proposedOn"));
                var source = write("GET", path + "/oa-source" + query, admin, null, 200);
                assertThat(source.path("rawRows").get(0).has("YUJWCRQ")).isEqualTo(!input.equals("absent"));
                String state = input.startsWith("2026-12") ? "VALUE" : input.equals("clear") ? "CLEARED"
                        : input.equals("absent") ? "CARRIED" : "INVALID";
                assertThat(source.path("expectedState").asText()).isEqualTo(state);
                assertThat(source.path("expectedDate").asText(null)).isEqualTo(expected);
                if (!java.util.Objects.equals(expected, last)) {
                    assertThat(oaAuditCount(id, result.path("runId").asText())).isEqualTo("1");
                }
                assertThat(value("""
                        SELECT CONCAT(f.expected_state,':',IFNULL(f.plan_on,'-'))
                        FROM t_review_observation o JOIN t_review_oa_fact f ON f.id=o.fact_id
                        WHERE o.workflow_type=? AND o.run_id=? AND o.danh=?
                        """, flow, result.path("runId").asText(), number)).isEqualTo(state + ":" + (expected == null ? "-" : expected));
                last = expected;
            }
            var current = write("GET", path + query, reader, null, 200);
            for (String token : List.of(reader, admin)) {
                for (String date : java.util.Arrays.asList("2026-12-15", "2026-12-16", null)) {
                    var body = json.createObjectNode().put("version", current.path("version").asText()).put("expectedCompletionDate", date);
                    assertThat(write("POST", path + query, token, body, 409).path("errorCode").asText()).isEqualTo("OA_SOURCE_READ_ONLY");
                }
            }
            assertThat(write("GET", path + query, reader, null, 200)).isEqualTo(current);
            var list = write("GET", SUPPORT + query + "&q=" + number + "&expectedFrom=2026-12-15&expectedTo=2026-12-15", reader, null, 200);
            assertThat(list.path("total").asInt()).isOne();
            assertThat(list.path("items").get(0).path("expectedCompletionDate").asText()).isEqualTo("2026-12-15");
            var download = binary(SUPPORT + "/exports", reader, Map.of("filters", Map.of("workflowType", flow, "q", number,
                    "expectedFrom", "2026-12-15", "expectedTo", "2026-12-15"), "scope", "FILTERED_ALL", "format", "XLSX"), "POST");
            assertThat(download.statusCode()).isEqualTo(200);
            try (var book = org.apache.poi.ss.usermodel.WorkbookFactory.create(new java.io.ByteArrayInputStream(download.body()))) {
                var sheet = book.getSheetAt(0);
                assertThat(sheet.getLastRowNum()).isEqualTo(1);
                assertThat(sheet.getRow(1).getCell(0).toString()).isEqualTo(number);
                assertThat(new org.apache.poi.ss.usermodel.DataFormatter().formatCellValue(sheet.getRow(1).getCell(14)))
                        .isEqualTo("2026-12-15");
            }
        }
    }

    @Test
    void failedBatchCannotChangeTheTrustedDateOrItsNextBaseline() throws Exception {
        configureFlow(SALES_SYNC, "SER01");
        String no = "DATE-FAIL-" + tag;
        var valid = sales(no, tag + "失败对照", "验收员" + tag).put("YUJWCRQ", "2026-12-15");
        REMOTE.put("SER01", List.of(valid));
        runSales();
        var original = byNumber(no);
        String id = original.path("id").asText();
        for (String date : List.of("", "2026-12-20")) {
            var incoming = valid.deepCopy().put("YUJWCRQ", date);
            REMOTE.put("SER01", List.of(incoming, valid.deepCopy().put("DANH", "")));
            var failed = done(SALES_SYNC, start(SALES_SYNC), "PARTIAL_FAILED");
            assertThat(failed.path("failedCount").asInt()).isOne();
            assertThat(failed.path("failureExportable").asBoolean()).isTrue();
            assertThat(support(id).path("expectedCompletionDate").asText()).isEqualTo("2026-12-15");
            assertThat(source(id).path("expectedDate").asText()).isEqualTo("2026-12-15");
            var absent = valid.deepCopy();
            absent.remove("YUJWCRQ");
            REMOTE.put("SER01", List.of(absent));
            var next = runSales();
            assertThat(source(id).path("expectedState").asText()).isEqualTo("CARRIED");
            assertThat(value("""
                    SELECT f.plan_on FROM t_review_observation o JOIN t_review_oa_fact f ON f.id=o.fact_id
                    WHERE o.workflow_type='SER01' AND o.run_id=? AND o.danh=?
                    """, next.path("runId").asText(), no)).isEqualTo("2026-12-15");
        }
        REMOTE.put("SER01", List.of(valid.deepCopy().put("YUJWCRQ", "2026-12-20")));
        var success = runSales();
        assertThat(oaAuditCount(id, success.path("runId").asText())).isEqualTo("1");
        assertThat(support(id).path("expectedCompletionDate").asText()).isEqualTo("2026-12-20");
        assertThat(runSales().path("unchangedCount").asInt()).isOne();
        assertThat(support(id).path("version").asLong()).isEqualTo(original.path("version").asLong()+1);
    }

    @Test
    void inconsistentVariantsCannotPublishExpectedDate() throws Exception {
        assertThat(value("SELECT DATABASE()")).isEqualTo(SCHEMA);
        configureFlow(SALES_SYNC, "SER01");
        String no = "VARIANT-" + tag;
        var row = sales(no, tag + "变体对账", "验收员" + tag).put("YUJWCRQ", "2026-12-15")
                .put("NODENAME", "01其他").put("nodename", "01其他");
        REMOTE.put("SER01", List.of(row));
        runSales();
        String id = byNumber(no).path("id").asText();
        String trigger = "check_variant_" + tag;
        jdbc.sql("""
                CREATE TRIGGER %s BEFORE INSERT ON t_oa_field_variant FOR EACH ROW
                SET NEW.value_text=IF(NEW.danh_key='%s' AND NEW.field_key='nodename' AND NEW.occurrence_no=2,
                    CONCAT(NEW.value_text,' '),NEW.value_text)
                """.formatted(trigger, no)).update();
        try {
            REMOTE.put("SER01", List.of(row.deepCopy().put("YUJWCRQ", "2026-12-18")));
            var result = done(SALES_SYNC, start(SALES_SYNC), "FAILED");
            assertThat(result.path("batchError").asText()).contains("对账不一致");
            assertThat(source(id).path("expectedDate").asText()).isEqualTo("2026-12-15");
            assertThat(support(id).path("expectedCompletionDate").asText()).isEqualTo("2026-12-15");
        } finally {
            jdbc.sql("DROP TRIGGER " + trigger).update();
        }
    }

    @Test
    void terminalAuditFailureRetriesWithoutPollingOrDoublePromotion() throws Exception {
        configureFlow(SALES_SYNC, "SER01");
        var row = sales("FINAL-" + tag, tag + "终态重试", "验收员" + tag).put("YUJWCRQ", "2026-12-15");
        REMOTE.put("SER01", List.of(row));
        runSales();
        var original = byNumber("FINAL-" + tag);
        String id = original.path("id").asText();
        var failed = new CountDownLatch(1);
        var retry = new CountDownLatch(1);
        OperationAudit target = AopTestUtils.getUltimateTargetObject(writes);
        doAnswer(call -> {
            failed.countDown();
            throw new DataAccessResourceFailureException("模拟终态事务回滚");
        }).doAnswer(call -> {
            retry.countDown();
            return call.callRealMethod();
        }).when(target).record(eq(Long.valueOf(adminId)), eq("PRESALES_SUPPORT"), eq(Long.parseLong(id)),
                eq("OA_EXPECTED_DATE"), any(JsonNode.class));
        REMOTE.put("SER01", List.of(row.deepCopy().put("YUJWCRQ", "2026-12-18")));
        String run = start(SALES_SYNC);
        try {
            assertThat(failed.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(retry.await(12, TimeUnit.SECONDS)).isTrue();
            done(SALES_SYNC, run);
            runs.retryCompletion();
            verify(AopTestUtils.<ReviewCoverageReconciler>getUltimateTargetObject(coverage))
                    .finished("SER01", Long.parseLong(run));
            assertThat(value("SELECT COUNT(*) FROM t_oa_field_ser01 WHERE run_id=?", run)).isEqualTo("1");
            assertThat(value("SELECT COUNT(*) FROM t_review_observation WHERE workflow_type='SER01' AND run_id=?", run))
                    .isEqualTo("1");
            assertThat(source(id).path("expectedDate").asText()).isEqualTo("2026-12-18");
            assertThat(support(id).path("version").asLong()).isEqualTo(original.path("version").asLong() + 1);
            assertThat(value("SELECT COUNT(*) FROM t_operation_log WHERE target_id=? AND action='OA_EXPECTED_DATE' "
                    + "AND change_summary->>'$.runId'=?", id, run)).isEqualTo("1");
        } finally {
            reset(target);
        }
    }

    @Test
    void cancellationAndRecoveryDiscardDatesAfterTheFirstCommit() throws Exception {
        configureFlow(SALES_SYNC, "SER01");
        var first = sales("A-" + tag, tag + "中断对照", "验收员" + tag).put("YUJWCRQ", "2026-12-15");
        var second = first.deepCopy().put("DANH", "B-" + tag);
        REMOTE.put("SER01", List.of(first, second));
        runSales();
        String id = byNumber("A-" + tag).path("id").asText();
        long other = byNumber("B-" + tag).path("id").asLong();
        var original = support(id);
        String interrupted = null;
        for (boolean recovery : List.of(false, true)) {
            var paused = new CountDownLatch(1);
            var resume = new CountDownLatch(1);
            OperationAudit target = AopTestUtils.getUltimateTargetObject(writes);
            doAnswer(call -> {
                paused.countDown();
                if (!resume.await(15, TimeUnit.SECONDS)) throw new AssertionError("未恢复同步");
                return call.callRealMethod();
            }).when(target).record(eq(Long.valueOf(adminId)), eq("PRESALES_SUPPORT"), eq(other),
                    eq("OA_UPDATE"), any(JsonNode.class));
            REMOTE.put("SER01", List.of(first.deepCopy().put("YUJWCRQ", recovery ? "2026-12-20" : ""),
                    second.deepCopy().put("YUJWCRQ", recovery ? "2026-12-22" : "2026-12-21")));
            String run = start(SALES_SYNC);
            try {
                assertThat(paused.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(support(id).path("expectedCompletionDate").asText()).isEqualTo("2026-12-15");
                if (recovery) {
                    runs.recover();
                } else {
                    write("POST", SALES_SYNC + "/runs/" + run + "/cancel", admin, null, 200);
                }
            } finally {
                resume.countDown();
            }
            done(SALES_SYNC, run, "FAILED");
            interrupted = run;
            reset(target);
            assertThat(value("SELECT raw_row_count FROM t_presales_oa_sync_run WHERE id=?", run)).isEqualTo("2");
            assertThat(value("SELECT source_line FROM t_oa_field_ser01 WHERE run_id=?", run)).isEqualTo("1");
            assertThat(source(id).path("expectedDate").asText()).isEqualTo("2026-12-15");
            assertThat(support(id).path("version")).isEqualTo(original.path("version"));
            assertThat(value("SELECT COUNT(*) FROM t_operation_log WHERE target_id=? AND action='OA_EXPECTED_DATE' "
                    + "AND change_summary->>'$.runId'=?", id, run)).isEqualTo("0");
        }
        // Replay the exact first row from the interrupted run, including its already-stored hash.
        String resumed = start(SALES_SYNC);
        for (int i = 0; i < 20 && resumed.equals(interrupted); i++) {
            Thread.sleep(100);
            resumed = start(SALES_SYNC);
        }
        done(SALES_SYNC, resumed);
        assertThat(source(id).path("expectedDate").asText()).isEqualTo("2026-12-20");
        assertThat(support(id).path("version").asLong()).isEqualTo(original.path("version").asLong() + 1);
        assertThat(oaAuditCount(id, resumed)).isEqualTo("1");
        assertThat(runSales().path("unchangedCount").asInt()).isEqualTo(2);
    }

    @Test
    void alternatingServiceDatesKeepDifferentDaysForTheSameNumber() throws Exception {
        String no = "CROSS-" + tag;
        var original = sales(no, tag + "日期对照", "核对员" + tag).put("LIUCZT", "已归档")
                .put("GUIDRQ","2026-12-18").put("NODENAME","00结束").put("YONGHMC",tag+"日期对照")
                .put("FUWRY","核对员"+tag).put("KEHXQMS","同号验收")
                .put("TJRQ05","2026-12-17").put("TJRQ05D","2026-12-17");
        var ids = new java.util.HashMap<String,String>();
        var dates = new java.util.HashMap<String,String>();
        var snapshots = new java.util.HashMap<String,JsonNode>();
        for (String step : List.of("SER01:15","SER02:16","SER01:14","SER02:-","SER01:-","SER02:16","SER01:15")) {
            String changed = step.substring(0,5);
            String day = step.endsWith("-") ? null : "2026-12-" + step.substring(6);
            String query = "?workflowType=" + changed;
            if (!ids.containsKey(changed)) {
                var config = write("GET", SALES_SYNC+"/settings"+query, admin,null,200);
                write("POST", SALES_SYNC+"/settings"+query,admin,Map.of("enabled",true,"endpointUrl",endpoint(),
                        "startDate","2026-11-27","timeoutSeconds",16,"version",config.path("version").asText()),200);
            }
            REMOTE.put(changed, List.of(original.deepCopy().put("YUJWCRQ",day)));
            var result = runSupported(query,Map.of("mode","DEFAULT"));
            assertThat(result.path("createdCount").asInt()).isEqualTo(ids.containsKey(changed) ? 0 : 1);
            ids.putIfAbsent(changed,value("SELECT id FROM t_presales_support WHERE workflow_type=? AND support_no=?",changed,no));
            dates.put(changed,day);
            for (String flow : ids.keySet()) {
                String wanted = dates.get(flow);
                String key = "?workflowType="+flow;
                String path = SUPPORT+"/"+ids.get(flow);
                var detail = write("GET",path+key,admin,null,200);
                var source = write("GET",path+"/oa-source"+key,admin,null,200);
                if (!flow.equals(changed)) assertThat(detail).isEqualTo(snapshots.get(flow));
                snapshots.put(flow,detail);
                assertThat(detail.path("expectedCompletionDate").asText(null)).isEqualTo(wanted);
                assertThat(detail.path("proposedOn").asText()).isEqualTo("2026-11-25");
                assertThat(source.path("expectedDate").asText(null)).isEqualTo(wanted);
                assertThat(source.path("rawRows").get(0).path(flow.equals("SER01")?"TJRQ05D":"TJRQ05").asText())
                        .isEqualTo("2026-12-17");
                String bound = wanted==null ? "2026-12-15" : wanted;
                var page = write("GET",SUPPORT+key+"&q="+no+"&expectedFrom="+bound+"&expectedTo="+bound,admin,null,200);
                assertThat(page.path("total").asInt()).isEqualTo(wanted==null ? 0 : 1);
                if (wanted!=null) assertThat(page.path("items").get(0).path("id").asText()).isEqualTo(ids.get(flow));
                var download=binary(SUPPORT+"/exports",admin,Map.of("filters",Map.of("workflowType",flow,"q",no),
                        "scope","FILTERED_ALL","format","XLSX"),"POST");
                assertThat(download.statusCode()).isEqualTo(200);
                try (var book=org.apache.poi.ss.usermodel.WorkbookFactory.create(new java.io.ByteArrayInputStream(download.body()))) {
                    var sheet=book.getSheetAt(0);
                    assertThat(sheet.getLastRowNum()).isEqualTo(1);
                    assertThat(sheet.getRow(1).getCell(0).toString()).isEqualTo(no);
                    assertThat(new org.apache.poi.ss.usermodel.DataFormatter().formatCellValue(sheet.getRow(1).getCell(14)))
                            .isEqualTo(wanted==null?"":wanted);
                }
            }
        }
    }

    @Test
    void legacySourceShowsUnverifiedBasisUntilTheFirstRefresh() throws Exception {
        configureFlow(SALES_SYNC,"SER01");
        String no="BASIS-"+tag;
        var incoming=sales(no,tag+"旧依据","复核人"+tag).put("YUJWCRQ","2026-12-15");
        REMOTE.put("SER01",List.of(incoming));
        runSales();
        String id=byNumber(no).path("id").asText();
        jdbc.sql("""
                UPDATE t_presales_oa_source o JOIN t_presales_support s ON s.id=o.support_id
                SET o.mapping_values=JSON_REMOVE(o.mapping_values,'$.expectedState'),
                    s.legacy_expected_completion_date='2026-12-10',s.expected_completion_date=NULL
                WHERE s.id=?
                """).param(id).update();
        assertThat(source(id).path("expectedState").asText()).isEqualTo("UNVERIFIED");
        assertThat(source(id).path("expectedDate").isNull()).isTrue();
        runSales();
        assertThat(source(id).path("expectedState").asText()).isEqualTo("VALUE");
        assertThat(source(id).path("expectedDate").asText()).isEqualTo("2026-12-15");
    }

    private void assertCollaboration(JsonNode support) throws Exception {
        String id = support.path("id").asText();
        String category = value("SELECT id FROM t_dictionary_item WHERE item_code='DELIVERY'");
        var doc = write("POST", "/documents", reader, Map.of("targetType", "PRESALES_SUPPORT", "targetId", id,
                "name", "售前交付文档", "categoryItemId", category, "versionNo", "1.0",
                "fileId", upload("DOCUMENT_VERSION", false), "clientRequestId", tag + "-doc1"), 200);
        var next = write("POST", "/documents/" + doc.path("id").asText() + "/versions", reader,
                Map.of("version", doc.path("version").asText(), "versionNo", "2.0",
                        "fileId", upload("DOCUMENT_VERSION", false), "clientRequestId", tag + "-doc2"), 200);
        assertThat(next.path("savedVersion").path("id").asText()).isNotBlank();
        String versionId = next.path("savedVersion").path("id").asText();
        var download = binary("/documents/" + next.path("id").asText() + "/versions/" + versionId + "/download",
                reader, null, "GET");
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(value("""
                SELECT COUNT(*) FROM t_operation_log WHERE target_type='FILE' AND target_id=?
                  AND action='DOWNLOAD_REQUESTED' AND request_id=?
                """, next.path("savedVersion").path("fileId").asText(),
                download.headers().firstValue("X-Request-Id").orElseThrow())).isEqualTo("1");
        var candidates = write("GET", SUPPORT + "/" + id + "/comments/mention-candidates?q=ps-admin-" + tag,
                reader, null, 200).path("items");
        assertThat(candidates).anySatisfy(candidate -> {
            assertThat(candidate.path("userId").asText()).isEqualTo(adminId);
            assertThat(candidate.path("status").asText()).isEqualTo("ACTIVE");
        });
        var comment = write("POST", SUPPORT + "/" + id + "/comments", reader, Map.of("clientRequestId", tag + "-comment",
                "body", List.of(Map.of("type", "text", "text", "验证协作"), Map.of("type", "mention", "userId", adminId)),
                "attachmentFileIds", List.of(upload("COMMENT_ATTACHMENT", false))), 200);
        assertThat(comment.path("attachments").size()).isOne();
        var messages = write("GET", "/inbox", admin, null, 200).path("items");
        assertThat(messages).anySatisfy(message -> {
            assertThat(message.path("commentId").asText()).isEqualTo(comment.path("id").asText());
            assertThat(message.path("targetType").asText()).isEqualTo("PRESALES_SUPPORT");
            assertThat(message.path("targetId").asText()).isEqualTo(id);
        });
    }

    @Test
    void protectsIntegrationButUnlinksDeletedRdProjectAndBatchesAllCompletionDateModes() throws Exception {
        var category = value("SELECT id FROM t_dictionary_item WHERE item_code='OA_UNCLASSIFIED'");
        var integration = write("POST", "/integration-projects", reader, Map.of("name", tag + "售前依赖集成",
                "projectType", "OTHER", "customerTypeItemId", category), 200);
        var rd = write("POST", "/rd-projects", reader, Map.of("name", tag + "售前依赖研发", "projectNo", "PS-RD-" + tag,
                "projectType", "SOFTWARE", "developmentType", "ITERATION", "projectSize", "SMALL"), 200);
        String due = clock.businessDate().plusDays(2).toString();
        var referenced = seeded("SER01", reader, readerId, null, Map.of("title", tag + "依赖验证",
                "requirementHtml", "<p>待处理</p>", "integrationProjectId", integration.path("id").asText(),
                "rdProjectId", rd.path("id").asText(), "requiredCompletionDate", due));
        assertDependency("/integration-projects", integration);
        assertThat(referenced.path("rdProjectId").asText()).isEqualTo(rd.path("id").asText());
        write("DELETE", "/rd-projects/" + rd.path("id").asText() + "?version=" + rd.path("version").asText(),
                reader, null, 200);
        var detail = support(referenced.path("id").asText());
        assertThat(detail.path("integrationProjectId").asText()).isEqualTo(integration.path("id").asText());
        assertThat(detail.path("rdProjectId").isNull()).isTrue();
        assertThat(detail.path("version").asLong()).isEqualTo(referenced.path("version").asLong() + 1);
        assertThat(detail.path("supportNo")).isEqualTo(referenced.path("supportNo"));
        assertThat(detail.path("requiredCompletionDate").asText()).isEqualTo(due);
        referenced = detail;
        var noDate = seeded("SER01", reader, readerId, null, Map.of("title", tag + "缺完成日期", "requirementHtml", "<p>待处理</p>"));
        var error = batch("RESOLVED", "REQUIRED", null, 422, referenced, noDate);
        assertThat(error.path("conflicts").get(0).asText()).isEqualTo(noDate.path("supportNo").asText());
        assertThat(support(referenced.path("id").asText()).path("status").asText()).isEqualTo("UNASSIGNED");
        assertThat(batch("RESOLVED", "REQUIRED", null, 200, referenced).path("changedCount").asInt()).isOne();
        assertThat(support(referenced.path("id").asText()).path("actualCompletionDate").asText()).isEqualTo(due);
        assertThat(batch("RESOLVED", "TODAY", null, 200, noDate).path("changedCount").asInt()).isOne();
        var loaded = support(noDate.path("id").asText());
        assertThat(loaded.path("actualCompletionDate").asText()).isEqualTo(clock.businessDate().toString());
        String explicit = clock.businessDate().plusDays(1).toString();
        assertThat(batch("CLOSED", "EXPLICIT", explicit, 200, loaded).path("changedCount").asInt()).isOne();
        assertThat(support(loaded.path("id").asText()).path("actualCompletionDate").asText()).isEqualTo(explicit);
    }

    @Test
    void bothFlowsReuseTheSameNewProjectAndPersonWhileBatchesRemainSeparate() throws Exception {
        assertThat(write("GET", SALES_SYNC + "/settings", reader, null, 403).path("errorCode").asText()).isEqualTo("OPERATION_FORBIDDEN");
        configureFlow(ISSUE_SYNC, "BSCM04");
        configureFlow(SALES_SYNC, "SER01");
        String name = tag + "并发验收馆";
        String person = "程并发" + tag;
        String salesNo = "SER-" + tag + "-CONCURRENT";
        String issueNo = "BSCM-" + tag + "-CONCURRENT";
        REMOTE.put("SER01", List.of(sales(salesNo, name, person)));
        REMOTE.put("BSCM04", List.of(json.createObjectNode().put("DANH", issueNo).put("KEHMC", name)
                .put("SHENQR", person).put("SHENQRQ", "2026-11-25").put("WENTCLGCS", person)
                .put("XIANGXMS", "双流程并发验收").put("LIUCZT", "未归档").put("RENWULX", "问题")));
        gate = new CyclicBarrier(2);
        String issueRun = start(ISSUE_SYNC);
        String salesRun = start(SALES_SYNC);
        assertThat(done(ISSUE_SYNC, issueRun).path("createdCount").asInt()).isOne();
        assertThat(done(SALES_SYNC, salesRun).path("createdCount").asInt()).isOne();
        gate = null;
        assertThat(value("SELECT COUNT(*) FROM t_integration_project WHERE name=?", name)).isEqualTo("1");
        assertThat(value("SELECT COUNT(*) FROM t_user WHERE display_name=?", person)).isEqualTo("1");
        var synchronizedSale = byNumber(salesNo);
        assertThat(value("SELECT integration_project_id FROM t_issue WHERE issue_no=?", issueNo))
                .isEqualTo(synchronizedSale.path("integrationProjectId").asText());
        assertThat(value("SELECT proposed_by FROM t_issue WHERE issue_no=?", issueNo))
                .isEqualTo(synchronizedSale.path("proposedBy").asText());
        assertThat(write("GET", ISSUE_SYNC + "/runs/latest", admin, null, 200).path("runId").asText()).isEqualTo(issueRun);
        String manual = seeded("SER01", reader, readerId, null, Map.of("title",tag + "文档对照")).path("id").asText();
        assertReadOnlyDocuments("PRESALES_SUPPORT", synchronizedSale.path("id").asText(), manual);
        assertReadOnlyDocuments("ISSUE", value("SELECT id FROM t_issue WHERE issue_no=?", issueNo), manual);
    }

    private void assertReadOnlyDocuments(String type, String id, String manual) throws Exception {
        String category = value("SELECT id FROM t_dictionary_item WHERE item_code='DELIVERY'");
        String key = tag + "-" + type;
        var input = Map.of("targetType", type, "targetId", id, "name", "只读关联", "categoryItemId", category,
                "versionNo", "1.0", "fileId", upload("DOCUMENT_VERSION", false), "clientRequestId", key + "-new");
        assertThat(write("POST", "/documents", reader, input, 409).path("errorCode").asText()).isEqualTo("OA_SOURCE_READ_ONLY");
        var batch = write("POST", "/documents/batch", reader, Map.of("items",List.of(input)), 200);
        assertThat(batch.path("items").get(0).path("error").path("errorCode").asText()).isEqualTo("OA_SOURCE_READ_ONLY");
        assertThat(value("SELECT COUNT(*) FROM t_document WHERE target_type=? AND target_id=?", type,id)).isEqualTo("0");
        var prior = write("POST", "/documents", reader, Map.of("targetType", "PRESALES_SUPPORT", "targetId", manual,
                "name", "旧文档", "categoryItemId", category, "versionNo", "1.0",
                "fileId", upload("DOCUMENT_VERSION", false), "clientRequestId", key + "-old"), 200);
        // Simulate a V36 attachment without creating an OA link through the new API.
        String doc = prior.path("id").asText();
        jdbc.sql("UPDATE t_document SET target_type=?,target_id=? WHERE id=?").params(type, id, doc).update();
        var list = write("GET", "/documents?targetType=" + type + "&targetId=" + id, reader, null, 200);
        assertThat(list.path("items").get(0).path("readOnly").asBoolean()).isTrue();
        assertThat(write("POST", "/documents/" + doc + "/versions", reader, Map.of("version", prior.path("version").asText(),
                "versionNo","2.0", "fileId", upload("DOCUMENT_VERSION", false), "clientRequestId", key + "-replace"), 409)
                .path("errorCode").asText()).isEqualTo("OA_SOURCE_READ_ONLY");
        assertThat(value("SELECT COUNT(*) FROM t_document_version WHERE document_id=?", doc)).isEqualTo("1");
        assertThat(binary("/documents/" + doc + "/versions/" + prior.path("savedVersion").path("id").asText()
                + "/download", reader, null, "GET").statusCode()).isEqualTo(200);
    }

    @Test
    void preservesPriorManualValuesOnReplayAndRejectsNewChangesAndAcknowledgement() throws Exception {
        configureFlow(SALES_SYNC, "SER01");
        String no = "SER-" + tag + "-REPLAY";
        var incoming = sales(no, tag + "回放验收馆", "陈回放" + tag);
        REMOTE.put("SER01", List.of(incoming));
        assertThat(runSales().path("createdCount").asInt()).isOne();
        var original = byNumber(no);
        String id = original.path("id").asText();
        assertThat(original.path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(original.path("solutionHtml").asText()).contains("处理意见");
        assertThat(original.path("reportHtml").asText()).contains("支持报告");
        var imported = source(id);
        assertThat(imported.path("rawRows").get(0).size()).isEqualTo(OaPresalesBatch.FIELDS.size());
        assertThat(imported.path("pendingReasons")).isEmpty();
        assertThat(runSales().path("unchangedCount").asInt()).isOne();
        assertThat(support(id).path("version")).isEqualTo(original.path("version"));
        write("POST", SUPPORT + "/" + id, reader, Map.of("version", original.path("version").asText(),
                "title", "人工标题", "solutionHtml", "<p>人工解决</p>", "reportHtml", "<p>人工报告</p>",
                "participants", owners(readerId)), 409);
        assertThat(support(id)).isEqualTo(original);
        // Emulate divergence saved before the read-only upgrade.
        jdbc.sql("UPDATE t_presales_support SET title='人工标题',solution_html='<p>人工解决</p>',report_html='<p>人工报告</p>' WHERE id=?")
                .param(id).update();
        jdbc.sql("UPDATE t_presales_support_participant SET user_id=? WHERE support_id=? AND role='OWNER'").params(readerId, id).update();
        var manual = support(id);
        String pendingRun = assertReplay(id, manual, true);
        assertThat(oaAuditCount(id, pendingRun)).isEqualTo("1");
        assertThat(oaAuditCount(id, assertReplay(id, manual, true))).isEqualTo("0");
        var review = source(id);
        write("POST", SUPPORT + "/" + id + "/oa-source/acknowledge", reader,
                Map.of("contentHash", review.path("contentHash").asText()), 409);
        assertThat(source(id)).isEqualTo(review);
        write("POST", SUPPORT + "/" + id, reader,
                Map.of("version", manual.path("version").asText(), "description", "无关说明"), 409);
        assertReplay(id, manual, true);
        REMOTE.put("SER01", List.of(incoming.deepCopy().put("KEFXQMS", "OA 后续变更内容。")
                .put("YIJIAN_RWFZR", "OA 变更意见").put("BAOGAO1", "OA 变更报告")));
        var updated = runSales();
        assertThat(updated.path("updatedCount").asInt()).isOne();
        assertThat(oaAuditCount(id, updated.path("runId").asText())).isEqualTo("1");
        var changed = support(id);
        assertManualValues(changed);
        assertThat(changed.path("requirementHtml").asText()).contains("OA 后续变更内容");
        assertThat(source(id).path("pendingReasons").toString()).contains("CONFLICT");
        write("POST", SALES_SYNC + "/" + id + "/customer", admin,
                Map.of("version", changed.path("version").asText(), "customerName", tag + "修正验收馆"), 409);
        assertThat(support(id)).isEqualTo(changed);
    }

    @Test
    void historicalStatusExcludesOaAndRespectsOlderClosureOnDateChanges() throws Exception {
        String cutoff = "2001-06-20";
        String expected = "2001-06-25";
        String no = "SER-" + tag + "-HISTORY";
        configureFlow(SALES_SYNC, "SER01");
        var incoming = sales(no, tag + "历史验收馆", "程历史" + tag).put("SHENQRQ", cutoff).put("YUJWCRQ",expected);
        REMOTE.put("SER01", List.of(incoming));
        assertThat(runSales().path("createdCount").asInt()).isOne();
        var original = byNumber(no);
        String id = original.path("id").asText();
        write("POST", SUPPORT + "/" + id, admin, Map.of("version", original.path("version").asText(),
                "expectedCompletionDate", expected, "requiredCompletionDate", "2001-06-23", "description", "原说明"), 409);
        assertThat(original.path("expectedCompletionDate").asText()).isEqualTo(expected);
        assertThat(write("GET", SUPPORT + "?q=" + url(no) + "&superOverdue=true", admin, null, 200)
                .path("total").asInt()).isOne();
        assertThat(write("GET", SUPPORT + "/historical-status/candidates", reader, null, 403)
                .path("errorCode").asText()).isEqualTo("OPERATION_FORBIDDEN");
        historicalSelected(reader, cutoff, original, 403);
        assertThat(write("GET", SUPPORT + "/historical-status/candidates", admin, null, 200)
                .path("defaultCutoffDate").asText()).isEqualTo(clock.businessDate().minusYears(1).toString());
        var candidates = write("GET", SUPPORT + "/historical-status/candidates?cutoffDate=" + cutoff, admin, null, 200)
                .path("page").path("items");
        assertThat(candidates).noneMatch(row -> id.equals(row.path("id").asText()));
        assertThat(historicalSelected(admin, cutoff, original, 409).path("errorCode").asText()).isEqualTo("OA_SOURCE_READ_ONLY");
        assertThat(support(id)).isEqualTo(original);
        var manual = seeded("SER01", admin, adminId, null, Map.of("proposedOn",cutoff,"description","原说明"));
        var error = historicalSelected(admin, "2001-06-19", manual, 422);
        assertThat(error.path("conflicts").get(0).asText()).isEqualTo(manual.path("supportNo").asText());
        assertThat(historicalSelected(admin, cutoff, manual, 200).path("updatedCount").asInt()).isOne();
        var updated = support(manual.path("id").asText());
        assertThat(updated.path("transitions").get(0).path("action").asText()).isEqualTo("BATCH_STATUS");
        assertThat(updated.path("description").asText()).contains("原说明","强制历史状态更新",
                clock.businessDate().format(DateTimeFormatter.BASIC_ISO_DATE));
        assertThat(value("SELECT COUNT(*) FROM t_operation_log WHERE target_id=? AND target_type='PRESALES_SUPPORT'"
                + " AND action='HISTORICAL_STATUS'", manual.path("id").asText())).isEqualTo("1");
        // Pre-upgrade closed OA row. Later imports still own its expected date.
        String description = "原说明";
        jdbc.sql("UPDATE t_presales_support SET status='CLOSED', description=?, actual_completion_date=? WHERE id=?")
                .params(description, expected, id).update();
        jdbc.sql("UPDATE t_presales_oa_source SET mapping_values=JSON_SET(mapping_values,'$.historicalClosed',CAST('true' AS JSON)) WHERE support_id=?")
                .param(id).update();
        var closed = support(id);
        REMOTE.put("SER01", List.of(incoming.deepCopy().put("KEFXQMS", "矛盾未归档来源").put("GUIDRQ", "2001-06-30")
                .put("YUJWCRQ","2001-06-27")));
        assertThat(runSales().path("updatedCount").asInt()).isOne();
        var frozen = support(id);
        assertThat(frozen.path("status").asText()).isEqualTo("CLOSED");
        assertThat(frozen.path("version").asLong()).isEqualTo(closed.path("version").asLong()+1);
        assertThat(frozen.path("expectedCompletionDate").asText()).isEqualTo("2001-06-27");
        assertThat(frozen.path("description").asText()).isEqualTo(description);
        assertThat(frozen.path("actualCompletionDate").asText()).isEqualTo(expected);
        assertThat(source(id).path("pendingReasons").toString()).contains("CONFLICT");
        assertThat(historicalMarker(id)).isEqualTo("true");
        REMOTE.put("SER01", List.of(incoming.deepCopy().put("LIUCZT", "已归档").put("GUIDRQ", "2001-06-30")));
        assertThat(runSales().path("updatedCount").asInt()).isOne();
        var formallyClosed = support(id);
        assertThat(formallyClosed.path("description").asText()).isEqualTo(description);
        assertThat(formallyClosed.path("actualCompletionDate").asText()).isEqualTo("2001-06-30");
        assertThat(historicalMarker(id)).isEqualTo("true");
        write("POST", SUPPORT + "/" + id, admin, Map.of("version", formallyClosed.path("version").asText(),
                "status", "IN_PROGRESS", "participants", owners(readerId)), 409);
        assertThat(historicalMarker(id)).isEqualTo("true");
    }

    @Test
    void historicalAllUsesCutoffButIgnoresManualExpectedDate() throws Exception {
        String cutoff = "1901-01-03";
        var first = seeded("SER01", admin, adminId, "1901-01-05", Map.of("title", tag + "历史验收",
                "requirementHtml", "<p>隔离数据</p>", "proposedOn", cutoff));
        String id = first.path("id").asText();
        String filter = "?q=" + url(first.path("supportNo").asText()) + "&overdue=true";
        assertThat(write("GET", SUPPORT + filter, admin, null, 200).path("total").asInt()).isZero();
        write("POST", SUPPORT + "/" + id, admin, Map.of("version", first.path("version").asText(),
                "expectedCompletionDate", ""), 422);
        var result = write("POST", SUPPORT + "/historical-status", admin, Map.of("cutoffDate", cutoff,
                "scope", "ALL_MATCHING"), 200);
        assertThat(result.path("updatedCount").asInt()).isOne();
        var closed = support(id);
        assertThat(closed.path("actualCompletionDate").asText()).isEqualTo(cutoff);
        assertThat(historicalSelected(admin, cutoff, closed, 200).path("skippedCount").asInt()).isOne();
    }

    private JsonNode historicalSelected(String token, String cutoff, JsonNode row, int status) throws Exception {
        return write("POST", SUPPORT + "/historical-status", token, Map.of("scope", "SELECTED", "cutoffDate", cutoff,
                "items", List.of(Map.of("id", row.path("id").asText(), "version", row.path("version").asText()))), status);
    }

    private String historicalMarker(String id) {
        return jdbc.sql("SELECT JSON_UNQUOTE(JSON_EXTRACT(mapping_values,'$.historicalClosed'))"
                + " FROM t_presales_oa_source WHERE support_id=?").param(id).query(String.class).optional().orElse(null);
    }

    private String assertReplay(String id, JsonNode before, boolean pending) throws Exception {
        var rerun = runSales();
        assertThat(rerun.path("unchangedCount").asInt()).isOne();
        assertThat(rerun.path("pendingCount").asInt()).isEqualTo(pending ? 1 : 0);
        var after = support(id);
        assertThat(after.path("version")).isEqualTo(before.path("version"));
        assertManualValues(after);
        assertThat(source(id).path("pendingReasons").toString().contains("CONFLICT")).isEqualTo(pending);
        return rerun.path("runId").asText();
    }

    private String oaAuditCount(String id, String runId) {
        return value("""
                SELECT COUNT(*) FROM t_operation_log WHERE target_type='PRESALES_SUPPORT' AND target_id=?
                  AND action='OA_UPDATE' AND COALESCE(change_summary->>'$.runId',change_summary->>'$.oaRunId')=?
                """, id, runId);
    }

    @Test
    void rollsBackUncommittedOaAuditAndAuditsTheFailureDownload() throws Exception {
        configureFlow(SALES_SYNC, "SER01");
        String no = "SER-" + tag + "-AUDIT-FAILURE";
        REMOTE.put("SER01", List.of(sales(no, tag + "导出验收馆", "陈验收" + tag)));
        assertThat(runSales().path("createdCount").asInt()).isOne();
        var current = byNumber(no);
        String id = current.path("id").asText();
        REMOTE.put("SER01", List.of(sales(no, tag + "导出验收馆", "陈验收" + tag).put("YUJWCRQ","2026-12-15")));
        var snapshot = source(id);
        OperationAudit target = AopTestUtils.getUltimateTargetObject(writes);
        doThrow(new DataAccessResourceFailureException("模拟同步审核写入失败")).when(target)
                .record(eq(Long.valueOf(adminId)), eq("PRESALES_SUPPORT"), eq(Long.parseLong(id)), eq("OA_UPDATE"), any(JsonNode.class));
        String runId;
        try {
            runId = start(SALES_SYNC);
            var failed = done(SALES_SYNC, runId, "FAILED");
            assertThat(failed.path("failedCount").asInt()).isOne();
            assertThat(failed.path("failureExportable").asBoolean()).isTrue();
            assertThat(oaAuditCount(id, runId)).isEqualTo("0");
            assertThat(support(id)).isEqualTo(current);
            assertThat(source(id)).isEqualTo(snapshot);
            assertThat(value("SELECT COUNT(*) FROM t_review_observation WHERE workflow_type='SER01' AND run_id=?", runId)).isEqualTo("0");
            assertThat(source(id).path("pendingReasons").toString()).doesNotContain("CONFLICT");
        } finally {
            reset(target);
        }

        String path = SALES_SYNC + "/runs/" + runId + "/failures.xlsx";
        assertThat(binary(path, reader, null, "GET").statusCode()).isEqualTo(403);
        var download = binary(path, admin, null, "GET");
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).startsWith((byte) 'P', (byte) 'K');
        assertThat(value("""
                SELECT COUNT(*) FROM t_operation_log WHERE target_type='PRESALES_OA_SYNC_RUN' AND target_id=?
                  AND action='FAILURE_EXPORT_REQUESTED' AND change_summary->>'$.format'='XLSX' AND request_id=?
                """, runId, download.headers().firstValue("X-Request-Id").orElseThrow())).isEqualTo("1");
    }

    private void assertManualValues(JsonNode support) {
        assertThat(support.path("title").asText()).isEqualTo("人工标题");
        assertThat(support.path("solutionHtml").asText()).isEqualTo("<p>人工解决</p>");
        assertThat(support.path("reportHtml").asText()).isEqualTo("<p>人工报告</p>");
        assertThat(support.path("participants").get(0).path("userId").asText()).isEqualTo(readerId);
    }

    private ObjectNode sales(String number, String customer, String person) {
        var row = json.createObjectNode();
        OaPresalesBatch.FIELDS.forEach(field -> row.put(field, ""));
        return row.put("DANH", number).put("KEHMC", customer).put("SHENQR", person + "（备注）")
                .put("RENWCLR", person + "(50000)，" + person).put("SHENQRQ", "2026-11-25")
                .put("QICR", "测试起草人").put("LIUCZT", "未归档").put("KEFXQMS", "业务标题。<br>业务描述")
                .put("YIJIAN_RWFZR", "OA 处理意见").put("BAOGAO1", "OA 支持报告");
    }

    @Test
    void supportsOfDifferentTypesCanShareNumbersButNotRunIdsOrRecords() throws Exception {
        String number = "same-" + tag;
        for (String flow : List.of("COM04", "BSAL05", "SER02")) {
            String query = "?workflowType=" + flow;
            String settings = SALES_SYNC + "/settings" + query;
            var previous = write("GET", settings, admin, null, 200);
            assertThat(previous.path("workflowType").asText()).isEqualTo(flow);
            write("POST", settings, admin, Map.of("enabled", true, "endpointUrl", endpoint(),
                    "startDate", "2026-11-27", "timeoutSeconds", 16, "version", previous.path("version").asText()), 200);
            REMOTE.put(flow, List.of(json.createObjectNode().put("danh", number).put("shenqrq", "2026-12-01")
                    .put("renwumc", "工作任务").put("ruanjssnr", "安装").put("kehxqms", "现场维护")));
            for (String counter : List.of("createdCount", "unchangedCount")) {
                var started = write("POST", SALES_SYNC + "/runs" + query, admin, Map.of("mode", "DEFAULT"), 202);
                String path = SALES_SYNC + "/runs/" + started.path("runId").asText();
                write("GET", path, admin, null, 404);
                JsonNode result = null;
                for (int attempt = 0; attempt < 120; attempt++) {
                    result = write("GET", path + query, admin, null, 200);
                    if ("DONE".equals(result.path("stage").asText())) break;
                    Thread.sleep(100);
                }
                assertThat(LAST_REQUEST.get(flow).path("date").asText()).isEqualTo("2026-11-27");
                assertThat(result.path("workflowType").asText()).isEqualTo(flow);
                assertThat(result.path(counter).asInt()).as("%s %s", flow, result).isOne();
            }
            String id = value("SELECT id FROM t_presales_support WHERE support_no=? AND workflow_type=?", number, flow);
            var support = write("GET", SUPPORT + "/" + id + query, admin, null, 200);
            assertThat(support.path("proposerName").asText()).isEqualTo("来源未提供");
            write("GET", SUPPORT + "/" + id + "/oa-source", admin, null, 404);
            write("GET", SUPPORT + "/" + id + "/oa-source" + query, admin, null, 200);
            if ("COM04".equals(flow)) {
                String path = SUPPORT + "/" + id + query;
                write("POST", path, admin, Map.of("version", support.path("version").asText(),
                        "proposedBy", readerId, "title", "人工修订"), 409);
                assertThat(write("GET", path, admin, null, 200)).isEqualTo(support);
                jdbc.sql("UPDATE t_presales_support SET title='人工修订',proposed_by=?,proposer_missing=FALSE WHERE id=?")
                        .params(readerId,id).update();
                REMOTE.put(flow, List.of(json.createObjectNode().put("DANH", number).put("SHENQRQ", "2026-12-01")
                        .put("RENWUMC", "来源已变更").put("JIHUAWCRQ", "2026-12-10")));
                var incremental = runSupported(query, Map.of("mode", "INCREMENTAL", "startDate", "2026-12-02"));
                assertThat(incremental.path("updatedCount").asInt()).isOne();
                assertThat(LAST_REQUEST.get(flow).path("date").asText()).isEqualTo("2026-12-02");
                var after = write("GET", path, admin, null, 200);
                assertThat(after.path("proposedBy").asText()).isEqualTo(readerId);
                assertThat(after.path("title").asText()).isEqualTo("人工修订");
                assertThat(after.path("expectedCompletionDate").asText()).isEqualTo("2026-12-10");
                assertThat(write("GET", SUPPORT + "/" + id + "/oa-source" + query, admin, null, 200)
                        .path("pendingReasons").toString()).contains("CONFLICT");
                assertThat(runSupported(query, Map.of("mode", "FULL")).path("unchangedCount").asInt()).isOne();
                assertThat(LAST_REQUEST.get(flow).has("date")).isFalse();
                write("POST", SALES_SYNC + "/runs" + query, admin,
                        Map.of("mode", "FULL", "startDate", "2026-11-27"), 422);
                write("POST", SALES_SYNC + "/runs" + query, admin, Map.of("mode", "INCREMENTAL"), 422);
            }
        }
        assertThat(value("SELECT COUNT(*) FROM t_presales_support WHERE support_no=?", number)).isEqualTo("3");
        String task = "?workflowType=COM04";
        String build = "?workflowType=BSAL05";
        gate = new CyclicBarrier(2);
        try {
            var first = write("POST", SALES_SYNC + "/runs" + task, admin, null, 202);
            var repeated = write("POST", SALES_SYNC + "/runs" + task, admin, null, 202);
            assertThat(repeated.path("reused").asBoolean()).isTrue();
            assertThat(repeated.path("runId")).isEqualTo(first.path("runId"));
            String cancel = SALES_SYNC + "/runs/" + first.path("runId").asText() + "/cancel";
            write("POST", cancel + build, admin, null, 404);
            assertThat(runSupported(build, Map.of("mode", "DEFAULT")).path("unchangedCount").asInt()).isOne();
        } finally {
            gate = null;
        }
    }

    @Test
    void fourWorkflowBatchesPreserveOriginalRowsAndRequestDates() throws Exception {
        Path samples = Path.of("specs/009-audit-oa-fields/e2e/fields-009.json");
        if (!Files.isRegularFile(samples)) samples = Path.of("..").resolve(samples);
        JsonNode expected = json.readTree(Files.readAllBytes(samples));
        String number = "FIELDS-" + tag;
        String previousRun = null;
        for (String flow : List.of("COM04", "BSAL05", "SER01", "SER02")) {
            String query = "?workflowType=" + flow;
            String settings = SALES_SYNC + "/settings" + query;
            var stored = write("GET", settings, admin, null, 200);
            write("POST", settings, admin, Map.of("enabled", true, "endpointUrl", endpoint(),
                    "startDate", "2026-11-27", "timeoutSeconds", 16, "version", stored.path("version").asText()), 200);
            var fields = expected.required(flow);
            var row = json.createObjectNode();
            fields.forEach(field -> row.set(field.required("key").asText(), field.required("value")));
            row.put("danh", number);
            REMOTE.put(flow, List.of(row, row.deepCopy()));
            var input = switch (flow) {
                case "SER01" -> Map.of("mode", "DEFAULT");
                case "BSAL05" -> Map.of("mode", "INCREMENTAL", "startDate", "2026-12-02");
                default -> Map.of("mode", "FULL");
            };
            var result = runSupported(query, input);
            String run = result.required("runId").asText();
            assertThat(result.required("rawRowCount").asInt()).isEqualTo(2);
            assertThat(result.required("processedCount").asInt()).isOne();
            String id = value("SELECT support_id FROM t_presales_oa_source WHERE workflow_type=? AND danh=?", flow, number);
            String batches = SUPPORT + "/" + id + "/oa-source/batches";
            var list = write("GET", batches + query, reader, null, 200);
            assertThat(list.required("total").asInt()).isOne();
            var summary = list.required("items").required(0);
            assertThat(summary.required("workflowType").asText()).isEqualTo(flow);
            assertThat(summary.required("runId").textValue()).isEqualTo(run);
            assertThat(summary.required("origin").asText()).isEqualTo("MANUAL");
            assertThat(summary.required("rowCount").asInt()).isEqualTo(2);
            var request = LAST_REQUEST.get(flow);
            boolean dated = !"FULL".equals(input.get("mode"));
            assertThat(request.has("date")).isEqualTo(dated);
            assertThat(summary.required("dateProvided").asBoolean()).isEqualTo(dated);
            if (dated) {
                assertThat(summary.required("requestDate").textValue()).isEqualTo(input.getOrDefault("startDate", "2026-11-27"));
                assertThat(summary.get("requestDate")).isEqualTo(request.get("date"));
            } else assertThat(summary.required("requestDate").isNull()).isTrue();
            String detail = batches + "/" + run + "/rows";
            var page = write("GET", detail + query, reader, null, 200);
            assertThat(page.required("total").asInt()).isEqualTo(2);
            assertThat(page.required("nodeCheck").isNull()).isTrue();
            for (int i = 0; i < 2; i++) {
                var line = page.required("items").required(i);
                assertThat(line.required("sourceLine").asInt()).isEqualTo(i + 1);
                assertThat(line.required("detailNo").asInt()).isEqualTo(i + 1);
                var values = line.required("fields");
                assertThat(values.size()).isEqualTo(fields.size());
                for (int col = 0; col < fields.size(); col++) {
                    String key = fields.get(col).required("key").asText();
                    var field = values.required(col);
                    assertThat(field.required("key").asText()).isEqualTo(key);
                    assertThat(field.required("kind").asText()).isEqualTo("STRING");
                    assertThat(field.required("value")).as("%s %s", flow, key).isEqualTo(row.get(key));
                }
            }
            write("GET", detail + "?workflowType=" + ("COM04".equals(flow) ? "SER01" : "COM04"), reader, null, 404);
            if (previousRun != null) write("GET", batches + "/" + previousRun + "/rows" + query, reader, null, 404);
            previousRun = run;
        }
        assertThat(value("SELECT COUNT(*) FROM t_presales_oa_source WHERE danh=?", number)).isEqualTo("4");
    }

    private static final String INITIAL = ISSUE_SYNC + "/field-initialization";
    private static final List<String> COMPARISON_FLOWS = List.of("COM04", "SER01", "BSAL05", "BSCM04", "SER02");

    @Test
    void numericSourceKeysDoNotMergeAndConflictEvidenceSurvivesMysql() throws Exception {
        configureFlow(SALES_SYNC, "SER01");
        String prefix = "12345678901234567890" + Integer.toUnsignedString(tag.hashCode());
        String a = prefix + ".01", b = prefix + ".02";
        var first = new java.math.BigDecimal(a);
        var second = new java.math.BigDecimal(b);
        assertThat(first.doubleValue()).isEqualTo(second.doubleValue());
        var base = comparisonRow("SER01","DEC",false);
        var conflict = base.deepCopy().put("DANH", "ERR-" + tag).put("KEHMC",first).put("kehmc",second);
        REMOTE.put("SER01", List.of(base.deepCopy().put("DANH",first).put("NODENAME",first).put("nodename",second),
                base.deepCopy().put("DANH",second), conflict));
        var batch = done(SALES_SYNC, start(SALES_SYNC), "PARTIAL_FAILED");
        String run = batch.get("runId").asText();
        assertThat(batch.required("createdCount").asInt()).isEqualTo(2);
        assertThat(batch.required("failedCount").asInt()).isOne();
        assertThat(jdbc.sql("""
                SELECT danh FROM t_oa_field_ser01 WHERE run_id=? AND danh=danh_key AND danh_kind='NUMBER'
                ORDER BY source_line
                """).param(run).query(String.class).list()).containsExactly(a,b);
        assertThat(value("""
                SELECT f.quality FROM t_review_observation o JOIN t_review_oa_fact f ON f.id=o.fact_id
                WHERE o.workflow_type='SER01' AND o.run_id=? AND o.danh=? AND f.node_name IS NULL
                """,run,a)).isEqualTo("CONFLICT");
        assertThat(jdbc.sql("""
                SELECT value_text FROM t_oa_field_variant WHERE workflow_type='SER01' AND run_id=?
                AND field_key='nodename' AND value_kind='NUMBER' ORDER BY occurrence_no
                """).param(run).query(String.class).list()).containsExactly(a,b);
        JsonNode raw = json.readTree(value("SELECT raw_rows FROM t_presales_oa_sync_failure WHERE run_id=?",run)).get(0);
        assertThat(raw.path("KEHMC").asText()).isEqualTo(a);
        assertThat(raw.path("kehmc").asText()).isEqualTo(b);
    }

    @Test
    void initialSupportRecoveryCommitsOnceAndDoesNotPublishDates() throws Exception {
        assertThat(value("SELECT DATABASE()")).isEqualTo(SCHEMA);
        for (String flow : List.of("COM04","SER01","BSAL05","SER02")) {
            String path = comparisonSettings(flow);
            var old = write("GET", path, admin, null, 200);
            var before = jdbc.sql("SELECT * FROM t_oa_field_init WHERE workflow_type=?").param(flow).query().singleRow();
            assertThat(before.get("state")).isNotEqualTo("RUNNING");
            try {
                COMPARISON_DATES.put(flow, "2026-11-27");
                write("POST", path, admin, Map.of("enabled",true,"endpointUrl",endpoint(),"startDate","2026-11-27",
                        "timeoutSeconds",16,"version",old.required("version").asText()), 200);
                jdbc.sql("""
                        UPDATE t_oa_field_init SET state='NEW',version=0,last_run_id=NULL,reason_code=NULL
                        WHERE workflow_type=?
                        """).param(flow).update();
                REMOTE.put(flow, List.of(comparisonRow(flow, "RESTART", false)));
                var daily = comparisonManual(flow, "SUCCEEDED");
                String number = "A14-" + tag + flow + "RESTART";
                var original = comparisonSnapshot(flow, daily.required("runId").asText(), "RESTART");
                REMOTE.put(flow, List.of(comparisonRow(flow, "RESTART", true)));
                long run = interruptInitial(flow);
                assertRecovered(flow, run, number);
                if (flow.startsWith("SER")) {
                    assertThat(value("SELECT expected_completion_date FROM t_presales_support WHERE support_no=?", number))
                            .isEqualTo(original.get("expected_completion_date").toString()).isEqualTo("2026-12-09");
                }
                var later = comparisonManual(flow, "SUCCEEDED");
                assertThat(value("SELECT COUNT(*) FROM t_oa_field_document WHERE workflow_type=? AND run_id=? AND danh_key=?",
                        flow,later.required("runId").asLong(),number)).isEqualTo("1");
                assertThat(value("SELECT version FROM t_oa_field_init WHERE workflow_type=?", flow)).isEqualTo("2");
            } finally {
                jdbc.sql("""
                        UPDATE t_oa_field_init SET state=?,version=?,last_run_id=?,updated_by=?,updated_at=?,reason_code=?
                        WHERE workflow_type=?
                        """).params(before.get("state"),before.get("version"),before.get("last_run_id"),before.get("updated_by"),
                        before.get("updated_at"),before.get("reason_code"),flow).update();
                jdbc.sql("""
                        UPDATE t_presales_oa_sync_config SET enabled=?,endpoint_url=?,start_date=?,timeout_seconds=?,version=?
                        WHERE workflow_type=?
                        """).params(old.get("enabled").asBoolean(),old.get("endpointUrl").asText(),old.get("startDate").asText(),
                        old.get("timeoutSeconds").asInt(),old.get("version").asLong(),flow).update();
            }
        }
    }

    private long interruptInitial(String flow) throws Exception {
        var rolledBack = new CountDownLatch(1);
        ReviewCoverageReconciler target = AopTestUtils.getUltimateTargetObject(coverage);
        // Roll back only the terminal transaction. The committed document survives as it would on restart.
        doAnswer(call -> {
            if (Thread.currentThread().getName().startsWith("oa-support-sync-")) {
                rolledBack.countDown();
                throw new DataAccessResourceFailureException("模拟终态提交前进程中断");
            }
            return call.callRealMethod();
        }).when(target).finished(eq(flow), org.mockito.ArgumentMatchers.anyLong());
        try {
            var versions = json.createObjectNode();
            COMPARISON_FLOWS.forEach(type -> versions.put(type, type.equals(flow) ? "0" : "9999999"));
            write("POST", INITIAL, admin, Map.of("versions", versions), 202);
            assertThat(rolledBack.await(12,TimeUnit.SECONDS)).isTrue();
            synchronized (runs) {
                long id = Long.parseLong(value("""
                        SELECT last_run_id FROM t_oa_field_init WHERE workflow_type=? AND state='RUNNING' AND version=1
                        """,flow));
                assertThat(LAST_REQUEST.remove(flow)).isEqualTo(json.createObjectNode().put("wftype",flow));
                org.mockito.Mockito.clearInvocations(target);
                runs.recover();
                runs.recover();
                runs.retryCompletion();
                verify(target).finished(flow,id);
                assertThat(LAST_REQUEST).doesNotContainKey(flow);
                return id;
            }
        } finally {
            reset(target);
        }
    }

    private void assertRecovered(String flow, long run, String number) {
        assertThat(value("""
                SELECT CONCAT(i.state,'/',i.version,'/',i.reason_code,'/',r.status,'/',b.origin)
                FROM t_oa_field_init i JOIN t_oa_field_batch b ON b.workflow_type=i.workflow_type AND b.run_id=i.last_run_id
                JOIN t_presales_oa_sync_run r ON b.support_run_id=r.id WHERE i.workflow_type=? AND i.last_run_id=?
                """, flow,run)).isEqualTo("RETRYABLE/2/INTERRUPTED/FAILED/INITIAL");
        assertThat(value("SELECT state FROM t_review_coverage WHERE workflow_type=? AND run_id=?", flow, run))
                .isEqualTo("INCOMPLETE");
        assertThat(value("SELECT COUNT(*) FROM " + com.prdmanage.module.integration.OaFieldCatalog.table(flow)
                + " WHERE run_id=? AND danh_key=? AND source_line=1",run,number)).isEqualTo("1");
        assertThat(value("SELECT COUNT(*) FROM t_operation_log WHERE action='OA_EXPECTED_DATE' AND change_summary->>'$.runId'=?",
                Long.toString(run))).isEqualTo("0");
    }

    @Test
    void initialAndManualBatchesMatchAcrossAllFiveFlows() throws Exception {
        assertThat(value("SELECT DATABASE()")).isEqualTo(SCHEMA);
        var saved = jdbc.sql("SELECT * FROM t_oa_field_init ORDER BY workflow_type").query().listOfRows();
        assertThat(saved).hasSize(5).noneMatch(row -> "RUNNING".equals(row.get("state")));
        var original = new LinkedHashMap<String, JsonNode>();
        var configured = new LinkedHashMap<String, JsonNode>();
        try {
            jdbc.sql("""
                UPDATE t_oa_field_init SET state='NEW',version=0,last_run_id=NULL,updated_by=NULL,
                    updated_at=NULL,reason_code=NULL
                """).update();
            for (String flow : COMPARISON_FLOWS) {
                String path = comparisonSettings(flow);
                var before = write("GET", path, admin, null, 200);
                original.put(flow, before);
                String date = "2026-11-" + (21 + original.size());
                COMPARISON_DATES.put(flow, date);
                var body = json.createObjectNode().put("enabled", true).put("endpointUrl", endpoint())
                        .put("startDate", date).put("timeoutSeconds", 16).put("version", before.required("version").asText());
                if ("BSCM04".equals(flow)) body.set("priorityItemId", before.required("priorityItemId"));
                write("POST", path, admin, body, 200);
                configured.put(flow, write("GET", path, admin, null, 200));
                // Two matched pairs per round. Only the synthetic primary numbers differ.
                var baseline = new ArrayList<JsonNode>();
                for (String pair : List.of("PI", "PM", "SI", "SM")) {
                    baseline.add(comparisonRow(flow, pair + "C", false));
                    baseline.add(comparisonRow(flow, pair + "U", false));
                }
                REMOTE.put(flow, baseline);
                assertThat(comparisonManual(flow, "SUCCEEDED").required("createdCount").asInt()).isEqualTo(8);
            }
            for (boolean partial : List.of(true, false)) {
                String round = partial ? "P" : "S";
                String status = partial ? "PARTIAL_FAILED" : "SUCCEEDED";
                LAST_REQUEST.clear();
                for (String flow : COMPARISON_FLOWS) {
                    REMOTE.put(flow, comparisonResponse(flow, round + "I", partial));
                }
                var progress = launchAndAwaitComparison();
                assertThat(progress.required("complete").asBoolean()).isEqualTo(!partial);
                assertThat(progress.required("items")).hasSize(5);
                for (var item : progress.required("items")) {
                    String flow = item.required("workflowType").asText();
                    assertThat(LAST_REQUEST.get(flow)).isEqualTo(json.createObjectNode().put("wftype", flow));
                    assertThat(item.required("state").asText()).as("%s %s", flow, item)
                            .isEqualTo(partial ? "RETRYABLE" : "SUCCEEDED");
                    assertThat(item.required("runStatus").asText()).isEqualTo(status);
                    assertThat(item.required("capturedRowCount").asInt()).isEqualTo(3);
                    String run = item.required("runId").asText();
                    boolean issue = "BSCM04".equals(flow);
                    var first = write("GET", (issue ? ISSUE_SYNC : SALES_SYNC) + "/runs/" + run
                            + (issue ? "" : "?workflowType=" + flow), admin, null, 200);
                    REMOTE.put(flow, comparisonResponse(flow, round + "M", partial));
                    var daily = comparisonManual(flow, status);
                    assertThat(LAST_REQUEST.get(flow)).isEqualTo(json.createObjectNode().put("wftype", flow)
                            .put("date", COMPARISON_DATES.get(flow)));
                    assertThat(first.required("createdCount").asInt()).isOne();
                    assertThat(first.required("updatedCount").asInt()).isOne();
                    assertThat(first.required("unchangedCount").asInt()).isOne();
                    assertThat(first.required("failedCount").asInt()).isEqualTo(partial ? 1 : 0);
                    for (String key : List.of("status", "rawRowCount", "totalCount", "processedCount", "createdCount",
                            "updatedCount", "unchangedCount", "failedCount", "pendingCount")) {
                        assertThat(daily.required(key)).as("%s %s %s", flow, round, key).isEqualTo(first.required(key));
                    }
                    String manualRun = daily.required("runId").asText();
                    assertThat(value("SELECT origin FROM t_oa_field_batch WHERE workflow_type=? AND run_id=? AND request_date IS NULL",
                            flow, run)).isEqualTo("INITIAL");
                    assertThat(value("SELECT origin FROM t_oa_field_batch WHERE workflow_type=? AND run_id=? AND request_date=?",
                            flow, manualRun, COMPARISON_DATES.get(flow))).isEqualTo("MANUAL");
                    for (String kind : List.of("C", "U", "N")) {
                        var initial = comparisonSnapshot(flow, run, round + "I" + kind);
                        assertThat(comparisonSnapshot(flow, manualRun, round + "M" + kind))
                                .as("%s %s %s", flow, round, kind).isEqualTo(initial);
                    }
                    assertThat(write("GET", comparisonSettings(flow), admin, null, 200)).isEqualTo(configured.get(flow));
                }
            }
        } finally {
            COMPARISON_DATES.clear();
            // Restore the isolated fixture exactly, including disabled settings whose old URL is not on this allowlist.
            for (var entry : original.entrySet()) {
                var old = entry.getValue();
                String flow = entry.getKey();
                String target = "BSCM04".equals(flow) ? "t_oa_sync_config" : "t_presales_oa_sync_config";
                String where = "BSCM04".equals(flow) ? "id=1" : "workflow_type=?";
                var restore = jdbc.sql("UPDATE " + target
                        + " SET enabled=?,endpoint_url=?,start_date=?,timeout_seconds=?,version=? WHERE " + where)
                        .params(old.required("enabled").asBoolean(), old.required("endpointUrl").asText(),
                                old.required("startDate").asText(), old.required("timeoutSeconds").asInt(),
                                old.required("version").asLong());
                if (!"BSCM04".equals(flow)) restore.param(flow);
                restore.update();
            }
            for (var row : saved) {
                jdbc.sql("""
                    UPDATE t_oa_field_init SET state=?,version=?,last_run_id=?,updated_by=?,updated_at=?,reason_code=?
                    WHERE workflow_type=?
                    """).params(row.get("state"), row.get("version"), row.get("last_run_id"), row.get("updated_by"),
                        row.get("updated_at"), row.get("reason_code"), row.get("workflow_type")).update();
            }
        }
    }

    private String comparisonSettings(String flow) {
        return "BSCM04".equals(flow) ? ISSUE_SYNC + "/settings" : SALES_SYNC + "/settings?workflowType=" + flow;
    }

    private JsonNode comparisonManual(String flow, String status) throws Exception {
        return "BSCM04".equals(flow) ? done(ISSUE_SYNC, start(ISSUE_SYNC), status)
                : runSupported("?workflowType=" + flow, Map.of("mode", "DEFAULT"), status);
    }

    private JsonNode launchAndAwaitComparison() throws Exception {
        var request = json.createObjectNode();
        var versions = request.putObject("versions");
        for (var item : write("GET", INITIAL, admin, null, 200).required("items")) {
            versions.put(item.required("workflowType").asText(), item.required("version").asText());
        }
        write("POST", INITIAL, admin, request, 202);
        for (int i = 0; i < 300; i++) {
            var result = write("GET", INITIAL, admin, null, 200);
            boolean running = false;
            for (var item : result.required("items")) running |= "RUNNING".equals(item.required("state").asText());
            if (!running) return result;
            Thread.sleep(100);
        }
        throw new AssertionError("首次全量对照未按时结束");
    }

    private List<JsonNode> comparisonResponse(String flow, String pair, boolean partial) {
        var response = new ArrayList<JsonNode>();
        response.add(comparisonRow(flow, pair + "C", true));
        response.add(comparisonRow(flow, pair + "U", false));
        response.add(comparisonRow(flow, pair + "N", false));
        if (partial) response.add(comparisonRow(flow, pair + "F", false).put("DANH", ""));
        return response;
    }

    private ObjectNode comparisonRow(String flow, String key, boolean changed) {
        String owner = "ps-admin-" + tag;
        String customer = "对照馆" + flow + tag;
        String title = changed ? "变更后的任务" : "原始任务";
        var row = json.createObjectNode().put("DANH", "A14-" + tag + flow + key).put("SHENQRQ", "2026-12-01")
                .put("SHENQR", owner).put("LIUCZT", "未归档");
        String planned = changed ? "2026-12-10" : "2026-12-09";
        return switch (flow) {
            case "COM04" -> row.put("NODENAME", "02任务确认与处理").put("ZERENREN", owner)
                    .put("RENWUMC", title).put("RENWUMS", title).put("JIHUAWCRQ", planned);
            case "BSAL05" -> row.put("NODENAME", "06软件处理").put("RUANJFZR", owner)
                    .put("KEHUMC", customer).put("RUANJSSNR", title).put("JIHRJDZRQ", planned);
            case "SER01" -> row.put("NODENAME", "05D工程师处理（图书）").put("RENWCLR", owner)
                    .put("KEHMC", customer).put("KEFXQMS", title).put("YUJWCRQ", planned);
            case "SER02" -> row.put("NODENAME", "05工程师现场处理").put("FUWRY", owner)
                    .put("YONGHMC", customer).put("KEHXQMS", title).put("YUJWCRQ", planned);
            case "BSCM04" -> row.put("NODENAME", "04问题处理").put("WENTCLGCS", owner).put("RENWULX", "问题")
                    .put("KEHMC", customer).put("XIANGXMS", title).put("YUJWCRQ", planned);
            default -> throw new AssertionError(flow);
        };
    }

    private Map<String, Object> comparisonSnapshot(String flow, String run, String key) {
        boolean issue = "BSCM04".equals(flow);
        String number = "A14-" + tag + flow + key;
        var row = jdbc.sql("""
            SELECT s.title,s.status,s.version,s.proposed_by,s.proposed_on,s.customer_id,
                   s.expected_completion_date,s.actual_completion_date,s.%s AS content,s.solution_html,
                   f.node_name,f.applied_on,f.plan_on,f.completed_at,f.completion_field,f.quality,
                   f.expected_state,CAST(f.owner_ids AS CHAR) AS owners,f.source_title
            FROM t_review_observation o JOIN t_review_oa_fact f ON f.id=o.fact_id
            JOIN %s s ON s.id=f.source_id AND s.%s=o.danh
            WHERE o.workflow_type=? AND o.run_id=? AND o.danh=?
            """.formatted(issue ? "problem_html" : "requirement_html", issue ? "t_issue" : "t_presales_support",
                        issue ? "issue_no" : "support_no")).params(flow, run, number).query().singleRow();
        var result = new LinkedHashMap<>(row);
        result.replaceAll((column, value) -> value instanceof String text ? text.replace(number, "A14") : value);
        return result;
    }

    @Test
    void historicalSubmissionOnlyPreservesObservationAndRejectsLateWrites() throws Exception {
        configureFlow(SALES_SYNC, "SER01");
        String number = "HISTORY-009-" + tag;
        var row = sales(number, "历史日期" + tag, "验收员" + tag).put("NODENAME", "06任务关闭")
                .put("YUJWCRQ", "2026-12-15").put("TJRQ05D", "2026-12-17 10:00:00")
                .put("TJRQ05", "2026-12-16 08:00:00");
        REMOTE.put("SER01", List.of(row));
        long first = runSales().required("runId").asLong();
        String id = byNumber(number).required("id").asText();
        var newer = row.deepCopy().put("TJRQ05", "2026-12-16 09:00:00");
        REMOTE.put("SER01", List.of(newer));
        var result = runSales();
        long second = result.required("runId").asLong();
        assertThat(result.required("unchangedCount").asInt()).isOne();
        var old = OaFieldDecoder.decode(json, "SER01", json.writeValueAsBytes(Map.of("code", "0", "data", List.of(row))));
        var lines = OaFieldRow.forDocument(old.rows(), List.of(1));
        assertThat(capture.already("SER01", first, number, lines, false)).isTrue();
        assertThatThrownBy(() -> capture.already("SER01", first, number, lines, true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("批次已失效");
        REMOTE.put("SER01", List.of());
        var empty = runSales();
        assertThat(empty.required("rawRowCount").asInt()).isZero();
        assertThat(value("SELECT COUNT(*) FROM t_oa_field_batch WHERE workflow_type='SER01' AND run_id=? "
                + "AND received_at IS NOT NULL", empty.required("runId").asLong())).isEqualTo("1");
        assertThat(value("SELECT COUNT(*) FROM t_oa_field_ser01 WHERE run_id=?", empty.required("runId").asLong()))
                .isEqualTo("0");
        assertThat(value("SELECT tjrq05 FROM t_oa_field_ser01 WHERE run_id=?", first)).isEqualTo(row.get("TJRQ05").asText());
        assertThat(value("SELECT tjrq05 FROM t_oa_field_ser01 WHERE run_id=?", second)).isEqualTo(newer.get("TJRQ05").asText());
        assertThat(value("SELECT CONCAT(COUNT(*), '/', COUNT(DISTINCT fact_id)) FROM t_review_observation "
                + "WHERE workflow_type='SER01' AND danh=?", number)).isEqualTo("2/1");
        assertThat(source(id).required("expectedDate").asText()).isEqualTo("2026-12-15");
    }

    @Test
    void partialBatchCountsOnlyCommittedSourceLines() throws Exception {
        configureFlow(SALES_SYNC, "SER01");
        String number = "PARTIAL-009-" + tag;
        var valid = sales(number, "隔离样本" + tag, "验收员" + tag);
        valid.remove("YUJWCRQ");
        REMOTE.put("SER01", List.of(valid, valid.deepCopy().put("DANH", ""), valid.deepCopy()));
        var result = done(SALES_SYNC, start(SALES_SYNC), "PARTIAL_FAILED");
        String run = result.required("runId").asText();
        assertThat(result.required("rawRowCount").asInt()).isEqualTo(3);
        assertThat(result.required("processedCount").asInt()).isEqualTo(2);
        assertThat(result.required("failedCount").asInt()).isOne();
        runs.retryCompletion();
        verify(AopTestUtils.<ReviewCoverageReconciler>getUltimateTargetObject(coverage))
                .finished("SER01", Long.parseLong(run));
        assertThat(value("SELECT state FROM t_review_coverage WHERE workflow_type='SER01' AND run_id=?", run))
                .isEqualTo("INCOMPLETE");
        String batches = SUPPORT + "/" + byNumber(number).required("id").asText() + "/oa-source/batches";
        var summary = write("GET", batches + "?workflowType=SER01", reader, null, 200).required("items").required(0);
        assertThat(summary.required("status").asText()).isEqualTo("PARTIAL_FAILED");
        assertThat(summary.required("rowCount").asInt()).isEqualTo(2);
        var page = write("GET", batches + "/" + run + "/rows?workflowType=SER01", reader, null, 200);
        assertThat(page.required("total").asInt()).isEqualTo(2);
        for (int i = 0; i < 2; i++) {
            var line = page.required("items").required(i);
            assertThat(line.required("sourceLine").asInt()).isEqualTo(1 + 2 * i);
            assertThat(line.required("detailNo").asInt()).isEqualTo(i + 1);
            var missing = line.required("fields").required(14);
            assertThat(missing.required("key").asText()).isEqualTo("yujwcrq");
            assertThat(missing.required("kind").asText()).isEqualTo("MISSING");
            assertThat(missing.required("value").isNull()).isTrue();
        }
        assertThat(value("SELECT COUNT(*) FROM t_oa_field_ser01 WHERE run_id=? AND yujwcrq_kind='MISSING'", run))
                .isEqualTo("2");
    }

    @Test
    void legacySourcesHaveNoInventedFieldHistory() throws Exception {
        String number = "OLD-009-" + tag;
        jdbc.sql("""
                INSERT INTO t_presales_support(workflow_type,support_no,title,status,proposed_by,proposed_on,
                    requirement_html,create_time,update_time)
                VALUES ('SER01',?,?,'UNASSIGNED',?,?,'<p>旧资料</p>',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                """).params(number, number, readerId, clock.businessDate()).update();
        String id = value("SELECT id FROM t_presales_support WHERE support_no=?", number);
        jdbc.sql("""
                INSERT INTO t_presales_oa_source(support_id,danh,raw_rows,synced_at,content_hash,applied_values)
                VALUES (?,?,JSON_ARRAY(JSON_OBJECT('DANH',?)),UTC_TIMESTAMP(3),REPEAT('0',64),JSON_OBJECT())
                """).params(id, number, number).update();
        String batches = SUPPORT + "/" + id + "/oa-source/batches";
        var page = write("GET", batches + "?workflowType=SER01", reader, null, 200);
        assertThat(page.required("total").asInt()).isZero();
        assertThat(page.required("items").size()).isZero();
        write("GET", batches + "/1/rows?workflowType=SER01", reader, null, 404);
    }

    @Test
    void separatesServiceRawValuesFromAppliedDatesAndMergedText() throws Exception {
        String number = "SERVICE-009-" + tag;
        String owner = "未匹配处理人" + tag;
        assertThat(value("SELECT COUNT(*) FROM t_user WHERE display_name=?", owner)).isEqualTo("0");
        for (String flow : List.of("SER01", "SER02")) {
            boolean beforeSale = "SER01".equals(flow);
            String query = "?workflowType=" + flow;
            String settings = SALES_SYNC + "/settings" + query;
            var stored = write("GET", settings, admin, null, 200);
            write("POST", settings, admin, Map.of("enabled", true, "endpointUrl", endpoint(),
                    "startDate", "2026-11-27", "timeoutSeconds", 16, "version", stored.path("version").asText()), 200);
            var raw = json.createObjectNode().put("DANH", number).put("SHENQRQ", "2026-12-01")
                    .put("QICR", "起草甲").put("SHENQR", "申请乙（来源备注）")
                    .put(beforeSale ? "RENWCLR" : "FUWRY", owner)
                    .put(beforeSale ? "KEHMC" : "YONGHMC", "隔离馆" + tag)
                    .put(beforeSale ? "KEFXQMS" : "KEHXQMS", "区分原文与核算依据")
                    .put("NODENAME", beforeSale ? "06任务关闭" : "08任务关闭审批")
                    .put("LIUCZT", "已归档").put("GUIDRQ", "2026-12-20").put("TJRQ05", "2026-12-17 12:34:56.123");
            if (beforeSale) raw.put("TJRQ05D", "2026-12-18 14:15:16.456").put("BAOGAO1", "  售前报告原文  ");
            else raw.put("GONGCSCL", "  工程师处理\n记录  ").put("YJ", "  意见原文  ").put("WEIHZJ1", "  售后报告  ");

            for (String state : List.of("VALUE", "CARRIED", "INVALID", "PARTIAL", "CLEARED")) {
                var row = raw.deepCopy();
                switch (state) {
                    case "VALUE" -> row.put("YUJWCRQ", "2026-12-12");
                    case "INVALID" -> row.put("YUJWCRQ", "2026-02-30");
                    case "PARTIAL" -> row.put("YUJWCRQ", "2026-12-14");
                    case "CLEARED" -> row.putNull("YUJWCRQ");
                }
                boolean partial = "PARTIAL".equals(state);
                REMOTE.put(flow, partial ? List.of(row, row.deepCopy().put("DANH", "")) : List.of(row));
                var result = runSupported(query, Map.of("mode", "DEFAULT"), partial ? "PARTIAL_FAILED" : "SUCCEEDED");
                String id = value("SELECT support_id FROM t_presales_oa_source WHERE workflow_type=? AND danh=?", flow, number);
                String base = SUPPORT + "/" + id;
                var detail = write("GET", base + query, admin, null, 200);
                String applied = "CLEARED".equals(state) ? null : "2026-12-12";
                assertThat(detail.required("expectedCompletionDate").asText(null)).as("%s %s", flow, state).isEqualTo(applied);
                var current = write("GET", base + "/oa-source" + query, admin, null, 200);
                assertThat(current.required("expectedState").asText()).isEqualTo(partial ? "INVALID" : state);
                assertThat(current.required("expectedDate").asText(null)).isEqualTo(applied);
                if (!beforeSale) {
                    assertThat(detail.required("solutionHtml").asText()).contains("工程师处理", "意见原文");
                    assertThat(detail.required("reportHtml").asText()).contains("售后报告");
                }
                var page = write("GET", base + "/oa-source/batches/" + result.required("runId").asText()
                        + "/rows" + query, reader, null, 200);
                var fields = page.required("items").required(0).required("fields");
                assertThat(fields.size()).isEqualTo(15);
                for (var field : fields) {
                    String key = field.required("key").asText();
                    var original = row.get(key.toUpperCase(java.util.Locale.ROOT));
                    String kind = original == null ? "MISSING" : original.isNull() ? "NULL" : "STRING";
                    assertThat(field.required("kind").asText()).as("%s %s %s", flow, state, key).isEqualTo(kind);
                    assertThat(field.required("value")).as("%s %s %s", flow, state, key)
                            .isEqualTo(original == null ? json.getNodeFactory().nullNode() : original);
                }
            }
        }
    }

    private JsonNode runSupported(String query, Map<String, String> input) throws Exception {
        return runSupported(query, input, "SUCCEEDED");
    }

    private JsonNode runSupported(String query, Map<String, String> input, String expectedStatus) throws Exception {
        var started = write("POST", SALES_SYNC + "/runs" + query, admin, input, 202);
        String path = SALES_SYNC + "/runs/" + started.path("runId").asText() + query;
        for (int attempt = 0; attempt < 120; attempt++) {
            var result = write("GET", path, admin, null, 200);
            if ("DONE".equals(result.path("stage").asText())) {
                assertThat(result.path("status").asText()).as("%s", result).isEqualTo(expectedStatus);
                assertThat(result.path("mode").asText()).isEqualTo(input.get("mode"));
                return result;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("同步未按时结束");
    }

    private void configureFlow(String base, String flow) throws Exception {
        var stored = write("GET", base + "/settings", admin, null, 200);
        assertThat(stored.path("workflowType").asText()).isEqualTo(flow);
        assertThat(stored.path("version").isTextual()).isTrue();
        var data = json.createObjectNode().put("enabled", true).put("endpointUrl", endpoint())
                .put("startDate", "2026-11-27").put("timeoutSeconds", 16).put("version", stored.path("version").asText());
        if ("BSCM04".equals(flow)) data.set("priorityItemId", stored.path("priorityItemId"));
        write("POST", base + "/settings", admin, data, 200);
    }

    private JsonNode runSales() throws Exception {
        return done(SALES_SYNC, start(SALES_SYNC));
    }

    private String start(String base) throws Exception {
        return write("POST", base + "/runs", admin, null, 202).path("runId").asText();
    }

    private JsonNode done(String base, String id) throws Exception {
        return done(base, id, "SUCCEEDED");
    }

    private JsonNode done(String base, String id, String expected) throws Exception {
        for (int attempt = 0; attempt < 120; attempt++) {
            var result = write("GET", base + "/runs/" + id, admin, null, 200);
            if ("DONE".equals(result.path("stage").asText())) {
                assertThat(result.path("status").asText()).as("批次结束状态 %s", result).isEqualTo(expected);
                return result;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("同步未按时结束");
    }

    private JsonNode byNumber(String number) throws Exception {
        String id = value("SELECT id FROM t_presales_support WHERE support_no=?", number);
        return support(id);
    }

    private JsonNode support(String id) throws Exception {
        return write("GET", SUPPORT + "/" + id, reader, null, 200);
    }

    private JsonNode source(String id) throws Exception {
        return write("GET", SUPPORT + "/" + id + "/oa-source", reader, null, 200);
    }

    private JsonNode transition(JsonNode support, String action, Map<String, ?> fields, int status) throws Exception {
        ObjectNode body = json.valueToTree(fields);
        body.put("action", action).put("version", support.path("version").asText());
        return write("POST", SUPPORT + "/" + support.path("id").asText() + "/transitions", reader, body, status);
    }

    private JsonNode batch(String status, String mode, String date, int code, JsonNode... supports) throws Exception {
        var body = json.createObjectNode().put("targetStatus", status).put("completionDateMode", mode);
        if (date != null) body.put("actualCompletionDate", date);
        var items = body.putArray("items");
        for (var support : supports) items.addObject().setAll(Map.of("id", support.path("id"), "version", support.path("version")));
        return write("POST", SUPPORT + "/batch-status", reader, body, code);
    }

    private void assertDependency(String base, JsonNode project) throws Exception {
        assertThat(project.path("status").asText()).isEqualTo("NOT_STARTED");
        var error = write("DELETE", base + "/" + project.path("id").asText() + "?version=" + project.path("version").asText(),
                reader, null, 409);
        assertThat(error.path("errorCode").asText()).isEqualTo("DEPENDENCY_EXISTS");
    }

    private void assertExport(JsonNode support, String format) throws Exception {
        var response = binary(SUPPORT + "/exports", reader, Map.of("filters", Map.of("q", support.path("title").asText()),
                "scope", "FILTERED_ALL", "format", format), "POST");
        assertThat(response.statusCode()).isEqualTo(200);
        if ("CSV".equals(format)) {
            assertThat(new String(response.body(), StandardCharsets.UTF_8))
                    .contains(support.path("supportNo").asText(), "预计完成日期");
        } else {
            assertThat(response.body()).startsWith((byte) 'P', (byte) 'K');
        }
    }

    private String upload(String purpose, boolean image) throws Exception {
        String boundary = "prdmanage-presales-it";
        String filename = image ? "proof.png" : "proof.txt";
        String preamble = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"uploadPurpose\"\r\n\r\n"
                + purpose + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                + filename + "\"\r\nContent-Type: application/octet-stream\r\n\r\n";
        var body = HttpRequest.BodyPublishers.concat(HttpRequest.BodyPublishers.ofString(preamble),
                HttpRequest.BodyPublishers.ofByteArray(image ? png() : "隔离验收附件".getBytes(StandardCharsets.UTF_8)),
                HttpRequest.BodyPublishers.ofString("\r\n--" + boundary + "--\r\n"));
        var response = http.send(request("/files/uploads", reader).header("Content-Type",
                "multipart/form-data; boundary=" + boundary).POST(body).build(), HttpResponse.BodyHandlers.ofByteArray());
        return data(response, 200).path("fileId").asText();
    }

    private static byte[] png() throws IOException {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", output);
        return output.toByteArray();
    }

    private static String rich(String fileId) {
        return "<p>独立图片</p><img src=\"/api/files/" + fileId + "/preview\">";
    }

    private static List<Map<String, String>> owners(String id) {
        return List.of(Map.of("role", "OWNER", "userId", id));
    }

    private String login(String name) throws Exception {
        return write("POST", "/auth/login", null, Map.of("userNo", name, "password", password), 200)
                .path("accessToken").asText();
    }

    private String user(String name, String hash, boolean admin) {
        jdbc.sql("""
                INSERT INTO t_user (user_no,display_name,department_id,password_hash,status,is_system_admin,create_time,update_time)
                SELECT ?,?,id,?,'ACTIVE',?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3) FROM t_department WHERE dept_no='ROOT'
                """).params(name, name, hash, admin).update();
        return value("SELECT id FROM t_user WHERE user_no=?", name);
    }

    private String value(String sql, Object... parameters) {
        return jdbc.sql(sql).params(parameters).query(String.class).single();
    }

    private JsonNode write(String method, String path, String token, Object body, int status) throws Exception {
        return data(binary(path, token, body, method), status);
    }

    private HttpResponse<byte[]> binary(String path, String token, Object body, String method) throws Exception {
        var builder = request(path, token);
        var publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body));
        if (body != null) builder.header("Content-Type", "application/json");
        return http.send(builder.method(method, publisher).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpRequest.Builder request(String path, String token) {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + path)).timeout(Duration.ofSeconds(10));
        if (token != null) builder.header("Authorization", "Bearer " + token);
        return builder;
    }

    private JsonNode data(HttpResponse<byte[]> response, int status) throws IOException {
        assertThat(response.statusCode()).as("%s %s", response.request().method(), response.uri()).isEqualTo(status);
        return json.readTree(response.body()).path("data");
    }

    private static String url(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
