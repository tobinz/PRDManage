-- 009 T006 / A19. MySQL 8.0.44, mysql --batch without --force.
-- Run immediately after migrating both clean and populated V38 fixtures, before starting
-- the application. A scalar subquery returning two rows raises MySQL 1242 (nonzero exit).
-- Compare baseline.sql outputs before/after for every old-table count and fingerprint.
-- Also compare the loopback fixture request counters to prove that no calls were made.
-- For a populated post-sync restore only, use --init-command="SET @oa009_restored=1"
-- and verify new payloads separately with reconcile.sql.

SELECT (SELECT 1 UNION ALL SELECT 0 WHERE
    (SELECT COUNT(*) FROM information_schema.tables
     WHERE table_schema=DATABASE() AND table_name LIKE 't!_oa!_field!_%' ESCAPE '!') <> 9
    OR (SELECT COUNT(*) FROM information_schema.tables
        WHERE table_schema=DATABASE() AND engine='InnoDB' AND table_collation LIKE 'utf8mb4%'
          AND table_name IN ('t_oa_field_batch',
                             't_oa_field_document',
                             't_oa_field_init',
                             't_oa_field_variant',
                             't_oa_field_com04',
                             't_oa_field_ser01',
                             't_oa_field_bsal05',
                             't_oa_field_bscm04',
                             't_oa_field_ser02')) <> 9
) AS nine_innodb_tables;

