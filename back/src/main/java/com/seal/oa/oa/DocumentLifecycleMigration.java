package com.seal.oa.oa;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.sql.*;
import java.util.*;

/** Keep voided versions while enforcing one current document for each project/month. */
@Component
@Order(5)
public class DocumentLifecycleMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private String schema;
    public DocumentLifecycleMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args) throws Exception {
        try(var c=Objects.requireNonNull(jdbc.getDataSource()).getConnection()){
            boolean mysql=c.getMetaData().getDatabaseProductName().equals("MySQL");
            schema=mysql?c.getCatalog():c.getSchema();
            for(String table:List.of("oa_project_service_form","oa_crm_contract_monthly_settlement","oa_finance_record","oa_hr_payroll")){
                ensure(table,"document_version","INT NOT NULL DEFAULT 1");ensure(table,"previous_id","BIGINT");
                ensure(table,"void_by","BIGINT");ensure(table,"void_time","DATETIME");ensure(table,"void_reason","VARCHAR(1000)");
            }
            ensure("oa_crm_contract_monthly_settlement","source_form_id","BIGINT");
            jdbc.update("UPDATE oa_crm_contract_monthly_settlement s SET source_form_id=(SELECT f.id FROM oa_project_service_form f WHERE f.statement_id=s.id) WHERE source_form_id IS NULL AND EXISTS(SELECT 1 FROM oa_project_service_form f WHERE f.statement_id=s.id)");
            upgrade(c,mysql,"oa_project_service_form",List.of("project_id","service_month"),"CONCAT(project_id,':',service_month)");
            upgrade(c,mysql,"oa_crm_contract_monthly_settlement",List.of("project_id","service_month"),"CONCAT(contract_id,':',COALESCE(project_id,0),':',service_month)");
            dropMonthConstraints(c,mysql,"oa_crm_contract_monthly_settlement",List.of("contract_id","service_month"));
            String key="document_lifecycle_permissions_v1";
            if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)==0){
                action(341802,"service_void","作废服务表单","delivery:project:service_void");
                action(341400,"statement_void","作废客户账单","crm:finance:statement_void");
                action(341409,"void_project","作废未发放项目工资","hr:finance:void_project");
                jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
            }
        }
    }
    private void action(long module,String code,String name,String permission){
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT ?,?,?,?,'',0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=? AND action_code=?)",module,code,name,permission,module,code);
    }
    private void ensure(String table,String column,String definition){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)=? AND LOWER(column_name)=?",Integer.class,schema,table,column)==0)jdbc.execute("ALTER TABLE "+table+" ADD COLUMN "+column+" "+definition);
    }
    private void upgrade(Connection c,boolean mysql,String table,List<String> columns,String expression)throws Exception{
        String foreign=table.equals("oa_project_service_form")?"project_id":"contract_id";
        index(c,table,"idx_lifecycle_"+foreign,"CREATE INDEX idx_lifecycle_"+foreign+" ON "+table+"("+foreign+")");
        ensure(table,"current_month_key","VARCHAR(160) GENERATED ALWAYS AS (CASE WHEN status<>'void' THEN "+expression+" ELSE NULL END)"+(mysql?" STORED":""));
        String name=table.equals("oa_project_service_form")?"uk_lifecycle_form_month":"uk_lifecycle_statement_month";
        index(c,table,name,"CREATE UNIQUE INDEX "+name+" ON "+table+"(current_month_key)");
        dropMonthConstraints(c,mysql,table,columns);
    }
    private void index(Connection c,String table,String name,String sql)throws Exception{
        try(var rs=c.getMetaData().getIndexInfo(c.getCatalog(),c.getSchema(),table,false,false)){while(rs.next())if(name.equalsIgnoreCase(rs.getString("INDEX_NAME")))return;}
        jdbc.execute(sql);
    }
    private void dropMonthConstraints(Connection c,boolean mysql,String table,List<String> columns)throws Exception{
        var groups=new LinkedHashMap<String,List<String>>();
        jdbc.query("SELECT tc.constraint_name,k.column_name FROM information_schema.table_constraints tc JOIN information_schema.key_column_usage k ON k.constraint_name=tc.constraint_name AND k.table_name=tc.table_name AND k.table_schema=tc.table_schema WHERE LOWER(tc.table_schema)=LOWER(?) AND LOWER(tc.table_name)=? AND tc.constraint_type='UNIQUE' ORDER BY k.ordinal_position",rs->{groups.computeIfAbsent(rs.getString(1),k->new ArrayList<>()).add(rs.getString(2).toLowerCase(Locale.ROOT));},schema,table);
        for(var e:groups.entrySet())if(e.getValue().equals(columns))jdbc.execute("ALTER TABLE "+table+(mysql?" DROP INDEX `":" DROP CONSTRAINT \"")+e.getKey()+(mysql?"`":"\""));
        var indexes=new LinkedHashMap<String,List<String>>();
        try(var rs=c.getMetaData().getIndexInfo(c.getCatalog(),c.getSchema(),table,true,false)){while(rs.next()){String name=rs.getString("INDEX_NAME"),column=rs.getString("COLUMN_NAME");if(name!=null&&column!=null)indexes.computeIfAbsent(name,k->new ArrayList<>()).add(column.toLowerCase(Locale.ROOT));}}
        for(var e:indexes.entrySet())if(e.getValue().equals(columns))jdbc.execute(mysql?"ALTER TABLE "+table+" DROP INDEX `"+e.getKey()+"`":"DROP INDEX \""+e.getKey()+"\"");
    }
}
