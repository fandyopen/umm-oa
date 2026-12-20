package com.seal.oa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.hr.HrEmployeeService;
import com.seal.oa.oa.BusinessQueryController;
import com.seal.oa.oa.CustomerFinanceService;
import com.seal.oa.system.DataTableService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:list_ordering_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@Transactional
class ListOrderingIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired HrEmployeeService employees;
    @Autowired CustomerFinanceService finance;
    @Autowired BusinessQueryController business;
    @Autowired DataTableService tables;
    @Autowired ObjectMapper json;
    @Autowired com.seal.oa.hr.HrPayrollService payroll;
    @Autowired com.seal.oa.delivery.DeliveryProjectService projects;
    @Autowired com.seal.oa.hr.ProjectWorkforceService workforce;
    @Autowired com.seal.oa.commission.CommissionService commission;

    @BeforeEach void login() { AuthContext.set(new AuthContext.CurrentUser(1L, "13610316814")); }
    @AfterEach void clear() { AuthContext.clear(); }

    @Test void employeesUseEntryDateBeforeIdAndKeepMissingDatesLast() {
        employee(991101, "2026-11-01");
        employee(991102, "2023-07-30");
        employee(991103, "2026-11-01");
        employee(991104, null);
        assertEquals(List.of(991103L, 991101L, 991102L, 991104L),
                employees.list(Map.of("keyword", "排序回归员工")).stream().map(r -> r.get("userId")).toList());
    }

    @Test void financeCreationTimeIsOrderedAcrossPagesAndDataManagementHonorsExplicitSort() throws Exception {
        jdbc.update("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('排序回归客户',4,'0','0')");
        long customer = jdbc.queryForObject("SELECT MAX(id) FROM oa_merchant", Long.class);
        long latest = receivable(customer, "2026-11-16");
        long old = receivable(customer, "2023-07-30");
        long sameDay = receivable(customer, "2026-11-16");
        jdbc.update("UPDATE oa_finance_receivable SET create_time='2026-12-01 09:00:00' WHERE id=?",latest);
        jdbc.update("UPDATE oa_finance_receivable SET create_time='2026-12-02 09:00:00' WHERE id IN (?,?)",old,sameDay);
        assertEquals(sameDay, first(finance.records("receivable", Map.of("customerId", "" + customer, "pageSize", "1"))).get("id"));
        assertEquals(old, first(finance.records("receivable", Map.of("customerId", "" + customer, "pageNum", "2", "pageSize", "1"))).get("id"));
        assertEquals(latest, first(finance.records("receivable", Map.of("customerId", "" + customer, "pageNum", "3", "pageSize", "1"))).get("id"));
        String filter = json.writeValueAsString(List.of(Map.of("field", "customer_id", "op", "eq", "value", customer)));
        assertEquals("" + sameDay, values(first(tables.rows("oa_finance_receivable", Map.of("filters", filter, "size", "1")))).get("id").toString());
        assertEquals("" + old, values(first(tables.rows("oa_finance_receivable", Map.of("filters", filter, "sort", "due_date", "direction", "asc", "size", "1")))).get("id").toString());
    }

    @Test void opportunityDatesAreSortedBeforeServerPagination() throws Exception {
        long latest = opportunity("2026-11-16");
        long old = opportunity("2023-07-30");
        assertEquals(latest, first(business.list(Map.of("queryAll", "排序回归商机", "pageSize", "1"))).get("id"));
        assertEquals(old, first(business.list(Map.of("queryAll", "排序回归商机", "pageNum", "2", "pageSize", "1"))).get("id"));
    }

    @Test void backdatedFinanceRecordsAndMissingBusinessDatesStillUseCreationOrder() {
        jdbc.update("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('排序回归客户',4,'0','0')");
        long customer = jdbc.queryForObject("SELECT MAX(id) FROM oa_merchant", Long.class);
        long latest = financeRecord(customer, "2026-11-16");
        long old = financeRecord(customer, "2023-07-30");
        long missing = financeRecord(customer, null);
        jdbc.update("UPDATE oa_finance_record SET create_time='2026-12-01 09:00:00' WHERE id=?",latest);
        jdbc.update("UPDATE oa_finance_record SET create_time='2026-12-02 09:00:00' WHERE id IN (?,?)",old,missing);
        assertEquals(List.of(missing, old, latest), rows(finance.records("cost", Map.of("customerId", "" + customer)))
                .stream().map(row -> row.get("id")).toList());
    }

    @Test void statementsAndMixedReceivablesSortByCreationInsteadOfMonthOrDueDate() throws Exception {
        long customer=customer();
        long fixed=contract(customer,"fixed","2026-12-01 09:00:00");
        long monthly=contract(customer,"monthly","2026-01-01 09:00:00");
        long early=statement(monthly,"2026-12","2026-12-02 09:00:00");
        long recent=statement(monthly,"2026-01","2026-12-04 09:00:00");
        long manual=receivable(customer,"2020-01-01");
        jdbc.update("UPDATE oa_finance_receivable SET create_time='2026-12-03 09:00:00' WHERE id=?",manual);
        var q=Map.of("customerId",""+customer,"pageSize","1");
        assertEquals(recent,first(finance.monthlyStatements(q)).get("id"));
        assertEquals(early,first(finance.monthlyStatements(Map.of("customerId",""+customer,"pageSize","1","pageNum","2"))).get("id"));
        var ledger=rows(finance.ledger(Map.of("customerId",""+customer,"pageSize","100")));
        assertEquals(List.of("contract:"+monthly+":month-202601","manual:"+manual,"contract:"+monthly+":month-202612","contract:"+fixed+":fee"),ledger.stream().map(r->r.get("sourceKey")).toList());
        assertTrue(ledger.stream().allMatch(r->r.get("createTime")!=null));
        assertEquals("manual:"+manual,first(finance.ledger(Map.of("customerId",""+customer,"pageSize","1","pageNum","2"))).get("sourceKey"));
    }

    @Test void collectionsUseCreationTimeRatherThanTheNextScheduledFollowup() {
        long customer=customer();
        jdbc.update("INSERT INTO oa_finance_collection(customer_id,owner_user_id,next_date,content,create_time) VALUES(?,4,'2027-12-31','旧催收','2026-12-01 09:00:00')",customer);
        jdbc.update("INSERT INTO oa_finance_collection(customer_id,owner_user_id,next_date,content,create_time) VALUES(?,4,'2026-01-01','新催收','2026-12-02 09:00:00')",customer);
        assertEquals(List.of("新催收","旧催收"),finance.collections(Map.of("customerId",""+customer)).stream().map(r->r.get("content")).toList());
    }

    @Test void payrollAndCommissionBatchesSortByCreationRatherThanAccountingMonth() {
        jdbc.update("INSERT INTO oa_hr_payroll(period,batch_type,rules_json,create_by,create_time) VALUES('2026-12','supplement','{}',1,'2030-12-01 09:00:00'),('2026-01','supplement','{}',1,'2030-12-02 09:00:00')");
        assertEquals(List.of("2026-01","2026-12"),payroll.list(Map.of(),false).stream().limit(2).map(r->r.get("period")).toList());
        jdbc.update("INSERT INTO oa_commission_batch(tenant_id,period,cutoff_date,signature,scope_json,create_by,create_time) VALUES(1,'2026-12','2026-12-31','test','[]',1,'2030-12-01 09:00:00'),(1,'2026-01','2026-01-31','test','[]',1,'2030-12-02 09:00:00')");
        assertEquals(List.of("2026-01","2026-12"),commission.batches().stream().limit(2).map(r->r.get("period")).toList());
    }

    @Test void projectAndServiceFormCreationTimestampsAreExposedAndSortedIndependentlyOfTheServiceMonth() throws Exception {
        long customer=customer(),contract=contract(customer,"monthly","2026-12-01 09:00:00");
        jdbc.update("INSERT INTO oa_delivery_project(customer_id,contract_id,code,name,manager_user_id,target_date,create_by,create_time) VALUES(?,?,'ORDER-PROJECT-OLD','排序项目旧',4,'2027-01-01',1,'2026-12-01 09:00:00'),(?,?,'ORDER-PROJECT-NEW','排序项目新',4,'2026-01-01',1,'2026-12-02 09:00:00')",customer,contract,customer,contract);
        var list=projects.projects(Map.of("keyword","排序项目"));
        assertEquals(List.of("排序项目新","排序项目旧"),list.stream().map(r->r.get("name")).toList());
        assertTrue(list.stream().allMatch(r->r.get("createTime")!=null));
        long project=((Number)list.get(0).get("id")).longValue();
        jdbc.update("INSERT INTO oa_project_service_form(project_id,service_month,settlement_template,contract_version,details_json,create_by,create_time) VALUES(?,'2026-12','unit_price_quantity',1,'{}',1,'2026-12-01 09:00:00'),(?,'2026-01','unit_price_quantity',1,'{}',1,'2026-12-02 09:00:00')",project,project);
        var forms=(List<Map<String,Object>>)workforce.forms(project).get("rows");
        assertEquals(List.of("2026-01","2026-12"),forms.stream().map(r->r.get("serviceMonth")).toList());
        assertTrue(forms.stream().allMatch(r->r.get("createTime")!=null));
    }

    long customer() {
        jdbc.update("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('排序回归客户',4,'0','0')");
        return jdbc.queryForObject("SELECT MAX(id) FROM oa_merchant",Long.class);
    }
    long contract(long customer,String billingMode,String created) throws Exception {
        jdbc.update("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,amount,start_date,end_date,status,effective_version,terms_json,billing_mode,create_time) VALUES(?,?,?,'payroll_only',100,'2026-01-01','2027-12-31','active',1,'[]',?,?)",customer,UUID.randomUUID().toString(),"排序测试合同",billingMode,created);
        long id=jdbc.queryForObject("SELECT MAX(id) FROM oa_crm_contract",Long.class);
        var snapshot=Map.of("billingMode",billingMode,"serviceType","payroll_only","amount",100,"feeTerms",List.of(Map.of("key","fee","title","服务费","amount",100,"dueDate","2027-12-31")));
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'signed',1,1)",id,json.writeValueAsString(snapshot));
        return id;
    }
    long statement(long contract,String month,String created) {
        jdbc.update("INSERT INTO oa_crm_contract_monthly_settlement(contract_id,term_key,service_month,amount,due_date,create_time) VALUES(?,?,?,100,'2027-12-31',?)",contract,"month-"+month.replace("-",""),month,created);
        return jdbc.queryForObject("SELECT MAX(id) FROM oa_crm_contract_monthly_settlement",Long.class);
    }

    void employee(long user, String date) {
        jdbc.update("INSERT INTO sys_user(user_id,user_name,nick_name,password,status,del_flag) SELECT ?,?,'排序回归员工',password,'0','0' FROM sys_user WHERE user_id=4", user, "ORDER-" + user);
        employees.ensure(user);
        jdbc.update("UPDATE oa_hr_employee SET entry_date=? WHERE user_id=?", date, user);
    }
    long receivable(long customer, String date) {
        jdbc.update("INSERT INTO oa_finance_receivable(customer_id,title,amount,due_date) VALUES(?,'排序回归应收',100,?)", customer, date);
        return jdbc.queryForObject("SELECT MAX(id) FROM oa_finance_receivable", Long.class);
    }
    long opportunity(String date) throws Exception {
        jdbc.update("INSERT INTO biz_record(module,business_key,payload_json) VALUES('/project/business/list',?,?)", UUID.randomUUID().toString(),
                json.writeValueAsString(Map.of("name", "排序回归商机", "ownerUserId", 4, "expectedCloseDate", date)));
        return jdbc.queryForObject("SELECT MAX(id) FROM biz_record", Long.class);
    }
    long financeRecord(long customer, String date) {
        jdbc.update("INSERT INTO oa_finance_record(customer_id,record_type,amount,business_date,create_token) VALUES(?,'cost',100,?,?)", customer, date, UUID.randomUUID().toString());
        return jdbc.queryForObject("SELECT MAX(id) FROM oa_finance_record", Long.class);
    }
    @SuppressWarnings("unchecked") List<Map<String, Object>> rows(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.get("rows");
    }
    @SuppressWarnings("unchecked") Map<String, Object> first(Map<String, Object> page) {
        return ((List<Map<String, Object>>) page.get("rows")).get(0);
    }
    @SuppressWarnings("unchecked") Map<String, Object> values(Map<String, Object> packed) {
        return (Map<String, Object>) packed.get("values");
    }
}
