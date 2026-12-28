package com.seal.oa.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:user_profile;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1",
        "app.upload-dir=./.project-space-test-target/profile-uploads"})
@AutoConfigureMockMvc
@Transactional
class UserProfileIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired JwtService jwt;
    @Autowired PasswordEncoder encoder;
    String token;

    @BeforeEach void setup() {
        jdbc.update("UPDATE sys_user SET nick_name='真实姓名',email='real@example.com',sex='2',login_enabled=1 WHERE user_id=4");
        jdbc.update("DELETE FROM sys_user_role WHERE user_id=4");
        token="Bearer "+jwt.createToken(4L,jdbc.queryForObject("SELECT user_name FROM sys_user WHERE user_id=4",String.class));
    }

    @Test void profileAndSessionReturnRealSelfInformationWithoutRequiringMemberManagement() throws Exception {
        mvc.perform(get("/system/user/profile").header("Authorization",token))
                .andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.data.userId").value(4))
                .andExpect(jsonPath("$.data.nickName").value("真实姓名"))
                .andExpect(jsonPath("$.data.email").value("real@example.com"))
                .andExpect(jsonPath("$.data.sex").value("2")).andExpect(jsonPath("$.data.password").doesNotExist());
        mvc.perform(get("/getInfo").header("Authorization",token))
                .andExpect(jsonPath("$.user.email").value("real@example.com"));
        mvc.perform(get("/system/user/profile")).andExpect(jsonPath("$.code").value(401));
    }

    @Test void headerUsesTheCurrentMembersDepartmentAndProfilePositionBeforeTheAssignedPost() throws Exception {
        jdbc.update("UPDATE sys_user SET dept_id=(SELECT MIN(dept_id) FROM sys_dept WHERE tenant_id=1 AND del_flag='0'), department_identity='部门称谓' WHERE user_id=4");
        String dept = jdbc.queryForObject("SELECT d.dept_name FROM sys_user u JOIN sys_dept d ON d.dept_id=u.dept_id WHERE u.user_id=4", String.class);
        jdbc.update("DELETE FROM sys_user_post WHERE user_id=4");
        jdbc.update("INSERT INTO sys_post(post_id,post_name,post_code,status) VALUES (95101,'备用岗位','header_test','0')");
        jdbc.update("INSERT INTO sys_user_post(user_id,post_id) VALUES (4,95101)");
        jdbc.update("INSERT INTO oa_hr_employee(user_id,employee_no) SELECT 4,'HEADER-004' WHERE NOT EXISTS (SELECT 1 FROM oa_hr_employee WHERE user_id=4)");
        jdbc.update("UPDATE oa_hr_employee SET position_name='  项目经理  ' WHERE user_id=4");
        mvc.perform(get("/auth/session").header("Authorization", token))
                .andExpect(jsonPath("$.user.dept.deptName").value(dept))
                .andExpect(jsonPath("$.user.positionName").value("项目经理"))
                .andExpect(jsonPath("$.user.salaryDescription").doesNotExist());
        jdbc.update("UPDATE oa_hr_employee SET position_name=' ' WHERE user_id=4");
        mvc.perform(get("/auth/session").header("Authorization", token))
                .andExpect(jsonPath("$.user.positionName").value("备用岗位"));
        jdbc.update("UPDATE sys_post SET status='1' WHERE post_id=95101");
        mvc.perform(get("/auth/session").header("Authorization", token))
                .andExpect(jsonPath("$.user.positionName").value(""));
    }

    @Test void editingSelfUpdatesOnlyBasicFieldsAndRejectsPrivilegedFieldsAtomically() throws Exception {
        var protectedBefore=jdbc.queryForMap("SELECT dept_id,user_name,status,login_enabled,password FROM sys_user WHERE user_id=4");
        var otherBefore=jdbc.queryForMap("SELECT * FROM sys_user WHERE user_id=1");
        mvc.perform(put("/system/user/profile").header("Authorization",token).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("nickName","李明","email","new@example.com","sex","1"))))
                .andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.data.nickName").value("李明"));
        assertEquals(protectedBefore,jdbc.queryForMap("SELECT dept_id,user_name,status,login_enabled,password FROM sys_user WHERE user_id=4"));
        for(var extra:List.of(Map.of("userId",1),Map.of("loginEnabled",0),Map.of("roleIds",List.of(1)),Map.of("deptId",324))) {
            var body=new java.util.LinkedHashMap<String,Object>(Map.of("nickName","不应保存"));body.putAll(extra);
            mvc.perform(put("/system/user/profile").header("Authorization",token).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                    .andExpect(jsonPath("$.code").value(400));
        }
        assertEquals("李明",jdbc.queryForObject("SELECT nick_name FROM sys_user WHERE user_id=4",String.class));
        assertEquals(otherBefore,jdbc.queryForMap("SELECT * FROM sys_user WHERE user_id=1"));
    }

    @Test void invalidProfileDataDoesNotPartiallySave() throws Exception {
        String duplicate=jdbc.queryForObject("SELECT user_name FROM sys_user WHERE user_id=1",String.class);
        for(var extra:List.of(Map.of("email","bad"),Map.of("sex","3"),Map.of("phonenumber",duplicate),Map.of("nickName",""))) {
            var body=new java.util.LinkedHashMap<String,Object>(Map.of("nickName","不应保存"));body.putAll(extra);
            mvc.perform(put("/system/user/profile").header("Authorization",token).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                    .andExpect(jsonPath("$.code").value(400));
            assertEquals("真实姓名",jdbc.queryForObject("SELECT nick_name FROM sys_user WHERE user_id=4",String.class));
        }
    }

    @Test void passwordChangeRequiresOldPasswordAndValidatesNewPassword() throws Exception {
        String original=jdbc.queryForObject("SELECT password FROM sys_user WHERE user_id=4",String.class);
        for(var body:List.of(Map.of("oldPassword","incorrect","newPassword","NewPass123!"),Map.of("oldPassword","admin123123","newPassword","123456")))
            mvc.perform(put("/system/user/profile/updatePwd").header("Authorization",token).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                    .andExpect(jsonPath("$.code").value(400));
        assertEquals(original,jdbc.queryForObject("SELECT password FROM sys_user WHERE user_id=4",String.class));
        mvc.perform(put("/system/user/profile/updatePwd").header("Authorization",token).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("oldPassword","admin123123","newPassword","NewPass123!"))))
                .andExpect(jsonPath("$.code").value(200));
        assertTrue(encoder.matches("NewPass123!",jdbc.queryForObject("SELECT password FROM sys_user WHERE user_id=4",String.class)));
    }

    @Test void avatarOnlyAcceptsImagesAndUpdatesCurrentAccount() throws Exception {
        mvc.perform(multipart("/system/user/profile/avatar").file(new MockMultipartFile("avatarfile","bad.png","image/png","not an image".getBytes())).header("Authorization",token))
                .andExpect(jsonPath("$.code").value(400));
        var output=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(4,4,BufferedImage.TYPE_INT_RGB),"png",output);
        var response=mvc.perform(multipart("/system/user/profile/avatar").file(new MockMultipartFile("avatarfile","avatar.png","image/png",output.toByteArray())).header("Authorization",token))
                .andExpect(jsonPath("$.code").value(200)).andReturn();
        String url=json.readTree(response.getResponse().getContentAsByteArray()).path("imgUrl").asText();
        Path path=Path.of(".project-space-test-target/profile-uploads").resolve(url.substring("/profile/".length()));
        try {
            assertTrue(Files.isRegularFile(path));
            assertEquals(url,jdbc.queryForObject("SELECT avatar FROM sys_user WHERE user_id=4",String.class));
        } finally { Files.deleteIfExists(path); }
    }
}
