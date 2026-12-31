package org.github.hoorf.logger.model;

import lombok.extern.slf4j.Slf4j;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * 日志上下文:基于普通 {@link ThreadLocal} 的 Map 栈(不跨线程继承,修复子线程共享同一 Stack 引用的缺陷).
 * <p>
 * 使用约定:
 * <ul>
 *     <li>{@link #open()}/{@link #close()} 必须成对调用(切面在 finally 中调用),支持嵌套;</li>
 *     <li>空栈 {@link #get()} 返回不可变空 Map(直接 put 会抛 UnsupportedOperationException,应使用 {@link #put(String, Object)});</li>
 *     <li>空栈 {@link #put(String, Object)} 记录 WARN 后忽略,不抛异常;</li>
 *     <li>空栈/重复 {@link #close()} 记录 DEBUG 后安全返回;栈清空时执行 ThreadLocal.remove(),避免线程池线程残留;</li>
 *     <li>嵌套调用时内层 put 只作用于内层栈顶,close 后外层上下文自动恢复,互不污染.</li>
 * </ul>
 * put 存入的值可在当前切面模板中作为 {@code #变量名} 使用.
 */
@Slf4j
public final class LogRecordContext {

    private static final ThreadLocal<Deque<Map<String, Object>>> CONTEXT =
            ThreadLocal.withInitial(ArrayDeque::new);

    private LogRecordContext() {
    }

    /**
     * 获取当前栈顶上下文;空栈时返回只读空 Map.
     */
    public static Map<String, Object> get() {
        Deque<Map<String, Object>> stack = CONTEXT.get();
        return stack.isEmpty() ? Collections.emptyMap() : stack.peek();
    }

    /**
     * 存入上下文变量;空栈时记录 WARN 并忽略,不抛异常.
     */
    public static void put(String key, Object value) {
        Deque<Map<String, Object>> stack = CONTEXT.get();
        if (stack.isEmpty()) {
            log.warn("LogRecordContext.put ignored: no active LogRecord context, key=[{}]", key);
            return;
        }
        stack.peek().put(key, value);
    }

    /**
     * 压入一层新的上下文.
     */
    public static void open() {
        CONTEXT.get().push(new HashMap<>());
    }

    /**
     * 弹出当前层上下文;空栈/重复 close 记录 DEBUG 后安全返回;栈清空后清理线程变量,防止线程池残留.
     */
    public static void close() {
        Deque<Map<String, Object>> stack = CONTEXT.get();
        if (stack.isEmpty()) {
            log.debug("LogRecordContext.close ignored: context stack is empty");
            CONTEXT.remove();
            return;
        }
        stack.pop();
        if (stack.isEmpty()) {
            CONTEXT.remove();
        }
    }
}
