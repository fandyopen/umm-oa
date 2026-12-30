package com.seal.oa.workflow;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.system.DepartmentMemberOptions;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.ApiException;
import com.seal.oa.system.MemberIdentity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
public class WorkflowHandlingService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public WorkflowHandlingService(JdbcTemplate jdbc,ObjectMapper json) {this.jdbc=jdbc;this.json=json;}

    private Map<String,Object> pendingNode(Map<String,Object> row,boolean launch) {
        boolean handling = "handling".equals(row.get("task_kind"));
        var node = new LinkedHashMap<String,Object>();
        node.put("status",handling ? "handling" : "approving");
        node.put("label",handling ? (launch ? "项目办理中" : "待办理") : (launch ? "项目待审批" : "待审批"));
        node.put("taskName",Objects.toString(row.get("task_name"),""));
        node.put("assigneeName",Objects.toString(row.get("assignee_name"),""));
        if (handling) {
            String[] parts = Objects.toString(row.get("task_id"),"").split("::");
            var definition = object(object(row.get("payload_json")).get("_workflowDefinition"));
            if (parts.length >= 3 && object(definition.get("processData")).get("nodes") instanceof List<?> nodes)
                node.put("assignExecutor",nodes.stream().map(this::object).anyMatch(n ->
                        parts[2].equals(n.get("id")) && WorkflowHandlingForm.assignsExecutor(n)));
        }
        return node;
    }

    private Map<String,Object> executionProgress(Map<String,Object> todo,String label) {
        var result=new LinkedHashMap<String,Object>();
        result.put("status","pending");
        result.put("label",label);
        result.put("taskName","执行办理");
        result.put("assigneeName",Objects.toString(todo.get("nick_name"),""));
        if (AuthContext.get()!=null && number(todo.get("user_id"))==AuthContext.userId())
            result.put("executionTodoId",todo.get("id"));
        return result;
    }

    public Map<String,Object> projectProgress(long project,long tenant) {
        var launches=jdbc.queryForList("""
                SELECT p.status AS project_status,p.launch_status,w.process_instance_id,t.task_kind,t.task_name,t.assignee_name,
                       t.id AS task_id,CASE WHEN w.status='running' AND t.task_kind='handling' THEN w.payload_json END AS payload_json
                FROM oa_delivery_project p LEFT JOIN oa_workflow_request w ON w.id=p.launch_request_id AND w.tenant_id=p.tenant_id
                LEFT JOIN oa_process_task t ON t.id=w.process_task_id AND t.instance_id=w.process_instance_id
                WHERE p.id=? AND p.tenant_id=?
                """,project,tenant);
        if(!launches.isEmpty()){
            var launch=launches.get(0);String state=String.valueOf(launch.get("launch_status"));
            if("running".equals(state))return pendingNode(launch,true);
            if("rejected".equals(state))return Map.of("status","rejected","label","项目办理已退回");
            if("withdrawn".equals(state))return Map.of("status","withdrawn","label","项目办理已撤回");
            if("approved".equals(state)){
                var executions=jdbc.queryForList("""
                        SELECT td.id,td.user_id,td.status,u.nick_name FROM oa_todo td LEFT JOIN sys_user u ON u.user_id=td.user_id AND u.tenant_id=td.tenant_id
                        WHERE td.tenant_id=? AND td.business_type='workflowExecution' AND td.task_id=? ORDER BY td.id DESC LIMIT 1
                        """,tenant,"workflow-execution:"+launch.get("process_instance_id"));
                if (!executions.isEmpty()) {
                    var todo=executions.get(0);
                    if ("todo".equals(todo.get("status"))) return executionProgress(todo,"项目待执行");
                    if ("cancelled".equals(todo.get("status"))) return Map.of("status","cancelled","label","执行已取消");
                }
                return Map.of("status","done","label","项目办理完成");
            }
        }
        var assignments=jdbc.queryForList("""
                SELECT e.payload_json FROM oa_delivery_project_event e JOIN oa_delivery_project p ON p.id=e.project_id
                WHERE e.project_id=? AND p.tenant_id=? AND e.event_type='executor_assign'
                ORDER BY e.create_time DESC,e.id DESC LIMIT 1
                """,project,tenant);
        if(!assignments.isEmpty()) {
            String instance=String.valueOf(object(assignments.get(0).get("payload_json")).getOrDefault("instanceId",""));
            var tasks=jdbc.queryForList("""
                    SELECT td.id,td.user_id,td.status,u.nick_name FROM oa_todo td JOIN oa_delivery_project p ON p.id=? AND p.tenant_id=td.tenant_id
                    LEFT JOIN sys_user u ON u.user_id=td.user_id AND u.tenant_id=td.tenant_id
                    WHERE td.tenant_id=? AND td.user_id=p.handler_user_id AND td.business_type='workflowExecution'
                      AND td.task_id=? ORDER BY td.id DESC LIMIT 1
                    """,project,tenant,"workflow-execution:"+instance);
            if(!tasks.isEmpty())return switch(String.valueOf(tasks.get(0).get("status"))) {
                case "done" -> Map.of("status","done","label","本次办理完成");
                case "todo" -> executionProgress(tasks.get(0),"本次待执行");
                default -> Map.of("status","cancelled","label","执行已取消");
            };
        }
        var flows=jdbc.queryForList("""
                SELECT w.status,t.task_kind,t.task_name,t.assignee_name,t.id AS task_id,
                       CASE WHEN w.status='running' AND t.task_kind='handling' THEN w.payload_json END AS payload_json
                FROM oa_delivery_project p
                JOIN oa_workflow_request w ON w.id=p.workflow_request_id AND w.tenant_id=p.tenant_id
                LEFT JOIN oa_process_task t ON t.id=w.process_task_id AND t.instance_id=w.process_instance_id
                WHERE p.id=? AND p.tenant_id=? AND w.handler_key IN ('delivery.project.add','delivery.project.assign_manager')
                """,project,tenant);
        if(flows.isEmpty())return launches.isEmpty()||"draft".equals(launches.get(0).get("project_status"))?Map.of():Map.of("status","pending_submit","label","待提交项目办理");
        var flow=flows.get(0);
        if("running".equals(flow.get("status")))return pendingNode(flow,false);
        if(!launches.isEmpty()&&"pending".equals(launches.get(0).get("launch_status")))return Map.of("status","pending_submit","label","待提交项目办理");
        if(Set.of("approved","completed").contains(String.valueOf(flow.get("status"))))return Map.of("status","flow_completed","label","流程已完成");
        return Map.of();
    }

    public List<Map<String,Object>> executors(long tenant) {
        return DepartmentMemberOptions.paths(jdbc,tenant,com.seal.oa.common.JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT u.user_id AS id,u.nick_name AS name,u.phonenumber AS phone,u.dept_id,d.dept_name
                FROM sys_user u LEFT JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id
                LEFT JOIN oa_hr_employee e ON e.user_id=u.user_id
                WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0'
                  AND (e.employment_status IS NULL OR e.employment_status<>'departed') AND
                """+MemberIdentity.internalCondition("u")+" ORDER BY u.nick_name,u.user_id",tenant)));
    }

    public Map<String,Object> requireExecutor(Object raw,long tenant) {
        long id=number(raw);
        if(id<=0)throw new ApiException(400,"请选择执行人");
        return executors(tenant).stream().filter(u->number(u.get("id"))==id).findFirst()
                .orElseThrow(()->new ApiException(400,"执行人须为本公司在职内部成员，请重新选择"));
    }

    public void completed(String instanceId) {
        var instances=jdbc.queryForList("SELECT * FROM oa_process_instance WHERE id=? AND status='approved'",instanceId);
        if(instances.isEmpty())return;
        var instance=instances.get(0);long tenant=number(instance.get("tenant_id"));
        long executor=0;
        for(var task:jdbc.queryForList("SELECT handling_data_json FROM oa_process_task WHERE instance_id=? AND task_kind='handling' AND status='done' ORDER BY complete_time DESC,id DESC",instanceId)) {
            executor=number(object(task.get("handling_data_json")).get("_executorUserId"));if(executor>0)break;
        }
        if(executor==0)return;
        var person=requireExecutor(executor,tenant);
        Map<String,Object> request=Map.of(),payload=Map.of();
        long project=0,handover=0;
        if("workflowAction".equals(instance.get("business_type"))) {
            var requests=jdbc.queryForList("SELECT * FROM oa_workflow_request WHERE id=? AND tenant_id=?",instance.get("business_id"),tenant);
            if(requests.isEmpty())throw new ApiException(409,"办理对应的申请不存在");
            request=requests.get(0);payload=object(request.get("payload_json"));
            if(number(request.get("module_id"))==341802) {project=number(payload.get("projectId"));handover=number(payload.get("handoverId"));}
            if(number(request.get("module_id"))==341807)handover=number(payload.get("handoverId"));
            if(handover>0) {
                var rows=jdbc.queryForList("SELECT project_id FROM oa_project_handover WHERE id=? AND tenant_id=? AND workflow_request_id=?",handover,tenant,request.get("id"));
                if(!rows.isEmpty()) {
                    jdbc.update("UPDATE oa_project_handover SET handler_user_id=? WHERE id=? AND tenant_id=?",executor,handover,tenant);
                    if(project==0)project=number(rows.get(0).get("project_id"));
                }
            }
        }
        boolean projectAssignment=Set.of("delivery.project.add","delivery.project.launch_submit","delivery.project.assign_manager","delivery.handover.review","delivery.space.handover").contains(String.valueOf(request.get("handler_key")));
        if(project>0 && projectAssignment) {
            if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE id=? AND tenant_id=?",Integer.class,project,tenant)!=1)
                throw new ApiException(409,"执行人对应项目不存在");
            for(var previous:jdbc.queryForList("SELECT payload_json FROM oa_delivery_project_event WHERE project_id=? AND event_type='executor_assign' ORDER BY id DESC LIMIT 1",project)) {
                String previousInstance=String.valueOf(object(previous.get("payload_json")).getOrDefault("instanceId",""));
                if(!previousInstance.equals(instanceId))jdbc.update("UPDATE oa_todo SET status='cancelled' WHERE tenant_id=? AND business_type='workflowExecution' AND task_id=? AND status='todo'",tenant,"workflow-execution:"+previousInstance);
            }
            jdbc.update("UPDATE oa_delivery_project SET handler_user_id=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=? AND tenant_id=?",executor,project,tenant);
            jdbc.update("INSERT INTO oa_delivery_project_event(project_id,event_type,content,payload_json,operator_id) VALUES(?,'executor_assign',?,?,?)",project,"指定执行人："+person.get("name"),encode(Map.of("handlerUserId",executor,"instanceId",instanceId)),instance.get("starter_id"));
        }
        // These executors already produce the business's own actionable task.
        if(Set.of("delivery.project.service_followup","delivery.space.handover").contains(String.valueOf(request.get("handler_key"))))return;
        String title="业务待执行："+String.valueOf(payload.getOrDefault("title",instance.get("process_key")));
        String key="workflow-execution:"+instanceId;
        jdbc.update("""
                INSERT INTO oa_todo(tenant_id,user_id,title,business_type,business_id,task_id,status)
                SELECT ?,?,?,'workflowExecution',?,?,'todo'
                WHERE NOT EXISTS(SELECT 1 FROM oa_todo WHERE tenant_id=? AND task_id=? AND user_id=?)
                """,tenant,executor,title.substring(0,Math.min(200,title.length())),instance.get("business_id"),key,tenant,key,executor);
    }

    private long number(Object raw) {try{return Long.parseLong(String.valueOf(raw));}catch(Exception ignored){return 0;}}
    private Map<String,Object> object(Object raw) {try {if(raw instanceof Map<?,?> m){var out=new LinkedHashMap<String,Object>();m.forEach((k,v)->out.put(String.valueOf(k),v));return out;}return raw==null?new LinkedHashMap<>():json.readValue(String.valueOf(raw),LinkedHashMap.class);}catch(Exception e){throw new ApiException(409,"办理记录格式异常，请联系管理员");}}
    private String encode(Object value) {try{return json.writeValueAsString(value);}catch(Exception e){throw new ApiException(500,"办理结果保存失败");}}
}
