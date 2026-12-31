package com.prdmanage.module.performance.review;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.prdmanage.module.performance.review.ReviewPeriodMapper.Cutover;
import com.prdmanage.module.performance.review.ReviewPeriodMapper.Period;
import java.time.LocalDate;

/** A month has one forward transition. Never infer the node policy from rule 3 alone. */
public record ReviewEvaluationContext(ReviewRuleSet rules, long first008) {
    private static final String POLICY="oaNodePolicy", START="oaNodePolicyFromRevision";
    private static final ObjectMapper JSON=new ObjectMapper();

    public static boolean activeMonth(Cutover cut,LocalDate month,LocalDate current) {
        return cut.active() && month.equals(current) && cut.activationMonth()!=null
                && !month.isBefore(cut.activationMonth());
    }

    public static boolean uses008(Period period,long revision) {
        if (period==null) return false;
        if (revision<0 || revision>period.revision()) throw ReviewErrors.conflict("成绩版次无效");
        long first=boundary(period);
        return first!=0 && revision>=first;
    }

    static ReviewEvaluationContext target(Period p,ReviewRuleSet rules,boolean latest) {
        long first=boundary(p);
        if (latest && first==0) first=p==null?1:Math.addExact(p.revision(),1);
        if (first!=0 && !rules.revised()) throw ReviewErrors.conflict("节点口径与计分规则不匹配");
        return new ReviewEvaluationContext(rules,first);
    }

    boolean policy008() { return first008>0; }

    void stamp(ObjectNode marks) {
        if (policy008()) marks.put(POLICY,"008").put(START,Long.toString(first008));
    }

    private static long boundary(Period p) {
        if (p==null) return 0;
        var stored=ReviewRuleSet.resolve(p.ruleVersion());
        try {
            JsonNode marks=JSON.readTree(p.sourceWatermarks());
            if (marks==null || !marks.isObject()) throw invalid();
            if (p.revision()==0 && marks.isEmpty()) return 0;
            if (!marks.path("cutoff").asText().equals(p.cutoffDate().toString())
                    || !marks.path("coverage").isObject() || !marks.path("batches").isArray()
                    || !marks.path("inputDigest").isTextual() || marks.path("inputDigest").asText().isBlank()
                    || marks.has("ruleVersion") && !stored.version.equals(marks.path("ruleVersion").textValue()))
                throw invalid();
            if (!marks.has(POLICY) && !marks.has(START)) return 0;
            String value=marks.path(START).textValue();
            if (!stored.revised() || !marks.has("ruleVersion") || !"008".equals(marks.path(POLICY).textValue())
                    || value==null || !value.matches("[1-9][0-9]{0,18}")) throw invalid();
            long first=Long.parseLong(value);
            if (first>p.revision()) throw invalid();
            return first;
        } catch (JsonProcessingException | IllegalArgumentException ex) {
            throw invalid();
        }
    }

    private static com.prdmanage.common.ApiException invalid() {
        return ReviewErrors.conflict("节点口径或来源水位不完整，请核对已发布版次");
    }
}
