package com.seal.oa.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.JwtService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:system_settings;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","app.test.business-login-fixtures=false"})
@AutoConfigureMockMvc @Transactional
class SystemSettingsIntegrationTest {
    @Autowired MockMvc mvc; @Autowired JdbcTemplate jdbc; @Autowired ObjectMapper json; @Autowired JwtService jwt;
    @Autowired SystemSettingsService settings; @Autowired HrMemberService members; @Autowired PasswordEncoder encoder;
    String admin,member;
    @BeforeEach void setup(){
        admin="Bearer "+jwt.createToken(1L,jdbc.queryForObject("SELECT user_name FROM sys_user WHERE user_id=1",String.class));
        member="Bearer "+jwt.createToken(4L,jdbc.queryForObject("SELECT user_name FROM sys_user WHERE user_id=4",String.class));
        jdbc.update("UPDATE sys_user SET login_enabled=1 WHERE user_id=4");
    }
    void save(Map<String,Object> values){settings.save(Map.of("revision",settings.view().get("revision"),"values",values));}
    @Test void publicSettingsExposeOnlyTheLoginDisplayAndAdministrativeSettingsRequireSuperAdmin()throws Exception{
        save(Map.of("initialPassword","Initial567!","siteName","测试公司","loginNotice","维护公告","adminContact","内线123"));
        mvc.perform(get("/system/settings/public")).andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.siteName").value("测试公司")).andExpect(jsonPath("$.data.loginNotice").value("维护公告"))
                .andExpect(jsonPath("$.data.length()").value(3)).andExpect(jsonPath("$.data.initialPassword").doesNotExist());
        mvc.perform(get("/system/settings").header("Authorization",member)).andExpect(jsonPath("$.code").value(403));
        mvc.perform(put("/system/settings").header("Authorization",member).contentType(MediaType.APPLICATION_JSON).content("{\"revision\":1,\"values\":{\"siteName\":\"不可改\"}}"))
                .andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/system/settings").header("Authorization",admin)).andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.initialPasswordConfigured").value(true)).andExpect(jsonPath("$.data.initialPassword").doesNotExist());
    }
    @Test void defaultPasswordAppliesOnlyToFutureInvitesAndExplicitDefaultResets()throws Exception{
        String existing=jdbc.queryForObject("SELECT password FROM sys_user WHERE user_id=4",String.class);
        save(Map.of("initialPassword","Initial567!"));
        long created=members.invite(Map.of("nickName","新成员","phonenumber","13999987651","companyDirect",true),"admin");
        assertTrue(encoder.matches("Initial567!",jdbc.queryForObject("SELECT password FROM sys_user WHERE user_id=?",String.class,created)));
        assertEquals(0,jdbc.queryForObject("SELECT login_enabled FROM sys_user WHERE user_id=?",Integer.class,created));
        assertEquals(existing,jdbc.queryForObject("SELECT password FROM sys_user WHERE user_id=4",String.class));
        mvc.perform(put("/system/user/resetPwd").header("Authorization",admin).contentType(MediaType.APPLICATION_JSON).content("{\"userId\":4}"))
                .andExpect(jsonPath("$.code").value(200));
        assertTrue(encoder.matches("Initial567!",jdbc.queryForObject("SELECT password FROM sys_user WHERE user_id=4",String.class)));
        save(Map.of("siteName","只改名称"));assertTrue(encoder.matches("Initial567!",settings.initialPasswordHash()));
    }
    @Test void managedSettingsCannotBeReadAsPasswordsOrChangedThroughGenericParameters()throws Exception{
        save(Map.of("initialPassword","Initial567!"));
        String stored=jdbc.queryForObject("SELECT config_value FROM sys_config WHERE config_key=?",String.class,SystemSettingsService.PASSWORD_KEY);
        assertNotEquals("Initial567!",stored);assertTrue(encoder.matches("Initial567!",stored));
        Long id=jdbc.queryForObject("SELECT config_id FROM sys_config WHERE config_key=?",Long.class,SystemSettingsService.PASSWORD_KEY);
        mvc.perform(get("/system/config/configKey/"+SystemSettingsService.PASSWORD_KEY).header("Authorization",member)).andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/system/config/configKey/"+SystemSettingsService.PASSWORD_KEY.toUpperCase(java.util.Locale.ROOT)).header("Authorization",member)).andExpect(jsonPath("$.code").value(403));
        assertThrows(com.seal.oa.common.ApiException.class,()->SystemSettingsService.requireGenericWritable(" SYS.ACCOUNT.INITIALPASSWORDHASH "));
        mvc.perform(get("/system/config/"+id).header("Authorization",admin)).andExpect(jsonPath("$.data.configValue").value("***"));
        mvc.perform(put("/system/config").header("Authorization",admin).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("configId",id,"configKey","renamed.key","configValue","bad"))))
                .andExpect(jsonPath("$.code").value(409));
        mvc.perform(delete("/system/config/"+id).header("Authorization",admin)).andExpect(jsonPath("$.code").value(409));
        assertEquals(stored,jdbc.queryForObject("SELECT config_value FROM sys_config WHERE config_id=?",String.class,id));
    }
    @Test void validationAndRevisionConflictsDoNotPartiallySaveSettings(){
        var original=settings.view();
        assertThrows(com.seal.oa.common.ApiException.class,()->save(Map.of("siteName","不可部分保存","uploadMaxMb",51)));
        assertEquals(original,settings.view());
        save(Map.of("siteName","已更新"));
        assertThrows(com.seal.oa.common.ApiException.class,()->settings.save(Map.of("revision",original.get("revision"),"values",Map.of("siteName","旧页面"))));
        assertEquals("已更新",settings.view().get("siteName"));
    }
    @Test void sessionDurationAndUploadLimitAreEnforced()throws Exception{
        save(Map.of("sessionDays",2,"uploadMaxMb",1));
        String token=jwt.createToken(4L,"test");
        var payload=json.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
        assertEquals(2*86400L,payload.path("exp").asLong()-payload.path("iat").asLong());
        mvc.perform(multipart("/common/upload").file(new MockMultipartFile("file","large.txt","text/plain",new byte[1024*1024+1])).header("Authorization",admin))
                .andExpect(jsonPath("$.code").value(400));
    }
    @Test void existingDocumentParametersAndNewPageUseTheSameStorage()throws Exception{
        save(Map.of("docsEnabled",false,"docsTitle","公司手册"));
        mvc.perform(get("/auth/session").header("Authorization",admin))
                .andExpect(jsonPath("$.docs.enabled").value("false")).andExpect(jsonPath("$.docs.title").value("公司手册"));
        assertEquals("false",jdbc.queryForObject("SELECT config_value FROM sys_config WHERE config_key='sys.docs.enabled'",String.class));
    }
}
