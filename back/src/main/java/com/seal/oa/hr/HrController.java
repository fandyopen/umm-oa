package com.seal.oa.hr;

import static com.seal.oa.hr.HrData.*;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.ApiResult;
import com.seal.oa.commission.CommissionService;
import com.seal.oa.workflow.WorkflowActionService;

import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/project/hr")
public class HrController {
    private final HrData d;
    private final HrEmployeeService employees;
    private final HrAttendanceService attendance;
    private final HrPayrollService payroll;
    private final HrReportService reports;
    private final HrPayrollRuleService rules;
    private final HrWorkLocations workLocations;
    private final WorkflowActionService workflowActions;
    private final CommissionService commissions;

    public HrController(
            HrData d,
            HrEmployeeService employees,
            HrAttendanceService attendance,
            HrPayrollService payroll,
            HrReportService reports,
            HrPayrollRuleService rules,
            HrWorkLocations workLocations,
            WorkflowActionService workflowActions,
            CommissionService commissions) {
        this.d = d;
        this.employees = employees;
        this.attendance = attendance;
        this.payroll = payroll;
        this.reports = reports;
        this.rules = rules;
        this.workLocations = workLocations;
        this.workflowActions = workflowActions;
        this.commissions = commissions;
    }

    @GetMapping("/employees/work-locations")
    public Map<String, Object> workLocations() {
        d.require(EMPLOYEES, "access");
        return ApiResult.ok(workLocations.options());
    }

    @GetMapping("/employees")
    @com.seal.oa.workflow.PendingWorkflowView({"employee"}) public Map<String, Object> employees(@RequestParam Map<String, String> q) {
        return ApiResult.ok(employees.list(q));
    }

    @GetMapping("/reports/employees")
    public Map<String, Object> employeeReport(@RequestParam Map<String, String> q) {
        return ApiResult.ok(reports.employees(q));
    }

    @GetMapping("/reports/salaries")
    public Map<String, Object> salaryReport(@RequestParam Map<String, String> q) {
        return ApiResult.ok(reports.salaries(q));
    }

    @GetMapping("/reports/changes")
    public Map<String, Object> changeReport() {
        return ApiResult.ok(reports.changes());
    }

    @GetMapping("/reports/attendance/{id}")
    public Map<String, Object> attendanceReport(@PathVariable long id) {
        return ApiResult.ok(reports.attendance(id));
    }

    @GetMapping("/reports/payroll/{id}")
    public Map<String, Object> payrollReport(
            @PathVariable long id, @RequestParam(defaultValue = "false") boolean finance) {
        return ApiResult.ok(reports.payroll(id, finance));
    }

    @GetMapping("/reports/payroll")
    public Map<String, Object> payrollSummary(
            @RequestParam Map<String, String> q,
            @RequestParam(defaultValue = "false") boolean finance) {
        return ApiResult.ok(reports.summary(q, finance));
    }

    @GetMapping("/employees/{user}")
    @com.seal.oa.workflow.PendingWorkflowView({"employee","salary:salaries","event:events"}) public Map<String, Object> employee(@PathVariable long user) {
        return ApiResult.ok(employees.detail(user));
    }

    @PutMapping("/employees/{user}")
    public Map<String, Object> save(@PathVariable long user, @RequestBody Map<String, Object> b) {
        return ApiResult.ok(employees.save(user, b));
    }

    @PostMapping("/employees/import")
    @Transactional
    public Map<String, Object> importEmployees(@RequestBody Map<String, Object> b) {
        var invitations = employees.importProfiles(b);
        int inputCount = b.get("rows") instanceof java.util.List<?> rows ? rows.size() : 0;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("updatedCount", inputCount - invitations.size());
        result.put("newCount", invitations.size());
        if (!invitations.isEmpty()) {
            long moduleId = d.system.hasModuleAction(AuthContext.userId(), 341001L, "invite")
                    ? 341001L
                    : d.system.hasModuleAction(AuthContext.userId(), 340782L, "invite") ? 340782L : 0L;
            if (moduleId == 0L) throw new ApiException(403, "新增成员需要通讯录邀请权限");
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("rows", invitations);
            payload.put("memberImport", true);
            payload.put("title", "员工信息导入新增（" + invitations.size() + "人）");
            result.put("invitation", workflowActions.execute(Map.of(
                    "moduleId", moduleId, "actionCode", "invite", "payload", payload)));
        }
        return ApiResult.ok(result);
    }

