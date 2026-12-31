package com.seal.oa.oa;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.delivery.DeliveryProjectService;
import com.seal.oa.delivery.ProjectSpaceService;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.SystemService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;

/** Page-level contract guidance shares the destination's authorization and stable contract identity. */
@Service @Transactional(readOnly=true)
public class ContractListGuidanceService {
    private final SystemService system;
    private final PersonalWorkspaceService personal;
    private final DeliveryProjectService projects;
    private final ProjectSpaceService handovers;
    private final RecruitmentService db;
    public ContractListGuidanceService(SystemService system,PersonalWorkspaceService personal,DeliveryProjectService projects,ProjectSpaceService handovers,RecruitmentService db){this.system=system;this.personal=personal;this.projects=projects;this.handovers=handovers;this.db=db;}
    private String perspective(){
        long actor=AuthContext.userId();
        if(system.hasModuleAccess(actor,341802)&&(system.hasModuleAction(actor,341802,"view_projects")||system.hasModuleAction(actor,341802,"view_department")))return "overview";
        if(system.hasModuleAccess(actor,341207))return "customer";
        if(system.hasModuleAccess(actor,341804))return "delivery";
        if(system.hasModuleAccess(actor,341306))return "recruitment";
        return "";
    }
    public List<Map<String,Object>> visibleProjects(Collection<Long> ids) {
        String area=perspective();
        return area.isEmpty()?List.of():area.equals("overview")?projects.visibleContractProjects(ids):personal.visibleContractProjects(area,ids);
    }
    public void enrich(List<Map<String,Object>> rows){
        if(rows.isEmpty())return;
        var ids=new LinkedHashSet<Long>();rows.forEach(row->ids.add(num(row.get("id"))));
        String area=perspective();Map<Long,Long> counts=area.isEmpty()?Map.of():area.equals("overview")?projects.contractProjectCounts(ids):personal.contractProjectCounts(area,ids);
        var blocked=handovers.handoverCreationBlocks(ids);long actor=AuthContext.userId();
        boolean create=system.hasModuleAccess(actor,341807)&&system.hasModuleAction(actor,341807,"add"),edit=create&&system.hasModuleAction(actor,341807,"edit");
        var drafts=new HashMap<Long,List<Long>>();
        if(create){
            var args=new ArrayList<Object>();args.add(system.requireCurrentUser().tenantId());args.addAll(ids);if(!system.isSuperAdminIdentity(actor))args.add(actor);
            for(var draft:db.rows("SELECT id,contract_id FROM oa_project_handover WHERE tenant_id=? AND deleted=0 AND status='draft' AND contract_id IN ("+String.join(",",Collections.nCopies(ids.size(),"?"))+")"+(system.isSuperAdminIdentity(actor)?"":" AND create_by=?")+" ORDER BY create_time DESC,id DESC",args.toArray()))drafts.computeIfAbsent(num(draft.get("contractId")),key->new ArrayList<>()).add(num(draft.get("id")));
        }
        for(var row:rows){
            long id=num(row.get("id"));String reason=blocked.getOrDefault(id,"合同不存在或无权访问");var existing=drafts.getOrDefault(id,List.of());
            row.put("projectPerspective",area);row.put("canViewProjects",!area.isEmpty());row.put("projectCount",counts.getOrDefault(id,0L));
            row.put("handoverCreatePermission",create);row.put("canCreateHandover",reason.isBlank());row.put("handoverBlockedReason",reason);
            row.put("handoverDraftCount",reason.isBlank()?existing.size():0);row.put("handoverDraftId",reason.isBlank()&&edit&&!existing.isEmpty()?existing.get(0):0L);
        }
    }
}
