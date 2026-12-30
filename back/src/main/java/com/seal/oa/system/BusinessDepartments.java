package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.*;
import java.util.stream.Collectors;

/** One tenant's current organization. Names are used only when seeding missing settings. */
public final class BusinessDepartments {
    static final String PREFIX = "sys.business.departments.";
    public enum Area {
        CUSTOMER("客户与合同管理", "拓展部", "线索业务部"),
        DELIVERY("项目管理", "项目管理部"),
        RECRUITMENT("招聘管理", "招聘部");

        final String label;
        final List<String> defaults;
        Area(String label, String... defaults) { this.label = label; this.defaults = List.of(defaults); }
        String field() { return name().toLowerCase(Locale.ROOT); }
        String key(long tenant) { return PREFIX + tenant + "." + field(); }
    }

    private final JdbcTemplate jdbc;
    private final long tenant;
    private final Map<Long,Map<String,Object>> departments = new LinkedHashMap<>();
    private final Map<Long,List<Long>> children = new HashMap<>();
    private final Map<Area,Set<Long>> selected = new EnumMap<>(Area.class);

    public BusinessDepartments(JdbcTemplate jdbc, long tenant) {
        this.jdbc = jdbc;
        this.tenant = tenant;
        for (var row : jdbc.queryForList("""
                SELECT d.dept_id,d.parent_id,d.dept_name,d.order_num FROM sys_dept d
                JOIN sys_tenant t ON t.tenant_id=d.tenant_id
                WHERE d.tenant_id=? AND d.dept_id<>COALESCE(t.company_dept_id,0)
                  AND d.status='0' AND d.del_flag='0' AND COALESCE(d.dept_type,'internal')='internal'
                ORDER BY d.order_num,d.dept_id
                """, tenant)) {
            long id = id(row.get("dept_id"));
            departments.put(id, row);
            children.computeIfAbsent(id(row.get("parent_id")), k -> new ArrayList<>()).add(id);
        }
        for (var row : jdbc.queryForList("SELECT config_key,config_value FROM sys_config WHERE config_key LIKE ?", PREFIX + tenant + ".%")) {
            for (Area area : Area.values()) if (area.key(tenant).equals(row.get("config_key"))) {
                var ids = new LinkedHashSet<Long>();
                for (String item : Objects.toString(row.get("config_value"), "").split(",")) {
                    long value = id(item);
                    if (value > 0) ids.add(value);
                }
                selected.put(area, ids);
            }
        }
    }

    private static long id(Object value) {
        try { return Long.parseLong(String.valueOf(value)); }
        catch (NumberFormatException ignored) { return 0; }
    }

    void initialize() {
        for (Area area : Area.values()) {
            if (selected.containsKey(area)) continue;
            var roots = new LinkedHashSet<Long>();
            for (String name : area.defaults) addUnique(roots, name);
            if (roots.isEmpty() && area == Area.CUSTOMER) addUnique(roots, "销售部");
            if (roots.isEmpty() && area == Area.RECRUITMENT) addUnique(roots, "招聘交付部");
            write(area, roots);
        }
    }

    private void addUnique(Set<Long> roots, String name) {
        var matches = departments.entrySet().stream()
                .filter(e -> name.equals(Objects.toString(e.getValue().get("dept_name"), "").strip().replaceFirst("[·\\s　]+$", "")))
                .map(Map.Entry::getKey).toList();
        if (matches.size() == 1) roots.add(matches.get(0));
    }

    private Set<Long> roots(Area area) { return selected.getOrDefault(area, Set.of()); }

    public Set<Long> ids(Area area) {
        var included = new LinkedHashSet<Long>();
        var queue = new ArrayDeque<>(roots(area));
        while (!queue.isEmpty()) {
            long next = queue.removeFirst();
            if (departments.containsKey(next) && included.add(next)) queue.addAll(children.getOrDefault(next, List.of()));
        }
        return included;
    }

    public String names(Area area) {
        return roots(area).stream().filter(departments::containsKey)
                .map(key -> String.valueOf(departments.get(key).get("dept_name"))).collect(Collectors.joining("、"));
    }

    Map<String,Object> settings() {
        var choices = departments.entrySet().stream().map(entry -> {
            var d = entry.getValue();
            return Map.of("id", entry.getKey(), "parentId", id(d.get("parent_id")), "name", d.get("dept_name"));
        }).toList();
        var fields = new LinkedHashMap<String,Set<Long>>();
        for (Area area : Area.values()) fields.put(area.field(), roots(area));
        return Map.of("options", choices, "selected", fields);
    }

