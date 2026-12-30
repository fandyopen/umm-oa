package com.seal.oa.hr;

import static com.seal.oa.hr.HrData.*;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.oa.CrmContractService;
import com.seal.oa.oa.CustomerFollowupReminderService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.*;

@Service
public class HrEmployeeService {
    private static final List<String> PROFILE_SALARY_FIELDS =
            List.of("effectiveDate", "payType", "baseAmount", "allowance");
    private final HrData d;
    private final CrmContractService contracts;
    private final CustomerFollowupReminderService reminders;
    private final TransactionTemplate transactions;
    private final HrWorkLocations workLocations;
    private final EmployeeNumberGenerator employeeNumbers;
    private final HrEmploymentTypes employmentTypes;

    public HrEmployeeService(
            HrData d,
            CrmContractService contracts,
            CustomerFollowupReminderService reminders,
            PlatformTransactionManager transactionManager,
            HrWorkLocations workLocations,
            EmployeeNumberGenerator employeeNumbers,
            HrEmploymentTypes employmentTypes) {
        this.d = d;
        this.contracts = contracts;
        this.reminders = reminders;
        this.transactions = new TransactionTemplate(transactionManager);
        this.workLocations = workLocations;
        this.employeeNumbers = employeeNumbers;
        this.employmentTypes = employmentTypes;
    }

    public void ensure(long user) {
        if (user == 1L || d.system.isSuperAdminIdentity(user)) return;
        var rows = d.rows("SELECT del_flag FROM sys_user WHERE user_id=?", user);
        if (rows.isEmpty()) return;
        var existing = com.seal.oa.system.BusinessCleanupScope.raw(()->d.rows("SELECT employee_no FROM oa_hr_employee WHERE user_id=?", user));
        if (existing.isEmpty()) {
            d.jdbc.update("INSERT INTO oa_hr_employee(user_id,employee_no,employment_status) VALUES(?,?,?)",
                    user, employeeNumbers.next(), "2".equals(text(rows.get(0).get("delFlag"))) ? "departed" : "active");
        } else if (!employeeNumbers.valid(text(existing.get(0).get("employeeNo")))) {
            d.jdbc.update("UPDATE oa_hr_employee SET employee_no=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE user_id=?",
                    employeeNumbers.next(), user);
        }
    }

    public List<Map<String, String>> employmentTypes() { return employmentTypes.options(); }

    public void validateImportedProfile(Map<?, ?> row) {
        String ding = limited(row.get("dingtalkUserId"), 128);
        if (!ding.isEmpty() && d.jdbc.queryForObject(
                "SELECT COUNT(*) FROM oa_hr_employee WHERE dingtalk_user_id=?", Long.class, ding) > 0)
            throw new ApiException(409, "钉钉人员ID已绑定其他员工：" + ding);
        LocalDate entry = nullableDate(row.get("entryDate"));
        LocalDate regular = nullableDate(row.get("regularDate"));
        LocalDate start = nullableDate(row.get("contractStart"));
        LocalDate end = nullableDate(row.get("contractEnd"));
        if (entry != null && regular != null && regular.isBefore(entry)
                || start != null && end != null && end.isBefore(start))
            throw new ApiException(400, "日期先后顺序不正确");
        employmentTypes.normalize(row.get("employmentType"), "");
        if (!text(row.get("workProvince")).isEmpty() || !text(row.get("workCity")).isEmpty())
            workLocations.validate(text(row.get("workProvince")), text(row.get("workCity")));
        limited(row.get("emergencyContact"), 100);
        limited(row.get("emergencyPhone"), 32);
        limited(row.get("accountName"), 100);
        limited(row.get("bankName"), 200);
        limited(row.get("bankAccount"), 100);
        limited(row.get("socialInsurance"), 100);
        limited(row.get("housingFund"), 100);
        limited(row.get("positionName"), 200);
        limited(row.get("idCard"), 32);
        limited(row.get("salaryDescription"), 4000);
        for (String key : List.of("baseAmount", "allowance")) {
            if (!text(row.get(key)).isEmpty() && currency(row.get(key), salaryFieldLabel(key)).signum() < 0)
                throw new ApiException(400, "工资标准与补贴不能为负数");
        }
    }

    @Transactional
    public void applyImportedProfile(long user, Map<String, Object> row) {
        validateImportedProfile(row);
        String ding = text(row.get("dingtalkUserId"));
        LocalDate entry = nullableDate(row.get("entryDate"));
        LocalDate regular = nullableDate(row.get("regularDate"));
        LocalDate start = nullableDate(row.get("contractStart"));
        LocalDate end = nullableDate(row.get("contractEnd"));
        String employmentType = employmentTypes.normalize(row.get("employmentType"), "");
        String province = text(row.get("workProvince")), city = text(row.get("workCity"));
        if (province.isEmpty() && city.isEmpty()) { province = "广东省"; city = "广州市"; }
        d.jdbc.update("UPDATE oa_hr_employee SET dingtalk_user_id=?,entry_date=?,regular_date=?,employment_type=?,"
                        + "emergency_contact=?,emergency_phone=?,contract_start=?,contract_end=?,work_province=?,work_city=?,"
                        + "account_name=?,bank_name=?,bank_account=?,social_insurance=?,housing_fund=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE user_id=?",
                ding.isEmpty() ? null : ding, entry, regular, employmentType,
                limited(row.get("emergencyContact"), 100), limited(row.get("emergencyPhone"), 32), start, end,
                province, city, limited(row.get("accountName"), 100), limited(row.get("bankName"), 200),
                limited(row.get("bankAccount"), 100), limited(row.get("socialInsurance"), 100),
                limited(row.get("housingFund"), 100), user);
        saveImportedExtras(user, row);
        if (entry != null) d.insert("INSERT INTO oa_hr_employment_period(user_id,entry_date,exit_date) VALUES(?,?,?)",
                user, entry, null);
        d.history("employee", user, user, "导入新成员员工档案", Map.of());
    }

    @Transactional
    public void memberCreated(long user) {
        ensure(user);
        d.history("employee", user, user, "新增成员，待补录任职档案", Map.of());
    }

    /** Existing member actions have their own permissions and approval flow. */
    @Transactional
    public void memberChanged(long user, String type, Map<String, Object> body, String reason) {
        ensure(user);
        var before = d.employee(user);
        if ("entry".equals(type) && before.get("entryDate") != null)
            throw new ApiException(409, "已有入职记录，不能重复入职");
        if ("regular".equals(type) && before.get("regularDate") != null)
            throw new ApiException(409, "已有转正记录");
        if (user == 1) throw new ApiException(403, "固定超级管理员不能离职或调整部门");
        if (!"0".equals(text(before.get("delFlag")))) throw new ApiException(409, "仅有效成员可办理此操作");
        if (d.jdbc.queryForObject(
                        "SELECT COUNT(*) FROM oa_hr_event WHERE user_id=? AND status IN"
                                + " ('approving','scheduled')",
                        Long.class,
                        user)
                > 0) throw new ApiException(409, "员工存在审批中或待生效的异动，请先处理原记录");
        LocalDate effective = LocalDate.now();
        apply(user, type, effective, body);
        d.event(user, type, effective, reason, employmentSnapshot(before), body, "effective");
    }

