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

    public HrMemberService(JdbcTemplate jdbc, PasswordEncoder passwordEncoder, ObjectProvider<HrEmployeeService> employees, ProjectEmployeeRoleService projectRoles) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.employees = employees;
        this.projectRoles=projectRoles;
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
    public long invite(Map<String, Object> body, String operator) {
        validateInvite(body);
        String username = username(body);
        boolean companyDirect = Boolean.TRUE.equals(body.get("companyDirect"))
                || "true".equalsIgnoreCase(string(body.get("companyDirect")));
        Object departmentId = companyDirect ? null : longValue(body.get("deptId"), 101L);
        String rawPassword = StringUtils.hasText(string(body.get("password")))
                ? string(body.get("password"))
                : "admin123123";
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
                passwordEncoder.encode(rawPassword),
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
        bind(body, "roleIds", id, "sys_user_role", "user_id", "role_id");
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
