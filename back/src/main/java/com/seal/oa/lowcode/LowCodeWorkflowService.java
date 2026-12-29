package com.seal.oa.lowcode;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.ApiResult;
import com.seal.oa.workflow.WorkflowActionRequestService;
import com.seal.oa.workflow.WorkflowApprovalContext;
import com.seal.oa.workflow.ApprovalDecisionService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class LowCodeWorkflowService {
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.workflow.BusinessReminderService reminders;

    private static final String PROCESS_PREFIX = "form:";
    private static final String BUSINESS_PREFIX = "business:";
    private static final String TASK_SEPARATOR = "::";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final ModuleFlowBindingService flowBindingService;
    private final WorkflowActionRequestService actionRequestService;
    private final ApprovalDecisionService decisions;
    private final com.seal.oa.workflow.WorkflowHandlingService handlingService;

    public LowCodeWorkflowService(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            ModuleFlowBindingService flowBindingService,
            WorkflowActionRequestService actionRequestService,
            ApprovalDecisionService decisions,
            com.seal.oa.workflow.WorkflowHandlingService handlingService
    ) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.flowBindingService = flowBindingService;
        this.actionRequestService = actionRequestService;
        this.decisions = decisions;
        this.handlingService = handlingService;
    }

    @Transactional
    public Map<String, Object> submit(
            Map<String, Object> body,
            Long starterId,
            String starterUsername
    ) {
        String formKey = value(body.get("formId"), "");
        long dataId = number(body.get("dataId"), 0L);
        if (formKey.isBlank() || dataId <= 0L) {
            throw new ApiException(400, "表单或表单数据不能为空");
        }

        Map<String, Object> form = form(formKey);
        if (!"flow".equals(value(form.get("form_type"), ""))) {
            throw new ApiException(400, "该表单不是流程表单");
        }

        String processKey = PROCESS_PREFIX + formKey;
        List<Map<String, Object>> existing = jdbc.queryForList("""
                SELECT * FROM oa_process_instance
                WHERE process_key = ? AND business_type = 'lowcode' AND business_id = ?
                ORDER BY start_time DESC LIMIT 1
                """, processKey, dataId);
        if (!existing.isEmpty()) {
            return existingResult(existing.get(0));
        }

        Map<String, Object> processData = executableDefinition(form.get("process_data"));
        com.seal.oa.workflow.WorkflowHandlingForm.validateProcess(processData);
        List<Map<String, Object>> nodes = nodes(processData);
        Map<String, Object> firstNode = firstApproval(nodes, null);
        requireExecutableProcess(processData, nodes, firstNode);

        String instanceId = "lc-" + UUID.randomUUID().toString().replace("-", "");
        String starterName = starterName(starterId, starterUsername);
        String flowName = value(
                object(value(form.get("basic_setting"), "{}")).get("flowName"),
                value(form.get("flow_name"), "流程表单")
        );
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());
        if(firstNode==null)return automaticFlow(processKey,"lowcode",dataId,flowName,starterId,starterName,processData,nodes);
        String taskId = taskId(instanceId, value(firstNode.get("id"), "approval"));
        Assignment assignee = nodeAssignee(firstNode,Map.of("process_key",processKey,"business_id",dataId,"starter_id",starterId,"tenant_id",1L));

        publishDefinition(processKey, flowName, processData);
        jdbc.update("""
                INSERT INTO oa_process_instance (
                    id, tenant_id, process_key, business_type, business_id, starter_id,
                    starter_name, status, start_time, form_process_json
                ) VALUES (?, 1, ?, 'lowcode', ?, ?, ?, 'running', ?, ?)
                """, instanceId, processKey, dataId, starterId, starterName, now, json(processData));
        insertTaskAndTodo(
                instanceId,
                taskId,
                firstNode,
                assignee,
                flowName,
                ("handling".equals(firstNode.get("type"))?"业务办理：":"审批：") + flowName,
                dataId,
                now
        );

        dispatchNotifications(row("SELECT * FROM oa_process_instance WHERE id=?",instanceId),nodes,null,"entry");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("instanceId", instanceId);
        result.put("taskId", taskId);
        result.put("taskName", value(firstNode.get("name"), "审批"));
        result.put("assigneeName", assignee.name());
        return result;
    }

    @Transactional
    public Map<String, Object> submitBusiness(
            long menuId,
            String businessType,
            long businessId,
            String businessTitle,
            Long starterId,
            String starterUsername
    ) {
        return submitBusiness(
                menuId,
                "page",
                businessType,
                businessId,
                businessTitle,
                starterId,
                starterUsername
        );
    }

    @Transactional
    public Map<String, Object> submitBusiness(
            long menuId,
            String actionCode,
            String businessType,
            long businessId,
            String businessTitle,
            Long starterId,
            String starterUsername
    ) {
        if (menuId <= 0L || businessId <= 0L || businessType == null || businessType.isBlank()) {
            throw new ApiException(400, "菜单、业务类型和业务数据不能为空");
        }
        String normalizedAction = actionCode == null || actionCode.isBlank() ? "page" : actionCode;
        Map<String, Object> design = frozenBusinessDesign(businessType, businessId);
        if (design.isEmpty()) design = publishedDesign(menuId, normalizedAction);
        if (design.isEmpty()) {
            throw new ApiException(400, "该页面尚未发布流程设计");
        }

        String processKey = businessProcessKey(menuId, normalizedAction);
        List<Map<String, Object>> existing = jdbc.queryForList("""
                SELECT * FROM oa_process_instance
                WHERE process_key = ? AND business_type = ? AND business_id = ?
                ORDER BY start_time DESC LIMIT 1
                """, processKey, businessType, businessId);
        if (!existing.isEmpty()) {
            return existingResult(existing.get(0));
        }

        Map<String, Object> processData = executableDefinition(design.get("process_data"));
        com.seal.oa.workflow.WorkflowHandlingForm.validateProcess(processData);
        List<Map<String, Object>> nodes = nodes(processData);
        Map<String, Object> firstNode = firstApproval(nodes, null);
        requireExecutableProcess(processData, nodes, firstNode);

        String menuName = value(design.get("menu_name"), "业务流程");
        String flowName = menuName + (nodes.stream().anyMatch(n->"approval".equals(n.get("type")))?"审批":"流程");
        if(firstNode==null)return automaticFlow(processKey,businessType,businessId,flowName,starterId,starterName(starterId,starterUsername),processData,nodes);
        String instanceId = "biz-" + UUID.randomUUID().toString().replace("-", "");
        String taskId = taskId(instanceId, value(firstNode.get("id"), "approval"));
        Assignment assignee = nodeAssignee(firstNode,Map.of("process_key",processKey,"business_id",businessId,"starter_id",starterId,"tenant_id",1L));
        String starterName = starterName(starterId, starterUsername);
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());

        publishDefinition(processKey, flowName, processData);
        jdbc.update("""
                INSERT INTO oa_process_instance (
                    id, tenant_id, process_key, business_type, business_id, starter_id,
                    starter_name, status, start_time
                ) VALUES (?, 1, ?, ?, ?, ?, ?, 'running', ?)
                """, instanceId, processKey, businessType, businessId, starterId, starterName, now);

        String todoTitle = ("handling".equals(firstNode.get("type"))?"业务办理：":"审批：") + flowName
                + (businessTitle == null || businessTitle.isBlank() ? "" : " - " + businessTitle);
        insertTaskAndTodo(
                instanceId,
                taskId,
                firstNode,
                assignee,
                flowName,
                todoTitle,
                businessId,
                now
        );
        updateBusinessState(instanceId, "等待审批", taskId, value(firstNode.get("name"), "审批"));
        dispatchNotifications(row("SELECT * FROM oa_process_instance WHERE id=?",instanceId),nodes,null,"entry");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("instanceId", instanceId);
        result.put("taskId", taskId);
        result.put("taskName", value(firstNode.get("name"), "审批"));
        result.put("assigneeName", assignee.name());
        return result;
    }

    public long waitingCount(Long userId) {
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM oa_todo td
                JOIN oa_process_instance i ON i.id = td.process_instance_id
                WHERE td.user_id = ? AND td.status = 'todo'
                  AND (i.process_key LIKE 'form:%' OR i.process_key LIKE 'business:%')
                """, Long.class, userId);
        return count == null ? 0L : count;
    }

    public Map<String,Object> copyPage(long userId, int page, int size, String keyword) {
        int limit = Math.min(100, Math.max(1, size));
        long offset = (long) (Math.max(1, page) - 1) * limit;
        var inbox = reminders.copies(userId, keyword, limit, offset);
        return ApiResult.page(inbox.rows(), inbox.total());
    }

    public List<Map<String, Object>> tasks(String kind, Long userId) {
        return tasks(kind, userId, 0);
    }

    public List<Map<String, Object>> tasks(String kind, Long userId, int limit) {
        if ("start".equals(kind)) {
            List<Map<String, Object>> instances = jdbc.queryForList("""
                    SELECT * FROM oa_process_instance
                    WHERE starter_id = ?
                      AND (process_key LIKE 'form:%' OR process_key LIKE 'business:%')
                    ORDER BY start_time DESC,id DESC
                    """, userId);
            List<Map<String, Object>> rows = new ArrayList<>();
            for (Map<String, Object> instance : instances) {
                String instanceId = value(instance.get("id"), "");
                Map<String, Object> item = view(instance, latestTask(instanceId), "started");
                item.put("canWithdraw", "running".equals(value(instance.get("status"), ""))
                        && jdbc.queryForObject("""
                        SELECT CASE WHEN NOT EXISTS (SELECT 1 FROM oa_process_task WHERE instance_id=? AND status='done')
                                  AND NOT EXISTS (SELECT 1 FROM oa_approval_decision WHERE instance_id=?)
                                  THEN 1 ELSE 0 END
                        """, Integer.class, instanceId, instanceId) == 1);
                rows.add(item);
            }
            return rows;
        }
        if ("done".equals(kind)) {
            List<Map<String, Object>> tasks = jdbc.queryForList("""
                    SELECT t.*, i.process_key, i.business_id, i.starter_id, i.starter_name,
                           i.status AS instance_status, i.start_time, i.end_time
                    FROM oa_process_task t
                    JOIN oa_process_instance i ON i.id = t.instance_id
                    WHERE t.assignee_id = ? AND t.status = 'done' AND COALESCE(t.task_kind,'approval')<>'notify'
                      AND (i.process_key LIKE 'form:%' OR i.process_key LIKE 'business:%')
                    ORDER BY t.complete_time DESC,t.id DESC
                    """, userId);
            List<Map<String, Object>> rows = new ArrayList<>();
            for (Map<String, Object> task : tasks) {
                rows.add(view(instance(task), task, "done"));
            }
            return rows;
        }
        if ("copy".equals(kind)) {
            return reminders.copies(userId, "", limit, 0).rows();
        }

        String todoSql = """
                SELECT t.*, i.process_key, i.business_id, i.starter_id, i.starter_name,
                       i.status AS instance_status, i.start_time, i.end_time
                FROM oa_todo td
                JOIN oa_process_task t ON t.id = td.task_id
                JOIN oa_process_instance i ON i.id = td.process_instance_id
                WHERE td.user_id = ? AND td.status = 'todo'
                  AND (i.process_key LIKE 'form:%' OR i.process_key LIKE 'business:%')
                ORDER BY td.create_time DESC,td.id DESC
                """;
        List<Map<String, Object>> tasks = limit > 0
                ? jdbc.queryForList(todoSql + " LIMIT ?", userId, limit)
                : jdbc.queryForList(todoSql, userId);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> task : tasks) {
            rows.add(view(instance(task), task, "todo"));
        }
        return rows;
    }

    public Map<String, Object> pendingTask(String taskId, Long userId) {
        List<Map<String, Object>> tasks = jdbc.queryForList("""
                SELECT t.* FROM oa_todo td
                JOIN oa_process_task t ON t.id=td.task_id AND t.instance_id=td.process_instance_id
                JOIN oa_process_instance i ON i.id=t.instance_id
                WHERE t.id=? AND td.user_id=? AND (t.assignee_id=? OR t.task_kind='handling')
                  AND td.status='todo' AND t.status='todo' AND i.status='running'
                """, taskId, userId, userId);
        if (tasks.isEmpty()) throw new ApiException(409, "当前任务已处理或不属于您，请刷新后重试");
        var task = tasks.get(0);
        return view(instance(task), task, "todo");
    }

    public Map<String, Object> approvalDetail(String taskId, long tenantId) {
        var tasks = jdbc.queryForList("""
                SELECT t.* FROM oa_process_task t JOIN oa_process_instance i ON i.id=t.instance_id
                WHERE t.id=? AND i.tenant_id=?
                  AND (i.process_key LIKE 'form:%' OR i.process_key LIKE 'business:%')
                """, taskId, tenantId);
        if (tasks.isEmpty()) throw new ApiException(404, "审批任务不存在");
        var task = tasks.get(0);
        var instance = instance(task);
        return view(instance, task, "todo".equals(task.get("status")) && "running".equals(instance.get("status")) ? "todo" : "done");
    }

    @Transactional
    public Map<String, Object> complete(Map<String, Object> body, Long operatorId) {
        String taskId = value(body.get("taskId"), "");
        String instanceId = value(body.get("instanceId"), "");
        if (taskId.isBlank() || instanceId.isBlank()) {
            throw new ApiException(400, "任务或流程实例不能为空");
        }

        Map<String, Object> task = row("""
                SELECT * FROM oa_process_task WHERE id = ? AND instance_id = ? FOR UPDATE
                """, taskId, instanceId);
        if (task.isEmpty()) {
            throw new ApiException(404, "审批任务不存在");
        }
        if ("done".equals(value(task.get("status"), ""))) {
            return existingResult(row("SELECT * FROM oa_process_instance WHERE id = ?", instanceId));
        }
        if(!"todo".equals(value(task.get("status"),"")))throw new ApiException(409,"该审批任务已撤回或停止，不能继续办理");
        boolean handlingCandidate="handling".equals(task.get("task_kind")) && jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE task_id=? AND process_instance_id=? AND user_id=? AND status='todo'",Integer.class,taskId,instanceId,operatorId)>0;
        if (number(task.get("assignee_id"), 0L) != operatorId && !handlingCandidate
                && !WorkflowApprovalContext.permits(instanceId, taskId, operatorId, number(task.get("assignee_id"), 0L))) {
            throw new ApiException(403, "当前账号不是该任务审批人");
        }
        Map<String, Object> instance = row("SELECT * FROM oa_process_instance WHERE id = ? FOR UPDATE", instanceId);
        if (instance.isEmpty()) throw new ApiException(404, "流程实例不存在");

        Map<String, Object> variables = object(body.get("variables"));
        String comment = value(variables.get("comment"), value(body.get("comment"), "同意"));
        if (comment.length() > 2000) throw new ApiException(400, "审批意见最多2000字");
        boolean pass = !"false".equalsIgnoreCase(value(variables.get("pass"), "true"));
        Map<String, Object> definition = definition(instance);
        List<Map<String, Object>> processNodes = nodes(object(value(definition.get("process_data"), "{}")));
        String currentNodeId = nodeIdFromTask(taskId);
        Map<String, Object> currentNode = processNodes.stream()
                .filter(node -> currentNodeId.equals(value(node.get("id"), ""))).findFirst().orElse(Map.of());
        boolean sharedHandling=com.seal.oa.workflow.WorkflowHandlingForm.generic(currentNode) && "role".equals(currentNode.get("assigneeSource"));
        if(sharedHandling && roleMembers(currentNode,number(instance.get("tenant_id"),0)).stream().noneMatch(u->number(u.get("user_id"),0)==operatorId))
            throw new ApiException(403,"当前账号已不属于该节点的办理角色");
        if(sharedHandling) {
            var actual=row("SELECT nick_name FROM sys_user WHERE user_id=? AND tenant_id=? AND status='0' AND del_flag='0'",operatorId,instance.get("tenant_id"));
            if(actual.isEmpty())throw new ApiException(403,"当前办理账号已停用");
            jdbc.update("UPDATE oa_process_task SET assignee_id=?,assignee_name=? WHERE id=?",operatorId,actual.get("nick_name"),taskId);
            task.put("assignee_id",operatorId);task.put("assignee_name",actual.get("nick_name"));
        }
        Set<String> editableFields = approvalEditableFields(instance,currentNode,processNodes);
        Map<String, Object> approvalFields = object(variables.get("approvalFields"));
        if (!editableFields.containsAll(approvalFields.keySet())) throw new ApiException(403, "当前审批节点不允许修改这些申请字段");
        if (pass && editableFields.contains("handlerUserId") && !approvalFields.containsKey("handlerUserId"))
            throw new ApiException(400, "请选择办事负责人");
        if(pass&&editableFields.contains("projectOperatorUserId")&&!approvalFields.containsKey("projectOperatorUserId"))throw new ApiException(400,"请选择项目承办人员");
        if(pass&&"handling".equals(currentNode.get("type"))&&!approvalFields.keySet().containsAll(editableFields))throw new ApiException(400,"请在业务页面完成当前办理事项后提交");
        if(com.seal.oa.workflow.WorkflowHandlingForm.generic(currentNode)) {
            var handlingData=pass?com.seal.oa.workflow.WorkflowHandlingForm.validateData(currentNode,object(variables.get("handlingData"))):Map.<String,Object>of();
            if(pass && com.seal.oa.workflow.WorkflowHandlingForm.assignsExecutor(currentNode)) {
                var person=handlingService.requireExecutor(approvalFields.get("handlerUserId"),number(instance.get("tenant_id"),0));
                handlingData.put("_executorUserId",person.get("id"));handlingData.put("_executorName",person.get("name"));
            }
            jdbc.update("UPDATE oa_process_task SET handling_data_json=? WHERE id=?",json(handlingData),taskId);
        }
        actionRequestService.validateCompletion(instanceId, taskId, pass, comment, operatorId, approvalFields);
        if(!"handling".equals(currentNode.get("type")))decisions.record(instance(task), task, operatorId, pass, comment);
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());

        jdbc.update("""
                UPDATE oa_process_task SET status = 'done', complete_time = ? WHERE id = ?
                """, now, taskId);
        if(sharedHandling)jdbc.update("UPDATE oa_todo SET status=CASE WHEN user_id=? THEN 'done' ELSE 'cancelled' END WHERE task_id=? AND status='todo'",operatorId,taskId);
        else jdbc.update("UPDATE oa_todo SET status='done' WHERE task_id=?",taskId);
        saveComment(taskId, comment, operatorId, now);

        String returnTo=pass?"":value(currentNode.get("rejectTo"),"");
        if (!pass && returnTo.isBlank()) {
            jdbc.update("""
                    UPDATE oa_process_instance SET status = 'rejected', end_time = ? WHERE id = ?
                    """, now, instanceId);
            updateBusinessState(instanceId, "审批未通过", taskId, "");
            return existingResult(instance);
        }

        List<Map<String, Object>> nodes = processNodes;
        Map<String, Object> nextNode = returnTo.isBlank()?nextWorkflowNode(instance,nodes,currentNodeId):nodes.stream().filter(n->returnTo.equals(value(n.get("id"),""))&&Set.of("approval","handling").contains(value(n.get("type"),""))).findFirst().orElseThrow(()->new ApiException(409,"退回节点不存在，请重新配置流程"));
        if (nextNode == null) {
            jdbc.update("""
                    UPDATE oa_process_instance SET status = 'approved', end_time = ? WHERE id = ?
                    """, now, instanceId);
            updateBusinessState(instanceId, "审批通过", taskId, "");
            handlingService.completed(instanceId);
            reminders.nodeCompleted(instance,row("SELECT * FROM oa_process_task WHERE id=?",taskId),currentNode);
            dispatchNotifications(row("SELECT * FROM oa_process_instance WHERE id=?",instanceId),nodes,currentNodeId,taskId+":"+now);
            return existingResult(instance);
        }

        String nextTaskId = taskId(instanceId, value(nextNode.get("id"), "approval"));
        Assignment assignee = nodeAssignee(nextNode,instance);
        String flowName = flowName(definition);
        insertTaskAndTodo(
                instanceId,
                nextTaskId,
                nextNode,
                assignee,
                flowName,
                ("handling".equals(nextNode.get("type"))?"业务办理：":"审批：") + flowName,
                number(instance.get("business_id"), 0L),
                now
        );
        updateBusinessState(instanceId, "等待审批", nextTaskId, value(nextNode.get("name"), "审批"));
        if(pass)dispatchNotifications(instance,nodes,currentNodeId,taskId+":"+now);
        if(pass)reminders.nodeCompleted(instance,row("SELECT * FROM oa_process_task WHERE id=?",taskId),currentNode);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("instanceId", instanceId);
        result.put("taskId", nextTaskId);
        result.put("taskName", value(nextNode.get("name"), "审批"));
        result.put("assigneeName", assignee.name());
        return result;
    }

    public List<Map<String, Object>> history(String instanceId) {
        Map<String, Object> instance = row("""
                SELECT * FROM oa_process_instance
                WHERE id = ?
                  AND (process_key LIKE 'form:%' OR process_key LIKE 'business:%')
                """, instanceId);
        if (instance.isEmpty()) {
            return List.of();
        }
        definition(instance);
        List<Map<String, Object>> history = new ArrayList<>();
        Timestamp startTime = timestamp(instance.get("start_time"));
        String starterName = value(instance.get("starter_name"), "");
        long starterId = number(instance.get("starter_id"), 0L);
        history.add(historyRow(
                instanceId,
                "startEvent",
                "开始",
                "startEvent",
                starterId,
                starterName,
                "提交申请",
                startTime,
                startTime
        ));
        history.add(historyRow(
                instanceId,
                "start",
                "发起人",
                "userTask",
                starterId,
                starterName,
                "发起申请",
                startTime,
                startTime
        ));

        List<Map<String, Object>> completed = jdbc.queryForList("""
                SELECT * FROM oa_process_task
                WHERE instance_id = ? AND status = 'done'
                ORDER BY complete_time, create_time
                """, instanceId);
        for (Map<String, Object> task : completed) {
            history.add(historyRow(
                    instanceId,
                    nodeIdFromTask(value(task.get("id"), "")),
                    value(task.get("task_name"), "审批"),
                    "userTask",
                    number(task.get("assignee_id"), 0L),
                    historyAssignee(task),
                    comment(value(task.get("id"), "")),
                    timestamp(task.get("create_time")),
                    timestamp(task.get("complete_time"))
            ));
        }

        String status = value(instance.get("status"), "");
        if (List.of("approved", "rejected").contains(status)) {
            Timestamp endTime = timestamp(instance.get("end_time"));
            history.add(historyRow(
                    instanceId,
                    "end",
                    "结束",
                    "endEvent",
                    starterId,
                    starterName,
                    "approved".equals(status) ? "流程结束" : "流程终止",
                    endTime,
                    endTime
            ));
        }
        return history;
    }

    public List<Map<String, Object>> elements(String instanceId) {
        Map<String, Object> instance = row("""
                SELECT * FROM oa_process_instance
                WHERE id = ?
                  AND (process_key LIKE 'form:%' OR process_key LIKE 'business:%')
                """, instanceId);
        if (instance.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> nodes = nodes(object(value(
                definition(instance).get("process_data"),
                "{}"
        )));
        String currentNodeId = activeNodeId(instanceId);
        List<Map<String, Object>> elements = new ArrayList<>();
        elements.add(element("startEvent", "开始", "start", false));
        for (Map<String, Object> node : nodes) {
            String type = value(node.get("type"), "");
            elements.add(element(
                    value(node.get("id"), ""),
                    value(node.get("name"), ""),
                    "end".equals(type) ? "end" : "node",
                    value(node.get("id"), "").equals(currentNodeId)
            ));
        }
        return elements;
    }

    public Map<String, Object> flowIds(String instanceId) {
        Map<String, Object> instance = row("""
                SELECT * FROM oa_process_instance
                WHERE id = ?
                  AND (process_key LIKE 'form:%' OR process_key LIKE 'business:%')
                """, instanceId);
        if (instance.isEmpty()) {
            return Map.of();
        }
        List<Map<String, Object>> nodes = nodes(object(value(
                definition(instance).get("process_data"),
                "{}"
        )));
        String activeNodeId = activeNodeId(instanceId);
        List<String> nodeIds = new ArrayList<>();
        nodeIds.add("startEvent");
        for (Map<String, Object> node : nodes) {
            String id = value(node.get("id"), "");
            nodeIds.add(id);
            if (id.equals(activeNodeId)) {
                break;
            }
        }
        List<String> edges = new ArrayList<>();
        for (int index = 0; index < nodeIds.size() - 1; index++) {
            edges.add(nodeIds.get(index) + "->" + nodeIds.get(index + 1));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("nodes", nodeIds);
        result.put("edges", edges);
        result.put("currIds", List.of("", activeNodeId == null ? "" : activeNodeId));
        return result;
    }

    private void insertTaskAndTodo(
            String instanceId,
            String taskId,
            Map<String, Object> node,
            Assignment assignee,
            String flowName,
            String todoTitle,
            long dataId,
            Timestamp now
    ) {
        jdbc.update("""
                INSERT INTO oa_process_task (
                    id, instance_id, task_name, assignee_id, assignee_name, status, create_time,task_kind
                ) VALUES (?, ?, ?, ?, ?, 'todo', ?,?)
                """,
                taskId,
                instanceId,
                value(node.get("name"), "审批"),
                assignee.id(),
                assignee.name(),
                now,
                "handling".equals(node.get("type"))?"handling":"approval"
        );
        long taskTenant=number(row("SELECT tenant_id FROM oa_process_instance WHERE id=?",instanceId).get("tenant_id"),1);
        var recipients=com.seal.oa.workflow.WorkflowHandlingForm.generic(node) && "role".equals(node.get("assigneeSource"))
                ? roleMembers(node,taskTenant) : List.<Map<String,Object>>of(Map.of("user_id",assignee.id()));
        for(var recipient:recipients)jdbc.update("""
                INSERT INTO oa_todo (
                    tenant_id, user_id, title, business_type, business_id,
                    process_instance_id, task_id, status, create_time
                ) VALUES (?, ?, ?, 'lowcode', ?, ?, ?, 'todo', ?)
                """,
                taskTenant,
                recipient.get("user_id"),
                todoTitle,
                dataId,
                instanceId,
                taskId,
                now
        );
    }

    private void publishDefinition(
            String processKey,
            String flowName,
            Map<String, Object> processData
    ) {
        int updated = jdbc.update("""
                UPDATE oa_process_definition SET process_name = ?, category = 'lowcode',
                    definition_json = ?, status = 'published'
                WHERE process_key = ?
                """, flowName, json(processData), processKey);
        if (updated == 0) {
            jdbc.update("""
                    INSERT INTO oa_process_definition (
                        tenant_id, process_key, process_name, category, version,
                        definition_json, status
                    ) VALUES (1, ?, ?, 'lowcode', 1, ?, 'published')
                    """, processKey, flowName, json(processData));
        }
    }

    public boolean rejectionCommentRequired(Map<String, Object> instance) {
        String key = value(instance.get("process_key"), "");
        if (!"workflowAction".equals(value(instance.get("business_type"), "")) || !key.startsWith(BUSINESS_PREFIX)) return true;
        long module = businessProcessKey(key).moduleId();
        return !Set.of(340352L, 340590L, 341201L, 341301L, 341302L, 341305L, 341802L).contains(module);
    }

    private Map<String, Object> view(
            Map<String, Object> instance,
            Map<String, Object> task,
            String type
    ) {
        if (instance == null || instance.isEmpty()) {
            return new LinkedHashMap<>();
        }
        Map<String, Object> definition = definition(instance);
        Map<String, Object> basicSetting = object(value(definition.get("basic_setting"), "{}"));
        Map<String, Object> formData = object(value(definition.get("form_data"), "{}"));
        Map<String, Object> processData = object(value(definition.get("process_data"), "{}"));
        long dataId = number(instance.get("business_id"), 0L);
        Map<String, Object> data = "workflowAction".equals(instance.get("business_type"))
                ? actionRequestService.taskPayload(dataId,number(instance.get("tenant_id"),0L)) : businessData(instance);
        if(Boolean.TRUE.equals(data.get("standaloneHandover"))){
            for(var field:Map.of("projectOperatorUserId","projectOperatorName","handlerUserId","handlerName").entrySet()){
                var person=row("SELECT nick_name FROM sys_user WHERE user_id=? AND tenant_id=?",number(data.get(field.getKey()),0),instance.get("tenant_id"));
                data.put(field.getValue(),value(person.get("nick_name"),""));
            }
            var project=row("SELECT name FROM oa_delivery_project WHERE id=? AND tenant_id=?",number(data.get("projectId"),0),instance.get("tenant_id"));data.put("projectName",value(project.get("name"),""));
        }
        if ((Boolean.TRUE.equals(data.get("deliveryProjectFollowup")) || Boolean.TRUE.equals(data.get("projectHandover"))) && number(data.get("handlerUserId"), 0L) > 0
                && value(data.get("handlerUserName"), "").isBlank()) {
            Map<String,Object> handler = row("SELECT nick_name FROM sys_user WHERE user_id=?",data.get("handlerUserId"));
            data.put("handlerUserName",value(handler.get("nick_name"),""));
        }
        data.put("status", flowStatus(value(instance.get("status"), "running")));
        data.put("id", dataId);
        Map<String, Object> form = new LinkedHashMap<>(data);
        form.put("state", formState(value(instance.get("status"), "running")));
        String requestTitle = "workflowAction".equals(value(instance.get("business_type"), ""))
                ? value(data.get("title"), "") : "";
        form.put("title", requestTitle.isBlank() ? value(basicSetting.get("flowName"), "自定义审批") : requestTitle);

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("instanceId", value(instance.get("id"), ""));
        row.put("instanceStatus", instance.get("status"));
        row.put("taskId", task == null ? "" : value(task.get("id"), ""));
        row.put("taskName", task == null ? "" : value(task.get("task_name"), ""));
        row.put("assigneeName", task == null ? "" : value(task.get("assignee_name"), ""));
        row.put("applyUserId", number(instance.get("starter_id"), 0L));
        row.put("applyUserName", value(instance.get("starter_name"), ""));
        row.put("createTime", task == null ? instance.get("start_time") : task.get("create_time"));
        row.put("type", type);
        row.put("canApprove", "todo".equals(type) && task != null && !"handling".equals(value(task.get("task_kind"),"")) && "todo".equals(value(task.get("status"), ""))
                && "running".equals(value(instance.get("status"), "")));
        row.put("basicSetting", basicSetting);
        row.put("formData", formData);
        row.put("processData", processData);
        Map<String, Object> activeNode = task == null ? Map.of() : nodes(processData).stream()
                .filter(node -> nodeIdFromTask(value(task.get("id"), "")).equals(value(node.get("id"), "")))
                .findFirst().orElse(Map.of());
        row.put("nodeType",activeNode.getOrDefault("type","approval"));
        row.put("canHandle","handling".equals(activeNode.get("type"))&&"todo".equals(type)&&task!=null&&"todo".equals(task.get("status"))&&"running".equals(instance.get("status")));
        if("handling".equals(activeNode.get("type"))){row.put("businessPage",activeNode.getOrDefault("businessPage","project_handover"));row.put("handlingAction",com.seal.oa.delivery.HandoverSplitDefinition.action(activeNode));row.put("handlingEditableFields",approvalEditableFields(instance,activeNode,nodes(processData)));row.put("handlingFields",com.seal.oa.workflow.WorkflowHandlingForm.fields(activeNode));row.put("handlingData",object(task.get("handling_data_json")));}
        row.put("assignExecutor",com.seal.oa.workflow.WorkflowHandlingForm.assignsExecutor(activeNode));
        var handlingHistory=new ArrayList<Map<String,Object>>();
        for(var previous:jdbc.queryForList("SELECT id,task_name,assignee_name,handling_data_json,complete_time FROM oa_process_task WHERE instance_id=? AND task_kind='handling' AND status='done' ORDER BY complete_time,id",instance.get("id"))) {
            var node=nodes(processData).stream().filter(n->nodeIdFromTask(value(previous.get("id"),"")).equals(n.get("id"))).findFirst().orElse(Map.of());
            var values=object(previous.get("handling_data_json"));
            var display=new ArrayList<Map<String,Object>>();for(var field:com.seal.oa.workflow.WorkflowHandlingForm.fields(node))if(values.containsKey(field.get("key")))display.add(Map.of("label",field.get("label"),"value",values.get(field.get("key"))));
            if(values.containsKey("_executorName"))display.add(Map.of("label","指定执行人","value",values.get("_executorName")));
            handlingHistory.add(Map.of("taskName",value(previous.get("task_name"),""),"assigneeName",value(previous.get("assignee_name"),""),"completeTime",String.valueOf(previous.get("complete_time")),"fields",display));
        }
        row.put("handlingHistory",handlingHistory);
        row.put("approvalEditableFields", approvalEditableFields(instance,activeNode,nodes(processData)));
        row.put("fields", fields(formData));
        row.put("data", data);
        row.put("form", form);
        row.put("formId", dataId);
        row.put("formKey", value(instance.get("process_key"), ""));
        row.put(
                "businessType",
                value(instance.get("process_key"), "").startsWith(BUSINESS_PREFIX)
                        ? value(instance.get("business_type"), "business")
                        : "lowcode"
        );
        row.put("businessId", dataId);
        row.put("rejectionCommentRequired", rejectionCommentRequired(instance));
        row.put("processName", flowName(definition));
        row.put("workflowId", task == null ? "" : Math.abs(value(task.get("id"), "").hashCode()));
        row.put("readUsers", null);
        Map<String, Object> lastActivity = new LinkedHashMap<>();
        lastActivity.put("comment", "发起申请");
        lastActivity.put("assigneeName", value(instance.get("starter_name"), ""));
        row.put("lastHistoricActivity", lastActivity);
        row.put("approvalAudit", task == null ? Map.of() : decisions.find(value(task.get("id"), "")));
        return row;
    }

    private String historyAssignee(Map<String, Object> task) {
        Map<String, Object> audit = decisions.find(value(task.get("id"), ""));
        String actual = value(audit.get("operatorName"), "");
        String assigned = value(task.get("assignee_name"), "");
        if (actual.isBlank()) return assigned;
        return number(audit.get("operatorId"), 0L) == number(task.get("assignee_id"), 0L)
                ? actual : actual + "（代 " + assigned + " 审批）";
    }

    private Map<String, Object> existingResult(Map<String, Object> instance) {
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> task = latestTask(value(instance.get("id"), ""));
        result.put("instanceId", value(instance.get("id"), ""));
        result.put("taskId", task == null ? "" : value(task.get("id"), ""));
        result.put("taskName", task == null ? "" : value(task.get("task_name"), ""));
        result.put("assigneeName", task == null ? "" : value(task.get("assignee_name"), ""));
        return result;
    }

    private Map<String, Object> latestTask(String instanceId) {
        if (instanceId.isBlank()) {
            return null;
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT * FROM oa_process_task
                WHERE instance_id = ? ORDER BY create_time DESC, id DESC LIMIT 1
                """, instanceId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Map<String, Object> instance(Map<String, Object> task) {
        return row("SELECT * FROM oa_process_instance WHERE id = ?", value(task.get("instance_id"), ""));
    }

    private String activeNodeId(String instanceId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id FROM oa_process_task
                WHERE instance_id = ? AND status = 'todo'
                ORDER BY create_time DESC LIMIT 1
                """, instanceId);
        return rows.isEmpty() ? "" : nodeIdFromTask(value(rows.get(0).get("id"), ""));
    }

    private Assignment resolveAssignee(String approver, long starterId) {
        String roleOrUser = approver == null ? "" : approver.trim();
        Map<String, Object> starter = row("""
                SELECT user_id, user_name, nick_name, dept_id FROM sys_user WHERE user_id = ?
                """, starterId);

        if (roleOrUser.isBlank()
                || List.of("部门负责人", "直接主管", "负责人").contains(roleOrUser)) {
            Map<String, Object> leader = row("""
                    SELECT u.user_id, u.user_name, u.nick_name
                    FROM sys_user starter
                    JOIN sys_dept d ON d.dept_id = starter.dept_id
                    JOIN sys_user u ON (u.user_name = d.leader OR u.nick_name = d.leader)
                    WHERE starter.user_id = ? AND u.del_flag = '0'
                    ORDER BY u.status, u.user_id LIMIT 1
                    """, starterId);
            if (!leader.isEmpty()) {
                return assignment(leader);
            }
        } else {
            Map<String, Object> user = row("""
                    SELECT user_id, user_name, nick_name FROM sys_user
                    WHERE del_flag = '0'
                      AND (user_name = ? OR phonenumber = ? OR nick_name = ?)
                    ORDER BY status, user_id LIMIT 1
                    """, roleOrUser, roleOrUser, roleOrUser);
            if (!user.isEmpty()) {
                return assignment(user);
            }
            Map<String, Object> roleUser = row("""
                    SELECT u.user_id, u.user_name, u.nick_name
                    FROM sys_user u
                    JOIN sys_user_role ur ON ur.user_id = u.user_id
                    JOIN sys_role r ON r.role_id = ur.role_id
                    WHERE u.del_flag = '0' AND r.status = '0'
                      AND (r.role_name = ? OR r.role_key = ?)
                    ORDER BY u.status, u.user_id LIMIT 1
                    """, roleOrUser, roleOrUser);
            if (!roleUser.isEmpty()) {
                return assignment(roleUser);
            }
        }
        return assignment(starter);
    }

    private Assignment assignment(Map<String, Object> user) {
        return new Assignment(
                number(user.get("user_id"), 1L),
                value(user.get("nick_name"), value(user.get("user_name"), "审批人"))
        );
    }

    private String starterName(Long starterId, String fallback) {
        Map<String, Object> user = row(
                "SELECT nick_name FROM sys_user WHERE user_id = ?",
                starterId
        );
        return value(user.get("nick_name"), fallback);
    }

    private Map<String, Object> form(String formKey) {
        Map<String, Object> form = row("""
                SELECT * FROM oa_form_definition WHERE form_key = ?
                """, formKey);
        if (form.isEmpty()) {
            throw new ApiException(404, "流程表单不存在");
        }
        return form;
    }

    private Map<String, Object> publishedDesign(long menuId) {
        return row("""
                SELECT id, tenant_app_id, menu_id, menu_name, process_data, update_time
                FROM oa_process_design
                WHERE tenant_app_id = 1 AND menu_id = ?
                ORDER BY update_time DESC LIMIT 1
                """, menuId);
    }

    private Map<String, Object> publishedDesign(long menuId, String actionCode) {
        Map<String, Object> design = flowBindingService.activeDesign(1L, menuId, actionCode);
        if (!design.isEmpty()) {
            return design;
        }
        if ("page".equals(actionCode)) {
            return publishedDesign(menuId);
        }
        return Map.of();
    }

    private Map<String, Object> definition(Map<String, Object> instance) {
        String key = value(instance.get("process_key"), "");
        if (key.startsWith(BUSINESS_PREFIX)) {
            BusinessProcessKey businessKey = businessProcessKey(key);
            Map<String, Object> design = frozenBusinessDesign(value(instance.get("business_type"), ""), number(instance.get("business_id"), 0L));
            if (design.isEmpty()) design = flowBindingService.boundDesign(
                    1L,
                    businessKey.moduleId(),
                    businessKey.actionCode()
            );
            if (design.isEmpty() && "page".equals(businessKey.actionCode())) {
                design = publishedDesign(businessKey.moduleId());
            }
            if (design.isEmpty()) {
                throw new ApiException(404, "业务页面流程设计不存在");
            }
            String flowName = value(design.get("menu_name"), "业务流程") + (nodes(object(design.get("process_data"))).stream().anyMatch(n->"approval".equals(n.get("type")))?"审批":"流程");
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("form_key", key);
            result.put("flow_name", flowName);
            result.put("basic_setting", json(Map.of("flowName", flowName)));
            result.put("form_data", "{}");
            result.put("process_data", design.get("process_data"));
            return result;
        }
        var form = form(processKey(instance));
        if (instance.get("form_process_json") != null) {
            form = new LinkedHashMap<>(form);
            form.put("process_data", instance.get("form_process_json"));
        }
        return form;
    }

    private Map<String, Object> frozenBusinessDesign(String businessType, long businessId) {
        if (!"workflowAction".equals(businessType)) return Map.of();
        Map<String, Object> frozen = object(actionRequestService.payload(businessId).get("_workflowDefinition"));
        return frozen.isEmpty() ? Map.of() : Map.of("menu_name", value(frozen.get("menuName"), "业务审批"),
                "process_data", json(frozen.get("processData")));
    }

    private String flowName(Map<String, Object> definition) {
        return value(
                object(value(definition.get("basic_setting"), "{}")).get("flowName"),
                value(definition.get("flow_name"), "审批流程")
        );
    }

    private Map<String, Object> businessData(Map<String, Object> instance) {
        String key = value(instance.get("process_key"), "");
        if (!key.startsWith(BUSINESS_PREFIX)) {
            return submission(number(instance.get("business_id"), 0L));
        }
        BusinessProcessKey businessKey = businessProcessKey(key);
        if (!"page".equals(businessKey.actionCode())) {
            return actionRequestService.payload(number(instance.get("business_id"), 0L));
        }
        String module = businessModule(value(instance.get("business_type"), ""));
        if (module.isBlank()) {
            return new LinkedHashMap<>();
        }
        Map<String, Object> record = row("""
                SELECT payload_json FROM biz_record WHERE module = ? AND id = ?
                """, module, number(instance.get("business_id"), 0L));
        return object(value(record.get("payload_json"), "{}"));
    }

    private String businessModule(String businessType) {
        return "";
    }

    private void updateBusinessState(
            String instanceId,
            String businessStatus,
            String taskId,
            String taskName
    ) {
        Map<String, Object> instance = row(
                "SELECT * FROM oa_process_instance WHERE id = ?",
                instanceId
        );
        if (instance.isEmpty()) {
            return;
        }
        String processKey = value(instance.get("process_key"), "");
        if (processKey.startsWith(BUSINESS_PREFIX)) {
            BusinessProcessKey businessKey = businessProcessKey(processKey);
            if (!"page".equals(businessKey.actionCode())) {
                actionRequestService.updateWorkflowState(
                        instanceId,
                        number(instance.get("business_id"), 0L),
                        businessStatus,
                        taskId,
                        taskName
                );
                return;
            }
        }
        String module = businessModule(value(instance.get("business_type"), ""));
        long businessId = number(instance.get("business_id"), 0L);
        if (module.isBlank() || businessId <= 0L) {
            return;
        }
        Map<String, Object> record = row("""
                SELECT payload_json FROM biz_record WHERE module = ? AND id = ?
                """, module, businessId);
        if (record.isEmpty()) {
            return;
        }
        Map<String, Object> payload = object(value(record.get("payload_json"), "{}"));
        payload.put("status", businessStatus);
        payload.put("workflowInstanceId", instanceId);
        payload.put("workflowTaskId", taskId == null ? "" : taskId);
        payload.put("workflowTaskName", taskName == null ? "" : taskName);
        String storedStatus = switch (businessStatus) {
            case "审批通过" -> "approved";
            case "审批未通过" -> "rejected";
            default -> "running";
        };
        jdbc.update("""
                UPDATE biz_record SET payload_json = ?, status = ?, update_time = CURRENT_TIMESTAMP
                WHERE module = ? AND id = ?
                """, json(payload), storedStatus, module, businessId);
    }

    public boolean isContractApprovalTask(String taskId) {
        if (taskId == null || taskId.isBlank()) return false;
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM oa_process_task t
                JOIN oa_process_instance i ON i.id = t.instance_id AND i.business_type = 'workflowAction'
                JOIN oa_workflow_request r ON r.id = i.business_id
                WHERE t.id = ? AND r.module_id = 341201 AND r.action_code = 'submit'
                """, Long.class, taskId);
        return count != null && count > 0L;
    }

    public boolean isManagedTask(String taskId, String instanceId) {
        if (taskId == null || taskId.isBlank() || instanceId == null || instanceId.isBlank()) {
            return false;
        }
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM oa_process_task WHERE id = ? AND instance_id = ?
                """, Long.class, taskId, instanceId);
        return count != null && count > 0L;
    }

    private Map<String, Object> submission(long dataId) {
        Map<String, Object> row = row("""
                SELECT data_json FROM oa_form_submission WHERE id = ?
                """, dataId);
        return object(value(row.get("data_json"), "{}"));
    }

    private void saveComment(String taskId, String comment, Long operatorId, Timestamp now) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", taskId);
        payload.put("comment", comment);
        jdbc.update("""
                INSERT INTO biz_record (
                    tenant_id, module, business_key, payload_json, status, create_by, create_time
                ) VALUES (1, 'lowcode:task-comment', ?, ?, 'done', ?, ?)
                """, taskId, json(payload), String.valueOf(operatorId), now);
    }

    private String comment(String taskId) {
        Map<String, Object> row = row("""
                SELECT payload_json FROM biz_record
                WHERE module = 'lowcode:task-comment' AND business_key = ?
                ORDER BY id DESC LIMIT 1
                """, taskId);
        return value(object(value(row.get("payload_json"), "{}")).get("comment"), "同意");
    }

    private int flowStatus(String status) {
        return switch (status) {
            case "approved" -> 0;
            case "running" -> 1;
            default -> 2;
        };
    }

    private int formState(String status) {
        return switch (status) {
            case "approved" -> 0;
            case "running" -> 2;
            case "rejected" -> 3;
            default -> 4;
        };
    }

    private List<Map<String, Object>> fields(Map<String, Object> formData) {
        Set<String> seen = new LinkedHashSet<>();
        List<Map<String, Object>> fields = new ArrayList<>();
        collectFields(formData.get("fields"), seen, fields);
        return fields;
    }

    private void collectFields(
            Object raw,
            Set<String> seen,
            List<Map<String, Object>> fields
    ) {
        if (!(raw instanceof List<?> items)) {
            return;
        }
        for (Object item : items) {
            if (item instanceof List<?> nested) {
                collectFields(nested, seen, fields);
            } else if (item instanceof Map<?, ?> field) {
                String model = value(field.get("vModel"), value(field.get("prop"), ""));
                String label = value(field.get("label"), model);
                if (!model.isBlank() && seen.add(model)) {
                    Map<String, Object> fieldInfo = new LinkedHashMap<>();
                    fieldInfo.put("label", label);
                    fieldInfo.put("vModel", model);
                    fieldInfo.put("formId", field.get("formId"));
                    fields.add(fieldInfo);
                }
            }
        }
    }

    private Map<String, Object> historyRow(
            String instanceId,
            String activityId,
            String activityName,
            String activityType,
            long assignee,
            String assigneeName,
            String comment,
            Timestamp startTime,
            Timestamp endTime
    ) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", instanceId + "-" + activityId + "-" + startTime.getTime());
        row.put("processInstanceId", instanceId);
        row.put("activityId", activityId);
        row.put("activityName", activityName);
        row.put("activityType", activityType);
        row.put("assignee", String.valueOf(assignee));
        row.put("assigneeName", assigneeName);
        row.put("comment", comment);
        row.put("startTime", startTime);
        row.put("endTime", endTime);
        row.put("durationInMillis", Math.max(0L, endTime.getTime() - startTime.getTime()));
        return row;
    }

    static Timestamp timestamp(Object value) {
        if (value instanceof Timestamp timestamp) return timestamp;
        if (value instanceof LocalDateTime dateTime) return Timestamp.valueOf(dateTime);
        if (value instanceof java.util.Date date) return new Timestamp(date.getTime());
        if (value == null) return null;
        throw new ApiException(500, "流程时间格式无效");
    }

    private Map<String, Object> element(
            String id,
            String name,
            String type,
            boolean current
    ) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("id", id);
        element.put("name", name);
        element.put("type", type);
        element.put("startId", null);
        element.put("endId", null);
        element.put("pass", true);
        element.put("current", current ? true : null);
        return element;
    }

    private List<Map<String, Object>> nodes(Map<String, Object> processData) {
        if (!(processData.get("nodes") instanceof List<?> rawNodes)) {
            return List.of();
        }
        List<Map<String, Object>> nodes = new ArrayList<>();
        for (Object item : rawNodes) {
            if (item instanceof Map<?, ?> node) {
                Map<String, Object> copy = new LinkedHashMap<>();
                node.forEach((key, value) -> copy.put(String.valueOf(key), value));
                nodes.add(copy);
            }
        }
        return nodes;
    }

    private Set<String> approvalEditableFields(Map<String,Object> instance,Map<String,Object> node,List<Map<String,Object>> nodes) {
        if("handling".equals(node.get("type"))&&!com.seal.oa.workflow.WorkflowHandlingForm.generic(node))return com.seal.oa.delivery.HandoverSplitDefinition.fields(node);
        var fields=new LinkedHashSet<>(stringSet(node.get("editableFields")));
        if(com.seal.oa.workflow.WorkflowHandlingForm.generic(node) && node.containsKey("assignExecutor")) {
            fields.remove("handlerUserId");if(com.seal.oa.workflow.WorkflowHandlingForm.assignsExecutor(node))fields.add("handlerUserId");
        }
        // Handover requires an executor. Older frozen definitions could not configure this field in the designer.
        // Preserve explicitly configured nodes; otherwise assign this responsibility to the final approval node only.
        if("workflowAction".equals(value(instance.get("business_type"),""))
                && "business:341802:handover_submit".equals(value(instance.get("process_key"),""))
                && "approval".equals(value(node.get("type"),""))
                && nodes.stream().filter(n->"approval".equals(value(n.get("type"),""))).noneMatch(n->stringSet(n.get("editableFields")).contains("handlerUserId"))
                && firstApproval(nodes,value(node.get("id"),""))==null)fields.add("handlerUserId");
        return fields;
    }

    private Set<String> stringSet(Object value) {
        if (!(value instanceof List<?> values)) return Set.of();
        return values.stream().filter(String.class::isInstance).map(String.class::cast)
                .filter(item -> item.matches("[A-Za-z][A-Za-z0-9_]{0,63}"))
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
    }

    private Map<String, Object> firstApproval(
            List<Map<String, Object>> nodes,
            String afterNodeId
    ) {
        boolean afterFound = afterNodeId == null;
        for (Map<String, Object> node : nodes) {
            String id = value(node.get("id"), "");
            if (!afterFound) {
                if (id.equals(afterNodeId)) {
                    afterFound = true;
                }
                continue;
            }
            if (Set.of("approval","handling").contains(value(node.get("type"), ""))) {
                return node;
            }
        }
        return null;
    }

    private Assignment nodeAssignee(Map<String,Object> node,Map<String,Object> instance){
        String field=value(node.get("assigneeField"),"");
        if("handling".equals(node.get("type"))){
            if("role".equals(value(node.get("assigneeSource"),"field"))){
                if(com.seal.oa.workflow.WorkflowHandlingForm.generic(node)) {
                    var members=roleMembers(node,number(instance.get("tenant_id"),0));
                    if(members.isEmpty())throw new ApiException(400,"办理角色下没有可用成员，请先配置角色人员");
                    return assignment(members.get(0));
                }
                var person=row("SELECT u.user_id,u.user_name,u.nick_name FROM sys_user u JOIN sys_user_role ur ON ur.user_id=u.user_id JOIN sys_role r ON r.role_id=ur.role_id AND r.tenant_id=u.tenant_id WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND r.status='0' AND r.del_flag='0' AND r.role_key=? ORDER BY u.user_id LIMIT 1",instance.get("tenant_id"),value(node.get("approver"),""));
                if(person.isEmpty())throw new ApiException(400,"办理角色下没有可用成员，请先配置角色人员");return assignment(person);
            }
            if(!Set.of("projectOperatorUserId","handlerUserId","submitterId","managerUserId","ownerUserId").contains(field))throw new ApiException(400,"请选择有效的表单办理人字段");
            long user="submitterId".equals(field)?number(instance.get("starter_id"),0):number(businessData(instance).get(field),0);
            var person=row("SELECT user_id,user_name,nick_name FROM sys_user WHERE user_id=? AND tenant_id=? AND status='0' AND del_flag='0'",user,instance.get("tenant_id"));
            if(person.isEmpty())throw new ApiException(400,"配置的办理人员尚未指定或已停用");return assignment(person);
        }
        return resolveAssignee(value(node.get("approver"),""),number(instance.get("starter_id"),0));
    }

    private List<Map<String,Object>> roleMembers(Map<String,Object> node,long tenant) {
        return jdbc.queryForList("""
                SELECT DISTINCT u.user_id,u.user_name,u.nick_name FROM sys_user u
                JOIN sys_user_role ur ON ur.user_id=u.user_id JOIN sys_role r ON r.role_id=ur.role_id AND r.tenant_id=u.tenant_id
                LEFT JOIN oa_hr_employee e ON e.user_id=u.user_id
                WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND r.status='0' AND r.del_flag='0'
                  AND (e.employment_status IS NULL OR e.employment_status<>'departed') AND r.role_key=? ORDER BY u.user_id
                """,tenant,value(node.get("approver"),""));
    }

    private Map<String,Object> nextWorkflowNode(Map<String,Object> instance,List<Map<String,Object>> nodes,String after){
        boolean found=after==null;
        for(var node:nodes){if(!found){if(after.equals(value(node.get("id"),"")))found=true;continue;}
            String type=value(node.get("type"),"");
            if(Set.of("approval","handling").contains(type))return node;
        }return null;
    }
    private void dispatchNotifications(Map<String,Object> instance,List<Map<String,Object>> nodes,String after,String visit){
        if (after == null && !nodes.isEmpty() && "start".equals(nodes.get(0).get("type")))
            reminders.nodeReached(instance, nodes.get(0), visit);
        boolean found=after==null;
        for(var node:nodes){
            if(!found){if(after.equals(value(node.get("id"),"")))found=true;continue;}
            String type=value(node.get("type"),"");
            if(Set.of("approval","handling").contains(type))break;
            if("notify".equals(type)){
                // Some frozen designs stored explicit CC recipients directly on the node.
                if (node.get("notice") instanceof Map<?,?>
                        || node.get("userIds") instanceof List<?> users && !users.isEmpty()
                        || node.get("roleIds") instanceof List<?> roles && !roles.isEmpty()) {
                    reminders.nodeReached(instance, node, visit);
                } else {
                    sendWorkflowNotice(instance, node); // Preserve the original handover detail for field-only notices.
                }
            }
        }
        // A form predating snapshots must not use the current design's end recipients.
        boolean hasSnapshot = "workflowAction".equals(instance.get("business_type")) || instance.get("form_process_json") != null;
        if (hasSnapshot && "approved".equals(instance.get("status")) && !nodes.isEmpty()) {
            var last = nodes.get(nodes.size() - 1);
            if ("end".equals(last.get("type"))) reminders.nodeReached(instance, last, visit);
        }
    }
    private Map<String,Object> executableDefinition(Object raw) {
        var process = object(raw);
        if (process.isEmpty() && !"{}".equals(value(raw, "").trim()))
            throw new ApiException(400, "流程定义无效，请检查流程设计");
        return com.seal.oa.workflow.WorkflowHandlingForm.withDefaultNodes(process);
    }

    private void requireExecutableProcess(Map<String,Object> processData,List<Map<String,Object>> nodes,Map<String,Object> firstNode) {
        if (firstNode == null && nodes.stream().noneMatch(n -> "notify".equals(n.get("type")))
                && !com.seal.oa.workflow.WorkflowHandlingForm.startEndOnly(processData))
            throw new ApiException(400,"请配置完整流程：开始直接连接结束，或添加审批、办理、提醒节点");
    }

    /** Complete a start/end or notification-only workflow atomically, retaining its execution history. */
    private Map<String,Object> automaticFlow(String processKey,String businessType,long businessId,String flowName,long starter,String starterName,Map<String,Object> processData,List<Map<String,Object>> nodes){
        String instanceId="auto-"+UUID.randomUUID().toString().replace("-","");
        String automaticTask=taskId(instanceId,"automatic");Timestamp now=Timestamp.valueOf(LocalDateTime.now());
        long tenant=number(row("SELECT tenant_id FROM sys_user WHERE user_id=?",starter).get("tenant_id"),1);
        publishDefinition(processKey,flowName,processData);
        jdbc.update("INSERT INTO oa_process_instance(id,tenant_id,process_key,business_type,business_id,starter_id,starter_name,status,start_time,form_process_json) VALUES(?,?,?,?,?,?,?,'running',?,?)",instanceId,tenant,processKey,businessType,businessId,starter,starterName,now,"lowcode".equals(businessType) ? json(processData) : null);
        jdbc.update("INSERT INTO oa_process_task(id,instance_id,task_name,assignee_id,assignee_name,status,create_time,task_kind) VALUES(?,?,'系统自动执行（无需办理）',?,'系统','todo',?,'notify')",automaticTask,instanceId,starter,now);
        if("workflowAction".equals(businessType))actionRequestService.attachWorkflow(businessId,instanceId,automaticTask,"系统自动执行");
        updateBusinessState(instanceId,"审批通过",automaticTask,"");
        jdbc.update("UPDATE oa_process_task SET status='done',complete_time=CURRENT_TIMESTAMP WHERE id=?",automaticTask);
        jdbc.update("UPDATE oa_process_instance SET status='approved',end_time=CURRENT_TIMESTAMP WHERE id=?",instanceId);
        dispatchNotifications(row("SELECT * FROM oa_process_instance WHERE id=?",instanceId),nodes,null,"automatic");
        var result=new LinkedHashMap<String,Object>();result.put("status","completed");result.put("instanceId",instanceId);result.put("taskId",automaticTask);result.put("taskName","系统自动执行");
        if("workflowAction".equals(businessType))result.put("result",actionRequestService.executionResult(businessId));
        return result;
    }
    /** Records an already validated/saved direct business operation without executing it a second time. */
    public void recordCompletedNotifications(long module,String action,long request,String flowName,long starter,String starterName,Map<String,Object> processData){
        String instanceId="notice-"+UUID.randomUUID().toString().replace("-","");long tenant=number(row("SELECT tenant_id FROM sys_user WHERE user_id=?",starter).get("tenant_id"),1);
        jdbc.update("INSERT INTO oa_process_instance(id,tenant_id,process_key,business_type,business_id,starter_id,starter_name,status,start_time,end_time) VALUES(?,?,?,'workflowAction',?,?,?,'approved',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",instanceId,tenant,businessProcessKey(module,action),request,starter,starterName);
        jdbc.update("UPDATE oa_workflow_request SET process_instance_id=?,process_task_name='仅业务提醒，无需办理' WHERE id=? AND tenant_id=?",instanceId,request,tenant);
        dispatchNotifications(row("SELECT * FROM oa_process_instance WHERE id=?",instanceId),nodes(processData),null,"completed-operation");
    }
    private void sendWorkflowNotice(Map<String,Object> instance,Map<String,Object> node){
        if(!"workflowAction".equals(instance.get("business_type")))throw new ApiException(400,"业务提醒节点仅支持业务按钮流程");
        var payload=businessData(instance);var recipients=new LinkedHashSet<Long>();
        for(String field:stringSet(node.get("recipientFields"))){if(!Set.of("submitterId","salesUserId","handlerUserId","projectOperatorUserId").contains(field))throw new ApiException(400,"业务提醒接收对象无效");long user=number(payload.get(field),0);if(user<=0)throw new ApiException(400,"业务提醒接收人员尚未指定");recipients.add(user);}
        if(recipients.isEmpty())throw new ApiException(400,"请配置业务提醒接收对象");
        for(long user:recipients){
            if(row("SELECT user_id FROM sys_user WHERE user_id=? AND tenant_id=? AND status='0' AND del_flag='0'",user,instance.get("tenant_id")).isEmpty())throw new ApiException(400,"业务提醒接收人员已停用");
            String key="workflow-notice-"+instance.get("id")+"-"+node.get("id")+"-"+user;
            jdbc.update("INSERT INTO oa_todo(tenant_id,user_id,title,business_type,business_id,task_id,status) SELECT ?,?,?,'workflowNotice',?,?,'todo' WHERE NOT EXISTS(SELECT 1 FROM oa_todo WHERE tenant_id=? AND task_id=?)",instance.get("tenant_id"),user,"业务提醒："+value(node.get("name"),"业务进展")+" · "+value(payload.get("title"),""),instance.get("business_id"),key,instance.get("tenant_id"),key);
        }
    }

    private String processKey(Map<String, Object> instance) {
        String key = value(instance.get("process_key"), "");
        return key.startsWith(PROCESS_PREFIX) ? key.substring(PROCESS_PREFIX.length()) : "";
    }

    private String businessProcessKey(long moduleId, String actionCode) {
        return "page".equals(actionCode)
                ? BUSINESS_PREFIX + moduleId
                : BUSINESS_PREFIX + moduleId + ":" + actionCode;
    }

    private BusinessProcessKey businessProcessKey(String processKey) {
        String value = processKey.startsWith(BUSINESS_PREFIX)
                ? processKey.substring(BUSINESS_PREFIX.length())
                : processKey;
        String[] parts = value.split(":", 2);
        long moduleId = number(parts.length > 0 ? parts[0] : "", 0L);
        String actionCode = parts.length > 1 && !parts[1].isBlank() ? parts[1] : "page";
        return new BusinessProcessKey(moduleId, actionCode);
    }

    private String taskId(String instanceId, String nodeId) {
        return "task" + TASK_SEPARATOR + instanceId + TASK_SEPARATOR
                + nodeId + TASK_SEPARATOR
                + UUID.randomUUID().toString().replace("-", "");
    }

    private String nodeIdFromTask(String taskId) {
        String[] parts = taskId.split(TASK_SEPARATOR);
        return parts.length >= 3 ? parts[2] : "";
    }

    private Map<String, Object> row(String sql, Object... args) {
        List<Map<String, Object>> rows = jdbc.queryForList(sql, args);
        return rows.isEmpty() ? Map.of() : rows.get(0);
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
            return objectMapper.readValue(
                    String.valueOf(value),
                    new TypeReference<LinkedHashMap<String, Object>>() {
                    }
            );
        } catch (Exception ignored) {
            return new LinkedHashMap<>();
        }
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception exception) {
            throw new ApiException(500, "流程数据序列化失败");
        }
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

    private record Assignment(long id, String name) {
    }

    private record BusinessProcessKey(long moduleId, String actionCode) {
    }
}
