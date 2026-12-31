P0 按《p0-design.md v1.2》与项目负责人 12 项决策完成对齐实现,已本地提交分支 hoorf/java-dev(commit 4454d46 → a025b14),未 push、未建 PR。

## 实现要点(按设计逐条)
1. 语法规范:README 示例与 demo OrderController L49 均改为 {searchSendInfo({#orderInfo.id})};LogTemplate.g4 同步为生成代码语义(method : FO methodName MO param MC FC,补回 MO/MC token 与 STR 排除集),未重新生成解析器、未手改生成类;g4 的 STR 排除集按生成 lexer 实测行为(#)恢复。
2. 未注册函数:WARN(含函数名)+ 返回整条原始模板,不再静默返回参数值;函数查找先于参数求值;apply 异常/返回 null 均视为失败回退原模板。
3. 解析管线:getExpression 对 null/空白模板原样返回;BailErrorStrategy + removeErrorListeners + 自定义 CollectingErrorListener(不再向 stderr 输出)+ 解析后 tokens.LA(1)!=EOF 校验;畸形模板(原死循环用例)快速回退;尾随内容(订单(123)/文本}/100% 完成 (ok)/单英文单词 plain)统一 WARN + 返回整条原模板,不再截断。
4. #errorMsg:message 为 null 回退类简单名,简单名为空回退全限定名;#error 仅 error 阶段绑定、#result 仅 success 阶段绑定。
5. 变量优先级:阶段变量 > LogRecordContext > 方法参数;参数名可用时绑定真实名 + 恒绑定 p0..pN 别名(safeLog 内先合并 context 再绑阶段变量)。
6. 自动配置:ParseService(无参构造 + ParseService(ParseFunctionFactory),factory==null 按空工厂)与 logRecordAdvisor(DefaultPointcutAdvisor + LogRecordPointcut + LogRecordAspect implements MethodInterceptor)纳入 LogRecordProxyAutoConfiguration;@ConditionalOnMissingBean,advisor 按名称 logRecordAdvisor 退让;parseFunctionFactory 改用 ObjectProvider;@Configuration(proxyBeanMethods=false);保留类名与 logger 名、log.info("{}", rendered) 格式。
7. LogRecordContext:普通 ThreadLocal(不继承子线程)+ ArrayDeque 栈;空栈 get() 返回不可变空 Map、put() WARN 忽略、close() DEBUG 无操作且空栈时 ThreadLocal.remove();嵌套帧隔离;新增子线程隔离单测。
8. 业务与渲染隔离:catch Throwable 记录 error 模板后同一实例重抛(含 Error);safeLog 吞掉渲染/输出异常(仅 WARN),业务返回值与异常不受影响;三模板全空白时直接 proceed 不开上下文;LogRecordOperationSource 增加 hasAny() 并 Assert.notNull。
9. 工程卫生:删除 ParseService.cache 死字段与相关 import;spelExpressionParser 改 static final;清理重复 spring-boot-starter-test;未使用 import 清理;MethodExecuteResult 恢复为 @Deprecated 保留类。

## 与设计的偏差(及原因)
1. visitParam 未按设计代码用 getValue(ctx, String.class),改为按原始类型求值后 toString:实测 Spring 5.3.14 下 POJO 变量({#result})经 String 转换抛 ConverterNotFoundException(第一轮已复现),按 Object 求值可完整满足设计行为表(R1-02 toString 渲染、null→"null"、SpEL 失败回退)。行为与设计预期一致,仅实现路径不同。
2. 参数名发现增加 actualArgs.length==0 时不做发现的小守卫:实测 DefaultParameterNameDiscoverer 对无参方法会抛异常(WARN 噪音),无参时本就无绑定,语义等价且消除噪音。
3. demo/pom.xml 保留了 project.build.sourceEncoding=UTF-8(demo 改动的同批提交,否则 demo 源码在 GBK 平台无法编译);根 pom modules 未动(按决策 10 回退)。
4. Guava 依赖按设计保留未移除(第一轮曾移除,本轮已恢复)。

## 顺带发现的问题(P1 候选,未改)
- starter pom 继承 spring-boot-starter-parent 的 spring-boot-maven-plugin 会把 starter 打成 BOOT-INF 布局的 fat jar,reactor 之外的消费方无法解析其类(已实测 demo 用安装 jar 编译失败);建议 P1 在插件加 repackage skip 或移除插件。
- demo Application 无用的 LogRecordProxyAutoConfiguration import;demo 未入 reactor,本轮以 javac+starter classes 方式验证 demo 编译通过。

## 验证
- mvn test(仓库根 reactor):BUILD SUCCESS;starter Tests run: 36, Failures: 0, Errors: 0, Skipped: 0。新增/更新测试:ParseService 11 例(含 EOF 回退、死循环回归、未注册函数回退)、LogRecordContext 7 例(含子线程隔离)、LogRecordAspectUnitTest 5 例(p0 别名、参数缺失回退、errorMsg 回退、Error 重抛、空白模板跳过)、既有 JDK/CGLIB 代理冒烟 6 例。
- demo 编译:javac + starter target/classes 编译全部 demo 源码通过(exit 0)。

## 文件清单(均在 C:\Users\hrf\orca\workspaces\simple-logger\java-dev)
pom.xml;README.md;demo/pom.xml;demo/src/main/java/org/github/hoorf/controller/OrderController.java;
simple-logger-spring-boot-starter/pom.xml;
src/main/java: antlr/LogTemplate.g4; aop/LogRecordAspect.java; aop/LogRecordPointcut.java; config/LogRecordProxyAutoConfiguration.java; model/LogRecordContext.java; model/LogRecordOperationSource.java; model/MethodExecuteResult.java(恢复@Deprecated); parse/ParseFunctionFactory.java; parse/ParseService.java;
src/test/java: parse/ParseServiceTest.java; model/LogRecordContextTest.java; aop/LogRecordAspectUnitTest.java(新增);其余既有测试文件未变。

## 遗留问题
- 纯文本字面量 #/(/)/}/' 与单英文单词误报、函数实参内空白、花括号内空白、MapAccessor 等按已确认决策留待 P1 语法 v2;P0 均为 WARN + 返回整条原模板(不截断、不挂死)。
- 未注册函数改为回退原模板属行为变更,测试工程师的 *_knownLimitation 用例需按设计 3.4 同步更新断言,请协调合并顺序。
