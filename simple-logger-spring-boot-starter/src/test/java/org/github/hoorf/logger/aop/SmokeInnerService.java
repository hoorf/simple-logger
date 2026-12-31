package org.github.hoorf.logger.aop;

import org.github.hoorf.logger.annotation.LogRecord;
import org.springframework.stereotype.Service;

/**
 * 冒烟测试用内层业务类:故意不存 operator,用于验证外层上下文变量不泄漏到内层.
 */
@Service
public class SmokeInnerService {

    @LogRecord(success = "inner:{#order.id},op:{#operator},res:{#result}")
    public OrderLike inner(OrderLike order) {
        order.setDesc(order.getDesc() + ":inner");
        return order;
    }
}
