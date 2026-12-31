-- T097. Import via real-009.cjs only. One disposable, migrated, empty database.
SET @check009=IF(DATABASE()='prdmanage_review_e2e7' AND @@port=23437
 AND (SELECT COUNT(*) FROM t_user)=1
 AND (SELECT COUNT(*) FROM t_review_period)=0
 AND (SELECT COUNT(*) FROM t_review_cutover WHERE state='DISABLED')=1
 AND (SELECT COUNT(*) FROM t_oa_field_init WHERE state='NEW' AND version=0)=5
 AND (SELECT COUNT(*) FROM t_oa_field_batch)=0
 AND (SELECT COUNT(*) FROM t_review_observation)=0
 AND LENGTH(@fixture_hash)=60,'SELECT 1','SIGNAL NOT_ISOLATED_009');
PREPARE verify009 FROM @check009;
EXECUTE verify009;
DEALLOCATE PREPARE verify009;

START TRANSACTION;
SET @moment=UTC_TIMESTAMP(3);
SET @first=DATE_FORMAT(@moment+INTERVAL 8 HOUR,'%Y-%m-01');
-- Avoid inherited collaborator grants on the default department.
INSERT INTO t_department(dept_no,name,status,create_time,update_time)
 VALUES ('ISO009','隔离验收部','ACTIVE',@moment,@moment);
SET @dep=LAST_INSERT_ID();
INSERT INTO t_user(id,user_no,display_name,department_id,status,is_system_admin,password_hash,create_time,update_time)
 VALUES (990900,'test009admin','隔离管理员',@dep,'ACTIVE',1,@fixture_hash,@moment,@moment),
 (990901,'test009member','隔离处理甲',@dep,'ACTIVE',0,'!no-login',@moment,@moment),
 (990902,'test009source','隔离来源查看',@dep,'ACTIVE',0,@fixture_hash,@moment,@moment),
 (990903,'test009self','隔离受限查看',@dep,'ACTIVE',0,@fixture_hash,@moment,@moment),
 (990904,'test009full','隔离绩效复核',@dep,'ACTIVE',0,@fixture_hash,@moment,@moment);
INSERT INTO t_role(role_code,name,role_source,status,create_time,update_time)
 VALUES ('OA009SOURCE','隔离来源查看','CUSTOM','ACTIVE',@moment,@moment),
 ('OA009SELF','隔离受限查看','CUSTOM','ACTIVE',@moment,@moment),
 ('OA009FULL','隔离绩效复核','CUSTOM','ACTIVE',@moment,@moment);
INSERT INTO t_user_role(user_id,role_id,create_time)
 SELECT CASE role_code WHEN 'SYS_ADMIN' THEN 990900 WHEN 'OA009SOURCE' THEN 990902
 WHEN 'OA009SELF' THEN 990903 ELSE 990904 END,id,@moment
 FROM t_role WHERE role_code IN ('SYS_ADMIN','OA009SOURCE','OA009SELF','OA009FULL');
INSERT INTO t_role_permission(role_id,module_code,permission_kind,permission_code,create_time)
 SELECT r.id,m.module_code,k.permission_kind,k.permission_code,@moment
 FROM t_role r CROSS JOIN (SELECT 'ISSUE' module_code UNION ALL SELECT 'PRESALES_SUPPORT'
     UNION ALL SELECT 'PERFORMANCE') m
 CROSS JOIN (SELECT 'MENU' permission_kind,'VISIBLE' permission_code UNION ALL SELECT 'ACTION','VIEW') k
 WHERE r.role_code IN ('OA009SOURCE','OA009SELF','OA009FULL')
 AND (r.role_code<>'OA009SOURCE' OR m.module_code<>'PERFORMANCE');
INSERT INTO t_role_data_scope(role_id,module_code,scope_code,create_time,update_time)
 SELECT r.id,p.module_code,IF(r.role_code='OA009SELF' AND p.module_code='PERFORMANCE','SELF','ALL'),@moment,@moment
 FROM t_role r JOIN t_role_permission p ON p.role_id=r.id AND p.permission_code='VIEW'
 WHERE r.role_code IN ('OA009SOURCE','OA009SELF','OA009FULL');
INSERT INTO t_review_roster_history(user_id,effective_month,department_id,display_name,employment_status,
 hire_date,departure_date,is_system_admin,verified,observed_at)
 SELECT id,@first,department_id,display_name,employment_status,hire_date,departure_date,is_system_admin,TRUE,@moment
 FROM t_user WHERE id=990901;
INSERT INTO t_review_assignment(user_id,effective_month,role_id,version,changed_by,changed_at)
 VALUES (990901,@first,-101,1,990900,@moment);
UPDATE t_review_cutover SET activation_month=@first,state='ACTIVE',archive_batch='isolated009',
 check_summary=JSON_OBJECT('fixture','009'),version=version+1 WHERE id=1 AND state='DISABLED';
COMMIT;
