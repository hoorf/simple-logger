package org.github.hoorf.logger.aop;

import org.springframework.aop.support.StaticMethodMatcherPointcut;

import java.lang.reflect.Method;

/**
 * 日志切点:只要方法(含其接口方法)能解析到 {@link org.github.hoorf.logger.annotation.LogRecord}
 * 注解即命中.相比 @annotation 切点表达式,本切点在 JDK 动态代理下也能匹配
 * 只声明在接口方法上的注解(参考 Spring 事务 TransactionAttributeSourcePointcut 的做法).
 */
public class LogRecordPointcut extends StaticMethodMatcherPointcut {

    @Override
    public boolean matches(Method method, Class<?> targetClass) {
        return LogRecordAspect.findLogRecord(method, targetClass) != null;
    }
}
