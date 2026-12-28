package com.seal.oa.oa;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiResult;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.lowcode.LowCodeWorkflowService;
import com.seal.oa.system.SystemService;
import com.seal.oa.workflow.ApprovalWorkOrderService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;

@RestController
public class ActivityController {

    private final JdbcTemplate jdbc;
    private final ParityRecordService parityRecords;
    private final LowCodeWorkflowService workflowService;
    private final ApprovalWorkOrderService workOrders;
    private final SystemService system;

    public ActivityController(
            JdbcTemplate jdbc,
            ParityRecordService parityRecords,
            LowCodeWorkflowService workflowService,
            ApprovalWorkOrderService workOrders,
            SystemService system
    ) {
        this.jdbc = jdbc;
        this.parityRecords = parityRecords;
        this.workflowService = workflowService;
        this.workOrders = workOrders;
        this.system = system;
    }

    @GetMapping("/project/activity/taskWaitList")
    @com.seal.oa.workflow.PendingWorkflowView({"task"}) public Map<String, Object> waitingTasks(@RequestParam(defaultValue = "1") int pageNum,
                                            @RequestParam(defaultValue = "10") int pageSize,
                                            @RequestParam Map<String, String> query) {
        if ("contract".equals(query.get("businessCategory")) || !value(query.get("queryAll"), "").isBlank()) {
            return filteredWaitingTasksPage(pageNum, pageSize, query);
        }
        return tasksByStatus("todo", pageNum, pageSize);
    }

    @GetMapping("/project/activity/taskDoneList")
    public Map<String, Object> completedTasks(@RequestParam(defaultValue = "1") int pageNum,
                                              @RequestParam(defaultValue = "10") int pageSize) {
        return tasksByStatus("done", pageNum, pageSize);
    }

    @GetMapping({"/project/activity/taskCopyList", "/activiti/mongoWorkflow/taskCopyList"})
    public Map<String, Object> copiedTasks(@RequestParam(defaultValue = "1") int pageNum,
                                           @RequestParam(defaultValue = "10") int pageSize,
                                           @RequestParam(defaultValue = "") String queryAll) {
        return workflowService.copyPage(AuthContext.userId(), pageNum, pageSize, queryAll);
    }

