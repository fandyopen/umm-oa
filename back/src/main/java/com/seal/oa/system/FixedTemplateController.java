package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Template files are published with the frontend under /templates. */
@RestController
@RequestMapping("/system/templates")
public class FixedTemplateController {
    @GetMapping({"/hr/catalog", "/hr/{type}", "/employee-import/catalog", "/employee-import",
            "/business/{type}/catalog", "/business/{type}"})
    public void deprecatedTemplateRoute() {
        throw new ApiException(410, "模板已迁移到前端静态资源，请刷新前端后重试");
    }
}
