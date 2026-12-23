package com.seal.oa.system;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.ApiResult;
import com.seal.oa.common.JdbcGeneratedKeys;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.web.RequiresModuleAction;
import com.seal.oa.web.RequiresAnyModuleAction;
import com.seal.oa.web.ModuleActionRequirement;
import com.seal.oa.system.SystemService.UserAccount;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@RestController
public class SystemController {

    private static final long SUPER_ADMIN_USER_ID = 1L;
    private static final long SUPER_ADMIN_ROLE_ID = 1L;

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final SystemService systemService;
    private final DataScopeService dataScopeService;
    private final HrMemberService hrMemberService;

    public SystemController(
            JdbcTemplate jdbc,
            PasswordEncoder passwordEncoder,
            SystemService systemService,
            DataScopeService dataScopeService,
            HrMemberService hrMemberService
    ) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.systemService = systemService;
        this.dataScopeService = dataScopeService;
        this.hrMemberService = hrMemberService;
    }

    @GetMapping("/system/user/list")
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340782L, action = "access"),
            @ModuleActionRequirement(moduleId = 341001L, action = "access")
    })
    @com.seal.oa.workflow.PendingWorkflowView({"member"}) public Map<String, Object> users(@RequestParam Map<String, String> query) {
        String where = "WHERE u.del_flag = '0' AND " + MemberIdentity.condition("u");
        List<Object> arguments = new ArrayList<>();
        if (StringUtils.hasText(query.get("userName"))) {
            where += " AND u.user_name LIKE ?";
            arguments.add("%" + query.get("userName") + "%");
        }
        if (StringUtils.hasText(query.get("nickName"))) {
            where += " AND u.nick_name LIKE ?";
            arguments.add("%" + query.get("nickName") + "%");
        }
        if (StringUtils.hasText(query.get("phonenumber"))) {
            where += " AND u.phonenumber LIKE ?";
            arguments.add("%" + query.get("phonenumber") + "%");
        }
        if (StringUtils.hasText(query.get("keyword"))) {
            String keyword = "%" + query.get("keyword").trim() + "%";
            where += " AND (u.nick_name LIKE ? OR u.phonenumber LIKE ? OR u.user_name LIKE ? OR EXISTS (SELECT 1 FROM oa_hr_employee he WHERE he.user_id=u.user_id AND he.employee_no LIKE ?))";
            arguments.add(keyword); arguments.add(keyword); arguments.add(keyword); arguments.add(keyword);
        }
        if (StringUtils.hasText(query.get("deptId"))) {
            where += " AND u.dept_id = ?";
            arguments.add(Long.parseLong(query.get("deptId")));
        }
        if ("true".equalsIgnoreCase(query.get("companyDirect")) || "1".equals(query.get("companyDirect"))) {
            where += " AND u.dept_id IS NULL";
        }
        if (StringUtils.hasText(query.get("status"))) {
            where += " AND u.status = ?";
            arguments.add(query.get("status"));
        }
        if (StringUtils.hasText(query.get("postId"))) {
            where += " AND EXISTS (SELECT 1 FROM sys_user_post up WHERE up.user_id = u.user_id AND up.post_id = ?)";
            arguments.add(Long.parseLong(query.get("postId")));
        }
        if (StringUtils.hasText(query.get("beginTime"))) {
            where += " AND u.create_time >= ?";
            arguments.add(parseDateBoundary(query.get("beginTime"), false));
        }
        if (StringUtils.hasText(query.get("endTime"))) {
            where += " AND u.create_time < ?";
            arguments.add(parseDateBoundary(query.get("endTime"), true));
        }
        where += dataScopeService.memberFilter(AuthContext.userId(), arguments);
        where += dataScopeService.memberQueryFilter(query, arguments);

        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM sys_user u " + where, Long.class, arguments.toArray());
        int pageNum = Math.max(parseInt(query.get("pageNum"), 1), 1);
        int pageSize = Math.min(Math.max(parseInt(query.get("pageSize"), 10), 1), 200);
        List<Object> pageArguments = new ArrayList<>(arguments);
        pageArguments.add(pageSize);
        pageArguments.add((pageNum - 1) * pageSize);

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT u.user_id, u.tenant_id, u.dept_id, u.user_name, u.nick_name,
                       u.email, u.phonenumber, u.sex, u.avatar, u.status, u.del_flag,
                       u.is_admin, u.is_owner, u.login_ip, u.login_date,
                       u.create_by, u.create_time, u.remark,
                       d.dept_name, d.dept_type AS workforce_type, e.employee_no,
                       CASE WHEN EXISTS (
                           SELECT 1 FROM sys_dept_principal dp
                           WHERE dp.dept_id = u.dept_id AND dp.user_id = u.user_id
                       ) THEN 1 ELSE 0 END AS dept_principal
                FROM sys_user u
                LEFT JOIN sys_dept d ON d.dept_id = u.dept_id
                LEFT JOIN oa_hr_employee e ON e.user_id = u.user_id
                %s
                ORDER BY u.create_time DESC, u.user_id DESC
                LIMIT ? OFFSET ?
                """.formatted(where), pageArguments.toArray());

        List<Map<String, Object>> result = JdbcMaps.camelCase(rows);
        result.forEach(row -> {
            row.put("createTime", formattedTime(row.get("createTime")));
            row.put("tenantId_", row.get("tenantId"));
            row.put("roles", roles(((Number) row.get("userId")).longValue()));
            Map<String, Object> dept = new LinkedHashMap<>();
            dept.put("deptId", row.get("deptId"));
            dept.put("deptName", row.get("deptId") == null ? "公司直属" : row.get("deptName"));
            row.put("dept", dept);
            if (row.get("deptId") == null) {
                row.put("deptName", "公司直属");
            }
        });
        return ApiResult.page(result, total == null ? 0 : total);
    }

    @GetMapping("/system/user/list/queryAll")
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340782L, action = "access"),
            @ModuleActionRequirement(moduleId = 341001L, action = "access")
    })
    public Map<String, Object> usersAll() {
        List<Object> args=new ArrayList<>();
        String filter=dataScopeService.memberFilter(AuthContext.userId(),args);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT user_id, tenant_id, dept_id, user_name, nick_name, phonenumber, status
                FROM sys_user u WHERE del_flag = '0' AND %s %s ORDER BY user_id
                """.formatted(MemberIdentity.condition("u"),filter),args.toArray());
        List<Map<String, Object>> result = JdbcMaps.camelCase(rows);
        return ApiResult.page(result, result.size());
    }

    @GetMapping("/system/user/dismiss_list")
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340782L, action = "access"),
            @ModuleActionRequirement(moduleId = 341001L, action = "access")
    })
    public Map<String, Object> dismissedUsers(@RequestParam Map<String, String> query) {
        String where = "WHERE u.del_flag = '2' AND " + MemberIdentity.condition("u");
        List<Object> arguments = new ArrayList<>();
        if (StringUtils.hasText(query.get("userName"))) {
            where += " AND u.user_name LIKE ?";
            arguments.add("%" + query.get("userName") + "%");
        }
        if (StringUtils.hasText(query.get("nickName"))) {
            where += " AND u.nick_name LIKE ?";
            arguments.add("%" + query.get("nickName") + "%");
        }
        if (StringUtils.hasText(query.get("phonenumber"))) {
            where += " AND u.phonenumber LIKE ?";
            arguments.add("%" + query.get("phonenumber") + "%");
        }
        if (StringUtils.hasText(query.get("keyword"))) {
            String keyword = "%" + query.get("keyword").trim() + "%";
            where += " AND (u.nick_name LIKE ? OR u.phonenumber LIKE ? OR u.user_name LIKE ? OR EXISTS (SELECT 1 FROM oa_hr_employee he WHERE he.user_id=u.user_id AND he.employee_no LIKE ?))";
            arguments.add(keyword); arguments.add(keyword); arguments.add(keyword); arguments.add(keyword);
        }
        if (StringUtils.hasText(query.get("deptId"))) {
            where += " AND u.dept_id = ?";
            arguments.add(Long.parseLong(query.get("deptId")));
        }
        if (StringUtils.hasText(query.get("beginTime"))) {
            where += " AND u.create_time >= ?";
            arguments.add(parseDateBoundary(query.get("beginTime"), false));
        }
        if (StringUtils.hasText(query.get("endTime"))) {
            where += " AND u.create_time < ?";
            arguments.add(parseDateBoundary(query.get("endTime"), true));
        }
        where += dataScopeService.memberFilter(AuthContext.userId(), arguments);
        where += dataScopeService.memberQueryFilter(query, arguments);
        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_user u " + where,
                Long.class,
                arguments.toArray()
        );
        int pageSize = Math.min(Math.max(parseInt(query.get("pageSize"), 10), 1), 200);
        int pageNum = Math.max(parseInt(query.get("pageNum"), 1), 1);
        List<Object> pageArguments = new ArrayList<>(arguments);
        pageArguments.add(pageSize);
        pageArguments.add((pageNum - 1) * pageSize);
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT u.user_id, u.tenant_id, u.dept_id, u.user_name, u.nick_name,
                        u.email, u.phonenumber, u.status, u.create_time, d.dept_name, d.dept_type AS workforce_type, e.employee_no,
                        CASE WHEN EXISTS (
                            SELECT 1 FROM sys_dept_principal dp
                            WHERE dp.dept_id = u.dept_id AND dp.user_id = u.user_id
                        ) THEN 1 ELSE 0 END AS dept_principal
                FROM sys_user u LEFT JOIN sys_dept d ON d.dept_id = u.dept_id
                LEFT JOIN oa_hr_employee e ON e.user_id = u.user_id
                %s ORDER BY u.create_time DESC, u.user_id DESC LIMIT ? OFFSET ?
                """.formatted(where), pageArguments.toArray()));
        rows.forEach(row -> {
            row.put("tenantId_", row.get("tenantId"));
            row.put("createTime", formattedTime(row.get("createTime")));
            row.put("roles", roles(longValue(row.get("userId"), 0L)));
            row.put("dept", Map.of(
                    "deptId", row.getOrDefault("deptId", 0L),
                    "deptName", row.getOrDefault("deptName", "")
            ));
        });
        return ApiResult.page(rows, total == null ? 0 : total);
    }

    @GetMapping("/system/user/dismiss")
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340782L, action = "dismiss"),
            @ModuleActionRequirement(moduleId = 341001L, action = "dismiss")
    })
    public Map<String, Object> dismissUsers(@RequestParam Map<String, String> query) {
        hrMemberService.dismiss(ids(
                Map.of("userIds", query.getOrDefault("userIds", "")),
                "userIds"
        ));
        return ApiResult.ok();
    }

    @GetMapping("/system/user/getByUsername")
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340782L, action = "access"),
            @ModuleActionRequirement(moduleId = 341001L, action = "access")
    })
    public Map<String, Object> userByUsername(@RequestParam String userName) {
        UserAccount user = systemService.findLoginUser(userName)
                .orElseThrow(() -> new ApiException(404, "用户不存在"));
        Map<String, Object> result = ApiResult.ok(systemService.userDetails(user));
        return result;
    }

    @GetMapping("/system/user/{userId}")
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340782L, action = "access"),
            @ModuleActionRequirement(moduleId = 341001L, action = "access")
    })
    public Map<String, Object> user(@PathVariable Long userId) {
        requireMemberScope(userId);
        UserAccount user = systemService.findById(userId)
                .orElseThrow(() -> new ApiException(404, "用户不存在"));
        Map<String, Object> details = systemService.userDetails(user);
        details.put("roleIds", jdbc.queryForList(
                "SELECT role_id FROM sys_user_role WHERE user_id = ?", Long.class, userId));
        details.put("postIds", jdbc.queryForList(
                "SELECT post_id FROM sys_user_post WHERE user_id = ?", Long.class, userId));
        return ApiResult.ok(details);
    }

    @PostMapping({"/system/user", "/system/user/add"})
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340782L, action = "invite"),
            @ModuleActionRequirement(moduleId = 341001L, action = "invite")
    })
    public Map<String, Object> createUser(@RequestBody Map<String, Object> body) {
        return ApiResult.ok(hrMemberService.invite(body, AuthContext.username()));
    }

    @PutMapping({"/system/user", "/system/user/edit"})
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340782L, action = "transfer"),
            @ModuleActionRequirement(moduleId = 341001L, action = "transfer")
    })
    public Map<String, Object> updateUser(@RequestBody Map<String, Object> body) {
        Long userId = longValue(body.get("userId"), longValue(body.get("id"), 0L));
        if (userId == 0L) {
            throw new ApiException(400, "userId 不能为空");
        }
        if (userId == SUPER_ADMIN_USER_ID) {
            throw new ApiException(403, "固定超级管理员不能在成员管理中修改");
        }
        requireMemberScope(userId);
        if (ids(body, "roleIds").contains(SUPER_ADMIN_ROLE_ID)) {
            throw new ApiException(403, "超级管理员角色不能分配给其他账号");
        }
        boolean companyDirect = Boolean.TRUE.equals(body.get("companyDirect"))
                || "true".equalsIgnoreCase(String.valueOf(body.get("companyDirect")));
        Object departmentId = companyDirect
                ? null
                : body.get("deptId") != null && StringUtils.hasText(String.valueOf(body.get("deptId")))
                        ? longValue(body.get("deptId"), 101L)
                        : jdbc.queryForObject("SELECT dept_id FROM sys_user WHERE user_id = ?", Long.class, userId);
        jdbc.update("""
                UPDATE sys_user SET dept_id = ?, nick_name = ?, email = ?, phonenumber = ?,
                    sex = ?, status = ?, remark = ?, update_by = ?, update_time = ?
                WHERE user_id = ?
                """,
                departmentId,
                defaultString(body.get("nickName"), ""),
                defaultString(body.get("email"), ""),
                defaultString(body.get("phonenumber"), ""),
                defaultString(body.get("sex"), "0"),
                defaultString(body.get("status"), "0"),
                defaultString(body.get("remark"), ""),
                AuthContext.username(),
                Timestamp.valueOf(LocalDateTime.now()),
                userId
        );
        jdbc.update("DELETE FROM sys_user_role WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM sys_user_post WHERE user_id = ?", userId);
        bind(body, "roleIds", userId, "sys_user_role", "user_id", "role_id");
        bind(body, "postIds", userId, "sys_user_post", "user_id", "post_id");
        return ApiResult.ok();
    }

    @PutMapping("/system/user/resetPwd")
    @RequiresModuleAction(moduleId = 340782L, action = "manage")
    public Map<String, Object> resetPassword(@RequestBody Map<String, Object> body) {
        jdbc.update("UPDATE sys_user SET password = ?, update_time = ? WHERE user_id = ?",
                passwordEncoder.encode(defaultString(body.get("password"), "admin123123")),
                Timestamp.valueOf(LocalDateTime.now()),
                longValue(body.get("userId"), 0L));
        return ApiResult.ok();
    }

    @PutMapping("/system/user/changeStatus")
    @RequiresModuleAction(moduleId = 340782L, action = "manage")
    public Map<String, Object> changeUserStatus(@RequestBody Map<String, Object> body) {
        if (longValue(body.get("userId"), 0L) == SUPER_ADMIN_USER_ID) {
            throw new ApiException(403, "固定超级管理员不能被停用");
        }
        jdbc.update("UPDATE sys_user SET status = ? WHERE user_id = ?",
                defaultString(body.get("status"), "0"),
                longValue(body.get("userId"), 0L));
        return ApiResult.ok();
    }

    @DeleteMapping("/system/user/{userIds}")
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340782L, action = "access"),
            @ModuleActionRequirement(moduleId = 341001L, action = "access")
    })
    public Map<String, Object> deleteUsers(@PathVariable String userIds) {
        if (!systemService.isUnrestricted(AuthContext.userId())) {
            throw new ApiException(403, "只有超级管理员可以删除员工");
        }
        List<Long> employeeIds;
        try {
            employeeIds = java.util.Arrays.stream(userIds.split(",", -1))
                    .map(String::trim)
                    .map(Long::valueOf)
                    .toList();
        } catch (NumberFormatException exception) {
            throw new ApiException(400, "员工编号格式不正确");
        }
        hrMemberService.deleteMembers(employeeIds);
        return ApiResult.ok();
    }

    @GetMapping({"/system/dept/list", "/system/dept/allTree", "/system/dept/admin/tree", "/system/dept/treeselect"})
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340782L, action = "access"),
            @ModuleActionRequirement(moduleId = 341001L, action = "access")
    })
    public Map<String, Object> departments() {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT dept_id, tenant_id, parent_id, ancestors, dept_name, dept_type, order_num,
                       leader, phone, email, status
                FROM sys_dept WHERE del_flag = '0' ORDER BY parent_id, order_num
                """));
        return ApiResult.ok(buildDeptTree(rows));
    }

    @GetMapping("/system/dept/list/page")
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340782L, action = "access"),
            @ModuleActionRequirement(moduleId = 341001L, action = "access")
    })
    public Map<String, Object> departmentPage(@RequestParam Map<String, String> query) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT dept_id, tenant_id, parent_id, ancestors, dept_name, dept_type, order_num,
                       leader, phone, email, status, create_time
                FROM sys_dept WHERE del_flag = '0' ORDER BY parent_id, order_num
                """));
        rows.forEach(row -> {
            row.put("createTime", formattedTime(row.get("createTime")));
        });
        return ApiResult.page(rows, rows.size());
    }

    @GetMapping("/system/dept/{deptId}")
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340782L, action = "access"),
            @ModuleActionRequirement(moduleId = 341001L, action = "access")
    })
    public Map<String, Object> department(@PathVariable Long deptId) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT dept_id, tenant_id, parent_id, ancestors, dept_name, dept_type, order_num,
                       leader, phone, email, status
                FROM sys_dept WHERE dept_id = ?
                """, deptId));
        return ApiResult.ok(rows.isEmpty() ? null : rows.get(0));
    }

    @PostMapping("/system/dept")
    @RequiresModuleAction(moduleId = 340782L, action = "manage")
    public Map<String, Object> createDepartment(@RequestBody Map<String, Object> body) {
        long parentId = longValue(body.get("parentId"), 322L);
        List<Map<String, Object>> parents = jdbc.queryForList(
                "SELECT ancestors,dept_type FROM sys_dept WHERE dept_id = ? AND del_flag = '0'",
                parentId
        );
        if (parents.isEmpty()) throw new ApiException(400, "上级部门不存在或已删除");
        String parentAncestors = String.valueOf(parents.get(0).get("ancestors"));
        String departmentType = parentId == 322L
                ? departmentType(body.get("deptType"))
                : departmentType(parents.get(0).get("dept_type"));
        String ancestors = parentId == 0L ? "0" : parentAncestors + "," + parentId;
        Long nextOrder = jdbc.queryForObject(
                "SELECT COALESCE(MAX(order_num), -1) + 1 FROM sys_dept WHERE parent_id = ? AND del_flag = '0'",
                Long.class,
                parentId
        );
        Long id = JdbcGeneratedKeys.insert(jdbc, """
                INSERT INTO sys_dept (tenant_id, parent_id, ancestors, dept_name, dept_type, order_num, leader, phone, email, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                "dept_id",
                "部门创建失败：未返回部门编号",
                longValue(body.get("tenantId"), 1L),
                parentId,
                ancestors,
                defaultString(body.get("deptName"), "未命名部门"),
                departmentType,
                longValue(body.get("orderNum"), nextOrder == null ? 0L : nextOrder),
                defaultString(body.get("leader"), ""),
                defaultString(body.get("phone"), ""),
                defaultString(body.get("email"), ""),
                defaultString(body.get("status"), "0")
        );
        return ApiResult.ok(id);
    }

    @PutMapping("/system/dept")
    @RequiresModuleAction(moduleId = 340782L, action = "manage")
    public Map<String, Object> updateDepartment(@RequestBody Map<String, Object> body) {
        long deptId = longValue(body.get("deptId"), longValue(body.get("id"), 0L));
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT * FROM sys_dept WHERE dept_id = ? AND del_flag = '0'",
                deptId
        ));
        if (rows.isEmpty()) {
            throw new ApiException(404, "Department not found");
        }
        Map<String, Object> existing = rows.get(0);
        long parentId = body.containsKey("parentId")
                ? longValue(body.get("parentId"), longValue(existing.get("parentId"), 322L))
                : longValue(existing.get("parentId"), 322L);
        String ancestors = defaultString(existing.get("ancestors"), "0");
        List<Map<String, Object>> parents = jdbc.queryForList(
                "SELECT ancestors,dept_type FROM sys_dept WHERE dept_id = ? AND del_flag = '0'",
                parentId
        );
        if (parents.isEmpty()) throw new ApiException(400, "上级部门不存在或已删除");
        String departmentType = parentId == 322L
                ? departmentType(body.getOrDefault("deptType", existing.get("deptType")))
                : departmentType(parents.get(0).get("dept_type"));
        if (parentId != longValue(existing.get("parentId"), 0L)) {
            String parentAncestors = String.valueOf(parents.get(0).get("ancestors"));
            ancestors = parentAncestors + "," + parentId;
        }
        jdbc.update("""
                UPDATE sys_dept SET parent_id = ?, ancestors = ?, dept_name = ?, dept_type = ?, order_num = ?, leader = ?,
                    phone = ?, email = ?, status = ?, update_time = ?
                WHERE dept_id = ?
                """,
                parentId,
                ancestors,
                body.containsKey("deptName")
                        ? defaultString(body.get("deptName"), defaultString(existing.get("deptName"), ""))
                        : defaultString(existing.get("deptName"), ""),
                departmentType,
                body.containsKey("orderNum")
                        ? longValue(body.get("orderNum"), longValue(existing.get("orderNum"), 0L))
                        : longValue(existing.get("orderNum"), 0L),
                body.containsKey("leader")
                        ? defaultString(body.get("leader"), defaultString(existing.get("leader"), ""))
                        : defaultString(existing.get("leader"), ""),
                body.containsKey("phone")
                        ? defaultString(body.get("phone"), defaultString(existing.get("phone"), ""))
                        : defaultString(existing.get("phone"), ""),
                body.containsKey("email")
                        ? defaultString(body.get("email"), defaultString(existing.get("email"), ""))
                        : defaultString(existing.get("email"), ""),
                body.containsKey("status")
                        ? defaultString(body.get("status"), defaultString(existing.get("status"), "0"))
                        : defaultString(existing.get("status"), "0"),
                Timestamp.valueOf(LocalDateTime.now()),
                deptId
        );
        return ApiResult.ok();
    }

    @DeleteMapping("/system/dept/{deptId}")
    @RequiresModuleAction(moduleId = 340782L, action = "manage")
    public Map<String, Object> deleteDepartment(@PathVariable Long deptId) {
        jdbc.update("UPDATE sys_dept SET del_flag = '2' WHERE dept_id = ?", deptId);
        return ApiResult.ok();
    }

    @GetMapping("/system/dept/addUser")
    @RequiresAnyModuleAction({
            @ModuleActionRequirement(moduleId = 340782L, action = "transfer"),
            @ModuleActionRequirement(moduleId = 341001L, action = "transfer")
    })
    public Map<String, Object> assignDepartmentUser(@RequestParam Map<String, String> query) {
        long deptId = longValue(query.get("deptId"), 0L);
        hrMemberService.transfer(
                deptId,
                ids(
                        Map.of("userIds", query.getOrDefault(
                                "userIds",
                                query.getOrDefault("userId", "")
                        )),
                        "userIds"
                )
        );
        return ApiResult.ok();
    }

    @PutMapping("/system/dept/{deptId}/principal")
    @RequiresModuleAction(moduleId = 340782L, action = "manage")
    @Transactional
    public Map<String, Object> assignDepartmentPrincipal(
            @PathVariable Long deptId,
            @RequestBody Map<String, Object> body
    ) {
        lockDepartment(deptId);
        long userId = longValue(body.get("userId"), 0L);
        List<String> userNames = jdbc.queryForList("""
                SELECT user_name
                FROM sys_user u
                WHERE user_id = ? AND dept_id = ? AND del_flag = '0' AND status = '0' AND %s
                """.formatted(MemberIdentity.condition("u")), String.class, userId, deptId);
        if (userNames.isEmpty()) {
            throw new ApiException(400, "只能将当前部门的在职成员设为部门主管");
        }
        jdbc.update("DELETE FROM sys_dept_principal WHERE dept_id = ?", deptId);
        jdbc.update("INSERT INTO sys_dept_principal (dept_id, user_id) VALUES (?, ?)", deptId, userId);
        jdbc.update("UPDATE sys_dept SET leader = ?, update_time = ? WHERE dept_id = ?",
                userNames.get(0), Timestamp.valueOf(LocalDateTime.now()), deptId);
        return ApiResult.ok(Map.of("deptId", deptId, "userId", userId, "deptPrincipal", 1));
    }

    @DeleteMapping("/system/dept/{deptId}/principal")
    @RequiresModuleAction(moduleId = 340782L, action = "manage")
    @Transactional
    public Map<String, Object> clearDepartmentPrincipal(
            @PathVariable Long deptId,
            @RequestParam Long userId
    ) {
        lockDepartment(deptId);
        int removed = jdbc.update("DELETE FROM sys_dept_principal WHERE dept_id = ? AND user_id = ?", deptId, userId);
        if (removed == 0) {
            throw new ApiException(409, "部门主管已变更，请刷新后重试");
        }
        jdbc.update("UPDATE sys_dept SET leader = '', update_time = ? WHERE dept_id = ?",
                Timestamp.valueOf(LocalDateTime.now()), deptId);
        return ApiResult.ok(Map.of("deptId", deptId, "userId", userId, "deptPrincipal", 0));
    }

    private void lockDepartment(Long deptId) {
        List<Long> departments = jdbc.queryForList("""
                SELECT dept_id FROM sys_dept
                WHERE dept_id = ? AND del_flag = '0' AND status = '0' FOR UPDATE
                """, Long.class, deptId);
        if (departments.isEmpty()) {
            throw new ApiException(404, "部门不存在或已停用");
        }
    }

    @GetMapping("/system/dept/sort")
    @RequiresModuleAction(moduleId = 340782L, action = "manage")
    public Map<String, Object> sortDepartments(@RequestParam Map<String, String> query) {
        long dragId = longValue(query.get("target"), 0L);
        long beforeId = longValue(query.get("before"), 0L);
        if (dragId <= 0L) {
            throw new ApiException(400, "target department is required");
        }
        if (beforeId > 0L && beforeId != dragId) {
            List<Map<String, Object>> beforeRows = jdbc.queryForList(
                    "SELECT parent_id, order_num FROM sys_dept WHERE dept_id = ? AND del_flag = '0'",
                    beforeId
            );
            if (!beforeRows.isEmpty()) {
                long parentId = longValue(beforeRows.get(0).get("parent_id"), 322L);
                long orderNum = longValue(beforeRows.get(0).get("order_num"), 0L);
                List<Map<String, Object>> parents = jdbc.queryForList(
                        "SELECT ancestors FROM sys_dept WHERE dept_id = ? AND del_flag = '0'",
                        parentId
                );
                String parentAncestors = parents.isEmpty()
                        ? "0"
                        : String.valueOf(parents.get(0).get("ancestors"));
                jdbc.update("""
                        UPDATE sys_dept SET parent_id = ?, ancestors = ?, order_num = ?, update_time = ?
                        WHERE dept_id = ?
                        """,
                        parentId,
                        parentId == 0L ? "0" : parentAncestors + "," + parentId,
                        orderNum,
                        Timestamp.valueOf(LocalDateTime.now()),
                        dragId
                );
            }
        }
        return ApiResult.ok();
    }

    @GetMapping("/system/role/list")
    @RequiresModuleAction(moduleId = 340597L, action = "access")
    public Map<String, Object> roles(@RequestParam Map<String, String> query) {
        return roles(query, false);
    }

    private Map<String, Object> roles(Map<String, String> query, boolean excludeSuperAdmin) {
        String where = "WHERE del_flag = '0'";
        if (excludeSuperAdmin) {
            where += " AND role_key <> 'admin'";
        }
        List<Object> args = new ArrayList<>();
        if (StringUtils.hasText(query.get("roleName"))) {
            where += " AND role_name LIKE ?";
            args.add("%" + query.get("roleName") + "%");
        }
        if (StringUtils.hasText(query.get("roleKey"))) {
            where += " AND role_key LIKE ?";
            args.add("%" + query.get("roleKey") + "%");
        }
        if (StringUtils.hasText(query.get("status"))) {
            where += " AND status = ?";
            args.add(query.get("status"));
        }
        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_role " + where,
                Long.class,
                args.toArray()
        );
        int pageSize = Math.min(Math.max(parseInt(query.get("pageSize"), 10), 1), 200);
        int pageNum = Math.max(parseInt(query.get("pageNum"), 1), 1);
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(pageSize);
        pageArgs.add((pageNum - 1) * pageSize);
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT role_id, tenant_id, role_name, role_key, role_sort, data_scope,
                       status, del_flag, create_time, remark
                FROM sys_role %s ORDER BY create_time DESC, role_id DESC LIMIT ? OFFSET ?
                """.formatted(where), pageArgs.toArray()));
        rows.forEach(row -> row.put("createTime", formattedTime(row.get("createTime"))));
        return ApiResult.page(rows, total == null ? 0 : total);
    }

    @GetMapping("/system/role/list/all")
    @RequiresModuleAction(moduleId = 340597L, action = "access")
    public Map<String, Object> rolesAll(@RequestParam Map<String, String> query) {
        return roles(query, true);
    }

    @GetMapping("/system/role/{roleId}")
    @RequiresModuleAction(moduleId = 340597L, action = "access")
    public Map<String, Object> role(@PathVariable Long roleId) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT role_id, tenant_id, role_name, role_key, role_sort, data_scope,
                       status, remark FROM sys_role WHERE role_id = ?
                """, roleId));
        if (!rows.isEmpty()) {
            rows.get(0).put("menuIds", jdbc.queryForList(
                    "SELECT menu_id FROM sys_role_menu WHERE role_id = ?", Long.class, roleId));
        }
        return ApiResult.ok(rows.isEmpty() ? null : rows.get(0));
    }

    @PostMapping("/system/role")
    @RequiresModuleAction(moduleId = 340597L, action = "manage")
    public Map<String, Object> createRole(@RequestBody Map<String, Object> body) {
        String roleName = defaultString(body.get("roleName"), "新角色");
        String requestedRoleKey = string(body.get("roleKey"));
        String roleKey = StringUtils.hasText(requestedRoleKey)
                ? requestedRoleKey
                : "custom_" + java.util.UUID.randomUUID().toString().replace("-", "");
        Long duplicate = jdbc.queryForObject("""
                SELECT COUNT(*) FROM sys_role
                WHERE del_flag = '0' AND (role_name = ? OR role_key = ?)
                """, Long.class, roleName, roleKey);
        if (duplicate != null && duplicate > 0L) {
            throw new ApiException(400, "角色名称或权限字符已存在");
        }
        Long roleId = JdbcGeneratedKeys.insert(jdbc, """
                INSERT INTO sys_role (tenant_id, role_name, role_key, role_sort, data_scope, status, remark)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                "role_id",
                "角色创建失败：未返回角色编号",
                longValue(body.get("tenantId"), 1L),
                roleName,
                roleKey,
                longValue(body.get("roleSort"), 10L),
                DataScopeService.validatedScope(body.get("dataScope"), "5"),
                defaultString(body.get("status"), "0"),
                defaultString(body.get("remark"), "")
        );
        assignRoleGroup(roleId, longValue(body.get("groupId"), 50L));
        return ApiResult.ok(roleId);
    }

    @PutMapping({"/system/role", "/system/role/dataScope"})
    @RequiresModuleAction(moduleId = 340597L, action = "manage")
    public Map<String, Object> updateRole(@RequestBody Map<String, Object> body) {
        Long roleId = longValue(body.get("roleId"), longValue(body.get("id"), 0L));
        if (roleId == SUPER_ADMIN_ROLE_ID) {
            throw new ApiException(403, "固定超级管理员角色不能修改");
        }
        List<Map<String, Object>> existingRows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT role_name, role_key, role_sort, data_scope, status, remark
                FROM sys_role WHERE role_id = ?
                """, roleId));
        if (existingRows.isEmpty()) {
            throw new ApiException(404, "Role not found");
        }
        Map<String, Object> existing = existingRows.get(0);
        String roleName = defaultString(
                body.get("roleName"),
                defaultString(existing.get("roleName"), "")
        );
        String roleKey = defaultString(
                body.get("roleKey"),
                defaultString(existing.get("roleKey"), "")
        );
        Long duplicate = jdbc.queryForObject("""
                SELECT COUNT(*) FROM sys_role
                WHERE role_id <> ? AND del_flag = '0'
                  AND (role_name = ? OR role_key = ?)
                """, Long.class, roleId, roleName, roleKey);
        if (duplicate != null && duplicate > 0L) {
            throw new ApiException(400, "角色名称或权限字符已存在");
        }
        jdbc.update("""
                UPDATE sys_role SET role_name = ?, role_key = ?, role_sort = ?,
                    data_scope = ?, status = ?, remark = ?, update_time = ?
                WHERE role_id = ?
                """,
                roleName,
                roleKey,
                longValue(body.get("roleSort"), longValue(existing.get("roleSort"), 0L)),
                DataScopeService.validatedScope(body.get("dataScope"), defaultString(existing.get("dataScope"), "5")),
                defaultString(body.get("status"), defaultString(existing.get("status"), "0")),
                defaultString(body.get("remark"), defaultString(existing.get("remark"), "")),
                Timestamp.valueOf(LocalDateTime.now()),
                roleId
        );
        if (body.get("menuIds") instanceof List<?> menuIds) {
            jdbc.update("DELETE FROM sys_role_menu WHERE role_id = ?", roleId);
            menuIds.forEach(menuId -> jdbc.update(
                    "INSERT INTO sys_role_menu (role_id, menu_id) VALUES (?, ?)",
                    roleId, ((Number) menuId).longValue()));
        }
        if (body.containsKey("groupId")) {
            assignRoleGroup(roleId, longValue(body.get("groupId"), 50L));
        }
        return ApiResult.ok();
    }

    @PutMapping("/system/role/changeStatus")
    @RequiresModuleAction(moduleId = 340597L, action = "manage")
    public Map<String, Object> changeRoleStatus(@RequestBody Map<String, Object> body) {
        if (longValue(body.get("roleId"), 0L) == SUPER_ADMIN_ROLE_ID) {
            throw new ApiException(403, "固定超级管理员角色不能停用");
        }
        jdbc.update("UPDATE sys_role SET status = ? WHERE role_id = ?",
                defaultString(body.get("status"), "0"),
                longValue(body.get("roleId"), 0L));
        return ApiResult.ok();
    }

    @DeleteMapping({"/system/role/{roleId}", "/system/role/remove/{roleId}"})
    @RequiresModuleAction(moduleId = 340597L, action = "manage")
    @Transactional
    public Map<String, Object> deleteRole(@PathVariable Long roleId) {
        if (roleId == SUPER_ADMIN_ROLE_ID) {
            throw new ApiException(403, "固定超级管理员角色不能删除");
        }
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM sys_role WHERE role_id = ?", Integer.class, roleId);
        if (exists == null || exists == 0) throw new ApiException(404, "角色不存在或已删除");
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id = ?", roleId);
        jdbc.update("DELETE FROM sys_role_module WHERE role_id = ?", roleId);
        jdbc.update("DELETE FROM sys_role_menu WHERE role_id = ?", roleId);
        jdbc.update("DELETE FROM sys_role_group_member WHERE role_id = ?", roleId);
        jdbc.update("DELETE FROM sys_user_role WHERE role_id = ?", roleId);
        jdbc.update("DELETE FROM sys_role WHERE role_id = ?", roleId);
        return ApiResult.ok();
    }

    @GetMapping("/system/role_group/group_list")
    @RequiresModuleAction(moduleId = 340597L, action = "access")
    public Map<String, Object> roleGroups() {
        return ApiResult.ok(roleGroupRows());
    }

    @PostMapping("/system/role_group/group_update")
    @RequiresModuleAction(moduleId = 340597L, action = "manage")
    public Map<String, Object> updateRoleGroup(@RequestBody Map<String, Object> body) {
        long groupId = longValue(body.get("groupId"), 0L);
        String groupName = defaultString(body.get("groupName"), "新角色组");
        if (groupId == 0L) {
            groupId = longValue(jdbc.queryForObject(
                    "SELECT COALESCE(MAX(group_id), 0) + 1 FROM sys_role_group", Long.class), 1L);
            jdbc.update("""
                    INSERT INTO sys_role_group (group_id, tenant_id, group_name, sort)
                    VALUES (?, 1, ?, ?)
                    """, groupId, groupName, longValue(body.get("sort"), 0L));
        } else {
            jdbc.update("UPDATE sys_role_group SET group_name = ?, sort = ? WHERE group_id = ?",
                    groupName, longValue(body.get("sort"), 0L), groupId);
        }
        return ApiResult.ok(groupId);
    }

    @DeleteMapping("/system/role_group/group_remove/{groupId}")
    @RequiresModuleAction(moduleId = 340597L, action = "manage")
    public Map<String, Object> deleteRoleGroup(@PathVariable Long groupId) {
        jdbc.update("DELETE FROM sys_role_group_member WHERE group_id = ?", groupId);
        jdbc.update("DELETE FROM sys_role_group WHERE group_id = ?", groupId);
        return ApiResult.ok();
    }

    @GetMapping("/system/role/admin/list")
    @RequiresModuleAction(moduleId = 340597L, action = "access")
    public Map<String, Object> adminRoles() {
        List<Map<String, Object>> roles = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT r.role_id, r.role_name, r.role_key, r.role_sort, r.data_scope,
                       COALESCE(rgm.group_id, 50) AS group_id
                FROM sys_role r
                LEFT JOIN sys_role_group_member rgm ON rgm.role_id = r.role_id
                WHERE r.del_flag = '0' AND r.status = '0' AND r.role_id <> 1
                ORDER BY r.role_sort, r.role_id
                """));
        Map<String, Object> result = ApiResult.ok(Map.of(
                "roles", roles,
                "roleGroups", roleGroupRows()
        ));
        return result;
    }

    @GetMapping("/system/role/list_member")
    @RequiresModuleAction(moduleId = 340597L, action = "access")
    public Map<String, Object> roleMembers(@RequestParam Map<String, String> query) {
        long roleId = longValue(query.get("roleId"), 0L);
        if (roleId == 0L) {
            return ApiResult.page(List.of(), 0);
        }
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT u.user_id, u.user_name, u.nick_name, u.phonenumber, u.email,
                       u.dept_id, d.dept_name
                FROM sys_user u
                JOIN sys_user_role ur ON ur.user_id = u.user_id
                LEFT JOIN sys_dept d ON d.dept_id = u.dept_id
                WHERE ur.role_id = ? AND u.del_flag = '0' AND %s
                ORDER BY u.user_id
                """.formatted(MemberIdentity.condition("u")), roleId));
        rows.forEach(row -> {
            // A valid member can temporarily have no department. Map.of rejects null
            // values, which previously turned the role member list into a 500 response.
            Object deptId = row.get("deptId");
            Object deptName = row.get("deptName");
            row.put("dept", Map.of(
                    "deptId", deptId == null ? 0L : deptId,
                    "deptName", deptName == null ? "" : deptName
            ));
            row.put("roles", roles(longValue(row.get("userId"), 0L)));
        });
        return ApiResult.page(rows, rows.size());
    }

    @PostMapping("/system/role/add_member")
    @RequiresModuleAction(moduleId = 340597L, action = "manage")
    public Map<String, Object> addRoleMember(@RequestBody Map<String, Object> body) {
        long roleId = longValue(body.get("roleId"), 0L);
        if (roleId == SUPER_ADMIN_ROLE_ID) {
            throw new ApiException(403, "超级管理员角色不允许手工分配");
        }
        for (Long userId : ids(body, "userIds")) {
            if (roleId > 0L && userId > 0L) {
                jdbc.update("""
                        INSERT INTO sys_user_role (user_id, role_id)
                        SELECT ?, ? WHERE NOT EXISTS (
                            SELECT 1 FROM sys_user_role WHERE user_id = ? AND role_id = ?
                        )
                        """, userId, roleId, userId, roleId);
            }
        }
        return ApiResult.ok();
    }

    @PutMapping("/system/user/roles")
    @RequiresModuleAction(moduleId = 340597L, action = "manage")
    @Transactional
    public Map<String, Object> replaceMemberRoles(@RequestBody Map<String, Object> body) {
        List<Long> userIds = ids(body, "userIds").stream().distinct().toList();
        List<Long> roleIds = ids(body, "roleIds").stream().distinct().toList();
        if (userIds.isEmpty() || userIds.size() > 500) throw new ApiException(400, "请选择1至500名成员");
        if (roleIds.contains(SUPER_ADMIN_ROLE_ID)) throw new ApiException(403, "超级管理员角色不允许手工分配");
        long tenantId = systemService.requireCurrentUser().tenantId();
        for (Long roleId : roleIds) {
            if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_role WHERE role_id=? AND status='0' AND del_flag='0' AND tenant_id=?", Integer.class, roleId, tenantId) != 1)
                throw new ApiException(400, "角色不存在或已停用");
        }
        for (Long userId : userIds) {
            if (userId == SUPER_ADMIN_USER_ID || jdbc.queryForObject("SELECT COUNT(*) FROM sys_user u WHERE user_id=? AND tenant_id=? AND del_flag='0' AND " + MemberIdentity.condition("u"), Integer.class, userId, tenantId) != 1)
                throw new ApiException(400, "所选成员不存在、已离职或属于系统管理员");
        }
        for (Long userId : userIds) {
            jdbc.update("DELETE FROM sys_user_role WHERE user_id=? AND role_id<>?", userId, SUPER_ADMIN_ROLE_ID);
            for (Long roleId : roleIds) jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES (?,?)", userId, roleId);
        }
        return ApiResult.ok(Map.of("memberCount", userIds.size(), "roleCount", roleIds.size()));
    }

    @DeleteMapping("/system/role/remove_member")
    @RequiresModuleAction(moduleId = 340597L, action = "manage")
    public Map<String, Object> removeRoleMember(@RequestBody(required = false) Map<String, Object> body) {
        if (body == null) {
            return ApiResult.ok();
        }
        long roleId = longValue(body.get("roleId"), 0L);
        if (roleId == SUPER_ADMIN_ROLE_ID) {
            throw new ApiException(403, "固定超级管理员角色不能移除成员");
        }
        for (Long userId : ids(body, "userIds")) {
            jdbc.update("DELETE FROM sys_user_role WHERE user_id = ? AND role_id = ?", userId, roleId);
        }
        return ApiResult.ok();
    }

    @PostMapping({"/system/role/insert", "/system/role/update"})
    @RequiresModuleAction(moduleId = 340597L, action = "manage")
    public Map<String, Object> legacyRoleWrite(@RequestBody Map<String, Object> body) {
        return body.containsKey("roleId") ? updateRole(body) : createRole(body);
    }


    @GetMapping("/system/admin/query/admin")
    @RequiresModuleAction(moduleId = 340782L, action = "access")
    public Map<String, Object> admins() {
        return ApiResult.ok(JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT user_id, user_name, nick_name, email, phonenumber, sex, status
                FROM sys_admin_identity ORDER BY sort, user_id
                """)));
    }

    private List<Map<String, Object>> roles(Long userId) {
        return JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT r.role_id, r.role_name, r.role_key, COALESCE(rgm.group_id, 50) AS group_id
                FROM sys_role r
                LEFT JOIN sys_role_group_member rgm ON rgm.role_id = r.role_id
                JOIN sys_user_role ur ON ur.role_id = r.role_id
                WHERE ur.user_id = ?
                ORDER BY r.role_sort, r.role_id
                """, userId));
    }

    private List<Map<String, Object>> roleGroupRows() {
        // JdbcMaps.camelCase(List) uses Stream.toList(), which is immutable. This list
        // must accept the synthetic "未分组角色" group appended below.
        List<Map<String, Object>> groups = new ArrayList<>(JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT group_id, group_name, sort, create_time
                FROM sys_role_group
                ORDER BY sort, group_id
                """)));
        for (Map<String, Object> group : groups) {
            long groupId = longValue(group.get("groupId"), 0L);
            group.put("roles", JdbcMaps.camelCase(jdbc.queryForList("""
                    SELECT r.role_id, r.role_name, r.role_key, r.role_sort, r.status, r.data_scope,
                           ? AS group_id
                    FROM sys_role r
                    JOIN sys_role_group_member rgm ON rgm.role_id = r.role_id
                    WHERE rgm.group_id = ? AND r.del_flag = '0' AND r.role_id <> 1
                    ORDER BY r.role_sort, r.role_id
                    """, groupId, groupId)));
        }
        List<Map<String, Object>> ungroupedRoles = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT r.role_id, r.role_name, r.role_key, r.role_sort, r.status, r.data_scope, 0 AS group_id
                FROM sys_role r
                WHERE r.del_flag = '0' AND r.role_id <> 1
                  AND NOT EXISTS (
                      SELECT 1
                      FROM sys_role_group_member rgm
                      JOIN sys_role_group rg ON rg.group_id = rgm.group_id
                      WHERE rgm.role_id = r.role_id
                  )
                ORDER BY r.role_sort, r.role_id
                """));
        if (!ungroupedRoles.isEmpty()) {
            groups.add(new LinkedHashMap<>(Map.of(
                    "groupId", 0L,
                    "groupName", "未分组角色",
                    "sort", Long.MAX_VALUE,
                    "ungrouped", true,
                    "roles", ungroupedRoles
            )));
        }
        return groups;
    }

    private String formattedTime(Object value) {
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime()
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        }
        return value == null ? "" : String.valueOf(value);
    }

    private Timestamp parseDateBoundary(String value, boolean endExclusive) {
        try {
            LocalDate date = LocalDate.parse(value.substring(0, 10));
            LocalDateTime boundary = endExclusive
                    ? date.plusDays(1).atStartOfDay()
                    : date.atStartOfDay();
            return Timestamp.valueOf(boundary);
        } catch (Exception exception) {
            throw new ApiException(400, "日期格式应为 yyyy-MM-dd");
        }
    }

    private void assignRoleGroup(Long roleId, Long groupId) {
        if (roleId == null || roleId == 0L || groupId == null || groupId == 0L) {
            return;
        }
        jdbc.update("DELETE FROM sys_role_group_member WHERE role_id = ?", roleId);
        jdbc.update("INSERT INTO sys_role_group_member (group_id, role_id) VALUES (?, ?)",
                groupId, roleId);
    }

    private List<Long> ids(Map<String, Object> body, String property) {
        Object value = body.get(property);
        if (value instanceof List<?> values) {
            return values.stream()
                    .map(this::idValue)
                    .filter(id -> id > 0L)
                    .toList();
        }
        if (value == null) {
            return List.of();
        }
        return java.util.Arrays.stream(String.valueOf(value).split(","))
                .map(String::trim)
                .filter(text -> !text.isEmpty())
                .map(text -> longValue(text, 0L))
                .filter(id -> id > 0L)
                .toList();
    }

    private long idValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            for (String key : List.of("userId", "id", "roleId", "deptId", "tenantAppId")) {
                if (map.containsKey(key)) {
                    return longValue(map.get(key), 0L);
                }
            }
            return 0L;
        }
        return longValue(value, 0L);
    }

    private String departmentType(Object value) {
        String type = defaultString(value, "internal");
        if (!Set.of("internal", "outsourced").contains(type)) {
            throw new ApiException(400, "部门类型无效");
        }
        return type;
    }

    private List<Map<String, Object>> buildDeptTree(List<Map<String, Object>> rows) {
        Map<Long, Map<String, Object>> nodes = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> node = new LinkedHashMap<>(row);
            Long id = ((Number) row.get("deptId")).longValue();
            node.put("id", id);
            node.put("label", row.get("deptName"));
            node.put("children", new ArrayList<Map<String, Object>>());
            nodes.put(id, node);
        }
        List<Map<String, Object>> roots = new ArrayList<>();
        for (Map<String, Object> node : nodes.values()) {
            Long parentId = ((Number) node.get("parentId")).longValue();
            Map<String, Object> parent = nodes.get(parentId);
            if (parent == null || parentId == 0L) {
                roots.add(node);
            } else {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> children = (List<Map<String, Object>>) parent.get("children");
                children.add(node);
            }
        }
        return roots;
    }


    private void bind(
            Map<String, Object> body,
            String property,
            Long ownerId,
            String table,
            String ownerColumn,
            String valueColumn
    ) {
        Object value = body.get(property);
        if (!(value instanceof List<?> values)) {
            return;
        }
        values.stream()
                .filter(Objects::nonNull)
                .map(item -> item instanceof Number number ? number.longValue() : Long.parseLong(String.valueOf(item)))
                .forEach(id -> jdbc.update(
                        "INSERT INTO " + table + " (" + ownerColumn + ", " + valueColumn + ") VALUES (?, ?)",
                        ownerId, id));
    }

    private void requireMemberScope(long user) {
        List<Object> args=new ArrayList<>();args.add(user);
        String filter=dataScopeService.memberFilter(AuthContext.userId(),args);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user u WHERE u.user_id=?"+filter,Long.class,args.toArray())==0)
            throw new ApiException(403,"该员工不在数据范围内");
    }

    private int parseInt(String value, int defaultValue) {
        try {
            return Integer.parseInt(value);
        } catch (Exception ignored) {
            return defaultValue;
        }
    }

    private long longValue(Object value, long defaultValue) {
        try {
            if (value instanceof java.util.Collection<?> values) {
                return values.stream().findFirst()
                        .map(item -> longValue(item, defaultValue))
                        .orElse(defaultValue);
            }
            return value instanceof Number number ? number.longValue() : Long.parseLong(String.valueOf(value));
        } catch (Exception ignored) {
            return defaultValue;
        }
    }

    private String defaultString(Object value, String defaultValue) {
        return value == null ? defaultValue : String.valueOf(value);
    }

    private String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
