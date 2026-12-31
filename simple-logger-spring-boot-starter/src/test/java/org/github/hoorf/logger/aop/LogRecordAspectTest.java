package org.github.hoorf.logger.aop;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import org.github.hoorf.logger.annotation.LogRecord;
import org.github.hoorf.logger.model.LogRecordContext;
import org.github.hoorf.logger.parse.ParseFunctionFactory;
import org.github.hoorf.logger.parse.ParseService;
import org.github.hoorf.logger.parse.SearchNoFunction;
import org.github.hoorf.logger.parse.SearchSendInfoFunction;
import org.github.hoorf.logger.testsupport.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.expression.EvaluationContext;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EmptyStackException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LogRecordAspectTest {

    private ParseService parseService;
    private LogRecordAspect aspect;
    private LogCapture aspectCapture;
    private LogCapture parseCapture;

    @BeforeEach
    void setUp() {
        cleanContext();
        ParseFunctionFactory factory = new ParseFunctionFactory(Arrays.asList(
                new SearchNoFunction(),
                new SearchSendInfoFunction()));
        parseService = new ParseService(factory);
        aspect = new LogRecordAspect(parseService);
        aspectCapture = new LogCapture(LogRecordAspect.class);
        parseCapture = new LogCapture(ParseService.class);
    }

    @AfterEach
    void tearDown() {
        try {
            aspectCapture.close();
            parseCapture.close();
        } finally {
            cleanContext();
        }
    }

    private static void cleanContext() {
        for (int i = 0; i < 16; i++) {
            LogRecordContext.close();
        }
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(T target) {
        return (T) proxy(target, aspect);
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(T target, LogRecordAspect customAspect) {
        ProxyFactory proxyFactory = new ProxyFactory(target);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvisor(new DefaultPointcutAdvisor(new LogRecordPointcut(), customAspect));
        return (T) proxyFactory.getProxy();
    }

    private void clearCaptures() {
        aspectCapture.clear();
        parseCapture.clear();
    }

    private List<String> infoLogs() {
        return aspectCapture.infoMessages();
    }

    private void assertContextClean() {
        assertThat(LogRecordContext.get()).isEmpty();
        assertThatThrownBy(() -> LogRecordContext.get().put("k", "v"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    public static class ReadmeOrder {
        private String id = "17208";
        private String orderNo = "C1720817208";
        private String desc = "请发货";
        private Discount discount = new Discount();

        public String getId() {
            return id;
        }

        public String getOrderNo() {
            return orderNo;
        }

        public String getDesc() {
            return desc;
        }

        public void setDesc(String desc) {
            this.desc = desc;
        }

        public Discount getDiscount() {
            return discount;
        }
    }

    public static class Discount {
        private Integer discountAmount = 100;

        public Integer getDiscountAmount() {
            return discountAmount;
        }
    }

    public static class PojoValue {
        private final String value;

        PojoValue(String value) {
            this.value = value;
        }

        @Override
        public String toString() {
            return "POJO(" + value + ")";
        }
    }

    public static class AspectTarget {
        public final List<String> trace = new ArrayList<>();
        public IntSupplier infoCountSupplier = () -> -1;
        public RuntimeException runtimeFailure = new IllegalStateException("boom");
        public RuntimeException noMessageFailure = new NullPointerException();
        public RuntimeException anonymousFailure = new RuntimeException() {
        };
        public Error errorFailure = new AssertionError("assert-boom");
        public Exception checkedFailure = new IOException("io-boom");
        public Map<String, Object> contextSeenInBody;

        @LogRecord(before = "开始生成订单", success = "订单号: {#orderNo} 已生成", error = "生成订单失败")
        public String create(String orderNo) {
            trace.add("body:logs=" + infoCountSupplier.getAsInt());
            return orderNo;
        }

        @LogRecord(before = "开始生成订单:{#orderNo}", success = "订单号: {#orderNo} 已生成", error = "生成订单失败:{#orderNo}")
        public String createWithParam(String orderNo) {
            return orderNo;
        }

        @LogRecord(success = "结果:{#result}")
        public String withResult() {
            return "ret-1";
        }

        @LogRecord(success = "结果:{#result}")
        public void voidResult() {
        }

        @LogRecord(success = "结果:{#result}")
        public PojoValue pojoResult() {
            return new PojoValue("P1");
        }

        @LogRecord(success = "结果:{#result}")
        public String nullResult() {
            return null;
        }

        @LogRecord(success = "操作人:{#operator}")
        public String withContext() {
            LogRecordContext.put("operator", "张三");
            return "context-ok";
        }

        @LogRecord(success = "操作人:{#operator}")
        public String contextOverridesParameter(String operator) {
            LogRecordContext.put("operator", "ctx-operator");
            return "param-ok";
        }

        @LogRecord(error = "消息={#errorMsg}")
        public String failWithAnonymousException() {
            throw anonymousFailure;
        }

        @LogRecord(before = "before:{#k}", success = "success:{#k}")
        public String beforeSeesMethodPut() {
            LogRecordContext.put("k", "after");
            return "ok";
        }

        @LogRecord(before = "前:{#result},{#error},{#errorMsg}", success = "后:{#error},{#errorMsg}")
        public String undefinedStageVars() {
            return "ok";
        }

        @LogRecord(success = "成功:{#orderNo}")
        public String successOnly(String orderNo) {
            return "ok:" + orderNo;
        }

        @LogRecord(before = "仅开始:{#orderNo}", error = "")
        public String beforeOnlyThenFail(String orderNo) {
            throw runtimeFailure;
        }

        @LogRecord(error = "失败:{#orderNo}:{#operator}")
        public String failWithContext(String orderNo) {
            LogRecordContext.put("operator", "张三");
            throw runtimeFailure;
        }

        @LogRecord(error = "错误={#error},消息={#errorMsg}")
        public String failRuntime() {
            throw runtimeFailure;
        }

        @LogRecord(error = "消息={#errorMsg}")
        public String failWithoutMessage() {
            throw noMessageFailure;
        }

        @LogRecord(error = "错误={#error},消息={#errorMsg}")
        public String failError() {
            throw errorFailure;
        }

        @LogRecord(error = "checked-error:{#errorMsg}")
        public String failChecked() throws Exception {
            throw checkedFailure;
        }

        @LogRecord(error = "err-result:{#result}")
        public String errorWithResultReference() {
            throw runtimeFailure;
        }

        @LogRecord(before = "before-result:{#result}", success = "success-result:{#result}")
        public String paramNamedResult(String result) {
            return "ret-" + result;
        }

        @LogRecord(success = "结果:{#result}")
        public String contextResult() {
            LogRecordContext.put("result", "ctx");
            return "ret";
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
        public String syntaxErrorSuccess(String orderNo) {
            return "syntax-ok";
        }

        @LogRecord(before = "错误模板:{#orderNo")
        public String syntaxErrorBefore(String orderNo) {
            return "syntax-before-ok";
        }

        @LogRecord(error = "错误 {#error")
        public String syntaxErrorError(String orderNo) {
            throw runtimeFailure;
        }

        @LogRecord(success = "结果:{#result}")
        public String renderFailSuccess() {
            return "ret-999";
        }

        @LogRecord(error = "错误:{#errorMsg}")
        public String renderFailError() {
            throw runtimeFailure;
        }

        @LogRecord(before = "开始计算订单->{#orderInfo.orderNo}的优惠总额",
                success = "订单id->{#orderInfo.id},优惠总额->{#orderInfo.discount.discountAmount} 元")
        public ReadmeOrder readmeDiscount(ReadmeOrder orderInfo) {
            return orderInfo;
        }

        @LogRecord(success = "订单id->{#orderInfo.id},开始发货,发货信息->{searchSendInfo({#orderInfo.id})}")
        public ReadmeOrder readmeFireSend(ReadmeOrder orderInfo) {
            return orderInfo;
        }

        @LogRecord(success = "k:{#k}")
        public String putK(boolean put) {
            if (put) {
                LogRecordContext.put("k", "v");
            }
            return "ok";
        }

        @LogRecord(before = "  ", success = "\t", error = " ")
        public String blankTemplates(String arg) {
            contextSeenInBody = LogRecordContext.get();
            return "blank:" + arg;
        }

        @LogRecord(before = "仅开始:{#orderNo}")
        public String blankErrorTemplateThenFail(String orderNo) {
            throw runtimeFailure;
        }
    }

    public static class NestedInner {
        public RuntimeException failure = new IllegalStateException("inner-boom");

        @LogRecord(success = "inner:{#operator}:{#outerKey}:{#innerKey}")
        public String success(String orderNo) {
            LogRecordContext.put("operator", "李四");
            LogRecordContext.put("innerKey", "I");
            return "inner";
        }

        @LogRecord(error = "inner-err:{#orderNo}:{#operator}")
        public String fail(String orderNo) {
            LogRecordContext.put("operator", "李四");
            throw failure;
        }
    }

    public static class NestedOuter {
        public NestedInner inner;

        @LogRecord(success = "outer:{#operator}:{#outerKey}:{#innerKey}")
        public String success(String orderNo) {
            LogRecordContext.put("operator", "张三");
            LogRecordContext.put("outerKey", "O");
            return inner.success(orderNo);
        }

        @LogRecord(error = "outer-err:{#orderNo}:{#operator}")
        public String fail(String orderNo) {
            LogRecordContext.put("operator", "张三");
            return inner.fail(orderNo);
        }
    }

    public static class DemoShipmentService {
        @LogRecord(success = "2.订单id->{#orderInfo.id},订单备注->{#orderInfo.desc} 操作人->{#operator}")
        public ReadmeOrder shipment(ReadmeOrder orderInfo) {
            LogRecordContext.put("operator", "李四");
            orderInfo.setDesc(orderInfo.getDesc() + "==>已处理");
            return orderInfo;
        }
    }

    public static class DemoOrderController {
        public DemoShipmentService shipmentService;

        @LogRecord(success = "1.订单id->{#orderInfo.id},订单备注->{#orderInfo.desc},操作人->{#operator}")
        public ReadmeOrder fireMultiOne(ReadmeOrder orderInfo) {
            LogRecordContext.put("operator", "张三");
            orderInfo = shipmentService.shipment(orderInfo);
            return orderInfo;
        }
    }

    static class ThrowingParseService extends ParseService {
        ThrowingParseService() {
            super(new ParseFunctionFactory(Collections.emptyList()));
        }

        @Override
        public String getExpression(String template, EvaluationContext evaluationContext) {
            throw new RuntimeException("parse-service-boom");
        }
    }

    // ---------- R1: 成功/异常模板变量与原样重抛 ----------

    @Test
    void logsBeforeAndSuccessInOrderAndPassesThroughReturnValue() {
        AspectTarget target = new AspectTarget();
        target.infoCountSupplier = () -> aspectCapture.events().size();
        AspectTarget proxy = proxy(target);

        String result = proxy.create("123");

        assertThat(result).isEqualTo("123");
        assertThat(target.trace).containsExactly("body:logs=1");
        assertThat(infoLogs()).containsExactly("开始生成订单", "订单号: 123 已生成");
        assertThat(parseCapture.warnMessages()).isEmpty();
        assertContextClean();
    }

    @Test
    void rendersResultVariableInSuccessTemplate() {
        AspectTarget proxy = proxy(new AspectTarget());

        assertThat(proxy.withResult()).isEqualTo("ret-1");
        assertThat(infoLogs()).containsExactly("结果:ret-1");
        assertContextClean();
    }

    @Test
    void rendersVoidResultAsNull() {
        AspectTarget proxy = proxy(new AspectTarget());

        proxy.voidResult();

        assertThat(infoLogs()).containsExactly("结果:null");
        assertContextClean();
    }

    @Test
    void rendersPojoResultUsingToString() {
        AspectTarget proxy = proxy(new AspectTarget());

        PojoValue result = proxy.pojoResult();

        assertThat(result.toString()).isEqualTo("POJO(P1)");
        assertThat(infoLogs()).containsExactly("结果:POJO(P1)");
    }

    @Test
    void rendersNullResultAsNullLiteral() {
        AspectTarget proxy = proxy(new AspectTarget());

        assertThat(proxy.nullResult()).isNull();
        assertThat(infoLogs()).containsExactly("结果:null");
    }

    @Test
    void successTemplateCanUseContextValuesPutByMethod() {
        AspectTarget proxy = proxy(new AspectTarget());

        assertThat(proxy.withContext()).isEqualTo("context-ok");
        assertThat(infoLogs()).containsExactly("操作人:张三");
        assertContextClean();
    }

    @Test
    void contextValueOverridesMethodParameterWithSameNameInSuccess() {
        AspectTarget proxy = proxy(new AspectTarget());

        assertThat(proxy.contextOverridesParameter("param-operator")).isEqualTo("param-ok");
        assertThat(infoLogs()).containsExactly("操作人:ctx-operator");
        assertContextClean();
    }

    @Test
    void errorMsgFallsBackToClassSimpleNameAndThenFullNameForAnonymousClass() {
        AspectTarget target = new AspectTarget();
        AspectTarget proxy = proxy(target);

        assertThatThrownBy(proxy::failWithAnonymousException).isSameAs(target.anonymousFailure);
        assertThat(infoLogs()).containsExactly("消息=" + target.anonymousFailure.getClass().getName());
        assertContextClean();
    }

    @Test
    void beforeTemplateCannotSeeContextValuePutLaterInMethodWhileSuccessDoes() {
        AspectTarget proxy = proxy(new AspectTarget());

        assertThat(proxy.beforeSeesMethodPut()).isEqualTo("ok");
        assertThat(infoLogs()).containsExactly("before:null", "success:after");
        assertContextClean();
    }

    @Test
    void logsErrorWithErrorObjectAndErrorMessageAndRethrowsSameInstance() {
        AspectTarget target = new AspectTarget();
        AspectTarget proxy = proxy(target);

        assertThatThrownBy(proxy::failRuntime)
                .isSameAs(target.runtimeFailure)
                .isInstanceOf(IllegalStateException.class);
        assertThat(infoLogs()).containsExactly(
                "错误=java.lang.IllegalStateException: boom,消息=boom");
        assertContextClean();
    }

    @Test
    void errorMsgFallsBackToExceptionSimpleNameWhenMessageIsNull() {
        AspectTarget target = new AspectTarget();
        AspectTarget proxy = proxy(target);

        assertThatThrownBy(proxy::failWithoutMessage).isSameAs(target.noMessageFailure);
        assertThat(infoLogs()).containsExactly("消息=NullPointerException");
        assertContextClean();
    }

    @Test
    void errorIsRecordedAndRethrownAsSameInstanceForErrorSubclass() {
        AspectTarget target = new AspectTarget();
        AspectTarget proxy = proxy(target);

        assertThatThrownBy(proxy::failError)
                .isSameAs(target.errorFailure)
                .isInstanceOf(AssertionError.class);
        assertThat(infoLogs()).containsExactly(
                "错误=java.lang.AssertionError: assert-boom,消息=assert-boom");
        assertContextClean();
    }

    @Test
    void checkedExceptionIsRethrownUnchangedAndErrorTemplateWorks() {
        AspectTarget target = new AspectTarget();
        AspectTarget proxy = proxy(target);

        assertThatThrownBy(proxy::failChecked)
                .isSameAs(target.checkedFailure)
                .isInstanceOf(IOException.class);
        assertThat(infoLogs()).containsExactly("checked-error:io-boom");
        assertContextClean();
    }

    @Test
    void emptyErrorTemplateProducesNoErrorLogButStillRethrows() {
        AspectTarget target = new AspectTarget();
        AspectTarget proxy = proxy(target);

        assertThatThrownBy(() -> proxy.beforeOnlyThenFail("123"))
                .isSameAs(target.runtimeFailure);
        assertThat(infoLogs()).containsExactly("仅开始:123");
        assertContextClean();
    }

    @Test
    void blankErrorTemplateOnlyStillRethrowsWithoutErrorLog() {
        AspectTarget target = new AspectTarget();
        AspectTarget proxy = proxy(target);

        assertThatThrownBy(() -> proxy.blankErrorTemplateThenFail("123"))
                .isSameAs(target.runtimeFailure);
        assertThat(infoLogs()).containsExactly("仅开始:123");
        assertContextClean();
    }

    @Test
    void beforeAndSuccessUndefinedStageVariablesRenderNullWithoutWarn() {
        AspectTarget proxy = proxy(new AspectTarget());

        assertThat(proxy.undefinedStageVars()).isEqualTo("ok");
        assertThat(infoLogs()).containsExactly("前:null,null,null", "后:null,null");
        assertThat(parseCapture.warnMessages()).isEmpty();
    }

    @Test
    void errorTemplateResultReferenceRendersNull() {
        AspectTarget target = new AspectTarget();
        AspectTarget proxy = proxy(target);

        assertThatThrownBy(proxy::errorWithResultReference).isSameAs(target.runtimeFailure);
        assertThat(infoLogs()).containsExactly("err-result:null");
        assertThat(parseCapture.warnMessages()).isEmpty();
    }

    @Test
    void stageVariableResultOverridesParameterWithSameNameInSuccessOnly() {
        AspectTarget proxy = proxy(new AspectTarget());

        assertThat(proxy.paramNamedResult("arg")).isEqualTo("ret-arg");
        assertThat(infoLogs()).containsExactly("before-result:arg", "success-result:ret-arg");
    }

    @Test
    void stageVariableResultOverridesContextValueInSuccess() {
        AspectTarget proxy = proxy(new AspectTarget());

        assertThat(proxy.contextResult()).isEqualTo("ret");
        assertThat(infoLogs()).containsExactly("结果:ret");
    }

    @Test
    void syntaxErrorSuccessTemplateFallsBackButReturnsBusinessResult() {
        AspectTarget proxy = proxy(new AspectTarget());

        assertThat(proxy.syntaxErrorSuccess("123")).isEqualTo("syntax-ok");
        assertThat(infoLogs()).containsExactly("错误模板:{#orderNo");
        assertThat(parseCapture.warnMessages())
                .anyMatch(message -> message.contains("template=[错误模板:{#orderNo]"));
        assertThat(parseCapture.errorMessages()).isEmpty();
        assertContextClean();
    }

    @Test
    void syntaxErrorBeforeTemplateFallsBackAndBusinessContinues() {
        AspectTarget proxy = proxy(new AspectTarget());

        assertThat(proxy.syntaxErrorBefore("123")).isEqualTo("syntax-before-ok");
        assertThat(infoLogs()).containsExactly("错误模板:{#orderNo");
        assertThat(parseCapture.warnMessages()).isNotEmpty();
        assertContextClean();
    }

    @Test
    void syntaxErrorErrorTemplateFallsBackAndOriginalExceptionIsRethrown() {
        AspectTarget target = new AspectTarget();
        AspectTarget proxy = proxy(target);

        assertThatThrownBy(() -> proxy.syntaxErrorError("123")).isSameAs(target.runtimeFailure);
        assertThat(infoLogs()).containsExactly("错误 {#error");
        assertThat(parseCapture.warnMessages())
                .anyMatch(message -> message.contains("template=[错误 {#error]"));
        assertContextClean();
    }

    @Test
    void unknownFunctionInSuccessTemplateFallsBackToRawTemplateWithWarn() {
        AspectTarget proxy = proxy(new AspectTarget());

        assertThat(proxy.withUnknownFunction("123")).isEqualTo("unknown-ok");
        assertThat(infoLogs()).containsExactly("未知:{unknownFn({#orderNo})}");
        assertThat(parseCapture.warnMessages())
                .anyMatch(message -> message.contains("function [unknownFn] is not registered"));
        assertContextClean();
    }

    @Test
    void customFunctionInSuccessTemplateRenders() {
        AspectTarget proxy = proxy(new AspectTarget());

        assertThat(proxy.withCustomFunction("123")).isEqualTo("fn-ok");
        assertThat(infoLogs()).containsExactly("查询:查询号为: 123");
        assertContextClean();
    }

    @Test
    void parseServiceExceptionDuringSuccessIsSwallowedAndBusinessResultReturned() {
        AspectTarget proxy = proxy(new AspectTarget(), new LogRecordAspect(new ThrowingParseService()));

        String result = proxy.renderFailSuccess();

        assertThat(result).isEqualTo("ret-999");
        assertThat(aspectCapture.warnMessages())
                .anyMatch(message -> message.contains("LogRecord render failed")
                        && message.contains("template=[结果:{#result}]")
                        && message.contains("parse-service-boom"));
        assertThat(infoLogs()).containsExactly("结果:{#result}");
        assertContextClean();
    }

    @Test
    void parseServiceExceptionDuringErrorDoesNotReplaceBusinessException() {
        AspectTarget target = new AspectTarget();
        AspectTarget proxy = proxy(target, new LogRecordAspect(new ThrowingParseService()));

        assertThatThrownBy(proxy::renderFailError).isSameAs(target.runtimeFailure);
        assertThat(aspectCapture.warnMessages())
                .anyMatch(message -> message.contains("LogRecord render failed")
                        && message.contains("template=[错误:{#errorMsg}]"));
        assertThat(infoLogs()).containsExactly("错误:{#errorMsg}");
        assertContextClean();
    }

    @Test
    void successTemplateReferencesToErrorVariablesRenderNullWithoutWarn() {
        AspectTarget proxy = proxy(new AspectTarget());

        assertThat(proxy.successOnly("123")).isEqualTo("ok:123");
        assertThat(infoLogs()).containsExactly("成功:123");
        assertThat(parseCapture.warnMessages()).isEmpty();
    }

    // ---------- R3: 上下文栈健壮性 ----------

    @Test
    void nestedAnnotatedMethodsUseStackedContextsAndDoNotLeakValues() {
        NestedInner innerTarget = new NestedInner();
        NestedInner innerProxy = proxy(innerTarget);
        NestedOuter outerTarget = new NestedOuter();
        outerTarget.inner = innerProxy;
        NestedOuter outerProxy = proxy(outerTarget);

        assertThat(outerProxy.success("123")).isEqualTo("inner");

        assertThat(infoLogs()).containsExactly(
                "inner:李四:null:I",
                "outer:张三:O:null");
        assertContextClean();
    }

    @Test
    void nestedInnerExceptionIsLoggedInBothFramesAndRethrownSameInstance() {
        NestedInner innerTarget = new NestedInner();
        NestedInner innerProxy = proxy(innerTarget);
        NestedOuter outerTarget = new NestedOuter();
        outerTarget.inner = innerProxy;
        NestedOuter outerProxy = proxy(outerTarget);

        assertThatThrownBy(() -> outerProxy.fail("123")).isSameAs(innerTarget.failure);

        assertThat(infoLogs()).containsExactly(
                "inner-err:123:李四",
                "outer-err:123:张三");
        assertContextClean();
    }

    @Test
    void contextIsCleanAfterFailurePathEvenWithSyntaxErrorTemplate() {
        AspectTarget target = new AspectTarget();
        AspectTarget proxy = proxy(target);

        assertThatThrownBy(() -> proxy.syntaxErrorError("123")).isSameAs(target.runtimeFailure);

        assertContextClean();
    }

    @Test
    void threadPoolReuseDoesNotLeakContextValues() throws Exception {
        AspectTarget proxy = proxy(new AspectTarget());
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> first = pool.submit(() -> proxy.putK(true));
            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("ok");
            assertThat(infoLogs()).containsExactly("k:v");

            clearCaptures();
            Future<String> second = pool.submit(() -> proxy.putK(false));
            assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo("ok");
            assertThat(infoLogs()).containsExactly("k:null");
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
        assertContextClean();
    }

    @Test
    void blankTemplatesDoNotOpenContextFrame() {
        AspectTarget target = new AspectTarget();
        AspectTarget proxy = proxy(target);

        LogRecordContext.open();
        try {
            LogRecordContext.put("outerKey", "outerValue");
            assertThat(proxy.blankTemplates("x")).isEqualTo("blank:x");
            assertThat(target.contextSeenInBody).containsEntry("outerKey", "outerValue");
            assertThat(infoLogs()).isEmpty();
            assertThat(LogRecordContext.get()).containsEntry("outerKey", "outerValue");
        } finally {
            LogRecordContext.close();
        }
        assertContextClean();
    }

    // ---------- R5: README/demo 兼容样例 ----------

    @Test
    void readmeDiscountSampleLogsBeforeAndSuccess() {
        AspectTarget proxy = proxy(new AspectTarget());

        ReadmeOrder order = proxy.readmeDiscount(new ReadmeOrder());

        assertThat(order.getId()).isEqualTo("17208");
        assertThat(infoLogs()).containsExactly(
                "开始计算订单->C1720817208的优惠总额",
                "订单id->17208,优惠总额->100 元");
        assertContextClean();
    }

    @Test
    void readmeFireSendSampleWithRegisteredFunctionRenders() {
        AspectTarget proxy = proxy(new AspectTarget());

        ReadmeOrder order = proxy.readmeFireSend(new ReadmeOrder());

        assertThat(order.getId()).isEqualTo("17208");
        assertThat(infoLogs()).containsExactly(
                "订单id->17208,开始发货,发货信息->发货人: 张三 发货时间: 20211202");
        assertContextClean();
    }

    @Test
    void demoFireMultiOneNestedSampleOutputsInnerAndOuterContexts() {
        DemoShipmentService shipmentTarget = new DemoShipmentService();
        DemoShipmentService shipmentProxy = proxy(shipmentTarget);
        DemoOrderController controllerTarget = new DemoOrderController();
        controllerTarget.shipmentService = shipmentProxy;
        DemoOrderController controllerProxy = proxy(controllerTarget);

        ReadmeOrder order = controllerProxy.fireMultiOne(new ReadmeOrder());

        assertThat(order.getDesc()).isEqualTo("请发货==>已处理");
        assertThat(infoLogs()).containsExactly(
                "2.订单id->17208,订单备注->请发货==>已处理 操作人->李四",
                "1.订单id->17208,订单备注->请发货==>已处理,操作人->张三");
        assertContextClean();
    }

    @Test
    void logEventsUseLogRecordAspectLoggerNameAndRenderedMessageFormat() {
        AspectTarget proxy = proxy(new AspectTarget());

        proxy.createWithParam("123");

        List<ILoggingEvent> events = aspectCapture.events();
        assertThat(events).isNotEmpty();
        assertThat(events).allSatisfy(event -> {
            assertThat(event.getLoggerName()).isEqualTo("org.github.hoorf.logger.aop.LogRecordAspect");
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
        });
        assertThat(infoLogs()).containsExactly("开始生成订单:123", "订单号: 123 已生成");
    }
}
