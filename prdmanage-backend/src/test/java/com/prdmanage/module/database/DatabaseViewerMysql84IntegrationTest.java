package com.prdmanage.module.database;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(named = "PRD_MYSQL84_VIEWER_IT", matches = "true")
class DatabaseViewerMysql84IntegrationTest {
    private static final String SCHEMA = "prdmanage_dbviewer_84_it";
    private static final String SEQUENCE = "VIEWER_MYSQL84_IT";

    @Test
    void readsSchemaRowsAndStatusOnMysql84WithDmlOnly() {
        try (var dataSource = new HikariDataSource(configuration())) {
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(SCHEMA);
            assertThat(jdbc.queryForObject("SELECT VERSION()", String.class)).startsWith("8.4.");
            assertThat(jdbc.queryForList("SHOW GRANTS", String.class)).satisfiesExactlyInAnyOrder(
                    grant -> assertThat(grant).startsWith("GRANT USAGE ON *.* TO "),
                    grant -> assertThat(grant).startsWith("GRANT SELECT, INSERT, UPDATE, DELETE ON ")
                            .contains(SCHEMA).doesNotContain("WITH GRANT OPTION"));
            var schema = new DatabaseSchemaService(dataSource, new DatabaseCatalog(new ObjectMapper()));
            var rows = new DatabaseRowQueryService(dataSource, schema);
            var status = new DatabaseStatusService(dataSource, schema);
            assertSchemaAndRows(jdbc, schema, rows);
            assertStatus(status.getStatus());
        }
    }

