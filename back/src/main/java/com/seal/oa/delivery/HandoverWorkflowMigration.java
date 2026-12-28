package com.seal.oa.delivery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.lowcode.ModuleFlowBindingService;
import com.seal.oa.common.ApiException;
import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.*;

/** New requests use the standalone module; existing request snapshots remain unchanged. */
@Component @Order(26)
public class HandoverWorkflowMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;private final ObjectMapper json;private final ModuleFlowBindingService bindings;
    public HandoverWorkflowMigration(JdbcTemplate jdbc,ObjectMapper json,ModuleFlowBindingService bindings){this.jdbc=jdbc;this.json=json;this.bindings=bindings;}
    @Override public void run(ApplicationArguments args)throws Exception{
        try(var c=jdbc.getDataSource().getConnection()){
            String schema=c.getMetaData().getDatabaseProductName().equals("MySQL")?c.getCatalog():c.getSchema();
            for(var col:Map.of("operator_user_id","BIGINT","manager_approver_id","BIGINT","handler_user_id","BIGINT","handling_note","VARCHAR(4000)").entrySet())
                if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_project_handover' AND LOWER(column_name)=?",Integer.class,schema,col.getKey())==0)jdbc.execute("ALTER TABLE oa_project_handover ADD COLUMN "+col.getKey()+" "+col.getValue());
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_process_task' AND LOWER(column_name)='task_kind'",Integer.class,schema)==0)jdbc.execute("ALTER TABLE oa_process_task ADD COLUMN task_kind VARCHAR(24) NOT NULL DEFAULT 'approval'");
        }
        String key="standalone_handover_workflow_v2";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        var own=bindings.boundDesign(1,341807,"submit");
        if(own.isEmpty()){
            var previous=bindings.boundDesign(1,341802,"handover_submit");
            if(!previous.isEmpty()){
                var definition=json.readValue(String.valueOf(previous.get("process_data")),LinkedHashMap.class);
                var normalized=upgradeDefinition(definition);
                String id="handover-"+UUID.randomUUID();
                jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status,create_by,update_time) SELECT ?,tenant_id,1,341807,'项目交接',?,'published','handover-migration',CURRENT_TIMESTAMP FROM sys_module WHERE module_id=341807",id,json.writeValueAsString(normalized));
                bindings.saveBinding(1,341807,"submit",id,true,"handover-migration");
                jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341807 AND action_code='submit'");
            }
        }
        jdbc.update("UPDATE sys_module_action SET action_name='提交项目交接',handler_key='delivery.handover.submit' WHERE module_id=341807 AND action_code='submit'");
        jdbc.update("UPDATE sys_module_action SET status='2',flow_design_enabled=0 WHERE module_id=341802 AND action_code IN ('handover_save','handover_submit','handover_confirm')");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
    public static Map<String,Object> upgradeDefinition(Map<String,Object> definition){
        var nodes=new ArrayList<Map<String,Object>>();
        Object raw=definition.get("nodes");if(raw instanceof List<?> values)for(Object value:values)if(value instanceof Map<?,?> m){var copy=new LinkedHashMap<String,Object>();m.forEach((k,v)->copy.put(String.valueOf(k),v));nodes.add(copy);}
        var approvals=nodes.stream().filter(n->"approval".equals(n.get("type"))).toList();
        // Preserve custom standalone flows; only enrich the legacy two-approval chain.
        if(approvals.size()>=2&&nodes.stream().noneMatch(n->"handling".equals(n.get("type")))){
            var first=approvals.get(0);first.put("editableFields",List.of("projectOperatorUserId"));
            var last=approvals.get(approvals.size()-1);last.put("editableFields",List.of("handlerUserId"));last.put("rejectTo","handover_handling");
            nodes.add(nodes.indexOf(first)+1,new LinkedHashMap<>(Map.of("id","handover_handling","type","handling","name","项目人员办理并提交","assigneeField","projectOperatorUserId","rejectTo",first.get("id"))));
            int end=nodes.size();for(int i=0;i<nodes.size();i++)if("end".equals(nodes.get(i).get("type"))){end=i;break;}
            nodes.add(end,new LinkedHashMap<>(Map.of("id","handover_notice","type","notify","name","通知办事人员与销售","recipientFields",List.of("handlerUserId","salesUserId"))));
        }
        var edges=new ArrayList<Map<String,Object>>();for(int i=0;i<nodes.size()-1;i++)edges.add(Map.of("source",nodes.get(i).get("id"),"target",nodes.get(i+1).get("id")));
        return new LinkedHashMap<>(Map.of("nodes",nodes,"edges",edges));
    }
    public static void validateDefinition(Map<String,Object> definition){
        if (com.seal.oa.workflow.WorkflowHandlingForm.startEndOnly(definition)) return;
        if(!(definition.get("nodes") instanceof List<?> raw)||raw.size()<6||raw.size()>100)throw new ApiException(400,"交接流程须包含项目经理审批、项目人员办理、中后台审批及结果提醒");
        var nodes=new ArrayList<Map<?,?>>();for(var n:raw){if(!(n instanceof Map<?,?> m))throw new ApiException(400,"流程节点无效");nodes.add(m);}
        if(!"start".equals(nodes.get(0).get("type"))||!"end".equals(nodes.get(nodes.size()-1).get("type")))throw new ApiException(400,"交接流程须以发起节点开始、结束节点收尾");
        int handling=-1;var ids=new HashSet<String>();
        for(int i=0;i<nodes.size();i++){var n=nodes.get(i);String id=String.valueOf(n.get("id"));if(id.isBlank()||"null".equals(id)||!ids.add(id)||!Set.of("start","end","approval","handling","notify").contains(n.get("type")))throw new ApiException(400,"交接流程节点类型或标识无效");if("handling".equals(n.get("type"))){if(handling>=0)throw new ApiException(400,"项目交接仅允许一个办理节点");handling=i;}}
        if(handling<2||handling>=nodes.size()-3||!"projectOperatorUserId".equals(nodes.get(handling).get("assigneeField")))throw new ApiException(400,"请在项目经理与中后台审批之间设置项目承办人员办理节点");
        var first=nodes.get(1);if(!"approval".equals(first.get("type"))||!List.of("projectOperatorUserId").equals(first.get("editableFields")))throw new ApiException(400,"首个审批节点须指定项目承办人员");
        boolean reviewed=false,notified=false;
        for(int i=1;i<nodes.size()-1;i++){var n=nodes.get(i);if("approval".equals(n.get("type"))){if(n.get("approver")==null||String.valueOf(n.get("approver")).isBlank())throw new ApiException(400,"请为审批节点选择审批角色");if(i>handling){reviewed=true;if(!List.of("handlerUserId").equals(n.get("editableFields")))throw new ApiException(400,"中后台审批节点须指定最终办事人员");}}
            if("notify".equals(n.get("type"))){if(i<handling||!reviewed)throw new ApiException(400,"结果提醒须在中后台审批之后");if(!(n.get("recipientFields") instanceof List<?> fields)||!fields.containsAll(List.of("handlerUserId","salesUserId")))throw new ApiException(400,"结果提醒须包含最终办事人员和对应销售人员");notified=true;}
            if(n.get("rejectTo")!=null&&!String.valueOf(n.get("rejectTo")).isBlank()&&!ids.contains(String.valueOf(n.get("rejectTo"))))throw new ApiException(400,"退回目标节点不存在");
        }
        if(!reviewed||!notified)throw new ApiException(400,"请配置中后台审批和最终结果提醒");
    }
}
