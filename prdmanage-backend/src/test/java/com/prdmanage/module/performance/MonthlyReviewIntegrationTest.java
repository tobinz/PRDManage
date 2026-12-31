package com.prdmanage.module.performance;

import static org.assertj.core.api.Assertions.*;

import com.prdmanage.common.ApiException;
import com.prdmanage.common.BusinessClock;
import com.prdmanage.common.MutableBusinessClock;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.common.PageResult;
import com.prdmanage.module.performance.review.ReviewAccessPolicy;
import com.prdmanage.module.performance.review.ReviewAssignmentMapper;
import com.prdmanage.module.performance.review.ReviewPreviewService;
import com.prdmanage.module.performance.review.ReviewTemplateRow;
import com.prdmanage.module.performance.review.ReviewRoleMapper.Member;
import com.prdmanage.module.performance.review.ReviewRoleService;
import com.prdmanage.module.performance.review.ReviewRoleService.Assignment;
import com.prdmanage.module.performance.review.ReviewRoleService.Change;
import com.prdmanage.module.system.permission.PermissionService;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties={"prdmanage.review.history-grants=9241001:2026-12:FIXTURE",
    "prdmanage.review.grants=9241001:CALCULATE,9241001:EVENT,9241001:FREEZE,9241001:FEEDBACK,9241001:SELF_CONFIRMATION"})
@DirtiesContext
@Transactional
@EnabledIfEnvironmentVariable(named = "PRD_PERFORMANCE_IT", matches = "true")
class MonthlyReviewIntegrationTest {
    private static final CurrentUser ADMIN = new CurrentUser(9241001, "review-admin", "考核管理员", true);
    private static final CurrentUser USER = new CurrentUser(9241002, "review-user", "考核成员", false);
    private static final String ID = Long.toString(USER.id());
    private static final List<String> CODES = List.of("SUPPORT_MEMBER", "SUPPORT_LEAD", "RD_MEMBER", "RD_LEAD");

    @Autowired JdbcTemplate db;
    @Autowired ReviewRoleService roles;
    @SpyBean ReviewAssignmentMapper assignments;
    @Autowired ReviewPreviewService previews;
    @Autowired ReviewAccessPolicy access;
    @Autowired PermissionService permissions;

    @DynamicPropertySource
    static void isolation(DynamicPropertyRegistry registry) {
        PerformanceIntegrationTest.isolation(registry);
    }

    @TestConfiguration
    static class TestClock {
        @Bean MutableBusinessClock calendar() { return new MutableBusinessClock(DECEMBER); }
        @Bean @Primary BusinessClock reviewClock(MutableBusinessClock calendar) { return calendar.businessClock(); }
    }
    private static final java.time.Instant DECEMBER=java.time.Instant.parse("2026-12-17T00:00:00Z");
    private static final java.time.Instant JANUARY=java.time.Instant.parse("2026-12-31T16:00:00Z");
    @Autowired MutableBusinessClock calendar;

