package org.github.hoorf.logger.model;

import org.github.hoorf.logger.annotation.LogRecord;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * 一次 {@link LogRecord} 注解的日志操作描述.
 * 对空白模板跳过记录;注解为 null 视为编程错误,构造时断言.
 */
public class LogRecordOperationSource {

    private final LogRecord annotation;

    public LogRecordOperationSource(LogRecord annotation) {
        Assert.notNull(annotation, "LogRecord annotation must not be null");
        this.annotation = annotation;
    }

    public boolean hasAny() {
        return hasBefore() || hasSuccess() || hasError();
    }

    public boolean hasBefore() {
        return StringUtils.hasText(annotation.before());
    }
    public boolean hasSuccess() {
        return StringUtils.hasText(annotation.success());
    }
    public boolean hasError() {
        return StringUtils.hasText(annotation.error());
    }

    public String getBefore() {
        return annotation.before();
    }

    public String getAfterSuccess() {
        return annotation.success();
    }

    public String getAfterError() {
        return annotation.error();
    }
}
