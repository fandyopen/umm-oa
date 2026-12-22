package com.seal.oa.delivery;
import com.seal.oa.workflow.*;
import org.springframework.stereotype.Component;
import java.util.*;
@Component
public class StandaloneHandoverActionHandler implements WorkflowActionHandler {
    private final HandoverWorkflowService service;
    public StandaloneHandoverActionHandler(HandoverWorkflowService service){this.service=service;}
    public Set<String> handlerKeys(){return Set.of("delivery.handover.submit");}
    public boolean supportsAction(long module,String action){return module==341807&&"submit".equals(action);}
    public void validate(WorkflowActionContext c){service.validate(c);}
    public void submitted(WorkflowActionContext c){service.submitted(c);}
    public Object execute(WorkflowActionContext c){return service.approved(c);}
    public void validateApprovalFields(WorkflowActionContext c,Map<String,Object> fields,Long operator){service.fields(c,fields);}
    public void validateCompletion(WorkflowActionContext c,String instance,String task,boolean pass,String comment,Long operator){service.completion(c,instance,task,pass,operator);}
    public void workflowStateChanged(WorkflowActionContext c,String instance,String state,String task,String name){service.state(c,instance,state,task);}
    public void withdrawn(WorkflowActionContext c,String instance,String task,String reason){service.withdrawn(c);}
}
