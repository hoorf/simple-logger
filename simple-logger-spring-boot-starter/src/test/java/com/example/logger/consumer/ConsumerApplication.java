package com.example.logger.consumer;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * 位于 org.github.hoorf 之外的模拟消费方启动类，不扫描 starter 包，完全依赖自动配置。
 */
@SpringBootConfiguration
@EnableAutoConfiguration
public class ConsumerApplication {

    @Bean
    public ConsumerService consumerService() {
        return new ConsumerService();
    }
}
