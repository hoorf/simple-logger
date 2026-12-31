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
}
