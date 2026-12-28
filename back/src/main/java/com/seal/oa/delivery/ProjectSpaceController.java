package com.seal.oa.delivery;
import com.seal.oa.common.ApiResult;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController @RequestMapping("/project/delivery")
public class ProjectSpaceController {
    private final ProjectSpaceService space;
    private final HandoverWorkflowService handovers;
    private final SplitHandoverService split;
    public ProjectSpaceController(ProjectSpaceService space,HandoverWorkflowService handovers,SplitHandoverService split){this.space=space;this.handovers=handovers;this.split=split;}
    @GetMapping("/handovers") @com.seal.oa.workflow.PendingWorkflowView({"handover","project:linkedProjects"}) public Map<String,Object> handovers(@RequestParam Map<String,String> query){return ApiResult.ok(space.handoverManagementList(query));}
    @GetMapping("/handovers/options") public Map<String,Object> handoverOptions(){return ApiResult.ok(space.handoverManagementOptions());}
    @PostMapping("/handovers/contracts/{contractId}") public Map<String,Object> saveStandalone(@PathVariable long contractId,@RequestBody Map<String,Object> b){return ApiResult.ok(space.saveStandaloneHandover(contractId,b));}
    @PostMapping("/handovers/{id}/submit") public Map<String,Object> submitStandalone(@PathVariable long id,@RequestBody Map<String,Object> b){return ApiResult.ok(handovers.submit(id,b));}
    @GetMapping("/handovers/{id}/task") public Map<String,Object> handoverTask(@PathVariable long id,@RequestParam(defaultValue="current") String phase){return ApiResult.ok(handovers.task(id,phase));}
    @GetMapping("/handovers/{id}/assignment-options") public Map<String,Object> assignmentOptions(@PathVariable long id){throw new com.seal.oa.common.ApiException(409,"请在项目列表中分配项目负责人并提交审批");}
    @PostMapping("/handovers/{id}/assign") public Map<String,Object> assignHandover(@PathVariable long id,@RequestBody Map<String,Object> b){throw new com.seal.oa.common.ApiException(409,"请在项目列表中分配项目负责人并提交审批");}
    @PostMapping("/handovers/{id}/handle") public Map<String,Object> handleHandover(@PathVariable long id,@RequestBody Map<String,Object> b){return ApiResult.ok(handovers.handle(id,b));}
    @GetMapping("/handovers/{id}/projects") public Map<String,Object> handlingProjects(@PathVariable long id){return ApiResult.ok(handovers.handlingProjects(id));}
    @PostMapping("/handovers/{id}/change") public Map<String,Object> changeHandover(@PathVariable long id,@RequestBody Map<String,Object> body){return ApiResult.ok(handovers.change(id,body));}
    @GetMapping("/handovers/assignees") public Map<String,Object> handoverPeople(@RequestParam String instanceId,@RequestParam String taskId,@RequestParam(defaultValue="false") boolean project){return ApiResult.ok(Map.of("rows",handovers.people(instanceId,taskId,project)));}
    @GetMapping("/contracts/{contractId}/handovers/available") public Map<String,Object> availableHandovers(@PathVariable long contractId){return ApiResult.ok(space.availableHandovers(contractId));}
    @GetMapping("/projects/{id}/space") @com.seal.oa.workflow.PendingWorkflowView({"project:project","job:project.jobs","handover:handovers"}) public Map<String,Object> view(@PathVariable long id){return ApiResult.ok(space.view(id));}
    @GetMapping("/projects/{id}/handover/{record}/approval") public Map<String,Object> approval(@PathVariable long id,@PathVariable long record){return ApiResult.ok(space.approval(id,record));}
    @PostMapping("/projects/{id}/handover") public Map<String,Object> save(@PathVariable long id,@RequestBody Map<String,Object> b){return ApiResult.ok(space.saveHandover(id,b));}
    @PostMapping("/projects/{id}/handover/{record}/confirm") public Map<String,Object> confirm(@PathVariable long id,@PathVariable long record,@RequestBody Map<String,Object> b){space.confirm(id,record,b);return ApiResult.ok();}
    @PostMapping("/projects/{id}/handover/{record}/withdraw") public Map<String,Object> withdraw(@PathVariable long id,@PathVariable long record,@RequestBody Map<String,Object> b){space.withdraw(id,record,b);return ApiResult.ok();}
    @PutMapping("/projects/{id}/space/members") public Map<String,Object> members(@PathVariable long id,@RequestBody Map<String,Object> b){space.members(id,b);return ApiResult.ok();}
    @PostMapping("/projects/{id}/space/files") public Map<String,Object> file(@PathVariable long id,@RequestBody Map<String,Object> b){space.file(id,b);return ApiResult.ok();}
    @PostMapping("/projects/{id}/space/events")
    public Map<String,Object> addEvent(@PathVariable long id, @RequestBody Map<String,Object> body) {
        return ApiResult.ok(space.saveEvent(id, null, body));
    }
    @PutMapping("/projects/{id}/space/events/{node}")
    public Map<String,Object> updateEvent(@PathVariable long id, @PathVariable long node, @RequestBody Map<String,Object> body) {
        return ApiResult.ok(space.saveEvent(id, node, body));
    }
    @DeleteMapping("/projects/{id}/space/events/{node}")
    public Map<String,Object> deleteEvent(@PathVariable long id, @PathVariable long node, @RequestParam long revision) {
        space.deleteEvent(id, node, revision);
        return ApiResult.ok();
    }
    @GetMapping("/space/handover-assignees") public Map<String,Object> assignees(@RequestParam String instanceId,@RequestParam String taskId){return ApiResult.ok(Map.of("rows",space.assignees(instanceId,taskId)));}
}
