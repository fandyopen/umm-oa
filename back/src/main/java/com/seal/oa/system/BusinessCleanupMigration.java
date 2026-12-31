package com.seal.oa.system;

import org.springframework.boot.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component @Order(Ordered.LOWEST_PRECEDENCE)
public class BusinessCleanupMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public BusinessCleanupMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args){
        jdbc.execute("""
            CREATE TABLE IF NOT EXISTS sys_business_cleanup_history (
              id VARCHAR(36) PRIMARY KEY,tenant_id BIGINT NOT NULL,page_key VARCHAR(100) NOT NULL,
              page_title VARCHAR(200) NOT NULL,operation VARCHAR(24) NOT NULL,operator_id BIGINT NOT NULL,
              operator_name VARCHAR(100) NOT NULL,result_json TEXT NOT NULL,backup_name VARCHAR(100),
              create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP)
            """);
        jdbc.execute("""
            CREATE TABLE IF NOT EXISTS sys_business_deleted_record (
              table_name VARCHAR(100) NOT NULL,record_id VARCHAR(128) NOT NULL,tenant_id BIGINT NOT NULL,
              cleanup_id VARCHAR(36) NOT NULL,create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
              PRIMARY KEY(table_name,record_id),FOREIGN KEY(cleanup_id) REFERENCES sys_business_cleanup_history(id))
            """);
        String marker="business_cleanup_navigation_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,marker)==0){
            jdbc.update("UPDATE sys_module SET module_name='业务数据清理' WHERE module_id=341511");
            jdbc.update("UPDATE sys_module_action SET action_name='清理业务数据' WHERE module_id=341511 AND action_code='cleanup'");
            jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",marker);
        }
        ((BusinessCleanupDataSource.Visibility)jdbc.getDataSource()).enableCleanupVisibility();
        repairPayrollMonths();
        BusinessCleanupScope.raw(() -> { AttendanceMonthKeys.migrate(jdbc); return null; });
    }

    public void repairPayrollMonths() {
        BusinessCleanupScope.raw(() -> {
            PayrollMonthKeys.release(jdbc, null);
            return null;
        });
    }
}
