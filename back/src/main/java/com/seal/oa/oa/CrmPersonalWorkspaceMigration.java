package com.seal.oa.oa;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component @Order(35)
public class CrmPersonalWorkspaceMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public CrmPersonalWorkspaceMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override @Transactional public void run(ApplicationArguments args){
        String marker="crm_personal_workspace_merge_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,marker)>0)return;
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT 341207,'view_business','查看经营金额与本人提成','crm:mydashboard:business','',0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341207 AND action_code='view_business')");
        // Preserve the original dashboard's money access before giving project-only roles the merged menu.
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT role_id,341207,'view_business' FROM sys_role_module rm WHERE rm.module_id=341207 AND NOT EXISTS(SELECT 1 FROM sys_role_module_action a WHERE a.role_id=rm.role_id AND a.module_id=341207 AND a.action_code='view_business')");
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) SELECT DISTINCT role_id,341207 FROM sys_role_module rm WHERE rm.module_id=341208 AND NOT EXISTS(SELECT 1 FROM sys_role_module x WHERE x.role_id=rm.role_id AND x.module_id=341207)");
        jdbc.update("UPDATE sys_module SET hidden=1 WHERE module_id=341208 AND component='eos/crm/myProjects/index'");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",marker);
    }
}
