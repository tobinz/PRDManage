package com.prdmanage.module.performance;

import com.fasterxml.jackson.databind.node.*;
import com.prdmanage.common.*;
import com.prdmanage.module.performance.review.*;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;

@Transactional
@SpringBootTest(properties={"prdmanage.review.valid-tasks-from=2026-12",
    "prdmanage.review.history-grants=9641100:2026-12:FIXTURE",
    "prdmanage.review.grants=9641100:CALCULATE,9641100:EVENT,9641100:APPROVAL,9641100:SELF_CONFIRMATION"})
@EnabledIfEnvironmentVariable(named="PRD_PERFORMANCE_IT",matches="true")
class ReviewValidTasksIntegrationTest {
    @org.springframework.boot.test.context.TestConfiguration static class AfterMonth {
        @org.springframework.context.annotation.Bean @org.springframework.context.annotation.Primary
        BusinessClock validTasksClock() { return clock.businessClock(); }
        final MutableBusinessClock clock=new MutableBusinessClock(java.time.Instant.parse("2026-12-31T16:00:00Z"));
    }
    static final LocalDate MONTH=LocalDate.of(2026,12,1);
    static final CurrentUser ADMIN=new CurrentUser(9641100,"valid-tasks","测试组长",true);
    @DynamicPropertySource static void isolation(DynamicPropertyRegistry props) { PerformanceIntegrationTest.isolation(props); }

    @Autowired JdbcTemplate db;
    @Autowired MonthlyReviewService reviews;
    @Autowired ReviewQueryService query;
    @Autowired ReviewFeedbackService feedback;
    @Autowired ReviewEvidenceService evidence;
    @Autowired ReviewOaFactMapper facts;
    @Autowired ReviewInputService input;
    @Autowired AfterMonth calendar;
    @Autowired ReviewAdjustmentService adjustments;

    @AfterEach void resetClock() {
        calendar.clock.set(java.time.Instant.parse("2026-12-31T16:00:00Z"));
    }

    private static final LocalDate DAY=MONTH.withDayOfMonth(13);
    private static final String[][] OA={
        {"COM04","02任务确认与处理","03检查确认","JIHUAWCRQ","TJRQ02"},
        {"SER01","05D工程师处理（图书）","05E费用承担部门审批","YUJWCRQ","TJRQ05D"},
        {"BSAL05","06软件处理","08到货验收","JIHRJDZRQ","TIJSJ"},
        {"BSCM04","04问题处理","05归档确认","YUJWCRQ","SHIJWCRQ"},
        {"SER02","05工程师现场处理","00归档","YUJWCRQ","TJRQ05"}
    };

    private void successful(String type,long run) {
        if ("BSCM04".equals(type)) db.update("""
            INSERT INTO t_oa_sync_run(id,started_by,config_snapshot,status,stage,started_at,finished_at)
            VALUES(?,?,'{}','SUCCEEDED','DONE','2026-12-12','2026-12-12')
            """,run,ADMIN.id());
        else db.update("""
            INSERT INTO t_presales_oa_sync_run(id,workflow_type,started_by,config_snapshot,status,stage,started_at,finished_at,total_count,raw_row_count)
            VALUES(?,?,?,'{}','SUCCEEDED','DONE','2026-12-12','2026-12-12',2,2)
            """,run,type,ADMIN.id());
    }

    private void observe(String[] flow,long run,int key,String node,String plan,String done) {
        var rows=JsonNodeFactory.instance.arrayNode();
        rows.addObject().put("DANH","008-"+key).put("NODENAME",node).put(flow[3],plan)
            .put(flow[4],done).put("SHENQRQ","2026-12-01");
        facts.observeSnapshot(flow[0],"008-"+key,key,run,rows,key==9?List.of():List.of(ADMIN.id()));
    }

    private List<ReviewTaskSelection.Task> selected() {
        return facts.load008(DAY).stream().filter(r->r.sourceKey().startsWith("008-")).toList();
    }

