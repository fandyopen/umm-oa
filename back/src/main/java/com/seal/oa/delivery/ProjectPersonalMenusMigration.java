package com.seal.oa.delivery;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Split personal business totals from the actionable project list without changing existing page permissions. */
@Component
@Order(22)
public class ProjectPersonalMenusMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public ProjectPersonalMenusMigration(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override @Transactional
    public void run(ApplicationArguments args) {
        String key = "project_management_personal_menus_v1";
        if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?", Integer.class, key) > 0) return;

        // Reuse the existing module id and action permissions: old role grants and approval bindings remain valid.
        jdbc.update("UPDATE sys_module SET parent_id=341800,module_name='我的项目',route_name='DeliveryMyProjects',path='my-projects',component='eos/recruitment/myProjects/index',module_sort=2,hidden=0,status='0' WHERE module_id=341305");
        jdbc.update("UPDATE sys_module SET module_name='个人经营看板',module_sort=1,hidden=0,status='0' WHERE module_id=341804 AND parent_id=341800");

        // CRM users (including sales) can enter the personal list; the endpoint still filters every row to the user's own projects.
        jdbc.update("""
                INSERT INTO sys_role_module(role_id,module_id)
                SELECT DISTINCT rm.role_id,341305 FROM sys_role_module rm JOIN sys_role r ON r.role_id=rm.role_id
                WHERE rm.module_id IN (340352,341201) AND r.status='0' AND r.del_flag='0'
                  AND NOT EXISTS(SELECT 1 FROM sys_role_module x WHERE x.role_id=rm.role_id AND x.module_id=341305)
                """);
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)", key);
    }
}
