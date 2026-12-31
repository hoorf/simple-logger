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
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.util.StringUtils;

import java.lang.reflect.Method;

/**
 * 方法日志记录拦截器,由 {@link org.github.hoorf.logger.config.LogRecordProxyAutoConfiguration}
 * 以 {@code DefaultPointcutAdvisor(new LogRecordPointcut(), ...)} 方式接入 Spring AOP.
 * <p>
 * 支持的内置模板变量(优先级:阶段变量 &gt; LogRecordContext &gt; 方法参数):
 * <ul>
 *     <li>{@code #p0..#pN}: 方法实参的位置别名,始终绑定;能发现参数名时同时绑定 {@code #参数名}</li>
 *     <li>{@code #result}: 仅 success 阶段绑定,方法返回值(void/返回 null 时为 null)</li>
 *     <li>{@code #error}: 仅 error 阶段绑定,抛出的原始异常对象(与重抛的是同一实例),支持 {@code #error.message}</li>
 *     <li>{@code #errorMsg}: 仅 error 阶段绑定,异常消息;消息为 null 时回退异常类简单名(匿名类回退全限定名)</li>
 *     <li>{@link LogRecordContext#put(String, Object)} 存入的自定义上下文变量</li>
 * </ul>
 * 业务异常(含 Error)先渲染 error 模板后以同一实例、同一类型原样重抛;
 * 日志渲染的任何失败都不会改变业务返回值或业务异常.
 */
@Slf4j
public class LogRecordAspect implements MethodInterceptor {

    private final ParseService parseService;
    private final ParameterNameDiscoverer parameterNameDiscoverer;

    public LogRecordAspect(ParseService parseService) {
        this(parseService, new DefaultParameterNameDiscoverer());
    }

    /**
     * DefaultParameterNameDiscoverer 组合了标准反射(-parameters 编译)、
     * LocalVariableTable(调试信息编译)与 Kotlin 反射发现器,任一不可用时仍有回退;
     * 测试可注入自定义发现器.
     */
    public LogRecordAspect(ParseService parseService, ParameterNameDiscoverer parameterNameDiscoverer) {
        this.parseService = parseService;
        this.parameterNameDiscoverer = parameterNameDiscoverer;
    }

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        Method method = invocation.getMethod();
        Object target = invocation.getThis();
        Class<?> targetClass = (target != null)
                ? AopUtils.getTargetClass(target) : method.getDeclaringClass();

        LogRecord annotation = LogRecordPointcut.findAnnotation(method, targetClass);
        if (annotation == null) {
            // 切点命中但注解解析失败时,不阻断业务执行
            return invocation.proceed();
        }
        LogRecordOperationSource source = new LogRecordOperationSource(annotation);
        if (!source.hasAny()) {
            // 三个模板全为空白:不开启上下文、不产生日志,直接执行业务
            return invocation.proceed();
        }

        Method specificMethod = AopUtils.getMostSpecificMethod(method, targetClass);
        StandardEvaluationContext context =
                buildEvaluationContext(invocation.getArguments(), method, specificMethod);

        LogRecordContext.open();
        try {
            if (source.hasBefore()) {
                safeLog(source.getBefore(), context, Phase.BEFORE, null, null);
            }
            Object result;
            try {
                result = invocation.proceed();
            } catch (Throwable ex) {
                if (source.hasError()) {
                    safeLog(source.getAfterError(), context, Phase.ERROR, null, ex);
                }
                // 原样重抛业务异常,保持同一实例、同一类型
                throw ex;
            }
            if (source.hasSuccess()) {
                safeLog(source.getAfterSuccess(), context, Phase.SUCCESS, result, null);
            }
            return result;
        } finally {
            LogRecordContext.close();
        }
    }

    private enum Phase {BEFORE, SUCCESS, ERROR}

    /**
     * 安全渲染并输出日志:合并上下文、绑定阶段变量、渲染、输出;
     * 渲染与输出的任何异常都不向外抛,保证日志失败不影响业务.
     */
    private void safeLog(String template, StandardEvaluationContext context,
                         Phase phase, Object result, Throwable error) {
        String rendered = template;
        try {
            // 1. 合并 LogRecordContext 当前帧(context 覆盖参数)
            LogRecordContext.get().forEach(context::setVariable);
            // 2. 绑定阶段变量(阶段变量覆盖 context 与参数)
            if (phase == Phase.SUCCESS) {
                context.setVariable("result", result);
            } else if (phase == Phase.ERROR) {
                context.setVariable("error", error);
                context.setVariable("errorMsg", errorMessage(error));
            }
            // 3. 渲染(ParseService 自身保证模板问题不抛异常;此处兜底意外异常)
            rendered = parseService.getExpression(template, context);
        } catch (Exception e) {
            log.warn("LogRecord render failed, fallback raw template=[{}], reason={}",
                    template, e.toString());
            rendered = template;
        }
        try {
            log.info("{}", rendered);
        } catch (Exception e) {
            // 日志后端异常不得影响业务;无法再记录时直接忽略
        }
    }

    /**
     * 异常消息;message 为 null 时回退异常类简单名,简单名为空(匿名类等)回退全限定名.
     */
    private static String errorMessage(Throwable error) {
        if (error == null) {
            return "";
        }
        String msg = error.getMessage();
        if (msg != null) {
            return msg;
        }
        String simple = error.getClass().getSimpleName();
        return simple.isEmpty() ? error.getClass().getName() : simple;
    }

    /**
     * 构建求值上下文:位置别名 p0..pN 始终绑定;可发现的真实参数名同时绑定;任何情况下不抛异常.
     */
    private StandardEvaluationContext buildEvaluationContext(
            Object[] args, Method method, Method specificMethod) {
        StandardEvaluationContext context = new StandardEvaluationContext();
        Object[] actualArgs = (args == null) ? new Object[0] : args;
        // 无参方法无需参数名发现(部分发现器对无参方法会抛异常),直接返回
        String[] names = actualArgs.length == 0 ? null : discoverQuietly(specificMethod);
        if (actualArgs.length > 0 && isEmpty(names) && specificMethod != method) {
            // JDK 动态代理下 specificMethod 为实现方法,method 为接口方法,依次尝试
            names = discoverQuietly(method);
        }
        for (int i = 0; i < actualArgs.length; i++) {
            context.setVariable("p" + i, actualArgs[i]);
            if (names != null && i < names.length && StringUtils.hasText(names[i])) {
                context.setVariable(names[i], actualArgs[i]);
            }
        }
        return context;
    }

    private String[] discoverQuietly(Method m) {
        try {
            if (m == null) {
                return null;
            }
            return parameterNameDiscoverer.getParameterNames(m);
        } catch (Exception e) {
            log.warn("Parameter name discovery failed for {}, fallback to p0..pN", m, e);
            return null;
        }
    }

    private boolean isEmpty(String[] names) {
        return names == null || names.length == 0;
    }
}