-- Independent 75-column workbook inventory plus paired kind columns and technical fields.
WITH expected AS (
    SELECT CONCAT('t_oa_field_', j.suffix) AS tbl, j.col AS col
    FROM JSON_TABLE('[
  ["batch",["workflow_type","run_id","issue_run_id","support_run_id","origin","request_date","dispatch_at","received_at"]],
  ["init",["workflow_type","state","version","last_run_id","updated_by","updated_at","reason_code"]],
  ["document",["workflow_type","run_id","danh_key","issue_id","support_id","row_count","captured_at"]],
  ["variant",["workflow_type","run_id","danh_key","source_line","field_key","occurrence_no","original_key","value_kind","value_text"]],
  ["com04",["workflow_type","run_id","source_line","danh_key","detail_no","danh","danh_kind","nodename","nodename_kind","shenqrq","shenqrq_kind","renwumc","renwumc_kind","zerenren","zerenren_kind","renwums","renwums_kind","jihuawcrq","jihuawcrq_kind","shijiwcsj","shijiwcsj_kind","renwuwcqk","renwuwcqk_kind","wanchengzt","wanchengzt_kind","tjrq02","tjrq02_kind","guidzt","guidzt_kind","guidrq","guidrq_kind"]],
  ["ser01",["workflow_type","run_id","source_line","danh_key","detail_no","danh","danh_kind","nodename","nodename_kind","shenqrq","shenqrq_kind","qicr","qicr_kind","shenqr","shenqr_kind","kehmc","kehmc_kind","renwclr","renwclr_kind","kefxqms","kefxqms_kind","yijian_rwfzr","yijian_rwfzr_kind","baogao1","baogao1_kind","liuczt","liuczt_kind","guidrq","guidrq_kind","tjrq05","tjrq05_kind","tjrq05d","tjrq05d_kind","yujwcrq","yujwcrq_kind"]],
  ["bsal05",["workflow_type","run_id","source_line","danh_key","detail_no","danh","danh_kind","shenqrq","shenqrq_kind","kehumc","kehumc_kind","jinchangqr","jinchangqr_kind","ruanjssnr","ruanjssnr_kind","jihrjdzrq","jihrjdzrq_kind","ruanjfzr","ruanjfzr_kind","chulsm","chulsm_kind","nodename","nodename_kind","tijsj","tijsj_kind"]],
  ["bscm04",["workflow_type","run_id","source_line","danh_key","detail_no","danh","danh_kind","nodename","nodename_kind","shenqrq","shenqrq_kind","qicr","qicr_kind","shenqr","shenqr_kind","yunwjc","yunwjc_kind","yujjcrq","yujjcrq_kind","kehmc","kehmc_kind","chanpxh","chanpxh_kind","yujwcrq","yujwcrq_kind","xiangxms","xiangxms_kind","xiangmjb","xiangmjb_kind","wentclgcs","wentclgcs_kind","yunwcl","yunwcl_kind","xiugdm","xiugdm_kind","renwulx","renwulx_kind","dingzhidjlx","dingzhidjlx_kind","chuliwent02","chuliwent02_kind","chuliwent03","chuliwent03_kind","shijwcrq","shijwcrq_kind","liuczt","liuczt_kind","guidrq","guidrq_kind"]],
  ["ser02",["workflow_type","run_id","source_line","danh_key","detail_no","danh","danh_kind","nodename","nodename_kind","shenqrq","shenqrq_kind","qicr","qicr_kind","shenqr","shenqr_kind","yonghmc","yonghmc_kind","kehxqms","kehxqms_kind","gongcscl","gongcscl_kind","yj","yj_kind","fuwry","fuwry_kind","weihzj1","weihzj1_kind","liuczt","liuczt_kind","guidrq","guidrq_kind","tjrq05","tjrq05_kind","yujwcrq","yujwcrq_kind"]]
    ]', '$[*]' COLUMNS (
        suffix VARCHAR(16) PATH '$[0]',
        NESTED PATH '$[1][*]' COLUMNS (col VARCHAR(64) PATH '$')
    )) AS j
), actual AS (
    SELECT table_name AS tbl, column_name AS col, column_type AS typ, is_nullable AS nullable_flag,
           collation_name AS coll, data_type AS base_type
    FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name LIKE 't!_oa!_field!_%' ESCAPE '!'
), invalid_columns AS (
    SELECT e.tbl, e.col FROM expected e
    LEFT JOIN actual a ON BINARY a.tbl=e.tbl AND BINARY a.col=e.col
    WHERE a.col IS NULL OR NOT COALESCE(CASE
        WHEN e.col='workflow_type' THEN a.typ='varchar(8)' AND a.coll='ascii_bin' AND a.nullable_flag='NO'
        WHEN e.col='danh_key' THEN a.typ='varchar(64)' AND a.coll='utf8mb4_bin' AND a.nullable_flag='NO'
        WHEN e.col IN ('run_id','version') THEN a.typ='bigint' AND a.nullable_flag='NO'
        WHEN e.col IN ('issue_run_id','support_run_id','issue_id','support_id','last_run_id','updated_by')
            THEN a.typ='bigint' AND a.nullable_flag='YES'
        WHEN e.col IN ('row_count','source_line','detail_no','occurrence_no')
            THEN a.typ='int' AND a.nullable_flag='NO'
        WHEN e.col IN ('field_key','original_key') THEN a.typ='varchar(64)' AND a.coll='ascii_bin' AND a.nullable_flag='NO'
        WHEN e.col='request_date' THEN a.typ='date' AND a.nullable_flag='YES'
        WHEN e.col IN ('dispatch_at','received_at') THEN a.typ='datetime(3)' AND a.nullable_flag='YES'
        WHEN e.col='captured_at' THEN a.typ='datetime(3)' AND a.nullable_flag='NO'
        WHEN e.col='updated_at' THEN a.typ='datetime(3)'
        WHEN e.col IN ('origin','state') THEN a.base_type IN ('varchar','enum') AND a.nullable_flag='NO'
        WHEN e.col='reason_code' THEN a.base_type IN ('varchar','enum') AND a.nullable_flag='YES'
        WHEN RIGHT(e.col,5)='_kind' THEN a.typ='varchar(12)' AND a.coll='ascii_bin' AND a.nullable_flag='NO'
        ELSE a.typ='longtext' AND a.coll='utf8mb4_bin' AND a.nullable_flag='YES'
    END, FALSE)
)
SELECT (SELECT 1 UNION ALL SELECT 0 WHERE (SELECT COUNT(*) FROM expected) <> 206
    OR (SELECT COUNT(*) FROM actual) <> 206 OR EXISTS (SELECT 1 FROM invalid_columns)
) AS verified_206_columns;

