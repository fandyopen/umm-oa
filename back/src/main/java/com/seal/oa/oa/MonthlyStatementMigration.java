package com.seal.oa.oa;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Existing active bills stay confirmed; new bills enter financial review as drafts. */
@Component
@Order(6)
public class MonthlyStatementMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public MonthlyStatementMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override @Transactional
    public void run(ApplicationArguments args) throws Exception {
        try(var connection=jdbc.getDataSource().getConnection()) {
            String schema=connection.getMetaData().getDatabaseProductName().equals("MySQL")?connection.getCatalog():connection.getSchema();
            for(var entry:java.util.Map.of("source_snapshot_json","TEXT","workflow_request_id","BIGINT","confirmed_at","DATETIME","confirmed_by","BIGINT").entrySet())
                if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_crm_contract_monthly_settlement' AND LOWER(column_name)=?",Integer.class,schema,entry.getKey())==0)
                    jdbc.execute("ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN "+entry.getKey()+" "+entry.getValue());
        }
        String key="monthly_statement_review_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement s SET source_snapshot_json=(SELECT f.details_json FROM oa_project_service_form f WHERE f.id=s.source_form_id) WHERE source_form_id IS NOT NULL AND source_snapshot_json IS NULL");
        action("statement_confirm","确认客户账单","crm.finance.statement_confirm");
        action("statement_reopen","撤回账单核对","");
        for(String code:java.util.List.of("statement_confirm","statement_reopen"))
            jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT old.role_id,341400,? FROM sys_role_module_action old WHERE old.module_id=341400 AND old.action_code='confirm' AND NOT EXISTS(SELECT 1 FROM sys_role_module_action n WHERE n.role_id=old.role_id AND n.module_id=341400 AND n.action_code=?)",code,code);
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
    private void action(String code,String name,String handler){
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT 341400,?,?,?, ?,0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341400 AND action_code=?)",code,name,"crm:finance:"+code,handler,code);
    }
}
