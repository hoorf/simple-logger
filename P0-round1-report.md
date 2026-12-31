P0 功能开发第一轮完成,已本地提交到分支 hoorf/java-dev(commit 4454d46),未 push、未建 PR。

## 实现要点
1. 模板内置变量:success 模板支持 {#result}(void/null 时求值为 null,输出字面 "null",不抛异常);error 模板支持 {#error}(异常对象,支持 SpEL 路径如 #error.message)与 {#errorMsg};业务异常在拦截器内原样重抛(同一实例、同类型,不吞不包)。
2. 注解解析健壮性:重构为 Spring 事务同款 Advisor + StaticMethodMatcherPointcut 模式(LogRecordPointcut + LogRecordAspect implements MethodInterceptor),查找顺序为「目标类实现方法 → 传入方法(接口方法)→ 目标类全部接口的同签名方法」,实现类方法/接口方法(JDK 动态代理)/CGLIB 均可解析生效;解析全程 try/catch,失败时降级为直接 proceed,不 NPE。原来纯 @annotation 切点表达式在 JDK 代理下永远匹配不到只标在接口方法上的注解,这是改用 Advisor 的根本原因。
3. 参数名发现:改用 DefaultParameterNameDiscoverer(含 -parameters 反射 + LocalVariableTable),发现失败回退 p0/p1/...,长度不齐按 min 截断,全程不抛异常;参数名优先取 mostSpecificMethod(JDK 代理下接口方法无局部变量表,必须用实现方法)。
4. LogRecordContext:open/close 在正常返回/异常/嵌套下由切面 finally 保证平衡;空栈 get 返回只读空 Map、put/close 安全 no-op;栈清空后 contextLocal.remove() 防止线程池残留;嵌套内外层互不污染语义保持(put 的值可在当前切面模板中使用)。
5. ParseService:删除未使用的 Guava cache;模板 null/空串原样返回;语法错误/SpEL 求值异常/函数异常统一 log.warn 并返回原始模板;visitParam 改为按原始类型求值再 toString(修复对象变量如 {#result} 因无 String 转换器而整段模板失效的问题);SpEL 为 null 时输出 "null"。未注册函数选择:保持原行为(退化为普通参数求值,返回参数表达式的值),理由是向后兼容且函数名拼错时仍能输出接近期望的内容,而非整段模板失效。
6. ParseFunctionFactory:无任何 IParseFunction Bean 时不 NPE(getFunction 返回 null、isBeforeFunction 返回 false);functionName 为空的函数跳过并告警;重名函数以后注册为准并告警(行为明确);LogRecordOperationSource 对 null 注解全程防御。
7. ParseService 由自动配置注册(非组件扫描):修复了「只引入 starter、不扫描 org.github.hoorf.logger 包的应用拿不到 ParseService/切面」的可用性问题;均加 @ConditionalOnMissingBean 允许覆盖。

## 顺带发现并修复的其他问题
- 根 pom 未包含 demo 模块,仓库根 mvn test 从不编译 demo;已把 demo 加入 <modules>,并为 demo/pom.xml 补 project.build.sourceEncoding=UTF-8(否则 demo 中文源码在 GBK 平台下编译报错)。demo 业务代码零改动。
- starter pom 重复声明了两次 spring-boot-starter-test,已去重;Guava 在移除 cache 后已无任何使用,已从 starter pom 移除(未引入任何新依赖)。
- 删除了重构后不再被引用的 MethodExecuteResult。
- README:修正自定义函数示例语法为 {fn({#x})}(与实际编译出的 ANTLR 解析器一致),并补充 {#result}/{#error}/{#errorMsg} 与 LogRecordContext 用法。

## 重要发现(需架构师确认,本轮未改动)
- 仓库内的 LogTemplate.g4 与已编译提交的 LogTemplateLexer/Parser 不一致:g4 写的是 method : FO methodName FO param FC FC({fn{{#x}}}),而生成代码实际是 FO methodName MO param MC FC(MO/MC=圆括号,即 {fn({#x})})。当前运行时以圆括号语法为准;README/demo 中 fireSend 用的 {{#orderInfo.id}} 写法在运行时会语法告警并原样输出模板。demo 业务代码按要求未动,建议架构师决定统一方向(改 g4 重新生成 or 改文档/demo)。
- mvn 未在 PATH,本地使用 ~/.m2/wrapper 下的 Maven 3.9.16 + JDK 8 执行。

## 验证
- mvn clean test(仓库根):BUILD SUCCESS;starter 模块 Tests run: 25, Failures: 0, Errors: 0, Skipped: 0;demo 模块编译通过。
- 新增冒烟测试:切面成功/异常/void/嵌套上下文(@SpringBootTest + logback ListAppender 断言日志内容)、JDK 代理两种注解位置、LogRecordContext 5 例、ParseFunctionFactory 4 例、ParseService 7 例。

## 改动文件(完整路径,均在 C:\Users\hrf\orca\workspaces\simple-logger\java-dev 下)
- pom.xml(demo 加入 modules)
- README.md
- demo/pom.xml(仅编码属性)
- simple-logger-spring-boot-starter/pom.xml(去重 test 依赖、移除 Guava)
- simple-logger-spring-boot-starter/src/main/java/org/github/hoorf/logger/aop/LogRecordAspect.java(重写为 MethodInterceptor)
- simple-logger-spring-boot-starter/src/main/java/org/github/hoorf/logger/aop/LogRecordPointcut.java(新增)
- simple-logger-spring-boot-starter/src/main/java/org/github/hoorf/logger/config/LogRecordProxyAutoConfiguration.java
- simple-logger-spring-boot-starter/src/main/java/org/github/hoorf/logger/model/LogRecordContext.java
- simple-logger-spring-boot-starter/src/main/java/org/github/hoorf/logger/model/LogRecordOperationSource.java
- simple-logger-spring-boot-starter/src/main/java/org/github/hoorf/logger/model/MethodExecuteResult.java(删除)
- simple-logger-spring-boot-starter/src/main/java/org/github/hoorf/logger/parse/ParseService.java
- simple-logger-spring-boot-starter/src/main/java/org/github/hoorf/logger/parse/ParseFunctionFactory.java
- simple-logger-spring-boot-starter/src/test/java/org/github/hoorf/logger/parse/ParseServiceTest.java
- 新增测试:simple-logger-spring-boot-starter/src/test/java/org/github/hoorf/logger/{model/LogRecordContextTest.java, parse/ParseFunctionFactoryTest.java, aop/LogRecordAspectSmokeTest.java, aop/LogRecordAspectJdkProxySmokeTest.java, aop/OrderLike.java, aop/SmokeMainService.java, aop/SmokeInnerService.java, aop/SmokeJdkApi.java, aop/SmokeJdkService.java, aop/SmokeIfaceOnlyApi.java, aop/SmokeIfaceOnlyService.java}

## 风险与取舍
- 未注册函数保持「返回参数值」行为(见上),如需改为保留原始占位文本需架构师拍板。
- Pointcut 改为静态匹配后,会对所有 Spring bean 方法做一次注解查找(AnnotatedElementUtils 内部有缓存,与 Spring 事务做法一致),极端方法量场景有少量开销。
- LogRecordAspect 从 @Aspect 注解式改为 Advisor 接入,若有外部代码直接依赖其注解式用法需注意(仓库内无此类引用)。
