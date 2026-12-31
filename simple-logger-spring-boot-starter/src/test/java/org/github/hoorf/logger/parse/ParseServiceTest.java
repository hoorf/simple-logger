package org.github.hoorf.logger.parse;

import org.assertj.core.util.Lists;
import org.junit.jupiter.api.Test;
import org.springframework.context.expression.AnnotatedElementKey;
import org.springframework.expression.spel.support.StandardEvaluationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

public class ParseServiceTest {

    private ParseService newParseService(IParseFunction... functions) {
        return new ParseService(new ParseFunctionFactory(Lists.newArrayList(functions)));
    }

    @Test
    public void testVisit() throws Exception {

        ParseFunctionFactory functionFactory = new ParseFunctionFactory(Lists.newArrayList(new SearchNoFunction()));

        AnnotatedElementKey annotatedElementKey = new AnnotatedElementKey(getClass().getMethod("testVisit"), getClass());
    }

    @Test
    public void nullOrEmptyTemplateReturnsAsIs() {
        ParseService parseService = newParseService(new SearchNoFunction());
        StandardEvaluationContext context = new StandardEvaluationContext();
        assertThat(parseService.getExpression(null, context)).isNull();
        assertThat(parseService.getExpression("", context)).isEmpty();
    }

    @Test
    public void normalTemplateIsResolved() {
        ParseService parseService = newParseService(new SearchNoFunction());
        StandardEvaluationContext context = new StandardEvaluationContext();
        context.setVariable("orderNo", "123");
        assertThat(parseService.getExpression("订单{#orderNo}已生成", context)).isEqualTo("订单123已生成");
        assertThat(parseService.getExpression("查询:{searchNo({#orderNo})}", context)).isEqualTo("查询:查询号为: 123");
    }

    @Test
    public void nullSpelValueIsRenderedAsNull() {
        ParseService parseService = newParseService(new SearchNoFunction());
        StandardEvaluationContext context = new StandardEvaluationContext();
        // 变量未设置时 SpEL 求值为 null,应输出字面 null 而不是抛异常
        assertThat(parseService.getExpression("结果:{#result}", context)).isEqualTo("结果:null");
    }

    @Test
    public void syntaxErrorReturnsOriginalTemplate() {
        ParseService parseService = newParseService(new SearchNoFunction());
        StandardEvaluationContext context = new StandardEvaluationContext();
        String broken = "订单{#orderNo已生成";
        assertThatCode(() -> parseService.getExpression(broken, context)).doesNotThrowAnyException();
        assertThat(parseService.getExpression(broken, context)).isEqualTo(broken);
    }

    @Test
    public void spelFailureReturnsOriginalTemplate() {
        ParseService parseService = newParseService(new SearchNoFunction());
        StandardEvaluationContext context = new StandardEvaluationContext();
        // 对 null 取属性会抛 SpelEvaluationException,应返回原始模板
        String broken = "结果:{#error.message}";
        assertThatCode(() -> parseService.getExpression(broken, context)).doesNotThrowAnyException();
        assertThat(parseService.getExpression(broken, context)).isEqualTo(broken);
    }

    @Test
    public void unregisteredFunctionDegradesToParamValue() {
        ParseService parseService = newParseService();
        StandardEvaluationContext context = new StandardEvaluationContext();
        context.setVariable("orderNo", "123");
        // 未注册的函数:按普通参数表达式求值(保持原有行为)
        assertThat(parseService.getExpression("查询:{unknown({#orderNo})}", context)).isEqualTo("查询:123");
    }

    class Order {
        private String orderNo;
        private String price;
    }
}
