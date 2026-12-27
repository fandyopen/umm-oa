package com.seal.oa.web;

import com.seal.oa.auth.AuthInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;
    private final ModuleActionInterceptor moduleActionInterceptor;
    private final OperationLogInterceptor operationLogInterceptor;
    private final com.seal.oa.workflow.WorkflowApiGuardInterceptor workflowApiGuard;
    private final com.seal.oa.system.CustomerCleanupGate cleanupGate;
    private final UploadSettingsInterceptor uploadSettings;

    public WebConfig(
            AuthInterceptor authInterceptor,
            ModuleActionInterceptor moduleActionInterceptor,
            OperationLogInterceptor operationLogInterceptor,
            com.seal.oa.workflow.WorkflowApiGuardInterceptor workflowApiGuard,
            com.seal.oa.system.CustomerCleanupGate cleanupGate,
            UploadSettingsInterceptor uploadSettings
    ) {
        this.authInterceptor = authInterceptor;
        this.moduleActionInterceptor = moduleActionInterceptor;
        this.operationLogInterceptor = operationLogInterceptor;
        this.workflowApiGuard = workflowApiGuard;
        this.cleanupGate = cleanupGate;
        this.uploadSettings = uploadSettings;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns(
                        "/captchaImage",
                        "/login",
                        "/login/pwd",
                        "/system/settings/public",
                        "/logout",
                        "/crm/user/register",
                        "/profile/**",
                        "/common/download/**",
                        "/error",
                        "/actuator/health",
                        "/favicon.ico"
                );
        registry.addInterceptor(moduleActionInterceptor)
                .addPathPatterns("/**");
        registry.addInterceptor(uploadSettings).addPathPatterns("/**");
        registry.addInterceptor(new com.seal.oa.system.MaintenanceReadInterceptor()).addPathPatterns("/**");
        registry.addInterceptor(workflowApiGuard).addPathPatterns("/**");
        registry.addInterceptor(cleanupGate).addPathPatterns("/**");
        registry.addInterceptor(operationLogInterceptor)
                .addPathPatterns("/**");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOriginPatterns(
                        "https://oa.ummtec.com",
                        "http://oa.ummtec.com",
                        "https://oa.ouopen.com",
                        "http://oa.ouopen.com",
                        "http://localhost:*",
                        "http://127.0.0.1:*"
                )
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders("Content-Disposition")
                .allowCredentials(true);
    }

    @Override
    public void addResourceHandlers(org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/profile/**")
                .addResourceLocations("file:./data/uploads/");
    }
}
