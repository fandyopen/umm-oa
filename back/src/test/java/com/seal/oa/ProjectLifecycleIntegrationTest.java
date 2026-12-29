package com.seal.oa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.delivery.*;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.workflow.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.time.YearMonth;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:project_lifecycle;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@Transactional
class ProjectLifecycleIntegrationTest {
    @Autowired JdbcTemplate jdbc;@Autowired ObjectMapper json;@Autowired RecruitmentService db;
    @Autowired DeliveryProjectService projects;@Autowired ProjectSpaceService space;@Autowired ProjectRecordLifecycleService records;
    @Autowired ProjectMonthlyService monthly;@Autowired WorkflowActionService actions;
    @Autowired com.seal.oa.lowcode.ModuleFlowBindingService bindings;@Autowired com.seal.oa.lowcode.LowCodeWorkflowService engine;
    long customer,contract,project;final long creator=96801,manager=96802,stranger=96803;
    String period=YearMonth.now().toString();
    @BeforeEach void setup()throws Exception{
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(96801,'生命周期测试','lifecycle_test','5')");
        for(long user:List.of(creator,manager,stranger)){
            jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag) VALUES(?,1,330,?,?,'unused','0','0')",user,"life"+user,"成员"+user);
            jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,96801)",user);
        }
        for(long module:List.of(341802L,341807L))jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(96801,?)",module);
        // The merged project overview separates project viewing from department statistics.
        for(String action:List.of("access","view_projects","add","edit","remove","monthly_manage","month_complete","status"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(96801,341802,?)",action);
        for(String action:List.of("access","add","edit","remove","cancel","submit"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(96801,341807,?)",action);
        customer=db.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('生命周期客户',?,'0','0')",creator);
        contract=db.insert("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,status,effective_version,billing_mode,start_date,end_date,terms_json) VALUES(?,?,'生命周期合同','full_risk_transfer','active',1,'monthly','2020-01-01','2035-12-31','[]')",customer,"LIFE-"+UUID.randomUUID());
        var config=Map.of("recruitmentRequired",false,"payrollService",true,"socialInsuranceService",true);
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',1,1)",contract,json.writeValueAsString(Map.of("billingMode","monthly","serviceType","full_risk_transfer","serviceConfig",config,"startDate","2020-01-01","endDate","2035-12-31")));
        project=db.insert("INSERT INTO oa_delivery_project(customer_id,contract_id,name,code,service_type,manager_user_id,target_date,status,create_by) VALUES(?,?,'生命周期项目',?,'full_risk_transfer',?,'2035-12-31','active',?)",customer,contract,"LIFE-P-"+UUID.randomUUID(),manager,creator);jdbc.update("UPDATE oa_delivery_project SET handler_user_id=? WHERE id=?",creator,project);login(creator);
    }
    @Autowired com.seal.oa.system.ProjectDeletionService projectDeletion;
    @Autowired com.seal.oa.system.BusinessCleanupService cleanup;

    @Test void handoverTreeIncludesOnlyAdoptedProjectsAcrossVersionsAndCanBeRestored(){
        long sheet=((Number)handover().get("id")).longValue();
        long unrelated=((Number)handover().get("id")).longValue();
        jdbc.update("UPDATE oa_project_handover SET status='approved' WHERE id=?",sheet);
        long next=db.insert("INSERT INTO oa_project_handover(tenant_id,contract_id,title,version_no,data_json,status,create_by,source_id,source_version_no) VALUES(1,?,'交接第二版',0,'{}','approved',?,?,2)",contract,creator,sheet);
        long second=db.insert("INSERT INTO oa_delivery_project(customer_id,contract_id,name,code,target_date,status,create_by) VALUES(?,?,'另一个关联项目',?,'2030-12-31','active',1)",customer,contract,UUID.randomUUID().toString());
        long other=db.insert("INSERT INTO oa_delivery_project(customer_id,contract_id,name,code,target_date,status,create_by) VALUES(?,?,'同合同独立项目',?,'2030-12-31','active',1)",customer,contract,UUID.randomUUID().toString());
        for(long id:List.of(project,second))jdbc.update("INSERT INTO oa_project_handover_link(project_id,tenant_id,handover_id,handover_source_id,version_no,snapshot_json) VALUES(?,1,?,?,?,'{}')",id,id==project?sheet:next,sheet,id==project?1:2);
        long request=db.insert("INSERT INTO oa_workflow_request(tenant_id,module_id,action_code,handler_key,config_json,title,payload_json,status,create_by) VALUES(1,341807,'submit','delivery.handover.review','{}','交接审核',?,'approved','test')",db.json(Map.of("handoverId",sheet)));
        long todo=db.insert("INSERT INTO oa_todo(tenant_id,user_id,title,business_type,business_id,task_id,status) VALUES(1,?,'交接提醒','workflowNotice',?,'notice-test','todo')",manager,request);
        assertEquals(403,assertThrows(ApiException.class,()->projectDeletion.preview(next,true)).code());
        login(1);
        var preview=projectDeletion.preview(next,true);
        assertEquals(2,preview.get("versions"));
        assertEquals(2,((List<?>)preview.get("projects")).size());
        var body=new LinkedHashMap<String,Object>(Map.of("mode","soft","signature",preview.get("signature"),"code","wrong"));
        assertEquals(400,assertThrows(ApiException.class,()->projectDeletion.execute(next,body,true)).code());
        body.put("code",preview.get("code"));
        long bill=createStatement(project,"linked-project");
        assertEquals(409,assertThrows(ApiException.class,()->projectDeletion.execute(next,body,true)).code());
        body.put("signature",projectDeletion.preview(next,true).get("signature"));
        login(creator);
        assertEquals(403,assertThrows(ApiException.class,()->projectDeletion.execute(next,body,true)).code());
        login(1);
        projectDeletion.execute(next,body,true);
        assertEquals(0,countId("oa_project_handover",sheet));
        assertEquals(0,countId("oa_delivery_project",second));
        assertEquals(0,countId("oa_todo",todo));
        assertEquals(0,countId("oa_crm_contract_monthly_settlement",bill));
        assertEquals(1,countId("oa_delivery_project",other));
        String op=jdbc.queryForObject("SELECT id FROM sys_business_cleanup_history WHERE page_key='handover-tree'",String.class);
        cleanup.restore(op);
        assertEquals(1,countId("oa_project_handover",sheet));
        assertEquals(1,countId("oa_todo",todo));
        assertEquals(1,countId("oa_delivery_project",second));
        body.put("mode","physical");
        body.put("signature",projectDeletion.preview(next,true).get("signature"));
        projectDeletion.execute(next,body,true);
        assertEquals(0,countId("oa_project_handover",sheet));
        assertEquals(0,countId("oa_project_handover",next));
        assertEquals(0,countId("oa_delivery_project",project));
        assertEquals(0,countId("oa_delivery_project",second));
        assertEquals(0,countId("oa_workflow_request",request));
        assertEquals(1,countId("oa_delivery_project",other));
        assertEquals(1,countId("oa_project_handover",unrelated));
        assertEquals(1,countId("oa_crm_contract",contract));
        assertEquals(1,countId("oa_merchant",customer));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE user_id=?",Integer.class,manager));
    }
    @Test void standaloneHandoverCanBeHiddenAndRestoredWithoutAnyProjects(){
        long id=((Number)handover().get("id")).longValue();
        login(1);
        var body=new LinkedHashMap<>(projectDeletion.preview(id,true));
        assertEquals(List.of(),body.get("projects"));
        body.put("mode","soft");
        projectDeletion.execute(id,body,true);
        assertEquals(0,countId("oa_project_handover",id));
        cleanup.restore(jdbc.queryForObject("SELECT id FROM sys_business_cleanup_history WHERE page_key='handover-tree'",String.class));
        assertEquals(1,countId("oa_project_handover",id));
    }

    int countId(String table,long id){
        return jdbc.queryForObject("SELECT COUNT(*) FROM "+table+" WHERE id=?",Integer.class,id);
    }
    Map<String,Object> deletion(String mode){
        var preview=projectDeletion.preview(project);
        return Map.of("mode",mode,"signature",preview.get("signature"),"code",preview.get("code"));
    }
    long createStatement(long id,String term){
        return db.insert("INSERT INTO oa_crm_contract_monthly_settlement(contract_id,project_id,term_key,service_month,amount,due_date) VALUES(?,?,?,'2026-01',1200,'2026-02-28')",contract,id,term);
    }
    @Test void superAdminSoftDeletesAndRestoresEvenAnIsolatedActiveProject(){
        assertEquals(403,assertThrows(ApiException.class,()->projectDeletion.preview(project)).code());
        login(1);
        var body=deletion("soft");
        login(stranger);
        assertEquals(403,assertThrows(ApiException.class,()->projectDeletion.execute(project,body)).code());
        login(1);
        long batch=wageBatch("approved");
        assertEquals(409,assertThrows(ApiException.class,()->projectDeletion.execute(project,body)).code());
        projectDeletion.execute(project,deletion("soft"));
        assertEquals(0,countId("oa_delivery_project",project));
        assertEquals(0,countId("oa_hr_payroll",batch));
        assertEquals(1,countId("oa_crm_contract",contract));
        var history=jdbc.queryForMap("SELECT id,backup_name FROM sys_business_cleanup_history WHERE page_key='project-tree'");
        assertNull(history.get("backup_name"));
        cleanup.restore(history.get("id").toString());
        assertEquals(1,countId("oa_delivery_project",project));
        assertEquals(1,countId("oa_hr_payroll",batch));
        assertEquals("approved",state("oa_hr_payroll",batch));
        assertThrows(ApiException.class,()->cleanup.restore(history.get("id").toString()));
    }
    @Test void physicalProjectDeletionIncludesPaidPayrollAndInvoiceButPreservesSiblingAndSource(){
        var adopted=handover();
        long handoverId=((Number)adopted.get("id")).longValue();
        jdbc.update("UPDATE oa_project_handover SET status='approved' WHERE id=?",handoverId);
        login(1);
        long sibling=db.insert("INSERT INTO oa_delivery_project(customer_id,contract_id,name,code,target_date,status,create_by) VALUES(?,?,'另一个项目',?,'2030-12-31','active',1)",customer,contract,UUID.randomUUID().toString());
        for(long id:List.of(project,sibling))jdbc.update("INSERT INTO oa_project_handover_link(project_id,tenant_id,handover_id,handover_source_id,version_no,snapshot_json) VALUES(?,1,?,?,1,'{}')",id,handoverId,handoverId);
        long batch=wageBatch("approved");
        long item=jdbc.queryForObject("SELECT id FROM oa_hr_payroll_item WHERE payroll_id=?",Long.class,batch);
        long payment=db.insert("INSERT INTO oa_hr_payment(item_id,request_token,amount,payment_date,status,reference_no,operator_id) VALUES(?,? ,1000,'2026-01-28','paid','paid-test',1)",item,UUID.randomUUID().toString());
        long statement=createStatement(project,"delete-this");
        long other=createStatement(sibling,"keep-this");
        long receipt=db.insert("INSERT INTO oa_crm_contract_receipt(contract_id,term_key,amount,receipt_date) VALUES(?,'delete-this',1200,'2026-02-28')",contract);
        long invoice=db.insert("INSERT INTO oa_finance_record(customer_id,contract_id,term_key,record_type,amount,status,create_token) VALUES(?,?,'delete-this','invoice',1200,'confirmed',?)",customer,contract,UUID.randomUUID().toString());
        var wrong=new LinkedHashMap<>(deletion("physical"));wrong.put("code","wrong");
        assertThrows(ApiException.class,()->projectDeletion.execute(project,wrong));
        projectDeletion.execute(project,deletion("soft"));
        projectDeletion.execute(project,deletion("physical"));
        com.seal.oa.system.BusinessCleanupScope.raw(()->{
            for(var entry:Map.of("oa_delivery_project",project,"oa_hr_payroll",batch,"oa_hr_payroll_item",item,"oa_hr_payment",payment,
                    "oa_crm_contract_receipt",receipt,"oa_finance_record",invoice,"oa_crm_contract_monthly_settlement",statement).entrySet())
                assertEquals(0,countId(entry.getKey(),entry.getValue()),entry.getKey());
            return null;
        });
        assertEquals(1,countId("oa_project_handover",handoverId));
        assertEquals(1,countId("oa_delivery_project",sibling));
        assertEquals(1,countId("oa_crm_contract_monthly_settlement",other));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover_link WHERE project_id=?",Integer.class,sibling));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_business_cleanup_history WHERE page_key='project-tree' AND backup_name IS NOT NULL",Integer.class));
    }
    long attribution(String term){
        return db.insert("INSERT INTO oa_commission_attribution(tenant_id,customer_id,contract_id,term_key,rule_id,rule_json,participants_json,business_kind,basis_date,reason,create_by) VALUES(1,?,?,?,0,'{}','[]','service','2026-01-01','',1)",customer,contract,term);
    }
    @Test void sharedReceiptAndPayrollKeepOtherSourcesAcrossRestoreAndPurge(){
        login(1);
        createStatement(project,"primary");
        long own=attribution("primary"),other=attribution("secondary");
        long receipt=db.insert("INSERT INTO oa_crm_contract_receipt(contract_id,term_key,amount,receipt_date) VALUES(?,'primary',400,'2026-01-01')",contract);
        for(long id:List.of(own,other))jdbc.update("INSERT INTO oa_commission_allocation(tenant_id,receipt_id,attribution_id,amount,allocation_date) VALUES(1,?,?,200,'2026-01-01')",receipt,id);
        long payroll=db.insert("INSERT INTO oa_hr_payroll(period,batch_type,rules_json,status,create_by) VALUES('2026-01','regular','{}','approved',1)");
        long item=db.insert("INSERT INTO oa_hr_payroll_item(payroll_id,user_id,snapshot_json,base_amount,allowance,commission,gross_amount,net_amount) VALUES(?,?,'{}',1000,0,300,1300,1300)",payroll,manager);
        long batch=db.insert("INSERT INTO oa_commission_batch(tenant_id,period,cutoff_date,signature,reason,create_by,scope_json,payroll_id) VALUES(1,'2026-01','2026-01-31','s','',1,?,?)","["+own+","+other+"]",payroll);
        for(long id:List.of(own,other))jdbc.update("INSERT INTO oa_commission_line(batch_id,attribution_id,user_id,side,amount,snapshot_json,payroll_item_id) VALUES(?,?,?,'pm',?,'{}',?)",batch,id,manager,id==own?100:200,item);
        projectDeletion.execute(project,deletion("soft"));
        assertEquals(1200,jdbc.queryForObject("SELECT net_amount FROM oa_hr_payroll_item WHERE id=?",Integer.class,item));
        assertEquals(1,countId("oa_crm_contract_receipt",receipt));
        String history=jdbc.queryForObject("SELECT id FROM sys_business_cleanup_history WHERE page_key='project-tree'",String.class);
        cleanup.restore(history);
        assertEquals(1300,jdbc.queryForObject("SELECT net_amount FROM oa_hr_payroll_item WHERE id=?",Integer.class,item));
        projectDeletion.execute(project,deletion("soft"));
        projectDeletion.execute(project,deletion("physical"));
        assertEquals(1200,jdbc.queryForObject("SELECT net_amount FROM oa_hr_payroll_item WHERE id=?",Integer.class,item));
        assertEquals("["+other+"]",jdbc.queryForObject("SELECT scope_json FROM oa_commission_batch WHERE id=?",String.class,batch));
        assertEquals(1,countId("oa_crm_contract_receipt",receipt));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_allocation WHERE receipt_id=?",Integer.class,receipt));
    }
    @Test void onlyCreatedJobsFollowProjectAndOnlyItsApprovalTasksDisappear(){
        login(1);
        var jobs=new ArrayList<Long>();
        for(int index=0;index<2;index++){
            long job=db.insert("INSERT INTO oa_recruit_job(customer_id,contract_id,owner_user_id,title,code,create_by) VALUES(?,?,?,'JD',?,1)",customer,contract,manager,UUID.randomUUID().toString());
            jdbc.update("INSERT INTO oa_delivery_project_job(project_id,job_id) VALUES(?,?)",project,job);
            jobs.add(job);
        }
        jdbc.update("INSERT INTO oa_recruit_event(entity_type,entity_id,event_type,content,payload_json,operator_id) VALUES('job',?,'project_link','创建',?,1)",jobs.get(0),db.json(Map.of("projectId",project)));
        long request=db.insert("INSERT INTO oa_workflow_request(module_id,action_code,title,payload_json,process_instance_id) VALUES(341802,'launch_submit','审批',?,'delete-test')",db.json(Map.of("projectId",project)));
        jdbc.update("INSERT INTO oa_process_instance(id,business_type,business_id) VALUES('delete-test','workflowAction',?)",request);
        jdbc.update("INSERT INTO oa_process_task(id,instance_id) VALUES('delete-task','delete-test')");
        jdbc.update("INSERT INTO oa_approval_decision(task_id,tenant_id,instance_id,operator_id,decision) VALUES('delete-task',1,'delete-test',1,'approve')");
        jdbc.update("INSERT INTO oa_workflow_action_submission(user_id,submission_key,fingerprint,response_json) VALUES(1,'delete-project','test',?)",db.json(Map.of("requestId",request)));
        long todo=db.insert("INSERT INTO oa_todo(user_id,title,business_type,business_id,process_instance_id) VALUES(1,'审批','workflowAction',?,'delete-test')",request);
        long unrelated=db.insert("INSERT INTO oa_todo(user_id,title,business_type,business_id) VALUES(1,'合同','crmContractApproval',?)",request);
        projectDeletion.execute(project,deletion("soft"));
        assertEquals(0,countId("oa_todo",todo));
        assertEquals(1,countId("oa_todo",unrelated));
        assertEquals(0,countId("oa_recruit_job",jobs.get(0)));
        assertEquals(1,countId("oa_recruit_job",jobs.get(1)));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_approval_decision WHERE task_id='delete-task'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_workflow_action_submission WHERE submission_key='delete-project'",Integer.class));
        projectDeletion.execute(project,deletion("physical"));
        assertEquals(1,countId("oa_recruit_job",jobs.get(1)));
    }
    void login(long id){AuthContext.set(new AuthContext.CurrentUser(id,id==1?"13610316814":"life"+id));}
    @AfterEach void clear(){AuthContext.clear();}
    Map<String,Object> draft(){return projects.saveDraft(new LinkedHashMap<>(Map.of("name","尚未提交项目","contractId",contract,"serviceType","full_risk_transfer","targetDate","2035-12-31")));}
    Map<String,Object> handover(){return space.saveStandaloneHandover(contract,Map.of("title","尚未提交交接单","data",Map.of("serviceType","full_risk_transfer")));}
    Map<String,Object> saveMonth(boolean social){return monthly.save(project,Map.of("serviceMonth",period,"checks",Map.of("socialInsuranceService",social)));}
    Map<String,Object> completeMonth(Map<String,Object> row){return actions.execute(new LinkedHashMap<>(Map.of("moduleId",341802,"actionCode","month_complete","payload",new LinkedHashMap<>(Map.of("projectId",project,"fulfillmentId",row.get("id"),"revision",row.get("revision"))),"submissionKey",UUID.randomUUID().toString())));}
    String state(String table,long id){return jdbc.queryForObject("SELECT status FROM "+table+" WHERE id=?",String.class,id);}
    void reviewFlow(String action)throws Exception{
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(96802,'月度确认人','lifecycle_reviewer','5')");jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,96802)",manager);
        var definition=Map.of("nodes",List.of(Map.of("id","start","type","start"),Map.of("id","review","type","approval","name","核对确认","approver","lifecycle_reviewer"),Map.of("id","end","type","end")),"edges",List.of(Map.of("source","start","target","review"),Map.of("source","review","target","end")));
        String design="lifecycle-flow-"+action;jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES(?,1,1,341802,'项目确认',?,'published')",design,json.writeValueAsString(definition));
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code=?",action);bindings.saveBinding(1,341802,action,design,true,"test");
    }
    @Test void mainLifetimeDoesNotReuseRecruitmentStages(){
        for(String state:List.of("unassigned","pending","active","guarantee"))assertEquals("active",ProjectStatus.lifecycle(Map.of("status",state)));
        assertEquals("draft",ProjectStatus.lifecycle(Map.of("status","draft")));assertEquals("effective",ProjectStatus.handover("approved"));assertEquals("effective",ProjectStatus.handover("confirmed"));
    }
    @Test void draftHasNoWorkflowOrBusinessEffectsAndIsSeparatelyFiltered(){
        var row=draft();long id=((Number)row.get("id")).longValue();assertEquals("draft",row.get("lifecycleStatus"));assertNull(row.get("workflowRequestId"));assertEquals(true,row.get("canEditDraft"));
        assertTrue(projects.projects(Map.of("status","active")).stream().noneMatch(p->p.get("id").equals(id)));
        assertTrue(projects.projects(Map.of("status","draft")).stream().anyMatch(p->p.get("id").equals(id)));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_event WHERE project_id=?",Integer.class,id));
    }
    @Test void creatorCanPhysicallyDeleteIndependentDraft(){var row=draft();long id=((Number)row.get("id")).longValue();var plan=records.preview(false,id);assertEquals("physical",plan.get("mode"));records.remove(false,id,plan);assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE id=?",Integer.class,id));}
    @Test void identityAndDeletePermissionAreBothRequired(){var row=draft();long id=((Number)row.get("id")).longValue();login(stranger);assertEquals(403,assertThrows(ApiException.class,()->records.preview(false,id)).code());login(creator);jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=96801 AND module_id=341802 AND action_code='remove'");assertEquals(403,assertThrows(ApiException.class,()->records.preview(false,id)).code());}
    @Test void activeProjectCannotBeDeletedEvenByAdministrator(){login(1);assertEquals(403,assertThrows(ApiException.class,()->records.preview(false,project)).code());}
    @Test void independentCancelledProjectCanBePhysicallyDeleted(){jdbc.update("UPDATE oa_delivery_project SET status='cancelled' WHERE id=?",project);var plan=records.preview(false,project);assertEquals("physical",plan.get("mode"));records.remove(false,project,plan);assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE id=?",Integer.class,project));}
    @Test void cancelledProjectWithBusinessRecordsIsHiddenAndRetainsHistory(){
        jdbc.update("INSERT INTO oa_project_space_file(project_id,file_name,file_url,create_by) VALUES(?,'业务资料','/profile/a.txt',?)",project,creator);jdbc.update("UPDATE oa_delivery_project SET status='cancelled' WHERE id=?",project);
        var plan=records.preview(false,project);assertEquals("logical",plan.get("mode"));records.remove(false,project,plan);
        assertEquals(1,jdbc.queryForObject("SELECT deleted FROM oa_delivery_project WHERE id=?",Integer.class,project));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_space_file WHERE project_id=?",Integer.class,project));assertTrue(projects.projects(Map.of("status","all")).isEmpty());assertThrows(ApiException.class,()->projects.detail(project));
    }
    @Test void deletionRequiresFreshRevisionAndConfirmedMode(){var row=draft();long id=((Number)row.get("id")).longValue();var plan=records.preview(false,id);var wrong=new LinkedHashMap<>(plan);wrong.put("mode","logical");assertThrows(ApiException.class,()->records.remove(false,id,wrong));jdbc.update("UPDATE oa_delivery_project SET revision=revision+1 WHERE id=?",id);assertThrows(ApiException.class,()->records.remove(false,id,plan));}
    @Test void creatorCanDeleteUnsubmittedHandover(){var row=handover();long id=((Number)row.get("id")).longValue();var plan=records.preview(true,id);assertEquals("physical",plan.get("mode"));records.remove(true,id,plan);assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover WHERE id=?",Integer.class,id));}
    @Test void cancelledHandoverWithSubmissionHistoryIsArchived(){var row=handover();long id=((Number)row.get("id")).longValue();jdbc.update("UPDATE oa_project_handover SET status='rejected',submit_time=CURRENT_TIMESTAMP WHERE id=?",id);records.cancelHandover(id,Map.of("revision",0));var plan=records.preview(true,id);assertEquals("logical",plan.get("mode"));records.remove(true,id,plan);assertTrue(space.handoverManagementList(Map.of("projectStatus","all")).isEmpty());}
    @Test void adoptedHandoverCannotBeCancelledOrDeletedAndDeletingProjectPreservesSource(){
        var row=handover();long id=((Number)row.get("id")).longValue();jdbc.update("UPDATE oa_project_handover SET status='approved' WHERE id=?",id);login(1);space.associateSubmittedHandover(project,id,contract,manager);
        jdbc.update("UPDATE oa_delivery_project SET status='cancelled' WHERE id=?",project);var plan=records.preview(false,project);assertEquals("logical",plan.get("mode"));records.remove(false,project,plan);assertEquals("approved",state("oa_project_handover",id));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover_link WHERE handover_id=?",Integer.class,id));
        jdbc.update("UPDATE oa_project_handover SET status='draft' WHERE id=?",id);assertEquals(409,assertThrows(ApiException.class,()->records.preview(true,id)).code());assertEquals(409,assertThrows(ApiException.class,()->records.cancelHandover(id,Map.of("revision",0))).code());
    }
    @Test void handoverMainStatusAndProjectFilterAreIndependent(){
        var row=handover();long id=((Number)row.get("id")).longValue();jdbc.update("UPDATE oa_project_handover SET status='approved' WHERE id=?",id);login(1);space.associateSubmittedHandover(project,id,contract,manager);
        jdbc.update("UPDATE oa_delivery_project SET status='paused' WHERE id=?",project);assertTrue(space.handoverManagementList().isEmpty());assertEquals(1,space.handoverManagementList(Map.of("projectStatus","paused","status","effective")).size());assertTrue(space.handoverManagementList(Map.of("projectStatus","paused","status","draft")).isEmpty());
    }
    @Test void monthlyCompletionDoesNotConcludeProjectOrCreateFinancialDocuments(){
        var row=saveMonth(true);completeMonth(row);assertEquals("completed",state("oa_project_monthly_fulfillment",((Number)row.get("id")).longValue()));assertEquals("active",state("oa_delivery_project",project));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract_monthly_settlement WHERE project_id=?",Integer.class,project));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_payroll_source WHERE project_id=?",Integer.class,project));
    }
    @Test void incompleteMonthlyServiceBlocksConfirmationAndCanBeAdjusted(){var row=saveMonth(false);assertEquals(409,assertThrows(ApiException.class,()->completeMonth(row)).code());var edited=monthly.save(project,Map.of("id",row.get("id"),"revision",row.get("revision"),"serviceMonth",period,"checks",Map.of("socialInsuranceService",true)));completeMonth(edited);}
    @Test void sameMonthCannotBeDuplicatedOrCompletedTwice(){var row=saveMonth(true);assertThrows(ApiException.class,()->saveMonth(true));completeMonth(row);assertThrows(ApiException.class,()->completeMonth(row));assertThrows(ApiException.class,()->monthly.save(project,Map.of("id",row.get("id"),"revision",1,"serviceMonth",period,"checks",Map.of())));}
    @Test void futureMonthAndNonMonthlyProjectsAreRejected(){assertThrows(ApiException.class,()->monthly.save(project,Map.of("serviceMonth",YearMonth.now().plusMonths(1).toString())));jdbc.update("UPDATE oa_crm_contract SET billing_mode='fixed' WHERE id=?",contract);assertThrows(ApiException.class,()->saveMonth(true));}
    @Test void monthlyCompletionRequiresPreparedWagesButNotHrApprovalOrPayment(){
        jdbc.update("INSERT INTO oa_project_employee(project_id,user_id,position_name,start_date,create_by) VALUES(?,?,'测试岗位','2020-01-01',?)",project,manager,creator);
        var row=saveMonth(true);assertThrows(ApiException.class,()->completeMonth(row));
        jdbc.update("INSERT INTO oa_project_payroll_source(project_id,service_month,details_json,status,create_by) VALUES(?,? ,?,'draft',?)",project,period,db.json(Map.of("rows",List.of(Map.of("userId",manager,"grossPay",1000)))),creator);
        completeMonth(row);assertEquals("completed",state("oa_project_monthly_fulfillment",((Number)row.get("id")).longValue()));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract_monthly_settlement WHERE project_id=?",Integer.class,project));
    }
    long wageBatch(String status){
        long batch=db.insert("INSERT INTO oa_hr_payroll(period,batch_type,rules_json,status,create_by) VALUES(?,'project','{}',?,?)",period,status,creator);
        jdbc.update("INSERT INTO oa_project_payroll_source(project_id,service_month,details_json,status,payroll_id,create_by) VALUES(?,?,'{}','generated',?,?)",project,period,batch,creator);
        jdbc.update("INSERT INTO oa_hr_payroll_item(payroll_id,user_id,snapshot_json,base_amount,allowance,gross_amount,net_amount) VALUES(?,?,'{}',1000,0,1000,1000)",batch,manager);return batch;
    }
    @Test void monthlyPrecheckOnlyBlocksProjectServiceItemsAndNotDraftPayroll(){
        long batch=wageBatch("draft");var row=saveMonth(false);long id=((Number)row.get("id")).longValue();
        var check=monthly.completionCheck(project,id);assertEquals(false,check.get("ready"));assertEquals(1,((List<?>)check.get("missing")).size());
        String detail=String.valueOf(check.get("missing"));assertTrue(detail.contains("代缴社保"));assertFalse(detail.contains("工资审批"));assertFalse(detail.contains("1000"));
        var error=assertThrows(ApiException.class,()->completeMonth(row));assertTrue(error.getMessage().contains("代缴社保"));assertFalse(error.getMessage().contains("工资审批"));assertEquals("pending",state("oa_project_monthly_fulfillment",id));
    }
    @Test void payrollProcessingStatusesNeverBlockPreparedMonthlyFulfillment(){
        long batch=wageBatch("draft");var row=saveMonth(true);long id=((Number)row.get("id")).longValue();
        for(String status:List.of("draft","approving","approved","rejected")){
            jdbc.update("UPDATE oa_hr_payroll SET status=? WHERE id=?",status,batch);
            assertEquals(true,monthly.completionCheck(project,id).get("ready"),status);
        }
        completeMonth(row);assertEquals("completed",state("oa_project_monthly_fulfillment",id));
    }
    @Test void onlyAuthorizedProjectParticipantsCanRecordMonthlyService(){login(stranger);assertThrows(ApiException.class,()->saveMonth(true));login(manager);assertNotNull(saveMonth(true).get("id"));}
    @Test void monthlyRowsAreScopedToProjectAndCannotBeRecordedAfterConclusion(){var row=saveMonth(true);jdbc.update("UPDATE oa_delivery_project SET status='completed' WHERE id=?",project);assertThrows(ApiException.class,()->completeMonth(row));assertThrows(ApiException.class,()->monthly.save(project,Map.of("serviceMonth",YearMonth.now().minusMonths(1).toString())));}
    @Test void projectConclusionChecksOutstandingMonthlyWork(){saveMonth(false);login(1);var b=new LinkedHashMap<String,Object>();b.put("projectId",project);b.put("revision",0);b.put("status","completed");var c=new WorkflowActionContext(0,341802,"status","delivery.project.status",Map.of(),b,1L,"admin");assertTrue(assertThrows(ApiException.class,()->projects.validate(c)).getMessage().contains("月度履约"));}
    @Test void draftSubmissionUsesConfiguredCreationApprovalAndKeepsTheSameProjectId()throws Exception{
        var draft=draft();long id=((Number)draft.get("id")).longValue();reviewFlow("add");
        var payload=new LinkedHashMap<String,Object>(Map.of("name","草稿提交审批","contractId",contract,"managerUserId",manager,"targetDate","2035-12-31","serviceType","full_risk_transfer","draftProjectId",id,"revision",draft.get("revision")));
        var started=actions.execute(new LinkedHashMap<>(Map.of("moduleId",341802,"actionCode","add","payload",payload,"submissionKey",UUID.randomUUID().toString())));
        assertEquals("pendingApproval",started.get("status"));assertEquals("draft",state("oa_delivery_project",id));assertThrows(ApiException.class,()->records.preview(false,id));
        login(manager);engine.complete(Map.of("taskId",started.get("taskId"),"instanceId",started.get("instanceId"),"variables",Map.of("pass",true)),manager);
        assertEquals("active",state("oa_delivery_project",id));assertEquals("草稿提交审批",jdbc.queryForObject("SELECT name FROM oa_delivery_project WHERE id=?",String.class,id));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?",Integer.class,contract));
    }
    @Test void monthlyConfirmationCanBeReviewedAndReturnedByTheConfiguredApprover()throws Exception{
        reviewFlow("month_complete");var row=saveMonth(true);var started=completeMonth(row);long id=((Number)row.get("id")).longValue();
        assertEquals("pendingApproval",started.get("status"));assertEquals("approving",state("oa_project_monthly_fulfillment",id));assertEquals(false,monthly.task(project,id).get("canApprove"));
        login(manager);assertEquals(true,monthly.task(project,id).get("canApprove"));engine.complete(Map.of("taskId",started.get("taskId"),"instanceId",started.get("instanceId"),"variables",Map.of("pass",false,"comment","请核对服务办理")),manager);
        assertEquals("rejected",state("oa_project_monthly_fulfillment",id));assertEquals("active",state("oa_delivery_project",project));
        login(creator);var refreshed=((List<Map<String,Object>>)monthly.view(project).get("rows")).get(0);var resubmitted=completeMonth(refreshed);login(manager);engine.complete(Map.of("taskId",resubmitted.get("taskId"),"instanceId",resubmitted.get("instanceId"),"variables",Map.of("pass",true)),manager);assertEquals("completed",state("oa_project_monthly_fulfillment",id));assertEquals("active",state("oa_delivery_project",project));
    }
}
