package org.github.hoorf.logger.aop;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.github.hoorf.logger.annotation.LogRecord;
import org.github.hoorf.logger.model.LogRecordContext;
import org.github.hoorf.logger.parse.ParseFunctionFactory;
import org.github.hoorf.logger.parse.ParseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterNameDiscoverer;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Method;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * LogRecordAspect 单元测试:位置别名绑定、参数名缺失回退、#errorMsg 回退、空白模板跳过、Error 原样重抛.
 */
class LogRecordAspectUnitTest {

    static class Probe {

        @LogRecord(success = "n:{#orderNo},p0:{#p0}")
        public String named(String orderNo) {
            return orderNo;
        }

        @LogRecord(success = "p0:{#p0},name:{#orderNo}")
        public String fallback(String orderNo) {
            return orderNo;
        }

        @LogRecord(error = "e:{#errorMsg}")
        public String noMessage() {
            throw new NullPointerException();
        }

        @LogRecord(error = "e:{#errorMsg},t:{#error}")
        public String throwError() {
            throw new AssertionError("assert-boom");
        }

        @LogRecord(before = "  ", success = "", error = " ")
        public String blankTemplates(String orderNo) {
            return orderNo;
        }
    }

    static class FakeMethodInvocation implements org.aopalliance.intercept.MethodInvocation {
        private final Object target;
        private final Method method;
        private final Object[] args;
        private final Object result;
        private final Throwable failure;

        FakeMethodInvocation(Object target, String methodName, Class<?>[] paramTypes,
                             Object[] args, Object result, Throwable failure) {
            this.target = target;
            try {
                this.method = Probe.class.getDeclaredMethod(methodName, paramTypes);
            } catch (NoSuchMethodException e) {
                throw new IllegalStateException(e);
            }
            this.args = args;
            this.result = result;
            this.failure = failure;
        }

        @Override
        public Method getMethod() {
            return method;
        }

        @Override
        public Object[] getArguments() {
            return args;
        }

        @Override
        public Object getThis() {
            return target;
        }

        @Override
        public AccessibleObject getStaticPart() {
            return method;
        }

        @Override
        public Object proceed() throws Throwable {
            if (failure != null) {
                throw failure;
            }
            return result;
        }
    }

    private static final ParameterNameDiscoverer NULL_DISCOVERER = new ParameterNameDiscoverer() {
        @Override
        public String[] getParameterNames(Method method) {
            return null;
        }

        @Override
        public String[] getParameterNames(java.lang.reflect.Constructor<?> constructor) {
            return null;
        }
    };

    private ListAppender<ILoggingEvent> listAppender;

    @BeforeEach
    void attachAppender() {
        Logger logger = (Logger) LoggerFactory.getLogger(LogRecordAspect.class);
        listAppender = new ListAppender<>();
        listAppender.start();
        logger.addAppender(listAppender);
    }

    @AfterEach
    void detachAppender() {
        Logger logger = (Logger) LoggerFactory.getLogger(LogRecordAspect.class);
        logger.detachAppender(listAppender);
        listAppender.stop();
    }

    private LogRecordAspect newAspect(ParameterNameDiscoverer discoverer) {
        ParseService parseService = new ParseService(new ParseFunctionFactory(null));
        return discoverer == null ? new LogRecordAspect(parseService) : new LogRecordAspect(parseService, discoverer);
    }

    private List<String> logMessages() {
        return listAppender.list.stream()
                .filter(e -> e.getLevel() == Level.INFO)
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.toList());
    }

    @Test
    void realParameterNameAndPositionAliasAreBothBound() throws Throwable {
        LogRecordAspect aspect = newAspect(null);
        Object result = aspect.invoke(new FakeMethodInvocation(new Probe(), "named",
                new Class<?>[]{String.class}, new Object[]{"123"}, "123", null));
        assertThat(result).isEqualTo("123");
        assertThat(logMessages()).contains("n:123,p0:123");
    }

    @Test
    void missingParameterNamesFallBackToPositionAlias() throws Throwable {
        LogRecordAspect aspect = newAspect(NULL_DISCOVERER);
        Object result = aspect.invoke(new FakeMethodInvocation(new Probe(), "fallback",
                new Class<?>[]{String.class}, new Object[]{"123"}, "123", null));
        assertThat(result).isEqualTo("123");
        assertThat(logMessages()).contains("p0:123,name:null");
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void nullErrorMessageFallsBackToExceptionSimpleName() throws Throwable {
        LogRecordAspect aspect = newAspect(null);
        assertThatThrownBy(() -> aspect.invoke(new FakeMethodInvocation(new Probe(), "noMessage",
                new Class<?>[]{}, new Object[]{}, null, new NullPointerException())))
                .isInstanceOf(NullPointerException.class);
        assertThat(logMessages()).contains("e:NullPointerException");
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void errorIsRenderedAndRethrownAsSameInstance() throws Throwable {
        LogRecordAspect aspect = newAspect(null);
        AssertionError error = new AssertionError("assert-boom");
        assertThatThrownBy(() -> aspect.invoke(new FakeMethodInvocation(new Probe(), "throwError",
                new Class<?>[]{}, new Object[]{}, null, error)))
                .isSameAs(error);
        assertThat(logMessages())
                .contains("e:assert-boom,t:" + error);
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void blankTemplatesSkipLoggingAndContextFrame() throws Throwable {
        LogRecordAspect aspect = newAspect(null);
        Object result = aspect.invoke(new FakeMethodInvocation(new Probe(), "blankTemplates",
                new Class<?>[]{String.class}, new Object[]{"123"}, "123", null));
        assertThat(result).isEqualTo("123");
        assertThat(logMessages()).isEmpty();
        assertThat(LogRecordContext.get()).isEmpty();
    }
}