    @Test void latestSuccessfulObservationPrecedesWholeDocumentNodeCheck() {
        for (int i=0;i<OA.length;i++) {
            var flow=OA[i];
            long first=9641250+i;
            for (long run : List.of(first,first+10,first+20,first+30)) {
                successful(flow[0],run);
                observe(flow,run,2,run<=first+10?flow[1]:"01其他","2026-12-10",null);
            }
            String table="BSCM04".equals(flow[0])?"t_oa_sync_run":"t_presales_oa_sync_run";
            db.update("UPDATE "+table+" SET status='PARTIAL_FAILED' WHERE id=?",first+20);
            // 16:00 UTC is midnight of the next Shanghai business day.
            db.update("UPDATE "+table+" SET finished_at='2026-12-13 16:00:00' WHERE id=?",first+30);
            assertThat(db.queryForObject("""
                SELECT COUNT(DISTINCT fact_id) FROM t_review_observation
                WHERE workflow_type=? AND danh='008-2' AND run_id IN (?,?)
                """,Integer.class,flow[0],first,first+10)).isOne();
            var rows=JsonNodeFactory.instance.arrayNode();
            for (String node : List.of(flow[1],"01其他"))
                rows.addObject().put("DANH","008-3").put("NODENAME",node).put(flow[3],"2026-12-10")
                    .put("SHENQRQ","2026-12-01");
            facts.observeSnapshot(flow[0],"008-3",3,first+10,rows,List.of(ADMIN.id()));
        }
        assertThat(selected()).hasSize(10).allSatisfy(task->{
            int index=java.util.Arrays.stream(OA).map(row->row[0]).toList().indexOf(task.sourceType());
            assertThat(task.sourceVersion()).isEqualTo(Long.toString(9641260L+index));
            boolean conflict="008-3".equals(task.sourceKey());
            assertThat(task.state()).isEqualTo(conflict?"PENDING":"INCLUDED");
            assertThat(task.overdueDays()).isEqualTo(conflict?0:3);
            if (conflict) assertThat(task.reason()).isEqualTo("来源字段冲突");
        });
        assertThat(facts.load008(DAY.plusDays(1))).filteredOn(t->"008-2".equals(t.sourceKey())).hasSize(5)
            .allSatisfy(task->{
                assertThat(task.state()).isEqualTo("EXCLUDED");
                assertThat(task.overdueDays()).isZero();
            });
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={true,false})
    void policy008ExcludesTenOverdueOrdersAndAllowsReentry(boolean legacy) {
        calendar.clock.set(java.time.Instant.parse("2026-12-13T04:00:00Z"));
        db.update("""
            INSERT INTO t_review_assignment(user_id,effective_month,role_id,version,changed_by,changed_at)
            VALUES(?,?,-102,1,?,NOW())
            """,ADMIN.id(),MONTH,ADMIN.id());
        for (int i=0;i<OA.length;i++) {
            var flow=OA[i];
            long run=9641200+i;
            successful(flow[0],run);
            String other=i==1?"05D工程师处理":i==4?"00结束":"01其他";
            observe(flow,run,1,other,"2026-12-10","2026-12-13");
            observe(flow,run,2,flow[1],"2026-12-10",null);
        }
        if (legacy) db.update("""
            UPDATE t_review_oa_fact SET quality=IF(workflow_type='SER01','WORKING','DONE')
            WHERE danh='008-1' AND workflow_type IN ('SER01','SER02')
            """);
        assertThat(selected()).hasSize(10).allSatisfy(task->{
            boolean active=task.sourceKey().equals("008-2");
            assertThat(task.state()).isEqualTo(active?"INCLUDED":"EXCLUDED");
            assertThat(task.overdueDays()).isEqualTo(active?3:0);
        });
        reviews.calculate(ADMIN,MONTH,Map.of("requestId","first-008"));
        assertThat(deductions(1)).hasSize(5).containsOnly("1.50");
        var inputId=db.queryForObject("""
            SELECT id FROM t_review_input WHERE month=? AND revision=1 AND source_type='SER01' AND source_key='008-2'
            """,String.class,MONTH);
        var version=db.queryForObject("SELECT version FROM t_review_period WHERE month=?",String.class,MONTH);
        adjustments.change(ADMIN,MONTH,JsonNodeFactory.instance.objectNode().put("userId",Long.toString(ADMIN.id()))
            .put("requestId","fix-008").put("revision","1").put("periodVersion",version).put("version","0")
            .put("operation","SET").put("indicator","SUPPORT").put("inputId",inputId)
            .put("fixedDeduction",0.5).put("description","核对当月扣分"));
        assertThat(deductions(2)).containsExactly("1.50","1.50","1.50","1.50","0.50");
        for (int i=0;i<OA.length;i++) {
            var flow=OA[i];
            long run=9641210+i;
            successful(flow[0],run);
            observe(flow,run,2,"01其他","2026-12-10",null);
        }
        reviews.calculate(ADMIN,MONTH,Map.of("requestId","excluded-008","revision","2"));
        assertThat(deductions(3)).isEmpty();
        var excluded=line("3","SUPPORT");
        assertThat(excluded.get("actual").toString()).contains("完成 0，未完成 0","完成且有计划 0","实扣 0");
        assertThat(excluded.get("score").toString()).isEqualTo("50.00");
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM t_review_sheet s JOIN t_review_line l ON l.sheet_id=s.id
            WHERE s.month=? AND s.revision=3 AND s.user_id=? AND l.indicator='SUPPORT'
            AND l.deduction=0 AND l.bonus=0 AND l.score=l.base
            """,Integer.class,MONTH,ADMIN.id())).isOne();
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM t_review_input WHERE month=? AND revision=3 AND state='EXCLUDED' AND overdue_days=0
            """,Integer.class,MONTH)).isEqualTo(10);
        assertThat(selected()).hasSize(10).allSatisfy(task->{
            assertThat(task.state()).isEqualTo("EXCLUDED");
            assertThat(task.overdueDays()).isZero();
        });
        for (int i=0;i<OA.length;i++) {
            var flow=OA[i];
            long run=9641220+i;
            successful(flow[0],run);
            observe(flow,run,2,flow[2],"2026-12-10","2026-12-12");
        }
        reviews.calculate(ADMIN,MONTH,Map.of("requestId","returned-008","revision","3"));
        assertThat(deductions(4)).containsExactly("1.00","1.00","1.00","1.00","0.50");
        assertThat(deductions(2)).containsExactly("1.50","1.50","1.50","1.50","0.50");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM t_review_adjustment_change",Integer.class)).isOne();
        assertThat(selected()).filteredOn(t->t.sourceKey().equals("008-2")).hasSize(5)
            .allSatisfy(t->{
                assertThat(t.completedOn()).isEqualTo("2026-12-12");
                assertThat(t.overdueDays()).isEqualTo(2);
            });
    }

    private List<String> deductions(int revision) {
        return db.queryForList("""
            SELECT t.effective_deduction FROM t_review_input i JOIN t_review_task t ON t.input_id=i.id
            WHERE i.month=? AND i.revision=? ORDER BY t.effective_deduction DESC
            """,String.class,MONTH,revision);
    }

    @Test void policy008RespectsCalendarAndMissingEvidenceForAllFlows() {
        for (int i=0;i<OA.length;i++) {
            var flow=OA[i];
            long run=9641200+i;
            successful(flow[0],run);
            observe(flow,run,3,flow[2],"2026-11-29","2026-12-02");
            observe(flow,run,4,flow[2],"2026-11-25","2026-11-28");
            observe(flow,run,5,flow[2],"2026-12-10","2026-12-10");
            observe(flow,run,6,flow[2],"2026-12-10","2026-12-15");
            observe(flow,run,7,flow[2],null,"2026-12-12");
            observe(flow,run,8,flow[2],"2026-12-10",null);
            observe(flow,run,9,flow[1],"2026-12-10",null);
            if (flow[0].startsWith("SER")) observe(flow,run,10,flow[1],"2026-02-30",null);
        }
        assertThat(selected()).hasSize(37).allSatisfy(t->{
            int key=Integer.parseInt(t.sourceKey().substring(4));
            assertThat(t.state()).isEqualTo(key==4?"EXCLUDED":key>=8?"PENDING":"INCLUDED");
            assertThat(t.overdueDays()).isEqualTo(key==3?2:key==6?3:0);
            if(key==6) assertThat(t.completedOn()).isNull();
            if(key==7) assertThat(t.plannedOn()).isNull();
        });
    }

    @BeforeEach void setup() {
        assertThat(db.queryForObject("SELECT DATABASE()",String.class)).isEqualTo("prdmanage_performance_it");
        db.update("""
            INSERT INTO t_user(id,user_no,display_name,department_id,status,is_system_admin,password_hash,create_time,update_time)
            SELECT ?,?,?,id,'ACTIVE',1,'locked','2026-10-01','2026-10-01' FROM t_department WHERE dept_no='ROOT'
            """,ADMIN.id(),ADMIN.userNo(),ADMIN.displayName());
        db.update("""
            UPDATE t_review_cutover SET activation_month='2026-11-01',state='ACTIVE',
                archive_batch='test',check_summary=JSON_OBJECT('ok',true)
            """);
        db.update("""
            INSERT INTO t_review_member(month,user_id,role_id,department_id,display_name,scope_kind)
            VALUES(?,?,-102,1,'测试组长','TEAM')
            """,MONTH,ADMIN.id());
    }

    private void fact(int n,String plan,String done,String owners) {
        db.update("""
            INSERT INTO t_review_oa_fact(workflow_type,danh,source_id,run_id,observed_at,node_name,plan_on,
                completed_at,completion_field,digest,quality,owner_ids)
            VALUES('SER01',?,?,9641101,'2026-12-05','06任务关闭',?,?,'TJRQ05D','sample','DONE',?)
            ""","test-"+n,n,plan,done,owners);
    }

    private Map<?,?> line(String revision,String indicator) {
        return ((List<?>)query.sheet(ADMIN,MONTH,ADMIN.id(),revision).get("lines")).stream()
            .map(l->(Map<?,?>)l).filter(l->indicator.equals(l.get("indicator"))).findFirst().orElseThrow();
    }

    @Test void validTasksEarnBothBonusesAndMissingDatesDoNotPreventConfirmation() {
        db.update("""
            INSERT INTO t_presales_oa_sync_run(id,started_by,config_snapshot,status,stage,started_at,finished_at)
            VALUES(9641101,?,'{}','SUCCEEDED','DONE','2026-12-05','2026-12-05')
            """,ADMIN.id());
        for (int i=1;i<=35;i++) fact(i,"2026-12-04","2026-12-04","[9641100]");
        fact(36,"2026-12-01",null,"[9641100]");
        fact(37,"2026-12-02","2026-12-04","[]");
        fact(38,null,"2026-12-04","[9641100]");
        db.update("INSERT INTO t_review_observation SELECT workflow_type,run_id,danh,id FROM t_review_oa_fact WHERE run_id=9641101");
        assertThat(reviews.calculate(ADMIN,MONTH,Map.of("requestId","calc")).path("state").asText()).isEqualTo("READY");
        var support=line("1","SUPPORT");
        assertThat(support.get("score").toString()).isEqualTo("56.00");
        assertThat(support.get("reason").toString()).contains("SER01","缺完成日期","未核实");
        assertThat(support.get("actual").toString()).contains("完成 35，未完成 0");
        var page=(Map<?,?>)query.list(ADMIN,MONTH,null,null,1,10);
        assertThat(page.get("oaWarnings").toString()).contains("负责人未核实 1 条","缺完成日期 1 条","缺计划日 1 条");
        assertThat(query.sheet(ADMIN,MONTH,ADMIN.id(),"1").get("total").toString()).isEqualTo("106.00");
        var signature=JsonNodeFactory.instance.objectNode().put("revision","1").put("version","0")
            .put("requestId","signature").put("selfConfirmation","本人确认");
        feedback.save(ADMIN,MONTH,ADMIN.id(),signature);
        var approval=JsonNodeFactory.instance.objectNode().put("revision","1").put("version","1")
            .put("requestId","approval").put("approval","批准");
        feedback.save(ADMIN,MONTH,ADMIN.id(),approval);
        assertThat(query.sheet(ADMIN,MONTH,ADMIN.id(),"1")).containsEntry("approval","批准");
        assertThatThrownBy(()->reviews.events(ADMIN,MONTH,ADMIN.id(),zero("1").put("version","2")))
            .isInstanceOf(ApiException.class);
    }

    private ObjectNode zero(String revision) {
        var command=JsonNodeFactory.instance.objectNode().put("requestId","zero-"+revision)
            .put("revision",revision).put("version","0").put("indicator","STANDARD").put("confirmedZero",true);
        command.putArray("events");
        return command;
    }

    @Test void priorVersionIsPreservedAndManualChangesReplaceDefaults() {
        db.update("""
            INSERT INTO t_review_period(month,cutoff_date,revision,rule_version,source_watermarks)
            VALUES(?, ?, 6,'1',?)
            """,MONTH,MONTH,input.load(MONTH).marks().toString());
        db.update("INSERT INTO t_review_sheet(month,user_id,role_id,revision,state) VALUES(?,?,-102,6,'PENDING')",MONTH,ADMIN.id());
        reviews.calculate(ADMIN,MONTH,Map.of("requestId","renew","revision","6"));
        assertThat(db.queryForList("SELECT rule_version FROM t_review_sheet WHERE month=? ORDER BY revision",String.class,MONTH))
            .containsExactly("1","2");
        assertThat(query.sheet(ADMIN,MONTH,ADMIN.id(),"7").get("total").toString()).isEqualTo("100.00");
        for (var item:Map.of("STANDARD","10.00","TRAINING","5.00","MANAGEMENT","5.00","CUSTOMER","10.00","PROPOSAL","0.00").entrySet()) {
            var l=line("7",item.getKey());
            assertThat(l.get("score").toString()).isEqualTo(item.getValue());
            assertThat(l.get("actual")).isEqualTo("默认计分");
        }
        var initial=(ReviewEvidenceService.Evidence)evidence.evidence(ADMIN,MONTH,ADMIN.id(),"STANDARD","7",1,10);
        assertThat(initial.confirmedZero()).isFalse();
        var manual=zero("7").put("confirmedZero",false);
        manual.withArray("events").addObject().put("eventKey","event-1").put("kind","VIOLATION")
            .put("quantity",2).put("provider","研发中心").put("evidenceRef","example");
        reviews.events(ADMIN,MONTH,ADMIN.id(),manual);
        assertThat(line("8","STANDARD").get("score").toString()).isEqualTo("4.00");
        assertThat(query.sheet(ADMIN,MONTH,ADMIN.id(),"8").get("total").toString()).isEqualTo("94.00");
        var clear=zero("8").put("auditVersion",2);
        clear.putArray("removalReasons").addObject().put("eventKey","event-1").put("reason","复核撤销误报");
        reviews.events(ADMIN,MONTH,ADMIN.id(),clear);
        assertThat(line("9","STANDARD").get("actual")).isEqualTo("已核实为零次");
        assertThat(query.sheet(ADMIN,MONTH,ADMIN.id(),"9").get("total").toString()).isEqualTo("100.00");
    }

    @Test void overdueValidOrderDeductsEvenWithIncompleteCoverage() {
        db.update("""
            INSERT INTO t_presales_oa_sync_run(id,started_by,config_snapshot,status,stage,started_at,finished_at)
            VALUES(9641101,?,'{}','SUCCEEDED','DONE','2026-12-05','2026-12-05')
            """,ADMIN.id());
        fact(1,"2026-12-01","2026-12-04","[9641100]");
        fact(2,"2026-12-02",null,"[9641100]");
        db.update("INSERT INTO t_review_observation SELECT workflow_type,run_id,danh,id FROM t_review_oa_fact WHERE run_id=9641101");
        reviews.calculate(ADMIN,MONTH,Map.of("requestId","late"));
        assertThat(line("1","SUPPORT").get("score").toString()).isEqualTo("48.50");
    }
}
