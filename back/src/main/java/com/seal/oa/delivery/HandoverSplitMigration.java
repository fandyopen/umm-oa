package com.seal.oa.delivery;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.lowcode.ModuleFlowBindingService;
import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Component @Order(27)
public class HandoverSplitMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;private final ObjectMapper json;private final ModuleFlowBindingService bindings;
    public HandoverSplitMigration(JdbcTemplate jdbc,ObjectMapper json,ModuleFlowBindingService bindings){this.jdbc=jdbc;this.json=json;this.bindings=bindings;}
    @Override @Transactional public void run(ApplicationArguments args)throws Exception{
        try(var c=jdbc.getDataSource().getConnection()){
            String schema=c.getMetaData().getDatabaseProductName().equals("MySQL")?c.getCatalog():c.getSchema();
            for(String column:List.of("review_request_id","assignment_request_id"))if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_project_handover' AND LOWER(column_name)=?",Integer.class,schema,column)==0)jdbc.execute("ALTER TABLE oa_project_handover ADD COLUMN "+column+" BIGINT");
        }
        String key="handover_separate_review_and_assignment_v4";if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        var previous=bindings.boundDesign(1,341807,"submit");String manager="project_manager",backoffice="backoffice",firstId="manager_review";
        if(!previous.isEmpty()){
            var approvals=HandoverSplitDefinition.nodes(object(previous.get("process_data"))).stream().filter(n->"approval".equals(n.get("type"))).toList();
            if(!approvals.isEmpty()){manager=String.valueOf(approvals.get(0).get("approver"));firstId=String.valueOf(approvals.get(0).get("id"));backoffice=String.valueOf(approvals.get(approvals.size()-1).get("approver"));}
        }
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status,flow_design_enabled) SELECT 341807,'assign','分配项目负责人','delivery:handover:assign','delivery.handover.assign',0,'0',1 WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341807 AND action_code='assign')");
        jdbc.update("UPDATE sys_module_action SET action_name='提交交接审批',handler_key='delivery.handover.review',flow_design_enabled=1 WHERE module_id=341807 AND action_code='submit'");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT a.role_id,341807,'assign' FROM sys_role_module_action a WHERE a.module_id=341807 AND a.action_code IN ('submit','edit') AND NOT EXISTS(SELECT 1 FROM sys_role_module_action x WHERE x.role_id=a.role_id AND x.module_id=341807 AND x.action_code='assign')");
        publish("submit","项目交接",HandoverSplitDefinition.review(manager,firstId));publish("assign","项目分配与办理",HandoverSplitDefinition.assignment(backoffice));
        // Untouched submissions can adopt the corrected first flow; partly handled history keeps its original semantics.
        for(var candidate:jdbc.queryForList("SELECT id,process_task_id,process_instance_id FROM oa_workflow_request WHERE handler_key='delivery.handover.submit' AND status='running'")){
            var tasks=jdbc.queryForList("SELECT id,status FROM oa_process_task WHERE id=? AND instance_id=? FOR UPDATE",candidate.get("process_task_id"),candidate.get("process_instance_id"));
            if(tasks.isEmpty()||!"todo".equals(tasks.get(0).get("status"))||jdbc.queryForObject("SELECT COUNT(*) FROM oa_process_task WHERE instance_id=? AND status='done'",Integer.class,candidate.get("process_instance_id"))>0)continue;
            var records=jdbc.queryForList("SELECT payload_json,status FROM oa_workflow_request WHERE id=? FOR UPDATE",candidate.get("id"));if(records.isEmpty()||!"running".equals(records.get(0).get("status")))continue;
            var payload=object(records.get(0).get("payload_json"));var frozen=object(payload.get("_workflowDefinition"));var approvals=HandoverSplitDefinition.nodes(object(frozen.get("processData"))).stream().filter(n->"approval".equals(n.get("type"))).toList();
            if(approvals.isEmpty()||!String.valueOf(candidate.get("process_task_id")).contains("::"+approvals.get(0).get("id")+"::"))continue;
            var ownReview=HandoverSplitDefinition.review(String.valueOf(approvals.get(0).get("approver")),String.valueOf(approvals.get(0).get("id")));payload.put("_handoverPreviousWorkflow",frozen);var replacement=new LinkedHashMap<>(frozen);replacement.put("processData",ownReview);payload.put("_workflowDefinition",replacement);payload.put("handoverPhase","review");
            jdbc.update("UPDATE oa_workflow_request SET handler_key='delivery.handover.review',payload_json=?,process_task_name='项目经理审批',update_time=CURRENT_TIMESTAMP WHERE id=?",json.writeValueAsString(payload),candidate.get("id"));
            jdbc.update("UPDATE oa_process_task SET task_name='项目经理审批',task_kind='approval' WHERE id=?",candidate.get("process_task_id"));
            jdbc.update("UPDATE oa_project_handover SET review_request_id=?,revision=revision+1 WHERE workflow_request_id=?",candidate.get("id"),candidate.get("id"));
        }
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
    private void publish(String action,String name,Map<String,Object> definition)throws Exception{
        HandoverSplitDefinition.validate(definition,action);String id="handover-"+action+"-"+UUID.randomUUID();
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status,create_by) SELECT ?,tenant_id,1,341807,?,?,'published','handover-split-migration' FROM sys_module WHERE module_id=341807",id,name,json.writeValueAsString(definition));bindings.saveBinding(1,341807,action,id,true,"handover-split-migration");
    }
    private Map<String,Object> object(Object value)throws Exception{if(value instanceof Map<?,?> m){var copy=new LinkedHashMap<String,Object>();m.forEach((k,v)->copy.put(String.valueOf(k),v));return copy;}return value==null?new LinkedHashMap<>():json.readValue(String.valueOf(value),new TypeReference<LinkedHashMap<String,Object>>(){});}
}
