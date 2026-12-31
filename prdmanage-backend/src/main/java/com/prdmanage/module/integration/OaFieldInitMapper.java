package com.prdmanage.module.integration;

import com.prdmanage.common.BusinessClock;
import com.prdmanage.module.integration.OaFieldInitialization.Item;
import java.time.LocalDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class OaFieldInitMapper {
    private final JdbcClient jdbc;
    private final BusinessClock clock;
    private final OaFieldDocumentMapper documents;

    OaFieldInitMapper(JdbcClient jdbc, BusinessClock clock, OaFieldDocumentMapper documents) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.documents = documents;
    }

    boolean eligible(String flow, long version) {
        return jdbc.sql("""
                SELECT version FROM t_oa_field_init
                WHERE workflow_type=? AND version=? AND state IN ('NEW','RETRYABLE') FOR UPDATE
                """).params(flow, version).query(Long.class).optional().isPresent();
    }

    void accept(String flow, long version, long actor, Long run, String reason) {
        int changed = jdbc.sql("""
                UPDATE t_oa_field_init
                   SET state=?,version=version+1,last_run_id=?,updated_by=?,updated_at=?,reason_code=?
                 WHERE workflow_type=? AND version=? AND state IN ('NEW','RETRYABLE')
                """).params(run == null ? "RETRYABLE" : "RUNNING", run, actor, clock.utcDateTime(), reason, flow, version)
                .update();
        if (changed != 1) throw new IllegalStateException("首次全量进度已变更");
    }

    Item progress(String flow) {
        String runs = "BSCM04".equals(flow) ? "t_oa_sync_run" : "t_presales_oa_sync_run";
        var item = jdbc.sql("""
                SELECT p.state,p.version,p.reason_code,b.run_id,b.request_date,r.status,r.raw_row_count,
                       r.total_count,r.created_count+r.updated_count+r.unchanged_count+r.failed_count processed,
                       r.failed_count
                  FROM t_oa_field_init p
                  LEFT JOIN t_oa_field_batch b ON p.workflow_type=b.workflow_type AND p.last_run_id=b.run_id
                    AND b.origin='INITIAL'
                  LEFT JOIN %s r ON b.run_id=r.id
                 WHERE p.workflow_type=?
                """.formatted(runs)).param(flow).query((rs, n) -> new Item(flow, rs.getString("state"),
                        rs.getString("version"), rs.getString("run_id"), rs.getString("status"),
                        rs.getString("reason_code"), rs.getObject("request_date", java.time.LocalDate.class),
                        rs.getObject("raw_row_count", Integer.class), null, rs.getObject("total_count", Integer.class),
                        rs.getObject("processed", Integer.class), rs.getObject("failed_count", Integer.class))).single();
        if (item.runId() == null) return item;
        return new Item(flow, item.state(), item.version(), item.runId(), item.runStatus(), item.reasonCode(),
                item.requestDate(), item.rawRowCount(), documents.captured(flow, Long.parseLong(item.runId())),
                item.totalCount(), item.processedCount(), item.failedCount());
    }

    /** The run and this terminal transition share a commit. Never adopt an ordinary run. */
    public static void finish(JdbcClient db, boolean issue, Long id, boolean interrupted, LocalDateTime now) {
        String runs = issue ? "t_oa_sync_run" : "t_presales_oa_sync_run";
        String key = issue ? "issue_run_id" : "support_run_id";
        // Daily completion must not scan or lock unrelated initialization rows. In particular,
        // another flow may be starting while the review source guard is held by this terminal write.
        var query = db.sql("""
                SELECT b.workflow_type,b.run_id,r.status,r.batch_error LIKE '%%已手动停止同步%%' stopped
                  FROM t_oa_field_batch b JOIN %s r ON r.id=b.%s
                 WHERE b.origin='INITIAL' AND r.finished_at IS NOT NULL
                """.formatted(runs, key) + (id == null
                ? " AND EXISTS (SELECT 1 FROM t_oa_field_init i WHERE i.workflow_type=b.workflow_type"
                    + " AND i.state='RUNNING' AND i.last_run_id=b.run_id)"
                : " AND b." + key + "=?"));
        record Terminal(String flow, long run, String status, boolean stopped) {}
        var results = (id == null ? query : query.param(id)).query((rs,n) ->
                new Terminal(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getBoolean(4))).list();
        for (var result : results) {
            boolean success = "SUCCEEDED".equals(result.status());
            String reason = success ? null : interrupted ? "INTERRUPTED" : result.stopped() ? "STOPPED"
                    : "PARTIAL_FAILED".equals(result.status()) ? "PARTIAL_FAILED" : "FAILED";
            db.sql("""
                    UPDATE t_oa_field_init SET state=?,version=version+1,updated_at=?,reason_code=?
                     WHERE workflow_type=? AND state='RUNNING' AND last_run_id=?
                    """).params(success ? "SUCCEEDED" : "RETRYABLE", now, reason, result.flow(), result.run()).update();
        }
    }
}
