package com.prdmanage.module.performance;

import com.prdmanage.module.performance.review.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@EnabledIfEnvironmentVariable(named="PRD_PERFORMANCE_IT",matches="true")
class ReviewSourceBoundaryTest {
    @Autowired JdbcClient db;
    @Autowired PlatformTransactionManager manager;
    @org.springframework.boot.test.mock.mockito.SpyBean ReviewInputService inputs;
    @Autowired ReviewOaFactMapper facts;
    @Autowired ReviewRefreshService refresh;
    @Autowired ReviewRefreshMapper attempts;
    @Autowired ReviewRefreshLogMapper logs;
    @Autowired ReviewPeriodMapper periods;
    private static final java.time.LocalDate MONTH=java.time.LocalDate.of(2025,10,1);
    @org.springframework.boot.test.context.TestConfiguration static class Time {
        @org.springframework.context.annotation.Bean @org.springframework.context.annotation.Primary
        com.prdmanage.common.BusinessClock testClock() {
            return new com.prdmanage.common.BusinessClock() {
                @Override public java.time.LocalDate businessDate() { return MONTH.plusDays(9); }
            };
        }
    }
    @DynamicPropertySource static void isolate(DynamicPropertyRegistry props) { PerformanceIntegrationTest.isolation(props); }

    private void observe(long run,int planDay) {
        ReviewSourceLock.lock(db);
        db.sql("""
            INSERT INTO t_presales_oa_sync_run(id,started_by,config_snapshot,status,stage,started_at,finished_at,total_count,raw_row_count)
            VALUES(?,1,'{}','SUCCEEDED','DONE','2025-10-09','2025-10-09',1,1)
            """).param(run).update();
        var rows=com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        rows.addObject().put("DANH","race-008").put("NODENAME","05D工程师处理（图书）")
                .put("YUJWCRQ",MONTH.withDayOfMonth(planDay).toString());
        facts.observeSnapshot("SER01","race-008",907331,run,rows,java.util.List.of(1L));
    }

