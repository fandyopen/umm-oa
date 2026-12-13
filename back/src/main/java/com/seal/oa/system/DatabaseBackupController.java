package com.seal.oa.system;

import com.seal.oa.common.ApiResult;
import com.seal.oa.web.RequiresModuleAction;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.List;

@RestController
@RequestMapping("/system/database-backup")
@RequiresModuleAction(moduleId = 341513L, action = "access")
public class DatabaseBackupController {
    private final DatabaseBackupService service;
    private final ProjectCodeBackupService codeBackups;

    public DatabaseBackupController(DatabaseBackupService service, ProjectCodeBackupService codeBackups) {
        this.service = service;
        this.codeBackups = codeBackups;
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

    @PatchMapping("/backups/name")
    @RequiresModuleAction(moduleId = 341513L, action = "backup")
    public Map<String,Object> rename(@RequestBody Map<String,String> body) {
        return ApiResult.ok(service.rename(body.get("name"), body.get("displayName")));
    }

    @DeleteMapping("/backups")
    @RequiresModuleAction(moduleId = 341513L, action = "remove")
    public Map<String,Object> delete(@RequestBody Map<String,List<String>> body) {
        return ApiResult.ok(service.delete(body.get("names")));
    }

    @PostMapping("/restore")
    @RequiresModuleAction(moduleId = 341513L, action = "restore")
    public Map<String,Object> restore(@RequestBody Map<String,String> body) {
        return ApiResult.ok(service.restore(body.get("name"), body.get("confirmation")));
    }

    @GetMapping("/project-code/backups")
    public Map<String,Object> listProjectCodeBackups() { return ApiResult.ok(codeBackups.list()); }

    @PostMapping("/project-code/backups")
    @RequiresModuleAction(moduleId = 341513L, action = "backup")
    public Map<String,Object> createProjectCodeBackup() { return ApiResult.ok(codeBackups.create()); }

    @PatchMapping("/project-code/backups/name")
    @RequiresModuleAction(moduleId = 341513L, action = "backup")
    public Map<String,Object> renameProjectCodeBackup(@RequestBody Map<String,String> body) {
        return ApiResult.ok(codeBackups.rename(body.get("name"), body.get("displayName")));
    }

    @DeleteMapping("/project-code/backups")
    @RequiresModuleAction(moduleId = 341513L, action = "remove")
    public Map<String,Object> deleteProjectCodeBackups(@RequestBody Map<String,List<String>> body) {
        return ApiResult.ok(codeBackups.delete(body.get("names")));
    }

    @PostMapping("/project-code/restore")
    @RequiresModuleAction(moduleId = 341513L, action = "restore")
    public Map<String,Object> restoreProjectCodeBackup(@RequestBody Map<String,String> body) {
        return ApiResult.ok(codeBackups.restore(body.get("name"), body.get("confirmation")));
    }

    @GetMapping("/project-code/restore/{requestId}")
    public Map<String,Object> projectCodeRestoreStatus(@org.springframework.web.bind.annotation.PathVariable String requestId) {
        return ApiResult.ok(codeBackups.restoreStatus(requestId));
    }
}
