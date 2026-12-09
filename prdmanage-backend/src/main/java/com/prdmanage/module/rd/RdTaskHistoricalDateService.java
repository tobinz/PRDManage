package com.prdmanage.module.rd;

import static com.prdmanage.module.rd.RdTypes.HistoricalDateScope.SELECTED;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.prdmanage.common.ApiException;
import com.prdmanage.common.BusinessClock;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.common.PageResult;
import com.prdmanage.module.rd.RdTaskHistoricalDateMapper.LockedDate;
import com.prdmanage.module.rd.RdTaskHistoricalDateMapper.Snapshot;
import com.prdmanage.module.rd.RdTypes.TaskHistoricalDateCandidate;
import com.prdmanage.module.rd.RdTypes.TaskHistoricalDateItem;
import com.prdmanage.module.rd.RdTypes.TaskHistoricalDateResult;
import com.prdmanage.module.rd.RdTypes.TaskHistoricalDateWrite;
import com.prdmanage.module.system.OperationAudit;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class RdTaskHistoricalDateService {
    private static final String SOURCE = "预计完成日期";
    private final RdTaskHistoricalDateMapper dates;
    private final RdTaskLocks locks;
    private final OperationAudit audit;
    private final BusinessClock clock;

    RdTaskHistoricalDateService(RdTaskHistoricalDateMapper dates, RdTaskLocks locks,
                                OperationAudit audit, BusinessClock clock) {
        this.dates = dates;
        this.locks = locks;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<TaskHistoricalDateCandidate> candidates(CurrentUser actor, int pageNum, int pageSize) {
        requireAdmin(actor);
        var items = dates.candidates(RdQueries.offset(pageNum, pageSize), pageSize);
        return new PageResult<>(items, dates.count(), pageNum, pageSize);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TaskHistoricalDateResult execute(CurrentUser actor, TaskHistoricalDateWrite input) {
        requireAdmin(actor);
        boolean selected = input.scope() == SELECTED;
        var rows = selected ? selected(input.items()) : matching(input);
        if (rows.isEmpty()) return new TaskHistoricalDateResult(0, 0);
        locks.projectsExclusive(rows.stream().map(Snapshot::projectId).distinct().toList());
        var instant = clock.now();
        var today = LocalDate.ofInstant(instant, BusinessClock.BUSINESS_ZONE);
        var now = LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
        String actorName = actor.displayName().replaceAll("\\R", " ");
        int updated = 0;
        for (var snapshot : rows) {
            var task = locks.historicalDate(snapshot.id()).orElse(null);
            if (task == null || task.version() != snapshot.version() || task.projectId() != snapshot.projectId()) {
                if (selected) throw conflict(snapshot.taskNo());
                continue;
            }
            if (task.eligible()) {
                update(actor.id(), snapshot.taskNo(), task, actorName, today, now);
                updated++;
            }
        }
        return new TaskHistoricalDateResult(updated, rows.size() - updated);
    }

    private List<Snapshot> selected(List<TaskHistoricalDateItem> items) {
        if (items == null || items.isEmpty()) throw RdChecks.field("items", "请选择要更新的任务");
        var versions = new HashMap<Long, Long>();
        for (var item : items) {
            if (versions.putIfAbsent(item.id(), item.version()) != null) {
                throw RdChecks.field("items", "同一任务不能重复提交");
            }
        }
        var rows = dates.selected(versions.keySet());
        if (rows.size() != versions.size()) throw RdChecks.notFound();
        for (var row : rows) {
            if (versions.get(row.id()) != row.version()) throw conflict(row.taskNo());
        }
        return rows;
    }

    private List<Snapshot> matching(TaskHistoricalDateWrite input) {
        if (!input.confirmAll()) throw RdChecks.field("confirmAll", "请确认更新全部符合条件的任务");
        if (input.items() != null && !input.items().isEmpty()) {
            throw RdChecks.field("items", "更新全部符合条件的任务时无需提交勾选项");
        }
        return dates.matching();
    }

    private void update(long actorId, String taskNo, LockedDate task, String actorName, LocalDate today,
                        LocalDateTime now) {
        String note = "历史数据更新：实际完成日期由空补为 " + task.plannedEndDate() + "，来源为" + SOURCE
                + "；更新人" + actorName + "，更新日期" + today;
        String prior = task.description();
        String description = prior == null || prior.isEmpty() ? note : prior + "\n" + note;
        try {
            RdChecks.text(description, "description");
        } catch (ApiException error) {
            throw RdChecks.field("description", "任务 " + taskNo + " 的说明追加更新记录后超过 65,535 字节");
        }
        if (dates.fillActualEnd(task, description, now) != 1) throw conflict(taskNo);
        var summary = JsonNodeFactory.instance.objectNode().putNull("actualCompletionDateBefore")
                .put("actualCompletionDateAfter", task.plannedEndDate().toString()).put("actualDateSource", SOURCE);
        audit.record(actorId, "RD_TASK", task.id(), "HISTORICAL_DATE", summary);
    }

    private static void requireAdmin(CurrentUser actor) {
        if (actor == null || !actor.systemAdmin()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "OPERATION_FORBIDDEN", "只有系统管理员可更新历史数据");
        }
    }

    private static ApiException conflict(String taskNo) {
        return new ApiException(HttpStatus.CONFLICT, "VERSION_CONFLICT", "任务已更新，请刷新候选",
                Map.of("conflicts", List.of(taskNo)), null);
    }
}
