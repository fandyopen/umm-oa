package com.seal.oa.system;

import com.seal.oa.common.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import org.springframework.dao.DataIntegrityViolationException;
import java.util.Map;

@RestController @RequestMapping("/system/business-cleanup")
public class BusinessCleanupController {
    private final BusinessCleanupService service;
    public BusinessCleanupController(BusinessCleanupService service){this.service=service;}
    @GetMapping("/pages") public Map<String,Object> pages(){return ApiResult.ok(service.catalog());}
    @GetMapping("/pages/{key}/rows") public Map<String,Object> rows(@PathVariable String key,@RequestParam Map<String,String> q){return ApiResult.ok(service.rows(key,q));}
    @PostMapping("/pages/{key}/preview") public Map<String,Object> preview(@PathVariable String key,@RequestBody Map<String,Object> body){return ApiResult.ok(service.preview(key,body));}
    @PostMapping("/pages/{key}/execute") public Map<String,Object> execute(@PathVariable String key,@RequestBody Map<String,Object> body){try{return ApiResult.ok(service.execute(key,body));}catch(DataIntegrityViolationException e){throw new ApiException(409,"关联关系已变化或仍有关联记录，本次已回滚；请重新预览或选择软删除");}}
    @GetMapping("/history") public Map<String,Object> history(){return ApiResult.ok(service.history());}
    @PostMapping("/history/{id}/restore") public Map<String,Object> restore(@PathVariable String id){return ApiResult.ok(service.restore(id));}
    @GetMapping("/history/{id}/backup") public ResponseEntity<byte[]> backup(@PathVariable String id){return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=business-cleanup-"+id+".zip").body(service.backup(id));}
}
