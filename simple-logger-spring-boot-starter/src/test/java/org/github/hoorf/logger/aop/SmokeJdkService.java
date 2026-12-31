package org.github.hoorf.logger.aop;

import org.github.hoorf.logger.annotation.LogRecord;
import org.springframework.stereotype.Service;

/**
 * JDK 动态代理冒烟测试用业务类:注解标注在实现类方法上.
 */
@Service
public class SmokeJdkService implements SmokeJdkApi {

    @Override
    @LogRecord(success = "jdk:{#result},in:{#input}")
    public String echo(String input) {
        return "echo-" + input;
    }
}
