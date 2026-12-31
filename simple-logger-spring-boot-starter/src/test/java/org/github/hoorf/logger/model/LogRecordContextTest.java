package org.github.hoorf.logger.model;

import org.github.hoorf.logger.testsupport.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LogRecordContextTest {

    private LogCapture capture;

    private static void drainContext() {
        // close() 在空栈/重复调用时安全且会清理 ThreadLocal，多次调用可清掉残留帧
        for (int i = 0; i < 16; i++) {
            LogRecordContext.close();
        }
    }

    @BeforeEach
    void setUp() {
        drainContext();
        capture = new LogCapture(LogRecordContext.class);
    }

    @AfterEach
    void tearDown() {
        capture.close();
        drainContext();
    }

    @Test
    void emptyStackGetReturnsImmutableEmptyMap() {
        Map<String, Object> context = LogRecordContext.get();

        assertThat(context).isNotNull().isEmpty();
        assertThatThrownBy(() -> context.put("x", "y")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void emptyStackPutLogsWarnAndIsIgnored() {
        assertThatCode(() -> LogRecordContext.put("key", "value")).doesNotThrowAnyException();

        assertThat(LogRecordContext.get()).isEmpty();
        assertThat(capture.warnMessages())
                .anyMatch(message -> message.contains("LogRecordContext.put ignored")
                        && message.contains("key=[key]"));
        assertThat(capture.errorMessages()).isEmpty();
    }

    @Test
    void emptyStackCloseIsSafeAndRepeatable() {
        assertThatCode(LogRecordContext::close).doesNotThrowAnyException();
        assertThatCode(LogRecordContext::close).doesNotThrowAnyException();
        assertThat(LogRecordContext.get()).isEmpty();

        // 空栈操作后仍可正常开启/关闭
        LogRecordContext.open();
        LogRecordContext.put("k", "v");
        LogRecordContext.close();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void openCreatesEmptyContextAndPutStoresValues() {
        LogRecordContext.open();

        assertThat(LogRecordContext.get()).isNotNull().isEmpty();

        LogRecordContext.put("operator", "张三");
        LogRecordContext.put("count", 2);

        assertThat(LogRecordContext.get())
                .containsEntry("operator", "张三")
                .containsEntry("count", 2)
                .hasSize(2);

        LogRecordContext.close();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void nestedOpenUsesIndependentMapAndCloseRestoresOuterContext() {
        LogRecordContext.open();
        LogRecordContext.put("operator", "外层");
        Map<String, Object> outerContext = LogRecordContext.get();

        LogRecordContext.open();
        Map<String, Object> innerContext = LogRecordContext.get();

        assertThat(innerContext).isNotSameAs(outerContext).isEmpty();
        LogRecordContext.put("operator", "内层");
        LogRecordContext.put("innerOnly", "v");
        assertThat(LogRecordContext.get())
                .containsEntry("operator", "内层")
                .containsEntry("innerOnly", "v");

        LogRecordContext.close();

        assertThat(LogRecordContext.get()).isSameAs(outerContext);
        assertThat(LogRecordContext.get())
                .containsEntry("operator", "外层")
                .doesNotContainKey("innerOnly");

        LogRecordContext.close();

        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void innerContextCannotSeeOuterKeysAndOuterCannotSeeInnerKeys() {
        LogRecordContext.open();
        LogRecordContext.put("a", "1");

        LogRecordContext.open();
        assertThat(LogRecordContext.get()).doesNotContainKey("a");
        LogRecordContext.put("b", "2");
        assertThat(LogRecordContext.get()).containsOnlyKeys("b");

        LogRecordContext.close();
        assertThat(LogRecordContext.get()).containsOnlyKeys("a");
        assertThat(LogRecordContext.get()).doesNotContainKey("b");

        LogRecordContext.close();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void unbalancedExtraCloseIsSafeAndCleansThreadLocalState() {
        LogRecordContext.open();
        LogRecordContext.put("k", "v");
        LogRecordContext.close();

        assertThatCode(LogRecordContext::close).doesNotThrowAnyException();
        assertThat(LogRecordContext.get()).isEmpty();

        // 上一次的帧数据不会残留到新帧
        LogRecordContext.open();
        assertThat(LogRecordContext.get()).isEmpty();
        LogRecordContext.close();
    }

    @Test
    void childThreadDoesNotInheritOrPolluteParentContext() throws InterruptedException {
        LogRecordContext.open();
        LogRecordContext.put("a", "1");

        AtomicReference<Map<String, Object>> childView = new AtomicReference<>();
        AtomicReference<Throwable> childError = new AtomicReference<>();
        Thread child = new Thread(() -> {
            try {
                childView.set(LogRecordContext.get());
                LogRecordContext.put("b", "2");
            } catch (Throwable t) {
                childError.set(t);
            }
        });

        child.start();
        child.join();

        assertThat(childError.get()).isNull();
        assertThat(childView.get()).isEmpty();
        assertThat(LogRecordContext.get()).containsOnlyKeys("a");

        LogRecordContext.close();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void childThreadOpenCloseDoesNotAffectParentStack() throws InterruptedException {
        LogRecordContext.open();
        LogRecordContext.put("a", "1");

        AtomicReference<Throwable> childError = new AtomicReference<>();
        Thread child = new Thread(() -> {
            try {
                LogRecordContext.open();
                LogRecordContext.put("b", "2");
                LogRecordContext.close();
                LogRecordContext.close();
            } catch (Throwable t) {
                childError.set(t);
            }
        });

        child.start();
        child.join();

        assertThat(childError.get()).isNull();
        assertThat(LogRecordContext.get()).containsOnlyKeys("a");

        LogRecordContext.close();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void childThreadCloseDoesNotPopParentFrame() throws InterruptedException {
        LogRecordContext.open();
        LogRecordContext.put("a", "1");

        Thread child = new Thread(LogRecordContext::close);
        child.start();
        child.join();

        assertThat(LogRecordContext.get()).containsEntry("a", "1");
        LogRecordContext.close();
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void threadPoolReuseLeavesNoResidualContext() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> first = pool.submit(() -> {
                LogRecordContext.open();
                LogRecordContext.put("k", "v");
                String value = String.valueOf(LogRecordContext.get().get("k"));
                LogRecordContext.close();
                return value;
            });
            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("v");

            Future<Map<String, Object>> second = pool.submit(LogRecordContext::get);
            assertThat(second.get(5, TimeUnit.SECONDS)).isEmpty();
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }
}
