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
}
