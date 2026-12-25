package com.seal.oa.delivery;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.lowcode.ModuleFlowBindingService;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.SystemService;
import com.seal.oa.workflow.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;

/** The project manager starts this workflow independently from recruitment assignment and acceptance. */
@Service @Transactional
public class ProjectLaunchService {
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.workflow.BusinessReminderService reminders;
    public static final String ACTION="launch_submit",HANDLER="delivery.project.launch_submit",REMINDER="deliveryProjectLaunch";
    private final RecruitmentService db;private final SystemService system;private final ModuleFlowBindingService bindings;private final ProjectParticipationService participation;
    public ProjectLaunchService(RecruitmentService db,SystemService system,ModuleFlowBindingService bindings,ProjectParticipationService participation){this.db=db;this.system=system;this.bindings=bindings;this.participation=participation;}
    private long tenant(){return system.requireCurrentUser().tenantId();}
    private Map<String,Object> project(long id){return project(id,true);}
    private Map<String,Object> project(long id,boolean lock){return db.one("SELECT p.*,c.deleted AS contract_deleted,c.status AS contract_status,c.effective_version,w.status AS workflow_status FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id AND c.tenant_id=p.tenant_id LEFT JOIN oa_workflow_request w ON w.id=p.workflow_request_id AND w.tenant_id=p.tenant_id WHERE p.id=? AND p.tenant_id=? AND p.deleted=0"+(lock?" FOR UPDATE":""),id,tenant());}
    private void eligible(Map<String,Object> p){
        if(Set.of("draft","paused","completed","cancelled").contains(text(p.get("status")))||num(p.get("contractDeleted"))!=0||num(p.get("effectiveVersion"))<=0||Set.of("completed","cancelled","void","terminated").contains(text(p.get("contractStatus"))))throw new ApiException(409,"项目或合同已暂停、结束或未生效，不能提交项目办理");
        if(db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_crm_contract c JOIN oa_workflow_request w ON w.id=c.lifecycle_request_id AND w.tenant_id=c.tenant_id WHERE c.id=? AND c.tenant_id=? AND w.status='running'",Integer.class,p.get("contractId"),p.get("tenantId"))>0)throw new ApiException(409,"合同作废或终止正在审批，暂不能提交项目办理");
    }
    public void remind(long project){
        var p=project(project);long manager=num(p.get("managerUserId"));if(manager<=0||!Set.of("pending","rejected","withdrawn").contains(text(p.get("launchStatus")))||Set.of("draft","paused","completed","cancelled").contains(text(p.get("status"))))return;
        String key="project-launch:"+project,title="项目待提交办理："+text(p.get("name"));
        if(!reminders.business(REMINDER,num(p.get("tenantId")),project,manager,title,project+":"+manager+":"+p.get("launchRequestId")+":"+p.get("launchStatus"))){cancelReminder(project);return;}
        db.jdbc().update("UPDATE oa_todo SET status='cancelled' WHERE tenant_id=? AND business_type=? AND business_id=? AND user_id<>? AND status='todo'",p.get("tenantId"),REMINDER,project,manager);
        db.jdbc().update("UPDATE oa_todo SET status='todo',title=? WHERE tenant_id=? AND business_type=? AND business_id=? AND user_id=? AND task_id=?",title.substring(0,Math.min(200,title.length())),p.get("tenantId"),REMINDER,project,manager,key);
        db.jdbc().update("INSERT INTO oa_todo(tenant_id,user_id,title,business_type,business_id,task_id,status) SELECT ?,?,?,?,?,?,'todo' WHERE NOT EXISTS(SELECT 1 FROM oa_todo WHERE tenant_id=? AND business_type=? AND business_id=? AND user_id=? AND task_id=?)",p.get("tenantId"),manager,title.substring(0,Math.min(200,title.length())),REMINDER,project,key,p.get("tenantId"),REMINDER,project,manager,key);
    }
    public void created(long id){remind(id);}
    public void cancelReminder(long id){db.jdbc().update("UPDATE oa_todo SET status='cancelled' WHERE tenant_id=? AND business_type=? AND business_id=? AND status='todo'",tenant(),REMINDER,id);}
    public void validate(WorkflowActionContext c){
        if(c.moduleId()!=341802||!ACTION.equals(c.actionCode())||!HANDLER.equals(c.handlerKey()))throw new ApiException(403,"项目办理入口不匹配");
        var p=project(num(c.payload().get("projectId")));eligible(p);
        if(c.requestId()==0){
            if(num(p.get("managerUserId"))!=AuthContext.userId())throw new ApiException(403,"仅当前项目负责人可以提交项目办理");
            if(!participation.personalAccess(AuthContext.userId())||!system.hasModuleAction(AuthContext.userId(),341802,ACTION))throw new ApiException(403,"没有提交项目办理权限");
            db.revision(p,c.payload());
            if(!Set.of("pending","rejected","withdrawn").contains(text(p.get("launchStatus")))||"running".equals(p.get("workflowStatus")))throw new ApiException(409,"项目办理已提交或完成，请勿重复提交");
            if(!c.payload().containsKey("_workflowDefinition")||bindings.activeDesign(1,341802,ACTION).isEmpty())throw new ApiException(409,"请先为项目空间的“提交项目办理”发布并启用流程");
            Object definition=c.payload().get("_workflowDefinition");String note=limited(c.payload().get("note"),4000,"办理说明");c.payload().clear();c.payload().put("_workflowDefinition",definition);c.payload().put("note",note);
            for(String key:List.of("projectId","customerId","contractId","managerUserId"))c.payload().put(key,key.equals("projectId")?p.get("id"):p.get(key));
            c.payload().put("submitterId",AuthContext.userId());c.payload().put("projectName",p.get("name"));c.payload().put("title","项目办理："+text(p.get("name")));c.payload().put("deliveryProjectLaunch",true);
            c.payload().put("_workflowDisplay",List.of(Map.of("label","项目名称","value",p.get("name")),Map.of("label","项目编号","value",p.get("code")),Map.of("label","办理说明","value",note.isBlank()?"负责人已核对项目资料，按当前流程提交办理":note)));
        }else if(num(p.get("launchRequestId"))!=c.requestId()||!"running".equals(p.get("launchStatus"))||num(p.get("managerUserId"))!=num(c.payload().get("managerUserId")))throw new ApiException(409,"项目办理申请或负责人已变化，请刷新");
    }
    public void submitted(WorkflowActionContext c){
        db.jdbc().update("UPDATE oa_delivery_project SET launch_status='running',launch_request_id=?,workflow_request_id=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=? AND tenant_id=?",c.requestId(),c.requestId(),c.payload().get("projectId"),tenant());
        db.jdbc().update("UPDATE oa_todo SET status='done' WHERE tenant_id=? AND business_type=? AND business_id=? AND status='todo'",tenant(),REMINDER,c.payload().get("projectId"));
        event(c,"launch_submit","提交项目办理");
    }
    public void returned(WorkflowActionContext c,String state){
        int changed=db.jdbc().update("UPDATE oa_delivery_project SET launch_status=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=? AND tenant_id=? AND launch_request_id=? AND launch_status='running'",state,c.payload().get("projectId"),tenant(),c.requestId());
        if(changed>0){event(c,"launch_"+state,state.equals("rejected")?"项目办理已退回":"项目办理已撤回");remind(num(c.payload().get("projectId")));}
    }
    public Object approved(WorkflowActionContext c){validate(c);db.jdbc().update("UPDATE oa_delivery_project SET launch_status='approved',revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=? AND tenant_id=? AND launch_request_id=?",c.payload().get("projectId"),tenant(),c.requestId());event(c,"launch_approved","项目办理流程已通过");return Map.of("projectId",c.payload().get("projectId"));}
    private void event(WorkflowActionContext c,String type,String title){db.jdbc().update("INSERT INTO oa_delivery_project_event(project_id,event_type,content,payload_json,operator_id) VALUES(?,?,?,?,?)",c.payload().get("projectId"),type,title,db.json(Map.of("requestId",c.requestId())),c.payload().get("submitterId"));}
    public Map<String,Object> permissions(Map<String,Object> row){
        var p=project(num(row.get("id")),false);
        boolean manager=num(p.get("managerUserId"))==AuthContext.userId(),grant=participation.personalAccess(AuthContext.userId())&&system.hasModuleAction(AuthContext.userId(),341802,ACTION),state=Set.of("pending","rejected","withdrawn").contains(text(p.get("launchStatus")));
        String reason="";try{eligible(p);}catch(ApiException e){reason=e.getMessage();}
        boolean configured=!bindings.activeDesign(1,341802,ACTION).isEmpty()&&db.jdbc().queryForObject("SELECT COUNT(*) FROM sys_module_action WHERE module_id=341802 AND action_code=? AND flow_design_enabled=1 AND status='0'",Integer.class,ACTION)>0;
        return Map.of("canSubmit",manager&&grant&&state&&reason.isEmpty()&&!"running".equals(p.get("workflowStatus")),"configured",configured,"isManager",manager,"reason",!reason.isEmpty()?reason:!manager?"请由当前项目负责人提交":!grant?"需要项目空间的“提交项目办理”权限":"");
    }
}
