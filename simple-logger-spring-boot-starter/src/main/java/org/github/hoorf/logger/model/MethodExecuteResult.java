package org.github.hoorf.logger.model;

import lombok.Data;

/**
 * 被拦截方法的执行结果载体.
 *
 * @deprecated 自 P0 起切面不再使用该类:业务调用与日志渲染已彻底隔离,
 * 异常在 {@link org.github.hoorf.logger.aop.LogRecordAspect} 中原样重抛,无需经此对象中转.
 * 保留类以避免破坏潜在的外部引用.
 */
@Deprecated
@Data
public class MethodExecuteResult {
    private boolean success;
    private Throwable throwable;
    private String msg;

    public MethodExecuteResult(boolean success, Throwable throwable, String msg) {
        this.success = success;
        this.throwable = throwable;
        this.msg = msg;
    }
}
