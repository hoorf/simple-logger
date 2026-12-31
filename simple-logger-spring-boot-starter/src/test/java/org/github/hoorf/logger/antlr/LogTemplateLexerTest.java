package org.github.hoorf.logger.antlr;

import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.Token;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class LogTemplateLexerTest {

    private List<Token> tokenize(String input) {
        LogTemplateLexer lexer = new LogTemplateLexer(CharStreams.fromString(input));
        CommonTokenStream tokenStream = new CommonTokenStream(lexer);
        tokenStream.fill();
        return tokenStream.getTokens();
    }

    private List<Integer> tokenTypes(String input) {
        return tokenize(input).stream().map(Token::getType).collect(Collectors.toList());
    }

    private List<String> tokenTextsWithoutEof(String input) {
        return tokenize(input).stream()
                .filter(token -> token.getType() != Token.EOF)
                .map(Token::getText)
                .collect(Collectors.toList());
    }

    @Test
    void plainTextProducesSingleStringToken() {
        List<Token> tokens = tokenize("plain text only");

        assertThat(tokens).hasSize(2);
        assertThat(tokens.get(0).getType()).isEqualTo(LogTemplateLexer.STR);
        assertThat(tokens.get(0).getText()).isEqualTo("plain text only");
        assertThat(tokens.get(1).getType()).isEqualTo(Token.EOF);
    }

    @Test
    void paramTemplateProducesBraceRootIdBraceTokens() {
        assertThat(tokenTypes("{#orderNo}")).containsExactly(
                LogTemplateLexer.FO,
                LogTemplateLexer.ROOT,
                LogTemplateLexer.ID,
                LogTemplateLexer.FC,
                LogTemplateLexer.EOF);
        assertThat(tokenTextsWithoutEof("{#orderNo}")).containsExactly("{", "#", "orderNo", "}");
    }

    @Test
    void objectPropertyPathIsASingleIdentifierToken() {
        assertThat(tokenTypes("{#orderInfo.discount.discountAmount}")).containsExactly(
                LogTemplateLexer.FO,
                LogTemplateLexer.ROOT,
                LogTemplateLexer.ID,
                LogTemplateLexer.FC,
                LogTemplateLexer.EOF);
        assertThat(tokenTextsWithoutEof("{#orderInfo.discount.discountAmount}")).containsExactly(
                "{", "#", "orderInfo.discount.discountAmount", "}");
    }

    @Test
    void functionTemplateProducesNestedParamTokens() {
        assertThat(tokenTypes("{searchNo({#orderNo})}")).containsExactly(
                LogTemplateLexer.FO,
                LogTemplateLexer.ID,
                LogTemplateLexer.MO,
                LogTemplateLexer.FO,
                LogTemplateLexer.ROOT,
                LogTemplateLexer.ID,
                LogTemplateLexer.FC,
                LogTemplateLexer.MC,
                LogTemplateLexer.FC,
                LogTemplateLexer.EOF);
        assertThat(tokenTextsWithoutEof("{searchNo({#orderNo})}")).containsExactly(
                "{", "searchNo", "(", "{", "#", "orderNo", "}", ")", "}");
    }

    @Test
    void mixedTextAndParamTemplateProducesStringParamStringTokens() {
        assertThat(tokenTypes("订单号: {#orderNo} 已生成")).containsExactly(
                LogTemplateLexer.STR,
                LogTemplateLexer.FO,
                LogTemplateLexer.ROOT,
                LogTemplateLexer.ID,
                LogTemplateLexer.FC,
                LogTemplateLexer.STR,
                LogTemplateLexer.EOF);
        assertThat(tokenTextsWithoutEof("订单号: {#orderNo} 已生成")).containsExactly(
                "订单号: ", "{", "#", "orderNo", "}", " 已生成");
    }

    @Test
    void multipleSegmentsIncludeFunctionAndObjectPropertyTokens() {
        assertThat(tokenTypes("订单{searchNo({#orderNo})}和{#order.id}")).containsExactly(
                LogTemplateLexer.STR,
                LogTemplateLexer.FO,
                LogTemplateLexer.ID,
                LogTemplateLexer.MO,
                LogTemplateLexer.FO,
                LogTemplateLexer.ROOT,
                LogTemplateLexer.ID,
                LogTemplateLexer.FC,
                LogTemplateLexer.MC,
                LogTemplateLexer.FC,
                LogTemplateLexer.STR,
                LogTemplateLexer.FO,
                LogTemplateLexer.ROOT,
                LogTemplateLexer.ID,
                LogTemplateLexer.FC,
                LogTemplateLexer.EOF);
    }

    @Test
    void whitespaceNewlineIsSkippedBetweenTextSegments() {
        assertThat(tokenTypes("a \n plain text")).containsExactly(
                LogTemplateLexer.STR,
                LogTemplateLexer.STR,
                LogTemplateLexer.EOF);
        assertThat(tokenTextsWithoutEof("a \n plain text")).containsExactly("a ", "plain text");
    }

    @Test
    void whitespaceOnlyInputProducesOnlyEof() {
        assertThat(tokenTypes("\t \r\n")).containsExactly(Token.EOF);
    }

    @Test
    void singleWordPlainTextIsLexedAsIdentifierDueToP0Grammar() {
        // P0 不修改 grammar：单个 ASCII 单词仍被 ID 规则识别；ParseService 会按语法错误 WARN 并回退原文本。
        assertThat(tokenTypes("plain")).containsExactly(LogTemplateLexer.ID, LogTemplateLexer.EOF);
        assertThat(tokenTextsWithoutEof("plain")).containsExactly("plain");
    }

    @Test
    void parenthesesInPlainTextAreTokenizedAsMethodDelimiters() {
        assertThat(tokenTypes("100% 完成 (ok)")).containsExactly(
                LogTemplateLexer.STR,
                LogTemplateLexer.MO,
                LogTemplateLexer.ID,
                LogTemplateLexer.MC,
                LogTemplateLexer.EOF);
        assertThat(tokenTextsWithoutEof("100% 完成 (ok)")).containsExactly("100% 完成 ", "(", "ok", ")");
    }
}
