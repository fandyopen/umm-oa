package com.seal.oa;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.auth.JwtService;
import com.seal.oa.common.ApiException;
import com.seal.oa.delivery.DeliveryProjectService;
import com.seal.oa.system.CustomerCleanupService;
import com.seal.oa.workflow.WorkflowActionService;
import org.junit.jupiter.api.*;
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
    @Autowired WorkflowActionService actions;
    @Autowired com.seal.oa.workflow.WorkflowActionRequestService requests;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @Autowired CustomerCleanupService cleanup;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired MockMvc mvc;
    final long manager=99770, recruiter=99771, free=99772, outsider=99773, role=99770, deliveryRole=99771;
    long customer, contract, job;
    @BeforeEach void setup() {
        jdbc.update("INSERT INTO sys_dept(dept_id,dept_name) VALUES (99770,'项目测试部'),(99771,'交付测试部')");
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES (?,'项目测试','project_test','1'),(?,'交付测试','delivery_test','5')",role,deliveryRole);
        for (long id : List.of(manager,recruiter,free,outsider)) {
            jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag,phonenumber) SELECT ?,1,?,?,?,password,'0','0',? FROM sys_user WHERE user_id=4",id,id==manager?99770:99771,"delivery"+id,"交付测试"+id,"139000"+id);
            jdbc.update("INSERT INTO oa_hr_employee(user_id,employee_no,employment_status) VALUES (?,?,'active')",id,"D-"+id);
            jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES (?,?)",id,id==manager?role:deliveryRole);
        }
        for(long module : List.of(341801L,341802L,341803L)) jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES (?,?)",role,module);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES (?,341301),(?,341802)",deliveryRole,deliveryRole);
        for (String action : List.of("add","edit","assign","accept","jobs","followup","status")) jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES (?,341802,?)",role,action);
        for (String action : List.of("accept","followup")) jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES (?,341802,?)",deliveryRole,action);
        jdbc.update("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES ('项目测试客户',?,'0','0')",manager);
        customer=jdbc.queryForObject("SELECT MAX(id) FROM oa_merchant",Long.class);
        jdbc.update("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,start_date,end_date,status,effective_version,terms_json) VALUES (?,'DELIVERY-CONTRACT','交付合同','recruitment',CURRENT_DATE,DATEADD('DAY',365,CURRENT_DATE),'active',1,'[]')",customer);
        contract=jdbc.queryForObject("SELECT MAX(id) FROM oa_crm_contract",Long.class);
        jdbc.update("INSERT INTO oa_recruit_job(customer_id,contract_id,owner_user_id,title,code,headcount,status,demand_status,create_by) VALUES (?,?,?,'工程师','DELIVERY-JOB',2,'recruiting','approved',?)",customer,contract,recruiter,manager);
        job=jdbc.queryForObject("SELECT MAX(id) FROM oa_recruit_job",Long.class);
        login(manager);
    }
    @AfterEach void clear() { AuthContext.clear(); }
    void login(long user) { AuthContext.set(new AuthContext.CurrentUser(user,"delivery"+user)); }
    Map<String,Object> command(String action,Map<String,Object> payload) {
        return actions.execute(new LinkedHashMap<>(Map.of("moduleId",341802,"actionCode",action,"payload",new LinkedHashMap<>(payload),"submissionKey","delivery_"+UUID.randomUUID())));
    }
    long create() { Map<String,Object> response=command("add",Map.of("name","签约客户交付项目","contractId",contract,"managerUserId",manager,"targetDate",LocalDate.now().plusDays(30).toString())); return ((Number)((Map<?,?>)response.get("result")).get("id")).longValue(); }
    Map<String,Object> body(long project) { return new LinkedHashMap<>(Map.of("projectId",project,"revision",jdbc.queryForObject("SELECT revision FROM oa_delivery_project WHERE id=?",Integer.class,project))); }
    void link(long project) { Map<String,Object> b=body(project); b.putAll(Map.of("operation","link","jobId",job,"reason","关联招聘需求")); command("jobs",b); }
    void assign(long project,long owner) { Map<String,Object> b=body(project); b.putAll(Map.of("ownerUserId",owner,"collaborators",List.of(free),"reason","查看现有负荷后分配")); command("assign",b); }
    Map<String,Object> person(long id) { return projects.people(Map.of()).stream().filter(p -> ((Number)p.get("id")).longValue()==id).findFirst().orElseThrow(); }

    @Test void completeAssignmentAcceptanceFollowupAndClosureRetainsRecruitmentFacts() {
        long project=create(); link(project); assign(project,recruiter);
        assertEquals("pending",projects.detail(project).get("status"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProject' AND business_id=? AND user_id=? AND status='todo'",Integer.class,project,recruiter));
        assertFalse((Boolean)person(recruiter).get("idle"));
        login(recruiter); command("accept",body(project));
        assertEquals("active",projects.detail(project).get("status"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProject' AND business_id=? AND status='todo'",Integer.class,project));
        Map<String,Object> followup=body(project); followup.putAll(Map.of("content","需求已沟通","nextAction","继续寻访","nextDate",LocalDate.now().plusDays(2).toString())); command("followup",followup);
        assertNotNull(projects.detail(project).get("lastFollowupTime"));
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
        assertTrue(projects.people(Map.of("keyword","D-"+free)).stream().allMatch(p -> ((Number)p.get("id")).longValue()==free));
        assertTrue(projects.people(Map.of()).stream().noneMatch(p -> ((Number)p.get("id")).longValue()==1));
        jdbc.update("UPDATE oa_hr_employee SET employment_status='departed' WHERE user_id=?",free);
        assertTrue(projects.people(Map.of()).stream().noneMatch(p -> ((Number)p.get("id")).longValue()==free));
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
        long project=create();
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
        command("jobs",jobAssignment);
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
