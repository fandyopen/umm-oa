package com.seal.oa.delivery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.app.AppController;
import com.seal.oa.auth.*;
import com.seal.oa.common.ApiException;
import com.seal.oa.hr.*;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:space_permissions;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@AutoConfigureMockMvc @Transactional
class ProjectSpacePermissionIntegrationTest {
    @Autowired JdbcTemplate jdbc; @Autowired RecruitmentService db; @Autowired ObjectMapper json;
    @Autowired SystemService system; @Autowired ModuleActionService grants; @Autowired ModuleService modules;
    @Autowired AppController app; @Autowired ProjectSpacePermissionMigration migration;
    @Autowired ProjectSpaceService space; @Autowired DeliveryProjectService projects;
    @Autowired ProjectWorkforceService people; @Autowired ProjectPayrollSourceService payroll; @Autowired ProjectMonthlyService months;
    @Autowired ProjectSpaceAccessService access; @Autowired MockMvc mvc; @Autowired JwtService jwt;
    @Autowired com.seal.oa.system.BusinessReadPermissionMigration readMigration;
    @Autowired com.seal.oa.oa.CrmContractService contracts;
    @Autowired ProjectPayrollGuidanceService payrollGuidance;
    final long pm=97501, stranger=97502, sales=97503;
    final List<String> codes=List.of("launch_submit","month_complete","monthly_manage","payroll_source","recruit_staff","service_void","space_files","space_members","workforce");
    long customer,contract,project,other;