    @GetMapping("/project/activity/started")
    @com.seal.oa.workflow.PendingWorkflowView({"task"}) public Map<String, Object> startedTasks() {
        List<Map<String, Object>> rows = new ArrayList<>(JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT id, tenant_id, user_id, title, business_type, business_id,
                       process_instance_id, task_id, status, create_time
                FROM oa_todo
                WHERE user_id = ? AND process_instance_id IS NOT NULL
                  AND NOT EXISTS (
                      SELECT 1 FROM oa_process_instance i
                      WHERE i.id = oa_todo.process_instance_id
                  )
                ORDER BY id DESC
                """, AuthContext.userId())));
        rows.addAll(workflowService.tasks("start", AuthContext.userId()));
        rows.sort(com.seal.oa.common.ListOrder.newestFirst("createTime"));
        return ApiResult.page(rows, rows.size());
    }

    @PostMapping("/project/activity/withdraw")
    public Map<String, Object> withdrawStartedTask(@RequestBody Map<String, Object> body) {
        return ApiResult.ok(workOrders.withdrawAsSubmitter(system.requireCurrentUser(),
                String.valueOf(body.getOrDefault("instanceId", "")), body));
    }

    @PostMapping({"/project/activity/complete", "/project/activity/end/process",
            "/project/activity/back", "/project/activity/delegate"})
    public Map<String, Object> completeTask(
            @RequestBody Map<String, Object> body,
            HttpServletRequest request
    ) {
        if (request.getRequestURI().endsWith("/delegate")
                && workflowService.isContractApprovalTask(value(body.get("taskId"), ""))) {
            throw new ApiException(409, "合同审批须按已发布流程的节点办理，暂不支持临时转办");
        }
        long protectedId = number(body.get("todoId"), number(body.get("id"), 0L));
        List<String> protectedTypes = jdbc.queryForList(
                "SELECT business_type FROM oa_todo WHERE id = ? OR task_id = ?", String.class, protectedId, value(body.get("taskId"), ""));
        if (protectedTypes.contains(CustomerFollowupReminderService.BUSINESS_TYPE)) {
            throw new ApiException(409, "请进入客户列表新增跟进，跟进保存成功后待办自动完成");
        }
        if (protectedTypes.contains("deliveryProject")) throw new ApiException(409,"请进入项目台账确认接单，接单成功后待办自动完成");
        if(protectedTypes.contains("deliveryProjectLaunch"))throw new ApiException(409,"请由项目负责人进入项目空间提交办理，查看提醒不会自动提交");
        if (protectedTypes.contains("workflowExecution")) throw new ApiException(409,"请进入执行待办确认办理完成");
        if (protectedTypes.contains(BusinessFollowupReminderService.BUSINESS_TYPE)) {
            throw new ApiException(409, "请进入商机推进阶段，保存成功后待办自动完成");
        }
        if (protectedTypes.stream().anyMatch(type -> List.of("hrPayroll","hrPayslip","hrHandover").contains(type)))
            throw new ApiException(409, "请进入对应人事业务办理，发放、交接或查看工资条后待办自动完成");
        if (protectedTypes.stream().anyMatch(type -> "crmRisk".equals(type) || "crmContractApproval".equals(type))) {
            throw new ApiException(409, "客户风险请处理对应业务，历史合同审批请在待办详情办理，完成后待办自动关闭");
        }
        if ("lowcode".equals(value(body.get("type"), ""))
                || workflowService.isManagedTask(
                        value(body.get("taskId"), ""),
                        value(body.get("instanceId"), "")
                )) {
            Map<String, Object> completion = new LinkedHashMap<>(body);
            if (body.get("variablesStr") != null) {
                completion.put("variables", value(body.get("variablesStr"), "{}"));
            } else if (body.get("variables") instanceof Map<?, ?> supplied) {
                Map<String, Object> variables = new LinkedHashMap<>();
                supplied.forEach((key, value) -> variables.put(String.valueOf(key), value));
                variables.putIfAbsent("comment", value(body.get("comment"), "同意"));
                if (request.getRequestURI().endsWith("/back") || request.getRequestURI().endsWith("/end/process")) {
                    variables.put("pass", false);
                } else {
                    variables.putIfAbsent("pass", true);
                }
                completion.put("variables", variables);
            } else {
                Map<String, Object> variables = new LinkedHashMap<>();
                variables.put("comment", value(body.get("comment"), "同意"));
                variables.put(
                        "pass",
                        request.getRequestURI().endsWith("/back")
                                || request.getRequestURI().endsWith("/end/process")
                                ? "false"
                                : "true"
                );
                completion.put("variables", variables);
            }
            return ApiResult.ok(workflowService.complete(completion, AuthContext.userId()));
        }
        long todoId = number(body.get("todoId"), number(body.get("id"), 0L));
        if (todoId > 0L) {
            jdbc.update("UPDATE oa_todo SET status = 'done' WHERE id = ?", todoId);
        }
        return ApiResult.ok();
    }

    private Map<String, Object> tasksByStatus(String status, int pageNum, int pageSize) {
        if ("todo".equals(status)) {
            return waitingTasksPage(pageNum, pageSize);
        }
        List<Map<String, Object>> rows = new ArrayList<>(JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT id, tenant_id, user_id, title, business_type, business_id,
                       process_instance_id, task_id, status, create_time
                FROM oa_todo
                WHERE user_id = ? AND status = ?
                  AND NOT EXISTS (
                      SELECT 1 FROM oa_process_instance i
                      WHERE i.id = oa_todo.process_instance_id
                  )
                ORDER BY id DESC
                """, AuthContext.userId(), status)));
        if ("todo".equals(status) || "done".equals(status)) {
            rows.addAll(workflowService.tasks(status, AuthContext.userId()));
        }
        if (rows.isEmpty() && "todo".equals(status)) {
            rows = parityRecords.rows("todo:wait:" + AuthContext.username());
        }
        rows.sort(com.seal.oa.common.ListOrder.newestFirst("createTime"));
        int total = rows.size();
        int safePage = Math.max(1, pageNum);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int from = Math.min((safePage - 1) * safeSize, total);
        int to = Math.min(from + safeSize, total);
        decorateCrmTasks(rows);
        return ApiResult.page(rows.subList(from, to), total);
    }

    private Map<String, Object> waitingTasksPage(int pageNum, int pageSize) {
        int safePage = Math.max(1, pageNum);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int candidateLimit = safePage * safeSize;
        Long legacyCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM oa_todo
                WHERE user_id = ? AND status = 'todo'
                  AND NOT EXISTS (
                      SELECT 1 FROM oa_process_instance i
                      WHERE i.id = oa_todo.process_instance_id
                  )
                """, Long.class, AuthContext.userId());
        List<Map<String, Object>> rows = new ArrayList<>(JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT id, tenant_id, user_id, title, business_type, business_id,
                       process_instance_id, task_id, status, create_time
                FROM oa_todo
                WHERE user_id = ? AND status = 'todo'
                  AND NOT EXISTS (
                      SELECT 1 FROM oa_process_instance i
                      WHERE i.id = oa_todo.process_instance_id
                  )
                ORDER BY create_time DESC, id DESC
                LIMIT ?
                """, AuthContext.userId(), candidateLimit)));
        rows.addAll(workflowService.tasks("todo", AuthContext.userId(), candidateLimit));
        rows.sort(com.seal.oa.common.ListOrder.newestFirst("createTime"));

        long total = (legacyCount == null ? 0L : legacyCount)
                + workflowService.waitingCount(AuthContext.userId());
        if (total == 0L) {
            rows = parityRecords.rows("todo:wait:" + AuthContext.username());
            total = rows.size();
        }
        int from = Math.min((safePage - 1) * safeSize, rows.size());
        int to = Math.min(from + safeSize, rows.size());
        decorateCrmTasks(rows);
        return ApiResult.page(rows.subList(from, to), total);
    }

    private Map<String, Object> filteredWaitingTasksPage(int pageNum, int pageSize, Map<String, String> query) {
        List<Map<String, Object>> rows = new ArrayList<>(JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT id, tenant_id, user_id, title, business_type, business_id,
                       process_instance_id, task_id, status, create_time
                FROM oa_todo
                WHERE user_id = ? AND status = 'todo'
                  AND NOT EXISTS (
                      SELECT 1 FROM oa_process_instance i WHERE i.id = oa_todo.process_instance_id
                  )
                ORDER BY create_time DESC, id DESC
                """, AuthContext.userId())));
        rows.addAll(workflowService.tasks("todo", AuthContext.userId()));
        if (rows.isEmpty()) rows = new ArrayList<>(parityRecords.rows("todo:wait:" + AuthContext.username()));
        rows.sort(com.seal.oa.common.ListOrder.newestFirst("createTime"));
        decorateCrmTasks(rows);
        int unfilteredTotal = rows.size();
        String keyword = value(query.get("queryAll"), "").trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> filtered = rows.stream()
                .filter(row -> !"contract".equals(query.get("businessCategory")) || isContractApproval(row))
                .filter(row -> keyword.isEmpty() || List.of("title", "processName", "taskName", "applyUserName", "form").stream()
                        .anyMatch(key -> value(row.get(key), "").toLowerCase(Locale.ROOT).contains(keyword)))
                .toList();
        int size = Math.min(100, Math.max(1, pageSize));
        int from = (int) Math.min((long) (Math.max(1, pageNum) - 1) * size, filtered.size());
        Map<String, Object> result = ApiResult.page(filtered.subList(from, Math.min(from + size, filtered.size())), filtered.size());
        result.put("unfilteredTotal", unfilteredTotal);
        return result;
    }

    private boolean isContractApproval(Map<String, Object> row) {
        if ("crmContractApproval".equals(row.get("businessType"))) return true;
        return "workflowAction".equals(row.get("businessType"))
                && row.get("form") instanceof Map<?, ?> form && number(form.get("contractId"), 0L) > 0;
    }

    private void decorateCrmTasks(List<Map<String, Object>> rows) {
        List<Map<String, Object>> opportunities = rows.stream().anyMatch(row -> BusinessFollowupReminderService.BUSINESS_TYPE.equals(row.get("businessType")))
                ? parityRecords.rows("/project/business/list") : List.of();
        for (Map<String, Object> row : rows) {
            String type = value(row.get("businessType"), "");
            if (BusinessFollowupReminderService.BUSINESS_TYPE.equals(type)) {
                long id = number(row.get("businessId"), 0L);
                Map<String, Object> source = opportunities.stream().filter(item -> number(item.get("id"), 0L) == id)
                        .findFirst().orElse(Map.of());
                Map<String, Object> form = new LinkedHashMap<>();
                form.put("businessId", id);
                form.put("title", row.get("title"));
                for (String key : List.of("name", "code", "customerId", "customerName", "expectedAmount", "createBy", "ownerUserId")) {
                    if (source.get(key) != null) form.put(key, source.get(key));
                }
                row.put("form", form);
                row.put("formId", id);
                row.put("type", row.get("status"));
                row.put("processName", "商机首次跟进");
                row.put("taskName", "请推进商机阶段");
                row.put("applyUserName", creatorName(source.get("createBy")));
                row.put("lastHistoricActivity", Map.of("comment", "", "assigneeName", ""));
                continue;
            }
            if ("deliveryProject".equals(type)) {
                row.put("form",Map.of("title",value(row.get("title"),""),"businessId",row.get("businessId")));
                row.put("formId",row.get("businessId")); row.put("processName","项目交付接单");
                row.put("taskName","进入项目确认接单"); row.put("applyUserName","项目管理");
                row.put("lastHistoricActivity",Map.of("comment","","assigneeName",""));
                continue;
            }
            if ("configuredBusinessNotice".equals(type) || "workflowNotice".equals(type)) {
                row.put("isRead", "done".equals(row.get("status")));
                row.put("form",Map.of("title",value(row.get("title"),"")));row.put("formId",row.get("businessId"));row.put("processName","业务提醒");row.put("taskName","查看业务进展");row.put("applyUserName","业务流程");row.put("lastHistoricActivity",Map.of("comment","","assigneeName",""));continue;
            }
            if("deliveryProjectLaunch".equals(type)){
                var projects=JdbcMaps.camelCase(jdbc.queryForList("SELECT p.id AS project_id,p.name AS project_name,p.code,p.create_by,u.nick_name AS creator_name,m.name AS customer_name,c.name AS contract_name FROM oa_delivery_project p JOIN oa_merchant m ON m.id=p.customer_id AND m.tenant_id=p.tenant_id JOIN oa_crm_contract c ON c.id=p.contract_id AND c.tenant_id=p.tenant_id LEFT JOIN sys_user u ON u.user_id=p.create_by AND u.tenant_id=p.tenant_id WHERE p.id=? AND p.tenant_id=? AND p.deleted=0",row.get("businessId"),system.requireCurrentUser().tenantId()));
                var form=projects.isEmpty()?new LinkedHashMap<String,Object>():new LinkedHashMap<>(projects.get(0));form.put("title",row.get("title"));form.put("name",form.getOrDefault("projectName",row.get("title")));form.put("instruction","请核对项目资料并提交项目办理；审批和办理按配置流程执行");
                row.put("form",form);row.put("formId",row.get("businessId"));row.put("processName","项目负责人业务提醒");row.put("taskName","核对资料并提交项目办理");row.put("applyUserName",form.getOrDefault("creatorName","项目管理"));row.put("lastHistoricActivity",Map.of("comment","","assigneeName",""));continue;
            }
            if (List.of("hrPayroll","hrPayslip","hrHandover").contains(type)) {
                row.put("form",Map.of("title",value(row.get("title"),""),"businessId",row.get("businessId")));
                row.put("formId",row.get("businessId"));
                row.put("processName","hrPayroll".equals(type)?"工资发放":"hrPayslip".equals(type)?"工资条查阅":"离职业务交接");
                row.put("taskName","进入业务办理"); row.put("applyUserName","人事管理");
                row.put("lastHistoricActivity",Map.of("comment","","assigneeName",""));
                continue;
            }
            boolean customerFollowup = CustomerFollowupReminderService.BUSINESS_TYPE.equals(type);
            if (!customerFollowup && !"crmRisk".equals(type) && !"crmContractApproval".equals(type)) continue;
            Map<String, Object> form = new LinkedHashMap<>();
            form.put("title", row.get("title"));
            long businessId = number(row.get("businessId"), 0L);
            if ("crmContractApproval".equals(type)) form.put("contractId", businessId);
            else {
                form.put("customerId", businessId);
                String taskId = value(row.get("taskId"), "");
                if (taskId.startsWith("crm-contract-")) {
                    String[] parts = taskId.split("-");
                    if (parts.length > 2) form.put("contractId", number(parts[2], 0L));
                }
            }
            row.put("form", form);
            row.put("formId", businessId);
            row.put("type", row.get("status"));
            row.put("processName", customerFollowup ? "客户首次跟进" : "crmRisk".equals(type) ? "客户风险提醒" : "合同审批");
            row.put("taskName", customerFollowup ? "请新增客户跟进" : "crmRisk".equals(type) ? "跟进处理" : "合同及收费审核");
            row.put("applyUserName", "客户与合同管理");
            if (customerFollowup) {
                List<Map<String, Object>> customers = jdbc.queryForList("SELECT serial, name, create_by FROM oa_merchant WHERE id = ?", businessId);
                if (!customers.isEmpty()) {
                    Map<String, Object> customer = customers.get(0);
                    form.put("name", customer.get("name"));
                    form.put("code", customer.get("serial"));
                    row.put("applyUserName", creatorName(customer.get("create_by")));
                }
            }
            row.put("lastHistoricActivity", Map.of("comment", "", "assigneeName", ""));
        }
    }

    private String creatorName(Object username) {
        String name = value(username, "");
        if (name.isBlank()) return "客户与合同管理";
        List<String> names = jdbc.queryForList("SELECT nick_name FROM sys_user WHERE user_name = ?", String.class, name);
        return names.isEmpty() || names.get(0) == null ? name : names.get(0);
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
}
