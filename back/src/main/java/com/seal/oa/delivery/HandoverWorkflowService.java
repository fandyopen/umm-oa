package com.seal.oa.delivery;

import com.seal.oa.system.DepartmentMemberOptions;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.*;
import com.seal.oa.workflow.*;
import com.seal.oa.lowcode.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;

@Service
public class HandoverWorkflowService {
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.delivery.ProjectBusinessEligibility businessProjects;
    private final RecruitmentService db;private final SystemService system;private final DataScopeService scopes;
    private final ObjectProvider<WorkflowActionService> actions;private final ObjectProvider<LowCodeWorkflowService> engine;private final ModuleFlowBindingService bindings;
    public HandoverWorkflowService(RecruitmentService db,SystemService system,DataScopeService scopes,ObjectProvider<WorkflowActionService> actions,ObjectProvider<LowCodeWorkflowService> engine,ModuleFlowBindingService bindings){this.db=db;this.system=system;this.scopes=scopes;this.actions=actions;this.engine=engine;this.bindings=bindings;}
    @org.springframework.beans.factory.annotation.Autowired private ProjectHandoverLinks handoverLinks;
    @org.springframework.beans.factory.annotation.Autowired private ObjectProvider<ProjectSpaceService> space;
    private long tenant(){return system.requireCurrentUser().tenantId();}
    private Map<String,Object> record(long id,boolean lock){return db.one("SELECT h.*,c.name AS contract_name,m.name AS customer_name,m.owner_user_id,s.dept_id AS sales_dept_id FROM oa_project_handover h JOIN oa_crm_contract c ON c.id=h.contract_id AND c.tenant_id=h.tenant_id JOIN oa_merchant m ON m.id=c.customer_id AND m.tenant_id=c.tenant_id LEFT JOIN sys_user s ON s.user_id=m.owner_user_id WHERE h.id=? AND h.tenant_id=? AND h.deleted=0"+(lock?" FOR UPDATE":""),id,tenant());}
    public boolean related(Map<String,Object> h){long user=AuthContext.userId();return handoverLinks.canViewRecord(num(h.get("id")),user)||system.isUnrestricted(user)||num(h.get("createBy"))==user||num(h.get("submitBy"))==user||num(h.get("ownerUserId"))==user||num(h.get("operatorUserId"))==user||num(h.get("managerApproverId"))==user||num(h.get("handlerUserId"))==user||scopes.canAccess(user,h.get("salesDeptId"),h.get("ownerUserId"))||db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_process_task t JOIN oa_workflow_request w ON w.process_instance_id=t.instance_id WHERE w.id IN (?,?,?) AND w.tenant_id=? AND t.assignee_id=?",Integer.class,h.get("workflowRequestId"),h.get("reviewRequestId"),h.get("assignmentRequestId"),tenant(),user)>0;}
    @Transactional public Map<String,Object> submit(long id,Map<String,Object> body){
        if(bindings.activeDesign(1,341807,"submit").isEmpty())throw new ApiException(409,"请先在项目交接的“提交项目交接”按钮发布并启用审批流程");
        return actions.getObject().execute(new LinkedHashMap<>(Map.of("moduleId",341807,"actionCode","submit","payload",new LinkedHashMap<>(Map.of("handoverId",id,"handoverRevision",body.getOrDefault("revision",-1),"title","项目交接："+text(record(id,false).get("title")))))));
    }
    public void validate(WorkflowActionContext c){
        var h=record(num(c.payload().get("handoverId")),true);
        if(c.requestId()==0){
            if(bindings.activeDesign(1,341807,"submit").isEmpty())throw new ApiException(409,"请先发布并启用项目交接审批流程");
            var definition=bindings.activeDesign(1,341807,"submit");HandoverWorkflowMigration.validateDefinition(db.object(definition.get("process_data")));
            if(!system.hasModuleAction(AuthContext.userId(),341807L,"submit")||!related(h))throw new ApiException(403,"没有提交该交接单的权限");
            db.revision(h,Map.of("revision",c.payload().getOrDefault("handoverRevision",-1)));
            if(!Set.of("draft","rejected","withdrawn","submitted").contains(text(h.get("status")))||num(h.get("workflowRequestId"))>0&&"submitted".equals(h.get("status")))throw new ApiException(409,"该交接单已在流程中，请勿重复提交");
            Object frozen=c.payload().get("_workflowDefinition");c.payload().clear();if(frozen!=null)c.payload().put("_workflowDefinition",frozen);c.payload().put("handoverId",h.get("id"));c.payload().put("handoverRevision",h.get("revision"));c.payload().put("contractId",h.get("contractId"));c.payload().put("submitterId",AuthContext.userId());c.payload().put("standaloneHandover",true);c.payload().put("title","项目交接："+h.get("title"));
            var display=new ArrayList<Map<String,Object>>();display.add(Map.of("label","交接主题","value",text(h.get("title"))));display.add(Map.of("label","客户／合同","value",h.get("customerName")+" ／ "+h.get("contractName")));
            var data=db.object(h.get("dataJson"));for(var f:Map.of("partyAName","甲方公司","partyBName","乙方主体","serviceTypeLabel","合作类型","requirements","交接需求","agreements","关键约定","risks","风险要点","settlementNote","结算规则","invoiceNote","开票说明").entrySet())if(!text(data.get(f.getKey())).isBlank())display.add(Map.of("label",f.getValue(),"value",data.get(f.getKey())));
            c.payload().put("_workflowDisplay",display);c.payload().put("handoverData",data);
            c.payload().put("salesUserId",h.get("ownerUserId"));
            if(num(h.get("projectId"))>0)c.payload().put("projectId",h.get("projectId"));
        }else if(num(h.get("workflowRequestId"))!=c.requestId()||!Set.of("approving","handling","backoffice").contains(text(h.get("status"))))throw new ApiException(409,"该交接版本的审批状态已变化");
    }
    public void submitted(WorkflowActionContext c){db.jdbc().update("UPDATE oa_project_handover SET status='approving',workflow_request_id=?,submit_by=?,submit_time=CURRENT_TIMESTAMP,operator_user_id=NULL,manager_approver_id=NULL,handler_user_id=NULL,revision=revision+1 WHERE id=?",c.requestId(),c.payload().get("submitterId"),c.payload().get("handoverId"));}
    private static final String ACTIVE_MEMBER = MemberIdentity.internalCondition("u")
            + " AND NOT EXISTS (SELECT 1 FROM oa_hr_employee e WHERE e.user_id=u.user_id AND e.employment_status='departed')";
    long internal(Object raw,boolean project){long id=num(raw);var user=db.one("SELECT u.user_id,u.dept_id FROM sys_user u WHERE u.user_id=? AND u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND "+ACTIVE_MEMBER,id,tenant());if(project){if(!DepartmentMemberOptions.projectDepartments(db.jdbc(),tenant()).contains(num(user.get("deptId"))))throw new ApiException(400,"项目承办人员须选择项目管理业务部门及下属部门的在职成员");}return id;}
    public List<Map<String,Object>> people(String instance,String task,boolean project){
        var rows=db.rows("SELECT t.assignee_id FROM oa_process_task t JOIN oa_process_instance i ON i.id=t.instance_id JOIN oa_workflow_request w ON w.id=i.business_id WHERE i.id=? AND t.id=? AND i.tenant_id=? AND i.status='running' AND t.status='todo' AND w.handler_key IN ('delivery.handover.submit','delivery.handover.assign')",instance,task,tenant());
        if(rows.isEmpty()||num(rows.get(0).get("assigneeId"))!=AuthContext.userId()&&!system.hasModuleAction(AuthContext.userId(),341600L,"approve"))throw new ApiException(403,"仅当前审批人可选择人员");
        return memberOptions(project);
    }
    List<Map<String,Object>> memberOptions(boolean project) {
        long tenant=tenant();
        var scope=project ? DepartmentMemberOptions.projectDepartments(db.jdbc(),tenant) : null;
        var members=db.rows("""
                SELECT u.user_id AS id,u.nick_name AS name,u.dept_id,d.dept_name
                FROM sys_user u LEFT JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id
                WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND
                """+ACTIVE_MEMBER+" ORDER BY u.user_id",tenant);
        if(project)members=members.stream().filter(u->scope.contains(num(u.get("deptId")))).toList();
        return DepartmentMemberOptions.paths(db.jdbc(),tenant,members,scope);
    }
    public void fields(WorkflowActionContext c,Map<String,Object> fields){
        var h=record(num(c.payload().get("handoverId")),true);
        if(fields.keySet().equals(Set.of("projectOperatorUserId"))){long id=internal(fields.get("projectOperatorUserId"),true);c.payload().put("projectOperatorUserId",id);db.jdbc().update("UPDATE oa_project_handover SET operator_user_id=?,manager_approver_id=? WHERE id=?",id,AuthContext.userId(),h.get("id"));}
        else if(fields.keySet().equals(Set.of("handlerUserId"))){long id=internal(fields.get("handlerUserId"),false);c.payload().put("handlerUserId",id);db.jdbc().update("UPDATE oa_project_handover SET handler_user_id=? WHERE id=?",id,h.get("id"));}
        else if(fields.keySet().equals(Set.of("projectId","completionNote"))){
            long id=num(fields.get("projectId"));businessProjects.require(id,tenant());var p=db.one("SELECT p.id,p.contract_id,p.manager_user_id,w.status AS workflow_status FROM oa_delivery_project p LEFT JOIN oa_workflow_request w ON w.id=p.workflow_request_id AND w.tenant_id=p.tenant_id WHERE p.id=? AND p.tenant_id=? AND p.status NOT IN('completed','cancelled','paused') FOR UPDATE",id,tenant());
            if(num(p.get("contractId"))!=num(h.get("contractId")))throw new ApiException(400,"请选择同一合同下的项目");
            if(num(h.get("operatorUserId"))!=AuthContext.userId())throw new ApiException(403,"仅指定项目承办人员可提交办理结果");
            var adoption=handoverLinks.link(id);if(!adoption.isEmpty()&&num(adoption.get("handoverSourceId"))!=handoverLinks.root(h))throw new ApiException(409,"每个项目只能关联一张交接单，请选择匹配的项目");long linked=num(h.get("projectId"));if(linked>0&&linked!=id)throw new ApiException(409,"交接单已关联项目，不能在办理时更换");
            String note=limited(fields.get("completionNote"),4000,"办理意见");
            if("running".equals(p.get("workflowStatus")))throw new ApiException(409,"项目设置正在审批，请完成后再提交办理");
            if(num(p.get("managerUserId"))>0&&num(p.get("managerUserId"))!=num(h.get("operatorUserId")))throw new ApiException(409,"项目实际负责人与交接单指定的项目负责人不一致，请先核对项目负责人或退回项目经理调整");
            if(num(p.get("managerUserId"))==0)db.jdbc().update("UPDATE oa_delivery_project SET manager_user_id=?,revision=revision+1 WHERE id=?",h.get("operatorUserId"),id);
            if(linked==0){int v=db.jdbc().queryForObject("SELECT COALESCE(MAX(version_no),0)+1 FROM oa_project_handover WHERE project_id=?",Integer.class,id);db.jdbc().update("UPDATE oa_project_handover SET project_id=?,version_no=? WHERE id=?",id,v,h.get("id"));}
            db.jdbc().update("UPDATE oa_project_handover SET handling_note=? WHERE id=?",note,h.get("id"));c.payload().put("projectId",id);c.payload().put("completionNote",note);
            db.jdbc().update("INSERT INTO oa_delivery_project_member(project_id,user_id,member_role) SELECT ?,?,'collaborator' WHERE NOT EXISTS(SELECT 1 FROM oa_delivery_project_member WHERE project_id=? AND user_id=?)",id,h.get("operatorUserId"),id,h.get("operatorUserId"));
            if(num(h.get("managerApproverId"))>0)db.jdbc().update("INSERT INTO oa_delivery_project_member(project_id,user_id,member_role) SELECT ?,?,'collaborator' WHERE NOT EXISTS(SELECT 1 FROM oa_delivery_project_member WHERE project_id=? AND user_id=?)",id,h.get("managerApproverId"),id,h.get("managerApproverId"));
        }else throw new ApiException(403,"此交接节点不允许修改这些字段");
    }
    public void completion(WorkflowActionContext c,String instance,String task,boolean pass,Long operator){validate(c);if(pass&&num(c.payload().get("submitterId"))==operator&&!WorkflowApprovalContext.allowsSelfApproval(operator)){
        var kind=db.one("SELECT task_kind FROM oa_process_task WHERE id=? AND instance_id=?",task,instance);
        if(!"handling".equals(kind.get("taskKind")))throw new ApiException(403,"不能审批本人提交的交接单");
    }}
    public void state(WorkflowActionContext c,String instance,String state,String task){
        if("审批未通过".equals(state)){db.jdbc().update("UPDATE oa_project_handover SET status='rejected',revision=revision+1 WHERE id=? AND workflow_request_id=?",c.payload().get("handoverId"),c.requestId());return;}
        var t=db.rows("SELECT task_kind FROM oa_process_task WHERE id=?",task);boolean handling=!t.isEmpty()&&"handling".equals(t.get(0).get("taskKind"));
        var h=record(num(c.payload().get("handoverId")),false);boolean manager=false;for(Object raw:db.array(db.object(c.payload().get("_workflowDefinition")).get("processData") instanceof Map<?,?> m?m.get("nodes"):List.of())){var n=db.object(raw);if(task.contains("::"+text(n.get("id"))+"::")&&db.array(n.get("editableFields")).contains("projectOperatorUserId"))manager=true;}String status=handling?"handling":manager?"approving":"backoffice";
        db.jdbc().update("UPDATE oa_project_handover SET status=?,revision=revision+1 WHERE id=? AND workflow_request_id=?",status,h.get("id"),c.requestId());
    }
    public Object approved(WorkflowActionContext c){validate(c);
        var process = db.object(db.object(c.payload().get("_workflowDefinition")).get("processData"));
        if (com.seal.oa.workflow.WorkflowHandlingForm.startEndOnly(process)) {
            // No handling form was submitted. Keep project and executor links untouched.
            db.jdbc().update("""
                    UPDATE oa_project_handover SET status='confirmed',confirmed_by=NULL,
                        confirmed_time=CURRENT_TIMESTAMP,revision=revision+1 WHERE id=? AND workflow_request_id=?
                    """, c.payload().get("handoverId"), c.requestId());
            return Map.of("handoverId", c.payload().get("handoverId"), "status", "confirmed");
        }
        if(num(c.payload().get("projectId"))==0||num(c.payload().get("handlerUserId"))==0)throw new ApiException(409,"交接须先完成项目办理并指定办事人员");db.jdbc().update("UPDATE oa_project_handover SET status='confirmed',confirmed_by=?,confirmed_time=CURRENT_TIMESTAMP,revision=revision+1 WHERE id=? AND workflow_request_id=?",AuthContext.userId(),c.payload().get("handoverId"),c.requestId());long project=num(c.payload().get("projectId")),handler=num(c.payload().get("handlerUserId"));handoverLinks.freezeLegacy(project,num(c.payload().get("handoverId")));db.jdbc().update("INSERT INTO oa_delivery_project_member(project_id,user_id,member_role) SELECT ?,?,'collaborator' WHERE NOT EXISTS(SELECT 1 FROM oa_delivery_project_member WHERE project_id=? AND user_id=?)",project,handler,project,handler);return Map.of("handoverId",c.payload().get("handoverId"));}
    public void withdrawn(WorkflowActionContext c){db.jdbc().update("UPDATE oa_project_handover SET status='withdrawn',revision=revision+1 WHERE id=? AND workflow_request_id=?",c.payload().get("handoverId"),c.requestId());}
    public Map<String,Object> task(long id){return task(id,"current");}
    public Map<String,Object> task(long id,String phase){var h=record(id,false);Object request=switch(phase){case "review"->h.get("reviewRequestId");case "assignment"->h.get("assignmentRequestId");case "current"->h.get("workflowRequestId");default->throw new ApiException(400,"流程阶段无效");};if(!related(h))throw new ApiException(403,"无权查看该交接单");var rows=db.rows("SELECT t.id,t.assignee_id,t.status,i.id AS instance_id,i.status AS instance_status FROM oa_workflow_request w JOIN oa_process_instance i ON i.id=w.process_instance_id JOIN oa_process_task t ON t.instance_id=i.id WHERE w.id=? AND w.tenant_id=? ORDER BY CASE WHEN t.status='todo' AND i.status='running' THEN 0 ELSE 1 END,t.create_time DESC",request,tenant());if(rows.isEmpty())throw new ApiException(409,"该阶段尚未发起流程");var t=rows.get(0);if(num(t.get("assigneeId"))==AuthContext.userId()&&"todo".equals(t.get("status"))&&"running".equals(t.get("instanceStatus")))return engine.getObject().pendingTask(text(t.get("id")),AuthContext.userId());var out=engine.getObject().approvalDetail(text(t.get("id")),tenant());out.put("canApprove",false);out.put("canHandle",false);out.put("approvalEditableFields",List.of());out.put("handlingEditableFields",List.of());return out;}
    public List<Map<String,Object>> handlingProjects(long id){var h=record(id,false);if(!related(h))throw new ApiException(403,"无权查看该交接单");var eligible=businessProjects.ids(tenant());return db.rows("SELECT id,name,code FROM oa_delivery_project WHERE contract_id=? AND tenant_id=? ORDER BY create_time DESC,id DESC",h.get("contractId"),tenant()).stream().filter(p->eligible.contains(num(p.get("id")))).toList();}
    @Transactional public Map<String,Object> handle(long id,Map<String,Object> body){
        var active=task(id);
        if(!Boolean.TRUE.equals(active.get("canHandle"))||!text(active.get("taskId")).equals(text(body.get("taskId")))||!text(active.get("instanceId")).equals(text(body.get("instanceId"))))throw new ApiException(409,"该交接单已不在你的办理环节，请刷新后重试");
        boolean pass=!Boolean.FALSE.equals(body.get("pass"));
        if(pass&&!HandoverSplitDefinition.EXECUTOR.equals(active.get("handlingAction"))&&num(body.get("handlerUserId"))>0)throw new ApiException(403,"执行人只能由中后台办理节点指定");
        String note=limited(body.get("completionNote"),4000,"办理意见");
        String comment=pass?(note.isBlank()?"办理完成":note.substring(0,Math.min(2000,note.length()))):required(body.get("comment"),2000,"退回原因");
        Map<String,Object> fields=HandoverSplitDefinition.EXECUTOR.equals(active.get("handlingAction"))?Map.of("handlerUserId",num(body.get("handlerUserId"))):Map.of("projectId",num(body.get("projectId")),"completionNote",note);
        return engine.getObject().complete(Map.of("taskId",active.get("taskId"),"instanceId",active.get("instanceId"),"variables",Map.of("pass",pass,"comment",comment,"approvalFields",pass?fields:Map.of())),AuthContext.userId());
    }
    @Transactional public Map<String,Object> change(long id,Map<String,Object> body){
        var h=record(id,true);if(!system.hasModuleAction(AuthContext.userId(),341807L,"edit")||!related(h))throw new ApiException(403,"没有交接变更权限");
        if(!ProjectHandoverLinks.APPROVED.contains(text(h.get("status"))))throw new ApiException(409,"仅已审批通过的交接单可发起新版本");
        db.revision(h,body);
        var prepared=space.getObject().standaloneHandoverFields(num(h.get("contractId")),body);
        long root=handoverLinks.root(h);db.one("SELECT id FROM oa_project_handover WHERE id=? FOR UPDATE",root);
        if(db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_handover WHERE COALESCE(source_id,id)=? AND deleted=0 AND status NOT IN ('approved','confirmed','cancelled')",Integer.class,root)>0)throw new ApiException(409,"该交接单已有待完成的新版本，请先处理");
        int version=db.jdbc().queryForObject("SELECT COALESCE(MAX(source_version_no),0)+1 FROM oa_project_handover WHERE COALESCE(source_id,id)=?",Integer.class,root);
        var data=db.object(prepared.get("data"));
        long created=db.insert("INSERT INTO oa_project_handover(tenant_id,project_id,contract_id,title,version_no,data_json,create_by,source_id,source_version_no) VALUES(?,NULL,?,?,0,?,?,?,?)",tenant(),h.get("contractId"),prepared.get("title"),db.json(data),AuthContext.userId(),root,version);
        return Map.of("id",created);
    }
}
