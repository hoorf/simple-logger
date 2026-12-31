package org.github.hoorf.logger.model;

import org.github.hoorf.logger.annotation.LogRecord;
import org.springframework.util.StringUtils;

/**
 * 一次 {@link org.github.hoorf.logger.annotation.LogRecord} 注解的日志操作描述.
 * 对注解为 null 的情况做了防御,任何查询都不会抛异常.
 */
public class LogRecordOperationSource {

    private final LogRecord annotation;

    public LogRecordOperationSource(LogRecord annotation) {
        this.annotation = annotation;
    }

    public boolean hasBefore() {
        return annotation != null && StringUtils.hasText(annotation.before());
    }
    public boolean hasSuccess() {
        return annotation != null && StringUtils.hasText(annotation.success());
    }
    public boolean hasError() {
        return annotation != null && StringUtils.hasText(annotation.error());
    }

    public String getBefore() {
        return annotation == null ? "" : annotation.before();
    }

    public String getAfterSuccess() {
        return annotation == null ? "" : annotation.success();
    }

    public String getAfterError() {
        return annotation == null ? "" : annotation.error();
    }


}
