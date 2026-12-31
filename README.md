### simple-logger

一个优雅的记录日志工具:以 `@LogRecord` 注解 + 模板方式,在不侵入业务代码的前提下输出包含动态内容的业务日志。

#### 背景

很多 java 业务处理都需要记录日志,普通样例如下,利用 `LogUtil` 工具类进行日志记录.

```java
public void doSomething(){
    //执行业务
   doMethod();
   String template = "用户%s修改了订单的配送地址：从“%s”修改到“%s”"
   LogUtil.log(orderNo, String.format(tempalte, "小明", "金灿灿小区", "银盏盏小区"),  "小明");
}
```

还有一些进阶的样例,利用自定义`注解`进行日志封装

```java
@LogRecord(success="修改了配送地址")
public void doSomething(){
    // 执行业务
    doMethod();
}
```

>两种方式都可以记录日志,工具类方式灵活,但代码入侵高,注解方式简洁,但不能自定义模板显示动态内容

下面介绍一种既保留注解优雅,同时也支持工具类的模板方式记录日志的实现方式

#### 特性

+ 一个注解 `@LogRecord` 完成 before / success / error 三个阶段的业务日志输出
+ 模板变量:方法参数、返回值、异常、`LogRecordContext` 上下文变量,统一由 SpEL 求值
+ 自定义函数:实现 `IParseFunction` 并声明为 Spring Bean,即可在模板中以 `{fn({#x})}` 调用
+ 模板由 ANTLR4 解析、SpEL 求值;任何模板/渲染/函数问题都只记 WARN 并回退输出原始模板,不影响业务
+ 基于 Spring AOP 的自动配置(`spring.factories`),无需组件扫描,启动类在任何包下都能生效
+ JDK 动态代理与 CGLIB 均支持,注解标在实现类方法或接口方法上都能拦截
+ 嵌套 `@LogRecord` 调用内外层上下文互不污染;异常始终原样重抛(同一实例、同一类型)

#### 快速开始

环境要求:

+ JDK 1.8 及以上
+ Spring Boot 2.x(当前基线 2.6.2)
+ Spring AOP 自动配置生效(默认开启;不要排除 AOP 自动配置或设置 `spring.aop.auto=false`)

引入依赖即可使用,无需任何组件扫描或额外配置——starter 通过 `META-INF/spring.factories` 注册自动配置 `LogRecordProxyAutoConfiguration`,它会注册解析函数工厂、模板解析服务与日志切面 Advisor,消费方启动类不在 `org.github.hoorf` 包下也能生效。

```xml
<dependency>
    <groupId>org.github.hoorf</groupId>
    <artifactId>simple-logger-spring-boot-starter</artifactId>
    <version>0.0.1-SNAPSHOT</version>
</dependency>
```

最小可用示例:

```java
@RestController
public class OrderController {

    @GetMapping("/create")
    @LogRecord(before = "开始生成订单", success = "订单号: {#orderNo} 已生成", error = "生成订单失败")
    public String create(String orderNo) {
        return orderNo;
    }
}
```

调用 `GET /create?orderNo=123` 输出:

```text
2022-01-19 15:50:05.532  INFO 45636 --- [nio-8080-exec-5] o.g.hoorf.logger.aop.LogRecordAspect     : 开始生成订单
2022-01-19 15:50:05.533  INFO 45636 --- [nio-8080-exec-5] o.g.hoorf.logger.aop.LogRecordAspect     : 订单号: 123 已生成
```

#### @LogRecord 三种模板

`@LogRecord` 只有 `before` / `success` / `error` 三个属性,均为可选模板字符串,对应方法执行前、正常返回后、抛出异常时三个阶段。

+ 普通属性模板

```java
/**
 * 基础属性
 * @param orderNo
 * @return
 */
@GetMapping("/create")
@LogRecord(before = "开始生成订单", success = "订单号: {#orderNo} 已生成", error = "生成订单失败")
public String create(String orderNo) {
    return orderNo;
}
```

输出

