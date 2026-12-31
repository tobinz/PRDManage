package com.prdmanage.module.integration;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Checked under the existing terminal transaction. Business result counters include replays. */
public final class OaFieldReconciliation {
    private OaFieldReconciliation() {}

    private record Receipt(String flow, Integer raw, boolean received, String batchError, int failed,
                           String stage, Integer total, int successful, boolean running) {}
    private record Failure(String stage, String numbers) {}
    private record Line(int sourceLine, int detailNo) {}
    public record Check(boolean consistent, int unprocessed) {}
    private static final Check OK = new Check(true, 0);
    private static final Check INVALID = new Check(false, 0);

    public static Check check(JdbcClient db, ObjectMapper json, boolean issue, long id, String error) {
        String runs = issue ? "t_oa_sync_run" : "t_presales_oa_sync_run";
        String foreign = issue ? "issue_run_id" : "support_run_id";
        var receipt = db.sql("""
                SELECT b.workflow_type,r.raw_row_count,b.received_at IS NOT NULL,r.batch_error,r.failed_count,
                       r.stage,r.total_count,r.created_count+r.updated_count+r.unchanged_count,r.status='RUNNING'
                  FROM %s r JOIN t_oa_field_batch b ON b.%s=r.id
                 WHERE r.id=? AND r.finished_at IS NULL FOR UPDATE
                """.formatted(runs, foreign)).param(id).query((rs,n) -> new Receipt(rs.getString(1),
                        rs.getObject(2, Integer.class), rs.getBoolean(3), rs.getString(4), rs.getInt(5),
                        rs.getString(6), rs.getObject(7, Integer.class), rs.getInt(8), rs.getBoolean(9)))
                .optional().orElse(null);
        if (receipt == null) return OK; // No V39 receipt on an old run. Do not reconstruct it.
        if (!receipt.received() || receipt.raw() == null) {
            // An unsuccessful request without a valid response has no row universe to reconcile.
            return !receipt.received() && receipt.raw() == null && receipt.total() == null
                    && (error != null || receipt.batchError() != null) ? OK : INVALID;
        }
        String flow = receipt.flow();
        String table = OaFieldCatalog.table(flow);
        if (db.sql("""
                SELECT 1 FROM t_oa_field_document h LEFT JOIN %s d USING (workflow_type,run_id,danh_key)
                 WHERE h.workflow_type=? AND h.run_id=? GROUP BY h.danh_key,h.row_count
                HAVING COUNT(d.source_line)<>h.row_count OR MAX(d.detail_no)<>h.row_count LIMIT 1
                """.formatted(table)).params(flow,id).query(Integer.class).optional().isPresent()) return INVALID;
        if (!variantsValid(db, flow, id, table)) return INVALID;
        var committed = db.sql("SELECT source_line,detail_no FROM " + table + " WHERE workflow_type=? AND run_id=?")
                .params(flow,id).query(Line.class).list();
        String failureTable = issue ? "t_oa_sync_failure" : "t_presales_oa_sync_failure";
        var failures = db.sql("SELECT stage,row_numbers AS numbers FROM " + failureTable + " WHERE run_id=?")
                .param(id).query(Failure.class).list();
        return checkLines(json, receipt, committed, failures, error);
    }

