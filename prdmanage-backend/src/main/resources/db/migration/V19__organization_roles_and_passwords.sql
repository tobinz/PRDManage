START TRANSACTION;

UPDATE t_department
SET name = '研发部', parent_id = NULL, status = 'ACTIVE', sort_order = 10,
    update_time = UTC_TIMESTAMP(3), version = version + 1
WHERE dept_no = 'ROOT';

-- Reuse matching department IDs to preserve members and role assignments.
WITH departments AS (
    SELECT 'OPS' AS dept_no, '运维部' AS name, 20 AS sort_order
    UNION ALL SELECT 'SALES', '销售部', 30
    UNION ALL SELECT 'PROCUREMENT', '采购部', 40
    UNION ALL SELECT 'SUPPORT', '支撑部', 50
    UNION ALL SELECT 'FEIYUE', '飞阅公司', 60
)
UPDATE t_department d
JOIN departments target ON d.dept_no = target.dept_no
    OR (d.name = target.name AND d.dept_no NOT IN ('ROOT', 'OPS', 'SALES', 'PROCUREMENT', 'SUPPORT', 'FEIYUE'))
LEFT JOIN t_department coded ON coded.dept_no = target.dept_no
SET d.dept_no = target.dept_no, d.name = target.name, d.parent_id = NULL, d.status = 'ACTIVE',
    d.sort_order = target.sort_order, d.update_time = UTC_TIMESTAMP(3), d.version = d.version + 1
WHERE d.dept_no = target.dept_no OR coded.id IS NULL;

INSERT INTO t_department (dept_no, name, status, sort_order, create_time, update_time)
WITH departments AS (
    SELECT 'OPS' AS dept_no, '运维部' AS name, 20 AS sort_order
    UNION ALL SELECT 'SALES', '销售部', 30
    UNION ALL SELECT 'PROCUREMENT', '采购部', 40
    UNION ALL SELECT 'SUPPORT', '支撑部', 50
    UNION ALL SELECT 'FEIYUE', '飞阅公司', 60
)
SELECT target.dept_no, target.name, 'ACTIVE', target.sort_order, UTC_TIMESTAMP(3), UTC_TIMESTAMP(3)
FROM departments target
LEFT JOIN t_department existing ON existing.dept_no = target.dept_no
WHERE existing.id IS NULL;

INSERT IGNORE INTO t_department_role (department_id, role_id, create_time)
SELECT d.id, r.id, UTC_TIMESTAMP(3)
FROM t_department d JOIN t_role r ON r.role_code = 'COLLABORATOR'
WHERE d.dept_no IN ('OPS', 'SALES', 'PROCUREMENT', 'SUPPORT', 'FEIYUE') AND d.version = 0;

UPDATE t_role SET sort_order = 80, update_time = UTC_TIMESTAMP(3), version = version + 1
WHERE role_code = 'COLLABORATOR';

-- Updating the version distinguishes existing roles from new roles that need seed permissions.
WITH roles AS (
    SELECT 'PRODUCT_MANAGER' AS role_code, '产品经理' AS name, 30 AS sort_order
    UNION ALL SELECT 'OPS_ADMIN', '运维管理员', 40
    UNION ALL SELECT 'OPS_ENGINEER', '运维工程师', 50
    UNION ALL SELECT 'SALES_MANAGER', '销售经理', 60
    UNION ALL SELECT 'SALES_ADMIN', '销售管理员', 70
)
UPDATE t_role r JOIN roles target ON target.role_code = r.role_code
SET r.name = target.name, r.role_source = 'BUILTIN', r.status = 'ACTIVE',
    r.sort_order = target.sort_order, r.update_time = UTC_TIMESTAMP(3), r.version = r.version + 1;

INSERT INTO t_role (role_code, name, role_source, description, sort_order, status, create_time, update_time)
WITH roles AS (
    SELECT 'PRODUCT_MANAGER' AS role_code, '产品经理' AS name, '负责产品规划、需求统筹与跨部门协作' AS description, 30 AS sort_order
    UNION ALL SELECT 'OPS_ADMIN', '运维管理员', '负责运维管理、工单与交付统筹', 40
    UNION ALL SELECT 'OPS_ENGINEER', '运维工程师', '参与运维支持、交付与工单处理', 50
    UNION ALL SELECT 'SALES_MANAGER', '销售经理', '负责客户销售、售前支持与项目跟进', 60
    UNION ALL SELECT 'SALES_ADMIN', '销售管理员', '负责销售台账、售前与项目协同管理', 70
)
SELECT target.role_code, target.name, 'BUILTIN', target.description, target.sort_order, 'ACTIVE',
    UTC_TIMESTAMP(3), UTC_TIMESTAMP(3)
