package com.seal.oa.system;

import com.seal.oa.common.ApiResult;
import com.seal.oa.web.RequiresModuleAction;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

@RestController
@RequestMapping("/system/shared-files")
@RequiresModuleAction(moduleId = SharedFileService.MODULE, action = "access")
public class SharedFileController {
    private final SharedFileService files;
    public SharedFileController(SharedFileService files) { this.files = files; }

    @GetMapping
    public Map<String, Object> list() { return ApiResult.ok(files.list()); }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequiresModuleAction(moduleId = SharedFileService.MODULE, action = "upload")
    public Map<String, Object> upload(@RequestParam("file") MultipartFile file) { return ApiResult.ok(files.upload(file)); }

    @GetMapping("/{id}/download")
    @RequiresModuleAction(moduleId = SharedFileService.MODULE, action = "download")
    public ResponseEntity<Resource> download(@PathVariable long id) { return files.download(id); }

    @DeleteMapping("/{id}")
    @RequiresModuleAction(moduleId = SharedFileService.MODULE, action = "remove")
    public Map<String, Object> remove(@PathVariable long id) { files.remove(id); return ApiResult.ok(); }
}
