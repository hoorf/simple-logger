package org.github.hoorf.logger.aop;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 JDK 动态代理(proxy-target-class=false)下注解解析:
 * 注解在实现类方法上、注解只在接口方法上两种情况都要生效.
 */
@SpringBootTest(properties = "spring.aop.proxy-target-class=false")
class LogRecordAspectJdkProxySmokeTest {

    @Autowired
    private SmokeJdkApi smokeJdkService;

    @Autowired
    private SmokeIfaceOnlyApi smokeIfaceOnlyService;

    private ListAppender<ILoggingEvent> listAppender;

    @BeforeEach
    void attachAppender() {
        Logger logger = (Logger) LoggerFactory.getLogger(org.github.hoorf.logger.aop.LogRecordAspect.class);
        listAppender = new ListAppender<>();
        listAppender.start();
        logger.addAppender(listAppender);
    }

    @AfterEach
    void detachAppender() {
        Logger logger = (Logger) LoggerFactory.getLogger(org.github.hoorf.logger.aop.LogRecordAspect.class);
        logger.detachAppender(listAppender);
        listAppender.stop();
    }

    private List<String> logMessages() {
        return listAppender.list.stream()
                .filter(e -> e.getLevel() == Level.INFO)
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.toList());
    }

    @Test
    void annotationOnImplementationMethodWorksUnderJdkProxy() {
        String result = smokeJdkService.echo("hello");
        assertThat(result).isEqualTo("echo-hello");
        assertThat(logMessages()).contains("jdk:echo-hello,in:hello");
    }

    @Test
    void annotationOnInterfaceMethodWorksUnderJdkProxy() {
        String result = smokeIfaceOnlyService.echo("world");
        assertThat(result).isEqualTo("echo2-world");
        assertThat(logMessages()).contains("iface:echo2-world,in:world");
    }
}
