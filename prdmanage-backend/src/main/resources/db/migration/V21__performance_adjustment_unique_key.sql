ALTER TABLE t_performance_adjustment
    ADD COLUMN business_key BIGINT GENERATED ALWAYS AS (COALESCE(business_id, 0)) STORED NOT NULL
        COMMENT '关联业务唯一键，其他类固定为 0' AFTER business_id,
    ADD CONSTRAINT uq_perf_adj_four_tuple UNIQUE (assessment_month, module_type, user_id, business_key);
