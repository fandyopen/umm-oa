package com.seal.oa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.*;
import com.seal.oa.common.ApiException;
import com.seal.oa.oa.*;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.SystemService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:personal_workspaces;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@AutoConfigureMockMvc @Transactional
class PersonalWorkspaceIntegrationTest {
    @Autowired PersonalWorkspaceService workspace;@Autowired PersonalWorkspaceMigration merge;@Autowired PersonalDashboardService legacy;@Autowired CrmPersonalWorkspaceMigration migration;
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
        for(long module:List.of(341804L,341306L)){
            jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,?)",actor,module);
            for(String code:List.of("view_business","view_profit"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,?,?)",actor,module,code);
        }
        for(long project:List.of(active,draft,closed))jdbc.update("UPDATE oa_delivery_project SET service_settings_json=?,service_settings_version=1 WHERE id=?",json.writeValueAsString(Map.of("serviceConfig",Map.of("recruitmentRequired",true))),project);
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

    @ParameterizedTest @ValueSource(strings={"delivery","recruitment"})
    void listAndSummaryShareRelationshipsButLifecycleOnlyFiltersList(String area){
        var result=workspace.view(area,Map.of());assertEquals(3,summary(result).get("projectCount"));assertEquals(1,result.get("total"));amount(summary(result),"settlementAmount",3000);
        var row=rows(result).get(0);assertEquals(active,((Number)row.get("id")).longValue());assertTrue(((Collection<?>)row.get("roleCodes")).containsAll(Set.of("sales","manager","owner")));amount(row,"grossMargin",300);
        var closedResult=workspace.view(area,Map.of("listStatus","completed"));assertEquals(closed,((Number)rows(closedResult).get(0).get("id")).longValue());amount(summary(closedResult),"settlementAmount",3000);
        assertFalse(jsonString(result).contains("13988889999"));
    }
    @ParameterizedTest @ValueSource(strings={"delivery","recruitment"})
    void monthsDoNotHideUnbilledProjectsAndUnknownCostsRemainUnknown(String area){
        var result=workspace.view(area,Map.of("startMonth","2026-11","endMonth","2026-11"));assertEquals(1,result.get("total"));assertEquals(3,summary(result).get("projectCount"));amount(rows(result).get(0),"settlementAmount",0);assertNull(rows(result).get(0).get("grossMargin"));assertEquals(true,rows(result).get(0).get("costPending"));
    }
    @ParameterizedTest @ValueSource(strings={"customer","delivery","recruitment"})
    void projectFiltersAndWorkflowProgressStayIndependentFromContractStatus(String area){
        jdbc.update("UPDATE oa_crm_contract SET status='terminated' WHERE id=?",contract);
        jdbc.update("UPDATE oa_delivery_project SET status='paused' WHERE id=?",active);
        var result=workspace.view(area,Map.of("listStatus","paused"));var row=rows(result).get(0);
        assertEquals("paused",row.get("lifecycleStatus"));assertEquals("terminated",row.get("contractStatus"));assertTrue(row.containsKey("executionProgress"));
        assertEquals(0,workspace.view(area,Map.of()).get("total"));
        jdbc.update("UPDATE oa_crm_contract SET status='completed' WHERE id=?",contract);
        jdbc.update("UPDATE oa_delivery_project SET status='active' WHERE id=?",active);
        long module=area.equals("customer")?341207:area.equals("delivery")?341804:341306;
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=? AND action_code='view_business'",actor,module);
        result=workspace.view(area,Map.of());assertEquals(1,result.get("total"));row=rows(result).get(0);
        assertEquals("active",row.get("lifecycleStatus"));assertEquals("completed",row.get("contractStatus"));assertFalse(row.containsKey("costAmount"));
        jdbc.update("UPDATE oa_crm_contract SET deleted=1 WHERE id=?",contract);
        assertEquals(1,((Number)rows(workspace.view(area,Map.of())).get(0).get("contractDeleted")).intValue());
    }
    @ParameterizedTest @ValueSource(strings={"delivery","recruitment"})
    void contractDrilldownRetainsOnlyTheChosenContractsRelatedProjects(String area)throws Exception{
        long unrelated=contract(customer,"UNRELATED-CONTRACT",true);long extra=project(unrelated,customer,"UNRELATED","active");bill(unrelated,extra,"unrelated-charge","2026-10",9999,100);
        var result=workspace.view(area,Map.of("contractId",String.valueOf(contract),"listStatus","all","recruitmentRequired",""));
        assertEquals(3,result.get("total"));assertTrue(rows(result).stream().allMatch(row->((Number)row.get("contractId")).longValue()==contract));amount(summary(result),"settlementAmount",3000);
        assertEquals(0,workspace.view(area,Map.of("contractId","999999999","listStatus","all")).get("total"));
    }
    @Test void recruitmentDefaultsToRecruitingAndExplicitClearIncludesOtherRelatedProjects()throws Exception{
        jdbc.update("UPDATE oa_delivery_project SET service_settings_json='{}',service_settings_version=0 WHERE id=?",active);
        assertEquals(0,workspace.view("recruitment",Map.of()).get("total"));assertEquals(2,summary(workspace.view("recruitment",Map.of())).get("projectCount"));
        var all=workspace.view("recruitment",Map.of("recruitmentRequired",""));assertEquals(1,all.get("total"));assertEquals(3,summary(all).get("projectCount"));amount(summary(all),"settlementAmount",3000);
    }
    @ParameterizedTest @ValueSource(strings={"delivery","recruitment"})
    void oldAndNewEndpointsEnforceFinancialGrantsWhileRetainingProjectAccess(String area)throws Exception{
        long module=area.equals("delivery")?341804:341306;
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=? AND action_code='view_business'",actor,module);
        var result=workspace.view(area,Map.of("canViewBusiness","true"));assertEquals(false,result.get("canViewBusiness"));assertEquals(false,result.get("canViewProfit"));assertFalse(summary(result).containsKey("settlementAmount"));assertFalse(rows(result).get(0).containsKey("costAmount"));assertFalse(rows(result).get(0).containsKey("accountedCommission"));
        assertThrows(ApiException.class,()->workspace.detail(area,active,Map.of()));assertThrows(ApiException.class,()->legacy.dashboard(area,Map.of()));assertThrows(ApiException.class,()->legacy.detail(area,active,Map.of()));
        for(String path:List.of("/workspace/projects/"+active,"","/projects/"+active))mvc.perform(get("/project/my-dashboard/"+area+path).header("Authorization","Bearer "+jwt.createToken(actor,"crm-space"+actor))).andExpect(jsonPath("$.code").value(403));login(actor);
        mvc.perform(get("/project/my-dashboard/"+area+"/workspace").header("Authorization","Bearer "+jwt.createToken(actor,"crm-space"+actor))).andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.data.canViewBusiness").value(false));login(actor);
    }
    @ParameterizedTest @ValueSource(strings={"delivery","recruitment"})
    void profitRemainsIndependentAndIdentityCannotBeSpoofed(String area){
        long module=area.equals("delivery")?341804:341306;
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=? AND action_code='view_profit'",actor,module);
        var result=workspace.view(area,Map.of());assertEquals(true,result.get("canViewBusiness"));assertFalse(summary(result).containsKey("grossMargin"));assertFalse(rows(result).get(0).containsKey("costAmount"));
        login(other);assertThrows(ApiException.class,()->workspace.view(area,Map.of("userId",String.valueOf(actor))));login(actor);
        jdbc.update("UPDATE oa_delivery_project SET tenant_id=2 WHERE id=?",active);assertThrows(ApiException.class,()->workspace.detail(area,active,Map.of()));
    }
    @ParameterizedTest @ValueSource(strings={"delivery","recruitment"})
    void projectScopeExcludesUnassignedCustomerAndOtherProjectMoney(String area)throws Exception{
        bill(contract,null,"unassigned-client","2026-10",9999,100);long hidden=project(contract,customer,"HIDDEN","active");jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",other,customer);bill(contract,hidden,"other-project","2026-10",8888,100);
        var result=workspace.view(area,Map.of());assertEquals(1,summary(result).get("projectCount"));amount(summary(result),"settlementAmount",1000);assertTrue(((List<?>)result.get("unassigned")).isEmpty());assertTrue(((List<?>)result.get("pendingCosts")).isEmpty());
    }
    @Test void recruitmentProgressAndDeliveryMonthlyFactsAreSafeAndAccurate()throws Exception{
        long job=db.insert("INSERT INTO oa_recruit_job(customer_id,contract_id,owner_user_id,title,code,headcount,create_by,collaborators_json,status) VALUES(?,?,?,'招聘岗位','MERGED-JOB',4,?,'[]','recruiting')",customer,contract,actor,actor);
        jdbc.update("INSERT INTO oa_delivery_project_job(project_id,job_id) VALUES(?,?)",active,job);
        long talent=db.insert("INSERT INTO oa_recruit_talent(owner_user_id,name,phone,create_by) VALUES(?,'候选人隐私','13933334444',?)",actor,actor);
        jdbc.update("INSERT INTO oa_recruit_application(job_id,talent_id,consultant_id,stage,actual_entry_date,guarantee_status) VALUES(?,?,?,'completed','2026-10-01','completed')",job,talent,actor);
        jdbc.update("INSERT INTO oa_project_monthly_fulfillment(tenant_id,project_id,service_month,status,details_json,create_by) VALUES(1,?,'2026-10','completed','{}',?)",active,actor);
        jdbc.update("INSERT INTO oa_project_monthly_fulfillment(tenant_id,project_id,service_month,status,details_json,create_by) VALUES(1,?,'2026-11','pending','{}',?)",active,actor);
        var result=workspace.view("recruitment",Map.of());var row=rows(result).get(0);assertEquals(1,((Number)row.get("candidateCount")).intValue());assertEquals(4,((Number)row.get("headcount")).intValue());assertEquals(1,((Number)row.get("hired")).intValue());assertEquals(1,((Number)row.get("guaranteed")).intValue());assertFalse(jsonString(result).contains("候选人隐私"));
        row=rows(workspace.view("delivery",Map.of())).get(0);assertEquals("2026-11",row.get("latestFulfillmentMonth"));assertEquals("pending",row.get("latestFulfillmentStatus"));assertFalse(row.containsKey("detailsJson"));
        long attribution=db.insert("INSERT INTO oa_commission_attribution(tenant_id,customer_id,contract_id,job_id,rule_id,rule_json,participants_json,business_kind,basis_date,reason,create_by,status) VALUES(1,?,?,?,1,'{}','[]','first','2026-10-01','',1,'confirmed')",customer,contract,job);
        long batch=db.insert("INSERT INTO oa_commission_batch(tenant_id,period,cutoff_date,status,signature,scope_json,create_by) VALUES(1,'2026-10','2026-10-31','approved','merged-test','[]',1)");
        for(String side:List.of("delivery","development"))jdbc.update("INSERT INTO oa_commission_line(batch_id,attribution_id,user_id,side,amount,snapshot_json) VALUES(?,?,?,?,?,'{}')",batch,attribution,actor,side,side.equals("delivery")?120:999);
        result=workspace.view("recruitment",Map.of());amount(summary(result),"accountedCommission",120);amount(rows(result).get(0),"accountedCommission",120);
    }
    @Test void migrationIsIdempotentPreservesLegacyActionsAndLeavesDepartmentsAlone(){
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='delivery_recruitment_personal_workspace_merge_v1'");
        var departments=jdbc.queryForList("SELECT * FROM sys_module WHERE module_id IN(341112,341805,341304)");
        for(long[] modules:List.of(new long[]{341804,341305},new long[]{341306,341307})){
            jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,?)",other,modules[1]);
            jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=? AND action_code='view_business'",actor,modules[0]);
        }
        var actions=jdbc.queryForList("SELECT * FROM sys_module_action WHERE module_id IN(341305,341307)");merge.run(null);merge.run(null);
        for(long[] modules:List.of(new long[]{341804,341305},new long[]{341306,341307})){
            assertTrue(system.hasModuleAction(actor,modules[0],"view_business"));assertTrue(system.hasModuleAccess(other,modules[0]));assertFalse(system.hasModuleAction(other,modules[0],"view_business"));assertFalse(system.hasModuleAction(other,modules[0],"view_profit"));assertEquals(1,jdbc.queryForObject("SELECT hidden FROM sys_module WHERE module_id=?",Integer.class,modules[1]));
        }
        assertEquals(actions,jdbc.queryForList("SELECT * FROM sys_module_action WHERE module_id IN(341305,341307)"));assertEquals(departments,jdbc.queryForList("SELECT * FROM sys_module WHERE module_id IN(341112,341805,341304)"));
    }
    String jsonString(Object result){try{return json.writeValueAsString(result);}catch(Exception e){throw new RuntimeException(e);}}
}
