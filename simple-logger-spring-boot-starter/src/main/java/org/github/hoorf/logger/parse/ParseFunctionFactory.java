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
 *     <li>内部 Map 在构造时即初始化为空,null/空列表/全部函数名为空都得到空 Map,查询不 NPE;</li>
 *     <li>functionName 为空白(null/空串)的函数实现跳过并记录 DEBUG;</li>
 *     <li>函数名重复时以后注册的为准(与 Bean 注入顺序一致,行为确定)并记录 WARN;</li>
 *     <li>构造完成后 Map 只读,线程安全;{@link IParseFunction} 实现自身需保证线程安全.</li>
 * </ul>
 */
@Slf4j
public class ParseFunctionFactory {

    private final Map<String, IParseFunction> allFunctionMap = new HashMap<>();

    public ParseFunctionFactory(List<IParseFunction> parseFunctions) {
        if (CollectionUtils.isEmpty(parseFunctions)) {
            return;
        }
        for (IParseFunction function : parseFunctions) {
            if (function == null) {
                continue;
            }
            String name = function.functionName();
            if (!StringUtils.hasText(name)) {
                log.debug("Skip IParseFunction with blank functionName: {}", function.getClass().getName());
                continue;
            }
            if (allFunctionMap.containsKey(name)) {
                log.warn("Duplicate IParseFunction name [{}], later bean overrides earlier", name);
            }
            allFunctionMap.put(name, function);
        }
    }

    /**
     * 查询函数;未注册返回 null,不抛异常.
     */
    public IParseFunction getFunction(String functionName) {
        return allFunctionMap.get(functionName);
    }

    public boolean isBeforeFunction(String functionName) {
        IParseFunction function = allFunctionMap.get(functionName);
        return function != null && function.executeBefore();
    }
}
