package com.prdmanage.module.issue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prdmanage.common.ApiException;
import com.prdmanage.common.BusinessClock;
import com.prdmanage.module.integration.OaFieldBatchMapper;
import com.prdmanage.module.integration.OaFieldInitMapper;
import com.prdmanage.module.integration.OaFieldReconciliation;
import com.prdmanage.module.performance.review.ReviewCoverageReconciler;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class OaSyncRunMapper {
    public record Snapshot(long runId, String status, String stage, String startDate, Integer rawRowCount, Integer totalCount,
                    int processedCount, int createdCount, int updatedCount, int unchangedCount, int failedCount,
                    int pendingCount, String batchError, boolean failureExportable, boolean stopping,
                    LocalDateTime startedAt, LocalDateTime finishedAt, String workflowType, String mode, Long roundId) {
        @com.fasterxml.jackson.annotation.JsonProperty("trigger")
        public String trigger() { return roundId==null?"MANUAL":"SCHEDULED"; }
    }
    record Failure(long id, String danh, String rowNumbers, String archiveDate, String stage, String errorCode,
                   String reason) {}
    private static final String SELECT = """
            SELECT id AS run_id, status, stage, NULLIF(config_snapshot->>'$.startDate','null') AS start_date,
              config_snapshot->>'$.workflowType' AS workflow_type, COALESCE(config_snapshot->>'$.mode','DEFAULT') AS mode,
              raw_row_count, total_count, created_count+updated_count+unchanged_count+failed_count AS processed_count,
              created_count, updated_count, unchanged_count, failed_count, pending_count, batch_error,
              finished_at IS NOT NULL AND (failed_count>0 OR batch_error IS NOT NULL) AS failure_exportable,
              finished_at IS NULL AND batch_error IS NOT NULL AS stopping, started_at, finished_at,
              (SELECT round_id FROM t_oa_schedule_item WHERE %s=r.id) AS round_id
            FROM %s r
            """;
    private final JdbcClient jdbc;
    private final OaFieldBatchMapper batches;

    public OaFieldBatchMapper batches() { return batches; }
    private final BusinessClock clock;
    private final ObjectMapper json;
    private final String runTable;
    private final String failureTable;

    @Autowired
    OaSyncRunMapper(JdbcClient jdbc, BusinessClock clock, ObjectMapper json) {
        this(jdbc, clock, json, "t_oa_sync_run", "t_oa_sync_failure");
    }

    private OaSyncRunMapper(JdbcClient jdbc, BusinessClock clock, ObjectMapper json, String runTable, String failureTable) {
        this.jdbc = jdbc;
        this.batches = new OaFieldBatchMapper(jdbc, clock);
        this.clock = clock;
        this.json = json;
        this.runTable = runTable;
        this.failureTable = failureTable;
    }

    public static OaSyncRunMapper forPresales(JdbcClient jdbc, BusinessClock clock, ObjectMapper json) {
        return new OaSyncRunMapper(jdbc, clock, json, "t_presales_oa_sync_run", "t_presales_oa_sync_failure");
    }

    public void bind(long round,String flow,long run,long actor) {
        OaScheduleCompletion.bind(jdbc,round,flow,run,actor,clock.utcDateTime());
    }

    private String select() {
        return SELECT.formatted(runTable.equals("t_oa_sync_run")?"issue_run_id":"support_run_id",runTable);
    }

    public Snapshot get(long id) {
        return jdbc.sql(select() + " WHERE id=?").param(id).query(Snapshot.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "OA_RUN_NOT_FOUND", "OA 同步批次不存在"));
    }

    public Snapshot latest() {
        return jdbc.sql(select() + " ORDER BY id DESC LIMIT 1").query(Snapshot.class).optional().orElse(null);
    }

    public Snapshot latestSupport(String workflow) {
        return jdbc.sql(select() + " WHERE workflow_type=? ORDER BY id DESC LIMIT 1")
                .param(workflow).query(Snapshot.class).optional().orElse(null);
    }

    public boolean activeIssue() {
        return jdbc.sql("SELECT id FROM t_oa_sync_run WHERE finished_at IS NULL LIMIT 1 FOR UPDATE")
                .query(Long.class).optional().isPresent();
    }

    public Long activeSupportId(String workflow) {
        return jdbc.sql("SELECT id FROM t_presales_oa_sync_run WHERE workflow_type=? AND finished_at IS NULL FOR UPDATE")
                .param(workflow).query(Long.class).optional().orElse(null);
    }

    public Snapshot supportRun(long id, String workflow) {
        return jdbc.sql(select() + " WHERE id=? AND workflow_type=?")
                .params(id, workflow).query(Snapshot.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "OA_RUN_NOT_FOUND", "OA 同步批次不存在"));
    }

    public long createSupport(long actor, OaWorkflowClient.Settings settings) {
        return createSupport(actor, settings, "MANUAL");
    }

    public long createSupport(long actor, OaWorkflowClient.Settings settings, String origin) {
        com.prdmanage.module.performance.review.ReviewSourceLock.lock(jdbc);
        var key = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO t_presales_oa_sync_run (workflow_type, started_by, config_snapshot, status, stage, started_at)
                VALUES (?, ?, ?, 'QUEUED', 'QUEUED', ?)
                """).params(settings.workflowType(), actor, json.valueToTree(settings).toString(), clock.utcDateTime())
                .update(key, "id");
        long id = key.getKey().longValue();
        batches.create(settings.workflowType(), id, origin, settings.startDate());
        return id;
    }

    public long create(long actor, OaWorkflowClient.Settings settings) {
        return create(actor, settings, "MANUAL");
    }

    public long create(long actor, OaWorkflowClient.Settings settings, String origin) {
        com.prdmanage.module.performance.review.ReviewSourceLock.lock(jdbc);
        var key = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO %s (started_by, config_snapshot, status, stage, started_at)
                VALUES (?, ?, 'QUEUED', 'QUEUED', ?)
                """.formatted(runTable)).params(actor, json.valueToTree(settings).toString(), clock.utcDateTime()).update(key, "id");
        long id = key.getKey().longValue();
        batches.create(settings.workflowType(), id, origin, settings.startDate());
        return id;
    }

    public void fetching(long id) {
        int updated = jdbc.sql("""
                UPDATE %s SET status='RUNNING',stage='FETCHING'
                WHERE id=? AND status='QUEUED' AND stage='QUEUED' AND finished_at IS NULL AND batch_error IS NULL
                """.formatted(runTable)).param(id).update();
        if (updated != 1) throw new IllegalStateException("OA 批次已失效，不能开始拉取");
    }

    public void applying(long id, int rows, int items) {
        // The validated response owns the denominator. Grouping cannot replace it or reopen a finished run.
        int updated = jdbc.sql("""
                UPDATE %s SET stage='APPLYING',total_count=?
                WHERE id=? AND status='RUNNING' AND stage='FETCHING' AND raw_row_count=?
                  AND total_count IS NULL AND finished_at IS NULL AND batch_error IS NULL
                """.formatted(runTable)).params(items, id, rows).update();
        if (updated != 1) throw new IllegalStateException("OA 批次已失效或实收行数不一致");
    }

    void replaying(long id, int extraItems) {
        int updated = jdbc.sql("""
                UPDATE %s SET stage='REPLAYING',total_count=total_count+?
                WHERE id=? AND status='RUNNING' AND stage='APPLYING' AND finished_at IS NULL AND batch_error IS NULL
                """.formatted(runTable)).params(extraItems, id).update();
        if (updated != 1) throw new IllegalStateException("批次已结束或不存在");
    }

    public void stopping(long id, String reason) {
        jdbc.sql("UPDATE %s SET batch_error=? WHERE id=? AND finished_at IS NULL".formatted(runTable)).params(reason, id).update();
    }

    public boolean finish(long id, String error) {
        com.prdmanage.module.performance.review.ReviewSourceLock.lock(jdbc);
        boolean issue = "t_oa_sync_run".equals(runTable);
        var check = OaFieldReconciliation.check(jdbc, json, issue, id, error);
        String evidence = !check.consistent() ? "OA 实收行、单据或失败明细对账不一致"
                : check.unprocessed() > 0 ? "已核实未处理 " + check.unprocessed() + " 行" : null;
        int changed = jdbc.sql("""
                UPDATE %s SET
                  status=CASE WHEN batch_error IS NOT NULL OR :error IS NOT NULL OR :evidence IS NOT NULL OR total_count IS NULL
                                OR total_count<>created_count+updated_count+unchanged_count+failed_count THEN 'FAILED'
                              WHEN failed_count=0 THEN 'SUCCEEDED'
                              WHEN failed_count=total_count THEN 'FAILED'
                              ELSE 'PARTIAL_FAILED' END,
                  batch_error=NULLIF(CONCAT_WS('，',COALESCE(batch_error,:error),
                    CASE WHEN total_count IS NULL AND batch_error IS NULL AND :error IS NULL THEN '未取得处理项总数'
                         WHEN total_count<>created_count+updated_count+unchanged_count+failed_count
                           THEN CONCAT('应处理 ',total_count,' 项，已提交 ',
                                       created_count+updated_count+unchanged_count+failed_count,' 项，剩余 ',
                                       GREATEST(0,total_count-created_count-updated_count-unchanged_count-failed_count),' 项')
                    END,:evidence),''),
                  stage='DONE', finished_at=:now
                WHERE id=:id AND finished_at IS NULL
                """.formatted(runTable)).param("error", error).param("evidence", evidence)
                .param("now", clock.utcDateTime()).param("id", id).update();
        if (changed == 0) return false;
        OaFieldInitMapper.finish(jdbc, issue, id, "服务重启，同步中断".equals(error), clock.utcDateTime());
        OaScheduleCompletion.finished(jdbc,runTable,id,clock.utcDateTime());
        return true;
    }

    public void recover(ReviewCoverageReconciler coverage) {
        boolean issue = "t_oa_sync_run".equals(runTable);
        var interrupted = jdbc.sql("SELECT id FROM " + runTable + " WHERE finished_at IS NULL FOR UPDATE")
                .query(Long.class).list();
        for (var id : interrupted) {
            if (finish(id, "服务重启，同步中断")) {
                String flow = issue ? "BSCM04" : jdbc.sql("SELECT workflow_type FROM t_presales_oa_sync_run WHERE id=?")
                        .param(id).query(String.class).single();
                coverage.finished(flow, id);
            }
        }
        OaFieldInitMapper.finish(jdbc, issue, null, false, clock.utcDateTime());
    }

    public enum Result {
        CREATED("created_count"), UPDATED("updated_count"), UNCHANGED("unchanged_count"), FAILED("failed_count");

        private final String column;

        Result(String column) { this.column = column; }
    }

    public void count(long runId, Result result, boolean pending) {
        String count = "UPDATE " + runTable + " SET " + result.column + "=" + result.column
                + "+1,pending_count=pending_count+? WHERE id=? AND finished_at IS NULL";
        if (jdbc.sql(count).params(pending ? 1 : 0, runId).update() != 1) {
            throw new IllegalStateException("批次已结束或不存在");
        }
    }

    public void fail(long runId, String danh, List<Integer> numbers, String archiveDate,
                     String stage, String code, String reason, String rawRows) {
        var ordered = numbers.stream().distinct().sorted().toList();
        String lines = json.valueToTree(ordered).toString();
        jdbc.sql("SELECT id FROM " + runTable + " WHERE id=? AND finished_at IS NULL FOR UPDATE")
                .param(runId).query(Long.class).single();
        if (jdbc.sql("SELECT 1 FROM " + failureTable
                + " WHERE run_id=? AND stage=? AND row_numbers=CAST(? AS JSON) LIMIT 1")
                .params(runId,stage,lines).query(Integer.class).optional().isPresent()) return;
        jdbc.sql("""
                INSERT INTO %s (run_id,danh,row_numbers,archive_date,stage,error_code,reason,raw_rows)
                VALUES (?,?,?,?,?,?,?,?)
                """.formatted(failureTable)).params(runId, danh, lines,
                        archiveDate, stage, code, reason, rawRows).update();
        count(runId, Result.FAILED, false);
    }

    List<Failure> failures(long run, long after) {
        return jdbc.sql("""
                SELECT id,danh,row_numbers,archive_date,stage,error_code,reason FROM %s
                WHERE run_id=? AND id>? ORDER BY id LIMIT 128
                """.formatted(failureTable)).params(run, after).query(Failure.class).list();
    }
}
