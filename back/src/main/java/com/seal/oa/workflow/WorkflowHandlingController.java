package com.seal.oa.workflow;

import com.seal.oa.common.*;
import com.seal.oa.lowcode.LowCodeWorkflowService;
import com.seal.oa.system.SystemService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/workflow")
public class WorkflowHandlingController {
    private final LowCodeWorkflowService engine;
    private final WorkflowHandlingService service;
    private final SystemService system;
    private final JdbcTemplate jdbc;
    public WorkflowHandlingController(LowCodeWorkflowService engine,WorkflowHandlingService service,SystemService system,JdbcTemplate jdbc) {this.engine=engine;this.service=service;this.system=system;this.jdbc=jdbc;}

    @GetMapping("/handling/executors")
    public Map<String,Object> executors(@RequestParam String taskId) {
        var user=system.requireCurrentUser();var task=engine.pendingTask(taskId,user.userId());
        if(!Boolean.TRUE.equals(task.get("canHandle")) || !Boolean.TRUE.equals(task.get("assignExecutor")))throw new ApiException(403,"当前节点未授权指定执行人");
        return ApiResult.ok(service.executors(user.tenantId()));
    }

    private Map<String,Object> execution(long id,boolean lock) {
        var user=system.requireCurrentUser();
        var rows=jdbc.queryForList("SELECT * FROM oa_todo WHERE id=? AND user_id=? AND tenant_id=? AND business_type='workflowExecution'"+(lock?" FOR UPDATE":""),id,user.userId(),user.tenantId());
        if(rows.isEmpty())throw new ApiException(403,"该执行待办不存在或不属于你");
        return rows.get(0);
    }

    @GetMapping("/executions/{id}")
    public Map<String,Object> detail(@PathVariable long id) {
        var todo=execution(id,false);String key=String.valueOf(todo.get("task_id"));
        if(!key.startsWith("workflow-execution:"))throw new ApiException(409,"执行待办编号无效");
        String instance=key.substring("workflow-execution:".length());
        var tasks=jdbc.queryForList("SELECT t.id FROM oa_process_task t JOIN oa_process_instance i ON i.id=t.instance_id WHERE i.id=? AND i.tenant_id=? AND i.status='approved' ORDER BY t.complete_time DESC,t.create_time DESC LIMIT 1",instance,todo.get("tenant_id"));
        if(tasks.isEmpty())throw new ApiException(409,"对应流程尚未完成或已不存在");
        var detail=engine.approvalDetail(String.valueOf(tasks.get(0).get("id")),system.requireCurrentUser().tenantId());
        detail.put("canApprove",false);detail.put("canHandle",false);detail.put("nodeType","execution");detail.put("type","done");detail.put("approvalEditableFields",List.of());detail.put("handlingEditableFields",List.of());
        detail.put("executionTodoId",id);detail.put("canCompleteExecution","todo".equals(todo.get("status")));detail.put("taskName","执行办理");
        return ApiResult.ok(detail);
    }

    @PostMapping("/executions/{id}/complete")
    @Transactional
    public Map<String,Object> complete(@PathVariable long id) {
        var todo=execution(id,true);
        if("cancelled".equals(todo.get("status")))throw new ApiException(409,"执行人已调整，该待办已取消");
        jdbc.update("UPDATE oa_todo SET status='done' WHERE id=? AND user_id=? AND status='todo'",id,system.requireCurrentUser().userId());
        return ApiResult.ok();
    }
}
