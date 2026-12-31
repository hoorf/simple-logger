package org.github.hoorf.logger.parse;

import lombok.extern.slf4j.Slf4j;
import org.antlr.v4.runtime.BailErrorStrategy;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.misc.ParseCancellationException;
import org.antlr.v4.runtime.tree.ErrorNode;
import org.antlr.v4.runtime.tree.ParseTree;
import org.github.hoorf.logger.antlr.LogTemplateBaseVisitor;
import org.github.hoorf.logger.antlr.LogTemplateLexer;
import org.github.hoorf.logger.antlr.LogTemplateParser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 模板解析服务.
 * <p>
 * 行为约定(异常一律 WARN + 返回整条原始模板,不向外抛、不挂死、不静默截断):
 * <ul>
 *     <li>模板为 null/空白时原样返回,不解析、不告警;</li>
 *     <li>模板语法错误、尾随无法解析内容(EOF 校验失败)、SpEL 求值失败、函数未注册、
 *     函数执行异常、函数返回 null → WARN(含模板与原因) + 返回原始模板;</li>
 *     <li>纯文本中的字面量 {@code # ( ) } }、单英文单词、函数实参内空白属于 P0 已知语法限制,
 *     按上述规则回退原模板并告警(语法 v2 放 P1);</li>
 *     <li>SpEL 未定义变量不告警,按 SpEL 语义渲染为文本 {@code null};</li>
 *     <li>不缓存渲染结果(结果依赖 EvaluationContext,按模板缓存必然串值).</li>
 * </ul>
 */
@Service
@Slf4j
public class ParseService {

    private static final ExpressionParser SPEL_PARSER = new SpelExpressionParser();

    private final ParseFunctionFactory functionFactory;

    public ParseService() {
        this(null);
    }

    @Autowired
    public ParseService(ParseFunctionFactory functionFactory) {
        this.functionFactory = functionFactory;
    }

    public String getExpression(String template, EvaluationContext evaluationContext) {
        if (!StringUtils.hasText(template)) {
            return template;
        }
        try {
            String result = getExpression0(template, evaluationContext);
            return result == null ? template : result;
        } catch (TemplateParseException e) {
            log.warn("LogRecord template fallback, template=[{}], reason={}", template, e.getMessage());
            return template;
        } catch (Exception e) {
            log.warn("LogRecord template fallback, template=[{}], reason=unexpected error: {}",
                    template, e.toString());
            return template;
        }
    }

    private String getExpression0(String template, EvaluationContext evaluationContext) {
        LogTemplateLexer lexer = new LogTemplateLexer(CharStreams.fromString(template));
        lexer.removeErrorListeners();
        CollectingErrorListener errors = new CollectingErrorListener();
        lexer.addErrorListener(errors);

        CommonTokenStream tokens = new CommonTokenStream(lexer);
        LogTemplateParser parser = new LogTemplateParser(tokens);
        parser.removeErrorListeners();
        parser.addErrorListener(errors);
        // BailErrorStrategy:首个语法错误立即失败,避免默认错误恢复对部分畸形模板的死循环
        parser.setErrorHandler(new BailErrorStrategy());

        LogTemplateParser.ContentContext content;
        try {
            content = parser.content();
        } catch (ParseCancellationException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new TemplateParseException("syntax error: " + cause.getClass().getSimpleName()
                    + (cause.getMessage() != null ? " " + cause.getMessage() : ""), e);
        }
        if (!errors.isEmpty()) {
            throw new TemplateParseException("syntax error: " + errors.first());
        }
        if (parser.getNumberOfSyntaxErrors() > 0) {
            throw new TemplateParseException("syntax error: " + parser.getNumberOfSyntaxErrors() + " error(s)");
        }
        // EOF 校验:尾随无法解析的内容不再被静默截断,统一回退原模板
        if (tokens.LA(1) != Token.EOF) {
            throw new TemplateParseException("unexpected trailing token: [" + tokens.LT(1).getText() + "]");
        }
        return render(content, evaluationContext, template);
    }

    private String render(LogTemplateParser.ContentContext content, EvaluationContext evaluationContext,
                          String template) {
        LogTemplateBaseVisitor<String> visitor = new LogTemplateBaseVisitor<String>() {
            @Override
            public String visitContent(LogTemplateParser.ContentContext ctx) {
                StringBuilder sb = new StringBuilder();
                for (LogTemplateParser.TemplateContext templateContext : ctx.template()) {
                    for (ParseTree child : templateContext.children) {
                        if (child instanceof ErrorNode) {
                            throw new TemplateParseException("syntax error node: " + child.getText());
                        } else if (child instanceof LogTemplateParser.MethodContext) {
                            sb.append(visitMethod((LogTemplateParser.MethodContext) child));
                        } else if (child instanceof LogTemplateParser.ParamContext) {
                            sb.append(visitParam((LogTemplateParser.ParamContext) child));
                        } else {
                            sb.append(child.getText());
                        }
                    }
                }
                return sb.toString();
            }

            @Override
            public String visitMethod(LogTemplateParser.MethodContext ctx) {
                if (ctx.methodName() == null || ctx.param() == null) {
                    throw new TemplateParseException("syntax error: incomplete function call");
                }
                String functionName = ctx.methodName().getText();
                // 函数查找先于参数求值:未注册函数直接报"未注册",不先做无意义的 SpEL
                IParseFunction function = (functionFactory == null) ? null : functionFactory.getFunction(functionName);
                if (function == null) {
                    throw new TemplateParseException("function [" + functionName + "] is not registered");
                }
                String param = visitParam(ctx.param());
                String result;
                try {
                    result = function.apply(param);
                } catch (Exception e) {
                    throw new TemplateParseException("function [" + functionName + "] failed: " + e, e);
                }
                if (result == null) {
                    throw new TemplateParseException("function [" + functionName + "] returned null");
                }
                return result;
            }

            @Override
            public String visitParam(LogTemplateParser.ParamContext ctx) {
                String text = ctx.paramName().getText();
                try {
                    // 按原始类型求值再转字符串:支持 {#result} 等 POJO 变量按 toString 渲染,
                    // 未定义变量返回 null → 渲染文本 "null"
                    Object value = SPEL_PARSER.parseExpression(text).getValue(evaluationContext);
                    return value == null ? "null" : value.toString();
                } catch (Exception e) {
                    throw new TemplateParseException("SpEL [" + text + "] failed: " + e.getMessage(), e);
                }
            }
        };
        return visitor.visit(content);
    }

    /**
     * 模板层失败(语法错误、EOF 校验失败、SpEL 失败、函数未注册/失败/返回 null)的统一内部异常,
     * 由 {@link #getExpression} 统一转为 WARN + 返回原始模板.
     */
    private static class TemplateParseException extends RuntimeException {
        private TemplateParseException(String message) {
            super(message);
        }

        private TemplateParseException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * 收集 ANTLR 词法/语法错误,替代默认监听,避免错误信息打到 stderr.
     */
    private static class CollectingErrorListener extends BaseErrorListener {
        private final List<String> messages = new ArrayList<>();

        @Override
        public void syntaxError(Recognizer<?, ?> recognizer, Object offendingSymbol, int line,
                                int charPositionInLine, String msg, RecognitionException e) {
            messages.add(String.format("line %d:%d %s", line, charPositionInLine, msg));
        }

        boolean isEmpty() {
            return messages.isEmpty();
        }

        String first() {
            return messages.get(0);
        }
    }
}
