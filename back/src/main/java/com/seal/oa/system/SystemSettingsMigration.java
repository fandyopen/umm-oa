package com.seal.oa.system;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component @Order(80)
public class SystemSettingsMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public SystemSettingsMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override @Transactional public void run(ApplicationArguments args){
        jdbc.update("INSERT INTO sys_config(config_name,config_key,config_value,config_type) SELECT '系统设置版本',?,'0','Y' WHERE NOT EXISTS(SELECT 1 FROM sys_config WHERE config_key=?)",SystemSettingsService.REVISION_KEY,SystemSettingsService.REVISION_KEY);
        String key="grouped_system_settings_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        jdbc.update("UPDATE sys_module SET module_name='系统设置',has_flow=0,no_cache=1,status='0',hidden=0 WHERE module_id=340315 AND component='system/config/index'");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
}
