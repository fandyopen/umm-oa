package com.seal.oa.oa;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

/** 首次跟进和计划到期复用同一条客户待办，实际跟进后办结。 */
@Service
public class CustomerFollowupReminderService {
    public static final String BUSINESS_TYPE = "crmCustomerFollowup";
    @org.springframework.beans.factory.annotation.Autowired private CustomerOpportunityStore store;
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.system.CustomerCleanupGate cleanup;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final OwnerFollowupTodoService todos;

    public CustomerFollowupReminderService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                                           OwnerFollowupTodoService todos) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.todos = todos;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void reconcilePendingReminders() {
        jdbc.queryForList("SELECT DISTINCT business_id FROM oa_todo WHERE business_type = ? AND status = 'todo'",
                Long.class, BUSINESS_TYPE).forEach(this::synchronizeCustomer);
    }

    @org.springframework.scheduling.annotation.Scheduled(cron="0 */15 * * * ?")
    public void checkScheduledFollowups(){
        cleanup.backgroundWrite(()->{
            for(Long id:jdbc.queryForList("""
                    SELECT m.id FROM oa_merchant m WHERE m.status='0' AND m.public_pool='0' AND
                    (SELECT f.next_followup_time FROM oa_customer_followup f WHERE f.merchant_id=m.id AND f.tenant_id=m.tenant_id
                      ORDER BY f.followup_time DESC,f.id DESC LIMIT 1)<=CURRENT_TIMESTAMP
                    """,Long.class)) synchronizeCustomer(id);
        });
    }

    public void synchronizeCustomer(long customerId) {
        transactions.executeWithoutResult(ignored -> {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT * FROM oa_merchant WHERE id = ? FOR UPDATE", customerId);
            if (rows.isEmpty()) {
                todos.close(BUSINESS_TYPE, customerId, "cancelled");
                return;
            }
            Map<String, Object> customer = rows.get(0);
            boolean followed = customer.get("last_followup_time") != null || jdbc.queryForObject(
                    "SELECT COUNT(*) FROM oa_customer_followup WHERE merchant_id = ?", Long.class, customerId) > 0;
            boolean eligible = "0".equals(customer.get("status")) && "0".equals(customer.get("public_pool"));
            boolean due=false;
            if(eligible){
                var sales=jdbc.queryForList("SELECT payload_json FROM biz_record WHERE tenant_id=? AND module=? AND payload_json LIKE ?",String.class,customer.get("tenant_id"),CustomerOpportunityStore.MODULE,"%\"customerId\"%"+customerId+"%");
                var current=CustomerOpportunityStore.current(sales.stream().map(store::parse).toList()).get(customerId);
                if(current!=null&&CustomerOpportunityStore.ended(current))eligible=false;
                if(eligible&&jdbc.queryForObject("""
                    SELECT COUNT(*) FROM oa_crm_contract WHERE tenant_id=? AND customer_id=? AND effective_version>0 AND deleted=0
                    AND status NOT IN ('void','cancelled') AND (opportunity_id=? OR (?=0 AND COALESCE(opportunity_id,0)=0) OR ?=0)
                    """,Long.class,customer.get("tenant_id"),customerId,current==null?0:CustomerOpportunityStore.id(current.get("id")),
                        current!=null&&Boolean.TRUE.equals(current.get("reactivated"))?1:0,current==null?0:1)>0)eligible=false;
                if(followed&&eligible){
                    var latest=jdbc.queryForList("SELECT next_followup_time,followup_time FROM oa_customer_followup WHERE merchant_id=? AND tenant_id=? ORDER BY followup_time DESC,id DESC LIMIT 1",customerId,customer.get("tenant_id"));
                    if(!latest.isEmpty()&&latest.get(0).get("next_followup_time")!=null){
                        var next=latest.get(0).get("next_followup_time").toString();
                        due=next.compareTo(java.time.LocalDateTime.now().toString().replace('T',' '))<=0;
                        if(current!=null&&Boolean.TRUE.equals(current.get("reactivated"))&&
                            latest.get(0).get("followup_time").toString().compareTo(String.valueOf(current.get("createTime")).replace('T',' '))<0)due=false;
                    }
                }
            }
            if(due){
                todos.synchronize(BUSINESS_TYPE,customerId,customer.get("tenant_id"),customer.get("owner_user_id"),
                        "客户跟进到期："+customer.get("name"),true,false);
                return;
            }
            todos.synchronize(BUSINESS_TYPE, customerId, customer.get("tenant_id"), customer.get("owner_user_id"),
                    "客户待跟进：" + customer.get("name"), eligible, followed);
        });
    }
}
