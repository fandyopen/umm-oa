package com.seal.oa.commission;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.hr.HrEmployeeService;
import com.seal.oa.hr.HrAttendanceService;
import com.seal.oa.hr.HrPayrollService;
import com.seal.oa.hr.HrPayrollRuleService;
import com.seal.oa.workflow.WorkflowActionRequestService;
import com.seal.oa.workflow.WorkflowActionService;
import com.seal.oa.workflow.WorkflowActionContext;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:commission_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
@Transactional
class CommissionIntegrationTest {
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @Autowired com.seal.oa.system.ModuleActionService actions;
    @Autowired CommissionService service;
    @Autowired com.seal.oa.recruitment.RecruitmentService recruitment;
    @Autowired CommissionWorkflowHandler handler;
    @Autowired WorkflowActionService workflows;
    @Autowired WorkflowActionRequestService requests;
    @Autowired HrPayrollService payroll;
    @Autowired HrEmployeeService employees;
    @Autowired HrAttendanceService attendance;
    @Autowired HrPayrollRuleService payrollRules;
    @Autowired JdbcTemplate jdbc;
    long customer,contract,job,talent,application,receipt,user,rule;
    LocalDate date=CommissionService.today().minusDays(2);
    @BeforeEach void setup() {
        AuthContext.set(new AuthContext.CurrentUser(1L,"13610316814"));
        jdbc.update("INSERT INTO sys_user(tenant_id,dept_id,user_name,nick_name,password,status,del_flag) SELECT 1,dept_id,?,'提成测试员工',password,'0','0' FROM sys_user WHERE user_id=1", "CM"+System.nanoTime());
        user=jdbc.queryForObject("SELECT MAX(user_id) FROM sys_user",Long.class);
        employees.ensure(user);
        jdbc.update("UPDATE oa_hr_employee SET account_name='提成测试员工',bank_name='测试银行',bank_account='TEST-COMMISSION' WHERE user_id=?",user);
        customer=service.insert("INSERT INTO oa_merchant(tenant_id,name,owner_user_id,status,public_pool) VALUES(1,'提成测试客户',1,'0','0')");
        contract=service.insert("INSERT INTO oa_crm_contract(tenant_id,customer_id,code,name,service_type,amount,start_date,end_date,status,terms_json,effective_version) VALUES(1,?,?,'提成测试合同','猎头',10000,?,?,'active','[]',1)",customer,"CM"+System.nanoTime(),date.minusMonths(1),date.plusYears(1));
        job=service.insert("INSERT INTO oa_recruit_job(customer_id,contract_id,owner_user_id,title,code,create_by) VALUES(?,?,1,'测试职位',?,1)",customer,contract,"CM"+System.nanoTime());
        talent=service.insert("INSERT INTO oa_recruit_talent(owner_user_id,name,create_by) VALUES(1,'测试候选人',1)");
        application=service.insert("INSERT INTO oa_recruit_application(job_id,talent_id,consultant_id,stage,actual_entry_date,guarantee_term_key,guarantee_end,guarantee_status) VALUES(?,?,?,'guarantee',?,'fee-main',?,'active')",job,talent,user,date,date.plusDays(30));
        receipt=service.insert("INSERT INTO oa_crm_contract_receipt(contract_id,term_key,amount,receipt_date) VALUES(?,'fee-main',10000,?)",contract,date);
        rule=CommissionService.number(service.saveRule(ruleBody()).get("id"));
    }
    @Test void monthlyRecruitmentAllocatesWithinProjectAndExcludesPassThroughFunds(){
        jdbc.update("UPDATE oa_crm_contract SET billing_mode='monthly' WHERE id=?",contract);
        long project=service.insert("INSERT INTO oa_delivery_project(customer_id,contract_id,code,name,target_date,create_by,status) VALUES(?,?,?,'月结招聘项目',?,1,'active')",customer,contract,"CM-P"+System.nanoTime(),date.plusMonths(1));
        jdbc.update("INSERT INTO oa_delivery_project_job(project_id,job_id) VALUES(?,?)",project,job);
        jdbc.update("UPDATE oa_recruit_application SET guarantee_term_key='monthly-recruitment-guarantee' WHERE id=?",application);
        String term="month-"+date.toString().substring(0,7).replace("-","")+"-p"+project;
        service.insert("INSERT INTO oa_crm_contract_monthly_settlement(contract_id,project_id,term_key,service_month,amount,due_date,commissionable_amount,create_by) VALUES(?,?,?,?,10000,?,1000,'test')",contract,project,term,date.toString().substring(0,7),date);
        jdbc.update("UPDATE oa_crm_contract_receipt SET term_key=? WHERE id=?",term,receipt);
        long attribution=ready();
        assertEquals(0,new BigDecimal("1000").compareTo(service.contractCash(contract,date,new ArrayList<>())));
        assertEquals(0,new BigDecimal("1000").compareTo(service.netAllocated(Map.of("receiptId",receipt,"amount",10000,"allocationDate",date),date,new ArrayList<>())));
        var source=service.receipts().stream().filter(r->CommissionService.number(r.get("id"))==receipt).findFirst().orElseThrow();
        assertEquals(project,CommissionService.number(source.get("projectId")));
        jdbc.update("DELETE FROM oa_delivery_project_job WHERE job_id=?",job);
        assertThrows(ApiException.class,()->allocate(attribution,"10000"));
    }

    @Test void legacyInvoiceAccountingKeepsItsDenominatorAndSavedBillEstimatesAreUsable() throws Exception {
        jdbc.update("UPDATE oa_crm_contract SET billing_mode='monthly' WHERE id=?",contract);
        var details=new LinkedHashMap<String,Object>(Map.of("manualEntry",true,"accountingVersion",2,"accountingConfirmed",true,"accountingBasisSource","invoice","accountingBasisAmount",5000));
        long statement=service.insert("INSERT INTO oa_crm_contract_monthly_settlement(contract_id,term_key,service_month,amount,due_date,commissionable_amount,settlement_details_json,status) VALUES(?,'fee-main',?,10000,?,500,?,'active')",contract,date.toString().substring(0,7),date,json.writeValueAsString(details));
        jdbc.update("UPDATE oa_crm_contract_receipt SET amount=2500 WHERE id=?",receipt);
        long invoice=service.insert("INSERT INTO oa_finance_record(record_type,customer_id,contract_id,term_key,amount,status,create_token) VALUES('invoice',?,?,'fee-main',5000,'confirmed',?)",customer,contract,UUID.randomUUID().toString());
        assertEquals(0,new BigDecimal("250").compareTo(service.contractCash(contract,date,new ArrayList<>())));
        assertEquals(0,new BigDecimal("250").compareTo(service.netAllocated(Map.of("receiptId",receipt,"amount",2500,"allocationDate",date),date,new ArrayList<>())));
        jdbc.update("UPDATE oa_crm_contract_receipt SET amount=10000 WHERE id=?",receipt);
        assertEquals(0,new BigDecimal("500").compareTo(service.contractCash(contract,date,new ArrayList<>())),"cash above the invoice basis cannot inflate the total commission budget");
        jdbc.update("UPDATE oa_finance_record SET amount=6000 WHERE id=?",invoice);
        assertThrows(ApiException.class,()->service.contractCash(contract,date,new ArrayList<>()));
        details.put("accountingBasisSource","estimate");details.put("accountingBasisAmount",10000);details.put("estimatedCommissionableAmount",2000);
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET settlement_details_json=? WHERE id=?",json.writeValueAsString(details),statement);
        assertEquals(0,new BigDecimal("2000").compareTo(service.contractCash(contract,date,new ArrayList<>())));
        details.put("accountingConfirmed",false);
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET settlement_details_json=? WHERE id=?",json.writeValueAsString(details),statement);
        assertThrows(ApiException.class,()->service.contractCash(contract,date,new ArrayList<>()));
        details.put("accountingConfirmed",true);details.put("accountingBasisAmount",9000);
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET settlement_details_json=? WHERE id=?",json.writeValueAsString(details),statement);
        assertThrows(ApiException.class,()->service.contractCash(contract,date,new ArrayList<>()));
    }

