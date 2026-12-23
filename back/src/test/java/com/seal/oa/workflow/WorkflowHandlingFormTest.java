package com.seal.oa.workflow;

import com.seal.oa.common.ApiException;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkflowHandlingFormTest {
    Map<String,Object> node(List<Map<String,Object>> fields) {
        return Map.of("type","handling","businessPage","business_form","assigneeSource","role","approver","operator","handlingFields",fields);
    }
    @Test void onlyConfiguredFieldsCanBeSavedAndRequiredFieldsAreEnforced() {
        var node=node(List.of(Map.of("key","result","label","处理结果","type","textarea","required",true)));
        assertThrows(ApiException.class,()->WorkflowHandlingForm.validateData(node,Map.of()));
        assertThrows(ApiException.class,()->WorkflowHandlingForm.validateData(node,Map.of("result","已办","managerUserId",1)));
        assertEquals(Map.of("result","已办"),WorkflowHandlingForm.validateData(node,Map.of("result"," 已办 ")));
    }
    @Test void optionalFieldsMayBeEmptyAndTypedValuesAreValidated() {
        var node=node(List.of(Map.of("key","amount","label","金额","type","number"),Map.of("key","date","label","日期","type","date")));
        assertTrue(WorkflowHandlingForm.validateData(node,Map.of()).isEmpty());
        assertThrows(ApiException.class,()->WorkflowHandlingForm.validateData(node,Map.of("amount","not a number")));
        assertThrows(ApiException.class,()->WorkflowHandlingForm.validateData(node,Map.of("date","2026-02-30")));
        assertEquals("2026-12-17",WorkflowHandlingForm.validateData(node,Map.of("date","2026-12-17")).get("date"));
    }
    @Test void invalidRoleFieldAndDuplicateFieldDefinitionsAreRejected() {
        var role=new LinkedHashMap<>(node(List.of()));role.remove("approver");
        assertThrows(ApiException.class,()->WorkflowHandlingForm.validateProcess(Map.of("nodes",List.of(role))));
        var field=Map.<String,Object>of("key","result","label","结果","type","text");
        assertThrows(ApiException.class,()->WorkflowHandlingForm.validateProcess(Map.of("nodes",List.of(node(List.of(field,field))))));
        var malformed=new LinkedHashMap<>(field);malformed.remove("type");
        assertThrows(ApiException.class,()->WorkflowHandlingForm.fields(node(List.of(malformed))));
    }
}
