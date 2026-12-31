package com.prdmanage.module.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.prdmanage.module.performance.review.ReviewOaEvidence;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ReviewOaNodeTest {
    @ParameterizedTest
    @CsvSource({
        "COM04,02任务确认与处理,WORKING,JIHUAWCRQ,TJRQ02",
        "COM04,03检查确认,DONE,JIHUAWCRQ,TJRQ02",
        "COM04,00结束,DONE,JIHUAWCRQ,TJRQ02",
        "COM04,00归档,UNASSIGNED,JIHUAWCRQ,TJRQ02",
        "SER01,05D工程师处理（图书）,WORKING,YUJWCRQ,TJRQ05D",
        "SER01,05E 费用承担部门审批,DONE,YUJWCRQ,TJRQ05D",
        "SER01,06任务关闭,DONE,YUJWCRQ,TJRQ05D",
        "SER01,00结束,DONE,YUJWCRQ,TJRQ05D",
        "SER01,05费用承担部门审批,UNASSIGNED,YUJWCRQ,TJRQ05D",
        "SER01,05D工程师处理,UNASSIGNED,YUJWCRQ,TJRQ05D",
        "SER01,05D工程师处理（其他）,UNASSIGNED,YUJWCRQ,TJRQ05D",
        "SER01,05 D工程师处理（图书）,UNASSIGNED,YUJWCRQ,TJRQ05D",
        "BSAL05,06软件处理,WORKING,JIHRJDZRQ,TIJSJ",
        "BSAL05,07软件归档,DONE,JIHRJDZRQ,TIJSJ",
        "BSAL05,08　到货验收,DONE,JIHRJDZRQ,TIJSJ",
        "BSAL05,00结束,DONE,JIHRJDZRQ,TIJSJ",
        "BSAL05,06任务关闭,UNASSIGNED,JIHRJDZRQ,TIJSJ",
        "BSCM04,04问题处理,WORKING,YUJWCRQ,SHIJWCRQ",
        "BSCM04,05归档确认,DONE,YUJWCRQ,SHIJWCRQ",
        "BSCM04,00结束,DONE,YUJWCRQ,SHIJWCRQ",
        "BSCM04,00归档,UNASSIGNED,YUJWCRQ,SHIJWCRQ",
        "SER02,05工程师现场处理,WORKING,YUJWCRQ,TJRQ05",
        "SER02,08任务关闭审批,DONE,YUJWCRQ,TJRQ05",
        "SER02,00归档,DONE,YUJWCRQ,TJRQ05",
        "SER02,00结束,UNASSIGNED,YUJWCRQ,TJRQ05"
    })
    void policy008MatchesOnlyFullNamesWithinFlow(String flow,String node,String state,String plan,String completion) {
        var rows=JsonNodeFactory.instance.arrayNode();
        rows.addObject().put("NODENAME",node).put(plan,"2026-12-10").put("SHENQRQ","2026-12-01")
            .put(completion,"2026-12-11T16:00:00Z").put("GUIDRQ","2026-12-17");
        var value=ReviewOaEvidence.parse008(flow,rows);
        assertThat(value.quality()).isEqualTo(state);
        assertThat(value.node()).isEqualTo(node);
        assertThat(value.planOn()).isEqualTo("2026-12-10");
        assertThat(value.completionField()).isEqualTo(completion);
        if ("DONE".equals(state)) assertThat(value.completedOn()).isEqualTo("2026-12-12");
        else assertThat(value.completedOn()).isNull();
    }

    @Test void policy008SeparatesWhitespaceConflictAndMissingNode() {
        var rows=JsonNodeFactory.instance.arrayNode();
        var row=rows.addObject().put("NODENAME"," 05E\t费用承担部门审批　");
        assertThat(ReviewOaEvidence.parse008("SER01",rows).quality()).isEqualTo("DONE");
        row.put("NODENAME","05E\n费用承担部门审批");
        assertThat(ReviewOaEvidence.parse008("SER01",rows).quality()).isEqualTo("UNASSIGNED");
        row.put("NODENAME","05D工程师处理（图书）");
        var other=rows.addObject().put("NODENAME","05D工程师处理");
        assertThat(ReviewOaEvidence.parse008("SER01",rows).quality()).isEqualTo("CONFLICT");
        assertThat(ReviewOaEvidence.parse("SER01",rows).quality()).isEqualTo("WORKING");
        other.remove("NODENAME");
        assertThat(ReviewOaEvidence.parse008("SER01",rows).quality()).isIn("CONFLICT","MISSING_NODE");
        row.remove("NODENAME");
        assertThat(ReviewOaEvidence.parse008("SER01",rows).quality()).isEqualTo("MISSING_NODE");
    }

    @Test void policy008SkipsAnExplicitlyExcludedNodeBeforeConflictingDates() {
        var rows=JsonNodeFactory.instance.arrayNode();
        rows.addObject().put("NODENAME","00结束").put("SHENQRQ","2026-12-01").put("TJRQ05","2026-12-10");
        rows.addObject().put("NODENAME","00结束").put("SHENQRQ","2026-12-02").put("TJRQ05","2026-12-14");
        assertThat(ReviewOaEvidence.parse008("SER02",rows).quality()).isEqualTo("UNASSIGNED");
        assertThat(ReviewOaEvidence.parse008("SER02",rows).planOn()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"SER01,06任务关闭,TJRQ05D","SER02,08任务关闭审批,TJRQ05"})
    void dateAnomalyCannotReplaceNodeOrCompletionEvidence(String flow,String node,String field) {
        var rows=JsonNodeFactory.instance.arrayNode();
        rows.addObject().put("NODENAME",node).put(field,"2026-12-17").put("YUJWCRQ","2026-02-30");
        var expected=com.prdmanage.common.OaExpectedDate.resolve(rows,LocalDate.parse("2026-12-15"));
        assertThat(expected.state()).isEqualTo("INVALID");
        assertThat(expected.date()).isEqualTo("2026-12-15");
        assertThat(ReviewOaEvidence.parse(flow,rows).completedOn()).isEqualTo("2026-12-17");
        assertThat(ReviewOaEvidence.parse(flow,rows).planOn()).isNull();
        rows.addObject().put("NODENAME","00结束");
        assertThat(ReviewOaEvidence.parse(flow,rows).quality()).isEqualTo("CONFLICT");
        assertThat(com.prdmanage.common.OaExpectedDate.resolve(rows,null).date()).isNull();
    }

    @ParameterizedTest
    @CsvSource({
        "BSAL05,06 软件处理,WORKING",
        "BSAL05,07 软件归档,DONE",
        "BSAL05,08　到货验收,DONE",
        "BSCM04,04 问题处理,WORKING",
        "BSCM04,05 归档确认,DONE",
        "SER01,05D 工程师处理,WORKING",
        "SER01,05D工程师处理（图书）,WORKING",
        "SER01,05D 工程师处理（图书）,WORKING",
        "SER02,05D工程师处理（图书）,UNASSIGNED",
        "SER01,05工程师处理,UNASSIGNED",
        "SER01,05D工程师处理（其他）,UNASSIGNED",
        "SER01,05 D工程师处理,UNASSIGNED",
        "BSCM04,[X]06 问题处理完成,UNASSIGNED",
        "BSCM04,4 问题处理,UNASSIGNED",
        "BSCM04,04 问题处理完成,UNASSIGNED",
        "BSCM04,04 问题 处理,UNASSIGNED",
        "COM04,02  任务确认与处理,WORKING",
        "SER02,00 结束,DONE"
    })
    void parsesOnlyDeclaredNodesAndRetainsSource(String type, String node, String quality) {
        var rows = JsonNodeFactory.instance.arrayNode();
        rows.addObject().put("NODENAME", node);
        var fact = ReviewOaEvidence.parse(type, rows);
        assertThat(fact.quality()).isEqualTo(quality);
        assertThat(fact.node()).isEqualTo(node);
    }

    @Test
    void oldFactsChangeClassificationOnlyWhenUnassignedAndUnambiguous() {
        assertThat(ReviewOaEvidence.effectiveQuality("BSCM04","04 问题处理","UNASSIGNED")).isEqualTo("WORKING");
        assertThat(ReviewOaEvidence.effectiveQuality("BSAL05","07 软件归档","UNASSIGNED")).isEqualTo("DONE");
        assertThat(ReviewOaEvidence.effectiveQuality("SER01","05D工程师处理（图书）","UNASSIGNED")).isEqualTo("WORKING");
        assertThat(ReviewOaEvidence.effectiveQuality("SER01","05D工程师处理（图书）","CONFLICT")).isEqualTo("CONFLICT");
        assertThat(ReviewOaEvidence.effectiveQuality("BSCM04",null,"MISSING_NODE")).isEqualTo("MISSING_NODE");
    }

    @Test
    void confirmedLibraryAliasRemainsOpenEvenIfASubmissionIsPresent() {
        var rows = JsonNodeFactory.instance.arrayNode();
        rows.addObject().put("NODENAME","05D工程师处理（图书）").put("TJRQ05D","2026-12-03");
        rows.addObject().put("NODENAME","05D工程师处理");
        var fact = ReviewOaEvidence.parse("SER01",rows);
        assertThat(fact.quality()).isEqualTo("WORKING");
        assertThat(fact.completedAt()).isNull();
    }

    @Test
    void equivalentSpacesAreNotConflictsButDifferentNodesAre() {
        var rows = JsonNodeFactory.instance.arrayNode();
        rows.addObject().put("nodename","07 软件归档").put("TIJSJ","2026-12-01");
        rows.addObject().put("NODENAME","07软件归档");
        var fact = ReviewOaEvidence.parse("BSAL05", rows);
        assertThat(fact.quality()).isEqualTo("DONE");
        assertThat(fact.completedOn()).isEqualTo(LocalDate.of(2026,12,1));
        rows.addObject().put("NODENAME","08到货验收");
        assertThat(ReviewOaEvidence.parse("BSAL05",rows).quality()).isEqualTo("CONFLICT");
    }
}
