package org.github.hoorf.logger.model;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Stack;

/**
 * 日志上下文:基于 InheritableThreadLocal 的 Map 栈.
 * <p>
 * 使用约定:
 * <ul>
 *     <li>{@link #open()}/{@link #close()} 必须成对调用(切面在 finally 中调用),支持嵌套;</li>
 *     <li>空栈时 {@link #get()} 返回不可写空 Map,{@link #put(String, Object)}/{@link #close()} 为安全 no-op,不抛异常;</li>
 *     <li>嵌套调用时内层 put 只作用于内层栈顶,close 后外层上下文自动恢复,互不污染;</li>
 *     <li>栈清空后自动移除线程变量,避免线程池复用时残留数据.</li>
 * </ul>
 * put 存入的值可在当前切面模板中作为 {@code #变量名} 使用.
 */
public class LogRecordContext {

    private static ThreadLocal<Stack<Map<String, Object>>> contextLocal = new InheritableThreadLocal<Stack<Map<String, Object>>>() {
        @Override
        protected Stack<Map<String, Object>> initialValue() {
            return new Stack<>();
        }
    };

    /**
     * 获取当前栈顶上下文;空栈时返回只读空 Map.
     */
    public static Map<String, Object> get() {
        Stack<Map<String, Object>> stack = contextLocal.get();
        if (stack.isEmpty()) {
            return Collections.emptyMap();
        }
        return stack.peek();
    }

    /**
     * 存入上下文变量;空栈时静默忽略,不抛异常.
     */
    public static void put(String key, Object obj) {
        Stack<Map<String, Object>> stack = contextLocal.get();
        if (!stack.isEmpty()) {
            stack.peek().put(key, obj);
        }
    }

    /**
     * 压入一层新的上下文.
     */
    public static void open() {
        contextLocal.get().push(new HashMap<>());
    }

    /**
     * 弹出当前层上下文;空栈时为安全 no-op;栈清空后清理线程变量,防止残留.
     */
    public static void close() {
        Stack<Map<String, Object>> stack = contextLocal.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
        if (stack.isEmpty()) {
            contextLocal.remove();
        }
    }
}
