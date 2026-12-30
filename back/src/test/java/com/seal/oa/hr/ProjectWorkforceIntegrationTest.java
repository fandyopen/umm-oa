package com.seal.oa.hr;

import static com.seal.oa.hr.HrData.*;
import static org.junit.jupiter.api.Assertions.*;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.delivery.DeliveryProjectService;
import com.seal.oa.oa.ContractServiceType;
import com.seal.oa.oa.CustomerFinanceService;
import com.seal.oa.system.MemberIdentity;
import com.seal.oa.system.SystemController;
import com.seal.oa.workflow.WorkflowActionService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:project_workforce;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@Transactional
class ProjectWorkforceIntegrationTest {
    @Autowired HrData d;
    @Autowired ProjectWorkforceService s;
    @Autowired HrPayrollService payroll;
    @Autowired HrAttendanceService attendance;
    @Autowired HrEmployeeService employees;
    @Autowired DeliveryProjectService projects;
    @Autowired WorkflowActionService actions;
    @Autowired CustomerFinanceService finance;
    @Autowired com.seal.oa.oa.DocumentLifecycleService lifecycle;
    @Autowired com.seal.oa.oa.DocumentLifecycleMigration lifecycleMigration;
    @Autowired SystemController organization;
    @Autowired com.seal.oa.lowcode.LowCodeWorkflowService workflow;
    final long dept=99640,pm=99640,otherPm=99641,role=99640;
    long customer,contract,project,otherProject;
    @BeforeEach void setup() {
        admin();
        d.jdbc.update("INSERT INTO sys_dept(dept_id,dept_name,dept_type) VALUES(99640,'共享外包员工部','outsourced'),(99641,'项目管理测试部','internal')");
        d.jdbc.update("UPDATE sys_config SET config_value='99640' WHERE config_key='project.workforce.defaultDeptId.1'");
        d.jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(99640,'项目经理范围测试','project_scope_test','5')");
        for(long user:List.of(pm,otherPm)) {
            d.jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password) VALUES(?,1,99641,?,?,'x')",user,"pm"+user,"项目经理"+user);
            d.jdbc.update("INSERT INTO oa_hr_employee(user_id,employee_no) VALUES(?,?)",user,"UMM"+user);
            d.jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",user,role);
        }
        for(long module:List.of(341802L,PAYROLL,EMPLOYEES)) d.jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,?)",role,module);
        for(String a:List.of("workforce","service_followup")) d.jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,?)",role,a);
        d.jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341005,'generate')",role);
        customer=d.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('项目用工测试客户',?,'0','0')",pm);
        contract=d.insert("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,start_date,end_date,status,effective_version,terms_json,billing_mode) VALUES(?,'WORKFORCE-C','项目代发合同','position_outsourcing','2026-01-01','2026-12-31','active',1,'[]','monthly')",customer);
        d.jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',1,1)",contract,d.json(Map.of("amount",0,"startDate","2026-01-01","endDate","2026-12-31","billingMode","monthly","serviceType","position_outsourcing","serviceFeeRule","Fee5","settlementTemplate","payroll_service_fee_percentage","serviceConfig",Map.of("recruitmentRequired",false,"payrollService",true,"serviceFeePercent",1))));
        project=project("人员项目A",pm);otherProject=project("人员项目B",otherPm);
    }
    @AfterEach void clear() {AuthContext.clear();}
    long taxBearerForm(boolean company){
        var snapshot=d.object(d.one("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id=?",contract).get("snapshotJson"));snapshot.put("serviceFeeRule","Fee1");snapshot.put("settlementTemplate","unit_price_quantity");snapshot.put("serviceConfig",Map.of("recruitmentRequired",false,"managementFeeUnit","m","payrollService",true));
        d.jdbc.update("UPDATE oa_crm_contract_version SET snapshot_json=? WHERE contract_id=?",d.json(snapshot),contract);
        var row=new LinkedHashMap<String,Object>(person("13811000211","承担方式测试员工"));row.putAll(Map.of("grossPay",5000,"incomeTax",100,"billingLineId","A"));
        long form=id(s.saveForm(project,0,Map.of("serviceMonth","2026-11","details",Map.of("employeeCostVersion",2,"billQuoteVersion",2,"companyBearsIncomeTax",company,"lines",List.of(Map.of("lineId","A","name","服务","quantity",1,"unitPrice",167)),"payrollRows",List.of(row)))).get("id"));submit(project,form);return form;
    }
    @Test void companyTaxSurvivesSourceFinancialReviewPayrollApprovalAndPublishedPayslip(){
        long f=taxBearerForm(true);var source=d.object(raw(f).get("detailsJson"));assertEquals(true,source.get("companyBearsIncomeTax"));assertEquals(new BigDecimal("5000.00"),new BigDecimal(String.valueOf(d.records(source.get("payrollRows")).get(0).get("payrollAmount"))).setScale(2));
        var bill=finance.saveMonthlyStatement(0,Map.of("sourceFormId",f,"dueDate","2026-12-20","statementAttachment","[{\"name\":\"账单.pdf\",\"fileName\":\"/profile/test/company-tax.pdf\"}]"));
        assertEquals(new BigDecimal("5167.00"),bill.get("amount"));assertEquals(new BigDecimal("5100.00"),bill.get("directCostAmount"));assertEquals(new BigDecimal("67.00"),bill.get("grossMargin"));confirmBill(id(bill.get("id")));
        long batch=wage(project,f);var item=d.one("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=?",batch);assertEquals(new BigDecimal("5000.00"),item.get("netAmount"));assertEquals(new BigDecimal("100.00"),item.get("tax"));assertEquals(true,d.object(d.object(item.get("snapshotJson")).get("projectWage")).get("companyBearsIncomeTax"));
        approvePayroll(batch);payroll.publish(batch,Map.of("revision",d.one("SELECT revision FROM oa_hr_payroll WHERE id=?",batch).get("revision")));
        long user=id(item.get("userId"));AuthContext.set(new AuthContext.CurrentUser(user,"13811000211"));var slip=payroll.self().get(0);
        assertEquals(new BigDecimal("5000.00"),slip.get("netAmount"));assertEquals(new BigDecimal("100.00"),slip.get("companyIncomeTax"));assertEquals(BigDecimal.ZERO,slip.get("employeeIncomeTax"));assertEquals(true,slip.get("companyBearsIncomeTax"));
    }
    @Test void defaultEmployeeTaxStillDeductsAndChangingPayerUpdatesDraftWithoutAddingCustomerCharges(){
        long f=taxBearerForm(false),batch=wage(project,f);var bill=finance.saveMonthlyStatement(0,Map.of("sourceFormId",f,"dueDate","2026-12-20","statementAttachment","[{\"name\":\"账单.pdf\",\"fileName\":\"/profile/test/employee-tax.pdf\"}]"));
        assertEquals(new BigDecimal("4900.00"),d.one("SELECT net_amount FROM oa_hr_payroll_item WHERE payroll_id=?",batch).get("netAmount"));assertEquals(new BigDecimal("5000.00"),bill.get("directCostAmount"));
        var updated=finance.saveMonthlyStatement(id(bill.get("id")),Map.of("contractId",contract,"revision",bill.get("revision"),"dueDate","2026-12-20","statementAttachment",bill.get("statementAttachment"),"settlementDetails",Map.of("companyBearsIncomeTax",true)));
        assertEquals(bill.get("amount"),updated.get("amount"));assertEquals(new BigDecimal("5100.00"),updated.get("directCostAmount"));confirmBill(id(bill.get("id")));
        var item=d.one("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=?",batch);assertEquals(new BigDecimal("5000.00"),item.get("netAmount"));assertEquals(true,d.object(d.object(item.get("snapshotJson")).get("projectWage")).get("companyBearsIncomeTax"));
        assertThrows(ApiException.class,()->payroll.saveTax(batch,id(item.get("id")),Map.of("revision",d.one("SELECT revision FROM oa_hr_payroll WHERE id=?",batch).get("revision"),"tax",150)));
    }
    @Test void zeroTaxPayerChangesStillRespectPayrollApprovalLock(){
        long f=financialReviewSource(),batch=wage(project,f);var bill=reviewedBill(f,5000,0,0);d.jdbc.update("UPDATE oa_hr_payroll SET status='approving' WHERE id=?",batch);
        assertThrows(ApiException.class,()->finance.saveMonthlyStatement(id(bill.get("id")),Map.of("contractId",contract,"revision",bill.get("revision"),"dueDate","2026-12-20","settlementDetails",Map.of("companyBearsIncomeTax",true))));
    }
    long financialReviewSource(){
        d.jdbc.update("UPDATE oa_crm_contract_version SET snapshot_json=? WHERE contract_id=? AND version_no=1",d.json(Map.of("amount",0,"startDate","2026-01-01","endDate","2026-12-31","billingMode","monthly","serviceType","position_outsourcing","serviceFeeRule","Fee1","settlementTemplate","unit_price_quantity","serviceConfig",Map.of("recruitmentRequired",false,"managementFeeUnit","m","payrollService",true,"socialInsuranceService",true,"housingFundService",true,"commercialInsuranceService",true))),contract);
        var person=new LinkedHashMap<String,Object>(person("13811000201","财务核对员工"));person.put("payrollAmount",5000);
        long f=id(s.saveForm(project,0,Map.of("serviceMonth","2026-11","details",Map.of("billQuoteVersion",2,"lines",List.of(Map.of("lineId","A","name","岗位服务","quantity",1,"unitPrice",167,"payrollAmount",5000,"socialInsuranceAmount",56,"housingFundAmount",24,"commercialInsuranceAmount",4)),"payrollRows",List.of(person)))).get("id"));submit(project,f);return f;
    }
    Map<String,Object> reviewedBill(long f,int gross,int tax,int cost){return finance.saveMonthlyStatement(0,Map.of("sourceFormId",f,"dueDate","2026-12-20","statementAttachment","[{\"name\":\"核对账单.pdf\",\"fileName\":\"/profile/test/review-payroll.pdf\"}]","settlementDetails",Map.of("payrollRows",List.of(Map.of("phone","13811000201","name","财务核对员工","grossPay",gross,"incomeTax",tax)),"additionalCost",cost)));}
    @Test void financialReviewExposesOnlyExplicitCostsAndPreservesAgreedFeesAndSource(){
        long f=financialReviewSource();String original=text(raw(f).get("detailsJson"));var bill=reviewedBill(f,5000,0,0);
        assertEquals(new BigDecimal("5167.00"),bill.get("amount"));assertEquals(new BigDecimal("5000.00"),bill.get("directCostAmount"));assertEquals(new BigDecimal("167.00"),bill.get("grossMargin"));assertTrue(text(bill.get("sourceCostHint")).contains("56.00"));
        var changed=finance.saveMonthlyStatement(id(bill.get("id")),Map.of("contractId",contract,"revision",bill.get("revision"),"dueDate","2026-12-20","statementAttachment",bill.get("statementAttachment"),"settlementDetails",Map.of("payrollRows",List.of(Map.of("phone","13811000201","name","财务核对员工","grossPay",5000,"incomeTax",100)),"additionalCost",100)));
        assertEquals(new BigDecimal("5167.00"),changed.get("amount"));assertEquals(new BigDecimal("5100.00"),changed.get("directCostAmount"));assertEquals(new BigDecimal("67.00"),changed.get("grossMargin"));assertEquals(new BigDecimal("167.00"),changed.get("commissionableAmount"));
        var summary=d.object(changed.get("payrollSummary"));assertEquals(new BigDecimal("4900.00"),summary.get("wageCostAmount"));assertEquals(new BigDecimal("100.00"),summary.get("incomeTaxAmount"));assertEquals(original,text(raw(f).get("detailsJson")));
        assertThrows(ApiException.class,()->finance.saveMonthlyStatement(id(bill.get("id")),Map.of("contractId",contract,"revision",changed.get("revision"),"dueDate","2026-12-20","settlementDetails",Map.of("payrollRows",List.of(Map.of("phone","13811000202","grossPay",5000))))));
    }
    @Test void confirmedFinancialWagesAreUsedWhenPayrollIsGeneratedLater(){
        long f=financialReviewSource();var bill=reviewedBill(f,5200,100,0);confirmBill(id(bill.get("id")));long batch=wage(project,f);
        var item=d.one("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=?",batch);assertEquals(new BigDecimal("5200.00"),item.get("grossAmount"));assertEquals(new BigDecimal("5100.00"),item.get("netAmount"));assertEquals(new BigDecimal("100.00"),item.get("tax"));
        assertEquals(id(bill.get("id")),id(d.object(item.get("snapshotJson")).get("financialStatementId")));
        assertThrows(ApiException.class,()->payroll.saveItemAdjustment(batch,id(item.get("id")),Map.of("revision",0,"grossPay",5300)));
    }
    @Test void confirmingReviewedWagesUpdatesOnlyDraftPayrollAndRequiresReverification(){
        long f=financialReviewSource(),batch=wage(project,f);d.jdbc.update("UPDATE oa_hr_payroll_item SET verified=1 WHERE payroll_id=?",batch);
        var bill=reviewedBill(f,5000,100,0);var item=d.one("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=?",batch);
        assertEquals(new BigDecimal("5000.00"),item.get("netAmount"));assertEquals(1,id(item.get("verified")));
        d.jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341400)",role);d.jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341400,'approve')",role);
        var process=Map.of("nodes",List.of(Map.of("id","start","type","start"),Map.of("id","approval","type","approval","name","财务核对","approver","pm"+pm),Map.of("id","end","type","end")),"edges",List.of(Map.of("source","start","target","approval"),Map.of("source","approval","target","end")));
        d.jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('statement-payroll-review',1,1,341400,'核定工资',?,'published')",d.json(process));
        d.jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341400,'statement_confirm','statement-payroll-review',1)");d.jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341400 AND action_code='statement_confirm'");
        var pending=actions.execute(Map.of("moduleId",341400,"actionCode","statement_confirm","payload",Map.of("statementId",bill.get("id"),"revision",bill.get("revision"))));assertEquals("pendingApproval",pending.get("status"));
        assertEquals(new BigDecimal("5000.00"),d.one("SELECT net_amount FROM oa_hr_payroll_item WHERE payroll_id=?",batch).get("netAmount"));
        login(pm);workflow.complete(Map.of("taskId",pending.get("taskId"),"instanceId",pending.get("instanceId"),"variables",Map.of("pass",true,"comment","")),pm);admin();item=d.one("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=?",batch);
        assertEquals(new BigDecimal("4900.00"),item.get("netAmount"));assertEquals(new BigDecimal("100.00"),item.get("tax"));assertEquals(0,id(item.get("verified")));
        assertTrue(d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_history WHERE entity_id=? AND action='客户账单核定工资同步，需重新核对'",Integer.class,batch)>0);
    }
    @Test void payrollEnteringApprovalPreventsFinancialWageChangesAndConfirmation(){
        long f=financialReviewSource(),batch=wage(project,f);var bill=reviewedBill(f,5000,100,0);
        d.jdbc.update("UPDATE oa_hr_payroll SET status='approving' WHERE id=?",batch);
        assertThrows(ApiException.class,()->confirmBill(id(bill.get("id"))));assertEquals("draft",finance.monthlyStatementDetail(id(bill.get("id"))).get("status"));
        assertThrows(ApiException.class,()->finance.saveMonthlyStatement(id(bill.get("id")),Map.of("contractId",contract,"revision",bill.get("revision"),"dueDate","2026-12-20","settlementDetails",Map.of("payrollRows",List.of(Map.of("phone","13811000201","grossPay",5200))))));
        assertEquals(new BigDecimal("5000.00"),d.one("SELECT net_amount FROM oa_hr_payroll_item WHERE payroll_id=?",batch).get("netAmount"));
    }
    @Test void approvedOrPaidPayrollStillAllowsCompanyCostReviewButNeverSalaryOverwrite(){
        long f=financialReviewSource(),batch=wage(project,f);d.jdbc.update("UPDATE oa_hr_payroll SET status='approved' WHERE id=?",batch);
        var bill=reviewedBill(f,5000,0,100);assertEquals(true,bill.get("payrollReviewLocked"));confirmBill(id(bill.get("id")));
        assertEquals(new BigDecimal("5167.00"),finance.monthlyStatementDetail(id(bill.get("id"))).get("amount"));assertEquals(new BigDecimal("5000.00"),d.one("SELECT net_amount FROM oa_hr_payroll_item WHERE payroll_id=?",batch).get("netAmount"));
        finance.reopenMonthlyStatement(id(bill.get("id")),Map.of("revision",finance.monthlyStatementDetail(id(bill.get("id"))).get("revision")));
        var current=finance.monthlyStatementDetail(id(bill.get("id")));
        assertTrue(assertThrows(ApiException.class,()->finance.saveMonthlyStatement(id(bill.get("id")),Map.of("contractId",contract,"revision",current.get("revision"),"dueDate","2026-12-20","settlementDetails",Map.of("payrollRows",List.of(Map.of("phone","13811000201","grossPay",5200)))))).getMessage().contains("关联工资"));
        long item=id(d.one("SELECT id FROM oa_hr_payroll_item WHERE payroll_id=?",batch).get("id"));d.jdbc.update("UPDATE oa_hr_payroll SET status='draft' WHERE id=?",batch);
        d.jdbc.update("INSERT INTO oa_hr_payment(item_id,request_token,amount,payment_date,status,reference_no,operator_id) VALUES(?,?,1,'2026-12-20','paid',?,1)",item,UUID.randomUUID().toString(),UUID.randomUUID().toString());
        assertThrows(ApiException.class,()->finance.saveMonthlyStatement(id(bill.get("id")),Map.of("contractId",contract,"revision",current.get("revision"),"dueDate","2026-12-20","settlementDetails",Map.of("payrollRows",List.of(Map.of("phone","13811000201","grossPay",5200))))));
    }
    @Test void legacyNetWagesWithSpecifiedTaxKeepTheNetAndCarryTaxIntoPayroll(){
        var row=new LinkedHashMap<String,Object>(person("13811000103","原实发员工"));row.put("payrollAmount",3000);row.put("incomeTax",100);
        long form=id(s.saveForm(project,0,Map.of("serviceMonth","2026-11","details",Map.of("billQuoteVersion",2,"payrollBillingMode","separate","lines",List.of(Map.of("name","服务","baseAmount",16700)),"payrollRows",List.of(row)))).get("id"));
        submit(project,form);long batch=id(s.generatePayroll(project,form,Map.of("revision",raw(form).get("revision"))).get("payrollId"));
        var item=d.one("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=?",batch);
        assertEquals(new BigDecimal("3000.00"),item.get("netAmount"));assertEquals(new BigDecimal("3100.00"),item.get("grossAmount"));assertEquals(new BigDecimal("100.00"),item.get("tax"));
        assertEquals(false,d.object(item.get("snapshotJson")).get("netOnly"));
        var bill=finance.saveMonthlyStatement(0,Map.of("sourceFormId",form,"dueDate","2026-12-20"));assertEquals(new BigDecimal("3267.00"),bill.get("amount"));assertEquals(new BigDecimal("167.00"),bill.get("commissionableAmount"));
    }
    @Test void incomeTaxAndSeparateWagesReachPayrollAndTheCustomerStatementWithoutDoubleCharging(){
        var first=new LinkedHashMap<String,Object>(person("13811000101","工资甲"));first.putAll(Map.of("grossPay",3000,"incomeTax",100,"billingLineId","A"));
        var second=new LinkedHashMap<String,Object>(person("13811000102","工资乙"));second.putAll(Map.of("grossPay",2000,"billingLineId","A"));
        long form=id(s.saveForm(project,0,Map.of("serviceMonth","2026-11","details",Map.of("employeeCostVersion",2,"billQuoteVersion",2,"payrollBillingMode","separate","lines",List.of(Map.of("lineId","A","name","服务费","baseAmount",16700,"otherFees",20)),"payrollRows",List.of(first,second)))).get("id"));
        var saved=d.object(raw(form).get("detailsJson"));var wages=d.records(saved.get("payrollRows"));
        assertEquals(100,new BigDecimal(String.valueOf(wages.get(0).get("incomeTax"))).intValue());assertEquals(0,new BigDecimal(String.valueOf(wages.get(1).get("incomeTax"))).signum());
        assertEquals(2900,new BigDecimal(String.valueOf(wages.get(0).get("payrollAmount"))).intValue());
        submit(project,form);long batch=id(s.generatePayroll(project,form,Map.of("revision",raw(form).get("revision"))).get("payrollId"));
        assertEquals(new BigDecimal("100.00"),d.jdbc.queryForObject("SELECT SUM(tax) FROM oa_hr_payroll_item WHERE payroll_id=?",BigDecimal.class,batch));
        assertEquals(new BigDecimal("4900.00"),d.jdbc.queryForObject("SELECT SUM(net_amount) FROM oa_hr_payroll_item WHERE payroll_id=?",BigDecimal.class,batch));
        var bill=finance.saveMonthlyStatement(0,Map.of("sourceFormId",form,"dueDate","2026-12-20"));
        assertEquals(new BigDecimal("5187.00"),bill.get("amount"));assertEquals(new BigDecimal("167.00"),bill.get("commissionableAmount"));assertEquals(new BigDecimal("5000.00"),bill.get("directCostAmount"));
        assertEquals("draft",bill.get("status"));assertEquals("separate",d.object(bill.get("settlementDetailsJson")).get("payrollBillingMode"));
    }
    void admin() {AuthContext.set(new AuthContext.CurrentUser(1L,"13610316814"));}
    void login(long user) {AuthContext.set(new AuthContext.CurrentUser(user,"pm"+user));}
    long project(String name,long manager) {return d.insert("INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,code,name,manager_user_id,status,target_date,create_by) VALUES(1,?,?,?,?,?,'active','2026-12-31',?)",customer,contract,UUID.randomUUID().toString(),name,manager,manager);}
    Map<String,Object> person(String phone,String name) {return new LinkedHashMap<>(Map.of("phone",phone,"name",name,"positionName","客服服务","startDate","2026-01-01","contractStart","2026-01-01","contractEnd","2026-12-31","accountName",name,"bankName","测试银行","bankAccount","6222"+phone));}
    long associate(long project,String phone,String name) {
        s.associate(project,Map.of("deptId",dept,"initialPassword","TestWorkforce123!","rows",List.of(person(phone,name))));
        return d.jdbc.queryForObject("SELECT user_id FROM sys_user WHERE phonenumber=?",Long.class,phone);
    }
    Map<String,Object> formBody(String phone,String name) {
        var line=Map.<String,Object>of("name",name,"phone",phone,"baseAmount",66978.33,"payrollAmount",66978.33,"bankAccount","6222"+phone);
        return new LinkedHashMap<>(Map.of("serviceMonth","2026-11","details",Map.of("lines",List.of(line),"socialInsurance","依劳动合同购买","payrollRows",List.of(Map.of("name",name,"phone",phone,"payrollAmount",66978.33)))));
    }
    long form(long project,String phone,String name) {return id(s.saveForm(project,0,formBody(phone,name)).get("id"));}
    Map<String,Object> raw(long form) {return d.one("SELECT * FROM oa_project_service_form WHERE id=?",form);}
    Map<String,Object> submit(long project,long form) {
        return actions.execute(Map.of("moduleId",341802,"actionCode","service_followup","submissionKey",UUID.randomUUID().toString(),"payload",Map.of("projectId",project,"formId",form,"formRevision",raw(form).get("revision"),"handlerUserId",pm)));
    }
    long wage(long project,long form) {return id(s.generatePayroll(project,form,Map.of("revision",raw(form).get("revision"))).get("payrollId"));}

    long child(long project) {
        return d.jdbc.queryForObject("SELECT workforce_dept_id FROM oa_delivery_project WHERE id=?",Long.class,project);
    }
    @Test void projectImportRetainsClientFieldsAndOnlyExportsSubmittedIdentityWithPermission() {
        String card="00000020000101001X";
        var row=Map.of("name","外包样例","phone","13811000016","positionName","分拣员",
                "cityName","南京","idCard",card,"personnelTypeName","门店全职");
        login(pm);
        s.associate(project,Map.of("source","import","rows",List.of(row)));
        var staff=s.roster(project).get(0);
        assertFalse(staff.containsKey("idCard"));
        assertEquals("****001X",staff.get("maskedIdCard"));
        assertEquals("南京",staff.get("cityName"));
        assertEquals("门店全职",staff.get("personnelTypeName"));
        assertThrows(ApiException.class,()->s.exportRoster(project));
        admin();
        assertEquals(card,s.exportRoster(project).get(0).get("idCard"));
        long user=id(staff.get("userId"));
        var profile=employees.detail(user);
        assertEquals("江苏省",profile.get("workProvince"));assertEquals("南京市",profile.get("workCity"));
        assertEquals(card,profile.get("idCard"));
        assertFalse(d.records(profile.get("projectAssignments")).get(0).containsKey("idCard"));
        var second=new LinkedHashMap<String,Object>(row);
        second.put("cityName","南昌");second.put("personnelTypeName","门店兼职");
        second.put("idCard","000000200001010012");
        assertThrows(ApiException.class,()->s.associate(otherProject,Map.of("rows",List.of(second))));
        second.remove("idCard");
        s.associate(otherProject,Map.of("rows",List.of(second)));
        assertEquals("南昌",s.roster(otherProject).get(0).get("cityName"));
        assertEquals("门店兼职",s.roster(otherProject).get(0).get("personnelTypeName"));
        assertTrue(text(s.exportRoster(otherProject).get(0).get("idCard")).isEmpty());
        assertEquals("南京市",employees.detail(user).get("workCity"));
        assertEquals("南京",s.roster(project).get(0).get("cityName"));
    }
    @Test void invalidNumericIdentityIsRejectedBeforeOnboarding() {
        var row=person("13811000016","外包样例");
        for(Object card:List.of(123456789012345678L,"1.23456E+17","0".repeat(33))) {
            row.put("idCard",card);
            assertTrue(assertThrows(ApiException.class,()->s.associate(project,Map.of("rows",List.of(row)))).getMessage().contains("身份证号"));
        }
        assertTrue(s.roster(project).isEmpty());
    }
    @Test void missingDatesAndDeletedDefaultUseCompanyOutsourcingFolderOnce() {
        long root=d.jdbc.queryForObject("SELECT company_dept_id FROM sys_tenant WHERE tenant_id=1",Long.class);
        d.jdbc.update("UPDATE sys_dept SET del_flag='2' WHERE dept_id=?",dept);
        d.jdbc.update("INSERT INTO sys_dept(dept_id,parent_id,ancestors,dept_name,dept_type) VALUES(99642,?,?,'外包项目','outsourced')",root,"0,"+root);
        assertEquals(99642,id(d.object(s.options(project).get("defaultDepartment")).get("id")));
        var row=person("13811000008","导入甲");
        row.put("startDate"," ");row.put("contractStart",null);row.remove("contractEnd");
        var body=Map.<String,Object>of("source","import","rows",List.of(row));
        assertEquals(1,s.associate(project,body).get("createdCount"));
        var staff=s.roster(project).get(0);
        assertEquals(com.seal.oa.recruitment.RecruitmentService.today().toString(),text(staff.get("startDate")));
        assertEquals("在职中",staff.get("personnelStatus"));
        assertNull(staff.get("contractStart"));assertNull(staff.get("contractEnd"));
        var dep=d.one("SELECT d.* FROM sys_dept d JOIN sys_user u ON u.dept_id=d.dept_id WHERE u.user_id=?",staff.get("userId"));
        assertEquals(99642,id(dep.get("parentId")));assertEquals(child(project),id(dep.get("deptId")));
        assertEquals("人员项目A",dep.get("deptName"));assertEquals("outsourced",dep.get("deptType"));
        assertEquals("0,"+root+",99642",dep.get("ancestors"));
        assertEquals(1,s.associate(project,body).get("unchangedCount"));
        var other=Map.of("phone","13811000009","name","手动乙","positionName","客服","contractEnd","2027-03-01");
        s.associate(project,Map.of("rows",List.of(other)));
        assertEquals(2,d.jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE dept_id=?",Integer.class,child(project)));
        assertEquals(1,d.jdbc.queryForObject("SELECT COUNT(*) FROM sys_dept WHERE parent_id=99642",Integer.class));
    }
    @Test void projectBindingSurvivesRenameAndSeparatesNamesakesWithoutMovingSharedAccounts() {
        d.jdbc.update("INSERT INTO sys_dept(dept_id,parent_id,ancestors,dept_name,dept_type) VALUES(99642,99640,'0,99640','人员项目A','outsourced')");
        long user=associate(project,"13811000008","共享员工");
        assertEquals(99642,child(project));
        long namesake=project("人员项目A",pm);
        associate(namesake,"13811000008","共享员工");
        assertNotEquals(child(project),child(namesake));
        assertEquals(99642,d.jdbc.queryForObject("SELECT dept_id FROM sys_user WHERE user_id=?",Long.class,user));
        d.jdbc.update("UPDATE oa_delivery_project SET name='改名后的项目A' WHERE id=?",project);
        associate(project,"13811000009","新员工");
        assertEquals(99642,child(project));
        assertEquals(2,d.jdbc.queryForObject("SELECT COUNT(*) FROM sys_dept WHERE parent_id=?",Integer.class,dept));
        assertEquals("人员项目A",s.options(project).get("projectDepartmentName"));
    }
    @Test void invalidDatesDoNotCreateDepartmentsAndBlankReimportsKeepTheOriginalStart() {
        var row=person("13811000008","导入甲");
        row.put("startDate","2026-02-30");
        assertThrows(ApiException.class,()->s.associate(project,Map.of("rows",List.of(row))));
        row.put("startDate","");row.put("contractEnd","2025-12-31");
        assertThrows(ApiException.class,()->s.associate(project,Map.of("rows",List.of(row))));
        assertEquals(0,d.jdbc.queryForObject("SELECT COUNT(*) FROM sys_dept WHERE parent_id=?",Integer.class,dept));
        associate(project,"13811000008","导入甲");
        row.put("contractEnd","");
        assertEquals(1,s.associate(project,Map.of("rows",List.of(row))).get("unchangedCount"));
        assertEquals("2026-01-01",text(s.roster(project).get(0).get("startDate")));
    }

    @Test void sharedExternalDepartmentDoesNotExposeOtherProjectsOrCreateInternalPermissions() {
        login(pm);long a=associate(project,"13811000001","外包甲");
        login(otherPm);long b=associate(otherProject,"13811000002","外包乙");
        login(pm);
        assertEquals(1,s.roster(project).size());
        assertThrows(ApiException.class,()->s.roster(otherProject));
        assertThrows(ApiException.class,()->s.associate(otherProject,Map.of("deptId",dept,"rows",List.of(person("13811000003","越界")))));
        assertTrue(employees.list(Map.of("workforceType","outsourced")).stream().anyMatch(r->id(r.get("userId"))==a));
        assertTrue(employees.list(Map.of("workforceType","outsourced")).stream().noneMatch(r->id(r.get("userId"))==b));
        assertThrows(ApiException.class,()->employees.detail(b));
        assertTrue(d.system.hasModuleAccess(a,SELF));assertFalse(d.system.hasModuleAccess(a,PAYROLL));assertFalse(d.system.hasModuleAccess(a,341802));
        assertEquals(List.of("project_employee"),d.system.roleKeys(a));
    }
    @Test void departmentRenameDoesNotChangeClassificationAndMultipleProjectsKeepHistory() {
        long user=associate(project,"13811000001","外包甲");
        d.jdbc.update("UPDATE sys_dept SET dept_name='统一项目用工中心' WHERE dept_id=?",dept);
        associate(otherProject,"13811000001","外包甲");
        assertTrue(d.system.isOutsourced(user));
        assertEquals(2,d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_employee WHERE user_id=?",Integer.class,user));
        var a=s.roster(project).get(0);s.endAssignment(project,id(a.get("id")),Map.of("revision",a.get("revision"),"endDate","2026-11-30"));
        assertNotNull(s.roster(project).get(0).get("endDate"));
        assertEquals("active",d.one("SELECT employment_status FROM oa_hr_employee WHERE user_id=?",user).get("employmentStatus"));
        assertNull(s.roster(otherProject).get(0).get("endDate"));
    }
    @Test void internalPeopleCannotBeSilentlyConvertedAndBatchIsAtomic() {
        assertThrows(ApiException.class,()->s.associate(project,Map.of("deptId",99641,"rows",List.of(person("13811000001","外包甲")))));
        assertThrows(ApiException.class,()->s.associate(project,Map.of("deptId",dept,"initialPassword","Test12345!","rows",List.of(person("13811000001","外包甲"),person("invalid","错误行")))));
        assertEquals(0,d.jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE phonenumber='13811000001'",Integer.class));
    }
    @Test void noRecruitmentFlagSelectsServiceFormRegardlessOfServiceType() {
        assertTrue(ContractServiceType.requiresServiceJd(Map.of("recruitmentRequired",false)));
        assertFalse(projects.detail(project).get("recruitmentRequired").equals(true));
        associate(project,"13811000001","外包甲");long form=form(project,"13811000001","外包甲");
        d.jdbc.update("UPDATE oa_delivery_project SET status='unassigned' WHERE id=?",project);
        assertEquals("completed",submit(project,form).get("status"));
        assertEquals("active",d.one("SELECT status FROM oa_delivery_project WHERE id=?",project).get("status"));
        assertEquals("active",raw(form).get("status"));assertNull(raw(form).get("handlerUserId"),"The applicant cannot appoint a handler");
        assertEquals(0,d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_recruit_job WHERE contract_id=?",Integer.class,contract));
    }
    @Test void netOnlyProjectPayrollKeepsAmountsAndGenerationIsIdempotent() {
        associate(project,"13811000001","外包甲");long f=form(project,"13811000001","外包甲");submit(project,f);long batch=wage(project,f);
        var item=d.one("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=?",batch);
        assertEquals(new BigDecimal("66978.33"),item.get("netAmount"));assertEquals(new BigDecimal("0.00"),item.get("tax"));
        assertEquals(new BigDecimal("0.00"),item.get("baseAmount"));
        assertEquals(batch,id(s.generatePayroll(project,f,Map.of("revision",0)).get("payrollId")));
        assertEquals(1,d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll WHERE batch_type='project'",Integer.class));
        payroll.saveTax(batch,id(item.get("id")),Map.of("revision",0,"tax",100));
        assertEquals(new BigDecimal("66978.33"),d.one("SELECT net_amount FROM oa_hr_payroll_item WHERE id=?",item.get("id")).get("netAmount"),"Historic net wages do not deduct recorded tax again");
        assertThrows(ApiException.class,()->s.saveForm(project,f,formBody("13811000001","外包甲")));
    }
    @Test void payrollCannotBeRedirectedByClientUserIdOrWrongPhoneName() {
        associate(project,"13811000001","外包甲");associate(otherProject,"13811000002","外包乙");
        long f=form(project,"13811000002","外包甲");
        assertThrows(ApiException.class,()->submit(project,f));
        assertEquals(0,d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll WHERE batch_type='project'",Integer.class));
    }
    long detailedForm(){
        var cfg=Map.of("recruitmentRequired",false,"payrollService",true,"socialInsuranceService",true,"housingFundService",true,"commercialInsuranceService",true,"managementFeeUnit","h","pricingMode","bundled");
        d.jdbc.update("UPDATE oa_crm_contract_version SET snapshot_json=? WHERE contract_id=?",d.json(Map.of("amount",0,"startDate","2026-01-01","endDate","2026-12-31","billingMode","monthly","serviceType","position_outsourcing","serviceFeeRule","Fee1","settlementTemplate","unit_price_quantity","serviceConfig",cfg)),contract);
        var row=new LinkedHashMap<String,Object>(person("13811000011","明细员工"));row.putAll(Map.of("billingLineId","A","grossPay",6000,"employeeSocial",600,"employeeFund",300,"incomeTax",100,"employerSocial",1200,"employerFund",300,"commercialInsurance",50));
        return id(s.saveForm(project,0,Map.of("serviceMonth","2026-11","details",Map.of("employeeCostVersion",2,"lines",List.of(Map.of("lineId","A","name","跟车员","quantity",1583,"unitPrice",35)),"payrollRows",List.of(row)))).get("id"));
    }
    Map<String,Object> voidBody(Map<String,Object> plan,boolean rebuild){return Map.of("revision",plan.get("revision"),"stateToken",plan.get("stateToken"),"cascade",true,"rebuild",rebuild);}
    void confirmBill(long bill){var row=finance.monthlyStatementDetail(bill);finance.confirmStatement(new com.seal.oa.workflow.WorkflowActionContext(0,341400,"statement_confirm","crm.finance.statement_confirm",Map.of(),new LinkedHashMap<>(Map.of("statementId",bill,"revision",row.get("revision"))),1L,"13610316814"));}
    long billFor(long form){finance.saveMonthlyStatement(0,Map.of("sourceFormId",form,"dueDate","2026-12-15","statementAttachment","[{\"name\":\"账单.pdf\",\"fileName\":\"/profile/test/void.pdf\"}]"));long bill=id(raw(form).get("statementId"));confirmBill(bill);return bill;}
    @Test void voidingAndRebuildingRetainsOldApprovalsPeopleAndAllLinkedUnpaidDocuments(){
        long f=detailedForm();submit(project,f);long wage=wage(project,f),bill=billFor(f);String original=text(raw(f).get("detailsJson"));
        var plan=lifecycle.preview("service-form",f);assertEquals(true,plan.get("canVoid"));assertEquals(3,((List<?>)plan.get("entries")).size());
        assertThrows(ApiException.class,()->lifecycle.execute("service-form",f,Map.of("revision",raw(f).get("revision"),"cascade",false)));
        var result=lifecycle.execute("service-form",f,voidBody(plan,true));long replacement=id(result.get("replacementId"));assertNotEquals(f,replacement);
        assertEquals("void",raw(f).get("status"));assertEquals(original,raw(f).get("detailsJson"));assertEquals(wage,id(raw(f).get("payrollId")));assertEquals(bill,id(raw(f).get("statementId")));
        assertEquals("void",d.one("SELECT status FROM oa_hr_payroll WHERE id=?",wage).get("status"));assertEquals("void",finance.monthlyStatementDetail(bill).get("status"));
        assertEquals("draft",raw(replacement).get("status"));assertEquals(f,id(raw(replacement).get("previousId")));assertEquals(2,raw(replacement).get("documentVersion"));assertNull(raw(replacement).get("workflowRequestId"));assertNull(raw(replacement).get("payrollId"));assertNull(raw(replacement).get("statementId"));
        assertEquals(1,s.roster(project).size());assertEquals(1,d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_service_form WHERE project_id=? AND service_month='2026-11' AND status<>'void'",Integer.class,project));
        assertThrows(ApiException.class,()->s.saveForm(project,f,Map.of("revision",raw(f).get("revision"),"serviceMonth","2026-11","details",d.object(raw(f).get("detailsJson")))));
    }
    @Test void voidPermissionIsExplicitAndIsNeverInheritedFromManage(){
        long f=detailedForm();login(pm);d.jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'manage')",role);
        assertFalse(d.system.hasModuleAction(pm,341802,"service_void"));assertEquals(403,assertThrows(ApiException.class,()->lifecycle.preview("service-form",f)).code());
        d.jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'service_void')",role);
        d.jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341802 AND action_code IN ('manage','service_followup')",role);
        assertTrue(d.system.hasModuleAction(pm,341802,"service_void"));var plan=lifecycle.preview("service-form",f);assertEquals(false,plan.get("canRebuild"));lifecycle.execute("service-form",f,voidBody(plan,false));assertEquals("void",raw(f).get("status"));
    }
    @Test void actualWagePaymentBlocksEvenSuperAdministratorAndDoesNotPartiallyVoid(){
        long f=detailedForm();submit(project,f);long batch=wage(project,f);long item=id(d.one("SELECT id FROM oa_hr_payroll_item WHERE payroll_id=?",batch).get("id"));
        d.jdbc.update("INSERT INTO oa_hr_payment(item_id,request_token,amount,payment_date,status,reference_no,operator_id) VALUES(?,? ,1,'2026-12-01','paid','实际发放',1)",item,UUID.randomUUID().toString());
        var plan=lifecycle.preview("service-form",f);assertEquals(false,plan.get("canVoid"));assertTrue(text(plan.get("blockedReasons")).contains("实际发放"));assertThrows(ApiException.class,()->lifecycle.execute("service-form",f,voidBody(plan,true)));assertEquals("active",raw(f).get("status"));assertEquals("draft",d.one("SELECT status FROM oa_hr_payroll WHERE id=?",batch).get("status"));
    }
    @Test void sourceStatementCanBeVoidedAndRebuiltWithoutMixingMonthlySources(){
        long f=detailedForm();submit(project,f);long bill=billFor(f);var plan=lifecycle.preview("statement",bill);var result=lifecycle.execute("statement",bill,voidBody(plan,true));long next=id(result.get("replacementId"));
        assertEquals("void",finance.monthlyStatementDetail(bill).get("status"));var draft=finance.monthlyStatementDetail(next);assertEquals("draft",draft.get("status"));assertEquals(true,draft.get("canEdit"));assertEquals(next,id(raw(f).get("statementId")));
        finance.saveMonthlyStatement(next,Map.of("contractId",contract,"revision",draft.get("revision"),"dueDate","2026-12-20","statementAttachment","[{\"name\":\"新账单.pdf\",\"fileName\":\"/profile/test/v2.pdf\"}]"));
        assertEquals("draft",finance.monthlyStatementDetail(next).get("status"));confirmBill(next);
        assertEquals("active",finance.monthlyStatementDetail(next).get("status"));assertNotEquals(finance.monthlyStatementDetail(bill).get("termKey"),finance.monthlyStatementDetail(next).get("termKey"));
    }
    @Test void aChangedDependencyRequiresFreshVoidPreview(){
        long f=detailedForm();submit(project,f);long bill=billFor(f);var plan=lifecycle.preview("service-form",f);d.jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET revision=revision+1 WHERE id=?",bill);
        assertThrows(ApiException.class,()->lifecycle.execute("service-form",f,voidBody(plan,true)));assertEquals("active",raw(f).get("status"));assertEquals("active",finance.monthlyStatementDetail(bill).get("status"));
    }
    @Test void confirmedInvoiceBlocksCascadeAndApprovedFinanceApplicationsCanBeCopied(){
        long f=detailedForm();submit(project,f);long bill=billFor(f);String term=text(finance.monthlyStatementDetail(bill).get("termKey"));
        long record=d.insert("INSERT INTO oa_finance_record(record_type,customer_id,contract_id,term_key,amount,status,create_token,create_user_id) VALUES('invoice',?,?,?,100,'approved',?,1)",customer,contract,term,UUID.randomUUID().toString());
        var plan=lifecycle.preview("record",record);long replacement=id(lifecycle.execute("record",record,voidBody(plan,true)).get("replacementId"));
        assertNotEquals(record,replacement);assertEquals("void",finance.detail(record).get("status"));assertEquals("draft",finance.detail(replacement).get("status"));assertNull(finance.detail(replacement).get("workflowRequestId"));assertEquals(record,id(finance.detail(replacement).get("previousId")));
        d.jdbc.update("UPDATE oa_finance_record SET status='confirmed',confirm_time=CURRENT_TIMESTAMP WHERE id=?",replacement);
        var blocked=lifecycle.preview("service-form",f);assertEquals(false,blocked.get("canVoid"));assertThrows(ApiException.class,()->lifecycle.execute("service-form",f,voidBody(blocked,true)));assertEquals("active",raw(f).get("status"));assertEquals("active",finance.monthlyStatementDetail(bill).get("status"));
    }
    @Test void lifecycleSchemaUpgradeCanRunAgainWithHistoricalMonthlyVersions() throws Exception{
        long f=detailedForm();var p=lifecycle.preview("service-form",f);lifecycle.execute("service-form",f,voidBody(p,true));lifecycleMigration.run(null);assertEquals(2,d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_service_form WHERE project_id=?",Integer.class,project));
    }
    @Test void unifiedBillPersistsQuotesAndManualPositionsAndAutomaticallyAssociatesServiceDates(){
        long f=detailedForm();var detail=d.object(raw(f).get("detailsJson"));detail.put("billQuoteVersion",2);
        var line=d.records(detail.get("lines")).get(0);line.put("otherFees",100);line.put("remark","含人工保险，另收客户确认费用");detail.put("lines",List.of(line));
        var employee=d.records(detail.get("payrollRows")).get(0);employee.remove("startDate");employee.remove("billingLineId");employee.put("positionName","临时服务岗位");detail.put("payrollRows",List.of(employee));
        var signed=d.object(d.one("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id=?",contract).get("snapshotJson"));signed.put("startDate","2026-11-15");d.jdbc.update("UPDATE oa_crm_contract_version SET snapshot_json=? WHERE contract_id=?",d.json(signed),contract);
        s.saveForm(project,f,Map.of("revision",raw(f).get("revision"),"serviceMonth","2026-11","details",detail));submit(project,f);
        var assignment=s.roster(project).get(0);assertEquals("临时服务岗位",assignment.get("positionName"));assertEquals("2026-11-15",String.valueOf(assignment.get("startDate")));
        var saved=d.object(raw(f).get("detailsJson"));assertEquals(1,d.records(saved.get("lines")).size());assertEquals(line.get("remark"),d.records(saved.get("lines")).get(0).get("remark"));
        var savedEmployee=d.records(saved.get("payrollRows")).get(0);for(String field:List.of("employeeSocial","employeeFund","employerSocial","employerFund","commercialInsurance","socialBase","fundBase"))assertEquals(0,new BigDecimal(String.valueOf(savedEmployee.get(field))).signum(),field);
        assertEquals(100,new BigDecimal(String.valueOf(savedEmployee.get("incomeTax"))).intValue());
        finance.saveMonthlyStatement(0,Map.of("sourceFormId",f,"dueDate","2026-12-15","statementAttachment","[{\"name\":\"客户账单.pdf\",\"fileName\":\"/profile/test/explicit.pdf\"}]"));
        var bill=finance.monthlyStatementDetail(id(raw(f).get("statementId")));assertEquals(new BigDecimal("61505.00"),bill.get("amount"));
        var source=d.object(s.financeSource(f).get("details"));assertEquals(2,source.get("billQuoteVersion"));assertEquals(line.get("remark"),d.records(source.get("lines")).get(0).get("remark"));
        long batch=wage(project,f);var item=d.one("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=?",batch);assertEquals(new BigDecimal("5900.00"),item.get("netAmount"));
        payroll.saveItemAdjustment(batch,id(item.get("id")),Map.of("revision",0,"employeeSocial",600,"employeeFund",300,"employerSocial",1200,"employerFund",300,"commercialInsurance",50,"incomeTax",100));
        assertEquals(new BigDecimal("5000.00"),d.one("SELECT net_amount FROM oa_hr_payroll_item WHERE id=?",item.get("id")).get("netAmount"));assertEquals(new BigDecimal("61505.00"),finance.monthlyStatementDetail(id(raw(f).get("statementId"))).get("amount"));
    }
    void approvePayroll(long batch){
        var item=d.one("SELECT id FROM oa_hr_payroll_item WHERE payroll_id=?",batch);
        payroll.verifyItems(batch,Map.of("revision",d.one("SELECT revision FROM oa_hr_payroll WHERE id=?",batch).get("revision"),"itemIds",List.of(item.get("id"))));
        actions.execute(Map.of("moduleId",PAYROLL,"actionCode","submit","payload",Map.of("payrollId",batch,"revision",d.one("SELECT revision FROM oa_hr_payroll WHERE id=?",batch).get("revision")),"submissionKey",UUID.randomUUID().toString()));
    }
    @Test void customerBillPrecedesPayrollAndKeepsQuotedAmountsIndependentOfLaterPayrollChanges(){
        long f=detailedForm();submit(project,f);String original=text(raw(f).get("detailsJson"));
        assertNotNull(s.financeSource(f));
        finance.saveMonthlyStatement(0,Map.of("sourceFormId",f,"dueDate","2026-12-15","statementAttachment","[{\"name\":\"客户账单.pdf\",\"fileName\":\"/profile/test/wages.pdf\"}]"));
        long batch=wage(project,f);
        var item=d.one("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=?",batch);
        assertEquals(new BigDecimal("5000.00"),item.get("netAmount"));assertEquals(new BigDecimal("100.00"),item.get("tax"));
        payroll.saveItemAdjustment(batch,id(item.get("id")),Map.of("revision",0,"grossPay",6500,"tax",150));
        assertEquals(new BigDecimal("5450.00"),d.one("SELECT net_amount FROM oa_hr_payroll_item WHERE id=?",item.get("id")).get("netAmount"));
        approvePayroll(batch);
        var source=s.financeSource(f);var detail=d.object(source.get("details"));
        assertEquals(6000,new BigDecimal(String.valueOf(d.records(detail.get("payrollRows")).get(0).get("grossPay"))).intValue());
        assertEquals(original,raw(f).get("detailsJson"),"Original service-form approval remains frozen");
        var bill=d.one("SELECT * FROM oa_crm_contract_monthly_settlement WHERE id=?",raw(f).get("statementId"));
        assertEquals(new BigDecimal("61405.00"),bill.get("amount"));assertEquals(new BigDecimal("6000.00"),bill.get("directCostAmount"));
        assertThrows(ApiException.class,()->payroll.reopen(batch,Map.of("revision",d.one("SELECT revision FROM oa_hr_payroll WHERE id=?",batch).get("revision"),"reason","不能覆盖已结算金额")));
    }
    long serviceBill(Map<String,Object> flags,Map<String,Object> row){
        var cfg=new LinkedHashMap<String,Object>(Map.of("recruitmentRequired",false,"payrollService",false,"socialInsuranceService",false,"housingFundService",false,"commercialInsuranceService",false,"managementFeeUnit","h","pricingMode","separate"));cfg.putAll(flags);
        d.jdbc.update("UPDATE oa_crm_contract_version SET snapshot_json=? WHERE contract_id=?",d.json(Map.of("amount",0,"startDate","2026-01-01","endDate","2026-12-31","billingMode","monthly","serviceType","position_outsourcing","serviceFeeRule","Fee1","settlementTemplate","unit_price_quantity","serviceConfig",cfg)),contract);
        return id(s.saveForm(project,0,Map.of("serviceMonth","2026-11","details",Map.of("employeeCostVersion",2,"lines",List.of(Map.of("lineId","A","name","跟车服务","quantity",1,"unitPrice",100,"directCostAmount",999999,"defaultFundBase",999999)),"additionalCost",999999,"taxAmount",999999,"socialInsurance","实际参保","housingFund","不应保留","payrollRows",List.of(row)))).get("id"));
    }
    @Test void insuranceOnlyBillDoesNotRequireSalaryOrBankDetailsAndIgnoresUnselectedAmounts(){
        var row=new LinkedHashMap<String,Object>(person("13811000018","社保员工"));row.putAll(Map.of("billingLineId","A","grossPay",9999,"incomeTax",9999,"employeeSocial",600,"employerSocial",1200,"employeeFund",999999,"employerFund",999999,"commercialInsurance",999999));for(String field:List.of("accountName","bankName","bankAccount"))row.remove(field);
        long f=serviceBill(Map.of("socialInsuranceService",true),row);var detail=d.object(raw(f).get("detailsJson"));var employee=d.records(detail.get("payrollRows")).get(0);
        assertEquals(0,new BigDecimal(String.valueOf(employee.get("grossPay"))).signum());assertEquals(0,new BigDecimal(String.valueOf(employee.get("employerFund"))).signum());assertFalse(employee.containsKey("bankAccount"));assertFalse(employee.containsKey("laborCost"));
        assertFalse(detail.containsKey("additionalCost"));assertFalse(detail.containsKey("taxAmount"));assertFalse(detail.containsKey("housingFund"));
        assertTrue(Boolean.TRUE.equals(d.object(s.formEmployeeInfo(project,f).get("check")).get("ready")));submit(project,f);assertEquals(1,s.roster(project).size());
        assertThrows(ApiException.class,()->wage(project,f));
        finance.saveMonthlyStatement(0,Map.of("sourceFormId",f,"dueDate","2026-12-15","statementAttachment","[{\"name\":\"账单.pdf\",\"fileName\":\"/profile/test/social.pdf\"}]"));
        assertEquals(new BigDecimal("100.00"),d.one("SELECT amount FROM oa_crm_contract_monthly_settlement WHERE id=?",raw(f).get("statementId")).get("amount"));
    }
    @Test void noPersonnelServicesMeansOnlyTheCustomerBillingLinesAreStored(){
        long f=serviceBill(Map.of(),Map.of("phone","invalid","grossPay",99999,"employeeFund",99999));var detail=d.object(raw(f).get("detailsJson"));
        assertTrue(((List<?>)detail.get("payrollRows")).isEmpty());
        submit(project,f);assertTrue(s.roster(project).isEmpty());
    }
    @Test void projectWageReturnRestoresSourceEditingAndPreservesFormerBatchHistory(){
        long f=detailedForm();submit(project,f);long batch=wage(project,f);
        payroll.returnProjectSource(batch,Map.of("revision",0,"reason","请核实项目原始工资"));
        assertEquals("rejected",raw(f).get("status"));assertNull(raw(f).get("payrollId"));
        assertEquals("void",d.one("SELECT status FROM oa_hr_payroll WHERE id=?",batch).get("status"));
        assertEquals(1,d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll_item WHERE payroll_id=?",Integer.class,batch));
        assertEquals(1,d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE task_id=? AND status='todo'",Integer.class,"project-form-return-"+f));
    }
    @Test void detailedPublishedPayslipShowsOwnDeductionsAndNeverEmployerCosts(){
        long f=detailedForm();submit(project,f);long batch=wage(project,f);approvePayroll(batch);
        payroll.publish(batch,Map.of("revision",d.one("SELECT revision FROM oa_hr_payroll WHERE id=?",batch).get("revision")));
        long user=d.jdbc.queryForObject("SELECT user_id FROM sys_user WHERE phonenumber='13811000011'",Long.class);login(user);
        var slip=payroll.self().get(0);assertEquals(new BigDecimal("100.00"),slip.get("tax"));assertEquals(new BigDecimal("600.0"),new BigDecimal(String.valueOf(slip.get("employeeSocial"))).setScale(1));
        assertFalse(slip.containsKey("employerSocial"));assertFalse(slip.containsKey("laborCost"));
    }
    Map<String,Object> onboardingBody(String phone,String name) {
        var body=formBody(phone,name);var details=d.object(body.get("details"));
        var wage=new LinkedHashMap<String,Object>(person(phone,name));wage.put("payrollAmount",66978.33);
        wage.put("userId",pm);wage.put("deptId",99641);wage.put("roleIds",List.of(1));wage.put("password","MUST-NOT-PERSIST");
        details.put("payrollRows",List.of(wage));body.put("details",details);return body;
    }
    @Test void draftChecksAndSavesDoNotCreateAccountsAndDirectApprovalOnboardsAtomically() {
        login(pm);var body=onboardingBody("13811000011","服务员工甲");
        long f=id(s.saveForm(project,0,body).get("id"));
        assertEquals(0,d.jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE phonenumber='13811000011'",Integer.class));
        var check=s.formEmployeeInfo(project,f);assertTrue(Boolean.TRUE.equals(d.object(check.get("check")).get("ready")));
        assertFalse(text(raw(f).get("detailsJson")).contains("MUST-NOT-PERSIST"));
        assertFalse(text(raw(f).get("detailsJson")).contains("roleIds"));
        submit(project,f);
        long uid=d.jdbc.queryForObject("SELECT user_id FROM sys_user WHERE phonenumber='13811000011'",Long.class);
        var employee=employees.detail(uid);assertEquals(child(project),id(employee.get("deptId")));
        assertEquals(dept,id(d.one("SELECT parent_id FROM sys_dept WHERE dept_id=?",child(project)).get("parentId")));
        assertEquals(List.of("project_employee"),d.system.roleKeys(uid));
        assertEquals(1,s.roster(project).size());assertTrue(wage(project,f)>0);
        assertFalse(d.one("SELECT password FROM sys_user WHERE user_id=?",uid).get("password").equals("admin123123"));
    }
    @Test void incompleteDraftCannotEnterApprovalAndDoesNotPartiallyCreatePeople() {
        var body=onboardingBody("13811000011","服务员工甲");var details=d.object(body.get("details"));
        details.put("payrollRows",List.of(Map.of("phone","13811000011","name","服务员工甲","payrollAmount",66978.33)));
        body.put("details",details);long f=id(s.saveForm(project,0,body).get("id"));
        var error=assertThrows(ApiException.class,()->submit(project,f));assertTrue(error.getMessage().contains("请补齐"));
        assertEquals("draft",raw(f).get("status"));
        assertEquals(0,d.jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE phonenumber='13811000011'",Integer.class));
    }
    @Test void existingExternalWorkerCanBeAssociatedToAnotherProjectWithoutReentryOrProfileDisclosure() {
        long uid=associate(otherProject,"13811000011","共享员工");login(pm);
        var body=onboardingBody("13811000011","共享员工");
        var details=d.object(body.get("details"));var row=d.records(details.get("payrollRows")).get(0);
        for(String field:List.of("bankAccount","accountName","bankName","contractStart","contractEnd")) row.remove(field);
        details.put("payrollRows",List.of(row));body.put("details",details);
        var check=s.previewEmployees(project,Map.of("serviceMonth","2026-11","rows",List.of(row)));
        assertTrue(Boolean.TRUE.equals(check.get("ready")));
        assertEquals("",d.object(d.records(check.get("rows")).get(0).get("profile")).get("bankAccount"));
        long f=id(s.saveForm(project,0,body).get("id"));submit(project,f);assertTrue(wage(project,f)>0);
        assertEquals(2,d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_employee WHERE user_id=?",Integer.class,uid));
    }
    @Test void matchingRejectsWrongBankDisabledInternalDepartedOrWrongDefaultDepartment() {
        long uid=associate(project,"13811000011","服务员工甲");
        var row=person("13811000011","服务员工甲");row.put("bankAccount","wrong");
        assertFalse(Boolean.TRUE.equals(s.previewEmployees(project,Map.of("serviceMonth","2026-11","rows",List.of(row))).get("ready")));
        row=person("13811000011","服务员工甲");
        for(String column:List.of("status","del_flag")) {
            d.jdbc.update("UPDATE sys_user SET "+column+"='1' WHERE user_id=?",uid);
            assertFalse(Boolean.TRUE.equals(s.previewEmployees(project,Map.of("serviceMonth","2026-11","rows",List.of(row))).get("ready")));
            d.jdbc.update("UPDATE sys_user SET "+column+"='0' WHERE user_id=?",uid);
        }
        d.jdbc.update("UPDATE oa_hr_employee SET employment_status='departed' WHERE user_id=?",uid);
        assertFalse(Boolean.TRUE.equals(s.previewEmployees(project,Map.of("serviceMonth","2026-11","rows",List.of(row))).get("ready")));
        d.jdbc.update("UPDATE sys_user SET phonenumber='13811000012' WHERE user_id=?",pm);
        assertFalse(Boolean.TRUE.equals(s.previewEmployees(project,Map.of("serviceMonth","2026-11","rows",List.of(person("13811000012","项目经理"+pm)))).get("ready")));
        d.jdbc.update("UPDATE sys_config SET config_value='99641' WHERE config_key='project.workforce.defaultDeptId.1'");
        long f=id(s.saveForm(project,0,onboardingBody("13811000013","新增员工")).get("id"));
        assertThrows(ApiException.class,()->submit(project,f));
        assertEquals(0,d.jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE phonenumber='13811000013'",Integer.class));
    }
    @Test void existingNameConflictsShowBothValuesAndAnEmployeeLinkOnlyWithinDataScope(){
        long uid=associate(otherProject,"13811000011","旧岗位名称");
        var row=person("13811000011","真实员工姓名");
        var check=s.previewEmployees(project,Map.of("serviceMonth","2026-11","rows",List.of(row)));
        var conflict=d.records(check.get("rows")).get(0);assertEquals(false,check.get("ready"));assertTrue(text(conflict.get("message")).contains("旧岗位名称"));assertTrue(text(conflict.get("message")).contains("真实员工姓名"));assertEquals("/hr/employees?userId="+uid,conflict.get("employeePath"));
        login(pm);var limited=s.previewEmployees(project,Map.of("serviceMonth","2026-11","rows",List.of(row)));var hidden=d.records(limited.get("rows")).get(0);assertFalse(text(hidden.get("message")).contains("旧岗位名称"));assertFalse(hidden.containsKey("employeePath"));
        assertEquals("旧岗位名称",d.one("SELECT nick_name FROM sys_user WHERE user_id=?",uid).get("nickName"));
    }
    @Test void effectiveHistoricFormCompletesMissingProfilesWithoutReapprovalOrChangingFrozenMoney() {
        long f=form(project,"13811000011","服务员工甲");
        d.jdbc.update("UPDATE oa_project_service_form SET status='active',workflow_request_id=987654 WHERE id=?",f);
        String frozen=text(raw(f).get("detailsJson"));
        var row=person("13811000011","服务员工甲");row.put("payrollAmount",66978.33);
        s.completeEmployees(project,f,Map.of("revision",0,"rows",List.of(row)));
        assertEquals(frozen,raw(f).get("detailsJson"));assertEquals(987654,id(raw(f).get("workflowRequestId")));assertEquals("active",raw(f).get("status"));
        assertEquals(1,d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_form_employee WHERE form_id=?",Integer.class,f));
        s.completeEmployees(project,f,Map.of("revision",raw(f).get("revision"),"rows",List.of(row)));
        assertEquals(1,s.roster(project).size());
        long batch=wage(project,f);var item=d.one("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=?",batch);
        assertEquals(new BigDecimal("66978.33"),item.get("netAmount"));
        assertThrows(ApiException.class,()->s.completeEmployees(project,f,Map.of("revision",raw(f).get("revision"),"rows",List.of(row))));
    }
    @Test void historicCompletionCannotChangeEmployeeIdentityOrAmountsOrApprovedMetadata() {
        long f=form(project,"13811000011","服务员工甲");d.jdbc.update("UPDATE oa_project_service_form SET status='active' WHERE id=?",f);
        var row=person("13811000011","服务员工甲");row.put("payrollAmount",1);
        assertThrows(ApiException.class,()->s.completeEmployees(project,f,Map.of("revision",0,"rows",List.of(row))));
        row.put("payrollAmount",66978.33);row.put("phone","13811000012");
        assertThrows(ApiException.class,()->s.completeEmployees(project,f,Map.of("revision",0,"rows",List.of(row))));
        assertEquals(0,s.roster(project).size());assertEquals(0,d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_form_employee WHERE form_id=?",Integer.class,f));
        login(otherPm);assertThrows(ApiException.class,()->s.completeEmployees(project,f,Map.of("revision",0,"rows",List.of(row))));
    }
    @Test void projectDepartmentIsConfiguredByIdAndDraftDoesNotGrantArbitraryRole() {
        d.jdbc.update("UPDATE sys_dept SET dept_name='外部服务中心' WHERE dept_id=?",dept);
        assertEquals(dept,id(d.object(s.options(project).get("defaultDepartment")).get("id")));
        long f=id(s.saveForm(project,0,onboardingBody("13811000011","服务员工甲")).get("id"));submit(project,f);
        var u=d.one("SELECT user_id,dept_id FROM sys_user WHERE phonenumber='13811000011'");
        assertEquals(child(project),id(u.get("deptId")));assertFalse(d.system.isSuperAdminIdentity(id(u.get("userId"))));
        assertEquals(dept,id(d.one("SELECT parent_id FROM sys_dept WHERE dept_id=?",child(project)).get("parentId")));
    }
    @Test void aSharedWorkerDoesNotLeakAnotherProjectsPayroll() {
        long user=associate(project,"13811000001","外包甲");associate(otherProject,"13811000001","外包甲");
        long fa=form(project,"13811000001","外包甲"),fb=form(otherProject,"13811000001","外包甲");submit(project,fa);submit(otherProject,fb);
        long wa=wage(project,fa),wb=wage(otherProject,fb);
        login(pm);
        assertEquals(wa,id(payroll.detail(wa,false).get("id")));
        assertThrows(ApiException.class,()->payroll.detail(wb,false));
        assertTrue(payroll.list(Map.of(),false).stream().noneMatch(r->id(r.get("id"))==wb));
        assertTrue(employees.list(Map.of("assignmentKeyword","人员项目B")).isEmpty(),"Search cannot disclose another assignment of a shared employee");
    }
    @Test void publishedPayslipShowsOnlyOwnNetWageWithoutCompanyBillOrFabricatedBreakdown() {
        long user=associate(project,"13811000001","外包甲"),other=associate(project,"13811000002","外包乙");
        long f=form(project,"13811000001","外包甲");submit(project,f);long batch=wage(project,f);
        AuthContext.set(new AuthContext.CurrentUser(user,"13811000001"));assertTrue(payroll.self().isEmpty());
        admin();
        var item=d.one("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=?",batch);
        payroll.verifyItems(batch,Map.of("revision",0,"itemIds",List.of(item.get("id"))));
        var response=actions.execute(Map.of("moduleId",PAYROLL,"actionCode","submit","payload",Map.of("payrollId",batch,"revision",1),"submissionKey",UUID.randomUUID().toString()));
        assertEquals("completed",response.get("status"));
        payroll.publish(batch,Map.of("revision",d.one("SELECT revision FROM oa_hr_payroll WHERE id=?",batch).get("revision")));
        AuthContext.set(new AuthContext.CurrentUser(user,"13811000001"));
        var slips=payroll.self();assertEquals(1,slips.size());var slip=slips.get(0);
        assertEquals(new BigDecimal("66978.33"),slip.get("netAmount"));assertEquals("人员项目A",slip.get("projectName"));
        assertFalse(slip.containsKey("baseAmount"));assertFalse(slip.containsKey("grossAmount"));assertFalse(slip.containsKey("serviceFeeAmount"));
        payroll.acknowledge(id(item.get("id")));
        AuthContext.set(new AuthContext.CurrentUser(other,"13811000002"));assertTrue(payroll.self().isEmpty());
        assertThrows(ApiException.class,()->payroll.acknowledge(id(item.get("id"))));
    }
    @Test void customerBillUsesSameServiceFormAndCannotBeGeneratedTwice() {
        associate(project,"13811000001","外包甲");long f=form(project,"13811000001","外包甲");submit(project,f);
        var request=new LinkedHashMap<String,Object>(Map.of("sourceFormId",f,"dueDate","2026-12-15","statementAttachment","[{\"name\":\"客户确认账单.pdf\",\"fileName\":\"/profile/test/workforce.pdf\"}]"));
        finance.saveMonthlyStatement(0,request);
        var statement=d.one("SELECT * FROM oa_crm_contract_monthly_settlement WHERE id=?",raw(f).get("statementId"));
        assertEquals(new BigDecimal("67648.11"),statement.get("amount"));assertEquals(new BigDecimal("669.78"),statement.get("serviceFeeAmount"));
        assertThrows(ApiException.class,()->finance.saveMonthlyStatement(0,request));
        assertEquals(true,lifecycle.preview("statement",id(statement.get("id"))).get("canVoid"));
        assertTrue(wage(project,f)>0,"Billing and payroll are separate linked obligations");
    }
    @Test void externalPeopleAreExcludedFromInternalSelectorsAndNormalAttendance() {
        long user=associate(project,"13811000001","外包甲");
        assertEquals(0,d.jdbc.queryForObject("SELECT COUNT(*) FROM sys_user u WHERE u.user_id=? AND "+MemberIdentity.internalCondition("u"),Integer.class,user));
        assertTrue(((List<Map<String,Object>>)projects.options().get("managers")).stream().noneMatch(r->id(r.get("id"))==user));
        var batch=attendance.generate(Map.of("period","2026-11","kind","monthly"));
        assertEquals(0,d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_attendance_row WHERE batch_id=? AND user_id=?",Integer.class,batch.get("id"),user));
    }
    @Test void hrCanGenerateProjectWagesFromPayrollWithoutProjectMenuAccess() {
        associate(project,"13811000001","外包甲");long f=form(project,"13811000001","外包甲");submit(project,f);
        d.jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id=341802",role);
        login(pm);assertFalse(d.system.hasModuleAccess(pm,341802));
        assertEquals(1,s.payrollSources().size());assertEquals(f,id(s.payrollSources().get(0).get("id")));
        assertTrue(wage(project,f)>0);assertTrue(s.payrollSources().isEmpty());
        assertThrows(ApiException.class,()->s.roster(project));
    }
    @Test void separateIndividualWagesMustReconcileToTheBillWagesAndVoidDraftsCanBeCorrected() {
        associate(project,"13811000001","外包甲");
        var body=formBody("13811000001","外包甲");var details=new LinkedHashMap<String,Object>(d.object(body.get("details")));
        details.put("payrollRows",List.of(Map.of("phone","13811000001","name","外包甲","payrollAmount",1)));body.put("details",details);
        assertThrows(ApiException.class,()->s.saveForm(project,0,body));
        long f=form(project,"13811000001","外包甲");s.voidForm(project,f,Map.of("revision",0));assertEquals("void",raw(f).get("status"));
        var correction=formBody("13811000001","外包甲");correction.put("revision",raw(f).get("revision"));
        assertThrows(ApiException.class,()->s.saveForm(project,f,correction));long replacement=form(project,"13811000001","外包甲");assertNotEquals(f,replacement);assertEquals("draft",raw(replacement).get("status"));assertEquals("void",raw(f).get("status"));
    }
    @Test void publishedApprovalDesignSelectsHandlerAtApprovalAndSendsBusinessTodo() throws Exception {
        long f=id(s.saveForm(project,0,onboardingBody("13811000001","外包甲")).get("id"));
        var design=Map.of("nodes",List.of(Map.of("id","start","type","start","name","开始"),Map.of("id","approve","type","approval","name","指定办事负责人","approver","pm"+otherPm,"editableFields",List.of("handlerUserId")),Map.of("id","end","type","end","name","完成")),"edges",List.of(Map.of("source","start","target","approve"),Map.of("source","approve","target","end")));
        d.jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('workforce-approval',1,1,341802,'服务资料审批',?,'published')",d.json(design));
        d.jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341802,'service_followup','workforce-approval',1)");
        d.jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='service_followup'");
        login(pm);var response=submit(project,f);assertEquals("pendingApproval",response.get("status"));
        assertEquals(0,d.jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE phonenumber='13811000001'",Integer.class),"Pending approval must not create employees");
        assertEquals("approving",raw(f).get("status"));assertNull(raw(f).get("handlerUserId"));
        assertEquals(true,lifecycle.withdrawalInfo(raw(f).get("workflowRequestId")).get("canWithdraw"));
        lifecycle.withdraw("service-form",f,Map.of("revision",raw(f).get("revision")));
        assertEquals("rejected",raw(f).get("status"));assertEquals(0,d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE process_instance_id=? AND status='todo'",Integer.class,response.get("instanceId")));
        response=submit(project,f);assertEquals("pendingApproval",response.get("status"));
        assertThrows(ApiException.class,()->s.saveForm(project,f,formBody("13811000001","外包甲")));
        login(otherPm);
        var completion=new LinkedHashMap<String,Object>(Map.of("taskId",response.get("taskId"),"instanceId",response.get("instanceId"),"variables",Map.of("pass",true,"comment","同意","approvalFields",Map.of("handlerUserId",otherPm))));
        workflow.complete(completion,otherPm);
        admin();assertEquals(otherPm,optionalId(raw(f).get("handlerUserId")));assertEquals("active",raw(f).get("status"));
        assertEquals(1,s.roster(project).size(),"Final approval creates and links the employee");
        assertEquals(pm,id(s.roster(project).get(0).get("createBy")),"Assignment keeps the submitting project manager as its author");
        assertEquals(1,d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE user_id=? AND task_id=? AND status='todo'",Integer.class,otherPm,"project-form-"+f));
    }
}
