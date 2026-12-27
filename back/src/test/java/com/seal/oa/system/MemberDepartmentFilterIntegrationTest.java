package com.seal.oa.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.JwtService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:member_subtree;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc @Transactional
class MemberDepartmentFilterIntegrationTest {
    @Autowired MockMvc mvc; @Autowired JdbcTemplate jdbc; @Autowired ObjectMapper json; @Autowired JwtService jwt;
    String admin;
    @BeforeEach void setup(){
        admin="Bearer "+jwt.createToken(1L,jdbc.queryForObject("SELECT user_name FROM sys_user WHERE user_id=1",String.class));
        jdbc.update("INSERT INTO sys_dept(dept_id,tenant_id,parent_id,ancestors,dept_name) VALUES(99200,1,0,'0','父部门'),(99201,1,99200,'0,99200','子部门'),(99202,1,99201,'0,99200,99201','孙部门'),(99203,1,0,'0','其他部门'),(99204,2,0,'0,99200','其他企业')");
        for(long id:List.of(99200L,99201L,99202L,99203L,99204L)){
            jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,phonenumber,password,login_enabled) SELECT ?,?,?,?,? ,?,password,1 FROM sys_user WHERE user_id=4",id,id==99204?2:1,id,"dept-member-"+id,"成员"+id,"139000"+id);
            jdbc.update("INSERT INTO oa_hr_employee(user_id,employee_no) VALUES(?,?)",id,"DEPT"+id);
        }
    }
    Set<Long> ids(String path,String token,boolean report)throws Exception{
        var response=mvc.perform(get(path).param("deptId","99200").param("pageSize","200").header("Authorization",token))
                .andExpect(jsonPath("$.code").value(200)).andReturn();
        var body=json.readTree(response.getResponse().getContentAsByteArray());
        var result=new HashSet<Long>();for(var row:body.path(report?"data":"rows"))result.add(row.path("userId").asLong());
        if(!report)assertEquals(result.size(),body.path("total").asInt());return result;
    }
    @Test void parentSelectionIncludesEveryLevelAndExportsExactlyTheSameMembers()throws Exception{
        var expected=Set.of(99200L,99201L,99202L);
        assertEquals(expected,ids("/system/user/list",admin,false));
        assertEquals(expected,ids("/project/hr/reports/employees",admin,true));
        mvc.perform(get("/system/user/list").param("deptId","99200").param("pageSize","1").param("pageNum","2").header("Authorization",admin))
                .andExpect(jsonPath("$.total").value(3)).andExpect(jsonPath("$.rows.length()").value(1));
    }
    @Test void roleAndLoginFiltersMatchAcrossListAndExport() throws Exception {
        jdbc.update("INSERT INTO sys_role(role_id,tenant_id,role_name,role_key) VALUES(99210,1,'测试角色','filter_test'),(99211,2,'其他企业角色','other_test')");
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(99200,99210),(99201,99210)");
        jdbc.update("UPDATE sys_user SET login_enabled=0 WHERE user_id=99201");
        assertEquals(Set.of(99200L,99202L),ids("/system/user/list?loginEnabled=1",admin,false));
        assertEquals(Set.of(99200L,99201L),ids("/system/user/list?roleId=99210",admin,false));
        assertEquals(Set.of(99202L),ids("/system/user/list?roleId=none",admin,false));
        String query="?loginEnabled=0&roleId=99210";
        assertEquals(Set.of(99201L),ids("/system/user/list"+query,admin,false));
        assertEquals(Set.of(99201L),ids("/project/hr/reports/employees"+query,admin,true));
        jdbc.update("UPDATE sys_user SET del_flag='2' WHERE user_id IN (99200,99201)");
        assertEquals(Set.of(99201L),ids("/system/user/dismiss_list"+query,admin,false));
        mvc.perform(get("/system/user/member-role-options").header("Authorization",admin))
                .andExpect(jsonPath("$.data[?(@.roleId == 99210)]").isNotEmpty())
                .andExpect(jsonPath("$.data[?(@.roleId == 99211)]").isEmpty());
    }
    @Test void subtreeFilteringDoesNotBroadenASelfOnlyRole()throws Exception{
        jdbc.update("INSERT INTO sys_role(role_id,tenant_id,role_name,role_key,data_scope) VALUES(99200,1,'只看本人','dept_self','5')");
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(99201,99200)");
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(99200,340782)");
        String token="Bearer "+jwt.createToken(99201L,"dept-member-99201");
        assertEquals(Set.of(99201L),ids("/system/user/list",token,false));
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(99202,99200)");
        assertEquals(Set.of(99201L),ids("/system/user/list?roleId=99200&loginEnabled=1",token,false));
        mvc.perform(get("/system/user/member-role-options").header("Authorization",token)).andExpect(jsonPath("$.code").value(200));
    }
    @Test void departedMembersUseTheSameSubtreeAndChildSelectionDoesNotIncludeItsParent()throws Exception{
        jdbc.update("UPDATE sys_user SET del_flag='2' WHERE user_id IN(99201,99202)");
        assertEquals(Set.of(99201L,99202L),ids("/system/user/dismiss_list",admin,false));
        var response=mvc.perform(get("/system/user/dismiss_list").param("deptId","99202").header("Authorization",admin))
                .andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.total").value(1)).andReturn();
        assertEquals(99202,json.readTree(response.getResponse().getContentAsByteArray()).path("rows").get(0).path("userId").asLong());
    }
}
