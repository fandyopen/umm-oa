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
    @Autowired CrmContractService contracts;
    @Autowired ContractListGuidanceService guidance;@Autowired com.seal.oa.delivery.ProjectSpaceService handovers;@Autowired PersonalWorkspaceService personalProjects;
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
    void grantLists(){for(long module:List.of(341201L,340352L))jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,?)",actor,module);}
    void grantHandovers(){jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341807)",actor);for(String action:List.of("add","edit"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341807,?)",actor,action);}
    Map<String,Object> guided(long id){var row=contracts.detail(id);guidance.enrich(List.of(row));return row;}
    Set<Long> ids(List<Map<String,Object>> rows){var ids=new HashSet<Long>();rows.forEach(row->ids.add(((Number)row.get("id")).longValue()));return ids;}
    @SuppressWarnings("unchecked") Map<String,String> drilldownQuery(Map<String,Object> result,String key){var query=new LinkedHashMap<String,String>();((Map<String,Object>)result.get(key)).forEach((k,v)->query.put(k,String.valueOf(v)));return query;}
    void assertDrilldown(Map<String,Object> result,String queryKey,String path,String countKey,Set<Long> expected)throws Exception{
        var request=get(path).header("Authorization","Bearer "+jwt.createToken(actor,"crm-space"+actor));drilldownQuery(result,queryKey).forEach(request::param);
        var response=json.readTree(mvc.perform(request).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));login(actor);
        assertEquals(200,response.path("code").asInt(),response.toString());assertEquals(expected.size(),response.path("total").asInt());assertEquals(expected.size(),((Number)summary(result).get(countKey)).intValue());
        var found=new HashSet<Long>();response.path("rows").forEach(row->found.add(row.path("id").asLong()));assertEquals(expected,found);
    }
    @Test void contractCountIncludesEveryStateAndTransferredCreationsWithoutInflatingFinancials()throws Exception{
        grantLists();var before=summary(workspace.view(Map.of()));var expected=new HashSet<Long>(Set.of(contract));
        for(String status:List.of("draft","pending","approved","active","completed","cancelled","void","terminated","rejected")){
            long id=contract(customer,"RELATION-"+status,false);jdbc.update("UPDATE oa_crm_contract SET status=?,amount=999999 WHERE id=?",status,id);expected.add(id);
        }
        long transferredCustomer=db.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('转交客户',?,'0','0')",other);
        for(String creator:List.of("crm-space"+actor,String.valueOf(actor))){long id=contract(transferredCustomer,"TRANSFER-"+creator,false);jdbc.update("UPDATE oa_crm_contract SET create_by=? WHERE id=?",creator,id);expected.add(id);}
        long deleted=contract(customer,"DELETED",false);jdbc.update("UPDATE oa_crm_contract SET deleted=1 WHERE id=?",deleted);
        contract(transferredCustomer,"SOMEONE-ELSE",false);
        var result=workspace.view(Map.of("listStatus","completed","startMonth","2026-10","endMonth","2026-10"));
        for(String key:List.of("signedAmount","settlementAmount","netReceivedAmount","grossMargin"))assertEquals(before.get(key),summary(result).get(key),key);
        assertDrilldown(result,"contractQuery","/project/crm/contracts","contractCount",expected);
    }
    @Test void approvedUnsignedContractCountsBeforeAnyProjectAndIgnoresMoneyPeriod()throws Exception{
        grantLists();long id=contract(customer,"APPROVED-NO-PROJECT",false);jdbc.update("UPDATE oa_crm_contract SET status='approved',create_by=? WHERE id=?","crm-space"+actor,id);
        var result=workspace.view(Map.of("keyword","APPROVED-NO-PROJECT","listStatus","cancelled","startMonth","2026-11","endMonth","2026-11"));
        assertEquals(0,result.get("total"));amount(summary(result),"signedAmount",0);amount(summary(result),"settlementAmount",0);
        assertDrilldown(result,"contractQuery","/project/crm/contracts","contractCount",Set.of(id));
    }
    @Test void contractProjectEntryFiltersListCountsFinancialsAndDrilldownsByContractIdentity()throws Exception{
        grantLists();long unrelated=contract(customer,"ANOTHER-CONTRACT",true);long extra=project(unrelated,customer,"OTHER-CONTRACT","active");bill(unrelated,extra,"other-contract-charge","2026-10",9999,100);
        var result=workspace.view(Map.of("contractId",String.valueOf(contract),"listStatus","all"));
        assertEquals(Set.of(active,draft,closed),ids(rows(result)));assertEquals(3,summary(result).get("projectCount"));amount(summary(result),"settlementAmount",3000);
        assertDrilldown(result,"contractQuery","/project/crm/contracts","contractCount",Set.of(contract));assertDrilldown(result,"customerQuery","/project/merchant/list","customerCount",Set.of(customer));
        var absent=workspace.view(Map.of("contractId","999999999","listStatus","all"));assertEquals(0,absent.get("total"));assertEquals(0,summary(absent).get("projectCount"));assertEquals(0,summary(absent).get("contractCount"));assertEquals(0,summary(absent).get("customerCount"));amount(summary(absent),"settlementAmount",0);
    }
    @Test void contractListProjectCountMatchesPersonalDestinationIncludingHistoricalStates()throws Exception{
        grantLists();project(contract,customer,"PAUSED","paused");project(contract,customer,"CANCELLED","cancelled");long deleted=project(contract,customer,"REMOVED","active");jdbc.update("UPDATE oa_delivery_project SET deleted=1 WHERE id=?",deleted);
        var row=guided(contract);assertEquals("customer",row.get("projectPerspective"));assertEquals(true,row.get("canViewProjects"));assertEquals(5L,row.get("projectCount"));
        assertEquals(((Number)row.get("projectCount")).intValue(),workspace.view(Map.of("contractId",String.valueOf(contract),"listStatus","all")).get("total"));
        mvc.perform(get("/project/crm/contracts").param("keyword","CRM-MERGE-C").header("Authorization","Bearer "+jwt.createToken(actor,"crm-space"+actor))).andExpect(jsonPath("$.rows[0].projectCount").value(5)).andExpect(jsonPath("$.rows[0].projectPerspective").value("customer"));login(actor);
    }
    @Test void overviewGuidanceUsesTheOverviewDataScopeWhilePersonalFallbackRemainsPersonal(){
        grantLists();jdbc.update("UPDATE oa_crm_contract SET create_by=? WHERE id=?","crm-space"+actor,contract);jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",other,customer);var personal=guided(contract);assertEquals(1L,personal.get("projectCount"));
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341802)",actor);jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'view_projects')",actor);
        var overview=guided(contract);assertEquals("overview",overview.get("projectPerspective"));assertEquals(3L,overview.get("projectCount"));
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341802",actor);assertEquals("customer",guided(contract).get("projectPerspective"));
        jdbc.update("UPDATE sys_role SET data_scope='5' WHERE role_id=?",actor);jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'view_projects')",actor);
        assertEquals(1L,guided(contract).get("projectCount"));
    }
    @Test void recruitmentDestinationCountsTheContractsNonRecruitmentProjectsWhenItsTypeFilterIsCleared(){
        grantLists();jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id=341207",actor);jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341306)",actor);
        var row=guided(contract);assertEquals("recruitment",row.get("projectPerspective"));assertEquals(3L,row.get("projectCount"));assertEquals(3,personalProjects.view("recruitment",Map.of("contractId",String.valueOf(contract),"listStatus","all","recruitmentRequired","")).get("total"));
    }
    @Test void guidanceRequiresSeparateProjectAndHandoverPermissionsAndDoesNotLeakOtherTenants()throws Exception{
        grantLists();jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id=341207",actor);var row=guided(contract);assertEquals(false,row.get("canViewProjects"));assertEquals(false,row.get("handoverCreatePermission"));assertEquals(false,row.get("canCreateHandover"));
        grantHandovers();assertEquals(true,guided(contract).get("canCreateHandover"));long foreignCustomer=db.insert("INSERT INTO oa_merchant(tenant_id,name,owner_user_id,status,public_pool) VALUES(2,'外企业客户',?,'0','0')",actor);long foreign=contract(foreignCustomer,"FOREIGN-GUIDANCE",true);jdbc.update("UPDATE oa_crm_contract SET tenant_id=2 WHERE id=?",foreign);
        assertFalse(handovers.handoverCreationBlocks(Set.of(foreign)).get(foreign).isBlank());
    }
    @Test void createHandoverGuidanceAndBackendBothBlockUnsignedFinishedAndRetiringContracts()throws Exception{
        grantLists();grantHandovers();assertEquals(true,guided(contract).get("canCreateHandover"));
        long unsigned=contract(customer,"NOT-SIGNED",false);var row=guided(unsigned);assertEquals(false,row.get("canCreateHandover"));assertEquals("签署生效后可创建交接单",row.get("handoverBlockedReason"));
        assertEquals(409,assertThrows(ApiException.class,()->handovers.saveStandaloneHandover(unsigned,Map.of("title","不能交接","data",Map.of()))).code());
        for(String state:List.of("completed","cancelled","void","terminated")){jdbc.update("UPDATE oa_crm_contract SET status=? WHERE id=?",state,contract);assertEquals(false,guided(contract).get("canCreateHandover"),state);}
        jdbc.update("UPDATE oa_crm_contract SET status='active' WHERE id=?",contract);
        long request=db.insert("INSERT INTO oa_workflow_request(tenant_id,module_id,action_code,title,status) VALUES(1,341201,'terminate','终止审批','running')");jdbc.update("UPDATE oa_crm_contract SET lifecycle_request_id=? WHERE id=?",request,contract);
        assertEquals(false,guided(contract).get("canCreateHandover"));assertFalse(((List<?>)handovers.handoverManagementOptions().get("contracts")).stream().anyMatch(c->((Number)((Map<?,?>)c).get("id")).longValue()==contract));
        assertEquals(409,assertThrows(ApiException.class,()->handovers.saveStandaloneHandover(contract,Map.of("title","不能绕过提示","data",Map.of()))).code());
    }
    @Test void existingHandoverDraftsAreCountedOnceAndOnlyEditableCurrentUserDraftsAreOffered()throws Exception{
        grantLists();grantHandovers();long latest=0;
        for(int i=0;i<2;i++)latest=db.insert("INSERT INTO oa_project_handover(tenant_id,contract_id,title,version_no,data_json,status,create_by) VALUES(1,?,'已有草稿',0,'{}','draft',?)",contract,actor);
        db.insert("INSERT INTO oa_project_handover(tenant_id,contract_id,title,version_no,data_json,status,create_by) VALUES(1,?,'他人草稿',0,'{}','draft',?)",contract,other);
        jdbc.update("UPDATE oa_project_handover SET create_time='2030-01-01' WHERE id=?",latest);
        var row=guided(contract);assertEquals(2,row.get("handoverDraftCount"));assertEquals(latest,row.get("handoverDraftId"));assertEquals(true,row.get("canCreateHandover"));
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341807 AND action_code='edit'",actor);assertEquals(0L,guided(contract).get("handoverDraftId"));
    }
    @Test void creatorCanReadTransferredContractButCannotChangeSomeoneElsesCustomer()throws Exception{
        grantLists();jdbc.update("UPDATE sys_role SET data_scope='5' WHERE role_id=?",actor);jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",other,customer);
        jdbc.update("UPDATE oa_crm_contract SET create_by=?,status='draft' WHERE id=?","crm-space"+actor,contract);
        assertEquals(contract,((Number)contracts.detail(contract).get("id")).longValue());
        assertTrue(contracts.list(Map.of("ownerUserId",String.valueOf(actor))).isEmpty());
        assertEquals(Set.of(contract),ids(contracts.list(Map.of("ownerUserId",String.valueOf(actor),"contractRelation","owner_or_creator"))));
        assertEquals(403,assertThrows(ApiException.class,()->contracts.update(contract,Map.of())).code());
        assertEquals(403,assertThrows(ApiException.class,()->contracts.rename(contract,Map.of("name","越权名称"))).code());
        assertDrilldown(workspace.view(Map.of()),"contractQuery","/project/crm/contracts","contractCount",Set.of(contract));
    }
    @Test void projectKeywordAndRoleFiltersKeepTheSameContractIdsOnDrilldown()throws Exception{
        grantLists();contract(customer,"UNRELATED-DRAFT",false);
        for(var filter:List.of(Map.of("keyword","项目A"),Map.of("role","owner"),Map.of("customerId",String.valueOf(customer),"recruitmentRequired","0")))
            assertDrilldown(workspace.view(filter),"contractQuery","/project/crm/contracts","contractCount",Set.of(contract));
        assertDrilldown(workspace.view(Map.of("recruitmentRequired","1")),"contractQuery","/project/crm/contracts","contractCount",Set.of());
    }
    @Test void linkedProjectDoesNotGrantFullContractOrCustomerReadOutsideDataScope()throws Exception{
        grantLists();jdbc.update("UPDATE sys_role SET data_scope='5' WHERE role_id=?",actor);jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",other,customer);jdbc.update("UPDATE oa_crm_contract SET create_by=? WHERE id=?","crm-space"+other,contract);
        var result=workspace.view(Map.of());assertEquals(1,summary(result).get("projectCount"));
        assertDrilldown(result,"contractQuery","/project/crm/contracts","contractCount",Set.of());
        assertDrilldown(result,"customerQuery","/project/merchant/list","customerCount",Set.of());
        assertEquals(403,assertThrows(ApiException.class,()->contracts.detail(contract)).code());
    }
    @Test void customerCardIncludesOwnedCustomersBeforeProjectsAndUsesProjectRelationshipFilters()throws Exception{
        grantLists();long owned=db.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('尚未建项目客户',?,'0','0')",actor);
        db.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('他人客户',?,'0','0')",other);
        assertDrilldown(workspace.view(Map.of()),"customerQuery","/project/merchant/list","customerCount",Set.of(customer,owned));
        assertDrilldown(workspace.view(Map.of("role","owner")),"customerQuery","/project/merchant/list","customerCount",Set.of(customer));
        assertDrilldown(workspace.view(Map.of("keyword","项目A")),"customerQuery","/project/merchant/list","customerCount",Set.of(customer));
    }
    @Test void drilldownsEnforceModuleTenantAndCurrentPerson()throws Exception{
        var result=workspace.view(Map.of());assertEquals(false,result.get("canViewContracts"));assertEquals(false,result.get("canViewCustomers"));
        mvc.perform(get("/project/crm/contracts").header("Authorization","Bearer "+jwt.createToken(actor,"crm-space"+actor))).andExpect(jsonPath("$.code").value(403));login(actor);
        grantLists();assertEquals(403,assertThrows(ApiException.class,()->contracts.list(Map.of("ownerUserId",String.valueOf(other),"contractRelation","portfolio"))).code());
        jdbc.update("UPDATE oa_crm_contract SET tenant_id=2,create_by=? WHERE id=?","crm-space"+actor,contract);
        assertTrue(contracts.list(Map.of("ownerUserId",String.valueOf(actor),"contractRelation","owner_or_creator")).isEmpty());
        assertEquals(403,assertThrows(ApiException.class,()->contracts.detail(contract)).code());
    }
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
