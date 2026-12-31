package org.github.hoorf.logger.model;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

public class LogRecordContextTest {

    @Test
    public void emptyStackOperationsAreSafe() {
        assertThat(LogRecordContext.get()).isEmpty();
        assertThatCode(() -> LogRecordContext.put("key", "value")).doesNotThrowAnyException();
        assertThatCode(LogRecordContext::close).doesNotThrowAnyException();
        assertThat(LogRecordContext.get()).isEmpty();
        // 空栈 put 不应写入任何数据
        LogRecordContext.open();
        LogRecordContext.close();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    public void openPutGetCloseAreBalanced() {
        LogRecordContext.open();
        LogRecordContext.put("orderNo", "o1");
        Map<String, Object> context = LogRecordContext.get();
        assertThat(context).containsEntry("orderNo", "o1");
        LogRecordContext.close();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    public void nestedContextsAreIsolated() {
        LogRecordContext.open();
        LogRecordContext.put("operator", "outer");
        LogRecordContext.put("outerOnly", "outer");

        LogRecordContext.open();
        LogRecordContext.put("innerOnly", "inner");
        // 内层看不到外层的变量
        assertThat(LogRecordContext.get()).containsOnlyKeys("innerOnly");

        LogRecordContext.close();
        // 内层 close 后外层恢复,且不受内层数据污染
        assertThat(LogRecordContext.get()).containsOnlyKeys("operator", "outerOnly");
        assertThat(LogRecordContext.get()).containsEntry("operator", "outer");

        LogRecordContext.close();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    public void closeWithUnbalancedExtraCallIsSafe() {
        LogRecordContext.open();
        LogRecordContext.close();
        // 多余的 close 不抛异常,并清理线程变量
        assertThatCode(LogRecordContext::close).doesNotThrowAnyException();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    public void variablesWrittenInOuterScopeAreVisibleBeforeProceed() {
        LogRecordContext.open();
        LogRecordContext.put("operator", "outer");
        // 同层 get 立即可见(现有语义:put 的值可在当前切面模板中使用)
        assertThat(LogRecordContext.get()).containsEntry("operator", "outer");
        LogRecordContext.close();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    public void childThreadDoesNotSeeOrPolluteParentContext() throws Exception {
        LogRecordContext.open();
        LogRecordContext.put("a", "1");

        final java.util.concurrent.atomic.AtomicReference<Map<String, Object>> childView = new java.util.concurrent.atomic.AtomicReference<>();
        Thread child = new Thread(() -> {
            // 子线程不继承父上下文:看到空 Map,put 被忽略
            childView.set(LogRecordContext.get());
            LogRecordContext.put("b", "2");
        });
        child.start();
        child.join();

        assertThat(childView.get()).isEmpty();
        // 子线程的 put 不污染父线程
        assertThat(LogRecordContext.get()).containsOnlyKeys("a");
        LogRecordContext.close();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    public void childThreadOpenCloseDoesNotAffectParentStack() throws Exception {
        LogRecordContext.open();
        LogRecordContext.put("a", "1");

        Thread child = new Thread(() -> {
            LogRecordContext.open();
            LogRecordContext.put("b", "2");
            LogRecordContext.close();
            LogRecordContext.close(); // 子线程多 close 也安全
        });
        child.start();
        child.join();

        // 子线程 open/close 不影响父线程栈
        assertThat(LogRecordContext.get()).containsOnlyKeys("a");
        LogRecordContext.close();
        assertThat(LogRecordContext.get()).isEmpty();
        // 多余的 close 依然安全
        assertThatCode(LogRecordContext::close).doesNotThrowAnyException();
        assertThat(LogRecordContext.get()).isEmpty();
    }
}
