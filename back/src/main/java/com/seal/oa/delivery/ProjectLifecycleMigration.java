package com.seal.oa.delivery;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.*;

@Component @Order(32)
public class ProjectLifecycleMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public ProjectLifecycleMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args)throws Exception {
        try(var c=jdbc.getDataSource().getConnection()) {
            String schema=c.getMetaData().getDatabaseProductName().equals("MySQL")?c.getCatalog():c.getSchema();
            for(String table:List.of("oa_delivery_project","oa_project_handover"))
                column(schema,table,"deleted","INT NOT NULL DEFAULT 0");
            column(schema,"oa_delivery_project","draft_payload_json","LONGTEXT NULL");
            column(schema,"oa_delivery_project","workforce_dept_id","BIGINT NULL UNIQUE");
            column(schema,"oa_project_employee","city_name","VARCHAR(64) NULL");
            column(schema,"oa_project_employee","id_card","VARCHAR(32) NULL");
            column(schema,"oa_project_employee","personnel_type_name","VARCHAR(100) NULL");
        }
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS oa_project_monthly_fulfillment (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL,
                    project_id BIGINT NOT NULL, service_month VARCHAR(7) NOT NULL,
                    status VARCHAR(24) NOT NULL DEFAULT 'pending', details_json LONGTEXT NOT NULL,
                    revision INT NOT NULL DEFAULT 0, workflow_request_id BIGINT,
                    completed_by BIGINT, completed_time DATETIME,
                    create_by BIGINT NOT NULL, create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    UNIQUE(project_id,service_month),
                    FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id)
                )
                """);
        String key="project_lifecycle_monthly_and_owner_delete_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        action(341802,"remove","删除本人草稿或已取消项目","");
        action(341807,"remove","删除本人草稿或已取消交接单","");
        action(341807,"cancel","取消本人未生效交接单","");
        action(341802,"monthly_manage","维护月度履约","");
        action(341802,"month_complete","确认本月履约完成","delivery.project.month_complete");
        // Existing project editors retain the ability to record operational progress. Deletion stays explicitly configurable.
        for(String code:List.of("monthly_manage","month_complete"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT a.role_id,341802,? FROM sys_role_module_action a WHERE a.module_id=341802 AND a.action_code='edit' AND NOT EXISTS(SELECT 1 FROM sys_role_module_action n WHERE n.role_id=a.role_id AND n.module_id=341802 AND n.action_code=?)",code,code);
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
    private void column(String schema,String table,String name,String definition){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)=? AND LOWER(column_name)=?",Integer.class,schema,table,name)==0)
            jdbc.execute("ALTER TABLE "+table+" ADD COLUMN "+name+" "+definition);
    }
    private void action(long module,String code,String name,String handler){
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT ?,?,?,?,?,0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=? AND action_code=?)",module,code,name,"project:lifecycle:"+code,handler,module,code);
    }
}
