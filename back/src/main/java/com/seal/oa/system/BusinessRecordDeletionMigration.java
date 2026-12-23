package com.seal.oa.system;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.*;

@Component @Order(33)
public class BusinessRecordDeletionMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public BusinessRecordDeletionMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args)throws Exception{
        jdbc.execute("CREATE TABLE IF NOT EXISTS sys_business_record_creator(table_name VARCHAR(100) NOT NULL,record_id BIGINT NOT NULL,tenant_id BIGINT NOT NULL,creator_user_id BIGINT NOT NULL,PRIMARY KEY(table_name,record_id))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS sys_business_record_archive(table_name VARCHAR(100) NOT NULL,record_id VARCHAR(128) NOT NULL,tenant_id BIGINT NOT NULL,original_status VARCHAR(32) NOT NULL,operator_id BIGINT NOT NULL,create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,PRIMARY KEY(table_name,record_id))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS sys_business_record_deletion_history(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT NOT NULL,kind VARCHAR(64) NOT NULL,table_name VARCHAR(100) NOT NULL,record_id BIGINT NOT NULL,mode VARCHAR(24) NOT NULL,creator_user_id BIGINT,operator_id BIGINT NOT NULL,original_status VARCHAR(32) NOT NULL,details_json LONGTEXT NOT NULL,create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP)");
        String key="business_record_creator_deletion_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        var modules=new LinkedHashSet<Long>();BusinessRecordRegistry.KINDS.values().forEach(k->modules.addAll(k.modules()));
        for(long module:modules)jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT ?,'remove','删除本人草稿、已取消或已作废单据',?,'',0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=? AND action_code='remove')",module,"business:record:remove:"+module,module);
        try(var connection=jdbc.getDataSource().getConnection()){
            boolean mysql=connection.getMetaData().getDatabaseProductName().equals("MySQL");String schema=mysql?connection.getCatalog():connection.getSchema();
            for(var kind:BusinessRecordRegistry.KINDS.values())if(!kind.creator().isBlank()){
                boolean scoped=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)=? AND LOWER(column_name)='tenant_id'",Integer.class,schema,kind.table())>0;
                String owner=kind.username()?"(SELECT MIN(creator.user_id) FROM sys_user creator WHERE "+BusinessCleanupSql.idEquals("creator.user_name","r."+kind.creator())+(scoped?" AND creator.tenant_id=r.tenant_id":"")+")":"r."+kind.creator();
                jdbc.update("INSERT INTO sys_business_record_creator(table_name,record_id,tenant_id,creator_user_id) SELECT ?,r.id,u.tenant_id,u.user_id FROM "+kind.table()+" r JOIN sys_user u ON u.user_id="+owner+(scoped?" AND u.tenant_id=r.tenant_id":"")+" WHERE NOT EXISTS(SELECT 1 FROM sys_business_record_creator x WHERE x.table_name=? AND x.record_id=r.id)",kind.table(),kind.table());
            }
            for(String[] spec:new String[][]{{"oa_project_payroll_source","project_id,service_month"},{"oa_hr_salary","user_id,effective_date"},{"oa_hr_attendance_batch","period,kind,source_hash"},{"oa_recruit_application","job_id,talent_id"}})releaseUnique(schema,mysql,spec[0],spec[1]);
            // Only an explicit creation event proves the owner of a historical recruitment flow.
            jdbc.update("INSERT INTO sys_business_record_creator(table_name,record_id,tenant_id,creator_user_id) SELECT 'oa_recruit_application',a.id,a.tenant_id,e.operator_id FROM oa_recruit_application a JOIN oa_recruit_event e ON e.id=(SELECT MIN(c.id) FROM oa_recruit_event c WHERE c.entity_type='application' AND c.entity_id=a.id AND c.event_type='create') WHERE NOT EXISTS(SELECT 1 FROM sys_business_record_creator x WHERE x.table_name='oa_recruit_application' AND x.record_id=a.id)");
        }
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
    private void releaseUnique(String schema,boolean mysql,String table,String columns){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)=? AND LOWER(column_name)='archive_active_slot'",Integer.class,schema,table)==0)jdbc.execute("ALTER TABLE "+table+" ADD COLUMN archive_active_slot INT DEFAULT 1");
        var constraints=jdbc.queryForList("SELECT k.constraint_name,k.column_name,k.ordinal_position FROM information_schema.key_column_usage k JOIN information_schema.table_constraints c ON c.constraint_schema=k.constraint_schema AND c.table_name=k.table_name AND c.constraint_name=k.constraint_name WHERE LOWER(k.table_schema)=LOWER(?) AND LOWER(k.table_name)=? AND c.constraint_type='UNIQUE' ORDER BY k.constraint_name,k.ordinal_position",schema,table);
        var grouped=new LinkedHashMap<String,List<String>>();for(var row:constraints)grouped.computeIfAbsent(String.valueOf(row.get("CONSTRAINT_NAME")==null?row.get("constraint_name"):row.get("CONSTRAINT_NAME")),v->new ArrayList<>()).add(String.valueOf(row.get("COLUMN_NAME")==null?row.get("column_name"):row.get("COLUMN_NAME")).toLowerCase(Locale.ROOT));
        // MySQL foreign keys may use the old unique index. Install its replacement before dropping it.
        if(grouped.values().stream().noneMatch(v->String.join(",",v).equals(columns+",archive_active_slot")))jdbc.execute("ALTER TABLE "+table+" ADD CONSTRAINT uk_live_"+table.substring(3)+" UNIQUE("+columns+",archive_active_slot)");
        for(var entry:grouped.entrySet())if(String.join(",",entry.getValue()).equals(columns)){
            if(!entry.getKey().matches("[A-Za-z0-9_]+"))throw new IllegalStateException("Unexpected unique constraint");
            jdbc.execute("ALTER TABLE "+table+" DROP "+(mysql?"INDEX `"+entry.getKey()+"`":"CONSTRAINT \""+entry.getKey()+"\""));
        }
    }
}
