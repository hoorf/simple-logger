package org.github.hoorf.logger.model;

import org.github.hoorf.logger.annotation.LogRecord;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;

class LogRecordOperationSourceTest {

    static class Sample {
        @LogRecord(before = "before-text", success = "success-text", error = "error-text")
        public void all() {
        }

        @LogRecord
        public void none() {
        }

        @LogRecord(before = "   ", success = "\t", error = " \n ")
        public void whitespaceOnly() {
        }
    }

    private LogRecordOperationSource sourceOf(String methodName) throws Exception {
        Method method = Sample.class.getMethod(methodName);
        return new LogRecordOperationSource(method.getAnnotation(LogRecord.class));
    }

    @Test
    void reportsAllConfiguredTemplates() throws Exception {
        LogRecordOperationSource source = sourceOf("all");

        assertThat(source.hasBefore()).isTrue();
        assertThat(source.hasSuccess()).isTrue();
        assertThat(source.hasError()).isTrue();
        assertThat(source.getBefore()).isEqualTo("before-text");
        assertThat(source.getAfterSuccess()).isEqualTo("success-text");
        assertThat(source.getAfterError()).isEqualTo("error-text");
    }

    @Test
    void reportsAbsentTemplatesForEmptyAnnotation() throws Exception {
        LogRecordOperationSource source = sourceOf("none");

        assertThat(source.hasBefore()).isFalse();
        assertThat(source.hasSuccess()).isFalse();
        assertThat(source.hasError()).isFalse();
    }

    @Test
    void treatsWhitespaceOnlyTemplatesAsAbsentButKeepsRawValues() throws Exception {
        LogRecordOperationSource source = sourceOf("whitespaceOnly");

        assertThat(source.hasBefore()).isFalse();
        assertThat(source.hasSuccess()).isFalse();
        assertThat(source.hasError()).isFalse();
        assertThat(source.getBefore()).isEqualTo("   ");
        assertThat(source.getAfterSuccess()).isEqualTo("\t");
        assertThat(source.getAfterError()).isEqualTo(" \n ");
    }
}
