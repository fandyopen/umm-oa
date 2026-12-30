package com.seal.oa.system;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Order(90) // After the company root and system settings revision have been initialized.
public class BusinessDepartmentMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public BusinessDepartmentMigration(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override @Transactional
    public void run(ApplicationArguments args) {
        jdbc.queryForObject("SELECT config_value FROM sys_config WHERE config_key=? FOR UPDATE",
                String.class, SystemSettingsService.REVISION_KEY);
        for (long tenant : jdbc.queryForList("SELECT tenant_id FROM sys_tenant", Long.class))
            new BusinessDepartments(jdbc, tenant).initialize();
    }
}
