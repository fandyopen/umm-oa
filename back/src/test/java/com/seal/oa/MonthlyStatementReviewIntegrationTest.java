package com.seal.oa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.oa.CustomerFinanceService;
import com.seal.oa.oa.DocumentLifecycleService;
import com.seal.oa.workflow.WorkflowActionContext;
import com.seal.oa.workflow.WorkflowActionService;
import com.seal.oa.workflow.WorkflowActionRequestService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:statement_review;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@Transactional
class MonthlyStatementReviewIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired CustomerFinanceService finance;
    @Autowired DocumentLifecycleService lifecycle;
    @Autowired WorkflowActionService actions;
    @Autowired WorkflowActionRequestService requests;
    @Autowired com.seal.oa.lowcode.LowCodeWorkflowService workflow;
    @Autowired ObjectMapper json;
    long customer,contract,project,form;String original;
    final long reviewer=99898;
    long number(Object value){return ((Number)value).longValue();}
    void admin(){AuthContext.set(new AuthContext.CurrentUser(1L,"13610316814"));}
    @BeforeEach void prepare() throws Exception {
        admin();
        jdbc.update("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('账单核对测试客户',1,'0','0')");customer=jdbc.queryForObject("SELECT MAX(id) FROM oa_merchant",Long.class);
        var config=Map.of("recruitmentRequired",false,"payrollService",true,"managementFeeUnit","m");
        var snapshot=Map.of("billingMode","monthly","serviceType","full_risk_transfer","serviceFeeRule","Fee1","settlementTemplate","unit_price_quantity","serviceConfig",config,"amount",0,"startDate","2026-01-01","endDate","2027-12-31","feeTerms",List.of());
        jdbc.update("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,status,effective_version,billing_mode,start_date,end_date,terms_json) VALUES(?,'REVIEW-CONTRACT','核对合同','full_risk_transfer','active',1,'monthly','2026-01-01','2027-12-31','[]')",customer);
        contract=jdbc.queryForObject("SELECT MAX(id) FROM oa_crm_contract",Long.class);
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',1,1)",contract,json.writeValueAsString(snapshot));
        jdbc.update("INSERT INTO oa_delivery_project(customer_id,contract_id,code,name,manager_user_id,target_date,status,create_by) VALUES(?,?,'REVIEW-PROJECT','核对项目',1,'2027-12-31','active',1)",customer,contract);
        project=jdbc.queryForObject("SELECT MAX(id) FROM oa_delivery_project",Long.class);
        var details=Map.of("employeeCostVersion",2,"billQuoteVersion",2,"contractVersion",1,"serviceConfig",config,"serviceFeeRule","Fee1",
                "lines",List.of(Map.of("lineId","A","name","驻场岗位","quantity",2,"unitPrice",100,"otherFees",3000)),
                "payrollRows",List.of(Map.of("name","原始员工","phone","13800009898","billingLineId","A","grossPay",2500)));
        original=json.writeValueAsString(details);
        jdbc.update("INSERT INTO oa_project_service_form(project_id,service_month,settlement_template,contract_version,details_json,status,create_by) VALUES(?,'2026-11','unit_price_quantity',1,?,'active',1)",project,original);
        form=jdbc.queryForObject("SELECT MAX(id) FROM oa_project_service_form",Long.class);
    }
    @AfterEach void clear(){AuthContext.clear();}
    @Test void oldPayrollFormsNeedNoNewMarkerAndOldDraftAmountsMustBeReviewedBeforeConfirmation(){
        var draft=draft(true);long statement=number(draft.get("id"));
        assertEquals(new BigDecimal("5700.00"),draft.get("amount"));
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET amount=3200 WHERE id=?",statement);
        assertTrue(assertThrows(ApiException.class,()->submit(statement)).getMessage().contains("核对"));
        var refreshed=finance.saveMonthlyStatement(statement,Map.of("contractId",contract,"revision",current(statement).get("revision"),"dueDate","2026-12-20","statementAttachment",proof()));
        assertEquals(new BigDecimal("5700.00"),refreshed.get("amount"));submit(statement);
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET amount=3200 WHERE id=?",statement);
        assertEquals(new BigDecimal("3200.00"),current(statement).get("amount"));
        assertEquals(original,jdbc.queryForObject("SELECT details_json FROM oa_project_service_form WHERE id=?",String.class,form));
    }
    Map<String,Object> draft(boolean attachment){return finance.saveMonthlyStatement(0,Map.of("sourceFormId",form,"dueDate","2026-12-20","statementAttachment",attachment?proof():"[]"));}
    String proof(){return "[{\"name\":\"客户确认账单.pdf\",\"fileName\":\"/profile/test/statement-review.pdf\"}]";}
    Map<String,Object> current(long statement){return finance.monthlyStatementDetail(statement);}
    Map<String,Object> submit(long statement){return actions.execute(new LinkedHashMap<>(Map.of("moduleId",341400,"actionCode","statement_confirm","submissionKey","statement_"+UUID.randomUUID(),"payload",Map.of("statementId",statement,"revision",current(statement).get("revision")))));}

    @Test void financialEditsAreAnAuditedCopyAndDraftsNeverEnterReceivablesOrInvoicing() throws Exception {
        var saved=draft(false);long statement=number(saved.get("id"));
        assertEquals("draft",saved.get("status"));assertEquals(true,saved.get("canEdit"));assertEquals(false,saved.get("canInvoice"));
        assertTrue(((List<?>)finance.ledger(Map.of()).get("rows")).isEmpty());
        assertThrows(ApiException.class,()->submit(statement));
        assertThrows(ApiException.class,()->finance.save("invoice",0,Map.of("contractId",contract,"termKey",saved.get("termKey"),"amount",100,"invoiceTitle","客户","createToken",UUID.randomUUID().toString())));
        assertThrows(ApiException.class,()->finance.saveMonthlyStatement(statement,Map.of("contractId",contract,"revision",saved.get("revision"),"dueDate","2026-12-21","settlementDetails",Map.of("payrollRows",List.of(Map.of("name","伪造员工","grossPay",999999))))));
        var edits=Map.of("billQuoteVersion",99,"serviceFeeRule","Fee5","serviceConfig",Map.of("serviceFeePercent",99),
                "lines",List.of(Map.of("lineId","B","name","财务合并计费岗位","quantity",3,"unitPrice",110,"otherFees",3000)),"taxAmount",50,"additionalCost",25);
        var body=new LinkedHashMap<String,Object>(Map.of("contractId",contract,"revision",saved.get("revision"),"dueDate","2026-12-21","statementAttachment",proof(),"settlementDetails",edits));
        var updated=finance.saveMonthlyStatement(statement,body);
        assertEquals(new BigDecimal("5830.00"),updated.get("amount"));assertEquals(new BigDecimal("2575.00"),updated.get("directCostAmount"));
        var actual=json.readTree(String.valueOf(updated.get("settlementDetailsJson")));
        assertEquals("Fee1",actual.path("serviceFeeRule").asText());assertEquals(2,actual.path("billQuoteVersion").asInt());
        assertEquals("原始员工",actual.path("payrollRows").get(0).path("name").asText());assertEquals(2500,actual.path("payrollRows").get(0).path("grossPay").asInt());
        assertEquals(original,jdbc.queryForObject("SELECT details_json FROM oa_project_service_form WHERE id=?",String.class,form));
        assertEquals(original,jdbc.queryForObject("SELECT source_snapshot_json FROM oa_crm_contract_monthly_settlement WHERE id=?",String.class,statement));
        assertTrue(String.valueOf(updated.get("sourceBillingSummary")).contains("驻场岗位"));
        assertThrows(ApiException.class,()->finance.saveMonthlyStatement(statement,body));
        var changedIdentity=new LinkedHashMap<>(body);changedIdentity.put("revision",updated.get("revision"));changedIdentity.put("serviceMonth","2026-12");assertThrows(ApiException.class,()->finance.saveMonthlyStatement(statement,changedIdentity));
        submit(statement);assertEquals("active",current(statement).get("status"));assertEquals(false,current(statement).get("canEdit"));
        assertEquals(1,((List<?>)finance.ledger(Map.of()).get("rows")).size());assertEquals(true,current(statement).get("canInvoice"));
        assertThrows(ApiException.class,()->finance.saveMonthlyStatement(statement,new LinkedHashMap<>(Map.of("contractId",contract,"revision",current(statement).get("revision")))));
        finance.reopenMonthlyStatement(statement,Map.of("revision",current(statement).get("revision")));
        assertEquals("draft",current(statement).get("status"));assertTrue(((List<?>)finance.ledger(Map.of()).get("rows")).isEmpty());
        assertEquals(original,jdbc.queryForObject("SELECT details_json FROM oa_project_service_form WHERE id=?",String.class,form));
        assertTrue(((List<?>)current(statement).get("history")).size()>=4);
    }

    @Test void downstreamFinanceRecordsBlockReopeningUntilTheyAreHandled() {
        long statement=number(draft(true).get("id"));submit(statement);var row=current(statement);
        var invoice=finance.save("invoice",0,Map.of("contractId",contract,"termKey",row.get("termKey"),"amount",100,"invoiceTitle","客户","createToken",UUID.randomUUID().toString()));
        assertEquals(false,current(statement).get("canReopen"));assertThrows(ApiException.class,()->finance.reopenMonthlyStatement(statement,Map.of("revision",current(statement).get("revision"))));
        finance.operate(number(invoice.get("id")),"void",Map.of("revision",invoice.get("revision")));
        assertEquals(true,current(statement).get("canReopen"));
        finance.reopenMonthlyStatement(statement,Map.of("revision",current(statement).get("revision")));assertEquals("draft",current(statement).get("status"));
    }

    void configureFlow() throws Exception {
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(?,'财务核对审批人','statement_reviewer','1')",reviewer);
        jdbc.update("INSERT INTO sys_user(user_id,user_name,nick_name,password,dept_id,status,del_flag) SELECT ?,'statement-reviewer','账单审批人',password,dept_id,'0','0' FROM sys_user WHERE user_id=4",reviewer);
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",reviewer,reviewer);
        jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",reviewer,customer);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341400)",reviewer);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341400,'approve')",reviewer);
        var process=Map.of("nodes",List.of(Map.of("id","start","type","start","name","开始"),Map.of("id","approve","type","approval","name","财务核对","approver","statement-reviewer"),Map.of("id","end","type","end","name","结束")),"edges",List.of(Map.of("source","start","target","approve"),Map.of("source","approve","target","end")));
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('statement-review-flow',1,1,341400,'账单确认',?,'published')",json.writeValueAsString(process));
        jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341400,'statement_confirm','statement-review-flow',1)");
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341400 AND action_code='statement_confirm'");
    }
    void decide(Map<String,Object> response,boolean pass){AuthContext.set(new AuthContext.CurrentUser(reviewer,"statement-reviewer"));workflow.complete(Map.of("taskId",response.get("taskId"),"instanceId",response.get("instanceId"),"variables",Map.of("pass",pass,"comment","")),reviewer);admin();}

    @Test void configuredApprovalFreezesTheReviewedBillAndSupportsReturnWithdrawalAndResubmission() throws Exception {
        configureFlow();long statement=number(draft(true).get("id"));var first=submit(statement);
        assertEquals("pendingApproval",first.get("status"));assertEquals("approving",current(statement).get("status"));assertTrue(((List<?>)finance.ledger(Map.of()).get("rows")).isEmpty());
        var snapshot=requests.payload(number(first.get("requestId")));assertEquals(true,snapshot.get("monthlyStatementReview"));assertTrue(snapshot.containsKey("_workflowDisplay"));
        assertEquals(proof(),snapshot.get("attachment"));assertTrue(snapshot.containsKey("_workflowDefinition"));
        assertTrue(snapshot.toString().contains("13800009898"));assertTrue(snapshot.toString().contains("原始员工"));assertFalse(snapshot.toString().contains("bankAccount"));
        assertThrows(ApiException.class,()->finance.saveMonthlyStatement(statement,Map.of("contractId",contract,"revision",current(statement).get("revision"))));
        decide(first,false);assertEquals("rejected",current(statement).get("status"));assertEquals(true,current(statement).get("canEdit"));
        var second=submit(statement);assertEquals("approving",current(statement).get("status"));
        lifecycle.withdraw("statement",statement,Map.of("revision",current(statement).get("revision")));assertEquals("draft",current(statement).get("status"));
        var third=submit(statement);decide(third,true);assertEquals("active",current(statement).get("status"));assertEquals(1,((List<?>)finance.ledger(Map.of()).get("rows")).size());
        assertEquals(original,jdbc.queryForObject("SELECT details_json FROM oa_project_service_form WHERE id=?",String.class,form));
        AuthContext.set(new AuthContext.CurrentUser(reviewer,"statement-reviewer"));assertThrows(ApiException.class,()->submit(statement));
    }
}
