package org.github.hoorf.logger.aop;

import org.github.hoorf.logger.annotation.LogRecord;
import org.github.hoorf.logger.model.LogRecordContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 冒烟测试用业务类:覆盖成功/异常/void 返回/嵌套调用场景.
 */
@Service
public class SmokeMainService {

    @Autowired
    private SmokeInnerService smokeInnerService;

    @LogRecord(before = "before:{#order.id}", success = "ok:{#order.id},res:{#result}", error = "err:{#errorMsg}")
    public OrderLike ok(OrderLike order) {
        return order;
    }

    @LogRecord(success = "voidres:{#result}")
    public void voidMethod(String name) {
        // do nothing
    }

    @LogRecord(error = "err:{#errorMsg},cls:{#error.class.simpleName}")
    public OrderLike fail(OrderLike order) {
        throw new IllegalStateException("boom-" + order.getId());
    }

    @LogRecord(success = "outer:{#operator},res:{#result}")
    public OrderLike outer(OrderLike order) {
        LogRecordContext.put("operator", "outerOp");
        return smokeInnerService.inner(order);
    }
}
