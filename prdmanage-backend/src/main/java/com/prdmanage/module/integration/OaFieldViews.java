package com.prdmanage.module.integration;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Read-only OA evidence. Null values retain their meaning through the accompanying kind or status. */
public final class OaFieldViews {
    private OaFieldViews() {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Batch(String workflowType, String runId, String origin, LocalDate requestDate,
                        boolean dateProvided, String status, LocalDateTime finishedAt, int rowCount) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Batches(List<Batch> items, int total, int pageNum, int pageSize, String notice) {}

    public record Row(int sourceLine, int detailNo, List<Field> fields) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Field(String key, String label, String kind, String value, List<Variant> variants) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Variant(String originalKey, int occurrenceNo, String kind, String value) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record NodeCheck(LocalDate cutoff, String selectedRunId, String decision, String reasonCode) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Rows(List<Row> items, int total, int pageNum, int pageSize, NodeCheck nodeCheck) {}
}