    private static HikariConfig configuration() {
        assertThat(System.getenv("PRD_MYSQL84_DB")).as("指定 MySQL 8.4 隔离数据库").isEqualTo(SCHEMA);
        String port = System.getenv("PRD_MYSQL84_PORT");
        assertThat(port).as("指定 MySQL 8.4 隔离端口").matches("[1-9][0-9]{0,4}");
        assertThat(Integer.parseInt(port)).isBetween(1024, 65535).isNotIn(3306, 13327);
        var config = new HikariConfig();
        config.setJdbcUrl("jdbc:mysql://127.0.0.1:" + port + "/" + SCHEMA
                + "?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
        config.setUsername(System.getenv("PRD_MYSQL84_USER"));
        config.setPassword(System.getenv("PRD_MYSQL84_PASSWORD"));
        config.setMaximumPoolSize(2);
        config.setConnectionTimeout(3000);
        return config;
    }

    private static void assertSchemaAndRows(JdbcTemplate jdbc, DatabaseSchemaService schema, DatabaseRowQueryService rows) {
        assertThat(schema.listTables(null, null).tableCount()).isEqualTo(61);
        var issue = schema.getTableSchema("t_issue");
        assertThat(issue.columns()).filteredOn(column -> column.columnName().equals("status")).singleElement()
                .satisfies(column -> assertThat(column.collationName()).isEqualTo("ascii_bin"));
        assertThat(issue.columns()).filteredOn(column -> column.columnName().equals("expected_completion_date"))
                .singleElement().satisfies(column -> assertThat(column.description()).contains("预计完成"));
        assertThat(issue.indexes()).anyMatch(index -> index.indexName().equals("idx_issue_expected_completion"));
        assertThat(schema.getTableSchema("t_document").constraints()).anyMatch(constraint ->
                constraint.constraintName().equals("ck_document_object") && constraint.detail().contains("target_type"));
        assertRdImportSchema(schema);
        var attachments = schema.getTableSchema("t_performance_adjustment_attachment");
        assertThat(attachments.columns()).hasSize(3).allSatisfy(column ->
                assertThat(column.description()).containsPattern("[\\p{IsHan}]"));
        assertThat(attachments.columns()).filteredOn(column -> column.foreignKeyTarget() != null && !column.foreignKeyTarget().isBlank())
                .extracting(DatabaseTypes.ColumnDetail::foreignKeyTarget)
                .containsExactlyInAnyOrder("t_performance_adjustment.id", "t_file.id");
        assertThat(attachments.indexes()).anyMatch(index ->
                index.indexName().equals("uq_perf_adj_attachment_file") && !index.nonUnique());
        var adjustment = schema.getTableSchema("t_performance_adjustment");
        assertThat(adjustment.columns()).hasSize(13).allSatisfy(column ->
                assertThat(column.description()).containsPattern("[\\p{IsHan}]"));
        assertThat(adjustment.constraints()).anyMatch(constraint ->
                constraint.constraintName().equals("ck_perf_adj_score") && constraint.detail().contains("adjustment_score"));
        assertThat(adjustment.columns()).filteredOn(column -> column.columnName().equals("business_key"))
                .singleElement().satisfies(column -> assertThat(column.description()).isEqualTo("关联业务唯一键，其他类固定为 0"));
        assertThat(adjustment.constraints()).anyMatch(constraint ->
                constraint.constraintName().equals("uq_perf_adj_four_tuple") && constraint.constraintType().equals("UNIQUE"));
        assertThat(adjustment.indexes()).filteredOn(index -> index.indexName().equals("uq_perf_adj_four_tuple"))
                .singleElement().satisfies(index -> {
                    assertThat(index.nonUnique()).isFalse();
                    assertThat(index.columns()).extracting(DatabaseTypes.IndexColumn::columnName)
                            .containsExactly("assessment_month", "module_type", "user_id", "business_key");
                });

        jdbc.update("INSERT INTO t_number_sequence VALUES (?, 'VIEWER', 9007199254741001, UTC_TIMESTAMP(3))", SEQUENCE);
        try {
            var page = rows.listTableRows("t_number_sequence", new DatabaseTypes.RowQuery(
                    null, null, "sequence_key", "EQ", SEQUENCE, null, null));
            assertThat(page.total()).isOne();
            assertThat(page.items().getFirst().values())
                    .containsEntry("sequence_key", SEQUENCE)
                    .containsEntry("next_value", "9007199254741001");
        } finally {
            jdbc.update("DELETE FROM t_number_sequence WHERE sequence_key = ?", SEQUENCE);
        }
    }

    private static void assertRdImportSchema(DatabaseSchemaService schema) {
        var task = schema.getTableSchema("t_rd_task");
        assertThat(task.columns()).filteredOn(column -> column.columnName().equals("predecessor_task_ids"))
                .singleElement().satisfies(column -> assertThat(column.description()).contains("前置"));
        assertThat(task.columns()).filteredOn(column -> column.columnName().equals("sort_order"))
                .singleElement().satisfies(column -> assertThat(column.description()).contains("顺序"));
        assertThat(schema.getTableSchema("t_rd_project_import_run").columns())
                .anyMatch(column -> column.columnName().equals("processed_sheets") && column.description().contains("工作表"));
        assertThat(schema.getTableSchema("t_rd_project_import_failure").columns())
                .anyMatch(column -> column.columnName().equals("reason") && column.description().contains("失败原因"));
    }

    private static void assertStatus(DatabaseTypes.DatabaseStatusSnapshot snapshot) {
        assertThat(snapshot.databaseName()).isEqualTo(SCHEMA);
        assertThat(snapshot.mysqlVersion()).startsWith("8.4.");
        assertThat(snapshot.capturedAt()).isNotNull();
        assertThat(snapshot.uptimeSeconds()).isPositive();
        assertThat(snapshot.serverCharacterSet()).isNotBlank();
        assertThat(snapshot.serverCollation()).isNotBlank();
        assertThat(snapshot.connections()).hasNoNullFieldsOrProperties();
        assertThat(snapshot.connectionPool()).hasNoNullFieldsOrProperties();
        assertThat(snapshot.connectionPool().available()).isTrue();
        assertThat(snapshot.workload()).hasNoNullFieldsOrProperties();
        assertThat(snapshot.innodb()).hasNoNullFieldsOrProperties();
        assertThat(snapshot.storageSummary()).hasNoNullFieldsOrProperties();
        assertThat(snapshot.storageSummary().tableCount()).isEqualTo(61);
        System.out.printf("MySQL %s status captured at %s: %d tables, Hikari available, connections %d/%d, "
                        + "aborted %d/%d, buffer usage %s%%, hit %s%%%n",
                snapshot.mysqlVersion(), snapshot.capturedAt(), snapshot.storageSummary().tableCount(),
                snapshot.connections().threadsConnected(), snapshot.connections().maxConnections(),
                snapshot.connections().abortedConnects(), snapshot.connections().abortedClients(),
                snapshot.innodb().usagePercent(), snapshot.innodb().hitRatioPercent());
    }
}
