package com.seal.oa.delivery;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Assignment belongs to projects. Administrators configure its approval design themselves. */
@Component
@Order(28)
public class ProjectManagerAssignmentMigration implements ApplicationRunner {
    static final String KEY = "project_manager_assignment_from_project_list_v1";
    private final JdbcTemplate jdbc;

    public ProjectManagerAssignmentMigration(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?", Integer.class, KEY)>0) return;
        jdbc.update("""
                INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status,flow_design_enabled)
                SELECT 341802,'assign_manager','分配项目负责人','delivery:project:assign_manager','delivery.project.assign_manager',0,'0',1
                WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341802 AND action_code='assign_manager')
                """);
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='assign_manager'");
        // Preserve the scope of existing project editors and managers; never add page access.
        jdbc.update("""
                INSERT INTO sys_role_module_action(role_id,module_id,action_code)
                SELECT DISTINCT a.role_id,341802,'assign_manager' FROM sys_role_module_action a
                WHERE ((a.module_id=341802 AND a.action_code='edit') OR (a.module_id=341807 AND a.action_code='assign'))
                  AND EXISTS(SELECT 1 FROM sys_role_module m WHERE m.role_id=a.role_id AND m.module_id=341802)
                  AND NOT EXISTS(SELECT 1 FROM sys_role_module_action n WHERE n.role_id=a.role_id AND n.module_id=341802 AND n.action_code='assign_manager')
                """);
        var designs=jdbc.queryForList("SELECT process_design_id FROM oa_module_action_flow WHERE module_id=341807 AND action_code='assign'",String.class);
        jdbc.update("DELETE FROM oa_module_action_flow WHERE module_id=341807 AND action_code='assign'");
        jdbc.update("DELETE FROM sys_role_module_action WHERE module_id=341807 AND action_code='assign'");
        jdbc.update("UPDATE sys_module_action SET status='2',flow_design_enabled=0,update_time=CURRENT_TIMESTAMP WHERE module_id=341807 AND action_code='assign'");
        // Running requests keep frozen process snapshots. Custom designs and historical requests stay intact.
        for(String design:designs) jdbc.update("""
                DELETE FROM oa_process_design WHERE id=? AND create_by='handover-split-migration'
                  AND NOT EXISTS(SELECT 1 FROM oa_module_action_flow b WHERE b.process_design_id=?)
                """,design,design);
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",KEY);
    }
}
