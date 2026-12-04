package com.prdmanage.module.system;

import com.prdmanage.module.system.SecurityAuditDtos.Filter;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class SecurityAuditMapper {
    private static final String TABLE = " FROM t_operation_log l";
    private final JdbcClient jdbc;

    SecurityAuditMapper(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Row> list(Filter filter, SystemChecks.Page page) {
        return bind("""
                SELECT l.id,l.actor_id,u.display_name AS actor_name,l.target_type,l.target_id,l.action,
                       l.create_time,l.request_id,l.change_summary AS summary
                """ + TABLE + " LEFT JOIN t_user u ON u.id=l.actor_id", filter,
                " ORDER BY l.create_time DESC,l.id DESC LIMIT :limit OFFSET :offset")
                .param("limit", page.size()).param("offset", page.offset()).query(Row.class).list();
    }

    int count(Filter filter) {
        return bind("SELECT COUNT(*)" + TABLE, filter, "").query(Integer.class).single();
    }

    private JdbcClient.StatementSpec bind(String select, Filter filter, String suffix) {
        var predicates = new ArrayList<String>();
        var parameters = new LinkedHashMap<String, Object>();
        add(predicates, parameters, "l.actor_id=:actor", "actor", filter.actorId());
        add(predicates, parameters, "l.target_type=:target", "target", filter.targetType());
        add(predicates, parameters, "l.action=:action", "action", filter.action());
        add(predicates, parameters, "l.create_time>=:from", "from", filter.from());
        add(predicates, parameters, "l.create_time<:before", "before", filter.before());
        String where = predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates);
        return jdbc.sql(select + where + suffix).params(parameters);
    }

    private static void add(List<String> predicates, Map<String, Object> parameters,
                            String predicate, String key, Object value) {
        if (value == null) return;
        predicates.add(predicate);
        parameters.put(key, value);
    }

    record Row(long id, Long actorId, String actorName, String targetType, long targetId, String action,
               LocalDateTime createTime, String requestId, String summary) {}
}
