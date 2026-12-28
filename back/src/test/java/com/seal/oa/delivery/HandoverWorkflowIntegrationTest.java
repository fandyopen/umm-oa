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

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:handover_workflow;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@Transactional
class HandoverWorkflowIntegrationTest {
    @Autowired JdbcTemplate jdbc;@Autowired ObjectMapper json;@Autowired RecruitmentService db;
    @Autowired HandoverWorkflowService handovers;@Autowired ProjectSpaceService space;@Autowired LowCodeWorkflowService engine;@Autowired ModuleFlowBindingService bindings;@Autowired ApprovalInboxService inbox;
    @Autowired HandoverWorkflowMigration migration;@Autowired WorkflowNoticeController notices;
    final long sales=96101,manager=96102,operator=96103,backoffice=96104,handler=96105,stranger=96106;
    long contract,project,id;
    @BeforeEach void setup()throws Exception{
        for(long user:List.of(sales,manager,operator,backoffice,handler,stranger)){
            jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag) VALUES(?,1,330,?,?,?,'0','0')",user,"handover"+user,"交接成员"+user,"unused");
            jdbc.update("INSERT INTO sys_role(role_id,tenant_id,role_name,role_key,data_scope,status,del_flag) VALUES(?,1,?,?,'5','0','0')",user,"交接角色"+user,"handover_role"+user);
            jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",user,user);
            jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341807)",user);
            for(String code:List.of("add","edit","submit"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341807,?)",user,code);
        }
        long customer=db.insert("INSERT INTO oa_merchant(tenant_id,name,owner_user_id,status,public_pool) VALUES(1,'交接流程测试客户',?,'0','0')",sales);
        contract=db.insert("INSERT INTO oa_crm_contract(tenant_id,customer_id,code,name,service_type,status,effective_version,start_date,end_date,terms_json) VALUES(1,?,?,'交接测试合同','full_risk_transfer','active',1,'2026-01-01','2027-12-31','[]')",customer,"HANDOVER-"+UUID.randomUUID());
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',?,?)",contract,json.writeValueAsString(Map.of("serviceType","full_risk_transfer","serviceConfig",Map.of("recruitmentRequired",false))),sales,manager);
        project=db.insert("INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,code,name,manager_user_id,target_date,create_by,status,service_type) VALUES(1,?,?,?,'办理项目',?,'2027-12-31',?,'active','full_risk_transfer')",customer,contract,"HANDOVER-P-"+UUID.randomUUID(),manager,manager);
        jdbc.update("UPDATE oa_delivery_project SET manager_user_id=NULL WHERE id=?",project);
        var definition=HandoverWorkflowMigration.upgradeDefinition(Map.of("nodes",List.of(Map.of("id","start","type","start"),Map.of("id","manager","type","approval","name","项目经理审批","approver","handover"+manager),Map.of("id","backoffice","type","approval","name","中后台审核","approver","handover"+backoffice),Map.of("id","end","type","end"))));
        String design="handover-test-"+UUID.randomUUID();jdbc.update("INSERT INTO oa_process_design(id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES(?,1,341807,'项目交接',?,'published')",design,json.writeValueAsString(definition));
        bindings.saveBinding(1,341807,"submit",design,true,"test");jdbc.update("UPDATE sys_module_action SET handler_key='delivery.handover.submit',flow_design_enabled=1,status='0' WHERE module_id=341807 AND action_code='submit'");
        login(sales);var h=space.saveStandaloneHandover(contract,Map.of("title","测试交接单","data",Map.of("partyBName","乙方公司","requirements","办理内容")));id=((Number)h.get("id")).longValue();
    }
    void login(long user){AuthContext.set(new AuthContext.CurrentUser(user,"handover"+user));}
    @AfterEach void clear(){AuthContext.clear();}
    String status(){return jdbc.queryForObject("SELECT status FROM oa_project_handover WHERE id=?",String.class,id);}
    long revision(){return jdbc.queryForObject("SELECT revision FROM oa_project_handover WHERE id=?",Long.class,id);}
    Map<String,Object> start(){login(sales);return handovers.submit(id,Map.of("revision",revision()));}
    Map<String,Object> task(long user){login(user);return handovers.task(id);}
    Map<String,Object> complete(Map<String,Object> task,boolean pass,Map<String,Object> fields){return engine.complete(Map.of("taskId",task.get("taskId"),"instanceId",task.get("instanceId"),"variables",Map.of("pass",pass,"comment",pass?"完成":"资料需补充","approvalFields",fields)),AuthContext.userId());}
    @Test void approvalHandlingBackofficeReturnAndNoticesAreOneVersionedWorkflow()throws Exception{
        var started=start();assertEquals("pendingApproval",started.get("status"));assertEquals("approving",status());
        var first=task(manager);assertEquals(true,first.get("canApprove"));assertTrue(((Collection<?>)first.get("approvalEditableFields")).contains("projectOperatorUserId"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE user_id=? AND status='todo'",Integer.class,backoffice));
        complete(first,true,Map.of("projectOperatorUserId",operator));assertEquals("handling",status());
        var handling=task(operator);assertEquals("handling",handling.get("nodeType"));assertEquals(false,handling.get("canApprove"));assertEquals(true,handling.get("canHandle"));
        assertTrue(handovers.handlingProjects(id).stream().anyMatch(p->((Number)p.get("id")).longValue()==project));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_approval_decision WHERE task_id=?",Integer.class,handling.get("taskId")));
        var unauthorizedTask=handling;login(stranger);assertThrows(ApiException.class,()->complete(unauthorizedTask,true,Map.of("projectId",project,"completionNote","越权")));
        login(operator);complete(handling,true,Map.of("projectId",project,"completionNote","项目资料已准备好"));assertEquals("backoffice",status());
        var review=task(backoffice);assertEquals(true,review.get("canApprove"));complete(review,false,Map.of());assertEquals("handling",status());
        handling=task(operator);assertEquals("项目资料已准备好",((Map<?,?>)handling.get("data")).get("completionNote"));complete(handling,true,Map.of("projectId",project,"completionNote","已补充资料"));
        review=task(backoffice);complete(review,true,Map.of("handlerUserId",handler));assertEquals("confirmed",status());
        assertEquals(project,jdbc.queryForObject("SELECT project_id FROM oa_project_handover WHERE id=?",Long.class,id));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='workflowNotice' AND business_id=?",Integer.class,started.get("requestId")));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='workflowNotice' AND business_id=? AND user_id=?",Integer.class,started.get("requestId"),sales));
        complete(review,true,Map.of("handlerUserId",handler));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='workflowNotice' AND business_id=?",Integer.class,started.get("requestId")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_approval_decision a JOIN oa_process_task t ON t.id=a.task_id WHERE t.instance_id=? AND t.task_kind='handling'",Integer.class,started.get("instanceId")));
        long notice=jdbc.queryForObject("SELECT id FROM oa_todo WHERE business_type='workflowNotice' AND business_id=? AND user_id=?",Long.class,started.get("requestId"),sales);
        login(stranger);assertTrue(engine.tasks("copy",stranger).isEmpty());assertThrows(ApiException.class,()->notices.read(notice));
        login(sales);
        var copies=engine.tasks("copy",sales);
        assertEquals(1,copies.size());
        assertEquals(notice,((Number)copies.get(0).get("id")).longValue());
        assertEquals(false,copies.get(0).get("isRead"));
        var detail=(Map<?,?>)notices.read(notice).get("data");assertEquals(false,detail.get("canApprove"));assertEquals(false,detail.get("canHandle"));assertEquals("notify",detail.get("nodeType"));assertEquals("done",jdbc.queryForObject("SELECT status FROM oa_todo WHERE id=?",String.class,notice));
        assertEquals(true,engine.tasks("copy",sales).get(0).get("isRead"));
        assertEquals(403,assertThrows(ApiException.class,()->space.view(project)).code(),"收到交接抄送不授予项目资料查看权限");
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341802)",manager);
        for(String view:List.of("view_space","view_handover","view_members"))
            jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,?)",manager,view);
        login(manager);var projectView=space.view(project);
        var version=(Map<?,?>)((List<?>)projectView.get("handovers")).get(0);
        assertEquals("交接成员"+handler,version.get("executorName"));
        assertEquals(2,((List<?>)version.get("backofficeApprovals")).size(),"仅显示中后台的两次审批，项目经理和办理记录仍在完整流程历史中");
        assertEquals(false,projectView.get("canSubmitHandover"));
        assertTrue(((List<Map<String,Object>>)projectView.get("internalMembers")).stream().anyMatch(member->((Number)member.get("userId")).longValue()==backoffice));
        login(sales);
        var change=handovers.change(id,Map.of("revision",revision(),"title","保存后的交接变更","data",db.object(jdbc.queryForObject("SELECT data_json FROM oa_project_handover WHERE id=?",String.class,id))));assertNotEquals(id,change.get("id"));assertEquals("confirmed",status());
    }
    @Test void savingAChangeValidatesEverythingBeforeCreatingOneVersionAndPreservesTheApprovedOriginal(){
        login(sales);jdbc.update("UPDATE oa_project_handover SET status='approved' WHERE id=?",id);var original=jdbc.queryForMap("SELECT * FROM oa_project_handover WHERE id=?",id);
        int before=jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover",Integer.class);
        assertThrows(ApiException.class,()->handovers.change(id,Map.of("revision",revision(),"title","","data",Map.of())));
        assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover",Integer.class));
        assertThrows(ApiException.class,()->handovers.change(id,Map.of("revision",revision()+1,"title","过期版本","data",Map.of())));
        assertThrows(ApiException.class,()->handovers.change(id,Map.of("revision",revision(),"title","不合法内容","data",Map.of("requirements","长".repeat(12001)))));
        assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover",Integer.class));
        var body=Map.<String,Object>of("revision",revision(),"title","确认后的新主题","data",Map.of("requirements","确认后才保存的内容","changeSummary","调整服务要求"));
        var saved=handovers.change(id,body);long created=((Number)saved.get("id")).longValue();var row=db.one("SELECT * FROM oa_project_handover WHERE id=?",created);
        assertEquals("draft",row.get("status"));assertEquals("确认后的新主题",row.get("title"));assertEquals("确认后才保存的内容",db.object(row.get("dataJson")).get("requirements"));assertEquals(2,((Number)row.get("sourceVersionNo")).intValue());assertNull(row.get("projectId"));assertNull(row.get("workflowRequestId"));
        assertEquals(original,jdbc.queryForMap("SELECT * FROM oa_project_handover WHERE id=?",id));assertEquals(before+1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover",Integer.class));
        assertThrows(ApiException.class,()->handovers.change(id,body));assertEquals(before+1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover",Integer.class));
    }
    @Test void failedChangePermissionOrContractEligibilityDoesNotCreateADraft(){
        jdbc.update("UPDATE oa_project_handover SET status='approved' WHERE id=?",id);int before=jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover",Integer.class);
        var body=Map.<String,Object>of("revision",revision(),"title","变更","data",Map.of());login(stranger);assertEquals(403,assertThrows(ApiException.class,()->handovers.change(id,body)).code());
        login(sales);jdbc.update("UPDATE oa_crm_contract SET status='completed' WHERE id=?",contract);assertEquals(409,assertThrows(ApiException.class,()->handovers.change(id,body)).code());
        assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover",Integer.class));
    }
    @Test void duplicateSubmissionMissingStaffAndCrossContractHandlingAreRejected(){
        start();assertThrows(ApiException.class,()->handovers.submit(id,Map.of("revision",revision())));
        var first=task(manager);assertThrows(ApiException.class,()->complete(first,true,Map.of()));assertEquals("approving",status());
        complete(first,true,Map.of("projectOperatorUserId",operator));var handling=task(operator);
        assertThrows(ApiException.class,()->complete(handling,true,Map.of("projectId",999999,"completionNote","无效项目")));
        assertEquals("handling",status());
        complete(handling,false,Map.of());assertEquals("approving",status());
        var repeated=task(manager);assertTrue(((Collection<?>)repeated.get("approvalEditableFields")).contains("projectOperatorUserId"));
    }
    @Test void dedicatedHandlingAllowsOptionalOpinionAndChecksTaskAndProjectResponsibility(){
        start();complete(task(manager),true,Map.of("projectOperatorUserId",operator));
        var handling=task(operator);
        var body=new LinkedHashMap<String,Object>(Map.of("taskId",handling.get("taskId"),"instanceId",handling.get("instanceId"),"projectId",project,"pass",true));
        assertEquals("交接成员"+operator,((Map<?,?>)handling.get("form")).get("projectOperatorName"));
        login(stranger);assertThrows(ApiException.class,()->handovers.handle(id,body));
        login(operator);var stale=new LinkedHashMap<>(body);stale.put("taskId","stale-task");assertThrows(ApiException.class,()->handovers.handle(id,stale));
        jdbc.update("UPDATE oa_delivery_project SET manager_user_id=? WHERE id=?",manager,project);
        assertThrows(ApiException.class,()->handovers.handle(id,body));assertEquals("handling",status());
        jdbc.update("UPDATE oa_delivery_project SET manager_user_id=NULL WHERE id=?",project);
        handovers.handle(id,body);assertEquals("backoffice",status());
        assertEquals(operator,jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        assertEquals("",jdbc.queryForObject("SELECT handling_note FROM oa_project_handover WHERE id=?",String.class,id));
        assertThrows(ApiException.class,()->handovers.handle(id,body));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_approval_decision WHERE task_id=?",Integer.class,handling.get("taskId")));
    }
    @Test void migrationCopiesLegacyFlowOnceAndKeepsExistingStandaloneConfiguration()throws Exception{
        String original=json.writeValueAsString(Map.of("nodes",List.of(Map.of("id","start","type","start"),Map.of("id","manager_old","type","approval","approver","handover"+manager),Map.of("id","office_old","type","approval","approver","handover"+backoffice),Map.of("id","end","type","end"))));
        String old="old-handover-"+UUID.randomUUID();jdbc.update("INSERT INTO oa_process_design(id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES(?,1,341802,'项目总览',?,'published')",old,original);
        bindings.saveBinding(1,341802,"handover_submit",old,true,"test");jdbc.update("DELETE FROM oa_module_action_flow WHERE module_id=341807 AND action_code='submit'");jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='standalone_handover_workflow_v2'");
        migration.run(null);
        var copied=bindings.activeDesign(1,341807,"submit");var definition=db.object(copied.get("process_data"));HandoverWorkflowMigration.validateDefinition(definition);
        assertEquals(original,jdbc.queryForObject("SELECT process_data FROM oa_process_design WHERE id=?",String.class,old));
        assertEquals("2",jdbc.queryForObject("SELECT status FROM sys_module_action WHERE module_id=341802 AND action_code='handover_submit'",String.class));
        assertTrue(String.valueOf(copied.get("process_data")).contains("handover"+manager));
        var copiedId=copied.get("id");jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='standalone_handover_workflow_v2'");migration.run(null);assertEquals(copiedId,bindings.activeDesign(1,341807,"submit").get("id"));
    }
    @Test void invalidDesignCannotSkipHandlingOrFinalRecipients()throws Exception{
        var active=bindings.activeDesign(1,341807,"submit");var definition=db.object(active.get("process_data"));var nodes=new ArrayList<>(db.array(definition.get("nodes")));
        nodes.removeIf(n->"handling".equals(db.object(n).get("type")));definition.put("nodes",nodes);
        assertThrows(ApiException.class,()->HandoverWorkflowMigration.validateDefinition(definition));
        jdbc.update("UPDATE oa_process_design SET process_data=? WHERE id=?",json.writeValueAsString(definition),active.get("id"));assertThrows(ApiException.class,this::start);assertEquals("draft",status());
    }
}