    @PostMapping("/employees/{user}/salary")
    public Map<String, Object> salary(@PathVariable long user, @RequestBody Map<String, Object> b) {
        return ApiResult.ok(employees.salary(user, b));
    }

    @GetMapping("/salaries/{id}")
    @com.seal.oa.workflow.PendingWorkflowView({"salary"}) public Map<String, Object> salaryDetail(@PathVariable long id) {
        if (!d.allowed(EMPLOYEES, "salary_view") && !d.allowed(EMPLOYEES, "salary_manage"))
            d.require(EMPLOYEES, "approve");
        var row =
                d.one(
                        "SELECT s.*,u.nick_name,e.employee_no FROM oa_hr_salary s JOIN sys_user u"
                            + " ON u.user_id=s.user_id JOIN oa_hr_employee e ON e.user_id=s.user_id"
                            + " WHERE s.id=?",
                        id);
        d.employee(HrData.id(row.get("userId")));
        var approved = d.rows("SELECT snapshot_json FROM oa_hr_salary_effective WHERE salary_id=?", id);
        if (!approved.isEmpty()) row.put("confirmedSalary", d.object(approved.get(0).get("snapshotJson")));
        if (!d.allowed(EMPLOYEES, "salary_view")) {
            EmployeeProfileFields.mask(row);
            row.put("reason", EmployeeProfileFields.MASK);
            row.remove("confirmedSalary");
        }
        return ApiResult.ok(row);
    }

    @GetMapping("/changes/{id}")
    @com.seal.oa.workflow.PendingWorkflowView({"event"}) public Map<String, Object> changeDetail(@PathVariable long id) {
        d.require(CHANGES, "access");
        var row =
                d.one(
                        "SELECT e.*,u.nick_name FROM oa_hr_event e JOIN sys_user u ON"
                                + " u.user_id=e.user_id WHERE e.id=?",
                        id);
        d.employee(HrData.id(row.get("userId")));
        return ApiResult.ok(row);
    }

    @PutMapping("/employees/{user}/accounts")
    public Map<String, Object> employeeAccounts(
            @PathVariable long user, @RequestBody Map<String, Object> b) {
        return ApiResult.ok(employees.accounts(user, b));
    }

    @PostMapping("/salaries/import")
    public Map<String, Object> importSalaries(@RequestBody Map<String, Object> b) {
        employees.importSalaries(b);
        return ApiResult.ok();
    }

    @PostMapping("/employees/{user}/attachments")
    public Map<String, Object> attachment(
            @PathVariable long user, @RequestBody Map<String, Object> b) {
        d.require(EMPLOYEES, "edit");
        d.employee(user);
        return ApiResult.ok(Map.of("id", attendance.saveFile(user, null, b)));
    }

    @GetMapping("/files/{id}")
    public Map<String, Object> file(@PathVariable long id) {
        return ApiResult.ok(attendance.file(id));
    }

    @GetMapping("/changes")
    @com.seal.oa.workflow.PendingWorkflowView({"event"}) public Map<String, Object> changes() {
        return ApiResult.ok(employees.changes());
    }

    @GetMapping("/employees/{user}/regular-applications")
    public Map<String,Object> regularApplications(@PathVariable long user) {
        return ApiResult.ok(employees.regularApplications(user));
    }

    @PostMapping("/employees/{user}/changes")
    public Map<String, Object> change(@PathVariable long user, @RequestBody Map<String, Object> b) {
        return ApiResult.ok(employees.change(user, b));
    }

    @PostMapping("/changes/{id}/cancel")
    public Map<String, Object> cancel(@PathVariable long id, @RequestBody Map<String, Object> b) {
        employees.cancel(id, b);
        return ApiResult.ok();
    }

    @GetMapping("/employees/{user}/handover")
    public Map<String, Object> handovers(@PathVariable long user) {
        return ApiResult.ok(employees.handovers(user));
    }

    @PostMapping("/handover/{id}")
    public Map<String, Object> handover(@PathVariable long id, @RequestBody Map<String, Object> b) {
        employees.handover(id, b);
        return ApiResult.ok();
    }

