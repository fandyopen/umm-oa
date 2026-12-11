package com.seal.oa.system;

import com.seal.oa.common.ApiResult;
import com.seal.oa.web.RequiresModuleAction;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/system/database-backup")
@RequiresModuleAction(moduleId = 341513L, action = "access")
public class DatabaseBackupController {
    private final DatabaseBackupService service;

    public DatabaseBackupController(DatabaseBackupService service) {
        this.service = service;
    }

    @GetMapping("/backups")
    public Map<String,Object> list() { return ApiResult.ok(service.list()); }

    @PostMapping("/databases/switch")
    public Map<String,Object> switchDatabase(@RequestBody Map<String,String> body) {
        return ApiResult.ok(service.switchDatabase(body.get("target")));
    }

    @PostMapping("/backups")
    @RequiresModuleAction(moduleId = 341513L, action = "backup")
    public Map<String,Object> create() { return ApiResult.ok(service.create()); }

    @PostMapping("/restore")
    @RequiresModuleAction(moduleId = 341513L, action = "restore")
    public Map<String,Object> restore(@RequestBody Map<String,String> body) {
        return ApiResult.ok(service.restore(body.get("name"), body.get("confirmation")));
    }
}
