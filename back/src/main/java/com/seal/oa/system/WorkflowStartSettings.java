package com.seal.oa.system;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/** Basic settings govern new requests. Existing tasks keep their frozen definition. */
@Service
public class WorkflowStartSettings {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public WorkflowStartSettings(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public List<Map<String,Object>> departments(long tenant) {
        return JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT dept_id,dept_name,parent_id FROM sys_dept
                WHERE tenant_id=? AND status='0' AND del_flag='0' ORDER BY order_num,dept_id
                """, tenant));
    }

    private List<Long> ids(String value) {
        try { return json.readValue(value, new TypeReference<List<Long>>() {}); }
        catch (Exception e) { return List.of(); }
    }

    private Map<Long,Long> parents(List<Map<String,Object>> departments) {
        Map<Long,Long> result = new HashMap<>();
        for (var dept : departments) result.put(number(dept.get("deptId")), number(dept.get("parentId")));
        return result;
    }

    private boolean matches(long dept, List<Long> selected, boolean children, Map<Long,Long> parents) {
        Set<Long> visited = new HashSet<>();
        while (dept > 0 && parents.containsKey(dept) && visited.add(dept)) {
            if (selected.contains(dept)) return true;
            if (!children) break;
            dept = parents.get(dept);
        }
        return false;
    }

    // Prefer the catalog setting, then the original button setting. Historical bindings
    // without basic settings keep their previous value until an administrator saves it.
    public static final String SETTING_JOINS = """
            LEFT JOIN oa_workflow_catalog wc ON wc.tenant_id=b.tenant_id AND wc.id=b.process_design_id
            LEFT JOIN oa_workflow_setting cs ON cs.tenant_id=wc.tenant_id AND cs.flow_key=CONCAT('catalog:',wc.id)
            LEFT JOIN oa_workflow_setting bs ON bs.tenant_id=b.tenant_id
                AND bs.flow_key=CONCAT('button:',b.tenant_app_id,':',b.module_id,':',b.action_code)
            """;
    public static final String ENABLED = "COALESCE(cs.start_enabled,bs.start_enabled,b.approval_enabled)";

    public static boolean forPublication(JdbcTemplate jdbc, long tenant, String key, String fallback, boolean previous) {
        var values = jdbc.queryForList("""
                SELECT start_enabled FROM oa_workflow_setting WHERE tenant_id=? AND flow_key IN (?,?)
                ORDER BY CASE WHEN flow_key=? THEN 0 ELSE 1 END
                """, Integer.class, tenant, key, fallback, key);
        return values.isEmpty() ? previous : values.get(0) == 1;
    }

    public void requireAction(SystemService.UserAccount user, long module, String code) {
        var bindings = jdbc.queryForList("""
                SELECT m.status,c.id AS catalog_id,b.approval_enabled FROM sys_module m
                LEFT JOIN oa_module_action_flow b ON b.tenant_id=m.tenant_id AND b.module_id=m.module_id
                    AND b.tenant_app_id=1 AND b.action_code=?
                LEFT JOIN oa_workflow_catalog c ON c.id=b.process_design_id AND c.tenant_id=m.tenant_id
                WHERE m.module_id=? AND m.tenant_id=?
                """, code, module, user.tenantId());
        if (bindings.isEmpty() || !"0".equals(bindings.get(0).get("status"))) throw new ApiException(403, "该业务已停用");
        var catalog = bindings.get(0).get("catalog_id");
        String button = "button:1:" + module + ":" + code;
        requireStart(user, catalog == null ? button : "catalog:" + catalog, button,
                bindings.get(0).get("approval_enabled"));
    }

    public void requireStart(SystemService.UserAccount user, String key, String fallback) {
        requireStart(user, key, fallback, null);
    }

    private void requireStart(SystemService.UserAccount user, String key, String fallback, Object legacyEnabled) {
        var settings = jdbc.queryForList("""
                SELECT * FROM oa_workflow_setting WHERE tenant_id=? AND flow_key IN (?,?)
                ORDER BY CASE WHEN flow_key=? THEN 0 ELSE 1 END
                """, user.tenantId(), key, fallback, key);
        Object start = settings.isEmpty() ? legacyEnabled : settings.get(0).get("start_enabled");
        if (start != null && !ModuleActionService.enabled(start)) throw new ApiException(403, "该流程已关闭，暂时无法发起申请");
        if (settings.isEmpty()) return;
        var setting = settings.get(0);
        if (!"all".equals(setting.get("scope_type")) && !matches(number(user.deptId()), ids(text(setting.get("dept_ids"))),
                ModuleActionService.enabled(setting.get("include_children")), parents(departments(user.tenantId()))))
            throw new ApiException(403, "您所在的部门不在该流程的发起范围内");
    }

    public void decorate(long tenant, List<Map<String,Object>> rows, List<Map<String,Object>> departments) {
        var settings = new HashMap<String, Map<String,Object>>();
        for (var row : jdbc.queryForList("SELECT * FROM oa_workflow_setting WHERE tenant_id=?", tenant))
            settings.put(text(row.get("flow_key")),row);
        var names = new HashMap<Long,String>();
        for (var dept : departments) names.put(number(dept.get("deptId")), text(dept.get("deptName")));
        var hierarchy = parents(departments);
        for (var row : rows) {
            long module = number(row.get("moduleId"));
            String code = text(row.get("actionCode"));
            var preset = ApplicationFlows.template(module,code);
            var setting = settings.get(text(row.get("key")));
            boolean own = setting != null;
            if (setting == null && Boolean.TRUE.equals(row.get("bound"))) setting = settings.get("button:" + row.get("tenantAppId") + ":" + module + ":" + code);
            boolean enabled = setting != null ? ModuleActionService.enabled(setting.get("start_enabled"))
                    : row.get("approvalEnabled") == null || ModuleActionService.enabled(row.get("approvalEnabled"));
            boolean contract = ApplicationFlows.CONTRACT_ENTRY.equals(row.get("key"));
            if (contract && own) row.put("flowName", setting.get("entry_name"));
            boolean all = setting == null || "all".equals(setting.get("scope_type"));
            boolean children = setting == null || ModuleActionService.enabled(setting.get("include_children"));
            List<Long> selected = all ? List.of() : ids(text(setting.get("dept_ids")));
            row.put("settingRevision", own ? number(setting.get("revision")) : 0);
            String category = setting != null ? text(setting.get("category")) :
                    preset != null ? preset.category() : WorkflowPresentation.category(row);
            // Older installations may still carry the original, untouched application defaults.
            if (own && number(setting.get("revision")) == 1) {
                if (contract && "合同申请".equals(row.get("flowName"))) row.put("flowName",ApplicationFlows.SIGN.name());
                if (preset != null && code.startsWith("offer_") && "人事管理".equals(category)) category = preset.category();
                if (preset != null && "offer_issue".equals(code) && "Offer 发放".equals(row.get("flowName")))
                    row.put("flowName",preset.name());
            }
            row.put("category",category);
            row.put("description", setting != null ? setting.get("description") : preset != null ? preset.description() : "");
            row.put("sortOrder", setting != null ? setting.get("sort_order") : preset != null ? preset.sort() : 100);
            boolean noBinding = "button".equals(row.get("source")) && row.get("processDesignId") == null && !contract;
            if (noBinding) {
                if (!Boolean.TRUE.equals(row.get("moduleClosed")) && !text(row.get("handlerKey")).isBlank()) {
                    row.put("mode", "自动通过");
                    row.put("stateReason", "");
                }
            }
            row.put("startEnabled", enabled);
            row.put("showCenter",setting == null ? preset != null : ModuleActionService.enabled(setting.get("show_center")));
            row.put("scopeType",all ? "all" : "departments");
            row.put("deptIds",selected);
            row.put("includeChildren",children);
            row.put("scopeLabel",all ? "全员可见" : String.join("、",selected.stream().map(id -> names.getOrDefault(id,"失效部门 #" + id)).toList()) + (children ? "（含下级）" : ""));
            if (!all) row.put("visibleDepartments",hierarchy.keySet().stream().filter(id -> matches(id,selected,children,hierarchy)).toList());
            row.put("approvalEnabled", enabled); // compatibility for older clients
            applyState(row);
            if (setting != null && (row.get("updateTime") == null || text(setting.get("update_time")).compareTo(text(row.get("updateTime"))) > 0))
                row.put("updateTime",setting.get("update_time"));
        }
        // The application shortcut needs both its own switch and the actual signing flow.
        var signing = rows.stream().filter(r -> Boolean.TRUE.equals(r.get("hasApplicationEntry"))).findFirst();
        for (var row : rows) {
            if (Boolean.TRUE.equals(row.get("entryOnly")) && signing.isPresent()
                    && !Boolean.TRUE.equals(signing.get().get("canStart"))) {
                row.put("stateReason", "请先开启并发布合同签署生效流程");
                applyState(row);
            }
        }
    }

    private void applyState(Map<String,Object> row) {
        boolean enabled = Boolean.TRUE.equals(row.get("startEnabled"));
        boolean available = enabled && text(row.get("stateReason")).isEmpty();
        boolean closed = !enabled || Boolean.TRUE.equals(row.get("moduleClosed"));
        row.put("canStart", available && !closed);
        String state = closed ? "closed" : !available || "自动通过".equals(row.get("mode")) ? "unconfigured" : "active";
        row.put("state", state);
        row.put("stateLabel", switch (state) {
            case "closed" -> "已关闭";
            case "active" -> "已开启";
            default -> "待配置";
        });
    }

    public void save(long tenant, Map<String,Object> row, Map<String,Object> body) {
        String key = text(row.get("key"));
        String category = text(body.get("category")).trim(), description = text(body.get("description")).trim();
        String scope = text(body.get("scopeType"));
        if (category.isEmpty() || category.length()>50 || description.length()>500) throw new ApiException(400,"请填写分类（最多50字），流程说明不能超过500字");
        if (!Set.of("all","departments").contains(scope)) throw new ApiException(400,"请选择可见范围");
        for (String field : List.of("startEnabled","showCenter","includeChildren"))
            if (!(body.get(field) instanceof Boolean)) throw new ApiException(400,"请填写完整的发起设置");
        String order = text(body.get("sortOrder"));
        if (!order.matches("[0-9]{1,6}")) throw new ApiException(400,"排序应为0到999999的整数");
        var selected = new LinkedHashSet<Long>();
        if ("departments".equals(scope)) {
            var available = parents(departments(tenant));
            if (body.get("deptIds") instanceof List<?> raw)
                for (Object id : raw) {
                    if (!available.containsKey(number(id))) throw new ApiException(400,"所选部门已失效，请重新选择");
                    selected.add(number(id));
                }
            if (selected.isEmpty()) throw new ApiException(400,"请至少选择一个部门");
        }
        long revision = number(row.get("settingRevision"));
        if (!text(revision).equals(text(body.get("settingRevision")))) throw new ApiException(409,"基础设置已变化，请刷新后重试");
        int start = Boolean.TRUE.equals(body.get("startEnabled")) ? 1 : 0;
        int center = Boolean.TRUE.equals(body.get("showCenter")) ? 1 : 0;
        int children = Boolean.TRUE.equals(body.get("includeChildren")) ? 1 : 0;
        if (start == 1 && ApplicationFlows.CONTRACT_ENTRY.equals(key)) {
            ApplicationFlows.enableSignIfMissing(jdbc);
            if (jdbc.queryForObject("""
                    SELECT COUNT(*) FROM oa_module_action_flow b JOIN oa_process_design d ON d.id=b.process_design_id
                    JOIN sys_module_action a ON a.module_id=b.module_id AND a.action_code=b.action_code
                    """ + SETTING_JOINS + """
                    WHERE b.tenant_id=? AND b.tenant_app_id=1 AND b.module_id=341201 AND b.action_code='sign'
                    AND d.status='published' AND a.status='0'
                    AND %s=1
                    """.formatted(ENABLED),Long.class,tenant)==0) throw new ApiException(409,"请先在原签署生效流程中发布并启用签署配置");
        }
        // Keep the legacy columns in sync for other clients, never change the shared signing
        // design when the administrator only changes the application shortcut.
        if (!Boolean.TRUE.equals(row.get("entryOnly"))) {
            if ("catalog".equals(row.get("source"))) {
                jdbc.update("UPDATE oa_workflow_catalog SET approval_enabled=? WHERE tenant_id=? AND id=?",
                        start, tenant, row.get("workflowId"));
            }
            if ("button".equals(row.get("source")) || Boolean.TRUE.equals(row.get("bound"))) {
                jdbc.update("""
                        UPDATE oa_module_action_flow SET approval_enabled=?
                        WHERE tenant_id=? AND tenant_app_id=? AND module_id=? AND action_code=? AND process_design_id=?
                        """, start, tenant, row.get("tenantAppId"), row.get("moduleId"), row.get("actionCode"), row.get("processDesignId"));
            }
        }
        if (revision == 0) {
            jdbc.update("""
                    INSERT INTO oa_workflow_setting(category,description,sort_order,start_enabled,show_center,
                        scope_type,dept_ids,include_children,tenant_id,flow_key,revision,update_time)
                    VALUES(?,?,?,?,?,?,?,?,?,?,1,CURRENT_TIMESTAMP)
                    """,category,description,Integer.parseInt(order),start,center,scope,selected.toString(),children,tenant,key);
        } else if (jdbc.update("""
                UPDATE oa_workflow_setting SET category=?,description=?,sort_order=?,start_enabled=?,show_center=?,
                    scope_type=?,dept_ids=?,include_children=?,revision=revision+1,update_time=CURRENT_TIMESTAMP,
                    entry_name=?,ever_started=CASE WHEN ?=1 THEN 1 ELSE ever_started END
                WHERE tenant_id=? AND flow_key=? AND revision=?
                """,category,description,Integer.parseInt(order),start,center,scope,selected.toString(),children,
                text(body.get("flowName")).trim(),start,tenant,key,revision) != 1)
            throw new ApiException(409,"基础设置已变化，请刷新后重试");
    }

    private String text(Object value) { return Objects.toString(value,""); }
    private long number(Object value) { return value instanceof Number n ? n.longValue() : 0; }
}
