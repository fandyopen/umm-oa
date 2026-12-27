package com.seal.oa.system;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Login access is independent of employment status and defaults to closed. */
@Component @Order(1)
public class MemberInformationMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public MemberInformationMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args){
        String schema=jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<String>) c ->
                "MySQL".equals(c.getMetaData().getDatabaseProductName())?c.getCatalog():c.getSchema());
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='sys_user' AND LOWER(column_name)='login_enabled'",Integer.class,schema)==0)
            jdbc.execute("ALTER TABLE sys_user ADD COLUMN login_enabled INT NOT NULL DEFAULT 0");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='sys_user' AND LOWER(column_name)='department_identity'",Integer.class,schema)==0)
            jdbc.execute("ALTER TABLE sys_user ADD COLUMN department_identity VARCHAR(64)");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='sys_permission_migration'",Integer.class,schema)==0)
            jdbc.execute("CREATE TABLE sys_permission_migration(migration_key VARCHAR(64) PRIMARY KEY,applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");
        String key="member_login_access_closed_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        // The initial rollout was explicitly requested to close all existing member accounts.
        jdbc.update("UPDATE sys_user SET login_enabled=CASE WHEN user_id=1 THEN 1 ELSE 0 END");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
}
