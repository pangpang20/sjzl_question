package com.sjzl.platform.demo;

import com.sjzl.platform.audit.AuditService;
import com.sjzl.platform.exception.NotFoundException;
import com.sjzl.platform.security.PermissionEvaluator;
import com.sjzl.platform.security.UserPrincipal;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** 模块 B：PPRL 批次（B1–B6 参数面板）+ 演示级运行结果。 */
@Service
public class ModuleBService {

    private final DemoStore store;
    private final ViewBuilder views;
    private final PermissionEvaluator evaluator;
    private final AuditService auditService;

    public ModuleBService(DemoStore store, ViewBuilder views, PermissionEvaluator evaluator, AuditService audit) {
        this.store = store;
        this.views = views;
        this.evaluator = evaluator;
        this.auditService = audit;
    }

    public List<Views.PprlBatchView> batches() {
        return store.pprlBatches.values().stream()
                .sorted(Comparator.comparing(Models.PprlBatch::createdAt).reversed())
                .map(views::batch).toList();
    }

    public Views.PprlBatchView create(DemoRequests.PprlBatchRequest request, UserPrincipal user) {
        if (request.name() == null || request.name().isBlank()) {
            throw new IllegalArgumentException("name 不能为空");
        }
        int qgram = request.bfQgram() == null ? 3 : request.bfQgram();
        int hashCount = request.bfHashCount() == null ? 4096 : request.bfHashCount();
        if (qgram < 2 || qgram > 6) {
            throw new IllegalArgumentException("bf_qgram 必须在 2~6 之间");
        }
        if (hashCount < 64 || hashCount > 65536) {
            throw new IllegalArgumentException("bf_hash_count 必须在 64~65536 之间");
        }
        BigDecimal epsilon = request.epsilon() == null ? new BigDecimal("1.5") : request.epsilon();
        if (epsilon.compareTo(BigDecimal.ONE) < 0 || epsilon.compareTo(new BigDecimal("3")) > 0) {
            throw new IllegalArgumentException("epsilon 必须在 1.0~3.0 之间（差分隐私发布）");
        }
        long id = store.nextId();
        Models.PprlBatch batch = new Models.PprlBatch(id, request.name(),
                request.blockKeys() == null ? "name_prefix,region_code" : request.blockKeys(),
                qgram, hashCount, epsilon, "DRAFT", 0, 0, LocalDateTime.now(), null, null);
        store.pprlBatches.put(id, batch);
        auditService.record("PPRL_BATCH_CREATE", user.username(), "pprl_batch=" + id, epsilon,
                Map.of("block_keys", batch.blockKeys(), "bf_qgram", qgram, "bf_hash_count", hashCount));
        return views.batch(batch);
    }

    public Views.PprlBatchView update(long id, DemoRequests.PprlBatchRequest request, UserPrincipal user) {
        Models.PprlBatch existing = require(id);
        Models.PprlBatch updated = new Models.PprlBatch(id,
                request.name() == null || request.name().isBlank() ? existing.name() : request.name(),
                request.blockKeys() == null || request.blockKeys().isBlank()
                        ? existing.blockKeys() : request.blockKeys(),
                request.bfQgram() == null ? existing.bfQgram() : request.bfQgram(),
                request.bfHashCount() == null ? existing.bfHashCount() : request.bfHashCount(),
                request.epsilon() == null ? existing.epsilon() : request.epsilon(),
                "DRAFT".equals(existing.status()) ? "DRAFT" : existing.status(),
                existing.candidatePairs(), existing.matchedPairs(), existing.createdAt(), existing.finishedAt(),
                existing.ingestBatchRef());
        store.pprlBatches.put(id, updated);
        auditService.record("PPRL_BATCH_UPDATE", user.username(), "pprl_batch=" + id, updated.epsilon(),
                Map.of("bf_qgram", updated.bfQgram()));
        return views.batch(updated);
    }

    public void delete(long id, UserPrincipal user) {
        Models.PprlBatch existing = require(id);
        if ("SUCCEEDED".equals(existing.status())) {
            throw new IllegalArgumentException("已成功运行的批次不可删除，请保留审计链路");
        }
        store.pprlBatches.remove(id);
        auditService.record("PPRL_BATCH_DELETE", user.username(), "pprl_batch=" + id, null, Map.of());
    }

    /** 演示级运行：按参数确定性产出候选对/匹配对规模（非生产结论）。 */
    public Views.PprlBatchView run(long id, UserPrincipal user) {
        Models.PprlBatch existing = require(id);
        evaluator.require(user, "b:run");
        int candidates = Math.max(20, existing.bfHashCount() / 6);
        int matched = BigDecimal.valueOf(candidates)
                .multiply(new BigDecimal("0.35").add(existing.epsilon().multiply(new BigDecimal("0.02"))))
                .setScale(0, RoundingMode.HALF_UP).intValue();
        Models.PprlBatch finished = new Models.PprlBatch(id, existing.name(), existing.blockKeys(),
                existing.bfQgram(), existing.bfHashCount(), existing.epsilon(), "SUCCEEDED", candidates, matched,
                existing.createdAt(), LocalDateTime.now(), existing.ingestBatchRef());
        store.pprlBatches.put(id, finished);
        auditService.record("PPRL_BATCH_RUN", user.username(), "pprl_batch=" + id, existing.epsilon(),
                Map.of("candidate_pairs", candidates, "matched_pairs", matched));
        return views.batch(finished);
    }

    private Models.PprlBatch require(long id) {
        Models.PprlBatch batch = store.pprlBatches.get(id);
        if (batch == null) {
            throw new NotFoundException("PPRL 批次不存在: " + id);
        }
        return batch;
    }
}