package com.seal.oa.system;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:role_group_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@Transactional
class RoleGroupIntegrationTest {
    @Autowired RoleGroupService groups;
    @Autowired JdbcTemplate jdbc;
    @BeforeEach void setup(){AuthContext.set(new AuthContext.CurrentUser(1L,"13610316814"));}
    @AfterEach void clear(){AuthContext.clear();}
    long create(String name,long parent){return groups.save(Map.of("groupName",name,"parentId",parent));}
    long role(long tenant){
        long id=jdbc.queryForObject("SELECT COALESCE(MAX(role_id),0)+1 FROM sys_role",Long.class);
        jdbc.update("INSERT INTO sys_role(role_id,tenant_id,role_name,role_key,data_scope) VALUES(?,?,?,?,?)",id,tenant,"测试角色"+id,"group_test_"+id,"5");
        return id;
    }
    Map<String,Object> folder(long id){return groups.list().stream().filter(g->((Number)g.get("groupId")).longValue()==id).findFirst().orElseThrow();}
    @Test void renameAndNestedCreationPreserveRoleIdentityMembershipAndGrants(){
        long parent=create("项目分组",0),child=create("实施分组",parent),r=role(1);
        groups.assign(r,child);
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(4,?)",r);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341802)",r);
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'view_projects')",r);
        groups.save(Map.of("groupId",parent,"groupName","项目组新名称"));
        assertEquals("项目组新名称",folder(parent).get("groupName"));
        assertEquals(parent,((Number)folder(child).get("parentId")).longValue());
        groups.remove(parent,null);
        assertEquals(0L,((Number)folder(child).get("parentId")).longValue());
        assertEquals(child,jdbc.queryForObject("SELECT group_id FROM sys_role_group_member WHERE role_id=?",Long.class,r));
        groups.remove(child,null);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_group_member WHERE role_id=?",Integer.class,r));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role WHERE role_id=?",Integer.class,r));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_user_role WHERE role_id=?",Integer.class,r));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module_action WHERE role_id=?",Integer.class,r));
    }
    @Test void ungroupedCanBeRenamedOrGivenAChildAndClearedByMovingRoles(){
        long r=role(1);
        long parent=groups.save(Map.of("groupId",0,"groupName","公司角色","fromUngrouped",true));
        assertEquals(parent,jdbc.queryForObject("SELECT group_id FROM sys_role_group_member WHERE role_id=?",Long.class,r));
        long r2=role(1);
        long child=groups.save(Map.of("groupName","交付角色","parentId",0,"parentUngrouped",true));
        long actualParent=((Number)folder(child).get("parentId")).longValue();
        assertTrue(actualParent>0);
        assertEquals(actualParent,jdbc.queryForObject("SELECT group_id FROM sys_role_group_member WHERE role_id=?",Long.class,r2));
        long r3=role(1);
        assertThrows(ApiException.class,()->groups.remove(0,null));
        groups.remove(0,child);
        assertEquals(child,jdbc.queryForObject("SELECT group_id FROM sys_role_group_member WHERE role_id=?",Long.class,r3));
        assertTrue(groups.list().stream().noneMatch(g->Boolean.TRUE.equals(g.get("ungrouped"))));
    }
    @Test void preventsCyclesDuplicateNamesMissingGroupsAndForeignTenantTargets(){
        long parent=create("业务",0),child=create("销售",parent);
        assertEquals(409,assertThrows(ApiException.class,()->create("销售",parent)).code());
        assertEquals(400,assertThrows(ApiException.class,()->groups.save(Map.of("groupId",parent,"groupName","业务","parentId",child))).code());
        assertEquals(404,assertThrows(ApiException.class,()->groups.save(Map.of("groupId",999999,"groupName","不存在"))).code());
        long foreign=jdbc.queryForObject("SELECT MAX(group_id)+1 FROM sys_role_group",Long.class);
        jdbc.update("INSERT INTO sys_role_group(group_id,tenant_id,group_name) VALUES(?,2,'其他企业')",foreign);
        assertEquals(404,assertThrows(ApiException.class,()->create("不能创建",foreign)).code());
        assertEquals(404,assertThrows(ApiException.class,()->groups.remove(foreign,null)).code());
        assertTrue(groups.list().stream().noneMatch(g->((Number)g.get("groupId")).longValue()==foreign));
        assertEquals(404,assertThrows(ApiException.class,()->groups.assign(role(2),parent)).code());
    }
    @Test void assigningZeroActuallyRemovesAFormerGroupBinding(){
        long parent=create("待移出组",0),r=role(1);
        groups.assign(r,parent);
        groups.assign(r,0);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_group_member WHERE role_id=?",Integer.class,r));
        assertTrue(((List<Map<String,Object>>)folder(0).get("roles")).stream().anyMatch(row->((Number)row.get("roleId")).longValue()==r));
    }
}
