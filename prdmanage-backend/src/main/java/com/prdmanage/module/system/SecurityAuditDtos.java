package com.prdmanage.module.system;

import java.time.LocalDateTime;
import java.util.Map;

final class SecurityAuditDtos {
    private SecurityAuditDtos() {}

    record AuditRow(long id, Long actorId, String actorName, String targetType, long targetId, String action,
                    LocalDateTime createTime, String requestId, Map<String, Object> metadata) {}

    record Filter(Long actorId, String targetType, String action, LocalDateTime from, LocalDateTime before) {}
}
