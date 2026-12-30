package com.seal.oa.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.JwtService;
import com.seal.oa.common.ApiException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:system_settings;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","app.test.business-login-fixtures=false"})
@AutoConfigureMockMvc @Transactional
class SystemSettingsIntegrationTest {
    @TempDir static Path keys;
    @DynamicPropertySource static void configureKeys(DynamicPropertyRegistry properties) {
        properties.add("app.settings.password-key-file", () -> keys.resolve("display.key").toString());
    }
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
    @Autowired BusinessDepartmentMigration departmentMigration;

    @Test void businessDepartmentDefaultsAreSeededOnceAndNeverReboundByDisplayName() {
        jdbc.update("DELETE FROM sys_config WHERE config_key LIKE 'sys.business.departments.1.%'");
        jdbc.update("UPDATE sys_dept SET del_flag='2' WHERE dept_id IN (326,330)");
        jdbc.update("""
                INSERT INTO sys_dept(dept_id,tenant_id,parent_id,dept_name,dept_type,status,del_flag) VALUES
                (96101,1,0,'拓展部','internal','0','0'),(96102,1,0,'线索业务部','internal','0','0'),
                (96103,1,96101,'拓展部A组','internal','0','0'),(96104,1,96103,'下属小组','internal','0','0'),
                (96105,1,96101,'外包','outsourced','0','0'),(96106,1,96101,'停用组','internal','1','0'),
                (96107,1,96101,'已删除','internal','0','2'),(96108,2,96101,'其他公司','internal','0','0'),
                (96109,1,0,'项目管理部·','internal','0','0'),(96110,1,0,'招聘部','internal','0','0')
                """);
        departmentMigration.run(null);
        var business = new BusinessDepartments(jdbc,1);
        assertEquals(Set.of(96101L,96102L,96103L,96104L),business.ids(BusinessDepartments.Area.CUSTOMER));
        assertEquals(Set.of(96109L),business.ids(BusinessDepartments.Area.DELIVERY));
        assertEquals(Set.of(96110L),business.ids(BusinessDepartments.Area.RECRUITMENT));
        jdbc.update("UPDATE sys_dept SET dept_name='拓展一部' WHERE dept_id=96101");
        jdbc.update("UPDATE sys_dept SET del_flag='2' WHERE dept_id=96102");
        jdbc.update("INSERT INTO sys_dept(dept_id,tenant_id,dept_name) VALUES(96111,1,'线索业务部')");
        departmentMigration.run(null);
        business = new BusinessDepartments(jdbc,1);
        assertEquals(Set.of(96101L,96103L,96104L),business.ids(BusinessDepartments.Area.CUSTOMER));
        assertEquals("拓展一部",business.names(BusinessDepartments.Area.CUSTOMER));
        for(long invalid : List.of(96105L,96106L,96107L,96108L,96102L,
                jdbc.queryForObject("SELECT company_dept_id FROM sys_tenant WHERE tenant_id=1",Long.class))) {
            var current = business;
            assertThrows(ApiException.class,()->current.save(Map.of("customer",List.of(invalid))));
        }
        assertThrows(ApiException.class,()->SystemSettingsService.requireGenericWritable("sys.business.departments.1.customer"));
    }

