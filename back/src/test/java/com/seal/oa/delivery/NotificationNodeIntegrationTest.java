package com.seal.oa.delivery;

import com.seal.oa.common.ApiException;
import com.seal.oa.system.WorkflowManagementService;
import com.seal.oa.workflow.BusinessReminderService;
import com.seal.oa.hr.ProjectWorkforceService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:notification_nodes;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@Transactional
class NotificationNodeIntegrationTest extends ProjectLaunchIntegrationTest {
    @Autowired BusinessReminderService notices;@Autowired WorkflowManagementService management;
    @Autowired ProjectWorkforceService people;
    @Autowired com.seal.oa.oa.MobileController mobile;
    @Autowired ProjectMonthlyService months;@Autowired ProjectSpaceOperationNotificationMigration operationMigration;
    Map<String,Object> notification(String id,List<String> fields,List<Long> users){return Map.of("id",id,"type","notify","name","知会销售","notice",Map.of("enabled",true,"recipientFields",fields,"userIds",users));}
    Map<String,Object> chain(List<Map<String,Object>> middle){var nodes=new ArrayList<Map<String,Object>>();nodes.add(Map.of("id","start","type","start","name","提交"));nodes.addAll(middle);nodes.add(Map.of("id","end","type","end","name","结束"));var edges=new ArrayList<Map<String,Object>>();for(int i=0;i<nodes.size()-1;i++)edges.add(Map.of("source",nodes.get(i).get("id"),"target",nodes.get(i+1).get("id")));return Map.of("nodes",nodes,"edges",edges);}
    Map<String,Object> review(String id){return Map.of("id",id,"type","approval","name","审核资料","approver","launch_role"+reviewer);}
    void launchFlow(List<Map<String,Object>> middle)throws Exception{flow(false);jdbc.update("UPDATE oa_process_design SET process_data=? WHERE id='launch-design'",json.writeValueAsString(chain(middle)));}
    void operationFlow(String action,List<Map<String,Object>> middle)throws Exception{
        String id="operation-"+action;
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES(?,1,1,341802,?,?,'published')",id,action,json.writeValueAsString(chain(middle)));
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code=?",action);bindings.saveBinding(1,341802,action,id,true,"test");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,?)",manager,action);
    }
    int count(long user){return jdbc.queryForObject("SELECT COUNT(*) FROM oa_business_notice WHERE user_id=?",Integer.class,user);}

    @Test void projectTasksAndCcFollowTheAdoptedVersionThroughExecution() throws Exception {
        long project = create();
        var data = Map.of("requirements","先办入职","invoiceBankAccount","private-bank");
        long sheet = db.insert("INSERT INTO oa_project_handover(tenant_id,contract_id,title,version_no,data_json,status,create_by) VALUES(1,?,'启动交接',0,?,'approved',?)",
                contract,db.json(data),creator);
        var adopted = Map.of("id",sheet,"title","启动交接","dataJson",db.json(data));
        jdbc.update("INSERT INTO oa_project_handover_link(project_id,tenant_id,handover_id,handover_source_id,version_no,snapshot_json) VALUES(?,1,?,?,2,?)",project,sheet,sheet,db.json(adopted));
        var handle = Map.<String,Object>of("id","handle","type","handling","name","分配办事人员",
                "businessPage","business_form","assigneeSource","role","approver","launch_role"+reviewer,"assignExecutor",true);
        saveLaunch(withCopies(List.of(review("review"),handle),cc(stranger),cc(stranger)));
        login(manager);
        var task = submit(project);
        var progress = handling.projectProgress(project,1);
        assertEquals("审核资料",progress.get("taskName"));
        login(reviewer);
        var approval = engine.pendingTask(task.get("taskId").toString(),reviewer);
        var frozen = db.object(db.object(approval.get("data")).get("_workflowHandover"));
        assertEquals("启动交接",frozen.get("title"));
        assertEquals(2,((Number)frozen.get("versionNo")).intValue());
        assertEquals("先办入职",db.object(frozen.get("data")).get("requirements"));
        assertFalse(db.object(frozen.get("project")).containsKey("tenantId"));
        // Older requests can still resolve the project's adoption without a stored workflow sheet.
        var original = requests.payload(((Number) task.get("requestId")).longValue());
        assertTrue(original.containsKey("_workflowHandover"));
        original.remove("_workflowHandover");
        assertEquals("启动交接",db.object(workflowHandovers.forTask(1,ProjectLaunchService.HANDLER,original)).get("title"));
        jdbc.update("UPDATE oa_project_handover_link SET snapshot_json='{}' WHERE project_id=?",project);
        decide(task,true);
        progress=handling.projectProgress(project,1);
        assertEquals("分配办事人员",progress.get("taskName"));
        assertEquals(true,progress.get("assignExecutor"));
        String taskId=jdbc.queryForObject("SELECT id FROM oa_process_task WHERE instance_id=? AND status='todo'",String.class,task.get("instanceId"));
        assertTrue(db.json(engine.pendingTask(taskId,reviewer)).contains("先办入职"));
        engine.complete(Map.of("taskId",taskId,"instanceId",task.get("instanceId"),"variables",
                Map.of("pass",true,"handlingData",Map.of(),"approvalFields",Map.of("handlerUserId",executor))),reviewer);
        progress=handling.projectProgress(project,1);
        assertEquals("执行办理",progress.get("taskName"));
        assertEquals("办理成员"+executor,progress.get("assigneeName"));
        var copies = jdbc.queryForList("SELECT id FROM oa_todo WHERE business_type='configuredBusinessNotice' AND user_id=?",Long.class,stranger);
        assertEquals(2,copies.size());
        assertThrows(ApiException.class,()->notices.read(copies.get(0)));
        login(stranger);
        String copyOnMobile = db.json(mobileTask("copy","configuredBusinessNotice"));
        assertTrue(copyOnMobile.contains("先办入职"));
        assertFalse(copyOnMobile.contains("private-bank"));
        for (long copy : copies) {
            var view = notices.read(copy);
            assertEquals(true,db.object(view.get("handover")).get("summaryOnly"));
            assertTrue(db.json(view).contains("先办入职"));
            assertFalse(db.json(view).contains("private-bank"));
        }
        login(executor);
        long todo = jdbc.queryForObject("SELECT id FROM oa_todo WHERE business_type='workflowExecution' AND user_id=?",Long.class,executor);
        assertTrue(db.json(executions.detail(todo)).contains("先办入职"));
        var execution = mobileTask("todo","workflowExecution");
        assertEquals(false,execution.get("canApprove"));
        assertTrue(db.json(execution.get("form")).contains("先办入职"));
        assertEquals("pending",handling.projectProgress(project,1).get("status"));
        // A pre-upgrade execution task has no frozen sheet and must use the project's own link.
        jdbc.update("UPDATE oa_project_handover_link SET snapshot_json=? WHERE project_id=?",db.json(adopted),project);
        jdbc.update("UPDATE oa_workflow_request SET payload_json=? WHERE id=?",db.json(original),task.get("requestId"));
        assertTrue(db.json(executions.detail(todo)).contains("先办入职"));
        executions.complete(todo);
        assertEquals("done",handling.projectProgress(project,1).get("status"));
    }
    @Autowired WorkflowProjectHandover workflowHandovers;
    private Map<String,Object> mobileTask(String kind,String type) {
        var rows = (List<?>)mobile.tasks(kind,1,20).get("rows");
        var row = rows.stream().map(db::object).filter(item -> type.equals(item.get("businessType"))).findFirst().orElseThrow();
        return db.object(mobile.detail(kind,String.valueOf(row.get("mobileKey"))).get("data"));
    }

    Map<String,Object> withCopies(List<Map<String,Object>> middle, Map<String,Object> start, Map<String,Object> end) {
        var result = chain(middle);
        @SuppressWarnings("unchecked") var nodes = (List<Map<String,Object>>)result.get("nodes");
        nodes.set(0, Map.of("id","start","name","发起人","type","start","completionNotice",start));
        nodes.set(nodes.size()-1, Map.of("id","end","name","流程结束","type","end","completionNotice",end));
        return result;
    }
    Map<String,Object> cc(long recipient) {
        return Map.of("enabled",true,"userIds",List.of(recipient),"roleIds",List.of(recipient));
    }
    void saveLaunch(Map<String,Object> design) throws Exception {
        flow(false);
        jdbc.update("UPDATE oa_process_design SET process_data=? WHERE id='launch-design'",json.writeValueAsString(design));
    }
    @Test void launchCopiesAtSubmissionAndSuccessfulEndAreSeparateFromHandling() throws Exception {
        long project = create();
        var handling = Map.<String,Object>of("id","handle","type","handling","name","项目办理申请",
                "businessPage","business_form","assigneeSource","role","approver","launch_role"+reviewer,
                "assignExecutor",true,"completionNotice",cc(creator));
        var start = Map.<String,Object>of("enabled",true,"recipientFields",List.of("salesUserId"),
                "roleIds",List.of(creator),"userIds",List.of(creator));
        saveLaunch(withCopies(List.of(handling),start,Map.of("enabled",true,"recipientFields",List.of("handlerUserId"),"userIds",List.of(creator))));
        assertEquals(0,count(creator));
        login(manager);
        var task = submit(project);
        assertEquals(1,count(creator));
        assertEquals(0,count(executor));
        login(creator);
        var item = engine.tasks("copy",creator).get(0);
        assertTrue(item.get("title").toString().startsWith("流程已发起"));
        assertEquals(false,item.get("canHandle"));
        assertEquals(false,item.get("canApprove"));
        assertEquals("running",status(project));
        jdbc.update("UPDATE oa_process_design SET process_data='{}' WHERE id='launch-design'");
        login(reviewer);
        var completion = Map.<String,Object>of("taskId",task.get("taskId"),"instanceId",task.get("instanceId"),
                "variables",Map.of("pass",true,"handlingData",Map.of(),"approvalFields",Map.of("handlerUserId",executor)));
        engine.complete(completion,reviewer);
        engine.complete(completion,reviewer);
        assertEquals("approved",status(project));
        assertEquals(1,count(executor));
        assertEquals(3,count(creator));
        login(creator);
        assertTrue(engine.tasks("copy",creator).get(0).get("title").toString().startsWith("流程已成功结束"));
    }
    @Test void automaticCopiesAreOptInAndDoNotCreateApprovalTasks() throws Exception {
        long project = create();
        saveLaunch(withCopies(List.of(),cc(creator),cc(creator)));
        login(manager);
        var task = submit(project);
        assertEquals("completed",task.get("status"));
        assertEquals(2,count(creator));
        var titles = jdbc.queryForList("SELECT title FROM oa_business_notice WHERE user_id=? ORDER BY id",String.class,creator);
        assertTrue(titles.get(0).startsWith("流程已发起"));
        assertTrue(titles.get(1).startsWith("流程已成功结束"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_process_task WHERE instance_id=? AND status='todo'",Integer.class,task.get("instanceId")));
        login(1);
        @SuppressWarnings("unchecked") var rows=(List<Map<String,Object>>)management.todoMessages(system.requireCurrentUser()).get("rows");
        for (String label : List.of("发起成功后抄送","流程成功结束后抄送"))
            assertTrue(rows.stream().anyMatch(row -> "launch_submit".equals(row.get("actionCode")) && label.equals(row.get("triggerMethod"))));
    }
    @Test void rejectionWithdrawalAndFailedSubmissionNeverSendEndCopies() throws Exception {
        long project = create();
        saveLaunch(withCopies(List.of(review("review")),cc(creator),cc(stranger)));
        login(stranger);
        assertThrows(ApiException.class,()->submit(project));
        assertEquals(0,count(creator));
        login(manager);
        var task = submit(project);
        login(reviewer);
        decide(task,false);
        login(manager);
        var retry = submit(project);
        requests.withdraw(((Number)retry.get("requestId")).longValue(),String.valueOf(retry.get("instanceId")),String.valueOf(retry.get("taskId")),manager,"launch"+manager,"");
        assertEquals(2,count(creator));
        assertEquals(0,count(stranger));
    }
    @Test void directOperationSupportsStartEndCopiesAndHonorsDisabledSwitches() throws Exception {
        long project = create();
        operationFlow("space_files",List.of());
        var disabled = Map.<String,Object>of("enabled",false,"userIds",List.of(stranger));
        jdbc.update("UPDATE oa_process_design SET process_data=? WHERE id='operation-space_files'",json.writeValueAsString(withCopies(List.of(),disabled,cc(creator))));
        login(manager);
        space.file(project,Map.of("name","测试资料","url","/profile/notification/end.pdf"));
        assertEquals(1,count(creator));
        assertEquals(0,count(stranger));
        jdbc.update("UPDATE oa_process_design SET process_data=? WHERE id='operation-space_files'",json.writeValueAsString(withCopies(List.of(),disabled,disabled)));
        space.file(project,Map.of("name","其他资料","url","/profile/notification/off.pdf"));
        assertEquals(0,count(stranger));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE action_code='space_files'",Integer.class));
    }
    @Test void legacyBusinessRequestWithoutSnapshotDoesNotPickUpNewEndRecipients() throws Exception {
        long project = create();
        launchFlow(List.of(review("review")));
        login(manager);
        var task = submit(project);
        var payload = new LinkedHashMap<>(requests.payload(((Number) task.get("requestId")).longValue()));
        payload.remove("_workflowDefinition");
        jdbc.update("UPDATE oa_workflow_request SET payload_json=? WHERE id=?",json.writeValueAsString(payload),task.get("requestId"));
        var revised = withCopies(List.of(review("review")),cc(creator),cc(stranger));
        jdbc.update("UPDATE oa_process_design SET process_data=? WHERE id='launch-design'",json.writeValueAsString(revised));
        login(reviewer);
        decide(task,true);
        assertEquals("approved",status(project));
        assertEquals(0,count(stranger));
        assertEquals(0,count(creator));
    }
    @Test void formEndUsesOriginalDesignAndCannotNotifyNewRecipientsOnLegacyInstances() throws Exception {
        var design = withCopies(List.of(review("review")),cc(creator),cc(executor));
        jdbc.update("INSERT INTO oa_form_definition(form_key,form_type,flow_name,process_data) VALUES('copy-test','flow','抄送测试',?)",json.writeValueAsString(design));
        login(manager);
        var first = engine.submit(Map.of("formId","copy-test","dataId",801),manager,"launch"+manager);
        var legacy = engine.submit(Map.of("formId","copy-test","dataId",802),manager,"launch"+manager);
        assertEquals(2,count(creator));
        jdbc.update("UPDATE oa_process_instance SET form_process_json=NULL WHERE id=?", legacy.get("instanceId"));
        var revised = withCopies(List.of(review("review")),cc(creator),cc(stranger));
        jdbc.update("UPDATE oa_form_definition SET process_data=? WHERE form_key='copy-test'",json.writeValueAsString(revised));
        login(reviewer);
        decide(first,true);
        decide(legacy,true);
        assertEquals(1,count(executor));
        assertEquals(0,count(stranger));
    }

    @Test void notificationOnlyFlowCompletesBusinessAndCreatesNoHumanWork()throws Exception{
        long project=create();launchFlow(List.of(notification("notice",List.of("salesUserId"),List.of(creator))));login(manager);
        var result=submit(project);assertEquals("completed",result.get("status"));assertEquals("approved",status(project));
        assertEquals(1,count(creator));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE process_instance_id=?",Integer.class,result.get("instanceId")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_process_task WHERE instance_id=? AND task_kind IN ('approval','handling')",Integer.class,result.get("instanceId")));
        assertEquals("approved",jdbc.queryForObject("SELECT status FROM oa_workflow_request WHERE id=?",String.class,result.get("requestId")));
        assertTrue(engine.tasks("done",manager).stream().noneMatch(r->Objects.equals(r.get("instanceId"),result.get("instanceId"))));
        long todo=jdbc.queryForObject("SELECT id FROM oa_todo WHERE business_type='configuredBusinessNotice' AND user_id=?",Long.class,creator);login(creator);
        var detail=notices.read(todo);assertTrue(String.valueOf(detail.get("message")).contains("已生效"));assertFalse(detail.containsKey("canHandle"));assertEquals("active",jdbc.queryForObject("SELECT status FROM oa_delivery_project WHERE id=?",String.class,project));
    }
    @Test void legacyNotificationWithTopLevelMembersAndRolesDeliversToBoth() throws Exception {
        long project = create();
        launchFlow(List.of(Map.of("id","legacy","type","notify","name","旧版知会",
                "userIds",List.of(creator),"roleIds",List.of(stranger))));
        login(manager);
        assertEquals("completed",submit(project).get("status"));
        for (long user : List.of(creator,stranger)) {
            login(user);
            var copies = engine.tasks("copy",user);
            assertEquals(1,copies.size());
            assertEquals("业务提醒：旧版知会",copies.get(0).get("title"));
        }
    }
    @Test void initialAndFinalNotificationsUseFrozenRecipientsAndCorrectBusinessStage()throws Exception{
        long project=create();launchFlow(List.of(notification("submitted",List.of("salesUserId"),List.of(creator)),review("review"),notification("effective",List.of("salesUserId"),List.of(creator))));
        login(manager);var task=submit(project);assertEquals("pendingApproval",task.get("status"));assertEquals(1,count(creator));
        assertTrue(jdbc.queryForObject("SELECT content FROM oa_business_notice WHERE user_id=?",String.class,creator).contains("尚未完成"));
        jdbc.update("UPDATE oa_process_design SET process_data='{}' WHERE id='launch-design'");login(reviewer);decide(task,true);
        assertEquals(2,count(creator));assertEquals(0,count(stranger));assertEquals("approved",status(project));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_business_notice WHERE content LIKE '%业务已生效%' AND user_id=?",Integer.class,creator));
    }
    @Test void intermediateReminderDoesNotWaitForItsReadersAndRejectDoesNotSendSuccess()throws Exception{
        long project=create();launchFlow(List.of(review("first"),notification("progress",List.of("salesUserId"),List.of()),review("second"),notification("last",List.of("salesUserId"),List.of())));
        login(manager);var first=submit(project);login(reviewer);decide(first,true);assertEquals(1,count(creator));
        var second=jdbc.queryForMap("SELECT id,instance_id FROM oa_process_task WHERE instance_id=? AND status='todo'",first.get("instanceId"));
        assertTrue(String.valueOf(second.get("id")).contains("::second::"));decide(first,true);assertEquals(1,count(creator));
        engine.complete(Map.of("taskId",second.get("id"),"instanceId",second.get("instance_id"),"variables",Map.of("pass",false,"comment","退回")),reviewer);
        assertEquals("rejected",status(project));assertEquals(1,count(creator));
    }
    @Test void failedBusinessCompletionRollsBackTrailingNotificationsAndTaskCompletion()throws Exception{
        long project=create();launchFlow(List.of(review("review"),notification("after",List.of("salesUserId"),List.of())));login(manager);var task=submit(project);
        jdbc.update("UPDATE oa_delivery_project SET manager_user_id=? WHERE id=?",stranger,project);login(reviewer);
        assertThrows(ApiException.class,()->decide(task,true));assertEquals(0,count(creator));assertEquals("todo",jdbc.queryForObject("SELECT status FROM oa_process_task WHERE id=?",String.class,task.get("taskId")));
    }
    @Test void intermediateReminderUsesTheExecutorSelectedByTheCompletedHandlingNode()throws Exception{
        long project=create();
        var handle=Map.<String,Object>of("id","handling","type","handling","name","指定办事人","businessPage","business_form","assigneeSource","role","approver","launch_role"+reviewer,"assignExecutor",true);
        launchFlow(List.of(review("first"),handle,notification("executor-notice",List.of("handlerUserId"),List.of()),review("final-review")));
        login(manager);var task=submit(project);login(reviewer);decide(task,true);
        String taskId=jdbc.queryForObject("SELECT id FROM oa_process_task WHERE instance_id=? AND status='todo'",String.class,task.get("instanceId"));
        engine.complete(Map.of("taskId",taskId,"instanceId",task.get("instanceId"),"variables",Map.of("pass",true,"handlingData",Map.of(),"approvalFields",Map.of("handlerUserId",executor))),reviewer);
        assertEquals(1,count(executor));assertNull(jdbc.queryForObject("SELECT handler_user_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        assertTrue(jdbc.queryForObject("SELECT id FROM oa_process_task WHERE instance_id=? AND status='todo'",String.class,task.get("instanceId")).contains("::final-review::"));
    }
    @Test void handlingCcCombinesUsersAndRolesWithoutAssigningWorkOrNotifyingInactiveMembers() throws Exception {
        long project = create();
        var cc = Map.of("enabled", true, "recipientFields", List.of("salesUserId"),
                "userIds", List.of(creator, manager), "roleIds", List.of(creator, stranger));
        var handle = Map.<String,Object>of("id","handle","type","handling","name","中后台确认",
                "businessPage","business_form","assigneeSource","role","approver","launch_role"+reviewer,
                "assignExecutor",false,"completionNotice",cc);
        launchFlow(List.of(review("first"), handle, review("last")));
        login(manager);
        var task = submit(project);
        login(reviewer);
        decide(task,true);
        assertEquals(0,count(creator));
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?),(?,?)",stranger,creator,executor,stranger);
        jdbc.update("UPDATE sys_user SET status='1' WHERE user_id=?",executor);
        jdbc.update("INSERT INTO sys_user(user_id,tenant_id,user_name,nick_name,password) VALUES(97699,2,'cc-other-tenant','其他企业','unused')");
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(97699,?)",creator);
        String id = jdbc.queryForObject("SELECT id FROM oa_process_task WHERE instance_id=? AND status='todo'",String.class,task.get("instanceId"));
        engine.complete(Map.of("taskId",id,"instanceId",task.get("instanceId"),"variables",Map.of("pass",true,"handlingData",Map.of())),reviewer);
        for (long user : List.of(creator,manager,stranger)) {
            login(user);
            var rows = engine.tasks("copy",user);
            assertEquals(1,rows.size());
            assertTrue(rows.get(0).get("title").toString().contains("中后台确认"));
        }
        assertEquals(0,count(executor));
        assertEquals(0,count(97699));
        assertEquals(0,count(reviewer));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_process_task WHERE instance_id=? AND status='todo'",Integer.class,task.get("instanceId")));
    }
    @Test void publishingChecksExplicitTargetsAndMissingRelationsAreRecordedWithoutCreatingWork()throws Exception{
        assertThrows(ApiException.class,()->notices.validateProcess(chain(List.of(notification("empty",List.of(),List.of()))),1));
        assertThrows(ApiException.class,()->notices.validateProcess(chain(List.of(notification("foreign",List.of(),List.of(999999L)))),1));
        jdbc.update("INSERT INTO sys_role(role_id,tenant_id,role_name,role_key) VALUES (97699,2,'外部角色','cc_other')");
        var foreign = Map.<String,Object>of("id","foreign","type","notify","notice",Map.of("roleIds",List.of(97699)));
        var draft = notices.editableProcess(chain(List.of(foreign)),1);
        assertEquals(400,assertThrows(ApiException.class,()->notices.validateProcess(draft,1)).code());
        long project=create();launchFlow(List.of(notification("missing",List.of("employeeUserId"),List.of())));login(manager);assertEquals("completed",submit(project).get("status"));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_business_notice_issue WHERE source_type='workflowNode'",Integer.class));
    }
    @Test void unifiedCatalogListsEachNotificationAtItsOriginalConfigurationSource()throws Exception{
        launchFlow(List.of(notification("catalog-node",List.of("salesUserId"),List.of(creator))));login(1);
        @SuppressWarnings("unchecked") var rows=(List<Map<String,Object>>)management.todoMessages(system.requireCurrentUser()).get("rows");
        var selected=rows.stream().filter(r->"catalog-node".equals(r.get("nodeId"))).toList();assertEquals(1,selected.size());var row=selected.get(0);
        assertEquals("业务提醒",row.get("messageType"));assertEquals("流程提醒节点",row.get("triggerMethod"));assertEquals("workflow",row.get("configurationSource"));assertEquals("仅知会，无需办理",row.get("handlingMode"));assertEquals(341802L,((Number)row.get("moduleId")).longValue());
        assertTrue(rows.stream().anyMatch(r->"hrHandover".equals(r.get("eventKey"))&&"按业务事项处理".equals(r.get("handlingMode")))) ;
    }
    @Test void directFileAndMemberOperationsUseTheSameNotificationsAndCannotBeInvokedAsFakeSubmissions()throws Exception{
        long project=create();operationFlow("space_files",List.of(notification("file",List.of("salesUserId"),List.of(creator))));operationFlow("space_members",List.of(notification("members",List.of("salesUserId"),List.of(creator))));
        login(manager);space.file(project,Map.of("name","项目资料","url","/profile/notification/test.pdf"));assertEquals(1,count(creator));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_space_file WHERE project_id=?",Integer.class,project));
        space.members(project,Map.of("userIds",List.of(reviewer)));assertEquals(2,count(creator));
        assertEquals(403,assertThrows(ApiException.class,()->command("space_files",Map.of("projectId",project,"name","伪造","url","/profile/fake.pdf"))).code());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_space_file WHERE project_id=?",Integer.class,project));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_process_task t JOIN oa_workflow_request r ON r.process_instance_id=t.instance_id WHERE r.action_code IN ('space_files','space_members')",Integer.class));
    }
    @Test void directOperationRejectsHumanNodesBeforeWritingAnything()throws Exception{
        long project=create();operationFlow("space_files",List.of(review("wrong")));login(manager);
        assertEquals(400,assertThrows(ApiException.class,()->space.file(project,Map.of("name","不会写入","url","/profile/no-write.pdf"))).code());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_space_file WHERE project_id=?",Integer.class,project));assertEquals(0,count(creator));
    }
    @Test void projectEmployeeChangesNotifyOnlyAfterSuccessfulMutationAndDoNotResendForAnUnchangedImport()throws Exception{
        long project=create();operationFlow("workforce",List.of(notification("people",List.of("salesUserId"),List.of(creator))));login(manager);
        long dept=jdbc.queryForObject("SELECT MIN(dept_id) FROM sys_dept WHERE dept_type='outsourced' AND status='0'",Long.class);
        var body=Map.<String,Object>of("deptId",dept,"initialPassword","notification-test-2026","rows",List.of(Map.of("name","提醒员工","phone","13897611001","positionName","客服","startDate",LocalDate.now().toString())));
        people.associate(project,body);assertEquals(1,count(creator));people.associate(project,body);assertEquals(1,count(creator));
        assertEquals(1,people.roster(project).size());
    }
    Map<String,Object> directStaffBody(String phone){
        long dept=jdbc.queryForObject("SELECT MIN(dept_id) FROM sys_dept WHERE dept_type='outsourced' AND status='0'",Long.class);
        return Map.of("deptId",dept,"initialPassword","direct-staff-test-2026","rows",List.of(Map.of("name","增员提醒测试","phone",phone,"positionName","客服","startDate",LocalDate.now().toString())));
    }
    @Test void directStaffAdditionUsesThePublishedOnboardingReminderWithOnlyWorkforcePermission()throws Exception{
        long project=create();operationFlow("recruit_staff",List.of(notification("onboard",List.of("salesUserId"),List.of(creator))));
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341802 AND action_code='recruit_staff'",manager);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'workforce')",manager);
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=0 WHERE module_id=341802 AND action_code='workforce'");
        var grants=jdbc.queryForList("SELECT * FROM sys_role_module_action WHERE role_id=? ORDER BY module_id,action_code",manager);
        login(manager);var body=directStaffBody("13897611002");people.associate(project,body);
        assertEquals(1,count(creator));assertEquals(1,people.roster(project).size());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE action_code='recruit_staff' AND handler_key=? AND status='approved'",Integer.class,ProjectSpaceOperationNotifications.HANDLER));
        var request=jdbc.queryForMap("SELECT payload_json FROM oa_workflow_request WHERE action_code='recruit_staff'");var payload=db.object(request.get("payload_json"));
        assertEquals("workforce",payload.get("originActionCode"));assertEquals("recruit_staff",db.object(payload.get("_workflowDefinition")).get("configurationActionCode"));
        assertFalse(request.get("payload_json").toString().contains("direct-staff-test-2026"));
        people.associate(project,body);assertEquals(1,count(creator));
        assertEquals(grants,jdbc.queryForList("SELECT * FROM sys_role_module_action WHERE role_id=? ORDER BY module_id,action_code",manager));
    }
    @Test void onboardingReminderTakesPrecedenceOverTheLegacyEmployeeMaintenanceReminder()throws Exception{
        long project=create();operationFlow("recruit_staff",List.of(notification("onboard",List.of("salesUserId"),List.of(creator))));
        operationFlow("workforce",List.of(notification("legacy-maintenance",List.of(),List.of(stranger))));login(manager);
        people.associate(project,directStaffBody("13897611003"));assertEquals(1,count(creator));assertEquals(0,count(stranger));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE action_code='recruit_staff'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE action_code='workforce'",Integer.class));
    }
    @Test void startEndOnlyDirectStaffJoinsImmediately()throws Exception{
        long project=create();operationFlow("recruit_staff",List.of());
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'workforce')",manager);login(manager);
        assertEquals(false,people.options(project).get("staffApproval"));
        assertEquals(1,people.associate(project,directStaffBody("13897611006")).get("associatedCount"));
        assertEquals("在职中",people.roster(project).get(0).get("personnelStatus"));
        assertTrue(((List<?>)people.options(project).get("staffBatches")).isEmpty());
    }
    @Test void directStaffImportDoesNotSkipAConfiguredHumanOnboardingStep()throws Exception{
        long project=create();operationFlow("recruit_staff",List.of(review("human-review"),notification("onboard",List.of("salesUserId"),List.of())));
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'workforce')",manager);login(manager);
        var body=new LinkedHashMap<>(directStaffBody("13897611004"));
        body.put("source","import");
        body.put("rows",List.of(Map.of("name","增员甲","phone","13897611004","positionName","客服","cityName","青岛","personnelTypeName","门店全职","idCard","00000020000101001X"),
                Map.of("name","增员乙","phone","13897611005","positionName","专员","startDate",LocalDate.now().plusDays(7).toString())));
        var task=people.associate(project,body);
        assertEquals("pendingApproval",task.get("status"));
        assertEquals(1,((List<?>)people.options(project).get("staffBatches")).size());
        assertFalse(jdbc.queryForObject("SELECT payload_json FROM oa_workflow_request WHERE id=?",String.class,task.get("requestId")).contains("direct-staff-test-2026"));
        assertEquals(409,assertThrows(ApiException.class,()->people.associate(project,body)).code());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_employee WHERE project_id=?",Integer.class,project));assertEquals(0,count(creator));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE phonenumber='13897611004'",Integer.class));
        var pending=((List<?>)people.options(project).get("staffBatches")).get(0);
        assertTrue(pending.toString().contains("门店全职"));assertFalse(pending.toString().contains("00000020000101001X"));
        login(reviewer);decide(task,false);login(manager);
        assertTrue(people.roster(project).isEmpty());
        assertNull(jdbc.queryForObject("SELECT workforce_dept_id FROM oa_delivery_project WHERE id=?",Long.class,project));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_dept WHERE parent_id=? AND dept_name=(SELECT name FROM oa_delivery_project WHERE id=?)",Integer.class,body.get("deptId"),project));
        assertEquals(1,((List<?>)people.options(project).get("staffBatches")).size());
        assertTrue(people.options(project).get("staffBatches").toString().contains("00000020000101001X"));
        var retry=people.associate(project,body);login(reviewer);decide(retry,true);login(manager);
        var roster=people.roster(project);assertEquals(2,roster.size());
        var imported=roster.stream().filter(r->"增员甲".equals(r.get("nickName"))).findFirst().orElseThrow();
        assertEquals("青岛",imported.get("cityName"));assertEquals("门店全职",imported.get("personnelTypeName"));
        assertEquals("****001X",imported.get("maskedIdCard"));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM sys_user u JOIN oa_delivery_project p ON u.dept_id=p.workforce_dept_id WHERE p.id=? AND u.phonenumber IN ('13897611004','13897611005')",Integer.class,project));
        assertEquals(Set.of("在职中","待入职"),roster.stream().map(row->row.get("personnelStatus")).collect(java.util.stream.Collectors.toSet()));
        assertTrue(roster.stream().allMatch(row->"批量导入".equals(row.get("staffSource"))));
        assertEquals(409,assertThrows(ApiException.class,()->people.associate(project,body)).code());
        assertTrue(((List<?>)people.options(project).get("staffBatches")).isEmpty());
    }
    @Test void monthlyMaintenanceNotificationDoesNotCompleteTheMonthOrCloseTheProject()throws Exception{
        long project=create();jdbc.update("UPDATE oa_crm_contract SET billing_mode='monthly' WHERE id=?",contract);
        operationFlow("monthly_manage",List.of(notification("month",List.of("salesUserId"),List.of())));login(manager);
        var result=months.save(project,Map.of("serviceMonth",java.time.YearMonth.now().toString()));
        assertEquals("pending",result.get("status"));assertEquals(1,count(creator));
        assertTrue(jdbc.queryForObject("SELECT content FROM oa_business_notice WHERE user_id=?",String.class,creator).contains("尚未确认本月完成"));
        assertEquals("active",jdbc.queryForObject("SELECT status FROM oa_delivery_project WHERE id=?",String.class,project));
    }
    @Test void operationMigrationNeverPublishesFlowsChangesRecipientsOrOverwritesAnExistingExecutor(){
        jdbc.update("UPDATE sys_module_action SET handler_key='workflow.api' WHERE module_id=341802 AND action_code='space_files'");
        var flows=jdbc.queryForList("SELECT * FROM oa_module_action_flow ORDER BY id");var flags=jdbc.queryForList("SELECT action_code,flow_design_enabled FROM sys_module_action WHERE module_id=341802 ORDER BY action_code");
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='project_space_operation_notifications_v1'");operationMigration.run(null);operationMigration.run(null);
        assertEquals("workflow.api",jdbc.queryForObject("SELECT handler_key FROM sys_module_action WHERE module_id=341802 AND action_code='space_files'",String.class));
        assertEquals(flows,jdbc.queryForList("SELECT * FROM oa_module_action_flow ORDER BY id"));assertEquals(flags,jdbc.queryForList("SELECT action_code,flow_design_enabled FROM sys_module_action WHERE module_id=341802 ORDER BY action_code"));assertEquals(0,count(creator));
    }
}
