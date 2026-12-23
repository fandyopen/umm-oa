package com.seal.oa;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.commission.CommissionService;
import com.seal.oa.delivery.*;
import com.seal.oa.hr.ProjectPayrollSourceService;
import com.seal.oa.hr.ProjectWorkforceService;
import com.seal.oa.oa.CustomerFinanceService;
import com.seal.oa.recruitment.RecruitmentService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:business_project_options;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","logging.level.root=WARN"})
@Transactional
class ProjectBusinessEligibilityIntegrationTest {
    @Autowired RecruitmentService db;
    @Autowired ProjectBusinessEligibility eligibility;
    @Autowired ProjectEstimateService estimates;
    @Autowired CustomerFinanceService finance;
    @Autowired CommissionService commissions;
    @Autowired DeliveryProjectService delivery;
    @Autowired HandoverWorkflowService handovers;
    @Autowired ProjectHandoverLinks links;
    @Autowired ProjectPayrollSourceService payroll;
    @Autowired ProjectWorkforceService workforce;
    long customer,contract,project,handover;
    static final Set<String> PERFORMING=Set.of("unassigned","pending","active","guarantee");

    @BeforeEach void setup(){
        AuthContext.set(new AuthContext.CurrentUser(1L,"13610316814"));
        customer=db.insert("INSERT INTO oa_merchant(tenant_id,name,owner_user_id,status,public_pool) VALUES(1,'项目候选测试客户',1,'0','0')");
        contract=db.insert("INSERT INTO oa_crm_contract(tenant_id,customer_id,code,name,service_type,status,effective_version,billing_mode,start_date,end_date,terms_json) VALUES(1,?,?,'候选测试合同','','active',1,'monthly','2026-01-01','2027-12-31','[]')",customer,UUID.randomUUID().toString());
        db.jdbc().update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'active',1,1)",contract,db.json(Map.of("billingMode","monthly","serviceConfig",Map.of("recruitmentRequired",true))));
        project=project("active");
        handover=db.insert("INSERT INTO oa_project_handover(tenant_id,contract_id,version_no,title,status,data_json,create_by) VALUES(1,?,1,'已生效交接单','confirmed','{}',1)",contract);
    }
    @AfterEach void clear(){AuthContext.clear();}
    long project(String status){return db.insert("INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,code,name,manager_user_id,status,target_date,create_by,service_settings_json,service_settings_version) VALUES(1,?,?,?,'候选测试项目',1,?,'2027-12-31',1,?,1)",customer,contract,UUID.randomUUID().toString(),status,db.json(Map.of("serviceConfig",Map.of("recruitmentRequired",true,"payrollService",true))));}
    Set<Long> ids(Object rows){return db.array(rows).stream().map(db::object).map(row->RecruitmentService.num(row.get("id"))).collect(Collectors.toSet());}
    void rejected(Runnable action){assertEquals(409,assertThrows(ApiException.class,action::run).code());}

    @ParameterizedTest @ValueSource(strings={"unassigned","pending","active","guarantee","draft","paused","completed","cancelled","unknown"})
    void projectLifecycleControlsEligibilityWithoutLosingRecruitmentStages(String state){
        db.jdbc().update("UPDATE oa_delivery_project SET status=? WHERE id=?",state,project);
        assertEquals(PERFORMING.contains(state),eligibility.eligible(project,1));
        assertEquals(PERFORMING.contains(state),eligibility.ids(1).contains(project));
        if(PERFORMING.contains(state))assertDoesNotThrow(()->eligibility.require(project,1));else rejected(()->eligibility.require(project,1));
    }
    @ParameterizedTest @ValueSource(strings={"draft","approving","completed","terminated","void"})
    void aNonPerformingContractCannotSupplyNewBusinessProjects(String state){
        db.jdbc().update("UPDATE oa_crm_contract SET status=? WHERE id=?",state,contract);
        assertFalse(eligibility.eligible(project,1));rejected(()->eligibility.require(project,1));
    }
    @Test void deletedUneffectiveMismatchedAndOtherTenantRecordsAreExcluded(){
        assertFalse(eligibility.eligible(project,2));
        for(String update:List.of("UPDATE oa_delivery_project SET deleted=1 WHERE id=?","UPDATE oa_crm_contract SET deleted=1 WHERE id=?","UPDATE oa_crm_contract SET effective_version=0 WHERE id=?","UPDATE oa_crm_contract SET tenant_id=2 WHERE id=?")){
            boolean onProject=update.contains("oa_delivery_project");db.jdbc().update(update,onProject?project:contract);
            assertFalse(eligibility.ids(1).contains(project));rejected(()->eligibility.require(project,1));
            db.jdbc().update("UPDATE oa_delivery_project SET deleted=0 WHERE id=?",project);db.jdbc().update("UPDATE oa_crm_contract SET deleted=0,effective_version=1,tenant_id=1 WHERE id=?",contract);
        }
        long other=db.insert("INSERT INTO oa_merchant(tenant_id,name,status,public_pool) VALUES(1,'错误关联客户','0','0')");
        db.jdbc().update("UPDATE oa_delivery_project SET customer_id=? WHERE id=?",other,project);assertFalse(eligibility.eligible(project,1));
    }
    @Test void businessPickersAgreeWhileTheOverviewAndHistoricalLinksKeepAllStates(){
        var all=new HashSet<Long>();all.add(project);var active=new HashSet<Long>();active.add(project);
        for(String status:List.of("unassigned","pending","guarantee","draft","paused","completed","cancelled")){
            long id=project(status);all.add(id);if(PERFORMING.contains(status))active.add(id);
        }
        for(long id:all)db.jdbc().update("INSERT INTO oa_project_handover_link(project_id,tenant_id,handover_id,handover_source_id,version_no,snapshot_json,create_by) VALUES(?,1,?,?,1,'{}',1)",id,handover,handover);
        for(Object options:List.of(estimates.options().get("projects"),finance.options().get("projects"),commissions.departmentOptions().get("projects"),db.options().get("projects"),delivery.assignableProjectOptions(),handovers.handlingProjects(handover))){
            var actual=ids(options);actual.retainAll(all);assertEquals(active,actual);
        }
        var h=db.one("SELECT * FROM oa_project_handover WHERE id=?",handover);
        assertEquals(active,ids(links.visibleProjects(h)));assertEquals(all,ids(links.visibleProjects(h,true)));
        var overview=ids(delivery.projects(Map.of("status","all")));overview.retainAll(all);assertEquals(all,overview);
    }
    @Test void submissionRechecksAProjectThatBecameInvalidAfterThePickerLoaded(){
        assertTrue(ids(estimates.options().get("projects")).contains(project));
        db.jdbc().update("UPDATE oa_delivery_project SET status='paused' WHERE id=?",project);
        rejected(()->estimates.save(0,Map.of("projectId",project,"serviceMonth","2026-12","input",Map.of("invoiceMode","manual","invoiceAmount",100))));
        rejected(()->finance.saveMonthlySettlement(Map.of("contractId",contract,"projectId",project,"serviceMonth","2026-12","manualEntry",true,"amount",100,"dueDate","2026-12-31")));
        rejected(()->db.createJob(Map.of("projectId",project)));
        rejected(()->links.attach(project,handover,contract,1));
        assertEquals(0,db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_cost_estimate WHERE project_id=?",Integer.class,project));
        // A still-active project also stops accepting new workforce/payroll after contract invalidation.
        db.jdbc().update("UPDATE oa_delivery_project SET status='active' WHERE id=?",project);db.jdbc().update("UPDATE oa_crm_contract SET status='void' WHERE id=?",contract);
        rejected(()->workforce.associate(project,Map.of()));rejected(()->payroll.save(project,Map.of()));
    }
}
