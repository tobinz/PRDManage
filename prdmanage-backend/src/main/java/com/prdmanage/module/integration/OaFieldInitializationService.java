package com.prdmanage.module.integration;

import com.prdmanage.common.ApiException;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.module.integration.OaFieldInitialization.*;
import com.prdmanage.module.issue.OaSyncSettingsService;
import com.prdmanage.module.system.SecurityAuditEvents;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class OaFieldInitializationService {
    record Result(Progress progress, boolean accepted) {}
    private final OaSyncSettingsService access;
    private final List<Runner> runners;
    private final OaFieldInitMapper progress;
    private final SecurityAuditEvents audit;
    private final TransactionTemplate tx;

    OaFieldInitializationService(OaSyncSettingsService access, List<Runner> runners, OaFieldInitMapper progress,
                                  SecurityAuditEvents audit, TransactionTemplate tx) {
        this.access = access;
        this.runners = runners;
        this.progress = progress;
        this.audit = audit;
        this.tx = tx;
    }

    Progress state(CurrentUser actor) {
        access.requireManager(actor);
        return tx.execute(status -> {
            var items = OaFieldInitialization.FLOWS.stream().map(progress::progress).toList();
            return new Progress(items.stream().allMatch(i -> "SUCCEEDED".equals(i.state())), items);
        });
    }

    Result start(CurrentUser actor, Map<String,Long> versions) {
        access.requireManager(actor);
        boolean accepted = false;
        for (var flow : OaFieldInitialization.FLOWS) {
            var runner = runners.stream().filter(r -> r.supports(flow)).findFirst().orElseThrow();
            long version = versions.get(flow);
            // The runner holds the same monitor as manual and scheduled starts through slot registration.
            accepted |= runner.initialize(actor, flow, reserve -> {
                Launch launch = tx.execute(status -> {
                    access.requireManager(actor);
                    if (!progress.eligible(flow, version)) return null;
                    Launch reserved = null;
                    String reason = null;
                    try {
                        reserved = reserve.get();
                        if (reserved == null) reason = "BUSY";
                    } catch (ApiException invalid) {
                        if (invalid.status() != HttpStatus.UNPROCESSABLE_ENTITY) throw invalid;
                        reason = "CONFIG_INVALID";
                    }
                    Long id = reserved == null ? null : reserved.id();
                    progress.accept(flow, version, actor.id(), id, reason);
                    audit.oaInitialization(actor.id(), flow, version, id, reason);
                    return reserved;
                });
                if (launch == null) return false;
                launch.submit().run();
                return true;
            });
        }
        var latest = state(actor);
        return new Result(latest, accepted || latest.running());
    }
}
