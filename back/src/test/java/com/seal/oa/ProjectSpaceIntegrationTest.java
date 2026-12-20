package com.seal.oa;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.*;
import com.seal.oa.common.ApiException;
import com.seal.oa.delivery.*;
import com.seal.oa.hr.*;
import com.seal.oa.oa.CustomerFinanceService;
import com.seal.oa.workflow.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:project_space_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@Transactional
class ProjectSpaceIntegrationTest {
    @Autowired JdbcTemplate jdbc;@Autowired ObjectMapper json;@Autowired ProjectSpaceService space;@Autowired ProjectPayrollSourceService wages;@Autowired ProjectWorkforceService people;@Autowired CustomerFinanceService finance;@Autowired WorkflowActionService actions;@Autowired HrPayrollService payroll;@Autowired ContractDeliveryProjectService contractProjects;
    @Autowired com.seal.oa.lowcode.LowCodeWorkflowService workflow;
    @Autowired DeliveryProjectService projects;
    long customer,contract,project;final long manager=99701,sales=99702,outsider=99703;
    @BeforeEach void setup()throws Exception{
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(99701,'项目空间测试','space_test','5')");
        for(long user:List.of(manager,sales,outsider)){
            jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag) VALUES(?,1,325,?,?,'test','0','0')",user,"space"+user,"测试"+user);jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,99701)",user);
        }
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(99701,341802)");for(String action:List.of("access","handover_save","handover_submit","handover_confirm","workforce","payroll_source"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(99701,341802,?)",action);
        jdbc.update("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('空间客户',?,'0','0')",sales);customer=max("oa_merchant");
        var config=Map.of("recruitmentRequired",false,"payrollService",true,"socialInsuranceService",true,"responsibility","partial");
        jdbc.update("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,status,effective_version,billing_mode,start_date,end_date,terms_json) VALUES(?,'SPACE-CONTRACT','空间合同','','active',1,'monthly','2026-01-01','2027-12-31','[]')",customer);contract=max("oa_crm_contract");
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',1,1)",contract,json.writeValueAsString(Map.of("amount",0,"billingMode","monthly","serviceConfig",config,"startDate","2026-01-01","endDate","2027-12-31","feeTerms",List.of())));
        jdbc.update("INSERT INTO oa_delivery_project(customer_id,contract_id,name,code,service_type,manager_user_id,target_date,status,create_by) VALUES(?,?,'空间项目','SPACE-PROJECT','payroll_only',?,'2027-12-31','active',?)",customer,contract,manager,sales);project=max("oa_delivery_project");login(1);
    }
    @AfterEach void clear(){AuthContext.clear();}
    void login(long user){AuthContext.set(new AuthContext.CurrentUser(user,user==1?"13610316814":"space"+user));}
    long max(String table){return jdbc.queryForObject("SELECT MAX(id) FROM "+table,Long.class);}
    Map<String,Object> handover(){return new LinkedHashMap<>(Map.of("serviceType","payroll_only","location","广州","positions",List.of(Map.of("name","客服","count",2))));}
    Map<String,Object> save(){return space.saveHandover(project,Map.of("data",handover()));}
    Map<String,Object> submit(Map<String,Object> h){return actions.execute(new LinkedHashMap<>(Map.of("moduleId",341802,"actionCode","handover_submit","submissionKey","space_"+UUID.randomUUID(),"payload",Map.of("projectId",project,"handoverId",h.get("id"),"handoverRevision",h.get("revision"),"handlerUserId",outsider))));}
    void confirm(Map<String,Object> h){space.confirm(project,((Number)h.get("id")).longValue(),Map.of("revision",jdbc.queryForObject("SELECT revision FROM oa_project_handover WHERE id=?",Integer.class,h.get("id"))));}
    @Test void initialHandoverLocksThenChangesCreateSeparateVersions(){
        login(sales);var h=save();submit(h);assertEquals("submitted",jdbc.queryForObject("SELECT status FROM oa_project_handover WHERE id=?",String.class,h.get("id")));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE user_id=? AND business_type='deliveryProjectFollowup' AND business_id=? AND status='todo'",Integer.class,manager,project));
        assertThrows(ApiException.class,()->space.saveHandover(project,Map.of("id",h.get("id"),"revision",1,"data",handover())));
        login(manager);confirm(h);String baseline=jdbc.queryForObject("SELECT data_json FROM oa_project_handover WHERE id=?",String.class,h.get("id"));
        login(sales);var change=space.saveHandover(project,Map.of("data",Map.of("serviceType","social_insurance_only","location","深圳","positions",List.of())));submit(change);login(manager);confirm(change);
        assertEquals(baseline,jdbc.queryForObject("SELECT data_json FROM oa_project_handover WHERE id=?",String.class,h.get("id")));assertEquals("social_insurance_only",jdbc.queryForObject("SELECT service_type FROM oa_delivery_project WHERE id=?",String.class,project));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover WHERE project_id=? AND status='confirmed'",Integer.class,project));
    }
    @Test void outsiderCannotReadSpaceAndSubmitterCannotConfirmOwnHandover(){login(outsider);assertThrows(ApiException.class,()->space.view(project));login(manager);var h=save();submit(h);assertThrows(ApiException.class,()->confirm(h));}
    @Test void spaceCanLoadAndPublishedHandoverApprovalLocksVersionAndNotifiesHandler()throws Exception{
        assertEquals(project,((Number)((Map<?,?>)space.view(project).get("project")).get("id")).longValue());
        var process=Map.of("nodes",List.of(Map.of("id","start","type","start"),Map.of("id","review","type","approval","name","项目交接审批","approver","space"+manager,"editableFields",List.of("handlerUserId")),Map.of("id","end","type","end")),"edges",List.of(Map.of("source","start","target","review"),Map.of("source","review","target","end")));
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('space-handover-test',1,1,341802,'项目交接',?,'published')",json.writeValueAsString(process));
        jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341802,'handover_submit','space-handover-test',1)");
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='handover_submit'");
        login(sales);var h=save();
        var pending=actions.execute(Map.of("moduleId",341802,"actionCode","handover_submit","submissionKey",UUID.randomUUID().toString(),"payload",Map.of("projectId",project,"handoverId",h.get("id"),"handoverRevision",h.get("revision"),"handlerUserId",sales)));
        assertEquals("pendingApproval",pending.get("status"));assertEquals("approving",jdbc.queryForObject("SELECT status FROM oa_project_handover WHERE id=?",String.class,h.get("id")));
        login(manager);assertFalse(space.assignees(String.valueOf(pending.get("instanceId")),String.valueOf(pending.get("taskId"))).isEmpty());
        workflow.complete(Map.of("taskId",pending.get("taskId"),"instanceId",pending.get("instanceId"),"variables",Map.of("pass",true,"approvalFields",Map.of("handlerUserId",outsider))),manager);
        assertEquals("confirmed",jdbc.queryForObject("SELECT status FROM oa_project_handover WHERE id=?",String.class,h.get("id")));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE user_id=? AND business_type='deliveryProjectFollowup' AND task_id=? AND status='todo'",Integer.class,outsider,"project-handover-handler-"+h.get("id")));
    }
    @Test void nonRecruitmentSigningCreatesOneSetupReminderWithoutAutomaticProject(){jdbc.update("DELETE FROM oa_delivery_project WHERE id=?",project);contractProjects.ensureProject(contract,1);contractProjects.ensureProject(contract,1);assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?",Integer.class,contract));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProjectSetup' AND business_id=?",Integer.class,contract));}
    @Test void pendingContractsAreScopedAndSpacePermissionsReflectReadOnlyStatus(){
        var active=space.view(project);assertEquals(true,active.get("canEditProject"));assertEquals(true,active.get("canViewPeople"));
        jdbc.update("UPDATE oa_delivery_project SET status='paused' WHERE id=?",project);
        var paused=space.view(project);assertEquals(false,paused.get("writable"));assertEquals(false,paused.get("canEditHandover"));assertEquals(false,paused.get("canManagePeople"));assertEquals(true,paused.get("canViewPeople"));
        jdbc.update("DELETE FROM oa_delivery_project WHERE id=?",project);
        var pending=(List<Map<String,Object>>)projects.workspace(Map.of()).get("pendingContracts");assertTrue(pending.stream().anyMatch(c->((Number)c.get("id")).longValue()==contract));
        login(outsider);assertTrue(((List<?>)projects.workspace(Map.of()).get("pendingContracts")).isEmpty());
    }
    @Test void salesMayReadHandoverWithoutAcquiringOtherProjectsPersonnelPermissions(){
        login(sales);var result=space.view(project);assertEquals(true,result.get("canEditHandover"));assertEquals(false,result.get("canViewPeople"));assertEquals(false,result.get("canManagePayroll"));
    }
    @Test void manualBillIsIndependentAndAccountingCannotBeInjected()throws Exception{
        var b=new LinkedHashMap<String,Object>(Map.of("manualEntry",true,"contractId",contract,"projectId",project,"serviceMonth","2026-12","amount",101000,"dueDate","2027-01-15","serviceFeeAmount",101000,"commissionableAmount",101000));
        var saved=finance.saveMonthlySettlement(b);long id=((Number)saved.get("id")).longValue();assertEquals(0,((Number)saved.get("commissionableAmount")).intValue());assertNull(saved.get("grossMargin"));assertNull(saved.get("sourceFormId"));
        var confirmed=finance.confirmStatement(new WorkflowActionContext(0,341400,"statement_confirm","crm.finance.statement_confirm",Map.of(),new LinkedHashMap<>(Map.of("statementId",id,"revision",saved.get("revision"))),1L,"13610316814"));
        var current=finance.monthlyStatementDetail(id);assertEquals("active",current.get("status"));assertEquals("待核算",current.get("accountingStatus"));
        var accounted=finance.accountMonthlyStatement(id,Map.of("revision",current.get("revision"),"serviceFeeAmount",1000,"directCostAmount",100000,"grossMargin",1000,"commissionableAmount",1000));assertEquals("已核算",accounted.get("accountingStatus"));assertEquals(1000,((Number)accounted.get("grossMargin")).intValue());
    }
    @Test void peopleStayOutsourcedAndMonthlyPayrollCanBeReturnedWithoutBilling()throws Exception{
        var h=save();submit(h);confirm(h);
        long dept=jdbc.queryForObject("SELECT MIN(dept_id) FROM sys_dept WHERE dept_type='outsourced' AND status='0'",Long.class);
        people.associate(project,Map.of("deptId",dept,"initialPassword","SpaceTest123!","rows",List.of(Map.of("phone","13811009901","name","外包测试员工","positionName","客服","startDate","2026-12-01","accountName","外包测试员工","bankName","测试银行","bankAccount","6222000011112222"))));
        long user=jdbc.queryForObject("SELECT user_id FROM sys_user WHERE phonenumber='13811009901'",Long.class);assertEquals(dept,jdbc.queryForObject("SELECT dept_id FROM sys_user WHERE user_id=?",Long.class,user));
        var source=wages.save(project,Map.of("serviceMonth","2026-12","details",Map.of("companyBearsIncomeTax",false,"rows",List.of(Map.of("userId",user,"grossPay",5000,"incomeTax",100)))));long id=((Number)source.get("id")).longValue();wages.submit(project,id,Map.of("revision",source.get("revision")));
        var result=wages.generate(project,id,Map.of("revision",1));long batch=((Number)result.get("payrollId")).longValue();assertEquals(4900,jdbc.queryForObject("SELECT net_amount FROM oa_hr_payroll_item WHERE payroll_id=?",java.math.BigDecimal.class,batch).intValue());assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_service_form WHERE project_id=?",Integer.class,project));
        payroll.returnProjectSource(batch,Map.of("revision",0));assertEquals("rejected",jdbc.queryForObject("SELECT status FROM oa_project_payroll_source WHERE id=?",String.class,id));assertNull(jdbc.queryForObject("SELECT payroll_id FROM oa_project_payroll_source WHERE id=?",Long.class,id));
        int sourceRevision=jdbc.queryForObject("SELECT revision FROM oa_project_payroll_source WHERE id=?",Integer.class,id);
        wages.submit(project,id,Map.of("revision",sourceRevision));
        long replacement=((Number)wages.generate(project,id,Map.of("revision",sourceRevision+1)).get("payrollId")).longValue();assertNotEquals(batch,replacement);
        long item=jdbc.queryForObject("SELECT id FROM oa_hr_payroll_item WHERE payroll_id=?",Long.class,replacement);
        payroll.verifyItems(replacement,Map.of("revision",0,"itemIds",List.of(item)));
        var approval=actions.execute(Map.of("moduleId",341005,"actionCode","submit","submissionKey",UUID.randomUUID().toString(),"payload",Map.of("payrollId",replacement,"revision",1)));assertEquals("completed",approval.get("status"));
        payroll.publish(replacement,Map.of("revision",jdbc.queryForObject("SELECT revision FROM oa_hr_payroll WHERE id=?",Integer.class,replacement)));
        AuthContext.set(new AuthContext.CurrentUser(user,"13811009901"));var slips=payroll.self();assertEquals(1,slips.size());assertEquals(4900,((Number)slips.get(0).get("netAmount")).intValue());assertEquals("空间项目",slips.get(0).get("projectName"));
        assertFalse(slips.get(0).containsKey("serviceFeeAmount"));
    }
    @Test void stalePersonnelAssociationsBlockGeneratingWagesAndHrReturnNotifiesTheProject(){
        var h=save();submit(h);confirm(h);long dept=jdbc.queryForObject("SELECT MIN(dept_id) FROM sys_dept WHERE dept_type='outsourced' AND status='0'",Long.class);
        people.associate(project,Map.of("deptId",dept,"initialPassword","SpaceTest123!","rows",List.of(Map.of("phone","13811009902","name","人员变动测试","positionName","客服","startDate","2026-12-01"))));
        long user=jdbc.queryForObject("SELECT user_id FROM sys_user WHERE phonenumber='13811009902'",Long.class);
        var saved=wages.save(project,Map.of("serviceMonth","2026-12","details",Map.of("rows",List.of(Map.of("userId",user,"grossPay",5000)))));long source=((Number)saved.get("id")).longValue();
        wages.submit(project,source,Map.of("revision",0));jdbc.update("DELETE FROM oa_project_employee WHERE project_id=? AND user_id=?",project,user);
        assertThrows(ApiException.class,()->wages.generate(project,source,Map.of("revision",1)));assertNull(jdbc.queryForObject("SELECT payroll_id FROM oa_project_payroll_source WHERE id=?",Long.class,source));
        wages.reject(project,source,Map.of("revision",1));assertEquals("rejected",jdbc.queryForObject("SELECT status FROM oa_project_payroll_source WHERE id=?",String.class,source));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE user_id=? AND business_type='deliveryProjectFollowup' AND task_id LIKE ?",Integer.class,manager,"project-payroll-return-"+source+"-%"));
    }
}
