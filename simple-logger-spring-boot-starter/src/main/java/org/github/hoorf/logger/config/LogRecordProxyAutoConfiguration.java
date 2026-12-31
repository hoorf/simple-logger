package org.github.hoorf.logger.config;

import org.github.hoorf.logger.aop.LogRecordAspect;
import org.github.hoorf.logger.aop.LogRecordPointcut;
import org.github.hoorf.logger.parse.IParseFunction;
import org.github.hoorf.logger.parse.ParseFunctionFactory;
import org.github.hoorf.logger.parse.ParseService;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * simple-logger 自动配置.
 * <p>
 * 说明:ParseService 通过本配置注册(而不是组件扫描),保证只引入 starter 不扫描包路径的
 * 应用也能获得完整能力;消费者可通过定义自己的同名 Bean 覆盖.
 */
@Configuration
public class LogRecordProxyAutoConfiguration {

    /**
     * 没有任何 IParseFunction Bean 时,Spring 会注入空集合,ParseFunctionFactory 空注册也能正常工作.
     */
    @Bean
    @ConditionalOnMissingBean
    public ParseFunctionFactory parseFunctionFactory(@Autowired(required = false) List<IParseFunction> parseFunctions) {
        return new ParseFunctionFactory(parseFunctions);
    }

    @Bean
    @ConditionalOnMissingBean
    public ParseService parseService(ParseFunctionFactory parseFunctionFactory) {
        return new ParseService(parseFunctionFactory);
    }

    @Bean
    public DefaultPointcutAdvisor logRecordAdvisor(ParseService parseService) {
        LogRecordPointcut pointcut = new LogRecordPointcut();
        return new DefaultPointcutAdvisor(pointcut, new LogRecordAspect(parseService));
    }
}
