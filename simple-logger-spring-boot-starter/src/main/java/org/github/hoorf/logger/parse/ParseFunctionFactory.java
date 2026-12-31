package org.github.hoorf.logger.parse;

import lombok.extern.slf4j.Slf4j;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 解析函数注册中心.
 * <p>
 * 行为约定:
 * <ul>
 *     <li>没有任何 {@link IParseFunction} Bean 时正常工作:{@link #getFunction(String)} 返回 null,
 *     {@link #isBeforeFunction(String)} 返回 false,不抛异常;</li>
 *     <li>functionName 为空(null/空串)的函数实现会被忽略并记录告警;</li>
 *     <li>函数名重复时以后注册的为准(与 Bean 注入顺序一致,行为确定),并记录告警.</li>
 * </ul>
 */
@Slf4j
public class ParseFunctionFactory {

    private final Map<String, IParseFunction> allFunctionMap;

    public ParseFunctionFactory(List<IParseFunction> parseFunctions) {
        Map<String, IParseFunction> map = new HashMap<>();
        if (!CollectionUtils.isEmpty(parseFunctions)) {
            for (IParseFunction parseFunction : parseFunctions) {
                if (parseFunction == null) {
                    continue;
                }
                String functionName = parseFunction.functionName();
                if (StringUtils.isEmpty(functionName)) {
                    log.warn("skip IParseFunction [{}] with empty functionName", parseFunction.getClass().getName());
                    continue;
                }
                if (map.put(functionName, parseFunction) != null) {
                    log.warn("duplicate IParseFunction functionName [{}], the last registered one wins", functionName);
                }
            }
        }
        this.allFunctionMap = map;
    }

    public IParseFunction getFunction(String functionName) {
        if (StringUtils.isEmpty(functionName)) {
            return null;
        }
        return allFunctionMap.get(functionName);
    }

    public boolean isBeforeFunction(String functionName) {
        IParseFunction function = getFunction(functionName);
        return function != null && function.executeBefore();
    }
}
