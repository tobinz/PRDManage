package com.prdmanage.module.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prdmanage.common.BusinessClock;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.module.access.ObjectAccessService;
import com.prdmanage.module.access.ObjectScopePolicy.SqlScope;
import com.prdmanage.module.access.TargetType;
import com.prdmanage.module.export.ExportFileWriter;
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
import java.util.stream.Collectors;
import java.util.stream.IntStream;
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
    private static final long ACTIVE_DEPARTED = 9_200_105;
    private static final long DISABLED_DEPARTED = 9_200_106;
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
    private static final long PROJECT = 9_200_151;
    private static final long CROSS_TASK = 9_200_161;
    private static final long BOUNDARY_TASK = 9_200_162;
    private static final long STALE_TASK = 9_200_163;
    private static final long MISSING_ACTUAL_TASK = 9_200_164;
    private static final long MISSING_PLANNED_TASK = 9_200_165;
    private static final long CANCELLED_TASK = 9_200_166;
    private static final long SHANGHAI_MIDNIGHT_TASK = 9_200_167;
    private static final long MAY_TASK = 9_200_168;
    private static final long ARCHIVED_PROJECT = 9_200_171;
    private static final long ARCHIVED_TASK = 9_200_172;
    private static final long SECOND_PROJECT_ADJUSTMENT = 9_200_173;
    private static final long FLOOR_TASK = 9_200_174;
    private static final String ADJUSTMENT_NOTE = "绩效验收调整说明";
    private static final List<String> METRIC_FIELDS = List.of("appliedCount", "carriedOverCount", "totalCount",
            "completedCount", "overdueCompletedCount", "incompleteCount", "overdueIncompleteCount");
    private static final List<String> TASK_METRIC_FIELDS = METRIC_FIELDS.subList(2, METRIC_FIELDS.size());
    private static final List<String> TASK_METRICS = List.of("TOTAL", "COMPLETED", "OVERDUE_COMPLETED",
            "INCOMPLETE", "OVERDUE_INCOMPLETE");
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
        createTasks();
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
    void appliesAccountAndEmploymentFiltersIndependently() throws Exception {
        assertThat(selectedPeople("", adminToken)).containsExactly(ENGINEER);
        assertThat(selectedPeople("?includeInactive=true", adminToken))
                .containsExactlyInAnyOrder(ENGINEER, INHERITED);
        assertThat(selectedPeople("?includeDeparted=true", adminToken))
                .containsExactlyInAnyOrder(ENGINEER, ACTIVE_DEPARTED);
        String includeAll = "?includeInactive=true&includeDeparted=true";
        assertThat(selectedPeople(includeAll, adminToken))
                .containsExactlyInAnyOrder(ENGINEER, INHERITED, ACTIVE_DEPARTED, DISABLED_DEPARTED);
        assertThat(selectedPeople(includeAll, viewerToken)).containsExactly(ENGINEER);
        assertThat(selectedPeople(API + "/tasks", includeAll, adminToken))
                .containsExactlyInAnyOrder(ENGINEER, INHERITED, ACTIVE_DEPARTED, DISABLED_DEPARTED);
        assertThat(selectedPeople(API + "/people", "?includeDeparted=true", adminToken))
                .containsExactlyInAnyOrder(ENGINEER, ACTIVE_DEPARTED);
        assertThat(selectedPeople(API + "/people", includeAll, viewerToken)).containsExactly(ENGINEER);
        var departed = get(API + includeAll + "&q=performance-state-disabled", adminToken, 200)
                .path("data").path("items").get(0);
        assertThat(departed.path("status").asText()).isEqualTo("DISABLED");
        assertThat(departed.path("employmentStatus").asText()).isEqualTo("LEFT");
        var profile = get("/api/users/" + DISABLED_DEPARTED + "/profile", adminToken, 200).path("data");
        assertThat(profile.path("status").asText()).isEqualTo("DISABLED");
        assertThat(profile.path("employmentStatus").asText()).isEqualTo("LEFT");
        assertThat(scoreDetail(DISABLED_DEPARTED, "2026-11", adminToken).path("userId").asLong())
                .isEqualTo(DISABLED_DEPARTED);
        get(API + "/users/" + DISABLED_DEPARTED + "/issues?metric=TOTAL", adminToken, 200);
        get(API + "/users/" + DISABLED_DEPARTED + "/issues?metric=TOTAL", viewerToken, 404);
    }

    private List<Long> selectedPeople(String query, String token) throws Exception {
        return selectedPeople(API, query, token);
    }

    private List<Long> selectedPeople(String path, String query, String token) throws Exception {
        var data = get(path + query, token, 200).path("data");
        var ids = StreamSupport.stream(data.path("items").spliterator(), false)
                .map(item -> item.path("userId").asLong()).toList();
        assertThat(data.path("total").asInt()).isEqualTo(ids.size());
        return ids;
    }

    @Test
    void appliesEmploymentFiltersToBothExportScopes() throws Exception {
        var request = exportBody("CSV", false);
        request.put("filters", Map.of("q", "performance-state-", "includeInactive", true));
        assertThat(csvRows(send(API + "/exports", adminToken, request, 200).body()))
                .containsExactly(EXPORT_HEADERS);
        request.put("filters", Map.of("q", "performance-state-", "includeInactive", false, "includeDeparted", true));
        var all = csvRows(send(API + "/exports", adminToken, request, 200).body());
        assertThat(all).hasSize(2);
        assertThat(all.get(1)).hasSize(13);
        assertThat(all.get(1).get(1)).isEqualTo("performance-state-active");
        request.put("resource", "performance");
        request.put("scope", "CURRENT_PAGE");
        request.put("pageNum", 1);
        request.put("pageSize", 10);
        assertThat(csvRows(send("/api/exports", adminToken, request, 200).body())).isEqualTo(all);
        request.put("filters", Map.of("includeDeparted", "true"));
        send("/api/exports", adminToken, request, 422);
    }

    @Test
    void apportionsTaskOverdueDaysAndChecksBothScopes() throws Exception {
        var november = taskRow("2025-11", "performance-engineer", "", adminToken);
        assertTaskCounts(november, 1, 0, 0, 1, 1);
        assertScore(november, "score", "29.5");
        var december = taskRow("2025-12", "performance-engineer", "", adminToken);
        assertTaskCounts(december, 4, 2, 1, 2, 1);
        assertScore(december, "score", "28.0");
        var scoped = taskRow("2025-12", "performance-engineer", "", viewerToken);
        assertTaskCounts(scoped, 1, 1, 1, 0, 0);
        assertScore(scoped, "finalScore", "29.0");
        assertScore(taskRow("2025-12", "performance-engineer", "", asymmetricToken), "score", "30.0");
        var inherited = taskRow("2025-12", "performance-inherited", "&includeInactive=true", adminToken);
        assertTaskCounts(inherited, 1, 1, 1, 0, 0);
        assertScore(inherited, "score", "29.0");
        var boundary = taskRow("2025-12", "performance-state-active", "&includeDeparted=true", adminToken);
        assertTaskCounts(boundary, 1, 1, 1, 0, 0);
        assertScore(boundary, "score", "29.5");
        var future = taskRow("2026-12", "performance-engineer", "", adminToken);
        assertTaskCounts(future, 0, 0, 0, 0, 0);
        assertScore(future, "score", "30.0");
        var empty = taskRow("2025-12", "performance-state-disabled", "&includeInactive=true&includeDeparted=true", adminToken);
        assertTaskCounts(empty, 0, 0, 0, 0, 0);
        assertScore(empty, "finalScore", "30.0");
    }

    @Test
    void reconcilesFiveTaskSelectionsWithMonthlyRowsAndExports() throws Exception {
        var december = taskRow("2025-12", "performance-engineer", "", adminToken);
        var expected = List.of(List.of(SHANGHAI_MIDNIGHT_TASK, MISSING_PLANNED_TASK, STALE_TASK, CROSS_TASK),
                List.of(MISSING_PLANNED_TASK, CROSS_TASK), List.of(CROSS_TASK),
                List.of(SHANGHAI_MIDNIGHT_TASK, STALE_TASK), List.of(STALE_TASK));
        for (int i = 0; i < TASK_METRICS.size(); i++) {
            var metric = TASK_METRICS.get(i);
            var tasks = assessmentTasks(ENGINEER, "2025-12", metric, adminToken);
            assertThat(tasks.path("total").asInt()).as(metric).isEqualTo(december.path(TASK_METRIC_FIELDS.get(i)).asInt());
            assertThat(ids(tasks.path("items"))).as(metric).isEqualTo(expected.get(i));
            var csv = taskExport("FILTERED_ALL", taskFilters(ENGINEER, "2025-12", metric), adminToken, 200);
            assertThat(csvRows(csv.body()).stream().skip(1).map(row -> row.get(1)).toList())
                    .as(metric).isEqualTo(expected.get(i).stream().map(id -> "PERF-IT-TASK-" + id).toList());
        }
        var previous = assessmentTasks(ENGINEER, "2025-11", "OVERDUE_INCOMPLETE", adminToken).path("items");
        assertThat(ids(previous)).containsExactly(CROSS_TASK);
        assertThat(previous.get(0).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(ids(assessmentTasks(ENGINEER, "2025-12", "TOTAL", viewerToken).path("items")))
                .containsExactly(CROSS_TASK);
        assertThat(ids(assessmentTasks(INHERITED, "2025-12", "TOTAL", adminToken).path("items")))
                .containsExactly(CROSS_TASK);
        assertThat(assessmentTasks(ENGINEER, "2026-12", "TOTAL", adminToken).path("total").asInt()).isZero();
        var firstPage = taskExport("CURRENT_PAGE", taskFilters(ENGINEER, "2025-12", "TOTAL"), adminToken, 200);
        assertThat(csvRows(firstPage.body()).stream().skip(1).map(row -> row.get(1)).toList())
                .isEqualTo(expected.getFirst().stream().map(id -> "PERF-IT-TASK-" + id).toList());
        var direct = send("/api/tasks/exports", adminToken, Map.of("format", "CSV", "scope", "CURRENT_PAGE",
                "pageNum", 1, "pageSize", 10, "filters", taskFilters(ENGINEER, "2025-12", "TOTAL")), 200);
        assertThat(csvRows(direct.body())).isEqualTo(csvRows(firstPage.body()));
    }

    @Test
    void validatesAssessmentTaskFiltersAndBothViewActions() throws Exception {
        var owner = "/api/tasks?ownerId=" + ENGINEER;
        var december = "&assessmentMonth=2025-12";
        var total = "&assessmentMetric=TOTAL";
        get(owner, adminToken, 200);
        get(owner + december, adminToken, 422);
        get(owner + total, adminToken, 422);
        get(owner + december + "&assessmentMetric=%20", adminToken, 422);
        get(owner + "&assessmentMonth=" + total, adminToken, 422);
        get(owner + december + total + total, adminToken, 422);
        get(owner + december + "&assessmentMetric=APPLIED", adminToken, 422);
        get(owner + "&assessmentMonth=2025-13" + total, adminToken, 422);
        get("/api/tasks?assessmentMonth=2025-12" + total, adminToken, 422);
        get("/api/tasks?ownerId=" + INHERITED + december + total, viewerToken, 404);
        get(owner + december + total, asymmetricToken, 403);
        taskExport("FILTERED_ALL", Map.of("ownerId", Long.toString(ENGINEER), "assessmentMetric", "TOTAL"),
                adminToken, 422);
        taskExport("FILTERED_ALL", taskFilters(ENGINEER, "2025-12", List.of("TOTAL")), adminToken, 422);
        taskExport("FILTERED_ALL", taskFilters(ENGINEER, "2025-12", null), adminToken, 422);
        taskExport("FILTERED_ALL", taskFilters(ENGINEER, "2025-12", " "), adminToken, 422);
        taskExport("FILTERED_ALL", taskFilters(ENGINEER, "", "TOTAL"), adminToken, 422);
        taskExport("FILTERED_ALL", taskFilters(ENGINEER, "2025-12", "APPLIED"), adminToken, 422);
        assertTaskExportPermissions(owner + december + total);
    }

    private void assertTaskExportPermissions(String url) throws Exception {
        var filters = taskFilters(ENGINEER, "2025-12", "TOTAL");
        taskExport("FILTERED_ALL", filters, viewerToken, 403);
        grantAction(ASYMMETRIC_ROLE, "RD_TASK", "EXPORT");
        grantAction(ACL_ROLE, "RD_TASK", "EXPORT");
        try {
            taskExport("FILTERED_ALL", filters, asymmetricToken, 403);
            taskExport("FILTERED_ALL", taskFilters(INHERITED, "2025-12", "TOTAL"), viewerToken, 404);
            removeAction(ACL_ROLE, "PERFORMANCE", "VIEW");
            try {
                get(url, viewerToken, 403);
                taskExport("FILTERED_ALL", filters, viewerToken, 403);
            } finally {
                grantAction(ACL_ROLE, "PERFORMANCE", "VIEW");
            }
        } finally {
            removeAction(ACL_ROLE, "RD_TASK", "EXPORT");
            removeAction(ASYMMETRIC_ROLE, "RD_TASK", "EXPORT");
        }
    }

    private JsonNode assessmentTasks(long person, String month, String metric, String token) throws Exception {
        return get("/api/tasks?ownerId=" + person + "&assessmentMonth=" + month + "&assessmentMetric=" + metric,
                token, 200).path("data");
    }

    private static List<Long> ids(JsonNode items) {
        return StreamSupport.stream(items.spliterator(), false).map(item -> item.path("id").asLong()).toList();
    }

    private static Map<String, Object> taskFilters(long person, Object month, Object metric) {
        var filters = new LinkedHashMap<String, Object>();
        filters.put("ownerId", Long.toString(person));
        filters.put("assessmentMonth", month);
        filters.put("assessmentMetric", metric);
        return filters;
    }

    private HttpResponse<byte[]> taskExport(String scope, Map<String, Object> filters, String token, int expected)
            throws Exception {
        return send("/api/exports", token, Map.of("resource", "tasks", "filters", filters,
                "scope", scope, "format", "CSV", "pageNum", 1, "pageSize", 10), expected);
    }

    @Test
    void splitsAdjustmentsAndReconcilesAnalysisWithBothMonthlyTables() throws Exception {
        var issue = row("2025-05", adminToken);
        assertScore(issue, "score", "35.0");
        assertScore(issue, "adjustmentScore", "-1.0");
        assertScore(issue, "finalScore", "34.0");
        var detail = scoreDetail(ENGINEER, "2025-05", adminToken);
        assertScore(detail, "adjustmentScore", "-1.0");
        assertThat(detail.path("adjustmentCount").asInt()).isOne();
        assertThat(detail.path("adjustments")).hasSize(1);
        assertThat(detail.path("adjustments").get(0).path("moduleType").asText()).isEqualTo("OTHER");

        var task = taskRow("2025-05", "performance-engineer", "", adminToken);
        assertScore(task, "score", "29.0");
        assertScore(task, "adjustmentScore", "3.0");
        assertScore(task, "finalScore", "32.0");
        var capped = taskRow("2026-05", "performance-inherited", "&includeInactive=true", adminToken);
        assertScore(capped, "finalScore", "60.0");

        var export = exportBody("CSV", false);
        export.put("filters", Map.of("month", "2025-05", "q", "performance-engineer"));
        assertThat(csvRows(send(API + "/exports", adminToken, export, 200).body()))
                .containsExactly(EXPORT_HEADERS, exportValues(issue));
        assertAnalysisPoint("ISSUE", "34.0");
        assertAnalysisPoint("TASK", "32.0");
        assertAnalysisPoint("TOTAL", "66.0");
    }

    @Test
    void reconcilesTaskScoreBreakdownAndPermissionMasks() throws Exception {
        var may = taskScoreDetail(ENGINEER, "2025-05", adminToken);
        assertScore(may, "baseScore", "30.0");
        assertScore(may, "overdueDeduction", "1.0");
        assertScore(may, "score", "29.0");
        assertScore(may, "adjustmentScore", "3.0");
        assertScore(may, "finalScore", "32.0");
        assertScore(may, "maxFinalScore", "60.0");
        assertThat(may.path("statEndDate").asText()).isEqualTo("2025-05-31");
        assertThat(may.path("overdueDays").isIntegralNumber()).isTrue();
        assertThat(may.path("overdueDays").asInt()).isEqualTo(2);
        assertThat(ids(may.path("adjustments"))).containsExactly(9_200_145L);
        assertThat(may.has("noOverdueBonus")).isFalse();
        assertThat(may.has("applicationBonus")).isFalse();
        assertTaskDeduction("2025-11", 1, "0.5", false);
        assertTaskDeduction("2025-12", 2, "1.0", true);
        assertScore(taskScoreDetail(INHERITED, "2026-05", adminToken), "finalScore", "60.0");
        var future = taskScoreDetail(ENGINEER, "2026-12", adminToken);
        assertScore(future, "score", "30.0");
        assertThat(future.path("penalties")).isEmpty();
        var restricted = taskScoreDetail(ENGINEER, "2025-05", asymmetricToken);
        assertThat(restricted.path("tasksVisible").asBoolean()).isFalse();
        assertThat(restricted.path("penalties")).isEmpty();
        assertThat(restricted.path("adjustmentsVisible").asBoolean()).isFalse();
        assertThat(restricted.path("adjustmentScopeAllowed").asBoolean()).isFalse();
        assertThat(restricted.path("adjustmentCount").asInt()).isOne();
        assertThat(restricted.path("adjustments")).isEmpty();
        assertScore(restricted, "finalScore", "33.0");
        get(API + "/users/" + INHERITED + "/task-score-detail?month=2025-05", viewerToken, 404);
    }

    private void assertTaskDeduction(String month, int days, String deduction, boolean completed) throws Exception {
        var result = taskScoreDetail(ENGINEER, month, adminToken);
        assertThat(result.path("tasksVisible").asBoolean()).isTrue();
        var row = byId(result.path("penalties"), CROSS_TASK);
        assertThat(row.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(row.path("completed").asBoolean()).isEqualTo(completed);
        assertThat(row.path("plannedEndDate").asText()).isEqualTo("2025-11-29");
        assertThat(row.path("actualEndDate").asText()).isEqualTo("2025-12-02");
        assertThat(row.path("overdueDays").asInt()).isEqualTo(days);
        assertThat(row.path("deductionNote").asText()).contains("共 " + days + " 天", deduction);
        if (completed) assertThat(row.path("deductionNote").asText()).contains("2025-12-01", "2025-12-02");
        assertScore(row, "deduction", deduction);
    }

    @Test
    void retainsTaskDeductionsAfterScoreReachesZero() throws Exception {
        task(FLOOR_TASK, "IN_PROGRESS", "2025-12-01", null, "2025-12-01 00:00:00", ENGINEER);
        try {
            var result = taskScoreDetail(ENGINEER, "2026-01", adminToken);
            assertThat(result.path("overdueDays").asInt()).isEqualTo(62);
            assertScore(result, "overdueDeduction", "31.0");
            assertScore(result, "score", "0.0");
            assertScore(result, "finalScore", "0.0");
            assertThat(ids(result.path("penalties"))).containsExactlyInAnyOrder(FLOOR_TASK, STALE_TASK);
        } finally {
            jdbc.update("DELETE FROM t_rd_task_participant WHERE task_id=?", FLOOR_TASK);
            jdbc.update("DELETE FROM t_rd_task WHERE id=?", FLOOR_TASK);
        }
    }

    @Test
    void independentlyReadsMonthlyAdjustmentsAndArchivedAssessmentTasks() throws Exception {
        addArchivedProjectFixtures();
        try {
            var mayTask = taskRow("2025-05", "performance-engineer", "", adminToken);
            assertTaskCounts(mayTask, 2, 2, 2, 0, 0);
            var assessed = assessmentTasks(ENGINEER, "2025-05", "TOTAL", adminToken);
            assertThat(ids(assessed.path("items"))).contains(ARCHIVED_TASK, MAY_TASK);
            assertThat(byId(assessed.path("items"), ARCHIVED_TASK).path("archived").asBoolean()).isTrue();
            var ordinary = get("/api/tasks?ownerId=" + ENGINEER, adminToken, 200).path("data").path("items");
            assertThat(ids(ordinary)).doesNotContain(ARCHIVED_TASK);
            var csv = taskExport("FILTERED_ALL", taskFilters(ENGINEER, "2025-05", "TOTAL"), adminToken, 200);
            assertThat(csvRows(csv.body()).stream().skip(1).map(row -> row.get(1)))
                    .containsExactly("PERF-IT-ARCHIVED-TASK", "PERF-IT-TASK-" + MAY_TASK);
            var taskScore = taskScoreDetail(ENGINEER, "2025-05", adminToken);
            assertThat(byId(taskScore.path("penalties"), ARCHIVED_TASK).path("archived").asBoolean()).isTrue();
            assertMonthlyAdjustmentRows(mayTask, taskScore);
        } finally {
            jdbc.update("DELETE FROM t_performance_adjustment WHERE id=?", SECOND_PROJECT_ADJUSTMENT);
            jdbc.update("DELETE FROM t_rd_task_participant WHERE task_id=?", ARCHIVED_TASK);
            jdbc.update("DELETE FROM t_rd_task WHERE id=?", ARCHIVED_TASK);
            jdbc.update("DELETE FROM t_rd_project WHERE id=?", ARCHIVED_PROJECT);
        }
    }

    private void assertMonthlyAdjustmentRows(JsonNode monthlyTask, JsonNode taskScore) throws Exception {
        var task = monthlyAdjustments("TASK", adminToken, 200).path("data");
        var issue = monthlyAdjustments("ISSUE", adminToken, 200).path("data");
        assertThat(task.path("adjustmentScore")).isEqualTo(monthlyTask.path("adjustmentScore"));
        assertThat(task.path("items")).isEqualTo(taskScore.path("adjustments"));
        assertThat(task.path("adjustmentCount").asInt()).isEqualTo(2);
        assertThat(ids(task.path("items"))).containsExactly(SECOND_PROJECT_ADJUSTMENT, 9_200_145L);
        assertThat(task.path("items").get(0).path("businessNo").asText()).isEqualTo("PERF-IT-ARCHIVED");
        assertScore(issue, "adjustmentScore", "-1.0");
        assertThat(ids(issue.path("items"))).containsExactly(9_200_144L);
        var hidden = monthlyAdjustments("TASK", asymmetricToken, 200).path("data");
        assertThat(hidden.path("adjustmentCount").asInt()).isEqualTo(2);
        assertThat(hidden.path("adjustmentsVisible").asBoolean()).isFalse();
        assertThat(hidden.path("items")).isEmpty();
        monthlyAdjustments("TOTAL", adminToken, 422);
        get(API + "/users/" + INHERITED + "/adjustments?month=2025-05&dimension=TASK", viewerToken, 404);
        grant(ACL_ROLE, "PERFORMANCE_ADJUSTMENT", "ALL");
        try {
            var masked = monthlyAdjustments("TASK", viewerToken, 200).path("data").path("items");
            assertThat(masked).hasSize(2);
            for (JsonNode item : masked) {
                assertThat(item.path("businessReadable").asBoolean()).isFalse();
                assertThat(item.path("businessName").isNull()).isTrue();
            }
        } finally {
            removeAction(ACL_ROLE, "PERFORMANCE_ADJUSTMENT", "VIEW");
            jdbc.update("DELETE FROM t_role_data_scope WHERE role_id=? AND module_code='PERFORMANCE_ADJUSTMENT'", ACL_ROLE);
        }
    }

    private void addArchivedProjectFixtures() {
        jdbc.update("""
                INSERT INTO t_rd_project(id,project_no,name,manager_id,project_type,development_type,project_size,status,
                    archived_at,create_time,update_time)
                VALUES (?,'PERF-IT-ARCHIVED','绩效验收归档项目',?,'SOFTWARE','ITERATION','SMALL','IN_PROGRESS',
                    '2025-06-01 00:00:00','2025-04-01 00:00:00',UTC_TIMESTAMP(3))
                """, ARCHIVED_PROJECT, ENGINEER);
        jdbc.update("""
                INSERT INTO t_rd_task(id,project_id,task_no,name,status,planned_end_date,actual_end_date,create_time,update_time)
                VALUES (?,?,'PERF-IT-ARCHIVED-TASK','绩效验收归档任务','COMPLETED','2025-05-03','2025-05-04',
                    '2025-05-01 00:00:00',UTC_TIMESTAMP(3))
                """, ARCHIVED_TASK, ARCHIVED_PROJECT);
        jdbc.update("INSERT INTO t_rd_task_participant(task_id,role,user_id,create_time) VALUES (?,'OWNER',?,UTC_TIMESTAMP(3))",
                ARCHIVED_TASK, ENGINEER);
        jdbc.update("""
                INSERT INTO t_performance_adjustment(id,user_id,assessment_month,module_type,business_id,adjustment_score,
                    description,adjusted_by,adjusted_on,create_time,update_time)
                VALUES (?,?,'202505','RD_PROJECT',?,-2.0,'第二笔项目调整',?,'2025-05-16',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                """, SECOND_PROJECT_ADJUSTMENT, ENGINEER, ARCHIVED_PROJECT, ADMIN);
    }

    private JsonNode taskScoreDetail(long person, String month, String token) throws Exception {
        return get(API + "/users/" + person + "/task-score-detail?month=" + month, token, 200).path("data");
    }

    private JsonNode monthlyAdjustments(String dimension, String token, int status) throws Exception {
        return get(API + "/users/" + ENGINEER + "/adjustments?month=2025-05&dimension=" + dimension, token, status);
    }

    private void assertAnalysisPoint(String dimension, String expected) throws Exception {
        var result = analysis("2025-05", "&dimension=" + dimension + "&trendUserIds=" + ENGINEER
                + "&compareUserId=" + ENGINEER, adminToken, 200);
        assertScore(result.path("trends").get(0).path("points").get(11), "score", expected);
        assertScore(result.path("comparison").path("current").get(5), "score", expected);
    }

    @Test
    void alignsTrendsAndYearlyComparisonWithIndependentSelections() throws Exception {
        var result = analysis("2026-02", "&includeInactive=true&trendUserIds=" + ENGINEER
                + "&trendUserIds=" + INHERITED + "&trendUserIds=" + ENGINEER + "&compareUserId=" + INHERITED,
                adminToken, 200);
        assertThat(result.path("dimension").asText()).isEqualTo("TOTAL");
        assertThat(result.path("futureMonth").asBoolean()).isFalse();
        assertThat(result.path("statEndDate").asText()).isEqualTo("2026-02-28");
        assertThat(result.path("trendMonths")).hasSize(12);
        assertThat(result.path("trendMonths").get(0).asText()).isEqualTo("2025-03");
        assertThat(result.path("trendMonths").get(11).asText()).isEqualTo("2026-02");
        assertThat(result.path("trends")).hasSize(2);
        var trend = result.path("trends").get(1);
        assertThat(trend.path("person").path("userId").asText()).isEqualTo("" + INHERITED);
        var comparison = result.path("comparison");
        assertThat(comparison.path("person").path("userId").asText()).isEqualTo("" + INHERITED);
        assertMonths(comparison.path("current"), "2025-09", "2026-02");
        assertMonths(comparison.path("previous"), "2024-09", "2025-02");
        assertThat(comparison.path("current").get(5)).isEqualTo(trend.path("points").get(11));
        var taskTrend = analysis("2025-12", "&dimension=TASK&trendUserIds=" + ENGINEER, adminToken, 200)
                .path("trends").get(0).path("points");
        assertScore(taskTrend.get(10), "score", "29.5");
        assertScore(taskTrend.get(11), "score", "28.0");
        var scopedTrend = analysis("2025-12", "&dimension=TASK&trendUserIds=" + ENGINEER, viewerToken, 200)
                .path("trends").get(0).path("points");
        assertScore(scopedTrend.get(11), "score", "29.0");
        var future = analysis("2026-12", "&trendUserIds=" + ENGINEER + "&compareUserId=" + ENGINEER, adminToken, 200);
        assertThat(future.path("futureMonth").asBoolean()).isTrue();
        assertThat(future.path("trends")).isEmpty();
        assertThat(future.path("comparison").isNull()).isTrue();
    }

    @Test
    void validatesAnalysisSelectionsBeforeReturningAnyScores() throws Exception {
        var tooMany = IntStream.rangeClosed(1, 21).mapToObj(id -> "&trendUserIds=" + id).collect(Collectors.joining());
        analysis("2026-11", tooMany, adminToken, 422);
        analysis("2026-13", "", adminToken, 422);
        analysis("2026-11", "&dimension=INVALID", adminToken, 422);
        analysis("2026-11", "&trendUserIds=0", adminToken, 422);
        analysis("2026-11", "&trendUserIds=1,2", adminToken, 422);
        analysis("2026-11", "&compareUserId=9223372036854775808", adminToken, 422);
        analysis("2026-11", "&trendUserIds=" + INHERITED, adminToken, 404);
        analysis("2026-11", "&compareUserId=" + ACTIVE_DEPARTED, adminToken, 404);
        var denied = get(API + "/analysis?month=2026-11&includeInactive=true&trendUserIds=" + ENGINEER
                + "&compareUserId=" + INHERITED, viewerToken, 404);
        assertThat(denied.toString()).doesNotContain("displayName", "score", "绩效验收研发");
    }

    private static void assertTaskCounts(JsonNode row, Integer... expected) {
        assertThat(TASK_METRIC_FIELDS.stream().map(field -> row.path(field).asInt(-1)).toList()).containsExactly(expected);
    }

    private static void assertMonths(JsonNode points, String first, String last) {
        assertThat(points).hasSize(6);
        assertThat(points.get(0).path("month").asText()).isEqualTo(first);
        assertThat(points.get(5).path("month").asText()).isEqualTo(last);
    }

    private JsonNode taskRow(String month, String q, String flags, String token) throws Exception {
        var items = get(API + "/tasks?month=" + month + "&q=" + q + flags, token, 200).path("data").path("items");
        assertThat(items).hasSize(1);
        return items.get(0);
    }

    private JsonNode analysis(String month, String query, String token, int status) throws Exception {
        return get(API + "/analysis?month=" + month + query, token, status).path("data");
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
        var filter = new PerformanceMapper.PeopleFilter(null, true, false, departmentScope, null);
        var period = PerformanceEvaluationRules.AssessmentPeriod.of("2026-11", TODAY);
        var query = PerformanceMapper.totalsQuery(PerformanceMapper.pageOfPeople(filter, 0, 10), period, issueScope);
        String explain = sql.sql("EXPLAIN ANALYZE " + query.sql()).params(query.parameters()).query(String.class).single();
        assertThat(explain).contains("actual time=").containsPattern("(?i)index lookup on (owner|i|a) using ");
        System.out.println("绩效月度汇总 EXPLAIN ANALYZE\n" + explain);
    }

    private static List<String> exportValues(JsonNode row) {
        return Stream.concat(
                Stream.of("displayName", "userNo", "departmentName"),
                Stream.concat(METRIC_FIELDS.stream(),
                        Stream.of("score", "adjustmentScore", "finalScore")))
                .map(key -> ExportFileWriter.safeText(row.path(key).asText())).toList();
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
        assertThat(response.statusCode()).as(path).withFailMessage(() -> "%s 返回 %s，预期 %s，响应 %s"
                .formatted(path, response.statusCode(), expected, new String(response.body(), StandardCharsets.UTF_8)))
                .isEqualTo(expected);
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
        user(ACTIVE_DEPARTED, "performance-state-active", "绩效验收启用离职", DEPT_B, false, "ACTIVE", digest);
        user(DISABLED_DEPARTED, "performance-state-disabled", "绩效验收停用离职", DEPT_B, false, "DISABLED", null);
        jdbc.update("UPDATE t_user SET employment_status='LEFT' WHERE id IN (?,?)", ACTIVE_DEPARTED, DISABLED_DEPARTED);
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
        grant(ACL_ROLE, "RD_TASK", "SELF");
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
        grantAction(role, module, "VIEW");
        jdbc.update("""
                INSERT INTO t_role_data_scope(role_id,module_code,scope_code,create_time,update_time)
                VALUES (?,?,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                """, role, module, scope);
    }

    private void grantAction(long role, String module, String action) {
        jdbc.update("""
                INSERT INTO t_role_permission(role_id,module_code,permission_kind,permission_code,create_time)
                VALUES (?,?,'ACTION',?,UTC_TIMESTAMP(3))
                """, role, module, action);
    }

    private void removeAction(long role, String module, String action) {
        jdbc.update("""
                DELETE FROM t_role_permission
                WHERE role_id=? AND module_code=? AND permission_kind='ACTION' AND permission_code=?
                """, role, module, action);
    }

    private void createAdjustments() {
        jdbc.update("""
                INSERT INTO t_performance_adjustment(id,user_id,assessment_month,module_type,business_id,adjustment_score,
                    description,adjusted_by,adjusted_on,create_time,update_time)
                VALUES (9200141,?,'202610','ISSUE',?,50.0,?,?,'2026-11-15',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)),
                       (9200142,?,'202610','OTHER',NULL,-12.5,'绩效验收调整二',?,'2026-11-15',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)),
                       (9200143,?,'202611','OTHER',NULL,-50.0,'绩效验收扣分',?,'2026-11-15',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)),
                       (9200144,?,'202505','OTHER',NULL,-1.0,'需求与 BUG 维度',?,'2025-05-15',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)),
                       (9200145,?,'202505','RD_PROJECT',?,3.0,'研发任务维度',?,'2025-05-15',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)),
                       (9200146,?,'202605','RD_PROJECT',?,40.0,'研发任务维度封顶',?,'2026-05-15',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                """, ENGINEER, CROSS_MONTH, ADJUSTMENT_NOTE, ADMIN, ENGINEER, ADMIN, ENGINEER, ADMIN,
                ENGINEER, ADMIN, ENGINEER, PROJECT, ADMIN, INHERITED, PROJECT, ADMIN);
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

    private void createTasks() {
        jdbc.update("""
                INSERT INTO t_rd_project(id,project_no,name,manager_id,project_type,development_type,project_size,status,
                    create_time,update_time)
                VALUES (?,'PERF-IT-RD','绩效考核验收项目',?,'SOFTWARE','ITERATION','SMALL','IN_PROGRESS',
                    '2025-04-01 00:00:00',UTC_TIMESTAMP(3))
                """, PROJECT, ENGINEER);
        task(CROSS_TASK, "COMPLETED", "2025-11-29", "2025-12-02", "2025-11-07 00:00:00", ENGINEER, INHERITED, VIEWER);
        task(BOUNDARY_TASK, "COMPLETED", "2025-11-30", "2025-12-01", "2025-11-07 00:00:00", ACTIVE_DEPARTED);
        task(STALE_TASK, "IN_PROGRESS", "2025-12-29", "2025-11-20", "2025-12-15 00:00:00", ENGINEER);
        task(MISSING_ACTUAL_TASK, "COMPLETED", "2025-11-29", null, "2025-11-07 00:00:00", ENGINEER);
        task(MISSING_PLANNED_TASK, "COMPLETED", null, "2025-12-15", "2025-12-14 00:00:00", ENGINEER);
        task(CANCELLED_TASK, "CANCELLED", "2025-11-01", "2025-11-25", "2025-11-01 00:00:00", ENGINEER);
        task(SHANGHAI_MIDNIGHT_TASK, "NOT_STARTED", null, null, "2025-11-30 16:00:00", ENGINEER);
        task(MAY_TASK, "COMPLETED", "2025-05-12", "2025-05-14", "2025-05-01 00:00:00", ENGINEER);
        jdbc.update("""
                INSERT INTO t_rd_task_participant(task_id,role,user_id,create_time)
                VALUES (?,'ASSISTANT',?,UTC_TIMESTAMP(3))
                """, BOUNDARY_TASK, ENGINEER);
        jdbc.update("""
                UPDATE t_rd_task SET update_time=TIMESTAMPADD(SECOND,id-9200160,'2026-11-10 00:00:00')
                WHERE project_id=?
                """, PROJECT);
        jdbc.update("""
                INSERT INTO t_operation_log(actor_id,target_type,target_id,action,create_time)
                VALUES (?,'RD_TASK',?,'COMPLETE','2025-11-29 08:00:00')
                """, ADMIN, MISSING_ACTUAL_TASK);
    }

    private void task(long id, String status, String planned, String actual, String created, long... owners) {
        jdbc.update("""
                INSERT INTO t_rd_task(id,project_id,task_no,name,status,planned_end_date,actual_end_date,create_time,update_time)
                VALUES (?,?,?,'绩效考核验收任务',?,?,?,?,UTC_TIMESTAMP(3))
                """, id, PROJECT, "PERF-IT-TASK-" + id, status, planned, actual, created);
        for (long owner : owners) {
            jdbc.update("""
                    INSERT INTO t_rd_task_participant(task_id,role,user_id,create_time)
                    VALUES (?,'OWNER',?,UTC_TIMESTAMP(3))
                    """, id, owner);
        }
    }

    @AfterAll
    void clearFixtures() {
        if (!fixtureStarted) return;
        jdbc.update("DELETE FROM t_performance_adjustment WHERE id BETWEEN 9200141 AND 9200146");
        jdbc.update("DELETE FROM t_issue_transition WHERE issue_id BETWEEN ? AND ?", CROSS_MONTH, FUTURE_ACTUAL);
        jdbc.update("DELETE FROM t_operation_log WHERE actor_id IN (?,?,?)", ADMIN, VIEWER, ASYMMETRIC_VIEWER);
        jdbc.update("DELETE FROM t_issue_oa_source WHERE issue_id=?", OA_CLOSURE);
        jdbc.update("DELETE FROM t_issue_participant WHERE issue_id BETWEEN ? AND ?", CROSS_MONTH, FUTURE_ACTUAL);
        jdbc.update("DELETE FROM t_issue WHERE id BETWEEN ? AND ?", CROSS_MONTH, FUTURE_ACTUAL);
        jdbc.update("DELETE FROM t_rd_task_participant WHERE task_id BETWEEN ? AND ?", CROSS_TASK, MAY_TASK);
        jdbc.update("DELETE FROM t_rd_task WHERE project_id=?", PROJECT);
        jdbc.update("DELETE FROM t_rd_project WHERE id=?", PROJECT);
        jdbc.update("DELETE FROM t_user_role WHERE user_id IN (?,?,?,?,?)", ADMIN, VIEWER, ASYMMETRIC_VIEWER, ENGINEER, INHERITED);
        jdbc.update("DELETE FROM t_user WHERE id IN (?,?,?,?,?,?,?)",
                ADMIN, VIEWER, ASYMMETRIC_VIEWER, ENGINEER, INHERITED, ACTIVE_DEPARTED, DISABLED_DEPARTED);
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
