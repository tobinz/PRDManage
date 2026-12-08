package com.prdmanage.module.issue;

import static com.prdmanage.module.issue.IssueTypes.Status.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prdmanage.common.ApiException;
import com.prdmanage.module.issue.IssueMapper.Stored;
import com.prdmanage.module.issue.IssueObjectLinks.Links;
import com.prdmanage.module.issue.OaIssueLifecycle.NoteAction;
import com.prdmanage.module.issue.OaIssueLifecycle.NoteEdit;
import com.prdmanage.module.issue.IssueTypes.Create;
import com.prdmanage.module.issue.IssueTypes.Status;
import com.prdmanage.module.issue.IssueTypes.Type;
import com.prdmanage.module.issue.IssueTypes.Update;
import com.prdmanage.module.issue.IssueTypes.WorkOrderFields;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class IssueExpectedDateAndOaLifecycleTest {
    private static final LocalDate REQUIRED = LocalDate.parse("2026-11-30");
    private static final LocalDate EXPECTED = LocalDate.parse("2026-12-05");
    private static final LocalDate RESOLVED_ON = LocalDate.parse("2026-11-24");
    private static final LocalDate ARCHIVED_ON = LocalDate.parse("2026-11-26");
    private static final String MANUAL_NOTE = "OA同步关闭日期说明：已电话核实";
    private final ObjectMapper json = new ObjectMapper();
    private final IssueRules rules = new IssueRules(null);

    @Test
    void mapsExpectedDateBeforeRequiredDateAndPreservesBaselineOnInvalidOaInput() {
        var fields = WorkOrderFields.EMPTY.withExpectedCompletionDate(REQUIRED);
        var order = new OaIssueMerge.WorkOrder(fields, fields);
        assertThat(order.merge(dateItem("工程师", EXPECTED.toString()))).isFalse();
        assertThat(order.current().expectedCompletionDate()).isEqualTo(EXPECTED);
        assertThat(order.applied().expectedCompletionDate()).isEqualTo(EXPECTED);
        assertThat(order.merge(dateItem("工程师", "2026-02-30"))).isTrue();
        assertThat(order.merge(item(Map.of("WENTCLGCS", "工程师", "YUJWCRQ", REQUIRED.toString()),
                Map.of("YUJWCRQ", EXPECTED.toString())))).isTrue();
        assertThat(order.current().expectedCompletionDate()).isEqualTo(EXPECTED);
        assertThat(order.merge(dateItem("工程师", " "))).isFalse();
        assertThat(order.current().expectedCompletionDate()).isEqualTo(REQUIRED);
    }

    @Test
    void keepsRequiredDateAndClearsUneditedExpectedDateWhenOaEngineerIsEmpty() {
        var source = dateItem("　 ", EXPECTED.toString());
        var old = WorkOrderFields.EMPTY.withExpectedCompletionDate(REQUIRED);
        for (var baseline : List.of(WorkOrderFields.EMPTY, old)) {
            var order = new OaIssueMerge.WorkOrder(baseline, baseline);
            assertThat(order.merge(source)).isFalse();
            assertThat(order.current().requiredCompletionDate()).isEqualTo(REQUIRED);
            assertThat(order.current().expectedCompletionDate()).isNull();
            assertThat(order.applied().expectedCompletionDate()).isNull();
        }
    }

    @Test
    void realignsManuallyClearedBaselineThenAcceptsDateWhenOaAddsEngineer() {
        var old = WorkOrderFields.EMPTY.withExpectedCompletionDate(REQUIRED);
        var order = new OaIssueMerge.WorkOrder(WorkOrderFields.EMPTY, old);
        assertThat(order.merge(dateItem("", EXPECTED.toString()))).isFalse();
        assertThat(order.current().expectedCompletionDate()).isNull();
        assertThat(order.applied().expectedCompletionDate()).isNull();
        assertThat(order.merge(dateItem("工程师", EXPECTED.toString()))).isFalse();
        assertThat(order.current().expectedCompletionDate()).isEqualTo(EXPECTED);
        assertThat(order.applied().expectedCompletionDate()).isEqualTo(EXPECTED);
    }

    @Test
    void flagsNonemptyManualDateAndKeepsBaselineForInvalidEngineerPlaceholders() {
        var old = WorkOrderFields.EMPTY.withExpectedCompletionDate(REQUIRED);
        var manual = WorkOrderFields.EMPTY.withExpectedCompletionDate(EXPECTED);
        var order = new OaIssueMerge.WorkOrder(manual, old);
        assertThat(order.merge(dateItem("", REQUIRED.toString()))).isTrue();
        assertThat(order.current().expectedCompletionDate()).isEqualTo(EXPECTED);
        assertThat(order.applied().expectedCompletionDate()).isEqualTo(REQUIRED);
        for (String placeholder : List.of("—", "，、", "长".repeat(121))) {
            var untouched = new OaIssueMerge.WorkOrder(old, old);
            assertThat(untouched.merge(dateItem(placeholder, EXPECTED.toString()))).isTrue();
            assertThat(untouched.current().expectedCompletionDate()).isEqualTo(REQUIRED);
            assertThat(untouched.applied().expectedCompletionDate()).isEqualTo(REQUIRED);
        }
    }

    @Test
    void resolvesWithActualDateWhenUnarchivedAndClosesForAnyStatusWhenArchiveDateIsValid() {
        var actual = RESOLVED_ON.toString();
        var resolved = evaluate(item(Map.of("SHIJWCRQ", actual, "LIUCZT", "未归档")), null);
        assertThat(resolved).isEqualTo(new OaIssueLifecycle(RESOLVED, RESOLVED_ON, RESOLVED_ON, null,
                true, false, NoteAction.CLEAR, null));
        var unarchived = Map.of("SHIJWCRQ", actual, "GUIDRQ", ARCHIVED_ON.toString(), "LIUCZT", "未归档");
        var archived = Map.of("SHIJWCRQ", actual, "GUIDRQ", ARCHIVED_ON.toString(), "LIUCZT", "已归档");
        var statusMissing = Map.of("SHIJWCRQ", actual, "GUIDRQ", ARCHIVED_ON.toString());
        for (var source : List.of(item(unarchived), item(archived), item(statusMissing), item(unarchived, archived))) {
            var closed = evaluate(source, null);
            assertThat(closed).isEqualTo(new OaIssueLifecycle(CLOSED, RESOLVED_ON, RESOLVED_ON, ARCHIVED_ON,
                    true, false, NoteAction.WRITE, "OA同步关闭日期说明：取自OA归档日期（2026-11-26）"));
        }
    }

    @Test
    void keepsHistoricalStateAndDatesWhenOaArchiveDateIsInvalidOrConflicted() {
        var before = stored(CLOSED, null, ARCHIVED_ON, RESOLVED_ON, ARCHIVED_ON, MANUAL_NOTE);
        var invalid = item(Map.of("SHIJWCRQ", RESOLVED_ON.toString(), "GUIDRQ", "2026-02-30", "LIUCZT", "已归档"));
        var conflicting = item(
                Map.of("SHIJWCRQ", RESOLVED_ON.toString(), "GUIDRQ", "2026-11-26", "LIUCZT", "已归档"),
                Map.of("SHIJWCRQ", RESOLVED_ON.toString(), "GUIDRQ", "2026-11-27", "LIUCZT", "已归档"));
        for (var source : List.of(invalid, conflicting)) {
            var result = evaluate(source, before);
            assertThat(result).isEqualTo(new OaIssueLifecycle(CLOSED, ARCHIVED_ON, RESOLVED_ON, ARCHIVED_ON,
                    false, true, NoteAction.KEEP, null));
            assertThat(result.changed(before, MANUAL_NOTE)).isFalse();
            assertThat(evaluate(source, null)).isEqualTo(new OaIssueLifecycle(UNASSIGNED, null, null, null,
                    false, true, NoteAction.KEEP, null));
        }
    }

    @Test
    void closesUsingEachDateFallbackAndFlagsInvalidHigherPriorityDates() {
        assertFallback(Map.of("SHIJWCRQ", RESOLVED_ON.toString(), "YUJWCRQ", EXPECTED.toString()),
                RESOLVED_ON, RESOLVED_ON, "OA实际完成日期", false);
        assertFallback(Map.of("YUJWCRQ", EXPECTED.toString(), "YUJJCRQ", REQUIRED.toString()),
                EXPECTED, EXPECTED, "OA预计完成日期", false);
        assertFallback(Map.of("SHIJWCRQ", "2026-02-30", "YUJWCRQ", "2026-02-30", "YUJJCRQ", REQUIRED.toString()),
                REQUIRED, REQUIRED, "OA要求完成日期", true);
        assertFallback(Map.of("SHENQRQ", RESOLVED_ON.toString(), "WENTCLGCS", "工程师"),
                null, RESOLVED_ON, "OA申请日期", false);
        assertFallback(Map.of("SHENQRQ", "2026-02-30"), null, REQUIRED, "工单申请日期", true);
        assertFallback(Map.of(), null, REQUIRED, "工单申请日期", false);
    }

    @Test
    void keepsHistoricalCloseUntilALegitimateOaArchiveDateExists() {
        var before = stored(CLOSED, null, REQUIRED, RESOLVED_ON, ARCHIVED_ON, "强制历史状态更新");
        var archivedWithoutDate = item(Map.of("LIUCZT", "已归档", "SHIJWCRQ", EXPECTED.toString()));
        var protectedClose = OaIssueLifecycle.evaluate(archivedWithoutDate, before, true, before.proposedOn());
        assertThat(protectedClose.changed(before, before.description())).isFalse();
        assertThat(protectedClose.noteAction()).isEqualTo(NoteAction.KEEP);
        var archived = item(Map.of("LIUCZT", "未归档", "GUIDRQ", EXPECTED.toString(), "SHIJWCRQ", REQUIRED.toString()));
        var closed = OaIssueLifecycle.evaluate(archived, before, true, before.proposedOn());
        assertThat(closed.closedOn()).isEqualTo(EXPECTED);
        assertThat(closed.resolvedOn()).isEqualTo(RESOLVED_ON);
        assertThat(closed.mergeNote(before.description(), null).description()).startsWith(before.description() + "\n");
    }

    @Test
    void appendsAndUpdatesOnlyTheSystemNoteAndKeepsItWhenLifecycleIsPreserved() {
        var initial = evaluate(item(Map.of("GUIDRQ", ARCHIVED_ON.toString())), null);
        var added = initial.mergeNote(MANUAL_NOTE, null);
        String systemNote = initial.targetNote();
        assertThat(added).isEqualTo(new NoteEdit(MANUAL_NOTE + "\n" + systemNote, systemNote, false));
        assertThat(initial.mergeNote(added.description(), null)).isEqualTo(added);
        assertThat(initial.mergeNote(added.description(), systemNote)).isEqualTo(added);

        var before = stored(CLOSED, null, null, null, ARCHIVED_ON, added.description());
        var kept = evaluate(item(Map.of("LIUCZT", "未归档")), before);
        assertThat(kept.closedOn()).isEqualTo(ARCHIVED_ON);
        assertThat(kept.noteAction()).isEqualTo(NoteAction.KEEP);
        assertThat(kept.mergeNote(added.description(), systemNote)).isEqualTo(added);

        var corrected = evaluate(item(Map.of("GUIDRQ", EXPECTED.toString())), before);
        assertThat(corrected.mergeNote(added.description() + "\n\n人工末行\n", systemNote))
                .isEqualTo(new NoteEdit(MANUAL_NOTE + "\n" + corrected.targetNote() + "\n\n人工末行\n",
                        corrected.targetNote(), false));

        var progress = item(Map.of("WENTCLGCS", "工程师"));
        var resolved = item(Map.of("SHIJWCRQ", RESOLVED_ON.toString()));
        for (var source : List.of(progress, resolved)) {
            var reopened = evaluate(source, before);
            assertThat(reopened.closedOn()).isEqualTo(ARCHIVED_ON);
            assertThat(reopened.noteAction()).isEqualTo(NoteAction.CLEAR);
            assertThat(reopened.mergeNote(added.description(), systemNote)).isEqualTo(new NoteEdit(MANUAL_NOTE, null, false));
        }
    }

    @Test
    void preservesDescriptionAndBaselineWhenNoteIsAmbiguousOrWouldExceedCodePointLimit() {
        var lifecycle = evaluate(item(Map.of("GUIDRQ", ARCHIVED_ON.toString())), null);
        var reopened = evaluate(item(Map.of("WENTCLGCS", "工程师")), null);
        String note = lifecycle.targetNote();
        for (String edited : List.of(note + "（人工编辑）", MANUAL_NOTE, note + "\n" + note)) {
            var conflict = new NoteEdit(edited, note, true);
            assertThat(lifecycle.mergeNote(edited, note)).isEqualTo(conflict);
            assertThat(reopened.mergeNote(edited, note)).isEqualTo(conflict);
        }
        String withinLimit = "🙂".repeat(9_999 - note.codePointCount(0, note.length()));
        assertThat(lifecycle.mergeNote(withinLimit, null).conflict()).isFalse();
        String overLimit = withinLimit + "🙂";
        assertThat(lifecycle.mergeNote(overLimit, null)).isEqualTo(new NoteEdit(overLimit, null, true));
        var longerNote = evaluate(item(Map.of("LIUCZT", "已归档")), null);
        String current = withinLimit + "\n" + note;
        assertThat(longerNote.mergeNote(current, note)).isEqualTo(new NoteEdit(current, note, true));
    }

    @Test
    void frozenComparisonIgnoresAppliedLifecycleFieldsAndKeepsOtherDifferences() {
        var before = item(Map.of("LIUCZT", "未归档", "SHIJWCRQ", RESOLVED_ON.toString(), "YUJWCRQ", EXPECTED.toString()));
        var after = item(Map.of("LIUCZT", "未归档", "SHIJWCRQ", REQUIRED.toString(),
                "GUIDRQ", ARCHIVED_ON.toString(), "YUJWCRQ", EXPECTED.toString()));
        assertThat(OaIssueMerge.frozenFieldsDiffer(after, before.rows())).isFalse();
        var other = item(Map.of("LIUCZT", "已归档", "GUIDRQ", ARCHIVED_ON.toString(), "YUJWCRQ", REQUIRED.toString()));
        assertThat(OaIssueMerge.frozenFieldsDiffer(other, before.rows())).isTrue();
    }

    @Test
    void parsesExpectedDateAndPreservesOmissionButAllowsExplicitClearing() throws Exception {
        var input = json.readValue("{\"expectedCompletionDate\":\"2026-12-05\"}", Create.class);
        assertThat(rules.createWorkOrder(input).expectedCompletionDate()).isEqualTo(EXPECTED);
        var before = stored(IN_PROGRESS, EXPECTED, null, null);
        assertThat(editedExpectedDate(before, "{}")).isEqualTo(EXPECTED);
        assertThat(editedExpectedDate(before, "{\"expectedCompletionDate\":null}")).isNull();
        assertThat(editedExpectedDate(before, "{\"expectedCompletionDate\":\"\"}")).isNull();
        assertThatThrownBy(() -> editedExpectedDate(before, "{\"expectedCompletionDate\":\"2026-02-30\"}"))
                .isInstanceOfSatisfying(ApiException.class, failure ->
                        assertThat(failure.details().get("fieldErrors")).isInstanceOfSatisfying(Map.class,
                                errors -> assertThat(errors.containsKey("expectedCompletionDate")).isTrue()));
    }

    @Test
    void rejectsManualExpectedDateChangesForBothTerminalStatuses() throws Exception {
        var request = json.readValue("{\"version\":\"0\",\"expectedCompletionDate\":null}", Update.class);
        for (var status : List.of(RESOLVED, CLOSED)) {
            var before = stored(status, EXPECTED, null, RESOLVED_ON);
            assertThatThrownBy(() -> rules.requireEditable(before, request))
                    .isInstanceOfSatisfying(ApiException.class,
                            failure -> assertThat(failure.errorCode()).isEqualTo("INVALID_TRANSITION"));
        }
    }

    private LocalDate editedExpectedDate(Stored before, String payload) throws Exception {
        var input = json.readValue(payload, Update.class);
        return rules.edit(before, input, null, null, null, Links.EMPTY).workOrderFields().expectedCompletionDate();
    }

    private static Stored stored(Status status, LocalDate expected, LocalDate actual, LocalDate resolvedOn) {
        return stored(status, expected, actual, resolvedOn, null, null);
    }

    private static Stored stored(Status status, LocalDate expected, LocalDate actual, LocalDate resolvedOn,
                                 LocalDate closedOn, String description) {
        return new Stored(1L, "TEST-1", "工单", Type.REQUIREMENT, status, null, null, null, null, null,
                null, null, null, null, null, 1L, REQUIRED,
                null, null, null, resolvedOn, null, null, closedOn, "<p>工单</p>", null, null, description,
                null, null, null, null, REQUIRED, expected, actual, false, 0L);
    }

    private void assertFallback(Map<String, String> dates, LocalDate actual, LocalDate closedOn, String source, boolean conflict) {
        var row = new HashMap<>(dates);
        row.put("LIUCZT", "已归档");
        var closed = evaluate(item(row), null);
        assertThat(closed.status()).isEqualTo(CLOSED);
        assertThat(closed.actualCompletionDate()).isEqualTo(actual);
        assertThat(closed.closedOn()).isEqualTo(closedOn);
        assertThat(closed.targetNote()).isEqualTo("OA同步关闭日期说明：OA无归档日期，取自" + source + "（" + closedOn + "）");
        assertThat(closed.conflict()).isEqualTo(conflict);
    }

    private static OaIssueLifecycle evaluate(OaIssueBatch.Item item, Stored before) {
        return OaIssueLifecycle.evaluate(item, before, false, before == null ? REQUIRED : before.proposedOn());
    }

    private OaIssueBatch.Item dateItem(String engineer, String expected) {
        return item(Map.of("WENTCLGCS", engineer, "YUJJCRQ", REQUIRED.toString(), "YUJWCRQ", expected));
    }

    @SafeVarargs
    private final OaIssueBatch.Item item(Map<String, String>... data) {
        var rows = json.createArrayNode();
        for (var row : data) rows.add(json.valueToTree(row));
        return new OaIssueBatch.Item("TEST-1", List.of(), rows);
    }
}
