package com.seal.oa.commission;

import com.seal.oa.common.ApiResult;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/project/commission")
public class CommissionController {
    private final CommissionService service;private final CommissionBaseSchemeService baseSchemes;
    public CommissionController(CommissionService service,CommissionBaseSchemeService baseSchemes){this.service=service;this.baseSchemes=baseSchemes;}
    @GetMapping("/department/base-schemes") public Map<String,Object> baseSchemes(){return ApiResult.ok(baseSchemes.list());}
    @PostMapping("/department/base-schemes") public Map<String,Object> addBaseScheme(@RequestBody Map<String,Object> body){return ApiResult.ok(baseSchemes.save(null,body));}
    @PutMapping("/department/base-schemes/{id}") public Map<String,Object> editBaseScheme(@PathVariable long id,@RequestBody Map<String,Object> body){return ApiResult.ok(baseSchemes.save(id,body));}
    @GetMapping("/monthly") @com.seal.oa.workflow.PendingWorkflowView({"commission:batch","commission:batches"}) public Map<String,Object> monthly(@RequestParam String period,@RequestParam(required=false) Long batchId){return ApiResult.ok(CommissionMonthlyWorkbench.load(service,period,batchId));}
    @PostMapping("/monthly/reviews/draft") public Map<String,Object> saveReview(@RequestBody Map<String,Object> body){return ApiResult.ok(service.saveReviews(body,false));}
    @PostMapping("/monthly/reviews/publish") public Map<String,Object> publishReview(@RequestBody Map<String,Object> body){return ApiResult.ok(service.saveReviews(body,true));}
    @PostMapping("/monthly/employees/draft") public Map<String,Object> saveMonthlyEmployeeDraft(@RequestBody Map<String,Object> body){return ApiResult.ok(service.saveMonthlyEmployeeDraft(body));}
    @PostMapping("/monthly/employees/amounts") public Map<String,Object> saveMonthlyEmployeeAmounts(@RequestBody Map<String,Object> body){return ApiResult.ok(service.saveMonthlyEmployeeAmounts(body));}
    @PostMapping("/monthly/employees/bulk-amounts") public Map<String,Object> saveMonthlyEmployeeAmountsBatch(@RequestBody Map<String,Object> body){return ApiResult.ok(service.saveMonthlyEmployeeAmountsBatch(body));}
    @PostMapping("/monthly/recalculate") public Map<String,Object> recalculateMonthly(@RequestBody Map<String,Object> body){return ApiResult.ok(service.recalculateMonthly(body));}
    @GetMapping("/department/options") public Map<String,Object> departmentOptions(){return ApiResult.ok(service.departmentOptions());}
    @GetMapping("/department/plans") public Map<String,Object> departmentPlanCatalog(){return ApiResult.ok(service.departmentPlanCatalog());}
    @GetMapping("/department/plans/{type}/{id}") public Map<String,Object> departmentPlan(@PathVariable String type,@PathVariable long id){return ApiResult.ok(service.departmentPlan(type,id));}
    @PostMapping("/department/plans/{type}/{id}") public Map<String,Object> saveDepartmentPlan(@PathVariable String type,@PathVariable long id,@RequestBody Map<String,Object> body){return ApiResult.ok(service.saveDepartmentPlan(type,id,body));}
    @GetMapping("/department/projects/{id}/statements") @com.seal.oa.workflow.PendingWorkflowView({"statement"}) public Map<String,Object> departmentStatements(@PathVariable long id){return ApiResult.ok(service.departmentStatements(id));}
    @GetMapping("/department/statements/{id}") public Map<String,Object> departmentBasis(@PathVariable long id){return ApiResult.ok(service.departmentBasis(id));}
    @PostMapping("/department/statements/{id}") public Map<String,Object> saveDepartmentBasis(@PathVariable long id,@RequestBody Map<String,Object> body){service.departmentBasis(id);throw new com.seal.oa.common.ApiException(410,"部门提成核定已移除，请在客户账单使用“核定毛利／提成”");}
    @PostMapping("/batches/{id}/employees/adjust") public Map<String,Object> adjustEmployee(@PathVariable long id,@RequestBody Map<String,Object> body){return ApiResult.ok(service.adjustEmployee(id,body));}
    @GetMapping("/rules") public Map<String,Object> rules(){return ApiResult.ok(service.rules());}
    @PostMapping("/rules") public Map<String,Object> saveRule(@RequestBody Map<String,Object>b){return ApiResult.ok(service.saveRule(b));}
    @PostMapping("/rules/{id}/enabled") public Map<String,Object> enable(@PathVariable long id,@RequestBody Map<String,Object>b){service.toggleRule(id,b);return ApiResult.ok();}
    @GetMapping("/options") public Map<String,Object> options(){return ApiResult.ok(service.options());}
    @GetMapping("/contracts/{id}") public Map<String,Object> contract(@PathVariable long id){return ApiResult.ok(service.contractCommission(id));}
    @PostMapping("/contracts/{id}") public Map<String,Object> saveContract(@PathVariable long id,@RequestBody Map<String,Object>b){return ApiResult.ok(service.saveContractCommission(id,b));}
    @PostMapping("/contracts/{id}/confirm") public Map<String,Object> confirmContract(@PathVariable long id,@RequestBody Map<String,Object>b){return ApiResult.ok(service.confirmContractCommission(id,b));}
    @PostMapping("/contracts/{id}/acceptances") public Map<String,Object> acceptance(@PathVariable long id,@RequestBody Map<String,Object>b){return ApiResult.ok(service.acceptDelivery(id,b));}
    @GetMapping("/applications/{id}") public Map<String,Object> attribution(@PathVariable long id){return ApiResult.ok(service.attributionForApplication(id));}
    @PostMapping("/applications/{id}") public Map<String,Object> saveAttribution(@PathVariable long id,@RequestBody Map<String,Object>b){return ApiResult.ok(service.saveAttribution(id,b));}
    @PostMapping("/attributions/{id}/confirm") public Map<String,Object> confirm(@PathVariable long id,@RequestBody Map<String,Object>b){service.confirmAttribution(id,b,true);return ApiResult.ok();}
    @PostMapping("/attributions/{id}/reopen") public Map<String,Object> reopen(@PathVariable long id,@RequestBody Map<String,Object>b){service.confirmAttribution(id,b,false);return ApiResult.ok();}
    @GetMapping("/receipts/{id}/allocation") public Map<String,Object> allocation(@PathVariable long id){
        var result=new java.util.LinkedHashMap<>(service.allocation(id));result.put("signature",service.allocationSignature(id));return ApiResult.ok(result);
    }
    @PostMapping("/receipts/{id}/allocation") public Map<String,Object> allocate(@PathVariable long id,@RequestBody Map<String,Object>b){service.allocate(id,b);return ApiResult.ok();}
    @GetMapping("/overview") public Map<String,Object> overview(@RequestParam(required=false) String cutoff){return ApiResult.ok(service.overview(cutoff));}
    @GetMapping("/board/{side}") public Map<String,Object> board(@PathVariable String side,@RequestParam Map<String,String> query){return ApiResult.ok(service.board(side,query));}
    @GetMapping("/batches") @com.seal.oa.workflow.PendingWorkflowView({"commission"}) public Map<String,Object> batches(){return ApiResult.ok(service.batches());}
    @PostMapping("/batches") public Map<String,Object> generate(@RequestBody Map<String,Object>b){return ApiResult.ok(service.generate(0,b));}
    @GetMapping("/batches/{id}") @com.seal.oa.workflow.PendingWorkflowView({"commission","commission:batch"}) public Map<String,Object> detail(@PathVariable long id){return ApiResult.ok(service.detail(id));}
    @PostMapping("/batches/{id}/recalculate") public Map<String,Object> regenerate(@PathVariable long id,@RequestBody Map<String,Object>b){return ApiResult.ok(service.generate(id,b));}
    @PostMapping("/batches/{id}/void") public Map<String,Object> voidBatch(@PathVariable long id,@RequestBody Map<String,Object>b){service.voidBatch(id,b);return ApiResult.ok();}
    @PostMapping("/batches/{id}/payroll") public Map<String,Object> payroll(@PathVariable long id,@RequestBody Map<String,Object>b){return ApiResult.ok(service.toPayroll(id,b));}
    @PostMapping("/legacy-payroll/{id}/consolidate") public Map<String,Object> consolidateLegacyPayroll(@PathVariable long id){return ApiResult.ok(service.consolidateLegacyPayroll(id));}
    @GetMapping("/self") public Map<String,Object> self(){return ApiResult.ok(service.self());}
    @GetMapping("/self/overview") public Map<String,Object> selfOverview(){return ApiResult.ok(service.selfOverview());}
}
