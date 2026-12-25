package com.seal.oa.hr;

import com.seal.oa.common.ApiResult;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/project/delivery")
public class ProjectWorkforceController {
    private final ProjectWorkforceService s;
    public ProjectWorkforceController(ProjectWorkforceService s) {this.s=s;}
    @GetMapping("/projects/{project}/workforce/options")
    public Map<String,Object> options(@PathVariable long project) {return ApiResult.ok(s.options(project));}
    @GetMapping("/projects/{project}/workforce")
    public Map<String,Object> roster(@PathVariable long project) {return ApiResult.ok(s.roster(project));}
    @GetMapping("/projects/{project}/workforce/export")
    public Map<String,Object> exportRoster(@PathVariable long project) {return ApiResult.ok(s.exportRoster(project));}
    @PostMapping("/projects/{project}/workforce")
    public Map<String,Object> associate(@PathVariable long project,@RequestBody Map<String,Object> b) {return ApiResult.ok(s.associate(project,b));}
    @PostMapping("/projects/{project}/workforce/{assignment}/end")
    public Map<String,Object> end(@PathVariable long project,@PathVariable long assignment,@RequestBody Map<String,Object> b) {s.endAssignment(project,assignment,b);return ApiResult.ok();}
    @GetMapping("/projects/{project}/service-forms")
    @com.seal.oa.workflow.PendingWorkflowView({"service-form"}) public Map<String,Object> forms(@PathVariable long project) {return ApiResult.ok(s.forms(project));}
    @PostMapping("/projects/{project}/service-forms")
    public Map<String,Object> create(@PathVariable long project,@RequestBody Map<String,Object> b) {return ApiResult.ok(s.saveForm(project,0,b));}
    @PostMapping("/projects/{project}/service-form-employees/check")
    public Map<String,Object> checkEmployees(@PathVariable long project,@RequestBody Map<String,Object> b) {return ApiResult.ok(s.previewEmployees(project,b));}
    @GetMapping("/projects/{project}/service-forms/{form}/employees")
    public Map<String,Object> formEmployees(@PathVariable long project,@PathVariable long form) {return ApiResult.ok(s.formEmployeeInfo(project,form));}
    @PostMapping("/projects/{project}/service-forms/{form}/employees")
    public Map<String,Object> completeEmployees(@PathVariable long project,@PathVariable long form,@RequestBody Map<String,Object> b) {return ApiResult.ok(s.completeEmployees(project,form,b));}
    @PutMapping("/projects/{project}/service-forms/{form}")
    public Map<String,Object> save(@PathVariable long project,@PathVariable long form,@RequestBody Map<String,Object> b) {return ApiResult.ok(s.saveForm(project,form,b));}
    @PostMapping("/projects/{project}/service-forms/{form}/payroll")
    public Map<String,Object> payroll(@PathVariable long project,@PathVariable long form,@RequestBody Map<String,Object> b) {return ApiResult.ok(s.generatePayroll(project,form,b));}
    @GetMapping("/service-forms/{form}/finance-source")
    public Map<String,Object> financeSource(@PathVariable long form) {return ApiResult.ok(s.financeSource(form));}
    @PostMapping("/projects/{project}/service-forms/{form}/complete")
    public Map<String,Object> complete(@PathVariable long project,@PathVariable long form,@RequestBody Map<String,Object> b) {s.completeForm(project,form,b);return ApiResult.ok();}
    @PostMapping("/projects/{project}/service-forms/{form}/void")
    public Map<String,Object> voidForm(@PathVariable long project,@PathVariable long form,@RequestBody Map<String,Object> b) {s.voidForm(project,form,b);return ApiResult.ok();}
    @GetMapping("/payroll-service-forms")
    public Map<String,Object> payrollSources() {return ApiResult.ok(s.payrollSources());}
    @GetMapping("/finance-service-forms")
    public Map<String,Object> financeSources() {return ApiResult.ok(s.financeSources());}
}
