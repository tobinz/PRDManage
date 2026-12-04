package com.prdmanage.module.system;

import com.prdmanage.common.PageResult;
import com.prdmanage.common.Result;
import com.prdmanage.module.system.SecurityAuditDtos.AuditRow;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/system/security-audit")
class SecurityAuditController {
    private final SecurityAuditService audits;

    SecurityAuditController(SecurityAuditService audits) {
        this.audits = audits;
    }

    @GetMapping
    Result<PageResult<AuditRow>> list(@RequestParam(required = false) String actorId,
            @RequestParam(required = false) String targetType, @RequestParam(required = false) String action,
            @RequestParam(required = false) String fromDate, @RequestParam(required = false) String toDate,
            @RequestParam(defaultValue = "1") String pageNum, @RequestParam(defaultValue = "10") String pageSize) {
        var filter = SecurityAuditService.filter(actor(actorId), targetType, action, fromDate, toDate);
        var page = SystemChecks.page(integer(pageNum, "pageNum"), integer(pageSize, "pageSize"));
        return Result.ok(audits.list(filter, page));
    }

    private static Long actor(String value) {
        if (value == null) return null;
        try {
            if (value.matches("[1-9][0-9]{0,18}")) return Long.valueOf(value);
        } catch (NumberFormatException ignored) {
            // Report invalid and out-of-range IDs through the same field error.
        }
        throw SystemChecks.field("actorId", "经办人编号格式不正确");
    }

    private static int integer(String value, String field) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            throw SystemChecks.field(field, "请提供整数");
        }
    }
}