    @GetMapping("/options")
    public Map<String, Object> options() {
        if (!d.allowed(EMPLOYEES, "access")
                && !d.allowed(CHANGES, "access")
                && !d.allowed(ATTENDANCE, "access")
                && !d.allowed(PAYROLL, "access")
                && !d.allowed(FINANCE, "access")) d.require(EMPLOYEES, "access");
        return ApiResult.ok(
                Map.of(
                        "employmentTypes", employees.employmentTypes(),
                        "departments",
                        d.rows(
                                "SELECT dept_id,dept_name FROM sys_dept WHERE status='0' AND"
                                        + " del_flag='0'"),
                        "users",
                        d
                                .rows(
                                        "SELECT"
                                            + " u.user_id,u.nick_name,u.dept_id,u.del_flag,u.status,e.employee_no,e.revision,e.employment_status"
                                            + " FROM sys_user u JOIN oa_hr_employee e ON"
                                            + " e.user_id=u.user_id WHERE u.del_flag IN ('0','2') AND " + d.memberCondition("u"))
                                .stream()
                                .filter(
                                        u ->
                                                d.scope.canAccess(
                                                        com.seal.oa.auth.AuthContext.userId(),
                                                        u.get("deptId"),
                                                        u.get("userId")))
                                .toList()));
    }

    @GetMapping("/attendance")
    public Map<String, Object> attendance(@RequestParam Map<String, String> q) {
        return ApiResult.ok(attendance.batches(q));
    }

    @GetMapping("/attendance/{id}")
    public Map<String, Object> attendance(@PathVariable long id) {
        return ApiResult.ok(attendance.detail(id, false));
    }

    @PostMapping("/attendance/preview")
    public Map<String, Object> preview(@RequestBody Map<String, Object> b) {
        return ApiResult.ok(attendance.preview(b));
    }

    @PostMapping("/attendance/generate")
    public Map<String, Object> generateAttendance(@RequestBody Map<String, Object> b) {
        return ApiResult.ok(attendance.generate(b));
    }

    @PutMapping("/attendance/{id}")
    public Map<String, Object> updateAttendance(@PathVariable long id, @RequestBody Map<String, Object> b) {
        return ApiResult.ok(attendance.update(id, b));
    }

    @PostMapping("/attendance")
    public Map<String, Object> importAttendance(@RequestBody Map<String, Object> b) {
        return ApiResult.ok(attendance.save(b));
    }

    @PostMapping("/attendance/{id}/confirm")
    public Map<String, Object> confirm(@PathVariable long id, @RequestBody Map<String, Object> b) {
        attendance.confirm(id, b);
        return ApiResult.ok();
    }

    @GetMapping("/payroll/rules")
    public Map<String, Object> payrollRules(@RequestParam String period) {
        return ApiResult.ok(rules.list(period));
    }

    @PostMapping("/payroll/rules")
    public Map<String, Object> savePayrollRule(@RequestBody Map<String, Object> body) {
        return ApiResult.ok(rules.save(body));
    }

    @GetMapping("/payroll")
    @com.seal.oa.workflow.PendingWorkflowView({"payroll"}) public Map<String, Object> payroll(@RequestParam Map<String, String> q) {
        return ApiResult.ok(payroll.list(q, false));
    }

    @GetMapping("/payroll/{id}")
    @com.seal.oa.workflow.PendingWorkflowView({"payroll"}) public Map<String, Object> payroll(@PathVariable long id) {
        return ApiResult.ok(payroll.detail(id, false));
    }

    @ExceptionHandler(HrPayrollService.PayrollInputException.class)
    public Map<String, Object> payrollInputs(HrPayrollService.PayrollInputException error) {
        var result = ApiResult.error(error.code(), error.getMessage());
        result.put("data", Map.of("issues", error.issues));
        return result;
    }

    @PostMapping("/payroll")
    public Map<String, Object> generate(@RequestBody Map<String, Object> b) {
        return ApiResult.ok(payroll.generate(b));
    }

    @GetMapping("/payroll/attendance-options")
    public Map<String, Object> payrollAttendance(@RequestParam String period) {
        return ApiResult.ok(payroll.attendanceOptions(period));
    }

    @PostMapping("/payroll/supplement")
    public Map<String, Object> supplement(@RequestBody Map<String, Object> b) {
        return ApiResult.ok(payroll.supplement(b));
    }

    @PostMapping("/payroll/{id}/commissions")
    public Map<String,Object> syncCommissions(@PathVariable long id,@RequestBody Map<String,Object> body) {
        return ApiResult.ok(payroll.syncCommissions(id,body));
    }

    @PostMapping("/payroll/{id}/recalculate")
    public Map<String, Object> recalculate(
            @PathVariable long id, @RequestBody Map<String, Object> b) {
        return ApiResult.ok(payroll.recalculate(id, b));
    }