-- Group by the actual key names but compare ordered column signatures only.
WITH required_keys AS (
    SELECT * FROM JSON_TABLE('[
        ["batch","PRIMARY KEY","workflow_type,run_id"],
        ["batch","UNIQUE","issue_run_id"],
        ["batch","UNIQUE","support_run_id"],
        ["init","PRIMARY KEY","workflow_type"],
        ["document","PRIMARY KEY","workflow_type,run_id,danh_key"],
        ["variant","PRIMARY KEY","workflow_type,run_id,source_line,field_key,occurrence_no"],
        ["com04","PRIMARY KEY","workflow_type,run_id,source_line"],
        ["com04","UNIQUE","workflow_type,run_id,danh_key,detail_no"],
        ["ser01","PRIMARY KEY","workflow_type,run_id,source_line"],
        ["ser01","UNIQUE","workflow_type,run_id,danh_key,detail_no"],
        ["bsal05","PRIMARY KEY","workflow_type,run_id,source_line"],
        ["bsal05","UNIQUE","workflow_type,run_id,danh_key,detail_no"],
        ["bscm04","PRIMARY KEY","workflow_type,run_id,source_line"],
        ["bscm04","UNIQUE","workflow_type,run_id,danh_key,detail_no"],
        ["ser02","PRIMARY KEY","workflow_type,run_id,source_line"],
        ["ser02","UNIQUE","workflow_type,run_id,danh_key,detail_no"]
    ]', '$[*]' COLUMNS (
        suffix VARCHAR(16) PATH '$[0]', key_type VARCHAR(16) PATH '$[1]', cols VARCHAR(128) PATH '$[2]'
    )) AS j
), actual_keys AS (
    SELECT c.table_name AS tbl,c.constraint_type AS key_type,
           GROUP_CONCAT(k.column_name ORDER BY k.ordinal_position) AS cols
    FROM information_schema.table_constraints c
    JOIN information_schema.key_column_usage k USING (constraint_schema,table_schema,table_name,constraint_name)
    WHERE c.table_schema=DATABASE() AND c.table_name LIKE 't!_oa!_field!_%' ESCAPE '!'
      AND c.constraint_type IN ('PRIMARY KEY','UNIQUE')
    GROUP BY c.table_name,c.constraint_type,c.constraint_name
)
SELECT (SELECT 1 UNION ALL SELECT 0 WHERE EXISTS (
    SELECT 1 FROM required_keys e LEFT JOIN actual_keys a
      ON BINARY a.tbl=CONCAT('t_oa_field_',e.suffix) AND BINARY a.key_type=e.key_type AND BINARY a.cols=e.cols
    WHERE a.tbl IS NULL)
    OR NOT EXISTS (SELECT 1 FROM information_schema.statistics
        WHERE table_schema=DATABASE() AND table_name='t_oa_field_document'
          AND is_visible='YES' AND sub_part IS NULL
        GROUP BY index_name
        HAVING GROUP_CONCAT(column_name ORDER BY seq_in_index)='workflow_type,danh_key,run_id')
) AS verified_keys;

WITH required_fk AS (
    SELECT * FROM JSON_TABLE('[
        ["batch","issue_run_id","t_oa_sync_run","id"],
        ["batch","support_run_id","t_presales_oa_sync_run","id"],
        ["init","workflow_type,last_run_id","t_oa_field_batch","workflow_type,run_id"],
        ["init","updated_by","t_user","id"],
        ["document","workflow_type,run_id","t_oa_field_batch","workflow_type,run_id"],
        ["document","issue_id","t_issue_oa_source","issue_id"],
        ["document","support_id","t_presales_oa_source","support_id"],
        ["variant","workflow_type,run_id,danh_key","t_oa_field_document","workflow_type,run_id,danh_key"],
        ["com04","workflow_type,run_id,danh_key","t_oa_field_document","workflow_type,run_id,danh_key"],
        ["ser01","workflow_type,run_id,danh_key","t_oa_field_document","workflow_type,run_id,danh_key"],
        ["bsal05","workflow_type,run_id,danh_key","t_oa_field_document","workflow_type,run_id,danh_key"],
        ["bscm04","workflow_type,run_id,danh_key","t_oa_field_document","workflow_type,run_id,danh_key"],
        ["ser02","workflow_type,run_id,danh_key","t_oa_field_document","workflow_type,run_id,danh_key"]
    ]', '$[*]' COLUMNS (
        suffix VARCHAR(16) PATH '$[0]', cols VARCHAR(128) PATH '$[1]',
        parent_name VARCHAR(64) PATH '$[2]', parent_cols VARCHAR(128) PATH '$[3]'
    )) AS j
), actual_fk AS (
    SELECT k.table_name AS tbl,k.referenced_table_name AS parent_name,
           GROUP_CONCAT(k.column_name ORDER BY k.ordinal_position) AS cols,
           GROUP_CONCAT(k.referenced_column_name ORDER BY k.ordinal_position) AS parent_cols
    FROM information_schema.key_column_usage k
    JOIN information_schema.referential_constraints r
      ON r.constraint_schema=k.constraint_schema AND r.table_name=k.table_name AND r.constraint_name=k.constraint_name
    WHERE k.table_schema=DATABASE() AND k.table_name LIKE 't!_oa!_field!_%' ESCAPE '!'
      AND k.referenced_table_schema=DATABASE() AND r.delete_rule IN ('NO ACTION','RESTRICT')
    GROUP BY k.table_name,k.constraint_name,k.referenced_table_name
)
SELECT (SELECT 1 UNION ALL SELECT 0 WHERE (SELECT COUNT(*) FROM actual_fk) <> 13
    OR EXISTS (SELECT 1 FROM required_fk e LEFT JOIN actual_fk a
        ON BINARY a.tbl=CONCAT('t_oa_field_',e.suffix) AND BINARY a.cols=e.cols
       AND BINARY a.parent_name=e.parent_name AND BINARY a.parent_cols=e.parent_cols
        WHERE a.tbl IS NULL)
    OR EXISTS (SELECT 1 FROM information_schema.referential_constraints
        WHERE constraint_schema=DATABASE() AND table_name LIKE 't!_oa!_field!_%' ESCAPE '!'
          AND delete_rule NOT IN ('NO ACTION','RESTRICT'))
) AS verified_foreign_keys;

