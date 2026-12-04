package com.prdmanage.module.rd;

import static com.prdmanage.module.access.TargetType.RD_PROJECT;
import static com.prdmanage.module.access.TargetType.RD_TASK;

import com.prdmanage.common.BusinessClock;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.module.access.ObjectAccessService;
import com.prdmanage.module.access.ObjectKey;
import com.prdmanage.module.rd.RdTypes.RdGanttGraph;
import com.prdmanage.module.system.SecurityAuditEvents;
import com.prdmanage.module.system.SecurityAuditEvents.GanttFormat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class RdGanttService {
    private final RdProjectService projects;
    private final RdGanttMapper graph;
    private final ObjectAccessService access;
    private final BusinessClock clock;
    private final SecurityAuditEvents audits;

    RdGanttService(RdProjectService projects, RdGanttMapper graph, ObjectAccessService access, BusinessClock clock,
                   SecurityAuditEvents audits) {
        this.projects = projects;
        this.graph = graph;
        this.access = access;
        this.clock = clock;
        this.audits = audits;
    }

    @Transactional(readOnly = true)
    public RdGanttGraph read(CurrentUser actor, long projectId, Long packageId) {
        var project = projects.detail(actor, projectId);
        var packages = graph.packages(projectId, packageId, access.scope(actor, RD_TASK, "t"));
        if (packageId != null && packages.isEmpty()) throw RdChecks.notFound();
        var date = clock.businessDate();
        var filter = RdTaskFilter.gantt(projectId, packageId);
        var tasks = graph.tasks(filter.query(actor, access, date, 0), date, access.scope(actor, RD_TASK, "predecessor"));
        return new RdGanttGraph(project, packages, tasks);
    }

    @Transactional
    public void auditOutput(CurrentUser actor, long projectId, Long packageId, GanttFormat format) {
        access.requireReadable(actor, new ObjectKey(RD_PROJECT, projectId));
        if (packageId != null && !graph.packageVisible(projectId, packageId, access.scope(actor, RD_TASK, "t"))) {
            throw RdChecks.notFound();
        }
        audits.gantt(actor.id(), projectId, packageId, format);
    }
}
