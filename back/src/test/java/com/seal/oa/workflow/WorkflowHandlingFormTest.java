package com.seal.oa.workflow;

import com.seal.oa.common.ApiException;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkflowHandlingFormTest {
    @Test void automaticCompletionRequiresAnExplicitStartToEndConnection() {
        var start=Map.of("id","s","type","start");var end=Map.of("id","e","type","end");
        var nodes=List.of(start,end);
        assertTrue(WorkflowHandlingForm.startEndOnly(Map.of("nodes",nodes,"edges",List.of(Map.of("source","s","target","e")))));
        for(var process:List.<Map<String,Object>>of(Map.of(),Map.of("nodes",List.of()),Map.of("nodes",nodes),
                Map.of("nodes",nodes,"edges",List.of()),Map.of("nodes",nodes,"edges",List.of(Map.of("source","e","target","s"))),
                Map.of("nodes",List.of(start,Map.of("id","s","type","end")),"edges",List.of(Map.of("source","s","target","s"))),
                Map.of("nodes",List.of(start,Map.of("id","a","type","approval"),end),"edges",List.of(Map.of("source","s","target","e")))))
            assertFalse(WorkflowHandlingForm.startEndOnly(process));
    }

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
