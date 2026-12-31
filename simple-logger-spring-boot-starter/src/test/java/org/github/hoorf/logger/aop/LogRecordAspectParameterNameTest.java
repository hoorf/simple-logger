package org.github.hoorf.logger.aop;

import org.github.hoorf.logger.annotation.LogRecord;
import org.github.hoorf.logger.model.LogRecordContext;
import org.github.hoorf.logger.parse.ParseFunctionFactory;
import org.github.hoorf.logger.parse.ParseService;
import org.github.hoorf.logger.testsupport.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.core.ParameterNameDiscoverer;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R2-06..R2-10 / R3-05：参数名缺失、位置别名回退、stub ParameterNameDiscoverer 行为。
 */
class LogRecordAspectParameterNameTest {

    public static class StubTarget {
        @LogRecord(success = "n:{#orderNo},p0:{#p0}")
        public String named(String orderNo) {
            return orderNo;
        }

        @LogRecord(success = "p0:{#p0},p1:{#p1},b:{#b},a:{#a}")
        public String two(String a, String b) {
            return a + "-" + b;
        }

        @LogRecord(success = "p0:{#p0}")
        public String noArgs() {
            return "ok";
        }
    }

    public interface NoDebugInfoApi {
        @LogRecord(success = "p0:{#p0}")
        String byPosition(String orderNo);

        @LogRecord(success = "name:{#orderNo}")
        String byName(String orderNo);
    }

    public static class NoDebugInfoImpl implements NoDebugInfoApi {
        @Override
        public String byPosition(String orderNo) {
            return "echo-" + orderNo;
        }

        @Override
        public String byName(String orderNo) {
            return "echo-" + orderNo;
        }
    }

    private LogCapture capture;

    @BeforeEach
    void setUp() {
        cleanContext();
        capture = new LogCapture(LogRecordAspect.class);
    }

    @AfterEach
    void tearDown() {
        capture.close();
        cleanContext();
    }

    private static void cleanContext() {
        for (int i = 0; i < 16; i++) {
            LogRecordContext.close();
        }
    }

    private static ParseService parseService() {
        return new ParseService(new ParseFunctionFactory(Collections.emptyList()));
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(T target, boolean cglib, ParameterNameDiscoverer discoverer) {
        LogRecordAspect aspect = new LogRecordAspect(parseService(), discoverer);
        ProxyFactory proxyFactory = new ProxyFactory(target);
        proxyFactory.setProxyTargetClass(cglib);
        proxyFactory.addAdvisor(new DefaultPointcutAdvisor(new LogRecordPointcut(), aspect));
        return (T) proxyFactory.getProxy();
    }

    private static ParameterNameDiscoverer named(String... names) {
        return new ParameterNameDiscoverer() {
            @Override
            public String[] getParameterNames(Method method) {
                return names;
            }

            @Override
            public String[] getParameterNames(Constructor<?> constructor) {
                return names;
            }
        };
    }

    private static ParameterNameDiscoverer nullDiscoverer() {
        return named((String[]) null);
    }

    private static ParameterNameDiscoverer throwingDiscoverer() {
        return new ParameterNameDiscoverer() {
            @Override
            public String[] getParameterNames(Method method) {
                throw new IllegalStateException("discover-boom");
            }

            @Override
            public String[] getParameterNames(Constructor<?> constructor) {
                throw new IllegalStateException("discover-boom");
            }
        };
    }

    @Test
    void interfaceAnnotationWithNullDiscovererFallsBackToPositionAliasesWithoutNpe() {
        for (boolean cglib : new boolean[]{false, true}) {
            cleanContext();
            capture.clear();
            NoDebugInfoApi proxy = proxy(new NoDebugInfoImpl(), cglib, nullDiscoverer());

            assertThat(proxy.byPosition("123")).isEqualTo("echo-123");
            assertThat(capture.infoMessages()).contains("p0:123");

            capture.clear();
            assertThat(proxy.byName("123")).isEqualTo("echo-123");
            assertThat(capture.infoMessages()).contains("name:null");
            assertThat(capture.errorMessages()).isEmpty();
            assertThat(LogRecordContext.get()).isEmpty();
        }
    }

    @Test
    void discovererProvidingRealNameBindsRealNameAndPositionAlias() {
        StubTarget proxy = proxy(new StubTarget(), true, named("orderNo"));

        assertThat(proxy.named("123")).isEqualTo("123");
        assertThat(capture.infoMessages()).containsExactly("n:123,p0:123");
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void discovererWithNullAndValidNameSkipsMissingNameSafely() {
        StubTarget proxy = proxy(new StubTarget(), true, named(null, "b"));

        assertThat(proxy.two("A", "B")).isEqualTo("A-B");
        assertThat(capture.infoMessages()).containsExactly("p0:A,p1:B,b:B,a:null");
        assertThat(capture.errorMessages()).isEmpty();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void discovererWithShorterNameArrayLeavesRemainingArgsOnlyPositionAliases() {
        StubTarget proxy = proxy(new StubTarget(), true, named("first"));

        assertThat(proxy.two("A", "B")).isEqualTo("A-B");
        assertThat(capture.infoMessages()).containsExactly("p0:A,p1:B,b:null,a:null");
        assertThat(capture.errorMessages()).isEmpty();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void noArgMethodBindsNoPositionAliasAndDoesNotCallDiscoverer() {
        StubTarget proxy = proxy(new StubTarget(), true, throwingDiscoverer());

        assertThat(proxy.noArgs()).isEqualTo("ok");
        assertThat(capture.infoMessages()).containsExactly("p0:null");
        assertThat(capture.warnMessages()).isEmpty();
        assertThat(capture.errorMessages()).isEmpty();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void throwingDiscovererFallsBackToPositionAliasesWithoutBreakingInvocation() {
        StubTarget proxy = proxy(new StubTarget(), true, throwingDiscoverer());

        assertThat(proxy.named("123")).isEqualTo("123");
        assertThat(capture.infoMessages()).containsExactly("n:null,p0:123");
        assertThat(capture.warnMessages())
                .anyMatch(message -> message.contains("Parameter name discovery failed"));
        assertThat(capture.errorMessages()).isEmpty();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void repeatedInvocationsWithMissingParameterNamesKeepContextClean() {
        NoDebugInfoApi proxy = proxy(new NoDebugInfoImpl(), false, nullDiscoverer());

        for (int i = 0; i < 100; i++) {
            assertThat(proxy.byPosition(String.valueOf(i))).isEqualTo("echo-" + i);
            assertThat(LogRecordContext.get()).isEmpty();
        }
        assertThat(capture.infoMessages()).hasSize(100);
        assertThat(capture.errorMessages()).isEmpty();
    }
}
