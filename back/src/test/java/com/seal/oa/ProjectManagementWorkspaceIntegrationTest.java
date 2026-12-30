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
    @Autowired PersonalWorkspaceService personal;
    @Test void projectLinksOnlyIncludeTheTabsGrantedToTheReader(){
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341804)",actor);
        for(String action:List.of("view_space","view_monthly"))
            jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,?)",actor,action);
        var expected=List.of("overview","monthly");
        assertEquals(expected,rows(workspace.view(Map.of())).get(0).get("spaceTabs"));
        assertEquals(expected,rows(personal.view("delivery",Map.of())).get(0).get("spaceTabs"));
    }
    @Test void personalAndDepartmentListsShareTheSameOperationalFactsWithoutSharingGrants() throws Exception {
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341804)",actor);
        jdbc.update("UPDATE oa_delivery_project SET launch_status='approved',target_date='2020-01-01' WHERE id=?",active);
        long sheet=db.insert("INSERT INTO oa_project_handover(tenant_id,contract_id,version_no,data_json,status,create_by) VALUES(1,?,2,'{}','approved',?)",contract,actor);
        jdbc.update("INSERT INTO oa_project_handover_link(project_id,tenant_id,handover_id,handover_source_id,version_no,snapshot_json) VALUES(?,1,?,?,2,?)",
                active,sheet,sheet,json.writeValueAsString(Map.of("status","approved","data","交接单敏感原文")));
        String month=ProjectListFacts.currentMonth();
        jdbc.update("INSERT INTO oa_project_monthly_fulfillment(tenant_id,project_id,service_month,status,details_json,create_by) VALUES(1,?,?,'approving','{}',?)",active,month,actor);
        jdbc.update("INSERT INTO oa_project_monthly_fulfillment(tenant_id,project_id,service_month,status,details_json,create_by) VALUES(1,?,?,'completed','{}',?)",active,java.time.YearMonth.parse(month).plusMonths(1).toString(),actor);
        var mine=rows(personal.view("delivery",Map.of())).get(0);
        var overview=rows(workspace.view(Map.of())).get(0);
        for(String key:List.of("id","lifecycleStatus","recruitmentStage","executionProgress","monthlyProgress","managerName",
                "salesName","ownerName","targetDate","overdue","projectStartDate","projectEndDate","serviceTypeLabel","contractStatus",
                "handoverStatus","confirmedHandoverVersion","canAccept","spaceTabs"))assertEquals(overview.get(key),mine.get(key),key);
        assertEquals(true,mine.get("overdue"));
        assertEquals("approving",db.object(mine.get("monthlyProgress")).get("status"));
        assertEquals("completed",mine.get("latestFulfillmentStatus"));
        assertEquals(2,((Number)mine.get("confirmedHandoverVersion")).intValue());
        assertFalse(json.writeValueAsString(mine).contains("交接单敏感原文"));
        assertFalse(mine.containsKey("settlementAmount"));
        assertTrue(overview.containsKey("settlementAmount"));
    }
    @Test void recruitingProjectGuidanceAgreesAcrossLists() throws Exception {
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341804)",actor);
        jdbc.update("UPDATE oa_delivery_project SET status='unassigned',service_settings_version=1,service_settings_json=? WHERE id=?",
                json.writeValueAsString(Map.of("serviceConfig",Map.of("recruitmentRequired",true))),active);
        long job=db.insert("INSERT INTO oa_recruit_job(customer_id,contract_id,owner_user_id,title,code,headcount,create_by,collaborators_json,status,demand_status) VALUES(?,?,?,'职位','AGREE-JOB',4,?,'[]','recruiting','approved')",customer,contract,actor,actor);
        jdbc.update("INSERT INTO oa_delivery_project_job(project_id,job_id) VALUES(?,?)",active,job);
        long talent=db.insert("INSERT INTO oa_recruit_talent(owner_user_id,name,phone,create_by) VALUES(?,'已离场','13933334444',?)",actor,actor);
        jdbc.update("INSERT INTO oa_recruit_application(job_id,talent_id,consultant_id,stage,actual_entry_date,guarantee_status) VALUES(?,?,?,'exited','2026-10-01','exit')",job,talent,actor);
        for(String state:List.of("unassigned","pending")){
            jdbc.update("UPDATE oa_delivery_project SET status=? WHERE id=?",state,active);
            var mine=rows(personal.view("delivery",Map.of())).get(0);
            var overview=rows(workspace.view(Map.of())).get(0);
            for(String key:List.of("jobCount","headcount","hired","guaranteed"))assertEquals(RecruitmentService.num(overview.get(key)),RecruitmentService.num(mine.get(key)),key);
            assertEquals(0,RecruitmentService.num(mine.get("hired")));
            for(String key:List.of("lifecycleStatus","recruitmentStage","canAccept","readyForAssignment"))assertEquals(overview.get(key),mine.get(key),key);
            assertEquals(true,mine.get("readyForAssignment"));
            assertEquals(state.equals("pending"),mine.get("canAccept"));
        }
    }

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
    @Test void approvedContractsCountBeforeSignatureButExistingHandoversNeverCountAsMissing()throws Exception{
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341807)",actor);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341807,'add')",actor);
        jdbc.update("UPDATE sys_role SET data_scope='5' WHERE role_id=?",actor);
        long waiting=contract(customer,"APPROVED-UNSIGNED",false);
        long signed=contract(customer,"SIGNED-EMPTY",true);
        contract(customer,"UNAPPROVED",false);
        jdbc.update("UPDATE oa_crm_contract SET status='approved' WHERE id=?",waiting);
        jdbc.update("INSERT INTO oa_project_handover(tenant_id,contract_id,version_no,data_json,create_by,status) VALUES(1,?,0,'{}',?,'approved')",contract,actor);
        var counts=summary(workspace.view(Map.of("pageSize","1","status","completed")));
        assertEquals(2,counts.get("pendingHandover"));
        assertEquals(1,counts.get("pendingHandoverSignature"));
        long handover=db.insert("INSERT INTO oa_project_handover(tenant_id,contract_id,version_no,data_json,create_by) VALUES(1,?,0,'{}',?)",signed,actor);
        for(String status:List.of("draft","approving","approved","confirmed")){
            jdbc.update("UPDATE oa_project_handover SET status=? WHERE id=?",status,handover);
            assertEquals(1,delivery.pendingHandoverCount());
        }
        jdbc.update("UPDATE oa_crm_contract SET status='void' WHERE id=?",waiting);
        assertEquals(0,delivery.pendingHandoverCount());
    }
    @Test void overviewFollowsTheLatestHandoverBeforeSuggestingProjectCreation()throws Exception{
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341807)",actor);
        long pending=contract(customer,"APPROVAL-FIRST",true);
        long first=db.insert("INSERT INTO oa_project_handover(tenant_id,contract_id,version_no,data_json,create_by) VALUES(1,?,0,'{}',?)",pending,actor);
        var drafts=delivery.pendingContracts().stream().filter(c->c.get("id").equals(pending)).toList();
        assertEquals(1,drafts.size());
        assertEquals("draft",drafts.get(0).get("handoverStatus"));
        jdbc.update("UPDATE oa_project_handover SET status='approved' WHERE id=?",first);
        assertTrue(delivery.pendingContracts().stream().noneMatch(c->c.get("id").equals(pending)));
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'add')",actor);
        long change=db.insert("INSERT INTO oa_project_handover(tenant_id,contract_id,version_no,data_json,create_by,source_id,source_version_no,status) VALUES(1,?,0,'{}',?,?,2,'approving')",pending,actor,first);
        var queue=delivery.pendingContracts().stream().filter(c->c.get("id").equals(pending)).toList();
        assertEquals(1,queue.size());
        assertEquals(change,queue.get(0).get("handoverId"));
        assertEquals("approving",queue.get(0).get("handoverStatus"));
        jdbc.update("UPDATE oa_project_handover SET status='cancelled' WHERE id=?",change);
        var ready=delivery.pendingContracts().stream().filter(c->c.get("id").equals(pending)).toList();
        assertEquals(1,ready.size());
        assertEquals(first,ready.get(0).get("handoverId"));
        assertEquals("approved",ready.get(0).get("handoverStatus"));
        long created=project(pending,customer,"APPROVAL-FIRST","draft");
        for(String state:List.of("draft","active","completed")){
            jdbc.update("UPDATE oa_delivery_project SET status=? WHERE id=?",state,created);
            assertTrue(delivery.pendingContracts().stream().noneMatch(c->c.get("id").equals(pending)));
        }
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
