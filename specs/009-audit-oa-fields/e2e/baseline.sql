-- 009 T004 / A19. Run on idle, isolated MySQL 8 databases only, with no concurrent writes.
-- Capture on both a clean V38 migration and a populated synthetic V38 copy. Repeat after
-- the upgrade, before any sync, and after restoring the corresponding backup. Compare all
-- rows by label. No dependency on V39 tables. An empty fixture does not prove protection.
-- Each row includes its key. JSON_ARRAY preserves NULL and field boundaries. BIT_XOR on
-- fixed-width binary digests avoids order dependence and GROUP_CONCAT truncation.

-- Preserve the disabled/never-run case and exercise independent run IDs with the same value.
SELECT (SELECT COUNT(*) FROM t_oa_sync_config WHERE enabled = 0) AS disabled_issue_configs,
       (SELECT COUNT(*) FROM t_presales_oa_sync_config WHERE enabled = 0) AS disabled_support_configs,
       (SELECT COUNT(*) FROM t_review_cutover WHERE state = 'DISABLED') AS disabled_review,
       (SELECT COUNT(*) FROM t_oa_sync_run i
        JOIN t_presales_oa_sync_run p ON p.id = i.id) AS overlapping_run_ids,
       (SELECT COUNT(*) FROM t_oa_sync_run WHERE finished_at IS NULL) AS active_issue_runs,
       (SELECT COUNT(*) FROM t_presales_oa_sync_run WHERE finished_at IS NULL) AS active_support_runs;

WITH sheet_hash AS (
    SELECT self_confirmation IS NOT NULL AS signed_flag, approval IS NOT NULL AS approved_flag,
           state = 'FROZEN' AS frozen_flag,
           UNHEX(SHA2(JSON_ARRAY(id, month, user_id, role_id, revision, rule_version, state,
                                 total, rating, feedback, self_confirmation, approval, version), 256)) AS digest
    FROM t_review_sheet
)
SELECT 'signed_sheets' AS metric, COUNT(*) AS row_total,
       HEX(BIT_XOR(CAST(digest AS BINARY(32)))) AS fingerprint
FROM sheet_hash WHERE signed_flag
UNION ALL
SELECT 'approved_sheets', COUNT(*), HEX(BIT_XOR(CAST(digest AS BINARY(32))))
FROM sheet_hash WHERE approved_flag
UNION ALL
SELECT 'frozen_sheets', COUNT(*), HEX(BIT_XOR(CAST(digest AS BINARY(32))))
FROM sheet_hash WHERE frozen_flag
UNION ALL
SELECT 'frozen_periods', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(id, month, state, cutoff_date, rule_version,
                                          source_watermarks, revision, version), 256))))
FROM t_review_period WHERE state = 'FROZEN'
ORDER BY metric;

SELECT 't_oa_sync_config' AS metric, COUNT(*) AS row_total,
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `enabled`, `endpoint_url`, `start_date`, `timeout_seconds`, `priority_item_id`,
           `version`
       ), 256)))) AS fingerprint
FROM t_oa_sync_config
UNION ALL
SELECT 't_presales_oa_sync_config', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `enabled`, `endpoint_url`, `start_date`, `timeout_seconds`, `version`,
           `workflow_type`
       ), 256))))
FROM t_presales_oa_sync_config
UNION ALL
SELECT 't_oa_schedule', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `enabled`, `daily_time`, `next_due_at`, `version`, `authorized_by`, `updated_at`
       ), 256))))
FROM t_oa_schedule
UNION ALL
SELECT 't_oa_sync_run', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `started_by`, `config_snapshot`, `status`, `stage`, `raw_row_count`, `total_count`,
           `created_count`, `updated_count`, `unchanged_count`, `failed_count`, `pending_count`,
           `batch_error`, `started_at`, `finished_at`
       ), 256))))
FROM t_oa_sync_run
UNION ALL
SELECT 't_presales_oa_sync_run', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `started_by`, `config_snapshot`, `status`, `stage`, `raw_row_count`, `total_count`,
           `created_count`, `updated_count`, `unchanged_count`, `failed_count`, `pending_count`,
           `batch_error`, `started_at`, `finished_at`, `workflow_type`
       ), 256))))
FROM t_presales_oa_sync_run
UNION ALL
SELECT 't_oa_sync_failure', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `run_id`, `danh`, `row_numbers`, `archive_date`, `stage`, `error_code`, `reason`,
           `raw_rows`
       ), 256))))
FROM t_oa_sync_failure
UNION ALL
SELECT 't_presales_oa_sync_failure', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `run_id`, `danh`, `row_numbers`, `archive_date`, `stage`, `error_code`, `reason`,
           `raw_rows`
       ), 256))))
FROM t_presales_oa_sync_failure
UNION ALL
SELECT 't_issue_oa_source', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `issue_id`, `danh`, `raw_rows`, `synced_at`, `content_hash`, `applied_values`,
           `pending_customer`, `pending_product`, `pending_type`, `pending_conflict`,
           `customer_confirmed`, `type_confirmed`, `reviewed_hash`, `mapping_version`,
           `mapping_values`
       ), 256))))
FROM t_issue_oa_source
UNION ALL
SELECT 't_presales_oa_source', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `support_id`, `danh`, `raw_rows`, `synced_at`, `content_hash`, `applied_values`,
           `pending_customer`, `pending_conflict`, `customer_confirmed`, `reviewed_hash`,
           `mapping_version`, `mapping_values`, `workflow_type`
       ), 256))))
