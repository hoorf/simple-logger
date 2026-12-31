package org.github.hoorf.logger;

import org.github.hoorf.logger.aop.LogRecordAspect;
import org.github.hoorf.logger.aop.LogRecordPointcut;
import org.github.hoorf.logger.parse.IParseFunction;
import org.github.hoorf.logger.parse.ParseFunctionFactory;
import org.github.hoorf.logger.parse.ParseService;
import org.github.hoorf.logger.testsupport.LogCapture;
import org.junit.jupiter.api.Test;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.expression.spel.support.StandardEvaluationContext;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class SimpleLoggerSpringBootStarterApplicationTests {

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private ParseService parseService;

    @Autowired
    private ParseFunctionFactory parseFunctionFactory;

    @Test
    void contextLoads() {
        assertThat(applicationContext).isNotNull();
        assertThat(parseService).isNotNull();
        assertThat(parseFunctionFactory).isNotNull();
        assertThat(applicationContext.getBeansOfType(ParseService.class)).hasSize(1);
        assertThat(applicationContext.getBeansOfType(ParseFunctionFactory.class)).hasSize(1);
    }

    @Test
    void autoConfigurationRegistersLogRecordAdvisor() {
        assertThat(applicationContext.getBeansOfType(Advisor.class)).isNotEmpty();
        Advisor advisor = applicationContext.getBean("logRecordAdvisor", Advisor.class);

        assertThat(advisor).isInstanceOf(DefaultPointcutAdvisor.class);
        assertThat(((DefaultPointcutAdvisor) advisor).getAdvice()).isInstanceOf(LogRecordAspect.class);
        assertThat(((DefaultPointcutAdvisor) advisor).getPointcut()).isInstanceOf(LogRecordPointcut.class);
    }

    @Test
    void parseServiceBeanEvaluatesParamAndObjectTemplates() {
        StandardEvaluationContext evaluationContext = new StandardEvaluationContext();
        evaluationContext.setVariable("orderNo", "123");

        assertThat(parseService.getExpression("订单号: {#orderNo} 已生成", evaluationContext))
                .isEqualTo("订单号: 123 已生成");
        assertThat(parseService.getExpression("plain text", evaluationContext))
                .isEqualTo("plain text");
    }

    @Test
    void starterContextHasNoCustomParseFunctionsAndLookupsAreSafe() {
        assertThat(applicationContext.getBeansOfType(IParseFunction.class)).isEmpty();
        assertThat(parseFunctionFactory.getFunction("searchNo")).isNull();
        assertThat(parseFunctionFactory.isBeforeFunction("searchNo")).isFalse();
    }

    @Test
    void functionTemplateFallsBackWithWarnWhenNoCustomFunctionsRegistered() {
        StandardEvaluationContext evaluationContext = new StandardEvaluationContext();
        evaluationContext.setVariable("orderNo", "123");
        String template = "{searchNo({#orderNo})}";

        try (LogCapture capture = new LogCapture(ParseService.class)) {
            assertThat(parseService.getExpression(template, evaluationContext)).isEqualTo(template);
            assertThat(capture.warnMessages())
                    .anyMatch(message -> message.contains("template=[" + template + "]")
                            && message.contains("reason="));
            assertThat(capture.errorMessages()).isEmpty();
        }
    }
}
