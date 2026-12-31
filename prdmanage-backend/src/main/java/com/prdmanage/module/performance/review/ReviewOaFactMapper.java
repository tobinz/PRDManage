package com.prdmanage.module.performance.review;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.prdmanage.common.BusinessClock;
import com.prdmanage.common.OaExpectedDate;
import com.prdmanage.module.access.ObjectScopePolicy.SqlScope;
import com.prdmanage.module.performance.review.ReviewOaEvidenceResolver.Observation;
import com.prdmanage.module.performance.review.ReviewOaEvidenceResolver.Prior;
import com.prdmanage.module.performance.review.ReviewOaEvidenceResolver.Result;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class ReviewOaFactMapper {
    private final JdbcClient db;
    private final BusinessClock clock;

    public ReviewOaFactMapper(JdbcClient db, BusinessClock clock) {
        this.db = db;
        this.clock = clock;
    }

    private record Previous(long id, long run, String digest) {}

    @Transactional(propagation=Propagation.MANDATORY)
    public void observe(String type, String key, long sourceId, long run, ArrayNode rows) {
        observe(type,key,sourceId,run,rows,null);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void observe(String type, String key, long sourceId, long run, ArrayNode rows,OaExpectedDate expected) {
        var owners = db.sql("BSCM04".equals(type)
                ? "SELECT user_id FROM t_issue_participant WHERE issue_id=? AND role='OWNER' ORDER BY user_id"
                : "SELECT user_id FROM t_presales_support_participant WHERE support_id=? AND role='OWNER' ORDER BY user_id")
                .param(sourceId).query(Long.class).list();
        observeSnapshot(type,key,sourceId,run,rows,owners,expected);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void observeSnapshot(String type,String key,long sourceId,long run,ArrayNode rows,List<Long> owners) {
        observeSnapshot(type,key,sourceId,run,rows,owners,null);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    void observeSnapshot(String type,String key,long sourceId,long run,ArrayNode rows,List<Long> owners,
                         OaExpectedDate supplied) {
        var last = db.sql("""
            SELECT f.id,o.run_id,f.digest FROM t_review_observation o JOIN t_review_oa_fact f ON f.id=o.fact_id
            WHERE o.workflow_type=? AND o.danh=? ORDER BY o.run_id DESC LIMIT 1 FOR UPDATE
            """).params(type,key).query((rs,n)->new Previous(rs.getLong(1),rs.getLong(2),rs.getString(3)))
                .optional().orElse(null);
        if (last!=null && last.run()>=run) return;
        OaExpectedDate expected=ReviewOaEvidence.expectedWorkflow(type)
                ? (supplied==null ? OaExpectedDate.resolve(rows,null) : supplied) : null;
        String state=expected==null ? null : expected.state();
        var fact = ReviewOaEvidence.observation(type,rows,expected);
        String title = ReviewOaEvidence.title(type,key,rows);
        String digest = fact.digest(sourceId,owners,title,state);
        // Distinguish a strictly parsed 05D from pre-008 facts that collapsed two aliases.
        // Preserve the full SHA-256 value within the existing 64-character storage.
        if ("SER01".equals(type) && "WORKING".equals(fact.quality()))
            digest="008:"+Base64.getUrlEncoder().withoutPadding().encodeToString(HexFormat.of().parseHex(digest));
        long id;
        if (last!=null && last.digest().equals(digest)) id = last.id();
        else {
            var holder = new GeneratedKeyHolder();
            var completed = fact.completedAt()==null ? null : LocalDateTime.ofInstant(fact.completedAt(),ZoneOffset.UTC);
            db.sql("""
                INSERT INTO t_review_oa_fact(workflow_type,danh,source_id,run_id,observed_at,node_name,
                    applied_on,plan_on,completed_at,completion_field,digest,quality,owner_ids,source_title,expected_state)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """).params(type,key,sourceId,run,clock.utcDateTime(),fact.node(),fact.appliedOn(),fact.planOn(),
                        completed,fact.completionField(),digest,fact.quality(),owners.toString(),title,state).update(holder);
            id = Objects.requireNonNull(holder.getKey()).longValue();
        }
        db.sql("INSERT INTO t_review_observation(workflow_type,run_id,danh,fact_id) VALUES(?,?,?,?)")
                .params(type,run,key,id).update();
    }

    static final String LATEST = """
        WITH batches AS (
            SELECT _utf8mb4'BSCM04' COLLATE utf8mb4_bin AS flow,id FROM t_oa_sync_run WHERE status='SUCCEEDED' AND finished_at<?
            UNION ALL
            SELECT CONVERT(workflow_type USING utf8mb4) COLLATE utf8mb4_bin,id
            FROM t_presales_oa_sync_run WHERE status='SUCCEEDED' AND finished_at<?
        ), latest AS (
            SELECT o.workflow_type,o.danh,MAX(o.run_id) AS run_id FROM t_review_observation o
            JOIN batches b ON o.workflow_type=b.flow AND o.run_id=b.id GROUP BY o.workflow_type,o.danh
        )
        SELECT f.*,l.run_id AS latest_run FROM latest l
        JOIN t_review_observation o USING (workflow_type,danh,run_id)
        JOIN t_review_oa_fact f ON f.id=o.fact_id
        """;

    static LocalDateTime limit(LocalDate cutoff) {
        return cutoff.plusDays(1).atStartOfDay(BusinessClock.BUSINESS_ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    record NodeObservation(long run, long objectId, String node, String quality, Set<Long> owners) {}

    // Same cutoff and selection as LATEST, restricted to one document. A reused fact's
    // creation run may differ from the observation that the current calculation uses.
    Optional<NodeObservation> latestNode(String type, String key, LocalDate cutoff) {
        String runJoin = "BSCM04".equals(type)
                ? "JOIN t_oa_sync_run r ON r.id=o.run_id"
                : "JOIN t_presales_oa_sync_run r ON r.id=o.run_id AND r.workflow_type=o.workflow_type";
        return db.sql("""
                SELECT o.run_id, f.source_id, f.node_name, f.quality, f.owner_ids
                FROM t_review_observation o
                %s
                JOIN t_review_oa_fact f ON f.id=o.fact_id
                WHERE o.workflow_type=? AND o.danh=? AND r.status='SUCCEEDED' AND r.finished_at<?
                ORDER BY o.run_id DESC LIMIT 1
                """.formatted(runJoin)).params(type,key,limit(cutoff))
                .query((rs,n) -> new NodeObservation(rs.getLong("run_id"),rs.getLong("source_id"),
                        rs.getString("node_name"),rs.getString("quality"),owners(rs.getString("owner_ids"))))
                .optional();
    }

    Set<Long> observationOwners(String type, String key, long objectId, long run) {
        return db.sql("""
                SELECT f.owner_ids FROM t_review_observation o JOIN t_review_oa_fact f ON f.id=o.fact_id
                WHERE o.workflow_type=? AND o.danh=? AND o.run_id=? AND f.source_id=?
                """).params(type,key,run,objectId).query((rs,n) -> owners(rs.getString(1)))
                .optional().orElse(Set.of());
    }

    boolean includesOwners(Set<Long> owners, SqlScope scope) {
        if (owners.isEmpty()) return false;
        return db.sql("SELECT COUNT(*) FROM t_user u WHERE u.id IN (:ownerIds) AND (" + scope.predicate() + ")")
                .param("ownerIds", owners).params(scope.parameters()).query(Integer.class).single() == owners.size();
    }

    public List<ReviewTaskSelection.Task> load(LocalDate cutoff) {
        return load(cutoff,false);
    }

    public List<ReviewTaskSelection.Task> load008(LocalDate cutoff) {
        return resolved(cutoff,null).stream().map(Result::task).toList();
    }

    Map<String,String> observed008(String type,LocalDate cutoff) {
        var values=new TreeMap<String,String>();
        for (var result:resolved(cutoff,type)) {
            var task=result.task();
            if (!"EXCLUDED".equals(task.state())) values.put(task.sourceKey(),result.quality());
        }
        return values;
    }

    // A fact may predate its observation. Never associate a source row by fact.run_id alone.
    // Read the current revision and the proof chain in the same database snapshot.
    private static final String ALIGNED = """
        WITH observed_counts AS (
            SELECT workflow_type,run_id,COUNT(*) AS seen FROM t_review_observation
            WHERE workflow_type IN ('SER01','SER02') GROUP BY workflow_type,run_id
        )
        SELECT f.*,i.id AS prior_id,i.completed_on AS pinned_date,i.reason AS pinned_reason,
            (r.raw_row_count=r.total_count AND r.total_count=cnt.seen AND r.failed_count=0)
                AS single_row_batch,
               CASE WHEN i.id IS NULL AND s.support_id IS NOT NULL
                   AND r.failed_count=0 AND r.total_count=r.created_count+r.updated_count+r.unchanged_count
                   AND r.total_count=cnt.seen
                   AND s.synced_at<=r.finished_at AND f.observed_at BETWEEN creation.started_at AND creation.finished_at
                   AND creation.status='SUCCEEDED' AND creation.id<=f.latest_run
                   AND EXISTS (SELECT 1 FROM t_review_observation origin
                         JOIN t_presales_oa_sync_run h ON h.id=origin.run_id AND h.workflow_type=origin.workflow_type
                         JOIN t_review_oa_fact old ON old.id=origin.fact_id
                         WHERE origin.workflow_type=f.workflow_type AND origin.danh=f.danh
                           AND origin.run_id<=f.latest_run AND old.source_id=f.source_id AND h.status='SUCCEEDED'
                           AND s.synced_at BETWEEN h.started_at AND h.finished_at)
                   AND NOT EXISTS (SELECT 1 FROM t_review_observation later
                         WHERE later.workflow_type=f.workflow_type AND later.danh=f.danh AND later.run_id>f.latest_run)
                   AND NOT EXISTS (SELECT 1 FROM t_presales_oa_sync_run other
                         LEFT JOIN observed_counts later_count ON later_count.workflow_type=other.workflow_type
                             AND later_count.run_id=other.id
                         WHERE other.workflow_type=f.workflow_type AND other.id<>r.id
                           AND (other.id<r.id AND (other.finished_at IS NULL OR other.finished_at>r.started_at)
                             OR other.id>r.id AND (other.started_at<r.finished_at OR other.finished_at IS NULL
                                OR other.status<>'SUCCEEDED' OR other.total_count IS NULL
                                OR other.total_count<>COALESCE(later_count.seen,0))))
                   AND NOT EXISTS (SELECT 1 FROM t_review_write_request w WHERE w.action='OA_BACKFILL'
                         AND w.target_key IN (CONCAT(f.workflow_type,'/',f.latest_run),CONCAT(f.workflow_type,'/',f.run_id))
                         AND w.state='SUCCEEDED' AND w.result_ref->>'$.inserted'>0)
                 THEN s.raw_rows END AS proof
        FROM (
        """ + LATEST + """
        ) f
        LEFT JOIN t_review_period p ON p.month=? AND p.rule_version='3'
             AND p.source_watermarks->>'$.oaNodePolicy'='008'
             AND p.source_watermarks->>'$.oaNodePolicyFromRevision' REGEXP '^[1-9][0-9]{0,18}$'
             AND CAST(p.source_watermarks->>'$.oaNodePolicyFromRevision' AS UNSIGNED)<=p.revision
        LEFT JOIN t_review_input i ON i.month=p.month AND i.revision=p.revision
             AND i.source_type=f.workflow_type AND i.source_key COLLATE utf8mb4_bin=f.danh
             AND i.fact_id=f.id AND i.source_version=CAST(f.latest_run AS CHAR)
        LEFT JOIN t_presales_oa_source s ON s.support_id=CASE WHEN i.id IS NULL AND (
               f.workflow_type='SER01' AND f.quality='WORKING'
               OR f.quality='UNASSIGNED' AND f.completed_at IS NULL AND (
                    f.workflow_type='SER01' AND f.node_name LIKE '%05E%'
                    OR f.workflow_type='SER02' AND f.node_name LIKE '%00%'))
             THEN f.source_id END
             AND s.danh=f.danh AND s.workflow_type=f.workflow_type
        LEFT JOIN t_presales_oa_sync_run r ON r.id=f.latest_run AND r.workflow_type=f.workflow_type
        LEFT JOIN observed_counts cnt ON cnt.workflow_type=f.workflow_type AND cnt.run_id=r.id
        LEFT JOIN t_presales_oa_sync_run creation ON s.support_id IS NOT NULL AND creation.id=f.run_id AND creation.workflow_type=f.workflow_type
        """;

    private List<Result> resolved(LocalDate cutoff,String type) {
        var upper=limit(cutoff);
        var query=db.sql(type==null?ALIGNED:ALIGNED+" WHERE f.workflow_type=?")
                .params(upper,upper,cutoff.withDayOfMonth(1));
        if (type!=null) query.param(type);
        return query.query((rs,n)->{
            LocalDateTime completed=rs.getObject("completed_at",LocalDateTime.class);
            var title=rs.getString("source_title");
            var fact=new Observation(rs.getString("workflow_type"),rs.getString("danh"),rs.getLong("id"),
                    rs.getLong("latest_run"),rs.getString("node_name"),rs.getString("quality"),
                    rs.getString("completion_field"),completed==null ? null : ReviewOaEvidence.day(completed.toInstant(ZoneOffset.UTC)),
                    rs.getString("expected_state"),rs.getObject("plan_on",LocalDate.class),
                    title==null?"来源未提供标题":title,owners(rs.getString("owner_ids")));
            var prior=rs.getObject("prior_id")==null ? null
                    : new Prior(rs.getObject("pinned_date",LocalDate.class),rs.getString("pinned_reason"));
            boolean strict=rs.getString("digest").startsWith("008:");
            return ReviewOaEvidenceResolver.resolve(fact,cutoff,prior,rs.getString("proof"),
                    strict,rs.getBoolean("single_row_batch"));
        }).list();
    }

    private static Set<Long> owners(String array) {
        var owners=new LinkedHashSet<Long>();
        for (String token:array.substring(1,array.length()-1).split(",")) {
            if (!token.isBlank()) owners.add(Long.valueOf(token.strip()));
        }
        return owners;
    }

    List<ReviewTaskSelection.Task> load(LocalDate cutoff,boolean expectedDates) {
        return load(cutoff,expectedDates,false);
    }

    List<ReviewTaskSelection.Task> load(LocalDate cutoff,boolean expectedDates,boolean includeMissingPlan) {
        var until = limit(cutoff);
        return db.sql(LATEST).params(until,until).query((rs,n)->{
            var owners=owners(rs.getString("owner_ids"));
            var completed = rs.getObject("completed_at",LocalDateTime.class);
            String type = rs.getString("workflow_type");
            String quality = ReviewOaEvidence.effectiveQuality(type,rs.getString("node_name"),rs.getString("quality"));
            String title = rs.getString("source_title");
            LocalDate plan=rs.getObject("plan_on",LocalDate.class);
            boolean byExpected=expectedDates && ReviewOaEvidence.expectedWorkflow(type);
            String basis=rs.getString("expected_state");
            if (byExpected && basis==null) plan=null;
            else if (!byExpected && basis!=null && ReviewOaEvidence.expectedWorkflow(type))
                plan=ReviewOaEvidence.legacyPlan(rs.getObject("applied_on",LocalDate.class));
            return ReviewTaskSelection.classify(type,rs.getString("danh"),
                    rs.getLong("id"),rs.getString("latest_run"),title==null ? "来源未提供标题" : title,
                    plan,
                    completed==null ? null : ReviewOaEvidence.day(completed.toInstant(ZoneOffset.UTC)),
                    quality,owners,cutoff,byExpected,"INVALID".equals(basis),includeMissingPlan);
        }).list();
    }
}