    Map<String, Object> employmentSnapshot(Map<String, Object> employee) {
        var result = new LinkedHashMap<String, Object>();
        for (String key :
                List.of(
                        "deptId",
                        "deptName",
                        "entryDate",
                        "exitDate",
                        "regularDate",
                        "employmentStatus")) result.put(key, employee.get(key));
        return result;
    }

    @Transactional
    public Map<String, Object> accounts(long user, Map<String, Object> b) {
        d.require(EMPLOYEES, "salary_manage");
        var old = d.employee(user);
        b = EmployeeProfileFields.withoutMasks(b);
        d.revision(old, b);
        d.jdbc.update(
                "UPDATE oa_hr_employee SET"
                    + " account_name=?,bank_name=?,bank_account=?,revision=revision+1,update_time=CURRENT_TIMESTAMP"
                    + " WHERE user_id=?",
                limited(b.getOrDefault("accountName", old.get("accountName")), 100),
                limited(b.getOrDefault("bankName", old.get("bankName")), 200),
                limited(b.getOrDefault("bankAccount", old.get("bankAccount")), 100),
                user);
        d.history("employee", user, user, "维护发薪账户", Map.of());
        return detail(user);
    }

    @Transactional
    public void memberRemoved(long user) {
        ensure(user);
        var before = d.employee(user);
        if ("2".equals(text(before.get("delFlag")))) {
            d.jdbc.update(
                    "UPDATE oa_hr_employee SET employment_status='departed',revision=revision+1"
                        + " WHERE user_id=?",
                    user);
            createHandover(user);
        } else if (!"departed".equals(before.get("employmentStatus")))
            memberChanged(user, "dismiss", Map.of(), "删除账号前办理离职与交接");
        else createHandover(user);
        d.history("employee", user, user, "移除成员账号，保留人事及薪资历史", Map.of());
    }

    public List<Map<String, Object>> list(Map<String, String> q) {
        d.require(EMPLOYEES, "access");
        List<Object> args = new ArrayList<>();
        String filter = d.scope.memberFilter(AuthContext.userId(), args)+d.scope.memberQueryFilter(q,args);
        // Directory exports use account membership, exactly as the member menus do.
        if (!text(q.get("memberScope")).isEmpty()) {
            if (!Set.of("active", "departed").contains(q.get("memberScope")))
                throw new ApiException(400, "成员范围无效");
            filter += " AND u.del_flag=?";
            args.add("departed".equals(q.get("memberScope")) ? "2" : "0");
        }
        filter += d.scope.memberDepartmentFilter(q.get("deptId"), args);
        if (!text(q.get("beginTime")).isEmpty()) {
            filter += " AND u.create_time>=?";
            args.add(date(q.get("beginTime")).atStartOfDay());
        }
        if (!text(q.get("endTime")).isEmpty()) {
            filter += " AND u.create_time<?";
            args.add(date(q.get("endTime")).plusDays(1).atStartOfDay());
        }
        boolean salaryStatusVisible = d.allowed(EMPLOYEES, "salary_view")
                || d.allowed(EMPLOYEES, "salary_manage")
                || d.allowed(EMPLOYEES, "salary_submit");
        String salaryJoin = salaryStatusVisible
                ? " LEFT JOIN oa_hr_salary s ON s.id=(SELECT s2.id FROM oa_hr_salary s2"
                        + " WHERE s2.user_id=u.user_id ORDER BY s2.effective_date DESC,s2.id DESC LIMIT 1)"
                : "";
        String salaryColumns = salaryStatusVisible
                ? ",s.id AS latest_salary_id,s.revision AS latest_salary_revision,s.status AS salary_status"
                : "";
        return d
                .rows(
                        "SELECT"
                            + " u.user_id,u.user_name,u.nick_name,u.phonenumber,u.dept_id,d.dept_name,d.dept_type AS workforce_type,e.employee_no,e.entry_date,e.exit_date,e.regular_date,e.employment_status,e.work_province,e.work_city,e.revision"
                            + salaryColumns
                            + " FROM sys_user u JOIN oa_hr_employee e ON e.user_id=u.user_id LEFT"
                            + " JOIN sys_dept d ON d.dept_id=u.dept_id" + salaryJoin + " WHERE u.del_flag IN"
                            + " ('0','2') AND " + d.memberCondition("u")
                                + filter
                                + " ORDER BY CASE WHEN e.entry_date IS NULL THEN 1 ELSE 0 END, e.entry_date DESC, u.user_id DESC",
                        args.toArray())
                .stream()
                .peek(r->{if(r.get("deptId")==null){r.put("deptName",com.seal.oa.system.CompanyDirectMembership.LABEL);r.put("workforceType","internal");}})
                .filter(
                        r ->
                                text(q.get("keyword")).isEmpty()
                                || (text(r.get("nickName")) + " " + text(r.get("employeeNo")) + " " + text(r.get("phonenumber"))
                                            + (text(q.get("memberScope")).isEmpty() ? "" : " " + text(r.get("userName"))))
                                                .toLowerCase(Locale.ROOT).contains(text(q.get("keyword")).trim().toLowerCase(Locale.ROOT)))
                .filter(
                        r ->
                                text(q.get("status")).isEmpty()
                                        || text(q.get("status"))
                                                .equals(text(r.get("employmentStatus"))))
                .toList();
    }

    public Map<String, Object> detail(long user) {
        return detail(user, d.allowed(EMPLOYEES, "salary_view"));
    }

    Map<String, Object> exportDetail(long user) {
        d.require(EMPLOYEES, "export");
        return detail(user, d.allowed(EMPLOYEES, "salary_export"));
    }

