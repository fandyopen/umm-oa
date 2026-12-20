package com.seal.oa.oa;
import com.seal.oa.common.ApiResult;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
@RequestMapping("/project/document-lifecycle")
public class DocumentLifecycleController {
    private final DocumentLifecycleService service;
    public DocumentLifecycleController(DocumentLifecycleService service){this.service=service;}
    @GetMapping("/{type}/{id}/void-preview") public Map<String,Object> preview(@PathVariable String type,@PathVariable long id){return ApiResult.ok(service.preview(type,id));}
    @PostMapping("/{type}/{id}/void") public Map<String,Object> execute(@PathVariable String type,@PathVariable long id,@RequestBody Map<String,Object> body){return ApiResult.ok(service.execute(type,id,body));}
    @PostMapping("/{type}/{id}/withdraw") public Map<String,Object> withdraw(@PathVariable String type,@PathVariable long id,@RequestBody Map<String,Object> body){return ApiResult.ok(service.withdraw(type,id,body));}
}
