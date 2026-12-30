package com.seal.oa.oa;

import com.seal.oa.system.DataScopeService;
import com.seal.oa.system.BusinessDepartments;
import com.seal.oa.system.DepartmentMemberOptions;
import com.seal.oa.system.MemberIdentity;
import com.seal.oa.common.JdbcMaps;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 页面权限由模块授权控制；客户和合同按角色的数据范围及客户负责人过滤。 */
@Service
public class CustomerAccessService {
    private final JdbcTemplate jdbc;
    private final DataScopeService dataScopes;

    public CustomerAccessService(JdbcTemplate jdbc, DataScopeService dataScopes) {
        this.jdbc = jdbc;
        this.dataScopes = dataScopes;
    }

    public List<Map<String,Object>> ownerOptions(long userId, String keyword) {
        return new BusinessDepartments(jdbc, tenant(userId))
                .owners(userId, dataScopes.resolve(userId), keyword);
    }

    // A former salesperson can still have customers to transfer. Collaborators can work in other departments.
    public List<Map<String,Object>> assignmentOptions(long actor, boolean previousOwner) {
        long tenant = tenant(actor);
        String condition = previousOwner
                ? " AND EXISTS (SELECT 1 FROM oa_merchant m WHERE m.owner_user_id=u.user_id AND m.tenant_id=u.tenant_id)"
                : " AND NOT EXISTS (SELECT 1 FROM oa_hr_employee e WHERE e.user_id=u.user_id AND e.employment_status='departed')";
        var rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT u.user_id,u.nick_name AS name,u.dept_id,d.dept_name
                FROM sys_user u LEFT JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id
                WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND %s %s ORDER BY u.user_id
                """.formatted(MemberIdentity.internalCondition("u"), condition), tenant));
        return DepartmentMemberOptions.paths(jdbc, tenant, filterRows(actor, rows, "userId"));
    }

    public boolean canAccessOwner(long userId, Object ownerId) {
        DataScopeService.Scope scope = dataScopes.resolve(userId);
        if (scope.all()) {
            if (number(ownerId) == 0) return true;
            return jdbc.queryForObject("SELECT COUNT(*) FROM sys_user owner JOIN sys_user viewer ON viewer.tenant_id=owner.tenant_id WHERE owner.user_id=? AND viewer.user_id=?",Long.class,number(ownerId),userId)>0;
        }
        return visibleOwners(userId, scope).contains(number(ownerId));
    }

    public boolean canAccessRow(long userId, Map<String, Object> row, String ownerKey) {
        DataScopeService.Scope scope = dataScopes.resolve(userId);
        if (scope.all() && row.get("tenantId") != null) return number(row.get("tenantId")) == tenant(userId);
        return allowed(row, ownerKey, scope, tenant(userId), visibleOwners(userId, scope));
    }

    public List<Map<String, Object>> filterRows(long userId, List<Map<String, Object>> rows, String ownerKey) {
        DataScopeService.Scope scope = dataScopes.resolve(userId);
        long tenant = tenant(userId);
        Set<Long> owners = visibleOwners(userId, scope);
        return rows.stream().filter(row -> allowed(row, ownerKey, scope, tenant, owners)).toList();
    }

    private boolean allowed(Map<String,Object> row, String ownerKey, DataScopeService.Scope scope, long tenant, Set<Long> owners) {
        // Row tenant also covers historical records whose owner has since been deleted.
        if (row.get("tenantId") != null) {
            if (number(row.get("tenantId")) != tenant) return false;
            if (scope.all()) return true;
        }
        return owners.contains(number(row.get(ownerKey)));
    }

    private long tenant(long userId) {
        return jdbc.queryForList("SELECT tenant_id FROM sys_user WHERE user_id=?", Long.class, userId).stream().findFirst().orElse(-1L);
    }

    private Set<Long> visibleOwners(long userId, DataScopeService.Scope scope) {
        Set<Long> owners = new HashSet<>();
        owners.add(userId);
        if (scope.selfOnly()) return owners;
        List<Object> args = new ArrayList<>();
        args.add(tenant(userId));
        String filter = "";
        if (!scope.all()) {
            if (scope.deptIds().isEmpty()) return owners;
            args.addAll(scope.deptIds());
            filter = " AND dept_id IN (" + String.join(",", java.util.Collections.nCopies(scope.deptIds().size(), "?")) + ")";
        }
        owners.addAll(jdbc.queryForList("SELECT user_id FROM sys_user WHERE tenant_id=?" + filter, Long.class, args.toArray()));
        return owners;
    }

    private long number(Object value) {
        try { return value == null ? 0L : Long.parseLong(String.valueOf(value)); }
        catch (NumberFormatException ignored) { return 0L; }
    }
}
