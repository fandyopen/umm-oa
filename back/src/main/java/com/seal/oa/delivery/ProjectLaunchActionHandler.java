package com.seal.oa.delivery;
import com.seal.oa.workflow.*;
import org.springframework.stereotype.Component;
import java.util.Set;

@Component
public class ProjectLaunchActionHandler implements WorkflowActionHandler {
    private final ProjectLaunchService service;
    public ProjectLaunchActionHandler(ProjectLaunchService service){this.service=service;}
    @Override public Set<String> handlerKeys(){return Set.of(ProjectLaunchService.HANDLER);}
    @Override public boolean supportsAction(long module,String action){return module==341802&&ProjectLaunchService.ACTION.equals(action);}
    @Override public void validate(WorkflowActionContext c){service.validate(c);}
    @Override public void submitted(WorkflowActionContext c){service.submitted(c);}
    @Override public void workflowStateChanged(WorkflowActionContext c,String instance,String status,String task,String name){if("审批未通过".equals(status))service.returned(c,"rejected");}
    @Override public void withdrawn(WorkflowActionContext c,String instance,String task,String reason){service.returned(c,"withdrawn");}
    @Override public void validateCompletion(WorkflowActionContext c,String instance,String task,boolean pass,String comment,Long operator){if(pass&&com.seal.oa.recruitment.RecruitmentService.num(c.payload().get("submitterId"))==operator&&!WorkflowApprovalContext.allowsSelfApproval(operator))throw new com.seal.oa.common.ApiException(403,"不能审批本人提交的项目办理申请");if(pass)service.validate(c);}
    @Override public Object execute(WorkflowActionContext c){return service.approved(c);}
}
