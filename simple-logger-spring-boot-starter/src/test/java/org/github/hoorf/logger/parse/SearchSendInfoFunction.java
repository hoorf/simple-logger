package org.github.hoorf.logger.parse;

/**
 * 测试夹具：模拟 demo 的 searchSendInfo 自定义函数。
 */
public class SearchSendInfoFunction implements IParseFunction {

    @Override
    public String functionName() {
        return "searchSendInfo";
    }

    @Override
    public String apply(String value) {
        return "发货人: 张三 发货时间: 20211202";
    }
}
