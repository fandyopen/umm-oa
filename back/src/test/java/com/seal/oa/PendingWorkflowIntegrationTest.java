package com.seal.oa;

import com.seal.oa.auth.*;
import com.seal.oa.common.ApiResult;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.workflow.PendingWorkflowService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:pending_workflow;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@AutoConfigureMockMvc @Transactional
class PendingWorkflowIntegrationTest {
    @Autowired PendingWorkflowService pending;
    @Autowired RecruitmentService db;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    final long first=996501,second=996502,direct=996503,viewer=996504;
    @BeforeEach void setup(){
        AuthContext.set(new AuthContext.CurrentUser(1L,"13610316814"));
        for(long user:List.of(first,second,direct,viewer))db.jdbc().update("INSERT INTO sys_user(user_id,tenant_id,user_name,nick_name,password,dept_id,status,del_flag) VALUES(?,1,?,?,'x',?,'0','0')",user,"pending-"+user,"办理人员"+user,user==direct?null:user==first?330:335);
    }
    @AfterEach void clear(){AuthContext.clear();}
    long request(){return db.insert("INSERT INTO oa_workflow_request(tenant_id,module_id,action_code,handler_key,title,payload_json,status) VALUES(1,341201,'submit','crm.contract.submit','合同审批','{}','running')");}
    String instance(long request){String id=UUID.randomUUID().toString();db.jdbc().update("INSERT INTO oa_process_instance(id,tenant_id,business_type,business_id,status,starter_id) VALUES(?,1,'workflowAction',?,'running',1)",id,request);db.jdbc().update("UPDATE oa_workflow_request SET process_instance_id=? WHERE id=?",id,request);return id;}
    String task(String instance,long user,String kind,String state){String id=UUID.randomUUID().toString();db.jdbc().update("INSERT INTO oa_process_task(id,instance_id,task_name,assignee_id,assignee_name,task_kind,status) VALUES(?,?,'当前节点',?,'任务快照姓名',?,?)",id,instance,user,kind,state);return id;}
    Map<String,Object> row(long id,String status){return new LinkedHashMap<>(Map.of("id",id,"status",status));}
    List<Map<String,Object>> summaries(Map<String,Object> row){return db.array(row.get("pendingWorkflows")).stream().map(db::object).toList();}
    List<Map<String,Object>> people(Map<String,Object> row){return db.array(summaries(row).get(0).get("people")).stream().map(db::object).toList();}
    void enrich(Map<String,Object> row,String kind){pending.enrich(ApiResult.ok(row),kind);}
    long contract(long owner,long request){long customer=db.insert("INSERT INTO oa_merchant(tenant_id,name,owner_user_id,status,public_pool) VALUES(1,'审批展示客户',?,'0','0')",owner);long id=db.insert("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,amount,start_date,end_date,status,version_no,submit_user_id,approval_user_id,terms_json) VALUES(?,?,'审批展示合同','',1000,'2026-01-01','2027-12-31','pending',1,?,?, '[]')",customer,UUID.randomUUID().toString(),owner,first);db.jdbc().update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'pending',?,?)",id,db.json(Map.of("workflowRequestId",request)),owner,first);return id;}