    @BeforeEach void setup() throws Exception {
        for(long user:List.of(pm,stranger,sales)) {
            jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag) VALUES(?,1,330,?,?,'unused','0','0')",user,"space_permission"+user,"空间权限"+user);
            jdbc.update("INSERT INTO sys_role(role_id,tenant_id,role_name,role_key,data_scope,status,del_flag) VALUES(?,1,?,?,'1','0','0')",user,"空间权限"+user,"space_permission"+user);
            jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",user,user);
            for(long module:List.of(341804L,341808L))jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,?)",user,module);
            for(String code:codes)jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,?)",user,code);
        }
        customer=db.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('空间独立授权客户',?,'0','0')",sales);
        contract=db.insert("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,status,effective_version,billing_mode,start_date,end_date,terms_json) VALUES(?,'SPACE-PERMISSION-CONTRACT','独立授权合同','','active',1,'monthly',?,?,'[]')",customer,LocalDate.now().withDayOfMonth(1),LocalDate.now().plusYears(1));
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,status,snapshot_json,submit_user_id,approval_user_id) VALUES(?,1,'active',?,1,1)",contract,json.writeValueAsString(Map.of("amount",0,"billingMode","monthly","serviceConfig",Map.of("recruitmentRequired",false,"payrollService",true))));
        project=project(pm,"SPACE-PERMISSION-A");other=project(stranger,"SPACE-PERMISSION-B");login(pm);
    }
    long project(long manager,String code) {return db.insert("INSERT INTO oa_delivery_project(customer_id,contract_id,name,code,manager_user_id,target_date,status,create_by) VALUES(?,?,?,?,?,?,'active',?)",customer,contract,code,code,manager,LocalDate.now().plusMonths(1),sales);}
    void login(long user){AuthContext.set(new AuthContext.CurrentUser(user,user==1?"13610316814":"space_permission"+user));}
    @AfterEach void clear(){AuthContext.clear();}
    Map<String,Object> assignment(){return Map.of("deptId",jdbc.queryForObject("SELECT MIN(dept_id) FROM sys_dept WHERE dept_type='outsourced' AND status='0'",Long.class),"initialPassword","test-password-97501","rows",List.of(Map.of("name","空间测试员工","phone","13897501001","positionName","测试服务岗位","startDate",LocalDate.now().withDayOfMonth(1).toString())));}
    @SuppressWarnings("unchecked") List<Map<String,Object>> children(Map<String,Object> row){return (List<Map<String,Object>>)row.getOrDefault("children",List.of());}
    List<Map<String,Object>> flatten(List<Map<String,Object>> roots){var out=new ArrayList<Map<String,Object>>();for(var r:roots){out.add(r);out.addAll(flatten(children(r)));}return out;}

    private void grantEvent(long role, String action) {
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,?)",role,action);
    }

    @Test void eventsUseExistingSpaceHttpAccessAndRoleGrouping() throws Exception {
        assertEquals(341808, ProjectSpacePermissions.group(341802,"view_events"));
        assertEquals("view", grants.action(341802,"view_events").get("permissionCategory"));
        assertEquals("operation", grants.action(341802,"space_events").get("permissionCategory"));
        grantEvent(pm,"space_events");
        String auth="Bearer "+jwt.createToken(pm,"space_permission"+pm);
        String path="/project/delivery/projects/"+project+"/space";
        String payload=json.writeValueAsString(node(0,"交接会议","2026-12-10 14:30"));
        var added=mvc.perform(post(path+"/events").header("Authorization",auth)
                        .contentType("application/json").content(payload))
                .andExpect(jsonPath("$.code").value(200)).andReturn();
        long id=json.readTree(added.getResponse().getContentAsByteArray()).path("data").path("id").asLong();
        assertTrue(id>0);
        mvc.perform(put(path+"/events/"+id).header("Authorization",auth).contentType("application/json")
                        .content(json.writeValueAsString(node(0,"客户确认","2026-12-10 15:30"))))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(get(path).header("Authorization",auth))
                .andExpect(jsonPath("$.data.canViewEvents").value(true))
                .andExpect(jsonPath("$.data.eventNodes[0].eventAt").value("2026-12-10 15:30"))
                .andExpect(jsonPath("$.data.eventNodes[0].revision").value(2));
        mvc.perform(delete(path+"/events/"+id).param("revision","2").header("Authorization",auth))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(get(path).header("Authorization",auth))
                .andExpect(jsonPath("$.data.eventNodes").isEmpty());
    }

    private Map<String,Object> node(long parent, String name, String time) {
        return Map.of("parentId",parent,"nodeName",name,"eventAt",time,"eventType","客户沟通",
                "status","doing","remark","核对方案","revision",1);
    }

    @Test void eventTreeRetainsTimesAndProtectsDescendantsAndConcurrentEdits() {
        grantEvent(pm,"space_events");
        var root = node(0,"启动","2026-07-01 09:30");
        long id = (long) space.saveEvent(project,null,root).get("id");
        long child = (long) space.saveEvent(project,null,node(id,"回访","2026-07-06 10:15")).get("id");
        space.saveEvent(project,null,node(id,"确认需求","2026-07-02 14:00"));
        var view = space.view(project);
        assertEquals(true,view.get("canManageEvents"));
        var nodes = children(Map.of("children",view.get("eventNodes")));
        assertEquals(List.of("启动","确认需求","回访"),nodes.stream().map(row -> row.get("nodeName")).toList());
        assertEquals(id,nodes.get(2).get("parentId"));
        assertEquals("2026-07-06 10:15",nodes.get(2).get("eventAt"));
        assertEquals(400,assertThrows(ApiException.class,()->space.saveEvent(project,id,node(child,"循环","2026-07-03 10:30"))).code());
        assertEquals(400,assertThrows(ApiException.class,()->space.saveEvent(project,null,node(0,"错误时间","2026-02-30 10:30"))).code());
        assertEquals(409,assertThrows(ApiException.class,()->space.deleteEvent(project,id,1)).code());
        space.saveEvent(project,child,node(0,"独立回访","2026-07-04 09:30"));
        assertEquals(409,assertThrows(ApiException.class,()->space.saveEvent(project,child,root)).code());
        assertEquals(409,assertThrows(ApiException.class,()->space.deleteEvent(project,child,1)).code());
        space.deleteEvent(project,child,2);
        assertEquals(2,((List<?>)space.view(project).get("eventNodes")).size());
    }

    @Test void eventNodesRequireAccessToTheExactProjectAndRespectReadOnlyState() {
        var body=node(0,"合同交接","2026-07-01 09:30");
        grantEvent(pm,"space_events");
        long id=(long)space.saveEvent(project,null,body).get("id");
        assertEquals(403,assertThrows(ApiException.class,()->space.saveEvent(other,null,body)).code());
        login(sales);
        assertFalse(space.view(project).containsKey("eventNodes"));
        grantEvent(sales,"view_events");
        assertEquals(1,((List<?>)space.view(project).get("eventNodes")).size());
        assertEquals(403,assertThrows(ApiException.class,()->space.deleteEvent(project,id,1)).code());
        login(1);
        assertEquals(400,assertThrows(ApiException.class,()->space.saveEvent(other,null,node(id,"跨项目","2026-07-01 09:30"))).code());
        assertEquals(404,assertThrows(ApiException.class,()->space.deleteEvent(other,id,1)).code());
        jdbc.update("UPDATE oa_delivery_project SET status='paused' WHERE id=?",project);
        assertEquals(false,space.view(project).get("canManageEvents"));
        assertEquals(409,assertThrows(ApiException.class,()->space.saveEvent(project,id,body)).code());
    }

    @Test void managerCanUseOwnSpaceEmployeesPayrollAndMonthsWithoutOverview() {
        assertFalse(system.hasModuleAccess(pm,341802));
        var view=space.view(project);assertEquals(true,view.get("personalView"));
        for(String flag:List.of("canManagePeople","canViewPeople","canManagePayroll","canViewPayroll","canManageFiles","canManageMembers"))assertEquals(true,view.get(flag),flag);
        assertEquals(true,((Map<?,?>)view.get("launch")).get("canSubmit"));
        people.associate(project,assignment());var staff=people.roster(project);assertEquals(1,staff.size());
        var saved=payroll.save(project,Map.of("serviceMonth",YearMonth.now().toString(),"details",Map.of("rows",List.of(Map.of("userId",staff.get(0).get("userId"),"grossPay",5000,"incomeTax",0)))));
        assertEquals("draft",saved.get("status"));assertEquals(1,payroll.list(project).size());
        months.save(project,Map.of("serviceMonth",YearMonth.now().toString()));
        assertEquals(true,months.view(project).get("canManage"));
        space.file(project,Map.of("name","测试说明","url","/profile/space-permissions/test.txt"));
        space.members(project,Map.of("userIds",List.of(sales)));
        assertFalse(system.permissions(pm).contains("delivery:project:list"));
        assertTrue(system.buttonConfigurations(system.requireCurrentUser()).stream().anyMatch(r->"launch_submit".equals(r.get("actionCode"))));
    }
    @Test void allDataScopeDoesNotPermitReadingOrWritingAnotherManagersProject() {
        assertEquals(403,assertThrows(ApiException.class,()->space.view(other)).code());
        assertEquals(403,assertThrows(ApiException.class,()->people.roster(other)).code());
        assertEquals(403,assertThrows(ApiException.class,()->people.associate(other,assignment())).code());
        assertEquals(403,assertThrows(ApiException.class,()->payroll.save(other,Map.of())).code());
        assertEquals(403,assertThrows(ApiException.class,()->months.save(other,Map.of())).code());
        assertEquals(403,assertThrows(ApiException.class,()->space.file(other,Map.of("name","x","url","/profile/test.txt"))).code());
    }
    @Test void salesAndCollaborationAllowReadingButNotStaffOrPayrollMutation() {
        login(sales);assertNotNull(space.view(project));
        assertEquals(false,space.view(project).get("canManagePeople"));
        assertEquals(403,assertThrows(ApiException.class,()->people.associate(project,assignment())).code());
        assertEquals(403,assertThrows(ApiException.class,()->payroll.save(project,Map.of())).code());
        login(pm);jdbc.update("INSERT INTO oa_delivery_project_member(project_id,user_id,member_role) VALUES(?,?,'collaborator')",project,stranger);
        login(stranger);assertNotNull(space.view(project));assertEquals(403,assertThrows(ApiException.class,()->people.associate(project,assignment())).code());
    }
    @Test void savingSpaceActionsNeverRegrantsOverviewAndExplicitOverviewCanBeSavedIndependently() {
        grants.syncRole(pm,List.of(341804),codes.stream().map(c->"action:341802:"+c).toList());
        assertTrue(system.hasModuleAccess(pm,341808));assertFalse(system.hasModuleAccess(pm,341802));
        assertEquals(codes.size(),grants.roleActions(pm).size());
        grants.syncRole(pm,List.of(341802,341804),List.of("action:341802:view_projects","action:341802:workforce"));
        assertTrue(system.hasModuleAccess(pm,341802));assertTrue(system.hasModuleAccess(pm,341808));
    }
    @Test void migrationRetainsActionsFlowsScopesAndGenuineOverviewManagersAndIsIdempotent() {
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341802),(?,341802)",pm,stranger);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'view_projects')",stranger);
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key=?",ProjectSpacePermissionMigration.KEY);
        var before=jdbc.queryForList("SELECT * FROM sys_role_module_action ORDER BY role_id,module_id,action_code");
        var flows=jdbc.queryForList("SELECT * FROM oa_module_action_flow ORDER BY id");
        migration.run(null);migration.run(null);
        assertFalse(system.hasModuleAccess(pm,341802));assertTrue(system.hasModuleAccess(stranger,341802));
        assertEquals("1",jdbc.queryForObject("SELECT data_scope FROM sys_role WHERE role_id=?",String.class,pm));
        assertEquals(before,jdbc.queryForList("SELECT * FROM sys_role_module_action ORDER BY role_id,module_id,action_code"));
        assertEquals(flows,jdbc.queryForList("SELECT * FROM oa_module_action_flow ORDER BY id"));
    }
    @Test void roleAndModuleTreesGroupSpaceActionsWithoutChangingTheirCanonicalIdentity() {
        login(1);var management=flatten(modules.managementTree(1L));
        var group=management.stream().filter(r->"module:341808".equals(r.get("key"))).findFirst().orElseThrow();
        assertEquals(true,group.get("permissionGroup"));
        assertTrue(children(group).stream().anyMatch(r->"action:341802:workforce".equals(r.get("key"))));
        assertTrue(children(group).stream().allMatch(r->((Number)r.get("moduleId")).longValue()==341802));
        var overview=management.stream().filter(r->"module:341802".equals(r.get("key"))).findFirst().orElseThrow();
        assertTrue(children(overview).stream().noneMatch(r->codes.contains(r.get("actionCode"))));
        @SuppressWarnings("unchecked") var roleTree=flatten((List<Map<String,Object>>)app.modulePermissionTree(Map.of("roleId",String.valueOf(pm))).get("menus"));
        var roleGroup=roleTree.stream().filter(r->Objects.equals(r.get("id"),341808L)).findFirst().orElseThrow();
        assertTrue(children(roleGroup).stream().anyMatch(r->"action:341802:launch_submit".equals(r.get("id"))));
    }
    @Test void routesHideOverviewAndHttpAccessStillEnforcesTheBoundary() throws Exception {
        var routers=flatten(modules.routers(1L,false,Set.copyOf(system.permissions(pm)),modules.roleModuleIds(pm)));
        assertTrue(routers.stream().noneMatch(r->Objects.equals(r.get("moduleId"),341802L)));
        assertEquals(true,routers.stream().filter(r->Objects.equals(r.get("moduleId"),341808L)).findFirst().orElseThrow().get("hidden"));
        String bearer="Bearer "+jwt.createToken(pm,"space_permission"+pm);
        mvc.perform(get("/project/delivery/projects").header("Authorization",bearer)).andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/project/delivery/projects/"+project+"/space").header("Authorization",bearer)).andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/project/delivery/projects/"+other+"/workforce").header("Authorization",bearer)).andExpect(jsonPath("$.code").value(403));
    }
    @Test void handlerAndOverviewManagerKeepOnlyTheirGrantedOperations() {
        jdbc.update("UPDATE oa_delivery_project SET handler_user_id=? WHERE id=?",stranger,project);
        login(stranger);assertEquals(true,space.view(project).get("canManagePeople"));assertEquals(false,space.view(project).get("canManageMembers"));
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341802 AND action_code='workforce'",stranger);
        assertEquals(403,assertThrows(ApiException.class,()->people.associate(project,assignment())).code());
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341802)",sales);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'view_projects')",sales);
        login(sales);assertEquals(true,space.view(project).get("canManagePeople"));assertTrue(access.overview(projects.workforceProject(project),sales));
    }

    @Test void salesCanReadEmployeesWithoutAnyOperationOrOverviewPermission() {
        people.associate(project,assignment());
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=?",sales);
        for(String view:List.of("view_space","view_workforce","view_jobs","view_monthly","view_files","view_members"))
            jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,?)",sales,view);
        login(sales);
        var response=space.view(project);
        assertEquals(true,response.get("canViewPeople"));assertEquals(false,response.get("canViewPayroll"));
        assertEquals(true,response.get("readOnlyAccess"));assertFalse(response.containsKey("internalPeople"));
        assertFalse(system.hasModuleAccess(sales,341802));
        assertEquals(1,people.roster(project).size());assertEquals(false,people.options(project).get("canManage"));
        for(String flag:List.of("canManagePeople","canManagePayroll","canManageMembers","canManageFiles","canOnboard","canManageRecruitment"))assertEquals(false,response.get(flag),flag);
        assertEquals(403,assertThrows(ApiException.class,()->people.associate(project,assignment())).code());
        assertEquals(403,assertThrows(ApiException.class,()->payroll.list(project)).code());
        assertEquals(403,assertThrows(ApiException.class,()->payroll.save(project,Map.of())).code());
        assertEquals(403,assertThrows(ApiException.class,()->space.members(project,Map.of("userIds",List.of()))).code());
        assertEquals(403,assertThrows(ApiException.class,()->space.file(project,Map.of())).code());
        assertEquals(403,assertThrows(ApiException.class,()->months.save(project,Map.of())).code());
        assertNotNull(months.view(project));
    }

    @Test void sensitivePayrollViewDoesNotAllowPayrollWritesAndCannotExpandProjectScope() {
        people.associate(project,assignment());var staff=people.roster(project);
        payroll.save(project,Map.of("serviceMonth",YearMonth.now().toString(),"details",Map.of("rows",List.of(Map.of("userId",staff.get(0).get("userId"),"grossPay",5000,"incomeTax",0)))));
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=?",sales);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'view_payroll')",sales);
        long foreign=db.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('无关项目客户',?,'0','0')",stranger);
        jdbc.update("UPDATE oa_delivery_project SET customer_id=?,create_by=? WHERE id=?",foreign,stranger,other);
        login(sales);assertEquals(1,payroll.list(project).size());
        assertEquals(403,assertThrows(ApiException.class,()->payroll.save(project,Map.of())).code());
        assertEquals(403,assertThrows(ApiException.class,()->payroll.list(other)).code());
    }

    @Test void relatedUserDoesNotReceiveUnGrantedSpaceSectionsInAggregateResponse() {
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=?",sales);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'view_space')",sales);
        login(sales);var response=space.view(project);
        for(String flag:List.of("canViewPeople","canViewPayroll","canViewHandover","canViewJobs","canViewMonthly","canViewFiles","canViewMembers"))assertEquals(false,response.get(flag),flag);
        assertEquals(List.of(),response.get("handovers"));assertFalse(response.containsKey("files"));assertFalse(response.containsKey("internalMembers"));
        assertEquals(403,assertThrows(ApiException.class,()->people.roster(project)).code());
        assertEquals(403,assertThrows(ApiException.class,()->months.view(project)).code());
    }

    @Test void pageOnlyGrantsAcrossBusinessModulesAllowReadingAndRejectWriting() throws Exception {
        grants.syncRole(sales,List.of(341201,341302,341303,341002,341400),List.of());
        String bearer="Bearer "+jwt.createToken(sales,"space_permission"+sales);
        login(sales);contracts.list(Map.of());
        for(String path:List.of("/project/crm/contracts","/project/recruitment/talents","/project/recruitment/applications","/project/hr/employees","/project/crm/finance/monthly-settlements"))
            mvc.perform(get(path).header("Authorization",bearer)).andExpect(jsonPath("$.code").value(200));
        for(String path:List.of("/project/crm/contracts","/project/recruitment/talents","/project/recruitment/applications","/project/crm/finance/monthly-settlements","/project/hr/employees/"+pm+"/salary"))
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path).contentType("application/json").content("{}").header("Authorization",bearer)).andExpect(jsonPath("$.code").value(403));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/project/hr/employees/"+pm).contentType("application/json").content("{}").header("Authorization",bearer)).andExpect(jsonPath("$.code").value(403));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/project/recruitment/tasks/1/complete").contentType("application/json").content("{}").header("Authorization",bearer)).andExpect(jsonPath("$.code").value(403));
    }

    @Test void migrationPreservesOldOperationsAndFlowDefinitionsWithoutGrantingSalesSensitiveReads() {
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key=?",com.seal.oa.system.BusinessReadPermissionMigration.KEY);
        var before=jdbc.queryForList("SELECT role_id,module_id,action_code FROM sys_role_module_action ORDER BY role_id,module_id,action_code");
        var flows=jdbc.queryForList("SELECT * FROM oa_module_action_flow ORDER BY id");
        var scopes=jdbc.queryForList("SELECT role_id,data_scope FROM sys_role ORDER BY role_id");
        readMigration.run(null);var once=jdbc.queryForList("SELECT role_id,module_id,action_code FROM sys_role_module_action ORDER BY role_id,module_id,action_code");
        readMigration.run(null);
        assertTrue(once.containsAll(before));assertEquals(once,jdbc.queryForList("SELECT role_id,module_id,action_code FROM sys_role_module_action ORDER BY role_id,module_id,action_code"));
        assertEquals(flows,jdbc.queryForList("SELECT * FROM oa_module_action_flow ORDER BY id"));assertEquals(scopes,jdbc.queryForList("SELECT role_id,data_scope FROM sys_role ORDER BY role_id"));
        assertFalse(system.hasModuleAction(sales,341802,"view_payroll"));assertFalse(system.hasModuleAction(sales,341802,"view_workforce"));
    }

    @Test void permissionMetadataAndMultiRoleSourcesExplainReadAndOperationGrants() throws Exception {
        assertEquals("operation",grants.action(341802,"workforce").get("permissionCategory"));
        assertEquals("view",grants.action(341802,"view_workforce").get("permissionCategory"));
        assertEquals("sensitive",grants.action(341802,"view_payroll").get("permissionCategory"));
        assertTrue(String.valueOf(grants.action(341802,"recruit_staff").get("entryLocation")).contains("确定"));
        String admin="Bearer "+jwt.createToken(1L,"13610316814");
        mvc.perform(get("/system/permissions/sources").param("account","space_permission"+sales).header("Authorization",admin))
                .andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.data.roles[0].roleName").exists()).andExpect(jsonPath("$.data.grants[0].permissionCategory").exists());
        String bearer="Bearer "+jwt.createToken(sales,"space_permission"+sales);
        mvc.perform(get("/system/permissions/sources").param("account","space_permission"+pm).header("Authorization",bearer)).andExpect(jsonPath("$.code").value(403));
    }

    @Test void completedFulfillmentReleasesPreparedWagesToHrWithoutWaitingForCustomerBill(){
        people.associate(project,assignment());var staff=people.roster(project);
        var source=payroll.save(project,Map.of("serviceMonth",YearMonth.now().toString(),"details",Map.of("rows",List.of(Map.of("userId",staff.get(0).get("userId"),"grossPay",5000,"incomeTax",100)))));
        long sourceId=((Number)source.get("id")).longValue();assertEquals("draft",source.get("status"));
        login(1);assertEquals(409,assertThrows(ApiException.class,()->payroll.generate(project,sourceId,Map.of("revision",0))).code());
        login(pm);var month=months.save(project,Map.of("serviceMonth",YearMonth.now().toString()));
        var payload=new LinkedHashMap<String,Object>(Map.of("projectId",project,"fulfillmentId",month.get("id"),"revision",month.get("revision")));
        months.execute(new com.seal.oa.workflow.WorkflowActionContext(0,341802,"month_complete","delivery.project.month_complete",Map.of(),payload,pm,"space_permission"+pm));
        assertEquals("submitted",jdbc.queryForObject("SELECT status FROM oa_project_payroll_source WHERE id=?",String.class,sourceId));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract_monthly_settlement WHERE project_id=?",Integer.class,project));
        assertEquals("completed",jdbc.queryForObject("SELECT status FROM oa_project_monthly_fulfillment WHERE id=?",String.class,month.get("id")));
        login(1);assertTrue(payroll.sources().stream().anyMatch(row->((Number)row.get("id")).longValue()==sourceId));
        var generated=payroll.generate(project,sourceId,Map.of("revision",1));long batch=((Number)generated.get("payrollId")).longValue();
        assertEquals(4900,jdbc.queryForObject("SELECT net_amount FROM oa_hr_payroll_item WHERE payroll_id=?",java.math.BigDecimal.class,batch).intValue());
        assertEquals(true,payroll.generate(project,sourceId,Map.of("revision",1)).get("existing"));
        var state=guidanceRow(project);assertEquals("generated",state.get("state"));assertEquals(batch,((Number)state.get("payrollId")).longValue());assertEquals(true,state.get("canViewPayroll"));assertEquals(false,state.get("canGenerate"));assertTrue(state.get("reason").toString().contains("草稿"));
        long batches=jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll",Long.class),todos=jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo",Long.class),history=jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_history",Long.class);
        guidanceRow(project);guidanceRow(project);assertEquals(batches,jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll",Long.class));assertEquals(todos,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo",Long.class));assertEquals(history,jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_history",Long.class));
    }
    @SuppressWarnings("unchecked") Map<String,Object> guidanceRow(long id){return ((List<Map<String,Object>>)payrollGuidance.overview(YearMonth.now().toString()).get("rows")).stream().filter(r->((Number)r.get("projectId")).longValue()==id).findFirst().orElseThrow();}
    @Test void payrollGuidanceIdentifiesMissingPeopleWagesAndFulfillmentAndKeepsTheBillingProcessIndependent(){
        login(1);assertEquals("missing_people",guidanceRow(project).get("state"));
        login(pm);people.associate(project,assignment());var staff=people.roster(project);login(1);var missing=guidanceRow(project);assertEquals("missing_wages",missing.get("state"));assertEquals("people",missing.get("nextTab"));assertEquals(true,missing.get("canOpenProject"));
        login(pm);var saved=payroll.save(project,Map.of("serviceMonth",YearMonth.now().toString(),"details",Map.of("rows",List.of(Map.of("userId",staff.get(0).get("userId"),"grossPay",5000)))));login(1);
        var blocked=guidanceRow(project);assertEquals("awaiting_fulfillment",blocked.get("state"));assertEquals("monthly",blocked.get("nextTab"));assertFalse(String.valueOf(blocked.get("reason")).contains("账单"));assertEquals(false,blocked.get("canGenerate"));
        login(pm);var month=months.save(project,Map.of("serviceMonth",YearMonth.now().toString()));months.execute(new com.seal.oa.workflow.WorkflowActionContext(0,341802,"month_complete","delivery.project.month_complete",Map.of(),new LinkedHashMap<>(Map.of("projectId",project,"fulfillmentId",month.get("id"),"revision",month.get("revision"))),pm,"space_permission"+pm));login(1);
        assertEquals("ready",guidanceRow(project).get("state"));assertEquals(true,guidanceRow(project).get("canGenerate"));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract_monthly_settlement WHERE project_id=?",Integer.class,project));
        jdbc.update("UPDATE oa_project_payroll_source SET status='rejected' WHERE id=?",saved.get("id"));assertEquals("returned",guidanceRow(project).get("state"));assertEquals("people",guidanceRow(project).get("nextTab"));
    }
    @SuppressWarnings("unchecked") @Test void payrollGuidanceRequiresHrPermissionAndDoesNotExposeProjectsOutsideTheHrDataScope(){
        assertEquals(403,assertThrows(ApiException.class,()->payrollGuidance.overview(YearMonth.now().toString())).code());
        login(1);jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341005)",stranger);jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341005,'generate')",stranger);jdbc.update("UPDATE sys_role SET data_scope='5' WHERE role_id=?",stranger);
        login(stranger);var rows=(List<Map<String,Object>>)payrollGuidance.overview(YearMonth.now().toString()).get("rows");assertTrue(rows.stream().anyMatch(r->((Number)r.get("projectId")).longValue()==other));assertTrue(rows.stream().noneMatch(r->((Number)r.get("projectId")).longValue()==project));
        login(1);jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id IN (341804,341808)",stranger);jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341802",stranger);login(stranger);assertEquals(false,guidanceRow(other).get("canOpenProject"));
        login(1);assertEquals(400,assertThrows(ApiException.class,()->payrollGuidance.overview("2026-99")).code());
    }
    @Test void payrollGuidanceExplainsProjectsWithoutPayrollAndRetainsGeneratedLegacyForms(){
        login(1);jdbc.update("UPDATE oa_delivery_project SET service_settings_version=1,service_settings_json=? WHERE id=?",db.json(Map.of("serviceConfig",Map.of("recruitmentRequired",false,"payrollService",false))),other);assertEquals("not_required",guidanceRow(other).get("state"));
        long wage=db.insert("INSERT INTO oa_hr_payroll(period,batch_type,rules_json,status,create_by,reason) VALUES(?,'project',?,'draft',1,'历史工资')",YearMonth.now().toString(),db.json(Map.of("projectId",project)));
        db.insert("INSERT INTO oa_project_service_form(project_id,service_month,settlement_template,contract_version,details_json,status,payroll_id,create_by) VALUES(?,?,'unit_price_quantity',1,?,'active',?,1)",project,YearMonth.now().toString(),db.json(Map.of("serviceConfig",Map.of("payrollService",true))),wage);
        var state=guidanceRow(project);assertEquals("legacy",state.get("sourceKind"));assertEquals("generated",state.get("state"));assertEquals(wage,((Number)state.get("payrollId")).longValue());
    }
}
