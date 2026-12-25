package com.seal.oa.delivery;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component @Order(51)
public class ProjectSpaceOperationNotificationMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public ProjectSpaceOperationNotificationMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override @Transactional public void run(ApplicationArguments args){
        String key="project_space_operation_notifications_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        for(String action:ProjectSpaceOperationNotifications.ACTIONS)
            jdbc.update("UPDATE sys_module_action SET handler_key=?,action_description=? WHERE module_id=341802 AND action_code=? AND (handler_key IS NULL OR TRIM(handler_key)='')",ProjectSpaceOperationNotifications.HANDLER,"在原业务表单提交，支持配置仅提醒流程，不生成审批或办理待办",action);
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
}
