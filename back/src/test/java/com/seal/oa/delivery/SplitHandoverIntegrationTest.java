package com.seal.oa.delivery;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.lowcode.*;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.workflow.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:split_handover;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"}) @Transactional
class SplitHandoverIntegrationTest {
    @Autowired JdbcTemplate jdbc;@Autowired ObjectMapper json;@Autowired RecruitmentService db;@Autowired ProjectSpaceService space;@Autowired HandoverWorkflowService legacy;@Autowired SplitHandoverService split;@Autowired LowCodeWorkflowService engine;@Autowired ModuleFlowBindingService bindings;@Autowired HandoverSplitMigration migration;
    long sales=97101,manager=97102,owner=97103,backoffice=97104,executor=97105,stranger=97106,id,project;
    @BeforeEach void setup()throws Exception{
        // Legacy fixtures explicitly restore the retired action to verify already-started flow semantics.
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,handler_key,status,flow_design_enabled) SELECT 341807,'assign','旧交接分配','delivery.handover.assign','0',1 WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341807 AND action_code='assign')");
        jdbc.update("UPDATE sys_module_action SET status='0',flow_design_enabled=1 WHERE module_id=341807 AND action_code='assign'");
        for(long u:List.of(sales,manager,owner,backoffice,executor,stranger)){
            jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag) VALUES(?,1,330,?,?,?,'0','0')",u,"split"+u,"分流成员"+u,"unused");
            jdbc.update("INSERT INTO sys_role(role_id,tenant_id,role_name,role_key,data_scope,status,del_flag) VALUES(?,1,?,?,'5','0','0')",u,"分流角色"+u,"split_role"+u);jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",u,u);jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341807)",u);
            for(String action:List.of("add","edit","submit","assign"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341807,?)",u,action);
        }
        bind("submit",HandoverSplitDefinition.review("split_role"+manager,"manager_review"));bind("assign",HandoverSplitDefinition.assignment("split_role"+backoffice));
        jdbc.update("UPDATE sys_module_action SET handler_key='delivery.handover.review',flow_design_enabled=1,status='0' WHERE module_id=341807 AND action_code='submit'");
        long customer=db.insert("INSERT INTO oa_merchant(tenant_id,name,owner_user_id,status,public_pool) VALUES(1,'两流程客户',?,'0','0')",sales);
        long contract=db.insert("INSERT INTO oa_crm_contract(tenant_id,customer_id,code,name,service_type,status,effective_version,start_date,end_date,terms_json) VALUES(1,?,?,'两流程合同','full_risk_transfer','active',1,'2026-01-01','2027-12-31','[]')",customer,"SPLIT-"+UUID.randomUUID());
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',?,?)",contract,json.writeValueAsString(Map.of("serviceType","full_risk_transfer","serviceConfig",Map.of("recruitmentRequired",false))),sales,manager);
        project=db.insert("INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,code,name,target_date,create_by,status,service_type) VALUES(1,?,?,?,'两流程项目','2027-12-31',?,'active','full_risk_transfer')",customer,contract,"SPLIT-P-"+UUID.randomUUID(),manager);
        login(sales);id=((Number)space.saveStandaloneHandover(contract,Map.of("title","两流程交接单","data",Map.of("partyBName","乙方","requirements","交接内容"))).get("id")).longValue();
    }
    void bind(String action,Map<String,Object> definition)throws Exception{String d="split-"+action+UUID.randomUUID();jdbc.update("INSERT INTO oa_process_design(id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES(?,1,341807,?,?,'published')",d,action,json.writeValueAsString(definition));bindings.saveBinding(1,341807,action,d,true,"test");}
    void login(long u){AuthContext.set(new AuthContext.CurrentUser(u,"split"+u));}
    @AfterEach void clear(){AuthContext.clear();}
    String status(){return jdbc.queryForObject("SELECT status FROM oa_project_handover WHERE id=?",String.class,id);}
    long revision(){return jdbc.queryForObject("SELECT revision FROM oa_project_handover WHERE id=?",Long.class,id);}
    Map<String,Object> task(long u){login(u);return legacy.task(id);}
    void review(boolean pass){login(sales);legacy.submit(id,Map.of("revision",revision()));var t=task(manager);engine.complete(Map.of("taskId",t.get("taskId"),"instanceId",t.get("instanceId"),"variables",Map.of("pass",pass,"comment",pass?"同意":"补充资料")),manager);}
    Map<String,Object> assign(){login(manager);return split.assign(id,Map.of("revision",revision(),"projectOperatorUserId",owner));}
    Map<String,Object> handle(Map<String,Object> task,boolean pass,Map<String,Object> fields){var body=new LinkedHashMap<String,Object>(fields);body.put("taskId",task.get("taskId"));body.put("instanceId",task.get("instanceId"));body.put("pass",pass);body.put("comment","资料需补充");return legacy.handle(id,body);}
    @Test void automaticReviewAndAssignmentDoNotCreateHumanTasks() throws Exception {
        var empty = com.seal.oa.workflow.WorkflowHandlingForm.withDefaultNodes(Map.of());
        bind("submit", empty);
        bind("assign", empty);
        login(sales);
        assertEquals("completed",legacy.submit(id,Map.of("revision",revision())).get("status"));
        assertEquals("approved",status());
        login(manager);
        assertEquals("completed",assign().get("status"));
        assertEquals("confirmed",status());
    }
    @Test void approvalEndsBeforeAssignmentAndTwoHandlingTasksCreateNoApprovalDecisions(){
        review(true);assertEquals("approved",status());assertNull(jdbc.queryForObject("SELECT assignment_request_id FROM oa_project_handover WHERE id=?",Long.class,id));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE user_id IN (?,?) AND status='todo'",Integer.class,owner,backoffice));
        long reviewId=jdbc.queryForObject("SELECT review_request_id FROM oa_project_handover WHERE id=?",Long.class,id);var assigned=assign();assertEquals("handling",status());assertNotEquals(reviewId,assigned.get("requestId"));
        var first=task(owner);assertEquals(false,first.get("canApprove"));assertEquals(true,first.get("canHandle"));assertEquals("confirm_project",first.get("handlingAction"));
        handle(first,true,Map.of("projectId",project));assertEquals("backoffice",status());var last=task(backoffice);assertEquals("assign_executor",last.get("handlingAction"));assertEquals(false,last.get("canApprove"));
        handle(last,true,Map.of("handlerUserId",executor));assertEquals("confirmed",status());assertEquals(reviewId,jdbc.queryForObject("SELECT review_request_id FROM oa_project_handover WHERE id=?",Long.class,id));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_approval_decision d JOIN oa_process_task t ON t.id=d.task_id WHERE t.instance_id=?",Integer.class,assigned.get("instanceId")));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='workflowNotice' AND business_id=?",Integer.class,assigned.get("requestId")));
        assertEquals(false,legacy.task(id,"review").get("canApprove"));
        for(long recipient:List.of(sales,executor)){
            login(recipient);
            var copies=engine.tasks("copy",recipient);
            assertEquals(1,copies.size());
            assertEquals(assigned.get("requestId"),copies.get(0).get("businessId"));
            assertEquals(false,copies.get(0).get("canHandle"));
        }
    }
    @Test void cannotSkipApprovalImpersonateManagerRepeatAssignmentOrChangeOwnerDuringHandling(){
        login(manager);assertThrows(ApiException.class,this::assign);review(true);login(stranger);assertThrows(ApiException.class,()->split.assign(id,Map.of("revision",revision(),"projectOperatorUserId",owner)));assign();assertThrows(ApiException.class,this::assign);
        var first=task(owner);assertThrows(ApiException.class,()->handle(first,true,Map.of("projectId",project,"handlerUserId",executor)));
        login(stranger);assertThrows(ApiException.class,()->handle(first,true,Map.of("projectId",project)));
    }
    @Test void backofficeCanReturnAndReassignmentDoesNotRepeatSalesApproval(){
        review(true);assign();handle(task(owner),true,Map.of("projectId",project));handle(task(backoffice),false,Map.of());assertEquals("handling",status());handle(task(owner),false,Map.of());assertEquals("assign_rejected",status());
        long reviewId=jdbc.queryForObject("SELECT review_request_id FROM oa_project_handover WHERE id=?",Long.class,id);assign();assertEquals("handling",status());assertEquals(reviewId,jdbc.queryForObject("SELECT review_request_id FROM oa_project_handover WHERE id=?",Long.class,id));
    }
    @Test void rejectionOfFlowOneDoesNotPermitAssignment(){review(false);assertEquals("rejected",status());assertThrows(ApiException.class,this::assign);}
    @Test void approvedHandoverServesTwoProjectSpacesWithIndependentSnapshotsAndScopedApprovalAccess(){
        review(true);long original=id;long contract=jdbc.queryForObject("SELECT contract_id FROM oa_project_handover WHERE id=?",Long.class,id);
        login(1);space.associateSubmittedHandover(project,original,contract,0);
        long second=db.insert("INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,code,name,target_date,create_by,status,service_type,manager_user_id) SELECT tenant_id,customer_id,contract_id,?,'共用交接的第二项目',target_date,create_by,'active',service_type,? FROM oa_delivery_project WHERE id=?","SHARED-"+UUID.randomUUID(),owner,project);
        space.associateSubmittedHandover(second,original,contract,owner);
        jdbc.update("UPDATE oa_delivery_project SET manager_user_id=?,handler_user_id=?,service_type='full_risk_transfer' WHERE id=?",manager,executor,project);
        jdbc.update("UPDATE oa_delivery_project SET handler_user_id=?,service_type='position_outsourcing' WHERE id=?",backoffice,second);
        var list=space.handoverManagementList().stream().filter(h->((Number)h.get("id")).longValue()==original).toList();
        assertEquals(2,list.size());assertNotEquals(list.get(0).get("rowKey"),list.get(1).get("rowKey"));
        var firstRow=list.stream().filter(h->((Number)h.get("projectId")).longValue()==project).findFirst().orElseThrow();
        var secondRow=list.stream().filter(h->((Number)h.get("projectId")).longValue()==second).findFirst().orElseThrow();
        assertEquals("分流成员"+manager,firstRow.get("operatorName"));assertEquals("分流成员"+executor,firstRow.get("handlerName"));
        assertEquals("分流成员"+owner,secondRow.get("operatorName"));assertEquals("分流成员"+backoffice,secondRow.get("handlerName"));
        assertEquals("full_risk_transfer",firstRow.get("projectServiceType"));assertEquals("position_outsourcing",secondRow.get("projectServiceType"));
        assertEquals(false,space.approval(second,original).get("canApprove"));
        login(sales);long revision=((Number)legacy.change(original,Map.of("revision",jdbc.queryForObject("SELECT revision FROM oa_project_handover WHERE id=?",Long.class,original),"title","交接第二版","data",Map.of("partyBName","乙方","requirements","审批后的第二版资料"))).get("id")).longValue();
        var next=db.one("SELECT * FROM oa_project_handover WHERE id=?",revision);
        assertNull(next.get("projectId"));assertEquals(original,((Number)next.get("sourceId")).longValue());assertEquals(2,((Number)next.get("sourceVersionNo")).intValue());
        id=revision;review(true);login(1);
        var available=space.availableHandovers(contract);assertEquals(1,available.size());assertEquals(revision,((Number)available.get(0).get("id")).longValue());assertEquals(2,((Number)available.get(0).get("projectCount")).intValue());
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341802),(?,341802)",owner,stranger);
        for(String view:List.of("view_space","view_handover"))
            jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,?),(?,341802,?)",owner,view,stranger,view);
        login(owner);var view=space.view(second);var handover=(Map<?,?>)((List<?>)view.get("handovers")).get(0);
        assertEquals(original,((Number)handover.get("id")).longValue());assertEquals("交接内容",((Map<?,?>)handover.get("data")).get("requirements"));
        assertEquals(1,((List<?>)handover.get("backofficeApprovals")).size());
        assertEquals(false,space.approval(second,original).get("canApprove"));assertEquals(true,legacy.related(db.one("SELECT * FROM oa_project_handover WHERE id=?",original)));
        login(stranger);assertEquals(403,assertThrows(ApiException.class,()->space.view(second)).code());
        login(1);jdbc.update("UPDATE oa_delivery_project SET status='cancelled' WHERE id=?",project);
        assertEquals(List.of(second),space.handoverManagementList().stream().filter(h->((Number)h.get("id")).longValue()==original).map(h->((Number)h.get("projectId")).longValue()).toList());
        jdbc.update("UPDATE oa_delivery_project SET status='completed' WHERE id=?",second);
        assertTrue(space.handoverManagementList().stream().noneMatch(h->((Number)h.get("id")).longValue()==original));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover_link WHERE handover_id=?",Integer.class,original));
    }
    @Test void invalidDefinitionsCannotMixFlowsOrAssignWholeRoleInsteadOfSelectedOwner(){
        assertThrows(ApiException.class,()->HandoverSplitDefinition.validate(HandoverSplitDefinition.assignment("role"),"submit"));
        var definition=new LinkedHashMap<>(HandoverSplitDefinition.assignment("role"));var nodes=HandoverSplitDefinition.nodes(definition);nodes.get(1).put("assigneeSource","role");definition.put("nodes",nodes);assertThrows(ApiException.class,()->HandoverSplitDefinition.validate(definition,"assign"));
    }
    @Test void migrationCorrectsOnlyUntouchedOldRequestsAndKeepsAlreadyHandledSnapshots()throws Exception{
        var old=HandoverWorkflowMigration.upgradeDefinition(Map.of("nodes",List.of(Map.of("id","start","type","start"),Map.of("id","old_manager","type","approval","approver","split_role"+manager),Map.of("id","old_backoffice","type","approval","approver","split_role"+backoffice),Map.of("id","end","type","end"))));
        bind("submit",old);jdbc.update("UPDATE sys_module_action SET handler_key='delivery.handover.submit' WHERE module_id=341807 AND action_code='submit'");
        login(sales);var untouched=legacy.submit(id,Map.of("revision",revision()));String original=jdbc.queryForObject("SELECT payload_json FROM oa_workflow_request WHERE id=?",String.class,untouched.get("requestId"));
        long firstId=id;long contract=jdbc.queryForObject("SELECT contract_id FROM oa_project_handover WHERE id=?",Long.class,id);
        id=((Number)space.saveStandaloneHandover(contract,Map.of("title","已办理的旧交接","data",Map.of("partyBName","乙方","requirements","旧资料"))).get("id")).longValue();
        var progressed=legacy.submit(id,Map.of("revision",revision()));var first=task(manager);engine.complete(Map.of("taskId",first.get("taskId"),"instanceId",first.get("instanceId"),"variables",Map.of("pass",true,"comment","同意","approvalFields",Map.of("projectOperatorUserId",owner))),manager);
        String progressedPayload=jdbc.queryForObject("SELECT payload_json FROM oa_workflow_request WHERE id=?",String.class,progressed.get("requestId"));
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='handover_separate_review_and_assignment_v4'");migration.run(null);
        assertEquals("delivery.handover.review",jdbc.queryForObject("SELECT handler_key FROM oa_workflow_request WHERE id=?",String.class,untouched.get("requestId")));
        assertEquals("delivery.handover.submit",jdbc.queryForObject("SELECT handler_key FROM oa_workflow_request WHERE id=?",String.class,progressed.get("requestId")));
        assertEquals(progressedPayload,jdbc.queryForObject("SELECT payload_json FROM oa_workflow_request WHERE id=?",String.class,progressed.get("requestId")));
        var corrected=db.object(jdbc.queryForObject("SELECT payload_json FROM oa_workflow_request WHERE id=?",String.class,untouched.get("requestId")));
        assertEquals(db.object(original).get("_workflowDefinition"),corrected.get("_handoverPreviousWorkflow"));
        id=firstId;var reviewTask=task(manager);assertTrue(((Collection<?>)reviewTask.get("approvalEditableFields")).isEmpty());
        engine.complete(Map.of("taskId",reviewTask.get("taskId"),"instanceId",reviewTask.get("instanceId"),"variables",Map.of("pass",true,"comment","同意")),manager);assertEquals("approved",status());
        var bindingId=bindings.boundDesign(1,341807,"assign").get("id");migration.run(null);assertEquals(bindingId,bindings.boundDesign(1,341807,"assign").get("id"));
    }
}
