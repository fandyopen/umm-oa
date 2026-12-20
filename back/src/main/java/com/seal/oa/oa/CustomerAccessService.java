package com.seal.oa.oa;

import com.seal.oa.system.DataScopeService;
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
