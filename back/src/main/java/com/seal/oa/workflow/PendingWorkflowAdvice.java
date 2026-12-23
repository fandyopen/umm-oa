package com.seal.oa.workflow;

import com.seal.oa.auth.AuthContext;
import org.springframework.core.MethodParameter;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.*;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import java.util.*;

@RestControllerAdvice
public class PendingWorkflowAdvice implements ResponseBodyAdvice<Object> {
    private final PendingWorkflowService service;
    public PendingWorkflowAdvice(PendingWorkflowService service){this.service=service;}
    @Override public boolean supports(MethodParameter method,Class<? extends HttpMessageConverter<?>> converter){return method.hasMethodAnnotation(PendingWorkflowView.class);}
    @Override public Object beforeBodyWrite(Object body,MethodParameter method,MediaType type,Class<? extends HttpMessageConverter<?>> converter,ServerHttpRequest request,ServerHttpResponse response){
        if(AuthContext.get()==null||!(body instanceof Map<?,?> map)||map.get("code") instanceof Number n&&n.intValue()!=200)return body;
        Object result=copy(body);
        service.enrich(result,Objects.requireNonNull(method.getMethodAnnotation(PendingWorkflowView.class)).value());
        return result;
    }
    private Object copy(Object value){
        if(value instanceof Map<?,?> map){var result=new LinkedHashMap<String,Object>();map.forEach((k,v)->result.put(String.valueOf(k),copy(v)));return result;}
        if(value instanceof List<?> list)return list.stream().map(this::copy).toList();
        return value;
    }
}
