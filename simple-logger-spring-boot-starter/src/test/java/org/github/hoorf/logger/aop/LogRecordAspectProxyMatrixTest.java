package org.github.hoorf.logger.aop;

import org.github.hoorf.logger.annotation.LogRecord;
import org.github.hoorf.logger.model.LogRecordContext;
import org.github.hoorf.logger.parse.ParseFunctionFactory;
import org.github.hoorf.logger.parse.ParseService;
import org.github.hoorf.logger.testsupport.LogCapture;
import org.junit.jupiter.api.Test;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.annotation.Import;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R2-01..R2-05/R2-15：JDK 动态代理 / CGLIB 代理 × 实现类方法注解 / 接口方法注解 矩阵。
 */
class LogRecordAspectProxyMatrixTest {

    public interface ImplAnnotatedApi {
        String echo(String input);
    }

    public static class ImplAnnotatedService implements ImplAnnotatedApi {
        @Override
        @LogRecord(success = "impl-jdk:{#result}:{#input}:{#p0}")
        public String echo(String input) {
            return "impl-" + input;
        }
    }

    public interface IfaceAnnotatedApi {
        @LogRecord(success = "iface:{#result}:{#input}:{#p0}")
        String echo(String input);
    }

    public static class IfaceAnnotatedService implements IfaceAnnotatedApi {
        @Override
        public String echo(String input) {
            return "iface-" + input;
        }
    }

    public interface BothAnnotatedApi {
        @LogRecord(success = "iface-both:{#p0}")
        String echo(String input);
    }

    public static class BothAnnotatedService implements BothAnnotatedApi {
        @Override
        @LogRecord(success = "impl-both:{#p0}")
        public String echo(String input) {
            return "both-" + input;
        }
    }

    public interface GenericApi<T> {
        @LogRecord(success = "generic:{#p0}:{#result}")
        T echo(T input);
    }

    public static class GenericStringService implements GenericApi<String> {
        @Override
        public String echo(String input) {
            return "gen-" + input;
        }
    }

    @Configuration(proxyBeanMethods = false)
    public static class CommonBeans {
        @Bean
        public ParseFunctionFactory parseFunctionFactory() {
            return new ParseFunctionFactory(Collections.emptyList());
        }

        @Bean
        public ParseService parseService(ParseFunctionFactory parseFunctionFactory) {
            return new ParseService(parseFunctionFactory);
        }

        @Bean
        public Advisor logRecordAdvisor(ParseService parseService) {
            return new DefaultPointcutAdvisor(new LogRecordPointcut(), new LogRecordAspect(parseService));
        }

        @Bean
        public ImplAnnotatedApi implAnnotatedService() {
            return new ImplAnnotatedService();
        }

        @Bean
        public IfaceAnnotatedApi ifaceAnnotatedService() {
            return new IfaceAnnotatedService();
        }

        @Bean
        public BothAnnotatedApi bothAnnotatedService() {
            return new BothAnnotatedService();
        }

