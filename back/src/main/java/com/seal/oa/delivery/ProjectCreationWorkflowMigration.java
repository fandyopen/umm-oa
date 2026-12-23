package com.seal.oa.delivery;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Reuse the published assignment design on project creation, preserving in-flight snapshots. */
@Component
@Order(30)
public class ProjectCreationWorkflowMigration implements ApplicationRunner {
    public static final String KEY="project_creation_includes_manager_workflow_v1";
    private final JdbcTemplate jdbc;
    public ProjectCreationWorkflowMigration(JdbcTemplate jdbc) {this.jdbc=jdbc;}
    @Override @Transactional public void run(ApplicationArguments args) {
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,KEY)>0)return;
        var settings=jdbc.queryForList("SELECT flow_design_enabled FROM sys_module_action WHERE module_id=341802 AND action_code='assign_manager'");
        for(var source:jdbc.queryForList("SELECT id,tenant_app_id,process_design_id FROM oa_module_action_flow WHERE module_id=341802 AND action_code='assign_manager'")) {
            int target=jdbc.queryForObject("SELECT COUNT(*) FROM oa_module_action_flow WHERE module_id=341802 AND action_code='add' AND tenant_app_id=?",Integer.class,source.get("tenant_app_id"));
            if(target==0) {
                jdbc.update("UPDATE oa_module_action_flow SET action_code='add',update_time=CURRENT_TIMESTAMP WHERE id=?",source.get("id"));
                if(!settings.isEmpty())jdbc.update("UPDATE sys_module_action SET flow_design_enabled=?,update_time=CURRENT_TIMESTAMP WHERE module_id=341802 AND action_code='add'",settings.get(0).get("flow_design_enabled"));
                jdbc.update("UPDATE oa_workflow_catalog SET revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",source.get("process_design_id"));
                String oldKey=source.get("tenant_app_id")+":341802:assign_manager",newKey=source.get("tenant_app_id")+":341802:add";
                if(jdbc.queryForObject("SELECT COUNT(*) FROM biz_record WHERE module='lowcode:button-flow-draft' AND business_key=?",Integer.class,newKey)==0)
                    jdbc.update("UPDATE biz_record SET business_key=? WHERE module='lowcode:button-flow-draft' AND business_key=?",newKey,oldKey);
            }
        }
        jdbc.update("""
                INSERT INTO sys_role_module_action(role_id,module_id,action_code)
                SELECT DISTINCT s.role_id,341802,'add' FROM sys_role_module_action s
                WHERE s.module_id=341802 AND s.action_code='assign_manager'
                  AND EXISTS(SELECT 1 FROM sys_role_module m WHERE m.module_id=341802 AND m.role_id=s.role_id)
                  AND NOT EXISTS(SELECT 1 FROM sys_role_module_action a WHERE a.role_id=s.role_id AND a.module_id=341802 AND a.action_code='add')
                """);
        jdbc.update("DELETE FROM oa_module_action_flow WHERE module_id=341802 AND action_code='assign_manager'");
        jdbc.update("DELETE FROM sys_role_module_action WHERE module_id=341802 AND action_code='assign_manager'");
        jdbc.update("UPDATE sys_module_action SET status='2',flow_design_enabled=0,update_time=CURRENT_TIMESTAMP WHERE module_id=341802 AND action_code='assign_manager'");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",KEY);
    }
}
