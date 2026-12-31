package org.github.hoorf.logger.config;

import org.github.hoorf.logger.aop.LogRecordAspect;
import org.github.hoorf.logger.aop.LogRecordPointcut;
import org.github.hoorf.logger.parse.IParseFunction;
import org.github.hoorf.logger.parse.ParseFunctionFactory;
import org.github.hoorf.logger.parse.ParseService;
import org.github.hoorf.logger.parse.SearchNoFunction;
import org.github.hoorf.logger.testsupport.LogCapture;
import org.junit.jupiter.api.Test;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.expression.spel.support.StandardEvaluationContext;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

class LogRecordProxyAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(LogRecordProxyAutoConfiguration.class));

    @Test
    void createsFactoryParseServiceAndAdvisorBeansWithoutAnyFunctions() {
        contextRunner.run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            assertThat(context.getBeansOfType(ParseFunctionFactory.class)).hasSize(1);
            assertThat(context.getBeansOfType(ParseService.class)).hasSize(1);
            assertThat(context.getBeansOfType(Advisor.class)).hasSize(1);

            ParseFunctionFactory factory = context.getBean(ParseFunctionFactory.class);
            assertThat(factory.getFunction("searchNo")).isNull();
            assertThat(factory.getFunction(null)).isNull();
            assertThat(factory.isBeforeFunction("searchNo")).isFalse();

            Advisor advisor = context.getBean("logRecordAdvisor", Advisor.class);
            assertThat(advisor).isInstanceOf(DefaultPointcutAdvisor.class);
            assertThat(((DefaultPointcutAdvisor) advisor).getAdvice()).isInstanceOf(LogRecordAspect.class);
            assertThat(((DefaultPointcutAdvisor) advisor).getPointcut()).isInstanceOf(LogRecordPointcut.class);
        });
    }

    @Test
    void parseServiceWithNoCustomFunctionsEvaluatesParamsAndFallsBackOnFunctionsWithWarn() {
        contextRunner.run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            ParseService parseService = context.getBean(ParseService.class);
            StandardEvaluationContext evaluationContext = new StandardEvaluationContext();
            evaluationContext.setVariable("orderNo", "123");

            try (LogCapture capture = new LogCapture(ParseService.class)) {
                assertThat(parseService.getExpression("订单号: {#orderNo}", evaluationContext))
                        .isEqualTo("订单号: 123");

                String functionTemplate = "{searchNo({#orderNo})}";
                assertThat(parseService.getExpression(functionTemplate, evaluationContext))
                        .isEqualTo(functionTemplate);
                assertThat(capture.warnMessages())
                        .anyMatch(message -> message.contains("template=[" + functionTemplate + "]")
                                && message.contains("reason="));
                assertThat(capture.errorMessages()).isEmpty();
            }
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
    void customParseFunctionFactoryBeanBacksOffAutoConfiguration() {
        ParseFunctionFactory custom = new ParseFunctionFactory(Collections.singletonList(new SearchNoFunction()));

        contextRunner
                .withBean(ParseFunctionFactory.class, () -> custom)
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    assertThat(context.getBeansOfType(ParseFunctionFactory.class)).hasSize(1);
                    assertThat(context.getBean(ParseFunctionFactory.class)).isSameAs(custom);

                    ParseService parseService = context.getBean(ParseService.class);
                    StandardEvaluationContext evaluationContext = new StandardEvaluationContext();
                    evaluationContext.setVariable("a", "123");
                    assertThat(parseService.getExpression("x={searchNo({#a})}", evaluationContext))
                            .isEqualTo("x=查询号为: 123");
                });
    }

    @Test
    void customParseServiceBeanBacksOffAutoConfiguration() {
        ParseService custom = new ParseService(new ParseFunctionFactory(Collections.emptyList()));

        contextRunner
                .withBean(ParseService.class, () -> custom)
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    assertThat(context.getBeansOfType(ParseService.class)).hasSize(1);
                    assertThat(context.getBean(ParseService.class)).isSameAs(custom);
                });
    }

    @Test
    void customBeanNamedLogRecordAdvisorBacksOffAutoConfiguration() {
        Advisor custom = new DefaultPointcutAdvisor(
                new LogRecordPointcut(),
                new LogRecordAspect(new ParseService(new ParseFunctionFactory(Collections.emptyList()))));

        contextRunner
                .withBean("logRecordAdvisor", Advisor.class, () -> custom)
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    assertThat(context.getBean("logRecordAdvisor")).isSameAs(custom);
                    assertThat(context.getBeansOfType(Advisor.class)).hasSize(1);
                });
    }

    @Test
    void unrelatedAdvisorBeanDoesNotSuppressLogRecordAdvisor() {
        Advisor unrelated = new DefaultPointcutAdvisor(
                new LogRecordPointcut(),
                new LogRecordAspect(new ParseService(new ParseFunctionFactory(Collections.emptyList()))));

        contextRunner
                .withBean("unrelatedAdvisor", Advisor.class, () -> unrelated)
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    assertThat(context.getBeansOfType(Advisor.class)).hasSize(2);
                    Advisor logRecordAdvisor = context.getBean("logRecordAdvisor", Advisor.class);
                    assertThat(logRecordAdvisor).isNotSameAs(unrelated);
                    assertThat(((DefaultPointcutAdvisor) logRecordAdvisor).getAdvice())
                            .isInstanceOf(LogRecordAspect.class);
                });
    }
}
