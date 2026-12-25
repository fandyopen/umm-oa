package com.seal.oa.workflow;
import com.seal.oa.common.ApiResult;
import com.seal.oa.system.SystemService;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
public class BusinessReminderController {
    private final BusinessReminderService reminders;private final SystemService system;
    public BusinessReminderController(BusinessReminderService reminders,SystemService system){this.reminders=reminders;this.system=system;}
    @GetMapping("/workflow/reminder-options") public Map<String,Object> options(){reminders.requireDesigner();return ApiResult.ok(reminders.options());}
    @GetMapping("/workflow/business-reminders/{event}") public Map<String,Object> config(@PathVariable String event){reminders.requireDesigner();return ApiResult.ok(reminders.configuration(system.requireCurrentUser().tenantId(),event));}
    @PutMapping("/workflow/business-reminders/{event}") public Map<String,Object> save(@PathVariable String event,@RequestBody Map<String,Object> body){return ApiResult.ok(reminders.save(event,body));}
    @PostMapping("/workflow/business-notices/{todo}/read") public Map<String,Object> read(@PathVariable long todo){return ApiResult.ok(reminders.read(todo));}
}
