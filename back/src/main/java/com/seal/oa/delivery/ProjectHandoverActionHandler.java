package com.seal.oa.delivery;
import com.seal.oa.common.ApiException;
import com.seal.oa.workflow.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
@Component @Transactional
public class ProjectHandoverActionHandler implements WorkflowActionHandler {
    private final ProjectSpaceService space;
    public ProjectHandoverActionHandler(ProjectSpaceService space){this.space=space;}
    @Override public Set<String> handlerKeys(){return Set.of("delivery.space.handover");}
    @Override public boolean supportsAction(long module,String action){return module==341802;}
    @Override public void validate(WorkflowActionContext c){if(!supportsAction(c.moduleId(),c.actionCode()))throw new ApiException(400,"交接执行器仅用于项目管理");space.validate(c);}
    @Override public void submitted(WorkflowActionContext c){space.submitted(c);}
    @Override public Object execute(WorkflowActionContext c){return space.execute(c);}
    @Override public void workflowStateChanged(WorkflowActionContext c,String instance,String state,String task,String name){if("审批未通过".equals(state))space.returned(c,false);}
    @Override public void withdrawn(WorkflowActionContext c,String instance,String task,String reason){space.returned(c,true);}
    @Override public void validateCompletion(WorkflowActionContext c,String instance,String task,boolean pass,String comment,Long operator){if(pass&&com.seal.oa.recruitment.RecruitmentService.num(c.payload().get("submitterId"))==operator&&!WorkflowApprovalContext.allowsSelfApproval(operator))throw new ApiException(403,"不能审批本人提交的项目交接");if(pass)space.validate(c);}
    @Override public void validateApprovalFields(WorkflowActionContext c,Map<String,Object> fields,Long operator){space.approvalFields(c,fields);}
}
