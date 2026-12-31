package org.github.hoorf.logger.aop;

import lombok.extern.slf4j.Slf4j;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.github.hoorf.logger.annotation.LogRecord;
import org.github.hoorf.logger.model.LogRecordContext;
import org.github.hoorf.logger.model.LogRecordOperationSource;
import org.github.hoorf.logger.parse.ParseService;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.util.ClassUtils;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;

/**
 * 方法日志记录拦截器(由 {@link org.github.hoorf.logger.config.LogRecordProxyAutoConfiguration}
 * 以 {@link org.springframework.aop.support.DefaultPointcutAdvisor} 方式接入 Spring AOP).
 * <p>
 * 使用 Pointcut 静态匹配而不是 @annotation 切点表达式,以便支持:
 * <ul>
 *     <li>注解标注在实现类方法上(CGLIB/JDK 代理均可);</li>
 *     <li>注解只标注在接口方法上(JDK 动态代理场景).</li>
 * </ul>
 * 支持的内置模板变量:
 * <ul>
 *     <li>{@code #参数名}: 方法参数,参数名不可用时回退为 p0/p1/...</li>
 *     <li>{@code #result}: 方法返回值,方法 void 或返回 null 时该变量为 null</li>
 *     <li>{@code #error}: 抛出的异常对象,支持 {@code #error.message} 等属性访问</li>
 *     <li>{@code #errorMsg}: 异常消息</li>
 *     <li>{@link LogRecordContext#put(String, Object)} 存入的自定义上下文变量</li>
 * </ul>
 * 业务异常会被原样重抛(同一实例、同类型),不会被本拦截器吞掉或包装.
 */
@Slf4j
public class LogRecordAspect implements MethodInterceptor {

    /**
     * DefaultParameterNameDiscoverer 组合了标准反射(-parameters 编译)、
     * LocalVariableTable(调试信息编译)等发现器,任一不可用时仍有回退.
     */
    private ParameterNameDiscoverer parameterNameDiscoverer = new DefaultParameterNameDiscoverer();

    private final ParseService parseService;

    public LogRecordAspect(ParseService parseService) {
        this.parseService = parseService;
    }

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        Method methodOnProxy = invocation.getMethod();
        Class<?> targetClass = AopUtils.getTargetClass(invocation.getThis());

        LogRecord annotation = findLogRecord(methodOnProxy, targetClass);
        if (annotation == null) {
            // 切点命中但注解解析失败时,不阻断业务执行
            return invocation.proceed();
        }
        LogRecordOperationSource operationSource = new LogRecordOperationSource(annotation);

        Method parameterMethod = AopUtils.getMostSpecificMethod(methodOnProxy, targetClass);

        LogRecordContext.open();
        try {
            EvaluationContext evaluationContext = buildEvaluationContext(invocation, parameterMethod);
            if (operationSource.hasBefore()) {
                log(operationSource.getBefore(), evaluationContext);
            }
            try {
                Object result = invocation.proceed();
                evaluationContext.setVariable("result", result);
                if (operationSource.hasSuccess()) {
                    log(operationSource.getAfterSuccess(), evaluationContext);
                }
                return result;
            } catch (Throwable throwable) {
                evaluationContext.setVariable("error", throwable);
                evaluationContext.setVariable("errorMsg", throwable.getMessage());
                if (operationSource.hasError()) {
                    log(operationSource.getAfterError(), evaluationContext);
                }
                // 原样重抛业务异常,保持同一实例、同一类型
                throw throwable;
            }
        } finally {
            LogRecordContext.close();
        }
    }

    /**
     * 查找方法上的 {@link LogRecord} 注解.
     * <p>
     * 查找顺序:目标类实现方法 -> 传入方法本身(可能是接口方法) -> 目标类的全部接口中的同签名方法,
     * 兼容实现类方法、接口方法(JDK 动态代理)、CGLIB 代理等场景;解析过程不会抛出异常.
     *
     * @param method      代理调用的方法(可能为接口方法)
     * @param targetClass 目标类,可能为 null
     * @return 找到的注解;找不到或解析失败时返回 null
     */
    public static LogRecord findLogRecord(Method method, Class<?> targetClass) {
        try {
            if (method == null) {
                return null;
            }
            Class<?> effectiveTargetClass = targetClass != null ? targetClass : method.getDeclaringClass();
            // 1. 目标类实现方法(CGLIB 场景下 method 可能来自代理子类)
            Method mostSpecificMethod = AopUtils.getMostSpecificMethod(method, effectiveTargetClass);
            LogRecord annotation = AnnotatedElementUtils.findMergedAnnotation(mostSpecificMethod, LogRecord.class);
            if (annotation != null) {
                return annotation;
            }
            // 2. 传入方法本身(JDK 动态代理场景下可能为接口方法)
            annotation = AnnotatedElementUtils.findMergedAnnotation(method, LogRecord.class);
            if (annotation != null) {
                return annotation;
            }
            // 3. 目标类全部接口中的同签名方法(接口上声明注解的兜底)
            Set<Class<?>> interfaces = ClassUtils.getAllInterfacesForClassAsSet(effectiveTargetClass);
            for (Class<?> iface : interfaces) {
                try {
                    Method ifaceMethod = iface.getMethod(method.getName(), method.getParameterTypes());
                    annotation = AnnotatedElementUtils.findMergedAnnotation(ifaceMethod, LogRecord.class);
                    if (annotation != null) {
                        return annotation;
                    }
                } catch (NoSuchMethodException ignored) {
                    // 接口未声明该方法,继续
                }
            }
            return null;
        } catch (Throwable t) {
            log.warn("resolve @LogRecord annotation failed for method [{}], skip log record", method, t);
            return null;
        }
    }

    /**
     * 构建求值上下文:方法参数(参数名不可用回退 p0/p1/...)以及 LogRecordContext 变量.
     */
    private EvaluationContext buildEvaluationContext(MethodInvocation invocation, Method parameterMethod) {
        EvaluationContext evaluationContext = new StandardEvaluationContext();
        Object[] args = invocation.getArguments();
        String[] parameterNames = discoverParameterNames(parameterMethod, args);
        int bound = parameterNames == null ? 0 : Math.min(parameterNames.length, args.length);
        for (int i = 0; i < bound; i++) {
            if (parameterNames[i] == null) {
                continue;
            }
            evaluationContext.setVariable(parameterNames[i], args[i]);
        }
        return evaluationContext;
    }

    /**
     * 发现方法参数名;任何情况下不抛异常,不可用时返回 p0/p1/... 回退名.
     */
    private String[] discoverParameterNames(Method parameterMethod, Object[] args) {
        try {
            if (parameterMethod != null) {
                String[] parameterNames = parameterNameDiscoverer.getParameterNames(parameterMethod);
                if (parameterNames != null && parameterNames.length > 0) {
                    return parameterNames;
                }
            }
            return fallbackParameterNames(args);
        } catch (Throwable t) {
            log.warn("discover method parameter names failed for [{}], use fallback names", parameterMethod, t);
            return fallbackParameterNames(args);
        }
    }

    private String[] fallbackParameterNames(Object[] args) {
        int length = args == null ? 0 : args.length;
        String[] names = new String[length];
        for (int i = 0; i < length; i++) {
            names[i] = "p" + i;
        }
        return names;
    }

    private void log(String template, EvaluationContext evaluationContext) {
        Map<String, Object> contextVariables = LogRecordContext.get();
        if (contextVariables != null) {
            contextVariables.forEach(evaluationContext::setVariable);
        }
        String result = parseService.getExpression(template, evaluationContext);
        log.info("{}", result);
    }
}