    @Test void departmentSettingsUseAdminAndRevisionChecksAndAllowExplicitEmptyScope() throws Exception {
        var values=Map.of("businessDepartments",Map.of("customer",List.of(325,330,330),"delivery",List.of()));
        String body=json.writeValueAsString(Map.of("revision",settings.view().get("revision"),"values",values));
        mvc.perform(put("/system/settings").header("Authorization",member).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(jsonPath("$.code").value(403));
        mvc.perform(put("/system/settings").header("Authorization",admin).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.businessDepartments.selected.customer.length()").value(2))
                .andExpect(jsonPath("$.data.businessDepartments.selected.delivery.length()").value(0));
        mvc.perform(put("/system/settings").header("Authorization",admin).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(jsonPath("$.code").value(409));
        departmentMigration.run(null);
        var scope=new BusinessDepartments(jdbc,1);
        assertTrue(scope.ids(BusinessDepartments.Area.CUSTOMER).containsAll(Set.of(325L,330L,332L)));
        assertTrue(scope.ids(BusinessDepartments.Area.DELIVERY).isEmpty());
    }

    @Test void onlySuperAdminCanRevealTheCurrentTemplateOnDemand()throws Exception{
        save(Map.of("initialPassword","Initial567!"));
        String path="/system/settings/initial-password";
        String revision=settings.view().get("revision").toString();
        mvc.perform(get(path).param("revision",revision)).andExpect(jsonPath("$.code").value(401));
        mvc.perform(get(path).param("revision",revision).header("Authorization",member)).andExpect(jsonPath("$.code").value(403));
        mvc.perform(get(path).param("revision",revision).header("Authorization",admin))
                .andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.data").value("Initial567!"));

        save(Map.of("sessionDays",10));
        mvc.perform(get(path).param("revision",revision).header("Authorization",admin)).andExpect(jsonPath("$.code").value(409));
        assertEquals("Initial567!",settings.revealInitialPassword((long)settings.view().get("revision")));
        save(Map.of("initialPassword","Changed789!"));
        assertEquals("Changed789!",settings.revealInitialPassword((long)settings.view().get("revision")));
    }
    @Test void hashOnlySettingsStayUnchangedAndNeverRevealAnOlderTemplate(){
        jdbc.update("DELETE FROM sys_config WHERE config_key IN (?,?)",SystemSettingsService.PASSWORD_KEY,SystemSettingsService.PASSWORD_DISPLAY_KEY);
        assertTrue(encoder.matches(settings.revealInitialPassword((long)settings.view().get("revision")),settings.initialPasswordHash()));
        save(Map.of("initialPassword","Initial567!"));
        long revision=(long)settings.view().get("revision");
        String legacyHash=encoder.encode("Legacy789!");
        jdbc.update("UPDATE sys_config SET config_value=? WHERE config_key=?",legacyHash,SystemSettingsService.PASSWORD_KEY);
        assertThrows(ApiException.class,()->settings.revealInitialPassword(revision));
        jdbc.update("DELETE FROM sys_config WHERE config_key=?",SystemSettingsService.PASSWORD_DISPLAY_KEY);
        assertEquals(false,settings.view().get("initialPasswordViewable"));
        assertThrows(ApiException.class,()->settings.revealInitialPassword(revision));
        save(Map.of("sessionDays",12));
        assertEquals(legacyHash,settings.initialPasswordHash());
        assertThrows(ApiException.class,()->save(Map.of("initialPassword","short")));
        assertEquals(legacyHash,settings.initialPasswordHash());
    }
    @Test void viewingAfterRestartUsesTheSameKeyAndNeverReplacesAMissingKey(@TempDir Path other){
        save(Map.of("initialPassword","Initial567!"));
        String hash=settings.initialPasswordHash();
        String encrypted=settings.value(SystemSettingsService.PASSWORD_DISPLAY_KEY,"");
        var restarted=new InitialPasswordDisplay(keys.resolve("display.key").toString());
        assertEquals("Initial567!",restarted.decrypt(encrypted,hash));
        Path missing=other.resolve("missing.key");
        var anotherServer=new InitialPasswordDisplay(missing.toString());
        assertThrows(ApiException.class,()->anotherServer.decrypt(encrypted,hash));
        assertFalse(java.nio.file.Files.exists(missing));
        anotherServer.encrypt("Other567!",hash);
        assertThrows(ApiException.class,()->anotherServer.decrypt(encrypted,hash));
        assertEquals(hash,settings.initialPasswordHash());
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
        String displayKey=SystemSettingsService.PASSWORD_DISPLAY_KEY;
        String encrypted=settings.value(displayKey,"");
        assertFalse(encrypted.isBlank());
        assertFalse(encrypted.contains("Initial567!"));
        assertThrows(ApiException.class,()->SystemSettingsService.requireGenericWritable(displayKey));
        mvc.perform(get("/system/config/configKey/"+displayKey).header("Authorization",admin)).andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/system/config/list").param("configKey",displayKey).header("Authorization",admin))
                .andExpect(jsonPath("$.rows[0].configValue").value("***")).andExpect(jsonPath("$.rows[0].settingsManaged").value(true));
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
    @Test void themeSwitcherDefaultsToVisibleAndIsIndependentOfTheDocumentEntry() throws Exception {
        assertTrue(SystemSettingsService.managedKey("sys.theme.switcherEnabled"));
        assertThrows(ApiException.class, () -> save(Map.of("themeSwitcherEnabled", "false")));
        assertEquals(true, settings.view().get("themeSwitcherEnabled"));
        mvc.perform(get("/auth/session").header("Authorization",member))
                .andExpect(jsonPath("$.themeSwitcherEnabled").value(true));
        var body = json.writeValueAsString(Map.of("revision", settings.view().get("revision"),
                "values", Map.of("themeSwitcherEnabled", false, "docsEnabled", true)));
        mvc.perform(put("/system/settings").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.themeSwitcherEnabled").value(false));
        assertEquals(false, settings.view().get("themeSwitcherEnabled"));
        mvc.perform(get("/auth/session").header("Authorization",member))
                .andExpect(jsonPath("$.themeSwitcherEnabled").value(false))
                .andExpect(jsonPath("$.docs.enabled").value("true"));
        save(Map.of("themeSwitcherEnabled", true, "docsEnabled", false));
        mvc.perform(get("/auth/session").header("Authorization",member))
                .andExpect(jsonPath("$.themeSwitcherEnabled").value(true))
                .andExpect(jsonPath("$.docs.enabled").value("false"));
    }
    @Test void existingDocumentParametersAndNewPageUseTheSameStorage()throws Exception{
        save(Map.of("docsEnabled",false,"docsTitle","公司手册"));
        mvc.perform(get("/auth/session").header("Authorization",admin))
                .andExpect(jsonPath("$.docs.enabled").value("false")).andExpect(jsonPath("$.docs.title").value("公司手册"));
        assertEquals("false",jdbc.queryForObject("SELECT config_value FROM sys_config WHERE config_key='sys.docs.enabled'",String.class));
    }
}
