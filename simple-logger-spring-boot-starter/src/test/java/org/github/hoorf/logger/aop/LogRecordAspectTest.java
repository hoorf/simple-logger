package org.github.hoorf.logger.aop;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.github.hoorf.logger.annotation.LogRecord;
import org.github.hoorf.logger.model.LogRecordContext;
import org.github.hoorf.logger.parse.ParseFunctionFactory;
import org.github.hoorf.logger.parse.ParseService;
import org.github.hoorf.logger.parse.SearchNoFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EmptyStackException;
import java.util.List;
import java.util.function.IntSupplier;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LogRecordAspectTest {

    private LogRecordAspect aspect;
    private Logger aspectLogger;
    private Level originalLevel;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        drainContext();
        ParseService parseService = new ParseService();
        ReflectionTestUtils.setField(parseService, "functionFactory",
                new ParseFunctionFactory(Collections.singletonList(new SearchNoFunction())));
        aspect = new LogRecordAspect();
        ReflectionTestUtils.setField(aspect, "parseService", parseService);

        aspectLogger = (Logger) LoggerFactory.getLogger(LogRecordAspect.class);
        originalLevel = aspectLogger.getLevel();
        aspectLogger.setLevel(Level.INFO);
        appender = new ListAppender<>();
        appender.start();
        aspectLogger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        try {
            if (appender != null) {
                aspectLogger.detachAppender(appender);
                appender.stop();
            }
            if (aspectLogger != null) {
                aspectLogger.setLevel(originalLevel);
            }
        } finally {
            drainContext();
        }
    }

    private <T> T proxy(T target) {
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAspect(aspect);
        return factory.getProxy();
    }

    private List<String> loggedMessages() {
        return appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.toList());
    }

    private static void drainContext() {
        while (true) {
            try {
                LogRecordContext.close();
            } catch (EmptyStackException e) {
                return;
            }
        }
    }

    private static void assertContextIsClean() {
        assertThatThrownBy(LogRecordContext::get).isInstanceOf(EmptyStackException.class);
    }

    public static class OrderService {
        public final List<String> trace = new ArrayList<>();
        public IntSupplier logCountSupplier = () -> -1;
        public RuntimeException runtimeFailure = new IllegalStateException("boom");
        public Exception checkedFailure = new IOException("io-boom");

        @LogRecord(before = "开始生成订单:{#orderNo}", success = "订单号: {#orderNo} 已生成", error = "生成订单失败:{#orderNo}")
        public String create(String orderNo) {
            trace.add("body:logs=" + logCountSupplier.getAsInt());
            return "created:" + orderNo;
        }

        @LogRecord(success = "操作人:{#operator}")
        public String withContext() {
            LogRecordContext.put("operator", "张三");
            return "context-ok";
        }

        @LogRecord(error = "失败:{#orderNo}:{#operator}")
        public void failWithContext(String orderNo) {
            LogRecordContext.put("operator", "张三");
            throw runtimeFailure;
        }

        @LogRecord(error = "checked-error:{#arg}")
        public void failChecked(String arg) throws Exception {
            throw checkedFailure;
        }

        @LogRecord(success = "查询:{searchNo({#orderNo})}")
        public String withCustomFunction(String orderNo) {
            return "fn-ok";
        }

        @LogRecord(success = "未知:{unknownFn({#orderNo})}")
        public String withUnknownFunction(String orderNo) {
            return "unknown-ok";
        }

        @LogRecord(success = "错误模板:{#orderNo")
        public String withSyntaxErrorTemplate(String orderNo) {
            return "syntax-ok";
        }

        @LogRecord(success = "结果:{#result}")
        public String withResult() {
            return "真实结果";
        }

        @LogRecord
        public String noTemplates(String arg) {
            return "none:" + arg;
        }

        @LogRecord(before = "   ", success = "\t ")
        public String whitespaceTemplates(String arg) {
            return "ws:" + arg;
        }

        @LogRecord(before = "仅开始:{#orderNo}")
        public String beforeOnlyThenFail(String orderNo) {
            throw runtimeFailure;
        }
    }

    public static class InnerService {
        @LogRecord(success = "inner:{#operator}")
        public String inner() {
            LogRecordContext.put("operator", "李四");
            return "inner-result";
        }
    }

    public static class OuterService {
        public InnerService inner;

        @LogRecord(before = "outer-before:{#orderNo}", success = "outer:{#operator}")
        public String outer(String orderNo) {
            LogRecordContext.put("operator", "张三");
            inner.inner();
            return "outer-result";
        }
    }

    @Test
    void logsBeforeAndSuccessInOrderAndPassesThroughReturnValue() {
        OrderService target = new OrderService();
        target.logCountSupplier = () -> appender.list.size();
        OrderService proxy = proxy(target);

        String result = proxy.create("123");

        assertThat(result).isEqualTo("created:123");
        assertThat(target.trace).containsExactly("body:logs=1");
        assertThat(loggedMessages()).containsExactly("开始生成订单:123", "订单号: 123 已生成");
        assertContextIsClean();
    }

    @Test
    void successTemplateCanUseContextValuesPutByMethod() {
        OrderService proxy = proxy(new OrderService());

        assertThat(proxy.withContext()).isEqualTo("context-ok");
        assertThat(loggedMessages()).containsExactly("操作人:张三");
        assertContextIsClean();
    }

    @Test
    void logsErrorAndRethrowsSameRuntimeExceptionOnFailure() {
        OrderService target = new OrderService();
        OrderService proxy = proxy(target);

        assertThatThrownBy(() -> proxy.failWithContext("123")).isSameAs(target.runtimeFailure);
        assertThat(loggedMessages()).containsExactly("失败:123:张三");
        assertContextIsClean();
    }

    @Test
    void propagatesCheckedExceptionUnchangedAndLogsError() {
        OrderService target = new OrderService();
        OrderService proxy = proxy(target);

        assertThatThrownBy(() -> proxy.failChecked("abc")).isSameAs(target.checkedFailure);
        assertThat(loggedMessages()).containsExactly("checked-error:abc");
        assertContextIsClean();
    }

    @Test
    void logsOnlyBeforeWhenNoErrorTemplateIsConfigured() {
        OrderService target = new OrderService();
        OrderService proxy = proxy(target);

        assertThatThrownBy(() -> proxy.beforeOnlyThenFail("123")).isSameAs(target.runtimeFailure);
        assertThat(loggedMessages()).containsExactly("仅开始:123");
        assertContextIsClean();
    }

    @Test
    void evaluatesCustomParseFunctionInSuccessTemplate() {
        OrderService proxy = proxy(new OrderService());

        assertThat(proxy.withCustomFunction("123")).isEqualTo("fn-ok");
        assertThat(loggedMessages()).containsExactly("查询:查询号为: 123");
    }

    @Test
    void unknownFunctionInTemplateFallsBackToParameterValue() {
        OrderService proxy = proxy(new OrderService());

        assertThat(proxy.withUnknownFunction("123")).isEqualTo("unknown-ok");
        assertThat(loggedMessages()).containsExactly("未知:123");
    }

    @Test
    void syntaxErrorTemplateIsLoggedVerbatimWithoutFailingMethod() {
        OrderService proxy = proxy(new OrderService());

        assertThat(proxy.withSyntaxErrorTemplate("123")).isEqualTo("syntax-ok");
        assertThat(loggedMessages()).containsExactly("错误模板:{#orderNo");
    }

    @Test
    void successTemplateCannotReferenceReturnValue_resultRendersNull_knownLimitation() {
        OrderService proxy = proxy(new OrderService());

        assertThat(proxy.withResult()).isEqualTo("真实结果");
        assertThat(loggedMessages()).containsExactly("结果:null");
    }

    @Test
    void methodWithoutTemplatesProducesNoLogs() {
        OrderService proxy = proxy(new OrderService());

        assertThat(proxy.noTemplates("x")).isEqualTo("none:x");
        assertThat(loggedMessages()).isEmpty();
        assertContextIsClean();
    }

    @Test
    void whitespaceOnlyTemplatesProduceNoLogs() {
        OrderService proxy = proxy(new OrderService());

        assertThat(proxy.whitespaceTemplates("x")).isEqualTo("ws:x");
        assertThat(loggedMessages()).isEmpty();
        assertContextIsClean();
    }

    @Test
    void nestedAnnotatedMethodsUseStackedContexts() {
        InnerService innerProxy = proxy(new InnerService());
        OuterService outerTarget = new OuterService();
        outerTarget.inner = innerProxy;
        OuterService outerProxy = proxy(outerTarget);

        assertThat(outerProxy.outer("123")).isEqualTo("outer-result");

        assertThat(loggedMessages()).containsExactly(
                "outer-before:123",
                "inner:李四",
                "outer:张三");
        assertContextIsClean();
    }
}
