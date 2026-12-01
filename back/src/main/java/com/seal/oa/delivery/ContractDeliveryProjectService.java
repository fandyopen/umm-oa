package com.seal.oa.delivery;

import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.system.MemberIdentity;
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

    public ContractDeliveryProjectService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void reconcileSignedContracts() {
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
            Object owner = jdbc.queryForObject("SELECT owner_user_id FROM oa_merchant WHERE id=?", Long.class, contract.get("customerId"));
            List<Long> managers = jdbc.queryForList("""
                    SELECT u.user_id FROM sys_user u LEFT JOIN oa_hr_employee e ON e.user_id=u.user_id
                    WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0'
                        AND (e.employment_status IS NULL OR e.employment_status<>'departed') AND
                    """ + MemberIdentity.condition("u") + " ORDER BY CASE WHEN u.user_id=? THEN 0 WHEN u.user_id=? THEN 1 ELSE 2 END,u.user_id LIMIT 1",
                    Long.class, tenant, owner, contract.get("submitUserId"));
            if (managers.isEmpty()) throw new ApiException(409, "合同所属企业没有可用项目经理，无法建立交付项目");
            long manager = managers.get(0), actor = operatorId > 0 ? operatorId : manager;
            String code = "PRJ-" + UUID.randomUUID().toString().substring(0,12).toUpperCase(java.util.Locale.ROOT);
            GeneratedKeyHolder keys = new GeneratedKeyHolder();
            Object[] values = { tenant, contract.get("customerId"), contractId, code, contract.get("name"), manager,
                    contract.get("endDate"), actor };
            jdbc.update(connection -> {
                PreparedStatement statement = connection.prepareStatement("""
                        INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,code,name,manager_user_id,target_date,status,create_by)
                        VALUES(?,?,?,?,?,?,?,'unassigned',?)
                        """, new String[]{"id"});
                for (int i=0; i<values.length; i++) statement.setObject(i+1,values[i]);
                return statement;
            }, keys);
            long projectId = keys.getKey().longValue();
            jdbc.update("""
                    INSERT INTO oa_delivery_project_event(project_id,event_type,content,operator_id)
                    VALUES(?,'add','合同签署生效，自动建立待分配项目；项目经理默认客户负责人，交付期限沿用合同结束日期，可在修改项目中调整',?)
                    """, projectId, actor);
            return projectId;
        });
    }

    private long number(Object value) { return value == null ? 0 : ((Number)value).longValue(); }
}
