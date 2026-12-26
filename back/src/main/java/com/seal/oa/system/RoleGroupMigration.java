package com.seal.oa.system;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component @Order(9)
public class RoleGroupMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public RoleGroupMigration(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    @Override public void run(ApplicationArguments args) {
        String schema = jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<String>) c ->
                "MySQL".equals(c.getMetaData().getDatabaseProductName()) ? c.getCatalog() : c.getSchema());
        if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='sys_role_group' AND LOWER(column_name)='parent_id'", Integer.class, schema) == 0)
            jdbc.execute("ALTER TABLE sys_role_group ADD COLUMN parent_id BIGINT NOT NULL DEFAULT 0");
    }
}
