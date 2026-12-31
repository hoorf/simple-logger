package com.example.logger.consumer;

import org.github.hoorf.logger.aop.LogRecordAspect;
import org.github.hoorf.logger.aop.LogRecordPointcut;
import org.github.hoorf.logger.model.LogRecordContext;
import org.github.hoorf.logger.parse.IParseFunction;
import org.github.hoorf.logger.parse.ParseFunctionFactory;
import org.github.hoorf.logger.parse.ParseService;
import org.github.hoorf.logger.testsupport.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.expression.spel.support.StandardEvaluationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R2-11 / R2-12：消费方启动类不在 org.github.hoorf 包下，完全依赖 starter 自动配置；
 * 无自定义 IParseFunction Bean 时上下文正常启动。
 */
@SpringBootTest(classes = ConsumerApplication.class)
class LogRecordConsumerAutoConfigurationTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ConsumerService consumerService;

    @Autowired
    private ParseService parseService;

    @Autowired
    private ParseFunctionFactory parseFunctionFactory;

    @BeforeEach
    @AfterEach
    void cleanContext() {
        for (int i = 0; i < 16; i++) {
            LogRecordContext.close();
        }
    }

    @Test
    void autoConfigurationProvidesAllBeansOutsideStarterPackage() {
        assertThat(context.getBeansOfType(ParseFunctionFactory.class)).hasSize(1);
        assertThat(context.getBeansOfType(ParseService.class)).hasSize(1);
        assertThat(context.getBeansOfType(Advisor.class)).hasSize(1);

        Advisor advisor = context.getBean("logRecordAdvisor", Advisor.class);
        assertThat(advisor).isInstanceOf(DefaultPointcutAdvisor.class);
        assertThat(((DefaultPointcutAdvisor) advisor).getAdvice()).isInstanceOf(LogRecordAspect.class);
        assertThat(((DefaultPointcutAdvisor) advisor).getPointcut()).isInstanceOf(LogRecordPointcut.class);
        assertThat(AopUtils.isAopProxy(consumerService)).isTrue();
    }

    @Test
    void logRecordWorksInConsumerPackage() {
        try (LogCapture capture = new LogCapture(LogRecordAspect.class)) {
            assertThat(consumerService.echo("123")).isEqualTo("echo:123");
            assertThat(capture.infoMessages()).containsExactly("开始:123", "成功:echo:123");
            assertThat(capture.errorMessages()).isEmpty();
        }
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void contextValuePutInMethodIsVisibleInSuccessTemplate() {
        try (LogCapture capture = new LogCapture(LogRecordAspect.class)) {
            assertThat(consumerService.withContext("9")).isEqualTo("ctx:9");
            assertThat(capture.infoMessages()).containsExactly("操作人:consumer,结果:ctx:9");
        }
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void startsWithoutAnyParseFunctionBeanAndFallsBackOnFunctionTemplateWithWarn() {
        assertThat(context.getBeansOfType(IParseFunction.class)).isEmpty();
        assertThat(parseFunctionFactory.getFunction("searchNo")).isNull();
        assertThat(parseFunctionFactory.isBeforeFunction("searchNo")).isFalse();

        StandardEvaluationContext evaluationContext = new StandardEvaluationContext();
        evaluationContext.setVariable("orderNo", "123");
        assertThat(parseService.getExpression("订单:{#orderNo}", evaluationContext)).isEqualTo("订单:123");

        try (LogCapture capture = new LogCapture(ParseService.class)) {
            String template = "{searchNo({#orderNo})}";
            assertThat(parseService.getExpression(template, evaluationContext)).isEqualTo(template);
            assertThat(capture.warnMessages())
                    .anyMatch(message -> message.contains("template=[" + template + "]")
                            && message.contains("reason="));
            assertThat(capture.errorMessages()).isEmpty();
        }
    }
}
