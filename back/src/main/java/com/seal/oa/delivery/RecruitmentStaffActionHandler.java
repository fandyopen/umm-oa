package com.seal.oa.delivery;
import com.seal.oa.common.ApiException;
import com.seal.oa.workflow.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.Set;
@Component @Transactional
public class RecruitmentStaffActionHandler implements WorkflowActionHandler {
    private final ProjectRecruitmentService service;
    public RecruitmentStaffActionHandler(ProjectRecruitmentService service){this.service=service;}
    @Override public Set<String> handlerKeys(){return Set.of("delivery.recruit.staff");}
    @Override public boolean supportsAction(long module,String action){return module==341802;}
    @Override public void validate(WorkflowActionContext c){if(c.moduleId()!=341802)throw new ApiException(400,"增员执行器仅用于项目管理");service.validate(c);}
    @Override public void submitted(WorkflowActionContext c){service.submitted(c);}
    @Override public Object execute(WorkflowActionContext c){return service.execute(c);}
    @Override public void withdrawn(WorkflowActionContext c,String instance,String task,String reason){service.returned(c);}
    @Override public void workflowStateChanged(WorkflowActionContext c,String instance,String state,String task,String name){if("审批未通过".equals(state))service.returned(c);}
}
