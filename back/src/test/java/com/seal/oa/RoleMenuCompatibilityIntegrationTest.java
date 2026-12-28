package com.seal.oa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:role_menu_compat;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class RoleMenuCompatibilityIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper json;

    private ResultActions tree(String admin) throws Exception {
        return mvc.perform(get("/app/user/roleMenuTree").param("roleId","9901").header("Authorization",admin))
                .andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.menus").isNotEmpty());
    }

    private ResultActions save(String admin, List<?> modules, List<Integer> targets) throws Exception {
        var body = Map.of("roleId",9901,"tenantModuleIds",modules,"assignableRoleIds",targets,"dataScope","3");
        return mvc.perform(post("/app/user/addModule").header("Authorization",admin)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)));
    }

    @Test
    void moduleGrantsWorkWithoutDelegationAndTheTableIsDetectedAfterUpgrade() throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertEquals("jdbc:h2:mem:role_menu_compat", connection.getMetaData().getURL());
        }
        jdbc.execute("ALTER TABLE sys_role_assignable_role RENAME TO pending_role_delegation");
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key) VALUES (9901,'模块测试','menu_test'),(9902,'目标角色','target_test')");
        jdbc.update("UPDATE sys_user SET login_enabled=1 WHERE user_id=4");
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(4,9901)");
        String admin = "Bearer " + jwt.createToken(1L,"admin");
        String member = "Bearer " + jwt.createToken(4L,"member");
        tree(admin).andExpect(jsonPath("$.roleDelegationAvailable").value(false))
                .andExpect(jsonPath("$.assignableRoleIds").isEmpty()).andExpect(jsonPath("$.roleOptions").isEmpty());
        save(admin, List.of(340352), List.of()).andExpect(jsonPath("$.code").value(200));
        var delegation = List.of(340782,"action:340782:assign_roles");
        save(admin, delegation, List.of(9902)).andExpect(jsonPath("$.code").value(409));
        tree(admin).andExpect(jsonPath("$.checkedKeys[0]").value(340352)).andExpect(jsonPath("$.dataScope").value("3"));
        save(admin, delegation, List.of()).andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/system/user/assignable-roles").header("Authorization",member))
                .andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(put("/system/user/roles").header("Authorization",member).contentType(MediaType.APPLICATION_JSON)
                .content("{\"userIds\":[4],\"roleIds\":[9902]}")).andExpect(jsonPath("$.code").value(403));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sys_user_role WHERE role_id=9902", Integer.class));

        jdbc.execute("ALTER TABLE pending_role_delegation RENAME TO sys_role_assignable_role");
        save(admin, delegation, List.of(9902)).andExpect(jsonPath("$.code").value(200));
        tree(admin).andExpect(jsonPath("$.roleDelegationAvailable").value(true))
                .andExpect(jsonPath("$.assignableRoleIds[0]").value(9902)).andExpect(jsonPath("$.roleOptions").isNotEmpty());
        save(admin, List.of(340352), List.of()).andExpect(jsonPath("$.code").value(200));
        tree(admin).andExpect(jsonPath("$.assignableRoleIds").isEmpty());
    }
}
