package com.seal.oa.oa;

import com.seal.oa.common.ApiResult;
import com.seal.oa.web.RequiresModuleAction;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/project/department-dashboard")
public class DepartmentDashboardController {
    private final PersonalDashboardService service;
    public DepartmentDashboardController(PersonalDashboardService service){this.service=service;}
    @GetMapping("/customer") @RequiresModuleAction(moduleId=341112,action="access")
    public Map<String,Object> customer(@RequestParam Map<String,String> query){return ApiResult.ok(service.department(true,query));}
    @GetMapping("/customer/projects") @RequiresModuleAction(moduleId=341112,action="access")
    @com.seal.oa.workflow.PendingWorkflowView({"project"})
    public Map<String,Object> customerProjects(@RequestParam Map<String,String> query){return ApiResult.ok(service.customerDepartmentProjects(query));}
    @GetMapping("/delivery") @RequiresModuleAction(moduleId=341802,action="view_department")
    public Map<String,Object> delivery(@RequestParam Map<String,String> query){return ApiResult.ok(service.department(false,query));}
    @GetMapping("/customer/people/{user}") @RequiresModuleAction(moduleId=341112,action="access")
    @com.seal.oa.workflow.PendingWorkflowView({"project"}) public Map<String,Object> customerPerson(@PathVariable long user,@RequestParam Map<String,String> query){return ApiResult.ok(service.departmentPerson(true,user,query));}
    @GetMapping("/delivery/people/{user}") @RequiresModuleAction(moduleId=341802,action="view_department")
    @com.seal.oa.workflow.PendingWorkflowView({"project"}) public Map<String,Object> deliveryPerson(@PathVariable long user,@RequestParam Map<String,String> query){return ApiResult.ok(service.departmentPerson(false,user,query));}
    @GetMapping("/customer/people/{user}/projects/{project}") @RequiresModuleAction(moduleId=341112,action="access")
    public Map<String,Object> customerProject(@PathVariable long user,@PathVariable long project,@RequestParam Map<String,String> query){return ApiResult.ok(service.departmentProject(true,user,project,query));}
    @GetMapping("/delivery/people/{user}/projects/{project}") @RequiresModuleAction(moduleId=341802,action="view_department")
    public Map<String,Object> deliveryProject(@PathVariable long user,@PathVariable long project,@RequestParam Map<String,String> query){return ApiResult.ok(service.departmentProject(false,user,project,query));}
    @GetMapping("/recruitment") @RequiresModuleAction(moduleId=341304,action="access")
    public Map<String,Object> recruitment(@RequestParam Map<String,String> query){return ApiResult.ok(service.department("recruitment",query));}
    @GetMapping("/recruitment/people/{user}") @RequiresModuleAction(moduleId=341304,action="access")
    @com.seal.oa.workflow.PendingWorkflowView({"project"}) public Map<String,Object> recruitmentPerson(@PathVariable long user,@RequestParam Map<String,String> query){return ApiResult.ok(service.departmentPerson("recruitment",user,query));}
    @GetMapping("/recruitment/people/{user}/projects/{project}") @RequiresModuleAction(moduleId=341304,action="access")
    public Map<String,Object> recruitmentProject(@PathVariable long user,@PathVariable long project,@RequestParam Map<String,String> query){return ApiResult.ok(service.departmentProject("recruitment",user,project,query));}
}
