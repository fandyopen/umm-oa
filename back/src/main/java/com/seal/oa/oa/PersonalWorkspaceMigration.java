package com.seal.oa.oa;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Merge personal navigation without promoting project readers to financial readers. */
@Component @Order(36)
public class PersonalWorkspaceMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public PersonalWorkspaceMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override @Transactional public void run(ApplicationArguments args){
        String marker="delivery_recruitment_personal_workspace_merge_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,marker)>0)return;
        merge(341804,341305,"eos/recruitment/myProjects/index");
        merge(341306,341307,"eos/recruitment/personalProjects/index");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",marker);
    }
    private void merge(long dashboard,long legacy,String component){
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT ?,'view_business','查看经营金额与本人提成',?,'',0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=? AND action_code='view_business')",dashboard,"module:"+dashboard+":view_business",dashboard);
        // Capture previous dashboard readers before copying any project-only menu grants.
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT role_id,?,'view_business' FROM sys_role_module rm WHERE rm.module_id=? AND NOT EXISTS(SELECT 1 FROM sys_role_module_action a WHERE a.role_id=rm.role_id AND a.module_id=? AND a.action_code='view_business')",dashboard,dashboard,dashboard);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) SELECT DISTINCT role_id,? FROM sys_role_module rm WHERE rm.module_id=? AND NOT EXISTS(SELECT 1 FROM sys_role_module x WHERE x.role_id=rm.role_id AND x.module_id=?)",dashboard,legacy,dashboard);
        // Keep the old module, write actions and workflow bindings for compatibility.
        jdbc.update("UPDATE sys_module SET hidden=1 WHERE module_id=? AND component=?",legacy,component);
    }
}
