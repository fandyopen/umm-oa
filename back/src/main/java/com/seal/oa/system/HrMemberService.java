package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import com.seal.oa.hr.HrEmployeeService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;

@Service
public class HrMemberService {

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final ObjectProvider<HrEmployeeService> employees;
    private final ProjectEmployeeRoleService projectRoles;
    private final SystemSettingsService settings;

    public HrMemberService(JdbcTemplate jdbc, PasswordEncoder passwordEncoder, ObjectProvider<HrEmployeeService> employees, ProjectEmployeeRoleService projectRoles, SystemSettingsService settings) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.employees = employees;
        this.projectRoles=projectRoles;
        this.settings=settings;
    }

    public void validateInvite(Map<String, Object> body) {
        String username = username(body);
        if (!StringUtils.hasText(username)) {
            throw new ApiException(400, "手机号不能为空");
        }
        String phoneNumber = string(body.get("phonenumber"));
        Long duplicate = StringUtils.hasText(phoneNumber)
                ? jdbc.queryForObject("""
                        SELECT COUNT(*) FROM sys_user
                        WHERE user_name = ? OR phonenumber = ?
                        """, Long.class, username, phoneNumber)
                : jdbc.queryForObject("""
                        SELECT COUNT(*) FROM sys_user WHERE user_name = ?
                        """, Long.class, username);
        if (duplicate != null && duplicate > 0L) {
            throw new ApiException(400, "该手机号已存在或属于离职成员");
        }
    }

    @Transactional
    public void editInformation(long userId, long tenant, Map<String,Object> body, String operator) {
        if (userId == 1L) throw new ApiException(403,"固定超级管理员不能在成员管理中修改");
        if (!java.util.Set.of("userId","id","nickName","phonenumber","email","sex","remark","departmentIdentity","loginEnabled","expectedLoginEnabled").containsAll(body.keySet()))
            throw new ApiException(400,"这里只能编辑成员信息；所属部门、角色和薪资请使用对应入口");
        var rows=jdbc.queryForList("SELECT u.nick_name,u.phonenumber,u.email,u.sex,u.remark,u.department_identity,u.login_enabled FROM sys_user u WHERE u.user_id=? AND u.tenant_id=? AND u.del_flag IN ('0','2') AND "+MemberIdentity.condition("u")+" FOR UPDATE",userId,tenant);
        if(rows.isEmpty())throw new ApiException(404,"成员不存在或不属于当前企业");
        var old=rows.get(0);
        if (body.containsKey("loginEnabled") && java.util.Set.of("userId","id","loginEnabled","expectedLoginEnabled").containsAll(body.keySet())) {
            int current = ((Number)old.get("login_enabled")).intValue();
            if (!body.containsKey("expectedLoginEnabled") || loginFlag(body.get("expectedLoginEnabled")) != current)
                throw new ApiException(409, "账号登录设置已变化，请刷新后重试");
            jdbc.update("UPDATE sys_user SET login_enabled=?,update_by=?,update_time=CURRENT_TIMESTAMP WHERE user_id=? AND tenant_id=?",
                    loginFlag(body.get("loginEnabled")), operator, userId, tenant);
            return;
        }
        String name=field(body,old,"nickName","nick_name"),phone=field(body,old,"phonenumber","phonenumber"),
                email=field(body,old,"email","email"),sex=field(body,old,"sex","sex"),remark=field(body,old,"remark","remark"),
                identity=field(body,old,"departmentIdentity","department_identity");
        if(name.isEmpty()||name.length()>64)throw new ApiException(400,"姓名必填且不能超过64字");
        if(!phone.matches("\\+?[0-9]{6,20}"))throw new ApiException(400,"手机号码格式错误");
        if(email.length()>128||(!email.isEmpty()&&!email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")))throw new ApiException(400,"邮箱格式错误");
        if(!java.util.Set.of("0","1","2").contains(sex))throw new ApiException(400,"性别须为男、女或未知");
        if(remark.length()>500)throw new ApiException(400,"备注不能超过500字");
        if(identity.length()>64)throw new ApiException(400,"部门身份不能超过64字");
        int loginEnabled=((Number)old.get("login_enabled")).intValue();
        if(body.containsKey("loginEnabled")) {
            if(!body.containsKey("expectedLoginEnabled")||loginFlag(body.get("expectedLoginEnabled"))!=loginEnabled)
                throw new ApiException(409,"账号登录设置已变化，请刷新后重试");
            loginEnabled=loginFlag(body.get("loginEnabled"));
        } else if(body.containsKey("expectedLoginEnabled"))throw new ApiException(400,"请明确选择账号登录设置");
        if(!phone.equals(string(old.get("phonenumber")))&&jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE user_id<>? AND (phonenumber=? OR user_name=?)",Integer.class,userId,phone,phone)>0)
            throw new ApiException(400,"该手机号已被其他成员使用");
        jdbc.update("UPDATE sys_user SET nick_name=?,phonenumber=?,email=?,sex=?,remark=?,department_identity=?,login_enabled=?,update_by=?,update_time=CURRENT_TIMESTAMP WHERE user_id=? AND tenant_id=?",
                name,phone,email,sex,remark,identity,loginEnabled,operator,userId,tenant);
    }

    private int loginFlag(Object value) {
        if(value instanceof Boolean enabled)return enabled?1:0;
        String flag=string(value);
        if(!java.util.Set.of("0","1").contains(flag))throw new ApiException(400,"账号登录只能选择开启或关闭");
        return Integer.parseInt(flag);
    }

    private String field(Map<String,Object> body,Map<String,Object> old,String key,String column) {
        return string(body.containsKey(key)?body.get(key):old.get(column)).trim();
    }

    @Transactional
    public long invite(Map<String, Object> body, String operator) {
        validateInvite(body);
        String username = username(body);
        boolean companyDirect = Boolean.TRUE.equals(body.get("companyDirect"))
                || "true".equalsIgnoreCase(string(body.get("companyDirect")));
        Object departmentId = companyDirect ? null : longValue(body.get("deptId"), 101L);
        String passwordHash = StringUtils.hasText(string(body.get("password")))
                ? passwordEncoder.encode(string(body.get("password")))
                : settings.initialPasswordHash();
        jdbc.update("""
                INSERT INTO sys_user (
                    tenant_id, dept_id, user_name, nick_name, password, email, phonenumber,
                    sex, avatar, status, create_by, remark
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                longValue(body.get("tenantId_"), 1L),
                departmentId,
                username,
                defaultString(body.get("nickName"), username),
                passwordHash,
                defaultString(body.get("email"), ""),
                defaultString(body.get("phonenumber"), username),
                defaultString(body.get("sex"), "0"),
                defaultString(body.get("avatar"), ""),
                defaultString(body.get("status"), "0"),
                operator,
                defaultString(body.get("remark"), ""));
        Long id = jdbc.queryForObject(
                "SELECT user_id FROM sys_user WHERE user_name = ?",
                Long.class,
                username
        );
        if (body.get("roleIds") instanceof List<?> roles && !roles.isEmpty())
            throw new ApiException(400, "请在邀请完成后通过分配成员角色设置角色");
        if(id!=null) projectRoles.grantIfUnassigned(id);
        bind(body, "postIds", id, "sys_user_post", "user_id", "post_id");
        if (id != null) employees.getObject().memberCreated(id);
        return id == null ? 0L : id;
    }

    public void validateTransfer(long deptId, List<Long> userIds) {
        validateTransfer(deptId, userIds, false);
    }

    public void validateTransfer(long deptId, List<Long> userIds, boolean companyDirect) {
        if (userIds.isEmpty()) {
            throw new ApiException(400, "请选择需要调整部门的成员");
        }
        if (companyDirect) {
            if (deptId != 0L) throw new ApiException(400, "公司直属成员不能同时指定部门");
            return;
        }
        if (deptId <= 0L) {
            throw new ApiException(400, "请选择目标部门或公司直属成员");
        }
        Long deptCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM sys_dept WHERE dept_id = ? AND status = '0'
                """, Long.class, deptId);
        if (deptCount == null || deptCount == 0L) {
            throw new ApiException(404, "目标部门不存在");
        }
    }

    @Transactional
    public int transfer(long deptId, List<Long> userIds) {
        return transfer(deptId, userIds, false);
    }

    @Transactional
    public int transfer(long deptId, List<Long> userIds, boolean companyDirect) {
        validateTransfer(deptId, userIds, companyDirect);
        int count = 0;
        for (Long userId : userIds) {
            employees.getObject().memberChanged(userId, "transfer",
                    companyDirect ? Map.of("companyDirect", true) : Map.of("deptId", deptId),
                    companyDirect ? "成员管理调整为公司直属成员" : "成员管理调整部门");
            count++;
        }
        return count;
    }

    public void validateDismiss(List<Long> userIds) {
        if (userIds.isEmpty()) {
            throw new ApiException(400, "请选择需要转为离职的成员");
        }
        if (userIds.contains(1L)) {
            throw new ApiException(403, "固定超级管理员不能转为离职");
        }
    }

    @Transactional
    public int dismiss(List<Long> userIds) {
        validateDismiss(userIds);
        int count = 0;
        for (Long userId : userIds) {
            employees.getObject().memberChanged(userId, "dismiss", Map.of(), "成员管理办理离职");
            count++;
        }
        return count;
    }

    @Transactional
    public void deleteMembers(List<Long> userIds) {
        if (userIds.isEmpty() || userIds.stream().anyMatch(id -> id == null || id <= 0L)) {
            throw new ApiException(400, "请选择需要删除的员工");
        }
        List<Long> uniqueIds = userIds.stream().distinct().toList();
        if (uniqueIds.contains(1L)) {
            throw new ApiException(403, "固定超级管理员不能被删除");
        }
        // Validate the complete batch before changing any employee or relationships.
        for (Long userId : uniqueIds) {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_user WHERE user_id = ? AND del_flag IN ('0', '2')",
                    Integer.class, userId);
            if (count == null || count == 0) {
                throw new ApiException(404, "员工不存在或已被删除");
            }
        }
        for (Long userId : uniqueIds) {
            employees.getObject().memberRemoved(userId);
            jdbc.update("""
                    UPDATE sys_dept SET leader = '', update_time = CURRENT_TIMESTAMP
                    WHERE dept_id IN (SELECT dept_id FROM sys_dept_principal WHERE user_id = ?)
                    """, userId);
            jdbc.update("DELETE FROM sys_dept_principal WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM sys_user_role WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM sys_user_post WHERE user_id = ?", userId);
            // '2' is reserved for departed staff; '1' removes the account from both lists.
            // Preserve the user row so historical business ownership remains traceable.
            jdbc.update("""
                    UPDATE sys_user SET del_flag = '1', status = '1', update_time = CURRENT_TIMESTAMP
                    WHERE user_id = ?
                    """, userId);
        }
    }

    private void bind(
            Map<String, Object> body,
            String sourceKey,
            Long userId,
            String table,
            String userColumn,
            String valueColumn
    ) {
        Object raw = body.get(sourceKey);
        if (!(raw instanceof List<?> values)) {
            return;
        }
        for (Object value : values) {
            long id = longValue(value, 0L);
            if (id > 0L) {
                if ("sys_user_role".equals(table) && id == 1L) {
                    throw new ApiException(403, "超级管理员角色不能分配给新账号");
                }
                jdbc.update(
                        "INSERT INTO " + table + " (" + userColumn + ", " + valueColumn + ") VALUES (?, ?)",
                        userId,
                        id
                );
            }
        }
    }

    private String username(Map<String, Object> body) {
        return StringUtils.hasText(string(body.get("userName")))
                ? string(body.get("userName"))
                : string(body.get("phonenumber"));
    }

    private String string(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private String defaultString(Object value, String defaultValue) {
        String text = string(value);
        return text.isEmpty() ? defaultValue : text;
    }

    private long longValue(Object value, long defaultValue) {
        try {
            return value instanceof Number number
                    ? number.longValue()
                    : Long.parseLong(String.valueOf(value));
        } catch (Exception ignored) {
            return defaultValue;
        }
    }
}
