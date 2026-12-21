package com.seal.oa.oa;

import com.seal.oa.common.ApiResult;
import com.seal.oa.web.RequiresModuleAction;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/project/my-dashboard")
public class PersonalDashboardController {
    private final PersonalDashboardService service;
    public PersonalDashboardController(PersonalDashboardService service) { this.service = service; }

    @GetMapping("/customer") @RequiresModuleAction(moduleId=341207, action="access")
    public Map<String,Object> customer(@RequestParam Map<String,String> query) { return ApiResult.ok(service.dashboard(true, query)); }
    @GetMapping("/delivery") @RequiresModuleAction(moduleId=341804, action="access")
    public Map<String,Object> delivery(@RequestParam Map<String,String> query) { return ApiResult.ok(service.dashboard(false, query)); }
    @GetMapping("/customer/projects/{id}") @RequiresModuleAction(moduleId=341207, action="access")
    public Map<String,Object> customerProject(@PathVariable long id, @RequestParam Map<String,String> query) { return ApiResult.ok(service.detail(true, id, query)); }
    @GetMapping("/delivery/projects/{id}") @RequiresModuleAction(moduleId=341804, action="access")
    public Map<String,Object> deliveryProject(@PathVariable long id, @RequestParam Map<String,String> query) { return ApiResult.ok(service.detail(false, id, query)); }
    @GetMapping("/recruitment") @RequiresModuleAction(moduleId=341306, action="access")
    public Map<String,Object> recruitment(@RequestParam Map<String,String> query) { return ApiResult.ok(service.dashboard("recruitment", query)); }
    @GetMapping("/recruitment/projects/{id}") @RequiresModuleAction(moduleId=341306, action="access")
    public Map<String,Object> recruitmentProject(@PathVariable long id, @RequestParam Map<String,String> query) { return ApiResult.ok(service.detail("recruitment", id, query)); }
}
