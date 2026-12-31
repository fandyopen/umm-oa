package com.seal.oa.hr;

import static com.seal.oa.hr.HrData.*;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.time.YearMonth;
import java.time.LocalDate;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
public class HrAttendanceService {
    static final List<String> MONTH_FIELDS =
            List.of(
                    "requiredDays",
                    "actualDays",
                    "personalLeaveHours",
                    "sickLeaveHours",
                    "paidLeaveHours",
                    "absentDays",
                    "overtimeHours",
                    "lateCount",
                    "earlyCount",
                    "missingCount");
    static final List<String> DAY_FIELDS =
            List.of(
                    "scheduledHours",
                    "actualHours",
                    "personalLeaveHours",
                    "sickLeaveHours",
                    "paidLeaveHours",
                    "absentHours",
                    "overtimeHours",
                    "lateCount",
                    "earlyCount",
                    "missingCount");
    final HrData d;
    final HrEmployeeService employees;

    public HrAttendanceService(HrData d, HrEmployeeService employees) {
        this.d = d;
        this.employees = employees;
    }

    public Map<String, Object> preview(Map<String, Object> b) {
        d.require(ATTENDANCE, "import");
        return validate(b);
    }

    private Map<String, Object> validate(Map<String, Object> b) {
        String period = period(b.get("period")), kind = required(b.get("kind"), "数据类型", 16);
        if (!Set.of("monthly", "daily", "leave").contains(kind))
            throw new ApiException(400, "考勤类型无效");
        List<Map<String, Object>> result = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        Set<String> unique = new HashSet<>();
        int line = 1;
        for (var input : d.records(b.get("rows"))) {
            line++;
            try {
                long user = employees.match(input);
                var employee = d.employee(user);
                var r = new LinkedHashMap<String, Object>();
                r.put("userId", user);
                r.put("employeeNo", employee.get("employeeNo"));
                r.put("employeeName", employee.get("nickName"));
                r.put("deptName", employee.get("deptName"));
                if (!text(input.get("period")).isEmpty()
                        && !period.equals(period(input.get("period"))))
                    throw new ApiException(400, "数据月份与选定月份不一致");
                r.put("period", period);
                if ("monthly".equals(kind))
                    for (String field : MONTH_FIELDS)
                        r.put(field, nonnegative(input.get(field), field));
                if ("monthly".equals(kind) && input.containsKey("fullScheduleDays"))
                    r.put("fullScheduleDays", nonnegative(input.get("fullScheduleDays"), "整月排班天数"));
                if ("monthly".equals(kind) && input.containsKey("employmentPeriod"))
                    r.put("employmentPeriod", limited(input.get("employmentPeriod"), 200));
                if ("daily".equals(kind)) {
                    var day = date(input.get("workDate"));
                    if (!period.equals(YearMonth.from(day).toString()))
                        throw new ApiException(400, "考勤日期不在本期");
                    r.put("workDate", day.toString());
                    for (String field : DAY_FIELDS)
                        r.put(field, nonnegative(input.get(field), field));
                    for (String field : List.of("checkIn", "checkOut", "result"))
                        r.put(field, limited(input.get(field), 200));
                    if (nonnegative(r.get("scheduledHours"), "排班工时").compareTo(new BigDecimal("24"))
                            > 0) throw new ApiException(400, "单日工时超过24小时");
                }
                if ("leave".equals(kind)) {
                    r.put("leaveId", required(input.get("leaveId"), "审批实例编号", 128));
                    r.put("leaveType", required(input.get("leaveType"), "请假类型", 64));
                    r.put("startDate", date(input.get("startDate")).toString());
                    r.put("endDate", date(input.get("endDate")).toString());
                    if (date(r.get("endDate")).isBefore(date(r.get("startDate")))
                            || date(r.get("startDate"))
                                    .isAfter(YearMonth.parse(period).atEndOfMonth())
                            || date(r.get("endDate")).isBefore(YearMonth.parse(period).atDay(1)))
                        throw new ApiException(400, "请假日期范围无效或不属于本期");
                    r.put("leaveHours", nonnegative(input.get("leaveHours"), "请假小时数"));
                    r.put("approvalStatus", required(input.get("approvalStatus"), "钉钉审批状态", 32));
                }
                if (!"leave".equals(kind))
                    for (String count : List.of("lateCount", "earlyCount", "missingCount"))
                        if (number(r.get(count), count).stripTrailingZeros().scale() > 0)
                            throw new ApiException(400, "迟到、早退和缺卡次数必须是整数");
                String key =
                        user
                                + "/"
                                + ("daily".equals(kind)
                                        ? r.get("workDate")
                                        : "leave".equals(kind) ? r.get("leaveId") : "monthly");
                if (!unique.add(key)) throw new ApiException(400, "存在重复员工、日期或请假实例");
                result.add(r);
            } catch (ApiException ex) {
                errors.add("第" + line + "行：" + ex.getMessage());
            }
        }
        return Map.of("rows", result, "errors", errors, "valid", errors.isEmpty());
    }

