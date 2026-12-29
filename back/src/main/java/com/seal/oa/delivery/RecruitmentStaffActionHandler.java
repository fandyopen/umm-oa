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
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<com.seal.oa.hr.ProjectWorkforceService> people;
    private boolean batch(WorkflowActionContext c){return "projectStaff".equals(c.payload().get("staffBatch"));}
    @Override public Set<String> handlerKeys(){return Set.of("delivery.recruit.staff");}
    @Override public boolean supportsAction(long module,String action){return module==341802 && "recruit_staff".equals(action);}
    @Override public void validate(WorkflowActionContext c){if(!supportsAction(c.moduleId(),c.actionCode()))throw new ApiException(400,"增员执行器仅用于项目增员");if(batch(c))people.getObject().validateStaffBatch(c);else service.validate(c);}
    @Override public void submitted(WorkflowActionContext c){if(!batch(c))service.submitted(c);}
    @Override public Object execute(WorkflowActionContext c){return batch(c)?people.getObject().approveStaffBatch(c):service.execute(c);}
    @Override public void withdrawn(WorkflowActionContext c,String instance,String task,String reason){if(!batch(c))service.returned(c);}
    @Override public void workflowStateChanged(WorkflowActionContext c,String instance,String state,String task,String name){if(!batch(c)&&"审批未通过".equals(state))service.returned(c);}
}
