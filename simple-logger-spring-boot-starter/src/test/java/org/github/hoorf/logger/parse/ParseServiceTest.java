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
    public void nullOrBlankTemplateReturnsAsIs() {
        ParseService parseService = newParseService(new SearchNoFunction());
        StandardEvaluationContext context = new StandardEvaluationContext();
        assertThat(parseService.getExpression(null, context)).isNull();
        assertThat(parseService.getExpression("", context)).isEmpty();
        assertThat(parseService.getExpression("   ", context)).isEqualTo("   ");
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
    public void undefinedVariableRendersNullWithoutWarn() {
        ParseService parseService = newParseService(new SearchNoFunction());
        StandardEvaluationContext context = new StandardEvaluationContext();
        // 变量未定义时 SpEL 求值为 null,应输出字面 null 而不是抛异常或回退
        assertThat(parseService.getExpression("结果:{#result}", context)).isEqualTo("结果:null");
    }

    @Test
    public void syntaxErrorReturnsOriginalTemplate() {
        ParseService parseService = newParseService(new SearchNoFunction());
        StandardEvaluationContext context = new StandardEvaluationContext();
        String broken = "订单号: {#orderNo";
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
    public void unregisteredFunctionFallsBackToOriginalTemplate() {
        ParseService parseService = newParseService();
        StandardEvaluationContext context = new StandardEvaluationContext();
        context.setVariable("orderNo", "123");
        String template = "查询:{unknownFn({#orderNo})}";
        // 未注册的函数:整条原始模板回退 + WARN(不再静默返回参数值)
        assertThat(parseService.getExpression(template, context)).isEqualTo(template);
    }

    @Test
    public void emptyFactoryFunctionTemplateFallsBack() {
        ParseService parseService = new ParseService(null);
        StandardEvaluationContext context = new StandardEvaluationContext();
        context.setVariable("orderNo", "123");
        String template = "查询:{searchNo({#orderNo})}";
        assertThat(parseService.getExpression(template, context)).isEqualTo(template);
    }

    @Test
    public void trailingContentFallsBackInsteadOfBeingDropped() {
        ParseService parseService = newParseService(new SearchNoFunction());
        StandardEvaluationContext context = new StandardEvaluationContext();
        context.setVariable("orderNo", "123");
        // EOF 校验:尾随无法解析的内容不再被静默截断,统一回退整条原模板
        assertThat(parseService.getExpression("x={#orderNo}}", context)).isEqualTo("x={#orderNo}}");
        assertThat(parseService.getExpression("订单(123)已生成", context)).isEqualTo("订单(123)已生成");
        assertThat(parseService.getExpression("订单#123已生成", context)).isEqualTo("订单#123已生成");
        assertThat(parseService.getExpression("文本}", context)).isEqualTo("文本}");
        assertThat(parseService.getExpression("100% 完成 (ok)", context)).isEqualTo("100% 完成 (ok)");
        // 单个英文单词被 ID 规则误报:返回原文本(已知限制,后续语法版本消除误报)
        assertThat(parseService.getExpression("plain", context)).isEqualTo("plain");
    }

    @Test
    public void malformedTemplatesReturnQuicklyWithoutHang() {
        ParseService parseService = newParseService(new SearchNoFunction());
        StandardEvaluationContext context = new StandardEvaluationContext();
        context.setVariable("orderNo", "123");
        // 曾导致 ANTLR 默认错误恢复死循环的畸形模板:回退原模板且快速返回
        assertThat(parseService.getExpression("x={#orderNo + '!'}", context)).isEqualTo("x={#orderNo + '!'}");
        assertThat(parseService.getExpression("x={#orderNo ?: 'a'}", context)).isEqualTo("x={#orderNo ?: 'a'}");
    }

    @Test
    public void validPlainTextIsPreserved() {
        ParseService parseService = newParseService(new SearchNoFunction());
        StandardEvaluationContext context = new StandardEvaluationContext();
        assertThat(parseService.getExpression("开始生成订单", context)).isEqualTo("开始生成订单");
        assertThat(parseService.getExpression("开始  生成\t订单\n第二行", context)).isEqualTo("开始  生成订单第二行");
    }
}
