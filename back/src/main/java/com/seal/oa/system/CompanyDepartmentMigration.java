package com.seal.oa.system;
import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component @Order(80)
public class CompanyDepartmentMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;private final CompanyDepartmentService companies;
    public CompanyDepartmentMigration(JdbcTemplate jdbc,CompanyDepartmentService companies){this.jdbc=jdbc;this.companies=companies;}
    @Override public void run(ApplicationArguments args)throws Exception{
        try(var c=jdbc.getDataSource().getConnection()){
            String schema=c.getMetaData().getDatabaseProductName().equals("MySQL")?c.getCatalog():c.getSchema();
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='sys_tenant' AND LOWER(column_name)='company_dept_id'",Integer.class,schema)==0)jdbc.execute("ALTER TABLE sys_tenant ADD COLUMN company_dept_id BIGINT");
        }
        String key="company_department_root_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        for(long tenant:jdbc.queryForList("SELECT tenant_id FROM sys_tenant",Long.class))companies.normalize(tenant);
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
}
