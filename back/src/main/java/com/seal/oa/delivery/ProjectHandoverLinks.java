package com.seal.oa.delivery;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.recruitment.RecruitmentService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;

@Service
public class ProjectHandoverLinks {
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.delivery.ProjectBusinessEligibility businessProjects;
    public static final Set<String> APPROVED=Set.of("approved","confirmed");
    private final RecruitmentService db;
    private final ObjectProvider<DeliveryProjectService> projects;
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.workflow.WorkflowHandlingService handling;
    public ProjectHandoverLinks(RecruitmentService db,ObjectProvider<DeliveryProjectService> projects){this.db=db;this.projects=projects;}
    public long root(Map<String,Object> h){return num(h.get("sourceId"))>0?num(h.get("sourceId")):num(h.get("id"));}
    public int version(Map<String,Object> h){return (int)Math.max(1,Math.max(num(h.get("sourceVersionNo")),num(h.get("versionNo"))));}
    public Map<String,Object> link(long project){var rows=db.rows("SELECT * FROM oa_project_handover_link WHERE project_id=?",project);return rows.isEmpty()?Map.of():rows.get(0);}
    public Map<String,Object> approved(long id,long contract,long tenant){
        var rows=db.rows("SELECT * FROM oa_project_handover WHERE id=? AND contract_id=? AND tenant_id=? AND deleted=0",id,contract,tenant);
        if(rows.isEmpty()||!APPROVED.contains(text(rows.get(0).get("status"))))throw new ApiException(409,"请选择同一合同下已审批通过的交接单");
        return rows.get(0);
    }
    @Transactional public void attach(long project,long handover,long contract,long manager){
        var p=db.one("SELECT id,tenant_id,contract_id,manager_user_id FROM oa_delivery_project WHERE id=? FOR UPDATE",project);
        if(num(p.get("tenantId"))!=db.system().requireCurrentUser().tenantId()||num(p.get("contractId"))!=contract||num(p.get("managerUserId"))!=manager)throw new ApiException(409,"项目与交接单的合同或负责人信息不一致");
        if(!link(project).isEmpty()||db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_handover WHERE project_id=?",Integer.class,project)>0)throw new ApiException(409,"该项目已关联交接单，每个项目只能关联一张交接单");
        businessProjects.require(project,num(p.get("tenantId")));
        var h=approved(handover,contract,num(p.get("tenantId")));
        db.jdbc().update("INSERT INTO oa_project_handover_link(project_id,tenant_id,handover_id,handover_source_id,version_no,snapshot_json,create_by) VALUES(?,?,?,?,?,?,?)",project,p.get("tenantId"),handover,root(h),version(h),db.json(h),AuthContext.userId());
    }
    /** Frozen content belongs to this project; source changes never overwrite an adopted version. */
    public List<Map<String,Object>> rows(long project){
        var adopted=link(project);
        if(adopted.isEmpty())return db.rows("SELECT * FROM oa_project_handover WHERE project_id=? ORDER BY version_no DESC,id DESC",project);
        var snapshot=db.object(adopted.get("snapshotJson"));
        snapshot.put("versionNo",adopted.get("versionNo"));snapshot.put("sourceId",adopted.get("handoverSourceId"));snapshot.put("sourceVersionNo",adopted.get("versionNo"));snapshot.put("linkedProjectId",project);snapshot.put("adopted",true);
        var history=db.rows("SELECT * FROM oa_project_handover WHERE tenant_id=? AND COALESCE(source_id,id)=? AND source_version_no<? AND status IN ('approved','confirmed') ORDER BY source_version_no DESC,id DESC",adopted.get("tenantId"),adopted.get("handoverSourceId"),adopted.get("versionNo"));
        var out=new ArrayList<Map<String,Object>>(db.rows("SELECT * FROM oa_project_handover WHERE project_id=? AND COALESCE(source_id,id)=? AND source_version_no>? AND status NOT IN ('approved','confirmed') ORDER BY source_version_no DESC,id DESC",project,adopted.get("handoverSourceId"),adopted.get("versionNo")));out.add(snapshot);
        for(var h:history){h.put("versionNo",version(h));h.put("linkedProjectId",project);h.put("adopted",false);out.add(h);}
        return out;
    }
    /** Only publish status/version for the visible page. Never copy the handover form into list rows. */
    public void addListProgress(long tenant,List<Map<String,Object>> projects) {
        if(projects.isEmpty())return;
        var ids=new LinkedHashMap<Long,Map<String,Object>>();
        for(var project:projects)ids.put(num(project.get("id")),project);
        String marks=String.join(",",Collections.nCopies(ids.size(),"?"));
        var params=new ArrayList<Object>();params.add(tenant);params.addAll(ids.keySet());
        var links=new HashMap<Long,Map<String,Object>>();
        for(var link:db.rows("""
                SELECT l.project_id,l.version_no,l.handover_source_id,l.snapshot_json,h.status
                FROM oa_project_handover_link l LEFT JOIN oa_project_handover h ON h.id=l.handover_id AND h.tenant_id=l.tenant_id
                WHERE l.tenant_id=? AND l.project_id IN (%s)
                """.formatted(marks),params.toArray())) {
            link.put("status",db.object(link.remove("snapshotJson")).getOrDefault("status",link.get("status")));
            links.put(num(link.get("projectId")),link);
        }
        var records=new HashMap<Long,List<Map<String,Object>>>();
        for(var h:db.rows("""
                SELECT id,project_id,source_id,source_version_no,version_no,status FROM oa_project_handover
                WHERE tenant_id=? AND project_id IN (%s) ORDER BY version_no DESC,id DESC
                """.formatted(marks),params.toArray())) {
            long id=num(h.get("projectId"));var link=links.get(id);
            if(link!=null && (root(h)!=num(link.get("handoverSourceId")) || num(h.get("sourceVersionNo"))<=num(link.get("versionNo"))
                    || APPROVED.contains(text(h.get("status")))))continue;
            records.computeIfAbsent(id,k->new ArrayList<>()).add(h);
        }
        links.forEach((id,link)->records.computeIfAbsent(id,k->new ArrayList<>()).add(link));
        ids.forEach((id,p)->{
            var history=records.getOrDefault(id,List.of());
            p.put("handoverStatus",history.isEmpty()?"missing":history.get(0).get("status"));
            p.put("handoverVersion",history.isEmpty()?0:history.get(0).get("versionNo"));
            p.put("confirmedHandoverVersion",history.stream().filter(h->APPROVED.contains(text(h.get("status"))))
                    .map(h->h.get("versionNo")).findFirst().orElse(0));
        });
    }
    public Map<String,Object> effective(long project){return rows(project).stream().filter(h->APPROVED.contains(text(h.get("status")))).findFirst().orElse(Map.of());}
    public List<Map<String,Object>> visibleProjects(Map<String,Object> handover){return visibleProjects(handover,false);}
    public List<Map<String,Object>> visibleProjects(Map<String,Object> handover,boolean history){
        var candidates=new ArrayList<>(db.rows("""
                SELECT p.id,p.name,p.code,p.status,p.service_type,l.handover_id,l.version_no,p.manager_user_id,manager.nick_name AS manager_name,
                    p.handler_user_id,handler.nick_name AS handler_name FROM oa_project_handover_link l
                JOIN oa_delivery_project p ON p.id=l.project_id AND p.tenant_id=l.tenant_id
                LEFT JOIN sys_user manager ON manager.user_id=p.manager_user_id AND manager.tenant_id=p.tenant_id
                LEFT JOIN sys_user handler ON handler.user_id=p.handler_user_id AND handler.tenant_id=p.tenant_id
                WHERE l.tenant_id=? AND l.handover_source_id=? AND p.deleted=0 AND (p.status NOT IN ('completed','cancelled') OR ?=1) ORDER BY p.create_time DESC,p.id DESC
                """,handover.get("tenantId"),root(handover),history?1:0));
        // Rows written by old in-flight workflows may not have an adopted link yet.
        long origin=num(handover.get("projectId"));
        if(origin>0&&candidates.stream().noneMatch(p->num(p.get("id"))==origin))candidates.addAll(db.rows("""
                SELECT p.id,p.name,p.code,p.status,p.service_type,? AS handover_id,? AS version_no,p.manager_user_id,manager.nick_name AS manager_name,
                    p.handler_user_id,handler.nick_name AS handler_name FROM oa_delivery_project p
                LEFT JOIN sys_user manager ON manager.user_id=p.manager_user_id AND manager.tenant_id=p.tenant_id
                LEFT JOIN sys_user handler ON handler.user_id=p.handler_user_id AND handler.tenant_id=p.tenant_id
                WHERE p.id=? AND p.tenant_id=? AND p.deleted=0 AND (p.status NOT IN ('completed','cancelled') OR ?=1)
                """,handover.get("id"),version(handover),origin,handover.get("tenantId"),history?1:0));
        var eligible=history?Set.<Long>of():businessProjects.ids(num(handover.get("tenantId")));
        return candidates.stream().filter(p->history||eligible.contains(num(p.get("id")))).filter(p->projects.getObject().canReadHandoverProject(num(p.get("id"))))
                .peek(p->p.put("executionProgress",handling.projectProgress(num(p.get("id")),num(handover.get("tenantId"))))).toList();
    }
    public void decorate(Map<String,Object> handover){
        handover.put("sourceId",root(handover));handover.put("sourceVersionNo",version(handover));
        var related=visibleProjects(handover);handover.put("linkedProjects",related);handover.put("projectCount",related.size());
        handover.put("activeProjectCount",related.stream().filter(p->!Set.of("completed","cancelled").contains(text(p.get("status")))).count());
        handover.put("completedProjectCount",related.stream().filter(p->"completed".equals(p.get("status"))).count());
        handover.put("cancelledProjectCount",related.stream().filter(p->"cancelled".equals(p.get("status"))).count());
    }
    public boolean canViewRecord(long handover,long user){
        if(user!=AuthContext.userId())return false;
        return db.rows("SELECT project_id FROM oa_project_handover_link WHERE handover_id=? AND tenant_id=?",handover,db.system().requireCurrentUser().tenantId()).stream().anyMatch(l->projects.getObject().canReadHandoverProject(num(l.get("projectId"))));
    }
    /** Legacy project-specific flows can finish; their result updates only that project's adoption. */
    public void freezeLegacy(long project,long handover){
        var h=db.one("SELECT * FROM oa_project_handover WHERE id=? AND project_id=?",handover,project);
        if(!APPROVED.contains(text(h.get("status"))))return;
        var old=link(project);
        if(old.isEmpty())db.jdbc().update("INSERT INTO oa_project_handover_link(project_id,tenant_id,handover_id,handover_source_id,version_no,snapshot_json,create_by) VALUES(?,?,?,?,?,?,?)",project,h.get("tenantId"),handover,root(h),version(h),db.json(h),AuthContext.userId());
        else if(num(old.get("handoverSourceId"))==root(h)||num(h.get("projectId"))==project)db.jdbc().update("UPDATE oa_project_handover_link SET handover_id=?,handover_source_id=?,version_no=?,snapshot_json=? WHERE project_id=?",handover,root(h),version(h),db.json(h),project);
    }
}
