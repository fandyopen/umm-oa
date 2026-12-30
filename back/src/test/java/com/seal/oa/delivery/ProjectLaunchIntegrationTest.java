package com.seal.oa.delivery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.*;
import com.seal.oa.common.ApiException;
import com.seal.oa.lowcode.*;
import com.seal.oa.oa.ActivityController;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.workflow.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:project_launch;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@AutoConfigureMockMvc @Transactional
class ProjectLaunchIntegrationTest {
    @Autowired JdbcTemplate jdbc;@Autowired RecruitmentService db;@Autowired ObjectMapper json;@Autowired DeliveryProjectService projects;@Autowired ProjectSpaceService space;
    @Autowired ProjectLaunchService launch;@Autowired WorkflowActionService actions;@Autowired LowCodeWorkflowService engine;@Autowired ModuleFlowBindingService bindings;
    @Autowired WorkflowHandlingService handling;@Autowired WorkflowHandlingController executions;@Autowired WorkflowActionRequestService requests;
    @Autowired ActivityController activity;@Autowired MockMvc mvc;@Autowired JwtService jwt;@Autowired ProjectLaunchMigration migration;@Autowired com.seal.oa.system.SystemService system;
    @Autowired com.seal.oa.commission.CommissionService commissions;
    @Autowired com.seal.oa.commission.CommissionDictionary commissionDictionary;
    final long creator=97610,manager=97611,reviewer=97612,executor=97613,stranger=97614;
    long customer,contract;String type;
    @BeforeEach void setup()throws Exception{
        for(long user:List.of(creator,manager,reviewer,executor,stranger)){
            jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag) VALUES(?,1,330,?,?,'unused','0','0')",user,"launch"+user,"办理成员"+user);
            jdbc.update("INSERT INTO sys_role(role_id,tenant_id,role_name,role_key,data_scope,status,del_flag) VALUES(?,1,?,?,'5','0','0')",user,"办理角色"+user,"launch_role"+user);
            jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",user,user);
            jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341802)",user);
            for(String code:List.of("view_projects","launch_submit"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,?)",user,code);
        }
        for(String code:List.of("add","edit","status"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,?)",creator,code);
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=0 WHERE module_id=341802 AND action_code='add'");jdbc.update("DELETE FROM oa_module_action_flow WHERE module_id=341802 AND action_code IN('add','launch_submit')");jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='launch_submit'");
        type=jdbc.queryForObject("SELECT dict_value FROM sys_dict_data WHERE dict_type='crm_contract_service_type' AND status='0' ORDER BY dict_sort,dict_code LIMIT 1",String.class);
        customer=db.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('办理客户',?,'0','0')",creator);
        contract=db.insert("INSERT INTO oa_crm_contract(customer_id,code,name,status,effective_version,service_type,start_date,end_date,terms_json) VALUES(?,'LAUNCH-CONTRACT','办理合同','active',1,?,CURRENT_DATE,?,'[]')",customer,type,LocalDate.now().plusYears(1));
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,status,snapshot_json,signed_date,submit_user_id,approval_user_id) VALUES(?,1,'active',?,CURRENT_DATE,?,?)",contract,json.writeValueAsString(Map.of("serviceType",type,"serviceConfig",Map.of("recruitmentRequired",false),"feeTerms",List.of())),creator,reviewer);
        login(creator);
    }
    void login(long id){AuthContext.set(new AuthContext.CurrentUser(id,"launch"+id));}
    @AfterEach void clear(){AuthContext.clear();}
    Map<String,Object> addBody(){return new LinkedHashMap<>(Map.of("name","项目办理测试","contractId",contract,"managerUserId",manager,"serviceType",type,"targetDate",LocalDate.now().plusMonths(1).toString(),"serviceConfig",Map.of("recruitmentRequired",false)));}
    Map<String,Object> command(String action,Map<String,Object> payload){return actions.execute(Map.of("moduleId",341802,"actionCode",action,"payload",new LinkedHashMap<>(payload)));}
    long create(){login(creator);var result=command("add",addBody());assertEquals("completed",result.get("status"));return ((Number)((Map<?,?>)result.get("result")).get("projectId")).longValue();}
    long revision(long id){return jdbc.queryForObject("SELECT revision FROM oa_delivery_project WHERE id=?",Long.class,id);}
    String status(long id){return jdbc.queryForObject("SELECT launch_status FROM oa_delivery_project WHERE id=?",String.class,id);}
    int reminders(long id,String state){return jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProjectLaunch' AND business_id=? AND user_id=? AND status=?",Integer.class,id,manager,state);}
    Map<String,Object> submit(long id){return command("launch_submit",Map.of("projectId",id,"revision",revision(id),"note","核对完成"));}
    void flow(boolean withHandling)throws Exception{
        var nodes=new ArrayList<Map<String,Object>>();nodes.add(Map.of("id","start","type","start","name","提交"));nodes.add(Map.of("id","review","type","approval","name","可配置审批节点","approver","launch_role"+reviewer));
        var edges=new ArrayList<Map<String,String>>();edges.add(Map.of("source","start","target","review"));
        if(withHandling){nodes.add(Map.of("id","handle","type","handling","name","中后台办理","businessPage","business_form","assigneeSource","role","approver","launch_role"+reviewer,"assignExecutor",true,"handlingFields",List.of(Map.of("key","note","label","办理记录","type","textarea"))));edges.add(Map.of("source","review","target","handle"));edges.add(Map.of("source","handle","target","end"));}else edges.add(Map.of("source","review","target","end"));nodes.add(Map.of("id","end","type","end","name","结束"));
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('launch-design',1,1,341802,'项目办理审批',?,'published')",json.writeValueAsString(Map.of("nodes",nodes,"edges",edges)));
        bindings.saveBinding(1,341802,"launch_submit","launch-design",true,"test");
    }
    void decide(Map<String,Object> task,boolean pass){engine.complete(Map.of("taskId",task.get("taskId"),"instanceId",task.get("instanceId"),"variables",Map.of("pass",pass,"comment",pass?"同意":"补充项目资料")),reviewer);}
    @Test void directCreationNotifiesOnlyTheSelectedManagerOnceAndDraftsSendNothing()throws Exception{
        long id=create();assertEquals(1,reminders(id,"todo"));assertEquals("pending",status(id));launch.remind(id);assertEquals(1,reminders(id,"todo"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProjectLaunch' AND business_id=? AND user_id<>?",Integer.class,id,manager));
        projects.saveDraft(addBody());assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProjectLaunch'",Integer.class));
        login(manager);var permissions=(Map<?,?>)space.view(id).get("launch");assertEquals(true,permissions.get("canSubmit"));assertEquals(false,permissions.get("configured"));
        var tasks=activity.waitingTasks(1,20,Map.of());assertTrue(json.writeValueAsString(tasks).contains("项目负责人业务提醒"));assertEquals("pending",status(id));
        long todo=jdbc.queryForObject("SELECT id FROM oa_todo WHERE business_type='deliveryProjectLaunch' AND business_id=?",Long.class,id);
        assertThrows(ApiException.class,()->activity.completeTask(Map.of("todoId",todo),new MockHttpServletRequest()));assertEquals(1,reminders(id,"todo"));
    }
    @Test void missingOrDisabledFlowCannotSilentlyCompleteTheProjectLaunch()throws Exception{
        long id=create();login(manager);assertEquals(409,assertThrows(ApiException.class,()->submit(id)).code());assertEquals("pending",status(id));assertEquals(1,reminders(id,"todo"));
        flow(false);jdbc.update("UPDATE sys_module_action SET flow_design_enabled=0 WHERE module_id=341802 AND action_code='launch_submit'");assertEquals("pendingApproval",submit(id).get("status"));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE action_code='launch_submit'",Integer.class));
    }
    @Test void onlyCurrentManagerWithExplicitPermissionCanSubmitAndIdentityCannotBeSpoofed()throws Exception{
        long id=create();flow(false);login(stranger);assertEquals(403,assertThrows(ApiException.class,()->submit(id)).code());login(creator);assertEquals(403,assertThrows(ApiException.class,()->submit(id)).code());
        login(manager);jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341802 AND action_code='launch_submit'",manager);assertEquals(403,assertThrows(ApiException.class,()->submit(id)).code());
        assertEquals(1,reminders(id,"todo"));assertEquals("pending",status(id));
    }
    @Test void submissionRoutesToConfiguredApproverAndCompletesWithoutEndingTheProject()throws Exception{
        long id=create();flow(false);login(manager);var task=submit(id);assertEquals("pendingApproval",task.get("status"));assertEquals("running",status(id));assertEquals(1,reminders(id,"done"));assertEquals("approving",handling.projectProgress(id,1).get("status"));
        String taskId=String.valueOf(task.get("taskId"));
        assertThrows(ApiException.class,()->executions.projectTask(id,taskId));
        assertThrows(ApiException.class,()->submit(id));login(reviewer);
        assertThrows(ApiException.class,()->executions.projectTask(id+1,taskId));
        assertEquals(true,((Map<?,?>)executions.projectTask(id,taskId).get("data")).get("canApprove"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_process_task WHERE id=? AND assignee_id=? AND status='todo'",Integer.class,task.get("taskId"),reviewer));decide(task,true);
        assertThrows(ApiException.class,()->executions.projectTask(id,taskId));
        assertEquals("approved",status(id));assertEquals("done",handling.projectProgress(id,1).get("status"));assertEquals("active",jdbc.queryForObject("SELECT status FROM oa_delivery_project WHERE id=?",String.class,id));
        login(manager);assertEquals(false,((Map<?,?>)space.view(id).get("launch")).get("canSubmit"));
    }
    @Test void rejectedAndWithdrawnApplicationsReturnToTheManagerForCorrection()throws Exception{
        long id=create();flow(false);login(manager);var task=submit(id);login(reviewer);decide(task,false);assertEquals("rejected",status(id));assertEquals(1,reminders(id,"todo"));
        login(manager);var second=submit(id);assertNotEquals(task.get("requestId"),second.get("requestId"));
        requests.withdraw(((Number)second.get("requestId")).longValue(),String.valueOf(second.get("instanceId")),String.valueOf(second.get("taskId")),manager,"launch"+manager,"");assertEquals("withdrawn",status(id));assertEquals(1,reminders(id,"todo"));
    }
    @Test void genericHandlingSelectsExecutorAndTheExecutionReceiptControlsTheCompletionLabel()throws Exception{
        long id=create();flow(true);login(manager);var task=submit(id);login(reviewer);decide(task,true);
        String taskId=jdbc.queryForObject("SELECT id FROM oa_process_task WHERE instance_id=? AND status='todo'",String.class,task.get("instanceId"));var detail=executions.projectTask(id,taskId);assertEquals(true,((Map<?,?>)detail.get("data")).get("canHandle"));assertEquals("handling",handling.projectProgress(id,1).get("status"));
        engine.complete(Map.of("taskId",taskId,"instanceId",task.get("instanceId"),"variables",Map.of("pass",true,"handlingData",Map.of("note","办理完成"),"approvalFields",Map.of("handlerUserId",executor))),reviewer);
        assertEquals(executor,jdbc.queryForObject("SELECT handler_user_id FROM oa_delivery_project WHERE id=?",Long.class,id));assertEquals("pending",handling.projectProgress(id,1).get("status"));
        long todo=jdbc.queryForObject("SELECT id FROM oa_todo WHERE business_type='workflowExecution' AND user_id=? AND task_id=?",Long.class,executor,"workflow-execution:"+task.get("instanceId"));
        assertFalse(handling.projectProgress(id,1).containsKey("executionTodoId"));
        login(executor);
        assertEquals(todo,((Number)handling.projectProgress(id,1).get("executionTodoId")).longValue());
        executions.complete(todo);assertFalse(handling.projectProgress(id,1).containsKey("executionTodoId"));
        assertEquals("done",handling.projectProgress(id,1).get("status"));assertEquals("active",jdbc.queryForObject("SELECT status FROM oa_delivery_project WHERE id=?",String.class,id));
    }
    @Test void inactiveOrCrossTenantProjectsCannotStartTheWorkflow()throws Exception{
        long id=create();flow(false);login(manager);
        for(String state:List.of("draft","paused","completed","cancelled")){jdbc.update("UPDATE oa_delivery_project SET status=? WHERE id=?",state,id);assertEquals(409,assertThrows(ApiException.class,()->submit(id)).code());}
        jdbc.update("UPDATE oa_delivery_project SET status='active',tenant_id=2 WHERE id=?",id);assertThrows(ApiException.class,()->submit(id));assertEquals("pending",status(id));
    }
    @Test void migrationIsIdempotentAndNeverChangesTheDisabledCreationFlowOrExistingBindings()throws Exception{
        var before=jdbc.queryForList("SELECT * FROM sys_module_action WHERE module_id=341802 AND action_code IN('add','accept','assign')");migration.run(null);migration.run(null);assertEquals(before,jdbc.queryForList("SELECT * FROM sys_module_action WHERE module_id=341802 AND action_code IN('add','accept','assign')"));
        assertEquals(1,jdbc.queryForObject("SELECT flow_design_enabled FROM sys_module_action WHERE module_id=341802 AND action_code='launch_submit'",Integer.class));
    }
    @Test void migrationAddsOnlyTheNewSubmissionPermissionForAnExistingSelectedManager()throws Exception{
        create();jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341802 AND action_code='launch_submit'",manager);jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='project_manager_launch_workflow_v1'");
        var settings=jdbc.queryForList("SELECT * FROM sys_module_action WHERE module_id=341802 AND action_code IN('add','accept','assign')");migration.run(null);migration.run(null);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module_action WHERE role_id=? AND module_id=341802 AND action_code='launch_submit'",Integer.class,manager));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module_action WHERE role_id=? AND module_id=341802 AND action_code IN('add','edit')",Integer.class,manager));assertEquals(settings,jdbc.queryForList("SELECT * FROM sys_module_action WHERE module_id=341802 AND action_code IN('add','accept','assign')"));
    }
    @Test void aManagerWithOnlyThePersonalBoardCanSubmitWithoutGainingOverviewAccess()throws Exception{
        long id=create();flow(false);
        jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id=341802",manager);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341804)",manager);
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341802 AND action_code='launch_submit'",manager);
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='project_manager_launch_personal_permission_v2'");
        var pages=jdbc.queryForList("SELECT module_id FROM sys_role_module WHERE role_id=? ORDER BY module_id",manager);
        migration.run(null);migration.run(null);login(manager);
        assertEquals(pages,jdbc.queryForList("SELECT module_id FROM sys_role_module WHERE role_id=? ORDER BY module_id",manager));
        assertFalse(system.hasModuleAccess(manager,341802));assertTrue(system.hasModuleAction(manager,341802,"launch_submit"));
        assertTrue(system.permissions(manager).contains("module:341802:launch_submit"));
        var view=space.view(id);assertEquals(true,view.get("personalView"));assertEquals(true,((Map<?,?>)view.get("launch")).get("canSubmit"));
        jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id=341804",manager);
        assertEquals(403,assertThrows(ApiException.class,()->submit(id)).code());
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341804)",manager);
        assertEquals("pendingApproval",submit(id).get("status"));
        assertFalse(system.hasModuleAccess(manager,341802));
    }
    @Test void approvalEnabledCreationNotifiesTheManagerOnlyAfterTheProjectIsActuallyCreated()throws Exception{
        flow(false);var process=jdbc.queryForObject("SELECT process_data FROM oa_process_design WHERE id='launch-design'",String.class);jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('launch-create-design',1,1,341802,'创建审批',?,'published')",process);jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='add'");bindings.saveBinding(1,341802,"add","launch-create-design",true,"test");
        login(creator);var task=command("add",addBody());assertEquals("pendingApproval",task.get("status"));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProjectLaunch'",Integer.class));login(reviewer);decide(task,true);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProjectLaunch' AND user_id=? AND status='todo'",Integer.class,manager));
    }
    @Test void pausingAProjectClosesTheReminderAndResumingRestoresItWithoutDuplication(){
        long id=create();command("status",Map.of("projectId",id,"revision",revision(id),"status","paused"));assertEquals(0,reminders(id,"todo"));assertEquals(1,reminders(id,"cancelled"));command("status",Map.of("projectId",id,"revision",revision(id),"status","resume"));assertEquals(1,reminders(id,"todo"));
    }
    @Test void creationCanSelectAnEnabledCompanySchemeWithoutFinancePermissions(){
        assertFalse(system.hasModuleAccess(creator,341410));
        var schemes=(List<Map<String,Object>>)projects.options().get("commissionSchemes");assertFalse(schemes.isEmpty());var rule=schemes.get(0);
        var body=addBody();body.put("commissionSchemeCode",rule.get("code"));var result=command("add",body);long project=((Number)((Map<?,?>)result.get("result")).get("projectId")).longValue();
        var detail=projects.detail(project);assertEquals(true,detail.get("commissionEnabled"));assertEquals(rule.get("code"),detail.get("commissionSchemeCode"));assertEquals(rule.get("name"),detail.get("commissionSchemeName"));
        assertEquals(1,jdbc.queryForObject("SELECT enabled FROM oa_project_commission_selection WHERE project_id=?",Integer.class,project));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",Integer.class,project));
        var snapshot=db.object(jdbc.queryForObject("SELECT snapshot_json FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",String.class,project));assertEquals(rule.get("code"),db.object(snapshot.get("rule")).get("code"));assertEquals(List.of(),snapshot.get("participants"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_line",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll",Integer.class));
    }
    Map<String,Object> editBody(long project){var body=addBody();body.put("projectId",project);body.put("revision",revision(project));return body;}
    @Test void editingAnOldProjectCanSelectOrClearACompanySchemeWithoutFinancePermissions(){
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=0 WHERE module_id=341802 AND action_code='edit'");
        long project=create();jdbc.update("DELETE FROM oa_project_commission_selection WHERE project_id=?",project);
        var body=editBody(project);body.put("commissionSchemeCode","transfer_monthly");assertEquals("completed",command("edit",body).get("status"));
        assertEquals("transfer_monthly",projects.detail(project).get("commissionSchemeCode"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",Integer.class,project));
        body=editBody(project);body.put("commissionSchemeCode",null);command("edit",body);
        assertEquals(false,projects.detail(project).get("commissionEnabled"));
        assertEquals(0,jdbc.queryForObject("SELECT enabled FROM oa_project_commission_selection WHERE project_id=?",Integer.class,project));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_line",Integer.class));
    }
    @Test void legacyPlansAreReadBackAndAnUnchangedDisabledSchemeOrOldClientDoesNotRewriteIt()throws Exception{
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=0 WHERE module_id=341802 AND action_code='edit'");
        var created=addBody();created.put("commissionSchemeCode","transfer_monthly");long project=((Number)((Map<?,?>)command("add",created).get("result")).get("projectId")).longValue();
        jdbc.update("DELETE FROM oa_project_commission_selection WHERE project_id=?",project);
        String saved=jdbc.queryForObject("SELECT snapshot_json FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",String.class,project);
        jdbc.update("UPDATE sys_dict_data SET status='1' WHERE dict_type='CommissionRules' AND dict_value='transfer_monthly'");
        var detail=projects.detail(project);assertEquals("transfer_monthly",detail.get("commissionSchemeCode"));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_commission_selection WHERE project_id=?",Integer.class,project));
        var body=editBody(project);body.put("commissionSchemeCode","transfer_monthly");body.put("name","只修改项目名称");command("edit",body);
        body=editBody(project);body.put("_projectCommission",Map.of("enabled",false));command("edit",body);
        assertEquals(saved,jdbc.queryForObject("SELECT snapshot_json FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",String.class,project));
        assertEquals("transfer_monthly",projects.detail(project).get("commissionSchemeCode"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_commission_selection WHERE project_id=?",Integer.class,project));
        jdbc.update("UPDATE oa_commission_plan SET entity_type='contract',entity_id=? WHERE entity_type='project' AND entity_id=?",contract,project);
        detail=projects.detail(project);assertEquals("transfer_monthly",detail.get("commissionSchemeCode"));assertEquals(true,detail.get("commissionInherited"));
    }
    @Test void projectEditApprovalFreezesTheChosenSchemeAndAppliesItOnlyAfterApproval()throws Exception{
        long project=create();flow(false);var process=jdbc.queryForObject("SELECT process_data FROM oa_process_design WHERE id='launch-design'",String.class);
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('scheme-edit-design',1,1,341802,'修改项目审批',?,'published')",process);
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='edit'");bindings.saveBinding(1,341802,"edit","scheme-edit-design",true,"test");
        var rule=commissionDictionary.snapshot("position_monthly");var body=editBody(project);body.put("commissionSchemeCode","position_monthly");var task=command("edit",body);assertEquals("pendingApproval",task.get("status"));
        assertEquals(false,projects.detail(project).get("commissionEnabled"));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",Integer.class,project));
        jdbc.update("UPDATE oa_commission_dictionary SET revision=revision+1 WHERE rule_code='position_monthly'");jdbc.update("UPDATE sys_dict_data SET status='1' WHERE dict_type='CommissionRules' AND dict_value='position_monthly'");
        login(reviewer);decide(task,true);login(creator);var detail=projects.detail(project);
        assertEquals("position_monthly",detail.get("commissionSchemeCode"));assertEquals(rule.get("version"),db.object(detail.get("commissionSchemeSnapshot")).get("version"));
    }
    @Test void invalidNewSchemeCannotPartiallyUpdateAnExistingProject(){
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=0 WHERE module_id=341802 AND action_code='edit'");
        long project=create();var body=editBody(project);body.put("name","不应保存");body.put("commissionSchemeCode","missing_company_scheme");
        assertThrows(ApiException.class,()->command("edit",body));assertEquals("项目办理测试",projects.detail(project).get("name"));assertEquals(false,projects.detail(project).get("commissionEnabled"));
    }
    @Test void omittedOrClearedSchemeMeansNoCommissionAndCannotInheritTheContractDefault()throws Exception{
        var rule=commissionDictionary.snapshot("transfer_monthly");
        jdbc.update("INSERT INTO oa_commission_plan(tenant_id,entity_type,entity_id,effective_month,rule_code,snapshot_json,create_by) VALUES(1,'contract',?,'2020-01','transfer_monthly',?,?)",contract,json.writeValueAsString(Map.of("rule",rule,"options",Map.of("cashPolicy","proportional"),"participants",List.of(Map.of("userId",manager,"side","development","share",100,"name","合同默认销售")))),creator);
        for(boolean omitted:List.of(true,false)){
            login(creator);var body=addBody();if(!omitted)body.put("commissionSchemeCode","");body.put("_projectCommission",Map.of("enabled",true,"rule",rule));
            var result=command("add",body);long project=((Number)((Map<?,?>)result.get("result")).get("projectId")).longValue();assertEquals(false,projects.detail(project).get("commissionEnabled"));
            assertEquals(0,jdbc.queryForObject("SELECT enabled FROM oa_project_commission_selection WHERE project_id=?",Integer.class,project));
            String month=LocalDate.now().toString().substring(0,7);long bill=db.insert("INSERT INTO oa_crm_contract_monthly_settlement(contract_id,project_id,term_key,service_month,amount,due_date,status) VALUES(?,?,?, ?,1000,CURRENT_DATE,'active')",contract,project,"no-commission-"+project,month);
            login(1);var basis=commissions.departmentBasis(bill);assertEquals(Map.of(),basis.get("plan"));
            var monthly=com.seal.oa.commission.CommissionMonthlyWorkbench.load(commissions,month,null);
            assertTrue(((List<Map<String,Object>>)monthly.get("pending")).stream().noneMatch(r->RecruitmentService.num(r.get("projectId"))==project));
            assertTrue(((List<Map<String,Object>>)monthly.get("progress")).stream().noneMatch(r->RecruitmentService.num(r.get("projectId"))==project));
        }
    }
    @Test void invalidOrDisabledSchemesRejectCreationAndNeverCreatePartialProjects(){
        long before=jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project",Long.class);
        for(String code:List.of("missing_company_scheme","transfer_monthly")){
            if(code.equals("transfer_monthly"))jdbc.update("UPDATE sys_dict_data SET status='1' WHERE dict_type='CommissionRules' AND dict_value=?",code);
            var body=addBody();body.put("commissionSchemeCode",code);assertThrows(ApiException.class,()->command("add",body));assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project",Long.class));
        }
    }
    @Test void draftRetainsTheOptionalSelectionAndSubmittingItCreatesOnlyOneProjectPlan(){
        var body=addBody();body.put("commissionSchemeCode","transfer_monthly");var draft=projects.saveDraft(body);long project=RecruitmentService.num(draft.get("id"));
        assertEquals("transfer_monthly",db.object(draft.get("draftPayload")).get("commissionSchemeCode"));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",Integer.class,project));
        body.put("draftProjectId",project);body.put("revision",draft.get("revision"));command("add",body);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_plan WHERE entity_type='project' AND entity_id=?",Integer.class,project));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_commission_selection WHERE project_id=?",Integer.class,project));
    }
    @Test void creationApprovalKeepsTheSelectedSchemeVersionAndDoesNotWriteAPlanUntilApproval()throws Exception{
        flow(false);var process=jdbc.queryForObject("SELECT process_data FROM oa_process_design WHERE id='launch-design'",String.class);
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('scheme-create-design',1,1,341802,'创建审批',?,'published')",process);
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='add'");bindings.saveBinding(1,341802,"add","scheme-create-design",true,"test");
        var before=commissionDictionary.snapshot("transfer_monthly");var body=addBody();body.put("commissionSchemeCode","transfer_monthly");var task=command("add",body);assertEquals("pendingApproval",task.get("status"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_commission_selection",Integer.class));
        jdbc.update("UPDATE oa_commission_dictionary SET revision=revision+1 WHERE rule_code='transfer_monthly'");jdbc.update("UPDATE sys_dict_data SET status='1' WHERE dict_type='CommissionRules' AND dict_value='transfer_monthly'");
        login(reviewer);decide(task,true);
        var snapshot=db.object(jdbc.queryForObject("SELECT rule_json FROM oa_project_commission_selection",String.class));assertEquals(before.get("version"),db.object(snapshot).get("version"));assertEquals(before.get("config"),snapshot.get("config"));
    }
}