-- Every detail table must enforce its own workflow, not merely list all five.
WITH flow AS (
    SELECT 'COM04' AS code UNION ALL SELECT 'SER01' UNION ALL SELECT 'BSAL05'
    UNION ALL SELECT 'BSCM04' UNION ALL SELECT 'SER02'
), clauses AS (
    -- MySQL 8 can escape the quotes around a literal in INFORMATION_SCHEMA.
    SELECT c.table_name AS tbl, UPPER(REPLACE(k.check_clause,CHAR(92),'')) AS expr
    FROM information_schema.table_constraints c
    JOIN information_schema.check_constraints k USING (constraint_schema,constraint_name)
    WHERE c.table_schema=DATABASE() AND c.constraint_type='CHECK' AND c.enforced='YES'
)
SELECT (SELECT 1 UNION ALL SELECT 0 WHERE EXISTS (
    SELECT 1 FROM flow f WHERE NOT EXISTS (
        SELECT 1 FROM clauses c WHERE BINARY c.tbl=CONCAT('t_oa_field_',LOWER(f.code))
          AND LOCATE('WORKFLOW_TYPE',c.expr)>0 AND LOCATE(CONCAT(CHAR(39),f.code,CHAR(39)),c.expr)>0
          AND NOT EXISTS (SELECT 1 FROM flow other_flow WHERE other_flow.code<>f.code
                          AND LOCATE(CONCAT(CHAR(39),other_flow.code,CHAR(39)),c.expr)>0)
    ))
) AS verified_flow_checks;

SELECT (SELECT 1 UNION ALL SELECT 0 WHERE
    (SELECT COUNT(*) FROM t_oa_field_init) <> 5
    OR (SELECT COUNT(*) FROM t_oa_field_init
        WHERE workflow_type IN ('COM04','SER01','BSAL05','BSCM04','SER02')) <> 5
    OR (COALESCE(@oa009_restored,0) <> 1 AND (
        EXISTS (SELECT 1 FROM t_oa_field_init
                WHERE state<>'NEW' OR version<>0 OR last_run_id IS NOT NULL
                   OR updated_by IS NOT NULL OR reason_code IS NOT NULL)
        OR EXISTS (SELECT 1 FROM t_oa_field_batch)
        OR EXISTS (SELECT 1 FROM t_oa_field_document)
        OR EXISTS (SELECT 1 FROM t_oa_field_variant)
        OR EXISTS (SELECT 1 FROM t_oa_field_com04)
        OR EXISTS (SELECT 1 FROM t_oa_field_ser01)
        OR EXISTS (SELECT 1 FROM t_oa_field_bsal05)
        OR EXISTS (SELECT 1 FROM t_oa_field_bscm04)
        OR EXISTS (SELECT 1 FROM t_oa_field_ser02)
    ))
) AS verified_initial_progress;