    private static Check checkLines(ObjectMapper json, Receipt receipt, List<Line> committed,
                                    List<Failure> failures, String error) {
        if (failures.size() != receipt.failed()) return INVALID;
        Set<Integer> seen = new HashSet<>();
        int lastStart = 0;
        int documents = 0;
        for (var line : committed) {
            int n = line.sourceLine();
            if (n < 1 || n > receipt.raw() || !seen.add(n)) return INVALID;
            if (line.detailNo() == 1) {
                documents++;
                lastStart = Math.max(lastStart, n);
            }
        }
        for (var f : failures) {
            if ("REPLAY".equals(f.stage())) continue;
            try {
                var lines = json.readTree(f.numbers());
                if (!lines.isArray() || lines.isEmpty()) return INVALID;
                int first = Integer.MAX_VALUE;
                for (var line : lines) {
                    int n = line.asInt();
                    if (!line.isInt() || n < 1 || n > receipt.raw() || !seen.add(n)) return INVALID;
                    first = Math.min(first, n);
                }
                lastStart = Math.max(lastStart, first);
            } catch (JsonProcessingException malformed) {
                return INVALID;
            }
        }
        int missing = receipt.raw() - seen.size();
        if (missing == 0) return OK;
        boolean interrupted = "同步已中断".equals(error) || "服务重启，同步中断".equals(error)
                || receipt.batchError() != null && receipt.batchError().endsWith(" 已手动停止同步");
        if (!interrupted || !receipt.running()) return INVALID;
        if ("FETCHING".equals(receipt.stage())) {
            return seen.isEmpty() && receipt.total() == null && receipt.successful() == 0 && failures.isEmpty()
                    ? new Check(true, missing) : INVALID;
        }
        // Replay starts only after every real item. No gap there can be a stopped real item.
        if (!"APPLYING".equals(receipt.stage()) || receipt.total() == null || receipt.successful() != documents
                || failures.stream().anyMatch(f -> "REPLAY".equals(f.stage()))) return INVALID;
        int remaining = receipt.total() - documents - receipt.failed();
        if (remaining < 1 || remaining > missing) return INVALID;
        // Both workers process whole groups by first occurrence, including interleaved rows.
        for (int n = 1; n < lastStart; n++) if (!seen.contains(n)) return INVALID;
        return new Check(true, missing);
    }

    private static boolean variantsValid(JdbcClient db, String flow, long id, String table) {
        var fields = OaFieldCatalog.fields(flow);
        String kinds = fields.stream()
                .map(f -> "WHEN '" + f.column() + "' THEN d." + f.column() + "_kind")
                .collect(Collectors.joining(" "));
        String values = fields.stream()
                .map(f -> "WHEN '" + f.column() + "' THEN d." + f.column())
                .collect(Collectors.joining(" "));
        // Compare against the first occurrence byte-for-byte, including trailing spaces, nulls and
        // numeric lexemes. Group only by the short field key, never a truncated LONGTEXT value.
        if (db.sql("""
                SELECT 1 FROM (
                    SELECT v.source_line,v.field_key,v.original_key,v.occurrence_no,v.value_kind,v.value_text,
                           CASE v.field_key %s END AS main_kind, CASE v.field_key %s END AS main_value,
                           v.value_kind<>ref.value_kind OR
                             NOT (CAST(v.value_text AS BINARY) <=> CAST(ref.value_text AS BINARY)) AS variant_diff
                    FROM t_oa_field_variant v LEFT JOIN %s d USING(workflow_type,run_id,danh_key,source_line)
                    LEFT JOIN t_oa_field_variant ref ON ref.workflow_type=v.workflow_type AND ref.run_id=v.run_id
                        AND ref.source_line=v.source_line AND ref.field_key=v.field_key AND ref.occurrence_no=1
                    WHERE v.workflow_type=? AND v.run_id=?
                ) evidence
                 GROUP BY source_line,field_key
                HAVING COUNT(*)<2 OR MAX(occurrence_no)<>COUNT(*) OR COUNT(main_kind)<>COUNT(*)
                    OR COUNT(DISTINCT original_key)<>COUNT(*)
                    OR IF(MAX(variant_diff), MIN(main_kind='CONFLICT'),
                          MIN(main_kind=value_kind AND (CAST(main_value AS BINARY) <=> CAST(value_text AS BINARY))))=0
                 LIMIT 1
                """.formatted(kinds,values,table)).params(flow,id).query(Integer.class).optional().isPresent()) return false;
        String orphan = fields.stream().map(f -> "(d." + f.column()
                + "_kind='CONFLICT' AND NOT EXISTS(SELECT 1 FROM t_oa_field_variant v"
                + " WHERE v.workflow_type=d.workflow_type AND v.run_id=d.run_id AND v.source_line=d.source_line"
                + " AND v.field_key='" + f.column() + "'))").collect(Collectors.joining(" OR "));
        return db.sql("SELECT 1 FROM " + table + " d WHERE d.workflow_type=? AND d.run_id=? AND (" + orphan + ") LIMIT 1")
                .params(flow,id).query(Integer.class).optional().isEmpty();
    }
}