        @Bean
        public GenericApi<String> genericService() {
            return new GenericStringService();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAspectJAutoProxy(proxyTargetClass = false)
    @Import(CommonBeans.class)
    public static class JdkProxyConfig {
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    @Import(CommonBeans.class)
    public static class CglibProxyConfig {
    }

    private AnnotationConfigApplicationContext context(boolean cglib) {
        return new AnnotationConfigApplicationContext(cglib ? CglibProxyConfig.class : JdkProxyConfig.class);
    }

    private static void cleanContext() {
        for (int i = 0; i < 16; i++) {
            LogRecordContext.close();
        }
    }

    @Test
    void jdkProxyWithAnnotationOnImplementationMethod() {
        cleanContext();
        try (AnnotationConfigApplicationContext ctx = context(false);
             LogCapture capture = new LogCapture(LogRecordAspect.class)) {
            ImplAnnotatedApi bean = ctx.getBean(ImplAnnotatedApi.class);
            assertThat(AopUtils.isJdkDynamicProxy(bean)).isTrue();

            assertThat(bean.echo("in")).isEqualTo("impl-in");
            assertThat(capture.infoMessages()).containsExactly("impl-jdk:impl-in:in:in");
            assertThat(capture.errorMessages()).isEmpty();
            assertThat(LogRecordContext.get()).isEmpty();
        } finally {
            cleanContext();
        }
    }

    @Test
    void cglibProxyWithAnnotationOnImplementationMethod() {
        cleanContext();
        try (AnnotationConfigApplicationContext ctx = context(true);
             LogCapture capture = new LogCapture(LogRecordAspect.class)) {
            ImplAnnotatedApi bean = ctx.getBean(ImplAnnotatedApi.class);
            assertThat(AopUtils.isCglibProxy(bean)).isTrue();

            assertThat(bean.echo("in")).isEqualTo("impl-in");
            assertThat(capture.infoMessages()).containsExactly("impl-jdk:impl-in:in:in");
            assertThat(capture.errorMessages()).isEmpty();
            assertThat(LogRecordContext.get()).isEmpty();
        } finally {
            cleanContext();
        }
    }

    @Test
    void jdkProxyWithAnnotationOnInterfaceMethod() {
        cleanContext();
        try (AnnotationConfigApplicationContext ctx = context(false);
             LogCapture capture = new LogCapture(LogRecordAspect.class)) {
            IfaceAnnotatedApi bean = ctx.getBean(IfaceAnnotatedApi.class);
            assertThat(AopUtils.isJdkDynamicProxy(bean)).isTrue();

            assertThat(bean.echo("in")).isEqualTo("iface-in");
            assertThat(capture.infoMessages()).containsExactly("iface:iface-in:in:in");
            assertThat(capture.errorMessages()).isEmpty();
            assertThat(LogRecordContext.get()).isEmpty();
        } finally {
            cleanContext();
        }
    }

    @Test
    void cglibProxyWithAnnotationOnInterfaceMethod() {
        cleanContext();
        try (AnnotationConfigApplicationContext ctx = context(true);
             LogCapture capture = new LogCapture(LogRecordAspect.class)) {
            IfaceAnnotatedApi bean = ctx.getBean(IfaceAnnotatedApi.class);
            assertThat(AopUtils.isCglibProxy(bean)).isTrue();

            assertThat(bean.echo("in")).isEqualTo("iface-in");
            assertThat(capture.infoMessages()).containsExactly("iface:iface-in:in:in");
            assertThat(capture.errorMessages()).isEmpty();
            assertThat(LogRecordContext.get()).isEmpty();
        } finally {
            cleanContext();
        }
    }

    @Test
    void implementationAnnotationWinsWhenBothInterfaceAndImplementationAreAnnotated() {
        for (boolean cglib : new boolean[]{false, true}) {
            cleanContext();
            try (AnnotationConfigApplicationContext ctx = context(cglib);
                 LogCapture capture = new LogCapture(LogRecordAspect.class)) {
                BothAnnotatedApi bean = ctx.getBean(BothAnnotatedApi.class);

                assertThat(bean.echo("in")).isEqualTo("both-in");
                assertThat(capture.infoMessages()).containsExactly("impl-both:in");
                assertThat(capture.errorMessages()).isEmpty();
                assertThat(LogRecordContext.get()).isEmpty();
            } finally {
                cleanContext();
            }
        }
    }

    @Test
    void genericInterfaceMethodWithBridgeWorksUnderBothProxyTypes() {
        for (boolean cglib : new boolean[]{false, true}) {
            cleanContext();
            try (AnnotationConfigApplicationContext ctx = context(cglib);
                 LogCapture capture = new LogCapture(LogRecordAspect.class)) {
                @SuppressWarnings("unchecked")
                GenericApi<String> bean = ctx.getBean(GenericApi.class);

                assertThat(bean.echo("in")).isEqualTo("gen-in");
                assertThat(capture.infoMessages()).containsExactly("generic:in:gen-in");
                assertThat(capture.errorMessages()).isEmpty();
                assertThat(LogRecordContext.get()).isEmpty();
            } finally {
                cleanContext();
            }
        }
    }
}
