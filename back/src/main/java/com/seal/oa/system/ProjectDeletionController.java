package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import com.seal.oa.common.ApiResult;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/system/business-cleanup/projects")
public class ProjectDeletionController {
    private final ProjectDeletionService service;
    public ProjectDeletionController(ProjectDeletionService service){this.service=service;}

    @GetMapping("/{id}/preview")
    public Map<String,Object> preview(@PathVariable long id){return ApiResult.ok(service.preview(id));}

    @PostMapping("/{id}/execute")
    public Map<String,Object> execute(@PathVariable long id,@RequestBody Map<String,Object> body){
        try{return ApiResult.ok(service.execute(id,body));}
        catch(DataIntegrityViolationException e){throw new ApiException(409,"存在未处理的业务关联，本次删除已回滚");}
    }
}
