package org.github.hoorf.logger.antlr;

import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class LogTemplateParserTest {

    private static final class ParseResult {
        private final LogTemplateParser.ContentContext content;
        private final int syntaxErrors;

        private ParseResult(LogTemplateParser.ContentContext content, int syntaxErrors) {
            this.content = content;
            this.syntaxErrors = syntaxErrors;
        }
    }

    private ParseResult parse(String input) {
        LogTemplateLexer lexer = new LogTemplateLexer(CharStreams.fromString(input));
        LogTemplateParser parser = new LogTemplateParser(new CommonTokenStream(lexer));
        parser.removeErrorListeners();
        LogTemplateParser.ContentContext content = parser.content();
        return new ParseResult(content, parser.getNumberOfSyntaxErrors());
    }

    @Test
    void parsesPlainTextAsSingleStringTemplate() {
        ParseResult result = parse("plain text only");

        assertThat(result.syntaxErrors).isZero();
        assertThat(result.content.template()).hasSize(1);
        LogTemplateParser.TemplateContext template = result.content.template(0);
        assertThat(template.STR()).isNotNull();
        assertThat(template.STR().getText()).isEqualTo("plain text only");
        assertThat(template.method()).isNull();
        assertThat(template.param()).isNull();
    }

    @Test
    void parsesSingleParamTemplate() {
        ParseResult result = parse("{#orderNo}");

        assertThat(result.syntaxErrors).isZero();
        assertThat(result.content.template()).hasSize(1);
        LogTemplateParser.ParamContext param = result.content.template(0).param();
        assertThat(param).isNotNull();
        assertThat(param.getText()).isEqualTo("{#orderNo}");
        assertThat(param.paramName().ROOT()).isNotNull();
        assertThat(param.paramName().ID().getText()).isEqualTo("orderNo");
        assertThat(param.paramName().getText()).isEqualTo("#orderNo");
    }

    @Test
    void parsesTextAroundParamTemplateIntoSeparateTemplates() {
        ParseResult result = parse("订单号: {#orderNo} 已生成");

        assertThat(result.syntaxErrors).isZero();
        assertThat(result.content.template()).hasSize(3);
        assertThat(result.content.template(0).STR().getText()).isEqualTo("订单号: ");
        LogTemplateParser.ParamContext param = result.content.template(1).param();
        assertThat(param).isNotNull();
        assertThat(param.paramName().ID().getText()).isEqualTo("orderNo");
        assertThat(result.content.template(2).STR().getText()).isEqualTo(" 已生成");
    }

    @Test
    void parsesDottedParamNameAsSingleParamName() {
        ParseResult result = parse("{#orderInfo.discount.discountAmount}");

        assertThat(result.syntaxErrors).isZero();
        LogTemplateParser.ParamContext param = result.content.template(0).param();
        assertThat(param).isNotNull();
        assertThat(param.paramName().ID().getText()).isEqualTo("orderInfo.discount.discountAmount");
        assertThat(param.paramName().getText()).isEqualTo("#orderInfo.discount.discountAmount");
    }

    @Test
    void parsesFunctionTemplateWithNestedParam() {
        ParseResult result = parse("{searchNo({#orderNo})}");

        assertThat(result.syntaxErrors).isZero();
        assertThat(result.content.template()).hasSize(1);
        LogTemplateParser.MethodContext method = result.content.template(0).method();
        assertThat(method).isNotNull();
        assertThat(method.methodName().getText()).isEqualTo("searchNo");
        assertThat(method.param()).isNotNull();
        assertThat(method.param().paramName().ID().getText()).isEqualTo("orderNo");
        assertThat(method.getText()).isEqualTo("{searchNo({#orderNo})}");
    }

    @Test
    void parsesFunctionTemplateWithDottedParam() {
        ParseResult result = parse("{searchSendInfo({#orderInfo.id})}");

        assertThat(result.syntaxErrors).isZero();
        LogTemplateParser.MethodContext method = result.content.template(0).method();
        assertThat(method).isNotNull();
        assertThat(method.methodName().getText()).isEqualTo("searchSendInfo");
        assertThat(method.param().paramName().ID().getText()).isEqualTo("orderInfo.id");
    }

    @Test
    void parsesMixedFunctionAndParamTemplateInOrder() {
        ParseResult result = parse("订单{searchNo({#orderNo})}和{#order.id}");

        assertThat(result.syntaxErrors).isZero();
        assertThat(result.content.template()).hasSize(4);
        assertThat(result.content.template(0).STR().getText()).isEqualTo("订单");
        assertThat(result.content.template(1).method()).isNotNull();
        assertThat(result.content.template(1).method().methodName().getText()).isEqualTo("searchNo");
        assertThat(result.content.template(2).STR().getText()).isEqualTo("和");
        assertThat(result.content.template(3).param()).isNotNull();
        assertThat(result.content.template(3).param().paramName().ID().getText()).isEqualTo("order.id");
    }

    @Test
    void parsesAdjacentParams() {
        ParseResult result = parse("{#orderNo}{#order.id}");

        assertThat(result.syntaxErrors).isZero();
        assertThat(result.content.template()).hasSize(2);
        assertThat(result.content.template(0).param().paramName().ID().getText()).isEqualTo("orderNo");
        assertThat(result.content.template(1).param().paramName().ID().getText()).isEqualTo("order.id");
    }

    @Test
    void singleWordPlainTextProducesSyntaxErrorUnderP0Grammar() {
        // P0 不修改 grammar：单个 ASCII 单词触发语法错误；ParseService 按语法错误 WARN + 回退原文本。
        ParseResult result = parse("plain");

        assertThat(result.syntaxErrors).isPositive();
    }

    @Test
    void parsesEmptyParamValueWhitespaceAsString() {
        ParseResult result = parse("{  }");

        assertThat(result.syntaxErrors).isPositive();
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
    void reportsSyntaxErrorsForMalformedTemplates(String malformed) {
        ParseResult result = parse(malformed);

        assertThat(result.syntaxErrors).isPositive();
    }

    @Test
    void rejectsReadmeDoubleBraceFunctionSyntax() {
        ParseResult result = parse("订单id->{#orderInfo.id},开始发货,发货信息->{searchSendInfo{{#orderInfo.id}}}");

        assertThat(result.syntaxErrors).isPositive();
        assertThat(result.content.template()).hasSize(4);
    }

    @Test
    void rejectsWhitespaceInsideFunctionArguments() {
        ParseResult result = parse("{fn( {#orderNo} )}");

        assertThat(result.syntaxErrors).isPositive();
    }

    @Test
    void parserStopsAtParenthesisTokenAndLeavesUnconsumedTokens() {
        // Parser 层保持 P0 语法不变；ParseService 通过 EOF 校验识别未消费 token 并回退整条原模板 + WARN。
        ParseResult result = parse("100% 完成 (ok)");

        assertThat(result.syntaxErrors).isZero();
        assertThat(result.content.template()).hasSize(1);
        assertThat(result.content.template(0).STR().getText()).isEqualTo("100% 完成 ");
    }

    @Test
    void parserIgnoresBareClosingBraceToken() {
        // Parser 层不消费尾随 `}`；ParseService 通过 EOF 校验回退整条原模板 + WARN。
        ParseResult result = parse("文本}");

        assertThat(result.syntaxErrors).isZero();
        assertThat(result.content.template()).hasSize(1);
        assertThat(result.content.template(0).STR().getText()).isEqualTo("文本");
    }
}
