package com.seal.oa.delivery;

import com.seal.oa.common.ApiException;
import com.seal.oa.workflow.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

class BusinessReminderIntegrationTest extends ProjectLaunchIntegrationTest {
    @Autowired BusinessReminderService reminders;@Autowired BusinessReminderMigration reminderMigration;@Autowired BusinessReminderSimplificationMigration simplification;
    Map<String,Object> notice(List<String> fields,List<Long> users,List<Long> roles){return new LinkedHashMap<>(Map.of("enabled",true,"recipientFields",fields,"userIds",users,"roleIds",roles));}
    Map<String,Object> configure(String event,Map<String,Object> values){
        login(creator);jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT ?,340773,'design' WHERE NOT EXISTS(SELECT 1 FROM sys_role_module_action WHERE role_id=? AND module_id=340773 AND action_code='design')",creator,creator);
        var body=new LinkedHashMap<>(values);body.put("revision",reminders.configuration(1,event).get("revision"));return reminders.save(event,body);
    }
    void nodeNotice(Map<String,Object> config)throws Exception{
        flow(false);var design=db.object(jdbc.queryForObject("SELECT process_data FROM oa_process_design WHERE id='launch-design'",String.class));
        var nodes=new ArrayList<Map<String,Object>>();for(Object raw:(List<?>)design.get("nodes")){var node=db.object(raw);if("approval".equals(node.get("type")))node.put("completionNotice",config);nodes.add(node);}design.put("nodes",nodes);
        jdbc.update("UPDATE oa_process_design SET process_data=? WHERE id='launch-design'",json.writeValueAsString(design));
    }
    int notices(long user){return jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='configuredBusinessNotice' AND user_id=?",Integer.class,user);}
    @Test void migrationPrefillsExactlyTheSixOriginalRecipientsWithoutSendingOrOverwriting()throws Exception{
        for(var entry:BusinessReminderService.EVENTS.entrySet()){var config=reminders.configuration(1,entry.getKey());assertEquals(true,config.get("enabled"));assertEquals(List.of(entry.getValue()),config.get("recipientFields"));}
        configure("deliveryProjectLaunch",Map.of("enabled",false,"recipientFields",List.of("salesUserId")));var before=reminders.configuration(1,"deliveryProjectLaunch");
        reminderMigration.run(null);reminderMigration.run(null);assertEquals(before,reminders.configuration(1,"deliveryProjectLaunch"));assertEquals(0,notices(manager));
    }
    @Test void configurableLegacyReminderPreservesBusinessOwnershipAndUsesInformationOnlyCopies(){
        configure("deliveryProjectLaunch",notice(List.of("salesUserId"),List.of(creator),List.of(creator)));long id=create();
        assertEquals(0,reminders(id,"todo"));assertEquals(1,notices(creator));assertEquals(manager,jdbc.queryForObject("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",Long.class,id));
        assertTrue(engine.tasks("copy",creator).isEmpty());
        launch.remind(id);assertEquals(1,notices(creator));login(manager);assertEquals(true,((Map<?,?>)space.view(id).get("launch")).get("canSubmit"));
    }
    @Test void nodeApprovalUsesFrozenRecipientsAndDeduplicatesRelationsMembersAndRoles()throws Exception{
        long id=create();nodeNotice(notice(List.of("managerUserId","salesUserId"),List.of(manager),List.of(manager)));login(manager);var task=submit(id);
        jdbc.update("UPDATE oa_process_design SET process_data='{}' WHERE id='launch-design'");login(reviewer);decide(task,true);
        assertEquals(1,notices(manager));assertEquals(1,notices(creator));assertEquals(0,notices(stranger));assertEquals("active",jdbc.queryForObject("SELECT status FROM oa_delivery_project WHERE id=?",String.class,id));
        decide(task,true);assertEquals(1,notices(manager));
        long todo=jdbc.queryForObject("SELECT id FROM oa_todo WHERE business_type='configuredBusinessNotice' AND user_id=?",Long.class,manager);
        login(stranger);assertEquals(404,assertThrows(ApiException.class,()->reminders.read(todo)).code());login(manager);
        var read=reminders.read(todo);assertEquals("/delivery/projects/"+id+"/space",((Map<?,?>)read.get("link")).get("path"));assertFalse(json.writeValueAsString(read).contains("approvalFields"));
        assertEquals("done",jdbc.queryForObject("SELECT status FROM oa_todo WHERE id=?",String.class,todo));assertEquals(false,system.hasModuleAction(manager,341802,"edit"));
    }
    @Test void rejectionNeverSendsSuccessNotifications()throws Exception{
        long id=create();nodeNotice(notice(List.of("managerUserId"),List.of(),List.of()));login(manager);var task=submit(id);login(reviewer);decide(task,false);assertEquals(0,notices(manager));assertEquals(1,reminders(id,"todo"));
    }
    @Test void unavailableBusinessRelationshipIsRecordedWithoutUndoingAnApproval()throws Exception{
        long id=create();nodeNotice(notice(List.of("employeeUserId"),List.of(),List.of()));login(manager);var task=submit(id);login(reviewer);decide(task,true);assertEquals("approved",status(id));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_business_notice_issue WHERE source_type='workflowNode'",Integer.class));
    }
    @Test void configurationRequiresDesignRightsRejectsCrossTenantTargetsAndConflictingSaves(){
        login(manager);assertEquals(403,assertThrows(ApiException.class,()->reminders.save("deliveryProjectLaunch",notice(List.of("managerUserId"),List.of(),List.of()))).code());
        var saved=configure("deliveryProjectLaunch",notice(List.of("managerUserId"),List.of(),List.of()));
        var stale=notice(List.of("salesUserId"),List.of(),List.of());stale.put("revision",0);assertEquals(409,assertThrows(ApiException.class,()->reminders.save("deliveryProjectLaunch",stale)).code());
        jdbc.update("INSERT INTO sys_user(user_id,tenant_id,user_name,nick_name,password,status,del_flag) VALUES(97699,2,'other-tenant','其他企业','unused','0','0')");
        var cross=notice(List.of(),List.of(97699L),List.of());cross.put("revision",saved.get("revision"));assertEquals(400,assertThrows(ApiException.class,()->reminders.save("deliveryProjectLaunch",cross)).code());
        assertThrows(ApiException.class,()->BusinessReminderService.validateShape(notice(List.of(),List.of(),List.of())));
    }
    @Test void allLegacyTypesKeepOriginalActionRecipientsAndSendOnlyOneSafeCopyPerAdditionalRecipient(){
        long project=create();
        for(var event:BusinessReminderService.EVENTS.keySet()){
            configure(event,notice(List.of(BusinessReminderService.EVENTS.get(event)),List.of(reviewer),List.of(reviewer)));
            long source=event.startsWith("delivery")?project:customer;
            assertTrue(reminders.business(event,1,source,creator,"业务进展提醒","copy-test"));
            assertTrue(reminders.business(event,1,source,creator,"业务进展提醒","copy-test"));
        }
        assertEquals(6,notices(reviewer));login(reviewer);
        for(long todo:jdbc.queryForList("SELECT id FROM oa_todo WHERE business_type='configuredBusinessNotice' AND user_id=?",Long.class,reviewer)){
            var content=reminders.read(todo,false);assertFalse(content.containsKey("grossPay"));assertFalse(content.containsKey("payrollRows"));assertFalse(content.containsKey("approvalFields"));
            assertEquals("todo",jdbc.queryForObject("SELECT status FROM oa_todo WHERE id=?",String.class,todo));
        }
    }
    @Test void createApprovalResolvesTheNewProjectAndDoesNotDuplicateItsNativeManagerReminder()throws Exception{
        nodeNotice(notice(List.of("managerUserId","salesUserId"),List.of(),List.of()));
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='add'");bindings.saveBinding(1,341802,"add","launch-design",true,"test");
        login(creator);var task=command("add",addBody());assertEquals(0,notices(creator));login(reviewer);decide(task,true);
        long project=jdbc.queryForObject("SELECT id FROM oa_delivery_project WHERE contract_id=?",Long.class,contract);
        assertEquals(1,reminders(project,"todo"));assertEquals(1,notices(creator));
        login(manager);
        var copies=engine.tasks("copy",manager);
        assertEquals(1,copies.size());
        assertEquals("copy",copies.get(0).get("status"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE user_id=? AND status='todo'",Integer.class,manager));
        reminders.read(((Number)copies.get(0).get("id")).longValue());
        assertEquals(true,engine.tasks("copy",manager).get(0).get("isRead"));
        assertEquals(1,reminders(project,"todo"));
        login(creator);long todo=jdbc.queryForObject("SELECT id FROM oa_todo WHERE business_type='configuredBusinessNotice' AND user_id=?",Long.class,creator);
        assertEquals("/delivery/projects/"+project+"/space",((Map<?,?>)reminders.read(todo).get("link")).get("path"));
    }
    @Test void mobileRecipientsCanReadInformationNoticesWithoutReceivingApprovalOrSalaryFields()throws Exception{
        configure("deliveryProjectLaunch",notice(List.of("salesUserId"),List.of(),List.of()));create();
        String auth="Bearer "+jwt.createToken(creator,"launch"+creator);
        mvc.perform(get("/workflow/reminder-options").header("Authorization",auth)).andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.data.users").isArray());
        var page=json.readTree(mvc.perform(get("/mobile/tasks/todo").header("Authorization",auth)).andReturn().getResponse().getContentAsString());
        String key="";for(var row:page.path("rows"))if("configuredBusinessNotice".equals(row.path("businessType").asText()))key=row.path("mobileKey").asText();assertFalse(key.isBlank());
        String url="/mobile/tasks/todo/"+key;
        mvc.perform(get(url).header("Authorization",auth)).andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.data.form.message").exists()).andExpect(jsonPath("$.data.form.grossPay").doesNotExist());
        mvc.perform(post(url+"/read").header("Authorization",auth)).andExpect(jsonPath("$.code").value(200));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE user_id=? AND business_type='configuredBusinessNotice' AND status='todo'",Integer.class,creator));
    }
    @Test void aHandoverNotifiesAllItsActiveProjectManagersAndExcludesCancelledProjects()throws Exception{
        long first=create();long second=create();long cancelled=create();
        jdbc.update("UPDATE oa_delivery_project SET manager_user_id=? WHERE id=?",stranger,second);jdbc.update("UPDATE oa_delivery_project SET manager_user_id=?,status='cancelled' WHERE id=?",executor,cancelled);
        long h=db.insert("INSERT INTO oa_project_handover(tenant_id,contract_id,title,version_no,data_json,create_by,status) VALUES(1,?,'多项目交接',0,'{}',?,'approved')",contract,creator);
        for(long p:List.of(first,second,cancelled))jdbc.update("INSERT INTO oa_project_handover_link(project_id,tenant_id,handover_id,handover_source_id,version_no,snapshot_json,create_by) VALUES(?,1,?,?,1,'{}',?)",p,h,h,creator);
        long request=db.insert("INSERT INTO oa_workflow_request(tenant_id,module_id,action_code,handler_key,title,config_json,payload_json,status,create_by) VALUES(1,341807,'submit','delivery.handover.review','交接审批','{}',?,'running','test')",jsonString(Map.of("handoverId",h,"title","多项目交接")));
        reminders.nodeCompleted(Map.of("tenant_id",1,"business_type","workflowAction","business_id",request,"starter_id",creator),Map.of("id","handover-test-node","complete_time","one"),Map.of("type","approval","name","交接审批","completionNotice",notice(List.of("managerUserId","salesUserId"),List.of(),List.of())));
        assertEquals(1,notices(manager));assertEquals(1,notices(stranger));assertEquals(1,notices(creator));assertEquals(0,notices(executor));
    }
    @Test void legacyRoleSelectionsBecomeVisibleExplicitMembersWhenSavingAndNoLongerFollowRoleMembership(){
        var legacy=notice(List.of("managerUserId"),List.of(creator,manager),List.of(manager));legacy.put("message","原来的补充说明");
        var saved=configure("deliveryProjectLaunch",legacy);
        assertFalse(saved.containsKey("roleIds"));assertFalse(saved.containsKey("message"));assertEquals(Set.of(creator,manager),new HashSet<>(((List<?>)saved.get("userIds")).stream().map(v->((Number)v).longValue()).toList()));
        var stored=db.object(jdbc.queryForObject("SELECT recipient_json FROM oa_business_reminder_config WHERE tenant_id=1 AND event_key='deliveryProjectLaunch'",String.class));
        assertFalse(stored.containsKey("roleIds"));assertFalse(stored.containsKey("message"));assertFalse(reminders.options().containsKey("roles"));
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",stranger,manager);long project=create();
        assertEquals(1,reminders(project,"todo"));assertEquals(1,notices(creator));assertEquals(0,notices(stranger));
    }
    @Test void migrationCleansAllEditableSourcesWithoutResendingOrChangingRunningSnapshots()throws Exception{
        long project=create();var legacy=notice(List.of("managerUserId"),List.of(creator),List.of(manager));legacy.put("message","旧版补充说明");nodeNotice(legacy);login(manager);var task=submit(project);
        long request=((Number)task.get("requestId")).longValue();String frozen=jdbc.queryForObject("SELECT payload_json FROM oa_workflow_request WHERE id=?",String.class,request);
        String process=jdbc.queryForObject("SELECT process_data FROM oa_process_design WHERE id='launch-design'",String.class);
        jdbc.update("INSERT INTO oa_workflow_catalog(id,tenant_id,module_id,flow_name,draft_data,draft_approval_enabled,revision,approval_enabled) VALUES('launch-design',1,341802,'旧通知配置',?,1,0,1)",process);
        long draft=db.insert("INSERT INTO biz_record(tenant_id,module,business_key,payload_json) VALUES(1,'lowcode:button-flow-draft','cleanup-test',?)",jsonString(Map.of("processData",db.object(process),"approvalEnabled",false)));
        long form=db.insert("INSERT INTO oa_form_definition(tenant_id,form_key,flow_name,process_data) VALUES(1,'cleanup-test-form','旧通知表单',?)",process);
        jdbc.update("UPDATE oa_business_reminder_config SET recipient_json=? WHERE tenant_id=1 AND event_key='deliveryProjectLaunch'",jsonString(legacy));
        int before=jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo",Integer.class);jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key=?",BusinessReminderSimplificationMigration.KEY);
        simplification.run(null);simplification.run(null);
        assertEquals(frozen,jdbc.queryForObject("SELECT payload_json FROM oa_workflow_request WHERE id=?",String.class,request));assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo",Integer.class));
        for(String converted:List.of(
            jdbc.queryForObject("SELECT process_data FROM oa_process_design WHERE id='launch-design'",String.class),
            jdbc.queryForObject("SELECT draft_data FROM oa_workflow_catalog WHERE id='launch-design'",String.class),
            jdbc.queryForObject("SELECT payload_json FROM biz_record WHERE id=?",String.class,draft),
            jdbc.queryForObject("SELECT process_data FROM oa_form_definition WHERE id=?",String.class,form))){
            assertTrue(converted.contains("\"roleIds\":["+manager+"]"));
            assertTrue(converted.contains("\"userIds\":["+creator+"]"));
            assertFalse(converted.contains("旧版补充说明"));
        }
        String event=jdbc.queryForObject("SELECT recipient_json FROM oa_business_reminder_config WHERE tenant_id=1 AND event_key='deliveryProjectLaunch'",String.class);
        assertFalse(event.contains("roleIds"));assertFalse(event.contains("旧版补充说明"));
        assertTrue(event.contains(String.valueOf(creator)));assertTrue(event.contains(String.valueOf(manager)));
        assertEquals(1,jdbc.queryForObject("SELECT revision FROM oa_workflow_catalog WHERE id='launch-design'",Integer.class));
        login(reviewer);decide(task,true);assertEquals(1,notices(manager));assertEquals(1,notices(creator));
    }
    String jsonString(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new RuntimeException(e);}}
}
