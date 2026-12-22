package com.seal.oa.delivery;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component @Order(13)
public class ProjectHandoverManagementMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public ProjectHandoverManagementMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override @Transactional public void run(ApplicationArguments args){
        try(var connection=jdbc.getDataSource().getConnection()){
            boolean mysql=connection.getMetaData().getDatabaseProductName().equals("MySQL");
            String schema=mysql?connection.getCatalog():connection.getSchema();
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_project_handover' AND LOWER(column_name)='tenant_id'",Integer.class,schema)==0)
                jdbc.execute("ALTER TABLE oa_project_handover ADD COLUMN tenant_id BIGINT");
            // Older project-space deployments created handovers with only project_id.
            // The management page now also supports standalone handovers, so make the
            // contract relation explicit before any backfill references h.contract_id.
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_project_handover' AND LOWER(column_name)='contract_id'",Integer.class,schema)==0){
                jdbc.execute("ALTER TABLE oa_project_handover ADD COLUMN contract_id BIGINT NULL");
            }
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_project_handover' AND LOWER(column_name)='title'",Integer.class,schema)==0)
                jdbc.execute("ALTER TABLE oa_project_handover ADD COLUMN title VARCHAR(200) NOT NULL DEFAULT ''");
            // A sales handover exists before its project. Run schema repairs even
            // when the earlier permission migration has already been recorded.
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_project_handover' AND LOWER(column_name)='project_id' AND UPPER(is_nullable)='NO'",Integer.class,schema)>0)
                jdbc.execute(mysql?"ALTER TABLE oa_project_handover MODIFY COLUMN project_id BIGINT NULL":"ALTER TABLE oa_project_handover ALTER COLUMN project_id DROP NOT NULL");
        }catch(java.sql.SQLException e){throw new IllegalStateException(e);}
        jdbc.update("UPDATE oa_project_handover h SET contract_id=(SELECT p.contract_id FROM oa_delivery_project p WHERE p.id=h.project_id) WHERE h.contract_id IS NULL AND h.project_id IS NOT NULL");
        jdbc.update("UPDATE oa_project_handover h SET tenant_id=(SELECT c.tenant_id FROM oa_crm_contract c WHERE c.id=h.contract_id) WHERE h.tenant_id IS NULL");
        String key="standalone_project_handover_management_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        jdbc.update("INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status) SELECT 341807,tenant_id,341800,'项目交接','ProjectHandoverManagement','handovers','eos/delivery/handovers/index','iconfont-xiangmuguanli',4,0,'delivery:handover:list',0,1,'0' FROM sys_module p WHERE p.module_id=341800 AND NOT EXISTS(SELECT 1 FROM sys_module x WHERE x.module_id=341807 AND x.tenant_id=p.tenant_id)");
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT 341807,? ,?,?,'',0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341807 AND action_code=?)","add","新建交接单","delivery:handover:add","add");
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT 341807,? ,?,?,'',0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341807 AND action_code=?)","edit","修改交接单","delivery:handover:edit","edit");
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT 341807,? ,?,?,'delivery.handover.submit',0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341807 AND action_code=?)","submit","提交交接单","delivery:handover:submit","submit");
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT 341807,? ,?,?,'',0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341807 AND action_code=?)","export","导出","delivery:handover:export","export");
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) SELECT DISTINCT a.role_id,341807 FROM sys_role_module a WHERE a.module_id=341802 AND NOT EXISTS(SELECT 1 FROM sys_role_module n WHERE n.role_id=a.role_id AND n.module_id=341807)");
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) SELECT DISTINCT a.role_id,341807 FROM sys_role_module a WHERE a.module_id=341201 AND NOT EXISTS(SELECT 1 FROM sys_role_module n WHERE n.role_id=a.role_id AND n.module_id=341807)");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT a.role_id,341807,x.action_code FROM sys_role_module_action a JOIN sys_module_action x ON x.module_id=341807 WHERE a.module_id=341802 AND a.action_code IN ('add','edit','service_followup') AND NOT EXISTS(SELECT 1 FROM sys_role_module_action n WHERE n.role_id=a.role_id AND n.module_id=341807 AND n.action_code=x.action_code)");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT a.role_id,341807,x.action_code FROM sys_role_module_action a JOIN sys_module_action x ON x.module_id=341807 WHERE a.module_id=341201 AND a.action_code IN ('add','edit') AND NOT EXISTS(SELECT 1 FROM sys_role_module_action n WHERE n.role_id=a.role_id AND n.module_id=341807 AND n.action_code=x.action_code)");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT a.role_id,341807,'submit' FROM sys_role_module_action a WHERE a.module_id=341802 AND a.action_code='service_followup' AND NOT EXISTS(SELECT 1 FROM sys_role_module_action n WHERE n.role_id=a.role_id AND n.module_id=341807 AND n.action_code='submit')");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT a.role_id,341807,'submit' FROM sys_role_module_action a WHERE a.module_id=341201 AND a.action_code='submit' AND NOT EXISTS(SELECT 1 FROM sys_role_module_action n WHERE n.role_id=a.role_id AND n.module_id=341807 AND n.action_code='submit')");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
}
