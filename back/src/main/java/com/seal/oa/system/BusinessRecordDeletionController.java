package com.seal.oa.system;

import com.seal.oa.common.ApiResult;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController @RequestMapping("/business/records")
public class BusinessRecordDeletionController {
    private final BusinessRecordDeletionService service;
    public BusinessRecordDeletionController(BusinessRecordDeletionService service){this.service=service;}
    @PostMapping("/deletion-capabilities") public Map<String,Object> capabilities(@RequestBody List<Map<String,Object>> rows){return ApiResult.ok(service.capabilities(rows));}
    @GetMapping("/{kind}/{id}/deletion-preview") public Map<String,Object> preview(@PathVariable String kind,@PathVariable long id){return ApiResult.ok(service.preview(kind,id));}
    @PostMapping("/{kind}/{id}/remove") public Map<String,Object> remove(@PathVariable String kind,@PathVariable long id,@RequestBody Map<String,Object> body){return ApiResult.ok(service.remove(kind,id,body));}
}