    private Map<String, Object> detail(long user, boolean sensitive) {
        d.require(EMPLOYEES, "access");
        var row = new LinkedHashMap<>(d.employee(user));
        employmentTypes.describe(row);
        row.put("baseAmount", row.get("importedBaseAmount"));
        row.put("allowance", row.get("importedAllowance"));
        row.put("salaryImportPending", sensitive && (row.get("importedBaseAmount") != null || row.get("importedAllowance") != null));
        if (!sensitive) EmployeeProfileFields.mask(row);
        row.put("salaryVisible", sensitive);
        row.put("projectAssignments", d.rows("""
                SELECT a.id,a.project_id,a.user_id,a.position_name,a.city_name,a.personnel_type_name,
                       a.start_date,a.end_date,a.active_key,a.revision,a.create_by,a.create_time,
                       p.name AS project_name,m.name AS customer_name
                FROM oa_project_employee a JOIN oa_delivery_project p ON p.id=a.project_id
                JOIN oa_merchant m ON m.id=p.customer_id
                WHERE a.user_id=? AND p.tenant_id=? ORDER BY a.create_time DESC,a.id DESC
                """,user,d.system.requireCurrentUser().tenantId()).stream()
                .filter(a -> d.scope.resolve(AuthContext.userId()).all() || optionalId(d.one("SELECT manager_user_id FROM oa_delivery_project WHERE id=?",a.get("projectId")).get("managerUserId"))==AuthContext.userId() || user==AuthContext.userId()).toList());
        row.put(
                "salaries",
                sensitive
                        ? d.rows(
                                "SELECT s.*,e.snapshot_json AS confirmed_snapshot FROM oa_hr_salary s"
                                        + " LEFT JOIN oa_hr_salary_effective e ON e.salary_id=s.id"
                                        + " WHERE s.user_id=? ORDER BY s.effective_date"
                                        + " DESC,s.id DESC",
                                user)
                        : List.of());
        if (sensitive) {
            for (var salary : (List<Map<String, Object>>) row.get("salaries")) {
                Object snapshot = salary.remove("confirmedSnapshot");
                if (snapshot != null) salary.put("confirmedSalary", d.object(snapshot));
            }
        }
        if (sensitive && !((List<?>) row.get("salaries")).isEmpty()) {
            var latest = ((List<Map<String, Object>>) row.get("salaries")).get(0);
            row.put("baseAmount", latest.get("baseAmount"));
            row.put("allowance", latest.get("allowance"));
        }
        row.remove("importedBaseAmount");
        row.remove("importedAllowance");
        row.put("salaryHistory", sensitive
                ? d.rows("SELECT action,detail_json,create_time FROM oa_hr_history WHERE"
                        + " entity_type='salary' AND user_id=? ORDER BY id DESC", user).stream()
                        .map(history -> {
                            history.put("detail", d.object(history.remove("detailJson")));
                            return history;
                        }).toList()
                : List.of());
        row.put("events", events(user, false));
        row.put(
                "employmentPeriods",
                d.rows(
                        "SELECT entry_date,exit_date FROM oa_hr_employment_period WHERE user_id=?"
                                + " ORDER BY entry_date DESC,id DESC",
                        user));
        row.put(
                "attachments",
                d.rows(
                        "SELECT id,file_name,create_time FROM oa_hr_attachment WHERE user_id=? AND"
                                + " payroll_id IS NULL ORDER BY id DESC",
                        user));
        return row;
    }

    @Transactional
    public Map<String, Object> save(long user, Map<String, Object> b) {
        d.require(EMPLOYEES, "edit");
        return saveFields(user,b);
    }

