package com.seal.oa.hr;
import com.seal.oa.common.ApiResult;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController @RequestMapping("/project/delivery")
public class ProjectPayrollGuidanceController {
    private final ProjectPayrollGuidanceService guidance;
    public ProjectPayrollGuidanceController(ProjectPayrollGuidanceService guidance){this.guidance=guidance;}
    @GetMapping("/payroll-source-overview") public Map<String,Object> overview(@RequestParam(required=false) String period){return ApiResult.ok(guidance.overview(period));}
}
