package com.seal.oa.workflow;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Clean editable configuration only; running request/instance snapshots and historical messages are preserved. */
@Component @Order(36)
public class BusinessReminderSimplificationMigration implements ApplicationRunner {
    public static final String KEY="business_reminder_explicit_recipients_v2";
    private final JdbcTemplate jdbc;private final ObjectMapper json;private final BusinessReminderService reminders;
    public BusinessReminderSimplificationMigration(JdbcTemplate jdbc,ObjectMapper json,BusinessReminderService reminders){this.jdbc=jdbc;this.json=json;this.reminders=reminders;}
    @Override @Transactional public void run(ApplicationArguments args)throws Exception{
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,KEY)>0)return;
        for(var row:jdbc.queryForList("SELECT tenant_id,event_key,recipient_json FROM oa_business_reminder_config FOR UPDATE")){
            long tenant=((Number)row.get("tenant_id")).longValue();var before=object(row.get("recipient_json"));var after=reminders.editableConfiguration(before,tenant);
            if(!before.equals(after))jdbc.update("UPDATE oa_business_reminder_config SET recipient_json=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE tenant_id=? AND event_key=?",json.writeValueAsString(after),tenant,row.get("event_key"));
        }
        var catalogs=new LinkedHashSet<String>();
        for(var row:jdbc.queryForList("SELECT id,tenant_id,process_data FROM oa_process_design FOR UPDATE")){
            long tenant=((Number)row.get("tenant_id")).longValue();var before=object(row.get("process_data"));var after=reminders.editableProcess(before,tenant);
            if(!before.equals(after)){jdbc.update("UPDATE oa_process_design SET process_data=?,update_time=CURRENT_TIMESTAMP WHERE id=? AND tenant_id=?",json.writeValueAsString(after),row.get("id"),tenant);catalogs.add(String.valueOf(row.get("id")));}
        }
        for(var row:jdbc.queryForList("SELECT id,tenant_id,draft_data FROM oa_workflow_catalog WHERE draft_data IS NOT NULL FOR UPDATE")){
            long tenant=((Number)row.get("tenant_id")).longValue();var before=object(row.get("draft_data"));var after=reminders.editableProcess(before,tenant);
            if(!before.equals(after)){jdbc.update("UPDATE oa_workflow_catalog SET draft_data=? WHERE id=? AND tenant_id=?",json.writeValueAsString(after),row.get("id"),tenant);catalogs.add(String.valueOf(row.get("id")));}
        }
        for(String catalog:catalogs)jdbc.update("UPDATE oa_workflow_catalog SET revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",catalog);
        for(var row:jdbc.queryForList("SELECT id,tenant_id,payload_json FROM biz_record WHERE module='lowcode:button-flow-draft' FOR UPDATE")){
            long tenant=((Number)row.get("tenant_id")).longValue();var before=object(row.get("payload_json"));var after=new LinkedHashMap<>(before);
            if(before.get("processData") instanceof Map<?,?>)after.put("processData",reminders.editableProcess(object(before.get("processData")),tenant));
            if(!before.equals(after))jdbc.update("UPDATE biz_record SET payload_json=?,update_time=CURRENT_TIMESTAMP WHERE id=? AND tenant_id=?",json.writeValueAsString(after),row.get("id"),tenant);
        }
        for(var row:jdbc.queryForList("SELECT id,tenant_id,process_data FROM oa_form_definition FOR UPDATE")){
            long tenant=((Number)row.get("tenant_id")).longValue();var before=object(row.get("process_data"));var after=reminders.editableProcess(before,tenant);
            if(!before.equals(after))jdbc.update("UPDATE oa_form_definition SET process_data=?,update_time=CURRENT_TIMESTAMP WHERE id=? AND tenant_id=?",json.writeValueAsString(after),row.get("id"),tenant);
        }
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",KEY);
    }
    private Map<String,Object> object(Object value)throws Exception{
        if(value instanceof Map<?,?> raw){var result=new LinkedHashMap<String,Object>();raw.forEach((k,v)->result.put(String.valueOf(k),v));return result;}
        if(value==null||value.toString().isBlank()||"null".equals(value.toString()))return new LinkedHashMap<>();
        return json.readValue(value.toString(),new TypeReference<LinkedHashMap<String,Object>>(){});
    }
}