    // Use independent commits, including the candidate transaction. An outer rollback-only
    // test transaction would hide the writer or retain the rejected candidate.
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"true,false","false,false","true,true","false,true"})
    void committedObservationDuringRefresh(boolean changed,boolean locked) throws Exception {
        var tx=new TransactionTemplate(manager);
        assertThat(db.sql("SELECT DATABASE()").query(String.class).single()).isEqualTo("prdmanage_performance_it");
        assertThat(db.sql("SELECT COUNT(*) FROM t_review_period").query(Integer.class).single()).isZero();
        assertThat(db.sql("SELECT COUNT(*) FROM t_review_assignment").query(Integer.class).single()).isZero();
        assertThat(db.sql("SELECT COUNT(*) FROM t_presales_oa_sync_run").query(Integer.class).single()).isZero();
        var before=periods.cutover();
        assertThat(before.active()).isFalse();
        tx.executeWithoutResult(s->{
            db.sql("UPDATE t_review_cutover SET activation_month=?,state='ACTIVE',archive_batch='race008',check_summary=JSON_OBJECT('ok',true) WHERE id=1")
                    .param(MONTH).update();
            db.sql("INSERT INTO t_review_assignment(user_id,effective_month,role_id,version,changed_by,changed_at) VALUES(1,?,-101,1,1,NOW())")
                    .param(MONTH).update();
            observe(907331,9);
        });
        try(var pool=Executors.newSingleThreadExecutor()) {
            assertThat(refresh.check()).isTrue();
            assertThat(ReviewEvaluationContext.uses008(periods.find(MONTH).orElseThrow(),1)).isTrue();
            if(changed) tx.executeWithoutResult(s->observe(907332,8));
            var n=new java.util.concurrent.atomic.AtomicInteger();
            var pending=new java.util.concurrent.atomic.AtomicReference<Future<?>>();
            var started=new CountDownLatch(1);
            org.mockito.Mockito.doAnswer(call->{
                var result=call.callRealMethod();
                if(n.incrementAndGet()==(changed?2:1)+(locked?1:0)) {
                    var task=pool.submit(()->tx.executeWithoutResult(s->{
                        started.countDown();
                        observe(907333,6);
                    }));
                    pending.set(task);
                    assertThat(started.await(5,TimeUnit.SECONDS)).isTrue();
                    if (locked) assertThatThrownBy(()->task.get(300,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                    else task.get(5,TimeUnit.SECONDS);
                }
                return result;
            }).when(inputs).load(org.mockito.Mockito.eq(MONTH.plusDays(9)),org.mockito.Mockito.any(ReviewEvaluationContext.class));
            assertThat(refresh.check()).isEqualTo(!locked || changed);
            pending.get().get(5,TimeUnit.SECONDS);
            int valid=locked && changed?2:1;
            var status=attempts.find(MONTH);
            assertThat(status.state()).isEqualTo(locked?"CURRENT":"WAITING");
            if (!locked) assertThat(status.reasonCode()).isEqualTo("INPUT_CHANGED");
            assertThat(status.attemptSeq()).isEqualTo(2);
            assertThat(status.publishedRevision()).isEqualTo(valid);
            assertThat(periods.find(MONTH).orElseThrow().revision()).isEqualTo(valid);
            assertThat(logs.recent(MONTH)).hasSize(valid);
            for(String table:java.util.List.of("sheet","input"))
                assertThat(db.sql("SELECT COUNT(*) FROM t_review_"+table+" WHERE month=? AND revision>?")
                        .params(MONTH,valid).query(Integer.class).single()).isZero();
            assertThat(refresh.check()).isTrue();
            assertThat(refresh.check()).isFalse();
            assertThat(attempts.find(MONTH).attemptSeq()).isEqualTo(4);
            assertThat(attempts.find(MONTH).publishedRevision()).isEqualTo(valid+1);
            assertThat(logs.recent(MONTH)).hasSize(valid+1).allSatisfy(log->assertThat(log.outcome()).isEqualTo("PUBLISHED"));
            assertThat(db.sql("""
                SELECT t.effective_deduction FROM t_review_task t JOIN t_review_input i ON i.id=t.input_id
                JOIN t_review_oa_fact f ON f.id=i.fact_id
                WHERE i.month=? AND i.revision=? AND i.source_key='race-008' AND i.overdue_days=4 AND f.run_id=907333
                """).params(MONTH,valid+1).query(java.math.BigDecimal.class).single()).isEqualByComparingTo("2");
        } finally {
            tx.executeWithoutResult(s->{
                for(String table:java.util.List.of("task","line","event"))
                    db.sql("DELETE d FROM t_review_"+table+" d JOIN t_review_sheet s ON s.id=d.sheet_id WHERE s.month=?").param(MONTH).update();
                db.sql("DELETE o FROM t_review_owner o JOIN t_review_input i ON i.id=o.input_id WHERE i.month=?").param(MONTH).update();
                for(String table:java.util.List.of("input","sheet","member","refresh_log","refresh","period"))
                    db.sql("DELETE FROM t_review_"+table+" WHERE month=?").param(MONTH).update();
                db.sql("DELETE FROM t_review_assignment WHERE user_id=1 AND effective_month=?").param(MONTH).update();
                db.sql("DELETE FROM t_review_observation WHERE danh='race-008'").update();
                db.sql("DELETE FROM t_review_oa_fact WHERE danh='race-008'").update();
                db.sql("DELETE FROM t_presales_oa_sync_run WHERE id BETWEEN 907331 AND 907333").update();
                db.sql("UPDATE t_review_cutover SET activation_month=?,state=?,archive_batch=?,check_summary=? WHERE id=1")
                    .params(before.activationMonth(),before.state(),before.archiveBatch(),before.checkSummary()).update();
            });
        }
    }

    @Test void staleCoverageCannotPublishAndFrozenRdChangesAreRecordedOnlyOnce() {
        var tx=new TransactionTemplate(manager);
        tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        var cutoff=java.time.LocalDate.of(2025,9,30);
        var before=inputs.load(cutoff).marks().toString();
        assertThat(db.sql("SELECT DATABASE()").query(String.class).single()).isEqualTo("prdmanage_performance_it");
        assertThat(db.sql("SELECT COUNT(*) FROM t_review_period WHERE month='2025-09-01'").query(Integer.class).single()).isZero();
        tx.executeWithoutResult(s->{
            ReviewSourceLock.lock(db);
            db.sql("INSERT INTO t_review_coverage VALUES('COM04',907321,?,'UNKNOWN',NULL,NULL,UTC_TIMESTAMP(3))").param(cutoff).update();
            db.sql("INSERT INTO t_review_period(month,cutoff_date,revision,state) VALUES('2025-09-01',?,1,'FROZEN')").param(cutoff).update();
            db.sql("""
                INSERT INTO t_review_input(month,revision,source_type,source_key,source_version,state,overdue_days,reason)
                VALUES ('2025-09-01',1,'RD_TASK','907321','1','INCLUDED',0,'fixture')
                """).update();
        });
        try {
            assertThatThrownBy(()->tx.executeWithoutResult(s->inputs.verify(cutoff,before)))
                .isInstanceOf(com.prdmanage.common.ApiException.class);
            for(int i=0;i<2;i++) tx.executeWithoutResult(s->ReviewSourceLock.rd(db,907321L));
            assertThat(db.sql("SELECT COUNT(*) FROM t_review_rd_difference WHERE month='2025-09-01' AND task_id=907321")
                .query(Integer.class).single()).isOne();
            assertThat(db.sql("SELECT state FROM t_review_period WHERE month='2025-09-01'").query(String.class).single()).isEqualTo("FROZEN");
        } finally {
            tx.executeWithoutResult(s->{
                db.sql("DELETE FROM t_review_rd_difference WHERE month='2025-09-01' AND task_id=907321").update();
                db.sql("DELETE FROM t_review_input WHERE month='2025-09-01' AND source_type='RD_TASK' AND source_key='907321'").update();
                db.sql("DELETE FROM t_review_period WHERE month='2025-09-01' AND state='FROZEN' AND revision=1").update();
                db.sql("DELETE FROM t_review_coverage WHERE cutoff_date=? AND workflow_type='COM04' AND run_id=907321").param(cutoff).update();
            });
        }
    }

    @Autowired com.prdmanage.module.issue.OaSyncRunMapper runs;
    @Autowired ReviewCoverageReconciler coverage;

    @Test void finalCheckBlocksChangesUntilCommit() throws Exception {
        assertSerialized(()->runs.finish(907321L,null));
        assertSerialized(()->coverage.finished("COM04",907321L));
        assertSerialized(()->ReviewSourceLock.rd(db,907321L));
    }

    private void assertSerialized(Runnable change) throws Exception {
        var tx=new TransactionTemplate(manager);
        var cutoff=java.time.LocalDate.of(2026,10,31);
        var started=new CountDownLatch(1);
        try(var pool=Executors.newSingleThreadExecutor()) {
            var pending=tx.execute(s->{
                inputs.verify(cutoff,inputs.load(cutoff).marks().toString());
                var writer=pool.submit(()->tx.executeWithoutResult(other->{
                    started.countDown();
                    change.run();
                    other.setRollbackOnly();
                }));
                try {
                    assertThat(started.await(5,TimeUnit.SECONDS)).isTrue();
                    assertThatThrownBy(()->writer.get(300,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                } catch(InterruptedException e){throw new AssertionError(e);}
                return writer;
            });
            pending.get(5,TimeUnit.SECONDS);
        }
    }
}
