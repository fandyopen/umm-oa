package com.seal.oa.delivery;

import com.seal.oa.common.ApiResult;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController @RequestMapping("/project/delivery/cost-estimates")
public class ProjectEstimateController {
    private final ProjectEstimateService estimates;
    public ProjectEstimateController(ProjectEstimateService estimates){this.estimates=estimates;}
    @GetMapping public Map<String,Object> list(@RequestParam Map<String,String> query){return estimates.list(query);}
    @GetMapping("/options") public Map<String,Object> options(){return ApiResult.ok(estimates.options());}
    @GetMapping("/projects/{id}") public Map<String,Object> project(@PathVariable long id){return ApiResult.ok(estimates.project(id));}
    @GetMapping("/projects/{id}/payroll-source") public Map<String,Object> source(@PathVariable long id,@RequestParam String serviceMonth){return ApiResult.ok(estimates.payrollSource(id,serviceMonth));}
    @GetMapping("/{id}") public Map<String,Object> detail(@PathVariable long id){return ApiResult.ok(estimates.detail(id));}
    @PostMapping public Map<String,Object> create(@RequestBody Map<String,Object> body){return ApiResult.ok(estimates.save(0,body));}
    @PutMapping("/{id}") public Map<String,Object> update(@PathVariable long id,@RequestBody Map<String,Object> body){return ApiResult.ok(estimates.save(id,body));}
    @DeleteMapping("/{id}") public Map<String,Object> remove(@PathVariable long id,@RequestParam int revision){estimates.remove(id,revision);return ApiResult.ok();}
}
