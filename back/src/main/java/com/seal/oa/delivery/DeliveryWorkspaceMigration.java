package com.seal.oa.delivery;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Keep the ledger identity so edited buttons and published workflows retain their bindings. */
@Component
@Order(11)
public class DeliveryWorkspaceMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public DeliveryWorkspaceMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String key="delivery_unified_workspace_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_module WHERE module_id=341802",Integer.class)==0)return;
        // Copy page access only: an overview-only role must not gain any business action.
        jdbc.update("""
                INSERT INTO sys_role_module(role_id,module_id)
                SELECT DISTINCT old.role_id,341802 FROM sys_role_module old
                WHERE old.module_id=341801 AND NOT EXISTS(
                    SELECT 1 FROM sys_role_module existing WHERE existing.role_id=old.role_id AND existing.module_id=341802)
                """);
        jdbc.update("UPDATE sys_module SET module_name='项目总览',module_sort=1 WHERE module_id=341802");
        jdbc.update("UPDATE sys_module SET module_name='项目总览（旧入口）',hidden=1,status='1' WHERE module_id=341801");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
}
