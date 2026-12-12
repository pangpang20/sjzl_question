package com.sjzl.platform.demo;

import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 样例链路上下文存储（进程内、按「登录主体 + chain_id」隔离）。
 *
 * <p>只保存链路 handoff 值（批次引用、候选对、嫌疑实体等），不涉及业务数据写入；
 * chain_id 由前端生成、调用方可以自由传入，因此存储键绑定登录主体，
 * 避免不同主体复用同一 chain_id 时互相覆盖上下文或回显对方的记录 ID。</p>
 *
 * <p>演示级容量上限 {@value #MAX_CHAINS} 条链路，超出按插入顺序淘汰最旧的一条（重启即清空）。</p>
 */
@Component
public class SampleChainStore {

    static final int MAX_CHAINS = 500;

    /** 主体与 chain_id 的分隔符：username 来自登录主体，不含该字符。 */
    private static final String KEY_SEPARATOR = "|";

    private final Map<String, Map<String, Object>> chains = new LinkedHashMap<>();

    /** 读取链路上下文快照（只读副本，调用方不可改内部状态）。 */
    public synchronized Map<String, Object> snapshot(String owner, String chainId) {
        Map<String, Object> current = chains.get(key(owner, chainId));
        return current == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(current));
    }

    /** 合并本步 handoff 到链路上下文，返回合并后的快照。 */
    public synchronized Map<String, Object> merge(String owner, String chainId, Map<String, Object> values) {
        String key = key(owner, chainId);
        Map<String, Object> current = chains.computeIfAbsent(key, ignored -> new LinkedHashMap<>());
        current.putAll(values);
        while (chains.size() > MAX_CHAINS) {
            Iterator<String> eldest = chains.keySet().iterator();
            String victim = null;
            while (eldest.hasNext()) {
                String candidate = eldest.next();
                if (!candidate.equals(key)) {
                    victim = candidate;
                    break;
                }
            }
            if (victim == null) {
                break;
            }
            chains.remove(victim);
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(current));
    }

    private static String key(String owner, String chainId) {
        return owner + KEY_SEPARATOR + chainId;
    }
}