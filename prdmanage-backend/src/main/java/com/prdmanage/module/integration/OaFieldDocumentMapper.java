package com.prdmanage.module.integration;

import com.prdmanage.common.BusinessClock;
import com.prdmanage.module.integration.OaFieldRow.*;
import com.prdmanage.module.system.SystemChecks.Page;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Table and column identifiers come exclusively from the fixed workbook catalog. */
@Repository
class OaFieldDocumentMapper {
    private final JdbcTemplate db;
    private final BusinessClock clock;

    OaFieldDocumentMapper(JdbcTemplate db, BusinessClock clock) {
        this.db = db;
        this.clock = clock;
    }

    private static boolean issue(String flow) {
        OaFieldCatalog.fields(flow);
        return "BSCM04".equals(flow);
    }

    String source(String flow, long id) {
        List<String> keys = issue(flow)
                ? db.queryForList("SELECT danh FROM t_issue_oa_source WHERE issue_id=?", String.class, id)
                : db.queryForList("SELECT danh FROM t_presales_oa_source WHERE support_id=? AND workflow_type=?",
                        String.class, id, flow);
        return keys.isEmpty() ? null : keys.getFirst();
    }

    private static String run(String flow) {
        return issue(flow) ? "t_oa_sync_run" : "t_presales_oa_sync_run";
    }

    private static String objectKey(String flow) {
        return issue(flow) ? "issue_id" : "support_id";
    }

    private static String history(String flow) {
        return """
                FROM t_oa_field_document d
                  JOIN t_oa_field_batch b USING (workflow_type,run_id)
                  JOIN %s r ON r.id=b.run_id
                WHERE d.workflow_type=? AND d.danh_key=? AND d.%s=? AND r.finished_at IS NOT NULL
                """.formatted(run(flow), objectKey(flow));
    }

    OaFieldViews.Batches batches(String flow, String danh, long id, Page page) {
        String from = history(flow);
        int count = db.queryForObject("SELECT COUNT(*) " + from, Integer.class, flow, danh, id);
        var list = db.query("SELECT d.run_id,b.origin,b.request_date,r.status,r.finished_at,d.row_count " + from
                        + " ORDER BY d.run_id DESC LIMIT ? OFFSET ?",
                (rs, n) -> new OaFieldViews.Batch(flow, rs.getString(1), rs.getString(2),
                        rs.getObject(3, java.time.LocalDate.class), rs.getDate(3) != null, rs.getString(4),
                        rs.getObject(5, java.time.LocalDateTime.class), rs.getInt(6)),
                flow, danh, id, page.size(), page.offset());
        return new OaFieldViews.Batches(list, count, page.number(), page.size(),
                count == 0 ? "仅留存新版新建批次，旧批次未采集，不补造历史记录" : null);
    }

    int size(String flow, String danh, long id, long run) {
        return db.queryForObject("SELECT COALESCE(MAX(d.row_count),0) " + history(flow) + " AND d.run_id=?",
                Integer.class, flow, danh, id, run);
    }

