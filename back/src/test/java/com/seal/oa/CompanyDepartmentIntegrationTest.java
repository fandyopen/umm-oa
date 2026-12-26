package com.seal.oa;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.system.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:company_departments;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@Transactional
class CompanyDepartmentIntegrationTest {
    @Autowired JdbcTemplate jdbc;@Autowired CompanyDepartmentService companies;@Autowired SystemController controller;
    @BeforeEach void auth(){AuthContext.set(new AuthContext.CurrentUser(1L,"admin"));}
    @AfterEach void clear(){AuthContext.clear();}
    @Test void companyCreationWorksWhenLegacyIdIsDeletedAndInheritsTypesOnlyBelowDepartments(){
        long root=companies.root(1);if(root==322){jdbc.update("UPDATE sys_dept SET del_flag='2' WHERE dept_id=322");jdbc.update("UPDATE sys_tenant SET company_dept_id=NULL WHERE tenant_id=1");root=companies.normalize(1);}
        assertNotEquals(322,root);
        long department=((Number)controller.createDepartment(Map.of("deptName","外包项目测试","deptType","outsourced","parentId",root)).get("data")).longValue();
        long child=((Number)controller.createDepartment(Map.of("deptName","子部门测试","deptType","internal","parentId",department)).get("data")).longValue();
        assertEquals(root,jdbc.queryForObject("SELECT parent_id FROM sys_dept WHERE dept_id=?",Long.class,department));
        assertEquals("outsourced",jdbc.queryForObject("SELECT dept_type FROM sys_dept WHERE dept_id=?",String.class,child));
        assertEquals("0,"+root+","+department,jdbc.queryForObject("SELECT ancestors FROM sys_dept WHERE dept_id=?",String.class,child));
        assertEquals(root,controller.departments().get("companyDeptId"));
    }
    @Test void normalizationRetainsChildLinksEmployeeReferencesAndIsIdempotent(){
        assertTrue(CompanyDirectMembership.isLabel("无部门"));
        long root=companies.root(1);
        jdbc.update("INSERT INTO sys_dept(dept_id,tenant_id,parent_id,ancestors,dept_name,status,del_flag,dept_type) VALUES(99001,1,0,'0','测试一级','0','0','internal'),(99002,1,99001,'0,99001','测试二级','0','0','internal')");
        jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag) VALUES(99001,1,99002,'company-test','成员','unused','0','0')");
        companies.normalize(1);companies.normalize(1);
        assertEquals(root,jdbc.queryForObject("SELECT parent_id FROM sys_dept WHERE dept_id=99001",Long.class));
        assertEquals(99001L,jdbc.queryForObject("SELECT parent_id FROM sys_dept WHERE dept_id=99002",Long.class));
        assertEquals("0,"+root+",99001",jdbc.queryForObject("SELECT ancestors FROM sys_dept WHERE dept_id=99002",String.class));
        assertEquals(99002L,jdbc.queryForObject("SELECT dept_id FROM sys_user WHERE user_id=99001",Long.class));
        assertThrows(ApiException.class,()->controller.updateDepartment(Map.of("deptId",99001,"parentId",99002)));
        assertThrows(ApiException.class,()->controller.deleteDepartment(root));
        assertThrows(ApiException.class,()->controller.createDepartment(Map.of("deptName","不存在的上级","parentId",999999)));
    }
}
