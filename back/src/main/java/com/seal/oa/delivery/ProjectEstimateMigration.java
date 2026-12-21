package com.seal.oa.delivery;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Estimates are independent plans, never receivables, payroll or commission facts. */
@Component @Order(22)
public class ProjectEstimateMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public ProjectEstimateMigration(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    @Override @Transactional public void run(ApplicationArguments args) {
        String marker="project_cost_estimates_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,marker)>0)return;
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS oa_project_cost_estimate (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL,
                  project_id BIGINT NOT NULL, name VARCHAR(120) NOT NULL, service_month VARCHAR(7) NOT NULL,
                  input_json TEXT NOT NULL, snapshot_json TEXT NOT NULL,
                  invoice_amount DECIMAL(18,2) NOT NULL, direct_cost_amount DECIMAL(18,2),
                  project_tax_amount DECIMAL(18,2), total_cost_amount DECIMAL(18,2), gross_margin DECIMAL(18,2),
                  revision INT NOT NULL DEFAULT 0, create_by BIGINT NOT NULL, update_by BIGINT NOT NULL,
                  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                  FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id) ON DELETE CASCADE
                )
                """);
        jdbc.update("""
                INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status)
                SELECT 341806,tenant_id,341800,'项目费用测算','ProjectCostEstimates','cost-estimates',
                'eos/delivery/costEstimates/index','iconfont-yusuan',6,0,'delivery:estimate:list',0,1,'0'
                FROM sys_module WHERE module_id=341800 AND NOT EXISTS(SELECT 1 FROM sys_module m WHERE m.module_id=341806)
                """);
        String[][] actions={{"add","新建测算方案"},{"edit","修改测算方案"},{"remove","删除测算方案"},{"view_profit","查看与填写成本及毛利"}};
        for(var a:actions)jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT 341806,?,?,?,'',0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341806 AND action_code=?)",a[0],a[1],"delivery:estimate:"+a[0],a[0]);
        // Old access never grants access to the new project's financial data.
        for(String table:new String[]{"oa_module_action_flow","sys_role_module_action","sys_role_module","sys_dept_module","sys_module_action","sys_module"})
            jdbc.update("DELETE FROM "+table+" WHERE module_id=341206");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",marker);
    }
}
