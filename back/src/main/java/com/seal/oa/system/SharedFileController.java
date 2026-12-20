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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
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
    public Map<String, Object> upload(@RequestParam("file") MultipartFile file,@RequestParam(required=false) Long categoryId,@RequestParam(defaultValue="") String remark) { return ApiResult.ok(files.upload(file,categoryId,remark)); }
    @GetMapping("/categories") public Map<String,Object> categories(){return ApiResult.ok(files.categories());}
    @PostMapping("/categories") @RequiresModuleAction(moduleId=SharedFileService.MODULE,action="categories") public Map<String,Object> addCategory(@RequestBody Map<String,Object> body){return ApiResult.ok(files.category(null,body));}
    @PutMapping("/categories/{id}") @RequiresModuleAction(moduleId=SharedFileService.MODULE,action="categories") public Map<String,Object> category(@PathVariable long id,@RequestBody Map<String,Object> body){return ApiResult.ok(files.category(id,body));}
    @DeleteMapping("/categories/{id}") @RequiresModuleAction(moduleId=SharedFileService.MODULE,action="categories") public Map<String,Object> removeCategory(@PathVariable long id){files.removeCategory(id);return ApiResult.ok();}
    @PutMapping("/{id}/metadata") @RequiresModuleAction(moduleId=SharedFileService.MODULE,action="edit") public Map<String,Object> metadata(@PathVariable long id,@RequestBody Map<String,Object> body){files.metadata(id,body.get("categoryId")==null?null:Long.valueOf(String.valueOf(body.get("categoryId"))),String.valueOf(body.getOrDefault("remark","")));return ApiResult.ok();}
    @PostMapping(value="/{id}/replace",consumes=MediaType.MULTIPART_FORM_DATA_VALUE) @RequiresModuleAction(moduleId=SharedFileService.MODULE,action="edit") public Map<String,Object> replace(@PathVariable long id,@RequestParam MultipartFile file,@RequestParam(required=false) Long categoryId,@RequestParam(defaultValue="") String remark){files.replace(id,file,categoryId,remark);return ApiResult.ok();}
    @GetMapping("/{id}/preview") @RequiresModuleAction(moduleId=SharedFileService.MODULE,action="download") public ResponseEntity<Resource> preview(@PathVariable long id){return files.content(id,true);}
    @GetMapping("/{id}/preview-text") @RequiresModuleAction(moduleId=SharedFileService.MODULE,action="download") public Map<String,Object> previewText(@PathVariable long id){return ApiResult.ok(files.previewText(id));}

    @GetMapping("/{id}/download")
    @RequiresModuleAction(moduleId = SharedFileService.MODULE, action = "download")
    public ResponseEntity<Resource> download(@PathVariable long id) { return files.download(id); }

    @DeleteMapping("/{id}")
    @RequiresModuleAction(moduleId = SharedFileService.MODULE, action = "remove")
    public Map<String, Object> remove(@PathVariable long id) { files.remove(id); return ApiResult.ok(); }
}
