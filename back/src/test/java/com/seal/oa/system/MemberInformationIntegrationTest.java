package com.seal.oa.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.JwtService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:member_information;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc @Transactional
class MemberInformationIntegrationTest {
    @Autowired MockMvc mvc; @Autowired JdbcTemplate jdbc; @Autowired ObjectMapper json; @Autowired JwtService jwt;
    static final long EDITOR=99131,TARGET=99132,ROLE=99131;
    String token;
    @BeforeEach void setup(){
        jdbc.update("INSERT INTO sys_role(role_id,tenant_id,role_name,role_key,data_scope) VALUES(?,1,'成员编辑测试','member_editor_test','1')",ROLE);
        for(long id:List.of(EDITOR,TARGET))jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,phonenumber,email,password,status,del_flag,sex,remark) SELECT ?,1,dept_id,?,?,?,'old@example.com',password,'0','0','2','原备注' FROM sys_user WHERE user_id=4",id,"139877"+id,"成员"+id,"139877"+id);
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",EDITOR,ROLE);
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,19)",TARGET);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341001)",ROLE);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341001,'transfer'),(?,341001,'manage')",ROLE,ROLE);
        token="Bearer "+jwt.createToken(EDITOR,"139877"+EDITOR);
    }
    void grantEdit(){jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341001,'edit')",ROLE);}
    void edit(Map<String,Object> body,int code)throws Exception{mvc.perform(put("/system/user/edit").param("moduleId","341001").header("Authorization",token).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))).andExpect(jsonPath("$.code").value(code));}

    @Test void editingRequiresItsOwnGrantAndOrdinaryManagementDoesNotIncludeIt()throws Exception{
        edit(Map.of("userId",TARGET,"nickName","不应成功"),403);
        assertEquals("成员"+TARGET,jdbc.queryForObject("SELECT nick_name FROM sys_user WHERE user_id=?",String.class,TARGET));
        grantEdit();edit(Map.of("userId",TARGET,"nickName","已修改成员"),200);
        assertEquals("已修改成员",jdbc.queryForObject("SELECT nick_name FROM sys_user WHERE user_id=?",String.class,TARGET));
    }
    @Test void basicInformationUpdatesPreserveOmittedFieldsAndAllAssignments()throws Exception{
        grantEdit();var before=jdbc.queryForMap("SELECT dept_id,user_name,status,email,sex,remark FROM sys_user WHERE user_id=?",TARGET);
        var roles=jdbc.queryForList("SELECT role_id FROM sys_user_role WHERE user_id=?",Long.class,TARGET);
        edit(Map.of("userId",TARGET,"nickName","新名字","phonenumber","13987710001"),200);
        assertEquals(before,jdbc.queryForMap("SELECT dept_id,user_name,status,email,sex,remark FROM sys_user WHERE user_id=?",TARGET));
        assertEquals(roles,jdbc.queryForList("SELECT role_id FROM sys_user_role WHERE user_id=?",Long.class,TARGET));
        assertEquals("13987710001",jdbc.queryForObject("SELECT phonenumber FROM sys_user WHERE user_id=?",String.class,TARGET));
    }
    @Test void loginAndProfileGrantsAreIndependent() throws Exception {
        // The shared business test fixture enables login by default. This toggle starts closed.
        jdbc.update("UPDATE sys_user SET login_enabled=0 WHERE user_id=?", TARGET);
        var toggle = Map.<String,Object>of("userId",TARGET,"loginEnabled",1,"expectedLoginEnabled",0);
        grantEdit();
        edit(toggle,403);
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=? AND action_code='edit'", ROLE);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341001,'login_manage')", ROLE);
        var mixed = new LinkedHashMap<>(toggle);
        mixed.put("nickName","不可修改");
        edit(mixed,403);
        edit(toggle,200);
        edit(toggle,409);
    }
    @Test void invalidOrPrivilegedFieldsCannotPartiallyChangeAMember()throws Exception{
        grantEdit();var before=jdbc.queryForMap("SELECT * FROM sys_user WHERE user_id=?",TARGET);
        for(var extra:List.<Map<String,Object>>of(Map.of("roleIds",List.of(1)),Map.of("deptId",324),Map.of("status","1"),Map.of("baseAmount",99999),Map.of("password","bad"),Map.of("userName","bad"),Map.of("email","invalid"),Map.of("phonenumber","139877"+EDITOR))){
            var body=new LinkedHashMap<String,Object>(Map.of("userId",TARGET,"nickName","不应保存"));body.putAll(extra);edit(body,400);
            assertEquals(before,jdbc.queryForMap("SELECT * FROM sys_user WHERE user_id=?",TARGET));
        }
    }
    @Test void accessScopeTenantAndSelectedModuleAreEnforced()throws Exception{
        grantEdit();jdbc.update("UPDATE sys_role SET data_scope='5' WHERE role_id=?",ROLE);
        edit(Map.of("userId",TARGET,"nickName","不可见成员"),403);
        edit(Map.of("userId",EDITOR,"email","editor@example.com"),200);
        jdbc.update("UPDATE sys_role SET data_scope='1' WHERE role_id=?",ROLE);
        jdbc.update("UPDATE sys_user SET tenant_id=2 WHERE user_id=?",TARGET);
        edit(Map.of("userId",TARGET,"nickName","跨企业"),403);
        mvc.perform(put("/system/user/edit").param("moduleId","340782").header("Authorization",token)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("userId",EDITOR,"nickName","跨模块"))))
                .andExpect(jsonPath("$.code").value(403));
    }
    @Test void superAdministratorNeedsNoGrantButTheFixedSystemAccountIsProtected()throws Exception{
        String username=jdbc.queryForObject("SELECT user_name FROM sys_user WHERE user_id=1",String.class);
        token="Bearer "+jwt.createToken(1L,username);
        edit(Map.of("userId",TARGET,"email","admin-edit@example.com"),200);
        edit(Map.of("userId",1,"nickName","修改固定账号"),403);
    }
    @Test void identitySuggestionsRequireEditAndContainOnlyActiveRoleNamesInThisCompany()throws Exception{
        mvc.perform(get("/system/user/member-identity-options").param("moduleId","341001").header("Authorization",token)).andExpect(jsonPath("$.code").value(403));
        grantEdit();
        jdbc.update("INSERT INTO sys_role(role_id,tenant_id,role_name,role_key,status,del_flag) VALUES(99141,1,'身份候选','identity_option','0','0'),(99142,1,'停用身份','identity_disabled','1','0'),(99143,2,'外企身份','identity_foreign','0','0')");
        var response=mvc.perform(get("/system/user/member-identity-options").param("moduleId","341001").header("Authorization",token)).andExpect(jsonPath("$.code").value(200)).andReturn();
        var options=json.readTree(response.getResponse().getContentAsByteArray()).path("data");
        assertTrue(options.toString().contains("身份候选"));assertFalse(options.toString().contains("停用身份"));assertFalse(options.toString().contains("外企身份"));
    }
    @Test void choosingOrTypingAnIdentityDoesNotChangeRolesOrTheDepartmentSupervisor()throws Exception{
        grantEdit();var roles=jdbc.queryForList("SELECT role_id FROM sys_user_role WHERE user_id=?",Long.class,TARGET);
        var principals=jdbc.queryForList("SELECT * FROM sys_dept_principal ORDER BY dept_id");
        edit(Map.of("userId",TARGET,"departmentIdentity"," 人事经理 ","email","identity@example.com"),200);
        assertEquals("人事经理",jdbc.queryForObject("SELECT department_identity FROM sys_user WHERE user_id=?",String.class,TARGET));
        edit(Map.of("userId",TARGET,"departmentIdentity","自定义部门称谓"),200);
        assertEquals("自定义部门称谓",jdbc.queryForObject("SELECT department_identity FROM sys_user WHERE user_id=?",String.class,TARGET));
        assertEquals(roles,jdbc.queryForList("SELECT role_id FROM sys_user_role WHERE user_id=?",Long.class,TARGET));
        assertEquals(principals,jdbc.queryForList("SELECT * FROM sys_dept_principal ORDER BY dept_id"));
        edit(Map.of("userId",TARGET,"departmentIdentity","长".repeat(65)),400);
    }
}
