package com.seal.oa.system;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.ApiResult;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/system/settings")
public class SystemSettingsController {
    private final SystemSettingsService settings;
    private final SystemService users;
    public SystemSettingsController(SystemSettingsService settings,SystemService users){this.settings=settings;this.users=users;}
    @GetMapping("/public") public Map<String,Object> publicSettings(){return ApiResult.ok(settings.publicSettings());}
    @GetMapping public Map<String,Object> settings(){requireAdministrator();return ApiResult.ok(settings.view());}
    @PutMapping public Map<String,Object> save(@RequestBody Map<String,Object> body){requireAdministrator();return ApiResult.ok(settings.save(body));}
    private void requireAdministrator(){if(!users.isSuperAdminIdentity(AuthContext.userId()))throw new ApiException(403,"系统设置仅限超级管理员维护");}
}
