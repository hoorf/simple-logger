package org.github.hoorf.logger.parse;

import lombok.extern.slf4j.Slf4j;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.tree.ParseTree;
import org.github.hoorf.logger.antlr.LogTemplateBaseVisitor;
import org.github.hoorf.logger.antlr.LogTemplateLexer;
import org.github.hoorf.logger.antlr.LogTemplateParser;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;

/**
 * 模板解析服务.
 * <p>
 * 行为约定:
 * <ul>
 *     <li>模板为 null 或空串时原样返回,不抛异常;</li>
 *     <li>模板语法错误、SpEL 求值异常、函数执行异常时不向外抛出,记录告警并返回原始模板;</li>
 *     <li>函数未注册时,函数占位文本按普通参数变量求值(即返回其参数表达式的值),
 *     与历史行为一致;这样模板作者在函数名拼错时仍能得到接近期望的输出,而不是整段模板失效.</li>
 * </ul>
 */
@Slf4j
public class ParseService {

    private final ParseFunctionFactory functionFactory;

    private ExpressionParser spelExpressionParser = new SpelExpressionParser();

    public ParseService(ParseFunctionFactory functionFactory) {
        this.functionFactory = functionFactory;
    }

    public String getExpression(String template, EvaluationContext evaluationContext) {
        if (template == null || template.isEmpty()) {
            return template;
        }
        try {
            return getExpression0(template, evaluationContext);
        } catch (Exception e) {
            log.warn("template parse error for [{}], return original template", template, e);
        }
        return template;
    }

    private String getExpression0(String template, EvaluationContext evaluationContext) {
        LogTemplateLexer lexer = new LogTemplateLexer(CharStreams.fromString(template));
        CommonTokenStream tokens = new CommonTokenStream(lexer);
        LogTemplateParser parser = new LogTemplateParser(tokens);
        LogTemplateParser.ContentContext content = parser.content();
        if (parser.getNumberOfSyntaxErrors() > 0) {
            log.warn("there are some syntax problem in temple [{}] ,please check", template);
            return template;
        }
        LogTemplateBaseVisitor<String> visitor = new LogTemplateBaseVisitor<String>() {
            @Override
            public String visitContent(LogTemplateParser.ContentContext ctx) {
                StringBuilder stringBuilder = new StringBuilder();
                for (LogTemplateParser.TemplateContext templateContext : ctx.template()) {
                    for (ParseTree child : templateContext.children) {
                        if (child instanceof LogTemplateParser.MethodContext) {
                            stringBuilder.append(visitMethod((LogTemplateParser.MethodContext) child));
                        } else if (child instanceof LogTemplateParser.ParamContext) {
                            String param = visitParam((LogTemplateParser.ParamContext) child);
                            // 求值结果为 null(变量未设置、方法返回 null 等)时以字面 null 输出,不抛异常
                            stringBuilder.append(param == null ? "null" : param);
                        } else {
                            stringBuilder.append(child.getText());
                        }
                    }
                }
                return stringBuilder.toString();
            }

            @Override
            public String visitMethod(LogTemplateParser.MethodContext ctx) {
                if (ctx.param() == null || ctx.methodName() == null) {
                    return "";
                }
                String param = visitParam(ctx.param());
                String methodName = ctx.methodName().getText();
                IParseFunction function = functionFactory.getFunction(methodName);
                if (function != null) {
                    return function.apply(param);
                } else {
                    // 未注册的函数:退化为普通参数求值,保持原有行为
                    return param;
                }
            }

            @Override
            public String visitParam(LogTemplateParser.ParamContext ctx) {
                String text = ctx.paramName().getText();
                // 按原始类型求值再转字符串,避免 #result 等对象变量因缺少转换器而报错
                Object value = spelExpressionParser.parseExpression(text).getValue(evaluationContext);
                return value == null ? "null" : value.toString();
            }
        };
        return visitor.visit(content);
    }
}
