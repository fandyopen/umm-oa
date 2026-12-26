package com.seal.oa.hr;

import static com.seal.oa.hr.HrData.*;

import org.springframework.stereotype.Service;

import java.util.*;

/** The same scopes and field permissions apply to the screen and downloaded reports. */
@Service
public class HrReportService {
    private final HrData d;
    private final HrEmployeeService employees;
    private final HrAttendanceService attendance;
    private final HrPayrollService payroll;

    public HrReportService(
            HrData d,
            HrEmployeeService employees,
            HrAttendanceService attendance,
            HrPayrollService payroll) {
        this.d = d;
        this.employees = employees;
        this.attendance = attendance;
        this.payroll = payroll;
    }

    public List<Map<String, Object>> employees(Map<String, String> filters) {
        d.require(EMPLOYEES, "export");
        return employees.list(filters).stream()
                .map(
                        row -> {
                            var e = new LinkedHashMap<>(employees.exportDetail(id(row.get("userId"))));
                            if (Boolean.TRUE.equals(e.get("salaryVisible"))) {
                                List<Map<String, Object>> salaries = (List<Map<String, Object>>) e.get("salaries");
                                if (!salaries.isEmpty()) {
                                    Map<String, Object> latest = salaries.get(0);
                                    for (String key : List.of("effectiveDate", "payType", "baseAmount", "allowance", "reason"))
                                        e.put(key, latest.get(key));
                                    e.put("salaryStatus", latest.get("status"));
                                }
                            }
                            for (String key :
                                    List.of(
                                            "salaries",
                                            "salaryHistory",
                                            "attachments",
                                            "events")) e.remove(key);
                            e.remove("reason");
                            e.remove("salaryStatus");
                            e.remove("revision");
                            e.remove("salaryVisible");
                            e.put("employeeName", e.get("nickName"));
                            return (Map<String, Object>) e;
                        })
                .toList();
    }

    public List<Map<String, Object>> salaries(Map<String, String> filters) {
        d.require(EMPLOYEES, "export");
        boolean sensitive = d.allowed(EMPLOYEES, "salary_export");
        var result = new ArrayList<Map<String, Object>>();
        for (var employee : employees.list(filters)) {
            for (var salary :
                    d.rows(
                            "SELECT * FROM oa_hr_salary WHERE user_id=? ORDER BY effective_date DESC,id DESC",
                            id(employee.get("userId")))) {
                var row = new LinkedHashMap<>(salary);
                row.put("employeeNo", employee.get("employeeNo"));
                row.put("employeeName", employee.get("nickName"));
                row.put("deptName", employee.get("deptName"));
                if (!sensitive) for (String key : List.of("effectiveDate", "payType", "baseAmount", "allowance", "reason"))
                    row.put(key, EmployeeProfileFields.MASK);
                result.add(row);
            }
        }
        return result;
    }

    public List<Map<String, Object>> changes() {
        d.require(CHANGES, "export");
        return employees.changes();
    }

    public Map<String, Object> attendance(long id) {
        d.require(ATTENDANCE, "export");
        return attendance.detail(id, false);
    }

    public Map<String, Object> payroll(long id, boolean finance) {
        d.require(finance ? FINANCE : PAYROLL, "export");
        return payroll.detail(id, finance);
    }

    public List<Map<String, Object>> summary(Map<String, String> filters, boolean finance) {
        d.require(finance ? FINANCE : PAYROLL, "export");
        return payroll.list(filters, finance).stream()
                .filter(row -> optionalId(row.get("mergedIntoPayrollId")) == 0)
                .toList();
    }
}
