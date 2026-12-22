package com.seal.oa.delivery;
import com.seal.oa.workflow.*;
import org.springframework.stereotype.Component;
import java.util.*;
@Component
public class SplitHandoverActionHandler implements WorkflowActionHandler {
    private final SplitHandoverService service;
    public SplitHandoverActionHandler(SplitHandoverService service){this.service=service;}
    public Set<String> handlerKeys(){return Set.of("delivery.handover.review","delivery.handover.assign");}
    public boolean supportsAction(long module,String action){return module==341807&&Set.of("submit","assign").contains(action);}
    public void validate(WorkflowActionContext c){service.validate(c);}
    public void submitted(WorkflowActionContext c){service.submitted(c);}
    public Object execute(WorkflowActionContext c){return service.completed(c);}
    public void validateApprovalFields(WorkflowActionContext c,Map<String,Object> fields,Long operator){service.fields(c,fields);}
    public void validateCompletion(WorkflowActionContext c,String instance,String task,boolean pass,String comment,Long operator){service.completion(c,instance,task,pass,operator);}
    public void workflowStateChanged(WorkflowActionContext c,String instance,String state,String task,String name){service.state(c,state,task);}
    public void withdrawn(WorkflowActionContext c,String instance,String task,String reason){service.withdrawn(c);}
}
