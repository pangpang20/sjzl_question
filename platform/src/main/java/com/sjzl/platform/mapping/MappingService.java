package com.sjzl.platform.mapping;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sjzl.platform.audit.AuditService;
import com.sjzl.platform.client.AlgoClient;
import com.sjzl.platform.exception.NotFoundException;
import com.sjzl.platform.ingest.entity.FieldMappingDoc;
import com.sjzl.platform.ingest.mapper.FieldMappingDocMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 字段映射配置管理（FR-A1「字段映射可配置」）。
 *
 * <p>配置的合法性由算法层校验（同一份校验逻辑，避免两套规则漂移）；
 * 平台层负责版本化保存与审计留痕。</p>
 */
@Service
public class MappingService {

    private static final Logger log = LoggerFactory.getLogger(MappingService.class);

    private final AlgoClient algoClient;
    private final FieldMappingDocMapper mappingDocMapper;
    private final AuditService auditService;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    public MappingService(AlgoClient algoClient,
                          FieldMappingDocMapper mappingDocMapper,
                          AuditService auditService,
                          com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        this.algoClient = algoClient;
        this.mappingDocMapper = mappingDocMapper;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> validate(Map<String, Object> mapping, String operator) {
        Map<String, Object> response = algoClient.validateMapping(Map.of("mapping", mapping));
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("valid", response.get("valid"));
        detail.put("source_sys", response.get("source_sys"));
        detail.put("version", response.get("version"));
        detail.put("signature", response.get("signature"));
        detail.put("problems", response.get("problems"));
        auditService.record("MAPPING_VALIDATE", operator, "source_sys=" + response.get("source_sys"), null, detail);
        return response;
    }

    @Transactional
    public FieldMappingDoc save(String sourceSys, Map<String, Object> mapping, String operator) {
        if (mapping == null || mapping.isEmpty()) {
            throw new IllegalArgumentException("映射配置不能为空");
        }
        if (sourceSys != null && !sourceSys.isBlank()
                && !sourceSys.equals(String.valueOf(mapping.get("source_sys")))) {
            throw new IllegalArgumentException("路径中的 source_sys 与配置内容不一致");
        }
        Map<String, Object> validation = algoClient.validateMapping(Map.of("mapping", mapping));
        if (!Boolean.TRUE.equals(validation.get("valid"))) {
            throw new IllegalArgumentException("映射配置非法: " + validation.get("problems"));
        }

        FieldMappingDoc doc = new FieldMappingDoc();
        doc.setSourceSys(String.valueOf(validation.get("source_sys")));
        doc.setVersion(String.valueOf(validation.get("version")));
        doc.setSignature(String.valueOf(validation.get("signature")));
        doc.setConfigJson(writeJson(mapping));
        doc.setEnabled(Boolean.TRUE);
        doc.setUpdatedBy(operator);
        doc.setUpdatedAt(LocalDateTime.now());
        mappingDocMapper.insert(doc);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("source_sys", doc.getSourceSys());
        detail.put("version", doc.getVersion());
        detail.put("signature", doc.getSignature());
        detail.put("rules_count", validation.get("rules_count"));
        auditService.record("MAPPING_SAVE", operator, "source_sys=" + doc.getSourceSys(), null, detail);
        log.info("映射配置已保存 source={} version={} signature={}",
                doc.getSourceSys(), doc.getVersion(), doc.getSignature());
        return doc;
    }

    public FieldMappingDoc latest(String sourceSys) {
        LambdaQueryWrapper<FieldMappingDoc> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(FieldMappingDoc::getSourceSys, sourceSys)
                .eq(FieldMappingDoc::getEnabled, Boolean.TRUE)
                .orderByDesc(FieldMappingDoc::getVersion)
                .orderByDesc(FieldMappingDoc::getId)
                .last("limit 1");
        List<FieldMappingDoc> docs = mappingDocMapper.selectList(wrapper);
        if (docs.isEmpty()) {
            throw new NotFoundException("数据源 " + sourceSys + " 尚无已启用映射配置");
        }
        return docs.get(0);
    }

    private String writeJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalArgumentException("映射配置序列化失败: " + exception.getMessage());
        }
    }
}