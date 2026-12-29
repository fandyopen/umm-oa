package com.seal.oa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.*;
import com.seal.oa.common.ApiException;
import com.seal.oa.oa.*;
import com.seal.oa.delivery.*;
import com.seal.oa.system.ModuleService;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.SystemService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:project_management_workspace;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@AutoConfigureMockMvc @Transactional
class ProjectManagementWorkspaceIntegrationTest {
    @Autowired ProjectManagementWorkspaceService workspace;@Autowired ProjectManagementWorkspaceMigration merge;@Autowired DeliveryProjectService delivery;@Autowired ModuleService modules;@Autowired PersonalDashboardService legacy;@Autowired CrmPersonalWorkspaceMigration migration;
    @Autowired JdbcTemplate jdbc;@Autowired RecruitmentService db;@Autowired ObjectMapper json;@Autowired SystemService system;@Autowired MockMvc mvc;@Autowired JwtService jwt;
    long actor=96871,other=96872,customer,contract,active,draft,closed;
    @BeforeEach void setup()throws Exception{
        for(long user:List.of(actor,other)){
            jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag) VALUES(?,1,326,?,?,'unused','0','0')",user,"crm-space"+user,"业务成员"+user);
            jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(?,?,?,'1')",user,"合并看板测试"+user,"crmspace_"+user);
            jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",user,user);jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341207)",user);
            for(String code:List.of("view_business","view_profit"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341207,?)",user,code);
        }
        customer=db.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('合并看板客户',?,'0','0')",actor);
        contract=contract(customer,"CRM-MERGE-C",true);active=project(contract,customer,"A","active");draft=project(contract,customer,"B","draft");closed=project(contract,customer,"C","completed");
        jdbc.update("UPDATE oa_delivery_project SET manager_user_id=? WHERE id=?",actor,active);jdbc.update("INSERT INTO oa_delivery_project_member(project_id,user_id,member_role) VALUES(?,?,'owner')",active,actor);
        bill(contract,active,"merge-a","2026-10",1000,700);bill(contract,closed,"merge-c","2026-10",2000,1500);
        jdbc.update("INSERT INTO oa_crm_contract_receipt(contract_id,term_key,amount,receipt_date) VALUES(?,'merge-a',600,'2026-10-10')",contract);
        jdbc.update("UPDATE sys_user SET dept_id=330 WHERE user_id=?",actor);
        jdbc.update("UPDATE oa_delivery_project SET manager_user_id=? WHERE id IN(?,?,?)",actor,active,draft,closed);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341802)",actor);
        for(String code:List.of("view_projects","view_department","view_business","view_profit","view_commission"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,?)",actor,code);
        login(actor);
    }
    void login(long user){AuthContext.set(new AuthContext.CurrentUser(user,user==1?"13610316814":"crm-space"+user));}
    @AfterEach void clear(){AuthContext.clear();}
    long contract(long customer,String code,boolean signed)throws Exception{
        long id=db.insert("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,status,effective_version,billing_mode,start_date,end_date,terms_json) VALUES(?,?,?,'', ?,?,'monthly','2026-01-01','2030-12-31','[]')",customer,code,code,signed?"active":"draft",signed?1:0);
        if(signed)jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id,signed_date) VALUES(?,1,?,'active',?,?,'2026-10-01')",id,json.writeValueAsString(Map.of("billingMode","monthly","amount",50000,"startDate","2026-01-01","endDate","2030-12-31","serviceConfig",Map.of("recruitmentRequired",false,"payrollService",true),"feeTerms",List.of())),other,other);
        return id;
    }
    long project(long contract,long customer,String code,String status){return db.insert("INSERT INTO oa_delivery_project(customer_id,contract_id,code,name,manager_user_id,target_date,status,create_by) VALUES(?,?,?,?,?,'2030-12-31',?,?)",customer,contract,"CRM-MERGE-"+code,"项目"+code,other,status,other);}
    void bill(long contract,Long project,String key,String month,int amount,int cost)throws Exception{
        jdbc.update("INSERT INTO oa_crm_contract_monthly_settlement(contract_id,project_id,term_key,settlement_template,settlement_details_json,service_month,amount,due_date,service_fee_amount,direct_cost_amount,gross_margin,status) VALUES(?,?,?,'unit_price_quantity',?,?,?,'2026-10-31',100,?,?,'active')",contract,project,key,json.writeValueAsString(Map.of("financePayrollVersion",1,"payrollRows",List.of(Map.of("name","不应泄露工资姓名","phone","13988889999","grossPay",700)))),month,amount,cost,amount-cost);
    }
    @SuppressWarnings("unchecked") List<Map<String,Object>> rows(Map<String,Object> result){return (List<Map<String,Object>>)result.get("rows");}
    @SuppressWarnings("unchecked") Map<String,Object> summary(Map<String,Object> result){return (Map<String,Object>)result.get("summary");}
    void amount(Map<String,Object> row,String key,int expected){assertEquals(0,new BigDecimal(expected).compareTo(new BigDecimal(row.get(key).toString())),key);}

    int total(Map<String,Object> result){return ((Number)result.get("total")).intValue();}
    Map<String,Object> business(Map<String,Object> result){return db.object(result.get("businessSummary"));}
    @Test void pendingHandoversCountCreatableContractsOnceEvenWithoutProjects()throws Exception{
        assertEquals(0,summary(workspace.view(Map.of())).get("pendingHandover"));
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341807)",actor);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341807,'add')",actor);
        jdbc.update("UPDATE sys_role SET data_scope='5' WHERE role_id=?",actor);
        contract(customer,"UNSIGNED",false);
        long outside=db.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('其他客户',?,'0','0')",other);
        contract(outside,"OUTSIDE",true);
        long pending=contract(customer,"NO-PROJECT",true);
        assertEquals(2,summary(workspace.view(Map.of("pageSize","1"))).get("pendingHandover"));
        long handover=db.insert("INSERT INTO oa_project_handover(tenant_id,contract_id,version_no,data_json,create_by) VALUES(1,?,0,'{}',?)",pending,actor);
        assertEquals(1,delivery.pendingHandoverCount());
        jdbc.update("UPDATE oa_project_handover SET status='cancelled' WHERE id=?",handover);
        assertEquals(2,delivery.pendingHandoverCount());
        jdbc.update("UPDATE oa_project_handover SET status='draft',deleted=1 WHERE id=?",handover);
        assertEquals(2,delivery.pendingHandoverCount());
        jdbc.update("UPDATE oa_crm_contract SET status='terminated' WHERE id=?",pending);
        assertEquals(1,delivery.pendingHandoverCount());
    }
    @Test void bothViewsUseOneProjectSetAndListStateDoesNotChangeTotals(){
        var result=workspace.view(Map.of());assertEquals(1,total(result));assertEquals(3,summary(result).get("total"));amount(business(result),"settlementAmount",3000);amount(business(result),"grossMargin",800);
        var person=((List<Map<String,Object>>)result.get("people")).stream().filter(p->((Number)p.get("userId")).longValue()==actor).findFirst().orElseThrow();assertEquals(3L,person.get("projectCount"));amount(person,"settlementAmount",3000);
        result=workspace.view(Map.of("status","completed"));assertEquals(1,total(result));assertEquals(closed,((Number)rows(result).get(0).get("id")).longValue());amount(business(result),"settlementAmount",3000);assertEquals(3,total(workspace.view(Map.of("status","all"))));
    }
    @Test void monthsNeverHideProjectsAndMissingCostsAreNotZero(){var result=workspace.view(Map.of("startMonth","2026-11","endMonth","2026-11"));assertEquals(1,total(result));amount(rows(result).get(0),"settlementAmount",0);assertNull(rows(result).get(0).get("grossMargin"));assertEquals(3,summary(result).get("total"));}
    @Test void commonFiltersMatchProjectStaffAndFinancialScopes(){
        var result=workspace.view(Map.of("userId",String.valueOf(actor),"status","all","keyword","项目A"));assertEquals(1,total(result));assertEquals(1,summary(result).get("total"));amount(business(result),"settlementAmount",1000);
        assertEquals(0,total(workspace.view(Map.of("deptId","999999"))));assertEquals(0,total(workspace.view(Map.of("customerId","999999"))));
    }
    @Test void noBusinessPermissionNeverReturnsMoneyThroughTheMergedOrLegacyReport()throws Exception{
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341802 AND action_code IN('view_business','view_commission')",actor);
        var result=workspace.view(Map.of());assertEquals(false,result.get("canViewBusiness"));assertEquals(false,result.get("canViewProfit"));assertFalse(business(result).containsKey("settlementAmount"));assertFalse(rows(result).get(0).containsKey("grossMargin"));assertFalse(rows(result).get(0).containsKey("accountedCommission"));
        assertThrows(ApiException.class,()->legacy.department(false,Map.of()));
        mvc.perform(get("/project/department-dashboard/delivery").header("Authorization","Bearer "+jwt.createToken(actor,"crm-space"+actor))).andExpect(jsonPath("$.code").value(403));login(actor);
    }
    @Test void profitAndCommissionRemainIndependentAndNoPayrollDetailsLeak()throws Exception{
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341802 AND action_code IN('view_profit','view_commission')",actor);var result=workspace.view(Map.of());assertEquals(true,result.get("canViewBusiness"));assertFalse(business(result).containsKey("costAmount"));assertFalse(rows(result).get(0).containsKey("costAmount"));assertFalse(rows(result).get(0).containsKey("accountedCommission"));assertFalse(json.writeValueAsString(result).contains("13988889999"));
    }
    @Test void departmentsKeepZeroPerformanceStaffWithoutDoubleCountingProjects(){
        jdbc.update("UPDATE sys_user SET dept_id=330 WHERE user_id=?",other);jdbc.update("INSERT INTO oa_delivery_project_member(project_id,user_id,member_role) VALUES(?,?,'collaborator')",active,other);
        var result=workspace.view(Map.of());assertEquals(3,summary(result).get("total"));amount(business(result),"settlementAmount",3000);assertTrue(((List<Map<String,Object>>)result.get("people")).stream().anyMatch(p->((Number)p.get("userId")).longValue()==other));
        var onlyOther=workspace.view(Map.of("userId",String.valueOf(other),"status","all"));assertEquals(3,total(onlyOther)); // creator relation also remains explicit
    }
    @Test void migrationPreservesOperationsBindingsAndMergesConfigurationOnlyOnce(){
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='project_department_and_overview_merge_v1'");jdbc.update("UPDATE sys_module SET status='0' WHERE module_id=341805");
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341805)",other);jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341805,'view_profit')",other);
        jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id) VALUES(341802,'add','existing-project-create')");
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,status) VALUES(341805,'manage','旧看板管理','old:board:manage','','0')");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341805,'manage')",other);
        jdbc.update("INSERT INTO oa_module_action_flow(tenant_id,module_id,action_code,process_design_id) VALUES(1,341805,'manage','old-department-custom')");
        var original=jdbc.queryForList("SELECT * FROM oa_module_action_flow WHERE module_id=341802");merge.run(null);merge.run(null);
        assertEquals(original,jdbc.queryForList("SELECT * FROM oa_module_action_flow WHERE module_id=341802 AND action_code='add'"));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_module_action_flow WHERE module_id=341802 AND action_code='dept_manage' AND process_design_id='old-department-custom'",Integer.class));assertFalse(system.hasModuleAction(other,341802,"edit"));assertTrue(system.hasModuleAccess(other,341802));assertTrue(system.hasModuleAction(other,341802,"view_department"));assertTrue(system.hasModuleAction(other,341802,"view_business"));assertTrue(system.hasModuleAction(other,341802,"view_profit"));assertFalse(system.hasModuleAction(other,341802,"view_projects"));assertFalse(system.hasModuleAction(other,341802,"add"));assertTrue(modules.moduleRows(1L).stream().noneMatch(m->((Number)m.get("moduleId")).longValue()==341805));
        login(other);assertEquals(3,total(workspace.view(Map.of("status","all"))));assertThrows(ApiException.class,()->delivery.options());
    }
    @Test void departmentOnlyReadersCannotExpandToUnrelatedProjectsOrOtherTenants()throws Exception{
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341802)",other);for(String code:List.of("view_department","view_business"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,?)",other,code);
        long outsideCustomer=db.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('部门外客户',?,'0','0')",other);long c=contract(outsideCustomer,"OUTSIDE",true);long hidden=project(c,outsideCustomer,"OUTSIDE","active");
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341112)",other);login(other);assertEquals(3,total(workspace.view(Map.of("status","all"))));assertThrows(ApiException.class,()->delivery.detail(hidden));assertEquals(0,total(workspace.view(Map.of("customerId",String.valueOf(outsideCustomer),"userId",String.valueOf(actor)))));
        jdbc.update("UPDATE oa_delivery_project SET tenant_id=2 WHERE id=?",active);assertThrows(ApiException.class,()->delivery.detail(active));
    }
    @Test void paginationRetainsTotalsAndUnknownStatusIsRejected(){var result=workspace.view(Map.of("status","all","pageSize","1","pageNum","2"));assertEquals(3,total(result));assertEquals(1,rows(result).size());amount(business(result),"settlementAmount",3000);assertThrows(ApiException.class,()->workspace.view(Map.of("status","finished")));}
}