    @BeforeEach
    void verifyIsolation() {
        calendar.set(DECEMBER);
        assertThat(db.queryForObject("SELECT DATABASE()", String.class)).isEqualTo("prdmanage_performance_it");
        assertThat(db.queryForObject("SELECT state FROM t_review_cutover WHERE id=1 AND activation_month IS NULL",
                String.class)).isEqualTo("DISABLED");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM t_user WHERE id IN (?,?)", Integer.class,
                USER.id(), ADMIN.id())).isZero();
    }

    private void seed() {
        for (var actor : List.of(ADMIN, USER)) {
            assertThat(db.update("""
                    INSERT INTO t_user(id,user_no,display_name,department_id,status,is_system_admin,
                                       password_hash,create_time,update_time)
                    SELECT ?,?,?,id,'ACTIVE',?,'locked','2026-11-30','2026-11-30'
                    FROM t_department WHERE dept_no='ROOT'
                    """, actor.id(), actor.userNo(), actor.displayName(), actor.systemAdmin())).isOne();
        }
        assertThat(db.update("""
                INSERT INTO t_user_role(user_id,role_id,create_time)
                SELECT ?,id,UTC_TIMESTAMP(3) FROM t_role WHERE role_code='RD_ENGINEER'
                """, USER.id())).isOne();
    }

    @Autowired com.prdmanage.module.performance.review.MonthlyReviewService reviews;
    @Autowired com.prdmanage.module.performance.review.ReviewQueryService query;

    @Autowired com.prdmanage.module.performance.review.ReviewAdjustmentQueryService adjustments;

    @Test void a09PublishedInputsMatchAcrossAllFourViewsAndRestrictedEvidenceOmitsScores() {
        activate();
        var month=LocalDate.of(2026,12,1);
        db.update("""
            INSERT INTO t_review_period(month,cutoff_date,revision,rule_version,source_watermarks)
            VALUES('2026-12-01','2026-12-17',1,'3',JSON_OBJECT('cutoff','2026-12-17',
              'inputDigest','seed','coverage',JSON_OBJECT(),'batches',JSON_ARRAY(),'ruleVersion','3',
              'oaNodePolicy','008','oaNodePolicyFromRevision','1'))
            """);
        db.update("""
            INSERT INTO t_presales_oa_sync_run(id,started_by,config_snapshot,status,stage,started_at,finished_at,total_count,raw_row_count)
            VALUES(992201,?,'{}','SUCCEEDED','DONE','2026-12-16','2026-12-16',2,2)
            """,ADMIN.id());
        db.update("""
            INSERT INTO t_review_oa_fact(workflow_type,danh,source_id,run_id,observed_at,node_name,plan_on,
              completed_at,completion_field,digest,quality,owner_ids,expected_state)
            VALUES('SER01','accepted',90101,992201,'2026-12-16','05E费用承担部门审批','2026-12-10',
                  '2026-12-12','TJRQ05D','accepted','DONE',JSON_ARRAY(?),'VALUE'),
                  ('SER01','excluded',90102,992201,'2026-12-16','05D工程师处理','2026-12-10',
                  NULL,'TJRQ05D','excluded','WORKING',JSON_ARRAY(?),'VALUE')
            """,USER.id(),USER.id());
        db.update("INSERT INTO t_review_observation SELECT workflow_type,run_id,danh,id FROM t_review_oa_fact WHERE run_id=992201");
        reviews.calculate(ADMIN,month,java.util.Map.of("requestId","a09","revision","1"));
        var sheet=query.sheet(ADMIN,month,USER.id(),"2");
        var list=(java.util.Map<?,?>)query.list(ADMIN,month,"RD_MEMBER",USER.userNo(),1,10);
        var row=(java.util.Map<?,?>)((PageResult<?>)list.get("page")).items().getFirst();
        assertThat(row.get("scores")).isEqualTo(sheet.get("scores"));
        assertThat(row.get("total")).isEqualTo(sheet.get("total"));
        var detail=(com.prdmanage.module.performance.review.ReviewEvidenceService.Evidence)
                evidence.evidence(ADMIN,month,USER.id(),"SUPPORT","2",1,10);
        assertThat(detail.visibility()).isEqualTo("FULL");
        assertThat(detail.score()).isEqualByComparingTo("19");
        assertThat(detail.page().total()).isOne();
        var task=(com.prdmanage.module.performance.review.ReviewEvidenceService.Task)detail.page().items().getFirst();
        assertThat(task.sourceKey()).isEqualTo("accepted");
        assertThat(task.overdueDays()).isEqualTo(2);
        assertThat(task.originalDeduction()).isEqualByComparingTo("1");
        var filter=new com.prdmanage.module.performance.review.ReviewAdjustmentTypes.Query("SUPPORT",ID,null,"2",1,10);
        var items=adjustments.list(ADMIN,month,filter);
        assertThat(items.revision()).isEqualTo(sheet.get("revision")).isEqualTo(list.get("revision")).isEqualTo(detail.revision());
        assertThat(items.page().total()).isOne();
        var loc=new com.prdmanage.module.performance.review.ReviewAdjustmentTypes.Location(null,"SER01","accepted",null,null,null);
        var correction=adjustments.detail(ADMIN,month,filter,loc);
        assertThat(correction.get("originalDeduction")).isEqualTo(task.originalDeduction());
        assertThat(correction.get("effectiveDeduction")).isEqualTo(task.effectiveDeduction());
        assertThat(correction.get("score")).isEqualTo(detail.score());
        // The baseline RD role can see all sources. Narrow its effective issue scope in this rollback-only fixture.
        assertThat(db.update("""
            UPDATE t_role_data_scope SET scope_code='SELF' WHERE module_code='ISSUE' AND role_id IN (
                SELECT role_id FROM t_user_role WHERE user_id=?
                UNION SELECT dr.role_id FROM t_department_role dr JOIN t_user u ON u.department_id=dr.department_id
                    WHERE u.id=?)
            """,USER.id(),USER.id())).isPositive();
        assertThat(permissions.effectiveScope(USER,"ISSUE")).isNotEqualTo("ALL");
        var limited=(com.prdmanage.module.performance.review.ReviewEvidenceService.Evidence)
                evidence.evidence(USER,month,USER.id(),"SUPPORT","2",1,10);
        assertThat(limited.visibility()).isEqualTo("LIMITED");
        assertThat(limited.score()).isNull();
        assertThat(limited.average()).isNull();
    }

    @Test void existingPeriodPreservesItsRuleWhenConfigurationChanges() {
        activate();
        calendar.set(JANUARY); // Original historical rule; only the active month adopts 008 by default.
        var m=LocalDate.of(2026,12,1);
        reviews.calculate(ADMIN,m,java.util.Map.of("requestId","open-v1"));
        db.update("UPDATE t_review_cutover SET rule_version='unsupported' WHERE id=1");
        reviews.calculate(ADMIN,m,java.util.Map.of("requestId","repeat-v1","revision","1"));
        assertThat(db.queryForObject("SELECT rule_version FROM t_review_period WHERE month=?",String.class,m)).isEqualTo("1");
        db.update("UPDATE t_review_period SET rule_version='unsupported' WHERE month=?",m);
        assertThatThrownBy(()->reviews.calculate(ADMIN,m,java.util.Map.of("requestId","invalid-existing","revision","2")))
            .isInstanceOf(ApiException.class);
        assertThat(db.queryForObject("SELECT revision FROM t_review_period WHERE month=?",Integer.class,m)).isEqualTo(2);
    }

    @Test void unknownRuleCannotPublish() {
        activate();
        db.update("UPDATE t_review_cutover SET rule_version='unknown' WHERE id=1");
        assertThatThrownBy(()->reviews.calculate(ADMIN,LocalDate.of(2026,12,1),java.util.Map.of("requestId","bad-rule")))
            .isInstanceOf(ApiException.class);
    }

    private void activate() {
        seed();
        db.update("UPDATE t_review_cutover SET activation_month='2026-12-01' WHERE id=1");
        roles.assign(ADMIN,request("role-rd","RD_MEMBER","0"));
        db.update("UPDATE t_review_cutover SET state='ACTIVE',archive_batch='test',check_summary=JSON_OBJECT('ok',true) WHERE id=1");
    }

    @Test
    void monthlyRevisionsDoNotPublishZeroOnUnknownCoverage() {
        activate();
        calendar.set(JANUARY); // Keep the pre-008 pending-coverage contract on an isolated historical month.
        var m=LocalDate.of(2026,12,1);
        var first=java.util.Map.of("requestId","calc1");
        var response=reviews.calculate(ADMIN,m,first);
        assertThat(response.path("state").asText()).isEqualTo("PENDING");
        assertThat(reviews.calculate(ADMIN,m,first)).isEqualTo(response);
        assertThatThrownBy(()->reviews.calculate(USER,m,first)).isInstanceOf(ApiException.class);
        assertThatThrownBy(()->reviews.calculate(ADMIN,m,java.util.Map.of("requestId","stale")))
            .isInstanceOf(ApiException.class);
        var item=query.sheet(ADMIN,m,USER.id(),"1");
        assertThat(item.get("total")).isNull();
        assertThat(item.get("lines")).asList().hasSize(6);
        var support=(java.util.Map<?,?>)((List<?>)item.get("lines")).get(0);
        assertThat(support.get("actual")).isNull();
        assertThat(support.get("reason").toString()).contains("COM04","SER01","BSCM04");
        var rd=(java.util.Map<?,?>)((List<?>)item.get("lines")).get(1);
        assertThat(rd.get("score").toString()).startsWith("50");
        assertThatThrownBy(()->query.sheet(ADMIN,m,USER.id(),"0")).isInstanceOf(ApiException.class);
        var event=new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        event.put("requestId","standard").put("indicator","STANDARD").put("confirmedZero",true)
            .put("version","0").put("revision","1").putArray("events");
        var updated=reviews.events(ADMIN,m,USER.id(),event);
        assertThat(updated.path("revision").asText()).isEqualTo("2");
        assertThat(db.queryForObject("SELECT score FROM t_review_line JOIN t_review_sheet s ON s.id=sheet_id WHERE s.user_id=? AND revision=2 AND indicator='STANDARD'",Integer.class,USER.id())).isEqualTo(15);
        assertThatThrownBy(()->reviews.events(ADMIN,m,USER.id(),event.put("requestId","bad").put("indicator","MANAGEMENT").put("revision","2")))
            .isInstanceOf(ApiException.class);
    }

    @Autowired com.prdmanage.module.performance.review.ReviewFeedbackService feedback;
    @Autowired com.prdmanage.module.performance.review.ReviewEvidenceService evidence;

    @Test
    void feedbackRequiresEachPermissionAndPreservesOtherFields() {
        activate();
        var month=LocalDate.of(2026,12,1);
        reviews.calculate(ADMIN,month,java.util.Map.of("requestId","initial"));
        var data=new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
            .put("requestId","feedback1").put("revision","1").put("version","0").put("feedback","核对说明");
        assertThatThrownBy(()->feedback.save(ADMIN,month,USER.id(),data))
                .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.errorCode()).isEqualTo("REVIEW_MONTH_OPEN"));
        calendar.set(JANUARY);
        var saved=feedback.save(ADMIN,month,USER.id(),data);
        assertThat(feedback.save(ADMIN,month,USER.id(),data)).isEqualTo(saved);
        assertThat(query.sheet(ADMIN,month,USER.id(),"1")).containsEntry("feedback","核对说明")
            .containsEntry("approval",null).containsEntry("selfConfirmation",null);
        assertThatThrownBy(()->feedback.save(ADMIN,month,USER.id(),data.put("requestId","sign").put("selfConfirmation","代签")))
            .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.status().value()).isEqualTo(403));
        data.remove("selfConfirmation");
        assertThatThrownBy(()->feedback.save(ADMIN,month,USER.id(),data.put("requestId","stale")))
            .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.status().value()).isEqualTo(409));
    }

    @Test
    void validatesFortyOrdersAndIndividualEvidence() {
        activate();
        calendar.set(JANUARY); // Legacy 103.50 remains a historical result, not the current month's expected score.
        var m=LocalDate.of(2026,12,1);
        db.update("UPDATE t_review_assignment SET role_id=-101 WHERE user_id=?",USER.id());
        db.update("""
            INSERT INTO t_presales_oa_sync_run(id,started_by,config_snapshot,status,stage,started_at,finished_at)
            VALUES(992201,?,'{}','SUCCEEDED','DONE','2026-12-16','2026-12-16')
            """,ADMIN.id());
        for (String type:List.of("BSCM04","COM04","BSAL05","SER01","SER02"))
            db.update("INSERT INTO t_review_coverage VALUES(?,992201,'2026-12-31','COMPLETE','fixture',null,UTC_TIMESTAMP(3))",type);
        for (int i=0;i<40;i++) {
            db.update("""
                INSERT INTO t_review_oa_fact(workflow_type,danh,source_id,run_id,observed_at,node_name,plan_on,
                    completed_at,completion_field,digest,quality,owner_ids)
                VALUES('SER01',?,?,992201,'2026-12-16','06任务关闭',?,'2026-12-15','TJRQ05D','sample','DONE',JSON_ARRAY(?))
                ""","fixture-"+i,90000+i,LocalDate.of(2026,12,i<2?14-i:15),USER.id());
        }
        db.update("INSERT INTO t_review_observation SELECT workflow_type,run_id,danh,id FROM t_review_oa_fact WHERE run_id=992201");
        reviews.calculate(ADMIN,m,java.util.Map.of("requestId","forty"));
        int revision=1;
        for (String key:List.of("STANDARD","TRAINING","CUSTOMER","PROPOSAL")) {
            var event=new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
                .put("requestId","replace-"+key).put("revision",String.valueOf(revision)).put("version","0")
                .put("indicator",key).put("confirmedZero",!key.equals("PROPOSAL"));
            var events=event.putArray("events");
            if (key.equals("PROPOSAL")) events.addObject().put("eventKey","idea").put("kind",key)
                .put("provider","综合部").put("evidenceRef","REF-1").put("quantity",1).put("recognizedPoints",3);
            revision=reviews.events(ADMIN,m,USER.id(),event).path("revision").asInt();
        }
        var result=query.sheet(ADMIN,m,USER.id(),"5");
        assertThat(result.get("total").toString()).isEqualTo("103.50");
        var detail=(com.prdmanage.module.performance.review.ReviewEvidenceService.Evidence)
            evidence.evidence(ADMIN,m,USER.id(),"SUPPORT","5",1,10);
        assertThat(detail.page().total()).isEqualTo(40);
        assertThat(detail.score()).isEqualByComparingTo("50.5");
        var page=(java.util.Map<?,?>)query.list(ADMIN,m,null,null,1,10);
        assertThat(((PageResult<?>)page.get("page")).total()).isPositive();
    }

    @Test
    void permitsPersonalConfirmationWithAnotherPersonPending() {
        activate();
        var m=LocalDate.of(2026,12,1);
        roles.assign(ADMIN,request("pending-other",null,"1"));
        db.update("INSERT INTO t_review_assignment(user_id,effective_month,role_id,version,changed_by,changed_at) VALUES(?,?,-101,1,?,UTC_TIMESTAMP(3))",ADMIN.id(),m,ADMIN.id());
        reviews.calculate(ADMIN,m,java.util.Map.of("requestId","open"));
        assertThat(query.sheet(ADMIN,m,USER.id(),"1")).containsEntry("state","PENDING")
            .containsEntry("roleCode",null).containsEntry("total",null);
        var ready=query.sheet(ADMIN,m,ADMIN.id(),"1");
        assertThat(ready).containsEntry("state","READY");
        assertThat(ready.get("total")).isNotNull();
        var data=new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
            .put("requestId","confirm").put("revision","1").put("version","0").put("selfConfirmation","核对无误");
        calendar.set(JANUARY);
        var confirmation=feedback.save(ADMIN,m,ADMIN.id(),data);
        assertThat(query.sheet(ADMIN,m,ADMIN.id(),"1")).containsEntry("selfConfirmation","核对无误");
        // A later December batch adds an overdue task for the signer. An unchanged replay is legal.
        db.update("""
            INSERT INTO t_presales_oa_sync_run(id,started_by,config_snapshot,status,stage,started_at,finished_at)
            VALUES(992205,?,'{}','SUCCEEDED','DONE','2026-12-20','2026-12-20')
            """,ADMIN.id());
        db.update("""
            INSERT INTO t_oa_field_batch(workflow_type,run_id,support_run_id,origin,dispatch_at,received_at)
            VALUES('SER01',992205,992205,'INITIAL','2026-12-20','2026-12-20')
            """);
        db.update("""
            INSERT INTO t_review_oa_fact(workflow_type,danh,source_id,run_id,observed_at,node_name,
              plan_on,completed_at,completion_field,digest,quality,owner_ids,expected_state)
            VALUES('SER01','after-sign',90105,992205,'2026-12-20','06任务关闭',
              '2026-12-18','2026-12-20','TJRQ05D','after-sign','DONE',JSON_ARRAY(?),'VALUE')
            """,ADMIN.id());
        db.update("INSERT INTO t_review_observation SELECT workflow_type,run_id,danh,id FROM t_review_oa_fact WHERE run_id=992205");
        assertThatThrownBy(()->reviews.calculate(ADMIN,m,java.util.Map.of("requestId","change","revision","1")))
            .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.status().value()).isEqualTo(409))
            .hasMessageContaining("已签批");
        assertThat(db.queryForObject("SELECT revision FROM t_review_period WHERE month=?",Long.class,m)).isOne();
        assertThat(feedback.save(ADMIN,m,ADMIN.id(),data)).isEqualTo(confirmation);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM t_review_input WHERE month=? AND revision=1 AND source_key='after-sign'
            """,Integer.class,m)).isZero();
        assertThat(query.sheet(ADMIN,m,ADMIN.id(),"1")).containsEntry("selfConfirmation","核对无误")
            .containsEntry("total",ready.get("total"));
    }

    @Test
    void confirmedUserDoesNotBlockOtherUsersButRejectsChangedEvidence() {
        activate();
        var m=LocalDate.of(2026,12,1);
        db.update("INSERT INTO t_review_assignment(user_id,effective_month,role_id,version,changed_by,changed_at) VALUES(?,?,-101,1,?,UTC_TIMESTAMP(3))",ADMIN.id(),m,ADMIN.id());
        reviews.calculate(ADMIN,m,java.util.Map.of("requestId","first"));
        db.update("UPDATE t_review_sheet SET self_confirmation='signed' WHERE user_id=?",USER.id());
        var event=new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
            .put("requestId","other").put("revision","1").put("version","0")
            .put("indicator","STANDARD").put("confirmedZero",true);
        event.putArray("events");
        assertThat(reviews.events(ADMIN,m,ADMIN.id(),event).path("revision").asText()).isEqualTo("2");
        assertThat(query.sheet(ADMIN,m,USER.id(),"2")).containsEntry("selfConfirmation","signed");
        assertThatThrownBy(()->reviews.events(ADMIN,m,USER.id(),event.put("revision","2").put("requestId","self")))
            .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.status().value()).isEqualTo(409));
        assertThat(db.queryForObject("SELECT revision FROM t_review_period WHERE month=?",Long.class,m)).isEqualTo(2L);
    }

    private Member member(String month) {
        var page = roles.members(ADMIN, month, null, null, USER.id(), 1, 20);
        assertThat(page.items()).hasSize(1);
        return page.items().getFirst();
    }

    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;

    private Assignment request(String key, String code, String version) {
        var row = json.valueToTree(member(null));
        var input = json.createObjectNode().put("requestId",key);
        input.putObject("editContext").setAll(((com.fasterxml.jackson.databind.node.ObjectNode) row)
                .retain("mode","effectiveMonth","cutoverVersion"));
        input.putArray("changes").addObject().put("userId",ID).put("roleCode",code).put("version",version);
        return json.convertValue(input,Assignment.class);
    }

    @Test
    void stagesOnlyOneRoleAndNeverGrantsPermissions() {
        seed();
        assertThat(db.queryForList("""
                SELECT r.code FROM t_review_role r JOIN t_department d ON d.id=r.department_id
                WHERE d.dept_no='ROOT'
                """, String.class)).containsExactlyInAnyOrderElementsOf(CODES);
        var before = permissions.effectiveSnapshot(USER.id(), false);
        var initial = member("2026-12");
        assertThat(initial.version()).isEqualTo("0");
        assertThat(initial.roleCode()).isNull();
        var first = request("review-stage", "SUPPORT_MEMBER", "0");
        var saved = roles.assign(ADMIN, first);
        assertThat(roles.assign(ADMIN, first)).isEqualTo(saved);
        assertThat(saved.getFirst().nextRoleCode()).isEqualTo("SUPPORT_MEMBER");
        assertThat(saved.getFirst().effectiveMonth()).isNull();
        assertThat(saved.getFirst().roleCode()).isNull();
        var pending=roles.changes(ADMIN,USER.id(),null,1,10).items().getFirst();
        assertThat(pending.isPreset()).isTrue();
        assertThat(pending.effectiveMonth()).isNull();
        assertThat(roles.changes(ADMIN,USER.id(),"2026-12",1,10).total()).isZero();
        var removed = roles.assign(ADMIN, request("review-clear", null, saved.getFirst().version()));
        assertThat(removed.getFirst().nextRoleCode()).isNull();
        assertThat(permissions.effectiveSnapshot(USER.id(), false)).isEqualTo(before);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM t_operation_log WHERE actor_id=? AND target_type='REVIEW_REQUEST'",
                Integer.class, ADMIN.id())).isEqualTo(2);
    }

    @Test
    void rejectsSixPairsWithoutPartialAssignment() {
        seed();
        for (int i = 0; i < CODES.size(); i++) {
            for (int j = i + 1; j < CODES.size(); j++) {
                var pair = new Assignment("pair-" + i + "-" + j, List.of(
                        new Change(ID, CODES.get(i), "0"), new Change(ID, CODES.get(j), "0")));
                assertThatThrownBy(() -> roles.assign(ADMIN, pair)).isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.status().value()).isIn(409, 422));
            }
        }
        assertThat(member("2026-12").version()).isEqualTo("0");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM t_review_assignment WHERE user_id=?",
                Integer.class, USER.id())).isZero();
    }

    @Test
    void checksAuthorizationBeforeReplayAndRejectsDifferentPayload() {
        seed();
        var command = request("role-key", "RD_MEMBER", "0");
        roles.assign(ADMIN, command);
        var demoted = new CurrentUser(ADMIN.id(), ADMIN.userNo(), ADMIN.displayName(), false);
        assertThatThrownBy(() -> roles.assign(demoted, command)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.status().value()).isEqualTo(403));
        assertThatThrownBy(() -> roles.assign(ADMIN, request("role-key", "RD_LEAD", "0")))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status().value()).isEqualTo(409));
        assertThat(member("2026-12").nextRoleCode()).isEqualTo("RD_MEMBER");
    }

    @Test
    void monthChangedWhileAcquiringPersonnelLocksRejectsWholeBatch() {
        seed();
        db.update("""
                UPDATE t_review_cutover SET state='ACTIVE',activation_month='2026-12-01',archive_batch='isolated',
                    check_summary=JSON_OBJECT('test',true) WHERE id=1
                """);
        var first=request("locked","RD_MEMBER","0");
        var batch=new Assignment(first.requestId(),List.of(first.changes().getFirst(),
                new Change(Long.toString(ADMIN.id()),"RD_LEAD","0")),first.editContext());
        org.mockito.Mockito.doAnswer(call->{
            Object locked=call.callRealMethod();
            calendar.set(JANUARY);
            return locked;
        }).when(assignments).lockUsers(org.mockito.ArgumentMatchers.anySet());
        assertThatThrownBy(()->roles.assign(ADMIN,batch)).isInstanceOfSatisfying(ApiException.class,
                ex->assertThat(ex.status().value()).isEqualTo(409));
        assertThat(db.queryForObject("SELECT COUNT(*) FROM t_review_assignment WHERE user_id IN (?,?)",
                Integer.class,USER.id(),ADMIN.id())).isZero();
        assertThat(roles.changes(ADMIN,USER.id(),null,1,10).total()).isZero();
        assertThat(member(null).effectiveMonth()).isEqualTo("2027-01");
        assertThat(roles.assign(ADMIN,request("retry-after-lock","RD_MEMBER","0"))
                .getFirst().effectiveMonth()).isEqualTo("2027-01");
    }

    @Test
    void currentAssignmentsPreserveScheduledCancellationAndReplayAcrossYears() {
        seed();
        db.update("""
                UPDATE t_review_cutover SET state='ACTIVE',activation_month='2026-12-01',archive_batch='isolated',
                    check_summary=JSON_OBJECT('test',true) WHERE id=1
                """);
        var first = roles.assign(ADMIN,request("first-month","SUPPORT_MEMBER","0")).getFirst();
        assertThat(first.effectiveMonth()).isEqualTo("2026-12");
        db.update("""
            INSERT INTO t_review_assignment(user_id,effective_month,role_id,version,changed_by,changed_at)
            VALUES(?,'2027-01-01',NULL,2,?,UTC_TIMESTAMP(3))
            """,USER.id(),ADMIN.id());
        assertThat(member(null).version()).isEqualTo("1");
        var move=request("move","RD_MEMBER","1");
        var changed=roles.assign(ADMIN,move).getFirst();
        assertThat(changed.version()).isEqualTo("3");
        assertThat(changed.nextRoleCode()).isNull();
        assertThat(member(null).roleCode()).isEqualTo("RD_MEMBER");
        assertThat(roles.assign(ADMIN,request("same","RD_MEMBER","3")).getFirst().version()).isEqualTo("3");
        roles.assign(ADMIN,request("cancel",null,"3"));
        assertThat(member(null).roleCode()).isNull();
        roles.assign(ADMIN,request("restore","RD_LEAD","4"));
        assertThat(member("2026-11").roleCode()).isNull();
        var stale=request("stale","SUPPORT_LEAD","5");
        calendar.set(JANUARY);
        assertThat(roles.assign(ADMIN,move)).containsExactly(changed);
        assertThat(member(null).version()).isEqualTo("2");
        assertThat(member(null).roleCode()).isNull();
        assertThat(member("2026-12").roleCode()).isEqualTo("RD_LEAD");
        assertThatThrownBy(()->roles.assign(ADMIN,stale)).isInstanceOfSatisfying(ApiException.class,
                ex->assertThat(ex.status().value()).isEqualTo(409));
        assertThat(db.queryForObject("SELECT role_seq FROM t_review_refresh WHERE month='2026-12-01'",Long.class)).isEqualTo(4);
        assertThat(db.queryForObject("SELECT count(*) FROM t_review_role_change WHERE user_id=?",Long.class,USER.id())).isEqualTo(4);
        assertThat(roles.assign(ADMIN,request("retry","SUPPORT_LEAD","2")).getFirst().version()).isEqualTo("6");
    }

    @Test
    void roleAndPersonAssignmentsShareTemplatesWithoutGrantingScores() {
        seed();
        var month = LocalDate.of(2026, 12, 1);
        var catalog = roles.catalog(ADMIN);
        assertThat(catalog).extracting(row -> row.get("code")).containsExactlyInAnyOrderElementsOf(CODES);
        assertThat(catalog).allSatisfy(row -> assertThat(row.get("department")).isEqualTo("研发部"));
        access.person(USER, USER.id());
        assertThat(previews.sheet(USER, month, USER.id())).containsEntry("state", "PENDING")
                .containsEntry("reason", "请核对绩效角色").containsEntry("lines", List.of());
        String version = "0";
        int rows = 0;
        for (var code : CODES) {
            boolean lead = code.endsWith("_LEAD");
            boolean support = code.startsWith("SUPPORT");
            version = roles.assign(ADMIN, request("role-" + code, code, version)).getFirst().version();
            assertThat(member("2026-12").nextRoleCode()).isEqualTo(code);
            assertThat(roles.members(ADMIN, "2026-12", code, USER.userNo(), null, 1, 20).items())
                    .extracting(Member::userId).containsExactly(ID);
            var response = previews.list(USER, month, code, USER.userNo(), 1, 20);
            assertThat(response).containsEntry("periodState", "PREVIEW").containsEntry("revision", null);
            assertThat(((PageResult<?>) response.get("page")).total()).isOne();
            var sheet = previews.sheet(USER, month, USER.id());
            assertThat(sheet).containsEntry("roleCode", code).containsEntry("state", "PREVIEW")
                    .containsEntry("total", null).containsEntry("revision", null);
            var lines = ((List<?>) sheet.get("lines")).stream().map(ReviewTemplateRow.class::cast).toList();
            rows += lines.size();
            assertThat(lines).hasSize(lead ? 7 : 6);
            assertThat(lines.stream().filter(line -> line.weight() != null).mapToInt(ReviewTemplateRow::weight).sum())
                    .isEqualTo(100);
            assertThat(lines.subList(0, 2)).extracting(ReviewTemplateRow::weight)
                    .containsExactly(support ? 50 : 20, support ? 20 : 50);
            assertThat(lines.subList(0, 2)).allSatisfy(line ->
                    assertThat(line.formula()).startsWith(lead ? "整组去重" : "个人"));
            assertThat(lines.stream().anyMatch(line -> line.indicator().equals("MANAGEMENT"))).isEqualTo(lead);
            assertThat(lines.getLast().indicator()).isEqualTo("PROPOSAL");
            assertThat(lines.getLast().weight()).isNull();
            assertThat(lines).allSatisfy(line -> {
                assertThat(line.score()).isNull();
                assertThat(line.actual()).isNull();
            });
        }
        assertThat(rows).isEqualTo(26);
        roles.assign(ADMIN, request("person-clear", null, version));
        assertThat(roles.members(ADMIN, "2026-12", "UNASSIGNED", USER.userNo(), null, 1, 20).items())
                .extracting(Member::userId).containsExactly(ID);
        assertThat(previews.sheet(USER, month, USER.id())).containsEntry("state", "PENDING");
    }

    @Test
    void respectsScopeAndReturnsAnEmptyFutureMonth() {
        seed();
        var next = LocalDate.of(2027, 1, 1);
        assertThat(db.update("""
                UPDATE t_role_data_scope SET scope_code='SELF'
                WHERE module_code='PERFORMANCE' AND role_id=(SELECT id FROM t_role WHERE role_code='RD_ENGINEER')
                """)).isOne();
        access.view(USER);
        access.person(USER, USER.id());
        assertThatThrownBy(() -> access.person(USER, ADMIN.id())).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.status().value()).isEqualTo(404));
        var visible = (PageResult<?>) previews.list(USER, next.minusMonths(1), null, null, 1, 20).get("page");
        assertThat(visible.total()).isOne();
        assertThatThrownBy(() -> roles.catalog(USER)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.status().value()).isEqualTo(403));
        var response = previews.list(USER, next, null, null, 1, 20);
        assertThat(response).containsEntry("cutoffDate", null);
        assertThat(((PageResult<?>) response.get("page")).total()).isZero();
        assertThatThrownBy(() -> previews.sheet(USER, next, USER.id())).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.status().value()).isEqualTo(404));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void competingInitialAssignmentsCommitExactlyOnce() throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            seed();
            var outcomes = CODES.subList(0, 2).stream().map(code -> pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                try {
                    roles.assign(ADMIN, request("race-" + code, code, "0"));
                    return 200;
                } catch (ApiException e) {
                    return e.status().value();
                }
            })).toList();
            assertThat(List.of(outcomes.getFirst().get(30, TimeUnit.SECONDS),
                    outcomes.getLast().get(30, TimeUnit.SECONDS))).containsExactlyInAnyOrder(200, 409);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM t_review_write_request WHERE actor_id=?",
                    Integer.class, ADMIN.id())).isOne();
        } finally {
            db.update("DELETE FROM t_operation_log WHERE actor_id=?", ADMIN.id());
            db.update("DELETE FROM t_review_write_request WHERE actor_id=?", ADMIN.id());
            db.update("DELETE FROM t_review_role_change WHERE actor_id=?", ADMIN.id());
            db.update("DELETE FROM t_review_assignment WHERE user_id=?", USER.id());
            db.update("DELETE FROM t_user_role WHERE user_id IN (?,?)", USER.id(), ADMIN.id());
            db.update("DELETE FROM t_user WHERE id IN (?,?)", USER.id(), ADMIN.id());
        }
    }
}
