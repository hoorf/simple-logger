package org.github.hoorf.logger.config;

import org.github.hoorf.logger.parse.IParseFunction;
import org.github.hoorf.logger.parse.ParseFunctionFactory;
import org.github.hoorf.logger.parse.ParseService;
import org.github.hoorf.logger.parse.SearchNoFunction;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.expression.spel.support.StandardEvaluationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LogRecordProxyAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(LogRecordProxyAutoConfiguration.class);

    @Test
    void createsParseFunctionFactoryBeanWithoutAnyFunctions() {
        contextRunner.run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            assertThat(context.getBeansOfType(ParseFunctionFactory.class)).hasSize(1);

            ParseFunctionFactory factory = context.getBean(ParseFunctionFactory.class);
            assertThat(factory).isNotNull();
            // Known limitation: empty function list leaves the internal map null.
            assertThatThrownBy(() -> factory.getFunction("searchNo"))
                    .isInstanceOf(NullPointerException.class);
        });
    }

    @Test
    void registersProvidedParseFunctionsByName() {
        contextRunner
                .withBean("searchNoFunction", IParseFunction.class, SearchNoFunction::new)
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    ParseFunctionFactory factory = context.getBean(ParseFunctionFactory.class);

                    assertThat(factory.getFunction("searchNo")).isInstanceOf(SearchNoFunction.class);
                    assertThat(factory.getFunction("searchNo").apply("123")).isEqualTo("查询号为: 123");
                });
    }

    @Test
    void wiresFactoryIntoParseServiceAndEvaluatesFunctionTemplates() {
        contextRunner
                .withBean(ParseService.class)
                .withBean("searchNoFunction", IParseFunction.class, SearchNoFunction::new)
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    ParseService parseService = context.getBean(ParseService.class);
                    StandardEvaluationContext evaluationContext = new StandardEvaluationContext();
                    evaluationContext.setVariable("orderNo", "123");

                    assertThat(parseService.getExpression("订单{searchNo({#orderNo})}", evaluationContext))
                            .isEqualTo("订单查询号为: 123");
                });
    }

    @Test
    void parseServiceWithNoCustomFunctionsStillEvaluatesParamsAndFallsBackOnFunctions() {
        contextRunner
                .withBean(ParseService.class)
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    ParseService parseService = context.getBean(ParseService.class);
                    StandardEvaluationContext evaluationContext = new StandardEvaluationContext();
                    evaluationContext.setVariable("orderNo", "123");

                    assertThat(parseService.getExpression("订单号: {#orderNo}", evaluationContext))
                            .isEqualTo("订单号: 123");
                    String functionTemplate = "{searchNo({#orderNo})}";
                    assertThat(parseService.getExpression(functionTemplate, evaluationContext))
                            .isEqualTo(functionTemplate);
                });
    }
}
