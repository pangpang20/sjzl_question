package com.sjzl.platform.demo;

import com.sjzl.platform.security.UserContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 样例使用接口：模块清单 / 模块步骤 / 执行一步。
 *
 * <p>不新增权限注解：模块读权限由 {@link SampleService} 复用既有 {@link
 * com.sjzl.platform.security.PermissionEvaluator} 判定；未登录仍由统一中间件返回 401，
 * 未知模块/步骤返回 404。样例结果全部由后端真实计算，前端只做展示。</p>
 */
@RestController
@RequestMapping("/api/v1/samples")
public class SampleController {

    private final SampleService service;

    public SampleController(SampleService service) {
        this.service = service;
    }

    @GetMapping
    public List<SampleViews.SampleModuleView> modules() {
        return service.modules(UserContext.require());
    }

    @GetMapping("/{module}")
    public SampleViews.SampleModuleDetailView module(@PathVariable("module") String module) {
        return service.module(module, UserContext.require());
    }

    @PostMapping("/{module}/steps/{step}/run")
    public SampleViews.SampleStepRunView run(@PathVariable("module") String module,
                                             @PathVariable("step") String step,
                                             @RequestParam(value = "chain_id", required = false) String chainId) {
        return service.run(module, step, chainId, UserContext.require());
    }
}