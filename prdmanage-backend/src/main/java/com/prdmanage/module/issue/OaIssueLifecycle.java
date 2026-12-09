package com.prdmanage.module.issue;

import static com.prdmanage.module.issue.IssueTypes.Status.*;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.prdmanage.module.issue.IssueMapper.Stored;
import com.prdmanage.module.issue.IssueTypes.Status;
import com.prdmanage.module.issue.OaIssueBatch.Item;
import com.prdmanage.module.issue.OaIssueBatch.Value;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

record OaIssueLifecycle(Status status, LocalDate actualCompletionDate, LocalDate resolvedOn, LocalDate closedOn,
                        boolean syncOwners, boolean conflict, NoteAction noteAction, String targetNote) {
    private static final int DESCRIPTION_LIMIT = 10_000;
    static final OaIssueLifecycle INITIAL = preserve(null, false);

    enum NoteAction { KEEP, WRITE, CLEAR }
    record NoteEdit(String description, String appliedCloseNote, boolean conflict) {}
    private record DateChoice(LocalDate date, String source, boolean conflict) {}
    private record DateCandidate(Value<LocalDate> value, String source) {}

    static OaIssueLifecycle evaluate(Item item, Stored before, boolean historicalClosed, LocalDate fallbackProposedOn) {
        return evaluate(item, before, historicalClosed, false, fallbackProposedOn);
    }

    static OaIssueLifecycle evaluate(Item item, Stored before, boolean historicalClosed, boolean historicalDatesFilled,
                                    LocalDate fallbackProposedOn) {
        var archive = item.date("GUIDRQ");
        var actual = item.date("SHIJWCRQ");
        var engineers = item.engineers();
        var archiveStatus = item.text("LIUCZT");
        if (before != null && before.status() == CLOSED && historicalClosed && archive.value() == null) {
            return preserve(before, archive.invalid() || actual.invalid() || engineers.invalid() || archiveStatus.invalid());
        }
        if (archive.invalid()) return preserve(before, true);
        if (archived(archive, archiveStatus)) {
            return close(item, before, actual, archive.value(), fallbackProposedOn, engineers.invalid(), historicalDatesFilled);
        }
        var previousClose = before == null ? null : before.closedOn();
        boolean invalidStatus = archiveStatus.invalid()
                || archiveStatus.value() != null && !"未归档".equals(archiveStatus.value());
        if (actual.value() != null) {
            return new OaIssueLifecycle(RESOLVED, actual.value(), actual.value(), previousClose,
                    true, engineers.invalid() || invalidStatus, NoteAction.CLEAR, null);
        }
        boolean invalidInput = actual.invalid() || invalidStatus;
        if (!invalidInput && !engineers.names().isEmpty()) {
            return new OaIssueLifecycle(IN_PROGRESS, null, null, previousClose,
                    true, engineers.invalid(), NoteAction.CLEAR, null);
        }
        return preserve(before, invalidInput || engineers.invalid());
    }

    static OaIssueLifecycle preserve(Stored before, boolean conflict) {
        return new OaIssueLifecycle(before == null ? UNASSIGNED : before.status(),
                before == null ? null : before.actualCompletionDate(),
                before == null ? null : before.resolvedOn(), before == null ? null : before.closedOn(),
                false, conflict, NoteAction.KEEP, null);
    }

    static boolean archived(Item item) {
        return archived(item.date("GUIDRQ"), item.text("LIUCZT"));
    }

    private static boolean archived(Value<LocalDate> archive, Value<String> archiveStatus) {
        return archive.value() != null || !archive.present() && "已归档".equals(archiveStatus.value());
    }

    static boolean invalidArchive(Item item) {
        return item.date("GUIDRQ").invalid();
    }

    private static OaIssueLifecycle close(Item item, Stored before, Value<LocalDate> actual, LocalDate archive,
                                          LocalDate fallbackProposedOn, boolean engineerConflict, boolean historicalDatesFilled) {
        var completion = completion(item, actual);
        var closure = archive == null ? closeWithoutArchive(item, completion, fallbackProposedOn)
                : new DateChoice(archive, "OA归档日期", false);
        String note = "OA同步关闭日期说明：" + (archive == null ? "OA无归档日期，" : "")
                + "取自" + closure.source() + "（" + closure.date() + "）";
        var resolvedOn = before == null || before.resolvedOn() == null ? actual.value() : before.resolvedOn();
        var completionDate = completion.date();
        if (completionDate == null && historicalDatesFilled && before != null && before.status() == CLOSED) {
            completionDate = before.actualCompletionDate();
        }
        return new OaIssueLifecycle(CLOSED, completionDate, resolvedOn, closure.date(), true,
                engineerConflict || completion.conflict() || closure.conflict(), NoteAction.WRITE, note);
    }

    static boolean hasCompletionDate(Item item) {
        return completion(item, item.date("SHIJWCRQ")).date() != null;
    }

    private static DateChoice completion(Item item, Value<LocalDate> actual) {
        return firstCompletionDate(List.of(new DateCandidate(actual, "OA实际完成日期"),
                new DateCandidate(item.date("YUJWCRQ"), "OA预计完成日期"),
                new DateCandidate(item.date("YUJJCRQ"), "OA要求完成日期")));
    }

    private static DateChoice firstCompletionDate(List<DateCandidate> dates) {
        boolean conflict = false;
        for (var date : dates) {
            if (date.value().value() != null) return new DateChoice(date.value().value(), date.source(), conflict);
            conflict |= date.value().invalid();
        }
        return new DateChoice(null, null, conflict);
    }

    private static DateChoice closeWithoutArchive(Item item, DateChoice completion, LocalDate fallbackProposedOn) {
        if (completion.date() != null) return completion;
        var proposed = item.date("SHENQRQ");
        boolean conflict = completion.conflict() || proposed.invalid();
        return proposed.value() == null ? new DateChoice(fallbackProposedOn, "工单申请日期", conflict)
                : new DateChoice(proposed.value(), "OA申请日期", conflict);
    }

    NoteEdit mergeNote(String priorDescription, String previousCloseNote) {
        var unchanged = new NoteEdit(priorDescription, previousCloseNote, false);
        if (noteAction == NoteAction.KEEP || noteAction == NoteAction.CLEAR && previousCloseNote == null) return unchanged;

        var lines = priorDescription == null ? List.<String>of() : Arrays.asList(priorDescription.split("\n", -1));
        if (previousCloseNote == null) {
            if (lines.contains(targetNote)) return new NoteEdit(priorDescription, targetNote, false);
            String candidate = priorDescription == null || priorDescription.isEmpty() ? targetNote
                    : priorDescription + "\n" + targetNote;
            return writeNote(candidate, unchanged);
        }

        int match = lines.indexOf(previousCloseNote);
        if (previousCloseNote.isEmpty() || match < 0 || match != lines.lastIndexOf(previousCloseNote)) {
            return new NoteEdit(priorDescription, previousCloseNote, true);
        }
        var edited = new ArrayList<>(lines);
        if (noteAction == NoteAction.CLEAR) {
            edited.remove(match);
            String cleaned = String.join("\n", edited);
            return new NoteEdit(cleaned.isEmpty() ? null : cleaned, null, false);
        }
        if (previousCloseNote.equals(targetNote)) return unchanged;
        edited.set(match, targetNote);
        return writeNote(String.join("\n", edited), unchanged);
    }

    private NoteEdit writeNote(String candidate, NoteEdit previous) {
        return candidate.codePointCount(0, candidate.length()) > DESCRIPTION_LIMIT
                ? new NoteEdit(previous.description(), previous.appliedCloseNote(), true)
                : new NoteEdit(candidate, targetNote, false);
    }

    boolean changed(Stored before, String afterDescription) {
        if (before == null) {
            return status != UNASSIGNED || actualCompletionDate != null || resolvedOn != null || closedOn != null
                    || afterDescription != null;
        }
        return status != before.status() || !Objects.equals(actualCompletionDate, before.actualCompletionDate())
                || !Objects.equals(resolvedOn, before.resolvedOn()) || !Objects.equals(closedOn, before.closedOn())
                || !Objects.equals(afterDescription, before.description());
    }

    ObjectNode audit(long runId, Stored before, String afterDescription) {
        var summary = JsonNodeFactory.instance.objectNode().put("runId", Long.toString(runId));
        if (!changed(before, afterDescription)) return summary;
        return summary
                .put("statusBefore", before == null ? null : before.status().name())
                .put("statusAfter", status.name())
                .put("actualCompletionDateBefore", before == null ? null : dateText(before.actualCompletionDate()))
                .put("actualCompletionDateAfter", dateText(actualCompletionDate))
                .put("resolvedOnBefore", before == null ? null : dateText(before.resolvedOn()))
                .put("resolvedOnAfter", dateText(resolvedOn))
                .put("closedOnBefore", before == null ? null : dateText(before.closedOn()))
                .put("closedOnAfter", dateText(closedOn));
    }

    private static String dateText(LocalDate date) {
        return date == null ? null : date.toString();
    }
}
