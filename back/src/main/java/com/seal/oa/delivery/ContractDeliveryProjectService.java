package com.seal.oa.delivery;

import com.seal.oa.common.JdbcMaps;
import com.seal.oa.common.JdbcGeneratedKeys;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.PreparedStatement;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The contract lock serializes signing, startup reconciliation and manual project creation. */
@Service
public class ContractDeliveryProjectService {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final com.seal.oa.oa.ContractServiceConfiguration configurations;
    private final ProjectServiceConfiguration projectConfigurations;

    public ContractDeliveryProjectService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,com.seal.oa.oa.ContractServiceConfiguration configurations,ProjectServiceConfiguration projectConfigurations) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.configurations=configurations;this.projectConfigurations=projectConfigurations;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void reconcileSignedContracts() {
        clearLegacyAutomaticManagers();
        List<Long> ids = jdbc.queryForList("""
                SELECT c.id FROM oa_crm_contract c
                WHERE c.effective_version>0 AND c.deleted=0 AND c.status NOT IN ('completed','cancelled','void','terminated')
                    AND NOT EXISTS(SELECT 1 FROM oa_delivery_project p WHERE p.contract_id=c.id)
                    AND NOT EXISTS(SELECT 1 FROM oa_workflow_request w WHERE w.id=c.lifecycle_request_id AND w.status='running')
                ORDER BY c.id
                """, Long.class);
        ids.forEach(id -> ensureProject(id, 0));
    }

    public long ensureProject(long contractId, long operatorId) {
        return transactions.execute(ignored -> {
            var contracts = JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_crm_contract WHERE id=? FOR UPDATE", contractId));
            if (contracts.isEmpty()) return 0L;
            Map<String,Object> contract = contracts.get(0);
            List<Long> existing = jdbc.queryForList("SELECT id FROM oa_delivery_project WHERE contract_id=? ORDER BY id LIMIT 1", Long.class, contractId);
            if (!existing.isEmpty()) return existing.get(0);
            if (number(contract.get("effectiveVersion")) == 0 || number(contract.get("deleted")) != 0
                    || List.of("completed", "cancelled", "void", "terminated").contains(String.valueOf(contract.get("status")))) return 0L;
            if (jdbc.queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE id=? AND status='running'", Long.class, contract.get("lifecycleRequestId")) > 0) return 0L;
            long tenant = number(contract.get("tenantId"));
            var versions=jdbc.queryForList("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id=? AND version_no=?",contractId,contract.get("effectiveVersion"));
            var basis=configurations.snapshot(contractId,number(contract.get("effectiveVersion")),versions.isEmpty()?Map.of():configurations.object(versions.get(0).get("snapshot_json")));
            if(!com.seal.oa.oa.ContractServiceType.requiresRecruitment(configurations.object(basis.get("serviceConfig")))){
                Long owner=jdbc.queryForObject("SELECT owner_user_id FROM oa_merchant WHERE id=?",Long.class,contract.get("customerId"));
                if(owner!=null&&owner>0)jdbc.update("INSERT INTO oa_todo(tenant_id,user_id,title,business_type,business_id,task_id,status) SELECT ?,?,?,'deliveryProjectSetup',?,?,'todo' WHERE NOT EXISTS(SELECT 1 FROM oa_todo WHERE tenant_id=? AND task_id=?)",tenant,owner,"合同已生效，请建立项目并交接："+contract.get("name"),contractId,"project-setup-"+contractId,tenant,"project-setup-"+contractId);
                return 0L;
            }
            // Signing hands the contract over; it does not appoint a project manager.
            long actor = operatorId > 0 ? operatorId : number(contract.get("submitUserId"));
            if (actor == 0) actor = number(jdbc.queryForObject("SELECT owner_user_id FROM oa_merchant WHERE id=?",Long.class,contract.get("customerId")));
            String code = "PRJ-" + UUID.randomUUID().toString().substring(0,12).toUpperCase(java.util.Locale.ROOT);
            GeneratedKeyHolder keys = new GeneratedKeyHolder();
            Object[] values = { tenant, contract.get("customerId"), contractId, code, contract.get("name"), null,
                    contract.get("endDate"), actor };
            jdbc.update(connection -> {
                PreparedStatement statement = connection.prepareStatement("""
                        INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,code,name,manager_user_id,target_date,status,create_by)
                        VALUES(?,?,?,?,?,?,?,'unassigned',?)
                        """, new String[]{"id"});
                for (int i=0; i<values.length; i++) statement.setObject(i+1,values[i]);
                return statement;
            }, keys);
            long projectId = JdbcGeneratedKeys.requireLong(keys, "项目创建失败：未返回项目编号");
            projectConfigurations.save(projectId,projectConfigurations.inherited(contractId));
            jdbc.update("UPDATE oa_delivery_project SET service_type=? WHERE id=?",contract.get("serviceType"),projectId);
            jdbc.update("""
                    INSERT INTO oa_delivery_project_event(project_id,event_type,content,operator_id)
                    VALUES(?,'add','合同签署生效，自动建立待分配项目；项目部负责人留空，等待项目部指定；交付期限沿用合同结束日期',?)
                    """, projectId, actor);
            return projectId;
        });
    }

    /** Only undo the old automatic default when no manager edit or approval exists. */
    public void clearLegacyAutomaticManagers() {
        List<Long> ids=jdbc.queryForList("""
                SELECT p.id FROM oa_delivery_project p
                WHERE p.manager_user_id IS NOT NULL AND p.status NOT IN ('completed','cancelled')
                  AND EXISTS(SELECT 1 FROM oa_delivery_project_event e WHERE e.project_id=p.id AND e.event_type='add'
                    AND e.content='合同签署生效，自动建立待分配项目；项目经理默认客户负责人，交付期限沿用合同结束日期，可在修改项目中调整')
                  AND NOT EXISTS(SELECT 1 FROM oa_delivery_project_event e WHERE e.project_id=p.id AND e.event_type IN ('edit','manager_reset'))
                  AND NOT EXISTS(SELECT 1 FROM oa_workflow_request w WHERE w.id=p.workflow_request_id AND w.status='running')
                """,Long.class);
        ids.forEach(id -> transactions.execute(ignored -> {
            var rows=jdbc.queryForList("SELECT manager_user_id,revision FROM oa_delivery_project WHERE id=? FOR UPDATE",id);
            if(rows.isEmpty() || rows.get(0).get("manager_user_id")==null) return null;
            if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project_event WHERE project_id=? AND event_type IN ('edit','manager_reset')",Long.class,id)>0) return null;
            if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project p JOIN oa_workflow_request w ON w.id=p.workflow_request_id WHERE p.id=? AND w.status='running'",Long.class,id)>0) return null;
            Object previous=rows.get(0).get("manager_user_id");
            jdbc.update("UPDATE oa_delivery_project SET manager_user_id=NULL,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",id);
            jdbc.update("INSERT INTO oa_delivery_project_event(project_id,event_type,content,payload_json,operator_id) VALUES(?,'manager_reset','纠正旧版签约自动指定的项目部负责人，等待项目部明确分配',?,?)",id,"{\"previousManagerUserId\":"+previous+"}",previous);
            return null;
        }));
    }

    private long number(Object value) { return value == null ? 0 : ((Number)value).longValue(); }
}