FROM roles target
LEFT JOIN t_role existing ON existing.role_code = target.role_code
WHERE existing.id IS NULL;

-- Seed fresh roles from the default collaboration catalog so grants remain independent of local edits.
INSERT INTO t_role_permission (role_id, module_code, permission_kind, permission_code, create_time)
WITH modules AS (
    SELECT 'WORKBENCH' AS code, '' AS writes
    UNION ALL SELECT 'ANALYTICS', ''
    UNION ALL SELECT 'RD_PROJECT', 'CREATE,EDIT,DELETE,EXPORT'
    UNION ALL SELECT 'RD_TASK', 'CREATE,EDIT,DELETE,EXPORT'
    UNION ALL SELECT 'ISSUE', 'CREATE,EDIT,EXPORT'
    UNION ALL SELECT 'PRESALES_SUPPORT', 'CREATE,EDIT,EXPORT'
    UNION ALL SELECT 'INTEGRATION_PROJECT', 'CREATE,EDIT,DELETE,EXPORT'
    UNION ALL SELECT 'INTEGRATION_TASK', 'CREATE,EDIT'
    UNION ALL SELECT 'PRODUCT', 'CREATE,EDIT,EXPORT'
    UNION ALL SELECT 'DEVICE_MODEL', 'CREATE,EDIT,DELETE,EXPORT'
    UNION ALL SELECT 'DOCUMENT', 'CREATE,EDIT'
    UNION ALL SELECT 'COMMENT', 'CREATE,EDIT,DELETE'
), permissions AS (
    SELECT 'MENU' AS kind, 'VISIBLE' AS code UNION ALL SELECT 'ACTION', 'VIEW'
    UNION ALL SELECT 'ACTION', 'CREATE' UNION ALL SELECT 'ACTION', 'EDIT'
    UNION ALL SELECT 'ACTION', 'DELETE' UNION ALL SELECT 'ACTION', 'EXPORT'
)
SELECT r.id, m.code, p.kind, p.code, UTC_TIMESTAMP(3)
FROM t_role r CROSS JOIN modules m CROSS JOIN permissions p
WHERE r.role_code IN ('PRODUCT_MANAGER', 'OPS_ADMIN', 'OPS_ENGINEER', 'SALES_MANAGER', 'SALES_ADMIN')
  AND r.version = 0
  AND (p.code IN ('VISIBLE', 'VIEW') OR FIND_IN_SET(p.code, m.writes));

INSERT INTO t_role_data_scope (role_id, module_code, scope_code, create_time, update_time)
SELECT r.id, p.module_code,
    CASE WHEN p.module_code IN ('WORKBENCH', 'ANALYTICS', 'DOCUMENT', 'COMMENT')
         THEN 'NOT_APPLICABLE' ELSE 'ALL' END,
    UTC_TIMESTAMP(3), UTC_TIMESTAMP(3)
FROM t_role r JOIN t_role_permission p ON p.role_id = r.id
WHERE r.role_code IN ('PRODUCT_MANAGER', 'OPS_ADMIN', 'OPS_ENGINEER', 'SALES_MANAGER', 'SALES_ADMIN')
  AND r.version = 0 AND p.permission_kind = 'ACTION' AND p.permission_code = 'VIEW';

-- Keep the credential constant out of the statement that updates user records.
SET @v19_initial_password_hash = '$2a$10$aaEl5gQfSQXDv/pRTOY7F..VKYzmXVN6v0JIgjj5aiLvOvV9fUUEi';

UPDATE t_user
SET password_hash = @v19_initial_password_hash,
    session_epoch = session_epoch + 1, version = version + 1, update_time = UTC_TIMESTAMP(3)
WHERE password_hash IS NULL AND is_system_admin = FALSE;

SET @v19_initial_password_hash = NULL;

COMMIT;
