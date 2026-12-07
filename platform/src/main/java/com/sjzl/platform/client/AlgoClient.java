package com.sjzl.platform.client;

import java.util.Map;

/**
 * 算法层客户端契约。
 *
 * <p>平台层只通过本接口访问算法层，测试可用替身实现，S2 起 gRPC 实现可替换 REST 实现而不影响业务代码。</p>
 */
public interface AlgoClient {

    /** 执行一次导入（模块 A 的 A1）。 */
    Map<String, Object> ingest(Map<String, Object> body);

    /** 按物理行号重试失败行。 */
    Map<String, Object> retry(Map<String, Object> body);

    /** 校验一份字段映射配置。 */
    Map<String, Object> validateMapping(Map<String, Object> body);

    /** 算法层健康详情。 */
    Map<String, Object> health();
}