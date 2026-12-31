package org.github.hoorf.logger.aop;

import org.springframework.stereotype.Service;

/**
 * JDK 动态代理冒烟测试用业务类:注解只声明在接口方法上.
 */
@Service
public class SmokeIfaceOnlyService implements SmokeIfaceOnlyApi {

    @Override
    public String echo(String input) {
        return "echo2-" + input;
    }
}
