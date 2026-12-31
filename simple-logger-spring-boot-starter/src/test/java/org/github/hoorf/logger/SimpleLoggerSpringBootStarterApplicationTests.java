package org.github.hoorf.logger;

import org.github.hoorf.logger.aop.LogRecordAspect;
import org.github.hoorf.logger.parse.IParseFunction;
import org.github.hoorf.logger.parse.ParseFunctionFactory;
import org.github.hoorf.logger.parse.ParseService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.expression.spel.support.StandardEvaluationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class SimpleLoggerSpringBootStarterApplicationTests {

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private ParseService parseService;

    @Autowired
    private ParseFunctionFactory parseFunctionFactory;

    @Autowired
    private LogRecordAspect logRecordAspect;

    @Test
    void contextLoads() {
        assertThat(applicationContext).isNotNull();
        assertThat(parseService).isNotNull();
        assertThat(parseFunctionFactory).isNotNull();
        assertThat(logRecordAspect).isNotNull();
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
    void starterContextHasNoCustomParseFunctionsByDefault() {
        assertThat(applicationContext.getBeansOfType(IParseFunction.class)).isEmpty();
        assertThatThrownBy(() -> parseFunctionFactory.getFunction("searchNo"))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void functionTemplateFallsBackWhenNoCustomFunctionsRegistered() {
        StandardEvaluationContext evaluationContext = new StandardEvaluationContext();
        evaluationContext.setVariable("orderNo", "123");
        String template = "{searchNo({#orderNo})}";

        assertThat(parseService.getExpression(template, evaluationContext)).isEqualTo(template);
    }
}
