package org.github.hoorf.logger.config;

import org.github.hoorf.logger.aop.LogRecordAspect;
import org.github.hoorf.logger.aop.LogRecordPointcut;
import org.github.hoorf.logger.parse.IParseFunction;
import org.github.hoorf.logger.parse.ParseFunctionFactory;
import org.github.hoorf.logger.parse.ParseService;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.stream.Collectors;

/**
 * simple-logger 自动配置.
 * <p>
 * ParseService 与 logRecordAdvisor 由本配置注册(而不是依赖使用方组件扫描),
 * 保证启动类不在 org.github.hoorf 包下的消费方也能使用 @LogRecord;
 * 全部 Bean 加 {@code @ConditionalOnMissingBean} 退让,允许消费方覆盖;
 * advisor 按 Bean 名称(logRecordAdvisor)退让,避免误让位于容器中其它 Advisor.
 */
@Configuration(proxyBeanMethods = false)
public class LogRecordProxyAutoConfiguration {

    /**
     * 没有任何 IParseFunction Bean 时注入空列表,ParseFunctionFactory 空注册也能正常工作.
     */
    @Bean
    @ConditionalOnMissingBean
    public ParseFunctionFactory parseFunctionFactory(ObjectProvider<IParseFunction> parseFunctions) {
        List<IParseFunction> functions = parseFunctions.orderedStream().collect(Collectors.toList());
        return new ParseFunctionFactory(functions);
    }

    @Bean
    @ConditionalOnMissingBean
    public ParseService parseService(ParseFunctionFactory parseFunctionFactory) {
        return new ParseService(parseFunctionFactory);
    }

    @Bean
    @ConditionalOnMissingBean(name = "logRecordAdvisor")
    public Advisor logRecordAdvisor(ParseService parseService) {
        return new DefaultPointcutAdvisor(new LogRecordPointcut(), new LogRecordAspect(parseService));
    }
}
