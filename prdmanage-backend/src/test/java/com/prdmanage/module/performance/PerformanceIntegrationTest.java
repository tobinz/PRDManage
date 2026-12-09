package com.prdmanage.module.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prdmanage.common.BusinessClock;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.module.access.ObjectAccessService;
import com.prdmanage.module.access.ObjectScopePolicy.SqlScope;
import com.prdmanage.module.access.TargetType;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@EnabledIfEnvironmentVariable(named = "PRD_PERFORMANCE_IT", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext
class PerformanceIntegrationTest {

    private static final String SCHEMA = "prdmanage_performance_it";
    private static final String API = "/api/performance";
    private static final long ADMIN = 9_200_101;
    private static final long VIEWER = 9_200_102;
    private static final long ASYMMETRIC_VIEWER = 9_200_104;
    private static final long ENGINEER = 9_007_199_254_741_993L;
    private static final long INHERITED = 9_200_103;
    private static final long DEPT_A = 9_200_111;
    private static final long DEPT_B = 9_200_112;
    private static final long ACL_ROLE = 9_200_121;
    private static final long ASYMMETRIC_ROLE = 9_200_122;
    private static final long CROSS_MONTH = 9_200_131;
    private static final long OA_CLOSURE = 9_200_132;
    private static final long HISTORICAL = 9_200_133;
    private static final long REOPENED = 9_200_134;
    private static final long LEGACY = 9_200_135;
    private static final long FUTURE_ACTUAL = 9_200_136;
    private static final String ADJUSTMENT_NOTE = "绩效验收调整说明";
    private static final List<String> METRIC_FIELDS = List.of("appliedCount", "carriedOverCount", "totalCount",
            "completedCount", "overdueCompletedCount", "incompleteCount", "overdueIncompleteCount");
    private static final List<String> EXPORT_HEADERS = List.of("人员", "登录账号", "所属部门", "当月申请数量",
            "延续数量", "总任务数量", "当月完成数量", "逾期完成数量", "当月未完成数量", "逾期未完成数量",
            "考核得分", "绩效调整", "最终得分");
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 15);

    @Autowired JdbcTemplate jdbc;
    @Autowired JdbcClient sql;
    @Autowired ObjectAccessService access;
    @Autowired ObjectMapper json;
    @LocalServerPort int port;

    private final HttpClient client = HttpClient.newHttpClient();
    private boolean fixtureStarted;
    private String adminToken;
    private String viewerToken;
    private String asymmetricToken;

    @DynamicPropertySource
    static void isolation(DynamicPropertyRegistry properties) {
        assertThat(System.getenv("PRD_DB_NAME")).isEqualTo(SCHEMA);
        int mysql = isolatedPort("PRD_DB_PORT", 3306, 13327);
        int redis = isolatedPort("PRD_REDIS_PORT", 6379, 16327);
        properties.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:" + mysql + "/" + SCHEMA
                + "?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
        properties.add("spring.data.redis.host", () -> "127.0.0.1");
        properties.add("spring.data.redis.port", () -> redis);
        String prefix = "performance-it:" + UUID.randomUUID() + ":";
        properties.add("prdmanage.redis-prefix", () -> prefix);
        String filesRoot = System.getenv("PRD_FILES_ROOT");
        assertThat(filesRoot).as("验收专用私有文件目录").isNotBlank();
        Path files = Path.of(filesRoot);
        assertThat(files).isAbsolute().isDirectory();
        properties.add("prdmanage.files.root", files::toString);
        properties.add("prdmanage.files.cleanup-interval", () -> "PT24H");
    }

    private static int isolatedPort(String variable, int standardPort, int workspacePort) {
        String value = System.getenv(variable);
        assertThat(value).matches("[1-9][0-9]{0,4}");
        int result = Integer.parseInt(value);
        assertThat(result).isBetween(1024, 65535).isNotIn(standardPort, workspacePort);
        return result;
    }

    @BeforeAll
    void prepare() throws Exception {
        assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(SCHEMA);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM t_issue", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM t_performance_adjustment", Integer.class)).isZero();
        fixtureStarted = true;
        String password = UUID.randomUUID().toString();
        String digest = new BCryptPasswordEncoder().encode(password);
        createPeople(digest);
        createIssues();
        createAdjustments();
        adminToken = login("performance-admin", password);
        viewerToken = login("performance-viewer", password);
        asymmetricToken = login("performance-asymmetric", password);
    }

    @Test
    void reconcilesSevenMetricsUsingActualCompletionAtTheCutoff() throws Exception {
        var october = row("2026-10", adminToken);
        assertCounts(october, 3, 1, 4, 1, 0, 3, 2);
        assertMetrics("2026-10", october, adminToken);
        var overdue = issues("2026-10", "OVERDUE_INCOMPLETE", adminToken).path("items");
        assertThat(issueIds("2026-10", "OVERDUE_INCOMPLETE", adminToken))
                .containsExactlyInAnyOrder(CROSS_MONTH, REOPENED);
        assertThat(dateOf(overdue, CROSS_MONTH)).isEqualTo("2026-11-03");
        assertThat(byId(overdue, CROSS_MONTH).has("effectiveCloseDate")).isFalse();
        assertThat(byId(overdue, REOPENED).path("actualCompletionDate").isNull()).isTrue();
        assertThat(issueIds("2026-10", "INCOMPLETE", adminToken)).contains(LEGACY);
        var november = row("2026-11", adminToken);
        assertCounts(november, 1, 3, 4, 1, 1, 3, 1);
        assertMetrics("2026-11", november, adminToken);
        assertThat(dateOf(issues("2026-11", "COMPLETED", adminToken).path("items"), CROSS_MONTH))
                .isEqualTo("2026-11-03");
        assertThat(issueIds("2026-11", "INCOMPLETE", adminToken))
                .containsExactlyInAnyOrder(REOPENED, LEGACY, FUTURE_ACTUAL);
        var historical = row("2025-05", adminToken);
        assertCounts(historical, 1, 0, 1, 1, 0, 0, 0);
        assertThat(dateOf(issues("2025-05", "COMPLETED", adminToken).path("items"), HISTORICAL))
                .isEqualTo("2025-05-14");
    }

    @Test
    void scoresFromTheMonthStartOrDueDateThroughTheObservedCompletionOrCutoff() throws Exception {
        var fromDefaultMonth = get(API, adminToken, 200).path("data");
        assertThat(fromDefaultMonth.path("month").textValue()).isEqualTo("2026-11");
        var november = scoreDetail(ENGINEER, "2026-11", adminToken);
        assertThat(november.path("statEndDate").asText()).isEqualTo("2026-11-15");
        assertScore(november, "baseScore", "30.0");
        assertScore(november, "overdueDeduction", "8.0");
        assertScore(november, "noOverdueBonus", "0.0");
        assertScore(november, "applicationBonus", "0.0");
        assertScore(november, "score", "22.0");
        assertThat(november.path("score").decimalValue())
                .isEqualByComparingTo(row("2026-11", adminToken).path("score").decimalValue());
        assertThat(november.path("penalties")).hasSize(2);
        assertPenalty(november, CROSS_MONTH, "1.0", "2026-11-03",
                "实际完成 2026-11-03 − 考核月初 2026-11-01", "2 × 0.5 = 1.0");
        assertPenalty(november, REOPENED, "7.0", null,
                "统计截止 2026-11-15 − 考核月初 2026-11-01", "14 × 0.5 = 7.0");
        var october = scoreDetail(ENGINEER, "2026-10", adminToken);
        assertThat(october.path("statEndDate").asText()).isEqualTo("2026-10-31");
        assertScore(october, "overdueDeduction", "3.0");
        assertPenalty(october, CROSS_MONTH, "0.5", "2026-11-03",
                "考核月末 2026-10-31 − 预计完成 2026-10-30", "1 × 0.5 = 0.5");
        assertPenalty(october, REOPENED, "2.5", null,
                "考核月末 2026-10-31 − 预计完成 2026-10-26", "5 × 0.5 = 2.5");
    }

    @Test
    void doesNotCountFutureCompletionOrTasksInAnUnstartedMonth() throws Exception {
        var incompleteOnly = scoreDetail(INHERITED, "2026-11", adminToken);
        assertThat(incompleteOnly.path("penalties")).isEmpty();
        assertScore(incompleteOnly, "overdueDeduction", "0.0");
        assertScore(incompleteOnly, "noOverdueBonus", "0.0");
        var future = row("2026-12", adminToken);
        assertCounts(future, 0, 0, 0, 0, 0, 0, 0);
        assertMetrics("2026-12", future, adminToken);
        var detail = scoreDetail(ENGINEER, "2026-12", adminToken);
        assertThat(detail.path("statEndDate").asText()).isEqualTo("2026-11-15");
        assertThat(detail.path("penalties")).isEmpty();
        assertScore(detail, "overdueDeduction", "0.0");
        assertScore(detail, "noOverdueBonus", "0.0");
        assertScore(scoreDetail(ENGINEER, "2025-05", adminToken), "noOverdueBonus", "5.0");
    }

    @Test
    void reconcilesAdjustmentTotalsAndBoundsRegardlessOfDetailVisibility() throws Exception {
        var october = scoreDetail(ENGINEER, "2026-10", adminToken);
        assertScore(october, "adjustmentScore", "37.5");
        assertScore(october, "finalScore", "60.0");
        assertScore(october, "maxFinalScore", "60.0");
        assertThat(october.path("adjustmentsVisible").asBoolean()).isTrue();
        assertThat(october.path("adjustmentScopeAllowed").booleanValue()).isTrue();
        assertThat(october.path("adjustmentCount").asInt()).isEqualTo(2);
        assertThat(october.path("adjustments")).hasSize(2);
        var issueAdjustment = byId(october.path("adjustments"), 9_200_141);
        assertThat(issueAdjustment.path("description").asText()).isEqualTo(ADJUSTMENT_NOTE);
        assertThat(issueAdjustment.path("adjustedBy").asText()).isEqualTo(Long.toString(ADMIN));
        assertThat(issueAdjustment.path("businessReadable").asBoolean()).isTrue();
        assertThat(issueAdjustment.path("businessName").asText()).isEqualTo("绩效验收工单");

        var limited = scoreDetail(ENGINEER, "2026-10", asymmetricToken);
        assertScore(limited, "adjustmentScore", "37.5");
        assertScore(limited, "finalScore", "60.0");
        assertThat(limited.path("adjustmentCount").asInt()).isEqualTo(2);
        assertThat(limited.path("adjustmentsVisible").asBoolean()).isFalse();
        assertThat(limited.path("adjustmentScopeAllowed").booleanValue()).isFalse();
        assertThat(limited.path("adjustments")).isEmpty();
        assertThat(limited.toString()).doesNotContain(ADJUSTMENT_NOTE, "adjustedBy");
        assertThat(scoreDetail(ENGINEER, "2026-10", viewerToken).path("adjustmentsVisible").asBoolean()).isFalse();

        assertScore(scoreDetail(ENGINEER, "2026-11", adminToken), "adjustmentScore", "-50.0");
        assertScore(scoreDetail(ENGINEER, "2026-11", adminToken), "finalScore", "0.0");
        assertScore(row("2026-11", adminToken), "finalScore", "0.0");
        assertScore(row("2026-10", asymmetricToken), "finalScore", "60.0");
    }

    @Test
    void exposesTheExactPenaltyAdjustmentIdOnlyWithAdjustmentDetailsAccess() throws Exception {
        var admin = scoreDetail(ENGINEER, "2026-10", adminToken);
        var adjusted = byId(admin.path("penalties"), CROSS_MONTH);
        assertScore(adjusted, "adjustmentScore", "50.0");
        assertThat(adjusted.path("adjustmentId").textValue()).isEqualTo("9200141");
        var untreated = byId(admin.path("penalties"), REOPENED);
        assertThat(untreated.path("adjustmentId").isNull()).isTrue();
        assertThat(untreated.path("adjustmentScore").isNull()).isTrue();

        var limited = scoreDetail(ENGINEER, "2026-10", asymmetricToken);
        var masked = byId(limited.path("penalties"), CROSS_MONTH);
        assertScore(masked, "adjustmentScore", "50.0");
        assertThat(masked.path("adjustmentId").isNull()).isTrue();
    }

    @Test
    void appliesEngineerMembershipAndBothDataScopes() throws Exception {
        var admin = get(API + "?includeInactive=true", adminToken, 200).path("data");
        assertThat(admin.path("total").asInt()).isEqualTo(2);
        assertThat(StreamSupport.stream(admin.path("items").spliterator(), false)
                .map(item -> item.path("userId").textValue())).containsExactlyInAnyOrder("" + ENGINEER, "" + INHERITED);
        var viewer = get(API + "?includeInactive=true", viewerToken, 200).path("data");
        assertThat(viewer.path("total").asInt()).isOne();
        assertCounts(row("2026-10", viewerToken), 1, 0, 1, 0, 0, 1, 1);
        assertThat(issueIds("2026-10", "TOTAL", viewerToken)).containsExactly(REOPENED);
        get(API + "/users/" + INHERITED + "/score-detail", viewerToken, 404);
        get(API + "/users/" + VIEWER + "/issues?metric=TOTAL", adminToken, 404);
        get(API + "?month=2026-13", adminToken, 422);
        get(API + "/users/" + ENGINEER + "/issues?metric=INVALID", adminToken, 422);
    }

    @Test
    void exportsMatchingDataThroughBothAuthorizedEntrypoints() throws Exception {
        var direct = send(API + "/exports", adminToken, exportBody("CSV", false), 200);
        var generic = send("/api/exports", adminToken, exportBody("CSV", true), 200);
        assertThat(direct.body()).isEqualTo(generic.body());
        var listed = row("2026-10", adminToken);
        var expected = List.of(EXPORT_HEADERS, exportValues(listed));
        assertThat(csvRows(direct.body())).isEqualTo(expected);
        var workbookDirect = send(API + "/exports", adminToken, exportBody("XLSX", false), 200);
        var workbookGeneric = send("/api/exports", adminToken, exportBody("XLSX", true), 200);
        assertThat(workbookRows(workbookDirect.body())).isEqualTo(expected);
        assertThat(workbookRows(workbookGeneric.body())).isEqualTo(expected);
        send(API + "/exports", viewerToken, exportBody("CSV", false), 403);
        send("/api/exports", viewerToken, exportBody("XLSX", true), 403);
    }

    @Test
    void explainsActualMonthlyAggregateWithBothDataScopes() {
        var actor = new CurrentUser(VIEWER, "performance-viewer", "绩效验收查看员", false);
        var issueScope = access.scope(actor, TargetType.ISSUE, "i");
        var departmentScope = new SqlScope("u.department_id IN (:performanceDepartmentIds)",
                Map.of("performanceDepartmentIds", List.of(DEPT_A)));
        var filter = new PerformanceMapper.PeopleFilter(null, true, departmentScope, null);
        var period = PerformanceEvaluationRules.AssessmentPeriod.of("2026-11", TODAY);
        var query = PerformanceMapper.totalsQuery(filter, period, issueScope, 0, 10);
        String explain = sql.sql("EXPLAIN ANALYZE " + query.sql()).params(query.parameters()).query(String.class).single();
        assertThat(explain).contains("actual time=").containsPattern("(?i)index lookup on (owner|i|a) using ");
        System.out.println("绩效月度汇总 EXPLAIN ANALYZE\n" + explain);
    }

    private static List<String> exportValues(JsonNode row) {
        return Stream.concat(
                Stream.of("displayName", "userNo", "departmentName"),
                Stream.concat(METRIC_FIELDS.stream(),
                        Stream.of("score", "adjustmentScore", "finalScore")))
                .map(key -> row.path(key).asText()).toList();
    }

    private static List<List<String>> csvRows(byte[] body) {
        return new String(body, StandardCharsets.UTF_8).substring(1).lines()
                .map(line -> List.of(line.substring(1, line.length() - 1).split("\",\""))).toList();
    }

    private Map<String, Object> exportBody(String format, boolean generic) {
        Map<String, Object> request = new LinkedHashMap<>();
        if (generic) request.put("resource", "performance");
        request.put("filters", Map.of("month", "2026-10", "q", "performance-engineer", "includeInactive", false));
        request.put("scope", "FILTERED_ALL");
        request.put("format", format);
        return request;
    }

    private static List<List<String>> workbookRows(byte[] bytes) throws Exception {
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            return StreamSupport.stream(workbook.getSheetAt(0).spliterator(), false)
                    .map(row -> StreamSupport.stream(row.spliterator(), false)
                            .map(cell -> cell.getStringCellValue()).toList()).toList();
        }
    }

    private void assertMetrics(String month, JsonNode row, String token) throws Exception {
        var metrics = PerformanceTypes.Metric.values();
        var counts = counts(row);
        for (int i = 0; i < metrics.length; i++) {
            var result = issues(month, metrics[i].name(), token);
            assertThat(result.path("total").asInt()).as(metrics[i].name()).isEqualTo(counts.get(i));
            assertThat(result.path("items")).hasSize(counts.get(i));
        }
    }

    private static void assertCounts(JsonNode row, Integer... expected) {
        var actual = counts(row);
        assertThat(actual).containsExactly(expected);
        assertThat(actual.get(2)).isEqualTo(actual.get(0) + actual.get(1)).isEqualTo(actual.get(3) + actual.get(5));
    }

    private static List<Integer> counts(JsonNode row) {
        return METRIC_FIELDS.stream().map(field -> row.path(field).asInt(-1)).toList();
    }

    private JsonNode row(String month, String token) throws Exception {
        var data = get(API + "?month=" + month + "&q=performance-engineer", token, 200).path("data");
        assertThat(data.path("total").asInt()).isOne();
        var row = data.path("items").get(0);
        assertThat(row.path("userId").textValue()).isEqualTo("" + ENGINEER);
        return row;
    }

    private JsonNode issues(String month, String metric, String token) throws Exception {
        return get(API + "/users/" + ENGINEER + "/issues?month=" + month + "&metric=" + metric, token, 200).path("data");
    }

    private List<Long> issueIds(String month, String metric, String token) throws Exception {
        var items = issues(month, metric, token).path("items");
        return StreamSupport.stream(items.spliterator(), false).map(issue -> issue.path("id").asLong()).toList();
    }

    private static String dateOf(JsonNode items, long id) {
        return byId(items, id).path("actualCompletionDate").textValue();
    }

    private static JsonNode byId(JsonNode items, long id) {
        return StreamSupport.stream(items.spliterator(), false)
                .filter(item -> item.path("id").asText().equals("" + id)).findFirst().orElseThrow();
    }

    private JsonNode scoreDetail(long person, String month, String token) throws Exception {
        return get(API + "/users/" + person + "/score-detail?month=" + month, token, 200).path("data");
    }

    private static void assertScore(JsonNode data, String field, String score) {
        assertThat(data.path(field).isNumber()).as(field).isTrue();
        assertThat(data.path(field).decimalValue()).as(field).isEqualByComparingTo(new BigDecimal(score));
    }

    private static void assertPenalty(JsonNode data, long issue, String deduction, String completion, String... notes) {
        var penalty = byId(data.path("penalties"), issue);
        assertScore(penalty, "deduction", deduction);
        assertThat(penalty.path("actualCompletionDate").textValue()).isEqualTo(completion);
        assertThat(penalty.path("deductionNote").asText()).contains(notes);
    }

    private JsonNode get(String path, String token, int expected) throws Exception {
        return json.readTree(send(path, token, null, expected).body());
    }

    private String login(String userNo, String password) throws Exception {
        var result = send("/api/auth/login", null, Map.of("userNo", userNo, "password", password), 200);
        return json.readTree(result.body()).path("data").path("accessToken").textValue();
    }

    private HttpResponse<byte[]> send(String path, String token, Map<String, ?> body, int expected) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (body != null) request.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).as(path).isEqualTo(expected);
        return response;
    }

    private void createPeople(String digest) {
        department(DEPT_A, "performance-dept-a");
        department(DEPT_B, "performance-dept-b");
        user(ADMIN, "performance-admin", "绩效验收管理员", DEPT_A, true, "ACTIVE", digest);
        user(VIEWER, "performance-viewer", "绩效验收查看员", DEPT_A, false, "ACTIVE", digest);
        user(ASYMMETRIC_VIEWER, "performance-asymmetric", "绩效验收受限查看员", DEPT_A, false, "ACTIVE", digest);
        user(ENGINEER, "performance-engineer", "绩效验收研发", DEPT_A, false, "ACTIVE", digest);
        user(INHERITED, "performance-inherited", "绩效验收继承角色", DEPT_B, false, "DISABLED", null);
        jdbc.update("""
                INSERT INTO t_user_role(user_id,role_id,create_time)
                SELECT ?,id,UTC_TIMESTAMP(3) FROM t_role WHERE role_code='RD_ENGINEER'
                """, ENGINEER);
        jdbc.update("""
                INSERT INTO t_department_role(department_id,role_id,create_time)
                SELECT ?,id,UTC_TIMESTAMP(3) FROM t_role WHERE role_code='RD_ENGINEER'
                """, DEPT_B);
        viewerRole(ACL_ROLE, VIEWER, "PERFORMANCE_IT_VIEWER");
        grant(ACL_ROLE, "PERFORMANCE", "DEPT_ONLY");
        grant(ACL_ROLE, "ISSUE", "SELF");
        viewerRole(ASYMMETRIC_ROLE, ASYMMETRIC_VIEWER, "PERFORMANCE_IT_ASYMMETRIC");
        grant(ASYMMETRIC_ROLE, "PERFORMANCE", "DEPT_ONLY");
        grant(ASYMMETRIC_ROLE, "ISSUE", "ALL");
        grant(ASYMMETRIC_ROLE, "PERFORMANCE_ADJUSTMENT", "SELF");
    }

    private void viewerRole(long role, long viewer, String code) {
        jdbc.update("""
                INSERT INTO t_role(id,role_code,name,role_source,status,create_time,update_time)
                VALUES (?,?,'绩效范围验收','CUSTOM','ACTIVE',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                """, role, code);
        jdbc.update("INSERT INTO t_user_role(user_id,role_id,create_time) VALUES (?,?,UTC_TIMESTAMP(3))", viewer, role);
    }

    private void grant(long role, String module, String scope) {
        jdbc.update("""
                INSERT INTO t_role_permission(role_id,module_code,permission_kind,permission_code,create_time)
                VALUES (?,?,'ACTION','VIEW',UTC_TIMESTAMP(3))
                """, role, module);
        jdbc.update("""
                INSERT INTO t_role_data_scope(role_id,module_code,scope_code,create_time,update_time)
                VALUES (?,?,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                """, role, module, scope);
    }

    private void createAdjustments() {
        jdbc.update("""
                INSERT INTO t_performance_adjustment(id,user_id,assessment_month,module_type,business_id,adjustment_score,
                    description,adjusted_by,adjusted_on,create_time,update_time)
                VALUES (9200141,?,'202610','ISSUE',?,50.0,?,?,'2026-11-15',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)),
                       (9200142,?,'202610','OTHER',NULL,-12.5,'绩效验收调整二',?,'2026-11-15',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)),
                       (9200143,?,'202611','OTHER',NULL,-50.0,'绩效验收扣分',?,'2026-11-15',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                """, ENGINEER, CROSS_MONTH, ADJUSTMENT_NOTE, ADMIN, ENGINEER, ADMIN, ENGINEER, ADMIN);
    }

    private void department(long id, String code) {
        jdbc.update("""
                INSERT INTO t_department(id,parent_id,dept_no,name,status,create_time,update_time)
                SELECT ?,id,?,?,'ACTIVE',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3) FROM t_department WHERE dept_no='ROOT'
                """, id, code, code);
    }

    private void user(long id, String account, String name, long department, boolean admin, String status, String digest) {
        jdbc.update("""
                INSERT INTO t_user(id,user_no,display_name,department_id,status,is_system_admin,password_hash,create_time,update_time)
                VALUES (?,?,?,?,?,?,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                """, id, account, name, department, status, admin, digest);
    }

    private void createIssues() {
        issue(CROSS_MONTH, "RESOLVED", "2026-10-12", "2026-10-30", "2026-11-03", null, "2026-11-03 01:00:00");
        issue(OA_CLOSURE, "CLOSED", "2026-10-07", "2026-10-10", "2026-10-09", null, "2026-11-01 01:00:00");
        issue(HISTORICAL, "CLOSED", "2025-05-01", "2025-05-20", "2025-05-14", "2026-11-04", "2026-11-04 01:00:00");
        issue(REOPENED, "IN_PROGRESS", "2026-10-05", "2026-10-26", null, null, "2026-11-05 01:00:00");
        issue(LEGACY, "CLOSED", "2026-09-29", null, null, null, "2026-09-30 16:30:00");
        issue(FUTURE_ACTUAL, "CLOSED", "2026-11-05", "2026-11-18", "2026-11-22", "2026-11-22", "2026-11-05 01:00:00");
        participant(FUTURE_ACTUAL, INHERITED);
        participant(REOPENED, VIEWER);
        jdbc.update("""
                INSERT INTO t_issue_oa_source(issue_id,danh,raw_rows,synced_at,content_hash,applied_values)
                VALUES (?,'PERF-IT-OA',JSON_ARRAY(JSON_OBJECT('LIUCZT','已归档')),UTC_TIMESTAMP(3),REPEAT('a',64),JSON_OBJECT())
                """, OA_CLOSURE);
        jdbc.update("""
                INSERT INTO t_operation_log(actor_id,target_type,target_id,action,create_time)
                VALUES (?,'ISSUE',?,'HISTORICAL_STATUS','2026-11-04 01:00:00')
                """, ADMIN, HISTORICAL);
        jdbc.update("""
                INSERT INTO t_issue_transition(issue_id,actor_id,action,from_status,to_status,create_time) VALUES
                (?,?,'CLOSE','RESOLVED','CLOSED','2026-10-28 01:00:00'),
                (?,?,'REOPEN','CLOSED','IN_PROGRESS','2026-11-05 01:00:00')
                """, REOPENED, ADMIN, REOPENED, ADMIN);
    }

    private void issue(long id, String status, String proposed, String due, String actual, String closed, String update) {
        jdbc.update("""
                INSERT INTO t_issue(id,issue_no,title,type,status,proposed_by,proposed_on,expected_completion_date,
                    actual_completion_date,closed_on,problem_html,create_time,update_time)
                VALUES (?,?,'绩效验收工单','REQUIREMENT',?,?,?,?,?,?,'',UTC_TIMESTAMP(3),?)
                """, id, "PERF-IT-" + id, status, ENGINEER, proposed, due, actual, closed, update);
        participant(id, ENGINEER);
    }

    private void participant(long issue, long user) {
        jdbc.update("INSERT INTO t_issue_participant(issue_id,role,user_id,create_time) VALUES (?,'OWNER',?,UTC_TIMESTAMP(3))",
                issue, user);
    }

    @AfterAll
    void clearFixtures() {
        if (!fixtureStarted) return;
        jdbc.update("DELETE FROM t_performance_adjustment WHERE id BETWEEN 9200141 AND 9200143");
        jdbc.update("DELETE FROM t_issue_transition WHERE issue_id BETWEEN ? AND ?", CROSS_MONTH, FUTURE_ACTUAL);
        jdbc.update("DELETE FROM t_operation_log WHERE actor_id IN (?,?,?)", ADMIN, VIEWER, ASYMMETRIC_VIEWER);
        jdbc.update("DELETE FROM t_issue_oa_source WHERE issue_id=?", OA_CLOSURE);
        jdbc.update("DELETE FROM t_issue_participant WHERE issue_id BETWEEN ? AND ?", CROSS_MONTH, FUTURE_ACTUAL);
        jdbc.update("DELETE FROM t_issue WHERE id BETWEEN ? AND ?", CROSS_MONTH, FUTURE_ACTUAL);
        jdbc.update("DELETE FROM t_user_role WHERE user_id IN (?,?,?,?,?)", ADMIN, VIEWER, ASYMMETRIC_VIEWER, ENGINEER, INHERITED);
        jdbc.update("DELETE FROM t_user WHERE id IN (?,?,?,?,?)", ADMIN, VIEWER, ASYMMETRIC_VIEWER, ENGINEER, INHERITED);
        jdbc.update("DELETE FROM t_department_role WHERE department_id IN (?,?)", DEPT_A, DEPT_B);
        jdbc.update("DELETE FROM t_department WHERE id IN (?,?)", DEPT_A, DEPT_B);
        jdbc.update("DELETE FROM t_role WHERE id IN (?,?)", ACL_ROLE, ASYMMETRIC_ROLE);
    }

    @TestConfiguration
    static class FixedClock {
        @Bean @Primary BusinessClock performanceClock() {
            return new BusinessClock() {
                @Override public LocalDate businessDate() { return TODAY; }
            };
        }
    }
}
