package com.seal.oa.system;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class DataScopeService {

    private final JdbcTemplate jdbc;
    private final SystemService systemService;
    private final OrganizationPermissionService organizationPermissionService;

    public DataScopeService(
            JdbcTemplate jdbc,
            SystemService systemService,
            OrganizationPermissionService organizationPermissionService
    ) {
        this.jdbc = jdbc;
        this.systemService = systemService;
        this.organizationPermissionService = organizationPermissionService;
    }

    public Scope resolve(Long userId) {
        if (systemService.isUnrestricted(userId)) {
            return Scope.allScope();
        }
        String dataScope = organizationPermissionService.widestDataScope(userId);
        return switch (dataScope) {
            case "1" -> Scope.allScope();
            case "5" -> new Scope(false, true, List.of());
            case "3" -> new Scope(false, false, currentDepartments(userId, false));
            case "2", "4" -> new Scope(false, false, currentDepartments(userId, true));
            default -> new Scope(false, true, List.of());
        };
    }

    public static String validatedScope(Object value, String fallback) {
        String scope = value == null ? fallback : String.valueOf(value).trim();
        if (!java.util.Set.of("1", "2", "3", "4", "5").contains(scope))
            throw new ApiException(400, "数据范围无效，请重新选择");
        return scope;
    }

    public String scopeName(Long userId) {
        Scope scope = resolve(userId);
        return scope.all() ? "all" : scope.selfOnly() ? "self" : "department";
    }

    public String userFilter(Long userId, List<Object> arguments) {
        Scope scope = resolve(userId);
        if (scope.all()) {
            return "";
        }
        if (scope.selfOnly()) {
            arguments.add(userId);
            return " AND u.user_id = ?";
        }
        if (scope.deptIds().isEmpty()) {
            return " AND 1 = 0";
        }
        arguments.addAll(scope.deptIds());
        return " AND u.dept_id IN (" + placeholders(scope.deptIds().size()) + ")";
    }

    /** Personnel directories: external department membership never expands a project manager's scope. */
    public String memberFilter(Long userId,List<Object> arguments) {
        arguments.add(systemService.requireCurrentUser().tenantId());
        String tenant=" AND u.tenant_id=?";
        if(resolve(userId).all()) return tenant;
        String internal=userFilter(userId,arguments);
        arguments.add(userId);arguments.add(userId);
        String external="EXISTS(SELECT 1 FROM sys_dept workforce_scope_dept WHERE workforce_scope_dept.dept_id=u.dept_id AND workforce_scope_dept.tenant_id=u.tenant_id AND workforce_scope_dept.dept_type='outsourced')";
        return tenant+" AND ((NOT "+external+internal+") OR ("+external+" AND (u.user_id=? OR EXISTS(SELECT 1 FROM oa_project_employee workforce_assignment JOIN oa_delivery_project workforce_project ON workforce_project.id=workforce_assignment.project_id WHERE workforce_assignment.user_id=u.user_id AND workforce_project.manager_user_id=? AND workforce_project.tenant_id=u.tenant_id))))";
    }

    public String memberQueryFilter(Map<String,String> query,List<Object> arguments) {
        String filter="";
        String login = query.get("loginEnabled");
        if (login != null && !login.isBlank()) {
            if (!login.equals("0") && !login.equals("1")) throw new ApiException(400, "登录状态无效");
            filter += " AND u.login_enabled = ?";
            arguments.add(Integer.parseInt(login));
        }
        String role = query.get("roleId");
        if (role != null && !role.isBlank()) {
            String assigned = "EXISTS (SELECT 1 FROM sys_user_role ur JOIN sys_role r ON r.role_id=ur.role_id "
                    + "WHERE ur.user_id=u.user_id AND r.tenant_id=u.tenant_id AND r.del_flag='0'";
            if ("none".equals(role)) {
                filter += " AND NOT " + assigned + ")";
            } else {
                try {
                    long roleId = Long.parseLong(role);
                    if (roleId <= 0) throw new NumberFormatException();
                    filter += " AND " + assigned + " AND r.role_id=?)";
                    arguments.add(roleId);
                } catch (NumberFormatException ex) {
                    throw new ApiException(400, "角色编号无效");
                }
            }
        }
        if(java.util.Set.of("internal","outsourced").contains(query.getOrDefault("workforceType",""))) {
            filter+=" AND COALESCE((SELECT workforce_kind.dept_type FROM sys_dept workforce_kind WHERE workforce_kind.dept_id=u.dept_id),'internal')=?";
            arguments.add(query.get("workforceType"));
        }
        if(query.get("assignmentKeyword")!=null&&!query.get("assignmentKeyword").isBlank()) {
            filter+=" AND EXISTS(SELECT 1 FROM oa_project_employee workforce_filter JOIN oa_delivery_project workforce_project ON workforce_project.id=workforce_filter.project_id JOIN oa_merchant workforce_customer ON workforce_customer.id=workforce_project.customer_id WHERE workforce_filter.user_id=u.user_id AND workforce_project.tenant_id=u.tenant_id AND (workforce_project.name LIKE ? OR workforce_customer.name LIKE ?)";
            String q="%"+query.get("assignmentKeyword").trim()+"%";arguments.add(q);arguments.add(q);
            if(!resolve(AuthContext.userId()).all()) {
                filter+=" AND (workforce_project.manager_user_id=? OR workforce_filter.user_id=?)";
                arguments.add(AuthContext.userId());arguments.add(AuthContext.userId());
            }
            filter+=")";
        }
        return filter;
    }

    /** A department selection narrows existing permissions to its entire subtree. */
    public String memberDepartmentFilter(String departmentId, List<Object> arguments) {
        if (departmentId == null || departmentId.isBlank()) return "";
        long selected;
        try {
            selected = Long.parseLong(departmentId.trim());
        } catch (NumberFormatException exception) {
            throw new ApiException(400, "部门编号无效");
        }
        if (selected <= 0) throw new ApiException(400, "部门编号无效");
        arguments.add(selected);
        return """
                 AND EXISTS (
                    SELECT 1 FROM sys_dept member_dept
                    JOIN sys_dept selected_dept ON selected_dept.dept_id=?
                      AND selected_dept.tenant_id=member_dept.tenant_id AND selected_dept.del_flag='0'
                    WHERE member_dept.dept_id=u.dept_id AND member_dept.tenant_id=u.tenant_id
                      AND member_dept.del_flag='0'
                      AND (member_dept.dept_id=selected_dept.dept_id
                           OR CONCAT(',',COALESCE(member_dept.ancestors,''),',')
                              LIKE CONCAT('%,',selected_dept.dept_id,',%'))
                 )
                """;
    }

    public String rowFilter(
            Long userId,
            List<Object> arguments,
            String deptColumn,
            String... userColumns
    ) {
        Scope scope = resolve(userId);
        if (scope.all()) {
            return "";
        }
        List<String> conditions = new ArrayList<>();
        if (!scope.selfOnly() && !scope.deptIds().isEmpty()) {
            conditions.add(deptColumn + " IN (" + placeholders(scope.deptIds().size()) + ")");
            arguments.addAll(scope.deptIds());
        }
        String username = AuthContext.username();
        if (username != null && !username.isBlank()) {
            for (String column : userColumns) {
                conditions.add(column + " = ?");
                arguments.add(username);
            }
        }
        return conditions.isEmpty()
                ? " AND 1 = 0"
                : " AND (" + String.join(" OR ", conditions) + ")";
    }

    public List<Map<String, Object>> filterRows(
            Long userId,
            List<Map<String, Object>> rows,
            List<String> deptKeys,
            List<String> userKeys
    ) {
        Scope scope = resolve(userId);
        if (scope.all()) {
            return rows;
        }
        return rows.stream()
                .filter(row -> canAccess(
                        scope,
                        firstValue(row, deptKeys),
                        values(row, userKeys)
                ))
                .toList();
    }

    public boolean canAccess(Long userId, Object deptId, Object... userValues) {
        return canAccess(resolve(userId), deptId, java.util.Arrays.asList(userValues));
    }

    private List<Long> currentDepartments(Long userId, boolean includeChildren) {
        List<Long> deptIds = jdbc.queryForList("""
                SELECT dept_id FROM sys_user WHERE user_id = ? AND del_flag = '0'
                """, Long.class, userId);
        if (deptIds.isEmpty() || !includeChildren) {
            return deptIds;
        }
        long deptId = deptIds.get(0);
        List<Long> visible = new ArrayList<>();
        visible.add(deptId);
        visible.addAll(jdbc.queryForList("""
                SELECT dept_id FROM sys_dept
                WHERE del_flag = '0'
                  AND (
                    dept_id = ?
                    OR CONCAT(',', COALESCE(ancestors, ''), ',')
                       LIKE CONCAT('%,', ?, ',%')
                  )
                ORDER BY dept_id
                """, Long.class, deptId, deptId));
        return visible.stream().distinct().toList();
    }

    private String placeholders(int count) {
        return String.join(",", java.util.Collections.nCopies(count, "?"));
    }

    private boolean canAccess(Scope scope, Object deptId, List<Object> userValues) {
        if (scope.all()) {
            return true;
        }
        String username = AuthContext.username();
        String currentUserId = String.valueOf(AuthContext.userId());
        for (Object value : userValues) {
            if (value == null) {
                continue;
            }
            String candidate = String.valueOf(value);
            if (candidate.equals(username) || candidate.equals(currentUserId)) {
                return true;
            }
        }
        Long departmentId = number(deptId);
        return !scope.selfOnly()
                && departmentId != null
                && scope.deptIds().contains(departmentId);
    }

    private List<Object> values(Map<String, Object> row, List<String> keys) {
        List<Object> result = new ArrayList<>();
        for (String key : keys) {
            Object value = value(row, key);
            if (value != null) {
                result.add(value);
            }
        }
        return result;
    }

    private Object firstValue(Map<String, Object> row, List<String> keys) {
        for (String key : keys) {
            Object value = value(row, key);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private Object value(Map<String, Object> row, String key) {
        if (row.containsKey(key)) {
            return row.get(key);
        }
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(key)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private Long number(Object value) {
        try {
            return value == null ? null : Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public record Scope(boolean all, boolean selfOnly, List<Long> deptIds) {
        static Scope allScope() {
            return new Scope(true, false, List.of());
        }
    }
}
