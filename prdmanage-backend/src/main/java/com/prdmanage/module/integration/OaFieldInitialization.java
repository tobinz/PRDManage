package com.prdmanage.module.integration;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.prdmanage.common.CurrentUser;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Supplier;

public final class OaFieldInitialization {
    private OaFieldInitialization() {}

    public static final List<String> FLOWS = List.of("COM04", "SER01", "BSAL05", "BSCM04", "SER02");

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Item(String workflowType, String state, String version, String runId, String runStatus,
                       String reasonCode, LocalDate requestDate, Integer rawRowCount, Integer capturedRowCount,
                       Integer totalCount, Integer processedCount, Integer failedCount) {}

    public record Progress(boolean complete, List<Item> items) {
        boolean running() {
            return items.stream().anyMatch(item -> "RUNNING".equals(item.state()));
        }
    }

    public record Launch(long id, Runnable submit) {}

    /** Called under the regular runner monitor. Reserve inside the transaction, submit after commit. */
    @FunctionalInterface
    public interface Attempt {
        boolean accept(Supplier<Launch> reserve);
    }

    public interface Runner {
        boolean supports(String flow);
        boolean initialize(CurrentUser actor, String flow, Attempt attempt);
    }
}
