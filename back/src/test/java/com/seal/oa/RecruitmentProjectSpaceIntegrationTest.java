package com.seal.oa;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.delivery.*;
import com.seal.oa.hr.ProjectWorkforceService;
import com.seal.oa.lowcode.LowCodeWorkflowService;
import com.seal.oa.recruitment.*;
import com.seal.oa.workflow.WorkflowActionService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:recruitment_space;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@Transactional
class RecruitmentProjectSpaceIntegrationTest {
    @Autowired RecruitmentService db;@Autowired ProjectSpaceService space;@Autowired DeliveryProjectService projects;
    @Autowired RecruitmentPipelineService pipeline;@Autowired ProjectRecruitmentService roster;
    @Autowired ProjectWorkforceService workforce;@Autowired WorkflowActionService actions;@Autowired LowCodeWorkflowService workflow;
    @Autowired com.seal.oa.hr.ProjectPayrollSourceService wages;
    long customer,contract,project,job,talent,application,evidence,dept;LocalDate today=LocalDate.now();
    @BeforeEach void setup(){
        // This suite exercises legacy handover-backed payroll sources retained for historical projects.
        db.jdbc().update("UPDATE sys_module_action SET status='0' WHERE module_id=341802 AND action_code IN ('handover_save','handover_submit','handover_confirm')");
        login(1);dept=db.jdbc().queryForObject("SELECT MIN(dept_id) FROM sys_dept WHERE dept_type='outsourced' AND status='0'",Long.class);
        customer=db.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('招聘空间客户',4,'0','0')");
        contract=db.insert("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,status,effective_version,billing_mode,start_date,end_date,terms_json) VALUES(?,?,'招聘合同','recruitment','active',1,'fixed',?,?,'[]')",customer,"RS-"+UUID.randomUUID(),today.minusDays(20),today.plusYears(1));
        db.jdbc().update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',1,1)",contract,db.json(Map.of("amount",1000,"billingMode","fixed","serviceType","recruitment","serviceConfig",Map.of("recruitmentRequired",true),"startDate",today.minusDays(20).toString(),"endDate",today.plusYears(1).toString(),"feeTerms",List.of(Map.of("key","entry","title","入职服务费","guaranteeDays",30)))));
        project=db.insert("INSERT INTO oa_delivery_project(customer_id,contract_id,code,name,service_type,manager_user_id,status,target_date,create_by,service_settings_json,service_settings_version) VALUES(?,?,?,'招聘项目空间','recruitment',4,'active',?,1,?,1)",customer,contract,"RSP-"+UUID.randomUUID(),today.plusYears(1),settings("client"));
        job=db.insert("INSERT INTO oa_recruit_job(customer_id,contract_id,owner_user_id,title,code,headcount,status,demand_status,collaborators_json,create_by) VALUES(?,?,4,'项目客服',?,10,'recruiting','approved','[]',1)",customer,contract,"RSJ-"+UUID.randomUUID());
        db.jdbc().update("INSERT INTO oa_delivery_project_job(project_id,job_id) VALUES(?,?)",project,job);
        talent=db.insert("INSERT INTO oa_recruit_talent(owner_user_id,name,phone,status,tags_json,collaborators_json,create_by) VALUES(4,'招聘测试人员','13877001234','active','[]','[]',1)");
        application=db.insert("INSERT INTO oa_recruit_application(job_id,talent_id,consultant_id,stage,offer_status,offer_date,expected_entry_date,submitted_date) VALUES(?,?,4,'entry','accepted',?,?,?)",job,talent,today.minusDays(5),today,today.minusDays(6));
        evidence=db.insert("INSERT INTO oa_recruit_attachment(application_id,file_key,original_name,content_type,file_size,create_by) VALUES(?,?,'入职证明.pdf','application/pdf',1,1)",application,UUID.randomUUID().toString());
    }
    void login(long id){AuthContext.set(new AuthContext.CurrentUser(id,id==1?"13610316814":"recruitspace"+id));}
    @AfterEach void clear(){AuthContext.clear();}
    String settings(String employer){return db.json(Map.of("serviceConfig",Map.of("recruitmentRequired",true,"employmentEmployer",employer,"payrollService",true,"guaranteeDays",30),"serviceFeeRule",""));}
    void company(){db.jdbc().update("UPDATE oa_delivery_project SET service_settings_json=? WHERE id=?",settings("company"),project);}
    Map<String,Object> confirm(){return pipeline.action(application,"entry",new LinkedHashMap<>(Map.of("revision",0,"actualEntryDate",today.toString(),"termKey","entry","attachmentId",evidence)));}
    List<Map<String,Object>> rows(){return (List<Map<String,Object>>)roster.roster(project).get("rows");}
    Map<String,Object> onboarding(long entry){return Map.of("projectId",project,"entryId",entry,"deptId",dept,"profile",Map.of("contractStart",today.toString(),"accountName","招聘测试人员","bankName","测试银行","bankAccount","6222000012345678"));}
    Map<String,Object> action(Map<String,Object> payload){return actions.execute(Map.of("moduleId",341802,"actionCode","recruit_staff","submissionKey",UUID.randomUUID().toString(),"payload",payload));}
    @Test void recruitmentProjectsOpenTheSameSpaceAndDoNotIncreaseStaffBeforeActualEntry(){
        var view=space.view(project);assertEquals(true,((Map<?,?>)view.get("project")).get("recruitmentRequired"));assertTrue(rows().isEmpty());
        assertThrows(ApiException.class,()->pipeline.action(application,"entry",Map.of("revision",0,"actualEntryDate",today.toString(),"termKey","entry")));
        assertTrue(rows().isEmpty());confirm();assertEquals(1,rows().size());assertEquals("client",rows().get(0).get("employmentEmployer"));
        assertEquals(0,db.jdbc().queryForObject("SELECT COUNT(*) FROM sys_user WHERE phonenumber='13877001234'",Integer.class));
        assertThrows(ApiException.class,()->action(onboarding(((Number)rows().get(0).get("id")).longValue())));
        assertThrows(ApiException.class,()->workforce.associate(project,Map.of("deptId",dept,"rows",List.of(Map.of("phone","13877001234","name","招聘测试人员","positionName","项目客服","startDate",today.toString())))));
        assertEquals("在职中",rows().get(0).get("personnelStatus"));
        assertEquals(1,pipeline.list(Map.of("projectId",String.valueOf(project),"stage","employed","guaranteeStatus","active")).size());
        assertTrue(pipeline.list(Map.of("projectId",String.valueOf(project),"stage","employed","guaranteeStatus","completed")).isEmpty());
        pipeline.action(application,"guarantee",Map.of("revision",1,"operation","exit","exitDate",today.toString()));
        assertEquals(today.toString(),String.valueOf(rows().get(0).get("endDate")));
        assertEquals("已离职",rows().get(0).get("personnelStatus"));
    }
    @Test void ownCompanyConfirmedRecruitmentCreatesAnExternalAccountOnlyAfterOnboardingAndExitRetainsTheAccount(){
        company();confirm();long entry=((Number)rows().get(0).get("id")).longValue();assertEquals("在职中",rows().get(0).get("personnelStatus"));
        assertEquals("待建立外包档案",rows().get(0).get("profileStatus"));
        assertEquals(1,pipeline.list(Map.of("projectId",String.valueOf(project),"stage","employed")).size());
        action(Map.of("projectId",project,"entryId",entry,"deptId",dept,"profile",Map.of("contractEnd","2027-12-31")));assertEquals("在职中",rows().get(0).get("personnelStatus"));assertEquals("已建档",rows().get(0).get("profileStatus"));
        assertNull(workforce.roster(project).get(0).get("contractStart"));
        assertEquals("招聘项目空间",workforce.roster(project).get(0).get("deptName"));
        long user=db.jdbc().queryForObject("SELECT user_id FROM sys_user WHERE phonenumber='13877001234'",Long.class);assertEquals("outsourced",db.jdbc().queryForObject("SELECT d.dept_type FROM sys_user u JOIN sys_dept d ON d.dept_id=u.dept_id WHERE u.user_id=?",String.class,user));
        assertThrows(ApiException.class,()->action(onboarding(entry)));assertEquals(1,workforce.roster(project).size());
        pipeline.action(application,"guarantee",Map.of("revision",1,"operation","exit","exitDate",today.toString()));assertEquals("已离职",rows().get(0).get("personnelStatus"));assertTrue(pipeline.list(Map.of("projectId",String.valueOf(project),"stage","employed")).isEmpty());
        assertEquals(1,db.jdbc().queryForObject("SELECT COUNT(*) FROM sys_user WHERE user_id=? AND del_flag='0'",Integer.class,user));assertNotNull(db.jdbc().queryForObject("SELECT end_date FROM oa_project_employee WHERE project_id=? AND user_id=?",java.sql.Date.class,project,user));
    }
    @Test void pipelineFiltersCannotEscapeTheProjectAndUnrelatedUsersCannotReadTheSpace(){
        long other=db.insert("INSERT INTO oa_delivery_project(customer_id,contract_id,code,name,service_type,manager_user_id,status,target_date,create_by) VALUES(?,?,?,'其他项目','recruitment',4,'active',?,1)",customer,contract,"RSP-"+UUID.randomUUID(),today.plusYears(1));
        assertEquals(1,pipeline.list(Map.of("projectId",String.valueOf(project))).size());assertEquals(0,pipeline.list(Map.of("projectId",String.valueOf(other))).size());
        db.jdbc().update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(99451,'空间隔离','recruitspace','5')");db.jdbc().update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password) VALUES(99451,1,325,'recruitspace99451','无关成员','x')");db.jdbc().update("INSERT INTO sys_user_role(user_id,role_id) VALUES(99451,99451)");db.jdbc().update("INSERT INTO sys_role_module(role_id,module_id) VALUES(99451,341802)");
        login(99451);assertThrows(ApiException.class,()->space.view(project));assertThrows(ApiException.class,()->roster.roster(project));assertThrows(ApiException.class,()->pipeline.list(Map.of("projectId",String.valueOf(project))));
    }
    @Test void pipelineShowsProjectIdentityFromTheJobLinkAndKeepsUnlinkedHistoryVisible(){
        var row=pipeline.list(Map.of("jobId",String.valueOf(job))).get(0);
        assertEquals(project,((Number)row.get("projectId")).longValue());assertEquals("招聘项目空间",row.get("projectName"));assertNotNull(row.get("projectCode"));
        assertEquals(1,pipeline.list(Map.of("projectId",String.valueOf(project))).size());
        db.jdbc().update("UPDATE oa_delivery_project SET name='改名后的招聘项目' WHERE id=?",project);
        assertEquals("改名后的招聘项目",pipeline.detail(application).get("projectName"));
        db.jdbc().update("DELETE FROM oa_delivery_project_job WHERE project_id=? AND job_id=?",project,job);
        var unlinked=pipeline.list(Map.of("jobId",String.valueOf(job))).get(0);assertNull(unlinked.get("projectId"));assertNull(unlinked.get("projectName"));
        assertTrue(pipeline.list(Map.of("projectId",String.valueOf(project))).isEmpty());
    }
    @Test void configuredOnboardingWaitsForApprovalAndCannotBeSubmittedTwice(){
        company();confirm();long entry=((Number)rows().get(0).get("id")).longValue();
        db.jdbc().update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(99452,'增员审批人','recruitreview','5')");db.jdbc().update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password) VALUES(99452,1,325,'recruitspace99452','增员审核','x')");db.jdbc().update("INSERT INTO sys_user_role(user_id,role_id) VALUES(99452,99452)");
        var flow=Map.of("nodes",List.of(Map.of("id","s","type","start"),Map.of("id","a","type","approval","name","核对劳动关系","approver","recruitspace99452"),Map.of("id","e","type","end")),"edges",List.of(Map.of("source","s","target","a"),Map.of("source","a","target","e")));
        db.jdbc().update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('recruit-staff-test',1,1,341802,'项目增员',?,'published')",db.json(flow));db.jdbc().update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341802,'recruit_staff','recruit-staff-test',1)");db.jdbc().update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='recruit_staff'");
        var result=action(onboarding(entry));assertEquals("pendingApproval",result.get("status"));assertTrue(workforce.roster(project).isEmpty());assertThrows(ApiException.class,()->action(onboarding(entry)));
        login(99452);workflow.complete(Map.of("instanceId",result.get("instanceId"),"taskId",result.get("taskId"),"variables",Map.of("pass",true)),99452L);
        login(1);assertEquals(1,workforce.roster(project).size());
    }
    @Test void existingExternalStaffCanBeAssignedWithoutAnotherRecruitmentOrAnotherAccount(){
        company();confirm();long entry=((Number)rows().get(0).get("id")).longValue();action(onboarding(entry));
        long user=db.jdbc().queryForObject("SELECT user_id FROM sys_user WHERE phonenumber='13877001234'",Long.class);
        long other=db.insert("INSERT INTO oa_delivery_project(customer_id,contract_id,code,name,service_type,manager_user_id,status,target_date,create_by,service_settings_json,service_settings_version) VALUES(?,?,?,'派驻项目','recruitment',4,'active',?,1,?,1)",customer,contract,"RSA-"+UUID.randomUUID(),today.plusYears(1),settings("company"));
        assertTrue(roster.existingEmployees(other,"").isEmpty());assertEquals(1,roster.existingEmployees(other,"13877001234").size());
        action(Map.of("projectId",other,"existingUserId",user,"positionName","调入客服","startDate",today.toString(),"deptId",dept,"profile",Map.of()));
        assertEquals(1,workforce.roster(other).size());assertEquals(1,workforce.roster(project).size());
        assertEquals(1,db.jdbc().queryForObject("SELECT COUNT(*) FROM sys_user WHERE phonenumber='13877001234'",Integer.class));
    }
    @Test void notificationOnlyOnboardingCreatesStaffAndInformsSalesWithoutCreatingAnApprovalTask(){
        company();confirm();long entry=((Number)rows().get(0).get("id")).longValue();
        var nodes=List.of(Map.of("id","start","type","start"),Map.of("id","notice","type","notify","name","知会销售","notice",Map.of("enabled",true,"recipientFields",List.of("salesUserId"),"userIds",List.of(4))),Map.of("id","end","type","end"));
        var flow=Map.of("nodes",nodes,"edges",List.of(Map.of("source","start","target","notice"),Map.of("source","notice","target","end")));
        db.jdbc().update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('recruit-notice-only',1,1,341802,'增员知会',?,'published')",db.json(flow));
        db.jdbc().update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341802,'recruit_staff','recruit-notice-only',1)");db.jdbc().update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='recruit_staff'");
        var result=action(onboarding(entry));assertEquals("completed",result.get("status"));assertEquals(1,workforce.roster(project).size());
        assertEquals(1,db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_business_notice WHERE user_id=4 AND source_type='workflowNode'",Integer.class));
        assertEquals(0,db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_todo WHERE process_instance_id=?",Integer.class,result.get("instanceId")));
        assertEquals("approved",db.jdbc().queryForObject("SELECT status FROM oa_workflow_request WHERE id=?",String.class,result.get("requestId")));
    }
    @Test void companyRecruitmentWagesUseTheExistingIndependentProjectPayrollSource(){
        company();confirm();action(onboarding(((Number)rows().get(0).get("id")).longValue()));
        long user=db.jdbc().queryForObject("SELECT user_id FROM sys_user WHERE phonenumber='13877001234'",Long.class);
        var h=space.saveHandover(project,Map.of("data",Map.of("serviceType","recruitment","positions",List.of())));
        actions.execute(Map.of("moduleId",341802,"actionCode","handover_submit","payload",Map.of("projectId",project,"handoverId",h.get("id"),"handoverRevision",0),"submissionKey",UUID.randomUUID().toString()));
        space.confirm(project,((Number)h.get("id")).longValue(),Map.of("revision",1));
        var source=wages.save(project,Map.of("serviceMonth",today.toString().substring(0,7),"details",Map.of("rows",List.of(Map.of("userId",user,"grossPay",5000,"incomeTax",100)))));
        long id=((Number)source.get("id")).longValue();db.jdbc().update("INSERT INTO oa_project_monthly_fulfillment(tenant_id,project_id,service_month,status,details_json,create_by) VALUES(1,?,?,'completed','{}',1)",project,source.get("serviceMonth"));wages.submit(project,id,Map.of("revision",0));
        long payroll=((Number)wages.generate(project,id,Map.of("revision",1)).get("payrollId")).longValue();
        assertEquals(4900,db.jdbc().queryForObject("SELECT net_amount FROM oa_hr_payroll_item WHERE payroll_id=?",java.math.BigDecimal.class,payroll).intValue());
    }
}
