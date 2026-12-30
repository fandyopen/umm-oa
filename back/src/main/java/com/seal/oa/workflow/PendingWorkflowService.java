package com.seal.oa.workflow;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.system.SystemService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

/** Current handlers for explicit, authorized business records. No per-row queries or public lookup endpoint. */
@Service
public class PendingWorkflowService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final SystemService system;
    public PendingWorkflowService(JdbcTemplate jdbc,ObjectMapper json,SystemService system){this.jdbc=jdbc;this.json=json;this.system=system;}
    private record Target(String kind,Map<String,Object> row,long id){
        @Override public int hashCode(){return 31*kind.hashCode()+System.identityHashCode(row);}
        @Override public boolean equals(Object other){return other instanceof Target t&&kind.equals(t.kind)&&row==t.row;}
    }
    private record Ref(long request,String instance){}
    private static final Map<String,String> TABLES=Map.ofEntries(
        Map.entry("project","oa_delivery_project"),Map.entry("handover","oa_project_handover"),
        Map.entry("record","oa_finance_record"),Map.entry("statement","oa_crm_contract_monthly_settlement"),
        Map.entry("payroll","oa_hr_payroll"),Map.entry("salary","oa_hr_salary"),Map.entry("event","oa_hr_event"),
        Map.entry("commission","oa_commission_batch"),Map.entry("service-form","oa_project_service_form"),
        Map.entry("monthly","oa_project_monthly_fulfillment"),Map.entry("recruit-approval","oa_recruit_approval"),Map.entry("recruit-entry","oa_project_recruit_entry"));

    @SuppressWarnings("unchecked")
    public void enrich(Object body,String... specifications){
        if(!(body instanceof Map<?,?> response))return;
        long tenant=system.requireCurrentUser().tenantId();
        Object payload=response.containsKey("_id")?body:response.containsKey("data")?response.get("data"):body;
        var targets=new ArrayList<Target>();
        for(String spec:specifications){String[] parts=spec.split(":",2);collect(payload,parts.length==1?List.of():List.of(parts[1].split("\\.")),0,parts[0],targets);}
        var groups=new LinkedHashMap<String,List<Target>>();
        for(var target:targets)groups.computeIfAbsent(target.kind(),k->new ArrayList<>()).add(target);
        var refs=new HashMap<Target,Set<Ref>>();
        for(var entry:groups.entrySet())resolve(entry.getKey(),entry.getValue(),tenant,refs);
        var requestIds=new LinkedHashSet<Long>();var instanceIds=new LinkedHashSet<String>();
        refs.values().forEach(set->set.forEach(r->{if(r.request()>0)requestIds.add(r.request());else if(!r.instance().isBlank())instanceIds.add(r.instance());}));
        var instances=new ArrayList<Map<String,Object>>();
        for(var chunk:chunks(requestIds))instances.addAll(rows("SELECT i.id AS instance_id,i.business_id AS request_id,i.business_type,r.action_code FROM oa_process_instance i JOIN oa_workflow_request r ON r.id=i.business_id AND r.tenant_id=i.tenant_id WHERE i.tenant_id=? AND i.business_type='workflowAction' AND i.status='running' AND r.status='running' AND r.id IN ("+marks(chunk.size())+")",args(tenant,chunk)));
        for(var chunk:chunks(instanceIds))instances.addAll(rows("SELECT id AS instance_id,business_id AS request_id,business_type FROM oa_process_instance WHERE tenant_id=? AND status='running' AND id IN ("+marks(chunk.size())+")",args(tenant,chunk)));
        var allIds=new LinkedHashSet<String>();instances.forEach(i->allIds.add(text(i.get("instanceId"))));
        var tasks=new ArrayList<Map<String,Object>>();
        for(var chunk:chunks(allIds))tasks.addAll(rows("SELECT t.id AS task_id,t.instance_id,t.task_name,t.task_kind,t.assignee_id,t.assignee_name,u.nick_name,u.user_id AS found_user,u.dept_id,u.status AS user_status,u.del_flag,d.dept_name FROM oa_process_task t LEFT JOIN sys_user u ON u.user_id=t.assignee_id AND u.tenant_id=? LEFT JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id WHERE t.status='todo' AND t.instance_id IN ("+marks(chunk.size())+") ORDER BY t.create_time,t.id",args(tenant,chunk)));
        var taskIds=new LinkedHashSet<String>();tasks.stream().filter(t->"handling".equals(t.get("taskKind"))).forEach(t->taskIds.add(text(t.get("taskId"))));
        var candidates=new HashMap<String,List<Map<String,Object>>>();
        for(var chunk:chunks(taskIds))for(var c:rows("SELECT DISTINCT td.task_id,td.process_instance_id,u.user_id AS assignee_id,u.user_id AS found_user,u.nick_name,u.dept_id,u.status AS user_status,u.del_flag,d.dept_name FROM oa_todo td JOIN sys_user u ON u.user_id=td.user_id AND u.tenant_id=td.tenant_id LEFT JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id WHERE td.tenant_id=? AND td.status='todo' AND td.task_id IN ("+marks(chunk.size())+") ORDER BY u.user_id",args(tenant,chunk)))candidates.computeIfAbsent(text(c.get("taskId"))+":"+text(c.get("processInstanceId")),k->new ArrayList<>()).add(c);
        var byRequest=new HashMap<Long,List<Map<String,Object>>>();var byInstance=new HashMap<String,List<Map<String,Object>>>();
        for(var instance:instances){
            String id=text(instance.get("instanceId"));var summaries=new ArrayList<Map<String,Object>>();
            for(var task:tasks){if(!id.equals(text(task.get("instanceId"))))continue;
                boolean handling="handling".equals(task.get("taskKind"));var people=handling?candidates.getOrDefault(text(task.get("taskId"))+":"+id,List.of()):List.<Map<String,Object>>of();
                if(people.isEmpty())people=List.of(task);
                var out=new LinkedHashMap<String,Object>();out.put("instanceId",id);out.put("taskId",task.get("taskId"));out.put("taskName",task.get("taskName"));out.put("nodeType",handling?"handling":"approval");
                out.put("actionCode",instance.getOrDefault("actionCode",""));
                out.put("people",people.stream().map(this::person).toList());summaries.add(out);
            }
            if(summaries.isEmpty())summaries.add(Map.of("instanceId",id,"issue","未找到当前处理人，请联系管理员检查流程"));
            byInstance.put(id,summaries);if("workflowAction".equals(instance.get("businessType")))byRequest.computeIfAbsent(number(instance.get("requestId")),k->new ArrayList<>()).addAll(summaries);
        }
        for(var target:targets){
            var summaries=new LinkedHashMap<String,Map<String,Object>>();
            for(var ref:refs.getOrDefault(target,Set.of()))for(var summary:ref.request()>0?byRequest.getOrDefault(ref.request(),List.of()):byInstance.getOrDefault(ref.instance(),List.of()))summaries.put(text(summary.get("instanceId"))+":"+text(summary.get("taskId")),summary);
            var result=new ArrayList<>(summaries.values());if(result.isEmpty()&&expected(target))result.add(Map.of("issue","未找到有效审批任务，请联系管理员检查流程"));
            target.row().put("pendingWorkflows",result);
        }
    }
    private Map<String,Object> person(Map<String,Object> row){
        String name=text(row.get("nickName"));if(name.isBlank())name=text(row.get("assigneeName"));
        String dept=text(row.get("deptName"));if(dept.isBlank())dept=number(row.get("deptId"))==0?"公司直属":"部门信息缺失";
        boolean valid=number(row.get("foundUser"))>0&&"0".equals(text(row.get("userStatus")))&&"0".equals(text(row.get("delFlag")));
        return Map.of("userId",number(row.get("assigneeId")),"name",name.isBlank()?"未指定人员":name,"department",dept,"unavailable",!valid);
    }
    private boolean expected(Target target){
        var row=target.row();String state=text(row.get("status"));
        return switch(target.kind()){
            case "contract"->"pending".equals(state)||Boolean.TRUE.equals(row.get("signingPending"))||Boolean.TRUE.equals(row.get("lifecyclePending"));
            case "project"->"running".equals(row.get("workflowStatus"));
            case "job"->"pending".equals(row.get("demandStatus"))||"running".equals(row.get("serviceWorkflowStatus"));
            case "talent"->number(row.get("pendingApprovalCount"))>0;
            case "recruit-entry"->"running".equals(row.get("onboardingStatus"));
            case "handover"->Set.of("approving","handling","backoffice").contains(state);
            case "request"->"running".equals(state);
            default->"approving".equals(state);
        };
    }
    @SuppressWarnings("unchecked") private void collect(Object value,List<String> path,int index,String kind,List<Target> out){
        if(value instanceof List<?> list){for(Object item:list)collect(item,path,index,kind,out);return;}
        if(!(value instanceof Map<?,?> raw))return;var row=(Map<String,Object>)raw;
        // Page envelopes are containers; payroll details may also have rows but retain their own identity.
        if(!row.containsKey("id")&&!row.containsKey("userId")&&!row.containsKey("_id")&&row.containsKey("rows")&&(index==path.size()||!row.containsKey(path.get(index)))){collect(row.get("rows"),path,index,kind,out);return;}
        if(index<path.size()){collect(row.get(path.get(index)),path,index+1,kind,out);return;}
        long id=number(row.get(kind.equals("lowcode")?"_id":kind.equals("employee")||kind.equals("member")?"userId":"id"));
        if(kind.equals("record")&&!row.containsKey("recordType"))return;
        if(kind.equals("task")&&!text(row.get("instanceId")).isBlank())id=1;
        if(id>0)out.add(new Target(kind,row,id));
    }
    private void resolve(String kind,List<Target> targets,long tenant,Map<Target,Set<Ref>> refs){
        if(kind.equals("task")){for(var target:targets)refs.put(target,Set.of(new Ref(0,text(target.row().get("instanceId")))));return;}
        var ids=new LinkedHashSet<Long>();targets.forEach(t->ids.add(t.id()));var result=new HashMap<Long,Set<Ref>>();
        if(kind.equals("request")){for(long id:ids)add(result,id,id);}
        else if(TABLES.containsKey(kind)){
            String table=TABLES.get(kind),join="",scope="b.tenant_id=?",fields="b.workflow_request_id";
            if(Set.of("salary","event").contains(kind)){join=" JOIN sys_user u ON u.user_id=b.user_id";scope="u.tenant_id=?";}
            if(kind.equals("payroll")){join=" JOIN sys_user u ON u.user_id=b.create_by";scope="u.tenant_id=?";}
            if(kind.equals("service-form")){join=" JOIN oa_delivery_project p ON p.id=b.project_id";scope="p.tenant_id=?";}
            if(kind.equals("recruit-approval")){join=" JOIN oa_workflow_request w ON w.id=b.workflow_request_id";scope="w.tenant_id=?";}
            if(kind.equals("recruit-entry")){join=" JOIN oa_delivery_project p ON p.id=b.project_id";scope="p.tenant_id=?";fields="b.onboarding_request_id AS workflow_request_id";}
            if(kind.equals("record")||kind.equals("statement")){join=" JOIN oa_crm_contract c ON c.id=b.contract_id";scope="c.tenant_id=?";if(kind.equals("record")){join=" JOIN oa_merchant c ON c.id=b.customer_id";}}
            if(kind.equals("handover"))fields+=",b.review_request_id,b.assignment_request_id";
            if(kind.equals("project"))fields+=",b.launch_request_id";
            for(var chunk:chunks(ids))for(var row:rows("SELECT b.id,"+fields+" FROM "+table+" b"+join+" WHERE "+scope+" AND b.id IN ("+marks(chunk.size())+")",args(tenant,chunk)))for(String key:List.of("workflowRequestId","reviewRequestId","assignmentRequestId","launchRequestId"))add(result,number(row.get("id")),number(row.get(key)));
        }else if(kind.equals("contract")){
            for(var chunk:chunks(ids))for(var row:rows("SELECT c.id,c.lifecycle_request_id,v.snapshot_json FROM oa_crm_contract c LEFT JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.version_no WHERE c.tenant_id=? AND c.id IN ("+marks(chunk.size())+")",args(tenant,chunk))){long id=number(row.get("id"));add(result,id,number(row.get("lifecycleRequestId")));var snap=object(row.get("snapshotJson"));add(result,id,number(snap.get("workflowRequestId")));add(result,id,number(snap.get("signWorkflowRequestId")));}
        }else if(Set.of("job","talent","application").contains(kind)){
            String table=kind.equals("job")?"oa_recruit_job":kind.equals("talent")?"oa_recruit_talent":"oa_recruit_application";
            for(var chunk:chunks(ids)){var args=new ArrayList<Object>(List.of(tenant,kind));args.addAll(chunk);args.addAll(chunk);
                for(var row:rows("SELECT b.id,a.workflow_request_id FROM "+table+" b JOIN oa_recruit_approval a ON (a.entity_id=b.id OR a.related_id=b.id) WHERE b.tenant_id=? AND a.entity_type=? AND a.status='pending' AND (a.entity_id IN ("+marks(chunk.size())+") OR a.related_id IN ("+marks(chunk.size())+"))",args.toArray()))if(ids.contains(number(row.get("id"))))add(result,number(row.get("id")),number(row.get("workflowRequestId")));
                if(kind.equals("job"))for(var row:rows("SELECT id,service_workflow_request_id FROM oa_recruit_job WHERE tenant_id=? AND id IN ("+marks(chunk.size())+")",args(tenant,chunk)))add(result,number(row.get("id")),number(row.get("serviceWorkflowRequestId")));
            }
        }else if(kind.equals("customer")||kind.equals("opportunity")){
            long module=kind.equals("customer")?340352:340590;String prefix=kind.equals("customer")?"/project/merchant/":"/project/business/";
            var allowed=new HashSet<Long>();
            for(var chunk:chunks(ids))for(var row:rows("SELECT id FROM "+(kind.equals("customer")?"oa_merchant":"biz_record")+" WHERE tenant_id=? AND id IN ("+marks(chunk.size())+")",args(tenant,chunk)))allowed.add(number(row.get("id")));
            for(var request:rows("SELECT id,config_json,payload_json FROM oa_workflow_request WHERE tenant_id=? AND module_id=? AND status='running' AND handler_key='workflow.business-api'",tenant,module)){
                var config=object(request.get("configJson"));String endpoint=text(config.get("endpoint"));
                // Only the configured API's path identity establishes an association. A customerId in a note is insufficient.
                if(!endpoint.matches("(?:POST|PUT|DELETE|PATCH) "+java.util.regex.Pattern.quote(prefix)+"\\{id(?::[^}]+)?\\}(?:/.*)?"))continue;
                var paths=config.get("pathMapping") instanceof Map<?,?> map?map:Map.of();long id=number(WorkflowApiRegistry.read(object(request.get("payloadJson")),text(paths.get("id"))));
                if(allowed.contains(id))add(result,id,number(request.get("id")));
            }
        }else if(kind.equals("lowcode")){
            for(var chunk:chunks(ids))for(var row:rows("SELECT i.business_id,i.id AS instance_id FROM oa_process_instance i JOIN oa_form_submission s ON s.id=i.business_id WHERE i.tenant_id=? AND i.business_type='lowcode' AND i.status='running' AND s.id IN ("+marks(chunk.size())+")",args(tenant,chunk)))result.computeIfAbsent(number(row.get("businessId")),k->new LinkedHashSet<>()).add(new Ref(0,text(row.get("instanceId"))));
        }else if(kind.equals("employee")||kind.equals("member")){
            // Member actions run before changing the account. Relate only the handler's validated member identifiers.
            for(var row:rows("SELECT id,payload_json FROM oa_workflow_request WHERE tenant_id=? AND status='running' AND handler_key IN ('hr.member.transfer','hr.member.dismiss')",tenant)){var payload=object(row.get("payloadJson"));var users=new LinkedHashSet<Long>();users.add(number(payload.get("userId")));if(payload.get("userIds") instanceof List<?> list)list.forEach(v->users.add(number(v)));for(long id:users)if(ids.contains(id))add(result,id,number(row.get("id")));}
            if(kind.equals("employee")){
                long viewer=system.requireCurrentUser().userId();
                boolean salaryVisible=system.hasModuleAction(viewer,341002,"salary_view")||system.hasModuleAction(viewer,341002,"salary_manage")||system.hasModuleAction(viewer,341002,"salary_submit")||system.hasModuleAction(viewer,341002,"approve");
                for(var chunk:chunks(ids))for(String table:salaryVisible?List.of("oa_hr_salary","oa_hr_event"):List.of("oa_hr_event"))for(var row:rows("SELECT b.user_id,b.workflow_request_id FROM "+table+" b JOIN sys_user u ON u.user_id=b.user_id WHERE u.tenant_id=? AND b.status='approving' AND b.user_id IN ("+marks(chunk.size())+")",args(tenant,chunk)))add(result,number(row.get("userId")),number(row.get("workflowRequestId")));
            }
        }else throw new IllegalArgumentException("Unknown pending workflow entity: "+kind);
        for(var target:targets)refs.put(target,result.getOrDefault(target.id(),Set.of()));
    }
    private void add(Map<Long,Set<Ref>> result,long id,long request){if(request>0)result.computeIfAbsent(id,k->new LinkedHashSet<>()).add(new Ref(request,""));}
    private List<Map<String,Object>> rows(String sql,Object...args){return JdbcMaps.camelCase(jdbc.queryForList(sql,args));}
    private Map<String,Object> object(Object value){try{return json.readValue(text(value),new TypeReference<LinkedHashMap<String,Object>>(){});}catch(Exception e){return Map.of();}}
    private static String text(Object value){return value==null?"":String.valueOf(value);}
    private static long number(Object value){try{return Long.parseLong(text(value));}catch(RuntimeException e){return 0;}}
    private static String marks(int size){return String.join(",",Collections.nCopies(size,"?"));}
    private static Object[] args(long tenant,Collection<?> ids){var args=new ArrayList<Object>();args.add(tenant);args.addAll(ids);return args.toArray();}
    private static <T> List<List<T>> chunks(Collection<T> values){var list=new ArrayList<>(values);var out=new ArrayList<List<T>>();for(int i=0;i<list.size();i+=200)out.add(list.subList(i,Math.min(i+200,list.size())));return out;}
}