    @Transactional
    public Map<String, Object> save(Map<String, Object> b) {
        d.require(ATTENDANCE, "import");
        return persist(b, Write.IMPORT);
    }

    @Transactional
    public Map<String, Object> update(long batch, Map<String, Object> b) {
        d.require(ATTENDANCE, "edit");
        var body = new LinkedHashMap<>(b);
        var base = d.one("SELECT period,kind FROM oa_hr_attendance_batch WHERE id=?", batch);
        body.put("period", base.get("period"));
        body.put("kind", base.get("kind"));
        body.put("baseBatchId", batch);
        return persist(body, Write.EDIT);
    }

    @Transactional
    public Map<String, Object> generate(Map<String, Object> b) {
        d.require(ATTENDANCE, "generate");
        String period = period(b.get("period")), kind = text(b.getOrDefault("kind", "monthly"));
        if (!Set.of("monthly", "daily").contains(kind)) throw new ApiException(400, "正常考勤仅支持月度汇总或每日考勤");
        BigDecimal hours = nonnegative(b.getOrDefault("hoursPerDay", 8), "每日工时");
        if (hours.signum() == 0 || hours.compareTo(new BigDecimal("24")) > 0)
            throw new ApiException(400, "每日工时须大于0且不超过24小时");
        Set<Long> weekdays = new LinkedHashSet<>();
        Object days = b.getOrDefault("workdays", List.of(1, 2, 3, 4, 5));
        if (!(days instanceof List<?> values) || values.isEmpty()) throw new ApiException(400, "请选择每周工作日");
        for (Object value : (List<?>) days) {
            long day = id(value);
            if (day < 1 || day > 7) throw new ApiException(400, "工作日须在周一至周日之间");
            weekdays.add(day);
        }
        var month = YearMonth.parse(period);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var user : d.rows("""
                SELECT u.user_id,u.dept_id FROM sys_user u
                JOIN oa_hr_employee e ON e.user_id=u.user_id AND e.employment_status='active'
                WHERE u.del_flag='0' AND u.status='0' AND u.tenant_id=? AND %s
                ORDER BY u.user_id
                """.formatted(com.seal.oa.system.MemberIdentity.internalCondition("u")), tenant())) {
            long uid = id(user.get("userId"));
            if (!d.scope.canAccess(AuthContext.userId(), user.get("deptId"), uid)) continue;
            var employee = d.employee(uid);
            var periods = d.rows("SELECT entry_date,exit_date FROM oa_hr_employment_period WHERE user_id=?", uid);
            if (month.atDay(1).datesUntil(month.plusMonths(1).atDay(1)).noneMatch(day -> employedOn(day, employee, periods))) continue;
            int required = 0, actual = 0, employmentDays = 0;
            for (int n = 1; n <= month.lengthOfMonth(); n++) {
                var date = month.atDay(n);
                boolean working = weekdays.contains((long) date.getDayOfWeek().getValue());
                boolean employed = employedOn(date, employee, periods);
                if (working && employed) {
                    actual++;
                    employmentDays++;
                }
                if (working) required++;
                if ("daily".equals(kind)) {
                    var row = normalRow(employee, DAY_FIELDS);
                    row.put("workDate", date.toString());
                    row.put("scheduledHours", working ? hours : BigDecimal.ZERO);
                    row.put("actualHours", working && employed ? hours : BigDecimal.ZERO);
                    row.put("result", !employed ? "非任职期间" : working ? "正常" : "休息");
                    rows.add(row);
                }
            }
            if ("monthly".equals(kind)) {
                var row = normalRow(employee, MONTH_FIELDS);
                row.put("requiredDays", employmentDays);
                row.put("actualDays", actual);
                row.put("fullScheduleDays", required);
                row.put("employmentPeriod", employmentPeriodText(uid, month));
                rows.add(row);
            }
        }
        if (rows.isEmpty()) throw new ApiException(400, "本月没有可生成考勤的在职成员");
        var body = new LinkedHashMap<String, Object>();
        body.put("period", period);
        body.put("kind", kind);
        body.put("rows", rows);
        if (b.containsKey("baseBatchId")) body.put("baseBatchId", b.get("baseBatchId"));
        if (b.containsKey("revision")) body.put("revision", b.get("revision"));
        return persist(body, Write.GENERATE);
    }

    private Map<String, Object> normalRow(Map<String, Object> employee, List<String> fields) {
        var row = new LinkedHashMap<String, Object>();
        row.put("employeeNo", employee.get("employeeNo"));
        row.put("employeeName", employee.get("nickName"));
        for (String field : fields) row.put(field, 0);
        return row;
    }

    private boolean employedOn(LocalDate day, Map<String, Object> employee, List<Map<String, Object>> periods) {
        if (!periods.isEmpty()) return periods.stream().anyMatch(p ->
                !day.isBefore(date(p.get("entryDate"))) && (p.get("exitDate") == null || !day.isAfter(date(p.get("exitDate")))));
        LocalDate entry = nullableDate(employee.get("entryDate")), exit = nullableDate(employee.get("exitDate"));
        return (entry == null || !day.isBefore(entry)) && (exit == null || !day.isAfter(exit));
    }

    private String employmentPeriodText(long user, YearMonth month) {
        var periods = d.rows(
                "SELECT entry_date,exit_date FROM oa_hr_employment_period WHERE user_id=? AND"
                    + " entry_date<=? AND (exit_date IS NULL OR exit_date>=?) ORDER BY entry_date",
                user, month.atEndOfMonth(), month.atDay(1));
        if (periods.isEmpty()) {
            var employee = d.employee(user);
            LocalDate entry = nullableDate(employee.get("entryDate"));
            LocalDate exit = nullableDate(employee.get("exitDate"));
            if (entry == null && exit == null) return "整月在职";
            periods = List.of(Map.of("entryDate", entry == null ? month.atDay(1) : entry,
                    "exitDate", exit == null ? "" : exit));
        }
        var parts = new ArrayList<String>();
        for (var period : periods) {
            LocalDate entry = date(period.get("entryDate"));
            LocalDate exit = nullableDate(period.get("exitDate"));
            LocalDate from = entry.isBefore(month.atDay(1)) ? month.atDay(1) : entry;
            LocalDate to = exit == null || exit.isAfter(month.atEndOfMonth()) ? month.atEndOfMonth() : exit;
            if (from.equals(month.atDay(1)) && to.equals(month.atEndOfMonth())) parts.add("整月在职");
            else if (to.equals(month.atEndOfMonth())) parts.add(from + " 起");
            else parts.add(from + " 至 " + to);
        }
        return String.join("；", parts);
    }

    private enum Write {
        IMPORT("导入覆盖考勤"), EDIT("修改考勤"), GENERATE("生成正常考勤");
        final String label;
        Write(String label) { this.label = label; }
    }

    private long tenant() {
        return d.system.requireCurrentUser().tenantId();
    }

    private void requireMutable(String period, String kind) {
        if (!"monthly".equals(kind)) return;
        // Lock the actual payroll row (visibility queries can be wrapped in a derived table).
        var month = com.seal.oa.system.BusinessCleanupScope.raw(() -> d.rows(
                "SELECT status,published FROM oa_hr_payroll WHERE regular_key=? FOR UPDATE", period));
        for (var row : month) {
            if ("approving".equals(row.get("status")))
                throw new ApiException(409, "本月工资审批中，请先撤回工资审批再修改月度考勤");
            if (!Set.of("draft", "rejected").contains(row.get("status")) || optionalId(row.get("published")) != 0)
                throw new ApiException(409, "本月工资已批准或发放，请通过工资更正、补发或扣回处理");
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> persist(Map<String, Object> b, Write mode) {
        String action = mode.label;
        var checked = validate(b);
        if (!Boolean.TRUE.equals(checked.get("valid")))
            throw new ApiException(400, String.join("；", ((List<String>) checked.get("errors")).stream().limit(10).toList()));
        String period = period(b.get("period")), kind = text(b.get("kind"));
        requireMutable(period, kind);
        long tenant = tenant();
        var active = d.rows("SELECT * FROM oa_hr_attendance_batch WHERE tenant_id=? AND period=? AND kind=?"
                + " AND archive_active_slot=1 FOR UPDATE", tenant, period, kind);
        var base = active.isEmpty() ? null : active.get(0);
        long batch = base == null ? 0 : id(base.get("id"));
        if (b.containsKey("baseBatchId") && optionalId(b.get("baseBatchId")) != batch)
            throw new ApiException(409, "本月考勤已变化，请刷新后重新核对");
        boolean regenerate = mode == Write.GENERATE;
        var previous = new LinkedHashMap<String, Map<String, Object>>();
        if (base != null) {
            d.expect(base, "draft", "confirmed");
            if (b.containsKey("baseBatchId") || b.containsKey("revision")) d.revision(base, b);
            // Replacing a month or changing its confirmation requires access to the whole sheet.
            new LinkedHashSet<>(memberUserIds(batch)).forEach(d::employee);
            for (var entry : d.rows("SELECT id,data_json FROM oa_hr_attendance_row WHERE batch_id=? ORDER BY id", batch))
                previous.put(rowKey(d.object(entry.get("dataJson")),kind), entry);
        }
        var merged = new LinkedHashMap<String, Map<String, Object>>();
        if (!regenerate) previous.forEach((key, entry) -> merged.put(key,d.object(entry.get("dataJson"))));
        var updates = new LinkedHashMap<String, Map<String, Object>>();
        for (var row : (List<Map<String, Object>>) checked.get("rows")) {
            String key = rowKey(row, kind);
            if (mode == Write.EDIT && !previous.containsKey(key))
                throw new ApiException(400, "只能修改当前考勤中已有的记录");
            if (!regenerate && "monthly".equals(kind) && merged.containsKey(key)) {
                // A spreadsheet may not include the full-month divisor for a mid-month hire.
                var old = merged.get(key);
                for (String field : List.of("fullScheduleDays","employmentPeriod"))
                    if (old.containsKey(field)) row.put(field, old.get(field));
            }
            updates.put(key, row);
            merged.put(key, row);
        }
        if (merged.size() > 5000) throw new ApiException(400, "每月每类最多5000条考勤记录");
        String canonical = d.json(merged.values());
        String hash;
        try {
            hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) { throw new IllegalStateException(ex); }
        if (base != null && hash.equals(base.get("sourceHash"))) return detail(batch, false);

        var source = new LinkedHashMap<>(b);
        if (mode != Write.IMPORT) {
            source.put("fileName", action + "-" + period + "-" + kind + ".json");
            source.put("fileContent", Base64.getEncoder().encodeToString(canonical.getBytes(StandardCharsets.UTF_8)));
        }
        long file = saveFile(null, null, source);
        if (base == null) {
            try {
                batch = d.insert("INSERT INTO oa_hr_attendance_batch(tenant_id,period,kind,file_id,source_hash,create_by)"
                        + " VALUES(?,?,?,?,?,?)",tenant,period,kind,file,hash,AuthContext.userId());
            } catch (org.springframework.dao.DuplicateKeyException conflict) {
                throw new ApiException(409, "本月已有同类型考勤，请刷新后再操作");
            }
        } else {
            if (d.jdbc.update("UPDATE oa_hr_attendance_batch SET file_id=?,source_hash=?,status='draft',"
                    + "confirmed_by=NULL,revision=revision+1 WHERE id=? AND revision=? AND archive_active_slot=1",
                    file,hash,batch,base.get("revision")) != 1)
                throw new ApiException(409, "考勤已变化，请刷新后重新核对");
            if (regenerate) {
                var removed = previous.entrySet().stream()
                        .filter(entry -> !merged.containsKey(entry.getKey()))
                        .map(entry -> new Object[]{entry.getValue().get("id")}).toList();
                if (!removed.isEmpty())
                    d.jdbc.batchUpdate("DELETE FROM oa_hr_attendance_row WHERE id=?", removed);
            }
        }
        var inserts = new ArrayList<Object[]>();
        var changes = new ArrayList<Object[]>();
        for (var entry : updates.entrySet()) {
            var row = entry.getValue();
            var existing = previous.get(entry.getKey());
            String json = d.json(row);
            if (existing == null)
                inserts.add(new Object[]{batch, row.get("userId"), row.get("workDate"), json});
            else if (!json.equals(existing.get("dataJson")))
                changes.add(new Object[]{json, existing.get("id")});
        }
        if (!inserts.isEmpty())
            d.jdbc.batchUpdate("INSERT INTO oa_hr_attendance_row(batch_id,user_id,work_date,data_json) VALUES(?,?,?,?)", inserts);
        if (!changes.isEmpty())
            d.jdbc.batchUpdate("UPDATE oa_hr_attendance_row SET data_json=? WHERE id=?", changes);
        d.history("attendance", batch, null, action, Map.of("period",period,"kind",kind,"rows",merged.size(),
                "inputRows",updates.size(),"fileId",file,"previousFileId",base==null ? 0 : base.get("fileId")));
        return detail(batch, false);
    }

    private String rowKey(Map<String, Object> row, String kind) {
        return id(row.get("userId")) + "/" + ("daily".equals(kind) ? row.get("workDate") : "leave".equals(kind) ? row.get("leaveId") : "monthly");
    }

    long saveFile(Long user, Long payroll, Map<String, Object> b) {
        String name = required(b.get("fileName"), "文件名", 255),
                content = required(b.get("fileContent"), "原始文件", 14_000_000);
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(content);
        } catch (Exception ex) {
            throw new ApiException(400, "文件内容无效");
        }
        if (bytes.length == 0 || bytes.length > 10 * 1024 * 1024)
            throw new ApiException(400, "文件大小须在10MB以内");
        return d.insert(
                "INSERT INTO"
                        + " oa_hr_attachment(user_id,payroll_id,file_name,content_base64,create_by)"
                        + " VALUES(?,?,?,?,?)",
                user,
                payroll,
                name,
                content,
                AuthContext.userId());
    }

    public List<Map<String, Object>> batches(Map<String, String> q) {
        d.require(ATTENDANCE, "access");
        return d
                .rows(
                        "SELECT"
                            + " b.id,b.period,b.kind,b.status,b.revision,b.file_id,f.file_name,b.create_time"
                            + " FROM oa_hr_attendance_batch b JOIN oa_hr_attachment f ON"
                            + " f.id=b.file_id WHERE b.tenant_id=? AND b.archive_active_slot=1"
                            + " AND (?='' OR b.period=?) AND (?='' OR b.kind=?) ORDER BY b.period DESC,b.kind",
                        tenant(), text(q.get("period")), text(q.get("period")), text(q.get("kind")), text(q.get("kind")))
                .stream()
                .filter(b -> visibleRows(id(b.get("id")), false).size() > 0)
                .toList();
    }

    List<Map<String, Object>> visibleRows(long batch, boolean self) {
        return d
                .rows(
                        "SELECT r.user_id,r.data_json,u.dept_id FROM oa_hr_attendance_row r JOIN"
                                + " sys_user u ON u.user_id=r.user_id WHERE r.batch_id=? AND " + d.memberCondition("u") + " ORDER BY"
                                + " r.work_date DESC,r.user_id DESC,r.id DESC",
                        batch)
                .stream()
                .filter(
                        r ->
                                self
                                        ? id(r.get("userId")) == AuthContext.userId()
                                        : d.scope.canAccess(
                                                AuthContext.userId(),
                                                r.get("deptId"),
                                                r.get("userId")))
                .map(r -> d.object(r.get("dataJson")))
                .toList();
    }

    List<Long> memberUserIds(long batch) {
        return d.jdbc.queryForList("SELECT r.user_id FROM oa_hr_attendance_row r JOIN sys_user u ON u.user_id=r.user_id WHERE r.batch_id=? AND " + d.memberCondition("u"), Long.class, batch);
    }

    public Map<String, Object> detail(long batch, boolean self) {
        d.require(self ? SELF : ATTENDANCE, "access");
        var row =
                new LinkedHashMap<>(
                        d.one(
                                "SELECT id,period,kind,status,revision,file_id,create_time FROM"
                                        + " oa_hr_attendance_batch WHERE id=? AND tenant_id=? AND archive_active_slot=1",
                                batch,tenant()));
        if (self && !"confirmed".equals(row.get("status")))
            throw new ApiException(403, "考勤尚未确认");
        var records = visibleRows(batch, self);
        if (records.isEmpty()) throw new ApiException(403, "没有可查看的员工数据");
        if ("monthly".equals(row.get("kind"))) {
            YearMonth month = YearMonth.parse(text(row.get("period")));
            for (var record : records)
                if (!record.containsKey("employmentPeriod"))
                    record.put("employmentPeriod", employmentPeriodText(id(record.get("userId")), month));
        }
        row.put("rows", records);
        if (self) row.remove("fileId");
        return row;
    }

    @Transactional
    public void confirm(long batch, Map<String, Object> b) {
        d.require(ATTENDANCE, "confirm");
        var current = d.one("SELECT * FROM oa_hr_attendance_batch WHERE id=? AND tenant_id=? AND archive_active_slot=1",
                batch, tenant());
        d.revision(current, b);
        d.expect(current, "draft");
        requireMutable(text(current.get("period")), text(current.get("kind")));
        var users = new LinkedHashSet<>(memberUserIds(batch));
        if (users.isEmpty()) throw new ApiException(400, "当前没有可确认的员工考勤");
        users.forEach(d::employee);
        if (d.jdbc.update("UPDATE oa_hr_attendance_batch SET status='confirmed',revision=revision+1,confirmed_by=?"
                + " WHERE id=? AND revision=? AND status='draft' AND archive_active_slot=1",
                AuthContext.userId(), batch, current.get("revision")) != 1)
            throw new ApiException(409, "考勤已变化，请刷新后重新核对");
        d.history("attendance", batch, null, "确认考勤", b);
    }

    public List<Map<String, Object>> self() {
        d.require(SELF, "access");
        if (AuthContext.userId() == 1L || d.system.isSuperAdminIdentity(AuthContext.userId())) return List.of();
        return d.rows(
                "SELECT DISTINCT b.id,b.period,b.kind,b.status,b.revision FROM"
                    + " oa_hr_attendance_batch b JOIN oa_hr_attendance_row r ON r.batch_id=b.id"
                    + " WHERE r.user_id=? AND b.status='confirmed' AND b.tenant_id=? AND b.archive_active_slot=1 ORDER BY b.period DESC,b.kind",
                AuthContext.userId(), tenant());
    }

    public Map<String, Object> file(long file) {
        var f = d.one("SELECT * FROM oa_hr_attachment WHERE id=?", file);
        long user = optionalId(f.get("userId")), payroll = optionalId(f.get("payrollId"));
        if (user > 0) {
            d.require(EMPLOYEES, "access");
            d.employee(user);
        } else if (payroll > 0) {
            if (!d.allowed(PAYROLL, "export") && !d.allowed(FINANCE, "pay"))
                throw new ApiException(403, "没有工资文件权限");
            var users =
                    d.jdbc.queryForList(
                            "SELECT user_id FROM oa_hr_payroll_item WHERE payroll_id=?",
                            Long.class,
                            payroll);
            users.forEach(d::employee);
        } else {
            d.require(ATTENDANCE, "export");
            var batch = d.one("SELECT id FROM oa_hr_attendance_batch WHERE file_id=? AND tenant_id=? AND archive_active_slot=1", file, tenant());
            memberUserIds(id(batch.get("id"))).forEach(d::employee);
        }
        return Map.of("fileName", f.get("fileName"), "fileContent", f.get("contentBase64"));
    }
}
