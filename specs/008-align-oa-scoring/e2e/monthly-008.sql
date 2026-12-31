-- 008 v1.0.0, 2026-12-30. Load once after 005 monthly-roles.sql, before starting the Web scheduler.
SET @fixture008 = IF(DATABASE()='prdmanage_review_e2e7' AND @@port=23437
    AND (SELECT COUNT(*) FROM t_review_observation WHERE run_id=994201 AND workflow_type='SER01')=170
    AND (SELECT COUNT(*) FROM t_review_oa_fact WHERE run_id=994201 AND workflow_type='SER01'
        AND source_id BETWEEN 995001 AND 995170 AND expected_state IS NULL AND digest='live-fixture')=170
    AND (SELECT COUNT(*) FROM t_user WHERE id BETWEEN 994001 AND 994161)=161
    AND EXISTS(SELECT 1 FROM t_user WHERE id=991000 AND user_no='e2eadmin')
    AND EXISTS(SELECT 1 FROM t_review_cutover WHERE state='ACTIVE' AND activation_month='2026-11-01')
    AND EXISTS(SELECT 1 FROM t_review_assignment WHERE user_id=994159 AND effective_month='2027-01-01')
    AND NOT EXISTS(SELECT 1 FROM t_review_period WHERE month>='2026-12-01')
    AND NOT EXISTS(SELECT 1 FROM t_review_adjustment_change)
    AND NOT EXISTS(SELECT 1 FROM t_review_sheet WHERE self_confirmation IS NOT NULL OR approval IS NOT NULL),
    'SELECT 1','SIGNAL NOT_FIXTURE_008');
PREPARE verify008 FROM @fixture008;
EXECUTE verify008;
DEALLOCATE PREPARE verify008;

START TRANSACTION;
-- Shanghai 1 December. LIVE-001 is one day late. The remaining SER01 orders are on time.
UPDATE t_presales_oa_sync_run
   SET started_at='2026-11-30 16:00:00',finished_at='2026-11-30 16:00:00'
 WHERE id=994201 AND workflow_type='SER01';
UPDATE t_review_oa_fact
   SET observed_at='2026-11-30 16:00:00', completed_at='2026-11-30 16:00:00',
       plan_on=IF(danh='LIVE-001','2026-11-30','2026-12-01'),expected_state='VALUE',
       node_name=IF(danh='LIVE-001','05E 费用承担部门审批','06任务关闭'),
       digest=CONCAT('008-',danh)
 WHERE run_id=994201 AND workflow_type='SER01';
UPDATE t_presales_support s JOIN t_review_oa_fact f ON f.source_id=s.id AND f.workflow_type=s.workflow_type
   SET s.expected_completion_date=f.plan_on WHERE f.run_id=994201 AND s.workflow_type='SER01';

-- Same number, different workflow. Missing plan counts for volume only. The obsolete terminal node is excluded.
INSERT INTO t_presales_oa_sync_run(id,started_by,config_snapshot,status,stage,started_at,finished_at,total_count,workflow_type)
 VALUES (994208,991000,'{}','SUCCEEDED','DONE','2026-11-30 16:00:00','2026-11-30 16:00:00',2,'SER02');
INSERT INTO t_presales_support(id,workflow_type,support_no,title,status,proposed_by,proposed_on,expected_completion_date,
    requirement_html,create_time,update_time) VALUES
 (995171,'SER02','LIVE-001','售后归档','RESOLVED',991000,'2026-11-01',NULL,'','2026-11-01','2026-11-30 16:00:00'),
 (995172,'SER02','EXCLUDED-008','售后其他节点','RESOLVED',991000,'2026-11-01','2026-11-10','','2026-11-01','2026-11-30 16:00:00');
INSERT INTO t_presales_support_participant(support_id,role,user_id,create_time)
 VALUES (995171,'OWNER',993003,'2026-11-30 16:00:00'),(995172,'OWNER',991001,'2026-11-30 16:00:00');
INSERT INTO t_review_oa_fact(workflow_type,danh,source_id,run_id,observed_at,node_name,plan_on,completed_at,
    completion_field,digest,quality,owner_ids,source_title,expected_state)
 SELECT workflow_type,support_no,id,994208,'2026-11-30 16:00:00',IF(id=995171,'00归档','00结束'),
        expected_completion_date,'2026-11-30 16:00:00','TJRQ05',CONCAT('008-',support_no),'DONE',
        JSON_ARRAY(IF(id=995171,993003,991001)),title,IF(id=995171,'MISSING','VALUE')
 FROM t_presales_support WHERE id IN (995171,995172) AND workflow_type='SER02';
INSERT INTO t_review_observation SELECT workflow_type,run_id,danh,id FROM t_review_oa_fact WHERE run_id=994208;
INSERT INTO t_presales_oa_source(support_id,workflow_type,danh,raw_rows,synced_at,content_hash,applied_values)
 SELECT source_id,workflow_type,danh,
        JSON_ARRAY(JSON_OBJECT('DANH',danh,'NODENAME',node_name,'YUJWCRQ',plan_on,completion_field,'2026-12-01 00:00:00')),
        observed_at,digest,JSON_OBJECT()
 FROM t_review_oa_fact WHERE run_id IN (994201,994208);
COMMIT;
