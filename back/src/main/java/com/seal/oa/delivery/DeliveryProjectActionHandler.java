package com.seal.oa.delivery;

import com.seal.oa.common.ApiException;
import com.seal.oa.workflow.*;
import org.springframework.stereotype.Component;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class DeliveryProjectActionHandler implements WorkflowActionHandler {
    private final DeliveryProjectService service;
    public DeliveryProjectActionHandler(DeliveryProjectService service) { this.service=service; }
    @Override public Set<String> handlerKeys() { return Set.of("add","edit","assign_manager","assign","accept","jobs","unlink_job","assign_job","followup","service_followup","status").stream().map(key -> "delivery.project."+key).collect(Collectors.toSet()); }
    @Override public boolean supportsAction(long moduleId,String action) { return moduleId==DeliveryProjectService.LEDGER || moduleId==DeliveryProjectService.MY_PROJECTS; }
    @Override public void validate(WorkflowActionContext c) {
        if (!supportsAction(c.moduleId(),c.actionCode()) || !handlerKeys().contains(c.handlerKey())) throw new ApiException(400,"项目执行器与页面不匹配");
        if (c.moduleId()==DeliveryProjectService.MY_PROJECTS
                && !Set.of("accept","jobs","unlink_job","assign_job").stream().map(key -> "delivery.project."+key).collect(Collectors.toSet()).contains(c.handlerKey())
                && !(c.requestId() > 0 && c.handlerKey().equals("delivery.project.followup"))) throw new ApiException(403,"我的项目不支持该管理操作");
        service.validate(c);
    }
    @Override public void submitted(WorkflowActionContext c) { service.submitted(c); }
    @Override public void workflowStateChanged(WorkflowActionContext c,String instance,String state,String task,String taskName) {
        if("审批未通过".equals(state)) service.serviceJobState(c,"rejected");
    }
    @Override public void withdrawn(WorkflowActionContext c,String instance,String task,String reason) { service.withdrawn(c,reason); }
    @Override public void validateCompletion(WorkflowActionContext c,String instance,String task,boolean pass,String comment,Long operator) {
        if (pass && com.seal.oa.recruitment.RecruitmentService.num(c.payload().get("submitterId")) == operator
                && !WorkflowApprovalContext.allowsSelfApproval(operator)) throw new ApiException(403,"不能审批本人提交的项目操作");
        if (pass) service.validate(c);
    }
    @Override public void validateApprovalFields(WorkflowActionContext c, java.util.Map<String,Object> fields, Long operator) {
        service.validateApprovalFields(c, fields, operator);
    }
    @Override public Object execute(WorkflowActionContext c) { return service.execute(c); }
}
