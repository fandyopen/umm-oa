package com.seal.oa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.*;
import com.seal.oa.common.ApiException;
import com.seal.oa.delivery.*;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.SystemService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:unified_my_projects;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@AutoConfigureMockMvc @Transactional
class UnifiedMyProjectsIntegrationTest {
    @Autowired JdbcTemplate jdbc;@Autowired RecruitmentService db;@Autowired ObjectMapper json;
    @Autowired DeliveryProjectService projects;@Autowired ProjectParticipationService participation;@Autowired ProjectSpaceService space;
    @Autowired JwtService jwt;@Autowired MockMvc mvc;@Autowired SystemService system;@Autowired UnifiedMyProjectsMigration migration;
    long actor=96901,manager=96902,sales=96903,stranger=96904,creator=96905,boss=96906,customer,contract,project,job,application;
    @BeforeEach void setup()throws Exception{
        for(long dept:List.of(326L,330L,335L))jdbc.update("INSERT INTO sys_dept(dept_id,tenant_id,dept_name,parent_id,dept_type) SELECT ?,1,?,0,'internal' WHERE NOT EXISTS(SELECT 1 FROM sys_dept WHERE dept_id=?)",dept,"业务部门"+dept,dept);
        jdbc.update("UPDATE sys_config SET config_value='335' WHERE config_key='sys.business.departments.1.recruitment'");
        jdbc.update("UPDATE sys_dept SET dept_type='internal',status='0',del_flag='0' WHERE dept_id IN (326,330,335)");
        for(long[] pair:new long[][]{{actor,335},{manager,330},{sales,326},{stranger,335},{creator,330},{boss,335}}){
            jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag) VALUES(?,1,?,?,?,'unused','0','0')",pair[0],pair[1],"portfolio"+pair[0],"项目成员"+pair[0]);
            jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(?,?,?,'5')",pair[0],"项目测试"+pair[0],"portfolio_"+pair[0]);
            jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",pair[0],pair[0]);
        }
        grant(actor,341208);grant(stranger,341208);grant(boss,341304);
        jdbc.update("UPDATE sys_role SET data_scope='3' WHERE role_id=?",boss);
        customer=db.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('统一项目客户',?,'0','0')",sales);
        contract=db.insert("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,billing_mode,status,effective_version,start_date,end_date,terms_json) VALUES(?,'UNIFIED-C','统一项目合同','','monthly','active',1,'2026-01-01','2030-12-31','[]')",customer);
        var snapshot=Map.of("billingMode","monthly","startDate","2026-01-01","endDate","2030-12-31","serviceConfig",Map.of("recruitmentRequired",true),"feeTerms",List.of());
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',?,?)",contract,json.writeValueAsString(snapshot),sales,sales);
        project=db.insert("INSERT INTO oa_delivery_project(customer_id,contract_id,code,name,manager_user_id,target_date,status,create_by) VALUES(?,?,'UNIFIED-P','统一项目',?,'2030-12-31','active',?)",customer,contract,manager,creator);
        job=db.insert("INSERT INTO oa_recruit_job(customer_id,contract_id,owner_user_id,title,code,headcount,create_by,collaborators_json) VALUES(?,?,?,'项目岗位','UNIFIED-J',1,?,'[]')",customer,contract,manager,creator);
        jdbc.update("INSERT INTO oa_delivery_project_job(project_id,job_id) VALUES(?,?)",project,job);
        long talent=db.insert("INSERT INTO oa_recruit_talent(owner_user_id,name,phone,create_by,tags_json,collaborators_json) VALUES(?,'候选人','13800096901',?,'[]','[]')",actor,actor);
        application=db.insert("INSERT INTO oa_recruit_application(job_id,talent_id,consultant_id,stage) VALUES(?,?,?,'recommended')",job,talent,actor);
        login(actor);
    }
    void grant(long user,long module){jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,?)",user,module);}
    void login(long user){AuthContext.set(new AuthContext.CurrentUser(user,user==1?"13610316814":"portfolio"+user));}
    @AfterEach void clear(){AuthContext.clear();}
    @Test void allThreePersonalMenuPermissionsUseTheSameIdentityBasedProjects()throws Exception{
        for(long module:List.of(341208L,341305L,341307L)){
            jdbc.update("DELETE FROM sys_role_module WHERE role_id=?",actor);grant(actor,module);
            assertEquals(List.of(project),projects.myProjects(Map.of()).stream().map(p->((Number)p.get("id")).longValue()).toList());
            mvc.perform(get("/project/delivery/my-projects").header("Authorization","Bearer "+jwt.createToken(actor,"portfolio"+actor))).andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.rows[0].id").value(project));login(actor);
        }
    }
    void grantReadOnlySpace(long user) {
        assertEquals(403,assertThrows(ApiException.class,()->space.view(project)).code());
        grant(user,341802);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'view_space')",user);
    }
    @Test void consultantCanEnterSameSpaceWithoutBeingGivenPayrollFinanceOrEditing(){
        var row=projects.myDetail(project);assertEquals("consultant",row.get("myRole"));assertEquals(1,((List<?>)row.get("jobs")).size());
        grantReadOnlySpace(actor);
        var info=space.view(project);assertEquals(project,((Number)((Map<?,?>)info.get("project")).get("id")).longValue());
        for(String flag:List.of("canEditProject","canManagePeople","canViewPayroll","canManagePayroll","canManageRecruitment","canManageMembers","financeVisible"))assertEquals(false,info.get(flag),flag);
    }
    @Test void multipleResponsibilitiesDoNotDuplicateTheProject(){
        jdbc.update("UPDATE oa_delivery_project SET manager_user_id=?,handler_user_id=?,create_by=? WHERE id=?",actor,actor,actor,project);
        jdbc.update("UPDATE oa_merchant SET owner_user_id=? WHERE id=?",actor,customer);
        jdbc.update("INSERT INTO oa_delivery_project_member(project_id,user_id,member_role) VALUES(?,?,'owner')",project,actor);
        jdbc.update("UPDATE oa_recruit_job SET owner_user_id=?,collaborators_json=? WHERE id=?",actor,"["+actor+"]",job);
        var rows=projects.myProjects(Map.of());assertEquals(1,rows.size());var codes=(Collection<?>)rows.get(0).get("myRoleCodes");
        assertTrue(codes.containsAll(Set.of("sales","manager","handler","creator","owner","collaborator","jobOwner","consultant")));
        assertEquals(1,projects.myProjects(Map.of("myRole","consultant")).size());
    }
    @Test void userAndMineParametersCannotExpandPersonalScopeEvenWithAllDataPermission(){
        login(stranger);jdbc.update("UPDATE sys_role SET data_scope='1' WHERE role_id=?",stranger);
        assertTrue(projects.myProjects(Map.of("userId",String.valueOf(actor),"mine","false","status","all")).isEmpty());
        assertEquals(403,assertThrows(ApiException.class,()->space.view(project)).code());
    }
    @Test void superAdministratorPersonalPageStillRequiresAnActualProjectRelation(){login(1);assertTrue(projects.myProjects(Map.of("status","all")).isEmpty());assertNotNull(space.view(project).get("project"));}
    @Test void defaultLifecycleFilterShowsPerformingProjectsAndHistoryCanBeSelected(){
        for(String state:List.of("completed","cancelled","draft","paused")){jdbc.update("UPDATE oa_delivery_project SET status=? WHERE id=?",state,project);assertTrue(projects.myProjects(Map.of()).isEmpty(),state);assertEquals(1,projects.myProjects(Map.of("status","all")).size());}
    }
    @Test void removingConsultantRelationRevokesPersonalAccess(){jdbc.update("UPDATE oa_recruit_application SET consultant_id=? WHERE id=?",stranger,application);assertTrue(projects.myProjects(Map.of()).isEmpty());assertEquals(403,assertThrows(ApiException.class,()->space.view(project)).code());}
    @Test void departmentBoardManagerCanDrillIntoTeamProjectWithoutFinancialPermissions(){
        login(boss);assertTrue(system.hasModuleAccess(boss,341304),"board module");
        assertTrue(participation.relations(List.of(project),1,null).get(project).containsKey(actor),"consultant relation");
        assertEquals("internal",jdbc.queryForObject("SELECT dept_type FROM sys_dept WHERE dept_id=335",String.class),"department type");
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE user_id=? AND "+com.seal.oa.system.MemberIdentity.internalCondition("sys_user"),Integer.class,actor),"internal member");
        assertTrue(participation.departmentAccess(project,1,boss));grantReadOnlySpace(boss);var info=space.view(project);assertEquals(false,info.get("canEditProject"));assertEquals(false,info.get("financeVisible"));
        jdbc.update("UPDATE sys_user SET dept_id=330 WHERE user_id=?",actor);assertFalse(participation.departmentAccess(project,1,boss));assertEquals(403,assertThrows(ApiException.class,()->space.view(project)).code());
    }
    @Test void tenantBoundaryStillAppliesToAnAssignedConsultant(){jdbc.update("UPDATE oa_delivery_project SET tenant_id=2 WHERE id=?",project);assertTrue(projects.myProjects(Map.of("status","all")).isEmpty());assertEquals(404,assertThrows(ApiException.class,()->space.view(project)).code());}
    @Test void menusAreIndependentReadOnlyAndMigrationDoesNotChangeExistingDepartmentBoards()throws Exception{
        var before=jdbc.queryForList("SELECT * FROM sys_module WHERE module_id IN (341112,341805)");migration.run(null);assertEquals(before,jdbc.queryForList("SELECT * FROM sys_module WHERE module_id IN (341112,341805)"));
        assertEquals(340310,jdbc.queryForObject("SELECT parent_id FROM sys_module WHERE module_id=341208",Integer.class));assertEquals(341300,jdbc.queryForObject("SELECT parent_id FROM sys_module WHERE module_id=341307",Integer.class));
        assertFalse(system.hasModuleAction(actor,341208,"edit"));assertFalse(system.hasModuleAction(actor,341208,"view_profit"));
    }
}
