package com.seal.oa;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:umm_oa_pipeline;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@Transactional
class CustomerPipelineIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    String admin;

    @BeforeEach
    void login() throws Exception {
        JsonNode response = call(post("/login"), Map.of("username", "13610316814", "password", "admin123123"), 200);
        admin = "Bearer " + response.path("token").asText();
    }

    private long create() throws Exception {
        return call(post("/project/merchant"),Map.of("name","客户"+java.util.UUID.randomUUID(),"ownerUserId",4,
                "sales",Map.of("expectedAmount","1200.50","cooperationIntent","高","requirement","派遣")),200).path("data").asLong();
    }

    private JsonNode customer(long id) throws Exception {
        return call(get("/project/merchant/"+id),null,200).path("data");
    }

    @Test
    void oneFormAndOneRowForAllRounds() throws Exception {
        long id=create();
        var row=customer(id);
        assertEquals("待跟进",row.path("pipelineStage").asText());
        assertEquals(1200.5,row.path("expectedAmount").asDouble());
        long business=row.path("opportunityId").asLong();
        assertTrue(business>0);
        var list=call(get("/project/merchant/list?customerId="+id+"&pipelineGroup=new"),null,200);
        assertEquals(1,list.path("pipelineTotals").path("new").asInt());
        assertEquals(1,list.path("total").asInt());
        call(put("/project/merchant"),Map.of("id",id,"name","变更后客户","ownerUserId",4,
                "sales",Map.of("id",business,"expectedAmount","900.01")),200);
        assertEquals(900.01,customer(id).path("expectedAmount").asDouble());
        call(post("/project/merchant/"+id+"/followups"),Map.of("content","客户确认需求","opportunityId",business,"advanceTo","需求确认"),200);
        assertEquals("需求确认",customer(id).path("pipelineStage").asText());
        for (String stage:List.of("方案报价","商务谈判","输单"))
            call(post("/project/business/stage/insert"),Map.of("businessId",business,"recordTime","2026-09-01 12:00:00","state",stage),200);
        assertEquals("输单",customer(id).path("pipelineStage").asText());
        call(post("/project/merchant/"+id+"/opportunity"),Map.of("id",business,"reactivate",true),200);
        assertNotEquals(business,customer(id).path("opportunityId").asLong());
        assertEquals("初步接洽",customer(id).path("pipelineStage").asText());
        assertEquals("输单",call(get("/project/business/"+business),null,200).path("data").path("stage").asText());
        assertEquals(1,call(get("/project/merchant/list?customerId="+id),null,200).path("total").asInt());
        assertEquals(2,call(get("/project/business/list?customerId="+id),null,200).path("total").asInt());
    }

    @Test
    void staleAdvanceDoesNotSavePartialFollowup() throws Exception {
        long id=create();
        long business=customer(id).path("opportunityId").asLong();
        call(post("/project/merchant/"+id+"/followups"),Map.of("content","跳级","opportunityId",business,"advanceTo","商务谈判"),400);
        assertEquals(0,customer(id).path("followups").size());
        assertEquals("待跟进",customer(id).path("pipelineStage").asText());
    }

    @Test
    void duplicateCreateAndWrongCustomerAreRejected() throws Exception {
        long id=create();
        long business=customer(id).path("opportunityId").asLong();
        call(post("/project/business"),Map.of("customerId",id,"name","重复"),409);
        call(post("/project/merchant/"+create()+"/followups"),Map.of("content","错客户","opportunityId",business,"advanceTo","需求确认"),409);
        assertEquals(1,call(get("/project/business/list?customerId="+id),null,200).path("total").asInt());
    }

    @Test
    void reassignmentAndPoolFollowTheSameCustomer() throws Exception {
        long id=create();
        long business=customer(id).path("opportunityId").asLong();
        long other=0;
        for (var owner:call(get("/project/merchant/owner/options?purpose=collaborator"),null,200).path("data")) {
            if (owner.path("userId").asLong()!=4) { other=owner.path("userId").asLong(); break; }
        }
        assertTrue(other>0);
        call(post("/project/merchant/"+id+"/assign"),Map.of("ownerUserId",other),200);
        assertEquals(other,call(get("/project/business/"+business),null,200).path("data").path("ownerUserId").asLong());
        call(post("/project/merchant/"+id+"/release"),Map.of(),200);
        assertEquals("待领取",customer(id).path("pipelineStage").asText());
        call(post("/project/merchant/"+id+"/claim"),Map.of(),200);
        assertEquals(business,customer(id).path("opportunityId").asLong());
    }

    @Test
    void importAndExportUseSameCurrentRoundAndBlankCellsPreserveEarlierValues() throws Exception {
        var input=Map.of("name","测试导入客户","industry","教育","ownerUserId",4,"taxNumber","PIPELINE-TAX",
                "expectedAmount","30,000.00","expectedCloseDate","2027-01-30","cooperationIntent","高","requirement","薪资代发");
        var result=call(post("/project/merchant/import"),Map.of("rows",List.of(input)),200).path("data");
        assertEquals(1,result.path("imported").asInt(),result.toString());
        var changes=new java.util.LinkedHashMap<String,Object>(input);
        changes.put("expectedAmount","0");
        changes.put("requirement","");
        result=call(post("/project/merchant/import"),Map.of("rows",List.of(changes)),200).path("data");
        assertEquals(1,result.path("updated").asInt(),result.toString());
        var exported=call(get("/project/merchant/export").param("name","测试导入客户"),null,200).path("data");
        assertEquals(1,exported.size());
        assertTrue(exported.get(0).path("opportunityId").asLong()>0);
        assertEquals(0,exported.get(0).path("expectedAmount").asInt(-1));
        assertEquals("薪资代发",exported.get(0).path("requirement").asText());
    }

    @Test
    void signedCustomerWithMissingOpportunityKeepsContractAndCanStartNewRound() throws Exception {
        long customer=call(post("/project/merchant"),Map.of("name","老客户","ownerUserId",4),200).path("data").asLong();
        jdbc.update("""
                INSERT INTO oa_crm_contract(customer_id,opportunity_id,code,name,service_type,status,effective_version,
                        billing_mode,start_date,end_date,terms_json)
                VALUES(?,81000,'LEGACY-TEST','老合同','','active',1,'monthly','2026-01-01','2030-12-31','[]')
                """,customer);
        assertEquals("已签约",customer(customer).path("pipelineStage").asText());
        call(post("/project/merchant/"+customer+"/opportunity"),Map.of("reactivate",true),200);
        var current=customer(customer);
        assertTrue(current.path("opportunityId").asLong()>81000);
        assertEquals("初步接洽",current.path("pipelineStage").asText());
        assertFalse(current.has("pipelineContract"));
    }

    @Test
    void salesProfileFiltersAndHistoryRemainIndependentOfContracts() throws Exception {
        var quote=Map.of("name","客服","count",10,"unit","m","price","80.00");
        var sales=Map.of("opportunityTypes",List.of("A1","D1"),"frequency","priority","monthlyProfit",500,
                "invoiceTypes",List.of("special","difference"),"businessRisk","核对垫资","positions",List.of(quote));
        long customer=call(post("/project/merchant"),Map.of("name","全流程商机","ownerUserId",4,"customerSource","online",
                "sourceDetail","online_2","region","广东省 · 广州市","regionCode","440100","sales",sales),200).path("data").asLong();
        var row=customer(customer);
        assertEquals("小红书",row.path("sourceDetailLabel").asText());
        assertEquals(10,row.path("demandCount").asInt());
        assertEquals(1,row.path("quoteHistory").size());
        assertEquals("未签约",row.path("signStatus").asText());
        var filtered=call(get("/project/merchant/list?customerId="+customer+"&opportunityType=A1&pipelineGroup=priority&hasRisk=1&regionCode=440000"),null,200);
        assertEquals(1,filtered.path("total").asInt());
        assertEquals(500,filtered.path("pipelineTotals").path("monthlyProfit").asInt());
        var id=row.path("opportunityId").asLong();
        call(post("/project/merchant/"+customer+"/opportunity"),Map.of("id",id,"positions",List.of(Map.of("count",22,"price",5,"unit","percent"))),200);
        var changed=customer(customer);
        assertEquals(2,changed.path("quoteHistory").size());
        assertEquals("5%",changed.path("latestQuote").asText().trim());
        call(post("/project/merchant/"+customer+"/opportunity"),Map.of("id",id,"positions",List.of(Map.of("count",-3,"unit","h"))),400);
        assertEquals(22,customer(customer).path("demandCount").asInt());
        call(post("/project/merchant"),Map.of("name","无效来源","ownerUserId",4,"customerSource","online","sourceDetail","visit_2"),400);
        call(post("/project/merchant"),Map.of("name","无效类型","ownerUserId",4,"sales",Map.of("opportunityTypes",List.of())),400);
    }

    @Test
    void importLabelsAndRepeatFollowsAreScoped() throws Exception {
        var input=Map.of("name","新模板导入","ownerUserId",4,"customerSource","网销","sourceDetail","抖音","opportunityTypes","A1、B1",
                "frequency","重点跟进","invoiceTypes","增值税专用发票","primaryContactName","王经理","primaryContactPhone","123456");
        var result=call(post("/project/merchant/import"),Map.of("rows",List.of(input)),200).path("data");
        assertEquals(1,result.path("imported").asInt(),result.toString());
        var row=call(get("/project/merchant/export").param("name","新模板导入"),null,200).path("data").get(0);
        assertEquals("王经理",row.path("primaryContactName").asText());
        assertEquals(2,row.path("opportunityTypes").size());
        assertEquals("online_1",row.path("sourceDetail").asText());
        assertEquals("priority",row.path("frequency").asText());
        var id=row.path("id").asLong();
        call(post("/project/merchant/"+id+"/followups"),Map.of("content","预约回访","nextPlan","电话","followupTime","2020-01-01 10:00:00","nextFollowupTime","2020-01-02 10:00:00"),200);
        assertTrue(customer(id).path("followupOverdue").asBoolean());
        assertEquals("预约回访",customer(id).path("lastFollowupResult").asText());
        call(post("/project/merchant/"+id+"/followups"),Map.of("content","已回访","nextFollowupTime","2099-01-02 10:00:00"),200);
        assertFalse(customer(id).path("followupOverdue").asBoolean());
    }

    @Test
    void signedContractLinksToTheSpecificRoundForHandoverAndPricing() throws Exception {
        var sales=Map.of("opportunityTypes",List.of("B1"),"positions",List.of(Map.of("name","库管","count",8,"unit","m","price",85)),
                "socialInsurance","当地参保","businessRisk","不垫资","invoiceTypes",List.of("special","difference"),
                "customerFiles",List.of(Map.of("name","附件","url","/profile/test.pdf")));
        long cid=call(post("/project/merchant"),Map.of("ownerUserId",4,"name","合同交接测试","sales",sales,
                "sealMerchantUsers",List.of(Map.of("name","陈女士","phone","123456"))),200).path("data").asLong();
        long opportunity=customer(cid).path("opportunityId").asLong();
        jdbc.update("""
                INSERT INTO oa_crm_contract(customer_id,opportunity_id,code,name,service_type,status,effective_version,
                        billing_mode,start_date,end_date,terms_json)
                VALUES(?,?,'PROFILE-SIGN','商机签约','','active',1,'monthly','2026-01-01','2030-12-31','[]')
                """,cid,opportunity);
        long contract=jdbc.queryForObject("SELECT id FROM oa_crm_contract WHERE code='PROFILE-SIGN'",Long.class);
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id,signed_date) VALUES(?,1,'{}','active',4,4,'2026-01-03')",contract);
        var settings=Map.of("serviceFeeRule","fee1","serviceConfig",Map.of("managementFeeUnit","m","signedUnitPrice",78));
        jdbc.update("""
                INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,code,name,manager_user_id,target_date,create_by,status,service_type,service_settings_json,service_settings_version)
                VALUES(1,?,?,'PROFILE-P','库管业务',4,'2027-12-31',4,'active','position_outsourcing',?,1)
                """,cid,contract,mapper.writeValueAsString(settings));
        var result=customer(cid);
        assertEquals("已签约",result.path("signStatus").asText());
        assertEquals("2026-01-03",result.path("signedDate").asText());
        assertTrue(result.path("signedServiceFee").asText().contains("78元/人/月"),result.path("signedServiceFee").asText());
        var options=call(get("/project/delivery/handovers/options"),null,200).path("data").path("contracts");
        for(var item:options)if(item.path("id").asLong()==contract){
            var draft=item.path("defaults");
            assertEquals("当地参保",draft.path("socialInsurance").asText());
            assertEquals("不垫资",draft.path("risks").asText());
            assertEquals("库管",draft.path("positions").get(0).path("name").asText());
            assertTrue(draft.path("invoiceNote").asText().contains("差额"));
            assertTrue(draft.path("salesContact").asText().contains("陈女士"));
            assertEquals("position_outsourcing",draft.path("serviceType").asText());
            assertEquals(1,draft.path("customerFiles").size());
            return;
        }
        fail("有效合同应允许新建交接单");
    }

    private JsonNode call(MockHttpServletRequestBuilder request, Object body, int expected) throws Exception {
        if (admin != null) request.header("Authorization", admin);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        JsonNode result = mapper.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertEquals(expected, result.path("code").asInt(), result.toString());
        return result;
    }
}
