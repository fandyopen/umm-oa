package com.seal.oa;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.auth.JwtService;
import com.seal.oa.common.ApiException;
import com.seal.oa.delivery.DeliveryProjectService;
import com.seal.oa.system.CustomerCleanupService;
import com.seal.oa.workflow.WorkflowActionService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:delivery_projects;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1", "logging.level.root=WARN", "logging.level.org.springframework=WARN", "app.customer-cleanup-backup-dir=./target/delivery-cleanup-test-backups"})
@AutoConfigureMockMvc
@Transactional
class DeliveryProjectIntegrationTest {
    @Autowired DeliveryProjectService projects;
    @Autowired com.seal.oa.delivery.ProjectServiceConfiguration projectConfiguration;
    @Autowired com.seal.oa.delivery.ContractDeliveryProjectService contractProjects;
    @Autowired WorkflowActionService actions;
    @Autowired com.seal.oa.workflow.WorkflowActionRequestService requests;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @Autowired CustomerCleanupService cleanup;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired MockMvc mvc;
    @Autowired com.seal.oa.system.ModuleActionService moduleActions;
    @Autowired com.seal.oa.recruitment.RecruitmentService recruitment;
    @Autowired com.seal.oa.lowcode.LowCodeWorkflowService workflow;
    @Autowired com.seal.oa.lowcode.ModuleFlowBindingService flowBindings;
    @Autowired com.seal.oa.delivery.DeliveryWorkspaceMigration workspaceMigration;
    @Autowired com.seal.oa.delivery.ProjectPersonalMenusMigration projectPersonalMenusMigration;
    @Autowired com.seal.oa.delivery.ProjectSpaceService projectSpace;
    @Autowired com.seal.oa.delivery.ProjectHandoverLinks handoverLinks;
    @Autowired com.seal.oa.system.SystemService system;
    @Autowired com.seal.oa.delivery.ProjectManagerAssignmentMigration managerAssignmentMigration;
    @Autowired com.seal.oa.delivery.ProjectCreationWorkflowMigration creationWorkflowMigration;
    final long manager=99770, recruiter=99771, free=99772, outsider=99773, outsideDepartment=99774, role=99770, deliveryRole=99771;
    long customer, contract, job;
    @BeforeEach void setup() {
        // Restore the retired action only in this fixture to keep testing frozen legacy requests.
        jdbc.update("UPDATE sys_module_action SET status='0',flow_design_enabled=1 WHERE module_id=341802 AND action_code='assign_manager'");
        jdbc.update("INSERT INTO sys_dept(dept_id,dept_name) VALUES (99770,'项目测试部'),(99771,'其他测试部')");
        jdbc.update("UPDATE sys_dept SET parent_id=330,ancestors='0,330' WHERE dept_id=99770");
        jdbc.update("UPDATE sys_config SET config_value='335' WHERE config_key='sys.business.departments.1.recruitment'");
        jdbc.update("MERGE INTO sys_dept(dept_id,dept_name,dept_type) KEY(dept_id) VALUES (335,'招聘交付部','internal')");
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES (?,'项目测试','project_test','1'),(?,'交付测试','delivery_test','5')",role,deliveryRole);
        for (long id : List.of(manager,recruiter,free,outsider,outsideDepartment)) {
            long department=id==manager?99770:id==outsideDepartment?99771:335L;
            jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag,phonenumber) SELECT ?,1,?,?,?,password,'0','0',? FROM sys_user WHERE user_id=4",id,department,"delivery"+id,"交付测试"+id,"139000"+id);
            jdbc.update("INSERT INTO oa_hr_employee(user_id,employee_no,employment_status) VALUES (?,?,'active')",id,"D-"+id);
            jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES (?,?)",id,id==manager?role:deliveryRole);
        }
        for(long module : List.of(341801L,341802L,341803L)) jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES (?,?)",role,module);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES (?,341303),(?,341305),(?,341802)",deliveryRole,deliveryRole,deliveryRole);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES (?,341301)",role);
        for(String action:List.of("add","edit","demand","change"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341301,?)",role,action);
        for (String action : List.of("view_projects","add","edit","assign_manager","assign","accept","jobs","unlink_job","assign_job","status")) jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES (?,341802,?)",role,action);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES (?,341802,'service_followup')",role);
        for (String action : List.of("view_projects","accept")) jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES (?,341802,?)",deliveryRole,action);
        jdbc.update("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES ('项目测试客户',?,'0','0')",manager);
        customer=jdbc.queryForObject("SELECT MAX(id) FROM oa_merchant",Long.class);
        jdbc.update("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,start_date,end_date,status,effective_version,terms_json) VALUES (?,'DELIVERY-CONTRACT','交付合同','recruitment',CURRENT_DATE,DATEADD('DAY',365,CURRENT_DATE),'active',1,'[]')",customer);
        contract=jdbc.queryForObject("SELECT MAX(id) FROM oa_crm_contract",Long.class);
        jdbc.update("INSERT INTO oa_contract_service_compat(contract_id,version_no,config_json,settlement_template) VALUES(?,1,'{\"recruitmentRequired\":true}','unit_price_quantity')",contract);
        jdbc.update("INSERT INTO oa_recruit_job(customer_id,contract_id,owner_user_id,title,code,headcount,status,demand_status,create_by) VALUES (?,?,?,'工程师','DELIVERY-JOB',2,'recruiting','approved',?)",customer,contract,recruiter,manager);
        job=jdbc.queryForObject("SELECT MAX(id) FROM oa_recruit_job",Long.class);
        login(manager);
    }
    @AfterEach void clear() { AuthContext.clear(); }
    void login(long user) { AuthContext.set(new AuthContext.CurrentUser(user,"delivery"+user)); }
    Map<String,Object> command(String action,Map<String,Object> payload) {
        return actions.execute(new LinkedHashMap<>(Map.of("moduleId",341802,"actionCode",action,"payload",new LinkedHashMap<>(payload),"submissionKey","delivery_"+UUID.randomUUID())));
    }
    long create() { Map<String,Object> response=command("add",Map.of("name","签约客户交付项目","serviceType",jdbc.queryForObject("SELECT service_type FROM oa_crm_contract WHERE id=?",String.class,contract),"contractId",contract,"managerUserId",manager,"targetDate",LocalDate.now().plusDays(30).toString())); return ((Number)((Map<?,?>)response.get("result")).get("id")).longValue(); }
    Map<String,Object> body(long project) { return new LinkedHashMap<>(Map.of("projectId",project,"revision",jdbc.queryForObject("SELECT revision FROM oa_delivery_project WHERE id=?",Integer.class,project))); }
    void link(long project) { Map<String,Object> b=body(project); b.putAll(Map.of("operation","link","jobId",job,"reason","关联招聘需求")); command("jobs",b); }
    void assign(long project,long owner) { if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_job WHERE project_id=?",Integer.class,project)==0)link(project); Map<String,Object> b=body(project); b.putAll(Map.of("ownerUserId",owner,"collaborators",List.of(free),"reason","查看现有负荷后分配")); command("assign",b); }
    Map<String,Object> person(long id) { return projects.people(Map.of()).stream().filter(p -> ((Number)p.get("id")).longValue()==id).findFirst().orElseThrow(); }

    void managerApprovalFlow() throws Exception {
        var definition=Map.of("nodes",List.of(Map.of("id","start","type","start","name","提交分配"),
                Map.of("id","review","type","approval","name","负责人分配审批","approver","delivery"+free),
                Map.of("id","end","type","end","name","结束")),"edges",List.of(Map.of("source","start","target","review"),Map.of("source","review","target","end")));
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('manager-assignment-test',1,1,341802,'负责人分配审批',?,'published')",json.writeValueAsString(definition));
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='assign_manager'");
        flowBindings.saveBinding(1,341802,"assign_manager","manager-assignment-test",true,"test");
    }
    Map<String,Object> managerAssignment(long project,long selected) {
        var payload=body(project);payload.put("managerUserId",selected);return command("assign_manager",payload);
    }
    @Test void assigningProjectManagerRequiresApprovalAndDoesNotRequireRecruitmentJobs() throws Exception {
        long project=create();jdbc.update("UPDATE oa_delivery_project SET manager_user_id=NULL WHERE id=?",project);
        assertEquals(409,assertThrows(ApiException.class,()->managerAssignment(project,manager)).code());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE module_id=341802 AND action_code='assign_manager'",Integer.class));
        managerApprovalFlow();
        assertThrows(ApiException.class,()->managerAssignment(project,recruiter));
        var submitted=managerAssignment(project,manager);
        assertEquals("pendingApproval",submitted.get("status"));
        assertNull(jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        assertThrows(ApiException.class,()->managerAssignment(project,manager));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE task_id=? AND user_id=? AND status='todo'",Integer.class,submitted.get("taskId"),free));
        login(free);
        workflow.complete(Map.of("taskId",submitted.get("taskId"),"instanceId",submitted.get("instanceId"),"variables",Map.of("pass",true,"comment","同意")),free);
        assertEquals(manager,jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_event WHERE project_id=? AND event_type='assign_manager'",Integer.class,project));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_member WHERE project_id=?",Integer.class,project));
    }
    @Test void rejectedManagerAssignmentKeepsPreviousManagerAndChecksPermission() throws Exception {
        long project=create();jdbc.update("UPDATE sys_user SET dept_id=330 WHERE user_id=?",recruiter);
        managerApprovalFlow();
        login(free);assertEquals(403,assertThrows(ApiException.class,()->managerAssignment(project,recruiter)).code());
        login(manager);var submitted=managerAssignment(project,recruiter);
        assertEquals(manager,jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        login(free);workflow.complete(Map.of("taskId",submitted.get("taskId"),"instanceId",submitted.get("instanceId"),"variables",Map.of("pass",false,"comment","请重新分配")),free);
        assertEquals(manager,jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        login(manager);assertEquals("pendingApproval",managerAssignment(project,recruiter).get("status"));
    }
    @Test void editingProjectCannotBypassManagerAssignmentApproval() {
        long project=create();jdbc.update("UPDATE sys_user SET dept_id=330 WHERE user_id=?",free);var edit=body(project);
        edit.putAll(Map.of("name","项目信息修改","targetDate",LocalDate.now().plusDays(30).toString(),"managerUserId",free));
        assertTrue(assertThrows(ApiException.class,()->command("edit",edit)).getMessage().contains("创建时确定"));
        assertEquals(manager,jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
    }
    @Test void assignmentMigrationRemovesOnlyGeneratedHandoverFlowAndKeepsCustomProjectApproval() throws Exception {
        managerApprovalFlow();
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status,create_by) VALUES('old-generated-assignment',1,1,341807,'旧预设办理','{}','published','handover-split-migration')");
        flowBindings.saveBinding(1,341807,"assign","old-generated-assignment",true,"test");
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='project_manager_assignment_from_project_list_v1'");
        managerAssignmentMigration.run(null);managerAssignmentMigration.run(null);
        assertTrue(flowBindings.binding(1,341807,"assign").isEmpty());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_process_design WHERE id='old-generated-assignment'",Integer.class));
        assertEquals("manager-assignment-test",flowBindings.binding(1,341802,"assign_manager").get("processDesignId"));
    }
    @Test void businessHandlingFormSavesResultsAndFlowsThroughApprovalWithoutRecordingHandlingAsApproval() throws Exception {
        long project=create();jdbc.update("UPDATE oa_delivery_project SET manager_user_id=NULL WHERE id=?",project);
        managerApprovalFlow();
        var fields=List.of(Map.of("key","checkNote","label","资料核对","type","textarea","required",true));
        var nodes=List.of(Map.of("id","start","type","start"),
                Map.of("id","handle","type","handling","name","核对业务资料","businessPage","business_form","assigneeSource","field","assigneeField","submitterId","handlingFields",fields),
                Map.of("id","review","type","approval","name","分配审批","approver","delivery"+free),Map.of("id","end","type","end"));
        jdbc.update("UPDATE oa_process_design SET process_data=? WHERE id='manager-assignment-test'",json.writeValueAsString(Map.of("nodes",nodes,"edges",List.of(Map.of("source","start","target","handle"),Map.of("source","handle","target","review"),Map.of("source","review","target","end")))));
        var submitted=managerAssignment(project,manager);
        var task=workflow.pendingTask(String.valueOf(submitted.get("taskId")),manager);
        assertEquals(true,task.get("canHandle"));assertEquals(false,task.get("canApprove"));assertEquals("business_form",task.get("businessPage"));assertEquals(1,((List<?>)task.get("handlingFields")).size());
        var completion=new LinkedHashMap<String,Object>(Map.of("taskId",task.get("taskId"),"instanceId",task.get("instanceId"),"variables",Map.of("pass",true)));
        assertThrows(ApiException.class,()->workflow.complete(completion,manager));
        completion.put("variables",Map.of("pass",true,"handlingData",Map.of("managerUserId",free)));assertThrows(ApiException.class,()->workflow.complete(completion,manager));
        assertThrows(ApiException.class,()->workflow.complete(completion,outsider));
        completion.put("variables",Map.of("pass",true,"handlingData",Map.of("checkNote","已核对合同和项目资料")));
        var review=workflow.complete(completion,manager);
        assertNull(jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_approval_decision WHERE task_id=?",Integer.class,task.get("taskId")));
        assertEquals("已核对合同和项目资料",json.readTree(jdbc.queryForObject("SELECT handling_data_json FROM oa_process_task WHERE id=?",String.class,task.get("taskId"))).path("checkNote").asText());
        login(free);assertTrue(json.writeValueAsString(workflow.pendingTask(String.valueOf(review.get("taskId")),free).get("handlingHistory")).contains("已核对合同和项目资料"));
        workflow.complete(Map.of("taskId",review.get("taskId"),"instanceId",review.get("instanceId"),"variables",Map.of("pass",true)),free);
        assertEquals(manager,jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_approval_decision d JOIN oa_process_task t ON t.id=d.task_id WHERE t.instance_id=?",Integer.class,task.get("instanceId")));
    }

    private void projectRuleDictionaries() {
        for(String code:List.of("Fee1","Fee5","Fee6"))jdbc.update("INSERT INTO sys_dict_data(dict_type,dict_value,dict_label,status) SELECT 'ServiceFeeRules',?,?,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_dict_data WHERE dict_type='ServiceFeeRules' AND dict_value=?)",code,code,code);
        jdbc.update("INSERT INTO sys_dict_data(dict_type,dict_value,dict_label,status) SELECT 'FeeJldw','m','元/人/月','0' WHERE NOT EXISTS(SELECT 1 FROM sys_dict_data WHERE dict_type='FeeJldw' AND dict_value='m')");
    }

    Map<String,Object> creationPayload(String name) {
        return new LinkedHashMap<>(Map.of("name",name,"contractId",contract,"managerUserId",manager,"targetDate",LocalDate.now().plusDays(30).toString()));
    }
    void migrateCreationWorkflow() {
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key=?",com.seal.oa.delivery.ProjectCreationWorkflowMigration.KEY);
        creationWorkflowMigration.run(null);
    }
    long unlinkedHandover(String status) {
        return recruitment.insert("INSERT INTO oa_project_handover(tenant_id,contract_id,title,version_no,data_json,status,create_by) VALUES(1,?,'建项关联交接资料',0,?,?,?)",contract,recruitment.json(Map.of("requirements","审批确认的需求","positions",List.of(Map.of("name","工程师","headcount",2)))),status,manager);
    }
    Map<String,Object> creationWithHandover(long handover) {
        var payload=creationPayload("关联交接的项目");payload.put("handoverId",handover);return payload;
    }
    @Test void projectHandoverOptionsExposeReusableApprovedRecordsForTheSameContractAndTenant() throws Exception {
        long approved=unlinkedHandover("approved"),confirmed=unlinkedHandover("confirmed");
        for(String status:List.of("draft","submitted","approving","handling","backoffice","rejected","withdrawn","assign_rejected","assignment_withdrawn"))unlinkedHandover(status);
        long linked=unlinkedHandover("approved");jdbc.update("UPDATE oa_project_handover SET project_id=?,version_no=1 WHERE id=?",create(),linked);
        long otherTenant=unlinkedHandover("approved");jdbc.update("UPDATE oa_project_handover SET tenant_id=2 WHERE id=?",otherTenant);
        long otherContract=recruitment.insert("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,start_date,end_date,status,effective_version,terms_json) SELECT customer_id,'OTHER-HANDOVER-CONTRACT','其他合同',service_type,start_date,end_date,status,effective_version,terms_json FROM oa_crm_contract WHERE id=?",contract);
        long unrelated=unlinkedHandover("approved");jdbc.update("UPDATE oa_project_handover SET contract_id=? WHERE id=?",otherContract,unrelated);
        var options=projectSpace.availableHandovers(contract);
        assertEquals(Set.of(approved,confirmed,linked),options.stream().map(h->((Number)h.get("id")).longValue()).collect(java.util.stream.Collectors.toSet()));
        assertEquals("审批确认的需求",((Map<?,?>)options.get(0).get("data")).get("requirements"));
        assertEquals("交付测试"+manager,options.get(0).get("submitName"));
        mvc.perform(get("/project/delivery/contracts/"+contract+"/handovers/available").header("Authorization","Bearer "+jwt.createToken(manager,"delivery"+manager)))
                .andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.data.length()").value(3));
        login(free);assertEquals(403,assertThrows(ApiException.class,()->projectSpace.availableHandovers(contract)).code());
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'add')",deliveryRole);
        assertEquals(403,assertThrows(ApiException.class,()->projectSpace.availableHandovers(contract)).code());
    }
    @ParameterizedTest
    @ValueSource(strings={"draft","submitted","approving","handling","backoffice","rejected","withdrawn","assign_rejected","assignment_withdrawn"})
    void projectCreationCannotLinkAnUnapprovedHandoverEvenBySubmittingItsId(String status) {
        long handover=unlinkedHandover(status);
        var failure=assertThrows(ApiException.class,()->command("add",creationWithHandover(handover)));
        assertEquals(409,failure.code());assertTrue(failure.getMessage().contains("审批通过"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?",Integer.class,contract));
        assertNull(jdbc.queryForObject("SELECT project_id FROM oa_project_handover WHERE id=?",Long.class,handover));
    }
    @ParameterizedTest
    @ValueSource(strings={"approved","confirmed"})
    void linkingApprovedHandoverPreservesItsStatusContentAndApprovalHistory(String status) {
        long handover=unlinkedHandover(status);
        long review=recruitment.insert("INSERT INTO oa_workflow_request(module_id,action_code,title,handler_key,status,payload_json) VALUES(341807,'submit','交接审批记录','delivery.handover.submit','approved','{}')");
        jdbc.update("UPDATE oa_project_handover SET workflow_request_id=?,review_request_id=?,submit_by=?,submit_time=CURRENT_TIMESTAMP,confirmed_by=?,confirmed_time=CURRENT_TIMESTAMP,handler_user_id=? WHERE id=?",review,review,manager,free,recruiter,handover);
        var before=jdbc.queryForMap("SELECT * FROM oa_project_handover WHERE id=?",handover);
        long project=((Number)((Map<?,?>)command("add",creationWithHandover(handover)).get("result")).get("id")).longValue();
        var after=jdbc.queryForMap("SELECT * FROM oa_project_handover WHERE id=?",handover);
        assertEquals(before.get("project_id"),after.get("project_id"));assertEquals(before.get("version_no"),after.get("version_no"));
        assertEquals(handover,((Number)handoverLinks.link(project).get("handoverId")).longValue());
        for(String key:List.of("status","title","data_json","workflow_request_id","review_request_id","submit_by","submit_time","confirmed_by","confirmed_time","handler_user_id","create_by"))assertEquals(before.get(key),after.get(key),key);
        assertEquals(1,projectSpace.availableHandovers(contract).size());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_event WHERE project_id=? AND event_type='handover_link'",Integer.class,project));
    }
    @Test void approvedHandoverSupportsConcurrentProjectApplicationsAndLinksEachAfterFinalApproval() throws Exception {
        long handover=unlinkedHandover("approved");managerApprovalFlow();migrateCreationWorkflow();
        var submitted=command("add",creationWithHandover(handover));
        assertEquals("pendingApproval",submitted.get("status"));
        assertNull(jdbc.queryForObject("SELECT project_id FROM oa_project_handover WHERE id=?",Long.class,handover));
        assertEquals(1,projectSpace.availableHandovers(contract).size());
        var another=creationWithHandover(handover);another.put("name","同一交接单的第二个项目");var second=command("add",another);
        assertEquals("pendingApproval",second.get("status"));
        var display=(List<?>)requests.payload(((Number)submitted.get("requestId")).longValue()).get("_workflowDisplay");
        assertTrue(display.stream().anyMatch(raw->"关联交接单".equals(((Map<?,?>)raw).get("label"))&&"建项关联交接资料".equals(((Map<?,?>)raw).get("value"))));
        // Approval progress may change the handover status without changing the reviewed content.
        jdbc.update("UPDATE oa_project_handover SET status='confirmed',revision=revision+1 WHERE id=?",handover);
        login(free);workflow.complete(Map.of("taskId",submitted.get("taskId"),"instanceId",submitted.get("instanceId"),"variables",Map.of("pass",true)),free);
        long created=((Number)requests.payload(((Number)submitted.get("requestId")).longValue()).get("projectId")).longValue();
        assertEquals(handover,((Number)handoverLinks.link(created).get("handoverId")).longValue());
        workflow.complete(Map.of("taskId",second.get("taskId"),"instanceId",second.get("instanceId"),"variables",Map.of("pass",true)),free);
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover_link WHERE handover_id=?",Integer.class,handover));
        assertEquals("confirmed",jdbc.queryForObject("SELECT status FROM oa_project_handover WHERE id=?",String.class,handover));
    }
    @Test void rejectingCreationReleasesTheApprovedHandoverForAnotherApplication() throws Exception {
        long handover=unlinkedHandover("approved");managerApprovalFlow();migrateCreationWorkflow();
        var submitted=command("add",creationWithHandover(handover));
        login(free);workflow.complete(Map.of("taskId",submitted.get("taskId"),"instanceId",submitted.get("instanceId"),"variables",Map.of("pass",false)),free);
        login(manager);assertEquals(1,projectSpace.availableHandovers(contract).size());
        assertEquals("approved",jdbc.queryForObject("SELECT status FROM oa_project_handover WHERE id=?",String.class,handover));
        assertNull(jdbc.queryForObject("SELECT project_id FROM oa_project_handover WHERE id=?",Long.class,handover));
        assertEquals("pendingApproval",command("add",creationWithHandover(handover)).get("status"));
    }
    @Test void handoverContentChangesDuringCreationRequireResubmissionAndDoNotCreateAnOrphanProject() throws Exception {
        long handover=unlinkedHandover("approved");managerApprovalFlow();migrateCreationWorkflow();
        var submitted=command("add",creationWithHandover(handover));
        jdbc.update("UPDATE oa_project_handover SET data_json=?,revision=revision+1 WHERE id=?",recruitment.json(Map.of("requirements","其他需求")),handover);
        login(free);var failure=assertThrows(ApiException.class,()->workflow.complete(Map.of("taskId",submitted.get("taskId"),"instanceId",submitted.get("instanceId"),"variables",Map.of("pass",true)),free));
        assertEquals(409,failure.code());assertTrue(failure.getMessage().contains("资料已修改"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?",Integer.class,contract));
    }
    @Test void handoverLinkValidationRejectsOtherTenantsContractsAndMultipleSourcesForOneProject() {
        long handover=unlinkedHandover("approved");
        jdbc.update("UPDATE oa_project_handover SET tenant_id=2 WHERE id=?",handover);
        assertEquals(409,assertThrows(ApiException.class,()->command("add",creationWithHandover(handover))).code());
        long otherContract=recruitment.insert("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,start_date,end_date,status,effective_version,terms_json) SELECT customer_id,'WRONG-LINK-CONTRACT','不匹配合同',service_type,start_date,end_date,status,effective_version,terms_json FROM oa_crm_contract WHERE id=?",contract);
        jdbc.update("UPDATE oa_project_handover SET tenant_id=1,contract_id=? WHERE id=?",otherContract,handover);
        assertEquals(409,assertThrows(ApiException.class,()->command("add",creationWithHandover(handover))).code());
        jdbc.update("UPDATE oa_project_handover SET contract_id=? WHERE id=?",contract,handover);
        long project=create();projectSpace.associateSubmittedHandover(project,handover,contract,manager);
        long second=((Number)((Map<?,?>)command("add",creationWithHandover(handover)).get("result")).get("id")).longValue();
        assertNotEquals(project,second);
        long otherHandover=unlinkedHandover("approved");
        assertEquals(409,assertThrows(ApiException.class,()->projectSpace.associateSubmittedHandover(project,otherHandover,contract,manager)).code());
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover_link WHERE handover_id=?",Integer.class,handover));
    }
    @Test void adoptedHandoverCanBeReusedAfterProjectCancellationOrClosureWithoutChangingHistoricalSnapshots() {
        long handover=unlinkedHandover("approved");
        var one=creationWithHandover(handover);one.put("name","原项目");long first=((Number)((Map<?,?>)command("add",one).get("result")).get("id")).longValue();
        String frozen=String.valueOf(handoverLinks.link(first).get("snapshotJson"));
        jdbc.update("UPDATE oa_delivery_project SET handler_user_id=? WHERE id=?",free,first);
        var firstLink=((List<Map<String,Object>>)projectSpace.availableHandovers(contract).get(0).get("linkedProjects")).get(0);
        assertEquals("交付测试"+manager,firstLink.get("managerName"));assertEquals("交付测试"+free,firstLink.get("handlerName"));
        jdbc.update("UPDATE oa_delivery_project SET status='cancelled' WHERE id=?",first);
        long second=((Number)((Map<?,?>)command("add",creationWithHandover(handover)).get("result")).get("id")).longValue();
        jdbc.update("UPDATE oa_delivery_project SET status='completed' WHERE id=?",second);
        var available=projectSpace.availableHandovers(contract);assertEquals(1,available.size());
        assertEquals(0,((Number)available.get(0).get("projectCount")).intValue());
        assertTrue(projects.projects(Map.of()).isEmpty());assertTrue(projects.myProjects(Map.of()).isEmpty());
        assertEquals(2,projects.projects(Map.of("status","all")).size());assertEquals(1,projects.myProjects(Map.of("status","cancelled")).size());
        assertEquals(1,projects.projects(Map.of("status","completed")).size());
        assertEquals(frozen,handoverLinks.link(first).get("snapshotJson"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_employee WHERE project_id IN (?,?)",Integer.class,first,second));
    }
    @Test void newApprovedSourceVersionsAreAvailableForNewProjectsAndDoNotOverwriteExistingProjectContent() {
        long handover=unlinkedHandover("approved");long first=((Number)((Map<?,?>)command("add",creationWithHandover(handover)).get("result")).get("id")).longValue();
        long newer=recruitment.insert("INSERT INTO oa_project_handover(tenant_id,contract_id,title,version_no,data_json,status,create_by,source_id,source_version_no) VALUES(1,?,'交接新版本',0,?,'approved',?,?,2)",contract,recruitment.json(Map.of("requirements","新版本资料")),manager,handover);
        var available=projectSpace.availableHandovers(contract);assertEquals(1,available.size());assertEquals(newer,((Number)available.get(0).get("id")).longValue());
        long second=((Number)((Map<?,?>)command("add",creationWithHandover(newer)).get("result")).get("id")).longValue();
        assertEquals("审批确认的需求",recruitment.object(handoverLinks.rows(first).get(0).get("dataJson")).get("requirements"));
        assertEquals("新版本资料",recruitment.object(handoverLinks.rows(second).get(0).get("dataJson")).get("requirements"));
        assertEquals(1,((Number)handoverLinks.link(first).get("versionNo")).intValue());assertEquals(2,((Number)handoverLinks.link(second).get("versionNo")).intValue());
        assertEquals(2,((Number)projectSpace.availableHandovers(contract).get(0).get("projectCount")).intValue());
    }
    @Test void newProjectsRequireManagerAndMigratedCreationFlowReusesPublishedDesign() throws Exception {
        managerApprovalFlow();Object design=flowBindings.binding(1,341802,"assign_manager").get("processDesignId");
        migrateCreationWorkflow();creationWorkflowMigration.run(null);
        assertEquals(design,flowBindings.binding(1,341802,"add").get("processDesignId"));
        assertTrue(flowBindings.binding(1,341802,"assign_manager").isEmpty());
        assertTrue(moduleActions.action(341802,"assign_manager").isEmpty());
        var missing=creationPayload("缺少负责人");missing.remove("managerUserId");
        assertThrows(ApiException.class,()->command("add",missing));
        var request=creationPayload("创建时指定负责人并审批");
        var submitted=command("add",request);assertEquals("pendingApproval",submitted.get("status"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?",Integer.class,contract));
        assertEquals("business:341802:add",jdbc.queryForObject("SELECT process_key FROM oa_process_instance WHERE id=?",String.class,submitted.get("instanceId")));
        login(free);workflow.complete(Map.of("taskId",submitted.get("taskId"),"instanceId",submitted.get("instanceId"),"variables",Map.of("pass",true)),free);
        long created=((Number)requests.payload(((Number)submitted.get("requestId")).longValue()).get("projectId")).longValue();
        assertEquals(manager,jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,created));
        assertEquals(((Number)submitted.get("requestId")).longValue(),jdbc.queryForObject("SELECT workflow_request_id FROM oa_delivery_project WHERE id=?",Long.class,created));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?",Integer.class,contract));
    }
    @Test void creationHandlingAssignsExecutorToTheNewProjectAfterFinalApproval() throws Exception {
        roleHandlingFlow(true,true);migrateCreationWorkflow();
        var submitted=command("add",creationPayload("新项目办理及执行人"));
        var review=finishHandling(submitted,outsider,Map.of("handlerUserId",outsideDepartment));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?",Integer.class,contract));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='workflowExecution'",Integer.class));
        login(free);workflow.complete(Map.of("taskId",review.get("taskId"),"instanceId",review.get("instanceId"),"variables",Map.of("pass",true)),free);
        long created=((Number)requests.payload(((Number)submitted.get("requestId")).longValue()).get("projectId")).longValue();
        assertEquals(manager,jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,created));
        assertEquals(outsideDepartment,jdbc.queryForObject("SELECT handler_user_id FROM oa_delivery_project WHERE id=?",Long.class,created));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='workflowExecution' AND user_id=? AND status='todo'",Integer.class,outsideDepartment));
    }
    @Test void rejectedProjectCreationDoesNotCreateAnOrphanProject() throws Exception {
        roleHandlingFlow(true,true);migrateCreationWorkflow();
        var submitted=command("add",creationPayload("退回不创建项目"));
        var review=finishHandling(submitted,outsider,Map.of("handlerUserId",outsideDepartment));
        login(free);workflow.complete(Map.of("taskId",review.get("taskId"),"instanceId",review.get("instanceId"),"variables",Map.of("pass",false,"comment","补充资料")),free);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?",Integer.class,contract));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='workflowExecution'",Integer.class));
    }
    @Test void existingAssignmentRequestCanFinishAfterItsButtonIsRetired() throws Exception {
        long project=create();jdbc.update("UPDATE oa_delivery_project SET manager_user_id=NULL WHERE id=?",project);
        managerApprovalFlow();var oldRequest=managerAssignment(project,manager);
        migrateCreationWorkflow();
        assertTrue(moduleActions.action(341802,"assign_manager").isEmpty());
        login(free);workflow.complete(Map.of("taskId",oldRequest.get("taskId"),"instanceId",oldRequest.get("instanceId"),"variables",Map.of("pass",true)),free);
        assertEquals(manager,jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
    }

    void roleHandlingFlow(boolean assignExecutor, boolean approvalAfter) throws Exception {
        managerApprovalFlow();
        var nodes=new ArrayList<Map<String,Object>>();nodes.add(Map.of("id","start","type","start"));
        nodes.add(Map.of("id","handle","type","handling","name","中后台办理","businessPage","business_form","assigneeSource","role","approver","delivery_test","assignExecutor",assignExecutor,"handlingConfigVersion",2));
        if(approvalAfter)nodes.add(Map.of("id","review","type","approval","name","最终审核","approver","delivery"+free));
        nodes.add(Map.of("id","end","type","end"));
        var edges=new ArrayList<Map<String,Object>>();for(int i=0;i<nodes.size()-1;i++)edges.add(Map.of("source",nodes.get(i).get("id"),"target",nodes.get(i+1).get("id")));
        jdbc.update("UPDATE oa_process_design SET process_data=? WHERE id='manager-assignment-test'",json.writeValueAsString(Map.of("nodes",nodes,"edges",edges)));
    }
    Map<String,Object> finishHandling(Map<String,Object> task,long actor,Map<String,Object> fields) {
        login(actor);return workflow.complete(Map.of("taskId",task.get("taskId"),"instanceId",task.get("instanceId"),"variables",Map.of("pass",true,"approvalFields",fields)),actor);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={true,false})
    void roleMembersShareHandlingAndExecutorBecomesEffectiveOnlyAfterWholeFlow(boolean approvalAfter) throws Exception {
        long project=create();jdbc.update("UPDATE oa_delivery_project SET manager_user_id=NULL WHERE id=?",project);
        roleHandlingFlow(true,approvalAfter);var task=managerAssignment(project,manager);
        for(long user:List.of(recruiter,free,outsider,outsideDepartment)) {
            assertEquals(true,workflow.pendingTask(String.valueOf(task.get("taskId")),user).get("canHandle"));
            assertTrue(workflow.tasks("todo",user).stream().anyMatch(t->task.get("taskId").equals(t.get("taskId"))));
        }
        assertThrows(ApiException.class,()->finishHandling(task,manager,Map.of("handlerUserId",outsideDepartment)));
        assertThrows(ApiException.class,()->finishHandling(task,outsider,Map.of()));
        assertThrows(ApiException.class,()->finishHandling(task,outsider,Map.of("handlerUserId",1)));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='workflowExecution'",Integer.class));
        var result=finishHandling(task,outsider,Map.of("handlerUserId",outsideDepartment));
        assertEquals(outsider,jdbc.queryForObject("SELECT assignee_id FROM oa_process_task WHERE id=?",Long.class,task.get("taskId")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE task_id=? AND status='todo'",Integer.class,task.get("taskId")));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE task_id=? AND status='cancelled'",Integer.class,task.get("taskId")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_approval_decision WHERE task_id=?",Integer.class,task.get("taskId")));
        if(approvalAfter) {
            assertNull(jdbc.queryForObject("SELECT handler_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
            assertNull(jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='workflowExecution'",Integer.class));
            login(free);workflow.complete(Map.of("taskId",result.get("taskId"),"instanceId",result.get("instanceId"),"variables",Map.of("pass",true)),free);
        }
        assertEquals(manager,jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        assertEquals(outsideDepartment,jdbc.queryForObject("SELECT handler_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='workflowExecution' AND user_id=? AND status='todo'",Integer.class,outsideDepartment));
        finishHandling(task,recruiter,Map.of("handlerUserId",recruiter));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_event WHERE project_id=? AND event_type='executor_assign'",Integer.class,project));
        long todo=jdbc.queryForObject("SELECT id FROM oa_todo WHERE business_type='workflowExecution' AND user_id=?",Long.class,outsideDepartment);
        mvc.perform(get("/workflow/executions/"+todo).header("Authorization","Bearer "+jwt.createToken(outsider,"delivery"+outsider))).andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/workflow/executions/"+todo).header("Authorization","Bearer "+jwt.createToken(outsideDepartment,"delivery"+outsideDepartment))).andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.data.canCompleteExecution").value(true));
        assertEquals("pending",((Map<?,?>)projects.detail(project).get("executionProgress")).get("status"));
        String executorToken=jwt.createToken(outsideDepartment,"delivery"+outsideDepartment);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/activiti/process/listHistory").header("Authorization","Bearer "+executorToken)
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("processInstanceId",task.get("instanceId")))))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/activiti/process/listFlowElementsValid").header("Authorization","Bearer "+executorToken).param("pProcessInstanceId",String.valueOf(task.get("instanceId"))))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/workflow/executions/"+todo+"/complete").header("Authorization","Bearer "+jwt.createToken(outsideDepartment,"delivery"+outsideDepartment))).andExpect(jsonPath("$.code").value(200));
        assertEquals("done",jdbc.queryForObject("SELECT status FROM oa_todo WHERE id=?",String.class,todo));
        assertEquals("done",((Map<?,?>)projects.detail(project).get("executionProgress")).get("status"));
    }
    @Test void uncheckedNodeCannotChangeExecutorAndRevokedRoleCannotCompleteSharedTask() throws Exception {
        long project=create();jdbc.update("UPDATE oa_delivery_project SET manager_user_id=NULL,handler_user_id=? WHERE id=?",outsideDepartment,project);
        roleHandlingFlow(false,false);var task=managerAssignment(project,manager);
        assertThrows(ApiException.class,()->finishHandling(task,outsider,Map.of("handlerUserId",recruiter)));
        jdbc.update("DELETE FROM sys_user_role WHERE user_id=?",outsider);
        assertThrows(ApiException.class,()->finishHandling(task,outsider,Map.of()));
        finishHandling(task,recruiter,Map.of());
        assertEquals(outsideDepartment,jdbc.queryForObject("SELECT handler_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='workflowExecution'",Integer.class));
    }
    @Test void rejectingAfterHandlingPreservesPreviousExecutorAndCreatesNoExecutionTask() throws Exception {
        long project=create();jdbc.update("UPDATE oa_delivery_project SET manager_user_id=NULL,handler_user_id=? WHERE id=?",outsideDepartment,project);
        roleHandlingFlow(true,true);var task=managerAssignment(project,manager);
        var review=finishHandling(task,outsider,Map.of("handlerUserId",recruiter));
        login(free);workflow.complete(Map.of("taskId",review.get("taskId"),"instanceId",review.get("instanceId"),"variables",Map.of("pass",false,"comment","重新分配")),free);
        assertEquals(outsideDepartment,jdbc.queryForObject("SELECT handler_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='workflowExecution'",Integer.class));
    }
    @Test void standaloneHandoverOptionsExposeCurrentServiceDictionaryWithoutLedgerPermission() throws Exception {
        jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id=341802",deliveryRole);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341807)",deliveryRole);
        jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",free,customer);
        jdbc.update("UPDATE oa_crm_contract SET service_type='full_risk_transfer' WHERE id=?",contract);
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',?,?)",
                contract,json.writeValueAsString(Map.of("serviceType","full_risk_transfer","serviceConfig",Map.of("recruitmentRequired",false))),free,manager);
        jdbc.update("UPDATE sys_dict_data SET dict_label='客户自定义风险服务' WHERE dict_type='crm_contract_service_type' AND dict_value='full_risk_transfer'");
        jdbc.update("UPDATE sys_dict_data SET status='1' WHERE dict_type='crm_contract_service_type' AND dict_value='social_insurance_only'");
        jdbc.update("INSERT INTO sys_dict_data(dict_type,dict_value,dict_label,status) VALUES('crm_contract_service_type','handover_custom_service','新增交接服务','0')");
        login(free);
        assertTrue(system.hasModuleAccess(free,341807L));
        assertFalse(system.hasModuleAccess(free,341802L));
        var result=mvc.perform(get("/project/delivery/handovers/options").header("Authorization","Bearer "+jwt.createToken(free,"delivery"+free)))
                .andExpect(jsonPath("$.code").value(200)).andReturn();
        var data=json.readTree(result.getResponse().getContentAsByteArray()).path("data");
        var types=data.path("serviceTypes");
        assertTrue(types.isArray());
        assertTrue(types.size()>1);
        var labels=new HashMap<String,String>();
        for(var type:types)labels.put(type.path("value").asText(),type.path("label").asText());
        assertEquals("客户自定义风险服务",labels.get("full_risk_transfer"));
        assertEquals("新增交接服务",labels.get("handover_custom_service"));
        assertFalse(labels.containsKey("social_insurance_only"));
        var defaults=data.path("contracts").get(0).path("defaults");
        assertEquals("full_risk_transfer",defaults.path("serviceType").asText());
        assertEquals("客户自定义风险服务",defaults.path("serviceTypeLabel").asText());
    }
    @Test void handoverUsesSignedClassificationAndPersistsItsOwnEditableType() throws Exception {
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341807)",role);
        for(String action:List.of("add","edit"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341807,?)",role,action);
        String signed=json.writeValueAsString(Map.of("serviceType","full_risk_transfer"));
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',?,?)",contract,signed,manager,manager);
        jdbc.update("UPDATE sys_dict_data SET dict_label='当期代发服务' WHERE dict_type='crm_contract_service_type' AND dict_value='payroll_only'");
        var option=handoverContractOption();
        assertEquals("full_risk_transfer",option.path("serviceType").asText());
        assertEquals("full_risk_transfer",option.path("defaults").path("serviceType").asText());
        var created=projectSpace.saveStandaloneHandover(contract,Map.of("title","交接草稿","data",Map.of()));
        assertEquals("full_risk_transfer",((Map<?,?>)created.get("data")).get("serviceType"));
        projectSpace.saveStandaloneHandover(contract,Map.of("title","交接草稿","id",created.get("id"),"revision",created.get("revision"),
                "data",Map.of("serviceType","payroll_only","serviceTypeLabel","旧名称")));
        var saved=projectSpace.handoverManagementList().stream().filter(h->h.get("id").equals(created.get("id"))).findFirst().orElseThrow();
        var data=(Map<?,?>)saved.get("data");
        assertEquals("payroll_only",data.get("serviceType"));
        assertEquals("当期代发服务",data.get("serviceTypeLabel"));
        assertEquals("recruitment",jdbc.queryForObject("SELECT service_type FROM oa_crm_contract WHERE id=?",String.class,contract));
        assertEquals(signed,jdbc.queryForObject("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id=? AND version_no=1",String.class,contract));
        assertEquals("full_risk_transfer",handoverContractOption().path("defaults").path("serviceType").asText());
    }
    @Test void unclassifiedContractCanBeSelectedButHandoverRequiresAnEnabledType() {
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341807)",role);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341807,'add')",role);
        jdbc.update("UPDATE oa_crm_contract SET service_type='' WHERE id=?",contract);
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,'{\"serviceType\":\"\"}','active',?,?)",contract,manager,manager);
        var defaults=handoverContractOption().path("defaults");
        assertEquals("",defaults.path("serviceType").textValue());
        assertEquals("",defaults.path("serviceTypeLabel").textValue());
        for(String type:List.of("","unknown_type")){
            var error=assertThrows(ApiException.class,()->projectSpace.saveStandaloneHandover(contract,Map.of("title","交接","data",Map.of("serviceType",type))));
            assertEquals(400,error.code());
        }
        var saved=projectSpace.saveStandaloneHandover(contract,Map.of("title","交接","data",Map.of("serviceType","payroll_only")));
        assertEquals("payroll_only",((Map<?,?>)saved.get("data")).get("serviceType"));
    }
    private com.fasterxml.jackson.databind.JsonNode handoverContractOption(){
        var options=json.valueToTree(projectSpace.handoverManagementOptions()).path("contracts");
        for(var option:options)if(option.path("id").asLong()==contract)return option;
        throw new AssertionError("合同未出现在交接单选项中");
    }
    @Test void salesHandoverCanBeSavedAndRequiresPublishedApprovalBeforeSubmission() throws Exception {
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341807)",role);
        for(String action:List.of("add","edit","submit"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341807,?)",role,action);
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',?,?)",
                contract,json.writeValueAsString(Map.of("serviceType","recruitment","serviceConfig",Map.of("recruitmentRequired",true))),manager,manager);
        var token="Bearer "+jwt.createToken(manager,"delivery"+manager);
        var created=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/project/delivery/handovers/contracts/"+contract)
                .header("Authorization",token).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("title","销售交接资料","data",Map.of("partyBName","签约乙方","requirements","项目交接需求")))))
                .andExpect(jsonPath("$.code").value(200)).andReturn();
        var draft=json.readTree(created.getResponse().getContentAsByteArray()).path("data");
        long handover=draft.path("id").asLong();
        assertTrue(handover>0);
        assertNull(jdbc.queryForObject("SELECT project_id FROM oa_project_handover WHERE id=?",Long.class,handover));
        assertEquals(contract,jdbc.queryForObject("SELECT contract_id FROM oa_project_handover WHERE id=?",Long.class,handover));
        assertEquals("draft",draft.path("status").asText());
        var edited=projectSpace.saveStandaloneHandover(contract,Map.of("id",handover,"revision",draft.path("revision").asInt(),"title","销售交接资料修订","data",Map.of("requirements","修订后的交接需求")));
        jdbc.update("DELETE FROM oa_module_action_flow WHERE module_id=341807 AND action_code='submit'");
        var failure=assertThrows(ApiException.class,()->projectSpace.submitStandaloneHandover(handover,Map.of("revision",edited.get("revision"))));
        assertEquals(409,failure.code());
        assertEquals("draft",jdbc.queryForObject("SELECT status FROM oa_project_handover WHERE id=?",String.class,handover));
        assertNull(jdbc.queryForObject("SELECT workflow_request_id FROM oa_project_handover WHERE id=?",Long.class,handover));
    }
    @Test void projectServiceSettingsAreIndependentAndLegacyBackfillDoesNotOverwriteProjectOverrides() throws Exception {
        projectRuleDictionaries();
        assertTrue(((List<Map<String,Object>>)projects.options().get("serviceFeeRules")).stream().anyMatch(r->"Fee1".equals(r.get("value"))));
        var base=new LinkedHashMap<String,Object>(Map.of("name","项目服务配置甲","contractId",contract,"serviceType","recruitment_outsourcing","managerUserId",manager,"targetDate",LocalDate.now().plusDays(30).toString(),"serviceFeeRule","Fee1","serviceConfig",Map.of("recruitmentRequired",true,"payrollService",true,"managementFeeUnit","m","guaranteeDays",21)));
        long first=((Number)((Map<?,?>)command("add",base).get("result")).get("id")).longValue();
        base.put("name","项目服务配置乙");base.put("serviceFeeRule","Fee5");base.put("serviceConfig",Map.of("recruitmentRequired",false,"socialInsuranceService",true,"serviceFeePercent",2));
        long second=((Number)((Map<?,?>)command("add",base).get("result")).get("id")).longValue();
        var a=projects.detail(first);var b=projects.detail(second);
        assertEquals(true,a.get("recruitmentRequired"));assertEquals(false,b.get("recruitmentRequired"));assertEquals("Fee1",a.get("serviceFeeRule"));assertEquals("Fee5",b.get("serviceFeeRule"));
        assertEquals(21,((Number)((Map<?,?>)a.get("serviceConfig")).get("guaranteeDays")).intValue());
        assertEquals(2,projects.projects(Map.of("contractId",String.valueOf(contract))).size());assertTrue(projects.projects(Map.of("contractId","999999999")).isEmpty());
        String frozen=jdbc.queryForObject("SELECT service_settings_json FROM oa_delivery_project WHERE id=?",String.class,second);
        jdbc.update("UPDATE oa_contract_service_compat SET config_json='{\"recruitmentRequired\":false}' WHERE contract_id=?",contract);
        projectConfiguration.run(null);projectConfiguration.run(null);
        assertEquals(frozen,jdbc.queryForObject("SELECT service_settings_json FROM oa_delivery_project WHERE id=?",String.class,second));
        assertEquals(true,projects.detail(first).get("recruitmentRequired"));
        var invalid=new LinkedHashMap<>(base);invalid.put("serviceFeeRule","not-a-rule");assertThrows(ApiException.class,()->command("add",invalid));
        invalid.put("serviceFeeRule","Fee5");invalid.put("serviceConfig",Map.of("serviceFeePercent",101));assertThrows(ApiException.class,()->command("add",invalid));
    }

    @Test void recruitmentJdCreationAndEditingUseProjectScopeEvenWhenContractHasNoRecruitmentSetting() throws Exception {
        jdbc.update("UPDATE oa_contract_service_compat SET config_json='{\"recruitmentRequired\":false}' WHERE contract_id=?",contract);
        var input=new LinkedHashMap<String,Object>(Map.of("name","项目招聘独立开关","contractId",contract,"serviceType","recruitment_outsourcing","managerUserId",manager,"targetDate",LocalDate.now().plusDays(30).toString(),"serviceConfig",Map.of("recruitmentRequired",true)));
        long project=((Number)((Map<?,?>)command("add",input).get("result")).get("id")).longValue();
        var fields=new LinkedHashMap<String,Object>(Map.of("projectId",project,"customerId",customer,"contractId",contract,"ownerUserId",recruiter,"title","项目独立职位","headcount",2));
        var jd=recruitment.createJob(fields);long id=((Number)jd.get("id")).longValue();
        fields.remove("projectId");fields.put("revision",jd.get("revision"));fields.put("title","修改后的项目职位");
        assertEquals("修改后的项目职位",recruitment.updateJob(id,fields).get("title"));
    }

    @Test void unifiedWorkspacePaginatesAllProjectsAndUsesTheSameScopedPopulationForStatistics() {
        for(int n=0;n<11;n++)create();
        var sorted=projects.projects(Map.of());
        var page=projects.workspace(Map.of("pageNum","2","pageSize","3"));
        assertEquals(11,((Number)page.get("total")).intValue());
        var rows=(List<Map<String,Object>>)page.get("rows");
        assertEquals(sorted.subList(3,6).stream().map(p->p.get("id")).toList(),rows.stream().map(p->p.get("id")).toList());
        var summary=(Map<?,?>)page.get("summary");
        assertEquals(11,((Number)summary.get("total")).intValue());
        assertEquals(11,((Number)summary.get("unassigned")).intValue());
        assertEquals("active",rows.get(0).get("lifecycleStatus"));assertEquals("unassigned",rows.get(0).get("recruitmentStage"));
        jdbc.update("UPDATE oa_delivery_project SET name='唯一筛选客户项目' WHERE id=?",rows.get(0).get("id"));
        var filtered=projects.workspace(Map.of("keyword","唯一筛选","status","unassigned"));
        assertEquals(1,((Number)filtered.get("total")).intValue());
        assertEquals(1,((Number)((Map<?,?>)filtered.get("summary")).get("total")).intValue());
        login(outsider);
        var hidden=projects.workspace(Map.of());
        assertEquals(0,((Number)hidden.get("total")).intValue());
        assertEquals(0,((Number)((Map<?,?>)hidden.get("summary")).get("total")).intValue());
    }

    @Test void workspaceSeparatesLifecycleFromMonthlyProgressAndFiltersTheSignedServiceSelection() throws Exception {
        long recruitmentProject=create();
        jdbc.update("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,status,effective_version,start_date,end_date,terms_json) VALUES(?,'SERVICE-WORKSPACE','服务项目合同','position_outsourcing','active',1,CURRENT_DATE,DATEADD('YEAR',1,CURRENT_DATE),'[]')",customer);
        contract=jdbc.queryForObject("SELECT MAX(id) FROM oa_crm_contract",Long.class);
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',?,?)",contract,
                json.writeValueAsString(Map.of("serviceType","position_outsourcing","serviceConfig",Map.of("recruitmentRequired",false))),manager,manager);
        long service=create(),unmanaged=create(),paused=create(),closed=create();
        jdbc.update("UPDATE oa_delivery_project SET status='unassigned' WHERE id=?",service);
        jdbc.update("UPDATE oa_delivery_project SET manager_user_id=NULL WHERE id=?",unmanaged);
        jdbc.update("UPDATE oa_delivery_project SET status='paused',manager_user_id=NULL WHERE id=?",paused);
        jdbc.update("UPDATE oa_delivery_project SET status='completed',manager_user_id=NULL WHERE id=?",closed);
        for(var form:List.of(Map.of("month","2026-11","state","completed"),Map.of("month","2026-12","state","draft"),Map.of("month","2027-01","state","void")))
            jdbc.update("INSERT INTO oa_project_service_form(project_id,service_month,settlement_template,contract_version,details_json,status,create_by) VALUES(?,?,'unit_price_quantity',1,'{}',?,?)",service,form.get("month"),form.get("state"),manager);
        var page=projects.workspace(Map.of("serviceType","position_outsourcing","recruitmentRequired","0","status","active"));
        var rows=(List<Map<String,Object>>)page.get("rows");
        assertEquals(List.of(unmanaged,service),rows.stream().map(p->((Number)p.get("id")).longValue()).toList());
        var row=rows.stream().filter(p->((Number)p.get("id")).longValue()==service).findFirst().orElseThrow();assertEquals("unassigned",row.get("status"));assertEquals("active",row.get("lifecycleStatus"));
        assertEquals(2,((Number)row.get("serviceFormCount")).intValue());
        var progress=(Map<?,?>)row.get("serviceProgress");assertEquals("2026-12",progress.get("month"));assertEquals("待提交",progress.get("label"));
        var summary=(Map<?,?>)page.get("summary");
        assertEquals(4,((Number)summary.get("total")).intValue());
        assertEquals(1,((Number)summary.get("completed")).intValue());
        assertEquals(2,((Number)summary.get("active")).intValue());for(String key:List.of("managerUnassigned","paused"))assertEquals(1,((Number)summary.get(key)).intValue());
        assertEquals(0,((Number)summary.get("unassigned")).intValue());
        assertEquals(0,((Number)projects.workspace(Map.of("serviceType","position_outsourcing","recruitmentRequired","1")).get("total")).intValue());
        assertEquals(1,((Number)projects.workspace(Map.of("status","manager_unassigned")).get("total")).intValue());
        assertEquals("active",projects.detail(recruitmentProject).get("lifecycleStatus"));assertEquals("unassigned",projects.detail(recruitmentProject).get("recruitmentStage"));
        var state=body(service);state.put("status","paused");command("status",state);
        assertEquals("paused",projects.detail(service).get("lifecycleStatus"));
    }

    @Test void mergingOverviewAccessDoesNotGrantButtonsOrChangePublishedWorkflowBindings() {
        long readRole=99885;
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(?,'总览只读','overview_readonly','1')",readRole);
        jdbc.update("DELETE FROM sys_user_role WHERE user_id=?",outsider);
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",outsider,readRole);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341801)",readRole);
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='delivery_unified_workspace_v1'");
        jdbc.update("UPDATE sys_module SET status='0',hidden=0 WHERE module_id=341801");
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('workspace-keep-flow',1,1,341802,'项目台账','{}','published')");
        jdbc.update("DELETE FROM oa_module_action_flow WHERE module_id=341802 AND action_code='jobs'");
        jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341802,'jobs','workspace-keep-flow',1)");
        var count=jdbc.queryForObject("SELECT COUNT(*) FROM sys_module_action WHERE module_id=341802",Long.class);
        workspaceMigration.run(null);workspaceMigration.run(null);
        assertTrue(system.hasModuleAccess(outsider,341802));
        assertFalse(system.hasModuleAction(outsider,341802,"edit"));assertFalse(system.hasModuleAction(outsider,341802,"assign"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module WHERE role_id=? AND module_id=341802",Integer.class,readRole));
        assertEquals("项目总览",jdbc.queryForObject("SELECT module_name FROM sys_module WHERE module_id=341802",String.class));
        assertEquals("1",jdbc.queryForObject("SELECT status FROM sys_module WHERE module_id=341801",String.class));
        assertEquals(count,jdbc.queryForObject("SELECT COUNT(*) FROM sys_module_action WHERE module_id=341802",Long.class));
        assertEquals("workspace-keep-flow",jdbc.queryForObject("SELECT process_design_id FROM oa_module_action_flow WHERE module_id=341802 AND action_code='jobs'",String.class));
    }

    @Test void projectAndContractOptionsUseTheEffectiveServiceDatesInsteadOfUnpublishedEdits() throws Exception {
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',?,?)",contract,json.writeValueAsString(Map.of("serviceType","recruitment","startDate","2026-01-15","endDate","2027-12-20")),manager,manager);
        jdbc.update("UPDATE oa_crm_contract SET start_date='2027-02-01',end_date='2028-01-01' WHERE id=?",contract);
        long project=create();
        var detail=projects.detail(project);assertEquals("2026-01-15",String.valueOf(detail.get("projectStartDate")));assertEquals("2027-12-20",String.valueOf(detail.get("projectEndDate")));
        assertEquals(LocalDate.now().plusDays(30).toString(),String.valueOf(detail.get("targetDate")));
        var listed=projects.projects(Map.of()).stream().filter(row->((Number)row.get("id")).longValue()==project).findFirst().orElseThrow();assertEquals(detail.get("projectStartDate"),listed.get("projectStartDate"));
        var option=((List<Map<String,Object>>)projects.options().get("contracts")).stream().filter(row->((Number)row.get("id")).longValue()==contract).findFirst().orElseThrow();
        assertEquals(detail.get("projectStartDate"),option.get("projectStartDate"));assertEquals(detail.get("projectEndDate"),option.get("projectEndDate"));assertFalse(option.containsKey("effectiveContractJson"));
    }

    @Test void projectServiceSummaryUsesSignedRulesAndCurrentDictionaryLabels() throws Exception {
        var config=Map.of("recruitmentRequired",false,"payrollService",true,"socialInsuranceService",true,
                "housingFundService",false,"commercialInsuranceService",false,"managementFeeUnit","m");
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',?,?)",
                contract,json.writeValueAsString(Map.of("serviceType","full_risk_transfer","serviceFeeRule","Fee1","serviceConfig",config)),manager,manager);
        // Unpublished edits must not change the services or charging rules shown for an existing project.
        jdbc.update("UPDATE oa_crm_contract SET service_type='recruitment_outsourcing',service_fee_rule='Fee5',service_config_json=? WHERE id=?",
                json.writeValueAsString(Map.of("recruitmentRequired",true,"payrollService",false,"managementFeeUnit","h")),contract);
        jdbc.update("UPDATE sys_dict_data SET dict_label='自定义外包服务' WHERE dict_type='crm_contract_service_type' AND dict_value='full_risk_transfer'");
        jdbc.update("INSERT INTO sys_dict_data(dict_type,dict_value,dict_label,dict_sort,status) VALUES('ServiceFeeRules','Fee1','自定义管理费',0,'0'),('FeeJldw','m','按人按月',0,'0')");
        long project=create();
        var detail=projects.detail(project);
        assertEquals("招聘外包",detail.get("serviceTypeLabel"));
        assertEquals(false,detail.get("recruitmentRequired"));
        assertEquals(true,((Map<?,?>)detail.get("serviceConfig")).get("payrollService"));
        assertEquals(true,((Map<?,?>)detail.get("serviceConfig")).get("socialInsuranceService"));
        assertEquals(false,((Map<?,?>)detail.get("serviceConfig")).get("housingFundService"));
        assertEquals("Fee1",detail.get("serviceFeeRule"));
        assertEquals("自定义管理费",detail.get("serviceFeeRuleLabel"));
        assertEquals("m",detail.get("managementFeeUnit"));
        assertEquals("按人按月",detail.get("managementFeeUnitLabel"));
        var listed=projects.projects(Map.of()).stream().filter(row->((Number)row.get("id")).longValue()==project).findFirst().orElseThrow();
        var recent=((List<Map<String,Object>>)projects.overview().get("recent")).stream().filter(row->((Number)row.get("id")).longValue()==project).findFirst().orElseThrow();
        for(var row:List.of(listed,recent))for(var field:List.of("recruitmentRequired","serviceConfig","serviceTypeLabel","serviceFeeRuleLabel","managementFeeUnitLabel"))
            assertEquals(detail.get(field),row.get(field));
        jdbc.update("UPDATE sys_dict_data SET dict_label='新管理费名称' WHERE dict_type='ServiceFeeRules' AND dict_value='Fee1'");
        assertEquals("新管理费名称",projects.detail(project).get("serviceFeeRuleLabel"));
    }

    @Test void riskServiceFollowupLetsOnlyConfiguredApproverSetHandlerAndNotProjectManager() throws Exception {
        jdbc.update("UPDATE oa_crm_contract SET service_type='full_risk_transfer' WHERE id=?",contract);
        jdbc.update("UPDATE oa_contract_service_compat SET config_json='{\"recruitmentRequired\":false}' WHERE contract_id=? AND version_no=1",contract);
        long project=create();
        assertThrows(ApiException.class,()->recruitment.createJob(jd(project)));
        var process=Map.of("nodes",List.of(
                Map.of("id","start","type","start","name","开始"),
                Map.of("id","approve","type","approval","name","指定办事负责人","approver","delivery"+free,"editableFields",List.of("handlerUserId")),
                Map.of("id","end","type","end","name","结束")),
                "edges",List.of(Map.of("source","start","target","approve"),Map.of("source","approve","target","end")));
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('risk-followup-flow',1,1,341802,'外包项目跟进',?,'published')",json.writeValueAsString(process));
        jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341802,'service_followup','risk-followup-flow',1)");
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='service_followup'");
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_module_action WHERE module_id=341802 AND action_code='service_followup' AND handler_key='delivery.project.service_followup' AND flow_design_enabled=1 AND status='0'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_module_action_flow WHERE tenant_app_id=1 AND module_id=341802 AND action_code='service_followup' AND approval_enabled=1",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_process_design WHERE id='risk-followup-flow' AND status='published'",Integer.class));
        assertFalse(flowBindings.activeDesign(1,341802,"service_followup").isEmpty());
        assertTrue(com.seal.oa.system.ModuleActionService.enabled(moduleActions.action(341802,"service_followup").get("flowDesignEnabled")));
        long serviceJob=((Number)projects.saveServiceJob(project,0,Map.of("title","客服挂靠","ownerUserId",manager,"socialInsurance","按合同购买五险","housingFund","按城市基数缴纳","commercialInsurance","购买意外险")).get("id")).longValue();
        long secondProject=create();
        long secondJob=((Number)projects.saveServiceJob(secondProject,0,Map.of("title","保洁挂靠","ownerUserId",manager)).get("id")).longValue();
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?",Integer.class,contract));
        assertTrue(recruitment.jobs(Map.of()).stream().noneMatch(j -> ((Number)j.get("id")).longValue()==serviceJob));
        assertThrows(ApiException.class,()->recruitment.job(serviceJob,false));
        Map<String,Object> payload=body(project);
        payload.put("jobId",serviceJob);payload.put("jobRevision",0);
        payload.putAll(Map.of("deliveryProjectFollowup",true,"socialInsurance","按合同购买五险","housingFund","按城市基数缴纳","commercialInsurance","购买意外险","handlerUserId",outsider));
        jdbc.update("UPDATE oa_delivery_project SET status='paused' WHERE id=?",project);
        assertEquals(409,assertThrows(ApiException.class,()->command("service_followup",payload)).code());
        jdbc.update("UPDATE oa_delivery_project SET status='unassigned' WHERE id=?",project);
        Map<String,Object> response=command("service_followup",payload);
        assertEquals("pendingApproval",response.get("status"));
        long request=((Number)response.get("requestId")).longValue();
        assertThrows(ApiException.class,()->command("service_followup",payload));
        assertThrows(ApiException.class,()->projects.saveServiceJob(project,serviceJob,Map.of("title","覆盖审批资料","ownerUserId",manager,"revision",0)));
        assertFalse(requests.payload(request).containsKey("handlerUserId"),"Applicant-supplied handler must be discarded");
        assertEquals(manager,jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        var detail=workflow.pendingTask(String.valueOf(response.get("taskId")),free);
        assertEquals(Set.of("handlerUserId"),detail.get("approvalEditableFields"));
        login(free);
        assertTrue(projects.followupAssignees(String.valueOf(response.get("instanceId")),String.valueOf(response.get("taskId")))
                .stream().anyMatch(person -> ((Number)person.get("id")).longValue()==outsider));
        assertThrows(ApiException.class,()->workflow.complete(Map.of("taskId",response.get("taskId"),"instanceId",response.get("instanceId"),
                "variables",Map.of("pass",true,"approvalFields",Map.of("managerUserId",outsider))),free));
        workflow.complete(Map.of("taskId",response.get("taskId"),"instanceId",response.get("instanceId"),
                "variables",Map.of("pass",true,"approvalFields",Map.of("handlerUserId",outsider))),free);
        assertEquals(manager,jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_event WHERE project_id=? AND event_type='service_followup'",Integer.class,project));
        assertEquals(outsider,jdbc.queryForObject("SELECT user_id FROM oa_todo WHERE business_type='deliveryProjectFollowup' AND business_id=?",Long.class,project));
        assertEquals("按合同购买五险",json.readTree(jdbc.queryForObject("SELECT payload_json FROM oa_delivery_project_event WHERE project_id=? AND event_type='service_followup'",String.class,project)).path("socialInsurance").asText());
        assertEquals("active",jdbc.queryForObject("SELECT status FROM oa_recruit_job WHERE id=?",String.class,serviceJob));
        assertEquals(outsider,jdbc.queryForObject("SELECT handler_user_id FROM oa_recruit_job WHERE id=?",Long.class,serviceJob));
        assertEquals("draft",jdbc.queryForObject("SELECT status FROM oa_recruit_job WHERE id=?",String.class,secondJob));
        login(manager);
        Map<String,Object> blockedClose=body(project);blockedClose.put("status","completed");
        assertTrue(assertThrows(ApiException.class,()->command("status",blockedClose)).getMessage().contains("未完成的服务 JD"));
        login(outsider);
        // Receiving the task alone does not grant the space operation.
        assertEquals(403,assertThrows(ApiException.class,()->projects.completeServiceJob(project,serviceJob,Map.of("revision",1))).code());
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES (?,341802,'service_followup')",deliveryRole);
        projects.completeServiceJob(project,serviceJob,Map.of("revision",1));
        assertEquals("done",jdbc.queryForObject("SELECT status FROM oa_todo WHERE task_id=?",String.class,"delivery-service-job-"+serviceJob));
        login(manager);
        Map<String,Object> close=body(project);close.put("status","completed");command("status",close);
        assertEquals("completed",projects.detail(project).get("status"));

    }

    @Test void unpublishedServiceFlowExecutesDirectlyAndAnOldContractToggleCannotHideServiceWork() throws Exception {
        jdbc.update("UPDATE oa_crm_contract SET service_type='full_risk_transfer' WHERE id=?",contract);
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,status,snapshot_json,submit_user_id,approval_user_id) VALUES(?,1,'active',?,?,?)",contract,json.writeValueAsString(Map.of("serviceType","full_risk_transfer","serviceConfig",Map.of("recruitmentRequired",false,"serviceJdRequired",false))),manager,free);
        long project=create();
        assertEquals(true,projects.detail(project).get("serviceJdRequired"));
        var serviceJob=projects.saveServiceJob(project,0,Map.of("title","社保服务事项","ownerUserId",manager));
        long serviceJobId=((Number)serviceJob.get("id")).longValue();
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='service_followup'");
        var response=command("service_followup",Map.of("projectId",project,"jobId",serviceJobId,"jobRevision",0,"handlerUserId",outsider));
        assertEquals("completed",response.get("status"));
        assertEquals("active",jdbc.queryForObject("SELECT status FROM oa_recruit_job WHERE id=?",String.class,serviceJobId));
        assertNull(jdbc.queryForObject("SELECT handler_user_id FROM oa_recruit_job WHERE id=?",Long.class,serviceJobId));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProjectFollowup' AND business_id=?",Integer.class,project));
    }

    @Test void serviceJdApprovalsAreIndependentAndRejectedDraftCanBeEditedAndResubmitted() throws Exception {
        jdbc.update("UPDATE oa_crm_contract SET service_type='partial_risk_transfer' WHERE id=?",contract);
        jdbc.update("UPDATE oa_contract_service_compat SET config_json='{\"recruitmentRequired\":false}' WHERE contract_id=? AND version_no=1",contract);
        long project=create();
        var nodes=List.of(Map.of("id","start","type","start","name","开始"),Map.of("id","approve","type","approval","name","指定办事负责人","approver","delivery"+free,"editableFields",List.of("handlerUserId")),Map.of("id","end","type","end","name","结束"));
        var process=Map.of("nodes",nodes,"edges",List.of(Map.of("source","start","target","approve"),Map.of("source","approve","target","end")));
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('service-jd-flow',1,1,341802,'服务 JD 审批',?,'published')",json.writeValueAsString(process));
        jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341802,'service_followup','service-jd-flow',1)");
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='service_followup'");
        long first=((Number)projects.saveServiceJob(project,0,Map.of("title","客服","ownerUserId",manager)).get("id")).longValue();
        long second=((Number)projects.saveServiceJob(project,0,Map.of("title","保洁","ownerUserId",manager)).get("id")).longValue();
        var a=command("service_followup",Map.of("projectId",project,"jobId",first,"jobRevision",0));
        var b=command("service_followup",Map.of("projectId",project,"jobId",second,"jobRevision",0));
        login(free);
        workflow.complete(Map.of("taskId",b.get("taskId"),"instanceId",b.get("instanceId"),"variables",Map.of("pass",false,"comment","请完善")),free);
        assertEquals("rejected",jdbc.queryForObject("SELECT demand_status FROM oa_recruit_job WHERE id=?",String.class,second));
        assertEquals("pending",jdbc.queryForObject("SELECT demand_status FROM oa_recruit_job WHERE id=?",String.class,first));
        login(manager);
        projects.saveServiceJob(project,second,Map.of("title","保洁修订","ownerUserId",manager,"revision",1,"socialInsurance","已完善"));
        var retry=command("service_followup",Map.of("projectId",project,"jobId",second,"jobRevision",2));
        login(free);
        for(var response:List.of(a,retry)) workflow.complete(Map.of("taskId",response.get("taskId"),"instanceId",response.get("instanceId"),"variables",Map.of("pass",true,"approvalFields",Map.of("handlerUserId",outsider))),free);
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_recruit_job j JOIN oa_delivery_project_job pj ON pj.job_id=j.id WHERE pj.project_id=? AND j.status='active'",Integer.class,project));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProjectFollowup' AND business_id=? AND status='todo'",Integer.class,project));
    }

    @Test void projectBranchUsesSignedRecruitmentSettingAndLegacyFollowupRequestsStillExecute() throws Exception {
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'signed',?,?)",contract,"{\"serviceType\":\"full_risk_transfer\",\"serviceConfig\":{\"recruitmentRequired\":false}}",manager,free);
        // Changing the classification must not change the running project's signed recruitment setting.
        jdbc.update("UPDATE oa_crm_contract SET service_type='recruitment_outsourcing' WHERE id=?",contract);
        long project=create();
        assertEquals("recruitment_outsourcing",projects.detail(project).get("serviceType"));
        assertThrows(ApiException.class,()->recruitment.createJob(jd(project)));
        var legacy=body(project);
        legacy.putAll(Map.of("submitterId",manager,"handlerUserId",outsider,"socialInsurance","旧审批内容"));
        projects.execute(new com.seal.oa.workflow.WorkflowActionContext(999,341802,"service_followup","delivery.project.service_followup",Map.of(),legacy,manager,"delivery"+manager));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProjectFollowup' AND business_id=?",Integer.class,project));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_job WHERE project_id=?",Integer.class,project));
    }

    Map<String,Object> jobAssignment(long project,long jobId,String mode,long owner) {
        var payload=body(project);
        payload.putAll(Map.of("operation","assign","assignmentMode",mode,"jobId",jobId,"jobRevision",jdbc.queryForObject("SELECT revision FROM oa_recruit_job WHERE id=?",Integer.class,jobId),"ownerUserId",owner));
        return payload;
    }

    @Test void perJobAssignmentCannotBypassInitialProjectAllocationOrItsButtonPermission() {
        long project=create();link(project);
        var before=jobAssignment(project,job,"individual",recruiter);
        assertTrue(assertThrows(ApiException.class,()->command("assign_job",before)).getMessage().contains("请先分配项目"));
        before.put("submitterId",manager);
        assertThrows(ApiException.class,()->projects.execute(new com.seal.oa.workflow.WorkflowActionContext(999,341802,"assign_job","delivery.project.assign_job",Map.of(),before,manager,"delivery"+manager)));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_member WHERE project_id=?",Integer.class,project));
        assign(project,recruiter);
        command("assign_job",jobAssignment(project,job,"individual",outsider));
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341802 AND action_code='assign_job'",role);
        assertThrows(ApiException.class,()->command("assign_job",jobAssignment(project,job,"project",free)));
        assertThrows(ApiException.class,()->command("jobs",jobAssignment(project,job,"project",free)));
        assertEquals(1,jdbc.queryForObject("SELECT custom_assignment FROM oa_delivery_project_job WHERE job_id=?",Integer.class,job));
    }

    @Test void restoringOneJobUsesCurrentProjectTeamAndResumesFutureTransfersWithoutChangingOtherJobsOrCandidates() {
        long project=create();assign(project,recruiter);
        long otherJob=((Number)recruitment.createJob(jd(project)).get("id")).longValue();
        command("assign_job",jobAssignment(project,job,"individual",outsider));
        command("assign_job",jobAssignment(project,otherJob,"individual",outsider));
        assign(project,free);
        assertEquals(outsider,jdbc.queryForObject("SELECT owner_user_id FROM oa_recruit_job WHERE id=?",Long.class,job));
        jdbc.update("INSERT INTO oa_recruit_talent(owner_user_id,name,create_by) VALUES (?,'保留归属测试',?)",recruiter,recruiter);
        long talent=jdbc.queryForObject("SELECT MAX(id) FROM oa_recruit_talent",Long.class);
        jdbc.update("INSERT INTO oa_recruit_application(job_id,talent_id,consultant_id,stage) VALUES (?,?,?,'recommended')",job,talent,recruiter);
        int otherRevision=jdbc.queryForObject("SELECT revision FROM oa_recruit_job WHERE id=?",Integer.class,otherJob);
        int todos=jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProject' AND business_id=?",Integer.class,project);
        command("assign_job",jobAssignment(project,job,"project",outsider)); // Client-supplied owner is ignored for inheritance.
        assertEquals(0,jdbc.queryForObject("SELECT custom_assignment FROM oa_delivery_project_job WHERE job_id=?",Integer.class,job));
        assertEquals(free,jdbc.queryForObject("SELECT owner_user_id FROM oa_recruit_job WHERE id=?",Long.class,job));
        assertEquals("[]",jdbc.queryForObject("SELECT collaborators_json FROM oa_recruit_job WHERE id=?",String.class,job));
        assertEquals(outsider,jdbc.queryForObject("SELECT owner_user_id FROM oa_recruit_job WHERE id=?",Long.class,otherJob));
        assertEquals(otherRevision,jdbc.queryForObject("SELECT revision FROM oa_recruit_job WHERE id=?",Integer.class,otherJob));
        assertEquals(todos,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProject' AND business_id=?",Integer.class,project));
        assertThrows(ApiException.class,()->command("assign_job",jobAssignment(project,job,"project",outsider)));
        assign(project,recruiter);
        assertEquals(recruiter,jdbc.queryForObject("SELECT owner_user_id FROM oa_recruit_job WHERE id=?",Long.class,job));
        assertEquals(outsider,jdbc.queryForObject("SELECT owner_user_id FROM oa_recruit_job WHERE id=?",Long.class,otherJob));
        assertEquals(recruiter,jdbc.queryForObject("SELECT consultant_id FROM oa_recruit_application WHERE job_id=?",Long.class,job));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_event WHERE project_id=? AND payload_json LIKE '%\"assignmentMode\":\"project\"%'",Integer.class,project));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void restoringJobUsesExistingApprovalAndRevalidatesRevisionBeforeCompletion(boolean stale) throws Exception {
        long project=create();assign(project,recruiter);
        command("assign_job",jobAssignment(project,job,"individual",outsider));
        var process=Map.of("nodes",List.of(Map.of("id","start","type","start","name","开始"),Map.of("id","approve","type","approval","name","审批职位分工","approver","delivery"+free),Map.of("id","end","type","end","name","结束")),"edges",List.of(Map.of("source","start","target","approve"),Map.of("source","approve","target","end")));
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('restore-job-flow',1,1,341802,'职位分工审批',?,'published')",json.writeValueAsString(process));
        jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341802,'assign_job','restore-job-flow',1)");
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='assign_job'");
        var response=command("assign_job",jobAssignment(project,job,"project",outsider));
        assertEquals("pendingApproval",response.get("status"));
        assertEquals(outsider,jdbc.queryForObject("SELECT owner_user_id FROM oa_recruit_job WHERE id=?",Long.class,job));
        assertEquals(1,jdbc.queryForObject("SELECT custom_assignment FROM oa_delivery_project_job WHERE job_id=?",Integer.class,job));
        assertTrue(json.writeValueAsString(requests.payload(((Number)response.get("requestId")).longValue())).contains("恢复跟随项目"));
        if(stale) {
            jdbc.update("UPDATE oa_recruit_job SET revision=revision+1 WHERE id=?",job);
            assertThrows(ApiException.class,()->requests.updateWorkflowState(String.valueOf(response.get("instanceId")),((Number)response.get("requestId")).longValue(),"审批通过","",""));
            assertEquals(outsider,jdbc.queryForObject("SELECT owner_user_id FROM oa_recruit_job WHERE id=?",Long.class,job));
            assertEquals(1,jdbc.queryForObject("SELECT custom_assignment FROM oa_delivery_project_job WHERE job_id=?",Integer.class,job));
        } else {
            requests.updateWorkflowState(String.valueOf(response.get("instanceId")),((Number)response.get("requestId")).longValue(),"审批通过","","");
            assertEquals(recruiter,jdbc.queryForObject("SELECT owner_user_id FROM oa_recruit_job WHERE id=?",Long.class,job));
            assertEquals(0,jdbc.queryForObject("SELECT custom_assignment FROM oa_delivery_project_job WHERE job_id=?",Integer.class,job));
        }
    }

    Map<String,Object> jd(long project) {
        return new LinkedHashMap<>(Map.of("projectId",project,"projectRevision",body(project).get("revision"),"title","PM 新建的项目 JD","ownerUserId",manager,
                "headcount",3,"salaryMin",8000,"salaryMax",12000,"requirements","负责门店运营与招聘协作"));
    }

    @Test void pmCreatesJDInProjectConfirmsDemandThenAssignsDeliveryWithoutJobManagementAccess() {
        long project=create();
        var draft=recruitment.createJob(jd(project));long newJob=((Number)draft.get("id")).longValue();
        assertEquals(contract,((Number)draft.get("contractId")).longValue());
        assertEquals(customer,((Number)draft.get("customerId")).longValue());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_job WHERE project_id=? AND job_id=?",Integer.class,project,newJob));
        var allocation=body(project);allocation.put("ownerUserId",recruiter);
        assertTrue(assertThrows(ApiException.class,()->command("assign",allocation)).getMessage().contains("确认"));
        assertFalse((Boolean)projects.detail(project).get("readyForAssignment"));
        actions.execute(new LinkedHashMap<>(Map.of("moduleId",341301,"actionCode","demand","payload",new LinkedHashMap<>(Map.of("entityId",newJob,"revision",draft.get("revision"))),"submissionKey","jd_"+UUID.randomUUID())));
        assertTrue((Boolean)projects.detail(project).get("readyForAssignment"));
        var confirmedAllocation=body(project);confirmedAllocation.put("ownerUserId",recruiter);command("assign",confirmedAllocation);
        assertEquals(recruiter,jdbc.queryForObject("SELECT owner_user_id FROM oa_recruit_job WHERE id=?",Long.class,newJob));
        jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id=341802",deliveryRole);
        grantPersonal("accept");
        login(recruiter);
        personalCommand("accept",body(project));
        var jobs=(List<Map<String,Object>>)projects.myDetail(project).get("jobs");
        assertEquals(1,jobs.size());assertEquals("负责门店运营与招聘协作",jobs.get(0).get("requirements"));
        assertThrows(ApiException.class,()->personalCommand("jobs",body(project)));
        login(manager);
        jdbc.update("UPDATE sys_role SET data_scope='5' WHERE role_id=?",role);
        jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",outsider,customer);
        assertEquals(newJob,((Number)recruitment.jobDetail(newJob).get("id")).longValue(),"PM keeps access to the JD after recruiter assignment");
        assertTrue(((List<Map<String,Object>>)recruitment.options().get("customers")).stream().anyMatch(c->((Number)c.get("id")).longValue()==customer));
    }

    @Test void automaticJDLinkIsAtomicAndRejectsWrongProjectOrStaleRevision() {
        long project=create();
        var wrong=jd(project);wrong.put("contractId",contract+1000);
        assertThrows(ApiException.class,()->recruitment.createJob(wrong));
        var invalid=jd(project);invalid.put("salaryMax",100);
        assertThrows(ApiException.class,()->recruitment.createJob(invalid));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_job WHERE project_id=?",Integer.class,project));
        var stale=jd(project);stale.put("projectRevision",999);
        assertThrows(ApiException.class,()->recruitment.createJob(stale));
        login(outsider);
        assertThrows(ApiException.class,()->recruitment.createJob(jd(project)));
        login(manager);
        jdbc.update("UPDATE oa_delivery_project SET status='cancelled' WHERE id=?",project);
        assertThrows(ApiException.class,()->recruitment.createJob(jd(project)));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_recruit_job WHERE title='PM 新建的项目 JD'",Integer.class));
    }

    @Test void creatingJDHonorsPublishedProjectLinkApprovalBeforeAssociation() throws Exception {
        long project=create();
        var process=Map.of("nodes",List.of(Map.of("id","start","type","start","name","开始"),Map.of("id","approve","type","approval","name","JD 关联审核","approver","delivery"+free),Map.of("id","end","type","end","name","结束")),"edges",List.of(Map.of("source","start","target","approve"),Map.of("source","approve","target","end")));
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('jd-link-flow',1,1,341802,'JD 关联审核',?,'published')",json.writeValueAsString(process));
        jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341802,'jobs','jd-link-flow',1)");
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='jobs'");
        var result=recruitment.createJob(jd(project));
        assertEquals("pendingApproval",result.get("projectLinkStatus"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_job WHERE project_id=?",Integer.class,project));
        long request=((Number)result.get("projectLinkRequestId")).longValue();
        String instance=jdbc.queryForObject("SELECT process_instance_id FROM oa_workflow_request WHERE id=?",String.class,request);
        requests.updateWorkflowState(instance,request,"审批通过","","");
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_job WHERE project_id=? AND job_id=?",Integer.class,project,result.get("id")));
        assertFalse((Boolean)projects.detail(project).get("readyForAssignment"),"linked draft still needs demand confirmation");
    }

    @Test void allocationRequiresConfirmedRecruitableJDAndRechecksWhenApprovalCompletes() throws Exception {
        long project=create();
        var allocation=body(project);allocation.put("ownerUserId",recruiter);
        assertThrows(ApiException.class,()->command("assign",allocation));
        link(project);
        jdbc.update("UPDATE oa_recruit_job SET demand_status='pending' WHERE id=?",job);
        var draftAllocation=body(project);draftAllocation.put("ownerUserId",recruiter);
        assertThrows(ApiException.class,()->command("assign",draftAllocation));
        jdbc.update("UPDATE oa_recruit_job SET demand_status='approved',status='closed' WHERE id=?",job);
        assertThrows(ApiException.class,()->command("assign",draftAllocation));
        jdbc.update("UPDATE oa_recruit_job SET status='recruiting' WHERE id=?",job);
        var process=Map.of("nodes",List.of(Map.of("id","start","type","start","name","开始"),Map.of("id","approve","type","approval","name","分配审核","approver","delivery"+free),Map.of("id","end","type","end","name","结束")),"edges",List.of(Map.of("source","start","target","approve"),Map.of("source","approve","target","end")));
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('jd-allocation-flow',1,1,341802,'分配审核',?,'published')",json.writeValueAsString(process));
        jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341802,'assign','jd-allocation-flow',1)");
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='assign'");
        var response=command("assign",draftAllocation);
        assertEquals("pendingApproval",response.get("status"));
        jdbc.update("UPDATE oa_recruit_job SET status='closed' WHERE id=?",job);
        assertThrows(ApiException.class,()->requests.updateWorkflowState(String.valueOf(response.get("instanceId")),((Number)response.get("requestId")).longValue(),"审批通过","",""));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_member WHERE project_id=?",Integer.class,project));
    }

    @Test void jobMenuMovesOnceAndRetainsModuleIdentityActionsAndApprovalSettings() {
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='project_pm_job_management_v1'");
        jdbc.update("UPDATE sys_module SET parent_id=341300,path='jobs' WHERE module_id=341301");
        var before=moduleActions.action(341301,"demand");
        moduleActions.bootstrap();
        assertEquals(341800L,jdbc.queryForObject("SELECT parent_id FROM sys_module WHERE module_id=341301",Long.class));
        assertEquals(before,moduleActions.action(341301,"demand"));
        jdbc.update("UPDATE sys_module SET module_name='项目 JD' WHERE module_id=341301");
        moduleActions.bootstrap();
        assertEquals("项目 JD",jdbc.queryForObject("SELECT module_name FROM sys_module WHERE module_id=341301",String.class));
    }

    void grantPersonal(String... codes) {
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) SELECT ?,341305 WHERE NOT EXISTS(SELECT 1 FROM sys_role_module WHERE role_id=? AND module_id=341305)",deliveryRole,deliveryRole);
        for (String code : codes) jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341305,?)",deliveryRole,code);
    }
    Map<String,Object> personalCommand(String action, Map<String,Object> payload) {
        return actions.execute(new LinkedHashMap<>(Map.of("moduleId",341305,"actionCode",action,"payload",new LinkedHashMap<>(payload),"submissionKey","personal_"+UUID.randomUUID())));
    }

    @Test void personalPageAllowsAcceptanceAndRecruitmentProgressWithoutProjectFollowupOrStatusFilters() throws Exception {
        long project=create(), unrelated=create(); assign(project,recruiter);
        grantPersonal("accept","jobs");
        jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id=341802",deliveryRole);
        login(recruiter);
        String token="Bearer "+jwt.createToken(recruiter,"delivery"+recruiter);
        mvc.perform(get("/project/delivery/my-projects").header("Authorization",token)).andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.total").value(1));
        mvc.perform(get("/project/delivery/projects").header("Authorization",token)).andExpect(jsonPath("$.code").value(403));
        login(recruiter);
        jdbc.update("UPDATE sys_role SET data_scope='1' WHERE role_id=?",deliveryRole);
        assertEquals(1,projects.myProjects(Map.of("mine","0","userId",String.valueOf(manager))).size());
        assertThrows(ApiException.class,()->projects.myDetail(unrelated));
        assertThrows(ApiException.class,()->personalCommand("followup",body(unrelated)));
        personalCommand("accept",body(project));
        assertEquals("active",projects.myDetail(project).get("status"));
        var link=body(project); link.putAll(Map.of("jobId",job,"operation","link"));
        assertThrows(ApiException.class,()->personalCommand("jobs",link));
        assertEquals(1,((List<?>)projects.myDetail(project).get("jobs")).size());
        assertEquals(1,projects.myProjects(Map.of("bucket","active")).size());
        assertEquals(1,projects.myProjects(Map.of("bucket","pending")).size());
        assertThrows(ApiException.class,()->personalCommand("edit",body(project)));
        assertThrows(ApiException.class,()->personalCommand("status",body(project)));
        assertThrows(ApiException.class,()->personalCommand("assign_job",body(project)));
        var forged=body(project);forged.putAll(Map.of("operation","assign","jobId",job,"ownerUserId",free,"reason","尝试绕过独立按钮权限"));
        assertThrows(ApiException.class,()->personalCommand("jobs",forged));
        assertEquals(recruiter,jdbc.queryForObject("SELECT owner_user_id FROM oa_recruit_job WHERE id=?",Long.class,job));
    }

    @Test void salesAndDeliveryStaffShareMyProjectsMenuWhilePersonalBoardStaysSeparate() {
        var myProjectsMenu=jdbc.queryForMap("SELECT parent_id,module_name,route_name,path FROM sys_module WHERE module_id=341305");
        assertEquals(341800L,((Number)myProjectsMenu.get("parent_id")).longValue());assertEquals("我的项目",myProjectsMenu.get("module_name"));assertEquals("DeliveryMyProjects",myProjectsMenu.get("route_name"));
        assertEquals("经营看板",jdbc.queryForObject("SELECT module_name FROM sys_module WHERE module_id=341804",String.class));
        long project=create();jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",outsider,customer);login(outsider);
        var rows=projects.myProjects(Map.of());assertEquals(1,rows.size());assertEquals(project,((Number)rows.get(0).get("id")).longValue());assertEquals("sales",rows.get(0).get("myRole"));
        var detail=projects.myDetail(project);assertEquals("项目测试客户",detail.get("customerName"));assertEquals("sales",detail.get("myRole"));
    }

    @Test void customerAndContractRolesReceiveOnlyTheNewPersonalProjectListModule() {
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,340352)",role);
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='project_management_personal_menus_v1'");
        projectPersonalMenusMigration.run(new org.springframework.boot.DefaultApplicationArguments(new String[0]));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module WHERE role_id=? AND module_id=341305",Integer.class,role));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module_action WHERE role_id=? AND module_id=341305",Integer.class,role));
    }

    @Test void jobParticipantsAndProjectCollaboratorsSeeOnlyAccessibleJobsAndCannotTakeOverProjectOperations() {
        long project=create();link(project);assign(project,free);
        jdbc.update("UPDATE oa_recruit_job SET owner_user_id=?,collaborators_json='[]' WHERE id=?",recruiter,job);
        jdbc.update("INSERT INTO oa_recruit_job(customer_id,contract_id,owner_user_id,title,code,headcount,status,demand_status,create_by) VALUES (?,?,?,'其他顾问的职位','PRIVATE-JOB',1,'recruiting','approved',?)",customer,contract,outsider,manager);
        long hidden=jdbc.queryForObject("SELECT MAX(id) FROM oa_recruit_job",Long.class);
        jdbc.update("INSERT INTO oa_delivery_project_job(project_id,job_id,custom_assignment) VALUES(?,?,1)",project,hidden);
        grantPersonal("accept","jobs","assign_job","unlink_job");
        login(recruiter);
        var detail=projects.myDetail(project);
        assertEquals("jobOwner",detail.get("myRole"));
        assertEquals(false,detail.get("canManageJobs"));
        assertEquals(1,((List<?>)detail.get("jobs")).size());
        assertThrows(ApiException.class,()->personalCommand("accept",body(project)));
        assertThrows(ApiException.class,()->projects.myAvailableJobs(project));
        var operation=body(project);operation.putAll(Map.of("jobId",job,"operation","unlink","reason","协作人不能擅自移除职位"));
        assertThrows(ApiException.class,()->personalCommand("unlink_job",operation));
        jdbc.update("INSERT INTO oa_delivery_project_member(project_id,user_id,member_role) VALUES(?,?,'collaborator')",project,recruiter);
        assertEquals("collaborator",projects.myDetail(project).get("myRole"));
        assertEquals(1,projects.myProjects(Map.of()).size());
    }

    @Test void managerNarrativesAreOptionalAndStillValidateDatesStaffAndRevision() {
        long project=create();link(project);
        var assignment=body(project);assignment.put("ownerUserId",recruiter);command("assign",assignment);
        login(recruiter);command("accept",body(project));
        login(manager);
        var pause=body(project);pause.put("status","paused");command("status",pause);
        assertEquals("paused",projects.detail(project).get("status"));
        var resume=body(project);resume.put("status","resume");command("status",resume);
        var invalid=body(project);invalid.put("reason","a".repeat(2001));invalid.put("status","paused");
        assertThrows(ApiException.class,()->command("status",invalid));
    }

    @Test void splitJobButtonsRequireTheirOwnGrantsAndLegacyLinkCannotPerformUnlinkOrAssignment() {
        long project=create();link(project);
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341802 AND action_code IN ('assign_job','unlink_job')",role);
        var unlink=body(project);unlink.putAll(Map.of("operation","unlink","jobId",job,"reason","解除职位关联"));
        assertThrows(ApiException.class,()->command("jobs",unlink));
        assertThrows(ApiException.class,()->command("unlink_job",unlink));
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'unlink_job')",role);
        command("unlink_job",unlink);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_job WHERE project_id=?",Integer.class,project));
    }

    @Test void personalModuleMigrationPreservesApprovalBindingsAndDoesNotRestoreRevokedGrants() {
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='delivery_personal_projects_v1'");
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='jobs'");
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('personal-migration-flow',1,1,341802,'职位关联审批','{}','published')");
        jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341802,'jobs','personal-migration-flow',1)");
        moduleActions.bootstrap();
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module WHERE role_id=? AND module_id=341305",Integer.class,deliveryRole));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module_action WHERE role_id=? AND module_id=341305 AND action_code='accept'",Integer.class,deliveryRole));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module_action WHERE role_id=? AND module_id=341305 AND action_code='assign_job'",Integer.class,deliveryRole));
        assertEquals("personal-migration-flow",jdbc.queryForObject("SELECT process_design_id FROM oa_module_action_flow WHERE module_id=341305 AND action_code='jobs'",String.class));
        assertEquals(1,jdbc.queryForObject("SELECT flow_design_enabled FROM sys_module_action WHERE module_id=341305 AND action_code='jobs'",Integer.class));
        jdbc.update("DELETE FROM sys_role_module WHERE role_id=? AND module_id=341305",deliveryRole);
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341305",deliveryRole);
        moduleActions.bootstrap();
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module WHERE role_id=? AND module_id=341305",Integer.class,deliveryRole));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module_action WHERE role_id=? AND module_id=341305",Integer.class,deliveryRole));
    }

    @Test void projectFollowupIsRetiredAndNewSubmissionsAreRejectedEvenThroughTheExecutor() {
        for (long module : List.of(341305L,341802L)) {
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_module_action WHERE module_id=? AND action_code='followup' AND status='0'",Integer.class,module));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_module_action_flow WHERE module_id=? AND action_code='followup'",Integer.class,module));
        }
        long project=create();
        var payload=body(project);payload.put("nextDate",LocalDate.now().plusDays(1).toString());
        assertThrows(ApiException.class,()->command("followup",payload));
        assertThrows(ApiException.class,()->personalCommand("followup",payload));
        var error=assertThrows(ApiException.class,()->requests.executeDirect(341802,"followup","delivery.project.followup",Map.of(),payload,manager,"delivery"+manager));
        assertTrue(error.getMessage().contains("已停用"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_event WHERE project_id=? AND event_type='followup'",Integer.class,project));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"delivery.project.followup",""})
    void retirementPreservesHistoryAndCompletesPendingFollowupWithOrWithoutHandlerSnapshot(String handler) throws Exception {
        long project=create();assign(project,recruiter);
        jdbc.update("INSERT INTO oa_delivery_project_event(project_id,event_type,content,payload_json,operator_id) VALUES(?,'followup','历史项目跟进','{}',?)",project,manager);
        var payload=body(project);payload.putAll(Map.of("content","旧申请的进展","nextDate",LocalDate.now().plusDays(2).toString(),"submitterId",manager));
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,handler_key,status,flow_design_enabled) VALUES(341802,'followup','登记项目跟进','delivery.project.followup','0',1) ON DUPLICATE KEY UPDATE status='0',flow_design_enabled=1");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'followup')",role);
        jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341802,'followup','old-followup-flow',1)");
        jdbc.update("INSERT INTO oa_workflow_request(module_id,action_code,handler_key,title,payload_json,status,create_by) VALUES(341802,'followup',?,'历史跟进审批',?,'running',?)",handler,json.writeValueAsString(payload),"delivery"+manager);
        long request=jdbc.queryForObject("SELECT MAX(id) FROM oa_workflow_request",Long.class);
        jdbc.update("UPDATE oa_delivery_project SET workflow_request_id=? WHERE id=?",request,project);
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='delivery_project_followup_removed_v1'");
        moduleActions.bootstrap();moduleActions.bootstrap();
        assertEquals(handler.isBlank()?"1":"2",jdbc.queryForObject("SELECT status FROM sys_module_action WHERE module_id=341802 AND action_code='followup'",String.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module_action WHERE module_id=341802 AND action_code='followup'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_module_action_flow WHERE module_id=341802 AND action_code='followup'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_event WHERE project_id=? AND event_type='followup'",Integer.class,project));
        requests.updateWorkflowState("old-followup-"+request,request,"审批通过","","");
        assertEquals("approved",jdbc.queryForObject("SELECT status FROM oa_workflow_request WHERE id=?",String.class,request));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_event WHERE project_id=? AND event_type='followup'",Integer.class,project));
        assertTrue(((List<?>)projects.detail(project).get("events")).stream().anyMatch(e -> "历史项目跟进".equals(((Map<?,?>)e).get("content"))));
        assertNotNull(projects.detail(project).get("lastFollowupTime"));
        assertTrue(((List<?>)person(recruiter).get("projects")).stream().noneMatch(p -> ((Map<?,?>)p).containsKey("lastFollowupTime")));
        assertThrows(ApiException.class,()->command("followup",body(project)));
    }

    @Test void rebuiltManagementDepartmentIncludesItsEmployeesAndNestedTeams() {
        jdbc.update("UPDATE sys_dept SET del_flag='2' WHERE dept_id=330");
        jdbc.update("INSERT INTO sys_dept(dept_id,dept_name,parent_id,dept_type) VALUES(99780,'项目管理部·',0,'internal'),(99781,'商务部',99780,'internal'),(99782,'外包',99780,'outsourced')");
        assertTrue(((List<?>)projects.options().get("managers")).isEmpty(), "deleted department must not rebind by name");
        jdbc.update("UPDATE sys_config SET config_value='99780' WHERE config_key='sys.business.departments.1.delivery'");
        jdbc.update("UPDATE sys_dept SET parent_id=99781 WHERE dept_id=99770");
        jdbc.update("UPDATE sys_user SET dept_id=99780 WHERE user_id=?",free);
        jdbc.update("UPDATE sys_user SET dept_id=99781 WHERE user_id=?",recruiter);
        jdbc.update("UPDATE sys_user SET dept_id=99782 WHERE user_id=?",outsider);
        var managers=(List<Map<String,Object>>)projects.options().get("managers");
        assertEquals(Set.of(free,recruiter,manager),managers.stream().map(m->((Number)m.get("id")).longValue()).collect(java.util.stream.Collectors.toSet()));
        assertTrue(create()>0);
    }
    @Test void projectTypeDefaultsFromApprovedHandoverAndCanBeEditedIndependently(){
        long handover=unlinkedHandover("approved");
        jdbc.update("UPDATE oa_project_handover SET data_json=? WHERE id=?",recruitment.json(Map.of("serviceType","payroll_only")),handover);
        for(String expected:List.of("payroll_only","social_insurance_only")){
            var payload=creationWithHandover(handover);
            payload.put("serviceConfig",Map.of("recruitmentRequired",false));
            if(!expected.equals("payroll_only"))payload.put("serviceType",expected);
            var id=((Map<?,?>)command("add",payload).get("result")).get("id");
            assertEquals(expected,jdbc.queryForObject("SELECT service_type FROM oa_delivery_project WHERE id=?",String.class,id));
        }
        assertEquals("payroll_only",recruitment.object(jdbc.queryForObject("SELECT data_json FROM oa_project_handover WHERE id=?",String.class,handover)).get("serviceType"));
    }
    @Test void projectManagersUseStableDepartmentIdsAndRejectOtherDepartmentsAtSave() {
        jdbc.update("UPDATE sys_dept SET dept_name='项目部改名也可选' WHERE dept_id=330");
        jdbc.update("UPDATE sys_user SET dept_id=330 WHERE user_id=?",free);
        var managers=(List<Map<String,Object>>)projects.options().get("managers");
        assertTrue(managers.stream().anyMatch(u -> ((Number)u.get("id")).longValue()==manager));
        assertTrue(managers.stream().anyMatch(u -> ((Number)u.get("id")).longValue()==free));
        assertFalse(managers.stream().anyMatch(u -> ((Number)u.get("id")).longValue()==recruiter));
        long project=create();
        var edit=body(project);edit.putAll(Map.of("name","负责人范围校验","managerUserId",recruiter,"targetDate",LocalDate.now().plusDays(10).toString()));
        assertTrue(assertThrows(ApiException.class,()->command("edit",edit)).getMessage().contains("项目负责人须选择项目管理部"));
        var add=new LinkedHashMap<String,Object>(Map.of("name","新增范围校验","contractId",contract,"managerUserId",recruiter,"targetDate",LocalDate.now().plusDays(10).toString()));
        assertThrows(ApiException.class,()->command("add",add));
        jdbc.update("UPDATE oa_hr_employee SET employment_status='departed' WHERE user_id=?",free);
        jdbc.update("UPDATE sys_dept SET status='1' WHERE dept_id=99770");
        var unavailable=(List<Map<String,Object>>)projects.options().get("managers");
        assertFalse(unavailable.stream().anyMatch(u -> Set.of(manager,free).contains(((Number)u.get("id")).longValue())));
        edit.put("managerUserId",free);
        assertThrows(ApiException.class,()->command("edit",edit));
    }

    @Test void alreadySubmittedLegacyJobAssignmentRemainsExecutableAfterPermissionSplit() {
        long project=create();link(project);
        var payload=body(project);payload.putAll(Map.of("operation","assign","jobId",job,"jobRevision",jdbc.queryForObject("SELECT revision FROM oa_recruit_job WHERE id=?",Integer.class,job),"ownerUserId",recruiter,"reason","历史审批通过后执行","submitterId",manager));
        projects.execute(new com.seal.oa.workflow.WorkflowActionContext(999,341802,"jobs","delivery.project.jobs",Map.of(),payload,manager,"delivery"+manager));
        assertEquals(recruiter,jdbc.queryForObject("SELECT owner_user_id FROM oa_recruit_job WHERE id=?",Long.class,job));
    }

    @Test void signingCreatesSetupReminderAndManualProjectKeepsItsSelectedManager() {
        contractProjects.reconcileSignedContracts();
        assertEquals(0L,contractProjects.ensureProject(contract,manager));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?",Integer.class,contract));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProjectSetup' AND business_id=?",Integer.class,contract));
        long project=create();
        assertEquals(manager,projects.detail(project).get("managerUserId"));
        var edit=body(project);edit.putAll(Map.of("name","调整后的交付项目","targetDate",LocalDate.now().plusDays(20).toString(),"requirements","先交付首批人员"));
        command("edit",edit);contractProjects.reconcileSignedContracts();
        assertEquals(project,contractProjects.ensureProject(contract,manager));
        assertEquals(manager,projects.detail(project).get("managerUserId"));
        assertEquals("调整后的交付项目",projects.detail(project).get("name"));
        link(project);var assignment=body(project);assignment.putAll(Map.of("ownerUserId",recruiter,"collaborators",List.of(),"reason","指定交付部执行人"));command("assign",assignment);
        assertEquals("pending",projects.detail(project).get("status"));
        login(outsider);assertTrue(projects.projects(Map.of()).isEmpty());login(manager);
        assertNotEquals(project,create(),"one signed contract may have multiple explicitly created projects");
    }

    @Test void autoCreationSkipsUnsignedDeletedAndFinishedContractsAndStaysWithinTheirTenant() {
        for (String state : List.of("completed", "cancelled", "void", "terminated")) {
            jdbc.update("UPDATE oa_crm_contract SET status=? WHERE id=?", state, contract);
            assertEquals(0L,contractProjects.ensureProject(contract, manager));
        }
        jdbc.update("UPDATE oa_crm_contract SET status='draft',effective_version=0 WHERE id=?", contract);
        assertEquals(0L,contractProjects.ensureProject(contract, manager));
        jdbc.update("UPDATE oa_crm_contract SET status='active',effective_version=1,deleted=1 WHERE id=?", contract);
        assertEquals(0L,contractProjects.ensureProject(contract, manager));
        jdbc.update("UPDATE oa_crm_contract SET deleted=0 WHERE id=?", contract);
        jdbc.update("UPDATE sys_user SET tenant_id=2 WHERE user_id=?",manager);
        jdbc.update("UPDATE oa_crm_contract SET tenant_id=2 WHERE id=?",contract);
        assertEquals(0L,contractProjects.ensureProject(contract,manager));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?",Integer.class,contract));
        assertEquals(2L,jdbc.queryForObject("SELECT tenant_id FROM oa_todo WHERE business_type='deliveryProjectSetup' AND business_id=?",Long.class,contract));
    }

    @Test void autoCreationLeavesManagerEmptyEvenWhenCustomerOwnerHasDeparted() {
        jdbc.update("UPDATE oa_hr_employee SET employment_status='departed' WHERE user_id=?",manager);
        assertEquals(0L,contractProjects.ensureProject(contract,manager));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?",Integer.class,contract));
    }

    @Test void automaticManagerCorrectionPreservesExplicitManagersAndDeliveryAssignments() throws Exception {
        long project=create();
        String oldMessage="合同签署生效，自动建立待分配项目；项目经理默认客户负责人，交付期限沿用合同结束日期，可在修改项目中调整";
        jdbc.update("UPDATE oa_delivery_project SET manager_user_id=? WHERE id=?",manager,project);
        jdbc.update("UPDATE oa_delivery_project_event SET content=? WHERE project_id=? AND event_type='add'",oldMessage,project);
        assign(project,recruiter);
        contractProjects.clearLegacyAutomaticManagers();
        assertNull(projects.detail(project).get("managerUserId"));
        assertEquals(recruiter,projects.detail(project).get("ownerUserId"));
        assertEquals("pending",projects.detail(project).get("status"));
        jdbc.update("UPDATE sys_user SET dept_id=99770 WHERE user_id=?",free);
        var edit=body(project); edit.putAll(Map.of("name","明确指定负责人","targetDate",LocalDate.now().plusDays(5).toString())); command("edit",edit);
        managerApprovalFlow();var assignedManager=managerAssignment(project,free);login(free);
        workflow.complete(Map.of("taskId",assignedManager.get("taskId"),"instanceId",assignedManager.get("instanceId"),"variables",Map.of("pass",true)),free);login(manager);
        contractProjects.clearLegacyAutomaticManagers();
        assertEquals(free,projects.detail(project).get("managerUserId"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_event WHERE project_id=? AND event_type='manager_reset'",Integer.class,project));
    }

    @Test void projectCanBeEditedWithoutAssigningManagerAndSalesReflectsCurrentCustomerOwner() {
        long project=create();jdbc.update("UPDATE oa_delivery_project SET manager_user_id=NULL WHERE id=?",project);
        var edit=body(project); edit.putAll(Map.of("name","暂不指定项目负责人","targetDate",LocalDate.now().plusDays(5).toString())); command("edit",edit);
        assertNull(projects.detail(project).get("managerUserId"));
        jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",free,customer);
        assertEquals(free,projects.detail(project).get("salesUserId"));
        assertEquals(1,projects.projects(Map.of("keyword","交付测试"+free)).size());
    }

    @Test void completeAssignmentAcceptanceAndClosureRetainsRecruitmentFacts() {
        long project=create(); link(project); assign(project,recruiter);
        assertEquals("pending",projects.detail(project).get("status"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProject' AND business_id=? AND user_id=? AND status='todo'",Integer.class,project,recruiter));
        assertFalse((Boolean)person(recruiter).get("idle"));
        login(recruiter); command("accept",body(project));
        assertEquals("active",projects.detail(project).get("status"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProject' AND business_id=? AND status='todo'",Integer.class,project));
        login(manager);
        Map<String,Object> close=body(project); close.putAll(Map.of("status","completed","reason","交付验收"));
        assertThrows(ApiException.class,()->command("status",close));
        jdbc.update("UPDATE oa_recruit_job SET status='closed' WHERE id=?",job);
        command("status",close);
        assertEquals("completed",projects.detail(project).get("status"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_recruit_job WHERE id=?",Integer.class,job));
        assertTrue((Boolean)person(recruiter).get("idle"));
    }
    @Test void unlinkedJobsGuaranteesAndCollaborationsPreventFalseIdleAndAdminIsExcluded() {
        assertFalse((Boolean)person(recruiter).get("idle"));
        assertEquals(1L,person(recruiter).get("unlinkedJobCount"));
        assertTrue((Boolean)person(free).get("idle"));
        long project=create(); assign(project,recruiter);
        assertFalse((Boolean)person(free).get("idle"));
        assertEquals(1L,person(free).get("collaborationProjects"));
        assertTrue(projects.people(Map.of()).stream().noneMatch(p -> ((Number)p.get("id")).longValue()==outsideDepartment));
        assertTrue(projects.people(Map.of("keyword","D-"+free)).stream().allMatch(p -> ((Number)p.get("id")).longValue()==free));
        assertTrue(projects.people(Map.of()).stream().noneMatch(p -> ((Number)p.get("id")).longValue()==1));
        jdbc.update("UPDATE oa_hr_employee SET employment_status='departed' WHERE user_id=?",free);
        assertTrue(projects.people(Map.of()).stream().noneMatch(p -> ((Number)p.get("id")).longValue()==free));
    }
    @Test void onlyMembersOfStableDeliveryDepartmentCanBeListedOrAssigned() {
        assertTrue(projects.people(Map.of()).stream().noneMatch(p -> ((Number)p.get("id")).longValue()==outsideDepartment));
        assertThrows(ApiException.class,()->assign(create(),outsideDepartment));
    }
    @Test void staleRevisionWrongCustomerAndDuplicateJobLinkAreRejected() {
        long project=create(), second=create(); Map<String,Object> stale=body(project); link(project);
        stale.putAll(Map.of("ownerUserId",recruiter,"reason","旧页面提交")); assertThrows(ApiException.class,()->command("assign",stale));
        Map<String,Object> duplicate=body(second); duplicate.putAll(Map.of("operation","link","jobId",job,"reason","重复关联")); assertThrows(ApiException.class,()->command("jobs",duplicate));
        jdbc.update("UPDATE oa_crm_contract SET effective_version=0,status='draft' WHERE id=?",contract);
        assertThrows(ApiException.class,this::create);
    }
    @Test void transferredProjectClosesOldTodoAndRequiresNewOwnerAcceptance() {
        long project=create(); link(project); assign(project,recruiter);
        login(recruiter); command("accept",body(project)); login(manager); assign(project,free);
        assertEquals(free,jdbc.queryForObject("SELECT owner_user_id FROM oa_recruit_job WHERE id=?",Long.class,job));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProject' AND business_id=? AND user_id=? AND status='todo'",Integer.class,project,recruiter));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProject' AND business_id=? AND user_id=? AND status='todo'",Integer.class,project,free));
        login(recruiter); assertThrows(ApiException.class,()->command("accept",body(project))); login(free); command("accept",body(project));
        assertEquals("active",projects.detail(project).get("status"));
    }
    @Test void memberWithoutProjectRelationshipCannotInspectOrChangeProjects() throws Exception {
        long project=create();
        login(outsider); assertTrue(projects.projects(Map.of()).isEmpty()); assertThrows(ApiException.class,()->projects.detail(project));
        AuthContext.clear(); String token="Bearer "+jwt.createToken(outsider,"delivery"+outsider);
        mvc.perform(get("/project/delivery/people").header("Authorization",token)).andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/project/delivery/projects/"+project).header("Authorization",token)).andExpect(jsonPath("$.code").value(403));
    }
    @Test void disablingFlowDesignWithoutPublishedBindingExecutesDirectlyAndResultsAreIdempotent() {
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='add'");
        Map<String,Object> request=new LinkedHashMap<>(Map.of("moduleId",341802,"actionCode","add","submissionKey","delivery_same_submission","payload",new LinkedHashMap<>(Map.of("name","重复提交测试","contractId",contract,"managerUserId",manager,"targetDate",LocalDate.now().plusDays(5).toString()))));
        Map<String,Object> first=actions.execute(request), second=actions.execute(request);
        assertEquals("completed",first.get("status")); assertEquals(first.toString(),second.toString());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE name='重复提交测试'",Integer.class));
    }
    @Test void customerCleanupIncludesProjectMembersLinksHistoryAndAssignmentTodos() {
        long project=create(); link(project); assign(project,recruiter);
        long admin=jdbc.queryForObject("SELECT u.user_id FROM sys_user u JOIN sys_admin_identity a ON a.user_name=u.user_name LIMIT 1",Long.class);
        String username=jdbc.queryForObject("SELECT user_name FROM sys_user WHERE user_id=?",String.class,admin);
        AuthContext.set(new AuthContext.CurrentUser(admin,username));
        Map<String,Object> preview=cleanup.preview(customer);
        assertTrue(((List<?>)preview.get("tables")).stream().anyMatch(v -> "oa_delivery_project".equals(((Map<?,?>)v).get("table"))));
        cleanup.execute(customer,new LinkedHashMap<>(Map.of("operation","cleanup","confirmId",String.valueOf(customer),"confirmName","项目测试客户","reason","清理测试项目关联数据","signature",preview.get("signature"))));
        for(String table:List.of("oa_delivery_project","oa_delivery_project_member","oa_delivery_project_event","oa_delivery_project_job"))
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+table+" WHERE "+(table.equals("oa_delivery_project")?"id":"project_id")+"=?",Integer.class,project));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProject' AND business_id=?",Integer.class,project));
    }
    @Test void publishedAssignmentFlowDefersChangesUntilApprovalAndLocksCompetingEdits() throws Exception {
        long project=create();link(project);
        Map<String,Object> process=Map.of("nodes",List.of(Map.of("id","start","type","start","name","开始"),Map.of("id","approve","type","approval","name","审批分配","approver","delivery"+free),Map.of("id","end","type","end","name","结束")),"edges",List.of(Map.of("source","start","target","approve"),Map.of("source","approve","target","end")));
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES ('delivery-assign-flow',1,1,341802,'项目分配审批',?,'published')",json.writeValueAsString(process));
        jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES (341802,'assign','delivery-assign-flow',1)");
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='assign'");
        Map<String,Object> payload=body(project); payload.putAll(Map.of("ownerUserId",recruiter,"collaborators",List.of(free),"reason","分配审批"));
        Map<String,Object> response=command("assign",payload);
        assertEquals("pendingApproval",response.get("status"));
        assertEquals("unassigned",projects.detail(project).get("status"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_member WHERE project_id=?",Integer.class,project));
        Map<String,Object> competing=body(project); competing.putAll(Map.of("status","cancelled","reason","不能覆盖待审批操作"));
        assertThrows(ApiException.class,()->command("status",competing));
        requests.updateWorkflowState(String.valueOf(response.get("instanceId")),((Number)response.get("requestId")).longValue(),"审批通过","","");
        assertEquals("pending",projects.detail(project).get("status"));
        assertEquals(recruiter,projects.detail(project).get("ownerUserId"));
    }
    @Test void guaranteesPreventIdleAndClosureUntilCompletedAndCustomJobOwnersSurviveTransfers() {
        long project=create(); link(project); assign(project,recruiter);
        login(recruiter); command("accept",body(project)); login(manager);
        Map<String,Object> jobAssignment=body(project);
        jobAssignment.putAll(Map.of("operation","assign","jobId",job,"jobRevision",jdbc.queryForObject("SELECT revision FROM oa_recruit_job WHERE id=?",Integer.class,job),"ownerUserId",recruiter,"reason","独立职位分工"));
        command("assign_job",jobAssignment);
        jdbc.update("UPDATE oa_recruit_job SET headcount=1,status='completed' WHERE id=?",job);
        jdbc.update("INSERT INTO oa_recruit_talent(owner_user_id,name,create_by) VALUES (?,'保证期测试人才',?)",recruiter,recruiter);
        long talent=jdbc.queryForObject("SELECT MAX(id) FROM oa_recruit_talent",Long.class);
        jdbc.update("INSERT INTO oa_recruit_application(job_id,talent_id,consultant_id,stage,actual_entry_date,guarantee_status) VALUES (?,?,?,'guarantee',CURRENT_DATE,'active')",job,talent,recruiter);
        Map<String,Object> guarantee=body(project); guarantee.putAll(Map.of("status","guarantee","reason","招聘目标已完成")); command("status",guarantee);
        assertEquals(1L,person(recruiter).get("guaranteeCount")); assertFalse((Boolean)person(recruiter).get("idle"));
        Map<String,Object> finish=body(project); finish.putAll(Map.of("status","completed","reason","保证期尚未结束")); assertThrows(ApiException.class,()->command("status",finish));
        assign(project,free); login(free); command("accept",body(project));
        assertEquals("guarantee",projects.detail(project).get("status"));
        assertEquals(recruiter,jdbc.queryForObject("SELECT owner_user_id FROM oa_recruit_job WHERE id=?",Long.class,job));
        assertEquals(recruiter,jdbc.queryForObject("SELECT consultant_id FROM oa_recruit_application WHERE job_id=?",Long.class,job));
        jdbc.update("UPDATE oa_recruit_application SET stage='completed',guarantee_status='completed' WHERE job_id=?",job);
        login(manager); Map<String,Object> complete=body(project); complete.putAll(Map.of("status","completed","reason","保证期完成，验收结案")); command("status",complete);
        assertEquals("completed",projects.detail(project).get("status"));
    }
}
