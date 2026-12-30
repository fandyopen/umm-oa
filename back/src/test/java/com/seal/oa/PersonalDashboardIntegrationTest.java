package com.seal.oa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.oa.PersonalDashboardMigration;
import com.seal.oa.oa.PersonalDashboardService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:personal_dashboard;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@Transactional
class PersonalDashboardIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired PersonalDashboardService service;
    @Autowired com.seal.oa.commission.CommissionService commissions;
    @Autowired PersonalDashboardMigration migration;
    @Autowired com.seal.oa.oa.RecruitmentDashboardMigration recruitmentMigration;
    @Autowired ObjectMapper json;
    long customer,contract,p1,p2;
    final long sales=998601,manager=998602,handler=998603,outsider=998604;
    @BeforeEach void prepare() throws Exception {
        for(long user:List.of(sales,manager,handler,outsider)) {
            jdbc.update("INSERT INTO sys_user(user_id,user_name,nick_name,password,dept_id,tenant_id,status,del_flag) SELECT ?,?, ?,password,dept_id,1,'0','0' FROM sys_user WHERE user_id=1",user,"board-"+user,"看板测试"+user);
            jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(?,?,?,'1')",user,"看板测试角色"+user,"board_"+user);
            jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",user,user);
            for(long module:List.of(341207L,341804L))jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,?)",user,module);
        }
        for(long user:List.of(sales,manager,handler,outsider))for(long module:List.of(341207L,341804L))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,?,'view_business')",user,module);
        grantProfit(sales);grantProfit(manager);grantProfit(handler);
        jdbc.update("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('看板客户',?,'0','0')",sales);customer=max("oa_merchant");
        contract=contract(customer,"BOARD-CONTRACT","monthly",Map.of("billingMode","monthly","amount",100000,"serviceType","full_risk_transfer","serviceConfig",Map.of("recruitmentRequired",false),"feeTerms",List.of()));
        p1=project(contract,"BOARD-P1",manager);p2=project(contract,"BOARD-P2",outsider);
        jdbc.update("INSERT INTO oa_delivery_project_member(project_id,user_id,member_role) VALUES(?,?,'owner')",p1,manager);
        bill(p1,"month-p1", "2026-10",5167,5100,"active",true);bill(p2,"month-p2","2026-10",2000,1500,"active",true);
        receipt("month-p1",3000,"2026-10-10");receipt("month-p1",-100,"2026-10-12");receipt("month-p1",1000,"2026-11-02");receipt("month-p2",2000,"2026-10-10");
        jdbc.update("INSERT INTO oa_project_service_form(project_id,service_month,settlement_template,contract_version,details_json,status,handler_user_id,create_by) VALUES(?,'2026-10','unit_price_quantity',1,'{}','active',?,?)",p1,handler,manager);
        login(sales);
    }
    void login(long user){AuthContext.set(new AuthContext.CurrentUser(user,"board-"+user));}
    void grantProfit(long user){for(long module:List.of(341207L,341804L))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,?,'view_profit')",user,module);}
    @AfterEach void clear(){AuthContext.clear();}
    long max(String table){return jdbc.queryForObject("SELECT MAX(id) FROM "+table,Long.class);}
    long contract(long customer,String code,String mode,Map<String,Object> snapshot) throws Exception {jdbc.update("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,status,effective_version,billing_mode,start_date,end_date,terms_json) VALUES(?,?,?,'full_risk_transfer','active',1,?,'2026-01-01','2027-12-31','[]')",customer,code,code,mode);long id=max("oa_crm_contract");jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id,signed_date) VALUES(?,1,?,'active',1,1,'2026-10-01')",id,json.writeValueAsString(snapshot));return id;}
    long project(long contract,String code,long owner){jdbc.update("INSERT INTO oa_delivery_project(customer_id,contract_id,code,name,manager_user_id,target_date,status,create_by) VALUES(?,?,?,?,?,'2027-12-31','active',1)",customer,contract,code,code,owner);return max("oa_delivery_project");}
    void bill(long project,String term,String month,int amount,int cost,String status,boolean reviewed) throws Exception {jdbc.update("INSERT INTO oa_crm_contract_monthly_settlement(contract_id,project_id,term_key,settlement_template,settlement_details_json,service_month,amount,due_date,service_fee_amount,direct_cost_amount,gross_margin,status) VALUES(?,?,?,'unit_price_quantity',?,?,?,'2026-10-20',167,?,?,?)",contract,project,term,json.writeValueAsString(Map.of("financePayrollVersion",reviewed?1:0,"companyBearsIncomeTax",true,"payrollRows",List.of(Map.of("name","不得泄露的个人姓名","phone","13911112222","grossPay",5000,"incomeTax",100)))),month,amount,cost,amount-cost,status);}
    void receipt(String term,int amount,String date){jdbc.update("INSERT INTO oa_crm_contract_receipt(contract_id,term_key,amount,receipt_date) VALUES(?,?,?,?)",contract,term,amount,date);}
    @SuppressWarnings("unchecked") Map<String,Object> summary(Map<String,Object> response){return (Map<String,Object>)response.get("summary");}
    @SuppressWarnings("unchecked") List<Map<String,Object>> list(Map<String,Object> response,String key){return (List<Map<String,Object>>)response.get(key);}
    void amount(Map<String,Object> row,String field,String expected){assertEquals(0,new BigDecimal(expected).compareTo(new BigDecimal(String.valueOf(row.get(field)))),field);}

    @Test void billCommissionsUseTheCorrectProjectAndServiceMonthAndRespectPermissions() throws Exception {
        departmentStaff();
        var rule=Map.of("name","销售提成","config",Map.of("engine","department_flat_v2","salesRate",30,"pmRate",0,"commercialRate",0,"backofficeRate",0));
        var plan=Map.of("rule",rule,"options",Map.of("cashPolicy","bill_confirmed"),"participants",List.of(Map.of("name","销售","side","development","userId",sales,"share",100)));
        jdbc.update("INSERT INTO oa_commission_plan(tenant_id,entity_type,entity_id,effective_month,rule_code,snapshot_json,create_by) VALUES(1,'project',?,'2026-10','transfer_monthly',?,1)",p2,json.writeValueAsString(plan));
        bill(p2,"next-month","2026-11",20000,5500,"active",true);
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET commissionable_amount=gross_margin,settlement_details_json=? WHERE project_id=?",json.writeValueAsString(Map.of("manualEntry",true,"accountingConfirmed",true,"accountingTaxAmount",0)),p2);
        receipt("next-month",5000,"2026-12-01");
        var unpublished=summary(service.dashboard(true,Map.of()));
        for(var detail:list(unpublished,"commissionDetails")){
            assertEquals(true,detail.get("pendingReview"));
            for(String field:List.of("commissionBase","rate","share","estimatedCommission","receivedCommission"))assertFalse(detail.containsKey(field));
        }
        login(1);
        for(String period:List.of("2026-11","2026-12")){
            var work=com.seal.oa.commission.CommissionMonthlyWorkbench.load(commissions,period,null);
            var items=list(work,"progress").stream().filter(r->"development".equals(r.get("side")) && r.containsKey("reviewStatus")).toList();
            assertFalse(items.isEmpty());
            commissions.saveReviews(Map.of("period",period,"cutoffDate",work.get("cutoffDate"),"items",items),true);
        }
        login(sales);
        var november=summary(service.dashboard(true,Map.of("startMonth","2026-11","endMonth","2026-11")));
        amount(november,"estimatedCommission","4350");amount(november,"receivedCommission","0");
        var summary=summary(service.dashboard(true,Map.of()));
        amount(summary,"estimatedCommission","3262.50");amount(summary,"receivedCommission","1237.50");
        assertEquals(2,list(summary,"commissionDetails").size());amount(service.detail(true,p1,Map.of()),"receivedCommission","0");
        login(1);
        var board=service.department(true,Map.of("userId",String.valueOf(sales)));
        amount(summary(board),"estimatedCommission","3262.50");amount(list(board,"people").get(0),"receivedCommission","1237.50");
        amount(service.departmentProject(true,sales,p2,Map.of()),"receivedCommission","1237.50");
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341207 AND action_code='view_profit'",sales);
        login(sales);
        var own=summary(service.dashboard(true,Map.of()));
        for(var detail:list(own,"commissionDetails")){assertFalse(detail.containsKey("commissionBase"));assertFalse(detail.containsKey("rate"));}
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341112)",sales);
        var hidden=service.department(true,Map.of());
        assertFalse(summary(hidden).containsKey("commissionDetails"));assertFalse(summary(hidden).containsKey("estimatedCommission"));
        assertFalse(list(hidden,"people").stream().anyMatch(m->m.containsKey("receivedCommission")));
    }
    @Test void salesSeesOwnCustomerProjectsDeduplicatesContractsAndUsesNetCashWithoutLeakingWages() throws Exception {
        var board=service.dashboard(true,Map.of());var s=summary(board);
        assertEquals(2,s.get("projectCount"));assertEquals(1,s.get("contractCount"));amount(s,"signedAmount","100000");amount(s,"settlementAmount","7167");amount(s,"netReceivedAmount","5900");amount(s,"refundedAmount","100");amount(s,"outstandingAmount","1267");amount(s,"grossMargin","567");
        var detail=service.detail(true,p1,Map.of());amount(detail,"grossMargin","67");amount(detail,"costAmount","5100");assertEquals(1,list(detail,"charges").size());assertEquals(3,list(list(detail,"charges").get(0),"events").size());
        assertFalse(json.writeValueAsString(board).contains("13911112222"));assertFalse(json.writeValueAsString(detail).contains("不得泄露"));
    }
    @Test void managerAndHandlerUseTheirOwnProjectBoundaryEvenWithAllDataRoleAndSpoofedUserId() {
        login(manager);var board=service.dashboard(false,Map.of("userId",String.valueOf(sales),"mine","false"));assertEquals(1,summary(board).get("projectCount"));assertEquals(List.of("项目负责人","交付负责人"),list(board,"rows").get(0).get("roles"));amount(summary(board),"settlementAmount","5167");assertThrows(ApiException.class,()->service.detail(false,p2,Map.of()));
        login(handler);assertEquals(1,summary(service.dashboard(false,Map.of())).get("projectCount"));
        AuthContext.set(new AuthContext.CurrentUser(1L,"13610316814"));assertEquals(0,summary(service.dashboard(false,Map.of())).get("projectCount"));
    }
    @Test void periodsUseServiceMonthAndActualReceiptMonthWhileBalancesUseCutoff() {
        var oct=summary(service.dashboard(true,Map.of("startMonth","2026-10","endMonth","2026-10")));amount(oct,"settlementAmount","7167");amount(oct,"netReceivedAmount","4900");amount(oct,"outstandingAmount","2267");
        var nov=summary(service.dashboard(true,Map.of("startMonth","2026-11","endMonth","2026-11")));amount(nov,"settlementAmount","0");amount(nov,"netReceivedAmount","1000");amount(nov,"outstandingAmount","1267");assertNull(nov.get("grossMargin"));
        assertThrows(ApiException.class,()->service.dashboard(true,Map.of("startMonth","2026-12","endMonth","2026-01")));assertThrows(ApiException.class,()->service.dashboard(true,Map.of("startMonth","2026-99")));
    }
    @Test void draftVoidedAndUnverifiedCostsNeverInflateProfitAndPageSummaryIsNotPaginated() throws Exception {
        bill(p1,"draft","2026-11",99999,0,"draft",true);bill(p1,"void","2026-12",88888,0,"void",true);bill(p1,"legacy","2026-09",1000,0,"active",false);
        var board=service.dashboard(true,Map.of("pageSize","1"));amount(summary(board),"settlementAmount","8167");amount(summary(board),"grossMargin","567");assertEquals(1,list(board,"rows").size());assertEquals(2,board.get("total"));assertEquals(1,summary(board).get("pendingCostCount"));
    }
    @Test void noProfitGrantRemovesFinancialCostsFromListSummaryAndNestedDetails() throws Exception {
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND action_code='view_profit'",manager);login(manager);
        var board=service.dashboard(false,Map.of());assertEquals(false,board.get("canViewProfit"));assertFalse(summary(board).containsKey("grossMargin"));assertFalse(list(board,"rows").get(0).containsKey("costAmount"));
        assertFalse(list(board,"rows").get(0).containsKey("projectNetProfit"));assertFalse(list(board,"rows").get(0).containsKey("netProfitCommissionAmount"));
        var detail=service.detail(false,p1,Map.of());String response=json.writeValueAsString(detail);assertFalse(response.contains("costAmount"));assertFalse(response.contains("grossMargin"));assertFalse(response.contains("5100"));
        jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id=341804",manager);assertThrows(ApiException.class,()->service.dashboard(false,Map.of()));
    }
    @Test void fixedContractWithSeveralProjectsIsNotDuplicatedAndCustomerWithoutProjectIsIncluded() throws Exception {
        long fixed=contract(customer,"BOARD-FIXED","fixed",Map.of("billingMode","fixed","amount",9000,"feeTerms",List.of(Map.of("key","sign","title","签约首款","amount",9000,"dueDate","2026-10-20"))));project(fixed,"FIXED-A",manager);project(fixed,"FIXED-B",outsider);
        var board=service.dashboard(true,Map.of());amount(summary(board),"settlementAmount","16167");assertEquals(1,list(board,"unassigned").size());amount(summary(board),"signedAmount","109000");
        login(manager);var own=service.dashboard(false,Map.of());amount(summary(own),"settlementAmount","5167");assertEquals(1,summary(own).get("unassignedCount"));assertTrue(list(own,"unassigned").isEmpty());
    }
    @Test void writeoffsReduceBalanceWithoutBecomingCashAndAdditionalCostDoesNotDoubleDeduct() {
        jdbc.update("INSERT INTO oa_finance_record(record_type,customer_id,contract_id,term_key,amount,business_date,status,create_token) VALUES('writeoff',?,?,'month-p1',267,'2026-10-20','confirmed','BOARD-WRITEOFF')",customer,contract);
        var s=summary(service.dashboard(true,Map.of()));amount(s,"outstandingAmount","1000");amount(s,"writeoffAmount","267");amount(s,"netReceivedAmount","5900");
    }
    @Test void menuInstallIsIdempotentAndDoesNotGrantExistingRolesProfitOrPageAccess() throws Exception {
        int previousGrants=jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module WHERE module_id IN (341207,341804) AND role_id NOT IN (998601,998602,998603,998604)",Integer.class);
        migration.run(null);assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM sys_module WHERE module_id IN (341207,341804)",Integer.class));assertEquals(previousGrants,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module WHERE module_id IN (341207,341804) AND role_id NOT IN (998601,998602,998603,998604)",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM sys_module_action WHERE module_id IN (341207,341804) AND action_code='view_profit'",Integer.class));
    }
    @Test void manualCashUsesConfirmedFactsOnlyAndDoesNotCountMirroredContractReceiptsTwice() {
        jdbc.update("INSERT INTO oa_finance_receivable(customer_id,title,amount,due_date,status) VALUES(?,'独立应收',1000,'2026-10-20','confirmed')",customer);long receivable=max("oa_finance_receivable");
        jdbc.update("INSERT INTO oa_finance_record(record_type,customer_id,receivable_id,amount,business_date,status,create_token) VALUES('receipt',?,?,800,'2026-10-10','confirmed','BOARD-MANUAL-IN')",customer,receivable);
        jdbc.update("INSERT INTO oa_finance_record(record_type,customer_id,receivable_id,amount,business_date,status,create_token) VALUES('refund',?,?,50,'2026-10-11','confirmed','BOARD-MANUAL-OUT')",customer,receivable);
        jdbc.update("INSERT INTO oa_finance_record(record_type,customer_id,contract_id,term_key,amount,business_date,status,create_token) VALUES('receipt',?,?,'month-p1',3000,'2026-10-10','confirmed','BOARD-MIRROR')",customer,contract);
        jdbc.update("INSERT INTO oa_finance_record(record_type,customer_id,receivable_id,amount,business_date,status,create_token) VALUES('receipt',?,?,999,'2026-10-10','approving','BOARD-PENDING')",customer,receivable);
        var board=service.dashboard(true,Map.of());amount(summary(board),"settlementAmount","8167");amount(summary(board),"netReceivedAmount","6650");amount(summary(board),"outstandingAmount","1517");assertEquals(1,list(board,"unassigned").size());
    }
    @Test void anOwnedCustomerAndContractWithoutProjectRemainDiscoverableByContractKeyword() throws Exception {
        jdbc.update("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('尚未建项目客户',?,'0','0')",sales);long next=max("oa_merchant");
        contract(next,"待建项目专属合同","monthly",Map.of("billingMode","monthly","amount",15000,"feeTerms",List.of()));
        var s=summary(service.dashboard(true,Map.of("keyword","专属合同")));assertEquals(1,s.get("customerCount"));assertEquals(1,s.get("contractCount"));assertEquals(0,s.get("projectCount"));amount(s,"signedAmount","15000");
    }
    @Test void jobParticipationIsByUserIdAndSeparateCostRecordsDoNotSilentlyDoubleCharge() {
        jdbc.update("INSERT INTO oa_recruit_job(customer_id,contract_id,owner_user_id,title,code,collaborators_json,status,create_by) VALUES(?,?,?,'测试岗位','BOARD-JOB',?,'active',1)",customer,contract,outsider,"["+manager+"]");long job=max("oa_recruit_job");
        jdbc.update("INSERT INTO oa_delivery_project_job(project_id,job_id) VALUES(?,?)",p1,job);
        jdbc.update("INSERT INTO oa_finance_record(record_type,customer_id,contract_id,job_id,amount,business_date,status,create_token,category) VALUES('cost',?,?,?,100,'2026-10-10','confirmed','BOARD-COST','公司费用')",customer,contract,job);
        var board=service.dashboard(true,Map.of());amount(summary(board),"grossMargin","500");var detail=service.detail(true,p1,Map.of());assertNull(detail.get("grossMargin"));assertEquals(1,list(detail,"costRecords").size());assertEquals("另有成本登记待核对",detail.get("costStatus"));
    }
    @Test void invoiceBasedAccountingUsesItsOwnMarginDenominatorAndBecomesPendingAfterInvoiceChange() throws Exception {
        var details=Map.of("manualEntry",true,"accountingVersion",2,"accountingConfirmed",true,"accountingBasisSource","invoice","accountingBasisAmount",2500,"accountingTaxAmount",100);
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET settlement_details_json=?,direct_cost_amount=2200,gross_margin=200 WHERE project_id=?",json.writeValueAsString(details),p1);
        jdbc.update("INSERT INTO oa_finance_record(record_type,customer_id,contract_id,term_key,amount,status,create_token) VALUES('invoice',?,?,'month-p1',2500,'confirmed','BOARD-INVOICE-V2')",customer,contract);
        var detail=service.detail(true,p1,Map.of());amount(detail,"grossMargin","200");amount(detail,"costAmount","2300");amount(detail,"grossMarginRate","8");
        jdbc.update("UPDATE oa_finance_record SET amount=2600 WHERE create_token='BOARD-INVOICE-V2'");
        var stale=service.detail(true,p1,Map.of());assertNull(stale.get("grossMargin"));assertEquals("成本待核对",stale.get("costStatus"));
    }

    @Test void anotherTenantCannotEnterEitherPerspectiveEvenWithTheSameResponsibleId() throws Exception {
        jdbc.update("INSERT INTO oa_merchant(tenant_id,name,owner_user_id,status,public_pool) VALUES(2,'其他租户',?,'0','0')",sales);long otherCustomer=max("oa_merchant");
        long otherContract=contract(otherCustomer,"BOARD-TENANT2","monthly",Map.of("billingMode","monthly","amount",900000,"feeTerms",List.of()));jdbc.update("UPDATE oa_crm_contract SET tenant_id=2 WHERE id=?",otherContract);
        jdbc.update("INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,code,name,manager_user_id,target_date,status,create_by) VALUES(2,?,?,'BOARD-OTHER','其他租户项目',?,'2027-12-31','active',1)",otherCustomer,otherContract,manager);
        var board=service.dashboard(true,Map.of());assertEquals(1,summary(board).get("customerCount"));amount(summary(board),"signedAmount","100000");login(manager);assertEquals(1,summary(service.dashboard(false,Map.of())).get("projectCount"));
    }
    @Test void unassignedContractCostsAreVisibleAsPendingWithoutDuplicatingOrExposingThemToOtherProjects() {
        jdbc.update("INSERT INTO oa_finance_record(record_type,customer_id,contract_id,amount,business_date,status,create_token,category) VALUES('cost',?,?,100,'2026-10-10','confirmed','BOARD-UNASSIGNED-COST','合同费用')",customer,contract);
        var board=service.dashboard(true,Map.of());assertEquals(1,summary(board).get("unassignedCostCount"));assertEquals(1,list(board,"pendingCosts").size());amount(summary(board),"grossMargin","567");
        var filtered=service.dashboard(true,Map.of("status","active"));assertEquals(0,summary(filtered).get("unassignedCostCount"));
        login(manager);assertTrue(list(service.dashboard(false,Map.of()),"pendingCosts").isEmpty());jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND action_code='view_profit'",sales);login(sales);assertTrue(list(service.dashboard(true,Map.of()),"pendingCosts").isEmpty());
    }

    void departmentStaff(){
        jdbc.update("UPDATE sys_user SET dept_id=326 WHERE user_id=?",sales);
        jdbc.update("UPDATE sys_user SET dept_id=330 WHERE user_id IN (?,?)",manager,handler);
    }
    @Autowired com.seal.oa.oa.SalesMonitorService monitor;
    @Autowired com.seal.oa.oa.CustomerAccessService customers;
    @Autowired com.seal.oa.oa.BusinessQueryController opportunities;
    @Autowired com.seal.oa.delivery.ProjectParticipationService participation;

    @Test void salesBoardFollowsConfiguredRootsAndCurrentOwnerAcrossReportsAndProjectAccess() {
        jdbc.update("INSERT INTO sys_dept(dept_id,parent_id,dept_name) VALUES (96101,0,'拓展部'),(96102,0,'线索业务部'),(96103,96101,'拓展部A组'),(96104,96103,'一队')");
        jdbc.update("UPDATE sys_config SET config_value='96101,96102,96103' WHERE config_key='sys.business.departments.1.customer'");
        jdbc.update("UPDATE sys_user SET dept_id=96104,nick_name='关泳' WHERE user_id=?",sales);
        jdbc.update("UPDATE sys_user SET dept_id=96102 WHERE user_id=?",handler);
        jdbc.update("UPDATE sys_user SET dept_id=325 WHERE user_id IN (?,?)",manager,outsider);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341112)",manager);
        login(manager);
        var parent=Map.of("deptId","96101");
        assertEquals(2, list(monitor.overview(Map.of()),"people").size());
        assertEquals(1, summary(monitor.overview(parent)).get("customers"));
        assertEquals(1, list(monitor.overview(parent),"people").size());
        assertEquals(1, customers.ownerOptions(manager,"关泳").size());
        assertEquals(2, list(opportunities.ownerOptions(Map.of()),"data").size());
        assertEquals(2, summary(service.department("customer",parent)).get("projectCount"));
        assertEquals(2, service.customerDepartmentProjects(parent).get("total"));
        assertEquals(0, service.customerDepartmentProjects(Map.of("deptId","96102")).get("total"));
        assertTrue(participation.departmentAccess(p1,1,manager));
        jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",handler,customer);
        assertEquals(0, service.customerDepartmentProjects(parent).get("total"));
        assertEquals(2, service.customerDepartmentProjects(Map.of("deptId","96102")).get("total"));
        assertEquals(2, service.customerDepartmentProjects(Map.of()).get("total"));
        jdbc.update("UPDATE sys_config SET config_value='96101' WHERE config_key='sys.business.departments.1.customer'");
        assertFalse(participation.departmentAccess(p1,1,manager));
        assertEquals(0, service.customerDepartmentProjects(Map.of()).get("total"));
        assertTrue(customers.assignmentOptions(manager,true).stream().anyMatch(u->((Number)u.get("userId")).longValue()==handler));
        assertTrue(customers.assignmentOptions(manager,false).stream().anyMatch(u->((Number)u.get("userId")).longValue()==outsider));
        jdbc.update("UPDATE sys_role SET data_scope='5' WHERE role_id=?",manager);
        assertTrue(customers.ownerOptions(manager,null).isEmpty());
        assertTrue(list(monitor.overview(Map.of()),"people").isEmpty());
        assertThrows(ApiException.class,()->service.departmentPerson(true,sales,Map.of()));
    }

    @Test void departmentFinancialsReusePersonalFactsAndDeduplicateProjectsAcrossMembers() {
        departmentStaff();login(1);
        var customerBoard=service.department(true,Map.of());var salesRow=list(customerBoard,"people").stream().filter(r->((Number)r.get("userId")).longValue()==sales).findFirst().orElseThrow();
        amount(salesRow,"grossMargin","567");amount(salesRow,"netReceivedAmount","5900");assertEquals(2,salesRow.get("projectCount"));
        var board=service.department(false,Map.of());amount(summary(board),"grossMargin","67");assertEquals(1,summary(board).get("projectCount"));
        for(long user:List.of(manager,handler)){var row=list(board,"people").stream().filter(r->((Number)r.get("userId")).longValue()==user).findFirst().orElseThrow();amount(row,"grossMargin","67");}
        amount(summary(service.departmentPerson(false,manager,Map.of())),"grossMargin","67");
        amount(service.departmentProject(false,manager,p1,Map.of()),"costAmount","5100");
        assertThrows(ApiException.class,()->service.departmentProject(false,manager,p2,Map.of()));
        assertThrows(ApiException.class,()->service.departmentPerson(false,outsider,Map.of()));
    }
    @Test void customerDepartmentProjectsShareFinancialFactsAndKeepOneRowPerProjectWithoutPersonalMenu() throws Exception {
        departmentStaff();login(1);
        var board=service.customerDepartmentProjects(Map.of());assertEquals(2,board.get("total"));assertEquals(2,list(board,"rows").stream().map(r->r.get("id")).distinct().count());
        var first=list(board,"rows").stream().filter(r->((Number)r.get("id")).longValue()==p1).findFirst().orElseThrow();
        amount(first,"grossMargin","67");amount(first,"costAmount","5100");amount(first,"settlementAmount","5167");amount(first,"netReceivedAmount","3900");assertEquals(true,first.get("canOpenSpace"));
        assertEquals("BOARD-CONTRACT",first.get("contractName"));assertEquals("看板测试"+manager,first.get("managerName"));assertEquals("active",first.get("contractStatus"));assertNotNull(first.get("createTime"));assertFalse(first.containsKey("userRoles"));
        String content=json.writeValueAsString(board);assertFalse(content.contains("13911112222"));assertFalse(content.contains("不得泄露的个人姓名"));
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341112)",sales);jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341112,'view_profit')",sales);
        jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id IN (341207,341804)",sales);login(sales);
        var scoped=service.customerDepartmentProjects(Map.of());assertEquals(2,scoped.get("total"));amount(list(scoped,"rows").get(0),"grossMargin","500");assertEquals(false,list(scoped,"rows").get(0).get("canOpenSpace"));
    }
    @Test void customerDepartmentProjectFiltersUseLiveServicesAndKeepDatesPaginationAndAmountsIndependent() throws Exception {
        departmentStaff();login(1);
        jdbc.update("UPDATE oa_delivery_project SET service_type='project-only-type',service_settings_version=1,service_settings_json=? WHERE id=?",json.writeValueAsString(Map.of("serviceConfig",Map.of("recruitmentRequired",true,"payrollService",true))),p1);
        var recruiting=service.customerDepartmentProjects(Map.of("recruitmentRequired","1"));assertEquals(1,recruiting.get("total"));var row=list(recruiting,"rows").get(0);assertEquals(p1,((Number)row.get("id")).longValue());assertEquals("project-only-type",row.get("serviceTypeLabel"));assertEquals(List.of("招聘服务","代发工资"),row.get("serviceContents"));assertEquals("2026-01-01",String.valueOf(row.get("projectStartDate")));assertEquals("2027-12-31",String.valueOf(row.get("projectEndDate")));
        assertEquals(1,service.customerDepartmentProjects(Map.of("keyword","看板测试"+manager)).get("total"));assertEquals(2,service.customerDepartmentProjects(Map.of("keyword","BOARD-CONTRACT")).get("total"));
        var page=service.customerDepartmentProjects(Map.of("pageSize","1"));assertEquals(2,page.get("total"));assertEquals(1,list(page,"rows").size());assertEquals(p2,((Number)list(page,"rows").get(0).get("id")).longValue());
        var next=service.customerDepartmentProjects(Map.of("pageSize","1","pageNum","2"));assertEquals(p1,((Number)list(next,"rows").get(0).get("id")).longValue());
        var emptyMonth=service.customerDepartmentProjects(Map.of("startMonth","2026-12","endMonth","2026-12"));assertEquals(2,emptyMonth.get("total"));for(var p:list(emptyMonth,"rows")){amount(p,"settlementAmount","0");assertNull(p.get("grossMargin"));}
        jdbc.update("UPDATE oa_delivery_project SET status='cancelled' WHERE id=?",p2);assertEquals(1,service.customerDepartmentProjects(Map.of()).get("total"));assertEquals(2,service.customerDepartmentProjects(Map.of("status","all")).get("total"));assertEquals(1,service.customerDepartmentProjects(Map.of("status","cancelled")).get("total"));
        assertEquals(2,summary(service.department(true,Map.of())).get("projectCount"));
        jdbc.update("UPDATE oa_delivery_project SET deleted=1 WHERE id=?",p2);assertEquals(1,service.customerDepartmentProjects(Map.of("status","all")).get("total"));assertEquals(1,summary(service.department(true,Map.of())).get("projectCount"));
        assertThrows(ApiException.class,()->service.customerDepartmentProjects(Map.of("status","anything")));assertThrows(ApiException.class,()->service.customerDepartmentProjects(Map.of("recruitmentRequired","anything")));
    }
    @Test void customerDepartmentProjectListsHonorDepartmentDataScopeAndFinancialPermissions() {
        departmentStaff();jdbc.update("UPDATE sys_user SET dept_id=326 WHERE user_id=?",handler);
        jdbc.update("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('别人的部门客户',?,'0','0')",handler);long nextCustomer=max("oa_merchant");
        jdbc.update("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,status,effective_version,billing_mode,start_date,end_date,terms_json) VALUES(?,'DEPT-OTHER','DEPT-OTHER','','active',1,'monthly','2026-01-01','2027-12-31','[]')",nextCustomer);long nextContract=max("oa_crm_contract");
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,'{}','active',1,1)",nextContract);
        jdbc.update("INSERT INTO oa_delivery_project(customer_id,contract_id,code,name,manager_user_id,target_date,status,create_by) VALUES(?,?,'DEPT-OTHER','别人的部门项目',?,'2027-12-31','active',1)",nextCustomer,nextContract,handler);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341112)",sales);jdbc.update("UPDATE sys_role SET data_scope='5' WHERE role_id=?",sales);login(sales);
        var board=service.customerDepartmentProjects(Map.of("tenantId","2"));assertEquals(2,board.get("total"));assertEquals(false,board.get("canViewProfit"));assertEquals(false,board.get("canViewCommission"));
        for(var row:list(board,"rows"))for(String field:List.of("costAmount","grossMargin","projectNetProfit","commissionBase","accountedCommission","pendingApprovalCommission","userRoles"))assertFalse(row.containsKey(field),field);
        assertEquals(0,service.customerDepartmentProjects(Map.of("userId",String.valueOf(handler))).get("total"));assertEquals(0,service.customerDepartmentProjects(Map.of("deptId","330")).get("total"));assertEquals(0,service.customerDepartmentProjects(Map.of("customerId",String.valueOf(nextCustomer))).get("total"));
        login(manager);assertEquals(403,assertThrows(ApiException.class,()->service.customerDepartmentProjects(Map.of())).code());
    }
    @Test void departmentScopeAndProfitPermissionRemainRequiredForListAndDrilldown() throws Exception {
        departmentStaff();jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341802)",manager);for(String code:List.of("view_department","view_business"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,?)",manager,code);
        jdbc.update("UPDATE sys_role SET data_scope='5' WHERE role_id=?",manager);login(manager);
        var board=service.department(false,Map.of());assertEquals(1,list(board,"people").size());assertFalse(board.get("canViewProfit").equals(true));
        assertFalse(summary(board).containsKey("grossMargin"));assertFalse(list(board,"people").get(0).containsKey("costAmount"));
        var person=service.departmentPerson(false,manager,Map.of());assertFalse(summary(person).containsKey("grossMargin"));assertFalse(list(person,"rows").get(0).containsKey("grossMargin"));
        assertFalse(list(person,"rows").get(0).containsKey("accountedCommission"));
        assertThrows(ApiException.class,()->service.departmentPerson(false,handler,Map.of()));
        assertThrows(ApiException.class,()->service.department(true,Map.of()));
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'view_profit')",manager);
        amount(summary(service.department(false,Map.of())),"grossMargin","67");
    }
    @Test void personalCommissionTotalsFollowApprovalAndMonthAndNeverMultiplyAcrossProjects() {
        jdbc.update("INSERT INTO oa_commission_attribution(tenant_id,customer_id,contract_id,rule_id,rule_json,participants_json,business_kind,basis_date,reason,create_by,source_type,contract_source_id,status) VALUES(1,?,?,1,'{}','[]','first','2026-10-01','',1,'contract',?,'confirmed')",customer,contract,contract);long attribution=max("oa_commission_attribution");
        for(String state:List.of("approved","linked","draft","approving","void")){
            jdbc.update("INSERT INTO oa_commission_batch(tenant_id,period,cutoff_date,status,signature,scope_json,create_by) VALUES(1,'2026-10','2026-10-31',?,'test','[]',1)",state);long batch=max("oa_commission_batch");
            jdbc.update("INSERT INTO oa_commission_line(batch_id,attribution_id,user_id,side,amount,snapshot_json) VALUES(?,?,?,'development',100,'{}')",batch,attribution,sales);
            jdbc.update("INSERT INTO oa_commission_line(batch_id,attribution_id,user_id,side,amount,snapshot_json) VALUES(?,?,?,'development',999,'{}')",batch,attribution,outsider);
        }
        var board=service.dashboard(true,Map.of());amount(summary(board),"accountedCommission","200");amount(summary(board),"pendingApprovalCommission","200");amount(summary(board),"payrollCommission","100");
        for(var row:list(board,"rows"))amount(row,"accountedCommission","0");
        amount(summary(service.dashboard(true,Map.of("startMonth","2026-11"))),"accountedCommission","0");
        departmentStaff();login(1);amount(summary(service.department(true,Map.of())),"accountedCommission","200");
    }

    long recruitmentFixture() throws Exception {
        jdbc.update("INSERT INTO sys_dept(dept_id,tenant_id,parent_id,dept_name,dept_type,status,del_flag) SELECT 335,1,322,'已改名的招聘部门','internal','0','0' WHERE NOT EXISTS(SELECT 1 FROM sys_dept WHERE dept_id=335)");
        // The empty H2 bootstrap may allocate 335 to its default external department;
        // this fixture explicitly models the real installation's internal delivery department.
        jdbc.update("UPDATE sys_config SET config_value='335' WHERE config_key='sys.business.departments.1.recruitment'");
        jdbc.update("UPDATE sys_dept SET tenant_id=1,dept_name='已改名的招聘部门',dept_type='internal',status='0',del_flag='0' WHERE dept_id=335");
        for(long user:List.of(manager,handler,outsider)){
            jdbc.update("UPDATE sys_user SET dept_id=335 WHERE user_id=?",user);
            jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341306)",user);
            jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341306,'view_business')",user);
            jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341304)",user);
            for(long module:List.of(341306L,341304L))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,?,'view_profit')",user,module);
        }
        // The live project setting is authoritative even when the signed contract did not need recruitment.
        jdbc.update("UPDATE oa_delivery_project SET service_settings_json=?,service_settings_version=1 WHERE id=?",json.writeValueAsString(Map.of("serviceConfig",Map.of("recruitmentRequired",true))),p1);
        jdbc.update("INSERT INTO oa_recruit_job(customer_id,contract_id,owner_user_id,title,code,collaborators_json,status,job_kind,create_by) VALUES(?,?,?,'招聘看板岗位','RECRUIT-BOARD-JOB','[]','recruiting','recruitment',1)",customer,contract,handler);long job=max("oa_recruit_job");
        jdbc.update("INSERT INTO oa_delivery_project_job(project_id,job_id) VALUES(?,?)",p1,job);
        jdbc.update("INSERT INTO oa_recruit_talent(owner_user_id,name,phone,create_by) VALUES(?,'招聘看板候选人','13911113333',1)",outsider);long talent=max("oa_recruit_talent");
        jdbc.update("INSERT INTO oa_recruit_application(job_id,talent_id,consultant_id,stage) VALUES(?,?,?,'recommended')",job,talent,outsider);
        return job;
    }
    @Test void recruitmentPersonalDashboardIncludesConsultantsAndUsesIndependentPagePermissions() throws Exception {
        recruitmentFixture();login(outsider);
        var board=service.dashboard("recruitment",Map.of("userId",String.valueOf(sales)));assertEquals(1,summary(board).get("projectCount"));amount(summary(board),"grossMargin","67");
        var row=list(board,"rows").get(0);assertEquals(p1,((Number)row.get("id")).longValue());assertTrue(((Collection<?>)row.get("roleCodes")).contains("consultant"));
        assertEquals(1,summary(service.dashboard("recruitment",Map.of("role","consultant"))).get("projectCount"));
        assertThrows(ApiException.class,()->service.detail("recruitment",p2,Map.of()));
        jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id=341306",outsider);
        assertThrows(ApiException.class,()->service.dashboard("recruitment",Map.of()));
        login(1);assertEquals(0,summary(service.dashboard("recruitment",Map.of())).get("projectCount"));
    }
    @Test void recruitmentDepartmentProfitDeduplicatesProjectsAndHonorsSelfScopeAndDrilldownGrants() throws Exception {
        recruitmentFixture();login(1);
        var board=service.department("recruitment",Map.of());assertEquals(1,summary(board).get("projectCount"));amount(summary(board),"grossMargin","67");
        for(long user:List.of(manager,handler,outsider)){var row=list(board,"people").stream().filter(r->((Number)r.get("userId")).longValue()==user).findFirst().orElseThrow();assertEquals(1,row.get("projectCount"));amount(row,"grossMargin","67");}
        assertTrue(list(board,"people").stream().noneMatch(r->((Number)r.get("userId")).longValue()==1));
        amount(service.departmentProject("recruitment",outsider,p1,Map.of()),"costAmount","5100");
        assertThrows(ApiException.class,()->service.departmentProject("recruitment",outsider,p2,Map.of()));
        jdbc.update("UPDATE sys_role SET data_scope='5' WHERE role_id=?",outsider);login(outsider);
        assertEquals(1,list(service.department("recruitment",Map.of()),"people").size());
        assertThrows(ApiException.class,()->service.departmentPerson("recruitment",handler,Map.of()));
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id IN(341304,341306)",outsider);
        var privateBoard=service.departmentPerson("recruitment",outsider,Map.of());assertFalse(summary(privateBoard).containsKey("grossMargin"));assertFalse(list(privateBoard,"rows").get(0).containsKey("accountedCommission"));
        assertFalse(service.departmentProject("recruitment",outsider,p1,Map.of()).containsKey("costAmount"));
    }
    @Test void recruitmentPersonalAndDepartmentCommissionsCountOnlyOwnDeliveryLines() throws Exception {
        long job=recruitmentFixture();
        jdbc.update("INSERT INTO oa_commission_attribution(tenant_id,customer_id,contract_id,job_id,rule_id,rule_json,participants_json,business_kind,basis_date,reason,create_by,status) VALUES(1,?,?,?,1,'{}','[]','first','2026-10-01','',1,'confirmed')",customer,contract,job);long attribution=max("oa_commission_attribution");
        jdbc.update("INSERT INTO oa_commission_batch(tenant_id,period,cutoff_date,status,signature,scope_json,create_by) VALUES(1,'2026-10','2026-10-31','approved','test','[]',1)");long batch=max("oa_commission_batch");
        for(String side:List.of("delivery","development"))jdbc.update("INSERT INTO oa_commission_line(batch_id,attribution_id,user_id,side,amount,snapshot_json) VALUES(?,?,?,?,?,'{}')",batch,attribution,outsider,side,side.equals("delivery")?120:999);
        login(outsider);var board=service.dashboard("recruitment",Map.of());amount(summary(board),"accountedCommission","120");amount(list(board,"rows").get(0),"accountedCommission","120");
        amount(summary(service.dashboard("recruitment",Map.of("startMonth","2026-11"))),"accountedCommission","0");
        login(1);amount(summary(service.department("recruitment",Map.of())),"accountedCommission","120");
    }
    @Test void recruitmentDashboardInstallKeepsConfiguredRoleGrantsAndDoesNotDuplicateMenus() {
        recruitmentMigration.run(null);recruitmentMigration.run(null);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_module WHERE module_id=341306 AND parent_id=341300",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module WHERE module_id=341306",Integer.class));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM sys_module_action WHERE module_id IN(341306,341304) AND action_code IN('view_profit','view_commission')",Integer.class));
    }
}
