package com.seal.oa.delivery;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Component @Order(37)
public class ProjectManagementWorkspaceMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public ProjectManagementWorkspaceMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override @Transactional public void run(ApplicationArguments args){
        String marker="project_department_and_overview_merge_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,marker)>0)return;
        for(var action:Map.of("view_projects","查看项目列表","view_department","查看人员统计","view_business","查看经营金额","view_profit","查看成本与预计毛利","view_commission","查看人员提成统计").entrySet())
            jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT 341802,?,?,?,'',0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341802 AND action_code=?)",action.getKey(),action.getValue(),"delivery:project:"+action.getKey(),action.getKey());
        grant("view_projects",341802);grant("view_department",341805);grant("view_business",341805);
        // Migrate custom reporting actions too; a conflicting project action is retained intact.
        for(var old:jdbc.queryForList("SELECT action_code,action_name FROM sys_module_action WHERE module_id=341805")){
            String source=String.valueOf(old.get("action_code")),target=source;
            if(Set.of("view_profit","view_commission").contains(source)){
                var definitions=jdbc.queryForList("SELECT action_name,status,config_json,flow_design_enabled FROM sys_module_action WHERE module_id=341805 AND action_code=?",source);
                for(var definition:definitions)jdbc.update("UPDATE sys_module_action SET action_name=?,status=?,config_json=?,flow_design_enabled=? WHERE module_id=341802 AND action_code=?",definition.get("action_name"),definition.get("status"),definition.get("config_json"),definition.get("flow_design_enabled"),source);
            }
            if(source.equals("manage")||!Set.of("view_profit","view_commission","access").contains(source)&&jdbc.queryForObject("SELECT COUNT(*) FROM sys_module_action WHERE module_id=341802 AND action_code=?",Integer.class,target)>0){
                String base="dept_"+source.substring(0,Math.min(source.length(),23));target=base;int suffix=1;
                while(jdbc.queryForObject("SELECT COUNT(*) FROM sys_module_action WHERE module_id=341802 AND action_code=?",Integer.class,target)>0)target=base+"_"+(suffix++);
            }
            jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,config_json,builtin,status,flow_design_enabled,action_sort,action_description) SELECT 341802,?,action_name,permission_code,handler_key,config_json,builtin,status,flow_design_enabled,action_sort,action_description FROM sys_module_action old WHERE old.module_id=341805 AND old.action_code=? AND NOT EXISTS(SELECT 1 FROM sys_module_action n WHERE n.module_id=341802 AND n.action_code=?)",target,source,target);
            jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT role_id,341802,? FROM sys_role_module_action a WHERE a.module_id=341805 AND a.action_code=? AND NOT EXISTS(SELECT 1 FROM sys_role_module_action n WHERE n.role_id=a.role_id AND n.module_id=341802 AND n.action_code=?)",target,source,target);
            jdbc.update("INSERT INTO oa_module_action_flow(tenant_id,module_id,action_code,tenant_app_id,process_design_id,approval_enabled,create_by) SELECT tenant_id,341802,?,tenant_app_id,process_design_id,approval_enabled,create_by FROM oa_module_action_flow f WHERE f.module_id=341805 AND f.action_code=? AND NOT EXISTS(SELECT 1 FROM oa_module_action_flow n WHERE n.module_id=341802 AND n.action_code=? AND n.tenant_app_id=f.tenant_app_id)",target,source,target);
        }
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) SELECT DISTINCT role_id,341802 FROM sys_role_module rm WHERE rm.module_id=341805 AND NOT EXISTS(SELECT 1 FROM sys_role_module n WHERE n.role_id=rm.role_id AND n.module_id=341802)");
        jdbc.update("UPDATE sys_module SET hidden=1,status='1' WHERE module_id=341805");
        jdbc.update("UPDATE sys_module SET module_name='项目总览' WHERE module_id=341802");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",marker);
    }
    private void grant(String code,long source){jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT role_id,341802,? FROM sys_role_module rm WHERE rm.module_id=? AND NOT EXISTS(SELECT 1 FROM sys_role_module_action a WHERE a.role_id=rm.role_id AND a.module_id=341802 AND a.action_code=?)",code,source,code);}
}
