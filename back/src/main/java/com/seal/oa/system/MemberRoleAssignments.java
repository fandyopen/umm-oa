package com.seal.oa.system;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class MemberRoleAssignments {
    private final JdbcTemplate jdbc;
    private final SystemService users;
    private final DataScopeService scopes;

    public MemberRoleAssignments(JdbcTemplate jdbc, SystemService users, DataScopeService scopes) {
        this.jdbc = jdbc;
        this.users = users;
        this.scopes = scopes;
    }

    private long tenant() {
        return users.requireCurrentUser().tenantId();
    }

    // Some shared databases run without startup migrations. Never run DDL from a permission request.
    private boolean hasDelegationTable() {
        return Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection -> {
            var metadata = connection.getMetaData();
            String table = "sys_role_assignable_role";
            String pattern = metadata.storesUpperCaseIdentifiers() ? table.toUpperCase(java.util.Locale.ROOT) : table;
            try (var rows = metadata.getTables(connection.getCatalog(), connection.getSchema(), pattern, new String[]{"TABLE", "BASE TABLE"})) {
                while (rows.next()) if (table.equalsIgnoreCase(rows.getString("TABLE_NAME"))) return true;
                return false;
            }
        }));
    }

    public List<Map<String,Object>> options(boolean delegatedOnly) {
        String filter = "";
        var params = new java.util.ArrayList<Object>();
        params.add(tenant());
        if (delegatedOnly && !users.isUnrestricted(AuthContext.userId())) {
            if (!hasDelegationTable()) return List.of();
            filter = """
                    AND EXISTS (SELECT 1 FROM sys_role_assignable_role allowed
                      JOIN sys_role operator_role ON operator_role.role_id=allowed.role_id
                      JOIN sys_user_role ur ON ur.role_id=operator_role.role_id
                      JOIN sys_role_module_action grant_row ON grant_row.role_id=ur.role_id
                      WHERE allowed.target_role_id=r.role_id AND ur.user_id=?
                        AND grant_row.module_id=340782 AND grant_row.action_code='assign_roles'
                        AND operator_role.tenant_id=r.tenant_id AND operator_role.status='0' AND operator_role.del_flag='0')
                    """;
            params.add(AuthContext.userId());
        }
        return JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT r.role_id,r.role_name FROM sys_role r WHERE r.tenant_id=? AND r.status='0'
                  AND r.del_flag='0' AND r.role_id<>1 AND r.role_key<>'admin'
                """ + filter + " ORDER BY r.role_sort,r.role_id", params.toArray()));
    }

    private Set<Long> optionIds(boolean delegatedOnly) {
        return options(delegatedOnly).stream().map(row -> ((Number)row.get("roleId")).longValue()).collect(Collectors.toSet());
    }

    /** Absent means the database cannot store delegation, distinct from an empty selection. */
    public Optional<List<Long>> configured(long role) {
        if (!hasDelegationTable()) return Optional.empty();
        return Optional.of(jdbc.queryForList("SELECT target_role_id FROM sys_role_assignable_role WHERE role_id=? ORDER BY target_role_id", Long.class, role));
    }

    public void removeRoleBindings(long role) {
        if (hasDelegationTable()) {
            jdbc.update("DELETE FROM sys_role_assignable_role WHERE role_id=? OR target_role_id=?", role, role);
        }
    }

    public void validateOwner(long role) {
        if (role == 1 || jdbc.queryForObject("SELECT COUNT(*) FROM sys_role WHERE role_id=? AND tenant_id=? AND del_flag='0' AND role_key<>'admin'", Integer.class,role,tenant()) != 1)
            throw new ApiException(403, "只能配置本企业的普通角色");
    }

    public void configure(long role, List<?> targets) {
        if (!hasDelegationTable()) {
            if (!targets.isEmpty()) throw new ApiException(409, "当前数据库尚未启用角色分配范围，无法保存可分配的角色");
            return;
        }
        Set<Long> requested = new LinkedHashSet<>();
        for (Object value : targets) {
            try { requested.add(Long.parseLong(String.valueOf(value))); }
            catch (NumberFormatException ex) { throw new ApiException(400, "可分配角色编号无效"); }
        }
        if (!optionIds(false).containsAll(requested)) throw new ApiException(400, "请选择本企业有效的业务角色");
        jdbc.update("DELETE FROM sys_role_assignable_role WHERE role_id=?",role);
        for (long target : requested) jdbc.update("INSERT INTO sys_role_assignable_role(role_id,target_role_id) VALUES(?,?)",role,target);
    }

    public enum Change { ADD, REMOVE, REPLACE }

    @Transactional
    public void change(List<Long> members, List<Long> requested, Change change) {
        List<Long> ids = members.stream().distinct().sorted().toList();
        if (ids.isEmpty() || ids.size() > 500 || ids.contains(1L)) throw new ApiException(400, "请选择 1 至 500 名普通在职成员");
        Set<Long> allowed = optionIds(true);
        if (allowed.isEmpty() || !allowed.containsAll(requested)) throw new ApiException(403, "角色不在可分配范围内，请检查角色权限配置");
        for (long member : ids) {
            var args = new java.util.ArrayList<Object>();
            args.add(member);
            String filter = scopes.memberFilter(AuthContext.userId(),args);
            if (jdbc.queryForList("SELECT u.user_id FROM sys_user u WHERE u.user_id=? AND u.del_flag='0' AND "
                    + MemberIdentity.condition("u") + filter + " FOR UPDATE",Long.class,args.toArray()).isEmpty())
                throw new ApiException(403, "所选成员不在可操作范围内");
            Set<Long> existing = new LinkedHashSet<>(jdbc.queryForList("SELECT role_id FROM sys_user_role WHERE user_id=? FOR UPDATE",Long.class,member));
            for (long role : existing) {
                if (allowed.contains(role) && (change == Change.REMOVE && requested.contains(role)
                        || change == Change.REPLACE && !requested.contains(role)))
                    jdbc.update("DELETE FROM sys_user_role WHERE user_id=? AND role_id=?",member,role);
            }
            if (change != Change.REMOVE) for (long role : requested) {
                if (existing.add(role)) jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",member,role);
            }
        }
    }
}
