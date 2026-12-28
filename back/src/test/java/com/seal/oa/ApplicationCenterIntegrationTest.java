package com.seal.oa;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.JwtService;
import com.seal.oa.system.ApplicationFlows;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:application_center;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@Transactional
class ApplicationCenterIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired JwtService jwt;
    String admin, employee;

    @BeforeEach void setup() {
        admin = "Bearer " + jwt.createToken(jdbc.queryForObject("SELECT user_id FROM sys_user WHERE user_name='13610316814'",Long.class), "13610316814");
        jdbc.update("INSERT INTO sys_dept(dept_id,tenant_id,parent_id,dept_name) VALUES (99181,1,0,'测试部'),(99182,1,99181,'测试组')");
        jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag,login_enabled) SELECT 99181,1,99182,'application-starter','申请人',password,'0','0',1 FROM sys_user WHERE user_id=4");
        employee="Bearer "+jwt.createToken(99181L,"application-starter");
    }

    JsonNode call(String token, MockHttpServletRequestBuilder request, Object body, int code) throws Exception {
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        var result = mvc.perform(request.header("Authorization",token)).andExpect(jsonPath("$.code").value(code)).andReturn();
        var response = json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return response.has("data") ? response.get("data") : response;
    }

    JsonNode setting(String code) throws Exception {
        for (var row : call(admin,get("/system/workflows"),null,200).path("rows"))
            if (row.path("key").asText().equals(code.equals("sign")?"entry:contract":"button:1:341901:"+code)) return row;
        throw new AssertionError(code);
    }

    Map<String,Object> edit(JsonNode row, boolean enabled) {
        var body = json.convertValue(row, new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>() {});
        body.put("expectedName",row.path("flowName").asText());
        body.put("startEnabled",enabled);
        return body;
    }

    JsonNode submit(String code, int status) throws Exception {
        return call(employee,post("/workflow/action/execute"),Map.of("moduleId",341901,"actionCode",code,
                "submissionKey","center-test-"+code,"payload",Map.of("reason","测试申请","details","申请说明")),status);
    }

    @Test void closedIsVisibleToAdminOnlyAndAutomaticCompletionIsRecorded() throws Exception {
        var pending = call(admin,get("/system/workflows").param("state","closed"),null,200);
        assertTrue(pending.path("statistics").path("closed").asInt()>=9);
        assertEquals(0,call(employee,get("/workflow/applications"),null,200).path("rows").size());
        for (var template : ApplicationFlows.TEMPLATES) {
            var row = setting(template.code());
            assertEquals("已关闭",row.path("stateLabel").asText());
            assertFalse(row.path("startEnabled").asBoolean());
            assertEquals("all",row.path("scopeType").asText());
        }
        assertEquals("已关闭",setting("sign").path("stateLabel").asText());
        submit("training",403);
        var body = edit(setting("training"),true);
        body.put("flowName","培训报名");
        call(employee,put("/system/workflows/settings"),body,403);
        call(admin,put("/system/workflows/settings"),body,200);
        call(admin,put("/system/workflows/settings"),body,409);
        var entry = call(employee,get("/workflow/applications"),null,200).path("rows").get(0);
        assertEquals("培训报名",entry.path("flowName").asText());
        assertEquals("自动通过",entry.path("mode").asText());
        assertEquals("待配置",setting("training").path("stateLabel").asText());
        assertTrue(setting("training").path("canStart").asBoolean());
        call(employee,put("/workflow/applications/favorite"),Map.of("key",entry.path("key").asText(),"selected",true),200);
        assertTrue(call(employee,get("/workflow/applications"),null,200).path("rows").get(0).path("favorite").asBoolean());
        assertFalse(call(admin,get("/workflow/applications"),null,200).path("rows").get(0).path("favorite").asBoolean());
        var result=submit("training",200);
        assertEquals("completed",result.path("status").asText());
        String id=result.path("instanceId").asText();
        assertEquals(id,submit("training",200).path("instanceId").asText());
        assertEquals("approved",jdbc.queryForObject("SELECT status FROM oa_process_instance WHERE starter_id=99181 AND id=?",String.class,id));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_process_task WHERE instance_id=? AND status='todo'",Integer.class,id));
        call(admin,put("/system/workflows/settings"),edit(setting("training"),false),200);
        assertEquals("已关闭",setting("training").path("stateLabel").asText());
        assertTrue(call(employee,get("/activiti/mongoWorkflow/taskStartList"),null,200).toString().contains(id));
    }

    @Test void businessNamesAreSearchableAndCustomSettingsTakePriority() throws Exception {
        var offer=setting("offer_issue");
        assertEquals("招聘管理",offer.path("category").asText());
        assertEquals("Offer 发放申请",offer.path("flowName").asText());
        assertEquals("合同签署申请",setting("sign").path("flowName").asText());
        assertEquals("合同管理",setting("sign").path("category").asText());
        assertEquals("已关闭",setting("sign").path("stateLabel").asText());
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1,workflow_name=NULL WHERE module_id=341005 AND action_code='submit'");
        var results = call(admin,get("/system/workflows").param("category","薪酬管理").param("keyword","工资管理 · 提交工资审批"),null,200);
        var payroll = results.path("rows").path(0);
        assertEquals("月度工资审批",payroll.path("flowName").asText());
        var edited = edit(payroll,payroll.path("startEnabled").asBoolean());
        edited.put("flowName","每月工资复核");
        edited.put("category","工资复核组");
        call(admin,put("/system/workflows/settings"),edited,200);
        var custom = call(admin,get("/system/workflows").param("category","工资复核组").param("keyword","每月工资"),null,200);
        assertEquals("每月工资复核",custom.path("rows").path(0).path("flowName").asText());
        assertEquals(payroll.path("key"),custom.path("rows").path(0).path("key"));
    }

    @Test void departmentTreeAndClosedStateAreCheckedAtSubmission() throws Exception {
        var body = edit(setting("seal"),true);
        body.put("scopeType","departments");
        call(admin,put("/system/workflows/settings"),body,400);
        body.put("deptIds",List.of(99181));
        body.put("includeChildren",false);
        call(admin,put("/system/workflows/settings"),body,200);
        submit("seal",403);
        assertEquals(0,call(employee,get("/workflow/applications"),null,200).path("rows").size());
        body = edit(setting("seal"),true);
        body.put("includeChildren",true);
        call(admin,put("/system/workflows/settings"),body,200);
        assertEquals(1,call(employee,get("/workflow/applications"),null,200).path("rows").size());
        jdbc.update("UPDATE sys_dept SET status='1' WHERE dept_id=99181");
        submit("seal",403);
        jdbc.update("UPDATE sys_dept SET status='0' WHERE dept_id=99181");
        call(admin,put("/system/workflows/settings"),edit(setting("seal"),false),200);
        submit("seal",403);
    }

    @Test void contractEntryReusesSigningWithoutOverwritingItsDefinition() throws Exception {
        call(admin,put("/system/workflows/settings"),edit(setting("sign"),true),200);
        var id = jdbc.queryForObject("SELECT process_design_id FROM oa_module_action_flow WHERE module_id=341201 AND action_code='sign'",String.class);
        assertEquals("unconfigured",setting("sign").path("state").asText());
        call(admin,put("/system/workflows/settings"),edit(setting("sign"),false),200);
        assertEquals(id,jdbc.queryForObject("SELECT process_design_id FROM oa_module_action_flow WHERE module_id=341201 AND action_code='sign' AND approval_enabled=1",String.class));
    }

    @Test void designingAndRenamingDoNotOpenTheEntryAndTurningItOffPreservesTasks() throws Exception {
        var row = setting("purchase");
        var settings = edit(row,false);
        settings.put("flowName","办公采购申请");
        call(admin,put("/system/workflows/settings"),settings,200);
        var process = Map.of("nodes",List.of(Map.of("type","start","id","start","name","发起人"),
                Map.of("type","approval","id","review","name","采购审批","approver","13610316814"),
                Map.of("type","end","id","end","name","结束")),
                "edges",List.of(Map.of("source","start","target","review"),Map.of("source","review","target","end")));
        call(admin,post("/activiti/mongo/setProcess"),Map.of("tenantAppId",1,"menuId",341901,
                "actionCode","purchase","approvalEnabled",true,"processData",process,"_id",row.path("processDesignId").asText()),200);
        row=setting("purchase");
        assertEquals("已关闭",row.path("stateLabel").asText());
        assertFalse(row.path("approvalEnabled").asBoolean());
        assertEquals("办公采购申请",row.path("flowName").asText());
        submit("purchase",403);
        call(admin,put("/system/workflows/settings"),edit(row,true),200);
        var request = submit("purchase",200);
        assertEquals("pendingApproval",request.path("status").asText());
        call(admin,put("/system/workflows/settings"),edit(setting("purchase"),false),200);
        assertEquals("todo",jdbc.queryForObject("SELECT status FROM oa_process_task WHERE id=?",String.class,request.path("taskId").asText()));
        assertEquals(0,call(employee,get("/workflow/applications"),null,200).path("rows").size());
    }

    @Test void offerIssueOnlyLinksOwnApprovedPayRequest() throws Exception {
        for (String action : List.of("offer_salary","offer_issue"))
            call(admin,put("/system/workflows/settings"),edit(setting(action),true),200);
        long salary=submit("offer_salary",200).path("requestId").asLong();
        assertEquals(1,call(employee,get("/workflow/applications/salary-options"),null,200).size());
        assertEquals(0,call(admin,get("/workflow/applications/salary-options"),null,200).size());
        var body=Map.of("moduleId",341901,"actionCode","offer_issue","payload",Map.of("reason","申请发放","salaryRequestId",salary));
        call(admin,post("/workflow/action/execute"),body,400);
        call(employee,post("/workflow/action/execute"),body,200);
    }
}
