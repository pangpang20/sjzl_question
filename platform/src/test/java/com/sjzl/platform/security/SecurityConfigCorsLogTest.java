package com.sjzl.platform.security;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.config.annotation.CorsRegistry;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * CORS 策略变更必须留跟踪日志：运维需能核验当前生效的允许来源，
 * 以便定位部署来源收到 {@code 403 Invalid CORS request} 的原因。
 */
class SecurityConfigCorsLogTest {

    @Test
    void effectiveAllowedOriginsAreLoggedWhenCorsMappingIsRegistered() {
        Logger logger = (Logger) LoggerFactory.getLogger(SecurityConfig.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            SecurityConfig config = new SecurityConfig(
                    mock(PermissionInterceptor.class),
                    new CorsProperties(List.of("http://139.159.242.153:5173")));

            config.addCorsMappings(new CorsRegistry());
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list)
                .anyMatch(event -> event.getFormattedMessage()
                        .contains("http://139.159.242.153:5173"));
    }
}