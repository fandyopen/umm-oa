package com.seal.oa.workflow;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.system.SystemService;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ApprovalWorkOrderService {
    private static final String WORKFLOW_SCOPE = "(i.process_key LIKE 'business:%' OR i.process_key LIKE 'form:%')";
    private final JdbcTemplate jdbc;
    private final SystemService system;
    private final WorkflowActionRequestService requests;
    private final boolean mysql;

    public ApprovalWorkOrderService(JdbcTemplate jdbc, SystemService system, WorkflowActionRequestService requests) {
        this.jdbc = jdbc;
        this.system = system;
        this.requests = requests;
        this.mysql = Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection ->
                "MySQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())));
    }

    public Map<String, Object> list(SystemService.UserAccount user, Map<String, String> query) {
        requireSuperAdmin(user.userId());
        StringBuilder where = new StringBuilder(" WHERE i.tenant_id=? AND " + WORKFLOW_SCOPE);
        List<Object> args = new ArrayList<>(List.of(user.tenantId()));
        String state = text(query.getOrDefault("state", "running"));
        if (!"all".equals(state)) {
            if (!Set.of("running", "approved", "rejected", "cancelled").contains(state))
                throw new ApiException(400, "工单状态无效");
            where.append(" AND i.status='").append(state).append("'");
        }
        if (!text(query.get("moduleId")).isBlank()) {
            where.append(" AND r.module_id=?");
            args.add(positive(query.get("moduleId")));
        }
        String keyword = text(query.get("keyword")).trim().toLowerCase();
        if (!keyword.isBlank()) {
            List<String> searchable = List.of("r.title", "m.module_name", "a.action_name", "r.action_code",
                    "i.starter_name", "su.user_name", "t.assignee_name", "au.user_name");
            String expression = "LOWER(CONCAT(" + searchable.stream().map(this::searchableColumn)
                    .collect(java.util.stream.Collectors.joining(",' ',")) + "))";
            where.append(" AND ").append(expression).append(" LIKE ?");
            args.add("%" + keyword + "%");
        }
        LocalDate start = date(query.get("startDate"));
        LocalDate end = date(query.get("endDate"));
        if (start != null) {
            where.append(" AND i.start_time>=?");
            args.add(java.sql.Timestamp.valueOf(start.atStartOfDay()));
        }
        if (end != null) {
            where.append(" AND i.start_time<?");
            args.add(java.sql.Timestamp.valueOf(end.plusDays(1).atStartOfDay()));
        }
        if (!text(query.get("instanceId")).isBlank()) {
            where.append(" AND ").append(textEquals("i.id", "?"));
            args.add(query.get("instanceId").trim());
        }

        long page = Math.max(1, positiveOr(query.get("pageNum"), 1));
        int size = (int) Math.max(1, Math.min(100, positiveOr(query.get("pageSize"), 15)));
        String from = """
                FROM oa_process_instance i
                LEFT JOIN oa_process_task t ON t.id=(SELECT latest.id FROM oa_process_task latest
                    WHERE %s ORDER BY latest.create_time DESC,latest.id DESC LIMIT 1)
                LEFT JOIN oa_workflow_request r ON i.business_type='workflowAction' AND r.id=i.business_id AND r.tenant_id=i.tenant_id
                LEFT JOIN sys_module m ON m.module_id=r.module_id AND m.tenant_id=i.tenant_id
                LEFT JOIN sys_module_action a ON a.module_id=r.module_id AND %s
                LEFT JOIN oa_form_definition f ON i.business_type='lowcode' AND %s AND f.tenant_id=i.tenant_id
                LEFT JOIN sys_user su ON su.user_id=i.starter_id AND su.tenant_id=i.tenant_id
                LEFT JOIN sys_dept sd ON sd.dept_id=su.dept_id AND sd.tenant_id=i.tenant_id
                LEFT JOIN sys_user au ON au.user_id=t.assignee_id AND au.tenant_id=i.tenant_id
                LEFT JOIN sys_dept ad ON ad.dept_id=au.dept_id AND ad.tenant_id=i.tenant_id
                LEFT JOIN oa_workflow_cancellation c ON %s AND c.tenant_id=i.tenant_id
                """.formatted(textEquals("latest.instance_id", "i.id"),
                textEquals("a.action_code", "r.action_code"),
                textEquals("f.form_key", "SUBSTRING(i.process_key,6)"),
                textEquals("c.instance_id", "i.id"));
        Long total = jdbc.queryForObject("SELECT COUNT(*) " + from + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add(Math.min((page - 1) * size, Integer.MAX_VALUE));
        String select = """
                SELECT i.id AS instance_id,i.process_key,i.business_type,i.business_id,i.status AS instance_status,
                       i.starter_id,i.starter_name,COALESCE(su.user_name,'') AS starter_account,sd.dept_name AS starter_dept_name,
                       i.start_time,COALESCE(r.title,f.flow_name,t.task_name,'审批申请') AS title,
                       COALESCE(m.module_name,CASE WHEN f.flow_name IS NOT NULL THEN CONCAT('低代码表单 / ',f.flow_name) END,'其他审批') AS module_name,
                       r.module_id,r.action_code,COALESCE(a.action_name,f.flow_name,'') AS action_name,
                       t.id AS task_id,t.task_name AS current_node,t.assignee_id,t.assignee_name,
                       COALESCE(au.user_name,'') AS approver_account,ad.dept_name AS approver_dept_name,
                       t.create_time AS node_received_at,t.status AS task_status,
                       (SELECT COUNT(*) FROM oa_process_task done WHERE %s AND done.status='done') AS completed_nodes,
                       (SELECT COUNT(*) FROM oa_approval_decision d WHERE %s) AS decision_count,
                       c.operator_id AS cancellation_operator_id,c.operator_name AS cancellation_operator_name,
                       c.operator_type AS cancellation_operator_type,c.reason AS cancellation_reason,c.cancelled_at,
                       CASE WHEN i.status='running' AND t.status='todo'
                         AND NOT EXISTS (SELECT 1 FROM oa_process_task done WHERE %s AND done.status='done')
                         AND NOT EXISTS (SELECT 1 FROM oa_approval_decision d WHERE %s)
                         THEN 1 ELSE 0 END AS can_cancel
                """.formatted(textEquals("done.instance_id", "i.id"),
                textEquals("d.instance_id", "i.id"),
                textEquals("done.instance_id", "i.id"),
                textEquals("d.instance_id", "i.id"));
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(
                select + from + where
                        + " ORDER BY i.start_time DESC,i.id DESC LIMIT ? OFFSET ?", pageArgs.toArray()));
        rows.forEach(this::decorate);
        List<Map<String, Object>> modules = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT module_id,module_name FROM sys_module WHERE tenant_id=? AND status='0' ORDER BY module_sort,module_name", user.tenantId()));
        Map<String, Object> statistics = statistics(user.tenantId());
        return Map.of("rows", rows, "total", total == null ? 0L : total, "modules", modules, "statistics", statistics);
    }

    public Map<String, Object> detail(SystemService.UserAccount user, String instanceId) {
        Map<String, Object> listed = list(user, Map.of("state", "all", "instanceId", instanceId, "pageSize", "1"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) listed.get("rows");
        if (rows.isEmpty()) throw new ApiException(404, "审批工单不存在");
        Map<String, Object> result = new LinkedHashMap<>(rows.get(0));
        List<Map<String, Object>> history = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT t.id AS task_id,t.task_name,t.assignee_id,t.assignee_name,t.status AS task_status,
                       t.create_time,t.complete_time,d.operator_id,d.operator_name,d.decision,d.comment,d.complete_time AS decision_time
                FROM oa_process_task t LEFT JOIN oa_approval_decision d ON %s AND d.tenant_id=?
                WHERE %s ORDER BY t.create_time,t.id
                """.formatted(textEquals("d.task_id", "t.id"), textEquals("t.instance_id", "?")),
                user.tenantId(), instanceId));
        result.put("approvalHistory", history);
        return result;
    }

    @Transactional
    public Map<String, Object> cancelAsAdmin(SystemService.UserAccount user, String instanceId, Map<String, Object> body) {
        requireSuperAdmin(user.userId());
        return cancel(user, instanceId, "admin", body);
    }

    @Transactional
    public Map<String, Object> withdrawAsSubmitter(SystemService.UserAccount user, String instanceId, Map<String, Object> body) {
        return cancel(user, instanceId, "submitter", body);
    }

    private Map<String, Object> cancel(SystemService.UserAccount user, String instanceId, String operatorType,
                                      Map<String, Object> body) {
        String id = text(instanceId).trim();
        if (id.isBlank()) throw new ApiException(400, "流程实例不能为空");
        Map<String, Object> instance = one("SELECT * FROM oa_process_instance WHERE " + textEquals("id", "?")
                + " AND tenant_id=? FOR UPDATE", id, user.tenantId());
        String processKey = text(instance.get("processKey"));
        if (!processKey.startsWith("business:") && !processKey.startsWith("form:"))
            throw new ApiException(409, "此流程类型暂不支持撤回");
        if (!"running".equals(text(instance.get("status")))) throw new ApiException(409, "流程已结束，不能撤销");
        if (!"admin".equals(operatorType) && number(instance.get("starterId")) != user.userId())
            throw new ApiException(403, "只能撤回本人发起的审批");

        List<Map<String, Object>> tasks = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT * FROM oa_process_task WHERE " + textEquals("instance_id", "?")
                        + " ORDER BY create_time DESC,id DESC FOR UPDATE", id));
        if (tasks.isEmpty() || !"todo".equals(text(tasks.get(0).get("status"))))
            throw new ApiException(409, "当前没有待审批节点，不能撤回");
        if (tasks.stream().anyMatch(task -> "done".equals(text(task.get("status")))))
            throw new ApiException(409, "已有审批节点处理过此工单，不能按未审批工单撤回");
        if (count("SELECT COUNT(*) FROM oa_approval_decision WHERE " + textEquals("instance_id", "?"), id) > 0)
            throw new ApiException(409, "已有审批记录，不能撤回");

        String reason = limited(body.get("reason"), 2000);
        Map<String, Object> currentTask = tasks.get(0);
        long requestId = number(instance.get("businessId"));
        if ("workflowAction".equals(text(instance.get("businessType")))) {
            requests.withdraw(requestId, id, text(currentTask.get("id")), user.userId(), user.username(), reason);
        }
        int cancelledTasks = jdbc.update("UPDATE oa_process_task SET status='cancelled',complete_time=CURRENT_TIMESTAMP WHERE "
                + textEquals("instance_id", "?") + " AND status='todo'", id);
        if (cancelledTasks == 0) throw new ApiException(409, "待审批节点已发生变化，请刷新后重试");
        jdbc.update("UPDATE oa_todo SET status='cancelled' WHERE " + textEquals("process_instance_id", "?")
                + " AND status='todo'", id);
        int cancelled = jdbc.update("UPDATE oa_process_instance SET status='cancelled',end_time=CURRENT_TIMESTAMP WHERE "
                + textEquals("id", "?") + " AND tenant_id=? AND status='running'", id, user.tenantId());
        if (cancelled != 1) throw new ApiException(409, "流程状态已变化，请刷新后重试");
        jdbc.update("""
                INSERT INTO oa_workflow_cancellation(instance_id,tenant_id,operator_id,operator_name,operator_type,reason,cancelled_at)
                VALUES(?,?,?,?,?,?,CURRENT_TIMESTAMP)
                """, id, user.tenantId(), user.userId(), user.username(), operatorType, reason);
        return Map.of("instanceId", id, "status", "cancelled");
    }

    private Map<String, Object> statistics(long tenant) {
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT COUNT(*) AS total,
                       SUM(CASE WHEN i.status='running' THEN 1 ELSE 0 END) AS running,
                       SUM(CASE WHEN i.status='approved' THEN 1 ELSE 0 END) AS approved,
                       SUM(CASE WHEN i.status='rejected' THEN 1 ELSE 0 END) AS rejected,
                       SUM(CASE WHEN i.status='cancelled' THEN 1 ELSE 0 END) AS cancelled
                FROM oa_process_instance i WHERE i.tenant_id=? AND """ + WORKFLOW_SCOPE, tenant);
        Map<String, Object> result = new LinkedHashMap<>();
        for (String key : List.of("total", "running", "approved", "rejected", "cancelled"))
            result.put(key, row.getOrDefault(key, 0L) == null ? 0L : row.get(key));
        return result;
    }

    private void decorate(Map<String, Object> row) {
        String state = text(row.get("instanceStatus"));
        row.put("stateLabel", switch (state) {
            case "running" -> "审批中";
            case "approved" -> "已通过";
            case "rejected" -> "已驳回";
            case "cancelled" -> "已撤销";
            default -> state;
        });
        row.put("canCancel", number(row.get("canCancel")) == 1 && "running".equals(state));
    }

    private void requireSuperAdmin(Long userId) {
        if (!system.isSuperAdminIdentity(userId)) throw new ApiException(403, "审批工单管理仅限固定超级管理员使用");
    }

    private Map<String, Object> one(String sql, Object... args) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(sql, args));
        if (rows.isEmpty()) throw new ApiException(404, "审批工单不存在");
        return rows.get(0);
    }

    private long count(String sql, Object... args) {
        Long result = jdbc.queryForObject(sql, Long.class, args);
        return result == null ? 0 : result;
    }

    private long number(Object value) {
        try { return value instanceof Number number ? number.longValue() : Long.parseLong(text(value)); }
        catch (RuntimeException ignored) { return 0; }
    }

    private long positive(String value) {
        try { long parsed = Long.parseLong(value); if (parsed > 0) return parsed; }
        catch (RuntimeException ignored) { }
        throw new ApiException(400, "筛选参数无效");
    }

    private long positiveOr(String value, long fallback) {
        try { long parsed = Long.parseLong(value); return parsed > 0 ? parsed : fallback; }
        catch (RuntimeException ignored) { return fallback; }
    }

    private LocalDate date(String value) {
        if (text(value).isBlank()) return null;
        try { return LocalDate.parse(value); }
        catch (RuntimeException ignored) { throw new ApiException(400, "日期筛选格式无效"); }
    }

    private String limited(Object value, int max) {
        String result = text(value).trim();
        if (result.length() > max) throw new ApiException(400, "撤销原因最多2000字");
        return result;
    }

    private String textEquals(String left, String right) {
        if (!mysql) return left + "=" + right;
        return "CONVERT(" + left + " USING utf8mb4) COLLATE utf8mb4_unicode_ci=CONVERT("
                + right + " USING utf8mb4) COLLATE utf8mb4_unicode_ci";
    }

    private String searchableColumn(String column) {
        if (!mysql) return "COALESCE(" + column + ",'')";
        return "COALESCE(CONVERT(" + column + " USING utf8mb4) COLLATE utf8mb4_unicode_ci,'')";
    }

    private String text(Object value) { return value == null ? "" : String.valueOf(value); }
}
