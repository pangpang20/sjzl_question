package com.sjzl.platform.client;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 算法层调用客户端装配（连接/读超时可配，便于批量导入场景放宽）。
 */
@Configuration(proxyBeanMethods = false)
public class AlgoClientConfig {

    @Bean
    RestClient algoRestClient(AlgoProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeoutMs());
        factory.setReadTimeout(properties.readTimeoutMs());
        return RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(factory)
                .build();
    }

    @Bean
    AlgoClient algoClient(RestClient algoRestClient) {
        return new RestAlgoClient(algoRestClient);
    }
}