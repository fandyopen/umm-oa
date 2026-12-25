package com.seal.oa.commission;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component @Order(28)
public class ProjectCommissionSelectionMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public ProjectCommissionSelectionMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args){
        jdbc.execute("""
            CREATE TABLE IF NOT EXISTS oa_project_commission_selection (
                project_id BIGINT PRIMARY KEY,tenant_id BIGINT NOT NULL,enabled INT NOT NULL,
                scheme_code VARCHAR(100),rule_json LONGTEXT NOT NULL,
                CONSTRAINT fk_project_commission_selection FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id) ON DELETE CASCADE
            )
            """);
    }
}
