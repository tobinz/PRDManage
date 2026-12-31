package com.prdmanage.module.performance;

import static org.assertj.core.api.Assertions.*;
import com.prdmanage.common.*;
import com.prdmanage.module.performance.review.*;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.transaction.annotation.Transactional;

@Transactional
@SpringBootTest(properties="prdmanage.review.grants=1:FREEZE,1:CALCULATE")
@EnabledIfEnvironmentVariable(named="PRD_PERFORMANCE_IT",matches="true")
class ReviewFreezeIntegrationTest {
    @DynamicPropertySource
    static void isolation(DynamicPropertyRegistry props) { PerformanceIntegrationTest.isolation(props); }
    @Autowired ReviewFreezeService freeze;
    @Autowired ReviewInputService input;
    @Autowired MonthlyReviewService reviews;
    @Autowired JdbcTemplate db;
    @Autowired ReviewTypes dates;
    @Autowired ReviewSheetMapper sheets;
    @Autowired ReviewOaFactMapper facts;
    @Autowired ReviewCoverageReconciler coverage;

    @Test void expectedMonthIsWriteOnceAndKeepsRuleOnePolicy() {
        var month=LocalDate.of(2001,1,1);
        var actor=new CurrentUser(1,"ADMIN","隔离管理员",true);
        db.update("UPDATE t_review_cutover SET activation_month=?,state='ACTIVE',archive_batch='demo',rule_version='1',check_summary=JSON_OBJECT('ok',true)",month);
        assertThat(periods.initializeExpectedMonth(month)).isTrue();
        assertThat(periods.initializeExpectedMonth(month.plusMonths(1))).isFalse();
        assertThat(periods.cutover().expectedFromMonth()).isEqualTo(month);
        db.update("INSERT INTO t_review_member(month,user_id,role_id,department_id,display_name,scope_kind) VALUES(?,1,-101,1,'样本','SELF')",month);
        var first=reviews.calculate(actor,month,Map.of("requestId","first-one"));
        assertThat(first.path("state").asText()).isEqualTo("PENDING");
        assertThat(periods.find(month).orElseThrow().ruleVersion()).isEqualTo("1E");
        assertThatThrownBy(()->reviews.calculate(actor,month,Map.of("requestId","no-approval","revision","1")))
            .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.status().value()).isEqualTo(403))
            .hasMessageContaining("另行授权");
        assertThat(periods.find(month).orElseThrow().revision()).isOne();
    }

    @Autowired ReviewPeriodMapper periods;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"self_confirmation","approval"})
    void aProtectedPersonMayNotDisappearFromTheNextRevision(String field) {
        var month=LocalDate.of(2001,1,1);
        db.update("INSERT INTO t_review_member(month,user_id,role_id,department_id,display_name,scope_kind) VALUES(?,1,-101,1,'样本','SELF')",month);
        db.update("INSERT INTO t_review_sheet(month,user_id,role_id,revision,state,total,"+field+") VALUES(?,1,-101,1,'READY',100,'已确认')",month);
        assertThatThrownBy(()->sheets.protectConfirmed(month,2,null,false)).isInstanceOf(ApiException.class);
        assertThat(db.queryForObject("SELECT "+field+" FROM t_review_sheet WHERE month=? AND user_id=1",String.class,month))
                .isEqualTo("已确认");
    }

    @Test void inheritedRoleDebtPreventsFreezingEvenWhenOtherInputsAreReady() {
        var month=LocalDate.of(2001,1,1);
        var actor=new CurrentUser(1,"ADMIN","隔离管理员",true);
        db.update("UPDATE t_review_cutover SET activation_month=?,state='ACTIVE',archive_batch='demo',rule_version='2',check_summary=JSON_OBJECT('ok',true)",month);
        db.update("INSERT INTO t_review_member(month,user_id,role_id,department_id,display_name,scope_kind) VALUES(?,1,-101,1,'样本','SELF')",month);
        reviews.calculate(actor,month,Map.of("requestId","before-change"));
        db.update("INSERT INTO t_review_refresh(month,role_seq) VALUES(?,1)",month);
        assertThatThrownBy(()->freeze.freeze(actor,month,Map.of("requestId","freeze-stale","revision","1","version","1")))
                .isInstanceOf(ApiException.class).hasMessageContaining("角色");
        assertThat(db.queryForObject("SELECT state FROM t_review_period WHERE month=?",String.class,month)).isEqualTo("READY");
    }

    @Test void ruleChangeAfterPublicationRequiresRecalculationBeforeFreeze() {
        var actor=new CurrentUser(1,"ADMIN","隔离管理员",true);
        var month=LocalDate.of(2001,1,1);
        db.update("UPDATE t_review_cutover SET activation_month=?,state='ACTIVE',archive_batch='demo',rule_version='2',check_summary=JSON_OBJECT('ok',true)",month);
        db.update("INSERT INTO t_review_member(month,user_id,role_id,department_id,display_name,scope_kind) VALUES(?,1,-101,1,'样本','SELF')",month);
        reviews.calculate(actor,month,Map.of("requestId","v2-before"));
        db.update("UPDATE t_review_cutover SET expected_from_month=? WHERE id=1",month);
        assertThatThrownBy(()->freeze.freeze(actor,month,Map.of("requestId","freeze-before","revision","1","version","1")))
                .isInstanceOf(ApiException.class).hasMessageContaining("规则");
        assertThat(db.queryForObject("SELECT state FROM t_review_period WHERE month=?",String.class,month)).isEqualTo("READY");
    }

    @Test void versionTwoFreezesWithUnknownCoverageAndUnchangedSource() {
        var actor=new CurrentUser(1,"ADMIN","隔离管理员",true);
        var month=LocalDate.of(2001,1,1);
        db.update("UPDATE t_review_cutover SET activation_month=?,state='ACTIVE',archive_batch='demo',rule_version='2',check_summary=JSON_OBJECT('ok',true)",month);
        db.update("INSERT INTO t_review_member(month,user_id,role_id,department_id,display_name,scope_kind) VALUES(?,1,-101,1,'样本','SELF')",month);
        var calculated=reviews.calculate(actor,month,Map.of("requestId","v2-incomplete"));
        assertThat(calculated.path("state").asText()).isEqualTo("READY");
        assertThat(input.load(dates.cutoff(month)).complete()).isFalse();
        var body=Map.of("requestId","v2-freeze","revision","1","version","1");
        assertThat(freeze.freeze(actor,month,body).path("periodState").asText()).isEqualTo("FROZEN");
        var frozen=periods.find(month).orElseThrow();
        var sheet=db.queryForMap("SELECT id,version,revision,rule_version,total,state FROM t_review_sheet WHERE month=?",month);
        db.update("""
            INSERT INTO t_presales_oa_sync_run(id,workflow_type,started_by,config_snapshot,status,stage,started_at,finished_at)
            VALUES(981611,'COM04',1,'{}','SUCCEEDED','DONE',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
            """);
        db.update("""
            INSERT INTO t_oa_field_batch(workflow_type,run_id,support_run_id,origin,dispatch_at,received_at)
            VALUES('COM04',981611,981611,'INITIAL',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
            """);
        var rows=com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        rows.addObject().put("DANH","009-FROZEN").put("NODENAME","02任务确认与处理")
            .put("SHENQRQ","2001-01-03").put("JIHUAWCRQ","2001-01-05");
        facts.observeSnapshot("COM04","009-FROZEN",981612,981611,rows,java.util.List.of(actor.id()));
        coverage.finished("COM04",981611);
        coverage.finished("COM04",981611);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM t_review_difference d JOIN t_review_oa_fact f ON d.fact_id=f.id
            WHERE d.month=? AND f.danh='009-FROZEN'
            """,Integer.class,month)).isOne();
        assertThat(periods.find(month).orElseThrow()).isEqualTo(frozen);
        assertThat(db.queryForMap("SELECT id,version,revision,rule_version,total,state FROM t_review_sheet WHERE month=?",month))
                .isEqualTo(sheet);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM t_review_input WHERE month=? AND source_key='009-FROZEN'",
                Integer.class,month)).isZero();
    }

    @Test void atomicFreezeAndReplay() {
        var actor=new CurrentUser(1,"ADMIN","隔离管理员",true);
        var month=LocalDate.of(2001,1,1);
        assertThat(db.queryForObject("SELECT DATABASE()",String.class)).isEqualTo("prdmanage_performance_it");
        db.update("UPDATE t_review_cutover SET activation_month=?,state='ACTIVE',archive_batch='demo',check_summary=JSON_OBJECT('ok',true)",month);
        for (String type:java.util.List.of("BSCM04","COM04","BSAL05","SER01","SER02"))
            db.update("INSERT INTO t_review_coverage VALUES(?,100,?,'COMPLETE','fixture',null,UTC_TIMESTAMP(3))",type,dates.cutoff(month));
        var marks=input.load(dates.cutoff(month)).marks().toString();
        db.update("INSERT INTO t_review_period(month,cutoff_date,revision,state,source_watermarks) VALUES(?,?,1,'READY',?)",month,dates.cutoff(month),marks);
        db.update("INSERT INTO t_review_member(month,user_id,role_id,department_id,display_name,scope_kind) VALUES(?,1,-101,1,'样本','SELF')",month);
        db.update("INSERT INTO t_review_sheet(month,user_id,role_id,revision,state,total) VALUES(?,1,-101,1,'READY',100)",month);
        var body=Map.of("requestId","freeze-demo","revision","1","version","0");
        assertThatThrownBy(()->freeze.freeze(new CurrentUser(2,"X","X",true),month,body)).isInstanceOf(ApiException.class);
        var result=freeze.freeze(actor,month,body);
        assertThat(result.path("periodState").asText()).isEqualTo("FROZEN");
        assertThat(freeze.freeze(actor,month,body)).isEqualTo(result);
        assertThat(db.queryForObject("SELECT approval FROM t_review_sheet WHERE month=? AND user_id=1",String.class,month)).isNull();
        assertThatThrownBy(()->reviews.calculate(actor,month,Map.of("requestId","recalc","revision","1"))).isInstanceOf(ApiException.class);
    }
}
