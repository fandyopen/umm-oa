package com.seal.oa.workflow;

import com.seal.oa.system.DepartmentMemberOptions;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.system.SystemService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Configurable notifications never assign business responsibility or grant business-data access. */
@Service
public class BusinessReminderService {
    public static final Map<String,String> EVENTS=Map.of(
        "crmCustomerFollowup","customerOwnerUserId","crmOpportunityFollowup","opportunityOwnerUserId",
        "hrPayslip","employeeUserId","hrHandover","deptManagerUserId",
        "deliveryProjectLaunch","managerUserId","deliveryProject","ownerUserId");
    public static final Map<String,String> FIELDS=new LinkedHashMap<>();
    static {
        FIELDS.put("submitterId","发起人");FIELDS.put("managerUserId","项目负责人");FIELDS.put("salesUserId","销售负责人");
        FIELDS.put("handlerUserId","办事负责人／执行人");FIELDS.put("ownerUserId","项目交付负责人");
        FIELDS.put("customerOwnerUserId","客户负责人");FIELDS.put("opportunityOwnerUserId","商机负责人");
        FIELDS.put("employeeUserId","对应员工");FIELDS.put("deptManagerUserId","部门负责人");FIELDS.put("projectOperatorUserId","交接指定负责人");
    }
    private final JdbcTemplate jdbc;private final ObjectMapper json;private final SystemService system;
    private final com.seal.oa.delivery.WorkflowProjectHandover handovers;
    public BusinessReminderService(JdbcTemplate jdbc,ObjectMapper json,SystemService system,com.seal.oa.delivery.WorkflowProjectHandover handovers){
        this.jdbc=jdbc;this.json=json;this.system=system;this.handovers=handovers;
    }
    private long id(Object value){try{return Long.parseLong(String.valueOf(value));}catch(Exception e){return 0;}}
    private String text(Object value){return value==null?"":String.valueOf(value);}
    private Map<String,Object> object(Object value){try{if(value instanceof Map<?,?> m){var out=new LinkedHashMap<String,Object>();m.forEach((k,v)->out.put(String.valueOf(k),v));return out;}if(value==null||value.toString().isBlank()||"null".equals(value.toString()))return new LinkedHashMap<>();return json.readValue(value.toString(),LinkedHashMap.class);}catch(Exception e){throw new ApiException(409,"提醒配置格式异常");}}
    private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new ApiException(400,"提醒配置无法保存");}}
    private List<?> list(Object value){return value instanceof List<?> l?l:List.of();}
    private String token(String raw){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    private static boolean enabled(Map<?,?> c){return Boolean.TRUE.equals(c.get("enabled"))||"1".equals(String.valueOf(c.get("enabled")));}
    public static boolean hasBoundaryNotice(Map<?,?> node) {
        return ("start".equals(node.get("type")) || "end".equals(node.get("type")))
                && node.get("completionNotice") instanceof Map<?,?> notice && enabled(notice);
    }
    /** Standalone business events keep their explicit-member configuration. */
    public Map<String,Object> editableConfiguration(Map<String,Object> input,long tenant){
        var c=new LinkedHashMap<>(input);var users=new LinkedHashSet<Object>(list(c.get("userIds")));
        for(Object role:list(c.get("roleIds")))users.addAll(jdbc.queryForList("SELECT DISTINCT u.user_id FROM sys_user_role ur JOIN sys_role r ON r.role_id=ur.role_id JOIN sys_user u ON u.user_id=ur.user_id AND u.tenant_id=r.tenant_id WHERE r.role_id=? AND r.tenant_id=? AND r.status='0' AND r.del_flag='0' AND u.status='0' AND u.del_flag='0' ORDER BY u.user_id",Long.class,id(role),tenant));
        var unique=new LinkedHashMap<Long,Object>();for(Object user:users)unique.putIfAbsent(id(user),user);
        c.put("userIds",new ArrayList<>(unique.values()));c.remove("roleIds");c.remove("message");return c;
    }
    public Map<String,Object> editableProcess(Map<String,Object> input,long tenant){
        var process=new LinkedHashMap<>(input);if(!(process.get("nodes") instanceof List<?>))return process;
        // Workflow CC keeps role IDs in the design and snapshot. Resolve membership at each visit.
        var nodes = new ArrayList<Map<String,Object>>();
        for (Object raw : list(process.get("nodes"))) {
            var node = object(raw);
            if (node.get("completionNotice") instanceof Map<?,?>) {
                var completion = object(node.get("completionNotice"));
                completion.remove("message");
                node.put("completionNotice", completion);
            }
            if ("notify".equals(node.get("type"))) {
                var notice = notificationConfiguration(node);
                notice.remove("message");
                node.put("notice", notice);
                for (String key : List.of("recipientFields", "userIds", "roleIds")) node.remove(key);
            }
            nodes.add(node);
        }
        process.put("nodes", nodes);
        return process;
    }
    /** Legacy top-level fields remain readable; new designs store the shared recipient configuration. */
    public static Map<String,Object> notificationConfiguration(Map<String,Object> node){
        var c=new LinkedHashMap<String,Object>();
        if(node.get("notice") instanceof Map<?,?> raw)raw.forEach((k,v)->c.put(String.valueOf(k),v));
        else for(String key:List.of("recipientFields","userIds","roleIds"))if(node.containsKey(key))c.put(key,node.get(key));
        c.put("enabled",true);return c;
    }
    private Set<String> fieldsForEvent(String event){var fields=new LinkedHashSet<String>();fields.add("submitterId");fields.add(EVENTS.get(event));if(Set.of("deliveryProjectLaunch","deliveryProject").contains(event))fields.addAll(List.of("managerUserId","salesUserId","handlerUserId","ownerUserId","customerOwnerUserId"));if("crmCustomerFollowup".equals(event))fields.add("salesUserId");if("hrHandover".equals(event))fields.add("employeeUserId");return fields;}
    public static void validateShape(Map<String,Object> c){
        if(c.isEmpty())return;
        for(String key:List.of("recipientFields","userIds","roleIds"))if(c.containsKey(key)&&(!(c.get(key) instanceof List<?> l)||l.size()>100))throw new ApiException(400,"提醒对象须为多选列表，每类最多100项");
        for(Object field:c.get("recipientFields") instanceof List<?> l?l:List.of())if(!FIELDS.containsKey(String.valueOf(field)))throw new ApiException(400,"业务提醒接收对象无效");
        for(String key:List.of("userIds","roleIds"))for(Object raw:c.get(key) instanceof List<?> l?l:List.of())try{if(Long.parseLong(String.valueOf(raw))<=0)throw new NumberFormatException();}catch(Exception e){throw new ApiException(400,"提醒人员或角色编号无效");}
        if(textStatic(c.get("message")).length()>1000)throw new ApiException(400,"提醒补充说明最多1000字");
        if((Boolean.TRUE.equals(c.get("enabled"))||"1".equals(textStatic(c.get("enabled"))))&&List.of("recipientFields","userIds","roleIds").stream().allMatch(k->!(c.get(k) instanceof List<?> l)||l.isEmpty()))throw new ApiException(400,"请至少选择一个提醒对象");
    }
    private static String textStatic(Object v){return v==null?"":String.valueOf(v);}
    public void validateProcess(Map<String,Object> process,long tenant){
        var nodes=list(process.get("nodes")).stream().map(this::object).toList();
        if(nodes.stream().anyMatch(n->"notify".equals(n.get("type"))&&n.containsKey("notice"))){
            if(nodes.size()<3||!"start".equals(nodes.get(0).get("type"))||!"end".equals(nodes.get(nodes.size()-1).get("type"))
                    ||nodes.stream().filter(n->"start".equals(n.get("type"))).count()!=1||nodes.stream().filter(n->"end".equals(n.get("type"))).count()!=1)throw new ApiException(400,"提醒流程须包含唯一的开始和结束节点");
            var ids=new HashSet<String>();for(var node:nodes)if(text(node.get("id")).isBlank()||!ids.add(text(node.get("id"))))throw new ApiException(400,"提醒流程节点标识不能为空或重复");
            var links=new HashSet<String>();for(Object raw:list(process.get("edges"))){var edge=object(raw);links.add(text(edge.get("source"))+"->"+text(edge.get("target")));}
            if(links.size()!=nodes.size()-1||links.size()!=list(process.get("edges")).size())throw new ApiException(400,"请按节点顺序完整连接提醒流程");
            for(int i=0;i<nodes.size()-1;i++)if(!links.contains(text(nodes.get(i).get("id"))+"->"+text(nodes.get(i+1).get("id"))))throw new ApiException(400,"请按节点顺序完整连接提醒流程");
        }
        for(var n:nodes){var configurations=new ArrayList<Map<String,Object>>();if("notify".equals(n.get("type")))configurations.add(notificationConfiguration(n));else configurations.add(object(n.get("completionNotice")));for(var c:configurations){validateShape(c);if(enabled(c))validateTargets(c,tenant);}}
    }
    private void validateTargets(Map<String,Object> c,long tenant){
        for(Object user:list(c.get("userIds")))if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE user_id=? AND tenant_id=? AND status='0' AND del_flag='0'",Integer.class,id(user),tenant)==0)throw new ApiException(400,"所选提醒成员不存在、已停用或不属于当前企业");
        for(Object role:list(c.get("roleIds")))if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_role WHERE role_id=? AND tenant_id=? AND status='0' AND del_flag='0'",Integer.class,id(role),tenant)==0)throw new ApiException(400,"所选提醒角色不存在、已停用或不属于当前企业");
    }
    public Map<String,Object> options(){
        long tenant=system.requireCurrentUser().tenantId();
        var eventFields=new LinkedHashMap<String,Object>();EVENTS.keySet().forEach(e->eventFields.put(e,fieldsForEvent(e)));
        return Map.of("fields",FIELDS.entrySet().stream().map(e->Map.of("value",e.getKey(),"label",e.getValue())).toList(),"eventFields",eventFields,
            "users",DepartmentMemberOptions.paths(jdbc,tenant,com.seal.oa.common.JdbcMaps.camelCase(jdbc.queryForList("SELECT u.user_id AS id,u.nick_name AS name,u.dept_id,d.dept_name AS department FROM sys_user u LEFT JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' ORDER BY u.user_id",tenant))));
    }
    public void requireDesigner(){long user=system.requireCurrentUser().userId();if(!system.hasModuleAction(user,340773,"design")&&!system.hasModuleAction(user,340772,"manage")&&!system.hasModuleAction(user,340772,"workflow")&&!system.hasModuleAction(user,340771,"manage"))throw new ApiException(403,"没有业务提醒配置权限");}
    public Map<String,Object> configuration(long tenant,String event){
        if(!EVENTS.containsKey(event))throw new ApiException(404,"业务提醒类型不存在");
        var rows=jdbc.queryForList("SELECT enabled,recipient_json,revision FROM oa_business_reminder_config WHERE tenant_id=? AND event_key=?",tenant,event);
        var c=rows.isEmpty()?new LinkedHashMap<String,Object>(Map.of("enabled",true,"revision",0L,"recipientFields",List.of(EVENTS.get(event)),"userIds",List.of(),"roleIds",List.of())):object(rows.get(0).get("recipient_json"));
        if(!rows.isEmpty()){c.put("enabled",id(rows.get(0).get("enabled"))==1);c.put("revision",rows.get(0).get("revision"));}
        c=editableConfiguration(c,tenant);c.put("eventKey",event);c.put("recipientLabel",labels(c,tenant));return c;
    }
    @Transactional public Map<String,Object> save(String event,Map<String,Object> body){
        requireDesigner();long tenant=system.requireCurrentUser().tenantId();configuration(tenant,event);body=editableConfiguration(body,tenant);validateShape(body);if(enabled(body))validateTargets(body,tenant);
        if(!fieldsForEvent(event).containsAll(list(body.get("recipientFields"))))throw new ApiException(400,"该业务事件无法确定所选关联人员，请选择适用的负责人或指定成员");
        var c=new LinkedHashMap<String,Object>();for(String key:List.of("recipientFields","userIds"))c.put(key,list(body.get(key)).stream().distinct().toList());
        jdbc.queryForList("SELECT module_id FROM sys_module WHERE tenant_id=? ORDER BY module_id LIMIT 1 FOR UPDATE",tenant);
        jdbc.update("INSERT INTO oa_business_reminder_config(tenant_id,event_key,enabled,recipient_json) SELECT ?,?,1,? WHERE NOT EXISTS(SELECT 1 FROM oa_business_reminder_config WHERE tenant_id=? AND event_key=?)",tenant,event,encode(Map.of("recipientFields",List.of(EVENTS.get(event)),"userIds",List.of(),"roleIds",List.of())),tenant,event);
        int changed=jdbc.update("UPDATE oa_business_reminder_config SET enabled=?,recipient_json=?,revision=revision+1,update_by=?,update_time=CURRENT_TIMESTAMP WHERE tenant_id=? AND event_key=? AND revision=?",enabled(body)?1:0,encode(c),AuthContext.userId(),tenant,event,id(body.get("revision")));
        if(changed!=1)throw new ApiException(409,"提醒配置已变化，请重新打开后保存");return configuration(tenant,event);
    }
    public String labels(Map<String,Object> c,long tenant){
        var labels=new ArrayList<String>();for(Object f:list(c.get("recipientFields")))labels.add(FIELDS.getOrDefault(text(f),text(f)));
        for(Object user:list(c.get("userIds"))){var names=jdbc.queryForList("SELECT nick_name FROM sys_user WHERE user_id=? AND tenant_id=?",String.class,id(user),tenant);labels.add(names.isEmpty()?"成员已删除 #"+user:names.get(0));}
        for(Object role:list(c.get("roleIds"))){var names=jdbc.queryForList("SELECT role_name FROM sys_role WHERE role_id=? AND tenant_id=?",String.class,id(role),tenant);labels.add("角色："+(names.isEmpty()?"已删除 #"+role:names.get(0)));}
        return String.join("、",labels);
    }
    private Set<Long> resolve(Map<String,Object> c,long tenant,Map<String,Object> context,String eventToken,String source){
        var users=new LinkedHashSet<Long>();if(!enabled(c))return users;
        for(Object f:list(c.get("recipientFields"))){Object value=context.get(text(f));var found=value instanceof Collection<?> values?values.stream().map(this::id).filter(u->u>0).toList():id(value)>0?List.of(id(value)):List.<Long>of();if(!found.isEmpty())users.addAll(found);else issue(tenant,eventToken,source,"未找到提醒对象："+FIELDS.getOrDefault(text(f),text(f)));}
        for(Object u:list(c.get("userIds")))users.add(id(u));
        users.removeIf(user->{
            boolean invalid=jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE user_id=? AND tenant_id=? AND status='0' AND del_flag='0'",Integer.class,user,tenant)==0;
            if(invalid)issue(tenant,eventToken,source,"提醒成员无效或已停用 #"+user);
            return invalid;
        });
        for (Object role : new LinkedHashSet<>(list(c.get("roleIds")))) {
            var members = jdbc.queryForList("""
                    SELECT u.user_id FROM sys_role r
                    JOIN sys_user_role ur ON ur.role_id=r.role_id
                    JOIN sys_user u ON u.user_id=ur.user_id AND u.tenant_id=r.tenant_id
                    WHERE r.role_id=? AND r.tenant_id=? AND r.status='0' AND r.del_flag='0'
                      AND u.status='0' AND u.del_flag='0'
                    ORDER BY u.user_id
                    """, Long.class, id(role), tenant);
            if (members.isEmpty()) issue(tenant,eventToken,source,"提醒角色无有效成员 #"+role);
            users.addAll(members);
        }
        return users;
    }
    private void issue(long tenant,String key,String source,String message){jdbc.update("INSERT INTO oa_business_notice_issue(tenant_id,event_token,source_type,message) SELECT ?,?,?,? WHERE NOT EXISTS(SELECT 1 FROM oa_business_notice_issue WHERE tenant_id=? AND event_token=? AND message=?)",tenant,token(key),source,message,tenant,token(key),message);}
    private Map<String,Object> context(long tenant,Map<String,Object> payload){
        var c=new LinkedHashMap<String,Object>();long project=id(payload.get("projectId")),handover=id(payload.get("handoverId")),customer=id(payload.get("customerId")),contract=id(payload.get("contractId"));
        if(project>0){var rows=jdbc.queryForList("SELECT p.id,p.manager_user_id,p.handler_user_id,p.customer_id,p.contract_id,m.owner_user_id FROM oa_delivery_project p JOIN oa_merchant m ON m.id=p.customer_id AND m.tenant_id=p.tenant_id WHERE p.id=? AND p.tenant_id=? AND p.deleted=0",project,tenant);if(!rows.isEmpty()){var p=rows.get(0);c.put("projectId",project);c.put("managerUserId",p.get("manager_user_id"));c.put("handlerUserId",p.get("handler_user_id"));c.put("salesUserId",p.get("owner_user_id"));customer=id(p.get("customer_id"));contract=id(p.get("contract_id"));var owners=jdbc.queryForList("SELECT user_id FROM oa_delivery_project_member WHERE project_id=? AND member_role='owner' ORDER BY id",Long.class,project);if(!owners.isEmpty())c.put("ownerUserId",owners.get(0));}}
        if(handover>0){var rows=jdbc.queryForList("SELECT operator_user_id,handler_user_id,contract_id FROM oa_project_handover WHERE id=? AND tenant_id=? AND deleted=0",handover,tenant);if(!rows.isEmpty()){var h=rows.get(0);c.put("handoverId",handover);c.put("projectOperatorUserId",h.get("operator_user_id"));if(!c.containsKey("handlerUserId"))c.put("handlerUserId",h.get("handler_user_id"));contract=id(h.get("contract_id"));}}
        if(handover>0&&project==0)c.put("managerUserId",jdbc.queryForList("SELECT DISTINCT p.manager_user_id FROM oa_project_handover h JOIN oa_project_handover_link l ON l.handover_source_id=COALESCE(h.source_id,h.id) AND l.tenant_id=h.tenant_id JOIN oa_delivery_project p ON p.id=l.project_id AND p.tenant_id=l.tenant_id WHERE h.id=? AND h.tenant_id=? AND h.deleted=0 AND p.deleted=0 AND p.status NOT IN ('draft','paused','completed','cancelled') AND p.manager_user_id IS NOT NULL",Long.class,handover,tenant));
        if(customer==0&&contract>0){var ids=jdbc.queryForList("SELECT customer_id FROM oa_crm_contract WHERE id=? AND tenant_id=?",Long.class,contract,tenant);if(!ids.isEmpty())customer=ids.get(0);}
        if(customer>0){var owners=jdbc.queryForList("SELECT owner_user_id FROM oa_merchant WHERE id=? AND tenant_id=?",Long.class,customer,tenant);if(!owners.isEmpty()){c.put("customerId",customer);c.put("customerOwnerUserId",owners.get(0));c.put("salesUserId",owners.get(0));}}
        return c;
    }
    /** Return whether the original actionable recipient remains selected; other recipients get information-only notices. */
    public boolean business(String event,long tenant,long source,long original,String title,String eventKey){
        var c=configuration(tenant,event);var payload=new LinkedHashMap<String,Object>();
        if(Set.of("deliveryProject","deliveryProjectLaunch").contains(event))payload.put("projectId",source);
        if("crmCustomerFollowup".equals(event))payload.put("customerId",source);
        var ctx=context(tenant,payload);ctx.put(EVENTS.get(event),original);if(AuthContext.get()!=null)ctx.put("submitterId",AuthContext.userId());
        if("crmOpportunityFollowup".equals(event))ctx.put("opportunityOwnerUserId",original);
        if("hrHandover".equals(event))ctx.put("employeeUserId",source);
        String key="business:"+event+":"+eventKey;var recipients=resolve(c,tenant,ctx,key,event);
        var extra=new LinkedHashSet<>(recipients);extra.remove(original);
        if(AuthContext.get()!=null)deliver(tenant,key,event,source,title,text(c.get("message")),link(ctx),extra,Set.of());
        return recipients.contains(original);
    }
    public void nodeCompleted(Map<String,Object> instance,Map<String,Object> task,Map<String,Object> node){
        var config=object(node.get("completionNotice"));if(!enabled(config))return;
        long tenant=id(instance.get("tenant_id")),business=id(instance.get("business_id"));Map<String,Object> payload=new LinkedHashMap<>(),request=Map.of();
        if("workflowAction".equals(instance.get("business_type"))){var rows=jdbc.queryForList("SELECT payload_json,result_json,handler_key,status FROM oa_workflow_request WHERE id=? AND tenant_id=?",business,tenant);if(!rows.isEmpty()){request=rows.get(0);payload=object(request.get("payload_json"));var result=object(request.get("result_json"));if(id(payload.get("projectId"))==0&&id(result.get("projectId"))>0)payload.put("projectId",result.get("projectId"));}}
        var ctx=context(tenant,payload);ctx.put("submitterId",instance.get("starter_id"));
        if("delivery.project.add".equals(request.get("handler_key"))&&!ctx.containsKey("managerUserId"))ctx.put("managerUserId",payload.get("managerUserId"));
        var handling=object(task.get("handling_data_json"));if(id(handling.get("_executorUserId"))>0)ctx.put("handlerUserId",handling.get("_executorUserId"));
        // Completion time distinguishes successful visits when a return reuses a task id.
        String key="node:"+task.get("id")+":"+task.get("complete_time");var recipients=resolve(config,tenant,ctx,key,"workflowNode");
        String title=text(node.get("name"))+"已"+("handling".equals(node.get("type"))?"办理完成":"审批通过");
        deliver(tenant,key,"workflowNode",business,title,"业务："+text(payload.getOrDefault("title",instance.get("process_key")))+"\n"+text(config.get("message")),link(ctx),recipients,
                alreadyNotified(tenant, request.get("handler_key"), "approved".equals(request.get("status")), ctx));
    }
    /** Same delivery/read model as business events and completion notices; never creates a human task. */
    public void nodeReached(Map<String,Object> instance,Map<String,Object> node,String visit){
        boolean start = "start".equals(node.get("type"));
        boolean end = "end".equals(node.get("type"));
        // A dedicated notify node is always enabled. Start and end CC are opt-in.
        if ((start || end) && !hasBoundaryNotice(node)) return;
        var config = start || end ? object(node.get("completionNotice")) : notificationConfiguration(node);
        validateShape(config);
        long tenant=id(instance.get("tenant_id")),business=id(instance.get("business_id"));
        var payload=new LinkedHashMap<String,Object>();boolean effective="approved".equals(instance.get("status"));String handler="";
        if("workflowAction".equals(instance.get("business_type"))){
            var requests=jdbc.queryForList("SELECT payload_json,result_json,status,handler_key FROM oa_workflow_request WHERE id=? AND tenant_id=?",business,tenant);
            if(requests.isEmpty())throw new ApiException(409,"业务提醒对应的流程申请不存在");
            var request=requests.get(0);payload.putAll(object(request.get("payload_json")));var result=object(request.get("result_json"));
            // Legacy requests can fall back to today's design for routing. It cannot authorize new CCs.
            if (end && object(payload.get("_workflowDefinition")).isEmpty()) return;
            if(id(payload.get("projectId"))==0&&id(result.get("projectId"))>0)payload.put("projectId",result.get("projectId"));
            effective=Set.of("approved","completed").contains(text(request.get("status")));handler=text(request.get("handler_key"));
        }
        var ctx=context(tenant,payload);ctx.put("submitterId",instance.get("starter_id"));
        if("delivery.project.add".equals(handler)&&!ctx.containsKey("managerUserId"))ctx.put("managerUserId",payload.get("managerUserId"));
        for(var handled:jdbc.queryForList("SELECT handling_data_json FROM oa_process_task WHERE instance_id=? AND status='done' ORDER BY complete_time DESC,create_time DESC,id DESC",instance.get("id"))){
            long executor=id(object(handled.get("handling_data_json")).get("_executorUserId"));if(executor>0){ctx.put("handlerUserId",executor);break;}
        }
        String key = start || end ? "workflow-cc:" + instance.get("id") + ":" + node.get("type")
                : "notification:"+instance.get("id")+":"+node.get("id")+":"+visit;
        var recipients=resolve(config,tenant,ctx,key,"workflowNode");
        String stage=effective?"业务已生效":"业务申请已提交，流程尚未完成";
        if(com.seal.oa.delivery.ProjectSpaceOperationNotifications.HANDLER.equals(handler)&&!text(payload.get("noticeStage")).isBlank())stage=text(payload.get("noticeStage"));
        String subject = text(payload.getOrDefault("title",instance.get("process_key")));
        String title = start ? "流程已发起：" + subject : end ? "流程已成功结束：" + subject
                : "业务提醒："+text(node.getOrDefault("name","业务进展"));
        deliver(tenant,key,"workflowNode",business,title,
                "业务："+subject+"\n"+stage+"。仅需知悉，无需审批或办理。",link(ctx),recipients,
                alreadyNotified(tenant, handler, effective, ctx));
    }
    /** Keep a CC for recipients who already have a launch reminder, without a second pending item. */
    private Set<Long> alreadyNotified(long tenant, Object handler, boolean effective, Map<String,Object> context) {
        long project = id(context.get("projectId"));
        if (!"delivery.project.add".equals(handler) || !effective || project == 0) return Set.of();
        return new HashSet<>(jdbc.queryForList("""
                SELECT user_id FROM oa_todo WHERE tenant_id=? AND business_type='deliveryProjectLaunch' AND business_id=? AND status='todo'
                UNION
                SELECT user_id FROM oa_business_notice WHERE tenant_id=? AND source_type='deliveryProjectLaunch' AND source_id=?
                """, Long.class, tenant, project, tenant, project));
    }
    private Map<String,Object> link(Map<String,Object> c){if(id(c.get("projectId"))>0)return Map.of("path","/delivery/projects/"+c.get("projectId")+"/space","query",Map.of("tab","overview","from","delivery"));if(id(c.get("handoverId"))>0)return Map.of("path","/delivery/handovers","query",Map.of("handoverId",String.valueOf(c.get("handoverId"))));if(id(c.get("customerId"))>0)return Map.of("path","/crm/customers","query",Map.of("customerId",String.valueOf(c.get("customerId"))));return Map.of();}
    private void deliver(long tenant,String key,String type,long source,String title,String content,Map<String,Object> link,Set<Long> recipients,Set<Long> copyOnly){
        title=title.substring(0,Math.min(title.length(),200));String event=token(key);
        for(long user:recipients){
            jdbc.update("INSERT INTO oa_business_notice(tenant_id,user_id,event_token,source_type,source_id,title,content,link_json) SELECT ?,?,?,?,?,?,?,? WHERE NOT EXISTS(SELECT 1 FROM oa_business_notice WHERE tenant_id=? AND event_token=? AND user_id=?)",tenant,user,event,type,source,title,content,encode(link),tenant,event,user);
            long notice=jdbc.queryForObject("SELECT id FROM oa_business_notice WHERE tenant_id=? AND event_token=? AND user_id=?",Long.class,tenant,event,user);
            jdbc.update("INSERT INTO oa_todo(tenant_id,user_id,title,business_type,business_id,task_id,status) SELECT ?,?,?,'configuredBusinessNotice',?,?,? WHERE NOT EXISTS(SELECT 1 FROM oa_todo WHERE tenant_id=? AND task_id=? AND user_id=?)",tenant,user,title,notice,"configured-notice:"+notice,copyOnly.contains(user)?"copy":"todo",tenant,"configured-notice:"+notice,user);
        }
    }
    public record CopyPage(List<Map<String,Object>> rows, long total) {}

    /** CC is a view of the recipient's own notification. Reading it does not remove it from this inbox. */
    public CopyPage copies(long userId, String keyword, int limit, long offset) {
        var actor = system.requireCurrentUser();
        if (actor.userId() != userId) throw new ApiException(403, "只能查看自己的抄送");
        String from = """
                FROM oa_todo t
                LEFT JOIN oa_business_notice n ON t.business_type='configuredBusinessNotice'
                    AND n.id=t.business_id AND n.tenant_id=t.tenant_id AND n.user_id=t.user_id
                WHERE t.tenant_id=? AND t.user_id=? AND (
                    (t.status IN ('todo','done','copy') AND (n.source_type='workflowNode' OR t.business_type='workflowNotice'))
                    OR (t.status='copy' AND COALESCE(t.business_type,'') NOT IN ('configuredBusinessNotice','workflowNotice')
                        AND NOT EXISTS (SELECT 1 FROM oa_process_instance i WHERE i.id=t.process_instance_id))
                )
                """;
        var params = new ArrayList<Object>(List.of(actor.tenantId(), userId));
        if (!keyword.isBlank()) {
            from += " AND (LOCATE(LOWER(?),LOWER(t.title))>0 OR LOCATE(LOWER(?),LOWER(n.content))>0)";
            params.add(keyword.trim());
            params.add(keyword.trim());
        }
        long total = jdbc.queryForObject("SELECT COUNT(*) " + from, Long.class, params.toArray());
        String sql = """
                SELECT t.id,t.tenant_id,t.user_id,t.title,t.business_type,t.business_id,t.task_id,
                       t.process_instance_id,t.status,t.create_time,n.content
                """ + from + " ORDER BY t.create_time DESC,t.id DESC";
        if (limit > 0) {
            sql += " LIMIT ? OFFSET ?";
            params.add(limit);
            params.add(offset);
        }
        var rows = JdbcMaps.camelCase(jdbc.queryForList(sql, params.toArray()));
        for (var row : rows) {
            String subject = text(row.remove("content")).lines().findFirst().orElse("");
            if (subject.startsWith("业务：")) subject = subject.substring(3);
            row.put("subject", subject.isBlank() ? row.get("title") : subject);
            row.put("taskName", "流程抄送");
            row.put("isRead", "done".equals(row.get("status")));
            row.put("nodeType", "notify");
            row.put("canApprove", false);
            row.put("canHandle", false);
        }
        return new CopyPage(rows, total);
    }

    @Transactional public Map<String,Object> read(long todo){
        return read(todo,true);
    }
    @Transactional public Map<String,Object> read(long todo,boolean acknowledge){
        long user=system.requireCurrentUser().userId(),tenant=system.requireCurrentUser().tenantId();
        var rows=jdbc.queryForList("SELECT n.title,n.content,n.link_json,n.source_type,n.source_id FROM oa_todo t JOIN oa_business_notice n ON n.id=t.business_id AND n.tenant_id=t.tenant_id AND n.user_id=t.user_id WHERE t.id=? AND t.user_id=? AND t.tenant_id=? AND t.business_type='configuredBusinessNotice'",todo,user,tenant);
        if(rows.isEmpty())throw new ApiException(404,"业务提醒不存在或无权查看");var n=rows.get(0);if(acknowledge)jdbc.update("UPDATE oa_todo SET status='done' WHERE id=? AND user_id=? AND tenant_id=? AND status IN ('todo','copy')",todo,user,tenant);
        var link=object(n.get("link_json"));
        var result=new LinkedHashMap<String,Object>();
        result.put("title",text(n.get("title")));
        result.put("message",text(n.get("content")));
        result.put("link",link);
        var sheet=handovers.forNotice(tenant,text(n.get("source_type")),id(n.get("source_id")),link);
        if (!sheet.isEmpty()) result.put("handover",sheet);
        return result;
    }
}
