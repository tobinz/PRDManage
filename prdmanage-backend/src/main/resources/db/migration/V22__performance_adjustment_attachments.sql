CREATE TABLE t_performance_adjustment_attachment (
    adjustment_id BIGINT NOT NULL COMMENT '绩效调整记录 ID',
    file_id BIGINT NOT NULL COMMENT '私有附件文件 ID',
    create_time DATETIME(3) NOT NULL COMMENT '附件绑定时间（UTC）',
    PRIMARY KEY (adjustment_id, file_id),
    UNIQUE KEY uq_perf_adj_attachment_file (file_id),
    CONSTRAINT fk_perf_adj_attachment_adjustment
        FOREIGN KEY (adjustment_id) REFERENCES t_performance_adjustment (id),
    CONSTRAINT fk_perf_adj_attachment_file FOREIGN KEY (file_id) REFERENCES t_file (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='绩效调整附件关联';
