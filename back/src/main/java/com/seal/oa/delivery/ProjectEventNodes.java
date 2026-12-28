package com.seal.oa.delivery;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.recruitment.RecruitmentService;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.*;

import static com.seal.oa.recruitment.RecruitmentService.num;
import static com.seal.oa.recruitment.RecruitmentService.text;

/** Manual milestones are separate from the automatic project activity log. */
@Repository
class ProjectEventNodes {
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
            .withResolverStyle(ResolverStyle.STRICT);
    private final RecruitmentService db;

    ProjectEventNodes(RecruitmentService db) { this.db = db; }

    List<Map<String,Object>> list(long project) {
        var rows = db.rows("""
                SELECT n.id,n.parent_id,n.node_name,n.event_at,n.event_type,n.status,n.remark,n.revision,
                       u.nick_name AS creator_name
                FROM oa_project_event_node n LEFT JOIN sys_user u ON u.user_id=n.create_by
                WHERE n.project_id=? ORDER BY n.event_at,n.id
                """, project);
        for (var row : rows) {
            Object at = row.get("eventAt");
            var local = at instanceof java.sql.Timestamp timestamp ? timestamp.toLocalDateTime() : (LocalDateTime) at;
            row.put("eventAt", local.format(FORMAT));
        }
        return rows;
    }

    // Caller holds the project row lock. Read the current tree under lock for concurrent moves/deletes.
    private Map<Long,Long> parents(long project, Long id, long revision) {
        var parents = new HashMap<Long,Long>();
        for (var row : db.rows("SELECT id,parent_id,revision FROM oa_project_event_node WHERE project_id=? FOR UPDATE", project)) {
            long key = num(row.get("id"));
            if (id != null && id == key && num(row.get("revision")) != revision)
                throw new ApiException(409, "该事件已被修改，请刷新后重试");
            parents.put(key, num(row.get("parentId")));
        }
        if (id != null && !parents.containsKey(id)) throw new ApiException(404, "当前项目中找不到该事件节点");
        return parents;
    }

    long save(long project, Long id, Map<String,Object> body) {
        String name = field(body, "nodeName", "节点名称", 120);
        String type = field(body, "eventType", "事件类型", 32);
        String status = text(body.get("status"));
        if (!Set.of("planned", "doing", "done").contains(status)) throw new ApiException(400, "请选择节点状态");
        String remark = text(body.get("remark"));
        if (remark.length() > 1000) throw new ApiException(400, "节点说明不能超过1000字");
        LocalDateTime at;
        try {
            at = LocalDateTime.parse(text(body.get("eventAt")), FORMAT);
            if (at.getYear() < 1000 || at.getYear() > 9999) throw new ApiException(400, "事件年份无效");
        } catch (DateTimeParseException ex) {
            throw new ApiException(400, "请填写有效的事件日期和时间");
        }
        long parent = num(body.get("parentId"));
        Map<Long,Long> tree = parents(project, id, num(body.get("revision")));
        var visited = new HashSet<Long>();
        if (id != null) visited.add(id);
        for (long cursor = parent; cursor != 0; cursor = tree.get(cursor)) {
            if (!tree.containsKey(cursor)) throw new ApiException(400, "请选择当前项目中存在的上级节点");
            if (!visited.add(cursor)) throw new ApiException(400, "不能将自身或下级节点设为上级节点");
        }
        long actor = AuthContext.userId();
        if (id == null) {
            return db.insert("""
                    INSERT INTO oa_project_event_node(project_id,parent_id,node_name,event_at,event_type,status,remark,create_by,update_by)
                    VALUES (?,?,?,?,?,?,?,?,?)
                    """, project, parent == 0 ? null : parent, name, at, type, status, remark, actor, actor);
        }
        db.jdbc().update("""
                UPDATE oa_project_event_node SET parent_id=?,node_name=?,event_at=?,event_type=?,status=?,remark=?,
                       update_by=?,update_time=CURRENT_TIMESTAMP,revision=revision+1 WHERE id=? AND project_id=?
                """, parent == 0 ? null : parent, name, at, type, status, remark, actor, id, project);
        return id;
    }

    void delete(long project, long id, long revision) {
        if (parents(project,id,revision).containsValue(id))
            throw new ApiException(409, "该节点下仍有子节点，请先移走或删除子节点");
        db.jdbc().update("DELETE FROM oa_project_event_node WHERE id=? AND project_id=?", id, project);
    }

    private String field(Map<String,Object> body, String key, String label, int max) {
        String value = text(body.get(key));
        if (!(body.get(key) instanceof String) || value.isBlank() || value.length() > max)
            throw new ApiException(400, label + "必填，且不能超过" + max + "字");
        return value;
    }
}
