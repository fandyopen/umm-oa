package com.seal.oa;

import com.seal.oa.auth.JwtService;
import com.seal.oa.system.ModuleActionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:member_upgrade;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class MemberActionMigrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired ModuleActionService actions;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;

    private static final String MEMBER_ACTIONS = """
            module_id IN (340782, 341001) AND action_code IN ('assign_roles', 'member_delete', 'login_manage')
            """;

    @Test
    void upgradesAnOldDatabaseAndPreservesConfigurationOnRetry() throws Exception {
        var dataSource = jdbc.getDataSource();
        try (var connection = dataSource.getConnection()) {
            assertEquals("jdbc:h2:mem:member_upgrade", connection.getMetaData().getURL());
        }
        var migration = new ResourceDatabasePopulator(new ClassPathResource(
                "db/mysql/migrations/V20261228_001__member_action_permissions.sql"));
        jdbc.execute("DROP TABLE sys_role_assignable_role");
        jdbc.update("DELETE FROM sys_module_action WHERE " + MEMBER_ACTIONS);
        var grants = jdbc.queryForList("SELECT * FROM sys_role_module_action ORDER BY role_id, module_id, action_code");
        migration.execute(dataSource);

        mvc.perform(get("/app/user/roleMenuTree").param("roleId", "19")
                        .header("Authorization", "Bearer " + jwt.createToken(1L, "admin")))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.roleDelegationAvailable").value(true))
                .andExpect(jsonPath("$.menus..id", hasItems("action:340782:assign_roles",
                        "action:340782:member_delete", "action:340782:login_manage",
                        "action:341001:member_delete", "action:341001:login_manage")))
                .andExpect(jsonPath("$.menus..id", not(hasItem("action:341001:assign_roles"))));

        jdbc.update("INSERT INTO sys_role_assignable_role (role_id, target_role_id) VALUES (19, 26)");
        jdbc.update("UPDATE sys_module_action SET action_name='自定义名称',status='1' WHERE module_id=340782 AND action_code='member_delete'");
        jdbc.update("UPDATE sys_module_action SET status='2' WHERE module_id=341001 AND action_code='login_manage'");
        var settings = jdbc.queryForList("SELECT * FROM sys_module_action WHERE " + MEMBER_ACTIONS + " ORDER BY module_id, action_code");
        migration.execute(dataSource);
        assertEquals(settings, jdbc.queryForList("SELECT * FROM sys_module_action WHERE " + MEMBER_ACTIONS + " ORDER BY module_id, action_code"));
        assertEquals(grants, jdbc.queryForList("SELECT * FROM sys_role_module_action ORDER BY role_id, module_id, action_code"));
        assertEquals(26L, jdbc.queryForObject("SELECT target_role_id FROM sys_role_assignable_role WHERE role_id=19", Long.class));
    }

    @Test
    @Transactional
    void legacyModuleAccessDoesNotGrantNewMemberActions() {
        jdbc.update("UPDATE sys_module_action SET status='0' WHERE " + MEMBER_ACTIONS);
        jdbc.update("DELETE FROM sys_role_module_action");
        jdbc.update("INSERT INTO sys_role_module (role_id, module_id) VALUES (9901, 340782), (9901, 341001)");
        actions.bootstrap();
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module_action WHERE role_id=9901 AND action_code='edit'", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module_action WHERE " + MEMBER_ACTIONS, Integer.class));
    }
}
