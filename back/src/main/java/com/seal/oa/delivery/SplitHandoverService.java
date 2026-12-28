package com.seal.oa.delivery;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.lowcode.ModuleFlowBindingService;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.*;
import com.seal.oa.workflow.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;

@Service
public class SplitHandoverService {
    private final RecruitmentService db;private final SystemService system;private final HandoverWorkflowService legacy;private final ModuleFlowBindingService bindings;private final ObjectProvider<WorkflowActionService> actions;
    public SplitHandoverService(RecruitmentService db,SystemService system,HandoverWorkflowService legacy,ModuleFlowBindingService bindings,ObjectProvider<WorkflowActionService> actions){this.db=db;this.system=system;this.legacy=legacy;this.bindings=bindings;this.actions=actions;}
    private long tenant(){return system.requireCurrentUser().tenantId();}
    private Map<String,Object> record(long id,boolean lock){return db.one("SELECT h.*,m.owner_user_id,u.dept_id AS sales_dept_id FROM oa_project_handover h JOIN oa_crm_contract c ON c.id=h.contract_id AND c.tenant_id=h.tenant_id JOIN oa_merchant m ON m.id=c.customer_id AND m.tenant_id=c.tenant_id LEFT JOIN sys_user u ON u.user_id=m.owner_user_id WHERE h.id=? AND h.tenant_id=? AND h.deleted=0"+(lock?" FOR UPDATE":""),id,tenant());}
    public boolean canAssign(Map<String,Object> h){
        if(!Set.of("approved","assign_rejected","assignment_withdrawn").contains(text(h.get("status")))
                ||num(h.get("reviewRequestId"))==0||!system.hasModuleAction(AuthContext.userId(),341807,"assign"))return false;
        if(system.isUnrestricted(AuthContext.userId())||num(h.get("managerApproverId"))==AuthContext.userId())return true;
        // A start/end review has no human approver to record. In that case the
        // project manager remains the business owner who may start assignment.
        if(num(h.get("managerApproverId"))==0&&db.jdbc().queryForObject("""
                SELECT COUNT(*) FROM oa_delivery_project
                WHERE tenant_id=? AND contract_id=? AND COALESCE(deleted,0)=0
                  AND (manager_user_id=? OR create_by=?)
                """,Integer.class,tenant(),h.get("contractId"),AuthContext.userId(),AuthContext.userId())>0)return true;
        return db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_approval_decision d JOIN oa_process_task t ON t.id=d.task_id JOIN oa_workflow_request w ON w.process_instance_id=t.instance_id WHERE w.id=? AND w.tenant_id=? AND d.operator_id=?",Integer.class,h.get("reviewRequestId"),tenant(),AuthContext.userId())>0;
    }
    public List<Map<String,Object>> assignmentPeople(long id){var h=record(id,false);if(!canAssign(h))throw new ApiException(403,"请由交接审批的项目经理在审批通过后分配负责人");return db.rows("SELECT u.user_id AS id,u.nick_name AS name,d.dept_name FROM sys_user u LEFT JOIN sys_dept d ON d.dept_id=u.dept_id WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND "+MemberIdentity.internalCondition("u"),tenant()).stream().filter(u->{try{legacy.internal(u.get("id"),true);return true;}catch(ApiException e){return false;}}).toList();}
    @Transactional public Map<String,Object> assign(long id,Map<String,Object> body){if(bindings.activeDesign(1,341807,"assign").isEmpty())throw new ApiException(409,"请先发布并启用“分配项目负责人”的办理流程");return actions.getObject().execute(Map.of("moduleId",341807,"actionCode","assign","payload",Map.of("handoverId",id,"handoverRevision",body.getOrDefault("revision",-1),"title","分配办理："+text(record(id,false).get("title")),"projectOperatorUserId",body.getOrDefault("projectOperatorUserId",0))));}
    public void validate(WorkflowActionContext c){
        var h=record(num(c.payload().get("handoverId")),true);boolean review="submit".equals(c.actionCode());
        if(c.requestId()==0){
            var design=bindings.activeDesign(1,341807,c.actionCode());if(design.isEmpty())throw new ApiException(409,"请先发布并启用当前按钮的流程");HandoverSplitDefinition.validate(db.object(design.get("process_data")),c.actionCode());
            db.revision(h,Map.of("revision",c.payload().getOrDefault("handoverRevision",-1)));
            if(review){if(!system.hasModuleAction(AuthContext.userId(),341807,"submit")||!legacy.related(h))throw new ApiException(403,"没有提交交接审批权限");if(!Set.of("draft","rejected","withdrawn","submitted").contains(text(h.get("status")))||("submitted".equals(h.get("status"))&&num(h.get("workflowRequestId"))>0))throw new ApiException(409,"交接单已经提交或通过审批，请勿重复提交");}
            else if(!canAssign(h))throw new ApiException(409,"请先完成交接审批，并由项目经理分配；正在办理时不能重复分配");
            long owner=review?0:legacy.internal(c.payload().get("projectOperatorUserId"),true);Object frozen=c.payload().get("_workflowDefinition");c.payload().clear();c.payload().put("_workflowDefinition",frozen);c.payload().put("handoverId",h.get("id"));c.payload().put("contractId",h.get("contractId"));c.payload().put("submitterId",AuthContext.userId());c.payload().put("salesUserId",h.get("ownerUserId"));c.payload().put("standaloneHandover",true);c.payload().put("handoverPhase",review?"review":"assignment");c.payload().put("title",(review?"交接审批：":"分配办理：")+h.get("title"));c.payload().put("handoverData",db.object(h.get("dataJson")));c.payload().put("_workflowDisplay",List.of(Map.of("label","交接主题","value",h.get("title"))));
            if(!review){c.payload().put("projectOperatorUserId",owner);c.payload().put("reviewRequestId",h.get("reviewRequestId"));if(num(h.get("projectId"))>0)c.payload().put("projectId",h.get("projectId"));}
        }else{
            long current=num(h.get(review?"reviewRequestId":"assignmentRequestId"));if(current!=c.requestId()||!Set.of("approving","handling","backoffice").contains(text(h.get("status"))))throw new ApiException(409,"交接流程状态已变化，请刷新");
        }
    }
    public void submitted(WorkflowActionContext c){boolean review="submit".equals(c.actionCode());
        if(review)db.jdbc().update("UPDATE oa_project_handover SET status='approving',workflow_request_id=?,review_request_id=?,assignment_request_id=NULL,submit_by=?,submit_time=CURRENT_TIMESTAMP,operator_user_id=NULL,manager_approver_id=NULL,handler_user_id=NULL,revision=revision+1 WHERE id=?",c.requestId(),c.requestId(),AuthContext.userId(),c.payload().get("handoverId"));
        else db.jdbc().update("UPDATE oa_project_handover SET status='handling',workflow_request_id=?,assignment_request_id=?,operator_user_id=?,handler_user_id=NULL,revision=revision+1 WHERE id=?",c.requestId(),c.requestId(),c.payload().get("projectOperatorUserId"),c.payload().get("handoverId"));
    }
    public void fields(WorkflowActionContext c,Map<String,Object> fields){if("submit".equals(c.actionCode()))throw new ApiException(403,"审批节点只填写审批意见，负责人请在审批通过后分配");if(fields.containsKey("projectOperatorUserId"))throw new ApiException(403,"负责人由项目经理确认分配，办理中不能改写");legacy.fields(c,fields);}
    public void completion(WorkflowActionContext c,String instance,String task,boolean pass,Long operator){validate(c);if("submit".equals(c.actionCode())&&pass&&num(c.payload().get("submitterId"))==operator&&!WorkflowApprovalContext.allowsSelfApproval(operator))throw new ApiException(403,"不能审批本人提交的交接单");}
    public Object completed(WorkflowActionContext c){validate(c);if("assign".equals(c.actionCode()))return legacy.approved(c);
        if (WorkflowHandlingForm.startEndOnly(db.object(db.object(c.payload().get("_workflowDefinition")).get("processData")))) {
            db.jdbc().update("UPDATE oa_project_handover SET status='approved',manager_approver_id=NULL,revision=revision+1 WHERE id=? AND review_request_id=?",c.payload().get("handoverId"),c.requestId());
            return Map.of("handoverId", c.payload().get("handoverId"), "status", "approved");
        }
        var reviewers=db.rows("SELECT t.assignee_id FROM oa_workflow_request w JOIN oa_process_task t ON t.id=w.process_task_id WHERE w.id=? AND w.tenant_id=?",c.requestId(),tenant());long manager=reviewers.isEmpty()?AuthContext.userId():num(reviewers.get(0).get("assigneeId"));
        db.jdbc().update("UPDATE oa_project_handover SET status='approved',manager_approver_id=?,revision=revision+1 WHERE id=? AND review_request_id=?",manager,c.payload().get("handoverId"),c.requestId());return Map.of("handoverId",c.payload().get("handoverId"),"status","approved");
    }
    public void state(WorkflowActionContext c,String state,String task){String status;if("审批未通过".equals(state))status="submit".equals(c.actionCode())?"rejected":"assign_rejected";else if("submit".equals(c.actionCode()))status="approving";else{var node=HandoverSplitDefinition.nodes(db.object(db.object(c.payload().get("_workflowDefinition")).get("processData"))).stream().filter(n->task.contains("::"+n.get("id")+"::")).findFirst().orElse(Map.of());status=HandoverSplitDefinition.EXECUTOR.equals(HandoverSplitDefinition.action(node))?"backoffice":"handling";}
        db.jdbc().update("UPDATE oa_project_handover SET status=?,revision=revision+1 WHERE id=? AND workflow_request_id=?",status,c.payload().get("handoverId"),c.requestId());
    }
    public void withdrawn(WorkflowActionContext c){db.jdbc().update("UPDATE oa_project_handover SET status=?,revision=revision+1 WHERE id=? AND workflow_request_id=?","submit".equals(c.actionCode())?"withdrawn":"assignment_withdrawn",c.payload().get("handoverId"),c.requestId());}
}
