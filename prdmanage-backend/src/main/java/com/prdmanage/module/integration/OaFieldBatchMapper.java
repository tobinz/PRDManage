package com.prdmanage.module.integration;

import com.prdmanage.common.BusinessClock;
import java.time.LocalDate;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The run owns its capture. Identical run IDs in the two run tables are unrelated. */
public final class OaFieldBatchMapper {
    private static final Set<String> ORIGINS = Set.of("MANUAL", "SCHEDULED", "INITIAL");
    private final JdbcClient jdbc;
    private final BusinessClock clock;

    public OaFieldBatchMapper(JdbcClient jdbc, BusinessClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Called in the transaction that inserted the queued run, before handing it to the worker. */
    public void create(String flow, long run, String origin, String startDate) {
        OaFieldCatalog.fields(flow);
        if (origin == null || !ORIGINS.contains(origin) || ("INITIAL".equals(origin) && startDate != null)) {
            throw new IllegalArgumentException("OA 批次来源或日期不正确");
        }
        boolean issue = "BSCM04".equals(flow);
        LocalDate date = startDate == null ? null : LocalDate.parse(startDate);
        int inserted = jdbc.sql("""
                INSERT INTO t_oa_field_batch
                    (workflow_type,run_id,issue_run_id,support_run_id,origin,request_date)
                SELECT ?, r.id, %s, ?, ?
                FROM %s r
                WHERE r.id=? AND r.status='QUEUED' AND r.finished_at IS NULL AND r.batch_error IS NULL
                  AND r.config_snapshot->>'$.workflowType'=? %s
                  AND (CASE WHEN JSON_TYPE(r.config_snapshot->'$.startDate')='NULL' THEN NULL
                            ELSE r.config_snapshot->>'$.startDate' END) <=> ?
                """.formatted(issue ? "r.id,NULL" : "NULL,r.id",
                        issue ? "t_oa_sync_run" : "t_presales_oa_sync_run",
                        issue ? "" : "AND r.workflow_type=r.config_snapshot->>'$.workflowType'"))
                .params(flow, origin, date, run, flow, startDate).update();
        if (inserted != 1) throw new IllegalStateException("OA 批次与运行快照不一致");
    }

    public void dispatch(String flow, long run) {
        String source = source(flow);
        int changed = jdbc.sql("UPDATE " + source + " SET b.dispatch_at=? " + ACTIVE
                + " AND b.dispatch_at IS NULL").params(clock.utcDateTime(), flow, run).update();
        if (changed == 0) {
            requireRecorded(source, flow, run, null);
        }
    }

    /** Both markers must survive cancellation during grouping, even for an empty array. */
    public void received(String flow, long run, int rawCount) {
        if (rawCount < 0) throw new IllegalArgumentException("OA 实收行数不能为负");
        String source = source(flow);
        int changed = jdbc.sql("UPDATE " + source + " SET b.received_at=?,r.raw_row_count=? " + ACTIVE
                + " AND b.dispatch_at IS NOT NULL AND b.received_at IS NULL AND r.raw_row_count IS NULL")
                .params(clock.utcDateTime(), rawCount, flow, run).update();
        if (changed == 0) {
            requireRecorded(source, flow, run, rawCount);
        }
    }

    private static final String ACTIVE = """
            WHERE b.workflow_type=? AND b.run_id=? AND r.status='RUNNING' AND r.stage='FETCHING'
              AND r.finished_at IS NULL AND r.batch_error IS NULL
            """;

    private static String source(String flow) {
        OaFieldCatalog.fields(flow);
        return "BSCM04".equals(flow)
                ? "t_oa_sync_run r JOIN t_oa_field_batch b ON b.issue_run_id=r.id"
                : "t_presales_oa_sync_run r JOIN t_oa_field_batch b ON b.support_run_id=r.id"
                  + " AND r.workflow_type=b.workflow_type";
    }

    private void requireRecorded(String source, String flow, long run, Integer count) {
        String sql = "SELECT 1 FROM " + source + " " + ACTIVE + " AND b.dispatch_at IS NOT NULL";
        var found = count == null
                ? jdbc.sql(sql).params(flow, run)
                : jdbc.sql(sql + " AND b.received_at IS NOT NULL AND r.raw_row_count=?").params(flow, run, count);
        if (found.query(Integer.class).optional().isEmpty()) {
            throw new IllegalStateException("OA 批次未处于拉取阶段或已记录不同的实收行数");
        }
    }
}
