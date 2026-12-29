package com.seal.oa.delivery;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.JdbcMaps;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/** A task follows the handover selected for this project, never the latest one on its contract. */
@Service
public class WorkflowProjectHandover {
    private static final String SNAPSHOT = "_workflowHandover";
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ObjectProvider<ProjectSpaceAccessService> access;

    public WorkflowProjectHandover(JdbcTemplate jdbc, ObjectMapper json, ObjectProvider<ProjectSpaceAccessService> access) {
        this.jdbc = jdbc;
        this.json = json;
        this.access = access;
    }

    private Map<String,Object> object(Object raw) {
        if (raw instanceof Map<?,?> map) {
            var result = new LinkedHashMap<String,Object>();
            map.forEach((k,v) -> result.put(String.valueOf(k),v));
            return result;
        }
        if (raw instanceof String text && !text.isBlank()) {
            try { return Objects.requireNonNullElse(json.readValue(text, new TypeReference<Map<String,Object>>() {}), Map.of()); }
            catch (java.io.IOException ignored) { /* An unreadable old snapshot must not block processing. */ }
        }
        return Map.of();
    }
    private long id(Object raw) {
        try { return Long.parseLong(String.valueOf(raw)); } catch (NumberFormatException ignored) { return 0; }
    }
    private Map<String,Object> sheet(Map<String,Object> source, long version) {
        var data = object(source.getOrDefault("data",source.get("dataJson")));
        if (data.isEmpty()) return Map.of();
        var result = new LinkedHashMap<String,Object>();
        result.put("id",source.get("id"));
        result.put("title",source.get("title"));
        result.put("versionNo",Math.max(version,Math.max(id(source.get("versionNo")),id(source.get("sourceVersionNo")))));
        result.put("data",data);
        return result;
    }
    private Map<String,Object> adopted(long tenant, long project) {
        if (project <= 0) return Map.of();
        var links = jdbc.queryForList("""
                SELECT snapshot_json,version_no FROM oa_project_handover_link WHERE tenant_id=? AND project_id=?
                """,tenant,project);
        if (!links.isEmpty()) {
            var link = links.get(0);
            return sheet(object(link.get("snapshot_json")),id(link.get("version_no")));
        }
        // Old projects may predate the adoption table.
        var legacy = jdbc.queryForList("""
                SELECT id,title,version_no,data_json FROM oa_project_handover
                WHERE tenant_id=? AND project_id=? AND deleted=0 AND status IN ('approved','confirmed')
                ORDER BY version_no DESC,id DESC LIMIT 1
                """,tenant,project);
        return legacy.isEmpty() ? Map.of() : sheet(JdbcMaps.camelCase(legacy).get(0),0);
    }
    private Map<String,Object> resolve(long tenant, String handler, Map<String,Object> payload) {
        if ("delivery.project.add".equals(handler)) return sheet(object(payload.get("handoverSnapshot")),0);
        if (handler.startsWith("delivery.handover.") || "delivery.space.handover".equals(handler)) {
            var rows = jdbc.queryForList("""
                    SELECT id,title,version_no,source_version_no,data_json FROM oa_project_handover
                    WHERE tenant_id=? AND id=? AND deleted=0
                    """,tenant,id(payload.get("handoverId")));
            if (rows.isEmpty()) return Map.of();
            var h = JdbcMaps.camelCase(rows).get(0);
            if (!object(payload.get("handoverData")).isEmpty()) h.put("data",payload.get("handoverData"));
            return sheet(h,0);
        }
        return adopted(tenant,id(payload.get("projectId")));
    }

