package com.sjzl.platform;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * 平台层入口：模块 A 编排、审计、MDM 与工作台 API（S1 交付骨架 + 模块 A）。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@MapperScan("com.sjzl.platform.**.mapper")
public class PlatformApplication {

    public static void main(String[] args) {
        SpringApplication.run(PlatformApplication.class, args);
    }
}