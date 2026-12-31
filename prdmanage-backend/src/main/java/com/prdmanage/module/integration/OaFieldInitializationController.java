package com.prdmanage.module.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.common.Result;
import com.prdmanage.module.integration.OaFieldInitialization.Progress;
import com.prdmanage.module.issue.IssueChecks;
import com.prdmanage.module.issue.OaSyncSettingsService;
import java.util.LinkedHashMap;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/oa-sync/field-initialization")
class OaFieldInitializationController {
    private final OaFieldInitializationService service;
    private final OaSyncSettingsService access;

    OaFieldInitializationController(OaFieldInitializationService service, OaSyncSettingsService access) {
        this.service = service;
        this.access = access;
    }

    @GetMapping
    ResponseEntity<Result<Progress>> get(@AuthenticationPrincipal CurrentUser actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.ok(service.state(actor)));
    }

    @PostMapping
    ResponseEntity<Result<Progress>> start(@AuthenticationPrincipal CurrentUser actor,
                                             @RequestBody(required = false) JsonNode request) {
        access.requireManager(actor);
        var flows = OaFieldInitialization.FLOWS;
        if (request == null || !request.isObject() || request.size() != 1
                || !request.path("versions").isObject() || request.path("versions").size() != flows.size()) {
            throw IssueChecks.field("versions", "仅可提交五种流程的当前版本");
        }
        var versions = new LinkedHashMap<String,Long>();
        for (var flow : flows) {
            String raw = request.path("versions").path(flow).textValue();
            if (raw == null || !raw.matches("0|[1-9][0-9]{0,18}")) {
                throw IssueChecks.field("versions", "流程版本须为非负十进制整数字符串");
            }
            try {
                versions.put(flow, Long.parseLong(raw));
            } catch (NumberFormatException tooLarge) {
                throw IssueChecks.field("versions", "流程版本超过有效范围");
            }
        }
        var response = service.start(actor, versions);
        return ResponseEntity.status(response.accepted() ? 202 : 200).cacheControl(CacheControl.noStore())
                .body(Result.ok(response.progress()));
    }
}
