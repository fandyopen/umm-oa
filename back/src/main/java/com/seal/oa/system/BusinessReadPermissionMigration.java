package com.seal.oa.system;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Only preserves existing basic reading; never grants payroll or staff access to sales roles. */
@Component @Order(52)
public class BusinessReadPermissionMigration implements ApplicationRunner {
    public static final String KEY = "business_read_permissions_v1";
    private final JdbcTemplate jdbc;
    public BusinessReadPermissionMigration(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override @Transactional public void run(ApplicationArguments args) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?", Integer.class, KEY) > 0) return;
        // Materialize previously effective read grants before making management/viewing independent.
        for(var row:jdbc.queryForList("SELECT module_id,action_code FROM sys_module_action WHERE status='0'")) {
            long module=((Number)row.get("module_id")).longValue();String action=String.valueOf(row.get("action_code"));
            if(!java.util.Set.of("view","sensitive","export").contains(BusinessPermissionPolicy.category(module,action)))continue;
            if(module==341802&&java.util.Set.of("view_projects","view_department","view_business","view_profit","view_commission").contains(action))continue;
            jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT source.role_id,?,? FROM sys_role_module_action source WHERE source.module_id=? AND source.action_code='manage' AND NOT EXISTS(SELECT 1 FROM sys_role_module_action target WHERE target.role_id=source.role_id AND target.module_id=? AND target.action_code=?)",module,action,module,module,action);
        }
        int sort = 0;
        for (var entry : ProjectSpacePermissions.VIEWS.entrySet()) {
            jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,action_sort,status) SELECT 341802,?,?,?,?, '0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341802 AND action_code=?)",
                    entry.getKey(), entry.getValue(), "module:341802:" + entry.getKey(), sort++, entry.getKey());
        }
        // Existing personal/department entry points already expose these basic project sections.
        for (String action : java.util.List.of("view_space", "view_handover", "view_jobs", "view_monthly", "view_files", "view_members"))
            jdbc.update("""
                    INSERT INTO sys_role_module_action(role_id,module_id,action_code)
                    SELECT DISTINCT source.role_id,341802,? FROM sys_role_module source
                    WHERE source.module_id IN (341207,341804,341306,341802,341808,341112,341304,341805,341208,341307,341803)
                    AND NOT EXISTS(SELECT 1 FROM sys_role_module_action target WHERE target.role_id=source.role_id AND target.module_id=341802 AND target.action_code=?)
                    """, action, action);
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,status) SELECT 341302,'followup','登记候选人沟通与跟进','module:341302:followup','0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341302 AND action_code='followup')");
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,status) SELECT 341802,'workforce_export','导出项目员工名单','module:341802:workforce_export','0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341802 AND action_code='workforce_export')");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT source.role_id,341802,'workforce_export' FROM sys_role_module_action source WHERE source.module_id=341802 AND source.action_code IN ('workforce','manage') AND NOT EXISTS(SELECT 1 FROM sys_role_module_action target WHERE target.role_id=source.role_id AND target.module_id=341802 AND target.action_code='workforce_export') GROUP BY source.role_id");
        jdbc.update("""
                INSERT INTO sys_role_module_action(role_id,module_id,action_code)
                SELECT source.role_id,341302,'followup' FROM sys_role_module_action source
                WHERE source.module_id=341302 AND source.action_code='contact'
                AND NOT EXISTS(SELECT 1 FROM sys_role_module_action target WHERE target.role_id=source.role_id AND target.module_id=341302 AND target.action_code='followup')
                """);
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)", KEY);
    }
}
