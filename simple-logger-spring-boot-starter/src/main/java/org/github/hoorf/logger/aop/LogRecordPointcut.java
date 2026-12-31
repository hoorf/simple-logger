package org.github.hoorf.logger.aop;

import org.github.hoorf.logger.annotation.LogRecord;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.StaticMethodMatcherPointcut;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.Method;
import java.util.Set;

/**
 * 日志切点:只要方法(含其接口方法)能解析到 {@link LogRecord} 注解即命中.
 * <p>
 * 相比 @annotation 切点表达式,本切点同时拿到 method 与 targetClass,在 JDK 动态代理与 CGLIB 下
 * 都能匹配只声明在接口方法上的注解(参考 Spring 事务 TransactionAttributeSourcePointcut 的做法);
 * 解析顺序:目标类最具体实现方法 &gt; 当前调用方法 &gt; 目标类所有接口中的同签名方法.
 */
public class LogRecordPointcut extends StaticMethodMatcherPointcut {

    @Override
    public boolean matches(Method method, Class<?> targetClass) {
        return findAnnotation(method, targetClass) != null;
    }

    /**
     * 查找方法上的 {@link LogRecord} 注解.
     * <p>
     * 查找顺序:目标类最具体实现方法(AopUtils.getMostSpecificMethod) → 当前调用方法
     * (JDK 动态代理下可能为接口方法) → 目标类全部接口中的同签名方法(CGLIB 下接口注解兜底);
     * 使用 {@link AnnotatedElementUtils#findMergedAnnotation} 支持组合注解;解析过程不会抛出异常.
     *
     * @param method      代理调用的方法(可能为接口方法),可为 null
     * @param targetClass 目标类,可为 null
     * @return 找到的注解;找不到或解析失败时返回 null
     */
    public static LogRecord findAnnotation(Method method, Class<?> targetClass) {
        try {
            if (method == null) {
                return null;
            }
            Method specific = (targetClass != null)
                    ? AopUtils.getMostSpecificMethod(method, targetClass) : method;
            LogRecord annotation = lookup(specific);
            if (annotation != null) {
                return annotation;
            }
            if (specific != method) {
                annotation = lookup(method);
                if (annotation != null) {
                    return annotation;
                }
            }
            if (targetClass != null) {
                Set<Class<?>> interfaces = ClassUtils.getAllInterfacesForClassAsSet(targetClass);
                for (Class<?> iface : interfaces) {
                    Method ifaceMethod = ReflectionUtils.findMethod(
                            iface, method.getName(), method.getParameterTypes());
                    annotation = lookup(ifaceMethod);
                    if (annotation != null) {
                        return annotation;
                    }
                }
            }
            return null;
        } catch (Throwable t) {
            // 注解解析任何情况下不应影响业务执行
            return null;
        }
    }

    private static LogRecord lookup(Method method) {
        return method == null ? null
                : AnnotatedElementUtils.findMergedAnnotation(method, LogRecord.class);
    }
}
