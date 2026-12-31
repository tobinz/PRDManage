package com.prdmanage.module.integration;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Immutable document receipt. Reservations may only follow a negative preflight.
 * Repeat the comparison inside the original single-document transaction. */
@Service
public class OaFieldCaptureService {
    // A run belongs to a single worker process. An interrupted run is closed on restart.
    // Bound the lock set without retaining document keys, including those that failed.
    private static final Object[] GUARDS = IntStream.range(0, 256).mapToObj(i -> new Object()).toArray();
    private final OaFieldDocumentMapper documents;

    OaFieldCaptureService(OaFieldDocumentMapper documents) {
        this.documents = documents;
    }

    public static <T> T withDocument(String flow, long run, String danh, Supplier<T> action) {
        synchronized (GUARDS[Math.floorMod(Objects.hash(flow, run, danh), GUARDS.length)]) {
            return action.get();
        }
    }

    public static final class ExpiredBatch extends IllegalStateException {
        ExpiredBatch() { super("OA 同步批次已失效"); }
    }

    public void beforeReservation(String flow, long run, String danh) {
        documents.requireActive(flow, run, danh, false);
    }

    public boolean already(String flow, long run, String danh, List<OaFieldRow.Line> lines, boolean locked) {
        if (lines.isEmpty() || lines.stream().anyMatch(line -> line.row().rejected())) {
            throw new IllegalStateException("OA 单据原始字段存在冲突或缺失");
        }
        if (locked) documents.requireActive(flow, run, danh, true);
        if (!documents.exists(flow, run, danh)) return false;
        if (!documents.lines(flow, run, danh, 0, Integer.MAX_VALUE).equals(lines)) {
            throw new IllegalStateException("OA 同批次单据内容不一致");
        }
        return true;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void save(String flow, long run, String danh, long objectId, List<OaFieldRow.Line> lines) {
        if (!danh.equals(documents.source(flow, objectId))) {
            throw new IllegalStateException("OA 单号与来源不匹配");
        }
        documents.insert(flow, run, danh, objectId, lines);
    }
}
