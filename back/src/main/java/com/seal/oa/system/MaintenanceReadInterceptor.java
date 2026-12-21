package com.seal.oa.system;

import jakarta.servlet.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class MaintenanceReadInterceptor implements HandlerInterceptor {
    private static final String KEY=MaintenanceReadInterceptor.class.getName();
    @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler){
        String path=request.getRequestURI();
        if(path.startsWith("/system/data-tables")||path.startsWith("/system/customer-cleanup")||path.startsWith("/system/database-backup")){
            BusinessCleanupScope.enter();request.setAttribute(KEY,true);
        }return true;
    }
    @Override public void afterCompletion(HttpServletRequest request,HttpServletResponse response,Object handler,Exception error){if(Boolean.TRUE.equals(request.getAttribute(KEY))){request.removeAttribute(KEY);BusinessCleanupScope.exit();}}
}