    @Test void currentTaskChangesWithoutShowingPastOrFutureApprovers(){
        long request=request();String flow=instance(request);task(flow,second,"approval","done");String live=task(flow,first,"approval","todo");var row=row(request,"running");enrich(row,"request");
        assertEquals(1,summaries(row).size());assertEquals(first,((Number)people(row).get(0).get("userId")).longValue());assertFalse(String.valueOf(row).contains("办理人员"+second));
        db.jdbc().update("UPDATE oa_process_task SET status='done' WHERE id=?",live);task(flow,second,"approval","todo");enrich(row,"request");assertEquals(second,((Number)people(row).get(0).get("userId")).longValue());
        db.jdbc().update("UPDATE oa_process_instance SET status='approved' WHERE id=?",flow);db.jdbc().update("UPDATE oa_workflow_request SET status='completed' WHERE id=?",request);row.put("status","completed");enrich(row,"request");assertTrue(summaries(row).isEmpty());
    }
    @Test void sharedHandlingPreservesEveryDepartmentAndPersonPair(){
        long request=request();String flow=instance(request),task=task(flow,first,"handling","todo");
        for(long user:List.of(first,second))db.jdbc().update("INSERT INTO oa_todo(tenant_id,user_id,title,business_type,business_id,process_instance_id,task_id,status) VALUES(1,?,'办理','lowcode',?,?,?,'todo')",user,request,flow,task);
        var row=row(request,"running");enrich(row,"request");assertEquals("handling",summaries(row).get(0).get("nodeType"));assertEquals(2,people(row).size());assertNotEquals(people(row).get(0).get("department"),people(row).get(1).get("department"));
        db.jdbc().update("UPDATE oa_todo SET status='cancelled' WHERE user_id=? AND task_id=?",second,task);enrich(row,"request");assertEquals(1,people(row).size());
    }
    @Test void companyDirectAndDisabledAccountsAreExplicitAndOrphansDoNotInventAHandler(){
        long request=request();String flow=instance(request),task=task(flow,direct,"approval","todo");var row=row(request,"running");enrich(row,"request");assertEquals("公司直属",people(row).get(0).get("department"));
        db.jdbc().update("UPDATE sys_user SET status='1' WHERE user_id=?",direct);enrich(row,"request");assertEquals(true,people(row).get(0).get("unavailable"));
        db.jdbc().update("UPDATE oa_process_task SET status='cancelled' WHERE id=?",task);enrich(row,"request");assertTrue(summaries(row).get(0).containsKey("issue"));
    }
    @Test void otherTenantsAndForgedResponseReferencesCannotRevealHandlers(){
        long request=request();String flow=instance(request);task(flow,first,"approval","todo");
        db.jdbc().update("UPDATE oa_process_instance SET tenant_id=2 WHERE id=?",flow);db.jdbc().update("UPDATE oa_workflow_request SET tenant_id=2 WHERE id=?",request);
        var row=row(request,"completed");enrich(row,"request");assertTrue(summaries(row).isEmpty());
        long contract=contract(1,0);var forged=row(contract,"pending");forged.put("workflowRequestId",request);enrich(forged,"contract");assertTrue(summaries(forged).get(0).containsKey("issue"));assertFalse(forged.toString().contains("办理人员"));
    }
    @Test void aLifecycleOperationIsVisibleWhileTheContractItselfIsStillActive(){
        long request=request();String flow=instance(request);task(flow,second,"approval","todo");long contract=contract(1,0);
        db.jdbc().update("UPDATE oa_crm_contract SET status='active',lifecycle_request_id=? WHERE id=?",request,contract);var row=row(contract,"active");enrich(row,"contract");assertEquals(second,((Number)people(row).get(0).get("userId")).longValue());
    }
    @Test void allRecruitmentApprovalKindsUseTheirOwnEntityIdentity(){
        long request=request();String flow=instance(request);task(flow,first,"approval","todo");long contract=contract(1,0);long customer=((Number)db.one("SELECT customer_id FROM oa_crm_contract WHERE id=?",contract).get("customerId")).longValue();
        long job=db.insert("INSERT INTO oa_recruit_job(tenant_id,customer_id,contract_id,owner_user_id,title,code,create_by) VALUES(1,?,?,1,'测试岗位',?,1)",customer,contract,UUID.randomUUID().toString());
        long approval=db.insert("INSERT INTO oa_recruit_approval(workflow_request_id,entity_type,entity_id,action_code,revision,payload_json,create_by) VALUES(?,'job',?,'change',0,'{}',1)",request,job);
        var row=row(job,"recruiting");enrich(row,"job");assertEquals(1,people(row).size());var nested=row(approval,"pending");enrich(nested,"recruit-approval");assertEquals(1,people(nested).size());
    }
    @Test void nestedPayrollItemsAreNotMistakenForPayrollBatches(){
        long request=request();String flow=instance(request);task(flow,first,"approval","todo");long payroll=db.insert("INSERT INTO oa_hr_payroll(period,batch_type,rules_json,status,workflow_request_id,create_by) VALUES('2026-12','regular','{}','approving',?,1)",request);
        var batch=row(payroll,"approving");var item=row(999999,"approving");batch.put("rows",List.of(item));enrich(batch,"payroll");assertEquals(1,people(batch).size());assertFalse(item.containsKey("pendingWorkflows"));
    }
    @Test void registeredBusinessSourcesUseTheirPersistedRequestLinks(){
        long request=request();String flow=instance(request);task(flow,first,"approval","todo");long contract=contract(1,0),customer=((Number)db.one("SELECT customer_id FROM oa_crm_contract WHERE id=?",contract).get("customerId")).longValue();
        long project=db.insert("INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,code,name,manager_user_id,target_date,status,workflow_request_id,create_by) VALUES(1,?,?,?,'审批项目',1,'2027-12-31','active',?,1)",customer,contract,UUID.randomUUID().toString(),request);
        var sources=new LinkedHashMap<String,Long>();sources.put("project",project);
        sources.put("handover",db.insert("INSERT INTO oa_project_handover(tenant_id,contract_id,version_no,title,status,data_json,review_request_id,create_by) VALUES(1,?,1,'交接','approving','{}',?,1)",contract,request));
        sources.put("record",db.insert("INSERT INTO oa_finance_record(customer_id,record_type,amount,status,workflow_request_id,create_token) VALUES(?,'cost',100,'approving',?,?)",customer,request,UUID.randomUUID().toString()));
        sources.put("statement",db.insert("INSERT INTO oa_crm_contract_monthly_settlement(contract_id,project_id,service_month,amount,due_date,status,workflow_request_id) VALUES(?,?,'2026-12',100,'2026-12-31','approving',?)",contract,project,request));
        sources.put("salary",db.insert("INSERT INTO oa_hr_salary(user_id,effective_date,pay_type,base_amount,allowance,reason,operator_id,status,workflow_request_id) VALUES(?,'2026-12-01','monthly',100,0,'',1,'approving',?)",viewer,request));
        sources.put("event",db.insert("INSERT INTO oa_hr_event(user_id,event_type,effective_date,reason,operator_id,status,workflow_request_id) VALUES(?,'transfer','2026-12-01','',1,'approving',?)",viewer,request));
        sources.put("commission",db.insert("INSERT INTO oa_commission_batch(tenant_id,period,cutoff_date,status,signature,scope_json,workflow_request_id,create_by) VALUES(1,'2026-12','2026-12-31','approving','test','[]',?,1)",request));
        sources.put("service-form",db.insert("INSERT INTO oa_project_service_form(project_id,service_month,settlement_template,contract_version,details_json,status,workflow_request_id,create_by) VALUES(?,'2026-12','unit_price_quantity',1,'{}','approving',?,1)",project,request));
        sources.put("monthly",db.insert("INSERT INTO oa_project_monthly_fulfillment(tenant_id,project_id,service_month,status,details_json,workflow_request_id,create_by) VALUES(1,?,'2026-12','approving','{}',?,1)",project,request));
        for(var source:sources.entrySet()){var row=row(source.getValue(),"approving");if(source.getKey().equals("record"))row.put("recordType","cost");enrich(row,source.getKey());assertEquals(first,((Number)people(row).get(0).get("userId")).longValue(),source.getKey());row.remove("pendingWorkflows");pending.enrich(ApiResult.ok(Map.of("rows",List.of(row),"total",1)),source.getKey());assertEquals(1,summaries(row).size(),"paginated "+source.getKey());}
        var employee=new LinkedHashMap<String,Object>(Map.of("userId",viewer));enrich(employee,"employee");assertEquals(1,summaries(employee).size(),"same request reached through salary and personnel change is deduplicated");
    }
    @Test void genericCustomerActionsUseConfiguredPathIdentityAndNotIncidentalPayloadIds(){
        long contract=contract(1,0),customer=((Number)db.one("SELECT customer_id FROM oa_crm_contract WHERE id=?",contract).get("customerId")).longValue();
        long request=request();db.jdbc().update("UPDATE oa_workflow_request SET module_id=340352,handler_key='workflow.business-api',config_json=?,payload_json=? WHERE id=?",db.json(Map.of("endpoint","POST /project/merchant/{id}/followups","pathMapping",Map.of("id","customerId"))),db.json(Map.of("customerId",customer)),request);
        String flow=instance(request);task(flow,first,"approval","todo");var row=row(customer,"0");enrich(row,"customer");assertEquals(1,summaries(row).size());
        db.jdbc().update("UPDATE oa_workflow_request SET config_json=? WHERE id=?",db.json(Map.of("endpoint","POST /project/merchant/{id}/followups","pathMapping",Map.of("id","anotherId"))),request);enrich(row,"customer");assertTrue(summaries(row).isEmpty());
    }
    @Test void parallelTasksKeepAllCurrentPeopleAndDoNotUseOnlyTheLatestTask(){
        long request=request();String flow=instance(request);task(flow,first,"approval","todo");task(flow,second,"approval","todo");var row=row(request,"running");enrich(row,"request");assertEquals(2,summaries(row).size());
    }
    @Test void explicitNestedPathsTraverseOnlyTheRegisteredPageChildren(){
        long request=request();String flow=instance(request);task(flow,first,"approval","todo");var child=row(request,"running");var unrelated=row(request,"running");var response=ApiResult.ok(Map.of("rows",List.of(Map.of("linked",List.of(child),"unrelated",unrelated))));
        pending.enrich(response,"request:linked");assertEquals(1,summaries(child).size());assertFalse(unrelated.containsKey("pendingWorkflows"));
    }
    @Test void salaryStatusSubmittersSeeTheHandlerWithoutReceivingSalaryAmounts(){
        db.jdbc().update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(?,'薪资提交','pending-salary','5')",viewer);db.jdbc().update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",viewer,viewer);db.jdbc().update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341002)",viewer);db.jdbc().update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341002,'salary_submit')",viewer);
        long request=request();String flow=instance(request);task(flow,first,"approval","todo");db.jdbc().update("INSERT INTO oa_hr_salary(user_id,effective_date,pay_type,base_amount,allowance,reason,operator_id,status,workflow_request_id) VALUES(?,'2026-12-01','monthly',100,0,'',1,'approving',?)",viewer,request);
        AuthContext.set(new AuthContext.CurrentUser(viewer,"pending-"+viewer));var row=new LinkedHashMap<String,Object>(Map.of("userId",viewer,"salaryStatus","approving"));enrich(row,"employee");assertEquals(first,((Number)people(row).get(0).get("userId")).longValue());assertFalse(row.containsKey("baseAmount"));
    }
    @Test void anAuthorizedContractReaderSeesTheApproverWithoutReceivingApprovalRights()throws Exception{
        db.jdbc().update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(?,'审批信息查看','pending-read','5')",viewer);db.jdbc().update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",viewer,viewer);db.jdbc().update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341201)",viewer);
        long request=request();String flow=instance(request);task(flow,first,"approval","todo");long contract=contract(viewer,request);long customer=((Number)db.one("SELECT customer_id FROM oa_crm_contract WHERE id=?",contract).get("customerId")).longValue();
        mvc.perform(get("/project/crm/contracts").param("customerId",String.valueOf(customer)).header("Authorization","Bearer "+jwt.createToken(viewer,"pending-"+viewer)))
            .andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.rows[0].pendingWorkflows[0].people[0].name").value("办理人员"+first)).andExpect(jsonPath("$.rows[0].approvalTask").isEmpty());
    }
}