FROM t_presales_oa_source
UNION ALL
SELECT 't_issue', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `issue_no`, `title`, `type`, `status`, `priority_item_id`, `importance_item_id`,
           `urgency_item_id`, `module_item_id`, `rd_project_id`, `proposed_by`, `proposed_on`,
           `problem_html`, `reproduction_steps`, `assigned_by`, `assigned_at`, `solution_html`,
           `resolved_by`, `resolved_on`, `resolved_at`, `closed_by`, `closed_on`, `description`,
           `create_time`, `update_time`, `version`, `integration_project_id`, `product_id`,
           `device_model_id`, `software_product_id`, `customer_id`, `custom_integration_type`,
           `oa_task_type`, `code_or_structure_change`, `operations_self_handling`,
           `required_completion_date`, `actual_completion_date`, `expected_completion_date`
       ), 256))))
FROM t_issue
UNION ALL
SELECT 't_presales_support', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `support_no`, `title`, `status`, `importance_item_id`, `urgency_item_id`,
           `rd_project_id`, `integration_project_id`, `product_id`, `device_model_id`,
           `software_product_id`, `customer_id`, `proposed_by`, `proposed_on`, `requirement_html`,
           `solution_html`, `report_html`, `description`, `assigned_by`, `assigned_on`, `assigned_at`,
           `required_completion_date`, `actual_completion_date`, `resolved_by`, `resolved_on`,
           `resolved_at`, `closed_by`, `closed_on`, `create_time`, `update_time`, `version`,
           `expected_completion_date`, `workflow_type`, `proposer_missing`,
           `legacy_expected_completion_date`
       ), 256))))
FROM t_presales_support
UNION ALL
SELECT 't_review_observation', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `workflow_type`, `run_id`, `danh`, `fact_id`
       ), 256))))
FROM t_review_observation
UNION ALL
SELECT 't_review_oa_fact', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `workflow_type`, `danh`, `source_id`, `run_id`, `observed_at`, `node_name`,
           `applied_on`, `plan_on`, `completed_at`, `completion_field`, `digest`, `quality`,
           `owner_ids`, `source_title`, `expected_state`
       ), 256))))
FROM t_review_oa_fact
UNION ALL
SELECT 't_review_coverage', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `workflow_type`, `run_id`, `cutoff_date`, `state`, `baseline_ref`, `difference_ref`,
           `checked_at`
       ), 256))))
FROM t_review_coverage
UNION ALL
SELECT 't_review_period', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `month`, `state`, `cutoff_date`, `rule_version`, `source_watermarks`, `revision`,
           `version`, `create_by`, `update_by`, `create_time`, `update_time`
       ), 256))))
FROM t_review_period
UNION ALL
SELECT 't_review_sheet', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `month`, `user_id`, `role_id`, `revision`, `state`, `total`, `rating`, `feedback`,
           `self_confirmation`, `approval`, `version`, `rule_version`
       ), 256))))
FROM t_review_sheet
UNION ALL
SELECT 't_review_line', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `sheet_id`, `indicator`, `ordinal`, `category`, `title`, `target`, `actual`, `method`,
           `weight`, `rule_text`, `provider`, `base`, `bonus`, `deduction`, `score`, `status`
       ), 256))))
FROM t_review_line
UNION ALL
SELECT 't_review_task', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `sheet_id`, `indicator`, `input_id`, `scope_reason`, `adjustment_change_id`,
           `effective_deduction`
       ), 256))))
FROM t_review_task
UNION ALL
SELECT 't_review_event', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `sheet_id`, `event_key`, `indicator`, `kind`, `quantity`, `recognized_points`, `provider`,
           `evidence_ref`, `status`, `version`, `adjustment_change_id`, `description`
       ), 256))))
FROM t_review_event
UNION ALL
SELECT 't_review_input', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `month`, `revision`, `source_type`, `source_key`, `fact_id`, `source_version`,
           `state`, `planned_on`, `completed_on`, `overdue_days`, `reason`, `label`, `business_no`
       ), 256))))
FROM t_review_input
UNION ALL
SELECT 't_review_owner', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `input_id`, `user_id`
       ), 256))))
FROM t_review_owner
UNION ALL
SELECT 't_review_adjustment_change', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `month`, `user_id`, `indicator`, `source_type`, `source_key`, `event_key`,
           `operation`, `origin`, `actor_id`, `changed_at`, `request_id`, `from_revision`,
           `to_revision`, `cutoff_date`, `rule_version`, `fixed_deduction`, `description`,
           `before_value`, `after_value`
       ), 256))))
FROM t_review_adjustment_change
UNION ALL
SELECT 't_performance_adjustment', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `user_id`, `assessment_month`, `module_type`, `business_id`, `adjustment_score`,
           `description`, `adjusted_by`, `adjusted_on`, `create_time`, `update_time`, `version`,
           `business_key`
       ), 256))))
FROM t_performance_adjustment
UNION ALL
SELECT 't_review_cutover', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `id`, `activation_month`, `archive_batch`, `state`, `rule_version`, `check_summary`,
           `version`, `create_by`, `update_by`, `create_time`, `update_time`, `expected_from_month`,
           `scoring_from_month`
       ), 256))))
FROM t_review_cutover
UNION ALL
SELECT 't_review_member', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `month`, `user_id`, `role_id`, `department_id`, `display_name`, `scope_kind`,
           `assignment_id`, `roster_verified`, `in_roster`
       ), 256))))
FROM t_review_member
UNION ALL
SELECT 't_role_permission', COUNT(*),
       HEX(BIT_XOR(UNHEX(SHA2(JSON_ARRAY(
           `role_id`, `module_code`, `permission_kind`, `permission_code`, `create_time`
       ), 256))))
FROM t_role_permission
ORDER BY metric;
