package com.sjzl.platform.demo;

import com.sjzl.platform.audit.AuditService;
import com.sjzl.platform.exception.NotFoundException;
import com.sjzl.platform.security.PermissionEvaluator;
import com.sjzl.platform.security.UserPrincipal;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 样例使用编排：模块/步骤目录读取、模块读权限判定、chain_id 链路上下文与响应组装。
 *
 * <p>真实取数在 {@link SampleStepHandlers}，本类只负责编排与权限：</p>
 * <ul>
 *   <li>样例全部只读，不写业务存储，重复执行结果稳定；链路上下文单独存 {@link SampleChainStore}，
 *       并按「登录主体 + chain_id」隔离，不同主体复用同一 chain_id 不会共享或回显对方的记录 ID。</li>
 *   <li>A/D/E 步骤沿用既有行级（辖区/分级/时间窗）与列级脱敏；B/C 沿用基线模块本身的口径
 *       （演示数据不做行级过滤），样例不额外绕过权限。</li>
 *   <li>当前主体可见范围内没有样例记录时，A/B/C 回退到可见记录并标注 chain_fallback，
 *       完全无可见记录时返回 422（SAMPLE_DATA_UNAVAILABLE），不再兜底成 500。</li>
 *   <li>模块访问沿用既有 {@link PermissionEvaluator} 的 `module:read` 判定，不新增权限项。</li>
 * </ul>
 */
@Service
public class SampleService {

    /** chain_id 上限：链路标识由前端生成，限制长度避免超长键占用进程内上下文。 */
    static final int MAX_CHAIN_ID_LENGTH = 128;

    private final SampleStepHandlers stepHandlers;
    private final PermissionEvaluator evaluator;
    private final AuditService auditService;
    private final SampleChainStore chainStore;

    public SampleService(SampleStepHandlers stepHandlers, PermissionEvaluator evaluator,
                         AuditService auditService, SampleChainStore chainStore) {
        this.stepHandlers = stepHandlers;
        this.evaluator = evaluator;
        this.auditService = auditService;
        this.chainStore = chainStore;
    }

    /** 模块清单：只返回当前主体具备读权限的模块。 */
    public List<SampleViews.SampleModuleView> modules(UserPrincipal user) {
        return SampleCatalog.modules().stream()
                .filter(module -> evaluator.allows(user, module.permission()))
                .map(module -> new SampleViews.SampleModuleView(module.key(), module.title(), module.description(),
                        module.permission(), module.steps().size(), module.prerequisite()))
                .toList();
    }

    /** 模块详情：链路位置 + 步骤（示例输入 + 预期快照）。 */
    public SampleViews.SampleModuleDetailView module(String moduleKey, UserPrincipal user) {
        SampleCatalog.Module module = requireModule(moduleKey);
        evaluator.require(user, module.permission());
        List<SampleViews.SampleStepView> steps = module.steps().stream()
                .map(step -> new SampleViews.SampleStepView(module.key(), step.index(), step.key(), step.title(),
                        step.instruction(), step.input(), step.expected()))
                .toList();
        return new SampleViews.SampleModuleDetailView(module.key(), module.title(), module.description(),
                module.permission(), module.prerequisite(), module.chainHint(), steps);
    }

    /** 执行一步：真实取数 → 累积链路 → 与预期快照对照 → 返回下一步。 */
    public SampleViews.SampleStepRunView run(String moduleKey, String stepKey, String chainId, UserPrincipal user) {
        SampleCatalog.Module module = requireModule(moduleKey);
        SampleCatalog.Step step = SampleCatalog.step(moduleKey, stepKey)
                .orElseThrow(() -> new NotFoundException("样例步骤不存在: " + moduleKey + "/" + stepKey));
        evaluator.require(user, module.permission());

        String effectiveChainId = resolveChainId(chainId);
        Map<String, Object> upstream = chainStore.snapshot(user.username(), effectiveChainId);
        SampleStepHandlers.Execution execution = stepHandlers.execute(step, upstream, user);
        Map<String, Object> chain = chainStore.merge(user.username(), effectiveChainId, execution.handoff());
        boolean matched = SampleStepHandlers.matches(step.expected(), execution.actual());

        auditService.record("SAMPLE_STEP_RUN", user.username(), "sample=" + module.key() + "/" + step.key(), null,
                SampleStepHandlers.data("chain_id", effectiveChainId, "matched", matched, "step_index", step.index()));

        Optional<SampleCatalog.Step> following = followingStep(module, step, user);
        return new SampleViews.SampleStepRunView(effectiveChainId, module.key(), step.index(), step.key(),
                step.title(), step.input(), step.expected(), execution.actual(), matched, chain,
                following.map(SampleCatalog.Step::key).orElse(null),
                following.map(SampleCatalog.Step::module).orElse(null),
                LocalDateTime.now());
    }

    /**
     * 下一步：本模块内下一项步骤优先，否则跳到当前主体可读的下一模块首步；链路终点返回空。
     *
     * <p>跨模块时必须按 {@link PermissionEvaluator#allows} 过滤：只读权限不足的模块会被跳过，
     * 避免把主体引导到无权访问的路由（如无 b:read 的主体不再从 A 跳到 B）。</p>
     */
    private Optional<SampleCatalog.Step> followingStep(SampleCatalog.Module module, SampleCatalog.Step step,
                                                       UserPrincipal user) {
        int index = module.steps().indexOf(step);
        if (index >= 0 && index + 1 < module.steps().size()) {
            return Optional.of(module.steps().get(index + 1));
        }
        return nextAccessibleModule(module.key(), user).map(next -> next.steps().get(0));
    }

    private Optional<SampleCatalog.Module> nextAccessibleModule(String moduleKey, UserPrincipal user) {
        List<SampleCatalog.Module> modules = SampleCatalog.modules();
        int pos = -1;
        for (int i = 0; i < modules.size(); i++) {
            if (modules.get(i).key().equals(moduleKey)) {
                pos = i;
                break;
            }
        }
        for (int i = pos + 1; i < modules.size(); i++) {
            SampleCatalog.Module next = modules.get(i);
            if (evaluator.allows(user, next.permission())) {
                return Optional.of(next);
            }
        }
        return Optional.empty();
    }

    private static String resolveChainId(String chainId) {
        if (chainId == null || chainId.isBlank()) {
            return UUID.randomUUID().toString();
        }
        String trimmed = chainId.trim();
        if (trimmed.length() > MAX_CHAIN_ID_LENGTH) {
            throw new IllegalArgumentException("chain_id 过长（上限 " + MAX_CHAIN_ID_LENGTH + " 字符）");
        }
        return trimmed;
    }

    private static SampleCatalog.Module requireModule(String moduleKey) {
        return SampleCatalog.module(moduleKey)
                .orElseThrow(() -> new NotFoundException("样例模块不存在: " + moduleKey));
    }
}