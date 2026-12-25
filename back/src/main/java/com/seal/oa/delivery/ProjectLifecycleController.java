package com.seal.oa.delivery;

import com.seal.oa.common.ApiResult;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController @RequestMapping("/project/delivery")
public class ProjectLifecycleController {
    private final ProjectRecordLifecycleService records;
    private final ProjectMonthlyService monthly;
    private final DeliveryProjectService projects;
    public ProjectLifecycleController(ProjectRecordLifecycleService records,ProjectMonthlyService monthly,DeliveryProjectService projects){this.records=records;this.monthly=monthly;this.projects=projects;}
    @GetMapping("/projects/{id}/deletion-preview") public Map<String,Object> projectPreview(@PathVariable long id){return ApiResult.ok(records.preview(false,id));}
    @PostMapping("/projects/{id}/remove") public Map<String,Object> removeProject(@PathVariable long id,@RequestBody Map<String,Object> body){return ApiResult.ok(records.remove(false,id,body));}
    @GetMapping("/handovers/{id}/deletion-preview") public Map<String,Object> handoverPreview(@PathVariable long id){return ApiResult.ok(records.preview(true,id));}
    @PostMapping("/handovers/{id}/remove") public Map<String,Object> removeHandover(@PathVariable long id,@RequestBody Map<String,Object> body){return ApiResult.ok(records.remove(true,id,body));}
    @PostMapping("/handovers/{id}/cancel") public Map<String,Object> cancelHandover(@PathVariable long id,@RequestBody Map<String,Object> body){records.cancelHandover(id,body);return ApiResult.ok();}
    @PostMapping("/projects/drafts") public Map<String,Object> saveDraft(@RequestBody Map<String,Object> body){return ApiResult.ok(projects.saveDraft(body));}
    @GetMapping("/projects/{id}/monthly-fulfillments") @com.seal.oa.workflow.PendingWorkflowView({"monthly"}) public Map<String,Object> monthly(@PathVariable long id){return ApiResult.ok(monthly.view(id));}
    @PostMapping("/projects/{id}/monthly-fulfillments") public Map<String,Object> saveMonthly(@PathVariable long id,@RequestBody Map<String,Object> body){return ApiResult.ok(monthly.save(id,body));}
    @GetMapping("/projects/{id}/monthly-fulfillments/{record}/task") public Map<String,Object> monthlyTask(@PathVariable long id,@PathVariable long record){return ApiResult.ok(monthly.task(id,record));}
    @GetMapping("/projects/{id}/monthly-fulfillments/{record}/completion-check") public Map<String,Object> completionCheck(@PathVariable long id,@PathVariable long record){return ApiResult.ok(monthly.completionCheck(id,record));}
}
