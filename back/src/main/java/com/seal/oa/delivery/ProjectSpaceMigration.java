package com.seal.oa.delivery;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;
import java.util.*;

@Component @Order(12)
public class ProjectSpaceMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public ProjectSpaceMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args) throws Exception {
        String key="non_recruitment_project_space_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        try(var connection=jdbc.getDataSource().getConnection()){
            var populator=new ResourceDatabasePopulator(new ClassPathResource("project-space.sql"));
            populator.setSqlScriptEncoding("UTF-8");populator.populate(connection);
            String schema=connection.getMetaData().getDatabaseProductName().equals("MySQL")?connection.getCatalog():connection.getSchema();
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_delivery_project' AND LOWER(column_name)='service_type'",Integer.class,schema)==0)
                jdbc.execute("ALTER TABLE oa_delivery_project ADD COLUMN service_type VARCHAR(64)");
        }
        jdbc.update("UPDATE oa_delivery_project SET service_type=(SELECT c.service_type FROM oa_crm_contract c WHERE c.id=oa_delivery_project.contract_id) WHERE service_type IS NULL");
        jdbc.update("UPDATE sys_dict_type SET dict_name='项目服务类型',remark='项目分类标识，服务范围及收费按合同独立约定' WHERE dict_type='crm_contract_service_type'");
        action("handover_save","维护项目交接表","",List.of("edit","service_followup"));
        action("handover_submit","提交项目交接","delivery.space.handover",List.of("service_followup"));
        action("handover_confirm","确认接收项目交接","",List.of("edit","service_followup"));
        action("space_members","维护项目空间成员","",List.of("edit"));
        action("space_files","维护项目文件","",List.of("edit"));
        action("payroll_source","维护项目月度工资","",List.of("workforce"));
        action("statement_accounting","核定客户账单毛利与提成","",List.of("edit"),341400);
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
    private void action(String code,String name,String handler,List<String> previous){action(code,name,handler,previous,341802);}
    private void action(String code,String name,String handler,List<String> previous,long module){
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT ?,?,?,?,?,0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=? AND action_code=?)",module,code,name,"project:space:"+code,handler,module,code);
        for(String old:previous)jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT a.role_id,?,? FROM sys_role_module_action a WHERE a.module_id=? AND a.action_code=? AND NOT EXISTS(SELECT 1 FROM sys_role_module_action n WHERE n.role_id=a.role_id AND n.module_id=? AND n.action_code=?)",module,code,module,old,module,code);
    }
}
