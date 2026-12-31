package com.prdmanage.module.performance.review;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.prdmanage.module.performance.review.ReviewTaskSelection.Task;
import java.time.*;
import java.util.Objects;
import java.util.Set;

/** Resolve a successful observation without mutating the original fact or consulting OA. */
final class ReviewOaEvidenceResolver {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final String PROOF_MISSING="缺完成日期，无法核实同批处理凭据";
    private static final String FUTURE="，OA 处理日为 ";
    private static final String CONFLICT="来源字段冲突";

    record Observation(String type,String key,long id,long run,String node,String quality,
                       String field,LocalDate done,String expected,LocalDate plan,String title,Set<Long> owners) {}
    record Prior(LocalDate completed,String reason) {}
    record Result(Task task,String quality) {}

    static Result resolve(Observation fact,LocalDate cutoff,Prior prior,String raw,
                          boolean strict,boolean singleRowBatch) {
        String type=fact.type();
        String quality=ReviewOaEvidence.quality008(type,fact.node(),fact.quality());
        LocalDate done=ReviewOaEvidence.submissionField(type).equals(fact.field()) ? fact.done() : null;
        boolean oldDone="DONE".equals(quality) && "UNASSIGNED".equals(fact.quality()) && done==null;
        boolean alias=!strict && "SER01".equals(type) && "WORKING".equals(fact.quality());
        if (oldDone || alias) {
            if (prior!=null) {
                if (CONFLICT.equals(prior.reason())) quality="CONFLICT";
                if (oldDone) done=priorDate(prior);
            } else if (raw!=null) {
                var checked=checkedRows(fact,raw);
                if (checked==null || "CONFLICT".equals(checked.quality())) quality="CONFLICT";
                else if (oldDone) done=checked.completedOn();
            } else if (alias && !singleRowBatch) {
                // The representative alone cannot establish which 05D variants were present.
                quality="CONFLICT";
            }
        }
        boolean service=ReviewOaEvidence.expectedWorkflow(type);
        LocalDate plan=service && (fact.expected()==null || "CLEARED".equals(fact.expected())
                || "MISSING".equals(fact.expected())) ? null : fact.plan();
        var task=ReviewTaskSelection.classify(type,fact.key(),fact.id(),Long.toString(fact.run()),fact.title(),
            plan,done,quality,fact.owners(),cutoff,service,"INVALID".equals(fact.expected()),true);
        if (oldDone && "DONE".equals(quality)) {
            if (done==null) task=task.explained(PROOF_MISSING);
            // A future submission is not a completed task yet. Keep its verified date in the
            // snapshot reason until the cutoff reaches it, so mutable raw rows cannot move it.
            else if (done.isAfter(cutoff)) task=task.explained(task.reason()+FUTURE+done);
        }
        return new Result(task,"PENDING".equals(task.state()) ? "PENDING" : quality);
    }

    private static LocalDate priorDate(Prior prior) {
        if (prior.completed()!=null || prior.reason()==null) return prior.completed();
        int at=prior.reason().lastIndexOf(FUTURE);
        if (at<0) return null;
        try {
            return LocalDate.parse(prior.reason().substring(at+FUTURE.length()));
        } catch (DateTimeException invalid) {
            throw ReviewErrors.conflict("当版 OA 处理日期无效，请核查来源");
        }
    }

    private static ReviewOaEvidence checkedRows(Observation fact,String raw) {
        try {
            if (!(JSON.readTree(raw) instanceof ArrayNode rows) || rows.isEmpty()) return null;
            for (var row:rows) {
                if (!row.isObject() || !fact.key().equals(row.path("DANH").asText("").strip())) return null;
            }
            var parsed=ReviewOaEvidence.parse008(fact.type(),rows);
            if (parsed.node()==null || !Objects.equals(ReviewOaEvidence.node008(fact.node()),
                    ReviewOaEvidence.node008(parsed.node()))) return null;
            return parsed;
        } catch (JsonProcessingException invalid) {
            return null;
        }
    }
}
