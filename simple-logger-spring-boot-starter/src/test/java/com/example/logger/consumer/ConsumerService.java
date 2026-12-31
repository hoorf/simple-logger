package com.example.logger.consumer;

import org.github.hoorf.logger.annotation.LogRecord;
import org.github.hoorf.logger.model.LogRecordContext;

public class ConsumerService {

    @LogRecord(before = "开始:{#orderNo}", success = "成功:{#result}", error = "失败:{#errorMsg}")
    public String echo(String orderNo) {
        LogRecordContext.put("operator", "consumer");
        return "echo:" + orderNo;
    }

    @LogRecord(success = "操作人:{#operator},结果:{#result}")
    public String withContext(String orderNo) {
        LogRecordContext.put("operator", "consumer");
        return "ctx:" + orderNo;
    }
}
