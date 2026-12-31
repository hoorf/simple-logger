package org.github.hoorf.logger.parse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.github.hoorf.logger.testsupport.LogCapture;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class ParseServiceTest {

    private static final String README_DOUBLE_BRACE_FUNCTION_TEMPLATE =
            "订单id->{#orderInfo.id},开始发货,发货信息->{searchSendInfo{{#orderInfo.id}}}";
    private static final String README_FUNCTION_TEMPLATE =
            "订单id->{#orderInfo.id},开始发货,发货信息->{searchSendInfo({#orderInfo.id})}";
    private static final String README_EXPECTED_FUNCTION_OUTPUT =
            "订单id->17208,开始发货,发货信息->发货人: 张三 发货时间: 20211202";

    private ParseService parseService;
    private StandardEvaluationContext evaluationContext;
    private RecordingFunction recordingFunction;
    private LogCapture capture;

    public static class Order {
        private String id = "17208";
        private String orderNo = "C1720817208";
        private Integer num = 100;
        private Discount discount = new Discount();

        public String getId() {
            return id;
        }

        public String getOrderNo() {
            return orderNo;
        }

        public Integer getNum() {
            return num;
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

    public static class OrderInfo {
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

        public Discount getDiscount() {
            return discount;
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

    static class RecordingFunction implements IParseFunction {
        private final String name;
        private final List<String> calls = new ArrayList<>();

        RecordingFunction(String name) {
            this.name = name;
        }

        @Override
        public String functionName() {
            return name;
        }

        @Override
        public String apply(String value) {
            calls.add(value);
            return "[" + value + "]";
        }
    }

    static class UpperFunction implements IParseFunction {
        @Override
        public String functionName() {
            return "upper";
        }

        @Override
        public String apply(String value) {
            return value == null ? null : value.toUpperCase();
        }
    }

    static class ThrowingFunction implements IParseFunction {
        @Override
        public String functionName() {
            return "boom";
        }

        @Override
        public String apply(String value) {
            throw new IllegalStateException("fn-boom");
        }
    }

    static class NullReturningFunction implements IParseFunction {
        @Override
        public String functionName() {
            return "nilFn";
        }

        @Override
        public String apply(String value) {
            return null;
        }
    }

    @BeforeEach
    void setUp() {
        recordingFunction = new RecordingFunction("record");
        parseService = new ParseService(new ParseFunctionFactory(Arrays.asList(
                new SearchNoFunction(),
                recordingFunction,
                new UpperFunction(),
                new ThrowingFunction(),
                new NullReturningFunction(),
                new SearchSendInfoFunction())));
        evaluationContext = new StandardEvaluationContext();
        evaluationContext.setVariable("orderNo", "123");
        evaluationContext.setVariable("user", "张三");
        evaluationContext.setVariable("name", "abc");
        evaluationContext.setVariable("order", new Order());
        evaluationContext.setVariable("orderInfo", new OrderInfo());
        evaluationContext.setVariable("a", "123");
        evaluationContext.setVariable("x", 1);
        Map<String, Object> map = new HashMap<>();
        map.put("k", "v");
        evaluationContext.setVariable("m", map);
        capture = new LogCapture(ParseService.class);
    }

    @AfterEach
    void tearDown() {
        capture.close();
    }

    private String render(String template) {
        capture.clear();
        String result = parseService.getExpression(template, evaluationContext);
        assertThat(capture.warnMessages())
                .as("no WARN expected while rendering [%s]", template)
                .isEmpty();
        assertThat(capture.errorMessages()).isEmpty();
        return result;
    }

    private String assertFallback(String template) {
        capture.clear();
        String result = parseService.getExpression(template, evaluationContext);
        assertThat(result).isEqualTo(template);
        assertThat(capture.warnMessages())
                .as("WARN with template and reason expected for [%s]", template)
                .anyMatch(message -> message.contains("template=[" + template + "]")
                        && message.contains("reason="))
                .noneMatch(message -> message.contains("template parse error for {}"));
        assertThat(capture.errorMessages()).isEmpty();
        return result;
    }

    private String assertFallback(String template, String reasonFragment) {
        capture.clear();
        String result = parseService.getExpression(template, evaluationContext);
        assertThat(result).isEqualTo(template);
        assertThat(capture.warnMessages())
                .as("WARN with template, reason and [%s] expected for [%s]", reasonFragment, template)
                .anyMatch(message -> message.contains("template=[" + template + "]")
                        && message.contains("reason=")
                        && message.contains(reasonFragment))
                .noneMatch(message -> message.contains("template parse error for {}"));
        assertThat(capture.errorMessages()).isEmpty();
        return result;
    }

    // ---------- R1: 模板变量（单元层） ----------

    @Test
    void rendersResultVariable() {
        evaluationContext.setVariable("result", "ok");

        assertThat(render("结果={#result}")).isEqualTo("结果=ok");
    }

    @Test
    void rendersResultPojoUsingToString() {
        evaluationContext.setVariable("result", new PojoValue("P1"));

        assertThat(render("结果={#result}")).isEqualTo("结果=POJO(P1)");
    }

    @Test
    void rendersNullResultAsNullLiteral() {
        evaluationContext.setVariable("result", null);

        assertThat(render("结果={#result}")).isEqualTo("结果=null");
    }

    @Test
    void rendersErrorObjectAndErrorMessage() {
        evaluationContext.setVariable("error", new IllegalStateException("boom"));
        evaluationContext.setVariable("errorMsg", "boom");

        assertThat(render("错误={#error},消息={#errorMsg}"))
                .isEqualTo("错误=java.lang.IllegalStateException: boom,消息=boom");
    }

    @Test
    void rendersErrorMessagePropertyIncludingNullMessage() {
        evaluationContext.setVariable("error", new IllegalStateException("boom"));
        assertThat(render("消息={#error.message}")).isEqualTo("消息=boom");

        evaluationContext.setVariable("error", new NullPointerException());
        assertThat(render("消息={#error.message}")).isEqualTo("消息=null");
    }

    @Test
    void rendersErrorMsgClassSimpleNameFallbackValue() {
        evaluationContext.setVariable("errorMsg", "NullPointerException");

        assertThat(render("消息={#errorMsg}")).isEqualTo("消息=NullPointerException");
    }

    @Test
    void undefinedVariablesRenderNullWithoutWarn() {
        assertThat(render("{#missing}")).isEqualTo("null");
        assertThat(render("{#result}")).isEqualTo("null");
        assertThat(render("{#error}")).isEqualTo("null");
        assertThat(render("{#errorMsg}")).isEqualTo("null");
    }

    // ---------- R4: 模板解析与函数 ----------

    @Test
    void nullTemplateReturnsNullWithoutWarn() {
        capture.clear();
        assertThat(parseService.getExpression(null, evaluationContext)).isNull();
        assertThat(capture.warnMessages()).isEmpty();
        assertThat(capture.errorMessages()).isEmpty();
    }

    @Test
    void emptyAndBlankTemplatesReturnAsIsWithoutWarn() {
        capture.clear();
        assertThat(parseService.getExpression("", evaluationContext)).isEmpty();
        assertThat(parseService.getExpression("   ", evaluationContext)).isEqualTo("   ");
        assertThat(parseService.getExpression("\t\n", evaluationContext)).isEqualTo("\t\n");
        assertThat(capture.warnMessages()).isEmpty();
        assertThat(capture.errorMessages()).isEmpty();
    }

    @Test
    void validPlainTextIsPreservedWithoutWarn() {
        assertThat(render("开始生成订单")).isEqualTo("开始生成订单");
        assertThat(render("plain text only")).isEqualTo("plain text only");
        assertThat(render("开始  生成\t订单\n第二行")).isEqualTo("开始  生成订单第二行");
        assertThat(render("开始\t{#x}")).isEqualTo("开始1");
    }

    @Test
    void evaluatesParamTemplate() {
        assertThat(render("订单号: {#orderNo} 已生成")).isEqualTo("订单号: 123 已生成");
    }

    @Test
    void evaluatesMultipleParamsInOneTemplate() {
        assertThat(render("用户{#user}创建订单{#orderNo}")).isEqualTo("用户张三创建订单123");
    }

    @Test
    void evaluatesObjectPropertyTemplate() {
        assertThat(render("订单id->{#order.id},优惠总额->{#order.discount.discountAmount} 元"))
                .isEqualTo("订单id->17208,优惠总额->100 元");
    }

    @Test
    void convertsNonStringPropertyValueToText() {
        assertThat(render("{#order.num}")).isEqualTo("100");
    }

    @Test
    void evaluatesCustomFunctionTemplate() {
        assertThat(render("订单{searchNo({#orderNo})}和{#order.id}"))
                .isEqualTo("订单查询号为: 123和17208");
    }

    @Test
    void customFunctionReceivesEvaluatedParameter() {
        assertThat(render("{record({#orderNo})}")).isEqualTo("[123]");
        assertThat(recordingFunction.calls).containsExactly("123");
    }

    @Test
    void customFunctionReceivesObjectPropertyValueAsText() {
        assertThat(render("{record({#order.discount.discountAmount})}")).isEqualTo("[100]");
        assertThat(recordingFunction.calls).containsExactly("100");
    }

    @Test
    void evaluatesMultipleFunctionsAndParamsInOneTemplate() {
        assertThat(render("{record({#orderNo})}-{upper({#name})}-{#user}"))
                .isEqualTo("[123]-ABC-张三");
        assertThat(recordingFunction.calls).containsExactly("123");
    }

    @Test
    void adjacentTemplatesAreConcatenated() {
        assertThat(render("{#orderNo}{#order.id}")).isEqualTo("12317208");
    }

    @Test
    void unspecifiedVariableIsRenderedAsNullLiteral() {
        assertThat(render("{#missing}")).isEqualTo("null");
    }

    @Test
    void unspecifiedVariableIsPassedAsNullLiteralStringToFunction() {
        assertThat(render("{record({#missing})}")).isEqualTo("[null]");
        assertThat(recordingFunction.calls).containsExactly("null");
    }

    @Test
    void unknownFunctionFallsBackToWholeTemplateWithWarn() {
        assertFallback("x={unknownFn({#a})}", "function [unknownFn] is not registered");
    }

    @Test
    void registeredFunctionRenders() {
        assertThat(render("x={searchNo({#a})}")).isEqualTo("x=查询号为: 123");
    }

    @Test
    void functionExceptionFallsBackToWholeTemplateWithWarn() {
        assertFallback("x={boom({#a})}", "function [boom] failed");
    }

    @Test
    void functionReturningNullFallsBackToWholeTemplateWithWarn() {
        assertFallback("x={nilFn({#a})}", "function [nilFn] returned null");
    }

    @Test
    void emptyOrNullFunctionFactoryFallsBackWithoutNpe() {
        String template = "x={searchNo({#a})}";
        capture.clear();

        ParseService withoutFactory = new ParseService();
        assertThat(withoutFactory.getExpression(template, evaluationContext)).isEqualTo(template);

        ParseService emptyFactory = new ParseService(new ParseFunctionFactory(Collections.emptyList()));
        assertThat(emptyFactory.getExpression(template, evaluationContext)).isEqualTo(template);

        assertThat(capture.warnMessages())
                .anyMatch(message -> message.contains("template=[" + template + "]")
                        && message.contains("reason="))
                .noneMatch(message -> message.contains("template parse error for {}"));
        assertThat(capture.errorMessages()).isEmpty();
    }

    @Test
    void plainTextWithLiteralsFallsBackToWholeTemplateWithWarn() {
        assertFallback("plain");
        assertFallback("100% 完成 (ok)");
        assertFallback("文本}");
        assertFallback("订单(123)已生成");
        assertFallback("订单#123已生成");
        assertFallback("100% (ok) {#x}");
        assertFallback("文本} {#x}");
        assertFallback("订单#123 {#x}");
    }

    @Test
    void templateWithTrailingClosingBraceFallsBackWithoutTruncation() {
        assertFallback("x={#orderNo}}");
        assertThat(parseService.getExpression("x={#orderNo}}", evaluationContext))
                .isEqualTo("x={#orderNo}}");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "订单号: {#orderNo",
            "x={}y",
            "x={ #orderNo }",
            "x={#orderNo }",
            "x={fn({#a})"
    })
    void malformedSyntaxTemplatesFallBackToOriginalTemplateWithWarn(String malformed) {
        assertFallback(malformed, "syntax error");
    }

    @Test
    void singleBraceTemplatesFallBackWithWarn() {
        assertFallback("{");
        assertFallback("a{b");
    }

    @Test
    void expressionWithOperatorFallsBackWithWarn() {
        assertFallback("x={#a +}");
    }

    @Test
    void malformedTemplatesReturnQuicklyWithoutHang() {
        for (String template : Arrays.asList("x={#orderNo + '!'}", "x={#orderNo ?: 'a'}")) {
            capture.clear();
            String result = assertTimeoutPreemptively(Duration.ofSeconds(2),
                    () -> parseService.getExpression(template, evaluationContext));
            assertThat(result).isEqualTo(template);
            assertThat(capture.warnMessages())
                    .anyMatch(message -> message.contains("template=[" + template + "]")
                            && message.contains("reason="));
            assertThat(capture.errorMessages()).isEmpty();
        }
    }

    @Test
    void readmeDoubleBraceFunctionTemplateFallsBackWithWarn() {
        assertFallback(README_DOUBLE_BRACE_FUNCTION_TEMPLATE);
    }

    @Test
    void correctedReadmeFunctionTemplateRenders() {
        assertThat(render(README_FUNCTION_TEMPLATE)).isEqualTo(README_EXPECTED_FUNCTION_OUTPUT);
    }

    @Test
    void readmeBasicAndObjectTemplatesRender() {
        assertThat(render("订单号: {#orderNo} 已生成")).isEqualTo("订单号: 123 已生成");
        assertThat(render("订单id->{#orderInfo.id},优惠总额->{#orderInfo.discount.discountAmount} 元"))
                .isEqualTo("订单id->17208,优惠总额->100 元");
    }

    @Test
    void whitespaceInsideFunctionArgumentsFallsBackToOriginalTemplateWithWarn() {
        String template = "{record( {#x} )}";
        assertFallback(template);
    }

    @Test
    void spelPropertyErrorFallsBackToWholeTemplateWithWarn() {
        assertFallback("prefix {#orderInfo.missing.deep} suffix", "SpEL");
    }

    @Test
    void spelErrorInSecondSegmentFallsBackWholeTemplate() {
        String template = "ok={#orderNo}, bad={#orderInfo.missing.deep}";
        assertFallback(template, "SpEL");
        assertThat(parseService.getExpression(template, evaluationContext)).isEqualTo(template);
    }

    @Test
    void spelPropertyAccessOnNullVariableFallsBackWithWarn() {
        evaluationContext.setVariable("orderInfo", null);

        assertFallback("prefix {#orderInfo.id} suffix", "SpEL");
    }

    @Test
    void spelUndefinedRootPropertyAccessFallsBackWithWarn() {
        assertFallback("消息={#error.message}", "SpEL");
    }

    @Test
    void mapPropertyAccessFallsBackWithWarn() {
        assertFallback("x={#m.k}", "SpEL");
    }

    @Test
    void nullEvaluationContextFallsBackWithoutThrowing() {
        capture.clear();
        String template = "x={#a}";

        String result = parseService.getExpression(template, null);

        assertThat(result).isEqualTo(template);
        assertThat(capture.warnMessages())
                .anyMatch(message -> message.contains("template=[" + template + "]")
                        && message.contains("reason="));
        assertThat(capture.errorMessages()).isEmpty();
    }

    @Test
    void malformedTemplateDoesNotWriteToStderr() throws Exception {
        PrintStream originalErr = System.err;
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        try {
            System.setErr(new PrintStream(errBytes, true, "UTF-8"));
            assertFallback("订单号: {#orderNo");
        } finally {
            System.setErr(originalErr);
        }

        assertThat(errBytes.toString("UTF-8")).isEmpty();
    }

    @Test
    void concurrentCallsDoNotMixContextValues() throws Exception {
        int threads = 16;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                final int index = i;
                futures.add(executor.submit(() -> {
                    StandardEvaluationContext context = new StandardEvaluationContext();
                    context.setVariable("x", index);
                    start.await(5, TimeUnit.SECONDS);
                    return parseService.getExpression("v={#x}", context);
                }));
            }
            start.countDown();
            for (int i = 0; i < threads; i++) {
                assertThat(futures.get(i).get(5, TimeUnit.SECONDS)).isEqualTo("v=" + i);
            }
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(capture.errorMessages()).isEmpty();
    }

    @Test
    void parseServiceNoLongerHasUnusedCacheField() {
        assertThatThrownBy(() -> ParseService.class.getDeclaredField("cache"))
                .isInstanceOf(NoSuchFieldException.class);
    }
}
