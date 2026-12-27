package com.seal.oa.web;

import com.seal.oa.system.SystemSettingsService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class UploadSettingsInterceptor implements HandlerInterceptor {
    private final SystemSettingsService settings;
    public UploadSettingsInterceptor(SystemSettingsService settings){this.settings=settings;}
    @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler){
        if(request instanceof MultipartHttpServletRequest multipart)
            multipart.getMultiFileMap().values().forEach(files->files.forEach(file->settings.validateUploadSize(file.getSize())));
        return true;
    }
}
