-- MySQL 8. Set @flow and @run in this session first. No raw message is read. Original strings are checked for whitespace only and never returned.
-- E.g. SET @flow='SER01', @run=101; optional SET @danh='...'; clear with SET @danh=NULL.
-- The terminal transaction appends the verified row count only after checking interruption evidence.
-- Never print batch_error (can contain the operator's name). Unexplained gaps stay separate.
WITH runs AS (
 SELECT b.workflow_type,b.run_id,r.raw_row_count,r.total_count,r.failed_count,r.status,r.batch_error
 FROM t_oa_field_batch b JOIN t_oa_sync_run r ON b.issue_run_id=r.id
 WHERE b.workflow_type=@flow AND b.run_id=@run
 UNION ALL
 SELECT b.workflow_type,b.run_id,r.raw_row_count,r.total_count,r.failed_count,r.status,r.batch_error
 FROM t_oa_field_batch b JOIN t_presales_oa_sync_run r ON b.support_run_id=r.id
 WHERE b.workflow_type=@flow AND b.run_id=@run
), failures AS (
 SELECT f.danh,f.stage,f.row_numbers FROM t_oa_sync_failure f JOIN t_oa_field_batch b ON b.issue_run_id=f.run_id
 WHERE b.workflow_type=@flow AND b.run_id=@run
 UNION ALL
 SELECT f.danh,f.stage,f.row_numbers FROM t_presales_oa_sync_failure f JOIN t_oa_field_batch b ON b.support_run_id=f.run_id
 WHERE b.workflow_type=@flow AND b.run_id=@run
), failed AS (
 SELECT f.danh, j.n FROM failures f JOIN JSON_TABLE(f.row_numbers,'$[*]' COLUMNS(n INT PATH '$')) j
 WHERE f.stage<>'REPLAY'
), captured AS (
 SELECT source_line FROM t_oa_field_com04 WHERE workflow_type=@flow AND run_id=@run
 UNION ALL
 SELECT source_line FROM t_oa_field_ser01 WHERE workflow_type=@flow AND run_id=@run
 UNION ALL
 SELECT source_line FROM t_oa_field_bsal05 WHERE workflow_type=@flow AND run_id=@run
 UNION ALL
 SELECT source_line FROM t_oa_field_bscm04 WHERE workflow_type=@flow AND run_id=@run
 UNION ALL
 SELECT source_line FROM t_oa_field_ser02 WHERE workflow_type=@flow AND run_id=@run
), accounted AS (
 SELECT source_line AS n FROM captured UNION SELECT n FROM failed
), audit AS (
 SELECT runs.*,
        raw_row_count-(SELECT COUNT(*) FROM accounted WHERE n BETWEEN 1 AND runs.raw_row_count) AS gaps,
        (SELECT COUNT(*) FROM accounted WHERE n NOT BETWEEN 1 AND runs.raw_row_count OR n IS NULL) AS invalid_lines,
        (SELECT COUNT(*) FROM failed JOIN captured ON n=source_line) AS overlaps,
        (SELECT COUNT(*) FROM failed)-(SELECT COUNT(DISTINCT n) FROM failed) AS repeated_failures
 FROM runs
), checked AS (
 SELECT audit.*, IF(status='FAILED' AND gaps>0 AND invalid_lines=0 AND overlaps=0 AND repeated_failures=0
         AND batch_error LIKE CONCAT('%，已核实未处理 ',gaps,' 行'),gaps,0) AS verified
 FROM audit
)
SELECT workflow_type,run_id,raw_row_count,total_count,failed_count,status,
       (SELECT COUNT(*) FROM t_oa_field_document WHERE workflow_type=@flow AND run_id=@run) documents,
       (SELECT COUNT(*) FROM captured) captured_rows,
       (SELECT COUNT(DISTINCT n) FROM failed) failed_rows,
       IF(raw_row_count IS NULL,NULL,verified) unprocessed_rows,
       gaps-verified unexplained_rows, invalid_lines,
       (SELECT COUNT(*) FROM failures WHERE stage='REPLAY') replay_failures,
       overlaps,repeated_failures
FROM checked;

WITH failures AS (
 SELECT f.danh,f.stage,f.row_numbers FROM t_oa_sync_failure f JOIN t_oa_field_batch b ON b.issue_run_id=f.run_id
 WHERE b.workflow_type=@flow AND b.run_id=@run
 UNION ALL
 SELECT f.danh,f.stage,f.row_numbers FROM t_presales_oa_sync_failure f JOIN t_oa_field_batch b ON b.support_run_id=f.run_id
 WHERE b.workflow_type=@flow AND b.run_id=@run
)
SELECT danh,stage,row_numbers FROM failures ORDER BY stage,danh;

WITH RECURSIVE runs AS (
 SELECT b.workflow_type,b.run_id,r.raw_row_count,r.total_count,r.failed_count,r.status,r.batch_error
 FROM t_oa_field_batch b JOIN t_oa_sync_run r ON b.issue_run_id=r.id
 WHERE b.workflow_type=@flow AND b.run_id=@run
 UNION ALL
 SELECT b.workflow_type,b.run_id,r.raw_row_count,r.total_count,r.failed_count,r.status,r.batch_error
 FROM t_oa_field_batch b JOIN t_presales_oa_sync_run r ON b.support_run_id=r.id
 WHERE b.workflow_type=@flow AND b.run_id=@run
), failures AS (
 SELECT f.danh,f.stage,f.row_numbers FROM t_oa_sync_failure f JOIN t_oa_field_batch b ON b.issue_run_id=f.run_id
 WHERE b.workflow_type=@flow AND b.run_id=@run
 UNION ALL
 SELECT f.danh,f.stage,f.row_numbers FROM t_presales_oa_sync_failure f JOIN t_oa_field_batch b ON b.support_run_id=f.run_id
 WHERE b.workflow_type=@flow AND b.run_id=@run
), failed AS (
 SELECT f.danh, j.n FROM failures f JOIN JSON_TABLE(f.row_numbers,'$[*]' COLUMNS(n INT PATH '$')) j
 WHERE f.stage<>'REPLAY'
), captured AS (
 SELECT source_line FROM t_oa_field_com04 WHERE workflow_type=@flow AND run_id=@run
 UNION ALL
 SELECT source_line FROM t_oa_field_ser01 WHERE workflow_type=@flow AND run_id=@run
 UNION ALL
 SELECT source_line FROM t_oa_field_bsal05 WHERE workflow_type=@flow AND run_id=@run
 UNION ALL
 SELECT source_line FROM t_oa_field_bscm04 WHERE workflow_type=@flow AND run_id=@run
 UNION ALL
 SELECT source_line FROM t_oa_field_ser02 WHERE workflow_type=@flow AND run_id=@run
), accounted AS (
 SELECT source_line AS n FROM captured UNION SELECT n FROM failed
), audit AS (
 SELECT runs.*,
        raw_row_count-(SELECT COUNT(*) FROM accounted WHERE n BETWEEN 1 AND runs.raw_row_count) AS gaps,
        (SELECT COUNT(*) FROM accounted WHERE n NOT BETWEEN 1 AND runs.raw_row_count OR n IS NULL) AS invalid_lines,
        (SELECT COUNT(*) FROM failed JOIN captured ON n=source_line) AS overlaps,
        (SELECT COUNT(*) FROM failed)-(SELECT COUNT(DISTINCT n) FROM failed) AS repeated_failures
 FROM runs
), checked AS (
 SELECT audit.*, IF(status='FAILED' AND gaps>0 AND invalid_lines=0 AND overlaps=0 AND repeated_failures=0
         AND batch_error LIKE CONCAT('%，已核实未处理 ',gaps,' 行'),gaps,0) AS verified
 FROM audit
), positions(n) AS (
 SELECT 1 FROM checked WHERE gaps>0
 UNION ALL SELECT n+1 FROM positions,checked WHERE n<raw_row_count
)
SELECT /*+ SET_VAR(cte_max_recursion_depth=12000000) */
       IF(verified>0,n,NULL) unprocessed_line,IF(verified=0,n,NULL) unexplained_line
FROM positions CROSS JOIN checked
WHERE NOT EXISTS(SELECT 1 FROM accounted a WHERE a.n=positions.n) ORDER BY n;

WITH committed AS (
  SELECT workflow_type,run_id,danh_key,source_line,detail_no,
         JSON_OBJECT('danh',IF(danh_kind='STRING' AND danh REGEXP '^[[:space:]]*$','BLANK',danh_kind),
                     'nodename',IF(nodename_kind='STRING' AND nodename REGEXP '^[[:space:]]*$','BLANK',nodename_kind),
                     'shenqrq',IF(shenqrq_kind='STRING' AND shenqrq REGEXP '^[[:space:]]*$','BLANK',shenqrq_kind),
                     'renwumc',IF(renwumc_kind='STRING' AND renwumc REGEXP '^[[:space:]]*$','BLANK',renwumc_kind),
                     'zerenren',IF(zerenren_kind='STRING' AND zerenren REGEXP '^[[:space:]]*$','BLANK',zerenren_kind),
                     'renwums',IF(renwums_kind='STRING' AND renwums REGEXP '^[[:space:]]*$','BLANK',renwums_kind),
                     'jihuawcrq',IF(jihuawcrq_kind='STRING' AND jihuawcrq REGEXP '^[[:space:]]*$','BLANK',jihuawcrq_kind),
                     'shijiwcsj',IF(shijiwcsj_kind='STRING' AND shijiwcsj REGEXP '^[[:space:]]*$','BLANK',shijiwcsj_kind),
                     'renwuwcqk',IF(renwuwcqk_kind='STRING' AND renwuwcqk REGEXP '^[[:space:]]*$','BLANK',renwuwcqk_kind),
                     'wanchengzt',IF(wanchengzt_kind='STRING' AND wanchengzt REGEXP '^[[:space:]]*$','BLANK',wanchengzt_kind),
                     'tjrq02',IF(tjrq02_kind='STRING' AND tjrq02 REGEXP '^[[:space:]]*$','BLANK',tjrq02_kind),
                     'guidzt',IF(guidzt_kind='STRING' AND guidzt REGEXP '^[[:space:]]*$','BLANK',guidzt_kind),
                     'guidrq',IF(guidrq_kind='STRING' AND guidrq REGEXP '^[[:space:]]*$','BLANK',guidrq_kind)) kinds
    FROM t_oa_field_com04 WHERE workflow_type=@flow AND run_id=@run
  UNION ALL
  SELECT workflow_type,run_id,danh_key,source_line,detail_no,
         JSON_OBJECT('danh',IF(danh_kind='STRING' AND danh REGEXP '^[[:space:]]*$','BLANK',danh_kind),
                     'nodename',IF(nodename_kind='STRING' AND nodename REGEXP '^[[:space:]]*$','BLANK',nodename_kind),
                     'shenqrq',IF(shenqrq_kind='STRING' AND shenqrq REGEXP '^[[:space:]]*$','BLANK',shenqrq_kind),
                     'qicr',IF(qicr_kind='STRING' AND qicr REGEXP '^[[:space:]]*$','BLANK',qicr_kind),
                     'shenqr',IF(shenqr_kind='STRING' AND shenqr REGEXP '^[[:space:]]*$','BLANK',shenqr_kind),
                     'kehmc',IF(kehmc_kind='STRING' AND kehmc REGEXP '^[[:space:]]*$','BLANK',kehmc_kind),
                     'renwclr',IF(renwclr_kind='STRING' AND renwclr REGEXP '^[[:space:]]*$','BLANK',renwclr_kind),
                     'kefxqms',IF(kefxqms_kind='STRING' AND kefxqms REGEXP '^[[:space:]]*$','BLANK',kefxqms_kind),
                     'yijian_rwfzr',IF(yijian_rwfzr_kind='STRING' AND yijian_rwfzr REGEXP '^[[:space:]]*$','BLANK',yijian_rwfzr_kind),
                     'baogao1',IF(baogao1_kind='STRING' AND baogao1 REGEXP '^[[:space:]]*$','BLANK',baogao1_kind),
                     'liuczt',IF(liuczt_kind='STRING' AND liuczt REGEXP '^[[:space:]]*$','BLANK',liuczt_kind),
                     'guidrq',IF(guidrq_kind='STRING' AND guidrq REGEXP '^[[:space:]]*$','BLANK',guidrq_kind),
                     'tjrq05',IF(tjrq05_kind='STRING' AND tjrq05 REGEXP '^[[:space:]]*$','BLANK',tjrq05_kind),
                     'tjrq05d',IF(tjrq05d_kind='STRING' AND tjrq05d REGEXP '^[[:space:]]*$','BLANK',tjrq05d_kind),
                     'yujwcrq',IF(yujwcrq_kind='STRING' AND yujwcrq REGEXP '^[[:space:]]*$','BLANK',yujwcrq_kind)) kinds
    FROM t_oa_field_ser01 WHERE workflow_type=@flow AND run_id=@run
  UNION ALL
  SELECT workflow_type,run_id,danh_key,source_line,detail_no,
         JSON_OBJECT('danh',IF(danh_kind='STRING' AND danh REGEXP '^[[:space:]]*$','BLANK',danh_kind),
                     'shenqrq',IF(shenqrq_kind='STRING' AND shenqrq REGEXP '^[[:space:]]*$','BLANK',shenqrq_kind),
                     'kehumc',IF(kehumc_kind='STRING' AND kehumc REGEXP '^[[:space:]]*$','BLANK',kehumc_kind),
                     'jinchangqr',IF(jinchangqr_kind='STRING' AND jinchangqr REGEXP '^[[:space:]]*$','BLANK',jinchangqr_kind),
                     'ruanjssnr',IF(ruanjssnr_kind='STRING' AND ruanjssnr REGEXP '^[[:space:]]*$','BLANK',ruanjssnr_kind),
                     'jihrjdzrq',IF(jihrjdzrq_kind='STRING' AND jihrjdzrq REGEXP '^[[:space:]]*$','BLANK',jihrjdzrq_kind),
                     'ruanjfzr',IF(ruanjfzr_kind='STRING' AND ruanjfzr REGEXP '^[[:space:]]*$','BLANK',ruanjfzr_kind),
                     'chulsm',IF(chulsm_kind='STRING' AND chulsm REGEXP '^[[:space:]]*$','BLANK',chulsm_kind),
                     'nodename',IF(nodename_kind='STRING' AND nodename REGEXP '^[[:space:]]*$','BLANK',nodename_kind),
                     'tijsj',IF(tijsj_kind='STRING' AND tijsj REGEXP '^[[:space:]]*$','BLANK',tijsj_kind)) kinds
    FROM t_oa_field_bsal05 WHERE workflow_type=@flow AND run_id=@run
  UNION ALL
  SELECT workflow_type,run_id,danh_key,source_line,detail_no,
         JSON_OBJECT('danh',IF(danh_kind='STRING' AND danh REGEXP '^[[:space:]]*$','BLANK',danh_kind),
                     'nodename',IF(nodename_kind='STRING' AND nodename REGEXP '^[[:space:]]*$','BLANK',nodename_kind),
                     'shenqrq',IF(shenqrq_kind='STRING' AND shenqrq REGEXP '^[[:space:]]*$','BLANK',shenqrq_kind),
                     'qicr',IF(qicr_kind='STRING' AND qicr REGEXP '^[[:space:]]*$','BLANK',qicr_kind),
                     'shenqr',IF(shenqr_kind='STRING' AND shenqr REGEXP '^[[:space:]]*$','BLANK',shenqr_kind),
                     'yunwjc',IF(yunwjc_kind='STRING' AND yunwjc REGEXP '^[[:space:]]*$','BLANK',yunwjc_kind),
                     'yujjcrq',IF(yujjcrq_kind='STRING' AND yujjcrq REGEXP '^[[:space:]]*$','BLANK',yujjcrq_kind),
                     'kehmc',IF(kehmc_kind='STRING' AND kehmc REGEXP '^[[:space:]]*$','BLANK',kehmc_kind),
                     'chanpxh',IF(chanpxh_kind='STRING' AND chanpxh REGEXP '^[[:space:]]*$','BLANK',chanpxh_kind),
                     'yujwcrq',IF(yujwcrq_kind='STRING' AND yujwcrq REGEXP '^[[:space:]]*$','BLANK',yujwcrq_kind),
                     'xiangxms',IF(xiangxms_kind='STRING' AND xiangxms REGEXP '^[[:space:]]*$','BLANK',xiangxms_kind),
                     'xiangmjb',IF(xiangmjb_kind='STRING' AND xiangmjb REGEXP '^[[:space:]]*$','BLANK',xiangmjb_kind),
                     'wentclgcs',IF(wentclgcs_kind='STRING' AND wentclgcs REGEXP '^[[:space:]]*$','BLANK',wentclgcs_kind),
                     'yunwcl',IF(yunwcl_kind='STRING' AND yunwcl REGEXP '^[[:space:]]*$','BLANK',yunwcl_kind),
                     'xiugdm',IF(xiugdm_kind='STRING' AND xiugdm REGEXP '^[[:space:]]*$','BLANK',xiugdm_kind),
                     'renwulx',IF(renwulx_kind='STRING' AND renwulx REGEXP '^[[:space:]]*$','BLANK',renwulx_kind),
                     'dingzhidjlx',IF(dingzhidjlx_kind='STRING' AND dingzhidjlx REGEXP '^[[:space:]]*$','BLANK',dingzhidjlx_kind),
                     'chuliwent02',IF(chuliwent02_kind='STRING' AND chuliwent02 REGEXP '^[[:space:]]*$','BLANK',chuliwent02_kind),
                     'chuliwent03',IF(chuliwent03_kind='STRING' AND chuliwent03 REGEXP '^[[:space:]]*$','BLANK',chuliwent03_kind),
                     'shijwcrq',IF(shijwcrq_kind='STRING' AND shijwcrq REGEXP '^[[:space:]]*$','BLANK',shijwcrq_kind),
                     'liuczt',IF(liuczt_kind='STRING' AND liuczt REGEXP '^[[:space:]]*$','BLANK',liuczt_kind),
                     'guidrq',IF(guidrq_kind='STRING' AND guidrq REGEXP '^[[:space:]]*$','BLANK',guidrq_kind)) kinds
    FROM t_oa_field_bscm04 WHERE workflow_type=@flow AND run_id=@run
  UNION ALL
  SELECT workflow_type,run_id,danh_key,source_line,detail_no,
         JSON_OBJECT('danh',IF(danh_kind='STRING' AND danh REGEXP '^[[:space:]]*$','BLANK',danh_kind),
                     'nodename',IF(nodename_kind='STRING' AND nodename REGEXP '^[[:space:]]*$','BLANK',nodename_kind),
                     'shenqrq',IF(shenqrq_kind='STRING' AND shenqrq REGEXP '^[[:space:]]*$','BLANK',shenqrq_kind),
                     'qicr',IF(qicr_kind='STRING' AND qicr REGEXP '^[[:space:]]*$','BLANK',qicr_kind),
                     'shenqr',IF(shenqr_kind='STRING' AND shenqr REGEXP '^[[:space:]]*$','BLANK',shenqr_kind),
                     'yonghmc',IF(yonghmc_kind='STRING' AND yonghmc REGEXP '^[[:space:]]*$','BLANK',yonghmc_kind),
                     'kehxqms',IF(kehxqms_kind='STRING' AND kehxqms REGEXP '^[[:space:]]*$','BLANK',kehxqms_kind),
                     'gongcscl',IF(gongcscl_kind='STRING' AND gongcscl REGEXP '^[[:space:]]*$','BLANK',gongcscl_kind),
                     'yj',IF(yj_kind='STRING' AND yj REGEXP '^[[:space:]]*$','BLANK',yj_kind),
                     'fuwry',IF(fuwry_kind='STRING' AND fuwry REGEXP '^[[:space:]]*$','BLANK',fuwry_kind),
                     'weihzj1',IF(weihzj1_kind='STRING' AND weihzj1 REGEXP '^[[:space:]]*$','BLANK',weihzj1_kind),
                     'liuczt',IF(liuczt_kind='STRING' AND liuczt REGEXP '^[[:space:]]*$','BLANK',liuczt_kind),
                     'guidrq',IF(guidrq_kind='STRING' AND guidrq REGEXP '^[[:space:]]*$','BLANK',guidrq_kind),
                     'tjrq05',IF(tjrq05_kind='STRING' AND tjrq05 REGEXP '^[[:space:]]*$','BLANK',tjrq05_kind),
                     'yujwcrq',IF(yujwcrq_kind='STRING' AND yujwcrq REGEXP '^[[:space:]]*$','BLANK',yujwcrq_kind)) kinds
    FROM t_oa_field_ser02 WHERE workflow_type=@flow AND run_id=@run
), cells AS (
 SELECT d.danh_key,source_line,detail_no,k.field_key,
        JSON_UNQUOTE(JSON_EXTRACT(kinds,CONCAT('$.',k.field_key))) kind
 FROM committed d JOIN JSON_TABLE(JSON_KEYS(kinds),'$[*]' COLUMNS(field_key VARCHAR(64) PATH '$')) k
 WHERE @danh IS NULL OR d.danh_key=@danh
)
SELECT danh_key,field_key,COUNT(*) positions,SUM(kind NOT IN ('NULL','BLANK','MISSING')) supplied,
       SUM(kind IN ('NULL','BLANK')) empty_values,SUM(kind='NULL') explicit_null,SUM(kind='BLANK') blank_string,SUM(kind='MISSING') missing_key,SUM(kind='CONFLICT') conflicts,
       SUM(kind IN ('STRING','BLANK')) strings,SUM(kind='BOOLEAN') booleans,SUM(kind='NUMBER') numbers,
       SUM(kind='OBJECT') objects,SUM(kind='ARRAY') arrays,MIN(source_line) first_line,MAX(detail_no) last_detail
FROM cells GROUP BY danh_key,field_key ORDER BY danh_key,field_key;

SELECT danh_key,source_line,field_key,COUNT(*) occurrences,COUNT(*)-1 additional,
       GROUP_CONCAT(value_kind ORDER BY occurrence_no) variant_kinds
FROM t_oa_field_variant WHERE workflow_type=@flow AND run_id=@run AND (@danh IS NULL OR danh_key=@danh)
GROUP BY danh_key,source_line,field_key ORDER BY danh_key,source_line,field_key;
