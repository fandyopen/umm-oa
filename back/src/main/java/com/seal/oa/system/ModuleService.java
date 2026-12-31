package com.seal.oa.system;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ModuleService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final ModuleActionService moduleActionService;

    public ModuleService(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            ModuleActionService moduleActionService
    ) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.moduleActionService = moduleActionService;
    }

    public List<Map<String, Object>> routers(
            Long tenantId,
            boolean admin,
            Set<String> permissions,
            Set<Long> allowedModuleIds
    ) {
        if (!admin && allowedModuleIds.isEmpty() && permissions.isEmpty()) {
            // A member without a business role can only access their personal task center.
            allowedModuleIds = Set.of(340340L, 340341L, 340342L, 340527L, 340785L);
        }
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT module_id, tenant_id, parent_id, module_name, route_name, path, component, icon,
                       module_sort, hidden, perms, has_flow, flow_conditions, no_cache,
                       is_app, is_frame, query, redirect, status, create_time
                FROM sys_module
                WHERE tenant_id = ? AND status = '0'
                ORDER BY parent_id, module_sort, module_id
                """, tenantId));

        Set<Long> expandedAllowedIds = expandAncestors(rows, allowedModuleIds);
        boolean documentationEnabled = rows.stream().anyMatch(row -> number(row.get("moduleId")) == 341100L);
        Set<Long> documentationTree = documentationDescendants(rows);
        Map<Long, Map<String, Object>> nodes = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            if (!documentationEnabled && documentationTree.contains(number(row.get("moduleId")))) continue;
            row.put("flowConditions", normalizeFlowConditions(row.get("flowConditions")));
            Long moduleId = number(row.get("moduleId"));
            if (!admin && moduleId == 340315L) continue;
            if (!admin && Long.valueOf(341500L).equals(moduleId)) continue;
            if (Set.of(341510L, 341511L, 341512L, 341513L).contains(moduleId) && (!admin || jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_admin_identity a JOIN sys_user u ON u.user_name=a.user_name WHERE u.user_id=? AND u.del_flag='0'",
                    Long.class, com.seal.oa.auth.AuthContext.userId()) == 0)) continue;
            if (!admin && moduleId != ApplicationFlows.MODULE && moduleId != 340340L && moduleId != 340527L
                    && !isModuleAllowed(row, moduleId, permissions, expandedAllowedIds)) {
                continue;
            }
            if (moduleId == 340352L || moduleId == 340590L) row.put("moduleName","客户商机");
            // 保留旧路由和独立授权。仅有商机权限的角色仍可进入其原有数据范围。
            if (moduleId == 340590L && nodes.containsKey(340352L)) row.put("hidden",1);
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("title", row.get("moduleName"));
            meta.put("icon", row.get("icon"));
            meta.put("perms", row.get("perms"));
            meta.put("noCache", number(row.get("noCache")) == 1);
            meta.put("flowConditions", text(row.get("flowConditions")) ? row.get("flowConditions") : null);

            Map<String, Object> node = new LinkedHashMap<>();
            node.put("moduleId", moduleId);
            node.put("menuId", moduleId);
            node.put("parentId", number(row.get("parentId")));
            node.put("moduleName", row.get("moduleName"));
            node.put("menuName", row.get("moduleName"));
            node.put("name", row.get("routeName"));
            node.put("path", row.get("path"));
            node.put("hidden", number(row.get("hidden")) == 1);
            if(moduleId==ProjectSpacePermissions.MODULE)node.put("hidden",true);
            node.put("component", row.get("component"));
            node.put("meta", meta);
            node.put("moduleSort", number(row.get("moduleSort")));
            node.put("orderNum", number(row.get("moduleSort")));
            node.put("visible", number(row.get("hidden")) == 1 ? "1" : "0");
            node.put("isCache", number(row.get("noCache")) == 1 ? "1" : "0");
            node.put("status", row.get("status"));
            node.put("createTime", row.get("createTime"));
            if (text(row.get("perms"))) {
                node.put("perms", row.get("perms"));
            }
            node.put("hasFlow", number(row.get("hasFlow")));
            if (text(row.get("redirect"))) {
                node.put("redirect", row.get("redirect"));
            }
            node.put("children", new ArrayList<Map<String, Object>>());
            nodes.put(moduleId, node);
        }

        List<Map<String, Object>> roots = new ArrayList<>();
        for (Map<String, Object> node : nodes.values()) {
            Long parentId = number(node.get("parentId"));
            Map<String, Object> parent = nodes.get(parentId);
            if (parent == null || parentId == 0L) {
                roots.add(node);
            } else {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> children = (List<Map<String, Object>>) parent.get("children");
                children.add(node);
            }
        }

        if (!admin) {
            roots.removeIf(node -> {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> children = (List<Map<String, Object>>) node.get("children");
                return children.isEmpty() && !isAllowed(node, permissions);
            });
        }
        sortTree(roots);
        // A documentation directory alone grants no page access.
        if (!admin) roots.removeIf(node -> number(node.get("moduleId")) == 341100L
                && ((List<?>) node.get("children")).isEmpty());
        return roots;
    }

    public Set<Long> roleModuleIds(Long userId) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT rm.module_id
                FROM sys_role_module rm
                JOIN sys_role r ON r.role_id = rm.role_id
                JOIN sys_user_role ur ON ur.role_id = rm.role_id
                JOIN sys_module m ON m.module_id = rm.module_id
                WHERE ur.user_id = ? AND m.status = '0'
                  AND r.status = '0' AND r.del_flag = '0'
                """, Long.class, userId));
    }

    public Map<String, Object> resolveContexts(Long tenantId, List<String> components) {
        String placeholders = String.join(",", java.util.Collections.nCopies(components.size(), "?"));
        List<Object> parameters = new ArrayList<>();
        parameters.add(tenantId);
        parameters.addAll(components);
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT module_id, module_name, component, perms, status
                FROM sys_module
                WHERE tenant_id = ? AND status = '0' AND component IN (
                """ + placeholders + ")", parameters.toArray()));
        Map<String, Object> contexts = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String component = String.valueOf(row.get("component"));
            if (contexts.putIfAbsent(component, row) != null) {
                throw new ApiException(409, "模块组件重复配置，请联系管理员：" + component);
            }
        }
        return contexts;
    }

    public List<Map<String, Object>> moduleRows(Long tenantId) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT module_id, tenant_id, parent_id, module_name, route_name, path, component, icon,
                       module_sort, hidden, perms, has_flow, flow_conditions, no_cache,
                       is_app, is_frame, query, redirect, status, create_time
                FROM sys_module WHERE tenant_id = ? AND module_id<>341805
                ORDER BY parent_id, module_sort, module_id
                """, tenantId));
        rows.forEach(row -> {row.put("flowConditions", normalizeFlowConditions(row.get("flowConditions")));row.put("permissionGroup",number(row.get("moduleId"))==ProjectSpacePermissions.MODULE);});
        return rows;
    }

    public List<Map<String, Object>> managementTree(Long tenantId) {
        List<Map<String, Object>> rows = moduleRows(tenantId);
        Map<Long, Map<String, Object>> nodes = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            long moduleId = number(row.get("moduleId"));
            String component = String.valueOf(row.getOrDefault("component", ""));
            Map<String, Object> node = new LinkedHashMap<>(row);
            node.put("key", "module:" + moduleId);
            node.put("nodeType", "module");
            node.put("menuType", "Layout".equals(component) || "ParentView".equals(component) ? "M" : "C");
            node.put("children", new ArrayList<Map<String, Object>>());
            nodes.put(moduleId, node);
        }

        List<Map<String, Object>> roots = new ArrayList<>();
        for (Map<String, Object> node : nodes.values()) {
            long parentId = number(node.get("parentId"));
            Map<String, Object> parent = nodes.get(parentId);
            if (parent == null || parentId == 0L) {
                roots.add(node);
            } else {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> children = (List<Map<String, Object>>) parent.get("children");
                children.add(node);
            }
        }

        for (Map<String, Object> node : nodes.values()) {
            long moduleId = number(node.get("moduleId"));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> children = (List<Map<String, Object>>) node.get("children");
            int index = 0;
            for (Map<String, Object> action : moduleActionService.allActions(moduleId)) {
                long groupId = ProjectSpacePermissions.group(moduleId, String.valueOf(action.get("actionCode")));
                Map<String, Object> group = nodes.getOrDefault(groupId, node);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> groupedChildren = (List<Map<String, Object>>) group.get("children");
                Map<String, Object> actionNode = new LinkedHashMap<>(action);
                actionNode.put("key", "action:" + moduleId + ":" + action.get("actionCode"));
                actionNode.put("nodeType", "action");
                actionNode.put("moduleName", group.get("moduleName"));
                actionNode.put("permissionGroupId", groupId);
                actionNode.put("menuType", "F");
                actionNode.put("moduleSort", 100000 + index++);
                actionNode.put("children", List.of());
                groupedChildren.add(actionNode);
            }
        }
        sortTree(roots);
        return roots;
    }

    public Map<String, Object> module(Long moduleId) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT module_id, tenant_id, parent_id, module_name, route_name, path, component, icon,
                       module_sort, hidden, perms, has_flow, flow_conditions, no_cache,
                       is_app, is_frame, query, redirect, status, create_time
                FROM sys_module WHERE module_id = ?
                """, moduleId));
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> result = rows.get(0);
        result.put("flowConditions", normalizeFlowConditions(result.get("flowConditions")));
        result.put("menuId", result.get("moduleId"));
        result.put("menuName", result.get("moduleName"));
        result.put("orderNum", result.get("moduleSort"));
        result.put("visible", number(result.get("hidden")) == 1 ? "1" : "0");
        result.put("isCache", number(result.get("noCache")) == 1 ? "1" : "0");
        String component = String.valueOf(result.getOrDefault("component", ""));
        result.put("menuType", "Layout".equals(component) || "ParentView".equals(component) ? "M" : "C");
        return result;
    }

    public Long create(Map<String, Object> body, Long tenantId) {
        validatePageComponent(body);
        Long moduleId = number(body.get("menuId"));
        if (moduleId == 0L) {
            moduleId = number(body.get("moduleId"));
        }
        if (moduleId == 0L) {
            moduleId = jdbc.queryForObject("SELECT COALESCE(MAX(module_id), 0) + 1 FROM sys_module", Long.class);
        }
        jdbc.update("""
                INSERT INTO sys_module (
                    module_id, tenant_id, parent_id, module_name, route_name, path,
                    component, icon, module_sort, hidden, perms, has_flow,
                    flow_conditions, no_cache, is_app, is_frame, query, redirect, status
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                moduleId,
                tenantId,
                number(body.get("parentId")),
                value(body.get("moduleName"), body.get("menuName"), "未命名模块"),
                value(body.get("routeName"), body.get("name"), "Module" + moduleId),
                value(body.get("path"), ""),
                value(body.get("component"), ""),
                value(body.get("icon"), ""),
                number(body.get("orderNum"), number(body.get("moduleSort"), 0L)),
                "1".equals(value(body.get("visible"), "0")) ? 1 : number(body.get("hidden"), 0L),
                value(body.get("perms"), ""),
                number(body.get("hasFlow"), 1L),
                normalizeFlowConditions(body.get("flowConditions")),
                "1".equals(value(body.get("isCache"), "0")) ? 1 : number(body.get("noCache"), 0L),
                value(body.get("isApp"), ""),
                value(body.get("isFrame"), ""),
                value(body.get("query"), ""),
                value(body.get("redirect"), ""),
                value(body.get("status"), "0")
        );
        moduleActionService.refreshModule(
                moduleId,
                value(body.get("perms"), ""),
                value(body.get("component"), "")
        );
        return moduleId;
    }

    public void update(Map<String, Object> body) {
        validatePageComponent(body);
        Long moduleId = number(body.get("menuId"), number(body.get("moduleId"), 0L));
        if(moduleId==ProjectSpacePermissions.MODULE)throw new ApiException(400,"项目空间为固定授权分组，请直接配置下级操作权限");
        Map<String, Object> existing = module(moduleId);
        if (existing == null) {
            return;
        }
        long hasFlow = body.containsKey("hasFlow")
                ? number(body.get("hasFlow"), 1L)
                : number(existing.get("hasFlow"), 1L);
        String flowConditions = body.containsKey("flowConditions")
                ? normalizeFlowConditions(body.get("flowConditions"))
                : normalizeFlowConditions(existing.get("flowConditions"));
        jdbc.update("""
                UPDATE sys_module SET parent_id = ?, module_name = ?, route_name = ?, path = ?,
                    component = ?, icon = ?, module_sort = ?, hidden = ?, perms = ?,
                    has_flow = ?, flow_conditions = ?, no_cache = ?, is_app = ?,
                    is_frame = ?, query = ?, redirect = ?, status = ?
                WHERE module_id = ?
                """,
                number(body.get("parentId"), 0L),
                value(body.get("moduleName"), body.get("menuName"), ""),
                value(body.get("routeName"), body.get("name"), ""),
                value(body.get("path"), ""),
                value(body.get("component"), ""),
                value(body.get("icon"), ""),
                number(body.get("orderNum"), number(body.get("moduleSort"), 0L)),
                "1".equals(value(body.get("visible"), "0")) ? 1 : number(body.get("hidden"), 0L),
                value(body.get("perms"), ""),
                hasFlow,
                flowConditions,
                "1".equals(value(body.get("isCache"), "0")) ? 1 : number(body.get("noCache"), 0L),
                value(body.get("isApp"), ""),
                value(body.get("isFrame"), ""),
                value(body.get("query"), ""),
                value(body.get("redirect"), ""),
                value(body.get("status"), "0"),
                moduleId
        );
        moduleActionService.refreshModule(
                moduleId,
                value(body.get("perms"), ""),
                value(body.get("component"), "")
        );
    }

    private void validatePageComponent(Map<String, Object> body) {
        String component = value(body.get("component"), "");
        if ("C".equals(body.get("menuType")) && (component.isBlank() || Set.of("Layout", "ParentView").contains(component))) {
            throw new ApiException(400, "页面类型须填写实际页面组件路径，不能使用目录组件Layout或ParentView");
        }
    }

    private String normalizeFlowConditions(Object value) {
        String raw = value == null ? "" : String.valueOf(value).trim();
        if (raw.isEmpty()) {
            return "";
        }
        if (raw.length() > 1 && raw.startsWith("\"") && raw.endsWith("\"")) {
            raw = raw.substring(1, raw.length() - 1);
        }
        raw = raw.replace("\\\\\"", "\"").replace("\\\"", "\"");
        try {
            JsonNode node = objectMapper.readTree(raw);
            return node.isArray() ? objectMapper.writeValueAsString(node) : raw;
        } catch (Exception ignored) {
            return raw;
        }
    }

    public void delete(Long moduleId) {
        Set<Long> moduleIds = new HashSet<>();
        moduleIds.add(moduleId);
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT module_id, parent_id FROM sys_module"
        ));
        boolean changed;
        do {
            changed = false;
            for (Map<String, Object> row : rows) {
                long currentId = number(row.get("moduleId"));
                long parentId = number(row.get("parentId"));
                if (moduleIds.contains(parentId) && moduleIds.add(currentId)) {
                    changed = true;
                }
            }
        } while (changed);

        if(moduleIds.contains(ProjectSpacePermissions.MODULE))throw new ApiException(400,"项目空间授权分组不能删除，请在角色模块中调整授权");

        for (Long id : moduleIds) {
            jdbc.update("DELETE FROM oa_module_action_flow WHERE module_id = ?", id);
            jdbc.update("DELETE FROM sys_role_module_action WHERE module_id = ?", id);
            jdbc.update("DELETE FROM sys_role_module WHERE module_id = ?", id);
            jdbc.update("DELETE FROM sys_dept_module WHERE module_id = ?", id);
            jdbc.update("DELETE FROM sys_module_action WHERE module_id = ?", id);
            jdbc.update("DELETE FROM sys_module WHERE module_id = ?", id);
        }
    }

    private boolean isAllowed(Map<String, Object> row, Set<String> permissions) {
        String perms = String.valueOf(row.getOrDefault("perms", ""));
        return perms.isBlank() || permissions.contains(perms) || permissions.contains("*:*:*");
    }

    private boolean isModuleAllowed(
            Map<String, Object> row,
            Long moduleId,
            Set<String> permissions,
            Set<Long> allowedModuleIds
    ) {
        if (!allowedModuleIds.isEmpty()) {
            return allowedModuleIds.contains(moduleId);
        }
        return isAllowed(row, permissions);
    }

    private Set<Long> expandAncestors(
            List<Map<String, Object>> rows,
            Set<Long> allowedModuleIds
    ) {
        if (allowedModuleIds.isEmpty()) {
            return Set.of();
        }
        Map<Long, Long> parents = new HashMap<>();
        for (Map<String, Object> row : rows) {
            parents.put(number(row.get("moduleId")), number(row.get("parentId")));
        }
        Set<Long> expanded = new HashSet<>(allowedModuleIds);
        for (Long moduleId : allowedModuleIds) {
            Long parentId = parents.get(moduleId);
            while (parentId != null && parentId != 0L && expanded.add(parentId)) {
                parentId = parents.get(parentId);
            }
        }
        return expanded;
    }

    private Set<Long> documentationDescendants(List<Map<String, Object>> rows) {
        Map<Long, Long> parents = new HashMap<>();
        for (Map<String, Object> row : rows)
            parents.put(number(row.get("moduleId")), number(row.get("parentId")));
        Set<Long> descendants = new HashSet<>();
        for (Long moduleId : parents.keySet()) {
            Long parent = parents.get(moduleId);
            Set<Long> visited = new HashSet<>();
            while (parent != null && parent != 0L && visited.add(parent)) {
                if (parent == 341100L) {
                    descendants.add(moduleId);
                    break;
                }
                parent = parents.get(parent);
            }
        }
        return descendants;
    }

    private void sortTree(List<Map<String, Object>> nodes) {
        nodes.sort(Comparator.comparingLong(node -> number(node.get("moduleSort"))));
        for (Map<String, Object> node : nodes) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> children = (List<Map<String, Object>>) node.get("children");
            if (!children.isEmpty()) {
                node.put("alwaysShow", true);
                sortTree(children);
            }
        }
    }

    private long number(Object value) {
        return number(value, 0L);
    }

    private long number(Object value, long defaultValue) {
        try {
            return value instanceof Number number
                    ? number.longValue()
                    : Long.parseLong(String.valueOf(value));
        } catch (Exception ignored) {
            return defaultValue;
        }
    }

    private String value(Object... candidates) {
        String fallback = "";
        for (int index = 0; index < candidates.length; index++) {
            Object candidate = candidates[index];
            if (index == candidates.length - 1) {
                fallback = String.valueOf(candidate);
            } else if (candidate != null && !String.valueOf(candidate).isBlank()) {
                return String.valueOf(candidate);
            }
        }
        return fallback;
    }

    private boolean text(Object value) {
        return value != null && !String.valueOf(value).isBlank();
    }
}
