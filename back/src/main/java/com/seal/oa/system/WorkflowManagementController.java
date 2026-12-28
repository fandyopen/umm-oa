package com.seal.oa.system;

import com.seal.oa.common.ApiResult;
import com.seal.oa.workflow.ApprovalWorkOrderService;
import com.seal.oa.web.RequiresModuleAction;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/system/workflows")
@RequiresModuleAction(moduleId = 340773L, action = "access")
public class WorkflowManagementController {
    private final WorkflowManagementService workflows;
    private final ApprovalWorkOrderService workOrders;
    private final SystemService system;

    public WorkflowManagementController(WorkflowManagementService workflows, ApprovalWorkOrderService workOrders, SystemService system) {
        this.workflows = workflows;
        this.workOrders = workOrders;
        this.system = system;
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam Map<String, String> query) {
        return ApiResult.ok(workflows.list(system.requireCurrentUser(), query));
    }

    @GetMapping("/todo-messages")
    public Map<String, Object> todoMessages() {
        return ApiResult.ok(workflows.todoMessages(system.requireCurrentUser()));
    }

    @GetMapping("/detail")
    public Map<String, Object> detail(@RequestParam Map<String, String> query) {
        return ApiResult.ok(workflows.detail(system.requireCurrentUser(), query));
    }

    @org.springframework.web.bind.annotation.PutMapping("/name")
    public Map<String,Object> rename(@org.springframework.web.bind.annotation.RequestBody Map<String,Object> body) {
        workflows.rename(system.requireCurrentUser(),body);
        return ApiResult.ok();
    }

    @org.springframework.web.bind.annotation.PutMapping("/settings")
    public Map<String,Object> settings(@org.springframework.web.bind.annotation.RequestBody Map<String,Object> body) {
        workflows.saveSettings(system.requireCurrentUser(),body);
        return ApiResult.ok();
    }

    @GetMapping("/orders")
    @com.seal.oa.workflow.PendingWorkflowView({"task"}) public Map<String, Object> orders(@RequestParam Map<String, String> query) {
        return ApiResult.ok(workOrders.list(system.requireCurrentUser(), query));
    }

    @GetMapping("/orders/detail")
    @com.seal.oa.workflow.PendingWorkflowView({"task"}) public Map<String, Object> orderDetail(@RequestParam String instanceId) {
        return ApiResult.ok(workOrders.detail(system.requireCurrentUser(), instanceId));
    }

    @PostMapping("/orders/{instanceId}/cancel")
    public Map<String, Object> cancelOrder(@PathVariable String instanceId, @org.springframework.web.bind.annotation.RequestBody Map<String, Object> body) {
        return ApiResult.ok(workOrders.cancelAsAdmin(system.requireCurrentUser(), instanceId, body));
    }
}
