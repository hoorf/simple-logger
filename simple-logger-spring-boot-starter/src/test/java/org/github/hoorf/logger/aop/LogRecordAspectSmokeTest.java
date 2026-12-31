package org.github.hoorf.logger.aop;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.github.hoorf.logger.model.LogRecordContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class LogRecordAspectSmokeTest {

    @Autowired
    private SmokeMainService smokeMainService;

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
    void successTemplateSeesReturnValueAndParameters() {
        OrderLike result = smokeMainService.ok(new OrderLike("o1", "d1"));

        assertThat(result.getId()).isEqualTo("o1");
        List<String> messages = logMessages();
        assertThat(messages).contains("before:o1");
        assertThat(messages).anyMatch(m -> m.equals("ok:o1,res:" + result));
        // 调用结束后上下文栈应清空,不残留
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void voidMethodReturnsNullResultWithoutException() {
        smokeMainService.voidMethod("name");
        List<String> messages = logMessages();
        assertThat(messages).contains("voidres:null");
    }

    @Test
    void exceptionIsRethrownAsSameTypeAndErrorTemplateWorks() {
        OrderLike order = new OrderLike("o2", "d2");
        // 异常被原样重抛:同一类型、同一消息,未被吞掉或包装
        assertThatThrownBy(() -> smokeMainService.fail(order))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("boom-o2");

        List<String> messages = logMessages();
        assertThat(messages).contains("err:boom-o2,cls:IllegalStateException");
        assertThat(LogRecordContext.get()).isEmpty();
    }

    @Test
    void nestedLogRecordContextsDoNotPolluteEachOther() {
        OrderLike result = smokeMainService.outer(new OrderLike("o3", "d3"));

        List<String> messages = logMessages();
        // 内层看不到外层 put 的 operator(内层未存,应为 null),证明无泄漏
        assertThat(messages).anyMatch(m -> m.startsWith("inner:o3,op:null"));
        // 内层返回后外层上下文恢复,operator 仍为外层值
        assertThat(messages).anyMatch(m -> m.startsWith("outer:outerOp"));
        assertThat(result.getDesc()).isEqualTo("d3:inner");
        assertThat(LogRecordContext.get()).isEmpty();
    }
}
