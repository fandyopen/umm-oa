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
    @Autowired PersonalDashboardMigration migration;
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
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=?",manager);login(manager);
        var board=service.dashboard(false,Map.of());assertEquals(false,board.get("canViewProfit"));assertFalse(summary(board).containsKey("grossMargin"));assertFalse(list(board,"rows").get(0).containsKey("costAmount"));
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
        migration.run(null);assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM sys_module WHERE module_id IN (341207,341804)",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module WHERE module_id IN (341207,341804) AND role_id NOT IN (998601,998602,998603,998604)",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM sys_module_action WHERE module_id IN (341207,341804) AND action_code='view_profit'",Integer.class));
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
        login(manager);assertTrue(list(service.dashboard(false,Map.of()),"pendingCosts").isEmpty());jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=?",sales);login(sales);assertTrue(list(service.dashboard(true,Map.of()),"pendingCosts").isEmpty());
    }
}
