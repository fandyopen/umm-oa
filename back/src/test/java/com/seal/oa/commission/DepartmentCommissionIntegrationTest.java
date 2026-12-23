package com.seal.oa.commission;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.hr.HrEmployeeService;
import com.seal.oa.hr.HrPayrollService;
import com.seal.oa.hr.HrAttendanceService;
import com.seal.oa.hr.HrPayrollRuleService;
import com.seal.oa.system.MetadataController;
import com.seal.oa.system.ContractServiceDictionaryService;
import com.seal.oa.workflow.WorkflowActionContext;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.math.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.seal.oa.commission.CommissionService.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:department_commissions;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@Transactional
class DepartmentCommissionIntegrationTest {
    @Autowired CommissionService service;
    @Autowired CommissionDictionary dictionary;
    @Autowired JdbcTemplate jdbc;
    @Autowired HrEmployeeService employees;
    @Autowired HrPayrollService payroll;
    @Autowired HrAttendanceService attendance;
    @Autowired HrPayrollRuleService payrollRules;
    @Autowired MetadataController metadata;
    @Autowired ContractServiceDictionaryService dictionaryDeletes;
    long user,customer,contract,project;
    String month=today().minusMonths(1).toString().substring(0,7);
    @BeforeEach void prepare(){
        AuthContext.set(new AuthContext.CurrentUser(1L,"13610316814"));
        String username="DEPT-"+UUID.randomUUID();
        jdbc.update("INSERT INTO sys_user(tenant_id,dept_id,user_name,nick_name,password,status,del_flag) SELECT 1,dept_id,?,'部门提成测试',password,'0','0' FROM sys_user WHERE user_id=1",username);
        user=jdbc.queryForObject("SELECT user_id FROM sys_user WHERE user_name=?",Long.class,username);employees.ensure(user);
        customer=service.insert("INSERT INTO oa_merchant(tenant_id,name,owner_user_id,status,public_pool) VALUES(1,'部门客户',1,'0','0')");
        contract=service.insert("INSERT INTO oa_crm_contract(tenant_id,customer_id,code,name,service_type,amount,start_date,end_date,status,terms_json,effective_version,billing_mode) VALUES(1,?,?,'部门合同','full_risk_transfer',10000,'2020-01-01','2030-12-31','active','[]',1,'monthly')",customer,UUID.randomUUID().toString());
        project=newProject("部门项目");
    }
    @AfterEach void clear(){AuthContext.clear();}
    @Test void finishedProjectsKeepExistingPlansAndBillsButCannotCreateAnotherMonth(){
        service.saveDepartmentPlan("project",project,plan("position_monthly"));
        long statement=bill(project,10000,month);
        jdbc.update("UPDATE oa_delivery_project SET status='completed' WHERE id=?",project);
        assertFalse(service.list(service.departmentOptions().get("projects")).stream().anyMatch(p->number(p.get("id"))==project));
        var saved=service.departmentPlan("project",project);assertFalse(service.list(saved.get("plans")).isEmpty());
        var current=plan("position_monthly");current.put("revision",0);service.saveDepartmentPlan("project",project,current);
        var next=plan("position_monthly");next.put("effectiveMonth",YearMonth.parse(month).plusMonths(1).toString());
        assertEquals(409,assertThrows(ApiException.class,()->service.saveDepartmentPlan("project",project,next)).code());
        assertTrue(service.departmentPlanCatalog().toString().contains("部门项目"));
        assertNotNull(service.departmentStatements(project).stream().filter(r->number(r.get("id"))==statement).findFirst().orElse(null));
    }
    @Test void savedProjectAndContractPlansAppearInCatalogWithoutMonthlyBills(){
        service.saveDepartmentPlan("contract",contract,plan("transfer_monthly"));service.saveDepartmentPlan("project",project,plan("position_monthly"));
        var next=plan("recruitment_monthly");next.put("effectiveMonth",YearMonth.parse(month).plusMonths(1).toString());service.saveDepartmentPlan("project",project,next);
        var catalog=service.departmentPlanCatalog();var rows=service.list(catalog.get("plans")).stream().filter(r->number(r.get("contractId"))==contract).toList();assertEquals(3,rows.size());
        var projectPlan=rows.stream().filter(r->"project".equals(r.get("entityType"))&&month.equals(r.get("effectiveMonth"))).findFirst().orElseThrow();
        assertEquals("部门项目",projectPlan.get("projectName"));assertEquals("部门合同",projectPlan.get("contractName"));assertEquals("position_monthly",service.object(service.object(projectPlan.get("plan")).get("rule")).get("code"));
        assertEquals(user,number(service.list(service.object(projectPlan.get("plan")).get("participants")).get(0).get("userId")));assertFalse(service.list(catalog.get("rules")).isEmpty());
        var edit=plan("position_monthly");edit.put("revision",projectPlan.get("revision"));edit.put("pmCoefficient",25);service.saveDepartmentPlan("project",project,edit);
        var updated=service.list(service.departmentPlanCatalog().get("plans")).stream().filter(r->number(r.get("id"))==number(projectPlan.get("id"))).findFirst().orElseThrow();assertEquals(25,number(service.object(service.object(updated.get("plan")).get("options")).get("pmCoefficient")));assertEquals(1,number(updated.get("revision")));
    }
    @Test void planCatalogRequiresModuleAccessAndRespectsCustomerDataScope(){
        service.saveDepartmentPlan("project",project,plan("recruitment_monthly"));
        long ownCustomer=service.insert("INSERT INTO oa_merchant(tenant_id,name,owner_user_id,status,public_pool) VALUES(1,'本人客户',?,'0','0')",user);
        long ownContract=service.insert("INSERT INTO oa_crm_contract(tenant_id,customer_id,code,name,service_type,amount,start_date,end_date,status,terms_json,effective_version,billing_mode) VALUES(1,?,?,'本人合同','full_risk_transfer',10000,'2020-01-01','2030-12-31','active','[]',1,'monthly')",ownCustomer,UUID.randomUUID().toString());
        service.saveDepartmentPlan("contract",ownContract,plan("transfer_monthly"));
        AuthContext.set(new AuthContext.CurrentUser(user,"catalog-viewer"));assertEquals(403,assertThrows(ApiException.class,service::departmentPlanCatalog).code());
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(99604,'方案查看测试','commission_catalog_test','5')");jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,99604)",user);jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(99604,341410)");
        var rows=service.list(service.departmentPlanCatalog().get("plans"));assertTrue(rows.stream().anyMatch(r->number(r.get("contractId"))==ownContract));assertFalse(rows.stream().anyMatch(r->number(r.get("contractId"))==contract));
        assertEquals(403,assertThrows(ApiException.class,()->service.departmentPlan("project",project)).code());
    }
    @Test void missingCommissionPersonIsValidationErrorInsteadOfMissingResource(){
        var body=plan("transfer_monthly");
        body.put("participants",List.of(Map.of("side","development","userId",user,"share",100),Map.of("side","commercial","share",100),Map.of("side","backoffice","share",0)));
        var error=assertThrows(ApiException.class,()->service.saveDepartmentPlan("project",project,body));
        assertEquals(400,error.code());assertTrue(error.getMessage().contains("商务"));assertTrue(error.getMessage().contains("员工"));
        assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",project));
    }
    @Test void invalidOrIneligibleCommissionPersonHasActionableValidationMessage(){
        for(long invalid:List.of(0L,Long.MAX_VALUE,1L)){
            var body=plan("recruitment_monthly");body.put("participants",List.of(Map.of("side","development","userId",invalid,"share",100)));
            var error=assertThrows(ApiException.class,()->service.saveDepartmentPlan("project",project,body));assertEquals(400,error.code());assertTrue(error.getMessage().contains("员工"));
        }
        jdbc.update("UPDATE sys_user SET status='1' WHERE user_id=?",user);
        var error=assertThrows(ApiException.class,()->service.saveDepartmentPlan("project",project,plan("transfer_monthly")));assertEquals(400,error.code());
    }
    long newProject(String name){return service.insert("INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,code,name,target_date,create_by,status) VALUES(1,?,?,?,?,CURRENT_DATE,1,'active')",customer,contract,UUID.randomUUID().toString(),name);}
    Map<String,Object> plan(String code){var p=new LinkedHashMap<String,Object>(Map.of("ruleCode",code,"effectiveMonth",month,"cooperationStart",month,"pmCoefficient",45,"supervisorEnabled",false,"participants",List.of(Map.of("side","development","userId",user,"share",100),Map.of("side","commercial","userId",user,"share",100),Map.of("side","pm","userId",user,"share",100),Map.of("side","backoffice","userId",user,"share",100),Map.of("side","supervisor","userId",user,"share",100),Map.of("side","tax_bonus","userId",user,"share",100))));return p;}
    long bill(long project,int invoice,String m){String key="month-"+m.replace("-","")+"-p"+project;long id=service.insert("INSERT INTO oa_crm_contract_monthly_settlement(contract_id,project_id,term_key,service_month,amount,due_date,commissionable_amount,status) VALUES(?,?,?,?,?,CURRENT_DATE,0,'active')",contract,project,key,m,invoice);service.insert("INSERT INTO oa_finance_record(record_type,customer_id,contract_id,term_key,amount,status,create_token) VALUES('invoice',?,?,?,?,'confirmed',?)",customer,contract,key,invoice,UUID.randomUUID().toString());return id;}
    Map<String,Object> basisInput(long bill){return new LinkedHashMap<>(Map.of("invoicedAmount",service.departmentBasis(bill).get("invoicedAmount"),"operationRate",0,"formalHandover",true,"headcount",100,"taxRebateEligible",false,"revision",service.departmentBasis(bill).get("revision")));}
    void pay(long bill,int amount){var r=service.one("SELECT * FROM oa_crm_contract_monthly_settlement WHERE id=?",bill);service.insert("INSERT INTO oa_crm_contract_receipt(contract_id,term_key,amount,receipt_date) VALUES(?,?,?,?)",contract,r.get("termKey"),amount,today());}
    Map<String,Object> generate(){return service.generate(0,Map.of("period",today().toString().substring(0,7),"cutoffDate",today().toString(),"reason","部门月度核对"));}
    BigDecimal side(Map<String,Object> batch,String side){return money(service.list(batch.get("lines")).stream().filter(r->side.equals(r.get("side"))).map(r->decimal(r.get("amount"))).reduce(BigDecimal.ZERO,BigDecimal::add));}
    void approve(Map<String,Object> batch){service.approve(new WorkflowActionContext(0,CommissionService.MODULE,"submit","commission.batch.submit",Map.of(),new LinkedHashMap<>(Map.of("batchId",batch.get("id"),"revision",batch.get("revision"))),1L,"13610316814"));}

    @Test void dictionarySupportsCreateEditDeleteAndProjectSnapshotsSurvive(){
        var body=new LinkedHashMap<String,Object>(Map.of("dictType","CommissionRules","dictValue","custom_rule","dictLabel","新规则","dictSort",5,"status","0","isDefault","N","commissionConfig",DepartmentCommissionCalculator.defaults("transfer")));
        metadata.addDictionaryData(body);long code=jdbc.queryForObject("SELECT dict_code FROM sys_dict_data WHERE dict_type='CommissionRules' AND dict_value='custom_rule'",Long.class);
        service.saveDepartmentPlan("project",project,plan("custom_rule"));
        var edit=new LinkedHashMap<String,Object>((Map<String,Object>)metadata.dictionaryDatum(code).get("data"));edit.put("dictLabel","重命名规则");var config=service.object(edit.get("commissionConfig"));config.put("salesRate",50);edit.put("commissionConfig",config);metadata.updateDictionaryData(edit);
        assertEquals(new BigDecimal("50"),decimal(service.object(dictionary.snapshot("custom_rule").get("config")).get("salesRate")));
        long bill=bill(project,10000,month);var saved=service.saveDepartmentBasis(bill,basisInput(bill));assertEquals(new BigDecimal("3000.00"),money(service.object(service.object(saved.get("result")).get("due")).get("development")));
        dictionaryDeletes.delete(String.valueOf(code));assertThrows(ApiException.class,()->dictionary.snapshot("custom_rule"));assertThrows(ApiException.class,()->metadata.addDictionaryData(body));
        assertFalse(service.object(service.departmentBasis(bill).get("plan")).isEmpty());
    }
    @Test void monthlyWaterfallUsesIndependentDepartmentsAndPartialCash(){
        service.saveDepartmentPlan("project",project,plan("transfer_monthly"));long bill=bill(project,10000,month);service.saveDepartmentBasis(bill,basisInput(bill));pay(bill,5000);
        var b=generate();assertEquals(new BigDecimal("1500.00"),side(b,"development"));assertEquals(new BigDecimal("175.00"),side(b,"commercial"));assertEquals(new BigDecimal("33.25"),side(b,"backoffice"));approve(b);
        pay(bill,5000);var second=generate();assertEquals(new BigDecimal("1500.00"),side(second,"development"));assertEquals(new BigDecimal("175.00"),side(second,"commercial"));
    }
    @Test void projectOverridesContractDefaultsAndPersonnelAreFrozenPerMonth(){
        service.saveDepartmentPlan("contract",contract,plan("transfer_monthly"));service.saveDepartmentPlan("project",project,plan("position_monthly"));long bill=bill(project,10000,month);var b=service.saveDepartmentBasis(bill,basisInput(bill));
        assertEquals("position_monthly",service.object(service.object(b.get("plan")).get("rule")).get("code"));assertEquals(new BigDecimal("573.75"),money(service.object(service.object(b.get("result")).get("due")).get("pm")));
        var existing=service.rows("SELECT revision FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",project).get(0);var changed=plan("transfer_monthly");changed.put("revision",existing.get("revision"));service.saveDepartmentPlan("project",project,changed);
        var updated=basisInput(bill);service.saveDepartmentBasis(bill,updated);assertEquals("position_monthly",service.object(service.object(service.departmentBasis(bill).get("plan")).get("rule")).get("code"));
    }
    @Test void riskHoldReleasesAsDifferenceAndNeverIncreasesOtherDepartments(){
        month=YearMonth.from(today()).minusMonths(4).toString();service.saveDepartmentPlan("project",project,plan("position_monthly"));long bill=bill(project,10000,month);var input=basisInput(bill);input.put("taxRebateEligible",true);service.saveDepartmentBasis(bill,input);pay(bill,10000);var b=generate();assertEquals(new BigDecimal("1275.00"),side(b,"development"));assertEquals(new BigDecimal("487.69"),side(b,"pm"));assertEquals(new BigDecimal("79.26"),side(b,"backoffice"));approve(b);
        input=basisInput(bill);input.put("taxRebateEligible",true);input.put("riskReleaseDate",today().toString());service.saveDepartmentBasis(bill,input);var release=generate();assertEquals(new BigDecimal("225.00"),side(release,"development"));assertEquals(new BigDecimal("86.06"),side(release,"pm"));assertEquals(new BigDecimal("0.00"),side(release,"backoffice"));
    }
    @Test void supervisorIsProgressiveAcrossProjectsAndCannotDuplicate(){
        var p=plan("recruitment_monthly");p.put("supervisorEnabled",true);service.saveDepartmentPlan("project",project,p);long b1=bill(project,20000,month);service.saveDepartmentBasis(b1,basisInput(b1));pay(b1,20000);
        long second=newProject("第二项目");service.saveDepartmentPlan("project",second,p);long b2=bill(second,20000,month);service.saveDepartmentBasis(b2,basisInput(b2));pay(b2,20000);
        var b=generate();var expected=DepartmentCommissionCalculator.progressive(new BigDecimal("34380.00"),service.list(DepartmentCommissionCalculator.defaults("recruitment").get("supervisorTiers")));assertEquals(expected,side(b,"supervisor"));approve(b);assertThrows(ApiException.class,this::generate);
    }
    @Test void quarterBonusUsesHighestBandAndExcludesRiskReleases(){
        month=YearMonth.from(today()).minusMonths(4).toString();service.saveDepartmentPlan("project",project,plan("transfer_monthly"));long bill=bill(project,50000,month);var input=basisInput(bill);input.put("taxRebateEligible",true);service.saveDepartmentBasis(bill,input);pay(bill,50000);
        var b=generate();assertEquals(new BigDecimal("3187.50"),side(b,"quarter_bonus"));approve(b);
        input=basisInput(bill);input.put("taxRebateEligible",true);input.put("riskReleaseDate",today().toString());service.saveDepartmentBasis(bill,input);var second=generate();assertEquals(new BigDecimal("0.00"),side(second,"quarter_bonus"));assertEquals(new BigDecimal("2250.00"),side(second,"development"));
    }
    @Test void financeCanAdjustAnyInternalEmployeeWithoutDefeatingFreshnessOrApprovals(){
        service.saveDepartmentPlan("project",project,plan("recruitment_monthly"));long bill=bill(project,10000,month);service.saveDepartmentBasis(bill,basisInput(bill));pay(bill,10000);var batch=generate();long id=number(batch.get("id"));
        var adjusted=service.adjustEmployee(id,Map.of("revision",batch.get("revision"),"userId",user,"amount",2000,"reason","财务核对补差"));assertEquals(new BigDecimal("2000.00"),money(service.list(adjusted.get("employees")).get(0).get("amount")));service.fresh(id);
        assertThrows(ApiException.class,()->service.adjustEmployee(id,Map.of("revision",batch.get("revision"),"userId",user,"amount",1,"reason","过期")));
        var regen=service.generate(id,Map.of("revision",adjusted.get("revision"),"period",today().toString().substring(0,7),"cutoffDate",today().toString(),"reason","重新核对"));assertEquals(new BigDecimal("2000.00"),money(service.list(regen.get("employees")).get(0).get("amount")));approve(regen);
        assertThrows(ApiException.class,()->service.adjustEmployee(id,Map.of("revision",service.detail(id).get("revision"),"userId",user,"amount",1,"reason","已审批")));
    }
    @Test void changedInvoiceInvalidatesBatchAndCrossTenantOrOutsourcedAdjustmentsFail(){
        service.saveDepartmentPlan("project",project,plan("recruitment_monthly"));long bill=bill(project,10000,month);service.saveDepartmentBasis(bill,basisInput(bill));pay(bill,10000);var batch=generate();long id=number(batch.get("id"));
        jdbc.update("UPDATE oa_finance_record SET amount=11000 WHERE contract_id=?",contract);assertThrows(ApiException.class,()->service.fresh(id));
        jdbc.update("UPDATE oa_finance_record SET amount=10000 WHERE contract_id=?",contract);
        assertThrows(ApiException.class,()->service.adjustEmployee(id,Map.of("revision",batch.get("revision"),"userId",1,"amount",200,"reason","系统账号")));
        AuthContext.set(new AuthContext.CurrentUser(user,"unauthorized"));assertThrows(ApiException.class,()->service.departmentBasis(bill));
    }
    @Test void unconfiguredStatementsRemainVisibleAndFutureAccountingDoesNotEnterPastCutoff(){
        service.saveDepartmentPlan("project",project,plan("recruitment_monthly"));long bill=bill(project,10000,month);
        assertEquals(1,service.departmentStatements(project).size());assertTrue(service.object(service.departmentStatements(project).get(0).get("commissionResult")).isEmpty());
        service.saveDepartmentBasis(bill,basisInput(bill));pay(bill,10000);
        assertTrue(service.calculate(today().minusDays(1),0).lines().isEmpty());assertFalse(service.calculate(today(),0).lines().isEmpty());
    }
    @Test void oldDraftCannotBeConfirmedAfterEnablingDepartmentPlanAndFixedContractsAreRejected(){
        long draft=service.insert("INSERT INTO oa_commission_attribution(tenant_id,customer_id,contract_id,rule_id,rule_json,participants_json,business_kind,basis_date,create_by,source_type,contract_source_id,contract_version,reason) VALUES(1,?,?,0,'{}','[]','first',CURRENT_DATE,1,'contract',?,1,'原草稿')",customer,contract,contract);
        service.saveDepartmentPlan("contract",contract,plan("transfer_monthly"));
        assertThrows(ApiException.class,()->service.confirmContractCommission(contract,Map.of("revision",0,"reason","确认旧草稿")));
        assertEquals("draft",service.one("SELECT status FROM oa_commission_attribution WHERE id=?",draft).get("status"));
        jdbc.update("DELETE FROM oa_commission_attribution WHERE id=?",draft);
        var view=service.contractCommission(contract);assertEquals(true,view.get("departmentPlan"));assertEquals(false,view.get("legacy"));
        jdbc.update("UPDATE oa_crm_contract SET billing_mode='fixed' WHERE id=?",contract);
        assertThrows(ApiException.class,()->service.saveDepartmentPlan("project",project,plan("transfer_monthly")));
    }
    @Test void confirmedRefundReversesDepartmentAndAwardsAndUnlinkedNegativeIsRejected(){
        month=YearMonth.from(today()).minusMonths(4).toString();var p=plan("transfer_monthly");p.put("supervisorEnabled",true);service.saveDepartmentPlan("project",project,p);
        long bill=bill(project,50000,month);var input=basisInput(bill);input.put("rebate",1000);input.put("taxSites",1);service.saveDepartmentBasis(bill,input);pay(bill,50000);var batch=generate();approve(batch);
        var statement=service.one("SELECT * FROM oa_crm_contract_monthly_settlement WHERE id=?",bill);long receipt=number(service.one("SELECT id FROM oa_crm_contract_receipt WHERE contract_id=? AND amount>0",contract).get("id"));
        long negative=service.insert("INSERT INTO oa_crm_contract_receipt(contract_id,term_key,amount,receipt_date) VALUES(?,?,-50000,?)",contract,statement.get("termKey"),today());
        assertThrows(ApiException.class,this::generate);
        service.insert("INSERT INTO oa_finance_record(record_type,customer_id,contract_id,term_key,amount,business_date,status,original_receipt_id,receipt_id,create_token) VALUES('refund',?,?,?,50000,?,'confirmed',?,?,?)",customer,contract,statement.get("termKey"),today(),receipt,negative,UUID.randomUUID().toString());
        var reverse=generate();for(String side:List.of("development","commercial","backoffice","supervisor","quarter_bonus","tax_bonus")){assertTrue(side(batch,side).signum()>0,side);assertEquals(side(batch,side).negate(),side(reverse,side),side);}
    }
    @Test void fullPaymentPolicyAlsoDefersTeamAwards(){
        month=YearMonth.from(today()).minusMonths(4).toString();var p=plan("transfer_monthly");p.put("supervisorEnabled",true);p.put("cashPolicy","full");service.saveDepartmentPlan("project",project,p);long bill=bill(project,50000,month);service.saveDepartmentBasis(bill,basisInput(bill));pay(bill,25000);
        assertTrue(service.calculate(today(),0).lines().isEmpty());pay(bill,25000);var batch=generate();assertTrue(side(batch,"supervisor").signum()>0);assertTrue(side(batch,"quarter_bonus").signum()>0);
    }
    @Test void teamLossOffsetsProfitAcrossProjects(){
        var p=plan("recruitment_monthly");p.put("supervisorEnabled",true);service.saveDepartmentPlan("project",project,p);long b1=bill(project,20000,month);service.saveDepartmentBasis(b1,basisInput(b1));pay(b1,20000);
        long second=newProject("亏损项目");service.saveDepartmentPlan("project",second,p);long b2=bill(second,10000,month);var input=basisInput(b2);input.put("wages",15000);service.saveDepartmentBasis(b2,input);pay(b2,10000);
        var b=generate();var expected=DepartmentCommissionCalculator.progressive(new BigDecimal("12190.00"),service.list(DepartmentCommissionCalculator.defaults("recruitment").get("supervisorTiers")));assertEquals(expected,side(b,"supervisor"));
    }
    @Test void selfCalculationUsesCompleteTeamButReturnsOnlyOwnAmounts(){
        var p=plan("recruitment_monthly");p.put("supervisorEnabled",true);service.saveDepartmentPlan("project",project,p);long b1=bill(project,20000,month);service.saveDepartmentBasis(b1,basisInput(b1));pay(b1,20000);
        long second=newProject("第二项目");service.saveDepartmentPlan("project",second,p);long b2=bill(second,20000,month);service.saveDepartmentBasis(b2,basisInput(b2));pay(b2,20000);
        var full=service.calculate(today(),0);var own=service.calculate(today(),0,null,user);
        assertEquals(full.lines().stream().map(r->money(r.get("amount"))).reduce(BigDecimal.ZERO,BigDecimal::add),own.lines().stream().map(r->money(r.get("amount"))).reduce(BigDecimal.ZERO,BigDecimal::add));
        for(var view:own.overview())for(var person:service.list(view.get("participants")))assertEquals(user,number(person.get("userId")));
    }
    @Test void adjustedTotalMergesIntoRegularPayrollOnce(){
        service.saveDepartmentPlan("project",project,plan("recruitment_monthly"));long bill=bill(project,10000,month);service.saveDepartmentBasis(bill,basisInput(bill));pay(bill,10000);var batch=generate();long id=number(batch.get("id"));
        batch=service.adjustEmployee(id,Map.of("revision",batch.get("revision"),"userId",user,"amount",2000,"reason","财务补差"));approve(batch);
        long regular=regularPayrollDraft();var approved=service.detail(id);assertEquals(regular,number(service.toPayroll(id,Map.of("revision",approved.get("revision"))).get("payrollId")));
        assertEquals(new BigDecimal("2000.00"),jdbc.queryForObject("SELECT commission FROM oa_hr_payroll_item WHERE payroll_id=? AND user_id=?",BigDecimal.class,regular,user));
        var linked=service.detail(id);service.toPayroll(id,Map.of("revision",linked.get("revision")));
        assertEquals(new BigDecimal("2000.00"),jdbc.queryForObject("SELECT commission FROM oa_hr_payroll_item WHERE payroll_id=? AND user_id=?",BigDecimal.class,regular,user));
    }
    long regularPayrollDraft(){
        String period=today().toString().substring(0,7);String effective=today().withDayOfMonth(1).minusMonths(1).toString();var profile=new LinkedHashMap<String,Object>(employees.detail(user));profile.put("entryDate",effective);employees.save(user,profile);
        var salary=employees.salary(user,Map.of("effectiveDate",effective,"payType","monthly","baseAmount",6000,"allowance",0,"reason","部门提成测试"));jdbc.update("UPDATE oa_hr_salary SET status='confirmed' WHERE id=?",salary.get("id"));
        var monthly=new LinkedHashMap<String,Object>();monthly.put("employeeNo",employees.detail(user).get("employeeNo"));for(String f:List.of("requiredDays","actualDays","personalLeaveHours","sickLeaveHours","paidLeaveHours","absentDays","overtimeHours","lateCount","earlyCount","missingCount"))monthly.put(f,0);monthly.put("requiredDays",22);monthly.put("actualDays",22);
        var draft=attendance.save(Map.of("period",period,"kind","monthly","fileName","提成测试.xlsx","fileContent",Base64.getEncoder().encodeToString("attendance".getBytes()),"rows",List.of(monthly)));long attendanceId=number(draft.get("id"));attendance.confirm(attendanceId,Map.of("revision",draft.get("revision")));
        int version=jdbc.queryForObject("SELECT COALESCE(MAX(version_no),0) FROM oa_hr_payroll_rule WHERE tenant_id=1",Integer.class);payrollRules.save(Map.of("name","部门提成测试","effectiveMonth",period,"rules",Map.of("hoursPerDay",8,"personalPaidRate",0,"sickPaidRate",0.5,"absencePaidRate",0,"overtimeMultiplier",1.5,"latePenalty",0,"earlyPenalty",0),"reason","集成测试","baseVersion",version));return number(payroll.generate(Map.of("period",period,"attendanceId",attendanceId)).get("id"));
    }
}
