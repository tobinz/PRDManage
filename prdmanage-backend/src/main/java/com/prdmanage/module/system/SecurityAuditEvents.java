package com.prdmanage.module.system;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.prdmanage.module.export.ExportRequest;
import com.prdmanage.module.export.ExportResource;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class SecurityAuditEvents {
    public enum FailureSource { OA_SYNC_RUN, PRESALES_OA_SYNC_RUN, RD_PROJECT_IMPORT_RUN }
    public enum GanttFormat { PNG, PDF, PRINT }
    public enum OaChange { OWNERS, SOURCE, REVIEW_FLAGS }

    private final OperationAudit audit;

    public SecurityAuditEvents(OperationAudit audit) {
        this.audit = audit;
    }

    public void login(long userId) {
        audit.record(userId, "USER", userId, "LOGIN");
    }

    public void logout(long userId) {
        audit.record(userId, "USER", userId, "LOGOUT");
    }

    public void tableExport(long actorId, ExportResource resource, ExportRequest request, int rowCount) {
        var summary = object().put("resource", resource.path()).put("format", request.format().name())
                .put("scope", request.scope().name()).put("rowCount", rowCount);
        audit.record(actorId, "EXPORT", 0, "EXPORT_REQUESTED", summary);
    }

    public void download(long actorId, long fileId) {
        audit.record(actorId, "FILE", fileId, "DOWNLOAD_REQUESTED");
    }

    public void failureExport(long actorId, FailureSource source, long runId) {
        audit.record(actorId, source.name(), runId, "FAILURE_EXPORT_REQUESTED", object().put("format", "XLSX"));
    }

    public void cleanup(long actorId) {
        audit.record(actorId, "FILE", 0, "CLEANUP_REQUESTED");
    }

    public void gantt(long actorId, long projectId, Long packageId, GanttFormat format) {
        var summary = object().put("format", format.name());
        if (packageId != null) summary.put("packageId", packageId.toString());
        String action = format == GanttFormat.PRINT ? "GANTT_PRINT_REQUESTED" : "GANTT_EXPORT_REQUESTED";
        audit.record(actorId, "RD_PROJECT", projectId, action, summary);
    }

    public void oaInitialization(long actor, String flow, long version, Long run, String reason) {
        var summary = object().put("workflowType", flow).put("version", Long.toString(version))
                .put("result", reason == null ? "RUNNING" : reason);
        if (run == null) summary.putNull("runId");
        else summary.put("runId", Long.toString(run));
        audit.record(actor, "OA_FIELD_INIT", run == null ? 0L : run, version == 0 ? "START" : "RETRY", summary);
    }

    public static ObjectNode oaSummary(long runId, Set<OaChange> changes) {
        var summary = object().put("runId", Long.toString(runId));
        if (!changes.isEmpty()) {
            var kinds = summary.putArray("changeKinds");
            changes.forEach(change -> kinds.add(change.name()));
        }
        return summary;
    }

    private static ObjectNode object() {
        return JsonNodeFactory.instance.objectNode();
    }
}
