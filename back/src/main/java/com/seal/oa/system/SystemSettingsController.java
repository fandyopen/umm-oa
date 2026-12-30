package com.seal.oa.system;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.ApiResult;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/system/settings")
public class SystemSettingsController {
    private final SystemSettingsService settings;
    private final SystemService users;
    public SystemSettingsController(SystemSettingsService settings,SystemService users){this.settings=settings;this.users=users;}
    @GetMapping("/public") public Map<String,Object> publicSettings(){return ApiResult.ok(settings.publicSettings());}
    @GetMapping public Map<String,Object> settings(){requireAdministrator();return ApiResult.ok(settings.view(users.requireCurrentUser().tenantId()));}
    @GetMapping("/initial-password")
    public ResponseEntity<Map<String,Object>> initialPassword(@RequestParam long revision) {
        requireAdministrator();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResult.ok(settings.revealInitialPassword(revision)));
    }
    @PutMapping public Map<String,Object> save(@RequestBody Map<String,Object> body){requireAdministrator();return ApiResult.ok(settings.save(body,users.requireCurrentUser().tenantId()));}
    private void requireAdministrator(){if(!users.isSuperAdminIdentity(AuthContext.userId()))throw new ApiException(403,"系统设置仅限超级管理员维护");}
}