    @PostMapping("/payroll/{id}/void")
    public Map<String, Object> voidPayrollDraft(
            @PathVariable long id, @RequestBody Map<String, Object> b) {
        commissions.voidPayrollDraft(id, b);
        return ApiResult.ok();
    }

    @PostMapping("/payroll/{id}/preview")
    public Map<String, Object> previewPayroll(
            @PathVariable long id, @RequestBody Map<String, Object> b) {
        return ApiResult.ok(payroll.previewImport(id, b));
    }

    @PostMapping("/payroll/{id}/import")
    public Map<String, Object> importPayroll(
            @PathVariable long id, @RequestBody Map<String, Object> b) {
        payroll.importRows(id, b);
        return ApiResult.ok();
    }

    @PostMapping("/payroll/{id}/verify")
    public Map<String, Object> verify(@PathVariable long id, @RequestBody Map<String, Object> b) {
        payroll.verify(id, b);
        return ApiResult.ok();
    }

    @PostMapping("/payroll/{id}/verify-items")
    public Map<String, Object> verifyPayrollItems(@PathVariable long id, @RequestBody Map<String, Object> b) {
        return ApiResult.ok(payroll.verifyItems(id, b));
    }

    @PutMapping("/payroll/{id}/items/{item}/tax")
    public Map<String, Object> saveTax(@PathVariable long id, @PathVariable long item,
                                      @RequestBody Map<String, Object> b) {
        return ApiResult.ok(payroll.saveTax(id, item, b));
    }

    @PutMapping("/payroll/{id}/items/{item}/adjustment")
    public Map<String, Object> adjustPayrollItem(@PathVariable long id, @PathVariable long item,
                                                 @RequestBody Map<String, Object> b) {
        return ApiResult.ok(payroll.saveItemAdjustment(id, item, b));
    }

    @PostMapping("/payroll/{id}/accounts")
    public Map<String, Object> accounts(@PathVariable long id, @RequestBody Map<String, Object> b) {
        return ApiResult.ok(payroll.refreshAccounts(id, b));
    }

    @PostMapping("/payroll/{id}/reopen")
    public Map<String, Object> reopen(@PathVariable long id, @RequestBody Map<String, Object> b) {
        payroll.reopen(id, b);
        return ApiResult.ok();
    }
    @PostMapping("/payroll/{id}/return-source")
    public Map<String,Object> returnPayrollSource(@PathVariable long id,@RequestBody Map<String,Object> body){payroll.returnProjectSource(id,body);return ApiResult.ok();}

    @PostMapping("/payroll/{id}/publish")
    public Map<String, Object> publish(@PathVariable long id, @RequestBody Map<String, Object> b) {
        payroll.publish(id, b);
        return ApiResult.ok();
    }

    @PostMapping("/payroll/items/{id}/pay")
    public Map<String, Object> pay(@PathVariable long id, @RequestBody Map<String, Object> b) {
        return ApiResult.ok(payroll.pay(id, b));
    }

    @PostMapping("/payroll/{id}/payments")
    public Map<String, Object> payBatch(@PathVariable long id, @RequestBody Map<String, Object> b) {
        return ApiResult.ok(payroll.payBatch(id, b));
    }

    @GetMapping("/self/attendance")
    public Map<String, Object> selfAttendance() {
        return ApiResult.ok(attendance.self());
    }

    @GetMapping("/self/attendance/{id}")
    public Map<String, Object> selfAttendance(@PathVariable long id) {
        return ApiResult.ok(attendance.detail(id, true));
    }

    @GetMapping("/self/payslips")
    public Map<String, Object> payslips() {
        return ApiResult.ok(payroll.self());
    }

    @PostMapping("/self/payslips/{id}/read")
    public Map<String, Object> read(@PathVariable long id) {
        return ApiResult.ok(payroll.acknowledge(id));
    }

    @GetMapping("/finance/payroll")
    @com.seal.oa.workflow.PendingWorkflowView({"payroll"}) public Map<String, Object> finance(@RequestParam Map<String, String> q) {
        return ApiResult.ok(payroll.list(q, true));
    }

    @GetMapping("/finance/payroll/{id}")
    @com.seal.oa.workflow.PendingWorkflowView({"payroll"}) public Map<String, Object> financeDetail(@PathVariable long id) {
        return ApiResult.ok(payroll.detail(id, true));
    }
}
