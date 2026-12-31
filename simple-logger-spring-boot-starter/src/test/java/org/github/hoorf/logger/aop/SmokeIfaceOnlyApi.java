package org.github.hoorf.logger.aop;

import org.github.hoorf.logger.annotation.LogRecord;

/**
 * JDK 动态代理冒烟测试用接口:注解只声明在接口方法上.
 */
public interface SmokeIfaceOnlyApi {

    @LogRecord(success = "iface:{#result},in:{#input}")
    String echo(String input);
}
