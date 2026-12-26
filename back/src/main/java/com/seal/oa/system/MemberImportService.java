package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import com.seal.oa.hr.HrEmployeeService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Validates invitation batches for preview and executes accepted rows through the normal invite workflow. */
@Service
public class MemberImportService {
    private final JdbcTemplate jdbc;
    private final SystemService system;
    private final HrMemberService members;
    private final ObjectProvider<HrEmployeeService> employees;

    public MemberImportService(JdbcTemplate jdbc, SystemService system, HrMemberService members,
                               ObjectProvider<HrEmployeeService> employees) {
        this.jdbc = jdbc;
        this.system = system;
        this.members = members;
        this.employees = employees;
    }

    private SystemService.UserAccount requireImportOperator(long moduleId,String operator){
        var account = system.findLoginUser(operator).filter(user -> "0".equals(user.status()))
                .orElseThrow(() -> new ApiException(401, "申请人不存在或已停用"));
        if (!Set.of(341001L, 340782L).contains(moduleId)
                || !system.hasModuleAccess(account.userId(), moduleId)
                || !system.hasModuleAction(account.userId(), moduleId, "invite"))
            throw new ApiException(403, "没有该模块的邀请成员权限");
        return account;
    }
    public List<Map<String, Object>> prepare(long moduleId, Map<String, Object> payload,
                                             String operator, boolean savedRequest) {
        var account=requireImportOperator(moduleId,operator);
        if (!(payload.get("rows") instanceof List<?> rows) || rows.isEmpty() || rows.size() > 200)
            throw new ApiException(400, "每次导入1至200名成员");
        List<Map<String, Object>> normalized = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        Set<String> phones = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            int line = i + 2;
            try {
                if (!(rows.get(i) instanceof Map<?, ?> rawRow)) throw new ApiException(400, "成员数据格式错误");
                var row = com.seal.oa.hr.EmployeeProfileFields.withoutMasks(rawRow);
                if (!text(row.get("importError")).isEmpty())
                    throw new ApiException(400, "请移除预览中有错误的行后再提交");
                try { line = Math.max(2, Math.min(100000, Integer.parseInt(text(row.get("rowNumber"))))); }
                catch (NumberFormatException ignored) { /* Use the physical row when supplied. */ }
                String name = text(row.containsKey("employeeName") ? row.get("employeeName") : row.get("nickName"));
                String phone = text(row.get("phonenumber"));
                String email = text(row.get("email")), sex = text(row.get("sex")), remark = text(row.get("remark"));
                if (name.isBlank() || name.length() > 64) throw new ApiException(400, "姓名必填且不能超过64字");
                if (!phone.matches("\\+?[0-9]{6,20}")) throw new ApiException(400, "手机号码格式错误，请使用文本格式填写号码");
                if (!phones.add(phone)) throw new ApiException(400, "文件中手机号码重复：" + phone);
                if (email.length() > 128 || (!email.isEmpty() && !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")))
                    throw new ApiException(400, "邮箱格式错误");
                sex = switch (sex) { case "", "2", "未知" -> "2"; case "0", "男" -> "0"; case "1", "女" -> "1"; default -> throw new ApiException(400, "性别须为0/男、1/女或2/未知"); };
                if (remark.length() > 500) throw new ApiException(400, "备注不能超过500字");
                String department = text(row.containsKey("department") ? row.get("department")
                        : row.containsKey("deptName") ? row.get("deptName") : row.get("deptId"));
                boolean directFlag=CompanyDirectMembership.requested(row.get("companyDirect"));
                boolean companyDirect=CompanyDirectMembership.isLabel(department)||directFlag;
                Object deptId=null;String deptName=CompanyDirectMembership.LABEL;
                if(companyDirect){
                    if(!department.isEmpty()&&!CompanyDirectMembership.isLabel(department))throw new ApiException(400,"公司直属成员不能同时填写其他部门");
                    if(row.get("deptId")!=null&&!text(row.get("deptId")).isEmpty())throw new ApiException(400,"公司直属成员不能同时填写部门ID");
                    if(savedRequest&&(!directFlag||!CompanyDirectMembership.LABEL.equals(department)||!deptName.equals(text(row.get("deptName")))||row.get("deptId")!=null))throw new ApiException(409,"公司直属归属信息已变化，请重新校验后提交");
                }else{
                    if (department.isEmpty()) throw new ApiException(400, "请填写部门ID或部门名称；公司直属成员请填写“公司直属”");
                    boolean id = department.matches("[0-9]+");
                    Object lookup = department;
                    if (id) {
                        try { lookup = Long.parseLong(department); }
                        catch (NumberFormatException ex) { throw new ApiException(400, "部门ID无效：" + department); }
                    }
                    var departments = jdbc.queryForList("SELECT dept_id,dept_name FROM sys_dept WHERE tenant_id=? AND status='0' AND del_flag='0' AND "
                            + (id ? "dept_id=?" : "dept_name=?"), account.tenantId(), lookup);
                    // The database may use case-insensitive collation; names must match exactly after trimming.
                    if (!id) departments.removeIf(dept -> !department.equals(text(dept.get("dept_name"))));
                    if (departments.isEmpty()) throw new ApiException(400, "部门不存在、已停用或不属于当前企业：" + department);
                    if (departments.size() > 1) throw new ApiException(400, "部门名称重名，请改填部门ID：" + department);
                    var dept = departments.get(0);deptId=dept.get("dept_id");deptName=text(dept.get("dept_name"));
                    if (savedRequest && (!id || !deptName.equals(text(row.get("deptName")))))
                        throw new ApiException(409, "部门信息已变化，请重新校验后提交");
                }
                Map<String, Object> member = new LinkedHashMap<>();
                member.put("rowNumber", line);
                member.put("nickName", name); member.put("phonenumber", phone); member.put("email", email);
                member.put("department", companyDirect?CompanyDirectMembership.LABEL:String.valueOf(deptId));
                member.put("deptId", deptId); member.put("deptName", deptName);
                if(companyDirect)member.put("companyDirect",true);
                member.put("tenantId_", account.tenantId()); member.put("sex", sex); member.put("remark", remark);
                for (String key : List.of("dingtalkUserId", "entryDate", "regularDate", "employmentType",
                        "workProvince", "workCity", "emergencyContact", "emergencyPhone", "contractStart",
                        "contractEnd", "accountName", "bankName", "bankAccount", "socialInsurance", "housingFund", "positionName", "idCard", "salaryDescription", "baseAmount", "allowance")) {
                    if (row.containsKey(key) && !text(row.get(key)).isEmpty()) member.put(key, row.get(key));
                }
                boolean hasArchiveFields = List.of("dingtalkUserId", "entryDate", "regularDate", "employmentType",
                        "workProvince", "workCity", "emergencyContact", "emergencyPhone", "contractStart",
                        "contractEnd", "accountName", "bankName", "bankAccount", "socialInsurance", "housingFund", "positionName", "idCard", "salaryDescription", "baseAmount", "allowance").stream()
                        .anyMatch(key -> !text(row.get(key)).isEmpty());
                if (hasArchiveFields) {
                    if (!system.hasModuleAction(account.userId(), 341002L, "edit"))
                        throw new ApiException(403, "填写员工档案字段需要员工档案编辑权限");
                    boolean hasBankFields = com.seal.oa.hr.EmployeeProfileFields.SALARY.stream()
                            .anyMatch(key -> !text(row.get(key)).isEmpty());
                    if (hasBankFields && !system.hasModuleAction(account.userId(), 341002L, "salary_manage"))
                        throw new ApiException(403, "填写薪资信息需要薪资及账户维护权限");
                    employees.getObject().validateImportedProfile(row);
                }
                validatePhoneAvailability(phone);
                members.validateInvite(member);
                normalized.add(member);
            } catch (ApiException ex) {
                errors.add("第" + line + "行：" + ex.getMessage());
            }
        }
        if (!errors.isEmpty()) throw new ApiException(400, "导入校验失败，整批未导入。" + String.join("；", errors.subList(0, Math.min(20, errors.size())))
                + (errors.size() > 20 ? "；共" + errors.size() + "处错误" : ""));
        return normalized;
    }

    public List<Map<String, Object>> preview(long moduleId, Map<String, Object> payload, String operator) {
        requireImportOperator(moduleId,operator);
        if (!(payload.get("rows") instanceof List<?> rows) || rows.isEmpty() || rows.size() > 200)
            throw new ApiException(400, "每次导入1至200名成员");
        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> phones = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> source = rows.get(i) instanceof Map<?, ?> raw
                    ? stringMap(raw)
                    : new LinkedHashMap<>();
            int line = rowNumber(source, i + 2);
            source.put("rowNumber", line);
            String phone = text(source.get("phonenumber"));
            String error = text(source.get("importError"));
            if (!error.isEmpty()) {
                // Keep parser-level row errors visible until the row is removed.
            } else if (!phone.isEmpty() && !phones.add(phone)) {
                error = "文件中手机号重复：" + phone;
            } else {
                try {
                    var normalized = prepare(moduleId, Map.of("rows", List.of(source)), operator, false).get(0);
                    source.putAll(normalized);
                } catch (ApiException ex) {
                    error = ex.getMessage();
                }
            }
            source.put("importError", error);
            result.add(source);
        }
        return result;
    }

