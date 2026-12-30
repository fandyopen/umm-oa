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
        // These tests intentionally exercise legacy project-space submissions kept for existing requests.
        jdbc.update("UPDATE sys_module_action SET status='0' WHERE module_id=341802 AND action_code IN ('handover_save','handover_submit','handover_confirm')");
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(99701,'项目空间测试','space_test','5')");
        for(long user:List.of(manager,sales,outsider)){
            jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag) VALUES(?,1,325,?,?,'test','0','0')",user,"space"+user,"测试"+user);jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,99701)",user);
        }
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(99701,341802)");for(String action:List.of("access","view_projects","view_space","view_handover","view_members","handover_save","handover_submit","handover_confirm","workforce","payroll_source"))jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(99701,341802,?)",action);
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
    @SuppressWarnings("unchecked")
    List<Map<String,Object>> internalMembers(){return (List<Map<String,Object>>)space.view(project).get("internalMembers");}
    @Test void associatedLeadsAppearWithoutManualMembershipAndRefreshAfterReassignment(){
        var initial=internalMembers();assertEquals(List.of(sales,manager),initial.stream().map(m->((Number)m.get("userId")).longValue()).toList());
        assertEquals(List.of("销售负责人"),initial.get(0).get("roles"));assertEquals(List.of("项目负责人"),initial.get(1).get("roles"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_member WHERE project_id=?",Integer.class,project));
        jdbc.update("UPDATE oa_delivery_project SET manager_user_id=? WHERE id=?",sales,project);
        assertEquals(1,internalMembers().size());assertEquals(List.of("销售负责人","项目负责人"),internalMembers().get(0).get("roles"));
        jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",outsider,customer);
        assertEquals(List.of(outsider,sales),internalMembers().stream().map(m->((Number)m.get("userId")).longValue()).toList());
    }
    @Test void rosterMergesBusinessRolesWithoutIncludingOutsourcedOtherTenantOrUnrelatedPeople()throws Exception{
        long external=99704,foreign=99705;
        long dept=jdbc.queryForObject("SELECT MIN(dept_id) FROM sys_dept WHERE dept_type='outsourced' AND status='0'",Long.class);
        jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag) VALUES(?,1,?,'spaceExternal','外包人员','test','0','0')",external,dept);
        jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag) VALUES(?,2,325,'spaceOtherTenant','其他租户','test','0','0')",foreign);
        jdbc.update("INSERT INTO oa_delivery_project_member(project_id,user_id,member_role) VALUES(?,?,'owner')",project,manager);
        jdbc.update("INSERT INTO oa_recruit_job(customer_id,contract_id,owner_user_id,title,code,job_kind,handler_user_id,collaborators_json,create_by) VALUES(?,?,?,'成员测试JD','SPACE-MEMBERS-JD','service',?,?,?)",customer,contract,manager,outsider,json.writeValueAsString(List.of(manager,outsider,external,foreign)),sales);
        long job=max("oa_recruit_job");jdbc.update("INSERT INTO oa_delivery_project_job(project_id,job_id) VALUES(?,?)",project,job);
        var members=internalMembers();assertEquals(3,members.size());
        var lead=members.stream().filter(m->((Number)m.get("userId")).longValue()==manager).findFirst().orElseThrow();
        assertEquals(List.of("项目负责人","交付负责人","服务 JD 负责人","职位协作"),lead.get("roles"));
        assertEquals(1,members.stream().filter(m->((Number)m.get("userId")).longValue()==manager).count());
        assertTrue(members.stream().noneMatch(m->Set.of(1L,external,foreign).contains(((Number)m.get("userId")).longValue())));
        space.members(project,Map.of("userIds",List.of(sales,outsider)));
        assertEquals(3,internalMembers().size());
        space.members(project,Map.of("userIds",List.of()));
        assertEquals(3,internalMembers().size()); // Removing supplements never removes business roles.
        jdbc.update("DELETE FROM oa_delivery_project_job WHERE job_id=?",job);
        assertEquals(2,internalMembers().size());
        login(outsider);assertThrows(ApiException.class,()->space.view(project));
    }
    @SuppressWarnings("unchecked")
    @Test void handoverReferenceFieldsPersistAsTextAndAreVisibleToApprovers()throws Exception{
        jdbc.update("UPDATE oa_merchant SET industry='物流供应链',address='开票地址',tax_number='09130120671170131D' WHERE id=?",customer);
        jdbc.update("INSERT INTO oa_merchant_account(merchant_id,account,account_name,bank) VALUES(?,'00352600040011325','空间客户','测试银行')",customer);
        var defaults=(Map<String,Object>)space.view(project).get("defaults");
        assertEquals("空间客户",defaults.get("partyAName"));assertEquals("物流供应链",defaults.get("industry"));
        assertEquals("00352600040011325",defaults.get("invoiceBankAccount"));assertEquals("",defaults.get("partyBName"));
        var data=new LinkedHashMap<>(defaults);data.putAll(handover());
        data.put("partyBName","合同乙方全称");data.put("businessNature","半风险劳务外包");data.put("initialHeadcountNote","当前2人，后续预计10人以上");
        data.put("commercialInsuranceType","雇主责任险");data.put("commercialInsuranceCost","70元/人/年，按合同约定承担");
        data.put("collectionDay",15);data.put("collectionTiming","by");data.put("payrollDay",18);data.put("payrollTiming","on");
        data.put("invoiceType","special");data.put("taxMethod","difference");data.put("invoiceCategory","生产生活服务－商务辅助服务");
        data.put("invoiceBankBranch","开户网点");data.put("invoiceBankRoutingNumber","00102651000315");data.put("invoicePhone","021-65756675");
        data.put("requirements","初始2人\n后续增员");data.put("agreements","居间费按约定核对\n另有三方主体责任说明");data.put("risks","合同责任条款\n"+"风险说明".repeat(1500));
        data.put("startDate","2099-01-01");
        var h=space.saveHandover(project,Map.of("data",data));long id=((Number)h.get("id")).longValue();
        var stored=json.readValue(jdbc.queryForObject("SELECT data_json FROM oa_project_handover WHERE id=?",String.class,id),Map.class);
        assertEquals("2026-01-01",stored.get("startDate"));assertEquals(data.get("risks"),stored.get("risks"));
        for(String field:List.of("partyBName","businessNature","initialHeadcountNote","commercialInsuranceType","commercialInsuranceCost","invoiceBankAccount","invoiceBankRoutingNumber","invoiceCategory","requirements","agreements"))assertEquals(data.get(field),stored.get(field));
        var payload=new LinkedHashMap<String,Object>(Map.of("projectId",project,"handoverId",id,"handoverRevision",h.get("revision")));
        space.validate(new WorkflowActionContext(0,341802,"handover_submit","delivery.space.handover",Map.of(),payload,1L,"13610316814"));
        var display=(List<Map<String,Object>>)payload.get("_workflowDisplay");
        assertTrue(display.stream().anyMatch(f->"项目收款日期".equals(f.get("label"))&&"每月 15 日前".equals(f.get("value"))));
        assertTrue(display.stream().anyMatch(f->"发票类型".equals(f.get("label"))&&"增值税专用发票".equals(f.get("value"))));
        assertTrue(display.stream().anyMatch(f->"计税方式".equals(f.get("label"))&&"差额计税".equals(f.get("value"))));
        assertTrue(display.stream().anyMatch(f->"合同风险要点".equals(f.get("label"))&&data.get("risks").equals(f.get("value"))));
        assertTrue(display.stream().anyMatch(f->"岗位及初始人数".equals(f.get("label"))&&"客服：2人".equals(f.get("value"))));
        var invalid=new LinkedHashMap<>(data);invalid.put("invoiceType","unsupported");
        assertThrows(ApiException.class,()->space.saveHandover(project,Map.of("id",id,"revision",h.get("revision"),"data",invalid)));
        invalid.put("invoiceType","special");invalid.put("collectionTiming","invalid");
        assertThrows(ApiException.class,()->space.saveHandover(project,Map.of("id",id,"revision",h.get("revision"),"data",invalid)));
    }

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
        assertTrue(internalMembers().stream().anyMatch(m->((Number)m.get("userId")).longValue()==outsider&&((List<?>)m.get("roles")).contains("办事负责人")));
    }
    void publishHandover(List<Map<String,Object>> nodes)throws Exception{
        var edges=new ArrayList<Map<String,String>>();for(int i=1;i<nodes.size();i++)edges.add(Map.of("source",String.valueOf(nodes.get(i-1).get("id")),"target",String.valueOf(nodes.get(i).get("id"))));
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('space-handler-fallback',1,1,341802,'项目交接',?,'published')",json.writeValueAsString(Map.of("nodes",nodes,"edges",edges)));
        jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341802,'handover_submit','space-handler-fallback',1)");
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='handover_submit'");
    }
    @SuppressWarnings("unchecked")
    @Test void existingHandoverWithoutEditableConfigurationRequiresExecutorAtFinalApprovalAndShowsFourResponsibilities()throws Exception{
        publishHandover(List.of(Map.of("id","start","type","start"),Map.of("id","review","type","approval","name","中后台审批","approver","space"+manager),Map.of("id","end","type","end")));
        login(sales);var h=save();long handover=((Number)h.get("id")).longValue();var pending=submit(h);
        var viewer=space.approval(project,handover);assertEquals(false,viewer.get("canApprove"));assertTrue(((Collection<?>)viewer.get("approvalEditableFields")).isEmpty());
        login(manager);var task=workflow.pendingTask(String.valueOf(pending.get("taskId")),manager);
        assertTrue(((Collection<?>)task.get("approvalEditableFields")).contains("handlerUserId"));
        assertEquals(true,space.approval(project,handover).get("canApprove"));assertFalse(space.assignees(String.valueOf(pending.get("instanceId")),String.valueOf(pending.get("taskId"))).isEmpty());
        assertThrows(ApiException.class,()->workflow.complete(Map.of("taskId",pending.get("taskId"),"instanceId",pending.get("instanceId"),"variables",Map.of("pass",true)),manager));
        assertEquals("approving",jdbc.queryForObject("SELECT status FROM oa_project_handover WHERE id=?",String.class,handover));
        workflow.complete(Map.of("taskId",pending.get("taskId"),"instanceId",pending.get("instanceId"),"variables",Map.of("pass",true,"approvalFields",Map.of("handlerUserId",outsider))),manager);
        var versions=(List<Map<String,Object>>)space.view(project).get("handovers");var version=versions.get(0);
        assertEquals("confirmed",version.get("status"));assertEquals("测试"+sales,version.get("submitName"));assertEquals("测试"+manager,version.get("projectManagerName"));assertEquals("测试"+outsider,version.get("executorName"));
        var history=(List<Map<String,Object>>)version.get("backofficeApprovals");assertEquals(1,history.size());assertEquals("测试"+manager,((Map<?,?>)history.get(0).get("audit")).get("operatorName"));
        assertEquals(false,space.approval(project,handover).get("canApprove"));
        login(sales);assertThrows(ApiException.class,()->space.approval(project,handover+999));
    }
    @Test void linkedAdministratorIsIncludedAsBackofficeReviewerButUnrelatedAdministratorsAreNot()throws Exception{
        assertTrue(internalMembers().stream().noneMatch(m->((Number)m.get("userId")).longValue()==1));
        publishHandover(List.of(Map.of("id","start","type","start"),Map.of("id","review","type","approval","name","中后台审批","approver","13610316814"),Map.of("id","end","type","end")));
        login(sales);var h=save();var pending=submit(h);
        var admin=internalMembers().stream().filter(m->((Number)m.get("userId")).longValue()==1).findFirst().orElseThrow();
        assertTrue(((List<?>)admin.get("roles")).contains("中后台审批人"));
        login(1);workflow.complete(Map.of("taskId",pending.get("taskId"),"instanceId",pending.get("instanceId"),"variables",Map.of("pass",true,"approvalFields",Map.of("handlerUserId",outsider))),1L);
        assertTrue(internalMembers().stream().anyMatch(m->((Number)m.get("userId")).longValue()==1&&((List<?>)m.get("roles")).contains("中后台审批人")));
        assertEquals(1,internalMembers().stream().filter(m->((Number)m.get("userId")).longValue()==1).count());
        jdbc.update("UPDATE oa_project_handover SET status='withdrawn' WHERE id=?",h.get("id"));
        assertTrue(internalMembers().stream().noneMatch(m->((Number)m.get("userId")).longValue()==1));
    }

    @Test void multipleNodeHandoverAddsFallbackOnlyAtFinalNodeAndKeepsReadAccessScoped()throws Exception{
        publishHandover(List.of(Map.of("id","start","type","start"),Map.of("id","first","type","approval","name","项目复核","approver","space"+manager),Map.of("id","final","type","approval","name","中后台审批","approver","space"+outsider),Map.of("id","end","type","end")));
        login(sales);var h=save();var pending=submit(h);
        login(manager);assertFalse(((Collection<?>)workflow.pendingTask(String.valueOf(pending.get("taskId")),manager).get("approvalEditableFields")).contains("handlerUserId"));
        workflow.complete(Map.of("taskId",pending.get("taskId"),"instanceId",pending.get("instanceId"),"variables",Map.of("pass",true)),manager);
        String last=jdbc.queryForObject("SELECT id FROM oa_process_task WHERE instance_id=? AND status='todo'",String.class,pending.get("instanceId"));
        login(outsider);assertTrue(((Collection<?>)workflow.pendingTask(last,outsider).get("approvalEditableFields")).contains("handlerUserId"));
        assertThrows(ApiException.class,()->space.approval(project,((Number)h.get("id")).longValue()));
        assertFalse(space.assignees(String.valueOf(pending.get("instanceId")),last).isEmpty());
        workflow.complete(Map.of("taskId",last,"instanceId",pending.get("instanceId"),"variables",Map.of("pass",true,"approvalFields",Map.of("handlerUserId",manager))),outsider);
        assertEquals("confirmed",jdbc.queryForObject("SELECT status FROM oa_project_handover WHERE id=?",String.class,h.get("id")));
        assertThrows(ApiException.class,()->space.view(project)); // Approval does not grant project-wide access.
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
        login(sales);var result=space.view(project);assertEquals(false,result.get("canEditHandover"));assertEquals(false,result.get("canViewPeople"));assertEquals(false,result.get("canManagePayroll"));
    }
    @Test void manualBillIsIndependentAndAccountingCannotBeInjected()throws Exception{
        var b=new LinkedHashMap<String,Object>(Map.of("manualEntry",true,"contractId",contract,"projectId",project,"serviceMonth","2026-12","amount",101000,"dueDate","2027-01-15","serviceFeeAmount",101000,"commissionableAmount",101000));
        var saved=finance.saveMonthlySettlement(b);long id=((Number)saved.get("id")).longValue();assertEquals(0,((Number)saved.get("commissionableAmount")).intValue());assertNull(saved.get("grossMargin"));assertNull(saved.get("sourceFormId"));
        var confirmed=finance.confirmStatement(new WorkflowActionContext(0,341400,"statement_confirm","crm.finance.statement_confirm",Map.of(),new LinkedHashMap<>(Map.of("statementId",id,"revision",saved.get("revision"))),1L,"13610316814"));
        var current=finance.monthlyStatementDetail(id);assertEquals("active",current.get("status"));assertEquals("待核算",current.get("accountingStatus"));
        var accounted=finance.accountMonthlyStatement(id,Map.of("revision",current.get("revision"),"invoicedAmount",0,"accountingBasisAmount",101000,"serviceFeeAmount",1000,"directCostAmount",100000,"grossMargin",999999,"commissionableAmount",999999));assertEquals(true,accounted.get("accountingEstimated"));assertEquals(0,((Number)accounted.get("commissionableAmount")).intValue());assertEquals(1000,((Number)accounted.get("grossMargin")).intValue());
    }
    @Test void peopleStayOutsourcedAndMonthlyPayrollCanBeReturnedWithoutBilling()throws Exception{
        var h=save();submit(h);confirm(h);
        long dept=jdbc.queryForObject("SELECT MIN(dept_id) FROM sys_dept WHERE dept_type='outsourced' AND status='0'",Long.class);
        people.associate(project,Map.of("deptId",dept,"initialPassword","SpaceTest123!","rows",List.of(Map.of("phone","13811009901","name","外包测试员工","positionName","客服","startDate","2026-12-01","accountName","外包测试员工","bankName","测试银行","bankAccount","6222000011112222"))));
        long user=jdbc.queryForObject("SELECT user_id FROM sys_user WHERE phonenumber='13811009901'",Long.class);
        assertEquals(dept,jdbc.queryForObject("SELECT d.parent_id FROM sys_user u JOIN sys_dept d ON u.dept_id=d.dept_id WHERE u.user_id=?",Long.class,user));
        assertEquals("空间项目",people.roster(project).get(0).get("deptName"));
        var source=wages.save(project,Map.of("serviceMonth","2026-12","details",Map.of("companyBearsIncomeTax",false,"rows",List.of(Map.of("userId",user,"grossPay",5000,"incomeTax",100)))));long id=((Number)source.get("id")).longValue();completedForPayroll();wages.submit(project,id,Map.of("revision",source.get("revision")));
        var result=wages.generate(project,id,Map.of("revision",1));long batch=((Number)result.get("payrollId")).longValue();assertEquals(4900,jdbc.queryForObject("SELECT net_amount FROM oa_hr_payroll_item WHERE payroll_id=?",java.math.BigDecimal.class,batch).intValue());assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_service_form WHERE project_id=?",Integer.class,project));
        payroll.returnProjectSource(batch,Map.of("revision",0));assertEquals("rejected",jdbc.queryForObject("SELECT status FROM oa_project_payroll_source WHERE id=?",String.class,id));assertNull(jdbc.queryForObject("SELECT payroll_id FROM oa_project_payroll_source WHERE id=?",Long.class,id));
        int sourceRevision=jdbc.queryForObject("SELECT revision FROM oa_project_payroll_source WHERE id=?",Integer.class,id);
        completedForPayroll();wages.submit(project,id,Map.of("revision",sourceRevision));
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
        completedForPayroll();wages.submit(project,source,Map.of("revision",0));jdbc.update("DELETE FROM oa_project_employee WHERE project_id=? AND user_id=?",project,user);
        assertThrows(ApiException.class,()->wages.generate(project,source,Map.of("revision",1)));assertNull(jdbc.queryForObject("SELECT payroll_id FROM oa_project_payroll_source WHERE id=?",Long.class,source));
        wages.reject(project,source,Map.of("revision",1));assertEquals("rejected",jdbc.queryForObject("SELECT status FROM oa_project_payroll_source WHERE id=?",String.class,source));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE user_id=? AND business_type='deliveryProjectFollowup' AND task_id LIKE ?",Integer.class,manager,"project-payroll-return-"+source+"-%"));
    }
    @Test void payrollNotificationSendsOnSubmissionWhileKeepingTheHrTaskAndProtectingWageDetails(){
        var h=save();submit(h);confirm(h);
        jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password) VALUES(99710,1,325,'noticeHr99710','核对人','unused')");
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(99710,'工资核对','noticeHr99710','1')");jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(99710,99710)");jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(99710,341005)");jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(99710,341005,'generate')");
        var flow=Map.of("nodes",List.of(Map.of("id","s","type","start"),Map.of("id","n","type","notify","name","工资资料已提交","notice",Map.of("enabled",true,"recipientFields",List.of("salesUserId"),"userIds",List.of(sales))),Map.of("id","e","type","end")),"edges",List.of(Map.of("source","s","target","n"),Map.of("source","n","target","e")));
        jdbc.update("INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status) VALUES('payroll-source-notice',1,1,341802,'工资提交提醒',?,'published')",dbJson(flow));jdbc.update("INSERT INTO oa_module_action_flow(module_id,action_code,process_design_id,approval_enabled) VALUES(341802,'payroll_source','payroll-source-notice',1)");jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341802 AND action_code='payroll_source'");
        long dept=jdbc.queryForObject("SELECT MIN(dept_id) FROM sys_dept WHERE dept_type='outsourced' AND status='0'",Long.class);
        people.associate(project,Map.of("deptId",dept,"initialPassword","NotificationPayroll123!","rows",List.of(Map.of("phone","13811009903","name","薪资信息保密测试","positionName","客服","startDate","2026-12-01"))));
        long user=jdbc.queryForObject("SELECT user_id FROM sys_user WHERE phonenumber='13811009903'",Long.class);
        var source=wages.save(project,Map.of("serviceMonth","2026-12","details",Map.of("rows",List.of(Map.of("userId",user,"grossPay",5432,"incomeTax",100)))));long id=((Number)source.get("id")).longValue();
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_business_notice WHERE user_id=? AND source_type='workflowNode'",Integer.class,sales));
        completedForPayroll();wages.submit(project,id,Map.of("revision",source.get("revision")));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE user_id=99710 AND business_type='projectPayrollSource' AND business_id=? AND status='todo'",Integer.class,id));
        String content=jdbc.queryForObject("SELECT content FROM oa_business_notice WHERE user_id=? AND source_type='workflowNode'",String.class,sales);assertTrue(content.contains("尚未确认发放"));assertFalse(content.contains("5432"));assertFalse(content.contains("13811009903"));assertFalse(content.contains("薪资信息保密测试"));
        assertEquals("submitted",jdbc.queryForObject("SELECT status FROM oa_project_payroll_source WHERE id=?",String.class,id));
    }
    void completedForPayroll(){jdbc.update("INSERT INTO oa_project_monthly_fulfillment(tenant_id,project_id,service_month,status,details_json,create_by) SELECT 1,?,'2026-12','completed','{}',1 WHERE NOT EXISTS(SELECT 1 FROM oa_project_monthly_fulfillment WHERE project_id=? AND service_month='2026-12')",project,project);}
    String dbJson(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new RuntimeException(e);}}
}
