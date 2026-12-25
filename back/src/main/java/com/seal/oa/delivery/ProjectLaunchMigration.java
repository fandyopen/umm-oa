package com.seal.oa.delivery;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.List;

@Component @Order(34)
public class ProjectLaunchMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public ProjectLaunchMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args)throws Exception{
        try(var c=jdbc.getDataSource().getConnection()){
            String schema=c.getMetaData().getDatabaseProductName().equals("MySQL")?c.getCatalog():c.getSchema();
            for(String[] field:new String[][]{{"launch_status","VARCHAR(24) NOT NULL DEFAULT 'pending'"},{"launch_request_id","BIGINT NULL"}})
                if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_delivery_project' AND LOWER(column_name)=?",Integer.class,schema,field[0])==0)
                    jdbc.execute("ALTER TABLE oa_delivery_project ADD COLUMN "+field[0]+" "+field[1]);
        }
        String key="project_manager_launch_workflow_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0){backfillPersonalManagerPermission();return;}
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status,flow_design_enabled,action_description) SELECT 341802,'launch_submit','提交项目办理','delivery:project:launch_submit','delivery.project.launch_submit',0,'0',1,'由当前项目负责人核对项目资料后提交，审批和办理节点按发布的流程配置执行' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341802 AND action_code='launch_submit')");
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='launch_submit'");
        for(String old:List.of("add","edit"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT a.role_id,341802,'launch_submit' FROM sys_role_module_action a JOIN sys_role_module m ON m.role_id=a.role_id AND m.module_id=341802 WHERE a.module_id=341802 AND a.action_code=? AND NOT EXISTS(SELECT 1 FROM sys_role_module_action n WHERE n.role_id=a.role_id AND n.module_id=341802 AND n.action_code='launch_submit')",old);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT ur.role_id,341802,'launch_submit' FROM oa_delivery_project p JOIN sys_user_role ur ON ur.user_id=p.manager_user_id JOIN sys_role_module m ON m.role_id=ur.role_id AND m.module_id=341802 WHERE p.deleted=0 AND p.status NOT IN ('draft','completed','cancelled') AND NOT EXISTS(SELECT 1 FROM sys_role_module_action a WHERE a.role_id=ur.role_id AND a.module_id=341802 AND a.action_code='launch_submit')");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
        backfillPersonalManagerPermission();
    }
    private void backfillPersonalManagerPermission(){
        String key="project_manager_launch_personal_permission_v2";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        // Grant only this action to existing managers' personal-project roles; never add a page or expand data scope.
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT ur.role_id,341802,'launch_submit' FROM oa_delivery_project p JOIN sys_user_role ur ON ur.user_id=p.manager_user_id JOIN sys_role_module m ON m.role_id=ur.role_id AND m.module_id IN (341305,341208,341307,341802,341207,341804,341306) WHERE p.deleted=0 AND p.status NOT IN ('draft','completed','cancelled') AND NOT EXISTS(SELECT 1 FROM sys_role_module_action a WHERE a.role_id=ur.role_id AND a.module_id=341802 AND a.action_code='launch_submit')");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
}