    @AfterEach void clear(){AuthContext.clear();}
    Map<String,Object> ruleBody(){return Map.of("name","测试比例，仅供测试","businessKind","first","effectiveDate",date.toString(),"poolRate",10,"developmentShare",30,"initialRelease",50);}
    Map<String,Object> saveAttribution(){return service.saveAttribution(application,Map.of("businessKind","first","ruleId",rule,"reason","核对开发维护及交付贡献","participants",List.of(Map.of("userId",user,"side","development","share",100),Map.of("userId",user,"side","delivery","share",100))));}
    long ready(){var d=saveAttribution();var a=(Map<String,Object>)d.get("attribution");long id=CommissionService.number(a.get("id"));service.confirmAttribution(id,Map.of("revision",a.get("revision"),"reason","双方确认贡献"),true);allocate(id,"10000");return id;}
    void allocate(long id,String amount){service.allocate(receipt,Map.of("rows",List.of(Map.of("attributionId",id,"amount",amount)),"signature",service.allocationSignature(receipt),"allocationDate",date.toString(),"reason","按实际到账分配"));}
    Map<String,Object> generate(){return service.generate(0,Map.of("period",date.toString().substring(0,7),"cutoffDate",date.toString(),"reason","月度核对"));}
    Map<String,Object> payload(Map<String,Object>b){return Map.of("batchId",b.get("id"),"revision",b.get("revision"));}
    void direct(Map<String,Object>b){var r=workflows.execute(Map.of("moduleId",341410,"actionCode","submit","payload",payload(b),"submissionKey","commission_"+b.get("id")));assertEquals("completed",r.get("status"));}
    void addBoardRole(long module){long roleId=990000L+Math.abs(System.nanoTime()%90000L);jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(?,?,?,'1')",roleId,"提成看板测试","commission_board_"+roleId);jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",user,roleId);jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,?)",roleId,module);}
    BigDecimal total(Map<String,Object>b){return ((List<Map<String,Object>>)b.get("lines")).stream().map(r->CommissionService.money(r.get("amount"))).reduce(BigDecimal.ZERO,BigDecimal::add);}
    void refund(String amount){long negative=service.insert("INSERT INTO oa_crm_contract_receipt(contract_id,term_key,amount,receipt_date) VALUES(?,'fee-main',?,?)",contract,new BigDecimal(amount).negate(),date);jdbc.update("INSERT INTO oa_finance_record(record_type,customer_id,contract_id,term_key,amount,business_date,status,original_receipt_id,receipt_id,create_token) VALUES('refund',?,?,'fee-main',?,?,'confirmed',?,?,?)",customer,contract,new BigDecimal(amount),date,receipt,negative,UUID.randomUUID().toString());}

    long regularPayrollDraft(){
        String period=date.toString().substring(0,7);
        var profile=new LinkedHashMap<String,Object>(employees.detail(user));
        profile.put("entryDate",date.withDayOfMonth(1).minusMonths(1).toString());
        employees.save(user,profile);
        var salary=employees.salary(user,Map.of("effectiveDate",date.withDayOfMonth(1).minusMonths(1).toString(),"payType","monthly","baseAmount",6000,"allowance",0,"reason","提成合并工资测试"));
        jdbc.update("UPDATE oa_hr_salary SET status='confirmed' WHERE id=?",salary.get("id"));
        var employee=employees.detail(user);var monthly=new LinkedHashMap<String,Object>();monthly.put("employeeNo",employee.get("employeeNo"));
        for(String field:List.of("requiredDays","actualDays","personalLeaveHours","sickLeaveHours","paidLeaveHours","absentDays","overtimeHours","lateCount","earlyCount","missingCount"))monthly.put(field,0);
        monthly.put("requiredDays",22);monthly.put("actualDays",22);
        var attendanceDraft=attendance.save(Map.of("period",period,"kind","monthly","fileName","提成合并测试.xlsx","fileContent",Base64.getEncoder().encodeToString("attendance".getBytes()),"rows",List.of(monthly)));
        long attendanceId=CommissionService.number(attendanceDraft.get("id"));attendance.confirm(attendanceId,Map.of("revision",attendanceDraft.get("revision")));
        int baseVersion=jdbc.queryForObject("SELECT COALESCE(MAX(version_no),0) FROM oa_hr_payroll_rule WHERE tenant_id=1",Integer.class);
        payrollRules.save(Map.of("name","提成合并测试计薪规则","effectiveMonth",period,"rules",Map.of("hoursPerDay",8,"personalPaidRate",0,"sickPaidRate",0.5,"absencePaidRate",0,"overtimeMultiplier",1.5,"latePenalty",0,"earlyPenalty",0),"reason","集成测试","baseVersion",baseVersion));
        return CommissionService.number(payroll.generate(Map.of("period",period,"attendanceId",attendanceId)).get("id"));
    }

    Map<String,Object> contractPlan(String mode) {
        if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract_version WHERE contract_id=?",Long.class,contract)==0)
            jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,signed_date,submit_user_id,approval_user_id) VALUES(?,1,?,'active',?,1,1)",contract,service.json(Map.of("amount",jdbc.queryForObject("SELECT amount FROM oa_crm_contract WHERE id=?",BigDecimal.class,contract),"feeTerms",List.of(Map.of("key","fee-main","title","服务费")))),date);
        var b=service.saveContractCommission(contract,Map.of("ruleId",rule,"settlementMode",mode,"reason","确认合同销售归属","participants",List.of(Map.of("userId",user,"side","development","share",100))));
        var p=(Map<String,Object>)b.get("plan");return service.confirmContractCommission(contract,Map.of("revision",p.get("revision"),"reason","核对合同预算"));
    }
    @Test void developmentBoardUsesSignedAmountsAndConfiguredRuleEligibility() {
        jdbc.update("UPDATE sys_user SET dept_id=326 WHERE user_id=?",user);addBoardRole(341112);contractPlan("entry");
        var board=service.board("development",Map.of("startDate",date.toString(),"endDate",date.toString()));
        var row=((List<Map<String,Object>>)board.get("people")).stream().filter(r->CommissionService.number(r.get("userId"))==user).findFirst().orElseThrow();
        assertEquals(1,CommissionService.number(row.get("signedContracts")));
        assertEquals(new BigDecimal("10000.00"),row.get("signedAmount"));
        assertEquals(new BigDecimal("300.00"),row.get("eligibleCommission"));
        assertEquals(new BigDecimal("0.00"),row.get("accountedCommission"));
    }
    @Test void deliveryBoardSeparatesGuaranteeHoldFromApprovedAccounting() {
        jdbc.update("MERGE INTO sys_dept(dept_id,tenant_id,parent_id,ancestors,dept_name,dept_type,status,del_flag) KEY(dept_id) VALUES(335,1,322,'0,322','招聘交付部','internal','0','0')");
        jdbc.update("UPDATE sys_config SET config_value='335' WHERE config_key='sys.business.departments.1.recruitment'");
        jdbc.update("UPDATE sys_user SET dept_id=? WHERE user_id=?",335L,user);addBoardRole(341303);contractPlan("entry");long attribution=deliveryAttribution();allocate(attribution,"10000");
        var board=service.board("delivery",Map.of("startDate",date.toString(),"endDate",date.toString()));
        var row=((List<Map<String,Object>>)board.get("people")).stream().filter(r->CommissionService.number(r.get("userId"))==user).findFirst().orElseThrow();
        assertEquals(1,CommissionService.number(row.get("entered")));
        assertEquals(new BigDecimal("350.00"),row.get("eligibleCommission"));
        assertEquals(new BigDecimal("350.00"),row.get("heldCommission"));
        var batch=generate();direct(batch);
        board=service.board("delivery",Map.of("startDate",date.toString(),"endDate",date.toString()));
        row=((List<Map<String,Object>>)board.get("people")).stream().filter(r->CommissionService.number(r.get("userId"))==user).findFirst().orElseThrow();
        assertEquals(new BigDecimal("350.00"),row.get("accountedCommission"));
        assertEquals(new BigDecimal("0.00"),row.get("paidCommission"));
    }
    long deliveryAttribution() {
        var data=service.saveAttribution(application,Map.of("businessKind","first","ruleId",rule,"reason","确认招聘交付","participants",List.of(Map.of("userId",user,"side","delivery","share",100))));
        var a=(Map<String,Object>)data.get("attribution");long id=CommissionService.number(a.get("id"));service.confirmAttribution(id,Map.of("revision",a.get("revision"),"reason","入职确认"),true);return id;
    }
    @Test void contractSalesCanSettleCashWithoutAnyRecruitmentAndThenEnterPayroll() {
        jdbc.update("DELETE FROM oa_recruit_application WHERE id=?",application);
        jdbc.update("DELETE FROM oa_crm_contract_receipt WHERE id=?",receipt);
        var plan=contractPlan("entry");assertEquals(new BigDecimal("300.00"),plan.get("estimatedDevelopment"));
        assertEquals(new BigDecimal("0.00"),plan.get("developmentEarned"));assertThrows(ApiException.class,this::generate);
        receipt=service.insert("INSERT INTO oa_crm_contract_receipt(contract_id,term_key,amount,receipt_date) VALUES(?,'fee-main',10000,?)",contract,date);
        var b=generate();assertEquals(new BigDecimal("300.00"),total(b));
        assertTrue(((List<Map<String,Object>>)b.get("lines")).stream().allMatch(l->"development".equals(l.get("side"))));
        direct(b);assertThrows(ApiException.class,this::generate);
        var approved=service.detail(CommissionService.number(b.get("id")));
        long regular=regularPayrollDraft();
        long payrollId=CommissionService.number(service.toPayroll(CommissionService.number(b.get("id")),Map.of("revision",service.detail(CommissionService.number(b.get("id"))).get("revision"))).get("payrollId"));
        assertEquals(regular,payrollId);
        assertEquals("regular",jdbc.queryForObject("SELECT batch_type FROM oa_hr_payroll WHERE id=?",String.class,payrollId));
        assertEquals(new BigDecimal("300.00"),jdbc.queryForObject("SELECT commission FROM oa_hr_payroll_item WHERE payroll_id=?",BigDecimal.class,payrollId));
    }
    @Test void contractSalesFollowPartialCashAndRefundsWithoutWaitingForEntry() {
        jdbc.update("UPDATE oa_recruit_application SET actual_entry_date=NULL,guarantee_status=NULL WHERE id=?",application);
        jdbc.update("UPDATE oa_crm_contract_receipt SET amount=5000 WHERE id=?",receipt);contractPlan("entry");
        var first=generate();assertEquals(new BigDecimal("150.00"),total(first));direct(first);
        long secondReceipt=service.insert("INSERT INTO oa_crm_contract_receipt(contract_id,term_key,amount,receipt_date) VALUES(?,'fee-main',5000,?)",contract,date);
        var second=generate();assertEquals(new BigDecimal("150.00"),total(second));direct(second);
        refund("1000");var reduction=generate();assertEquals(new BigDecimal("-30.00"),total(reduction));direct(reduction);
        refund("4000");receipt=secondReceipt;refund("5000");
        AuthContext.set(new AuthContext.CurrentUser(user,"CM"));
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(99603,'自助进度测试','commission_progress_test','5')");
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,99603)",user);jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(99603,341006)");
        var progress=service.selfOverview();assertEquals("待核算",progress.get(0).get("state"));
        assertEquals(new BigDecimal("-270.00"),progress.get(0).get("pendingAmount"));
        AuthContext.set(new AuthContext.CurrentUser(1L,"13610316814"));assertEquals(new BigDecimal("-270.00"),total(generate()));
    }
    @Test void contractDeliveryUsesOnlyItsBudgetAndReleasesGuaranteeWithoutRepeatingSales() {
        contractPlan("entry");var sales=generate();assertEquals(new BigDecimal("300.00"),total(sales));direct(sales);
        long a=deliveryAttribution();allocate(a,"10000");var initial=generate();assertEquals(new BigDecimal("350.00"),total(initial));
        assertTrue(((List<Map<String,Object>>)initial.get("lines")).stream().allMatch(l->"delivery".equals(l.get("side"))));direct(initial);
        jdbc.update("UPDATE oa_recruit_application SET guarantee_status='completed',guarantee_end=? WHERE id=?",date,application);
        var rest=generate();assertEquals(new BigDecimal("350.00"),total(rest));direct(rest);assertThrows(ApiException.class,this::generate);
        refund("2000");assertEquals(new BigDecimal("-200.00"),total(generate()));
        assertEquals(new BigDecimal("700.00"),total(service.detail(CommissionService.number(initial.get("id")))).add(total(service.detail(CommissionService.number(rest.get("id"))))));
    }
    @Test void approvedEarlyAcceptanceReleasesRemainingDeliveryCommissionFromAcceptanceDate() {
        contractPlan("entry");var sales=generate();direct(sales);
        long attribution=deliveryAttribution();allocate(attribution,"10000");var first=generate();assertEquals(new BigDecimal("350.00"),total(first));direct(first);
        LocalDate acceptanceDate=date;
        service.insert("INSERT INTO oa_recruit_guarantee_handling(application_id,operation,event_date,amount,attachment_id,reason,operator_id) VALUES(?,'early_acceptance',?,0,1,'客户提前验收审批通过',?)",application,acceptanceDate,user);
        jdbc.update("UPDATE oa_recruit_application SET stage='completed',guarantee_status='completed' WHERE id=?",application);
        var remainder=generate();assertEquals(new BigDecimal("350.00"),total(remainder));
        var lines=(List<Map<String,Object>>)remainder.get("lines");assertTrue(lines.stream().allMatch(line->"客户提前验收审批已通过".equals(((Map<String,Object>)line.get("snapshot")).get("holdReason"))));
    }
    @Test void contractServiceAcceptanceRequiresEvidenceAndSharesTheSameCashBudget() {
        contractPlan("acceptance");
        assertThrows(ApiException.class,this::deliveryAttribution);
        var acceptance=new LinkedHashMap<String,Object>(Map.of("acceptanceDate",date.toString(),"termKey","fee-main","acceptanceReference","客户验收单001","reason","客户确认兼职服务完成","participants",List.of(Map.of("userId",user,"side","delivery","share",100))));
        var missing=new LinkedHashMap<>(acceptance);missing.remove("acceptanceReference");assertThrows(ApiException.class,()->service.acceptDelivery(contract,missing));
        var future=new LinkedHashMap<>(acceptance);future.put("acceptanceDate",CommissionService.today().plusDays(1).toString());assertThrows(ApiException.class,()->service.acceptDelivery(contract,future));
        var data=service.acceptDelivery(contract,acceptance);assertThrows(ApiException.class,()->service.acceptDelivery(contract,acceptance));
        var accepted=((List<Map<String,Object>>)data.get("acceptances")).get(0);long id=CommissionService.number(accepted.get("id"));
        allocate(id,"10000");assertEquals(new BigDecimal("1000.00"),total(generate()));
        assertThrows(ApiException.class,()->allocate(id,"10000.01"));
    }
    @Test void contractRuleAndSalesAreFrozenAndLegacyBusinessCannotBeDoubleCounted() {
        contractPlan("entry");assertThrows(ApiException.class,()->service.saveContractCommission(contract,Map.of("revision",1)));
        assertThrows(ApiException.class,this::saveAttribution);
        service.toggleRule(rule,Map.of("enabled",false));long a=deliveryAttribution();allocate(a,"10000");
        assertEquals(new BigDecimal("650.00"),total(generate()));
    }
    @Test void legacyAttributionPreventsCreatingASecondContractSalesPool() {
        ready();assertThrows(ApiException.class,()->contractPlan("entry"));assertEquals(new BigDecimal("500.00"),total(generate()));
    }
    @Test void tenRecruitmentsNeverMultiplyTheContractOrCreateRoundingMoney() {
        jdbc.update("UPDATE oa_crm_contract SET amount=1999 WHERE id=?",contract);jdbc.update("UPDATE oa_crm_contract_receipt SET amount=1999 WHERE id=?",receipt);
        rule=CommissionService.number(service.saveRule(Map.of("name","精度测试规则","businessKind","first","effectiveDate",date.toString(),"poolRate",50,"developmentShare",30,"initialRelease",100)).get("id"));
        contractPlan("entry");var allocations=new ArrayList<Map<String,Object>>();long firstApplication=application;
        for(int i=0;i<10;i++) {
            if(i>0) {
                long candidate=service.insert("INSERT INTO oa_recruit_talent(owner_user_id,name,create_by) VALUES(1,?,1)","精度测试候选人"+i);
                application=service.insert("INSERT INTO oa_recruit_application(job_id,talent_id,consultant_id,stage,actual_entry_date,guarantee_term_key,guarantee_status) VALUES(?,?,?,'guarantee',?,'fee-main','active')",job,candidate,user,date);
            }
            allocations.add(Map.of("attributionId",deliveryAttribution(),"amount",new BigDecimal("199.90")));
        }
        service.allocate(receipt,Map.of("rows",allocations,"signature",service.allocationSignature(receipt),"allocationDate",date.toString(),"reason","整单1999按10个招聘成果分配"));
        var b=generate();assertEquals(new BigDecimal("999.50"),total(b));
        var lines=(List<Map<String,Object>>)b.get("lines");
        assertEquals(new BigDecimal("299.85"),lines.stream().filter(l->"development".equals(l.get("side"))).map(l->CommissionService.money(l.get("amount"))).reduce(BigDecimal.ZERO,BigDecimal::add));
        assertEquals(new BigDecimal("699.65"),lines.stream().filter(l->"delivery".equals(l.get("side"))).map(l->CommissionService.money(l.get("amount"))).reduce(BigDecimal.ZERO,BigDecimal::add));
        application=firstApplication;direct(b);assertThrows(ApiException.class,this::generate);
    }
    @Test void salesSelfProgressWorksWithoutCustomerAccessAndOnlyShowsOwnAmounts() {
        contractPlan("entry");jdbc.update("DELETE FROM oa_crm_contract_receipt WHERE id=?",receipt);
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(99603,'自助进度测试','commission_progress_test','5')");
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,99603)",user);jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(99603,341006)");
        AuthContext.set(new AuthContext.CurrentUser(user,"CM"));var progress=service.selfOverview();assertEquals(1,progress.size());
        assertEquals(new BigDecimal("300.00"),progress.get(0).get("expectedAmount"));assertEquals("待回款",progress.get(0).get("state"));
        assertThrows(ApiException.class,()->service.contractCommission(contract));assertThrows(ApiException.class,service::options);
        jdbc.update("DELETE FROM sys_role_module WHERE role_id=99603");assertThrows(ApiException.class,service::selfOverview);
    }
    @Test void contractPoolIsRoundedBeforeSplittingBothDepartments() {
        jdbc.update("UPDATE oa_crm_contract_receipt SET amount=0.06 WHERE id=?",receipt);
        rule=CommissionService.number(service.saveRule(Map.of("name","分级舍入测试","businessKind","first","effectiveDate",date.toString(),"poolRate",40,"developmentShare",22,"initialRelease",100)).get("id"));
        contractPlan("entry");long a=deliveryAttribution();allocate(a,"0.06");
        var batch=generate();assertEquals(new BigDecimal("0.02"),total(batch));
        assertEquals(new BigDecimal("0.00"),service.contractCommission(contract).get("developmentEarned"));
    }
    @Test void newDeliveryDoesNotInvalidateSalesOnlyBatchButCashChangesDo() {
        contractPlan("entry");var sales=generate();long a=deliveryAttribution();allocate(a,"10000");direct(sales);
        var delivery=generate();refund("1000");assertThrows(ApiException.class,()->direct(delivery));
    }

    @Test void deletingClosedJobPreservesCommissionAndReceiptAllocation(){
        long attribution=ready();
        jdbc.update("UPDATE oa_recruit_job SET status='closed' WHERE id=?",job);
        recruitment.deleteJob(job);
        var history=service.attributionForApplication(application);
        assertTrue(((Map<?,?>)history.get("application")).get("jobTitle").toString().contains("职位已删除"));
        assertEquals(attribution,CommissionService.number(((Map<?,?>)history.get("attribution")).get("id")));
        var options=(List<Map<String,Object>>)service.options().get("applications");
        assertTrue(options.stream().anyMatch(row->CommissionService.number(row.get("id"))==application&&row.get("jobTitle").toString().contains("职位已删除")));
        var batch=generate();assertEquals(new BigDecimal("500.00"),total(batch));
        direct(batch);
        assertEquals("approved",service.detail(CommissionService.number(batch.get("id"))).get("status"));
        assertEquals(new BigDecimal("10000.00"),jdbc.queryForObject("SELECT amount FROM oa_crm_contract_receipt WHERE id=?",BigDecimal.class,receipt));
        assertEquals("deleted",jdbc.queryForObject("SELECT status FROM oa_recruit_job WHERE id=?",String.class,job));
    }

    @Test void stagingApprovalPayrollAndGuaranteeReleaseCloseTheLoop(){
        ready();var b=generate();assertEquals(new BigDecimal("500.00"),total(b));
        assertThrows(ApiException.class,this::generate);
        direct(b);var approved=service.detail(CommissionService.number(b.get("id")));assertEquals("approved",approved.get("status"));
        long regular=regularPayrollDraft();
        long payrollId=CommissionService.number(service.toPayroll(CommissionService.number(b.get("id")),Map.of("revision",service.detail(CommissionService.number(b.get("id"))).get("revision"))).get("payrollId"));
        assertEquals(regular,payrollId);assertEquals("regular",jdbc.queryForObject("SELECT batch_type FROM oa_hr_payroll WHERE id=?",String.class,payrollId));
        var linkedDetail=service.detail(CommissionService.number(b.get("id")));
        assertEquals(payrollId,CommissionService.number(service.toPayroll(CommissionService.number(b.get("id")),Map.of("revision",linkedDetail.get("revision"))).get("payrollId")));
        assertEquals(new BigDecimal("500.00"),jdbc.queryForObject("SELECT commission FROM oa_hr_payroll_item WHERE payroll_id=?",BigDecimal.class,payrollId));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll WHERE batch_type='commission'",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_line WHERE payroll_item_id IS NOT NULL",Integer.class));
        var currentPayroll=payroll.detail(payrollId,false);
        var recalculated=payroll.recalculate(payrollId,Map.of("revision",currentPayroll.get("revision"),"attendanceId",currentPayroll.get("attendanceId"),"reason","保留已批准提成重新核算常规工资","discardAdjustments",true));
        var recalculatedItem=((List<Map<String,Object>>)recalculated.get("rows")).stream().filter(r->CommissionIntegrationTest.this.user==CommissionService.number(r.get("userId"))).findFirst().orElseThrow();
        assertEquals(new BigDecimal("500.00"),recalculatedItem.get("commission"));
        assertEquals(2,((List<?>)recalculatedItem.get("commissionSources")).size());
        assertThrows(ApiException.class,this::generate);
        jdbc.update("UPDATE oa_recruit_application SET guarantee_status='completed',guarantee_end=? WHERE id=?",date,application);
        var rest=generate();assertEquals(new BigDecimal("500.00"),total(rest));
        direct(rest);assertThrows(ApiException.class,this::generate);
    }
    @Test void unpaidLegacyCommissionPayrollIsConsolidatedIntoTheRegularDraft(){
        ready();var commissionBatch=generate();direct(commissionBatch);long regular=regularPayrollDraft();
        long legacy=service.insert("INSERT INTO oa_hr_payroll(period,batch_type,rules_json,reason,create_by) VALUES(?,'commission','{}','旧版提成批次',1)",date.toString().substring(0,7));
        long legacyItem=service.insert("INSERT INTO oa_hr_payroll_item(payroll_id,user_id,snapshot_json,base_amount,allowance,commission,adjustment,gross_amount,net_amount) VALUES(?,?,?,0,0,500,0,500,500)",legacy,user,service.json(Map.of("employeeNo",employees.detail(user).get("employeeNo"),"nickName","提成测试员工")));
        long batchId=CommissionService.number(commissionBatch.get("id"));jdbc.update("UPDATE oa_commission_line SET payroll_item_id=? WHERE batch_id=?",legacyItem,batchId);jdbc.update("UPDATE oa_commission_batch SET status='linked',payroll_id=?,revision=revision+1 WHERE id=?",legacy,batchId);
        var before=service.detail(batchId);assertEquals(true,before.get("needsPayrollConsolidation"));
        var merged=service.consolidateLegacyPayroll(legacy);assertEquals(regular,CommissionService.number(merged.get("payrollId")));assertEquals(true,merged.get("legacyMerged"));
        assertEquals("superseded",jdbc.queryForObject("SELECT status FROM oa_hr_payroll WHERE id=?",String.class,legacy));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll WHERE status<>'superseded' AND batch_type='commission'",Integer.class));
        assertEquals(regular,CommissionService.number(service.detail(batchId).get("payrollId")));
        assertEquals(new BigDecimal("500.00"),jdbc.queryForObject("SELECT commission FROM oa_hr_payroll_item WHERE payroll_id=? AND user_id=?",BigDecimal.class,regular,user));
        var listed=payroll.list(Map.of("period",date.toString().substring(0,7)),false).stream().filter(r->CommissionService.number(r.get("id"))==legacy).findFirst().orElseThrow();
        assertEquals(regular,CommissionService.number(listed.get("mergedIntoPayrollId")));
        var regularDetail=payroll.detail(regular,false);
        var regularRows=(List<Map<String,Object>>)regularDetail.get("rows");
        var item=regularRows.stream().filter(r->CommissionService.number(r.get("userId"))==user).findFirst().orElseThrow();
        payroll.saveItemAdjustment(regular,CommissionService.number(item.get("id")),Map.of("revision",payroll.detail(regular,false).get("revision"),"bonus",0,"commission",650,"adjustment",0,"deduction",0,"tax",0,"contribution",0,"reason","核对后修正提成金额"));
        var linked=service.detail(batchId);
        var resynced=service.toPayroll(batchId,Map.of("revision",linked.get("revision")));
        assertEquals(true,resynced.get("resynced"));
        assertEquals(new BigDecimal("650.00"),jdbc.queryForObject("SELECT commission FROM oa_hr_payroll_item WHERE payroll_id=? AND user_id=?",BigDecimal.class,regular,user));

        var regularDraft=payroll.detail(regular,false);
        service.voidPayrollDraft(regular,Map.of("revision",regularDraft.get("revision"),"reason","撤销合并并重新生成"));
        assertEquals("void",jdbc.queryForObject("SELECT status FROM oa_hr_payroll WHERE id=?",String.class,regular));
        assertEquals("draft",jdbc.queryForObject("SELECT status FROM oa_hr_payroll WHERE id=?",String.class,legacy));
        assertNull(jdbc.queryForObject("SELECT merged_into_payroll_id FROM oa_hr_payroll WHERE id=?",Long.class,legacy));
        assertEquals("linked",jdbc.queryForObject("SELECT status FROM oa_commission_batch WHERE id=?",String.class,batchId));
        assertEquals(legacy,jdbc.queryForObject("SELECT payroll_id FROM oa_commission_batch WHERE id=?",Long.class,batchId));
        assertEquals(legacyItem,jdbc.queryForObject("SELECT MIN(payroll_item_id) FROM oa_commission_line WHERE batch_id=?",Long.class,batchId));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(DISTINCT payroll_item_id) FROM oa_commission_line WHERE batch_id=?",Integer.class,batchId));
    }

    @Test void voidingRegularDraftRestoresDirectCommissionBatchToApproved(){
        ready();var commissionBatch=generate();direct(commissionBatch);long batchId=CommissionService.number(commissionBatch.get("id"));
        long regular=regularPayrollDraft();
        service.toPayroll(batchId,Map.of("revision",service.detail(batchId).get("revision")));
        var regularDraft=payroll.detail(regular,false);

        service.voidPayrollDraft(regular,Map.of("revision",regularDraft.get("revision"),"reason","撤销提成关联"));

        assertEquals("void",jdbc.queryForObject("SELECT status FROM oa_hr_payroll WHERE id=?",String.class,regular));
        assertEquals("approved",jdbc.queryForObject("SELECT status FROM oa_commission_batch WHERE id=?",String.class,batchId));
        assertNull(jdbc.queryForObject("SELECT payroll_id FROM oa_commission_batch WHERE id=?",Long.class,batchId));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_line WHERE batch_id=? AND payroll_item_id IS NOT NULL",Integer.class,batchId));
    }
    @Test void refundsCreateNegativeDeltasAndDoNotRewriteApprovedHistory(){
        ready();var initial=generate();direct(initial);refund("2000");
        var delta=generate();assertEquals(new BigDecimal("-100.00"),total(delta));direct(delta);long regular=regularPayrollDraft();
        assertEquals(new BigDecimal("500.00"),total(service.detail(CommissionService.number(initial.get("id")))));
        var d=service.detail(CommissionService.number(delta.get("id")));long p=CommissionService.number(service.toPayroll(CommissionService.number(d.get("id")),Map.of("revision",d.get("revision"))).get("payrollId"));
        assertEquals(regular,p);
        assertEquals(new BigDecimal("-100.00"),jdbc.queryForObject("SELECT adjustment FROM oa_hr_payroll_item WHERE payroll_id=?",BigDecimal.class,p));
        assertThrows(ApiException.class,this::generate);
    }
    @Test void abnormalRecruitmentHoldsNewReleaseButStillRecoversActualRefunds(){
        ready();var first=generate();direct(first);jdbc.update("UPDATE oa_recruit_application SET guarantee_status='refund' WHERE id=?",application);
        assertThrows(ApiException.class,this::generate);refund("2000");assertEquals(new BigDecimal("-100.00"),total(generate()));
    }
    @Test void allocationCannotOverdrawOrCrossContractOrUseStaleVersion(){
        long a=ready();assertThrows(ApiException.class,()->allocate(a,"10000.01"));
        assertThrows(ApiException.class,()->service.allocate(receipt,Map.of("rows",List.of(),"signature","stale","allocationDate",date.toString(),"reason","test")));
        jdbc.update("UPDATE oa_crm_contract_receipt SET term_key='other' WHERE id=?",receipt);
        assertThrows(ApiException.class,()->allocate(a,"100"));
    }
    @Test void attributionAndRulesAreFrozenAndInvalidSharesRejected(){
        var bad=new HashMap<>(ruleBody());bad.put("poolRate",101);assertThrows(ApiException.class,()->service.saveRule(bad));
        var b=saveAttribution();var a=(Map<String,Object>)b.get("attribution");
        var invalid=new HashMap<String,Object>();invalid.putAll(Map.of("revision",a.get("revision"),"ruleId",rule,"businessKind","first","reason","bad","participants",List.of(Map.of("userId",user,"side","development","share",99),Map.of("userId",user,"side","delivery","share",100))));
        assertThrows(ApiException.class,()->service.saveAttribution(application,invalid));
        service.confirmAttribution(CommissionService.number(a.get("id")),Map.of("revision",a.get("revision"),"reason","confirm"),true);
        allocate(CommissionService.number(a.get("id")),"10000");
        service.toggleRule(rule,Map.of("enabled",false));jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",user,customer);
        assertEquals(new BigDecimal("500.00"),total(generate()));
        assertThrows(ApiException.class,()->service.confirmAttribution(CommissionService.number(a.get("id")),Map.of("revision",1,"reason","change"),false));
    }
    @Test void pendingWorkflowFreezesDetailsAndStaleApprovalCanBeRejected(){
        ready();var b=generate();long request=requests.create(341410,"submit","commission.batch.submit",Map.of(),"测试审批",payload(b),1L,"13610316814");
        assertEquals("approving",service.detail(CommissionService.number(b.get("id"))).get("status"));
        assertEquals(true,requests.payload(request).get("commissionBatch"));
        var c=new WorkflowActionContext(request,341410,"submit","commission.batch.submit",Map.of(),requests.payload(request),null,"13610316814");
        refund("1000");assertThrows(ApiException.class,()->handler.validate(c));
        assertThrows(ApiException.class,()->handler.validateCompletion(c,"","",true,"",1L));
        handler.workflowStateChanged(c,"","审批未通过","","");
        assertEquals("rejected",service.detail(CommissionService.number(b.get("id"))).get("status"));
        var next=service.generate(CommissionService.number(b.get("id")),Map.of("period",date.toString().substring(0,7),"cutoffDate",date.toString(),"revision",service.detail(CommissionService.number(b.get("id"))).get("revision"),"reason","退款后重算"));
        assertEquals(new BigDecimal("450.00"),total(next));direct(next);
    }
    @Test void voidReleasesReservationsAndCrossTenantReadsAreRejected(){
        ready();var b=generate();service.voidBatch(CommissionService.number(b.get("id")),Map.of("revision",b.get("revision"),"reason","重算"));assertEquals(new BigDecimal("500.00"),total(generate()));
        jdbc.update("UPDATE oa_commission_rule SET tenant_id=2 WHERE id=?",rule);assertTrue(service.rules().isEmpty());
        assertThrows(ApiException.class,()->service.toggleRule(rule,Map.of("enabled",true)));
        AuthContext.set(new AuthContext.CurrentUser(user,"CM"));assertThrows(ApiException.class,service::options);
    }
    @Test void pennyRoundingNeverCreatesNegativeCommission(){
        var team=List.<Map<String,Object>>of(Map.of("userId",1,"share",25),Map.of("userId",2,"share",25),Map.of("userId",3,"share",25),Map.of("userId",4,"share",25));
        var parts=service.split(new BigDecimal("0.02"),team);
        assertEquals(new BigDecimal("0.02"),parts.stream().reduce(BigDecimal.ZERO,BigDecimal::add));
        assertTrue(parts.stream().allMatch(p->p.signum()>=0));
    }
    @Test void payrollRequiresTaxVerificationTracksCommissionCorrectionAndPartialPaymentAndSelf(){
        ready();var b=generate();direct(b);var approved=service.detail(CommissionService.number(b.get("id")));
        long regular=regularPayrollDraft();
        long p=CommissionService.number(service.toPayroll(CommissionService.number(b.get("id")),Map.of("revision",service.detail(CommissionService.number(b.get("id"))).get("revision"))).get("payrollId"));
        assertEquals(regular,p);assertEquals("regular",jdbc.queryForObject("SELECT batch_type FROM oa_hr_payroll WHERE id=?",String.class,p));
        var pay=payroll.detail(p,false);var row=((List<Map<String,Object>>)pay.get("rows")).get(0);
        assertEquals(2,((List<?>)row.get("commissionSources")).size());
        assertThrows(ApiException.class,()->workflows.execute(Map.of("moduleId",341005,"actionCode","submit","payload",Map.of("payrollId",p,"revision",pay.get("revision")))));
        var modified=new LinkedHashMap<>(row);modified.put("commission",9999);modified.put("reason","试图覆盖提成");modified.put("employeeNo",((Map<?,?>)row.get("snapshot")).get("employeeNo"));modified.put("batchId",p);modified.put("period",pay.get("period"));modified.put("revision",pay.get("revision"));
        var preview=(List<Map<String,Object>>)payroll.previewImport(p,Map.of("revision",pay.get("revision"),"rows",List.of(modified))).get("rows");
        assertEquals(new BigDecimal("9999.00"),preview.get(0).get("commission"));
        assertEquals(new BigDecimal("9499.00"),preview.get(0).get("commissionManualDelta"));
        var taxPay=pay;
        for(var taxRow:(List<Map<String,Object>>)pay.get("rows"))
            taxPay=payroll.saveTax(p,CommissionService.number(taxRow.get("id")),Map.of("revision",taxPay.get("revision"),"tax",0,"reason","测试明确核对零税额"));
        payroll.verify(p,Map.of("revision",taxPay.get("revision"),"reason","个税及扣款测试为零，逐人核对"));
        workflows.execute(Map.of("moduleId",341005,"actionCode","submit","payload",Map.of("payrollId",p,"revision",payroll.detail(p,false).get("revision"))));
        var payment=new HashMap<String,Object>(Map.of("requestToken",UUID.randomUUID().toString(),"amount",100,"paymentDate",date.toString(),"status","paid","referenceNo",UUID.randomUUID().toString(),"fileName","bank.pdf","fileContent",Base64.getEncoder().encodeToString("test proof".getBytes())));
        payroll.pay(CommissionService.number(row.get("id")),payment);
        assertEquals("unpaid",((List<Map<String,Object>>)service.detail(CommissionService.number(b.get("id"))).get("lines")).get(0).get("paymentStatus"));
        payment.put("amount",CommissionService.money(row.get("netAmount")).subtract(new BigDecimal("100")));payment.put("requestToken",UUID.randomUUID().toString());payment.put("referenceNo",UUID.randomUUID().toString());payroll.pay(CommissionService.number(row.get("id")),payment);
        assertEquals("paid",((List<Map<String,Object>>)service.detail(CommissionService.number(b.get("id"))).get("lines")).get(0).get("paymentStatus"));
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(99601,'提成自助测试','commission_self_test','5')");
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,99601)",user);jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(99601,341006)");
        AuthContext.set(new AuthContext.CurrentUser(user,jdbc.queryForObject("SELECT user_name FROM sys_user WHERE user_id=?",String.class,user)));
        assertEquals(2,service.self().size());assertTrue(service.self().stream().allMatch(r->"已结清".equals(r.get("paymentStatus"))));
        assertThrows(ApiException.class,service::batches);
    }
    String login(String name) throws Exception {
        var response=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/login").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("username",name,"password","admin123123")))).andReturn();
        var result=json.readTree(response.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));assertEquals(200,result.path("code").asInt(),result.toString());return result.path("token").asText();
    }
    @Test void commissionMenuApiAndBothWorkflowConfigurationEntrancesAreAvailable() throws Exception {
        String admin=login("13610316814");
        var response=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/getRouters").header("Authorization","Bearer "+admin)).andReturn();
        var result=json.readTree(response.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(200,result.path("code").asInt());
        var finance=java.util.stream.StreamSupport.stream(result.path("data").spliterator(),false)
                .filter(r->"/finance".equals(r.path("path").asText())).findFirst().orElseThrow();
        var menu=java.util.stream.StreamSupport.stream(finance.path("children").spliterator(),false)
                .filter(r->r.path("moduleId").asLong()==341410).findFirst().orElseThrow();
        assertEquals("commission",menu.path("path").asText());
        assertEquals("eos/crm/finance/commission",menu.path("component").asText());
        assertFalse(menu.path("hidden").asBoolean());
        response=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/project/commission/options").header("Authorization","Bearer "+admin)).andReturn();
        assertEquals(200,json.readTree(response.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).path("code").asInt());
        response=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/system/workflows/catalog/options").param("moduleId","341410").header("Authorization","Bearer "+admin)).andReturn();
        result=json.readTree(response.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(200,result.path("code").asInt(),result.toString());
        var submit=java.util.stream.StreamSupport.stream(result.path("data").path("buttons").spliterator(),false)
                .filter(r->"submit".equals(r.path("actionCode").asText())).findFirst().orElseThrow();
        assertTrue(submit.path("ready").asBoolean(),submit.toString());
        assertEquals("commission.batch.submit",actions.action(341410,"submit").get("handlerKey"));
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void roleAssignedApproverOrSuperAdminCompletesFrozenCommission(boolean superAdmin) throws Exception {
        ready();var b=generate();String name=jdbc.queryForObject("SELECT user_name FROM sys_user WHERE user_id=?",String.class,user);
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(99602,'提成审批测试','commission_review_test','1')");
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,99602)",user);jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(99602,341410)");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(99602,341410,'approve')");
        actions.updateAction(341410,"submit",Map.of("flowDesignEnabled",true));String admin=login("13610316814");String reviewer=login(name);
        var process=Map.of("nodes",List.of(Map.of("id","start","type","start","name","发起人"),Map.of("id","review","type","approval","name","核算审批","approver","commission_review_test"),Map.of("id","end","type","end","name","结束")),"edges",List.of(Map.of("source","start","target","review"),Map.of("source","review","target","end")));
        var response=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/activiti/mongo/setProcess").header("Authorization","Bearer "+admin).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("menuId",341410,"menuName","提成核算","actionCode","submit","approvalEnabled",true,"processData",process)))).andReturn();
        assertEquals(200,json.readTree(response.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).path("code").asInt());
        response=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/workflow/action/execute").header("Authorization","Bearer "+admin).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("moduleId",341410,"actionCode","submit","payload",payload(b),"submissionKey","role_commission_submit")))).andReturn();
        var result=json.readTree(response.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));assertEquals(200,result.path("code").asInt(),result.toString());var submission=result.path("data");assertEquals("pendingApproval",submission.path("status").asText());
        var taskResponse=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/project/activity/taskWaitList").header("Authorization","Bearer "+reviewer)).andReturn();
        assertTrue(taskResponse.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8).contains(submission.path("instanceId").asText()));
        String endpoint = superAdmin ? "/project/approvals/decision" : "/activiti/process/complete";
        Map<String,Object> decision = superAdmin
                ? Map.of("taskId",submission.path("taskId").asText(),"pass",true,"comment","超管代审本人提成申请")
                : Map.of("taskId",submission.path("taskId").asText(),"instanceId",submission.path("instanceId").asText(),"variables",Map.of("pass",true,"comment","核对同意"));
        response=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(endpoint).header("Authorization","Bearer "+(superAdmin ? admin : reviewer)).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(json.writeValueAsString(decision))).andReturn();
        result=json.readTree(response.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));assertEquals(200,result.path("code").asInt(),result.toString());
        assertEquals("approved",jdbc.queryForObject("SELECT status FROM oa_commission_batch WHERE id=?",String.class,b.get("id")));
        assertEquals("approved",jdbc.queryForObject("SELECT status FROM oa_workflow_request WHERE id=?",String.class,submission.path("requestId").asLong()));
        assertEquals(superAdmin ? 1L : user, jdbc.queryForObject("SELECT operator_id FROM oa_approval_decision WHERE task_id=?", Long.class, submission.path("taskId").asText()));
        assertFalse(com.seal.oa.workflow.WorkflowApprovalContext.allowsSelfApproval(1L));
    }

    @Test void freeReplacementReusesDisabledOriginalRuleAndOnlyTransfersExistingCash(){
        ready();var initial=generate();direct(initial);
        long original=application;
        long secondTalent=service.insert("INSERT INTO oa_recruit_talent(owner_user_id,name,create_by) VALUES(1,'替换候选人',1)");
        application=service.insert("INSERT INTO oa_recruit_application(job_id,talent_id,consultant_id,stage,actual_entry_date,guarantee_term_key,guarantee_end,guarantee_status) VALUES(?,?,?,'guarantee',?,'fee-main',?,'active')",job,secondTalent,user,date,date.plusDays(30));
        jdbc.update("INSERT INTO oa_recruit_replacement(original_application_id,replacement_application_id,create_by) VALUES(?,?,1)",original,application);
        long different=CommissionService.number(service.saveRule(ruleBody()).get("id"));long savedRule=rule;rule=different;assertThrows(ApiException.class,this::saveAttribution);rule=savedRule;
        service.toggleRule(rule,Map.of("enabled",false));
        assertEquals(rule,CommissionService.number(((Map<?,?>)service.attributionForApplication(application).get("application")).get("originalRuleId")));
        var data=saveAttribution();var attr=(Map<String,Object>)data.get("attribution");long id=CommissionService.number(attr.get("id"));service.confirmAttribution(id,Map.of("revision",attr.get("revision"),"reason","替换交付确认"),true);
        long oldAttr=jdbc.queryForObject("SELECT id FROM oa_commission_attribution WHERE application_id=?",Long.class,original);
        assertThrows(ApiException.class,()->service.allocate(receipt,Map.of("rows",List.of(Map.of("attributionId",oldAttr,"amount",10000),Map.of("attributionId",id,"amount",10000)),"signature",service.allocationSignature(receipt),"allocationDate",date.toString(),"reason","重复预算")));
        allocate(id,"10000");var adjusted=generate();assertEquals(new BigDecimal("0.00"),total(adjusted));
        var amounts=((List<Map<String,Object>>)adjusted.get("lines")).stream().map(l->CommissionService.money(l.get("amount"))).toList();
        assertTrue(amounts.stream().anyMatch(a->a.signum()<0));assertTrue(amounts.stream().anyMatch(a->a.signum()>0));direct(adjusted);assertThrows(ApiException.class,this::generate);
    }
    @Test void partialAllocationSharesRefundProportionAndNewAttributionDoesNotWidenOldBatch(){
        long attr=ready();allocate(attr,"5000");refund("2000");var b=generate();assertEquals(new BigDecimal("200.00"),total(b));
        long second=service.insert("INSERT INTO oa_recruit_talent(owner_user_id,name,create_by) VALUES(1,'新业务',1)");
        application=service.insert("INSERT INTO oa_recruit_application(job_id,talent_id,consultant_id,actual_entry_date,guarantee_term_key,guarantee_status) VALUES(?,?,?,?,'fee-main','active')",job,second,user,date);
        var draft=saveAttribution();var a=(Map<String,Object>)draft.get("attribution");service.confirmAttribution(CommissionService.number(a.get("id")),Map.of("revision",a.get("revision"),"reason","新业务确认"),true);
        direct(b);assertThrows(ApiException.class,()->service.generate(0,Map.of("period",date.toString().substring(0,7),"cutoffDate",date.minusDays(1).toString(),"reason","旧期更正")));
        service.allocate(receipt,Map.of("rows",List.of(Map.of("attributionId",attr,"amount",4000)),"signature",service.allocationSignature(receipt),"allocationDate",CommissionService.today().toString(),"reason","今日重新分摊"));
        assertThrows(ApiException.class,this::generate);
    }

}