    private Map<String,Object> saveFields(long user, Map<String,Object> b) {
        b = EmployeeProfileFields.withoutMasks(b);
        var old = d.employee(user);
        d.revision(old, b);
        String no = text(old.get("employeeNo")), ding = limited(b.get("dingtalkUserId"), 128);
        if (b.containsKey("employeeNo") && !text(b.get("employeeNo")).equals(no))
            throw new ApiException(400, "员工编号由系统自动生成，不能手动修改");
        String province = text(b.getOrDefault("workProvince", old.get("workProvince"))),
                city = text(b.getOrDefault("workCity", old.get("workCity")));
        workLocations.validate(province, city);
        String email = text(b.getOrDefault("email", old.get("email")));
        if (!email.equals(text(old.get("email")))
                && (email.length() > 128 || (!email.isEmpty() && !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))))
            throw new ApiException(400, "邮箱格式错误或超过128个字符");
        String sex = text(b.getOrDefault("sex", old.get("sex")));
        if (!Set.of("", "0", "1", "2").contains(sex)) throw new ApiException(400, "性别须为0、1或2");
        String remark = limited(b.getOrDefault("remark", old.get("remark")), 500);
        boolean accountsEditable = d.allowed(EMPLOYEES, "salary_manage");
        for (String field : EmployeeProfileFields.SALARY) {
            if (PROFILE_SALARY_FIELDS.contains(field)) continue;
            if (b.containsKey(field) && !text(b.get(field)).equals(text(old.get(field))) && !accountsEditable)
                throw new ApiException(403, "修改薪资信息需要员工档案的薪资及账户维护权限");
        }
        String employmentType =
                employmentTypes.normalize(
                        b.containsKey("employmentType")
                                ? b.get("employmentType")
                                : old.get("employmentType"),
                        old.get("employmentType"));
        if (d.jdbc.queryForObject(
                        "SELECT COUNT(*) FROM oa_hr_employee WHERE user_id<>? AND (employee_no=? OR"
                                + " (?<>'' AND dingtalk_user_id=?))",
                        Long.class,
                        user,
                        no,
                        ding,
                        ding)
                > 0) throw new ApiException(409, "工号或钉钉人员ID已绑定其他员工");
        LocalDate entry = nullableDate(b.get("entryDate")),
                regular = nullableDate(b.get("regularDate")),
                start = nullableDate(b.getOrDefault("contractStart", old.get("contractStart"))),
                end = nullableDate(b.getOrDefault("contractEnd", old.get("contractEnd")));
        if (entry != null && regular != null && regular.isBefore(entry)
                || start != null && end != null && end.isBefore(start))
            throw new ApiException(400, "日期先后顺序不正确");
        if (old.get("entryDate") != null && entry == null)
            throw new ApiException(400, "已登记的入职日期不能清空，请通过异动或更正处理");
        if (entry != null
                && old.get("exitDate") != null
                && entry.isAfter(date(old.get("exitDate"))))
            throw new ApiException(400, "入职日期不能晚于离职日期");
        if (entry != null) {
            if (d.jdbc.queryForObject(
                            "SELECT COUNT(*) FROM oa_hr_employment_period WHERE user_id=? AND"
                                    + " entry_date<>? AND (exit_date IS NULL OR exit_date>=?)",
                            Long.class,
                            user,
                            old.get("entryDate") == null ? entry : date(old.get("entryDate")),
                            entry)
                    > 0) throw new ApiException(409, "入职日期与已有任职期间重叠");
            int changed =
                    old.get("entryDate") == null
                            ? 0
                            : d.jdbc.update(
                                    "UPDATE oa_hr_employment_period SET entry_date=? WHERE"
                                            + " user_id=? AND entry_date=?",
                                    entry,
                                    user,
                                    date(old.get("entryDate")));
            if (changed == 0)
                d.insert(
                        "INSERT INTO oa_hr_employment_period(user_id,entry_date,exit_date)"
                                + " VALUES(?,?,?)",
                        user,
                        entry,
                        old.get("exitDate"));
        }
        d.jdbc.update(
                "UPDATE oa_hr_employee SET"
                    + " employee_no=?,dingtalk_user_id=?,entry_date=?,regular_date=?,employment_type=?,emergency_contact=?,emergency_phone=?,contract_start=?,contract_end=?,work_province=?,work_city=?,social_insurance=?,housing_fund=?,revision=revision+1,update_time=CURRENT_TIMESTAMP"
                    + " WHERE user_id=?",
                no,
                ding.isEmpty() ? null : ding,
                entry,
                regular,
                employmentType,
                limited(b.get("emergencyContact"), 100),
                limited(b.get("emergencyPhone"), 32),
                start,
                end,
                province,
                city,
                limited(b.getOrDefault("socialInsurance", old.get("socialInsurance")), 100),
                limited(b.getOrDefault("housingFund", old.get("housingFund")), 100),
                user);
        d.jdbc.update("UPDATE oa_hr_employee SET position_name=?,id_card=?,salary_description=? WHERE user_id=?",
                limited(b.getOrDefault("positionName", old.get("positionName")), 200),
                limited(b.getOrDefault("idCard", old.get("idCard")), 32),
                limited(b.getOrDefault("salaryDescription", old.get("salaryDescription")), 4000), user);
        d.jdbc.update("UPDATE sys_user SET email=?,sex=?,remark=?,update_time=CURRENT_TIMESTAMP WHERE user_id=?",
                email, sex.isEmpty() ? "2" : sex, remark, user);
        if (accountsEditable)
            d.jdbc.update(
                    "UPDATE oa_hr_employee SET account_name=?,bank_name=?,bank_account=? WHERE"
                            + " user_id=?",
                    limited(b.getOrDefault("accountName", old.get("accountName")), 100),
                    limited(b.getOrDefault("bankName", old.get("bankName")), 200),
                    limited(b.getOrDefault("bankAccount", old.get("bankAccount")), 100),
                    user);
        d.history(
                "employee",
                user,
                user,
                "修改档案",
                Map.of(
                        "employeeNo",
                        no,
                        "previousEntryDate",
                        text(old.get("entryDate")),
                        "entryDate",
                        text(entry),
                        "previousWorkplace", text(old.get("workProvince")) + " / " + text(old.get("workCity")),
                        "workplace", province + " / " + city,
                        "previousEmail", text(old.get("email")), "email", email));
        return detail(user);
    }

    @Transactional
    public List<Map<String, Object>> importProfiles(Map<String, Object> b) {
        d.require(EMPLOYEES, "profile_import");
        Set<String> seen = new HashSet<>();
        List<Map<String, Object>> invitations = new ArrayList<>();
        for (var sourceRow : d.records(b.get("rows"))) {
            var row = EmployeeProfileFields.withoutMasks(sourceRow);
            String phone = text(row.get("phonenumber"));
            if (phone.isEmpty() || text(row.get("employeeName")).isEmpty() || text(row.get("deptName")).isEmpty())
                throw new ApiException(400, "员工档案导入必须填写手机号、姓名和部门");
            if (!seen.add(phone)) throw new ApiException(400, "导入文件中存在重复手机号：" + phone);
            boolean salaryProvided = hasImportedSalary(row);
            long user = matchProfile(row);
            if (user == 0) {
                String status = importedEmploymentStatus(row.get("employmentStatus"));
                if (!status.isEmpty() && !"active".equals(status)
                        || !text(row.get("exitDate")).isEmpty())
                    throw new ApiException(400, "新成员邀请不能导入离职状态或离职日期");
                invitations.add(row);
                continue;
            }
            var current = detail(user);
            if (!text(row.get("revision")).isEmpty()
                    && id(row.get("revision")) != id(current.get("revision")))
                throw new ApiException(409, "员工" + current.get("employeeNo") + "档案版本已变化，请重新导出后导入");
            if (salaryProvided) importProfileSalary(user, row);
            var beforeEmployment = new LinkedHashMap<>(current);
            boolean rehire = "departed".equals(current.get("employmentStatus"))
                    && "active".equals(importedEmploymentStatus(row.get("employmentStatus")));
            row.forEach((key, value) -> {
                if (!"employeeNo".equals(key) && !PROFILE_SALARY_FIELDS.contains(key)
                        && !"salaryStatus".equals(key) && !text(value).isEmpty()) current.put(key, value);
            });
            if (rehire) current.put("entryDate", beforeEmployment.get("entryDate"));
            saveFields(user, current);
            applyImportedEmploymentState(user, beforeEmployment, row);
        }
        return invitations;
    }

    private boolean hasImportedSalary(Map<String, Object> row) {
        return PROFILE_SALARY_FIELDS.stream().anyMatch(field -> !text(row.get(field)).isEmpty());
    }

    private void importProfileSalary(long user, Map<String, Object> row) {
        d.require(EMPLOYEES, "salary_manage");
        List<Map<String, Object>> latestRows = d.rows(
                "SELECT * FROM oa_hr_salary WHERE user_id=? ORDER BY effective_date DESC,id DESC LIMIT 1",
                user);
        Map<String, Object> standard = new LinkedHashMap<>();
        if (latestRows.isEmpty() && (text(row.get("effectiveDate")).isEmpty() || text(row.get("payType")).isEmpty())) {
            savePendingSalary(user, row);
            return;
        }
        if (!latestRows.isEmpty()) standard.putAll(latestRows.get(0));
        for (String field : PROFILE_SALARY_FIELDS) {
            if (!text(row.get(field)).isEmpty()) standard.put(field, row.get(field));
            if (text(standard.get(field)).isEmpty()) throw new ApiException(400, "薪资字段填写不完整，缺少" + salaryFieldLabel(field));
        }
        standard.put("reason", text(row.get("reason")).isEmpty() ? "员工信息导入" : row.get("reason"));
        salary(user, standard);
    }

    private void saveImportedExtras(long user, Map<String, Object> row) {
        d.jdbc.update("UPDATE oa_hr_employee SET position_name=?,id_card=?,salary_description=? WHERE user_id=?",
                limited(row.get("positionName"), 200), limited(row.get("idCard"), 32),
                limited(row.get("salaryDescription"), 4000), user);
        if (hasImportedSalary(row)) savePendingSalary(user, row);
    }

    private void savePendingSalary(long user, Map<String, Object> row) {
        for (String field : List.of("baseAmount", "allowance")) {
            if (text(row.get(field)).isEmpty()) continue;
            var value = currency(row.get(field), salaryFieldLabel(field));
            if (value.signum() < 0) throw new ApiException(400, "工资标准与补贴不能为负数");
            d.jdbc.update("UPDATE oa_hr_employee SET " + ("baseAmount".equals(field) ? "imported_base_amount" : "imported_allowance") + "=? WHERE user_id=?", value, user);
        }
        d.history("employee", user, user, "导入薪资资料，待完善首次定薪", Map.of());
    }

    private String salaryFieldLabel(String field) {
        return switch (field) {
            case "effectiveDate" -> "薪资生效日期";
            case "payType" -> "计薪方式";
            case "baseAmount" -> "工资标准";
            case "allowance" -> "月固定补贴";
            case "reason" -> "定薪调薪原因";
            default -> field;
        };
    }

    private String importedEmploymentStatus(Object value) {
        return switch (text(value)) {
            case "在职" -> "active";
            case "待离职" -> "leaving";
            case "已离职" -> "departed";
            default -> text(value);
        };
    }

    private void applyImportedEmploymentState(
            long user, Map<String, Object> before, Map<String, Object> row) {
        String currentStatus = text(before.get("employmentStatus"));
        String requestedStatus = text(row.get("employmentStatus")).isEmpty()
                ? currentStatus
                : importedEmploymentStatus(row.get("employmentStatus"));
        if (!Set.of("active", "leaving", "departed").contains(requestedStatus))
            throw new ApiException(400, "任职状态仅支持在职、待离职、已离职");
        if ("leaving".equals(requestedStatus) && !"leaving".equals(currentStatus)
                || "leaving".equals(currentStatus) && !"leaving".equals(requestedStatus))
            throw new ApiException(409, "待离职状态须通过人事异动审批流程变更");
        if (!requestedStatus.equals(currentStatus)
                && d.jdbc.queryForObject(
                        "SELECT COUNT(*) FROM oa_hr_event WHERE user_id=? AND status IN ('approving','scheduled')",
                        Long.class, user) > 0)
            throw new ApiException(409, "员工存在审批中或待生效的人事异动，不能通过导入修改任职状态");

        LocalDate importedExit = row.containsKey("exitDate")
                ? nullableDate(row.get("exitDate"))
                : nullableDate(before.get("exitDate"));
        if ("active".equals(requestedStatus) && "departed".equals(currentStatus)) {
            LocalDate rehireDate = nullableDate(row.get("entryDate"));
            LocalDate previousExit = nullableDate(before.get("exitDate"));
            if (rehireDate == null || previousExit == null || !rehireDate.isAfter(previousExit))
                throw new ApiException(400, "重新入职日期必须晚于原离职日期");
            apply(user, "rehire", rehireDate, Map.of());
            d.event(user, "rehire", rehireDate, "员工档案批量导入", employmentSnapshot(before),
                    employmentSnapshot(d.employee(user)), "effective");
            return;
        }
        if ("departed".equals(requestedStatus) && "active".equals(currentStatus)) {
            if (importedExit == null) throw new ApiException(400, "任职状态改为已离职时必须填写离职日期");
            if (importedExit.isAfter(LocalDate.now()))
                throw new ApiException(400, "未来离职请通过人事异动审批流程办理");
            apply(user, "dismiss", importedExit, Map.of());
            d.event(user, "dismiss", importedExit, "员工档案批量导入", employmentSnapshot(before),
                    employmentSnapshot(d.employee(user)), "effective");
            return;
        }
        if (!"departed".equals(requestedStatus)) {
            if (row.containsKey("exitDate") && importedExit != null)
                throw new ApiException(400, "在职或待离职员工不能填写离职日期");
            return;
        }
        if (importedExit == null) throw new ApiException(400, "已离职员工必须填写离职日期");
        LocalDate entry = nullableDate(d.employee(user).get("entryDate"));
        if (entry != null && importedExit.isBefore(entry))
            throw new ApiException(400, "离职日期不能早于入职日期");
        LocalDate previousExit = nullableDate(before.get("exitDate"));
        if (!importedExit.equals(previousExit)) {
            d.jdbc.update("UPDATE oa_hr_employee SET exit_date=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE user_id=?",
                    importedExit, user);
            if (entry != null) {
                int updated = d.jdbc.update("UPDATE oa_hr_employment_period SET exit_date=? WHERE user_id=? AND entry_date=?",
                        importedExit, user, entry);
                if (updated == 0) d.insert("INSERT INTO oa_hr_employment_period(user_id,entry_date,exit_date) VALUES(?,?,?)",
                        user, entry, importedExit);
            }
            d.history("employee", user, user, "导入更正离职日期",
                    Map.of("previousExitDate", text(previousExit), "exitDate", importedExit.toString()));
        }
    }

    private long matchProfile(Map<String, Object> row) {
        String phone = text(row.get("phonenumber"));
        String name = text(row.get("employeeName"));
        String department = text(row.get("deptName"));
        if (phone.isEmpty() || name.isEmpty() || department.isEmpty())
            throw new ApiException(400, "员工档案导入必须填写手机号、姓名和部门");
        var users = d.rows("SELECT user_id,nick_name,dept_id FROM sys_user WHERE phonenumber=? AND tenant_id=? AND del_flag IN ('0','2')",
                phone,d.system.requireCurrentUser().tenantId());
        if (users.isEmpty()) return 0;
        if (users.size() > 1) throw new ApiException(400, "手机号对应多个成员，无法唯一匹配：" + phone);
        var user = users.get(0);
        if (!name.equals(text(user.get("nickName"))))
            throw new ApiException(400, "姓名与手机号对应的成员不一致：" + phone);
        boolean companyDirect=com.seal.oa.system.CompanyDirectMembership.isLabel(department);
        if(user.get("deptId")==null){
            if(!companyDirect)throw new ApiException(400,"该成员为公司直属成员，请在部门列填写“公司直属”；如需变更归属，请先在组织机构调整："+phone);
        }else{
            if(companyDirect)throw new ApiException(400,"该成员当前归属具体部门，不能通过导入改为公司直属；请先在组织机构调整："+phone);
            var departments = d.rows("SELECT dept_id,dept_name FROM sys_dept WHERE dept_id=? AND tenant_id=? AND status='0' AND del_flag='0'",
                    id(user.get("deptId")),d.system.requireCurrentUser().tenantId());
            if (departments.isEmpty() || !department.equals(text(departments.get(0).get("deptName"))))
                throw new ApiException(400, "部门不存在、已停用或与该成员当前部门不一致：" + department);
        }
        long userId = id(user.get("userId"));
        ensure(userId);
        d.employee(userId);
        return userId;
    }

    long match(Map<String, Object> r) {
        String no = text(r.get("employeeNo")), ding = text(r.get("dingtalkUserId"));
        if (no.isEmpty() && ding.isEmpty())
            throw new ApiException(400, "必须提供员工编号或已绑定的钉钉人员ID，不能仅凭姓名匹配");
        var rows =
                d.rows(
                        "SELECT user_id,employee_no,dingtalk_user_id FROM oa_hr_employee WHERE"
                                + " (?<>'' AND employee_no=?) OR (?<>'' AND dingtalk_user_id=?)",
                        no,
                        no,
                        ding,
                        ding);
        if (rows.size() != 1) throw new ApiException(400, "无法唯一匹配员工：" + no + " " + ding);
        var row = rows.get(0);
        if (!no.isEmpty() && !no.equals(text(row.get("employeeNo")))
                || !ding.isEmpty() && !ding.equals(text(row.get("dingtalkUserId"))))
            throw new ApiException(400, "工号与钉钉人员ID不一致");
        long user = id(row.get("userId"));
        var employee = d.employee(user);
        if (!text(r.get("employeeName")).isEmpty()
                && !text(r.get("employeeName")).equals(text(employee.get("nickName"))))
            throw new ApiException(400, "姓名与员工编号不一致：" + no);
        return user;
    }

    @Transactional
    public Map<String, Object> salary(long user, Map<String, Object> b) {
        d.require(EMPLOYEES, "salary_manage");
        d.employee(user);
        LocalDate date = date(b.get("effectiveDate"));
        String type = required(b.get("payType"), "计薪方式", 16);
        if (!Set.of("monthly", "daily").contains(type))
            throw new ApiException(400, "计薪方式仅支持monthly或daily");
        var base = currency(b.get("baseAmount"), "工资标准");
        var allowance = currency(b.get("allowance"), "固定补贴");
        if (base.signum() < 0 || allowance.signum() < 0)
            throw new ApiException(400, "薪资标准与补贴不能为负数");
        long editId = optionalId(b.get("id"));
        Map<String, Object> previous = null;
        if (editId > 0) {
            previous =
                    d.one(
                            "SELECT * FROM oa_hr_salary WHERE id=? AND user_id=? FOR UPDATE",
                            editId,
                            user);
            d.expect(previous, "draft", "rejected", "confirmed");
            d.revision(previous, b);
            boolean correction = "confirmed".equals(previous.get("status"))
                    || d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_salary_effective WHERE salary_id=?",
                            Long.class, editId) > 0;
            if (correction && !date.equals(date(previous.get("effectiveDate"))))
                throw new ApiException(409, "更正已确认标准时不能修改生效日期，调薪请新增生效版本");
        }
        if (d.jdbc.queryForObject(
                        "SELECT COUNT(*) FROM oa_hr_salary WHERE user_id=? AND effective_date=? AND"
                                + " id<>?",
                        Long.class,
                        user,
                        date,
                        editId)
                > 0) throw new ApiException(409, "该生效日期已有薪资标准，历史记录不能覆盖");
        String reason = required(b.get("reason"), "定薪或调薪原因", 1000);
        d.jdbc.update("UPDATE oa_hr_employee SET imported_base_amount=NULL,imported_allowance=NULL WHERE user_id=?", user);
        if (editId > 0) {
            if ("confirmed".equals(previous.get("status"))) {
                var approved = new LinkedHashMap<>(previous);
                approved.put("effectiveDate", date(previous.get("effectiveDate")).toString());
                d.jdbc.update("INSERT INTO oa_hr_salary_effective(salary_id,snapshot_json) VALUES(?,?)",
                        editId, d.json(approved));
            }
            d.jdbc.update(
                    "UPDATE oa_hr_salary SET"
                        + " effective_date=?,pay_type=?,base_amount=?,allowance=?,reason=?,status='draft',workflow_request_id=NULL,revision=revision+1"
                        + " WHERE id=?",
                    date,
                    type,
                    base,
                    allowance,
                    reason,
                    editId);
            d.history("salary", editId, user,
                    "confirmed".equals(previous.get("status")) ? "更正已确认薪资" : "修订薪资草稿",
                    Map.of("before", previous, "after", b));
            return d.one("SELECT id,revision,status FROM oa_hr_salary WHERE id=?", editId);
        }
        long salary =
                d.insert(
                        "INSERT INTO"
                            + " oa_hr_salary(user_id,effective_date,pay_type,base_amount,allowance,reason,operator_id)"
                            + " VALUES(?,?,?,?,?,?,?)",
                        user,
                        date,
                        type,
                        money(base),
                        money(allowance),
                        reason,
                        AuthContext.userId());
        d.history("salary", salary, user, "新增薪资标准", b);
        return d.one("SELECT id,revision,status FROM oa_hr_salary WHERE id=?", salary);
    }

    @Transactional
    public void importSalaries(Map<String, Object> b) {
        d.require(EMPLOYEES, "salary_manage");
        Set<String> seen = new HashSet<>();
        for (var row : d.records(b.get("rows"))) {
            long user = match(row);
            LocalDate effectiveDate = date(row.get("effectiveDate"));
            if (!seen.add(user + "/" + effectiveDate))
                throw new ApiException(400, "薪资标准重复");
            var existing =
                    d.rows(
                            "SELECT pay_type,base_amount,allowance,reason FROM oa_hr_salary WHERE user_id=? AND effective_date=?",
                            user,
                            effectiveDate);
            if (!existing.isEmpty() && sameSalary(existing.get(0), row)) continue;
            salary(user, row);
        }
    }

    private boolean sameSalary(Map<String, Object> existing, Map<String, Object> imported) {
        return text(existing.get("payType")).equals(text(imported.get("payType")))
                && currency(existing.get("baseAmount"), "工资标准")
                                .compareTo(currency(imported.get("baseAmount"), "工资标准"))
                        == 0
                && currency(existing.get("allowance"), "固定补贴")
                                .compareTo(currency(imported.get("allowance"), "固定补贴"))
                        == 0
                && text(existing.get("reason")).equals(text(imported.get("reason")));
    }

    public List<Map<String, Object>> events(long user, boolean salary) {
        return d.rows(
                "SELECT id,user_id,event_type,effective_date,reason,status,operator_id,create_time"
                        + " FROM oa_hr_event WHERE user_id=? ORDER BY effective_date DESC,id DESC",
                user);
    }

    public List<Map<String, Object>> changes() {
        d.require(CHANGES, "access");
        return d
                .rows(
                        "SELECT e.*,u.nick_name,p.employee_no,o.nick_name AS operator_name FROM"
                                + " oa_hr_event e JOIN sys_user u ON u.user_id=e.user_id JOIN"
                                + " oa_hr_employee p ON p.user_id=e.user_id LEFT JOIN sys_user o ON"
                                + " o.user_id=e.operator_id WHERE " + d.memberCondition("u") + " ORDER BY e.effective_date DESC,e.id DESC")
                .stream()
                .filter(
                        r ->
                                d.scope.canAccess(
                                        AuthContext.userId(),
                                        d.one(
                                                        "SELECT dept_id FROM sys_user WHERE"
                                                                + " user_id=?",
                                                        r.get("userId"))
                                                .get("deptId"),
                                        r.get("userId")))
                .toList();
    }

    public List<Map<String,Object>> regularApplications(long user) {
        d.require(CHANGES,"edit");
        d.employee(user);
        return d.rows("""
                SELECT r.id,r.title,r.complete_time FROM oa_workflow_request r
                JOIN oa_process_instance i ON i.id=r.process_instance_id AND i.tenant_id=r.tenant_id
                WHERE r.module_id=341901 AND r.action_code='regular' AND r.status='approved'
                    AND i.starter_id=? AND i.status='approved' AND r.tenant_id=?
                ORDER BY r.id DESC
                """,user,d.system.requireCurrentUser().tenantId());
    }

    @Transactional
    public Map<String, Object> change(long user, Map<String, Object> b) {
        d.require(CHANGES, "edit");
        var old = d.employee(user);
        d.revision(old, b);
        long editId = optionalId(b.get("eventId"));
        if (editId > 0) {
            var event =
                    d.one(
                            "SELECT * FROM oa_hr_event WHERE id=? AND user_id=? FOR UPDATE",
                            editId,
                            user);
            d.expect(event, "draft", "rejected");
            if (id(event.get("revision")) != id(b.get("eventRevision")))
                throw new ApiException(409, "异动版本已变化");
        }
        String type = required(b.get("eventType"), "异动类型", 32);
        String reason = required(b.get("reason"), "办理原因", 1000);
        LocalDate effective = date(b.get("effectiveDate"));
        if (!Set.of("entry", "regular", "transfer", "dismiss", "rehire").contains(type))
            throw new ApiException(400, "异动类型无效");
        if ("entry".equals(type) && old.get("entryDate") != null)
            throw new ApiException(409, "已有入职日期，无需重复办理入职");
        if ("regular".equals(type) && old.get("regularDate") != null)
            throw new ApiException(409, "已有转正记录");
        if (b.get("regularApplicationId") != null && (!"regular".equals(type)
                || regularApplications(user).stream().noneMatch(r -> id(r.get("id")) == id(b.get("regularApplicationId")))))
            throw new ApiException(400,"请选择该员工已通过的转正申请");
        if ("rehire".equals(type)
                && old.get("exitDate") != null
                && !effective.isAfter(date(old.get("exitDate"))))
            throw new ApiException(400, "重新入职日期必须晚于上次离职");
        if (Set.of("dismiss", "transfer").contains(type) && user == 1)
            throw new ApiException(403, "固定超级管理员不能离职或调部门");
        if ("departed".equals(old.get("employmentStatus")) && !"rehire".equals(type))
            throw new ApiException(409, "已离职员工仅可办理重新入职");
        if ("rehire".equals(type) && !"departed".equals(old.get("employmentStatus")))
            throw new ApiException(409, "仅离职员工可重新入职");
        if (old.get("entryDate") != null && effective.isBefore(date(old.get("entryDate"))))
            throw new ApiException(400, "生效日期不能早于本次入职");
        if ("transfer".equals(type)) {
            long dept = id(b.get("deptId"));
            if (d.jdbc.queryForObject(
                            "SELECT COUNT(*) FROM sys_dept WHERE dept_id=? AND status='0' AND"
                                    + " del_flag='0'",
                            Long.class,
                            dept)
                    == 0) throw new ApiException(400, "目标部门无效");
        }
        if (d.jdbc.queryForObject(
                        "SELECT COUNT(*) FROM oa_hr_event WHERE user_id=? AND status IN"
                                + " ('approving','scheduled')",
                        Long.class,
                        user)
                > 0) throw new ApiException(409, "请先完成或取消该员工已有的待生效异动");
        if (editId > 0) {
            d.jdbc.update(
                    "UPDATE oa_hr_event SET"
                        + " event_type=?,effective_date=?,reason=?,before_json=?,after_json=?,status='draft',workflow_request_id=NULL,revision=revision+1"
                        + " WHERE id=?",
                    type,
                    effective,
                    reason,
                    d.json(employmentSnapshot(old)),
                    d.json(b),
                    editId);
            d.history("event", editId, user, "修订异动草稿", Map.of("reason", reason));
            return d.one("SELECT id,revision,status FROM oa_hr_event WHERE id=?", editId);
        }
        long eventId = d.event(user, type, effective, reason, employmentSnapshot(old), b, "draft");
        return d.one("SELECT id,revision,status FROM oa_hr_event WHERE id=?", eventId);
    }

    void apply(long user, String type, LocalDate effective, Map<String, Object> b) {
        var before = d.employee(user);
        if ("dismiss".equals(type)
                && d.jdbc.queryForObject(
                                "SELECT COUNT(*) FROM oa_process_task WHERE assignee_id=? AND"
                                    + " status='todo'",
                                Long.class,
                                user)
                        > 0) throw new ApiException(409, "该员工还有待审批任务，请先转办或办结，再办理离职");
        if ("entry".equals(type) && before.get("entryDate") != null)
            throw new ApiException(409, "已有入职记录，不能重复入职");
        if ("regular".equals(type) && before.get("regularDate") != null)
            throw new ApiException(409, "已有转正记录");
        if (before.get("entryDate") != null && effective.isBefore(date(before.get("entryDate"))))
            throw new ApiException(409, "异动日期早于当前任职期间");
        if ("rehire".equals(type) && !"departed".equals(before.get("employmentStatus")))
            throw new ApiException(409, "员工已不处于离职状态");
        if ("transfer".equals(type)
                && !Boolean.TRUE.equals(b.get("companyDirect"))
                && d.jdbc.queryForObject(
                                "SELECT COUNT(*) FROM sys_dept WHERE dept_id=? AND status='0' AND"
                                        + " del_flag='0'",
                                Long.class,
                                id(b.get("deptId")))
                        == 0) throw new ApiException(409, "目标部门已停用或删除");
        switch (type) {
            case "entry", "rehire" -> {
                d.insert(
                        "INSERT INTO oa_hr_employment_period(user_id,entry_date) VALUES(?,?)",
                        user,
                        effective);
                d.jdbc.update(
                        "UPDATE oa_hr_employee SET"
                            + " entry_date=?,exit_date=NULL,regular_date=NULL,employment_status='active'"
                            + " WHERE user_id=?",
                        effective,
                        user);
                d.jdbc.update("UPDATE sys_user SET del_flag='0',status='1' WHERE user_id=?", user);
                if ("rehire".equals(type)) {
                    d.jdbc.update("DELETE FROM sys_user_role WHERE user_id=?", user);
                    d.jdbc.update("DELETE FROM sys_dept_principal WHERE user_id=?", user);
                }
            }
            case "regular" ->
                    d.jdbc.update(
                            "UPDATE oa_hr_employee SET regular_date=? WHERE user_id=?",
                            effective,
                            user);
            case "transfer" -> {
                d.jdbc.update(
                        "UPDATE sys_dept SET leader='' WHERE dept_id IN(SELECT dept_id FROM"
                                + " sys_dept_principal WHERE user_id=?)",
                        user);
                d.jdbc.update("DELETE FROM sys_dept_principal WHERE user_id=?", user);
                d.jdbc.update(
                        "UPDATE sys_user SET dept_id=? WHERE user_id=?",
                        Boolean.TRUE.equals(b.get("companyDirect")) ? null : id(b.get("deptId")), user);
            }
            case "dismiss" -> {
                if (before.get("entryDate") != null)
                    d.jdbc.update(
                            "UPDATE oa_hr_employment_period SET exit_date=? WHERE user_id=? AND"
                                    + " entry_date=?",
                            effective,
                            user,
                            date(before.get("entryDate")));
                d.jdbc.update(
                        "UPDATE oa_hr_employee SET employment_status='departed',exit_date=? WHERE"
                                + " user_id=?",
                        effective,
                        user);
                d.jdbc.update("UPDATE sys_user SET del_flag='2',status='1' WHERE user_id=?", user);
                d.jdbc.update(
                        "UPDATE sys_dept SET leader='' WHERE dept_id IN(SELECT dept_id FROM"
                                + " sys_dept_principal WHERE user_id=?)",
                        user);
                d.jdbc.update("DELETE FROM sys_dept_principal WHERE user_id=?", user);
                createHandover(user);
            }
            default -> throw new ApiException(400, "异动类型无效");
        }
        d.jdbc.update(
                "UPDATE oa_hr_employee SET revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE"
                        + " user_id=?",
                user);
    }

    public void applyDue() {
        for (var e :
                d.rows(
                        "SELECT * FROM oa_hr_event WHERE status='scheduled' AND"
                                + " effective_date<=CURRENT_DATE ORDER BY effective_date,id")) {
            try {
                transactions.executeWithoutResult(
                        tx -> {
                            var current =
                                    d.one(
                                            "SELECT * FROM oa_hr_event WHERE id=? FOR UPDATE",
                                            e.get("id"));
                            if (!"scheduled".equals(current.get("status"))) return;
                            apply(
                                    id(current.get("userId")),
                                    text(current.get("eventType")),
                                    date(current.get("effectiveDate")),
                                    d.object(current.get("afterJson")));
                            d.jdbc.update(
                                    "UPDATE oa_hr_event SET status='effective',revision=revision+1"
                                            + " WHERE id=?",
                                    e.get("id"));
                            d.history(
                                    "event",
                                    id(e.get("id")),
                                    id(e.get("userId")),
                                    "异动到期生效",
                                    Map.of());
                        });
            } catch (Exception error) {
                transactions.executeWithoutResult(
                        tx -> {
                            String reason = "生效失败，请修订后重提：" + text(error.getMessage());
                            d.jdbc.update(
                                    "UPDATE oa_hr_event SET"
                                        + " status='rejected',reason=?,revision=revision+1 WHERE"
                                        + " id=? AND status='scheduled'",
                                    reason.substring(0, Math.min(1000, reason.length())),
                                    e.get("id"));
                            if ("dismiss".equals(e.get("eventType")))
                                d.jdbc.update(
                                        "UPDATE oa_hr_employee SET"
                                            + " employment_status='active',revision=revision+1"
                                            + " WHERE user_id=? AND employment_status='leaving'",
                                        e.get("userId"));
                            d.history(
                                    "event",
                                    id(e.get("id")),
                                    id(e.get("userId")),
                                    "异动生效失败",
                                    Map.of("error", reason));
                        });
            }
        }
    }

    @Transactional
    public void cancel(long event, Map<String, Object> b) {
        d.require(CHANGES, "edit");
        var e = d.one("SELECT * FROM oa_hr_event WHERE id=? FOR UPDATE", event);
        d.employee(id(e.get("userId")));
        d.expect(e, "scheduled");
        d.jdbc.update("UPDATE oa_hr_event SET status='cancelled' WHERE id=?", event);
        if ("dismiss".equals(e.get("eventType")))
            d.jdbc.update(
                    "UPDATE oa_hr_employee SET employment_status='active',revision=revision+1 WHERE"
                            + " user_id=?",
                    e.get("userId"));
        d.history(
                "event",
                event,
                id(e.get("userId")),
                "取消待生效异动",
                Map.of("reason", required(b.get("reason"), "取消原因", 1000)));
    }

    void createHandover(long user) {
        for (var spec :
                List.of(
                        new String[] {"customer", "oa_merchant", "owner_user_id", "name"},
                        new String[] {"job", "oa_recruit_job", "owner_user_id", "title"},
                        new String[] {"talent", "oa_recruit_talent", "owner_user_id", "name"},
                        new String[] {
                            "application", "oa_recruit_application", "consultant_id", "id"
                        })) {
            for (var row :
                    d.rows(
                            "SELECT id,"
                                    + spec[3]
                                    + " AS title FROM "
                                    + spec[1]
                                    + " WHERE "
                                    + spec[2]
                                    + "=?",
                            user))
                d.jdbc.update(
                        "INSERT INTO oa_hr_handover(user_id,business_type,business_id,title) SELECT"
                                + " ?,?,?,? WHERE NOT EXISTS(SELECT 1 FROM oa_hr_handover WHERE"
                                + " user_id=? AND business_type=? AND business_id=?)",
                        user,
                        spec[0],
                        row.get("id"),
                        "交接" + spec[0] + "：" + row.get("title"),
                        user,
                        spec[0],
                        row.get("id"));
        }
        long manager =
                d.jdbc.queryForObject(
                        "SELECT COALESCE((SELECT p.user_id FROM sys_dept_principal p JOIN sys_user"
                            + " u ON u.dept_id=p.dept_id WHERE u.user_id=? AND p.user_id<>?),1)",
                        Long.class,
                        user,
                        user);
        d.jdbc.update(
                "UPDATE oa_todo SET status='done' WHERE user_id=? AND status='todo' AND"
                        + " business_type='hrPayslip'",
                user);
        d.jdbc.update(
                "UPDATE oa_todo SET user_id=? WHERE user_id=? AND status='todo' AND"
                        + " process_instance_id IS NULL AND business_type<>'hrPayslip'",
                manager,
                user);
        if (d.jdbc.queryForObject(
                        "SELECT COUNT(*) FROM oa_hr_handover WHERE user_id=? AND status='todo'",
                        Long.class,
                        user)
                > 0)
            d.todo(
                    manager,
                    "离职交接待处理（员工编号 " + user + "）",
                    "hrHandover",
                    user,
                    "hr-handover-" + user);
    }

    public List<Map<String, Object>> handovers(long user) {
        d.require(CHANGES, "access");
        d.employee(user);
        return d.rows("SELECT * FROM oa_hr_handover WHERE user_id=? ORDER BY id", user);
    }

    @Transactional
    public void handover(long record, Map<String, Object> b) {
        d.require(CHANGES, "handover");
        var h = d.one("SELECT * FROM oa_hr_handover WHERE id=? FOR UPDATE", record);
        long from = id(h.get("userId"));
        d.employee(from);
        d.expect(h, "todo");
        long to = id(b.get("targetUserId"));
        var target = d.employee(to);
        if (to == from || !"0".equals(target.get("delFlag")) || !"0".equals(target.get("status")))
            throw new ApiException(400, "接收人须为其他有效在职成员");
        var spec =
                switch (text(h.get("businessType"))) {
                    case "customer" -> new String[] {"oa_merchant", "owner_user_id"};
                    case "job" -> new String[] {"oa_recruit_job", "owner_user_id"};
                    case "talent" -> new String[] {"oa_recruit_talent", "owner_user_id"};
                    case "application" -> new String[] {"oa_recruit_application", "consultant_id"};
                    default -> throw new ApiException(400, "交接类型无效");
                };
        int changed =
                d.jdbc.update(
                        "UPDATE "
                                + spec[0]
                                + " SET "
                                + spec[1]
                                + "=? WHERE id=? AND "
                                + spec[1]
                                + "=?",
                        to,
                        h.get("businessId"),
                        from);
        if (changed == 0) throw new ApiException(409, "业务归属已变化，请核实后处理");
        if ("customer".equals(h.get("businessType"))) {
            d.jdbc.update(
                    "UPDATE oa_merchant SET owner_user_name=? WHERE id=?",
                    target.get("nickName"),
                    h.get("businessId"));
            contracts.syncOwnership(id(h.get("businessId")));
            reminders.synchronizeCustomer(id(h.get("businessId")));
        }
        d.jdbc.update(
                "UPDATE oa_hr_handover SET status='done',target_user_id=? WHERE id=?", to, record);
        d.history("handover", record, from, "交接完成", Map.of("targetUserId", to));
        if (d.jdbc.queryForObject(
                        "SELECT COUNT(*) FROM oa_hr_handover WHERE user_id=? AND status='todo'",
                        Long.class,
                        from)
                == 0) d.closeTodos("hr-handover-" + from);
    }
}
