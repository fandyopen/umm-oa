package com.seal.oa.delivery;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.recruitment.RecruitmentService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;

@Service
public class ProjectRecordLifecycleService {
    private final RecruitmentService db;
    public ProjectRecordLifecycleService(RecruitmentService db){this.db=db;}
    private String table(boolean handover){return handover?"oa_project_handover":"oa_delivery_project";}
    private long module(boolean handover){return handover?341807:341802;}
    private Map<String,Object> record(boolean handover,long id){
        return db.one("SELECT * FROM "+table(handover)+" WHERE id=? AND tenant_id=? AND deleted=0 FOR UPDATE",id,db.system().requireCurrentUser().tenantId());
    }
    public boolean canRemove(boolean handover,Map<String,Object> row){
        long user=AuthContext.userId();
        return Set.of("draft","cancelled","void").contains(text(row.get("status")))
                && (num(row.get("createBy"))==user||db.system().isSuperAdminIdentity(user))
                && db.system().hasModuleAction(user,module(handover),"remove");
    }
    private void authorize(boolean handover,Map<String,Object> row){
        if(!canRemove(handover,row))throw new ApiException(403,"仅有删除权限的创建人或超级管理员可删除草稿、已取消记录");
        if(db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE id=? AND status='running'",Integer.class,row.get("workflowRequestId"))>0)
            throw new ApiException(409,"该记录仍在流程中，请先撤回或完成流程");
        if(handover&&db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_handover_link WHERE handover_id=? OR handover_source_id=?",Integer.class,row.get("id"),row.get("id"))>0)
            throw new ApiException(409,"交接单已被项目采用，须保留采用版本及关联记录，不能在此删除");
    }
    /** Inspect actual foreign keys, including tables added by later business modules. */
    private List<Map<String,Object>> references(boolean handover,long id) {
        var refs=new ArrayList<Map<String,Object>>();var seen=new HashSet<String>();String parent=table(handover);
        try(var connection=db.jdbc().getDataSource().getConnection()){
            boolean mysql=connection.getMetaData().getDatabaseProductName().equals("MySQL");
            try(var keys=connection.getMetaData().getExportedKeys(mysql?connection.getCatalog():null,mysql?null:connection.getSchema(),parent)){
                while(keys.next()){
                    String child=keys.getString("FKTABLE_NAME"),column=keys.getString("FKCOLUMN_NAME");
                    if(!child.matches("[A-Za-z0-9_]+")||!column.matches("[A-Za-z0-9_]+")||!seen.add(child+"."+column))continue;
                    if(!handover&&"oa_delivery_project_event".equals(child))continue;
                    long count=db.jdbc().queryForObject("SELECT COUNT(*) FROM "+child+" WHERE "+column+"=?"+(child.equals(parent)?" AND id<>?":""),Long.class,child.equals(parent)?new Object[]{id,id}:new Object[]{id});
                    if(count>0)refs.add(Map.of("table",child,"count",count));
                }
            }
            // Some older modules store their project reference without declaring a database foreign key.
            String schema=mysql?connection.getCatalog():connection.getSchema();
            for(var ref:db.rows("SELECT table_name,column_name FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name) LIKE 'oa_%' AND LOWER(column_name) IN ("+(handover?"'handover_id','handover_source_id'":"'project_id'")+")",schema)){
                String child=text(ref.get("tableName")),column=text(ref.get("columnName"));
                if(!child.matches("[A-Za-z0-9_]+")||!column.matches("[A-Za-z0-9_]+")||!seen.add(child+"."+column)||!handover&&"oa_delivery_project_event".equals(child))continue;
                long count=db.jdbc().queryForObject("SELECT COUNT(*) FROM "+child+" WHERE "+column+"=?",Long.class,id);
                if(count>0)refs.add(Map.of("table",child,"count",count));
            }
        }catch(java.sql.SQLException e){throw new ApiException(500,"读取关联关系失败，请重试");}
        return refs;
    }
    @Transactional public Map<String,Object> preview(boolean handover,long id){
        var row=record(handover,id);authorize(handover,row);var refs=references(handover,id);
        // Saving any draft also saves its commission preference. It is part of that draft and cascades with it.
        if(!handover && "draft".equals(row.get("status")))
            refs.removeIf(ref -> "oa_project_commission_selection".equalsIgnoreCase(text(ref.get("table"))));
        if(handover){long versions=db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_handover WHERE source_id=? AND id<>?",Long.class,id,id);if(versions>0)refs.add(Map.of("table","oa_project_handover","count",versions));}
        boolean history=num(row.get("workflowRequestId"))>0||num(row.get("reviewRequestId"))>0||num(row.get("assignmentRequestId"))>0||row.get("submitTime")!=null;
        if(!handover)history|=db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_delivery_project_event WHERE project_id=? AND event_type NOT IN ('add','edit','draft_save','status')",Integer.class,id)>0;
        return Map.of("id",id,"revision",row.get("revision"),"mode",history||!refs.isEmpty()?"logical":"physical","references",refs,"hasHistory",history);
    }
    @Transactional public Map<String,Object> remove(boolean handover,long id,Map<String,Object> body){
        var row=record(handover,id);db.revision(row,body);var plan=preview(handover,id);
        if(!Objects.equals(body.get("mode"),plan.get("mode")))throw new ApiException(409,"关联情况已变化，请重新确认删除方式");
        if(!handover)db.jdbc().update("UPDATE oa_todo SET status='cancelled' WHERE tenant_id=? AND business_type='deliveryProjectLaunch' AND business_id=? AND status='todo'",row.get("tenantId"),id);
        if("physical".equals(plan.get("mode"))){
            if(!handover){db.jdbc().update("DELETE FROM oa_project_handover_link WHERE project_id=?",id);db.jdbc().update("DELETE FROM oa_delivery_project_event WHERE project_id=?",id);}
            db.jdbc().update("DELETE FROM "+table(handover)+" WHERE id=? AND tenant_id=?",id,row.get("tenantId"));
        }else db.jdbc().update("UPDATE "+table(handover)+" SET deleted=1,revision=revision+1 WHERE id=? AND tenant_id=?",id,row.get("tenantId"));
        return plan;
    }
    @Transactional public void cancelHandover(long id,Map<String,Object> body){
        var row=record(true,id);db.revision(row,body);long user=AuthContext.userId();
        if(!db.system().hasModuleAction(user,341807,"cancel")||num(row.get("createBy"))!=user&&!db.system().isSuperAdminIdentity(user))throw new ApiException(403,"没有取消此交接单的权限");
        if(!Set.of("draft","rejected","withdrawn").contains(text(row.get("status"))))throw new ApiException(409,"仅未生效且不在审批中的交接单可取消");
        if(db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE id=? AND status='running'",Integer.class,row.get("workflowRequestId"))>0)throw new ApiException(409,"交接单仍在审批中，请先撤回");
        if(db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_handover_link WHERE handover_id=? OR handover_source_id=?",Integer.class,id,id)>0)throw new ApiException(409,"交接单已被项目采用，不能取消");
        db.jdbc().update("UPDATE oa_project_handover SET status='cancelled',revision=revision+1 WHERE id=?",id);
    }
}
