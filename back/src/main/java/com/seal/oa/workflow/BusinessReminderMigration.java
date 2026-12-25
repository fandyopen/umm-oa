package com.seal.oa.workflow;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component @Order(35)
public class BusinessReminderMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public BusinessReminderMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args){
        jdbc.execute("CREATE TABLE IF NOT EXISTS oa_business_reminder_config (tenant_id BIGINT NOT NULL,event_key VARCHAR(80) NOT NULL,enabled INT NOT NULL DEFAULT 1,recipient_json TEXT NOT NULL,revision BIGINT NOT NULL DEFAULT 0,update_by BIGINT,update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,PRIMARY KEY(tenant_id,event_key))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS oa_business_notice (id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT NOT NULL,user_id BIGINT NOT NULL,event_token VARCHAR(64) NOT NULL,source_type VARCHAR(80) NOT NULL,source_id BIGINT NOT NULL,title VARCHAR(200) NOT NULL,content TEXT,link_json TEXT,create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,UNIQUE(tenant_id,event_token,user_id))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS oa_business_notice_issue (id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT NOT NULL,event_token VARCHAR(64) NOT NULL,source_type VARCHAR(80) NOT NULL,message VARCHAR(500) NOT NULL,create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        for(long tenant:jdbc.queryForList("SELECT DISTINCT tenant_id FROM sys_module",Long.class))
            for(var event:BusinessReminderService.EVENTS.entrySet())
                jdbc.update("INSERT INTO oa_business_reminder_config(tenant_id,event_key,enabled,recipient_json) SELECT ?,?,1,? WHERE NOT EXISTS(SELECT 1 FROM oa_business_reminder_config WHERE tenant_id=? AND event_key=?)",tenant,event.getKey(),"{\"recipientFields\":[\""+event.getValue()+"\"],\"userIds\":[],\"roleIds\":[]}",tenant,event.getKey());
    }
}