    void save(Object raw) {
        if (!(raw instanceof Map<?,?> fields) || fields.isEmpty()) throw new ApiException(400, "请指定业务部门");
        for (var entry : fields.entrySet()) {
            Area area = Arrays.stream(Area.values()).filter(a -> a.field().equals(entry.getKey()))
                    .findFirst().orElseThrow(() -> new ApiException(400, "未知业务部门类型"));
            if (!(entry.getValue() instanceof List<?> values)) throw new ApiException(400, "业务部门必须是列表");
            var ids = new LinkedHashSet<Long>();
            for (Object value : values) {
                if (!departments.containsKey(id(value))) throw new ApiException(400, area.label + "请选择本公司的有效内部部门");
                ids.add(id(value));
            }
            write(area, ids);
        }
    }

    private void write(Area area, Set<Long> ids) {
        String key = area.key(tenant);
        String value = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        if (value.length() > 500) throw new ApiException(400, "部门过多，请改选上级部门");
        if (selected.containsKey(area)) {
            jdbc.update("UPDATE sys_config SET config_value=? WHERE config_key=?", value, key);
        } else {
            jdbc.update("INSERT INTO sys_config(config_name,config_key,config_value,config_type,remark) VALUES(?,?,?,'Y','由系统设置的业务部门配置统一维护')",
                    area.label + "业务部门", key, value);
        }
        selected.put(area, ids);
    }

    /** Restrict before building paths. Only ancestors of authorized members reach the board. */
    public List<Map<String,Object>> members(Area area, long actor, DataScopeService.Scope scope) {
        return members(area, actor, scope, null);
    }

    public List<Map<String,Object>> owners(long actor, DataScopeService.Scope scope, String keyword) {
        return members(Area.CUSTOMER, actor, scope, Objects.toString(keyword, "").strip());
    }

    private List<Map<String,Object>> members(Area area, long actor, DataScopeService.Scope scope, String keyword) {
        Set<Long> allowed = ids(area);
        if (allowed.isEmpty()) return List.of();
        var args = new ArrayList<Object>();
        args.add(tenant);
        args.addAll(allowed);
        String fields = keyword == null ? "u.nick_name AS user_name" : "u.user_name,u.nick_name,u.nick_name AS name";
        String filter = "";
        if (keyword != null && !keyword.isBlank()) {
            filter = " AND (u.nick_name LIKE ? OR u.user_name LIKE ?)";
            args.add("%" + keyword + "%");
            args.add("%" + keyword + "%");
        }
        var people = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT u.user_id,%s,u.dept_id,d.dept_name
                FROM sys_user u JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id
                WHERE u.tenant_id=? AND u.dept_id IN (%s) AND u.status='0' AND u.del_flag='0'
                  AND NOT EXISTS (SELECT 1 FROM oa_hr_employee e WHERE e.user_id=u.user_id AND e.employment_status='departed')
                  AND %s %s ORDER BY u.user_id
                """.formatted(fields, String.join(",", Collections.nCopies(allowed.size(), "?")),
                MemberIdentity.internalCondition("u"), filter), args.toArray())).stream()
                .filter(u -> scope.all() || id(u.get("userId")) == actor || !scope.selfOnly() && scope.deptIds().contains(id(u.get("deptId"))))
                .toList();
        return DepartmentMemberOptions.paths(people, departments, allowed);
    }

    public static boolean matches(Map<String,Object> member, String department) {
        if (department == null || department.isBlank()) return true;
        if (department.equals(String.valueOf(member.get("deptId")))) return true;
        return member.get("deptPath") instanceof List<?> path && path.stream()
                .anyMatch(d -> d instanceof Map<?,?> item && department.equals(String.valueOf(item.get("id"))));
    }

    public static Map<String,Object> options(Collection<Map<String,Object>> people) {
        var depts = new LinkedHashMap<Long,Map<?,?>>();
        var users = new ArrayList<Map<String,Object>>();
        for (var member : people) {
            var path = (List<?>) member.get("deptPath");
            for (Object part : path) if (part instanceof Map<?,?> d) depts.putIfAbsent(id(d.get("id")), d);
            users.add(Map.of("id", member.get("userId"), "name", Objects.toString(member.get("userName"), ""),
                    "deptId", member.get("deptId"), "deptPath", path));
        }
        return Map.of("departments", depts.values(), "users", users);
    }
}
