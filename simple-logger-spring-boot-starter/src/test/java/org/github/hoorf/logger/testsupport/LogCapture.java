package org.github.hoorf.logger.testsupport;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 测试用 Logback 日志捕获工具：挂载专属 ListAppender 到指定 logger，关闭时 detach 并恢复原日志级别。
 */
public final class LogCapture implements AutoCloseable {

    private final Logger logger;
    private final Level previousLevel;
    private final ListAppender<ILoggingEvent> appender;

    public LogCapture(Class<?> loggerClass) {
        this.logger = (Logger) LoggerFactory.getLogger(loggerClass);
        this.previousLevel = logger.getLevel();
        this.logger.setLevel(Level.INFO);
        this.appender = new ListAppender<>();
        this.appender.start();
        this.logger.addAppender(appender);
    }

    public List<ILoggingEvent> events() {
        return new ArrayList<>(appender.list);
    }

    public List<ILoggingEvent> events(Level level) {
        return appender.list.stream()
                .filter(event -> event.getLevel().equals(level))
                .collect(Collectors.toList());
    }

    public List<String> messages() {
        return appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.toList());
    }

    public List<String> messages(Level level) {
        return events(level).stream()
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.toList());
    }

    public List<String> infoMessages() {
        return messages(Level.INFO);
    }

    public List<String> warnMessages() {
        return messages(Level.WARN);
    }

    public List<String> errorMessages() {
        return messages(Level.ERROR);
    }

    public void clear() {
        appender.list.clear();
    }

    @Override
    public void close() {
        logger.detachAppender(appender);
        appender.stop();
        logger.setLevel(previousLevel);
    }
}
