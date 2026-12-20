package com.seal.oa.hr;
import com.seal.oa.common.ApiResult;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController @RequestMapping("/project/delivery")
public class ProjectPayrollSourceController {
    private final ProjectPayrollSourceService s;
    public ProjectPayrollSourceController(ProjectPayrollSourceService s){this.s=s;}
    @GetMapping("/projects/{project}/payroll-sources") public Map<String,Object> list(@PathVariable long project){return ApiResult.ok(s.list(project));}
    @PostMapping("/projects/{project}/payroll-sources") public Map<String,Object> save(@PathVariable long project,@RequestBody Map<String,Object> b){return ApiResult.ok(s.save(project,b));}
    @PostMapping("/projects/{project}/payroll-sources/{id}/submit") public Map<String,Object> submit(@PathVariable long project,@PathVariable long id,@RequestBody Map<String,Object> b){s.submit(project,id,b);return ApiResult.ok();}
    @PostMapping("/projects/{project}/payroll-sources/{id}/withdraw") public Map<String,Object> withdraw(@PathVariable long project,@PathVariable long id,@RequestBody Map<String,Object> b){s.withdraw(project,id,b);return ApiResult.ok();}
    @PostMapping("/projects/{project}/payroll-sources/{id}/return") public Map<String,Object> reject(@PathVariable long project,@PathVariable long id,@RequestBody Map<String,Object> b){s.reject(project,id,b);return ApiResult.ok();}
    @PostMapping("/projects/{project}/payroll-sources/{id}/generate") public Map<String,Object> generate(@PathVariable long project,@PathVariable long id,@RequestBody Map<String,Object> b){return ApiResult.ok(s.generate(project,id,b));}
    @GetMapping("/payroll-space-sources") public Map<String,Object> sources(){return ApiResult.ok(s.sources());}
}
