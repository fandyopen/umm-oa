package com.seal.oa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.JwtService;
import com.seal.oa.system.HrMemberService;
import com.seal.oa.system.MemberInformationMigration;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:member_login_policy;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","app.test.business-login-fixtures=false"})
@AutoConfigureMockMvc @Transactional
class MemberLoginIntegrationTest {
    @Autowired MockMvc mvc;@Autowired JdbcTemplate jdbc;@Autowired ObjectMapper json;@Autowired JwtService jwt;
    @Autowired HrMemberService members;@Autowired MemberInformationMigration migration;
    long user=4;String username;
    @BeforeEach void setup(){username=jdbc.queryForObject("SELECT user_name FROM sys_user WHERE user_id=?",String.class,user);}
    void login(String path,String agent,int code)throws Exception{
        var result=mvc.perform(post(path).header("User-Agent",agent).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username",username,"password","admin123123"))))
                .andExpect(jsonPath("$.code").value(code));
        if(code==403)result.andExpect(jsonPath("$.msg").value("该账号尚未开通登录权限，请联系管理员开通"))
                .andExpect(jsonPath("$.token").doesNotExist());
    }
    @Test void rolloutClosesExistingMembersWithoutDisablingEmploymentAndDoesNotRecloseOnRestart(){
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE user_id<>1 AND login_enabled<>0",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT login_enabled FROM sys_user WHERE user_id=1",Integer.class));
        assertEquals("0",jdbc.queryForObject("SELECT status FROM sys_user WHERE user_id=?",String.class,user));
        jdbc.update("UPDATE sys_user SET login_enabled=1 WHERE user_id=?",user);migration.run(null);
        assertEquals(1,jdbc.queryForObject("SELECT login_enabled FROM sys_user WHERE user_id=?",Integer.class,user));
    }
    @Test void bothPasswordEndpointsRejectClosedAccountsAcrossWebH5AndMiniProgram()throws Exception{
        for(String path:new String[]{"/login","/login/pwd"})for(String agent:new String[]{"Mozilla Chrome","Mobile H5","MicroMessenger MiniProgram"})login(path,agent,403);
        jdbc.update("UPDATE sys_user SET login_enabled=1 WHERE user_id=?",user);
        login("/login","Mobile H5",200);login("/login/pwd","MicroMessenger MiniProgram",200);
        jdbc.update("UPDATE sys_user SET status='1' WHERE user_id=?",user);login("/login","Chrome",500);
    }
    @Test void closingLoginInvalidatesExistingWebAndMobileSessions()throws Exception{
        jdbc.update("UPDATE sys_user SET login_enabled=1 WHERE user_id=?",user);
        String token="Bearer "+jwt.createToken(user,username);
        mvc.perform(get("/auth/session").header("Authorization",token)).andExpect(jsonPath("$.code").value(200));
        jdbc.update("UPDATE sys_user SET login_enabled=0 WHERE user_id=?",user);
        for(String path:new String[]{"/getInfo","/auth/session","/mobile/tasks/todo"})mvc.perform(get(path).header("Authorization",token)).andExpect(jsonPath("$.code").value(401));
    }
    @Test void newlyInvitedMembersDefaultToNoLoginEvenWithAValidInitialPassword()throws Exception{
        long created=members.invite(Map.of("deptId",324,"nickName","仅档案成员","phonenumber","13987650001"),"admin");
        assertEquals(0,jdbc.queryForObject("SELECT login_enabled FROM sys_user WHERE user_id=?",Integer.class,created));
        username="13987650001";login("/login","Mobile H5",403);
    }
    @Test void administratorCanEnableLoginWithTheMemberEditorAndTheFixedAdministratorCannotBeClosed()throws Exception{
        String admin=jdbc.queryForObject("SELECT user_name FROM sys_user WHERE user_id=1",String.class);
        String token="Bearer "+jwt.createToken(1L,admin);
        mvc.perform(put("/system/user/edit").param("moduleId","341001").header("Authorization",token).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("userId",user,"loginEnabled",1,"expectedLoginEnabled",0))))
                .andExpect(jsonPath("$.code").value(200));
        login("/login","Mobile H5",200);
        mvc.perform(put("/system/user/edit").param("moduleId","341001").header("Authorization",token).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("userId",user,"loginEnabled",0,"expectedLoginEnabled",0))))
                .andExpect(jsonPath("$.code").value(409));
        mvc.perform(put("/system/user/edit").param("moduleId","341001").header("Authorization",token).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("userId",1,"loginEnabled",0,"expectedLoginEnabled",1))))
                .andExpect(jsonPath("$.code").value(403));
        username=admin;login("/login","Chrome",200);
    }
}
