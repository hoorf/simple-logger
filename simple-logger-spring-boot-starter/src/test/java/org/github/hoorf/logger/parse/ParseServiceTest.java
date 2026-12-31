package org.github.hoorf.logger.parse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ParseServiceTest {

    private static final String README_FUNCTION_TEMPLATE =
            "订单id->{#orderInfo.id},开始发货,发货信息->{searchSendInfo{{#orderInfo.id}}}";

    private ParseService parseService;
    private StandardEvaluationContext evaluationContext;
    private RecordingFunction recordingFunction;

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
            throw new IllegalStateException("boom");
        }
    }

    private static ParseService parseServiceWith(List<IParseFunction> functions) {
        ParseService service = new ParseService();
        ReflectionTestUtils.setField(service, "functionFactory", new ParseFunctionFactory(functions));
        return service;
    }

    @BeforeEach
    void setUp() {
        recordingFunction = new RecordingFunction("record");
        parseService = parseServiceWith(Arrays.asList(
                new SearchNoFunction(),
                recordingFunction,
                new UpperFunction(),
                new ThrowingFunction()));
        evaluationContext = new StandardEvaluationContext();
        evaluationContext.setVariable("orderNo", "123");
        evaluationContext.setVariable("user", "张三");
        evaluationContext.setVariable("name", "abc");
        evaluationContext.setVariable("order", new Order());
    }

    @Test
    void plainTextIsReturnedUnchanged() {
        assertThat(parseService.getExpression("开始生成订单", evaluationContext))
                .isEqualTo("开始生成订单");
        assertThat(parseService.getExpression("plain text only", evaluationContext))
                .isEqualTo("plain text only");
    }

    @Test
    void singleWordEnglishPlainTextIsReturnedViaFallback() {
        // The lexer classifies a single ASCII word as ID, causing a syntax error,
        // after which ParseService returns the original template unchanged.
        assertThat(parseService.getExpression("plain", evaluationContext)).isEqualTo("plain");
    }

    @Test
    void evaluatesParamTemplate() {
        assertThat(parseService.getExpression("订单号: {#orderNo} 已生成", evaluationContext))
                .isEqualTo("订单号: 123 已生成");
    }

    @Test
    void evaluatesMultipleParamsInOneTemplate() {
        assertThat(parseService.getExpression("用户{#user}创建订单{#orderNo}", evaluationContext))
                .isEqualTo("用户张三创建订单123");
    }

    @Test
    void evaluatesObjectPropertyTemplate() {
        String template = "订单id->{#order.id},优惠总额->{#order.discount.discountAmount} 元";

        assertThat(parseService.getExpression(template, evaluationContext))
                .isEqualTo("订单id->17208,优惠总额->100 元");
    }

    @Test
    void convertsNonStringPropertyValueToText() {
        assertThat(parseService.getExpression("{#order.num}", evaluationContext))
                .isEqualTo("100");
    }

    @Test
    void evaluatesCustomFunctionTemplate() {
        assertThat(parseService.getExpression("订单{searchNo({#orderNo})}和{#order.id}", evaluationContext))
                .isEqualTo("订单查询号为: 123和17208");
    }

    @Test
    void customFunctionReceivesEvaluatedParameter() {
        String result = parseService.getExpression("{record({#orderNo})}", evaluationContext);

        assertThat(result).isEqualTo("[123]");
        assertThat(recordingFunction.calls).containsExactly("123");
    }

    @Test
    void customFunctionReceivesObjectPropertyValueAsText() {
        String result = parseService.getExpression("{record({#order.discount.discountAmount})}", evaluationContext);

        assertThat(result).isEqualTo("[100]");
        assertThat(recordingFunction.calls).containsExactly("100");
    }

    @Test
    void evaluatesMultipleFunctionsAndParamsInOneTemplate() {
        assertThat(parseService.getExpression("{record({#orderNo})}-{upper({#name})}-{#user}", evaluationContext))
                .isEqualTo("[123]-ABC-张三");
        assertThat(recordingFunction.calls).containsExactly("123");
    }

    @Test
    void adjacentTemplatesAreConcatenated() {
        assertThat(parseService.getExpression("{#orderNo}{#order.id}", evaluationContext))
                .isEqualTo("12317208");
    }

    @Test
    void unknownFunctionFallsBackToEvaluatedParameter() {
        assertThat(parseService.getExpression("prefix {unknownFn({#orderNo})} suffix", evaluationContext))
                .isEqualTo("prefix 123 suffix");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{#orderNo",
            "{}",
            "{#}",
            "prefix {#orderNo",
            "{searchNo({#orderNo})",
            "\t\n"
    })
    void malformedTemplateFallsBackToOriginalTemplate(String malformed) {
        assertThat(parseService.getExpression(malformed, evaluationContext)).isEqualTo(malformed);
    }

    @Test
    void readmeDoubleBraceFunctionTemplateFallsBackToOriginalTemplate() {
        assertThat(parseService.getExpression(README_FUNCTION_TEMPLATE, evaluationContext))
                .isEqualTo(README_FUNCTION_TEMPLATE);
    }

    @Test
    void whitespaceInsideFunctionArgumentsFallsBackToOriginalTemplate() {
        String template = "{searchNo( {#orderNo} )}";

        assertThat(parseService.getExpression(template, evaluationContext)).isEqualTo(template);
    }

    @Test
    void spelPropertyErrorFallsBackToOriginalTemplateWithoutThrowing() {
        String template = "prefix {#order.noSuchProperty} suffix";

        assertThat(parseService.getExpression(template, evaluationContext)).isEqualTo(template);
    }

    @Test
    void functionExceptionFallsBackToOriginalTemplateWithoutThrowing() {
        String template = "prefix{boom({#orderNo})}suffix";

        assertThat(parseService.getExpression(template, evaluationContext)).isEqualTo(template);
    }

    @Test
    void missingVariableIsRenderedAsNullLiteral() {
        assertThat(parseService.getExpression("{#missing}", evaluationContext)).isEqualTo("null");
    }

    @Test
    void missingVariableIsPassedAsNullToFunction() {
        String result = parseService.getExpression("{record({#missing})}", evaluationContext);

        assertThat(result).isEqualTo("[null]");
        assertThat(recordingFunction.calls).hasSize(1).containsOnlyNulls();
    }

    @Test
    void nullTemplateReturnsNull() {
        assertThat(parseService.getExpression(null, evaluationContext)).isNull();
    }

    @Test
    void emptyTemplateReturnsEofMarker_knownLimitation() {
        // Current implementation feeds an empty CharStream to ANTLR and appends the EOF error node text.
        assertThat(parseService.getExpression("", evaluationContext)).isEqualTo("<EOF>");
    }

    @Test
    void functionTemplateFallsBackWhenFunctionFactoryIsNotInjected() {
        ParseService serviceWithoutFactory = new ParseService();
        String template = "{searchNo({#orderNo})}";

        assertThat(serviceWithoutFactory.getExpression("订单:{#orderNo}", evaluationContext)).isEqualTo("订单:123");
        assertThat(serviceWithoutFactory.getExpression(template, evaluationContext)).isEqualTo(template);
    }

    @Test
    void functionTemplateFallsBackWhenFunctionListIsEmpty() {
        ParseService serviceWithEmptyFactory = parseServiceWith(Collections.emptyList());
        String template = "{searchNo({#orderNo})}";

        assertThat(serviceWithEmptyFactory.getExpression(template, evaluationContext)).isEqualTo(template);
    }
}