    @Transactional
    public int execute(long moduleId, Map<String, Object> payload, String operator, boolean savedRequest) {
        var rows = prepare(moduleId, payload, operator, savedRequest);
        for (var row : rows) {
            long user = members.invite(row, operator);
            if (user > 0 && List.of("dingtalkUserId", "entryDate", "regularDate", "employmentType",
                    "workProvince", "workCity", "emergencyContact", "emergencyPhone", "contractStart",
                    "contractEnd", "accountName", "bankName", "bankAccount", "socialInsurance", "housingFund", "positionName", "idCard", "salaryDescription", "baseAmount", "allowance").stream()
                    .anyMatch(key -> !text(row.get(key)).isEmpty()))
                employees.getObject().applyImportedProfile(user, row);
        }
        return rows.size();
    }

    private static String text(Object value) { return value == null ? "" : String.valueOf(value).trim(); }

    private static int rowNumber(Map<String, Object> row, int fallback) {
        try { return Math.max(2, Math.min(100000, Integer.parseInt(text(row.get("rowNumber"))))); }
        catch (NumberFormatException ignored) { return fallback; }
    }

    private static Map<String, Object> stringMap(Map<?, ?> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }

    private void validatePhoneAvailability(String phone) {
        var existing = jdbc.queryForList(
                "SELECT user_id,del_flag FROM sys_user WHERE user_name=? OR phonenumber=? ORDER BY user_id",
                phone, phone);
        if (existing.isEmpty()) return;
        String delFlag = text(existing.get(0).get("del_flag"));
        long userId = ((Number) existing.get(0).get("user_id")).longValue();
        String reason = switch (delFlag) {
            case "1" -> "该手机号关联的账号已移除，当前员工列表中不可见";
            case "2" -> "该手机号属于离职成员，可在离职成员列表查看";
            default -> "该手机号已存在，已关联现有成员";
        };
        throw new ApiException(400, reason + "（成员编号 " + userId + "），不能重复邀请");
    }
}
