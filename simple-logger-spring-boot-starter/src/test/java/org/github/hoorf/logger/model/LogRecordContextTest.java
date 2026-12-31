package org.github.hoorf.logger.model;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.EmptyStackException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LogRecordContextTest {

    private static void drainContext() {
        while (true) {
            try {
                LogRecordContext.close();
            } catch (EmptyStackException e) {
                return;
            }
        }
    }

    @BeforeEach
    void setUp() {
        drainContext();
    }

    @AfterEach
    void tearDown() {
        drainContext();
    }

    @Test
    void openCreatesEmptyContext() {
        LogRecordContext.open();

        Map<String, Object> context = LogRecordContext.get();

        assertThat(context).isNotNull().isEmpty();
    }

    @Test
    void putStoresValuesInCurrentContext() {
        LogRecordContext.open();

        LogRecordContext.put("operator", "张三");
        LogRecordContext.put("count", 2);

        assertThat(LogRecordContext.get())
                .containsEntry("operator", "张三")
                .containsEntry("count", 2)
                .hasSize(2);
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

        assertThatThrownBy(LogRecordContext::get).isInstanceOf(EmptyStackException.class);
    }

    @Test
    void getOnEmptyStackThrowsEmptyStackException() {
        assertThatThrownBy(LogRecordContext::get).isInstanceOf(EmptyStackException.class);
    }

    @Test
    void putOnEmptyStackThrowsEmptyStackException() {
        assertThatThrownBy(() -> LogRecordContext.put("key", "value"))
                .isInstanceOf(EmptyStackException.class);
    }

    @Test
    void closeOnEmptyStackThrowsEmptyStackException() {
        assertThatThrownBy(LogRecordContext::close).isInstanceOf(EmptyStackException.class);
    }

    @Test
    void childThreadInheritsCurrentContext() throws InterruptedException {
        LogRecordContext.open();
        LogRecordContext.put("traceId", "abc");

        AtomicReference<Object> childValue = new AtomicReference<>();
        AtomicReference<Throwable> childError = new AtomicReference<>();
        Thread child = new Thread(() -> {
            try {
                childValue.set(LogRecordContext.get().get("traceId"));
            } catch (Throwable t) {
                childError.set(t);
            }
        });

        child.start();
        child.join();

        assertThat(childError.get()).isNull();
        assertThat(childValue.get()).isEqualTo("abc");
        assertThat(LogRecordContext.get()).containsEntry("traceId", "abc");
    }
}