```text
2022-01-19 15:50:05.532  INFO 45636 --- [nio-8080-exec-5] o.g.hoorf.logger.aop.LogRecordAspect     : 开始生成订单
2022-01-19 15:50:05.533  INFO 45636 --- [nio-8080-exec-5] o.g.hoorf.logger.aop.LogRecordAspect     : 订单号: 123 已生成
```

+ 对象属性模板

```java
/**
 * 对象属性
 * @param orderInfo
 * @return
 */
@PostMapping("/discount")
@LogRecord(before = "开始计算订单->{#orderInfo.orderNo}的优惠总额",success = "订单id->{#orderInfo.id},优惠总额->{#orderInfo.discount.discountAmount} 元")
public OrderInfo discount(@RequestBody OrderInfo orderInfo) {
    return orderInfo;
}
```

输出

```text
2022-01-19 16:24:30.944  INFO 45636 --- [nio-8080-exec-7] o.g.hoorf.logger.aop.LogRecordAspect     : 开始计算订单->C1720817208的优惠总额
2022-01-19 16:24:30.948  INFO 45636 --- [nio-8080-exec-7] o.g.hoorf.logger.aop.LogRecordAspect     : 订单id->17208,优惠总额->100 元
```

+ 自定义函数模板

```java
/**
 * 自定义处理函数
 * @param orderInfo
 * @return
 */
@PostMapping("/fireSend")
@LogRecord(success = "订单id->{#orderInfo.id},开始发货,发货信息->{searchSendInfo({#orderInfo.id})}")
public OrderInfo fireSend(@RequestBody OrderInfo orderInfo){
    return orderInfo;
}
```

输出

```text
2022-01-19 16:25:25.497  INFO 45636 --- [nio-8080-exec-9] o.g.hoorf.logger.aop.LogRecordAspect     : 订单id->17208,开始发货,发货信息->发货人: 张三 发货时间: 20211202
```

#### 模板变量

+ 内置变量:返回值与异常

success 模板可用 `{#result}` 引用方法返回值(方法 void 或返回 null 时该变量为 null,渲染为文本 `null`);error 模板可用 `{#error}`(抛出的原始异常对象,渲染为 `Throwable.toString()`,如 `java.lang.IllegalStateException: boom`,也可用 `{#error.message}` 等 SpEL 属性访问)与 `{#errorMsg}`(异常消息;消息为 null 时回退异常类简单名,匿名类回退全限定名)。

`before` / `error` 模板中引用 `{#result}`、`before` / `success` 模板中引用 `{#error}` / `{#errorMsg}` 都不会报错,按"变量未绑定"渲染为文本 `null`。

```java
@GetMapping("/create")
@LogRecord(before = "开始生成订单", success = "订单{#orderNo}已生成,结果:{#result}", error = "生成订单失败,原因:{#errorMsg}")
public String create(String orderNo) {
    if (orderNo.isEmpty()) {
        throw new IllegalStateException("orderNo is empty");
    }
    return orderNo;
}
```

正常调用 `GET /create?orderNo=123` 输出

```text
2022-01-19 15:50:05.533  INFO 45636 --- [nio-8080-exec-5] o.g.hoorf.logger.aop.LogRecordAspect     : 订单123已生成,结果:123
```

异常调用 `GET /create?orderNo=` 输出

```text
2022-01-19 15:50:05.534  INFO 45636 --- [nio-8080-exec-5] o.g.hoorf.logger.aop.LogRecordAspect     : 生成订单失败,原因:orderNo is empty
```

+ 参数变量

方法参数除真实参数名外,始终可用位置别名 `{#p0}`、`{#p1}`… 引用,参数名无法发现时也可稳定使用。真实参数名依赖编译信息:`-parameters`(Spring Boot Maven 默认开启)或调试信息可发现时,`{#参数名}` 与 `{#pN}` 同时可用;发现不到时该名字按未绑定变量渲染 `null`,建议跨编译条件稳定的模板使用 `{#pN}` 或开启 `-parameters`。

