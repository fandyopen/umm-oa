package com.seal.oa.workflow;

import com.seal.oa.common.ApiException;
import com.seal.oa.oa.CustomerFinanceService;
import org.springframework.stereotype.Component;
import java.util.Set;

@Component
public class MonthlyStatementActionHandler implements WorkflowActionHandler {
    private final CustomerFinanceService finance;
    public MonthlyStatementActionHandler(CustomerFinanceService finance){this.finance=finance;}
    @Override public Set<String> handlerKeys(){return Set.of("crm.finance.statement_confirm");}
    @Override public boolean supportsAction(long module,String action){return module==CustomerFinanceService.MODULE;}
    @Override public void validate(WorkflowActionContext c){if(!supportsAction(c.moduleId(),c.actionCode()))throw new ApiException(400,"账单确认执行器仅用于财务模块");finance.validateStatementConfirmation(c);}
    @Override public void submitted(WorkflowActionContext c){finance.statementSubmitted(c);}
    @Override public Object execute(WorkflowActionContext c){return finance.confirmStatement(c);}
    @Override public void workflowStateChanged(WorkflowActionContext c,String instance,String status,String task,String name){if("审批未通过".equals(status))finance.statementReturned(c,false,"");}
    @Override public void withdrawn(WorkflowActionContext c,String instance,String task,String reason){finance.statementReturned(c,true,reason);}
    @Override public void validateCompletion(WorkflowActionContext c,String instance,String task,boolean pass,String comment,Long operator){finance.validateStatementDecision(c,operator);}
}
