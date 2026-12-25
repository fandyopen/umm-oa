package com.seal.oa.delivery;

import com.seal.oa.system.ProjectSpacePermissions;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Separates space-only roles from overview navigation without changing their action or flow IDs. */
@Component @Order(50)
public class ProjectSpacePermissionMigration implements ApplicationRunner {
    public static final String KEY = "project_space_permissions_v1";
    private final JdbcTemplate jdbc;
    public ProjectSpacePermissionMigration(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override @Transactional public void run(ApplicationArguments args) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?", Integer.class, KEY) > 0) return;
        jdbc.update("""
                INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,
                    icon,module_sort,hidden,perms,has_flow,status)
                SELECT 341808,tenant_id,341800,'项目空间','ProjectSpacePermissions','space-permissions',
                    'ParentView',icon,8,1,'project:space:list',0,'0'
                FROM sys_module WHERE module_id=341802
                AND NOT EXISTS(SELECT 1 FROM sys_module WHERE module_id=341808)
                """);
        for (long role : jdbc.queryForList("SELECT DISTINCT role_id FROM sys_role_module_action WHERE module_id=341802", Long.class)) {
            var codes = jdbc.queryForList("SELECT action_code FROM sys_role_module_action WHERE role_id=? AND module_id=341802", String.class, role);
            if (codes.stream().noneMatch(ProjectSpacePermissions.ACTIONS::contains)) continue;
            jdbc.update("INSERT INTO sys_role_module(role_id,module_id) SELECT ?,341808 WHERE NOT EXISTS(SELECT 1 FROM sys_role_module WHERE role_id=? AND module_id=341808)", role, role);
            // A real overview/read/management grant is retained. Only the automatically coupled page is removed.
            if (codes.stream().allMatch(ProjectSpacePermissions.ACTIONS::contains))
                jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id=341802 AND NOT EXISTS(SELECT 1 FROM sys_role WHERE role_id=? AND role_key='admin')", role, role);
        }
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)", KEY);
    }
}