    boolean exists(String flow, long run, String danh) {
        return db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM t_oa_field_document WHERE workflow_type=? AND run_id=? AND danh_key=?)
                """, Boolean.class, flow, run, danh);
    }

    void requireActive(String flow, long run, String danh, boolean locked) {
        String suffix = locked ? " FOR UPDATE" : "";
        var active = db.queryForList("""
                SELECT 1 FROM %s r JOIN t_oa_field_batch b ON b.run_id=r.id
                WHERE b.workflow_type=? AND b.run_id=? AND b.received_at IS NOT NULL
                  AND r.status='RUNNING' AND r.stage='APPLYING' AND r.finished_at IS NULL AND r.batch_error IS NULL
                """.formatted(run(flow)) + suffix, Integer.class, flow, run);
        if (active.isEmpty() || !db.queryForList("""
                SELECT 1 FROM t_oa_field_document WHERE workflow_type=? AND danh_key=? AND run_id>? LIMIT 1
                """ + suffix, Integer.class, flow, danh, run).isEmpty()) {
            throw new OaFieldCaptureService.ExpiredBatch();
        }
    }

    void insert(String flow, long run, String danh, long id, List<Line> lines) {
        db.update("INSERT INTO t_oa_field_document(workflow_type,run_id,danh_key," + objectKey(flow)
                        + ",row_count,captured_at) VALUES (?,?,?,?,?,?)", flow, run, danh, id, lines.size(), clock.utcDateTime());
        var fields = OaFieldCatalog.fields(flow);
        String names = fields.stream().map(f -> f.column()+","+f.column()+"_kind").collect(Collectors.joining(","));
        String insert = "INSERT INTO " + OaFieldCatalog.table(flow)
                + " (workflow_type,run_id,danh_key,source_line,detail_no," + names + ") VALUES (?,?,?,?,?"
                + ",?,?".repeat(fields.size()) + ")";
        var variants = new ArrayList<Object[]>();
        db.batchUpdate(insert, lines, 100, (ps, line) -> {
            var row = line.row();
            ps.setString(1, flow);
            ps.setLong(2, run);
            ps.setString(3, danh);
            ps.setInt(4, row.sourceLine());
            ps.setInt(5, line.detailNo());
            int i = 5;
            for (var field : fields) {
                var value = row.values().get(field.column());
                ps.setString(++i, value.text());
                ps.setString(++i, value.kind().name());
                for (var v : value.variants()) {
                    variants.add(new Object[]{flow, run, danh, row.sourceLine(), field.column(),
                            v.occurrenceNo(), v.originalKey(), v.kind().name(), v.text()});
                }
            }
        });
        if (!variants.isEmpty()) db.batchUpdate("""
                INSERT INTO t_oa_field_variant(workflow_type,run_id,danh_key,source_line,field_key,
                    occurrence_no,original_key,value_kind,value_text) VALUES (?,?,?,?,?,?,?,?,?)
                """, variants);
    }

    List<Line> lines(String flow, long run, String danh, long offset, int size) {
        var fields = OaFieldCatalog.fields(flow);
        String table = OaFieldCatalog.table(flow);
        Map<Integer, Map<String,List<Variant>>> extra = new HashMap<>();
        db.query("""
                SELECT v.source_line,v.field_key,v.original_key,v.occurrence_no,v.value_kind,v.value_text
                FROM %s d JOIN t_oa_field_variant v USING(workflow_type,run_id,danh_key,source_line)
                WHERE d.workflow_type=? AND d.run_id=? AND d.danh_key=? AND d.detail_no>? AND d.detail_no<=?
                ORDER BY v.source_line,v.field_key,v.occurrence_no
                """.formatted(table), rs -> {
            extra.computeIfAbsent(rs.getInt(1), k -> new HashMap<>())
                    .computeIfAbsent(rs.getString(2), k -> new ArrayList<>())
                    .add(new Variant(rs.getString(3), rs.getInt(4), Kind.valueOf(rs.getString(5)), rs.getString(6)));
        }, flow, run, danh, offset, offset + size);
        return db.query("SELECT * FROM " + table
                + " WHERE workflow_type=? AND run_id=? AND danh_key=? ORDER BY detail_no LIMIT ? OFFSET ?", (rs,n) -> {
            int sourceLine = rs.getInt("source_line");
            var values = new HashMap<String,Value>();
            for (var f : fields) {
                String key = f.column();
                values.put(key, new Value(Kind.valueOf(rs.getString(key + "_kind")), rs.getString(key),
                        extra.getOrDefault(sourceLine, Map.of()).getOrDefault(key, List.of())));
            }
            return new Line(rs.getInt("detail_no"), new OaFieldRow(sourceLine, values, false));
        }, flow, run, danh, size, offset);
    }

    int captured(String flow, long run) {
        return db.queryForObject("SELECT COUNT(*) FROM " + OaFieldCatalog.table(flow)
                + " WHERE workflow_type=? AND run_id=?", Integer.class, flow, run);
    }
}
