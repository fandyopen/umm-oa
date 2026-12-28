package com.seal.oa.delivery;

import com.seal.oa.system.ProjectSpacePermissions;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Order(86)
public class ProjectEventNodeMigration implements ApplicationRunner {
    private static final String KEY = "project_space_event_nodes_v1";
    private final JdbcTemplate jdbc;

    public ProjectEventNodeMigration(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?", Integer.class, KEY) > 0) return;
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS oa_project_event_node (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    project_id BIGINT NOT NULL,
                    parent_id BIGINT,
                    node_name VARCHAR(120) NOT NULL,
                    event_at DATETIME NOT NULL,
                    event_type VARCHAR(32) NOT NULL,
                    status VARCHAR(16) NOT NULL,
                    remark VARCHAR(1000) NOT NULL DEFAULT '',
                    revision BIGINT NOT NULL DEFAULT 1,
                    create_by BIGINT NOT NULL,
                    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    update_by BIGINT NOT NULL,
                    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id) ON DELETE CASCADE
                )
                """);
        action("view_events", ProjectSpacePermissions.VIEWS.get("view_events"), 10);
        action("space_events", "维护项目事件节点", 11);
        // Existing readers can see the new project section. Editing requires a separate grant.
        jdbc.update("""
                INSERT INTO sys_role_module_action(role_id,module_id,action_code)
                SELECT a.role_id,341802,'view_events' FROM sys_role_module_action a
                WHERE a.module_id=341802 AND a.action_code='view_space'
                  AND NOT EXISTS(SELECT 1 FROM sys_role_module_action b WHERE b.role_id=a.role_id
                                 AND b.module_id=341802 AND b.action_code='view_events')
                """);
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)", KEY);
    }

    private void action(String code, String name, int sort) {
        jdbc.update("""
                INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,action_sort,status)
                SELECT 341802,?,?,?,?,'0' WHERE NOT EXISTS(
                    SELECT 1 FROM sys_module_action WHERE module_id=341802 AND action_code=?)
                """, code, name, "module:341802:" + code, sort, code);
    }
}
