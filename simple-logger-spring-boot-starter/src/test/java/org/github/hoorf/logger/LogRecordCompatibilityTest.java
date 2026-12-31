package org.github.hoorf.logger;

import org.github.hoorf.logger.annotation.LogRecord;
import org.github.hoorf.logger.model.MethodExecuteResult;
import org.junit.jupiter.api.Test;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R2-14 / R5-06：注解契约与兼容性断言。
 */
class LogRecordCompatibilityTest {

    @Test
    void logRecordAnnotationKeepsAttributeNamesTypesAndDefaults() throws Exception {
        assertThat(LogRecord.class.getMethod("before").getReturnType()).isEqualTo(String.class);
        assertThat(LogRecord.class.getMethod("before").getDefaultValue()).isEqualTo("");
        assertThat(LogRecord.class.getMethod("success").getReturnType()).isEqualTo(String.class);
        assertThat(LogRecord.class.getMethod("success").getDefaultValue()).isEqualTo("");
        assertThat(LogRecord.class.getMethod("error").getReturnType()).isEqualTo(String.class);
        assertThat(LogRecord.class.getMethod("error").getDefaultValue()).isEqualTo("");
    }

    @Test
    void logRecordAnnotationKeepsMethodTargetAndRuntimeRetention() {
        Target target = LogRecord.class.getAnnotation(Target.class);
        Retention retention = LogRecord.class.getAnnotation(Retention.class);

        assertThat(target).isNotNull();
        assertThat(target.value()).containsExactly(ElementType.METHOD);
        assertThat(retention).isNotNull();
        assertThat(retention.value()).isEqualTo(RetentionPolicy.RUNTIME);
    }

    @Test
    void methodExecuteResultClassIsRetainedButDeprecated() {
        assertThat(MethodExecuteResult.class.isAnnotationPresent(Deprecated.class)).isTrue();
        assertThat(MethodExecuteResult.class.getConstructors()).isNotEmpty();
    }
}
