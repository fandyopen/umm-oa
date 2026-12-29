package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import com.seal.oa.common.ApiResult;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/system/business-cleanup")
public class ProjectDeletionController {
    private final ProjectDeletionService service;
    public ProjectDeletionController(ProjectDeletionService service){this.service=service;}

    @GetMapping("/handovers/{id}/preview")
    public Map<String,Object> previewHandover(@PathVariable long id){return ApiResult.ok(service.preview(id,true));}

    @PostMapping("/handovers/{id}/execute")
    public Map<String,Object> executeHandover(@PathVariable long id,@RequestBody Map<String,Object> body){
        try{return ApiResult.ok(service.execute(id,body,true));}
        catch(DataIntegrityViolationException e){throw new ApiException(409,"交接单存在未处理的业务关联，本次删除已回滚");}
    }

    @GetMapping("/projects/{id}/preview")
    public Map<String,Object> preview(@PathVariable long id){return ApiResult.ok(service.preview(id));}

    @PostMapping("/projects/{id}/execute")
    public Map<String,Object> execute(@PathVariable long id,@RequestBody Map<String,Object> body){
        try{return ApiResult.ok(service.execute(id,body));}
        catch(DataIntegrityViolationException e){throw new ApiException(409,"存在未处理的业务关联，本次删除已回滚");}
    }
}