变量优先级为:**阶段变量(`#result` / `#error` / `#errorMsg`)> `LogRecordContext` > 方法参数**。例如方法参数与上下文同名 `operator` 时,success 模板 `{#operator}` 取 `LogRecordContext` 的值;`LogRecordContext.put("result", ...)` 不影响 success 阶段的 `{#result}`(阶段变量优先)。

+ 日志上下文变量

业务代码内可通过 `LogRecordContext.put(key, value)` 存入临时变量,当前方法的模板里以 `{#key}` 引用。嵌套 `@LogRecord` 调用时内外层各持有独立的上下文帧:内层方法 put 的值内层模板可见、外层模板不可见,内层结束(close)后外层模板读到的仍是自己的帧,互不污染。

```java
@LogRecord(success = "订单id->{#orderInfo.id},操作人->{#operator}")
public OrderInfo fireSend(@RequestBody OrderInfo orderInfo){
    LogRecordContext.put("operator","张三");
    return orderInfo;
}
```

行为要点:

+ 上下文是普通 `ThreadLocal` 的 Map 栈,不跨线程继承:子线程看不到父线程上下文,子线程的 put/open/close 不影响父线程;线程池复用无残留。
+ `before` 阶段切面刚压入全新的空上下文帧,因此 before 模板中的上下文变量恒渲染 `null`;`success` / `error` 阶段可见方法执行期间 put 的值(包括抛异常前已 put 的值)。
+ 无活动上下文时(未处于任何 `@LogRecord` 拦截中)调用 `LogRecordContext.put` 记 WARN 并忽略,不抛异常。

#### 自定义函数

实现 `IParseFunction`(返回 `functionName()` 模板中的函数名,`apply(String)` 执行转换)并声明为 Spring Bean 即可;自动配置会收集容器中全部 `IParseFunction` 注册进 `ParseFunctionFactory`。

```java
@Component
public class SearchSendInfo implements IParseFunction {

    @Override
    public String functionName() {
        return "searchSendInfo";
    }

    @Override
    public String apply(String orderId) {
        return "发货人: 张三 发货时间: 20211202";
    }
}
```

```java
@PostMapping("/fireSend")
@LogRecord(success = "订单id->{#orderInfo.id},开始发货,发货信息->{searchSendInfo({#orderInfo.id})}")
public OrderInfo fireSend(@RequestBody OrderInfo orderInfo){
    return orderInfo;
}
```

输出

```text
2022-01-19 16:25:25.497  INFO 45636 --- [nio-8080-exec-9] o.g.hoorf.logger.aop.LogRecordAspect     : 订单id->17208,开始发货,发货信息->发货人: 张三 发货时间: 20211202
```

失败回退:函数未注册、`apply` 抛异常、`apply` 返回 null 时,均记录 WARN(含模板与原因)并**整条输出原始模板**,不向外抛异常、不截断。例如模板 `x={unknownFn({#orderNo})}` 在无此函数时输出 `x={unknownFn({#orderNo})}`。

补充说明:

+ 没有任何 `IParseFunction` Bean 也能正常启动,不含函数调用的模板正常渲染。
+ 函数名重复时后注册的 Bean 覆盖前者并记 WARN;`functionName()` 返回空白的实现被跳过。
+ 实现自身需保证线程安全。

#### 模板语法与限制

支持的语法:

+ `{#var}` 引用变量,`{#obj.prop}` / `{#a.b.c}` 访问对象属性,`{fn({#x})}` 调用自定义函数。
+ 变量未定义(SpEL 求值为 null)渲染为文本 `null`,不告警。
+ 空格保留;Tab 与换行会被丢弃。
+ 标识符仅支持 `[a-zA-Z0-9.]+`。

不支持/不保证的内容(P0 已知限制,遇到时统一为 WARN + 整条输出原始模板,不截断、不抛异常、不死循环):

