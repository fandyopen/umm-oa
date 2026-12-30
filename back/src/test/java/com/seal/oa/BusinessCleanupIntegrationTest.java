package com.seal.oa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:business_cleanup;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","app.business-cleanup-backup-dir=./target/test-business-cleanup-backups"})
@Transactional
class BusinessCleanupIntegrationTest {
    @Autowired BusinessCleanupService cleanup;
    @Autowired RecruitmentService db;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    long customer,contract;
    @BeforeEach void setup(){AuthContext.set(new AuthContext.CurrentUser(1L,"13610316814"));customer=db.insert("INSERT INTO oa_merchant(name,status,owner_user_id) VALUES('清理测试客户','0',1)");contract=db.insert("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,status,start_date,end_date,terms_json) VALUES(?,?,?,'','draft','2026-01-01','2027-12-31','[]')",customer,"BC-"+UUID.randomUUID(),"清理合同");}
    @AfterEach void clear(){AuthContext.clear();}
    List<Map<String,Object>> rows(String page,String state){return (List<Map<String,Object>>)cleanup.rows(page,Map.of("state",state,"size","100")).get("rows");}
    Map<String,Object> selection(String page,long id){var row=rows(page,"all").stream().filter(r->r.get("id").toString().equals(""+id)).findFirst().orElseThrow();return Map.of("records",List.of(Map.of("id",row.get("id"),"version",row.get("version"))));}
    Map<String,Object> execute(String page,Map<String,Object> body,String mode){var p=cleanup.preview(page,body);var request=new LinkedHashMap<>(body);request.put("signature",p.get("signature"));request.put("mode",mode);return cleanup.execute(page,request);}
    long rawCount(String table,long id){return BusinessCleanupScope.raw(()->jdbc.queryForObject("SELECT COUNT(*) FROM "+table+" WHERE id=?",Long.class,id));}
    @Test void payrollSoftDeletionReleasesOnlyTheDraftAndRestorationIsAtomic() {
        long payroll = db.insert("INSERT INTO oa_hr_payroll(period,batch_type,regular_key,rules_json,create_by) VALUES('2026-12','regular','2026-12','{}',1)");
        jdbc.update("INSERT INTO oa_hr_payroll_item(payroll_id,user_id,snapshot_json,base_amount,allowance,gross_amount,net_amount) VALUES(?,4,'{}',100,0,100,100)", payroll);
        String op = execute("payroll-batches",selection("payroll-batches",payroll),"auto").get("id").toString();
        assertNull(BusinessCleanupScope.raw(() -> jdbc.queryForObject("SELECT regular_key FROM oa_hr_payroll WHERE id=?",String.class,payroll)));
        long newer = db.insert("INSERT INTO oa_hr_payroll(period,batch_type,regular_key,rules_json,create_by) VALUES('2026-12','regular','2026-12','{}',1)");
        assertEquals(409, assertThrows(ApiException.class, () -> cleanup.restore(op)).code());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll_item WHERE payroll_id=?",Integer.class,payroll));
        assertEquals(newer,jdbc.queryForObject("SELECT id FROM oa_hr_payroll WHERE regular_key='2026-12'",Long.class));
        jdbc.update("UPDATE oa_hr_payroll SET status='void',regular_key=NULL WHERE id=?",newer);
        cleanup.restore(op);
        assertEquals(payroll,jdbc.queryForObject("SELECT id FROM oa_hr_payroll WHERE regular_key='2026-12'",Long.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll_item WHERE payroll_id=?",Integer.class,payroll));
    }

    @Test void protectedPayrollKeepsItsMonthEvenAfterCleanup() {
        long payroll = db.insert("INSERT INTO oa_hr_payroll(period,batch_type,regular_key,rules_json,create_by,published,status) VALUES('2026-12','regular','2026-12','{}',1,1,'approved')");
        jdbc.update("INSERT INTO oa_hr_payroll_item(payroll_id,user_id,snapshot_json,base_amount,allowance,gross_amount,net_amount) VALUES(?,4,'{}',100,0,100,100)", payroll);
        execute("payroll-batches",selection("payroll-batches",payroll),"auto");
        assertEquals("2026-12",BusinessCleanupScope.raw(() -> jdbc.queryForObject("SELECT regular_key FROM oa_hr_payroll WHERE id=?",String.class,payroll)));
    }

    @Test void independentContractAndItsOwnedVersionsArePhysicallyRemovedWithoutAReason(){
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,'{}','draft',1,1)",contract);
        var result=execute("contracts",selection("contracts",contract),"auto");assertEquals(2,result.get("physicalDeleted"));assertEquals(0,result.get("softDeleted"));assertEquals(0,rawCount("oa_crm_contract",contract));assertEquals(1,rawCount("oa_merchant",customer));
    }
    @Test void cleaningTheOriginalProjectKeepsTheApprovedSourceAndOtherProjectsAdoption(){
        long first=db.insert("INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,name,code,target_date,status,create_by) VALUES(1,?,?,'取消的原项目',?,'2027-12-31','cancelled',1)",customer,contract,"BC-P-"+UUID.randomUUID());
        long second=db.insert("INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,name,code,target_date,status,create_by) VALUES(1,?,?,'复用交接的新项目',?,'2027-12-31','active',1)",customer,contract,"BC-P-"+UUID.randomUUID());
        long handover=db.insert("INSERT INTO oa_project_handover(tenant_id,project_id,contract_id,title,version_no,data_json,status,create_by) VALUES(1,?,?,'共享交接',1,'{}','approved',1)",first,contract);
        for(long project:List.of(first,second))jdbc.update("INSERT INTO oa_project_handover_link(project_id,tenant_id,handover_id,handover_source_id,version_no,snapshot_json) VALUES(?,1,?,?,1,'{}')",project,handover,handover);
        execute("delivery-projects",selection("delivery-projects",first),"cascade");
        assertEquals(0,rawCount("oa_delivery_project",first));assertEquals(1,rawCount("oa_delivery_project",second));assertEquals(1,rawCount("oa_project_handover",handover));
        assertNull(jdbc.queryForObject("SELECT project_id FROM oa_project_handover WHERE id=?",Long.class,handover));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover_link WHERE project_id=? AND handover_id=?",Integer.class,second,handover));
    }
    @Test void linkedCustomerSoftDeletesWholeScopeFromJoinsAggregatesAndWritesButKeepsRowsAndRestores(){
        var body=selection("customers",customer);var p=cleanup.preview("customers",body);assertEquals(1L,p.get("softCount"));var result=execute("customers",body,"auto");assertEquals(2,result.get("softDeleted"));assertEquals(1,rawCount("oa_merchant",customer));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_merchant WHERE id=?",Integer.class,customer));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract c JOIN oa_merchant m ON m.id=c.customer_id WHERE c.id=?",Integer.class,contract));
        assertEquals(0,jdbc.update("UPDATE oa_crm_contract SET name='不能覆盖' WHERE id=?",contract));
        assertEquals(0,jdbc.update("DELETE FROM oa_merchant WHERE id=?",customer));
        assertTrue(rows("customers","deleted").stream().anyMatch(r->r.get("id").equals(""+customer)));
        cleanup.restore(result.get("id").toString());assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_merchant WHERE id=?",Integer.class,customer));
    }
    @Test void stalePreviewRollsBackAndUnrelatedRootsAreNotTraversed(){
        long other=db.insert("INSERT INTO oa_merchant(name,status,owner_user_id) VALUES('另一客户','0',1)");var body=selection("customers",customer);var preview=cleanup.preview("customers",body);jdbc.update("UPDATE oa_crm_contract SET name='预览后变化' WHERE id=?",contract);
        var request=new LinkedHashMap<>(body);request.put("signature",preview.get("signature"));assertThrows(ApiException.class,()->cleanup.execute("customers",request));assertEquals(1,rawCount("oa_merchant",customer));
        execute("customers",selection("customers",customer),"cascade");assertEquals(0,rawCount("oa_crm_contract",contract));assertEquals(1,rawCount("oa_merchant",other));
    }
    @Test void filtersKeepSharedFinancialTablesSeparateAndClearAllHonorsThePreview(){
        long invoice=db.insert("INSERT INTO oa_finance_record(record_type,customer_id,amount,business_date,status,create_token) VALUES('invoice',?,100,'2026-12-01','draft',?)",customer,UUID.randomUUID().toString());
        long cost=db.insert("INSERT INTO oa_finance_record(record_type,customer_id,amount,business_date,status,create_token) VALUES('cost',?,50,'2026-12-01','draft',?)",customer,UUID.randomUUID().toString());
        var body=Map.<String,Object>of("allFiltered",true,"query",Map.of("state","normal","keyword","清理测试客户"));execute("finance-invoice",body,"auto");assertEquals(0,rawCount("oa_finance_record",invoice));assertEquals(1,rawCount("oa_finance_record",cost));
        assertThrows(ApiException.class,()->cleanup.preview("finance-invoice",selection("finance-cost",cost)));
    }
    @Test void financeReceiptListVersionCanBePreviewedWithoutAFalseStaleRecordError(){
        long receipt=db.insert("INSERT INTO oa_finance_record(record_type,customer_id,contract_id,amount,business_date,status,create_token) VALUES('receipt',?,?,100,'2026-12-01','draft',?)",customer,contract,UUID.randomUUID().toString());
        var preview=cleanup.preview("finance-receipt",selection("finance-receipt",receipt));
        assertEquals(1,((Number)preview.get("rootCount")).intValue());
        assertTrue(((Number)preview.get("total")).intValue()>=1);
    }
    @Test void administratorsAreProtectedAndOrdinaryUsersCannotCallMaintenance(){
        assertTrue(rows("employees","all").stream().noneMatch(r->r.get("id").equals("1")));
        AuthContext.set(new AuthContext.CurrentUser(4L,"test"));assertThrows(ApiException.class,()->cleanup.catalog());assertThrows(ApiException.class,()->cleanup.rows("customers",Map.of()));
    }
    @Test void literalSqlAndNestedQueriesKeepTheirMeaningAndMoneyAggregatesExcludeDeletedRows(){
        var body=selection("customers",customer);execute("customers",body,"auto");
        assertEquals("from oa_merchant",jdbc.queryForObject("SELECT 'from oa_merchant'",String.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract c WHERE c.customer_id=? OR c.id IN (SELECT cc.id FROM oa_crm_contract cc WHERE cc.id=?)",Integer.class,customer,contract));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM `oa_merchant` AS `m` WHERE `m`.`id`=?",Integer.class,customer));
    }
    @Test void catalogCoversAllBusinessAreasAndSummaryPagesHaveNoDeleteAction(){
        var pages=cleanup.catalog();assertTrue(pages.stream().anyMatch(p->p.get("group").equals("人事管理")));assertTrue(pages.stream().anyMatch(p->p.get("key").equals("project-cost-estimates")));assertThrows(ApiException.class,()->cleanup.preview("finance-reconcile",Map.of("allFiltered",true)));
    }
    @Test void cleaningAJobReleasesCandidateOccupancyAndRestorationRestoresTheRealLock(){
        long job=db.insert("INSERT INTO oa_recruit_job(customer_id,contract_id,owner_user_id,title,code,status,demand_status,create_by) VALUES(?,?,1,'清理岗位',?,'recruiting','approved',1)",customer,contract,"BC-JOB-"+UUID.randomUUID());
        long talent=db.insert("INSERT INTO oa_recruit_talent(owner_user_id,name,phone,status,create_by) VALUES(1,'清理候选人','13999988887','contacting',1)");
        db.insert("INSERT INTO oa_recruit_application(job_id,talent_id,consultant_id,stage) VALUES(?,?,1,'feedback')",job,talent);
        assertEquals(true,db.talents(Map.of()).stream().filter(t->t.get("id").toString().equals(""+talent)).findFirst().orElseThrow().get("recruitmentLocked"));
        var result=execute("jobs",selection("jobs",job),"auto");
        assertEquals(false,db.talents(Map.of()).stream().filter(t->t.get("id").toString().equals(""+talent)).findFirst().orElseThrow().get("recruitmentLocked"));
        cleanup.restore(result.get("id").toString());assertEquals(true,db.talents(Map.of()).stream().filter(t->t.get("id").toString().equals(""+talent)).findFirst().orElseThrow().get("recruitmentLocked"));
    }
    @Test void otherTenantsCannotBeSelectedEvenByTheFixedAdministrator(){
        long foreign=db.insert("INSERT INTO oa_merchant(tenant_id,name,status,owner_user_id) VALUES(2,'其他企业客户','0',1)");
        assertFalse(rows("customers","all").stream().anyMatch(r->r.get("id").equals(""+foreign)));
        assertThrows(ApiException.class,()->cleanup.preview("customers",Map.of("records",List.of(Map.of("id",""+foreign,"version","fake")))));
    }
}
