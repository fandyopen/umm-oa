package com.seal.oa.delivery;
import com.seal.oa.common.ApiResult;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController @RequestMapping("/project/delivery/projects/{project}")
public class ProjectRecruitmentController {
    @GetMapping("/recruitment-progress") public Map<String,Object> progress(@PathVariable long project){return ApiResult.ok(service.progress(project));}
    private final ProjectRecruitmentService service;
    public ProjectRecruitmentController(ProjectRecruitmentService service){this.service=service;}
    @GetMapping("/recruitment-roster") @com.seal.oa.workflow.PendingWorkflowView({"recruit-entry"}) public Map<String,Object> roster(@PathVariable long project){return ApiResult.ok(service.roster(project));}
    @GetMapping("/assignment-employees") public Map<String,Object> employees(@PathVariable long project,@RequestParam(defaultValue="") String keyword){return ApiResult.ok(service.existingEmployees(project,keyword));}
}
