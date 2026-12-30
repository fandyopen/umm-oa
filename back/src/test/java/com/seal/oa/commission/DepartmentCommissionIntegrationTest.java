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
    @Autowired CommissionFourRatesMigration fourRatesMigration;
    @Autowired CommissionBaseSchemeService baseSchemes;
    @Autowired com.seal.oa.oa.CustomerFinanceService finance;
    @Autowired com.seal.oa.oa.ProjectManagementWorkspaceService projectWorkspace;
    @Autowired com.seal.oa.oa.PersonalDashboardService personalDashboard;
    @Autowired ProjectNetProfitMigration netProfitMigration;
    @Autowired ProjectCommissionSelection projectSelection;
    @Autowired com.seal.oa.workflow.WorkflowActionService monthlyWorkflows;
    @Autowired com.seal.oa.lowcode.ModuleFlowBindingService monthlyBindings;
    long user,customer,contract,project;
    String month=today().minusMonths(1).toString().substring(0,7);
    @BeforeEach void prepare(){
        AuthContext.set(new AuthContext.CurrentUser(1L,"13610316814"));
        // Historical scenario fixtures explicitly retain v1 snapshots; production defaults are v2.
        for(String[] rule:List.of(new String[]{"transfer_monthly","transfer"},new String[]{"position_monthly","position"},new String[]{"recruitment_monthly","recruitment"}))jdbc.update("UPDATE oa_commission_dictionary SET config_json=? WHERE rule_code=?",service.json(DepartmentCommissionCalculator.defaults(rule[1])),rule[0]);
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
    BigDecimal employeeAmount(Map<String,Object> batch){return money(service.list(batch.get("employees")).stream().filter(r->number(r.get("userId"))==user).findFirst().orElseThrow().get("amount"));}
    Map<String,Object> projectNetProfitRow(){return service.list(projectWorkspace.view(Map.of("status","all")).get("rows")).stream().filter(r->number(r.get("id"))==project).findFirst().orElseThrow();}
    void configureNetProfit(String type){
        var row=service.one("SELECT id,snapshot_json FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",project);var snapshot=service.object(row.get("snapshotJson"));var rule=service.object(snapshot.get("rule"));
        rule.put("config",DepartmentCommissionCalculator.validateFourRates(Map.of("netProfitType",type,"salesRate",30,"pmRate","transfer".equals(type)?0:15,"commercialRate","transfer".equals(type)?5:0,"backofficeRate","recruitment".equals(type)?0:1)));snapshot.put("rule",rule);
        jdbc.update("UPDATE oa_commission_plan SET snapshot_json=? WHERE id=?",service.json(snapshot),row.get("id"));
    }
    @Test void projectListsComputeNetProfitFromTheSelectedFormulaAndFormalBillBase(){
        long statement=accountedCustomerBill("gross_margin",2000);
        for(var entry:Map.of("transfer","4800.00","position","4050.00","recruitment","4125.00").entrySet()){
            configureNetProfit(entry.getKey());var row=projectNetProfitRow();assertEquals(new BigDecimal(entry.getValue()),money(row.get("projectNetProfit")));assertFalse(text(row.get("netProfitFormula")).isBlank());
        }
        configureNetProfit("transfer");pay(statement,10000);publishDue();var frozen=generate();assertEquals(new BigDecimal("4800.00"),money(projectNetProfitRow().get("projectNetProfit")));
        var line=service.list(frozen.get("lines")).get(0);assertEquals(new BigDecimal("4800.00"),money(service.object(service.object(line.get("snapshot")).get("calculation")).get("projectNetProfit")));
        configureNetProfit("recruitment");assertEquals(new BigDecimal("4800.00"),money(projectNetProfitRow().get("projectNetProfit")),"bill retains its frozen scheme");
        jdbc.update("UPDATE oa_finance_record SET amount=11000 WHERE contract_id=? AND record_type='invoice'",contract);assertEquals(new BigDecimal("4800.00"),money(projectNetProfitRow().get("projectNetProfit")));
    }
    @Test void feeBasedNetProfitKeepsGrossMarginAndZeroCommissionProjectsUseTheirRealMargin(){
        long statement=accountedCustomerBill("service_fee",2000);configureNetProfit("transfer");
        assertEquals(new BigDecimal("6780.00"),money(projectNetProfitRow().get("projectNetProfit")));assertEquals(new BigDecimal("720.00"),money(projectNetProfitRow().get("netProfitCommissionAmount")));
        jdbc.update("INSERT INTO oa_project_commission_selection(project_id,tenant_id,enabled,rule_json) VALUES(?,1,0,'{}')",project);
        assertEquals(new BigDecimal("7500.00"),money(projectNetProfitRow().get("projectNetProfit")));
        assertNull(service.list(projectWorkspace.view(Map.of("status","all","startMonth","2030-01","endMonth","2030-01")).get("rows")).stream().filter(r->number(r.get("id"))==project).findFirst().orElseThrow().get("projectNetProfit"));
    }
    @Test void netProfitFormulaMigrationIsIdempotentAndLeavesFinancialSnapshotsIntact(){
        long statement=accountedCustomerBill("gross_margin",2000);var before=jdbc.queryForObject("SELECT snapshot_json FROM oa_commission_plan WHERE entity_id=? AND entity_type='project'",String.class,project);
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='commission_project_net_profit_formula_v1'");netProfitMigration.run(null);
        assertEquals("transfer",service.object(dictionary.snapshot("transfer_monthly").get("config")).get("netProfitType"));
        assertEquals(before,jdbc.queryForObject("SELECT snapshot_json FROM oa_commission_plan WHERE entity_id=? AND entity_type='project'",String.class,project));
        int revision=jdbc.queryForObject("SELECT revision FROM oa_commission_dictionary WHERE rule_code='transfer_monthly'",Integer.class);netProfitMigration.run(null);assertEquals(revision,jdbc.queryForObject("SELECT revision FROM oa_commission_dictionary WHERE rule_code='transfer_monthly'",Integer.class));
    }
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
    @Test void monthlyPreviewIsReadOnlyAndMissingPlansAndFinancialBasisAreActionable(){
        long bill=bill(project,10000,month);String period=today().toString().substring(0,7);
        var preview=CommissionMonthlyWorkbench.load(service,period,null);
        assertTrue(service.list(preview.get("pending")).stream().anyMatch(r->number(r.get("statementId"))==bill&&"plan".equals(r.get("kind"))));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_batch",Integer.class));
        service.saveDepartmentPlan("project",project,plan("recruitment_monthly"));
        preview=CommissionMonthlyWorkbench.load(service,period,null);
        assertTrue(service.list(preview.get("pending")).stream().anyMatch(r->"basis".equals(r.get("kind"))));
        service.saveDepartmentBasis(bill,basisInput(bill));pay(bill,10000);
        preview=CommissionMonthlyWorkbench.load(service,period,null);
        assertNull(preview.get("batch"));assertFalse(service.list(preview.get("lines")).isEmpty());
        for(var line:service.list(preview.get("lines"))){assertEquals(contract,number(line.get("contractId")));assertEquals(project,number(line.get("projectId")));assertEquals("部门合同",line.get("contractName"));assertEquals(month,line.get("serviceMonth"));}
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_batch",Integer.class));
        assertThrows(ApiException.class,()->CommissionMonthlyWorkbench.load(service,"bad",null));
    }
    @Test void projectAdjustmentsBalanceEvenWhenTheirEmployeeNetDifferenceIsZeroAndSurviveRecalculation(){
        service.saveDepartmentPlan("project",project,plan("recruitment_monthly"));long b1=bill(project,10000,month);service.saveDepartmentBasis(b1,basisInput(b1));pay(b1,10000);
        long second=newProject("第二项目");service.saveDepartmentPlan("project",second,plan("recruitment_monthly"));long b2=bill(second,20000,month);service.saveDepartmentBasis(b2,basisInput(b2));pay(b2,20000);
        var batch=generate();long id=number(batch.get("id"));var rows=service.list(batch.get("lines"));
        long a1=number(rows.stream().filter(r->number(service.object(r.get("snapshot")).get("projectId"))==project).findFirst().orElseThrow().get("attributionId"));
        long a2=number(rows.stream().filter(r->number(service.object(r.get("snapshot")).get("projectId"))==second).findFirst().orElseThrow().get("attributionId"));
        BigDecimal original=money(service.list(batch.get("employees")).get(0).get("amount"));
        var adjusted=service.adjustEmployee(id,Map.of("revision",batch.get("revision"),"userId",user,"amount",original,"allocations",List.of(Map.of("attributionId",a1,"deltaAmount",100),Map.of("attributionId",a2,"deltaAmount",-100))));
        service.fresh(id);assertEquals(2,service.list(adjusted.get("lines")).stream().filter(r->"manual".equals(r.get("side"))).count());
        var monthView=CommissionMonthlyWorkbench.load(service,today().toString().substring(0,7),null);
        assertEquals(new BigDecimal("100.00"),service.list(monthView.get("lines")).stream().filter(r->number(r.get("projectId"))==project).map(r->money(r.get("adjustmentAmount"))).reduce(BigDecimal.ZERO,BigDecimal::add));
        var regenerated=service.generate(id,Map.of("revision",adjusted.get("revision"),"period",adjusted.get("period"),"cutoffDate",today().toString()));
        assertEquals(original,money(service.list(regenerated.get("employees")).get(0).get("amount")));service.fresh(id);
        assertThrows(ApiException.class,()->service.adjustEmployee(id,Map.of("revision",regenerated.get("revision"),"userId",user,"amount",original.add(BigDecimal.ONE),"allocations",List.of(Map.of("attributionId",999999,"deltaAmount",1)))));
    }
    @Test void monthlyTotalsIncludeAllApprovedAndDraftDifferencesAndExplicitSelectionRestrictsOnlyTheView(){
        service.saveDepartmentPlan("project",project,plan("recruitment_monthly"));long b=bill(project,10000,month);service.saveDepartmentBasis(b,basisInput(b));pay(b,5000);
        var first=generate();approve(first);pay(b,5000);var second=generate();String period=text(first.get("period"));
        var all=CommissionMonthlyWorkbench.load(service,period,null);var selected=CommissionMonthlyWorkbench.load(service,period,number(second.get("id")));
        BigDecimal total=service.list(all.get("lines")).stream().map(r->money(r.get("amount"))).reduce(BigDecimal.ZERO,BigDecimal::add);
        assertEquals(money(service.list(first.get("employees")).get(0).get("amount")).add(money(service.list(second.get("employees")).get(0).get("amount"))),total);
        assertTrue(service.list(selected.get("lines")).stream().allMatch(r->number(r.get("batchId"))==number(second.get("id"))));
        assertThrows(ApiException.class,()->CommissionMonthlyWorkbench.load(service,YearMonth.parse(period).minusMonths(1).toString(),number(first.get("id"))));
        var earlier=CommissionMonthlyWorkbench.load(service,YearMonth.parse(period).minusMonths(1).toString(),null);
        assertTrue(service.list(earlier.get("lines")).isEmpty());assertFalse(text(earlier.get("calculationError")).isBlank());
        AuthContext.set(new AuthContext.CurrentUser(user,"no-permission"));assertThrows(ApiException.class,()->CommissionMonthlyWorkbench.load(service,period,null));
    }
    @Test void approvedCommissionsWaitForHrAndMultipleSourcesAreConsumedExactlyOnce(){
        service.saveDepartmentPlan("project",project,plan("recruitment_monthly"));long b=bill(project,10000,month);service.saveDepartmentBasis(b,basisInput(b));pay(b,5000);
        var first=generate();approve(first);pay(b,5000);var second=generate();approve(second);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll",Integer.class));
        long regular=regularPayrollDraft();
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_batch WHERE payroll_id=? AND status='linked'",Integer.class,regular));
        BigDecimal expected=money(service.list(first.get("employees")).get(0).get("amount")).add(money(service.list(second.get("employees")).get(0).get("amount")));
        assertEquals(expected,jdbc.queryForObject("SELECT commission+adjustment FROM oa_hr_payroll_item WHERE payroll_id=? AND user_id=?",BigDecimal.class,regular,user));
        var detail=payroll.detail(regular,false);payroll.syncCommissions(regular,Map.of("revision",detail.get("revision")));
        assertEquals(expected,jdbc.queryForObject("SELECT commission+adjustment FROM oa_hr_payroll_item WHERE payroll_id=? AND user_id=?",BigDecimal.class,regular,user));
        assertEquals(0,service.list(payroll.detail(regular,false).get("pendingCommissions")).size());
    }
    @Test void hrOnlyImportsApprovedDataAndCanSynchronizeACommissionApprovedAfterPayrollGeneration(){
        service.saveDepartmentPlan("project",project,plan("recruitment_monthly"));long b=bill(project,10000,month);service.saveDepartmentBasis(b,basisInput(b));pay(b,10000);var draft=generate();
        long regular=regularPayrollDraft();assertEquals("draft",service.detail(number(draft.get("id"))).get("status"));
        assertEquals(new BigDecimal("0.00"),jdbc.queryForObject("SELECT commission FROM oa_hr_payroll_item WHERE payroll_id=?",BigDecimal.class,regular));
        approve(draft);var detail=payroll.detail(regular,false);assertEquals(1,service.list(detail.get("pendingCommissions")).size());
        payroll.syncCommissions(regular,Map.of("revision",detail.get("revision")));assertEquals("linked",service.detail(number(draft.get("id"))).get("status"));
        var current=payroll.detail(regular,false);jdbc.update("UPDATE oa_hr_payroll SET status='approved' WHERE id=?",regular);
        assertThrows(ApiException.class,()->payroll.syncCommissions(regular,Map.of("revision",current.get("revision"))));
    }
    @Test void emptyMonthlyDraftAllowsManualEntryWithoutRequiringAdjustmentReasons(){
        var draft=service.generate(0,Map.of("period",today().toString().substring(0,7),"cutoffDate",today().toString(),"allowEmpty",true));
        assertThrows(ApiException.class,()->approve(draft));
        var changed=service.adjustEmployee(number(draft.get("id")),Map.of("revision",draft.get("revision"),"userId",user,"amount",200,"allocations",List.of(Map.of("attributionId",0,"deltaAmount",200))));
        assertEquals(new BigDecimal("200.00"),money(service.list(changed.get("employees")).get(0).get("amount")));service.fresh(number(draft.get("id")));approve(changed);
    }
    @Test void plannedSalesRemainVisibleBeforeInvoiceAndCashEvenInsideAnEmptyDraft(){
        var p=plan("transfer_monthly");p.put("cashPolicy","full");service.saveDepartmentPlan("project",project,p);
        long bill=bill(project,10000,month);jdbc.update("DELETE FROM oa_finance_record WHERE contract_id=?",contract);
        var draft=service.generate(0,Map.of("period",today().toString().substring(0,7),"cutoffDate",today().toString(),"allowEmpty",true));
        var view=CommissionMonthlyWorkbench.load(service,today().toString().substring(0,7),null);
        var sales=service.list(view.get("progress")).stream().filter(r->number(r.get("statementId"))==bill&&"development".equals(r.get("side"))).findFirst().orElseThrow();
        assertEquals(user,number(sales.get("userId")));assertNull(sales.get("accruedAmount"));assertNull(sales.get("availableAmount"));
        assertTrue(sales.get("reasons").toString().contains("待登记实际开票"));assertTrue(sales.get("reasons").toString().contains("客户账单核定毛利／提成"));assertTrue(sales.get("reasons").toString().contains("收齐"));
        assertEquals("invoice",sales.get("actionKind"));assertTrue(service.list(view.get("lines")).isEmpty());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_line WHERE batch_id=?",Integer.class,draft.get("id")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_statement_basis WHERE statement_id=?",Integer.class,bill));
    }
    @Test void accruedSalesAndUnreleasedAmountsAreVisibleBeforeFullCashWithoutSavingIntoDraftOrPayroll(){
        var p=plan("recruitment_monthly");p.put("cashPolicy","full");service.saveDepartmentPlan("project",project,p);
        long bill=bill(project,10000,month);service.saveDepartmentBasis(bill,basisInput(bill));
        var draft=service.generate(0,Map.of("period",today().toString().substring(0,7),"cutoffDate",today().toString(),"allowEmpty",true));
        for(int amount:List.of(0,5000,5000)) {
            if(amount>0)pay(bill,amount);
            var view=CommissionMonthlyWorkbench.load(service,today().toString().substring(0,7),null);
            var sales=service.list(view.get("progress")).stream().filter(r->number(r.get("statementId"))==bill&&"development".equals(r.get("side"))).findFirst().orElseThrow();
            assertEquals(new BigDecimal("1000.00"),sales.get("accruedAmount"));
            BigDecimal cash=money(sales.get("netReceivedAmount"));
            assertEquals(cash.compareTo(new BigDecimal("10000"))<0?new BigDecimal("0.00"):new BigDecimal("1000.00"),sales.get("availableAmount"));
            assertEquals(cash.compareTo(new BigDecimal("10000"))<0?new BigDecimal("1000.00"):new BigDecimal("0.00"),sales.get("waitingAmount"));
            assertTrue(service.list(view.get("lines")).isEmpty());
        }
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_line WHERE batch_id=?",Integer.class,draft.get("id")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll",Integer.class));
    }
    @Test void readinessUsesExistingProportionalAndRiskRulesAndExcludesThisDraftFromReservation(){
        service.saveDepartmentPlan("project",project,plan("position_monthly"));long bill=bill(project,10000,month);
        var input=basisInput(bill);input.put("taxRebateEligible",true);service.saveDepartmentBasis(bill,input);pay(bill,5000);
        var draft=generate();var view=CommissionMonthlyWorkbench.load(service,today().toString().substring(0,7),null);
        var sales=service.list(view.get("progress")).stream().filter(r->"development".equals(r.get("side"))).findFirst().orElseThrow();
        assertEquals(new BigDecimal("1500.00"),sales.get("accruedAmount"));assertEquals(new BigDecimal("637.50"),sales.get("availableAmount"));assertEquals(new BigDecimal("862.50"),sales.get("waitingAmount"));
        assertEquals(side(draft,"development"),sales.get("availableAmount"));assertTrue(sales.get("reasons").toString().contains("风险暂扣"));
        approve(draft);var approved=CommissionMonthlyWorkbench.load(service,today().toString().substring(0,7),number(draft.get("id")));
        assertTrue(service.list(approved.get("progress")).isEmpty());assertEquals("snapshot",approved.get("progressScope"));
    }
    @Test void plansWithoutThisMonthsBillStillShowParticipantsAndUseEffectiveProjectOverrides(){
        service.saveDepartmentPlan("contract",contract,plan("transfer_monthly"));
        var own=plan("recruitment_monthly");own.put("cashPolicy","full");service.saveDepartmentPlan("project",project,own);
        var view=CommissionMonthlyWorkbench.load(service,today().toString().substring(0,7),null);
        var sales=service.list(view.get("progress")).stream().filter(r->number(r.get("projectId"))==project&&"development".equals(r.get("side"))).findFirst().orElseThrow();
        assertEquals("收齐后结算",sales.get("cashPolicy"));assertEquals("statement",sales.get("actionKind"));assertNull(sales.get("accruedAmount"));
        assertTrue(sales.get("reasons").toString().contains("客户账单"));
        AuthContext.set(new AuthContext.CurrentUser(user,"no-access"));assertThrows(ApiException.class,()->CommissionMonthlyWorkbench.load(service,today().toString().substring(0,7),null));
    }
    @Test void costPrefillReusesConfirmedBillTotalsWithoutInventingWageSplitsOrDuplicatingEmployeeTax(){
        service.saveDepartmentPlan("project",project,plan("recruitment_monthly"));long bill=bill(project,10000,month);
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET direct_cost_amount=500,settlement_details_json=? WHERE id=?",service.json(Map.of("accountingConfirmed",true,"accountingVersion",2,"accountingBasisSource","estimate","accountingTaxAmount",20,"payrollRows",List.of(Map.of("incomeTax",50)))),bill);
        var data=service.departmentBasis(bill);var prefill=service.object(data.get("costPrefill"));var defaults=service.object(prefill.get("defaults"));
        assertEquals(true,prefill.get("available"));assertEquals(new BigDecimal("500.00"),defaults.get("otherCost"));assertEquals(new BigDecimal("20.00"),defaults.get("tax"));assertFalse(defaults.containsKey("wages"));
        assertTrue(service.object(data.get("input")).isEmpty());assertTrue(service.object(data.get("result")).isEmpty());
        var input=basisInput(bill);input.put("otherCost",0);input.put("tax",0);service.saveDepartmentBasis(bill,input);
        var saved=service.departmentBasis(bill);assertEquals(new BigDecimal("0.00"),money(service.object(saved.get("input")).get("otherCost")));
        assertEquals(new BigDecimal("500.00"),service.object(service.object(saved.get("costPrefill")).get("defaults")).get("otherCost"));
    }
    @Test void companyBaseSchemesNeedNoProjectAndShareTheDictionaryWithVersionAndPermissionChecks(){
        var config=new LinkedHashMap<String,Object>(Map.of("netProfitType","transfer","salesRate",30,"pmRate",0,"commercialRate",5,"backofficeRate",1,"riskRate",90,"operationRate",50));
        var created=baseSchemes.save(null,Map.of("name","公司四比例","config",config));String code=text(created.get("code"));
        var row=baseSchemes.list().stream().filter(r->code.equals(r.get("code"))).findFirst().orElseThrow();
        assertEquals(Set.of("engine","salesRate","pmRate","commercialRate","backofficeRate","netProfitType"),service.object(row.get("config")).keySet());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_plan",Integer.class));
        assertTrue(dictionary.options().stream().anyMatch(r->code.equals(r.get("code"))));
        assertEquals("公司四比例",jdbc.queryForObject("SELECT dict_label FROM sys_dict_data WHERE dict_type='CommissionRules' AND dict_value=?",String.class,code));
        config.put("salesRate",35);
        baseSchemes.save(number(row.get("id")),Map.of("name","修改基础方案","config",config,"revision",row.get("revision"),"status","1"));
        assertFalse(dictionary.options().stream().anyMatch(r->code.equals(r.get("code"))));
        assertThrows(ApiException.class,()->baseSchemes.save(number(row.get("id")),Map.of("name","过期修改","config",config,"revision",row.get("revision"))));
        assertThrows(ApiException.class,()->baseSchemes.save(null,Map.of("name","比例超限","config",Map.of("salesRate",90,"pmRate",30,"commercialRate",0,"backofficeRate",0))));
        AuthContext.set(new AuthContext.CurrentUser(user,"no-rule-permission"));assertThrows(ApiException.class,()->baseSchemes.save(null,Map.of("name","无权限","config",config)));
    }
    @Test void simpleSchemeComputesAllFourDepartmentsWithoutHiddenConditionsOrRewards(){
        jdbc.update("UPDATE oa_commission_dictionary SET config_json=? WHERE rule_code='transfer_monthly'",service.json(DepartmentCommissionCalculator.validateFourRates(Map.of("salesRate",30,"pmRate",15,"commercialRate",5,"backofficeRate",1))));
        var requested=plan("transfer_monthly");requested.put("pmCoefficient",1);requested.put("supervisorEnabled",true);service.saveDepartmentPlan("project",project,requested);
        var savedPlan=service.list(service.departmentPlan("project",project).get("plans")).get(0);var snapshot=service.object(savedPlan.get("plan"));assertEquals(4,service.list(snapshot.get("participants")).size());
        assertEquals(false,service.object(snapshot.get("options")).get("supervisorEnabled"));
        long bill=bill(project,10000,month);var input=basisInput(bill);input.put("wages",2000);input.put("tax",500);input.put("operationRate",95);input.put("taxRebateEligible",true);input.put("formalHandover",false);input.put("headcount",0);
        service.saveDepartmentBasis(bill,input);pay(bill,10000);var batch=generate();
        assertEquals(new BigDecimal("2250.00"),side(batch,"development"));assertEquals(new BigDecimal("1125.00"),side(batch,"pm"));assertEquals(new BigDecimal("375.00"),side(batch,"commercial"));assertEquals(new BigDecimal("75.00"),side(batch,"backoffice"));
        for(String side:List.of("supervisor","quarter_bonus","tax_bonus"))assertEquals(new BigDecimal("0.00"),side(batch,side));
        approve(batch);assertThrows(ApiException.class,this::generate);
    }
    long accountedCustomerBill(String basis,int fee){return accountedCustomerBill(basis,fee,true);}
    long accountedCustomerBill(String basis,int fee,boolean withInvoice){
        if(service.count("SELECT COUNT(*) FROM oa_crm_contract_version WHERE contract_id=?",contract)==0)jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'signed',1,1)",contract,service.json(Map.of("billingMode","monthly","amount",10000,"feeTerms",List.of())));
        jdbc.update("UPDATE oa_commission_dictionary SET config_json=? WHERE rule_code='transfer_monthly'",service.json(DepartmentCommissionCalculator.validateFourRates(Map.of("salesRate",30,"pmRate",15,"commercialRate",5,"backofficeRate",1))));
        service.saveDepartmentPlan("project",project,plan("transfer_monthly"));
        long statement=bill(project,10000,month);
        if(!withInvoice)jdbc.update("DELETE FROM oa_finance_record WHERE contract_id=? AND record_type='invoice'",contract);
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET settlement_details_json=? WHERE id=?",service.json(Map.of("manualEntry",true)),statement);
        finance.accountMonthlyStatement(statement,Map.of("revision",0,"invoicedAmount",10000,"accountingBasisAmount",10000,"directCostAmount",2000,"accountingTaxAmount",500,"commissionBasis",basis,"serviceFeeAmount",fee));
        return statement;
    }
    List<Map<String,Object>> reviewRows(LocalDate cutoff){
        return CommissionAccrualView.load(service,YearMonth.from(cutoff).toString(),cutoff,0,null)
                .stream().filter(r->r.containsKey("reviewStatus")&&!Boolean.TRUE.equals(r.get("reviewLocked"))).toList();
    }
    Map<String,Object> reviewCommand(LocalDate cutoff,List<Map<String,Object>> items){
        return Map.of("period",YearMonth.from(cutoff).toString(),"cutoffDate",cutoff.toString(),"items",items);
    }
    void publishDue(LocalDate cutoff){
        var items=reviewRows(cutoff).stream().filter(r->!"published".equals(r.get("reviewStatus"))).toList();
        if(!items.isEmpty())service.saveReviews(reviewCommand(cutoff,items),true);
    }
    void publishDue(){publishDue(today());}
    @Test void savedEstimateBecomesUsableWithoutInvoiceOrAnyReadSideFinancialWrites(){
        long statement=accountedCustomerBill("gross_margin",0,false);
        var details=service.object(service.one("SELECT settlement_details_json FROM oa_crm_contract_monthly_settlement WHERE id=?",statement).get("settlementDetailsJson"));
        details.putAll(Map.of("accountingVersion",2,"accountingBasisSource","estimate","accountingBasisAmount",3000,"estimatedCommissionableAmount",2500,"commissionableAmount",0,"directCostAmount",500,"accountingTaxAmount",0,"grossMargin",2500));
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET amount=3000,direct_cost_amount=500,gross_margin=2500,commissionable_amount=0,settlement_details_json=? WHERE id=?",service.json(details),statement);
        var before=service.one("SELECT * FROM oa_crm_contract_monthly_settlement WHERE id=?",statement);
        var tables=List.of("oa_commission_statement_basis","oa_commission_attribution","oa_commission_batch","oa_commission_line","oa_workflow_request","oa_process_instance");
        var counts=tables.stream().map(t->service.count("SELECT COUNT(*) FROM "+t)).toList();
        for(int i=0;i<2;i++){
            var bill=finance.monthlyStatementDetail(statement);
            assertEquals(true,bill.get("accountingConfirmed"));assertEquals(false,bill.get("accountingEstimated"));assertEquals("已核定",bill.get("accountingStatus"));
            assertEquals(new BigDecimal("2500.00"),money(bill.get("commissionableAmount")));
            var preview=CommissionMonthlyWorkbench.load(service,YearMonth.from(today()).toString(),null);
            var sales=service.list(preview.get("progress")).stream().filter(r->number(r.get("statementId"))==statement&&"development".equals(r.get("side"))).findFirst().orElseThrow();
            assertEquals(new BigDecimal("750.00"),money(sales.get("waitingAmount")));assertEquals(new BigDecimal("2500.00"),money(sales.get("commissionBase")));assertNull(sales.get("availableAmount"));assertEquals(money(0),sales.get("reviewReceived"));
        }
        assertEquals(before,service.one("SELECT * FROM oa_crm_contract_monthly_settlement WHERE id=?",statement));
        assertEquals(counts,tables.stream().map(t->service.count("SELECT COUNT(*) FROM "+t)).toList());
        assertThrows(ApiException.class,this::generate);
    }
    @Test void approvedBillProfitIsIndependentButCommissionTracksReceiptsAndBasisChanges(){
        long statement=accountedCustomerBill("gross_margin",0,false);configureNetProfit("transfer");
        assertEquals(new BigDecimal("4800.00"),money(projectNetProfitRow().get("projectNetProfit")));
        assertThrows(ApiException.class,this::generate);
        String term=text(service.one("SELECT term_key FROM oa_crm_contract_monthly_settlement WHERE id=?",statement).get("termKey"));
        jdbc.update("INSERT INTO oa_finance_record(record_type,customer_id,contract_id,term_key,amount,status,create_token) VALUES('invoice',?,?,?,3000,'confirmed',?)",customer,contract,term,UUID.randomUUID().toString());
        assertThrows(ApiException.class,this::generate);
        jdbc.update("UPDATE oa_finance_record SET amount=10000 WHERE contract_id=? AND record_type='invoice'",contract);pay(statement,2000);publishDue();
        var batch=generate();long batchId=number(batch.get("id"));assertEquals(money(450),side(batch,"development"));
        service.fresh(batchId);approve(batch);
        var approved=service.detail(batchId);
        var bill=finance.monthlyStatementDetail(statement);
        finance.accountMonthlyStatement(statement,Map.of("revision",bill.get("revision"),"accountingBasisAmount",10000,"directCostAmount",1000,"accountingTaxAmount",500));
        publishDue();var difference=generate();assertEquals(new BigDecimal("60.00"),side(difference,"development"));
        assertEquals(approved.get("amount"),service.detail(batchId).get("amount"));assertEquals(approved.get("lines"),service.detail(batchId).get("lines"));
    }
    @Test void missingFinancialConfirmationCannotSupplyCommissionAndARealZeroBaseStaysZero(){
        long statement=accountedCustomerBill("service_fee",0,false);
        var details=service.object(service.one("SELECT settlement_details_json FROM oa_crm_contract_monthly_settlement WHERE id=?",statement).get("settlementDetailsJson"));
        details.put("accountingConfirmed",false);
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET settlement_details_json=? WHERE id=?",service.json(details),statement);
        var preview=CommissionMonthlyWorkbench.load(service,YearMonth.from(today()).toString(),null);
        assertTrue(service.list(preview.get("progress")).stream().filter(r->number(r.get("statementId"))==statement).allMatch(r->r.get("availableAmount")==null));
        assertTrue(service.list(preview.get("pending")).stream().anyMatch(r->number(r.get("statementId"))==statement&&"basis".equals(r.get("kind"))));
        assertThrows(ApiException.class,this::generate);
        details.put("accountingConfirmed",true);
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET settlement_details_json=? WHERE id=?",service.json(details),statement);
        assertEquals(new BigDecimal("0.00"),money(finance.monthlyStatementDetail(statement).get("commissionableAmount")));
        var source=CustomerStatementCommission.sources(service,today()).stream().filter(r->number(r.get("statementId"))==statement).findFirst().orElseThrow();
        assertEquals(new BigDecimal("7500.00"),money(service.object(source.get("resultJson")).get("grossMargin")));
        assertEquals(new BigDecimal("0.00"),money(service.object(source.get("resultJson")).get("commissionableAmount")));
        assertTrue(service.calculate(today(),0).lines().isEmpty());
    }
    @Test void editingOrClearingAProjectSchemeKeepsFrozenBillsAndNeverReversesApprovedCommission(){
        long first=accountedCustomerBill("gross_margin",0,false);configureNetProfit("transfer");pay(first,10000);publishDue();var batch=generate();approve(batch);
        String frozen=jdbc.queryForObject("SELECT plan_json FROM oa_commission_statement_basis WHERE statement_id=?",String.class,first);
        jdbc.update("UPDATE oa_commission_dictionary SET config_json=? WHERE rule_code='position_monthly'",service.json(DepartmentCommissionCalculator.validateFourRates(Map.of("netProfitType","position","salesRate",15,"pmRate",15,"commercialRate",0,"backofficeRate",1))));
        var row=service.one("SELECT p.*,c.start_date AS project_start_date FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id WHERE p.id=?",project);projectSelection.decorate(row);
        var change=new LinkedHashMap<String,Object>(Map.of("commissionSchemeCode","position_monthly"));projectSelection.freezeEdit(change,row,false);projectSelection.edit(row,change,1);
        long next=bill(project,10000,YearMonth.from(today()).toString());jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET settlement_details_json='{\"manualEntry\":true}' WHERE id=?",next);
        finance.accountMonthlyStatement(next,Map.of("revision",0,"accountingBasisAmount",10000,"directCostAmount",2000,"accountingTaxAmount",500));
        pay(next,10000);publishDue();var available=service.calculate(today(),0).lines();
        assertEquals(new BigDecimal("1125.00"),money(available.stream().filter(l->"development".equals(l.get("side"))).map(l->decimal(l.get("amount"))).reduce(BigDecimal.ZERO,BigDecimal::add)));
        row=service.one("SELECT p.*,c.start_date AS project_start_date FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id WHERE p.id=?",project);projectSelection.decorate(row);
        var clear=new LinkedHashMap<String,Object>();clear.put("commissionSchemeCode",null);projectSelection.freezeEdit(clear,row,false);projectSelection.edit(row,clear,1);
        assertTrue(service.calculate(today(),0).lines().isEmpty(),"Clearing a scheme must not generate a reversal of its approved bill");
        assertEquals(frozen,jdbc.queryForObject("SELECT plan_json FROM oa_commission_statement_basis WHERE statement_id=?",String.class,first));
        assertEquals(batch.get("amount"),service.detail(number(batch.get("id"))).get("amount"));
        assertEquals(new BigDecimal("12300.00"),money(projectNetProfitRow().get("projectNetProfit")));
    }
    @Test void customerBillAccountingSuppliesMonthlyCommissionWithoutAnotherFinancialConfirmation(){
        long statement=accountedCustomerBill("gross_margin",2000);pay(statement,10000);publishDue();
        var preview=CommissionMonthlyWorkbench.load(service,YearMonth.from(today()).toString(),null);
        assertEquals(410,assertThrows(ApiException.class,()->new CommissionController(service,baseSchemes).saveDepartmentBasis(statement,Map.of())).code());
        assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_statement_basis WHERE statement_id=?",statement));
        assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_attribution WHERE tenant_id=1 AND source_type='department' AND contract_id=?",contract));
        var progress=service.list(preview.get("progress")).stream().filter(r->number(r.get("statementId"))==statement&&"development".equals(r.get("side"))).findFirst().orElseThrow();
        assertEquals(new BigDecimal("2250.00"),money(progress.get("availableAmount")));
        assertFalse(service.list(preview.get("pending")).stream().anyMatch(r->number(r.get("statementId"))==statement&&"basis".equals(r.get("kind"))));
        var batch=generate();assertEquals(new BigDecimal("2250.00"),side(batch,"development"));assertEquals(new BigDecimal("1125.00"),side(batch,"pm"));
        service.fresh(number(batch.get("id")));approve(batch);
        assertEquals(1,service.count("SELECT COUNT(*) FROM oa_commission_statement_basis WHERE statement_id=?",statement));
        assertThrows(ApiException.class,this::generate);
    }
    @Test void serviceFeeCommissionUsesTheBillBaseAndRetainsItsDistinctGrossMargin(){
        long statement=accountedCustomerBill("service_fee",2000);pay(statement,10000);publishDue();
        var batch=generate();assertEquals(new BigDecimal("600.00"),side(batch,"development"));
        var line=service.list(batch.get("lines")).stream().filter(r->"development".equals(r.get("side"))).findFirst().orElseThrow();
        var result=service.object(service.object(line.get("snapshot")).get("calculation"));
        assertEquals(new BigDecimal("7500.00"),money(result.get("grossMargin")));assertEquals(new BigDecimal("2000.00"),money(result.get("commissionableAmount")));
        jdbc.update("UPDATE oa_finance_record SET amount=11000 WHERE contract_id=? AND record_type='invoice'",contract);
        service.fresh(number(batch.get("id")));
    }
    @Test void theSameEmployeeReceivesTheSumOfSeparateCustomerBillProjectSources(){
        long first=accountedCustomerBill("service_fee",2000);pay(first,10000);publishDue();
        project=newProject("第二个提成项目");long second=accountedCustomerBill("service_fee",1000);pay(second,10000);publishDue();
        var batch=generate();assertEquals(new BigDecimal("900.00"),side(batch,"development"));
        var sales=service.list(batch.get("lines")).stream().filter(r->"development".equals(r.get("side"))).toList();assertEquals(2,sales.size());
        assertEquals(2,sales.stream().map(r->number(service.object(r.get("snapshot")).get("projectId"))).distinct().count());
        assertEquals(2,service.count("SELECT COUNT(*) FROM oa_commission_statement_basis WHERE statement_id IN (?,?)",first,second));
    }
    @Test void approvedBillSplitsNetReceiptsAndOnlySettlesNewCash(){
        long statement=accountedCustomerBill("gross_margin",2000);
        var preview=CommissionMonthlyWorkbench.load(service,currentMonth(),null);
        var person=service.list(preview.get("progress")).stream().filter(r->number(r.get("statementId"))==statement&&"development".equals(r.get("side"))).findFirst().orElseThrow();
        assertNull(person.get("availableAmount"));assertEquals(money(0),person.get("reviewReceived"));assertEquals(money(2250),person.get("waitingAmount"));assertEquals("bill_net_cash",person.get("calculationMode"));
        assertThrows(ApiException.class,this::generate);
        assertThrows(ApiException.class,()->service.saveMonthlyEmployeeAmounts(finalAmountsCommand(preview,-statement,2250)));
        pay(statement,2500);publishDue();
        var partial=CommissionMonthlyWorkbench.load(service,currentMonth(),null);
        assertThrows(ApiException.class,()->service.saveMonthlyEmployeeAmounts(finalAmountsCommand(partial,-statement,2000)));
        var first=generate();assertEquals(money("562.50"),side(first,"development"));service.fresh(number(first.get("id")));approve(first);
        assertThrows(ApiException.class,this::generate);
        pay(statement,2500);publishDue();
        var second=generate();assertEquals(money("562.50"),side(second,"development"));approve(second);
        pay(statement,5000);publishDue();var last=generate();assertEquals(money(1125),side(last,"development"));approve(last);
        assertThrows(ApiException.class,this::generate);
        var receipt=service.one("SELECT id,term_key FROM oa_crm_contract_receipt WHERE contract_id=? AND amount=5000",contract);
        jdbc.update("INSERT INTO oa_finance_record(record_type,customer_id,contract_id,term_key,amount,status,create_token,original_receipt_id,business_date) VALUES('refund',?,?,?,1000,'confirmed',?,?,?)",customer,contract,receipt.get("termKey"),UUID.randomUUID().toString(),receipt.get("id"),today());
        publishDue();var reversal=generate();assertEquals(money(-225),side(reversal,"development"));approve(reversal);
        assertThrows(ApiException.class,this::generate);
        assertEquals(first.get("amount"),service.detail(number(first.get("id"))).get("amount"));
    }
    @Test void differentCutoffsRecognizeOnlyTheNewInstallmentAndInvalidateAnUnsubmittedDraft(){
        long statement=accountedCustomerBill("gross_margin",2000);
        var previous=YearMonth.parse(month).atEndOfMonth();
        var details=service.object(service.one("SELECT settlement_details_json FROM oa_crm_contract_monthly_settlement WHERE id=?",statement).get("settlementDetailsJson"));
        details.put("accountingTime",previous.toString());
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET settlement_details_json=? WHERE id=?",service.json(details),statement);
        pay(statement,2500);
        jdbc.update("UPDATE oa_crm_contract_receipt SET receipt_date=? WHERE contract_id=?",previous,contract);
        publishDue(previous);
        var first=service.generate(0,Map.of("period",month,"cutoffDate",previous.toString(),"reason","上月核算"));
        assertEquals(money("562.50"),side(first,"development"));approve(first);
        pay(statement,2500);publishDue();
        var next=generate();assertEquals(money("562.50"),side(next,"development"));
        pay(statement,5000);publishDue();assertThrows(ApiException.class,()->service.fresh(number(next.get("id"))));
        var updated=service.recalculateMonthly(Map.of("period",currentMonth(),"batchId",next.get("id")));
        assertEquals(money("1687.50"),side(updated,"development"));
        assertEquals(first.get("amount"),service.detail(number(first.get("id"))).get("amount"));
    }
    @Test void portfolioEstimatesOnlyTheLinkedSalespersonWithoutMakingFinancialRecords(){
        long statement=accountedCustomerBill("gross_margin",2000);configureNetProfit("transfer");
        jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",user,customer);
        var stored=service.one("SELECT id,snapshot_json FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",project);
        var plan=service.object(stored.get("snapshotJson"));plan.put("participants",List.of());
        jdbc.update("UPDATE oa_commission_plan SET snapshot_json=? WHERE id=?",service.json(plan),stored.get("id"));
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET amount=20000 WHERE id=?",statement);
        var bill=finance.monthlyStatementDetail(statement);
        finance.accountMonthlyStatement(statement,Map.of("revision",bill.get("revision"),"accountingBasisAmount",20000,"directCostAmount",5000,"accountingTaxAmount",500));
        for(int step=0;step<=4;step++){
            if(step>0)pay(statement,5000);
            var hidden=service.object(service.portfolioCommissions(today(),month,Set.of(project),Set.of(user),true,true).get(0).get("detail"));
            assertEquals(true,hidden.get("pendingReview"));
            if(step==0){assertFalse(hidden.containsKey("estimatedCommission"));assertFalse(hidden.containsKey("rate"));}
            else assertEquals(money(1087.5*(step-1)),hidden.get("receivedCommission"));
            publishDue();
            var rows=service.portfolioCommissions(today(),month,Set.of(project),Set.of(user),false,true);
            assertEquals(1,rows.size());var detail=service.object(rows.get(0).get("detail"));
            assertEquals(money(1087.5*step),detail.get("receivedCommission"));assertEquals(money(4350-1087.5*step),detail.get("estimatedCommission"));
            assertFalse(detail.containsKey("commissionBase"));assertFalse(detail.containsKey("rate"));assertEquals(false,detail.get("pendingReview"));
            assertEquals(step==0?0:1,service.calculate(today(),0).lines().size());
        }
        assertTrue(service.portfolioCommissions(today(),month,Set.of(project),Set.of(1L),true,true).isEmpty());
        assertTrue(service.portfolioCommissions(today(),currentMonth(),Set.of(project),Set.of(user),true,true).isEmpty());
        assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_statement_basis WHERE statement_id=?",statement));
    }
    @Test void financeDraftAndPublicationAreSeparateFromCashAndPayrollEvenWithUnassignedRoles(){
        long statement=accountedCustomerBill("gross_margin",2000);
        jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",user,customer);
        var stored=service.one("SELECT id,snapshot_json FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",project);
        var plan=service.object(stored.get("snapshotJson"));plan.put("participants",List.of());
        jdbc.update("UPDATE oa_commission_plan SET snapshot_json=? WHERE id=?",service.json(plan),stored.get("id"));
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET amount=20000 WHERE id=?",statement);
        var bill=finance.monthlyStatementDetail(statement);
        finance.accountMonthlyStatement(statement,Map.of("revision",bill.get("revision"),"accountingBasisAmount",20000,"directCostAmount",5000,"accountingTaxAmount",500));
        java.util.function.Supplier<Map<String,Object>> own=()->service.object(service.portfolioCommissions(today(),month,Set.of(project),Set.of(user),true,true).get(0).get("detail"));
        java.util.function.Supplier<Map<String,Object>> sales=()->reviewRows(today()).stream().filter(r->"development".equals(r.get("side"))).findFirst().orElseThrow();
        var row=sales.get();
        assertEquals(money(4350),row.get("reviewEstimated"));assertEquals(money(0),row.get("reviewReceived"));
        row.put("reviewEstimated",4000);row.put("reviewReason","财务复核");
        var command=reviewCommand(today(),List.of(row));
        AuthContext.set(new AuthContext.CurrentUser(user,"limited"));
        try{assertEquals(403,assertThrows(ApiException.class,()->service.saveReviews(command,true)).code());}
        finally{AuthContext.set(new AuthContext.CurrentUser(1L,"13610316814"));}
        service.saveReviews(command,false);
        assertEquals("draft",sales.get().get("reviewStatus"));assertEquals(money(4350),sales.get().get("systemEstimated"));
        assertEquals(false,own.get().get("published"));assertFalse(own.get().containsKey("estimatedCommission"));
        assertEquals(409,assertThrows(ApiException.class,()->service.saveReviews(command,true)).code());
        publishDue();
        assertEquals(money(4000),own.get().get("estimatedCommission"));assertEquals(false,own.get().get("pendingReview"));
        assertTrue(service.calculate(today(),0).lines().isEmpty());
        pay(statement,5000);
        assertEquals(true,own.get().get("pendingReview"));assertEquals(money(4000),own.get().get("estimatedCommission"));
        assertEquals(money(0),own.get().get("receivedCommission"));assertTrue(service.calculate(today(),0).lines().isEmpty());
        var changed=sales.get();assertEquals("changed",changed.get("reviewStatus"));
        assertEquals(money(3000),changed.get("reviewEstimated"));assertEquals(money(1000),changed.get("reviewReceived"));
        changed.put("reviewReceived",1100);
        assertEquals(400,assertThrows(ApiException.class,()->service.saveReviews(reviewCommand(today(),List.of(changed)),true)).code());
        publishDue();
        assertEquals(money(1000),own.get().get("receivedCommission"));assertEquals(money(3000),own.get().get("estimatedCommission"));
        var work=CommissionMonthlyWorkbench.load(service,currentMonth(),null);
        var batch=service.prepareMonthlySubmission(service.object(worksheetSubmission(work).get("payload")));
        assertEquals(money(1000),side(batch,"development"));approve(batch);
        assertTrue(reviewRows(today()).stream().noneMatch(r->"development".equals(r.get("side"))));
        assertTrue(service.calculate(today(),0).lines().isEmpty());
        pay(statement,5000);publishDue();
        var next=service.object(worksheetSubmission(CommissionMonthlyWorkbench.load(service,currentMonth(),null)).get("payload"));
        next.put("batchId",0);
        assertEquals(money(1000),side(service.prepareMonthlySubmission(next),"development"));
    }

    @Test void financialAdjustmentAndPublicationHaveSeparatePermissions(){
        accountedCustomerBill("gross_margin",2000);
        var item=reviewRows(today()).get(0);
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(99604,'提成财务','commission_review_test','1')");
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,99604)",user);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(99604,341410)");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(99604,341410,'adjust')");
        AuthContext.set(new AuthContext.CurrentUser(user,"finance"));
        var first=reviewCommand(today(),List.of(item));
        assertEquals(403,assertThrows(ApiException.class,()->service.saveReviews(first,true)).code());
        item.put("reviewEstimated",3000);
        service.saveReviews(first,false);
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=99604");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(99604,341410,'publish')");
        var draft=reviewRows(today()).get(0);
        assertEquals("draft",draft.get("reviewStatus"));
        var command=reviewCommand(today(),List.of(draft));
        draft.put("reviewEstimated",3001);
        assertEquals(403,assertThrows(ApiException.class,()->service.saveReviews(command,true)).code());
        draft.put("reviewEstimated",3000);
        assertEquals(1,service.saveReviews(command,true).get("count"));
        assertEquals("published",reviewRows(today()).get(0).get("reviewStatus"));
    }
    @Test void bulkReviewsValidateEveryChangeBeforeWriting(){
        accountedCustomerBill("gross_margin",2000);
        var rows=reviewRows(today());assertTrue(rows.size()>1);
        rows.get(1).put("reviewReceived",1);
        assertThrows(ApiException.class,()->service.saveReviews(reviewCommand(today(),rows),true));
        assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_review WHERE tenant_id=1"));
    }

    @Test void missingPeopleExposeLinkedSalesAndPmAsUnconfirmedWithoutFinancialWrites(){
        long statement=accountedCustomerBill("gross_margin",2000);
        jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",user,customer);jdbc.update("UPDATE oa_delivery_project SET manager_user_id=? WHERE id=?",user,project);
        var stored=service.one("SELECT id,snapshot_json FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",project);var snapshot=service.object(stored.get("snapshotJson"));snapshot.put("participants",List.of());jdbc.update("UPDATE oa_commission_plan SET snapshot_json=? WHERE id=?",service.json(snapshot),stored.get("id"));
        var view=CommissionMonthlyWorkbench.load(service,YearMonth.from(today()).toString(),null);
        var people=service.list(view.get("progress")).stream().filter(r->number(r.get("statementId"))==statement).toList();assertEquals(2,people.size());
        assertTrue(people.stream().allMatch(r->number(r.get("userId"))==user&&r.get("availableAmount")==null&&"pending".equals(r.get("reviewStatus"))));
        assertTrue(service.list(view.get("pending")).stream().anyMatch(r->number(r.get("statementId"))==statement&&"plan".equals(r.get("kind"))));
        assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_statement_basis WHERE statement_id=?",statement));assertEquals(List.of(),service.object(service.one("SELECT snapshot_json FROM oa_commission_plan WHERE id=?",stored.get("id")).get("snapshotJson")).get("participants"));
        var empty=service.generate(0,Map.of("period",YearMonth.from(today()).toString(),"cutoffDate",today().toString(),"allowEmpty",true));service.fresh(number(empty.get("id")));
    }
    @Test void savingAnUnsubmittedEmployeeCreatesOnlyAnEditableDraftAndMapsItsBillSource(){
        long statement=accountedCustomerBill("gross_margin",2000);pay(statement,10000);publishDue();
        var preview=CommissionMonthlyWorkbench.load(service,YearMonth.from(today()).toString(),null);
        long requests=service.count("SELECT COUNT(*) FROM oa_workflow_request"),instances=service.count("SELECT COUNT(*) FROM oa_process_instance");
        var saved=service.saveMonthlyEmployeeDraft(Map.of("period",preview.get("period"),"cutoffDate",preview.get("cutoffDate"),"previewSignature",preview.get("previewSignature"),"userId",user,"amount",4000,"allocations",List.of(Map.of("attributionId",-statement,"deltaAmount",175),Map.of("attributionId",0,"deltaAmount",0))));
        assertEquals("draft",saved.get("status"));assertEquals(new BigDecimal("4000.00"),employeeAmount(saved));service.fresh(number(saved.get("id")));
        assertEquals(requests,service.count("SELECT COUNT(*) FROM oa_workflow_request"));assertEquals(instances,service.count("SELECT COUNT(*) FROM oa_process_instance"));
        var changed=service.adjustEmployee(number(saved.get("id")),Map.of("revision",saved.get("revision"),"userId",user,"amount",4100));assertEquals("draft",changed.get("status"));assertEquals(new BigDecimal("4100.00"),employeeAmount(changed));
        approve(changed);assertThrows(ApiException.class,()->service.adjustEmployee(number(saved.get("id")),Map.of("revision",service.detail(number(saved.get("id"))).get("revision"),"userId",user,"amount",4200)));
    }
    Map<String,Object> finalAmountsCommand(Map<String,Object> view,long source,Object amount){
        var body=new LinkedHashMap<String,Object>();var batch=view.get("batch") instanceof Map<?,?>?service.object(view.get("batch")):Map.<String,Object>of();
        body.put("batchId",batch.getOrDefault("id",0));body.put("revision",batch.get("revision"));body.put("period",view.get("period"));body.put("cutoffDate",view.get("cutoffDate"));body.put("editSignature",view.get("editSignature"));body.put("userId",user);body.put("sourceAmounts",List.of(Map.of("attributionId",source,"amount",amount)));return body;
    }
    @Test void emptySavedDraftCanSaveTheDisplayedFinalAmountWithoutRecalculationOrAnExplanation(){
        var empty=service.generate(0,Map.of("period",YearMonth.from(today()).toString(),"cutoffDate",today().toString(),"allowEmpty",true));long id=number(empty.get("id"));
        long statement=accountedCustomerBill("gross_margin",0,false);pay(statement,10000);publishDue();var preview=CommissionMonthlyWorkbench.load(service,YearMonth.from(today()).toString(),null);
        assertTrue(service.list(service.object(preview.get("batch")).get("lines")).isEmpty());assertFalse(service.list(preview.get("previewLines")).isEmpty());
        long requests=service.count("SELECT COUNT(*) FROM oa_workflow_request"),instances=service.count("SELECT COUNT(*) FROM oa_process_instance");
        var saved=service.saveMonthlyEmployeeAmounts(finalAmountsCommand(preview,-statement,4000));assertEquals(id,number(saved.get("id")));assertEquals(new BigDecimal("4000.00"),employeeAmount(saved));service.fresh(id);
        assertEquals("",jdbc.queryForObject("SELECT reason FROM oa_commission_adjustment WHERE batch_id=? AND user_id=?",String.class,id,user));
        assertEquals(requests,service.count("SELECT COUNT(*) FROM oa_workflow_request"));assertEquals(instances,service.count("SELECT COUNT(*) FROM oa_process_instance"));
        var bill=finance.monthlyStatementDetail(statement);finance.accountMonthlyStatement(statement,Map.of("revision",bill.get("revision"),"accountingBasisAmount",10000,"directCostAmount",3000,"accountingTaxAmount",500));
        publishDue();preview=CommissionMonthlyWorkbench.load(service,YearMonth.from(today()).toString(),null);
        assertEquals(new BigDecimal("4000.00"),money(service.list(preview.get("previewLines")).stream().filter(l->number(l.get("userId"))==user).map(l->decimal(l.get("amount"))).reduce(BigDecimal.ZERO,BigDecimal::add)));
        long source=number(service.one("SELECT attribution_id FROM oa_commission_statement_basis WHERE statement_id=?",statement).get("attributionId"));
        saved=service.saveMonthlyEmployeeAmounts(finalAmountsCommand(preview,source,4100));assertEquals(new BigDecimal("4100.00"),employeeAmount(saved));service.fresh(id);
        var regenerated=service.generate(id,Map.of("revision",saved.get("revision"),"period",YearMonth.from(today()).toString(),"cutoffDate",today().toString()));assertEquals(new BigDecimal("4100.00"),employeeAmount(regenerated));service.fresh(id);
        approve(regenerated);var approved=CommissionMonthlyWorkbench.load(service,YearMonth.from(today()).toString(),null);var locked=finalAmountsCommand(approved,source,4200);assertThrows(ApiException.class,()->service.saveMonthlyEmployeeAmounts(locked));
    }
    @Test void directAmountsCreateOneDraftSupportZeroAndRejectStaleOrForgedSourcesWithoutWrites(){
        long statement=accountedCustomerBill("gross_margin",0,false);pay(statement,10000);publishDue();var view=CommissionMonthlyWorkbench.load(service,YearMonth.from(today()).toString(),null);
        var bad=finalAmountsCommand(view,-999999,4000);assertThrows(ApiException.class,()->service.saveMonthlyEmployeeAmounts(bad));assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_batch"));
        var stale=finalAmountsCommand(view,-statement,4000);stale.put("editSignature","stale-preview");assertThrows(ApiException.class,()->service.saveMonthlyEmployeeAmounts(stale));assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_batch"));
        var saved=service.saveMonthlyEmployeeAmounts(finalAmountsCommand(view,-statement,0));assertEquals(new BigDecimal("0.00"),employeeAmount(saved));service.fresh(number(saved.get("id")));
        assertEquals(1,service.count("SELECT COUNT(*) FROM oa_commission_batch"));
        var old=finalAmountsCommand(CommissionMonthlyWorkbench.load(service,YearMonth.from(today()).toString(),null),number(service.one("SELECT attribution_id FROM oa_commission_statement_basis WHERE statement_id=?",statement).get("attributionId")),500);
        jdbc.update("UPDATE oa_commission_batch SET revision=revision+1 WHERE id=?",saved.get("id"));assertThrows(ApiException.class,()->service.saveMonthlyEmployeeAmounts(old));
        AuthContext.set(new AuthContext.CurrentUser(user,"no-finance-permission"));assertEquals(403,assertThrows(ApiException.class,()->service.saveMonthlyEmployeeAmounts(old)).code());
    }
    @Test void directProjectAmountsAreSummedAndPayrollUsesTheApprovedFinalTotal(){
        long first=accountedCustomerBill("service_fee",2000,false);pay(first,10000);publishDue();project=newProject("另一个核对项目");long second=accountedCustomerBill("service_fee",1000,false);pay(second,10000);publishDue();
        var view=CommissionMonthlyWorkbench.load(service,YearMonth.from(today()).toString(),null);var body=finalAmountsCommand(view,-first,400);
        body.put("sourceAmounts",List.of(Map.of("attributionId",-first,"amount",400),Map.of("attributionId",-second,"amount",600)));
        var saved=service.saveMonthlyEmployeeAmounts(body);assertEquals(new BigDecimal("1000.00"),employeeAmount(saved));service.fresh(number(saved.get("id")));approve(saved);
        long payrollId=regularPayrollDraft();assertEquals(new BigDecimal("1000.00"),jdbc.queryForObject("SELECT commission FROM oa_hr_payroll_item WHERE payroll_id=? AND user_id=?",BigDecimal.class,payrollId,user));
    }
    String currentMonth(){return YearMonth.from(today()).toString();}
    Map<String,Object> worksheetSubmission(Map<String,Object> view){
        var draft=view.get("batch") instanceof Map<?,?>?service.object(view.get("batch")):Map.<String,Object>of();var payload=new LinkedHashMap<String,Object>();
        payload.put("batchId",draft.getOrDefault("id",0));payload.put("revision",draft.get("revision"));payload.put("period",view.get("period"));payload.put("cutoffDate",view.get("cutoffDate"));payload.put("editSignature",view.get("editSignature"));payload.put("monthlyWorksheet",true);
        return Map.of("moduleId",CommissionService.MODULE,"actionCode","submit","payload",payload,"submissionKey","monthly_"+UUID.randomUUID());
    }
    @Test void monthlyRecalculationReplacesAnOldCutoffAndRepeatingItDoesNotCreateAnotherVersion(){
        var empty=service.generate(0,Map.of("period",currentMonth(),"cutoffDate",today().toString(),"allowEmpty",true));long id=number(empty.get("id"));
        jdbc.update("UPDATE oa_commission_batch SET cutoff_date=? WHERE id=?",today().minusDays(1),id);pay(accountedCustomerBill("gross_margin",0,false),10000);publishDue();
        var recalculated=service.recalculateMonthly(Map.of("batchId",id,"period",currentMonth(),"cutoffDate",today().minusDays(1).toString()));
        assertEquals(today(),day(recalculated.get("cutoffDate")));assertEquals(new BigDecimal("3825.00"),employeeAmount(recalculated));assertEquals(false,recalculated.get("unchanged"));service.fresh(id);
        long history=service.count("SELECT COUNT(*) FROM oa_commission_history WHERE entity_type='batch' AND entity_id=?",id);
        var repeated=service.recalculateMonthly(Map.of("batchId",id,"period",currentMonth()));assertEquals(true,repeated.get("unchanged"));assertEquals(recalculated.get("revision"),repeated.get("revision"));
        assertEquals(1,service.count("SELECT COUNT(*) FROM oa_commission_batch"));assertEquals(history,service.count("SELECT COUNT(*) FROM oa_commission_history WHERE entity_type='batch' AND entity_id=?",id));
    }
    @Test void monthlyRecalculationWithNoDataIsInformationalAndUnmodifiedAmountsFollowNewRules(){
        assertEquals(true,service.recalculateMonthly(Map.of("period",currentMonth())).get("empty"));assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_batch"));
        long statement=accountedCustomerBill("service_fee",2000,false);pay(statement,10000);publishDue();var view=CommissionMonthlyWorkbench.load(service,currentMonth(),null);
        var saved=service.saveMonthlyEmployeeAmounts(finalAmountsCommand(view,-statement,1020));long id=number(saved.get("id"));
        assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_adjustment WHERE batch_id=?",id));
        var bill=finance.monthlyStatementDetail(statement);finance.accountMonthlyStatement(statement,Map.of("revision",bill.get("revision"),"accountingBasisAmount",10000,"directCostAmount",2000,"accountingTaxAmount",500,"commissionBasis","service_fee","serviceFeeAmount",3000));
        publishDue();var recalculated=service.recalculateMonthly(Map.of("batchId",id,"period",currentMonth()));assertEquals(new BigDecimal("1530.00"),employeeAmount(recalculated));
        view=CommissionMonthlyWorkbench.load(service,currentMonth(),null);long source=number(service.one("SELECT attribution_id FROM oa_commission_statement_basis WHERE statement_id=?",statement).get("attributionId"));
        service.saveMonthlyEmployeeAmounts(finalAmountsCommand(view,source,1600));
        bill=finance.monthlyStatementDetail(statement);finance.accountMonthlyStatement(statement,Map.of("revision",bill.get("revision"),"accountingBasisAmount",10000,"directCostAmount",2000,"accountingTaxAmount",500,"commissionBasis","service_fee","serviceFeeAmount",4000));
        publishDue();assertEquals(new BigDecimal("1600.00"),employeeAmount(service.recalculateMonthly(Map.of("batchId",id,"period",currentMonth()))));service.fresh(id);
    }
    long bulkEmployee(String name){String login="BULK-"+UUID.randomUUID();jdbc.update("INSERT INTO sys_user(tenant_id,dept_id,user_name,nick_name,password,status,del_flag) SELECT 1,dept_id,?,? ,password,'0','0' FROM sys_user WHERE user_id=1",login,name);long id=jdbc.queryForObject("SELECT user_id FROM sys_user WHERE user_name=?",Long.class,login);employees.ensure(id);return id;}
    @Test void bulkFinalAmountsValidateAllPeopleBeforeSavingAndLeaveUnselectedPeopleUnchanged(){
        long second=bulkEmployee("批量核对乙"),third=bulkEmployee("未勾选丙"),statement=accountedCustomerBill("gross_margin",0,false);pay(statement,10000);publishDue();
        var planRow=service.one("SELECT id,snapshot_json FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",project);var snapshot=service.object(planRow.get("snapshotJson"));
        var participants=new ArrayList<Map<String,Object>>();for(var person:service.list(snapshot.get("participants"))){var copy=new LinkedHashMap<>(person);if("commercial".equals(copy.get("side"))){copy.put("userId",second);copy.put("name","批量核对乙");}if("backoffice".equals(copy.get("side"))){copy.put("userId",third);copy.put("name","未勾选丙");}participants.add(copy);}snapshot.put("participants",participants);jdbc.update("UPDATE oa_commission_plan SET snapshot_json=? WHERE id=?",service.json(snapshot),planRow.get("id"));
        publishDue();var view=CommissionMonthlyWorkbench.load(service,currentMonth(),null);var body=finalAmountsCommand(view,-statement,3400);body.remove("userId");body.remove("sourceAmounts");
        body.put("employees",List.of(Map.of("userId",user,"sourceAmounts",List.of(Map.of("attributionId",-statement,"amount",3400))),Map.of("userId",second,"sourceAmounts",List.of(Map.of("attributionId",-99999,"amount",400)))));
        assertTrue(assertThrows(ApiException.class,()->service.saveMonthlyEmployeeAmountsBatch(body)).getMessage().contains("批量核对乙"));assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_batch"));assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_statement_basis WHERE statement_id=?",statement));
        body.put("employees",List.of(Map.of("userId",user,"sourceAmounts",List.of(Map.of("attributionId",-statement,"amount",3400))),Map.of("userId",second,"sourceAmounts",List.of(Map.of("attributionId",-statement,"amount",400)))));
        var saved=service.saveMonthlyEmployeeAmountsBatch(body);assertEquals(new BigDecimal("3400.00"),employeeAmount(saved));assertEquals(3,service.list(saved.get("employees")).size());
        assertEquals(new BigDecimal("400.00"),money(service.list(saved.get("employees")).stream().filter(r->number(r.get("userId"))==second).findFirst().orElseThrow().get("amount")));
        assertEquals(new BigDecimal("75.00"),money(service.list(saved.get("employees")).stream().filter(r->number(r.get("userId"))==third).findFirst().orElseThrow().get("amount")));
        assertEquals(1,service.count("SELECT COUNT(*) FROM oa_commission_batch"));assertEquals(1,service.count("SELECT COUNT(*) FROM oa_commission_statement_basis WHERE statement_id=?",statement));service.fresh(number(saved.get("id")));
    }
    @Test void worksheetSubmissionRejectsUnseenChangesAndUsesThePublishedFlowAfterSavingTheCurrentPreview(){
        var empty=service.generate(0,Map.of("period",currentMonth(),"cutoffDate",today().toString(),"allowEmpty",true));long id=number(empty.get("id")),statement=accountedCustomerBill("gross_margin",0,false);pay(statement,10000);publishDue();
        jdbc.update("UPDATE oa_commission_batch SET cutoff_date=? WHERE id=?",today().minusDays(1),id);
        jdbc.update("INSERT INTO sys_role(role_id,tenant_id,role_name,role_key,data_scope,status,del_flag) VALUES(99631,1,'月度审批测试','monthly_workbook_reviewer','1','0','0')");jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,99631)",user);
        var design=Map.of("nodes",List.of(Map.of("id","start","type","start","name","提交"),Map.of("id","approve","type","approval","name","财务核对审批","approver","monthly_workbook_reviewer"),Map.of("id","end","type","end","name","结束")),"edges",List.of(Map.of("source","start","target","approve"),Map.of("source","approve","target","end")));
        String definition=service.json(design);jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('monthly-workbook-flow',1,1,341410,'已配置月度提成流程',?,'published')",definition);
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341410 AND action_code='submit'");monthlyBindings.saveBinding(1,341410,"submit","monthly-workbook-flow",true,"test");
        var oldView=CommissionMonthlyWorkbench.load(service,currentMonth(),null);var staleCommand=worksheetSubmission(oldView);var bill=finance.monthlyStatementDetail(statement);
        finance.accountMonthlyStatement(statement,Map.of("revision",bill.get("revision"),"accountingBasisAmount",10000,"directCostAmount",3000,"accountingTaxAmount",500));
        long requests=service.count("SELECT COUNT(*) FROM oa_workflow_request"),instances=service.count("SELECT COUNT(*) FROM oa_process_instance");
        assertEquals(409,assertThrows(ApiException.class,()->monthlyWorkflows.execute(staleCommand)).code());assertTrue(service.list(service.detail(id).get("lines")).isEmpty());assertEquals(requests,service.count("SELECT COUNT(*) FROM oa_workflow_request"));assertEquals(instances,service.count("SELECT COUNT(*) FROM oa_process_instance"));
        publishDue();var command=worksheetSubmission(CommissionMonthlyWorkbench.load(service,currentMonth(),null));var submitted=monthlyWorkflows.execute(command);assertEquals("pendingApproval",submitted.get("status"));
        var stored=service.detail(id);assertEquals("approving",stored.get("status"));assertEquals(today(),day(stored.get("cutoffDate")));assertEquals(new BigDecimal("3315.00"),employeeAmount(stored));
        assertEquals(definition,jdbc.queryForObject("SELECT process_data FROM oa_process_design WHERE id='monthly-workbook-flow'",String.class));
        var repeated=monthlyWorkflows.execute(command);assertEquals(number(submitted.get("requestId")),number(repeated.get("requestId")));assertEquals(requests+1,service.count("SELECT COUNT(*) FROM oa_workflow_request"));
    }
    @Test void worksheetSubmissionWithUnconfirmedFinancialDataCreatesNeitherADraftNorAnApproval(){
        long statement=accountedCustomerBill("gross_margin",0,false);jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET settlement_details_json='{\"manualEntry\":true,\"accountingConfirmed\":false}' WHERE id=?",statement);
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=0 WHERE module_id=341410 AND action_code='submit'");
        var command=worksheetSubmission(CommissionMonthlyWorkbench.load(service,currentMonth(),null));long requests=service.count("SELECT COUNT(*) FROM oa_workflow_request");
        assertThrows(ApiException.class,()->monthlyWorkflows.execute(command));assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_batch"));assertEquals(requests,service.count("SELECT COUNT(*) FROM oa_workflow_request"));
    }
    @Test void staleDraftRequiresPublishedReviewBeforeManualAdjustmentAndRecalculationBeforeApproval(){
        long statement=accountedCustomerBill("gross_margin",2000);pay(statement,10000);publishDue();var batch=generate();long batchId=number(batch.get("id"));
        var billRow=finance.monthlyStatementDetail(statement);finance.accountMonthlyStatement(statement,Map.of("revision",billRow.get("revision"),"accountingBasisAmount",10000,"invoicedAmount",10000,"directCostAmount",3000,"accountingTaxAmount",500,"commissionBasis","gross_margin"));
        assertThrows(ApiException.class,()->service.adjustEmployee(batchId,Map.of("revision",batch.get("revision"),"userId",user,"amount",4000)));
        publishDue();
        var edited=service.adjustEmployee(batchId,Map.of("revision",batch.get("revision"),"userId",user,"amount",4000));assertEquals("draft",edited.get("status"));assertEquals(new BigDecimal("4000.00"),employeeAmount(edited));
        assertEquals(true,CommissionMonthlyWorkbench.load(service,YearMonth.from(today()).toString(),null).get("needsRecalculation"));assertThrows(ApiException.class,()->approve(edited));
        var recalculated=service.generate(batchId,Map.of("revision",edited.get("revision"),"period",YearMonth.from(today()).toString(),"cutoffDate",today().toString()));
        assertEquals(new BigDecimal("3490.00"),employeeAmount(recalculated));service.fresh(batchId);
        var finalDraft=service.adjustEmployee(batchId,Map.of("revision",recalculated.get("revision"),"userId",user,"amount",4000));approve(finalDraft);assertEquals("approved",service.detail(batchId).get("status"));
    }
    @Test void changedPreviewAndMissingPermissionsCannotCreateAnEmployeeDraft(){
        long statement=accountedCustomerBill("gross_margin",2000);pay(statement,10000);publishDue();var preview=CommissionMonthlyWorkbench.load(service,YearMonth.from(today()).toString(),null);
        var billRow=finance.monthlyStatementDetail(statement);finance.accountMonthlyStatement(statement,Map.of("revision",billRow.get("revision"),"accountingBasisAmount",10000,"invoicedAmount",10000,"directCostAmount",3000,"accountingTaxAmount",500));
        var body=Map.<String,Object>of("period",preview.get("period"),"cutoffDate",preview.get("cutoffDate"),"previewSignature",preview.get("previewSignature"),"userId",user,"amount",4000);
        assertEquals(409,assertThrows(ApiException.class,()->service.saveMonthlyEmployeeDraft(body)).code());assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_batch WHERE tenant_id=1"));
        AuthContext.set(new AuthContext.CurrentUser(user,"ordinary-user"));assertEquals(403,assertThrows(ApiException.class,()->service.saveMonthlyEmployeeDraft(body)).code());
    }
    @Test void unapprovedCustomerBillsDoNotCreateCommissionSourcesAndApprovingCommissionLocksAccounting(){
        long statement=accountedCustomerBill("gross_margin",2000);pay(statement,10000);publishDue();
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET status='draft' WHERE id=?",statement);
        assertTrue(CustomerStatementCommission.sources(service,today()).stream().noneMatch(r->number(r.get("statementId"))==statement));
        assertThrows(ApiException.class,this::generate);
        assertEquals(0,service.count("SELECT COUNT(*) FROM oa_commission_statement_basis WHERE statement_id=?",statement));
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET status='active' WHERE id=?",statement);
        var batch=generate();jdbc.update("UPDATE oa_commission_batch SET status='approving' WHERE id=?",batch.get("id"));
        var revision=service.one("SELECT revision FROM oa_crm_contract_monthly_settlement WHERE id=?",statement).get("revision");
        assertEquals(409,assertThrows(ApiException.class,()->finance.accountMonthlyStatement(statement,Map.of("revision",revision,"invoicedAmount",10000,"accountingBasisAmount",10000,"directCostAmount",3000))).code());
    }
    @Test void simplificationMigrationUpgradesOnlyUnaccountedPlansAndIsIdempotent(){
        service.saveDepartmentPlan("project",project,plan("transfer_monthly"));long bill=bill(project,10000,month);service.saveDepartmentBasis(bill,basisInput(bill));
        long frozenId=number(service.list(service.departmentPlan("project",project).get("plans")).get(0).get("id"));
        String frozen=jdbc.queryForObject("SELECT snapshot_json FROM oa_commission_plan WHERE id=?",String.class,frozenId);
        String frozenBasis=jdbc.queryForObject("SELECT plan_json FROM oa_commission_statement_basis WHERE statement_id=?",String.class,bill);
        long pending=newProject("尚未核定");service.saveDepartmentPlan("project",pending,plan("transfer_monthly"));
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='department_commission_four_rates_v2'");fourRatesMigration.run(null);
        assertTrue(DepartmentCommissionCalculator.simple(service.object(dictionary.snapshot("transfer_monthly").get("config"))));
        assertEquals(frozen,jdbc.queryForObject("SELECT snapshot_json FROM oa_commission_plan WHERE id=?",String.class,frozenId));assertEquals(frozenBasis,jdbc.queryForObject("SELECT plan_json FROM oa_commission_statement_basis WHERE statement_id=?",String.class,bill));
        var changed=service.list(service.departmentPlan("project",pending).get("plans")).get(0);var changedSnapshot=service.object(changed.get("plan"));
        assertTrue(DepartmentCommissionCalculator.simple(service.object(service.object(changedSnapshot.get("rule")).get("config"))));assertEquals(4,service.list(changedSnapshot.get("participants")).size());
        int revision=jdbc.queryForObject("SELECT revision FROM oa_commission_dictionary WHERE rule_code='transfer_monthly'",Integer.class);fourRatesMigration.run(null);assertEquals(revision,jdbc.queryForObject("SELECT revision FROM oa_commission_dictionary WHERE rule_code='transfer_monthly'",Integer.class));
    }
    long regularPayrollDraft(){
        String period=today().toString().substring(0,7);String effective=today().withDayOfMonth(1).minusMonths(1).toString();var profile=new LinkedHashMap<String,Object>(employees.detail(user));profile.put("entryDate",effective);employees.save(user,profile);
        var salary=employees.salary(user,Map.of("effectiveDate",effective,"payType","monthly","baseAmount",6000,"allowance",0,"reason","部门提成测试"));jdbc.update("UPDATE oa_hr_salary SET status='confirmed' WHERE id=?",salary.get("id"));
        var monthly=new LinkedHashMap<String,Object>();monthly.put("employeeNo",employees.detail(user).get("employeeNo"));for(String f:List.of("requiredDays","actualDays","personalLeaveHours","sickLeaveHours","paidLeaveHours","absentDays","overtimeHours","lateCount","earlyCount","missingCount"))monthly.put(f,0);monthly.put("requiredDays",22);monthly.put("actualDays",22);
        var draft=attendance.save(Map.of("period",period,"kind","monthly","fileName","提成测试.xlsx","fileContent",Base64.getEncoder().encodeToString("attendance".getBytes()),"rows",List.of(monthly)));long attendanceId=number(draft.get("id"));attendance.confirm(attendanceId,Map.of("revision",draft.get("revision")));
        int version=jdbc.queryForObject("SELECT COALESCE(MAX(version_no),0) FROM oa_hr_payroll_rule WHERE tenant_id=1",Integer.class);payrollRules.save(Map.of("name","部门提成测试","effectiveMonth",period,"rules",Map.of("hoursPerDay",8,"personalPaidRate",0,"sickPaidRate",0.5,"absencePaidRate",0,"overtimeMultiplier",1.5,"latePenalty",0,"earlyPenalty",0),"reason","集成测试","baseVersion",version));return number(payroll.generate(Map.of("period",period,"attendanceId",attendanceId)).get("id"));
    }
}
