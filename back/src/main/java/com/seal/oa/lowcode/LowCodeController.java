package com.seal.oa.lowcode;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.ApiResult;
import com.seal.oa.common.JdbcGeneratedKeys;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.system.ModuleActionService;
import com.seal.oa.system.SystemService;
import com.seal.oa.system.WorkflowCatalogService;
import com.seal.oa.web.ModuleActionRequirement;
import com.seal.oa.web.RequiresAnyModuleAction;
import org.springframework.transaction.annotation.Transactional;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
public class LowCodeController {
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.workflow.BusinessReminderService reminders;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final LowCodeWorkflowService workflowService;
    private final ModuleFlowBindingService flowBindingService;
    private final ModuleActionService moduleActionService;
    private final SystemService systemService;
    private final WorkflowCatalogService catalog;
    private final com.seal.oa.system.WorkflowStartSettings starts;

    public LowCodeController(
            com.seal.oa.system.WorkflowStartSettings starts,
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            LowCodeWorkflowService workflowService,
            ModuleFlowBindingService flowBindingService,
            ModuleActionService moduleActionService,
            SystemService systemService,
            WorkflowCatalogService catalog
    ) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.workflowService = workflowService;
        this.flowBindingService = flowBindingService;
        this.moduleActionService = moduleActionService;
        this.systemService = systemService;
        this.catalog = catalog;
        this.starts = starts;
    }

    @GetMapping("/workflow/roles")
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340773L, action = "design"),
            @ModuleActionRequirement(moduleId = 340772L, action = "manage"),
            @ModuleActionRequirement(moduleId = 340772L, action = "workflow"),
            @ModuleActionRequirement(moduleId = 340771L, action = "manage")
    })
    public Map<String, Object> workflowRoles() {
        return ApiResult.ok(JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT role_id, role_name, role_key FROM sys_role
                WHERE tenant_id = ? AND status = '0' AND del_flag = '0'
                ORDER BY role_sort, role_id
                """, systemService.requireCurrentUser().tenantId())));
    }

    @GetMapping("/form/list")
    public Map<String, Object> formList(@RequestParam Map<String, String> query) {
        long tenantAppId = number(query.get("tenantAppId"), 0L);
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT form_key, parent_key, form_type, flow_name, icon, create_time
                FROM oa_form_definition
                WHERE (? = 0 OR tenant_app_id = ?)
                ORDER BY create_time, id
                """, tenantAppId, tenantAppId));
        Map<String, Map<String, Object>> nodes = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("id", row.get("formKey"));
            node.put("name", row.get("flowName"));
            node.put("type", row.get("formType"));
            node.put("icon", row.get("icon"));
            node.put("createTime", row.get("createTime"));
            node.put("children", new ArrayList<Map<String, Object>>());
            nodes.put(String.valueOf(row.get("formKey")), node);
        }
        List<Map<String, Object>> roots = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> node = nodes.get(String.valueOf(row.get("formKey")));
            String parentKey = row.get("parentKey") == null ? "" : String.valueOf(row.get("parentKey"));
            Map<String, Object> parent = nodes.get(parentKey);
            if (parent == null) {
                roots.add(node);
            } else {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> children = (List<Map<String, Object>>) parent.get("children");
                children.add(node);
            }
        }
        Map<String, Object> result = ApiResult.ok();
        result.put("entryList", roots);
        return result;
    }

    @PostMapping("/form/create")
    public Map<String, Object> createForm(@RequestBody Map<String, Object> body) {
        body=new LinkedHashMap<>(body);body.put("processData",reminders.editableProcess(object(body.get("processData")),systemService.requireCurrentUser().tenantId()));
        com.seal.oa.workflow.WorkflowHandlingForm.validateProcess(object(body.get("processData")));
        reminders.validateProcess(object(body.get("processData")),systemService.requireCurrentUser().tenantId());
        String formKey = UUID.randomUUID().toString().replace("-", "");
        Map<String, Object> basicSetting = object(body.get("basicSetting"));
        String flowName = value(basicSetting.get("flowName"), value(body.get("name"), "未命名表单"));
        String type = value(body.get("type"), "form");
        jdbc.update("""
                INSERT INTO oa_form_definition (
                    tenant_id, tenant_app_id, form_key, parent_key, form_type, flow_name,
                    icon, basic_setting, form_data, process_data, status, create_by
                ) VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'published', ?)
                """,
                number(body.get("tenantAppId"), 0L),
                formKey,
                parentKey(body.get("parentId")),
                type,
                flowName,
                number(basicSetting.get("flowImg"), 0L),
                json(basicSetting),
                json(body.getOrDefault("formData", Map.of())),
                json(body.getOrDefault("processData", Map.of())),
                AuthContext.username());
        Map<String, Object> result = ApiResult.ok(formKey);
        result.put("formId", formKey);
        return result;
    }

    @PostMapping("/form/detail")
    public Map<String, Object> formDetail(@RequestBody Map<String, Object> body) {
        Map<String, Object> row = requireForm(String.valueOf(body.get("formId")));
        return formResult(row);
    }

    @PostMapping("/form/update")
    public Map<String, Object> updateForm(@RequestBody Map<String, Object> body) {
        body=new LinkedHashMap<>(body);body.put("processData",reminders.editableProcess(object(body.get("processData")),systemService.requireCurrentUser().tenantId()));
        com.seal.oa.workflow.WorkflowHandlingForm.validateProcess(object(body.get("processData")));
        reminders.validateProcess(object(body.get("processData")),systemService.requireCurrentUser().tenantId());
        String formKey = String.valueOf(body.get("formId"));
        requireForm(formKey);
        Map<String, Object> basicSetting = object(body.get("basicSetting"));
        jdbc.update("""
                UPDATE oa_form_definition SET flow_name = ?, icon = ?, basic_setting = ?,
                    form_data = ?, process_data = ?, update_time = ?
                WHERE form_key = ?
                """,
                value(basicSetting.get("flowName"), "未命名表单"),
                number(basicSetting.get("flowImg"), 0L),
                json(basicSetting),
                json(body.getOrDefault("formData", Map.of())),
                json(body.getOrDefault("processData", Map.of())),
                Timestamp.valueOf(LocalDateTime.now()),
                formKey);
        return ApiResult.ok(formKey);
    }

    @PostMapping("/form/remove")
    public Map<String, Object> removeForm(@RequestBody Map<String, Object> body) {
        String formKey = String.valueOf(body.get("formId"));
        jdbc.update("DELETE FROM oa_form_definition WHERE form_key = ? OR parent_key = ?", formKey, formKey);
        jdbc.update("DELETE FROM oa_form_submission WHERE form_key = ?", formKey);
        return ApiResult.ok();
    }

    @PostMapping("/data/create")
    public Map<String, Object> createData(@RequestBody Map<String, Object> body) {
        String key = value(body.get("formId"), "");
        starts.requireStart(systemService.requireCurrentUser(),"form:" + key,"form:" + key);
        Long id = JdbcGeneratedKeys.insert(jdbc, """
                INSERT INTO oa_form_submission (
                    tenant_id, tenant_app_id, form_key, data_json, create_by
                ) VALUES (1, ?, ?, ?, ?)
                """,
                "数据保存失败：未返回记录编号",
                number(body.get("tenantAppId"), 0L),
                value(body.get("formId"), ""),
                json(body.getOrDefault("fields", Map.of())),
                AuthContext.username());
        return ApiResult.ok(id);
    }

    @PostMapping("/data/find")
    @com.seal.oa.workflow.PendingWorkflowView({"lowcode"}) public Map<String, Object> findData(@RequestBody Map<String, Object> body) {
        String formKey = value(body.get("formId"), "");
        int pageSize = Math.min(Math.max((int) number(body.get("pageSize"), 10L), 1), 200);
        int pageNum = Math.max((int) number(body.get("pageNum"), 1L), 1);
        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM oa_form_submission WHERE form_key = ?",
                Long.class,
                formKey
        );
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT id, form_key, data_json, create_by, create_time
                FROM oa_form_submission WHERE form_key = ?
                ORDER BY create_time DESC,id DESC LIMIT ? OFFSET ?
                """, formKey, pageSize, (pageNum - 1) * pageSize));
        List<Map<String, Object>> data = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>(object(String.valueOf(row.get("dataJson"))));
            item.put("_id", row.get("id"));
            item.put("createBy", row.get("createBy"));
            item.put("createTime", row.get("createTime"));
            data.add(item);
        }
        Map<String, Object> result = ApiResult.ok();
        result.put("data", data);
        result.put("total", total == null ? 0 : total);
        result.put("header", formHeader(formKey));
        return result;
    }

    @PostMapping("/data/detail")
    @com.seal.oa.workflow.PendingWorkflowView({"lowcode"}) public Map<String, Object> dataDetail(@RequestBody Map<String, Object> body) {
        long dataId = number(body.get("dataId"), number(body.get("id"), 0L));
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT id, data_json, create_by, create_time FROM oa_form_submission WHERE id = ?",
                dataId));
        if (rows.isEmpty()) {
            throw new ApiException(404, "Form data not found");
        }
        Map<String, Object> result = ApiResult.ok();
        result.putAll(object(String.valueOf(rows.get(0).get("dataJson"))));
        result.put("_id", dataId);
        result.put("createBy", rows.get(0).get("createBy"));
        result.put("createTime", rows.get(0).get("createTime"));
        return result;
    }

    @PostMapping("/data/remove")
    public Map<String, Object> removeData(@RequestBody Map<String, Object> body) {
        jdbc.update("DELETE FROM oa_form_submission WHERE id = ?",
                number(body.get("dataId"), 0L));
        return ApiResult.ok();
    }

    @PostMapping("/activiti/mongo/setProcess")
    @Transactional
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340773L, action = "design"),
            @ModuleActionRequirement(moduleId = 340772L, action = "manage"),
            @ModuleActionRequirement(moduleId = 340772L, action = "workflow"),
            @ModuleActionRequirement(moduleId = 340771L, action = "manage")
    })
    public Map<String, Object> setProcess(@RequestBody Map<String, Object> body) {
        long tenantAppId = number(body.get("tenantAppId"), 1L);
        long menuId = number(body.get("menuId"), 0L);
        String actionCode = value(body.get("actionCode"), "page").trim();
        if (actionCode.isBlank()) {
            actionCode = "page";
        }
        boolean approvalEnabled = bool(body.get("approvalEnabled"), true);
        // Publishing a design must not open a pending application or revive a disabled one.
        if (menuId == com.seal.oa.system.ApplicationFlows.MODULE) {
            approvalEnabled = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT CASE WHEN start_enabled=1 THEN TRUE ELSE FALSE END FROM oa_workflow_setting
                    WHERE tenant_id=? AND flow_key=?
                    """, Boolean.class, systemService.requireCurrentUser().tenantId(), "button:1:" + menuId + ":" + actionCode));
        }
        if ("page".equals(actionCode)) throw new ApiException(400, "流程设计已调整到按钮级别，请选择具体按钮");
        requireDesignModule(menuId);
        body=new LinkedHashMap<>(body);body.put("processData",reminders.editableProcess(object(body.get("processData")),systemService.requireCurrentUser().tenantId()));
        // Keep lock order consistent with catalog association before inspecting the binding.
        jdbc.queryForList("SELECT module_id FROM sys_module WHERE module_id=? FOR UPDATE", menuId);
        Map<String, Object> linked = flowBindingService.binding(tenantAppId, menuId, actionCode);
        String linkedId = value(linked.get("processDesignId"), "");
        String requested = value(body.get("_id"), "");
        if (!requested.isBlank() && !requested.equals(linkedId)) throw new ApiException(409, "按钮流程关联已变化，请重新打开流程设计");
        if (catalog.contains(linkedId)) {
            moduleActionService.requireFlowDesign(menuId, actionCode);
            catalog.save(linkedId, body);
            Map<String, Object> result = ApiResult.ok(linkedId);
            result.put("workflowRevision", catalog.designer(linkedId).get("workflowRevision"));
            return result;
        }
        jdbc.queryForList("SELECT action_code FROM sys_module_action WHERE module_id = ? AND action_code = ? FOR UPDATE",
                menuId, actionCode);
        moduleActionService.requireFlowDesign(menuId, actionCode);
        String draftKey = tenantAppId + ":" + menuId + ":" + actionCode;
        if (bool(body.get("draft"), false)) {
            String payload = json(Map.of("processData", body.getOrDefault("processData", Map.of()),
                    "approvalEnabled", approvalEnabled));
            int saved = jdbc.update("UPDATE biz_record SET payload_json = ?, create_by = ?, update_time = CURRENT_TIMESTAMP WHERE module = 'lowcode:button-flow-draft' AND business_key = ?",
                    payload, AuthContext.username(), draftKey);
            if (saved == 0) jdbc.update("INSERT INTO biz_record (module, business_key, payload_json, create_by) VALUES ('lowcode:button-flow-draft', ?, ?, ?)",
                    draftKey, payload, AuthContext.username());
            return ApiResult.message("流程草稿已保存，已发布流程不受影响");
        }
        if (approvalEnabled) moduleActionService.requireWorkflowExecution(menuId, actionCode);
        com.seal.oa.delivery.ProjectSpaceOperationNotifications.validateDesign(menuId,actionCode,object(body.get("processData")));
        reminders.validateProcess(object(body.get("processData")),systemService.requireCurrentUser().tenantId());
        com.seal.oa.workflow.WorkflowHandlingForm.validateProcess(object(body.get("processData")));
        if(menuId==341807&&java.util.Set.of("submit","assign").contains(actionCode))com.seal.oa.delivery.HandoverSplitDefinition.validate(object(body.get("processData")),actionCode);
        String requestedId = value(body.get("_id"), "");
        Map<String, Object> currentBinding = flowBindingService.binding(tenantAppId, menuId, actionCode);
        if (!requestedId.isBlank() && !"null".equalsIgnoreCase(requestedId)
                && !requestedId.equals(String.valueOf(currentBinding.get("processDesignId")))) {
            throw new ApiException(409, "流程标识与当前按钮不匹配，请重新打开流程设计");
        }
        String processId = !requestedId.isBlank() && !"null".equalsIgnoreCase(requestedId)
                ? requestedId
                : "process-" + tenantAppId + "-" + menuId
                + ("page".equals(actionCode) ? "" : "-" + actionCode.replaceAll("[^a-zA-Z0-9_-]", "_"));
        int updated = jdbc.update("""
                UPDATE oa_process_design SET tenant_app_id = ?, menu_id = ?, menu_name = ?,
                    process_data = ?, status = 'published', create_by = ?, update_time = ?
                WHERE id = ?
                """,
                tenantAppId,
                menuId,
                value(body.get("menuName"), ""),
                json(body.getOrDefault("processData", Map.of())),
                AuthContext.username(),
                Timestamp.valueOf(LocalDateTime.now()),
                processId);
        if (updated == 0) {
            jdbc.update("""
                    INSERT INTO oa_process_design (
                        id, tenant_id, tenant_app_id, menu_id, menu_name, process_data,
                        status, create_by, update_time
                    ) VALUES (?, 1, ?, ?, ?, ?, 'published', ?, ?)
                    """,
                    processId,
                    tenantAppId,
                    menuId,
                    value(body.get("menuName"), ""),
                    json(body.getOrDefault("processData", Map.of())),
                    AuthContext.username(),
                    Timestamp.valueOf(LocalDateTime.now()));
        }
        flowBindingService.saveBinding(
                tenantAppId,
                menuId,
                actionCode,
                processId,
                approvalEnabled,
                AuthContext.username()
        );
        jdbc.update("DELETE FROM biz_record WHERE module = 'lowcode:button-flow-draft' AND business_key = ?", draftKey);
        return ApiResult.ok(processId);
    }

    @PostMapping("/activiti/mongo/detailProcess")
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340773L, action = "design"),
            @ModuleActionRequirement(moduleId = 340772L, action = "manage"),
            @ModuleActionRequirement(moduleId = 340772L, action = "workflow"),
            @ModuleActionRequirement(moduleId = 340771L, action = "manage")
    })
    public Map<String, Object> detailProcess(@RequestBody Map<String, Object> body) {
        long tenantAppId = number(body.get("tenantAppId"), 1L);
        long menuId = number(body.get("menuId"), 0L);
        String actionCode = value(body.get("actionCode"), "page").trim();
        if (actionCode.isBlank()) {
            actionCode = "page";
        }
        requireDesignModule(menuId);
        if (!"page".equals(actionCode)) moduleActionService.requireFlowDesign(menuId, actionCode);
        Map<String, Object> linked = flowBindingService.binding(tenantAppId, menuId, actionCode);
        String linkedId = value(linked.get("processDesignId"), "");
        if (catalog.contains(linkedId)) {
            Map<String, Object> result = ApiResult.ok();
            result.putAll(catalog.designer(linkedId));
            result.put("actionCode", actionCode);
            return result;
        }
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT d.id, d.process_data, d.menu_id, d.menu_name, d.update_time,
                       b.id AS binding_id, b.action_code, b.approval_enabled
                FROM oa_module_action_flow b
                JOIN oa_process_design d ON d.id = b.process_design_id
                WHERE b.tenant_app_id = ? AND b.module_id = ? AND b.action_code = ?
                ORDER BY b.update_time DESC LIMIT 1
                """, tenantAppId, menuId, actionCode));
        if (rows.isEmpty() && "page".equals(actionCode)) {
            rows = JdbcMaps.camelCase(jdbc.queryForList("""
                    SELECT id, process_data, menu_id, menu_name, update_time
                    FROM oa_process_design WHERE tenant_app_id = ? AND menu_id = ?
                      AND id = CONCAT('process-', ?, '-', ?)
                    ORDER BY update_time DESC LIMIT 1
                    """, tenantAppId, menuId, tenantAppId, menuId));
        }
        Map<String, Object> result = ApiResult.ok();
        if (!rows.isEmpty()) {
            result.put("_id", rows.get(0).get("id"));
            result.put("menuId", rows.get(0).get("menuId"));
            result.put("menuName", rows.get(0).get("menuName"));
            result.put("processData", object(String.valueOf(rows.get(0).get("processData"))));
            result.put("updateTime", rows.get(0).get("updateTime"));
            result.put("actionCode", actionCode);
            result.put("approvalEnabled", bool(rows.get(0).get("approvalEnabled"), true));
        }
        List<String> drafts = jdbc.queryForList("SELECT payload_json FROM biz_record WHERE module = 'lowcode:button-flow-draft' AND business_key = ? ORDER BY id DESC LIMIT 1",
                String.class, tenantAppId + ":" + menuId + ":" + actionCode);
        if (!drafts.isEmpty()) {
            result.putAll(object(drafts.get(0)));
            result.put("draft", true);
            result.put("actionCode", actionCode);
        }
        return result;
    }

    private void requireDesignModule(long moduleId) {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM sys_module WHERE module_id = ? AND tenant_id = ?",
                Long.class, moduleId, systemService.requireCurrentUser().tenantId());
        if (count == null || count == 0) throw new ApiException(404, "页面不存在或不属于当前企业");
    }

    @GetMapping("/activiti/mongoWorkflow/taskWaitCount")
    public Map<String, Object> taskWaitCount() {
        Map<String, Object> result = ApiResult.ok();
        result.put("taskWaitCount", workflowService.waitingCount(AuthContext.userId()));
        return result;
    }

    @GetMapping("/activiti/workflow/read/{workflowId}/{taskId}/{read}")
    public Map<String, Object> markTaskRead(
            @PathVariable String workflowId,
            @PathVariable String taskId,
            @PathVariable int read
    ) {
        return ApiResult.ok();
    }

    @GetMapping({"/activiti/mongoWorkflow/taskWaitList", "/activiti/mongoWorkflow/taskStartList",
            "/activiti/mongoWorkflow/taskDoneList"})
    @com.seal.oa.workflow.PendingWorkflowView({"task"}) public Map<String, Object> workflowTasks(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String kind = uri.endsWith("taskStartList")
                ? "start"
                : uri.endsWith("taskDoneList") ? "done" : "todo";
        List<Map<String, Object>> rows = workflowService.tasks(kind, AuthContext.userId());
        return ApiResult.page(rows, rows.size());
    }

    @PostMapping("/activiti/mongo/submitProcess")
    public Map<String, Object> submitProcess(@RequestBody Map<String, Object> body) {
        String key = value(body.get("formId"), "");
        starts.requireStart(systemService.requireCurrentUser(),"form:" + key,"form:" + key);
        return ApiResult.ok(workflowService.submit(
                body,
                AuthContext.userId(),
                AuthContext.username()
        ));
    }

    @PostMapping("/activiti/process/complete")
    public Map<String, Object> completeProcess(@RequestBody Map<String, Object> body) {
        return ApiResult.ok(workflowService.complete(body, AuthContext.userId()));
    }

    @PostMapping("/activiti/process/listHistory")
    public Map<String, Object> processHistory(@RequestBody Map<String, Object> body) {
        String instanceId = requireReadableInstance(value(body.get("processInstanceId"), ""));
        List<Map<String, Object>> rows = workflowService.history(instanceId);
        return ApiResult.page(rows, rows.size());
    }

    @GetMapping("/activiti/process/listFlowElementsValid")
    public Map<String, Object> processElements(@RequestParam String pProcessInstanceId) {
        return ApiResult.ok(workflowService.elements(requireReadableInstance(pProcessInstanceId)));
    }

    private String requireReadableInstance(String instanceId) {
        String id = instanceId.trim();
        if (id.isBlank()) throw new ApiException(400, "流程实例不能为空");
        SystemService.UserAccount user = systemService.requireCurrentUser();
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT tenant_id, starter_id, status, business_id FROM oa_process_instance WHERE id = ?
                  AND (process_key LIKE 'form:%' OR process_key LIKE 'business:%')
                """, id);
        if (rows.isEmpty() || number(rows.get(0).get("tenant_id"), 0L) != user.tenantId()) {
            throw new ApiException(404, "流程实例不存在");
        }
        boolean participant = number(rows.get(0).get("starter_id"), 0L) == user.userId()
                || jdbc.queryForObject("""
                    SELECT COUNT(*) FROM oa_process_task WHERE instance_id = ? AND assignee_id = ?
                    """, Long.class, id, user.userId()) > 0;
        // Execution recipients may never have been an approval/handling assignee.
        // Authorize only their exact, non-revoked execution task for this completed flow.
        if (!participant && "approved".equals(rows.get(0).get("status"))) {
            participant = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM oa_todo
                    WHERE tenant_id=? AND user_id=? AND business_type='workflowExecution'
                      AND business_id=? AND task_id=? AND status IN ('todo','done')
                    """, Long.class, user.tenantId(), user.userId(), rows.get(0).get("business_id"),
                    "workflow-execution:" + id) > 0;
        }
        if (!participant && !systemService.hasModuleAccess(user.userId(), com.seal.oa.workflow.ApprovalInboxService.MODULE)) {
            throw new ApiException(403, "无权查看该流程");
        }
        return id;
    }

    private Map<String, Object> formResult(Map<String, Object> row) {
        Map<String, Object> result = ApiResult.ok();
        result.put("_id", row.get("formKey"));
        result.put("id", row.get("formKey"));
        result.put("formId", row.get("formKey"));
        result.put("type", row.get("formType"));
        result.put("parentId", row.get("parentKey"));
        result.put("basicSetting", object(String.valueOf(row.get("basicSetting"))));
        result.put("formData", object(String.valueOf(row.get("formData"))));
        result.put("processData", object(String.valueOf(row.get("processData"))));
        result.put("createTime", row.get("createTime"));
        result.put("updateTime", row.get("updateTime"));
        return result;
    }

    private Map<String, Object> requireForm(String formKey) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT * FROM oa_form_definition WHERE form_key = ?
                """, formKey));
        if (rows.isEmpty()) {
            throw new ApiException(404, "Form not found");
        }
        return rows.get(0);
    }

    private List<Map<String, Object>> formHeader(String formKey) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT form_data FROM oa_form_definition WHERE form_key = ?", formKey);
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, Object> data = object(String.valueOf(rows.get(0).get("form_data")));
        Set<String> seen = new LinkedHashSet<>();
        List<Map<String, Object>> header = new ArrayList<>();
        collectFields(data.get("fields"), seen, header);
        return header;
    }

    private void collectFields(Object raw, Set<String> seen, List<Map<String, Object>> header) {
        if (!(raw instanceof List<?> fields)) {
            return;
        }
        for (Object item : fields) {
            if (item instanceof List<?> nested) {
                collectFields(nested, seen, header);
            } else if (item instanceof Map<?, ?> field) {
                String model = value(field.get("vModel"), value(field.get("prop"), ""));
                String label = value(field.get("label"), model);
                if (!model.isBlank() && seen.add(model)) {
                    header.add(Map.of("label", label, "vModel", model));
                }
            }
        }
    }

    private Map<String, Object> object(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((key, item) -> result.put(String.valueOf(key), item));
            return result;
        }
        if (value == null || String.valueOf(value).isBlank() || "null".equals(String.valueOf(value))) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(String.valueOf(value), new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception ignored) {
            return new LinkedHashMap<>();
        }
    }

    private String json(Object value) {
        if (value == null) {
            return "{}";
        }
        if (value instanceof String text) {
            return text;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception exception) {
            throw new ApiException(500, "Unable to serialize form data");
        }
    }

    private String parentKey(Object value) {
        String parent = value(value, "");
        return parent.isBlank() || "-1".equals(parent) ? null : parent;
    }

    private long number(Object value, long defaultValue) {
        try {
            return value instanceof Number number
                    ? number.longValue()
                    : Long.parseLong(String.valueOf(value));
        } catch (Exception ignored) {
            return defaultValue;
        }
    }

    private String value(Object value, String defaultValue) {
        return value == null ? defaultValue : String.valueOf(value);
    }

    private boolean bool(Object value, boolean defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        String text = String.valueOf(value);
        return "1".equals(text) || "true".equalsIgnoreCase(text) || "yes".equalsIgnoreCase(text);
    }
}
