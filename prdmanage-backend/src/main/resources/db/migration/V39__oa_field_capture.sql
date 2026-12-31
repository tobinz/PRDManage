-- 009. Immutable per-run OA source evidence. No call to OA or reconstruction of past runs.
CREATE TABLE t_oa_field_batch (
    workflow_type VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id BIGINT NOT NULL,
    issue_run_id BIGINT,
    support_run_id BIGINT,
    origin VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_date DATE,
    dispatch_at DATETIME(3),
    received_at DATETIME(3),
    PRIMARY KEY (workflow_type,run_id),
    UNIQUE (issue_run_id),
    UNIQUE (support_run_id),
    FOREIGN KEY (issue_run_id) REFERENCES t_oa_sync_run(id),
    FOREIGN KEY (support_run_id) REFERENCES t_presales_oa_sync_run(id),
    CHECK ((workflow_type='BSCM04' AND issue_run_id IS NOT NULL AND issue_run_id=run_id AND support_run_id IS NULL)
        OR (workflow_type IN ('COM04','SER01','BSAL05','SER02') AND support_run_id IS NOT NULL
            AND support_run_id=run_id AND issue_run_id IS NULL)),
    CHECK (origin IN ('MANUAL','SCHEDULED','INITIAL')),
    CHECK (origin<>'INITIAL' OR request_date IS NULL),
    CHECK (received_at IS NULL OR dispatch_at IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE t_oa_field_init (
    workflow_type VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    state VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'NEW',
    version BIGINT NOT NULL DEFAULT 0,
    last_run_id BIGINT,
    updated_by BIGINT,
    updated_at DATETIME(3),
    reason_code VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin,
    FOREIGN KEY (workflow_type,last_run_id) REFERENCES t_oa_field_batch(workflow_type,run_id),
    FOREIGN KEY (updated_by) REFERENCES t_user(id),
    CHECK (workflow_type IN ('COM04','SER01','BSAL05','BSCM04','SER02')),
    CHECK (state IN ('NEW','RUNNING','RETRYABLE','SUCCEEDED') AND version>=0),
    CHECK (state NOT IN ('RUNNING','SUCCEEDED') OR last_run_id IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

INSERT INTO t_oa_field_init(workflow_type) VALUES ('COM04'),('SER01'),('BSAL05'),('BSCM04'),('SER02');

CREATE TABLE t_oa_field_document (
    workflow_type VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id BIGINT NOT NULL,
    danh_key VARCHAR(64) NOT NULL,
    issue_id BIGINT,
    support_id BIGINT,
    row_count INT NOT NULL,
    captured_at DATETIME(3) NOT NULL,
    PRIMARY KEY (workflow_type,run_id,danh_key),
    KEY ix_oa_field_history (workflow_type,danh_key,run_id),
    FOREIGN KEY (workflow_type,run_id) REFERENCES t_oa_field_batch(workflow_type,run_id),
    FOREIGN KEY (issue_id) REFERENCES t_issue_oa_source(issue_id),
    FOREIGN KEY (support_id) REFERENCES t_presales_oa_source(support_id),
    CHECK ((workflow_type='BSCM04' AND issue_id IS NOT NULL AND support_id IS NULL)
        OR (workflow_type<>'BSCM04' AND support_id IS NOT NULL AND issue_id IS NULL)),
    CHECK (row_count>0 AND CHAR_LENGTH(danh_key)>0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE t_oa_field_bscm04 (
    workflow_type VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id BIGINT NOT NULL,
    source_line INT NOT NULL,
    danh_key VARCHAR(64) NOT NULL,
    detail_no INT NOT NULL,
    danh LONGTEXT,
    danh_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    nodename LONGTEXT,
    nodename_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    shenqrq LONGTEXT,
    shenqrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    qicr LONGTEXT,
    qicr_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    shenqr LONGTEXT,
    shenqr_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    yunwjc LONGTEXT,
    yunwjc_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    yujjcrq LONGTEXT,
    yujjcrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    kehmc LONGTEXT,
    kehmc_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    chanpxh LONGTEXT,
    chanpxh_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    yujwcrq LONGTEXT,
    yujwcrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    xiangxms LONGTEXT,
    xiangxms_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    xiangmjb LONGTEXT,
    xiangmjb_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    wentclgcs LONGTEXT,
    wentclgcs_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    yunwcl LONGTEXT,
    yunwcl_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    xiugdm LONGTEXT,
    xiugdm_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    renwulx LONGTEXT,
    renwulx_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    dingzhidjlx LONGTEXT,
    dingzhidjlx_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    chuliwent02 LONGTEXT,
    chuliwent02_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    chuliwent03 LONGTEXT,
    chuliwent03_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    shijwcrq LONGTEXT,
    shijwcrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    liuczt LONGTEXT,
    liuczt_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    guidrq LONGTEXT,
    guidrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (workflow_type,run_id,source_line),
    UNIQUE (workflow_type,run_id,danh_key,detail_no),
    FOREIGN KEY (workflow_type,run_id,danh_key) REFERENCES t_oa_field_document(workflow_type,run_id,danh_key),
    CHECK (workflow_type='BSCM04'),
    CHECK (source_line>0 AND detail_no>0),
    CHECK ((danh_kind IN ('MISSING','NULL','CONFLICT') AND danh IS NULL)
        OR (danh_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND danh IS NOT NULL)),
    CHECK ((nodename_kind IN ('MISSING','NULL','CONFLICT') AND nodename IS NULL)
        OR (nodename_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND nodename IS NOT NULL)),
    CHECK ((shenqrq_kind IN ('MISSING','NULL','CONFLICT') AND shenqrq IS NULL)
        OR (shenqrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND shenqrq IS NOT NULL)),
    CHECK ((qicr_kind IN ('MISSING','NULL','CONFLICT') AND qicr IS NULL)
        OR (qicr_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND qicr IS NOT NULL)),
    CHECK ((shenqr_kind IN ('MISSING','NULL','CONFLICT') AND shenqr IS NULL)
        OR (shenqr_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND shenqr IS NOT NULL)),
    CHECK ((yunwjc_kind IN ('MISSING','NULL','CONFLICT') AND yunwjc IS NULL)
        OR (yunwjc_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND yunwjc IS NOT NULL)),
    CHECK ((yujjcrq_kind IN ('MISSING','NULL','CONFLICT') AND yujjcrq IS NULL)
        OR (yujjcrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND yujjcrq IS NOT NULL)),
    CHECK ((kehmc_kind IN ('MISSING','NULL','CONFLICT') AND kehmc IS NULL)
        OR (kehmc_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND kehmc IS NOT NULL)),
    CHECK ((chanpxh_kind IN ('MISSING','NULL','CONFLICT') AND chanpxh IS NULL)
        OR (chanpxh_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND chanpxh IS NOT NULL)),
    CHECK ((yujwcrq_kind IN ('MISSING','NULL','CONFLICT') AND yujwcrq IS NULL)
        OR (yujwcrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND yujwcrq IS NOT NULL)),
    CHECK ((xiangxms_kind IN ('MISSING','NULL','CONFLICT') AND xiangxms IS NULL)
        OR (xiangxms_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND xiangxms IS NOT NULL)),
    CHECK ((xiangmjb_kind IN ('MISSING','NULL','CONFLICT') AND xiangmjb IS NULL)
        OR (xiangmjb_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND xiangmjb IS NOT NULL)),
    CHECK ((wentclgcs_kind IN ('MISSING','NULL','CONFLICT') AND wentclgcs IS NULL)
        OR (wentclgcs_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND wentclgcs IS NOT NULL)),
    CHECK ((yunwcl_kind IN ('MISSING','NULL','CONFLICT') AND yunwcl IS NULL)
        OR (yunwcl_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND yunwcl IS NOT NULL)),
    CHECK ((xiugdm_kind IN ('MISSING','NULL','CONFLICT') AND xiugdm IS NULL)
        OR (xiugdm_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND xiugdm IS NOT NULL)),
    CHECK ((renwulx_kind IN ('MISSING','NULL','CONFLICT') AND renwulx IS NULL)
        OR (renwulx_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND renwulx IS NOT NULL)),
    CHECK ((dingzhidjlx_kind IN ('MISSING','NULL','CONFLICT') AND dingzhidjlx IS NULL)
        OR (dingzhidjlx_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND dingzhidjlx IS NOT NULL)),
    CHECK ((chuliwent02_kind IN ('MISSING','NULL','CONFLICT') AND chuliwent02 IS NULL)
        OR (chuliwent02_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND chuliwent02 IS NOT NULL)),
    CHECK ((chuliwent03_kind IN ('MISSING','NULL','CONFLICT') AND chuliwent03 IS NULL)
        OR (chuliwent03_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND chuliwent03 IS NOT NULL)),
    CHECK ((shijwcrq_kind IN ('MISSING','NULL','CONFLICT') AND shijwcrq IS NULL)
        OR (shijwcrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND shijwcrq IS NOT NULL)),
    CHECK ((liuczt_kind IN ('MISSING','NULL','CONFLICT') AND liuczt IS NULL)
        OR (liuczt_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND liuczt IS NOT NULL)),
    CHECK ((guidrq_kind IN ('MISSING','NULL','CONFLICT') AND guidrq IS NULL)
        OR (guidrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND guidrq IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE t_oa_field_com04 (
    workflow_type VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id BIGINT NOT NULL,
    source_line INT NOT NULL,
    danh_key VARCHAR(64) NOT NULL,
    detail_no INT NOT NULL,
    danh LONGTEXT,
    danh_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    nodename LONGTEXT,
    nodename_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    shenqrq LONGTEXT,
    shenqrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    renwumc LONGTEXT,
    renwumc_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    zerenren LONGTEXT,
    zerenren_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    renwums LONGTEXT,
    renwums_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    jihuawcrq LONGTEXT,
    jihuawcrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    shijiwcsj LONGTEXT,
    shijiwcsj_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    renwuwcqk LONGTEXT,
    renwuwcqk_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    wanchengzt LONGTEXT,
    wanchengzt_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tjrq02 LONGTEXT,
    tjrq02_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    guidzt LONGTEXT,
    guidzt_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    guidrq LONGTEXT,
    guidrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (workflow_type,run_id,source_line),
    UNIQUE (workflow_type,run_id,danh_key,detail_no),
    FOREIGN KEY (workflow_type,run_id,danh_key) REFERENCES t_oa_field_document(workflow_type,run_id,danh_key),
    CHECK (workflow_type='COM04'),
    CHECK (source_line>0 AND detail_no>0),
    CHECK ((danh_kind IN ('MISSING','NULL','CONFLICT') AND danh IS NULL)
        OR (danh_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND danh IS NOT NULL)),
    CHECK ((nodename_kind IN ('MISSING','NULL','CONFLICT') AND nodename IS NULL)
        OR (nodename_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND nodename IS NOT NULL)),
    CHECK ((shenqrq_kind IN ('MISSING','NULL','CONFLICT') AND shenqrq IS NULL)
        OR (shenqrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND shenqrq IS NOT NULL)),
    CHECK ((renwumc_kind IN ('MISSING','NULL','CONFLICT') AND renwumc IS NULL)
        OR (renwumc_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND renwumc IS NOT NULL)),
    CHECK ((zerenren_kind IN ('MISSING','NULL','CONFLICT') AND zerenren IS NULL)
        OR (zerenren_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND zerenren IS NOT NULL)),
    CHECK ((renwums_kind IN ('MISSING','NULL','CONFLICT') AND renwums IS NULL)
        OR (renwums_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND renwums IS NOT NULL)),
    CHECK ((jihuawcrq_kind IN ('MISSING','NULL','CONFLICT') AND jihuawcrq IS NULL)
        OR (jihuawcrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND jihuawcrq IS NOT NULL)),
    CHECK ((shijiwcsj_kind IN ('MISSING','NULL','CONFLICT') AND shijiwcsj IS NULL)
        OR (shijiwcsj_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND shijiwcsj IS NOT NULL)),
    CHECK ((renwuwcqk_kind IN ('MISSING','NULL','CONFLICT') AND renwuwcqk IS NULL)
        OR (renwuwcqk_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND renwuwcqk IS NOT NULL)),
    CHECK ((wanchengzt_kind IN ('MISSING','NULL','CONFLICT') AND wanchengzt IS NULL)
        OR (wanchengzt_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND wanchengzt IS NOT NULL)),
    CHECK ((tjrq02_kind IN ('MISSING','NULL','CONFLICT') AND tjrq02 IS NULL)
        OR (tjrq02_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND tjrq02 IS NOT NULL)),
    CHECK ((guidzt_kind IN ('MISSING','NULL','CONFLICT') AND guidzt IS NULL)
        OR (guidzt_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND guidzt IS NOT NULL)),
    CHECK ((guidrq_kind IN ('MISSING','NULL','CONFLICT') AND guidrq IS NULL)
        OR (guidrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND guidrq IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE t_oa_field_ser01 (
    workflow_type VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id BIGINT NOT NULL,
    source_line INT NOT NULL,
    danh_key VARCHAR(64) NOT NULL,
    detail_no INT NOT NULL,
    danh LONGTEXT,
    danh_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    nodename LONGTEXT,
    nodename_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    shenqrq LONGTEXT,
    shenqrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    qicr LONGTEXT,
    qicr_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    shenqr LONGTEXT,
    shenqr_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    kehmc LONGTEXT,
    kehmc_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    renwclr LONGTEXT,
    renwclr_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    kefxqms LONGTEXT,
    kefxqms_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    yijian_rwfzr LONGTEXT,
    yijian_rwfzr_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    baogao1 LONGTEXT,
    baogao1_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    liuczt LONGTEXT,
    liuczt_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    guidrq LONGTEXT,
    guidrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tjrq05 LONGTEXT,
    tjrq05_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tjrq05d LONGTEXT,
    tjrq05d_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    yujwcrq LONGTEXT,
    yujwcrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (workflow_type,run_id,source_line),
    UNIQUE (workflow_type,run_id,danh_key,detail_no),
    FOREIGN KEY (workflow_type,run_id,danh_key) REFERENCES t_oa_field_document(workflow_type,run_id,danh_key),
    CHECK (workflow_type='SER01'),
    CHECK (source_line>0 AND detail_no>0),
    CHECK ((danh_kind IN ('MISSING','NULL','CONFLICT') AND danh IS NULL)
        OR (danh_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND danh IS NOT NULL)),
    CHECK ((nodename_kind IN ('MISSING','NULL','CONFLICT') AND nodename IS NULL)
        OR (nodename_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND nodename IS NOT NULL)),
    CHECK ((shenqrq_kind IN ('MISSING','NULL','CONFLICT') AND shenqrq IS NULL)
        OR (shenqrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND shenqrq IS NOT NULL)),
    CHECK ((qicr_kind IN ('MISSING','NULL','CONFLICT') AND qicr IS NULL)
        OR (qicr_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND qicr IS NOT NULL)),
    CHECK ((shenqr_kind IN ('MISSING','NULL','CONFLICT') AND shenqr IS NULL)
        OR (shenqr_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND shenqr IS NOT NULL)),
    CHECK ((kehmc_kind IN ('MISSING','NULL','CONFLICT') AND kehmc IS NULL)
        OR (kehmc_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND kehmc IS NOT NULL)),
    CHECK ((renwclr_kind IN ('MISSING','NULL','CONFLICT') AND renwclr IS NULL)
        OR (renwclr_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND renwclr IS NOT NULL)),
    CHECK ((kefxqms_kind IN ('MISSING','NULL','CONFLICT') AND kefxqms IS NULL)
        OR (kefxqms_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND kefxqms IS NOT NULL)),
    CHECK ((yijian_rwfzr_kind IN ('MISSING','NULL','CONFLICT') AND yijian_rwfzr IS NULL)
        OR (yijian_rwfzr_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND yijian_rwfzr IS NOT NULL)),
    CHECK ((baogao1_kind IN ('MISSING','NULL','CONFLICT') AND baogao1 IS NULL)
        OR (baogao1_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND baogao1 IS NOT NULL)),
    CHECK ((liuczt_kind IN ('MISSING','NULL','CONFLICT') AND liuczt IS NULL)
        OR (liuczt_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND liuczt IS NOT NULL)),
    CHECK ((guidrq_kind IN ('MISSING','NULL','CONFLICT') AND guidrq IS NULL)
        OR (guidrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND guidrq IS NOT NULL)),
    CHECK ((tjrq05_kind IN ('MISSING','NULL','CONFLICT') AND tjrq05 IS NULL)
        OR (tjrq05_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND tjrq05 IS NOT NULL)),
    CHECK ((tjrq05d_kind IN ('MISSING','NULL','CONFLICT') AND tjrq05d IS NULL)
        OR (tjrq05d_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND tjrq05d IS NOT NULL)),
    CHECK ((yujwcrq_kind IN ('MISSING','NULL','CONFLICT') AND yujwcrq IS NULL)
        OR (yujwcrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND yujwcrq IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE t_oa_field_bsal05 (
    workflow_type VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id BIGINT NOT NULL,
    source_line INT NOT NULL,
    danh_key VARCHAR(64) NOT NULL,
    detail_no INT NOT NULL,
    danh LONGTEXT,
    danh_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    shenqrq LONGTEXT,
    shenqrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    kehumc LONGTEXT,
    kehumc_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    jinchangqr LONGTEXT,
    jinchangqr_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    ruanjssnr LONGTEXT,
    ruanjssnr_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    jihrjdzrq LONGTEXT,
    jihrjdzrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    ruanjfzr LONGTEXT,
    ruanjfzr_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    chulsm LONGTEXT,
    chulsm_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    nodename LONGTEXT,
    nodename_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tijsj LONGTEXT,
    tijsj_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (workflow_type,run_id,source_line),
    UNIQUE (workflow_type,run_id,danh_key,detail_no),
    FOREIGN KEY (workflow_type,run_id,danh_key) REFERENCES t_oa_field_document(workflow_type,run_id,danh_key),
    CHECK (workflow_type='BSAL05'),
    CHECK (source_line>0 AND detail_no>0),
    CHECK ((danh_kind IN ('MISSING','NULL','CONFLICT') AND danh IS NULL)
        OR (danh_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND danh IS NOT NULL)),
    CHECK ((shenqrq_kind IN ('MISSING','NULL','CONFLICT') AND shenqrq IS NULL)
        OR (shenqrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND shenqrq IS NOT NULL)),
    CHECK ((kehumc_kind IN ('MISSING','NULL','CONFLICT') AND kehumc IS NULL)
        OR (kehumc_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND kehumc IS NOT NULL)),
    CHECK ((jinchangqr_kind IN ('MISSING','NULL','CONFLICT') AND jinchangqr IS NULL)
        OR (jinchangqr_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND jinchangqr IS NOT NULL)),
    CHECK ((ruanjssnr_kind IN ('MISSING','NULL','CONFLICT') AND ruanjssnr IS NULL)
        OR (ruanjssnr_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND ruanjssnr IS NOT NULL)),
    CHECK ((jihrjdzrq_kind IN ('MISSING','NULL','CONFLICT') AND jihrjdzrq IS NULL)
        OR (jihrjdzrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND jihrjdzrq IS NOT NULL)),
    CHECK ((ruanjfzr_kind IN ('MISSING','NULL','CONFLICT') AND ruanjfzr IS NULL)
        OR (ruanjfzr_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND ruanjfzr IS NOT NULL)),
    CHECK ((chulsm_kind IN ('MISSING','NULL','CONFLICT') AND chulsm IS NULL)
        OR (chulsm_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND chulsm IS NOT NULL)),
    CHECK ((nodename_kind IN ('MISSING','NULL','CONFLICT') AND nodename IS NULL)
        OR (nodename_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND nodename IS NOT NULL)),
    CHECK ((tijsj_kind IN ('MISSING','NULL','CONFLICT') AND tijsj IS NULL)
        OR (tijsj_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND tijsj IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE t_oa_field_ser02 (
    workflow_type VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id BIGINT NOT NULL,
    source_line INT NOT NULL,
    danh_key VARCHAR(64) NOT NULL,
    detail_no INT NOT NULL,
    danh LONGTEXT,
    danh_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    nodename LONGTEXT,
    nodename_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    shenqrq LONGTEXT,
    shenqrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    qicr LONGTEXT,
    qicr_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    shenqr LONGTEXT,
    shenqr_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    yonghmc LONGTEXT,
    yonghmc_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    kehxqms LONGTEXT,
    kehxqms_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    gongcscl LONGTEXT,
    gongcscl_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    yj LONGTEXT,
    yj_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fuwry LONGTEXT,
    fuwry_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    weihzj1 LONGTEXT,
    weihzj1_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    liuczt LONGTEXT,
    liuczt_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    guidrq LONGTEXT,
    guidrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tjrq05 LONGTEXT,
    tjrq05_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    yujwcrq LONGTEXT,
    yujwcrq_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (workflow_type,run_id,source_line),
    UNIQUE (workflow_type,run_id,danh_key,detail_no),
    FOREIGN KEY (workflow_type,run_id,danh_key) REFERENCES t_oa_field_document(workflow_type,run_id,danh_key),
    CHECK (workflow_type='SER02'),
    CHECK (source_line>0 AND detail_no>0),
    CHECK ((danh_kind IN ('MISSING','NULL','CONFLICT') AND danh IS NULL)
        OR (danh_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND danh IS NOT NULL)),
    CHECK ((nodename_kind IN ('MISSING','NULL','CONFLICT') AND nodename IS NULL)
        OR (nodename_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND nodename IS NOT NULL)),
    CHECK ((shenqrq_kind IN ('MISSING','NULL','CONFLICT') AND shenqrq IS NULL)
        OR (shenqrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND shenqrq IS NOT NULL)),
    CHECK ((qicr_kind IN ('MISSING','NULL','CONFLICT') AND qicr IS NULL)
        OR (qicr_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND qicr IS NOT NULL)),
    CHECK ((shenqr_kind IN ('MISSING','NULL','CONFLICT') AND shenqr IS NULL)
        OR (shenqr_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND shenqr IS NOT NULL)),
    CHECK ((yonghmc_kind IN ('MISSING','NULL','CONFLICT') AND yonghmc IS NULL)
        OR (yonghmc_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND yonghmc IS NOT NULL)),
    CHECK ((kehxqms_kind IN ('MISSING','NULL','CONFLICT') AND kehxqms IS NULL)
        OR (kehxqms_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND kehxqms IS NOT NULL)),
    CHECK ((gongcscl_kind IN ('MISSING','NULL','CONFLICT') AND gongcscl IS NULL)
        OR (gongcscl_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND gongcscl IS NOT NULL)),
    CHECK ((yj_kind IN ('MISSING','NULL','CONFLICT') AND yj IS NULL)
        OR (yj_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND yj IS NOT NULL)),
    CHECK ((fuwry_kind IN ('MISSING','NULL','CONFLICT') AND fuwry IS NULL)
        OR (fuwry_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND fuwry IS NOT NULL)),
    CHECK ((weihzj1_kind IN ('MISSING','NULL','CONFLICT') AND weihzj1 IS NULL)
        OR (weihzj1_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND weihzj1 IS NOT NULL)),
    CHECK ((liuczt_kind IN ('MISSING','NULL','CONFLICT') AND liuczt IS NULL)
        OR (liuczt_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND liuczt IS NOT NULL)),
    CHECK ((guidrq_kind IN ('MISSING','NULL','CONFLICT') AND guidrq IS NULL)
        OR (guidrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND guidrq IS NOT NULL)),
    CHECK ((tjrq05_kind IN ('MISSING','NULL','CONFLICT') AND tjrq05 IS NULL)
        OR (tjrq05_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND tjrq05 IS NOT NULL)),
    CHECK ((yujwcrq_kind IN ('MISSING','NULL','CONFLICT') AND yujwcrq IS NULL)
        OR (yujwcrq_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND yujwcrq IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE t_oa_field_variant (
    workflow_type VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id BIGINT NOT NULL,
    danh_key VARCHAR(64) NOT NULL,
    source_line INT NOT NULL,
    field_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    occurrence_no INT NOT NULL,
    original_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    value_kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    value_text LONGTEXT,
    PRIMARY KEY (workflow_type,run_id,source_line,field_key,occurrence_no),
    FOREIGN KEY (workflow_type,run_id,danh_key) REFERENCES t_oa_field_document(workflow_type,run_id,danh_key),
    CHECK (occurrence_no>0 AND source_line>0 AND field_key=LOWER(original_key)),
    CHECK ((value_kind='NULL' AND value_text IS NULL)
        OR (value_kind IN ('STRING','NUMBER','BOOLEAN','OBJECT','ARRAY') AND value_text IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
