package com.seal.oa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.*;
import com.seal.oa.common.ApiException;
import com.seal.oa.oa.*;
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

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:crm_personal_workspace;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@AutoConfigureMockMvc @Transactional
class CrmPersonalWorkspaceIntegrationTest {
    @Autowired CrmPersonalWorkspaceService workspace;@Autowired PersonalDashboardService legacy;@Autowired CrmPersonalWorkspaceMigration migration;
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
    @Test void oneListIncludesOperationalAndFinancialFieldsAndDeduplicatesResponsibilities(){
        var result=workspace.view(Map.of());assertEquals(3,summary(result).get("projectCount"));assertEquals(1,result.get("total"));amount(summary(result),"settlementAmount",3000);
        var row=rows(result).get(0);assertEquals(active,((Number)row.get("id")).longValue());assertTrue(((Collection<?>)row.get("roleCodes")).containsAll(Set.of("sales","manager","owner")));
        assertEquals("业务成员"+actor,row.get("managerName"));assertNotNull(row.get("projectStartDate"));assertTrue(((List<?>)row.get("serviceContents")).contains("代发工资"));amount(row,"settlementAmount",1000);amount(row,"grossMargin",300);
    }
    @Test void statusOnlyFiltersTheListAndDoesNotRemoveHistoricalResultsFromSummary(){var result=workspace.view(Map.of("listStatus","completed"));assertEquals(1,result.get("total"));assertEquals(closed,((Number)rows(result).get(0).get("id")).longValue());assertEquals(3,summary(result).get("projectCount"));amount(summary(result),"settlementAmount",3000);assertEquals(3,workspace.view(Map.of("listStatus","all")).get("total"));}
    @Test void monthFiltersMoneyWithoutHidingProjectsOrPretendingUnknownCostsAreZero(){var result=workspace.view(Map.of("startMonth","2026-11","endMonth","2026-11"));assertEquals(1,result.get("total"));amount(rows(result).get(0),"settlementAmount",0);assertNull(rows(result).get(0).get("grossMargin"));assertNull(rows(result).get(0).get("costAmount"));assertEquals(true,rows(result).get(0).get("costPending"));assertEquals(3,summary(result).get("projectCount"));}
    @Test void draftProjectWithoutAnEffectiveContractStillAppears()throws Exception{long unsigned=contract(customer,"UNSIGNED",false);long fresh=project(unsigned,customer,"UNSIGNED","draft");var result=workspace.view(Map.of("listStatus","draft"));assertEquals(2,result.get("total"));assertTrue(rows(result).stream().anyMatch(p->((Number)p.get("id")).longValue()==fresh));}
    @Test void keywordRoleRecruitmentAndCustomerFiltersHaveConsistentPortfolioCounts(){assertEquals(1,summary(workspace.view(Map.of("role","owner"))).get("projectCount"));assertEquals(1,summary(workspace.view(Map.of("keyword","项目A"))).get("projectCount"));assertEquals(0,workspace.view(Map.of("recruitmentRequired","1")).get("total"));assertEquals(3,summary(workspace.view(Map.of("customerId",String.valueOf(customer),"recruitmentRequired","0"))).get("projectCount"));}
    @Test void projectsWithoutBillsAndDraftsRemainOrderedByCreationTimeWithStablePagination(){jdbc.update("UPDATE oa_delivery_project SET create_time='2026-10-01' WHERE id=?",active);jdbc.update("UPDATE oa_delivery_project SET create_time='2026-11-01' WHERE id=?",draft);jdbc.update("UPDATE oa_delivery_project SET create_time='2026-12-01' WHERE id=?",closed);var result=workspace.view(Map.of("listStatus","all","pageSize","1","pageNum","2"));assertEquals(3,result.get("total"));assertEquals(draft,((Number)rows(result).get(0).get("id")).longValue());}
    @Test void originalProjectOnlyRoleCannotReadFinancialsViaNewOrLegacyEndpoints()throws Exception{
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND action_code='view_business'",actor);
        var result=workspace.view(Map.of("canViewBusiness","true"));assertEquals(false,result.get("canViewBusiness"));assertEquals(false,result.get("canViewProfit"));assertFalse(summary(result).containsKey("settlementAmount"));assertFalse(rows(result).get(0).containsKey("grossMargin"));assertFalse(rows(result).get(0).containsKey("accountedCommission"));
        assertThrows(ApiException.class,()->workspace.detail(active,Map.of()));assertThrows(ApiException.class,()->legacy.dashboard(true,Map.of()));assertThrows(ApiException.class,()->legacy.detail(true,active,Map.of()));
        mvc.perform(get("/project/my-dashboard/customer/workspace/projects/"+active).header("Authorization","Bearer "+jwt.createToken(actor,"crm-space"+actor))).andExpect(jsonPath("$.code").value(403));login(actor);
    }
    @Test void costAndProfitRemainIndependentOfBusinessMoneyPermission()throws Exception{jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND action_code='view_profit'",actor);var result=workspace.view(Map.of());assertEquals(true,result.get("canViewBusiness"));amount(rows(result).get(0),"netReceivedAmount",600);assertFalse(rows(result).get(0).containsKey("costAmount"));assertFalse(summary(result).containsKey("grossMargin"));assertFalse(workspace.detail(active,Map.of()).containsKey("costAmount"));assertFalse(json.writeValueAsString(result).contains("13988889999"));assertFalse(json.writeValueAsString(workspace.detail(active,Map.of())).contains("不应泄露"));}
    @Test void nonSalesParticipantCanSeeTheirProjectButNotAnotherProjectsUnassignedMoney()throws Exception{
        long client=db.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('非本人负责客户',?,'0','0')",other);long c=contract(client,"NON-SALES-C",true);long p=project(c,client,"CONSULTANT","active");project(c,client,"HIDDEN","active");
        long j=db.insert("INSERT INTO oa_recruit_job(customer_id,contract_id,owner_user_id,title,code,headcount,create_by,collaborators_json) VALUES(?,?,?,'招聘岗位','CRM-CONSULTANT',1,?,'[]')",client,c,other,other);jdbc.update("INSERT INTO oa_delivery_project_job(project_id,job_id) VALUES(?,?)",p,j);
        long t=db.insert("INSERT INTO oa_recruit_talent(owner_user_id,name,phone,create_by) VALUES(?,'人才','13977770000',?)",other,other);jdbc.update("INSERT INTO oa_recruit_application(job_id,talent_id,consultant_id,stage) VALUES(?,?,?,'recommended')",j,t,actor);
        bill(c,p,"consultant-bill","2026-10",500,200);bill(c,null,"unassigned-other","2026-10",9999,100);
        var result=workspace.view(Map.of("role","consultant"));assertEquals(1,result.get("total"));assertEquals(p,((Number)rows(result).get(0).get("id")).longValue());amount(summary(result),"settlementAmount",500);assertTrue(((List<?>)result.get("unassigned")).isEmpty());amount(workspace.detail(p,Map.of()),"settlementAmount",500);
    }
    @Test void ownedCustomerUnassignedAmountsStaySeparateAndAreNotMultipliedAcrossProjects()throws Exception{bill(contract,null,"pending-project","2026-10",900,600);var result=workspace.view(Map.of());amount(summary(result),"settlementAmount",3900);amount(rows(result).get(0),"settlementAmount",1000);assertEquals(1,((List<?>)result.get("unassigned")).size());}
    @Test void clientParametersCannotExpandIdentityOrTenantAndAdministratorRemainsPersonal(){jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",other,customer);jdbc.update("UPDATE oa_delivery_project SET manager_user_id=? WHERE id=?",other,active);jdbc.update("DELETE FROM oa_delivery_project_member WHERE project_id=?",active);assertEquals(0,workspace.view(Map.of("userId",String.valueOf(other),"listStatus","all")).get("total"));assertThrows(ApiException.class,()->workspace.detail(active,Map.of()));login(1);assertEquals(0,workspace.view(Map.of("listStatus","all")).get("total"));login(actor);jdbc.update("UPDATE oa_delivery_project SET tenant_id=2 WHERE id=?",active);assertThrows(ApiException.class,()->workspace.detail(active,Map.of()));}
    @Test void migrationKeepsExistingMoneyGrantsButDoesNotGiveMoneyToProjectOnlyRoles(){
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='crm_personal_workspace_merge_v1'");jdbc.update("DELETE FROM sys_role_module_action WHERE role_id IN (?,?) AND module_id=341207",actor,other);jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id=341207",other);jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341208)",other);
        var boards=jdbc.queryForList("SELECT * FROM sys_module WHERE module_id IN(341112,341805,341304)");migration.run(null);migration.run(null);
        assertTrue(system.hasModuleAction(actor,341207,"view_business"));assertFalse(system.hasModuleAction(other,341207,"view_business"));assertTrue(system.hasModuleAccess(other,341207));assertEquals(1,jdbc.queryForObject("SELECT hidden FROM sys_module WHERE module_id=341208",Integer.class));assertEquals(boards,jdbc.queryForList("SELECT * FROM sys_module WHERE module_id IN(341112,341805,341304)"));
    }
}
