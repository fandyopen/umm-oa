package com.seal.oa.delivery;

import com.seal.oa.common.ApiResult;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.web.*;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/project/delivery")
public class DeliveryProjectController {
    private final DeliveryProjectService service;
    private final RecruitmentService recruitment;
    public DeliveryProjectController(DeliveryProjectService service, RecruitmentService recruitment) { this.service=service; this.recruitment=recruitment; }
    @GetMapping("/overview") @RequiresAnyModuleAction({@ModuleActionRequirement(moduleId=341801,action="access"),@ModuleActionRequirement(moduleId=341802,action="access")})
    public Map<String,Object> overview() { return ApiResult.ok(service.overview()); }
    @GetMapping("/my-projects") @RequiresAnyModuleAction({@ModuleActionRequirement(moduleId=341305,action="access"),@ModuleActionRequirement(moduleId=341208,action="access"),@ModuleActionRequirement(moduleId=341307,action="access")})
    @com.seal.oa.workflow.PendingWorkflowView({"project"}) public Map<String,Object> myProjects(@RequestParam Map<String,String> q) { return recruitment.page(service.myProjects(q),q); }
    @GetMapping("/my-projects/{id}") @RequiresAnyModuleAction({@ModuleActionRequirement(moduleId=341305,action="access"),@ModuleActionRequirement(moduleId=341208,action="access"),@ModuleActionRequirement(moduleId=341307,action="access")})
    @com.seal.oa.workflow.PendingWorkflowView({"project","job:jobs"}) public Map<String,Object> myDetail(@PathVariable long id) { return ApiResult.ok(service.myDetail(id)); }
    @GetMapping("/my-projects/{id}/available-jobs") @RequiresModuleAction(moduleId=341305,action="jobs")
    public Map<String,Object> myJobs(@PathVariable long id) { return ApiResult.ok(service.myAvailableJobs(id)); }
    @GetMapping("/projects") @RequiresModuleAction(moduleId=341802,action="access")
    @com.seal.oa.workflow.PendingWorkflowView({"project"}) public Map<String,Object> projects(@RequestParam Map<String,String> q) { return service.workspace(q); }
    @GetMapping("/projects/{id}") @RequiresModuleAction(moduleId=341802,action="access")
    @com.seal.oa.workflow.PendingWorkflowView({"project","job:jobs"}) public Map<String,Object> detail(@PathVariable long id) { return ApiResult.ok(service.detail(id)); }
    @GetMapping("/projects/{id}/available-jobs") @RequiresModuleAction(moduleId=341802,action="jobs")
    public Map<String,Object> jobs(@PathVariable long id) { return ApiResult.ok(service.availableJobs(id)); }
    @GetMapping("/assignable-projects") @RequiresModuleAction(moduleId=341802,action="assign")
    public Map<String,Object> assignableProjects(){return ApiResult.ok(service.assignableProjectOptions());}
    @GetMapping("/options") @RequiresModuleAction(moduleId=341802,action="access")
    public Map<String,Object> options() { return ApiResult.ok(service.options()); }
    @PostMapping("/projects/{projectId}/service-jobs") @RequiresModuleAction(moduleId=341802,action="service_followup")
    public Map<String,Object> createServiceJob(@PathVariable long projectId,@RequestBody Map<String,Object> body) { return ApiResult.ok(service.saveServiceJob(projectId,0,body)); }
    @PutMapping("/projects/{projectId}/service-jobs/{jobId}") @RequiresModuleAction(moduleId=341802,action="service_followup")
    public Map<String,Object> editServiceJob(@PathVariable long projectId,@PathVariable long jobId,@RequestBody Map<String,Object> body) { return ApiResult.ok(service.saveServiceJob(projectId,jobId,body)); }
    @PostMapping("/projects/{projectId}/service-jobs/{jobId}/complete") @RequiresModuleAction(moduleId=341802,action="service_followup")
    public Map<String,Object> completeServiceJob(@PathVariable long projectId,@PathVariable long jobId,@RequestBody Map<String,Object> body) { service.completeServiceJob(projectId,jobId,body);return ApiResult.ok(); }
    @GetMapping("/followup-assignees")
    public Map<String,Object> followupAssignees(@RequestParam String instanceId, @RequestParam String taskId) {
        return ApiResult.ok(Map.of("rows",service.followupAssignees(instanceId,taskId)));
    }
    @GetMapping("/people")
    @RequiresAnyModuleAction({@ModuleActionRequirement(moduleId=341803,action="access"),@ModuleActionRequirement(moduleId=341802,action="assign"),@ModuleActionRequirement(moduleId=341802,action="assign_job"),@ModuleActionRequirement(moduleId=341305,action="assign_job")})
    public Map<String,Object> people(@RequestParam Map<String,String> q) { return recruitment.page(service.people(q),q); }
}