    /** Called after the action handler has validated project ownership and the selected version. */
    public void freeze(long actor, String handler, Map<String,Object> payload) {
        payload.remove(SNAPSHOT);
        if ("delivery.project.add".equals(handler) || handler.startsWith("delivery.handover.")) return;
        if (handler.startsWith("delivery.project.") || Set.of("delivery.recruit.staff","delivery.space.handover").contains(handler)) {
            long tenant = jdbc.queryForObject("SELECT tenant_id FROM sys_user WHERE user_id=?",Long.class,actor);
            payload.put(SNAPSHOT,resolve(tenant,handler,payload));
        }
    }
    private Map<String,Object> project(long tenant,long project) {
        if (project <= 0) return Map.of();
        var rows = jdbc.queryForList("""
                SELECT p.id,p.tenant_id,p.name,p.manager_user_id,p.handler_user_id,
                       m.nick_name AS manager_name,m.dept_id AS manager_dept_id,u.nick_name AS handler_name
                FROM oa_delivery_project p
                LEFT JOIN sys_user m ON m.user_id=p.manager_user_id AND m.tenant_id=p.tenant_id
                LEFT JOIN sys_user u ON u.user_id=p.handler_user_id AND u.tenant_id=p.tenant_id
                WHERE p.tenant_id=? AND p.id=? AND p.deleted=0
                """,tenant,project);
        return rows.isEmpty() ? Map.of() : JdbcMaps.camelCase(rows).get(0);
    }
    private Map<String,Object> present(long tenant,String handler,Map<String,Object> payload,long projectId,boolean notice) {
        var frozen = payload.containsKey(SNAPSHOT) ? object(payload.get(SNAPSHOT)) : resolve(tenant,handler,payload);
        if (frozen.isEmpty()) return Map.of("missing",true);
        var view = new LinkedHashMap<>(frozen);
        var project = project(tenant,projectId);
        if (!project.isEmpty()) view.put("project",Map.of(
                "name",Objects.toString(project.get("name"),""),
                "managerName",Objects.toString(project.get("managerName"),""),
                "handlerName",Objects.toString(project.get("handlerName"),"")));
        if (notice && (project.isEmpty() || !access.getObject().canView(project,AuthContext.userId(),"view_handover"))) {
            // A CC alone is not a grant to read banking, billing, contract or personal details.
            var summary = new LinkedHashMap<>(object(view.get("data")));
            summary.keySet().retainAll(Set.of("serviceTypeLabel","positions","requirements","location"));
            if (summary.get("positions") instanceof List<?> positions) {
                summary.put("positions",positions.stream().map(this::object).map(position ->
                        Map.of("name",Objects.toString(position.get("name"),""),"count",id(position.get("count")))).toList());
            }
            view.put("data",summary);
            view.put("summaryOnly",true);
            view.remove("project");
        }
        return view;
    }

    public Map<String,Object> forTask(long tenant,String handler,Map<String,Object> payload) {
        if (!handler.startsWith("delivery.project.") && !Set.of("delivery.space.handover","delivery.recruit.staff").contains(handler))
            return Map.of();
        long project = id(payload.get("delivery.project.add".equals(handler) ? "draftProjectId" : "projectId"));
        return present(tenant,handler,payload,project,false);
    }

    /** Only the authorized recipient's stored notice can supply the request ID and matching link. */
    public Map<String,Object> forNotice(long tenant,String source,long sourceId,Map<String,Object> link) {
        if (Set.of("deliveryProjectLaunch","deliveryProject").contains(source))
            return present(tenant,source,Map.of("projectId",sourceId),sourceId,true);
        if (!"workflowNode".equals(source) || link.isEmpty()) return Map.of();
        var rows = jdbc.queryForList("""
                SELECT handler_key,payload_json,result_json FROM oa_workflow_request
                WHERE tenant_id=? AND id=? AND module_id IN (341802,341305,341807)
                """,tenant,sourceId);
        if (rows.isEmpty()) return Map.of();
        var r = rows.get(0);
        var payload = object(r.get("payload_json"));
        long project = id(payload.get("delivery.project.add".equals(r.get("handler_key")) ? "draftProjectId" : "projectId"));
        if (project == 0) project = id(object(r.get("result_json")).get("projectId"));
        long handover = id(payload.get("handoverId"));
        boolean matchesProject = project > 0 && ("/delivery/projects/"+project+"/space").equals(link.get("path"));
        boolean matchesSheet = handover > 0 && "/delivery/handovers".equals(link.get("path"))
                && id(object(link.get("query")).get("handoverId")) == handover;
        if (!matchesProject && !matchesSheet) return Map.of();
        return present(tenant,String.valueOf(r.get("handler_key")),payload,project,true);
    }
}