+ 纯文本中的字面量 `#`、`(`、`)`、`}`、`'`,如 `订单(123)已生成`、`订单#123`、`100% 完成 (ok)`。
+ 单个英文单词的纯文本模板,如 `plain`。
+ 函数实参内空白,如 `{fn( {#x} )}`;花括号内空白,如 `{ #x }`、`{#x }`。
+ 运算符、字符串字面量、下标访问、三元表达式,如 `{#orderNo + '!'}`。
+ Map 参数的属性访问 `{#m.k}`(未注册 MapAccessor)。

对 null 变量做属性访问(如变量为 null 时的 `{#orderInfo.id}`)或访问不存在的属性,SpEL 求值失败,同样 WARN + 回退原始模板。

#### 行为与生命周期

+ `before` 模板在方法执行前输出;`success` 模板在方法正常返回后输出(可引用 `{#result}`);`error` 模板在方法抛出 `Throwable`(含 `Error`)时输出。
+ 业务异常以**同一实例、同一类型**原样重抛,不会被日志切面吞掉或包装;`error` 模板为空时不输出 error 日志,异常仍原样重抛。
+ 模板渲染/函数执行/日志输出的任何失败都不影响业务:渲染失败记 WARN 后以原始模板输出,success 阶段的失败不影响方法返回值,error 阶段的失败不替换业务异常。
+ 三个模板全为空白时直接执行业务,不开启上下文、不产生日志。
+ 日志统一由 logger `org.github.hoorf.logger.aop.LogRecordAspect` 以 `log.info("{}", rendered)` 输出渲染后的整条文本,日志内容以 `{}` 占位符传入,不会被日志框架再次格式化。

按需关闭或调整级别(logback 示例):

```xml
<configuration>
    <logger name="org.github.hoorf.logger.aop.LogRecordAspect" level="WARN" />
</configuration>
```

WARN 级别的诊断消息(模板回退、渲染失败、无活动上下文的 put)来自同一 logger 与 `org.github.hoorf.logger.parse.ParseService`、`org.github.hoorf.logger.model.LogRecordContext`,调低 INFO 时请保留这三处的 WARN。

#### 代理与集成

+ JDK 动态代理与 CGLIB 均支持;`@LogRecord` 标注在实现类方法或接口方法上都能被解析到。接口与实现类同时标注时,实现类方法上的注解优先。
+ 自动配置 `LogRecordProxyAutoConfiguration` 注册 `ParseFunctionFactory`、`ParseService` 与名为 `logRecordAdvisor` 的 Advisor,全部带 `@ConditionalOnMissingBean`(advisor 按名称退让),可用同类型/同名 Bean 覆盖。
+ 需要 Spring AOP 生效(默认开启);Spring Boot 2.x 默认使用 CGLIB(`spring.aop.proxy-target-class=true`)。
+ 同类自调用(内部方法直接调用带注解的方法)、`private` / `static` / `final` 方法不会被拦截——这是 Spring AOP 代理机制的通用限制,非本组件可改变。
+ 方法无参时不绑定任何参数变量(引用则渲染 `null`);参数名不可发现时仅 `{#pN}` 可用(见上文参数变量)。

#### 已知限制与后续计划

+ 模板字面量 `# ( ) } '`、单英文单词、函数实参空白等语法限制依赖 P1 语法 v2(grammar v2)解决;当前按 WARN + 原始模板回退。
+ Map 属性访问 `{#m.k}` 需 P1 注册 MapAccessor 或支持语法下标。
+ starter 的 `spring-boot-maven-plugin` 默认 repackage 会产出 BOOT-INF 布局的 fat jar,可能影响 reactor 外以本地坐标引用的消费方,待后续调整打包配置。
+ demo 模块未纳入根 reactor(`<modules>`),根目录 `mvn clean test` 只构建/测试 starter。
+ `IParseFunction.executeBefore()` 目前未在切面中使用,预留接口。
+ 不做渲染结果缓存(结果依赖每次调用的变量),模板每次解析。

#### 技术要点

+ ANTLR4 做模板自定义方法,参数解析
+ SPEL 做表达式输出
+ ThreadLocal 栈做日志上下文存储(不跨线程继承,子线程与父线程上下文完全隔离)
