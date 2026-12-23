package com.seal.oa;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.*;
import com.seal.oa.common.ApiException;
import com.seal.oa.delivery.*;
import com.seal.oa.recruitment.RecruitmentService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.MediaType;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:project_estimates;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc @Transactional
class ProjectEstimateIntegrationTest {
    @Autowired RecruitmentService db;
    @Autowired ProjectEstimateService estimates;
    @Autowired ProjectEstimateMigration migration;
    @Autowired ObjectMapper json;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    long customer,contract,project,other;
    final long user=995871;
    @BeforeEach void setup(){
        login(1);
        db.jdbc().update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag) VALUES(?,1,330,'estimate-test','测算人员','x','0','0')",user);
        db.jdbc().update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(?,'测算角色','estimate-test','5')",user);
        db.jdbc().update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",user,user);
        db.jdbc().update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341806)",user);
        customer=db.insert("INSERT INTO oa_merchant(name,owner_user_id,status,public_pool) VALUES('测算客户',1,'0','0')");
        contract=db.insert("INSERT INTO oa_crm_contract(customer_id,code,name,service_type,status,effective_version,billing_mode,start_date,end_date,terms_json) VALUES(?,'EST-CONTRACT','测算合同','','active',1,'monthly','2026-01-01','2027-12-31','[]')",customer);
        db.jdbc().update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id,signed_date) VALUES(?,1,?,'active',1,1,'2026-12-01')",contract,db.json(Map.of("billingMode","monthly","serviceConfig",Map.of("recruitmentRequired",false),"feeTerms",List.of())));
        project=project(user,"测算项目");other=project(1,"其他项目");
    }
    long project(long manager,String name){return db.insert("INSERT INTO oa_delivery_project(customer_id,contract_id,code,name,manager_user_id,target_date,status,create_by,service_settings_json,service_settings_version) VALUES(?,?,?,?,?,'2027-12-31','active',1,?,1)",customer,contract,UUID.randomUUID().toString(),name,manager,db.json(Map.of("serviceConfig",Map.of("recruitmentRequired",false,"payrollService",true,"socialInsuranceService",true),"serviceFeeRule","fee1")));}
    void login(long id){AuthContext.set(new AuthContext.CurrentUser(id,"test"));}
    @AfterEach void clear(){AuthContext.clear();}
    void grant(String... actions){for(String action:actions)db.jdbc().update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341806,?)",user,action);}
    Map<String,Object> input(){return new LinkedHashMap<>(Map.of("invoiceMode","manual","invoiceAmount",6000,"costs",Map.of("grossWages",5000,"incomeTaxAmount",100,"confirmed",true)));}
    Map<String,Object> body(Map<String,Object> input){return new LinkedHashMap<>(Map.of("projectId",project,"serviceMonth","2026-12","name","基准方案","input",input));}
    void amount(Map<String,Object> row,String field,String value){assertEquals(0,new BigDecimal(value).compareTo(new BigDecimal(String.valueOf(row.get(field)))),field);}
    long id(Map<String,Object> row){return ((Number)row.get("id")).longValue();}

    @Test void bothCalculatorsUseTheSameMoneyAndServiceCases() throws Exception {
        var cases=json.readValue(getClass().getResourceAsStream("/project-estimate-cases.json"),new TypeReference<List<Map<String,Object>>>(){});
        for(var row:cases){var out=ProjectEstimateCalculator.calculate(db.object(row.get("input")),db.object(row.get("config")));for(var entry:db.object(row.get("expected")).entrySet()){if(entry.getValue()==null)assertNull(out.get(entry.getKey()),text(row.get("name"))+entry.getKey());else amount(out,entry.getKey(),entry.getValue().toString());}}
    }
    String text(Object o){return String.valueOf(o);}
    @Test void plansAreIndependentAndServerRecalculatesInsteadOfTrustingClientTotals(){
        int bills=db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_crm_contract_monthly_settlement",Integer.class),wages=db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_hr_payroll",Integer.class),commissions=db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_commission_line",Integer.class);
        var b=body(input());b.put("grossMargin",99999);var one=estimates.save(0,b);var two=estimates.save(0,b);
        assertNotEquals(one.get("id"),two.get("id"));amount(one,"invoiceAmount","6000");amount(one,"totalCostAmount","5000");amount(one,"grossMargin","1000");
        assertEquals(bills,db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_crm_contract_monthly_settlement",Integer.class));assertEquals(wages,db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_hr_payroll",Integer.class));assertEquals(commissions,db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_commission_line",Integer.class));
        assertEquals(2L,estimates.list(Map.of("projectId",String.valueOf(project))).get("total"));
    }
    @Test void editAndDeleteRequireRevisionsAndProjectIdentitySurvivesRenaming(){
        var saved=estimates.save(0,body(input()));long id=id(saved);var changed=body(input());changed.put("revision",0);changed.put("name","第二方案");
        db.jdbc().update("UPDATE oa_delivery_project SET name='项目已改名' WHERE id=?",project);
        assertEquals("项目已改名",estimates.save(id,changed).get("projectName"));assertThrows(ApiException.class,()->estimates.save(id,changed));assertThrows(ApiException.class,()->estimates.remove(id,0));
        changed.put("projectId",other);changed.put("revision",1);assertThrows(ApiException.class,()->estimates.save(id,changed));estimates.remove(id,1);assertThrows(ApiException.class,()->estimates.detail(id));
    }
    @Test void explicitModuleRightsAndProjectScopeApplyToEveryEndpointAndCostPayload(){
        var saved=estimates.save(0,body(input()));long id=id(saved);login(user);
        assertThrows(ApiException.class,()->estimates.detail(id(estimatesAsAdmin(other))));
        // A new module grant does not require access to the old customer calculator or project ledger.
        assertEquals(1,((List<?>)estimates.options().get("projects")).size());
        var publicRow=estimates.detail(id);assertFalse(publicRow.containsKey("grossMargin"));assertFalse(db.object(publicRow.get("input")).containsKey("costs"));
        assertThrows(ApiException.class,()->estimates.payrollSource(project,"2026-12"));assertThrows(ApiException.class,()->estimates.save(0,body(input())));
        grant("edit");var changed=body(Map.of("invoiceMode","manual","invoiceAmount",6500));changed.put("revision",0);estimates.save(id,changed);
        changed.put("revision",1);changed.put("input",input());assertThrows(ApiException.class,()->estimates.save(id,changed));
        login(1);amount(estimates.detail(id),"totalCostAmount","5000");amount(estimates.detail(id),"grossMargin","1500");
        login(user);db.jdbc().update("DELETE FROM sys_role_module WHERE role_id=?",user);assertThrows(ApiException.class,()->estimates.list(Map.of()));
    }
    Map<String,Object> estimatesAsAdmin(long projectId){login(1);var b=body(input());b.put("projectId",projectId);var out=estimates.save(0,b);login(user);return out;}
    @Test void snapshotsChangeOnlyWhenExplicitlyRefreshedAndMissingCostsRemainUnknown(){
        var saved=estimates.save(0,body(Map.of("invoiceMode","manual","invoiceAmount",5000)));long id=id(saved);assertNull(saved.get("grossMargin"));
        db.jdbc().update("UPDATE oa_delivery_project SET service_settings_version=2,service_settings_json=? WHERE id=?",db.json(Map.of("serviceConfig",Map.of("recruitmentRequired",false,"payrollService",false),"serviceFeeRule","fee7")),project);
        assertEquals(true,estimates.detail(id).get("configChanged"));var b=body(Map.of("invoiceMode","manual","invoiceAmount",5000));b.put("revision",0);assertEquals(true,estimates.save(id,b).get("configChanged"));b.put("revision",1);b.put("refreshProject",true);assertEquals(false,estimates.save(id,b).get("configChanged"));
    }
    @Test void sourceImportsAreAggregatesBoundToOneProjectAndMonthAndSavedPlansDoNotChange(){
        var details=Map.of("rows",List.of(Map.of("name","不得出现在测算的姓名","phone","13912345678","grossPay",5000,"incomeTax",100,"employerSocial",600)),"companyBearsIncomeTax",false);
        long source=db.insert("INSERT INTO oa_project_payroll_source(project_id,service_month,details_json,create_by) VALUES(?,'2026-12',?,1)",project,db.json(details));
        var data=estimates.payrollSource(project,"2026-12");assertEquals(true,data.get("available"));assertFalse(db.json(data).contains("13912345678"));amount(db.object(data.get("costs")),"grossWages","5000");
        var entered=input();entered.put("payrollSource",data.get("source"));var saved=estimates.save(0,body(entered));long id=id(saved);
        db.jdbc().update("UPDATE oa_project_payroll_source SET revision=revision+1 WHERE id=?",source);var unchanged=estimates.detail(id);assertEquals(true,unchanged.get("sourceChanged"));amount(unchanged,"grossMargin","1000");
        assertEquals(false,estimates.payrollSource(project,"2026-11").get("available"));
    }
    @Test void navigationMigrationIsIdempotentAndDoesNotCopyOldCustomerPermissions(){
        migration.run(null);assertEquals(0,db.jdbc().queryForObject("SELECT COUNT(*) FROM sys_module WHERE module_id=341206",Integer.class));assertEquals(1,db.jdbc().queryForObject("SELECT COUNT(*) FROM sys_module WHERE module_id=341806 AND parent_id=341800",Integer.class));assertEquals(4,db.jdbc().queryForObject("SELECT COUNT(*) FROM sys_module_action WHERE module_id=341806",Integer.class));assertEquals(0,db.jdbc().queryForObject("SELECT COUNT(*) FROM sys_role_module_action WHERE module_id=341806",Integer.class));
    }
    @Test void httpRequestsUseTheSamePermissionsAndVersionValidation() throws Exception {
        String admin="Bearer "+jwt.createToken(1L,"13610316814"),limited="Bearer "+jwt.createToken(user,"estimate-test");
        mvc.perform(post("/project/delivery/cost-estimates").header("Authorization",limited).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body(input())))).andExpect(jsonPath("$.code").value(403));
        mvc.perform(post("/project/delivery/cost-estimates").header("Authorization",admin).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body(input())))).andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.data.grossMargin").value(1000));
        mvc.perform(get("/project/delivery/cost-estimates").header("Authorization",limited)).andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.rows[0].grossMargin").doesNotExist());
    }
    @Test void newProjectPickerExcludesDraftsWhileSavedHistoryAndMergedDepartmentScopeRemainAvailable(){
        var saved=estimates.save(0,body(input()));long savedId=id(saved);
        db.jdbc().update("UPDATE oa_delivery_project SET status='draft' WHERE id=?",project);login(user);
        assertEquals(409,assertThrows(ApiException.class,()->estimates.project(project)).code());assertTrue(((List<?>)estimates.options().get("projects")).isEmpty());
        grant("add","edit");assertEquals(409,assertThrows(ApiException.class,()->estimates.save(0,body(Map.of("invoiceMode","manual","invoiceAmount",100)))).code());
        assertEquals(1L,estimates.list(Map.of("projectStatus","draft")).get("total"));assertEquals("draft",estimates.detail(savedId).get("lifecycleStatus"));
        var change=body(Map.of("invoiceMode","manual","invoiceAmount",200));change.put("revision",0);estimates.save(savedId,change);
        db.jdbc().update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341802)",user);db.jdbc().update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(?,341802,'view_department')",user);
        db.jdbc().update("UPDATE sys_user SET dept_id=330 WHERE user_id=?",user);assertTrue(((List<?>)estimates.options().get("projects")).isEmpty());assertThrows(ApiException.class,()->estimates.project(other));assertEquals(savedId,id(estimates.detail(savedId)));
        db.jdbc().update("DELETE FROM sys_role_module_action WHERE role_id=? AND module_id=341802",user);assertThrows(ApiException.class,()->estimates.detail(savedId));
    }
    @Test void quotationValidationMatchesProjectRulesAndManualTotalsDoNotUseUnfinishedLines(){
        for(String rule:List.of("fee5","fee6","fee7","other"))assertThrows(ApiException.class,()->ProjectEstimateCalculator.calculate(Map.of("invoiceMode","detail","serviceFeeRule",rule,"managementFeeUnit","m","pricingMode","bundled","lines",List.of(Map.of("quantity",1,"unitPrice",10,"baseAmount",100,"fixedFeeAmount",10))),Map.of()));
        assertThrows(ApiException.class,()->ProjectEstimateCalculator.calculate(Map.of("invoiceMode","detail","serviceFeeRule","fee1","managementFeeUnit","m","lines",List.of(Map.of("unitPrice",100))),Map.of()));
        var in=input();in.put("lines",List.of(Map.of("name","还未填写数量单价")));amount(estimates.save(0,body(in)),"invoiceAmount","6000");
    }
    @Test void approvedHandoverDefaultsAndProjectDatesAreFrozenAndOutsideMonthsRemainForecasts(){
        var data=Map.of("positions",List.of(Map.of("name","配送员","count",8,"location","广州","remark","初始人数")));
        db.jdbc().update("INSERT INTO oa_project_handover(tenant_id,project_id,contract_id,version_no,data_json,status,create_by) VALUES(1,?,?,1,?,'draft',1)",project,contract,db.json(data));
        assertTrue(((List<?>)estimates.project(project).get("positions")).isEmpty());db.jdbc().update("UPDATE oa_project_handover SET status='confirmed' WHERE project_id=?",project);
        var snap=estimates.project(project);assertEquals(1,((List<?>)snap.get("positions")).size());assertNotNull(snap.get("projectStartDate"));assertTrue(db.json(snap).contains("配送员"));
        var b=body(input());b.put("serviceMonth","2028-01");var saved=estimates.save(0,b);assertEquals(true,saved.get("outsideServicePeriod"));amount(saved,"grossMargin","1000");
        db.jdbc().update("UPDATE oa_project_handover SET data_json=? WHERE project_id=?",db.json(Map.of("positions",List.of())),project);assertTrue(db.json(estimates.detail(id(saved)).get("snapshot")).contains("配送员"));
    }
    @Test void copyRefreshAndMonthChangeCannotSilentlyKeepThePreviousCostConfirmation(){
        var saved=estimates.save(0,body(input()));long original=id(saved);
        var copy=body(input());copy.put("copyOf",original);var copied=estimates.save(0,copy);assertNull(copied.get("grossMargin"));amount(estimates.detail(original),"grossMargin","1000");
        var b=body(input());b.put("revision",0);b.put("refreshProject",true);var refreshed=estimates.save(original,b);assertNull(refreshed.get("grossMargin"));
        b.put("revision",1);b.put("costReviewAcknowledged",true);refreshed=estimates.save(original,b);amount(refreshed,"grossMargin","1000");
        b.remove("refreshProject");b.remove("costReviewAcknowledged");b.put("revision",2);b.put("serviceMonth","2027-01");assertNull(estimates.save(original,b).get("grossMargin"));
    }
    @Test void latestGeneratedPayrollWinsOverProjectDraftAndReportsApprovalAndPaymentStatus(){
        long batch=db.insert("INSERT INTO oa_hr_payroll(period,batch_type,rules_json,status,create_by) VALUES('2026-12','project',?,'approved',1)",db.json(Map.of("projectId",project,"companyBearsIncomeTax",true)));
        long item=db.insert("INSERT INTO oa_hr_payroll_item(payroll_id,user_id,snapshot_json,base_amount,allowance,gross_amount,net_amount) VALUES(?,?,?,6000,0,6000,6000)",batch,user,db.json(Map.of("projectWage",Map.of("employerSocial",700))));db.jdbc().update("UPDATE oa_hr_payroll_item SET tax=200 WHERE id=?",item);
        db.jdbc().update("INSERT INTO oa_project_payroll_source(project_id,service_month,details_json,status,payroll_id,create_by) VALUES(?,'2026-12',?,'generated',?,1)",project,db.json(Map.of("rows",List.of(Map.of("grossPay",5000,"incomeTax",100)))),batch);
        var source=estimates.payrollSource(project,"2026-12");amount(db.object(source.get("costs")),"grossWages","6000");amount(db.object(source.get("costs")),"incomeTaxAmount","200");assertTrue(db.json(source.get("source")).contains("工资已审批，待发放"));String fingerprint=text(db.object(source.get("source")).get("fingerprint"));
        db.jdbc().update("INSERT INTO oa_hr_payment(item_id,request_token,amount,payment_date,status,reference_no,operator_id) VALUES(?,'EST-PAY',6000,'2026-12-20','paid','EST-REF',1)",item);
        source=estimates.payrollSource(project,"2026-12");assertTrue(db.json(source.get("source")).contains("工资已发放"));assertNotEquals(fingerprint,text(db.object(source.get("source")).get("fingerprint")));assertFalse(db.json(source).contains("projectWage"));
        db.jdbc().update("UPDATE oa_hr_payroll SET status='void' WHERE id=?",batch);assertEquals(false,estimates.payrollSource(project,"2026-12").get("available"));
    }

    @Test void changingMonthWithoutCostPermissionCannotReuseHiddenCostConfirmation(){
        var original=estimates.save(0,body(input()));long id=id(original);login(user);grant("edit");
        var b=body(Map.of("invoiceMode","manual","invoiceAmount",6500));b.put("revision",0);b.put("serviceMonth","2027-01");b.put("costReviewAcknowledged",true);estimates.save(id,b);
        login(1);var changed=estimates.detail(id);assertNull(changed.get("grossMargin"));assertFalse(Boolean.TRUE.equals(db.object(db.object(changed.get("input")).get("costs")).get("confirmed")));
    }

}
