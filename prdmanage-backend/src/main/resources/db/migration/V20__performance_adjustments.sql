CREATE TABLE t_performance_adjustment (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '记录主键',
    user_id BIGINT NOT NULL COMMENT '被调整责任人 ID',
    assessment_month CHAR(6) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '考核月份（yyyyMM）',
    module_type VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '考核模块编码',
    business_id BIGINT COMMENT '关联业务记录 ID，其他类为空',
    adjustment_score DECIMAL(6,1) NOT NULL COMMENT '调整分值，正数加分、负数扣分',
    description TEXT NOT NULL COMMENT '调整说明',
    adjusted_by BIGINT NOT NULL COMMENT '登记或最近修改的操作人 ID',
    adjusted_on DATE NOT NULL COMMENT '登记或最近修改的业务日期（北京时间）',
    create_time DATETIME(3) NOT NULL COMMENT '记录创建时间（UTC）',
    update_time DATETIME(3) NOT NULL COMMENT '记录最近更新时间（UTC）',
    version BIGINT NOT NULL DEFAULT 0 COMMENT '记录乐观锁版本号',
    PRIMARY KEY (id),
    KEY ix_perf_adj_month_user (assessment_month, user_id, id),
    KEY ix_perf_adj_user_month (user_id, assessment_month, id),
    KEY ix_perf_adj_adjuster (adjusted_by, id),
    KEY ix_perf_adj_module_biz (module_type, business_id, assessment_month, id),
    CONSTRAINT fk_perf_adj_user FOREIGN KEY (user_id) REFERENCES t_user (id),
    CONSTRAINT fk_perf_adj_adjuster FOREIGN KEY (adjusted_by) REFERENCES t_user (id),
    CONSTRAINT ck_perf_adj_month CHECK (REGEXP_LIKE(assessment_month, '^[1-9][0-9]{3}(0[1-9]|1[0-2])$', 'c')),
    CONSTRAINT ck_perf_adj_module CHECK (module_type IN ('ISSUE', 'PRESALES_SUPPORT', 'RD_PROJECT', 'OTHER')),
    CONSTRAINT ck_perf_adj_business CHECK (
        (module_type = 'OTHER' AND business_id IS NULL)
        OR (module_type <> 'OTHER' AND business_id IS NOT NULL AND business_id > 0)
    ),
    CONSTRAINT ck_perf_adj_score CHECK (adjustment_score <> 0.0 AND adjustment_score BETWEEN -999.9 AND 999.9)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='月度绩效调整记录';

-- CREATE TABLE commits implicitly. Seed menu, action and scope rows in one separate transaction.
START TRANSACTION;

INSERT IGNORE INTO t_role_permission (role_id, module_code, permission_kind, permission_code, create_time)
SELECT r.id, 'PERFORMANCE_ADJUSTMENT', p.kind, p.code, UTC_TIMESTAMP(3)
FROM t_role r
CROSS JOIN (
    SELECT 'MENU' AS kind, 'VISIBLE' AS code
    UNION ALL SELECT 'ACTION', 'VIEW'
    UNION ALL SELECT 'ACTION', 'CREATE'
    UNION ALL SELECT 'ACTION', 'EDIT'
    UNION ALL SELECT 'ACTION', 'DELETE'
) p
WHERE r.role_code = 'SYS_ADMIN' OR (r.role_code = 'RD_ENGINEER' AND p.code IN ('VISIBLE', 'VIEW'));

INSERT IGNORE INTO t_role_data_scope (role_id, module_code, scope_code, create_time, update_time)
SELECT id, 'PERFORMANCE_ADJUSTMENT', 'ALL', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3)
FROM t_role WHERE role_code IN ('SYS_ADMIN', 'RD_ENGINEER');

COMMIT;
