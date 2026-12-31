package com.prdmanage.module.performance.review;

import com.prdmanage.common.BusinessClock;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.module.access.ObjectKey;
import com.prdmanage.module.access.ObjectScopePolicy;
import com.prdmanage.module.access.TargetType;
import com.prdmanage.module.integration.OaFieldViews.NodeCheck;
import com.prdmanage.module.performance.PerformanceEvaluationRules;
import com.prdmanage.module.system.permission.PermissionService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Only the node decision is exposed. The source endpoint validates the requested document and batch. */
@Service
public class ReviewOaNodeCheckService {
    private final ReviewOaFactMapper facts;
    private final ReviewAccessPolicy access;
    private final PermissionService permissions;
    private final ObjectScopePolicy objects;
    private final BusinessClock clock;

    public ReviewOaNodeCheckService(ReviewOaFactMapper facts, ReviewAccessPolicy access,
                                    PermissionService permissions, ObjectScopePolicy objects, BusinessClock clock) {
        this.facts = facts;
        this.access = access;
        this.permissions = permissions;
        this.objects = objects;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public NodeCheck check(CurrentUser actor, String flow, String danh, long objectId, long runId) {
        var cutoff = clock.businessDate();
        if (actor == null || flow == null || !ReviewOaEvidence.types().contains(flow)
                || !permissions.hasAction(actor, "PERFORMANCE", "VIEW")
                || !access.adjustmentPeriod(cutoff.withDayOfMonth(1))) return null;
        var type = "BSCM04".equals(flow) ? TargetType.ISSUE : TargetType.PRESALES_SUPPORT;
        if (!permissions.hasAction(actor, type.name(), "VIEW")
                || !objects.mayRead(actor, new ObjectKey(type, objectId))) return null;

        var selected = facts.latestNode(flow, danh, cutoff).orElse(null);
        if (selected != null && selected.objectId() != objectId) return null;
        if (!access.all(actor)) {
            // A partial view of either owner set must not reveal the other batch's existence.
            var scope = PerformanceEvaluationRules.peopleScope(permissions, actor, "PERFORMANCE", "u");
            if (selected != null && !facts.includesOwners(selected.owners(), scope)) return null;
            if ((selected == null || selected.run() != runId)
                    && !facts.includesOwners(facts.observationOwners(flow, danh, objectId, runId), scope)) return null;
        }
        if (selected == null) return new NodeCheck(cutoff, null, "NOT_SELECTED", "NO_SUCCESS");
        String id = Long.toString(selected.run());
        if (selected.run() != runId) return new NodeCheck(cutoff, id, "NOT_SELECTED", "OTHER_BATCH");

        // The immutable fact already reconciles every line. A date conflict can leave a
        // valid node in place and is considered only after this node eligibility check.
        String nodeState = selected.node() == null ? selected.quality() : "UNASSIGNED";
        return switch (ReviewOaEvidence.quality008(flow, selected.node(), nodeState)) {
            case "UNASSIGNED" -> new NodeCheck(cutoff, id, "EXCLUDED", "NODE_EXCLUDED");
            case "WORKING", "DONE" -> new NodeCheck(cutoff, id, "CANDIDATE", "NODE_ELIGIBLE");
            case "CONFLICT" -> new NodeCheck(cutoff, id, "PENDING", "NODE_CONFLICT");
            default -> new NodeCheck(cutoff, id, "PENDING", "NODE_MISSING");
        };
    }
}
