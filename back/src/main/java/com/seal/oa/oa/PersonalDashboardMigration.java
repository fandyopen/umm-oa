package com.seal.oa.oa;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Install independent, read-only personal pages without granting existing roles new financial access. */
@Component
@Order(9)
public class PersonalDashboardMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public PersonalDashboardMigration(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override @Transactional
    public void run(ApplicationArguments args) {
        String key = "personal_project_dashboards_v1";
        if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?", Integer.class, key) > 0) return;
        page(341207, 340310, "CrmMyDashboard", "my-dashboard", "eos/crm/myDashboard/index", "crm:mydashboard:list");
        page(341804, 341800, "DeliveryMyDashboard", "my-dashboard", "eos/delivery/myDashboard/index", "delivery:mydashboard:list");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)", key);
    }

    private void page(long id, long parent, String route, String path, String component, String permission) {
        jdbc.update("""
                INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status)
                SELECT ?,tenant_id,?,'我的看板',?,?,?,'iconfont-chengbenfenxi-',0,0,?,0,1,'0' FROM sys_module
                WHERE module_id=? AND NOT EXISTS(SELECT 1 FROM sys_module existing WHERE existing.module_id=?)
                """, id, parent, route, path, component, permission, parent, id);
    }
}
