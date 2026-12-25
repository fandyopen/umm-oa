package com.seal.oa.oa;

import com.seal.oa.common.ApiResult;
import com.seal.oa.common.ApiException;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.lowcode.LowCodeWorkflowService;
import com.seal.oa.web.ModuleActionRequirement;
import com.seal.oa.web.RequiresAnyModuleAction;
import com.seal.oa.web.RequiresModuleAction;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/project/crm/contracts")
public class CrmContractController {
    @org.springframework.beans.factory.annotation.Autowired private ContractListGuidanceService guidance;
    private final CrmContractService contracts;
    private final CrmContractWorkflowService workflow;
    private final CustomerFinanceService finance;
    private final ContractLifecycleService lifecycle;
    private final LowCodeWorkflowService approvals;
    public CrmContractController(CrmContractService contracts, CrmContractWorkflowService workflow, CustomerFinanceService finance, ContractLifecycleService lifecycle, LowCodeWorkflowService approvals) {
        this.contracts = contracts;
        this.workflow = workflow;
        this.finance = finance;
        this.lifecycle = lifecycle;
        this.approvals = approvals;
    }

    @GetMapping
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 341201, action = "access"),
            @ModuleActionRequirement(moduleId = 341202, action = "access"),
            @ModuleActionRequirement(moduleId = 341203, action = "access"),
            @ModuleActionRequirement(moduleId = 341204, action = "access")
    })
    @com.seal.oa.workflow.PendingWorkflowView({"contract"}) public Map<String, Object> list(@RequestParam Map<String, String> query) {
        List<Map<String, Object>> rows = contracts.list(query);
        int page = positive(query.get("pageNum"), 1);
        int size = Math.min(positive(query.get("pageSize"), 20), 200);
        long offset = (long) (page - 1) * size;
        var pageRows=rows.subList((int) Math.min(offset, rows.size()), (int) Math.min(offset + size, rows.size()));
        guidance.enrich(pageRows);
        Map<String, Object> result = ApiResult.page(pageRows, rows.size());
        result.put("summary", contracts.summary(rows));
        result.put("people",contracts.responsiblePeople());
        return result;
    }

    @GetMapping("/customers")
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 341201, action = "access"),
            @ModuleActionRequirement(moduleId = 341202, action = "access"),
            @ModuleActionRequirement(moduleId = 341203, action = "access"),
            @ModuleActionRequirement(moduleId = 341204, action = "access"),
            @ModuleActionRequirement(moduleId = 341205, action = "access")
    })
    public Map<String, Object> customers(@RequestParam(defaultValue = "") String name) { return ApiResult.ok(contracts.customerOptions(name)); }

    @GetMapping("/settlement-options")
    @RequiresModuleAction(moduleId=341201,action="access")
    public Map<String,Object> settlementOptions() { return ApiResult.ok(contracts.settlementOptions()); }

    @GetMapping("/{id}")
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 341201, action = "access"),
            @ModuleActionRequirement(moduleId = 341202, action = "access"),
            @ModuleActionRequirement(moduleId = 341203, action = "access"),
            @ModuleActionRequirement(moduleId = 341204, action = "access"),
            @ModuleActionRequirement(moduleId = 341205, action = "access"),
            @ModuleActionRequirement(moduleId = 341101, action = "access")
    })
    @com.seal.oa.workflow.PendingWorkflowView({"contract"}) public Map<String, Object> detail(@PathVariable long id) { return ApiResult.ok(contracts.detail(id)); }

    @GetMapping("/{id}/approval-task")
    @RequiresModuleAction(moduleId = 341202, action = "approve")
    public Map<String, Object> approvalTask(@PathVariable long id) {
        var task = contracts.approvalTask(id);
        if (task.isEmpty()) throw new ApiException(409, "该合同当前没有待您审批的任务，请刷新列表");
        return ApiResult.ok(approvals.pendingTask(String.valueOf(task.get("taskId")), AuthContext.userId()));
    }

    @PostMapping
    @RequiresModuleAction(moduleId = 341201, action = "add")
    public Map<String, Object> create(@RequestBody Map<String, Object> body) { return ApiResult.ok(contracts.create(body)); }

    @PutMapping("/{id}")
    @RequiresModuleAction(moduleId = 341201, action = "edit")
    public Map<String, Object> update(@PathVariable long id, @RequestBody Map<String, Object> body) { return ApiResult.ok(contracts.update(id, body)); }

    @PutMapping("/{id}/name")
    @RequiresModuleAction(moduleId = 341201, action = "edit")
    public Map<String, Object> rename(@PathVariable long id, @RequestBody Map<String, Object> body) { return ApiResult.ok(contracts.rename(id, body)); }

    @DeleteMapping("/{id}")
    @RequiresModuleAction(moduleId = 341201, action = "remove")
    public Map<String, Object> delete(@PathVariable long id, @RequestBody(required=false) Map<String,Object> body) {
        return ApiResult.ok(lifecycle.delete(id, body==null?Map.of("revision",contracts.detail(id).get("revision")):body));
    }

    @PostMapping("/{id}/withdraw")
    @RequiresModuleAction(moduleId=341201,action="withdraw")
    public Map<String,Object> withdraw(@PathVariable long id,@RequestBody Map<String,Object> body) { return ApiResult.ok(lifecycle.withdraw(id,body)); }

    @PostMapping("/{id}/void")
    @RequiresModuleAction(moduleId=341201,action="void")
    public Map<String,Object> voidContract(@PathVariable long id,@RequestBody Map<String,Object> body) { return ApiResult.ok(workflow.lifecycle(id,"void",body)); }

    @PostMapping("/{id}/terminate")
    @RequiresModuleAction(moduleId=341201,action="terminate")
    public Map<String,Object> terminate(@PathVariable long id,@RequestBody Map<String,Object> body) { return ApiResult.ok(workflow.lifecycle(id,"terminate",body)); }

    @PostMapping("/{id}/submit")
    @RequiresModuleAction(moduleId = 341201, action = "submit")
    public Map<String, Object> submit(@PathVariable long id, @RequestBody Map<String, Object> body) { return ApiResult.ok(workflow.submit(id, body)); }

    @PostMapping("/{id}/approve")
    @RequiresModuleAction(moduleId = 341202, action = "approve")
    // Compatibility for pending contracts created before the unified workflow was introduced.
    public Map<String, Object> approve(@PathVariable long id, @RequestBody Map<String, Object> body) { return ApiResult.ok(contracts.approveLegacy(id, body)); }

    @PostMapping("/{id}/sign")
    @RequiresModuleAction(moduleId = 341201, action = "sign")
    public Map<String, Object> sign(@PathVariable long id, @RequestBody Map<String, Object> body) { return ApiResult.ok(workflow.sign(id, body)); }

    @PostMapping("/{id}/revision")
    @RequiresModuleAction(moduleId = 341204, action = "edit")
    public Map<String, Object> revision(@PathVariable long id, @RequestBody Map<String, Object> body) { return ApiResult.ok(contracts.revision(id, body)); }

    @PostMapping("/{id}/finish")
    @RequiresModuleAction(moduleId = 341201, action = "edit")
    public Map<String, Object> finish(@PathVariable long id, @RequestBody Map<String, Object> body) { return ApiResult.ok(contracts.finish(id, body)); }

    @PostMapping("/{id}/receipts")
    @RequiresModuleAction(moduleId = 341203, action = "receive")
    public Map<String, Object> receipt(@PathVariable long id, @RequestBody Map<String, Object> body) { return ApiResult.ok(finance.registerFromContract(id, body)); }

    @PostMapping("/{id}/reminder-log")
    @RequiresModuleAction(moduleId = 341205, action = "handle")
    public Map<String, Object> handle(@PathVariable long id, @RequestBody Map<String, Object> body) { contracts.handleReminder(id, body); return ApiResult.ok(); }

    private int positive(String value, int fallback) {
        try { return Math.max(Integer.parseInt(value), 1); } catch (Exception ignored) { return fallback; }
    }
}
