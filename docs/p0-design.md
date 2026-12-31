# simple-logger P0 迭代详细设计

| 项 | 内容 |
|---|---|
| 项目 | simple-logger（Spring Boot starter） |
| 文档版本 | v1.2（P0 第一轮；已对齐测试基线缺陷 1–10，并写入项目负责人已确认决策） |
| 基线提交 | `073daaf819667dfffa18ab44eb36e08830fcc08b`（分支 `hoorf/architect` 起点） |
| 作者 | 架构师（Orca 团队 simple-logger 项目组） |
| 读者 | java-dev（对照实施）、测试工程师（对照编写与验证）、项目负责人（评审） |
| 范围 | 仅设计文档；本文件不改任何源码、不改 pom。文中的源码修改建议由 java-dev 实施、测试工程师验证 |

---

## 0. 结论摘要

1. **注解 API 不变**：`@LogRecord` 的 `before` / `success` / `error` 属性名、类型、默认值全部保持；模板变量属于模板层能力，不新增注解属性。
2. **模板变量**：成功阶段绑定 `#result`（方法返回值）；异常阶段绑定 `#error`（原始 `Throwable` 实例）与 `#errorMsg`（异常消息，空消息回退类名）；参数统一绑定位置别名 `#p0..#pN`，能发现真实参数名时同时绑定真实名。优先级：**阶段变量 > LogRecordContext > 方法参数**。
3. **异常原样重抛**：业务调用与日志渲染彻底隔离；业务异常（含 `Error`）捕获后先安全渲染 error 模板，再 `throw` 同一实例；日志渲染任何失败都不得覆盖/替换业务返回值或业务异常。
4. **代理与注解解析**：放弃 AspectJ `@annotation` 切点（实测无法匹配接口方法上的注解），改为 `LogRecordPointcut extends StaticMethodMatcherPointcut` + `LogRecordAspect implements MethodInterceptor` + `DefaultPointcutAdvisor`。注解解析顺序：实现类最具体方法 > 当前调用方法 > 目标类所有接口的同签名方法；参数名发现改用 `DefaultParameterNameDiscoverer`，缺失时回退 `p0..pN`，任何情况下不 NPE。
5. **自动配置补全**：当前 starter 只通过 `spring.factories` 注册了 `ParseFunctionFactory`，`LogRecordAspect`/`ParseService` 依赖使用方组件扫描（demo 因启动类在 `org.github.hoorf` 包下而“碰巧”可用；消费方在其它包时 `@LogRecord` 静默失效，已实测）。P0 必须在 `LogRecordProxyAutoConfiguration` 中注册 `ParseService` 与 advisor，并加 `@ConditionalOnMissingBean`。
6. **上下文栈**：`LogRecordContext` 由 `InheritableThreadLocal + Stack` 改为 `ThreadLocal + ArrayDeque`；`get/put/open/close` 签名保留，空栈安全、异常路径 `finally` 释放、嵌套帧隔离、跨线程不再共享同一个可变 Map/Stack。
7. **解析健壮性**：`ParseService` 对 null/空白模板直接原样返回；ANTLR 使用 `BailErrorStrategy` + 移除默认错误监听 + 解析后校验 EOF（实测可消除两类畸形模板的**死循环**与尾随字符**静默截断**）；语法错误、SpEL 失败、函数未注册/执行失败/返回 null、**纯文本中的字面量 `#`/`(`/`)`/`}`/单英文单词**统一 **WARN + 返回原始模板**（**项目负责人已确认：P0 不支持纯文本字面量，不做无 `{` 快速路径，放 P1 语法 v2**）；`ParseFunctionFactory` 永远持有非 null Map（空列表/ null 列表不 NPE）。
8. **缓存取舍**：删除 `ParseService.cache` 死字段（当前从未读写）。不缓存渲染结果（结果依赖 EvaluationContext，按模板缓存会串值）；如后续要缓存，只缓存与上下文无关的“模板编译结果（AST）”，P1 再做。
9. **文档/语法一致性（高风险，已确认）**：当前 `LogTemplate.g4` 被改成了双花括号 `{fn{{#x}}}`，但仓库内已提交的生成代码 `LogTemplateParser/Lexer` 仍是 `{fn({#x})}`，且 pom 无 ANTLR 生成插件——以生成代码为准。README 第 83 行与 demo `OrderController` 第 49 行的 `{searchSendInfo{{#orderInfo.id}}}` 实测解析失败并原样回退。**已确认**：P0 以 `{fn({#x})}` 为规范，修正 README/demo 与 `.g4`，不得用旧 `.g4` 重新生成解析器；P0 不重新生成 grammar，词法/语法层增强放 P1 语法 v2；P0 用 `BailErrorStrategy` + EOF 校验做到“回退原模板 + WARN”，不支持字面量。
10. **测试基线对齐**：已把测试工程师 `test-eng/docs/test-report.md` 第 4 节缺陷 1–10 逐条纳入 1.4 对齐表、问题清单与验收/测试矩阵；`*_knownLimitation` 用例断言的是 master 当前行为，修复后须同步改为正确期望（3.4）。

---

## 1. 现状与基线

### 1.1 构建环境验证

- 本机 `mvn` 不在 PATH；实际使用 `C:\develop\apache-maven-3.9.6\bin\mvn.cmd`，JDK `1.8.0_422`，在仓库根目录执行 `mvn -q test`，构建通过（无编译失败、无测试失败）。
- 关键依赖版本（`dependency:build-classpath` 实测）：Spring Boot `2.6.2`、Spring Framework `5.3.14`、ANTLR runtime `4.9.2`、Guava `30.1.1-jre`、AspectJ Weaver `1.9.7`。
- 根 `pom.xml` 的 `<modules>`（第 19–21 行）只包含 `simple-logger-spring-boot-starter`，**demo 不在 reactor 中**：根目录 `mvn test` 不会编译/测试 demo。
- 架构师工作区基线（`073daaf`）上的原有测试基本为占位或只打印、无断言：
  - `ParseServiceTest.java` 第 9–15 行：只构造对象，无断言；
  - `LogRecordExpressionEvaluatorTest.java` 第 11–14 行：只 `System.out.println("123")`；
  - `LogTemplateLexerTest.java` 第 15–61 行：只打印 token/visit 结果，且模板使用旧语法 `{searchOrderNo({#orderId})}`；
  - `SimpleLoggerSpringBootStarterApplicationTests.java` 第 9–12 行：`contextLoads`（依赖 starter 内自带的 `@SpringBootApplication` 类）。
- **测试工程师已在 master 基线补齐测试**：10 个测试类、102 个用例全绿（JUnit Jupiter 5.8.2 / AssertJ 3.21.0 / Spring Boot 2.6.2，`mvn test` 连续两次一致），完整报告见 `C:/Users/hrf/orca/workspaces/simple-logger/test-eng/docs/test-report.md`。本设计已逐条对齐该报告第 4 节缺陷 1–10（见 1.4）。注意：报告中 `*_knownLimitation` 用例断言的是 **master 当前缺陷行为**，java-dev 修复后测试工程师必须同步改为期望的正确行为（见 3.4 更新清单）。

### 1.2 模块与调用链

- `simple-logger-spring-boot-starter`：
  - 注解 `annotation/LogRecord`；
  - 切面 `aop/LogRecordAspect`（`@Aspect @Component`，`@Around("@annotation(...)")`）；
  - 上下文 `model/LogRecordContext`（`InheritableThreadLocal<Stack<Map>>`）；
  - 操作源 `model/LogRecordOperationSource`、执行结果 `model/MethodExecuteResult`；
  - 解析 `parse/ParseService`（ANTLR 词法/语法 + SpEL + 自定义函数）、`parse/ParseFunctionFactory`、`parse/IParseFunction`；
  - 自动配置 `config/LogRecordProxyAutoConfiguration`（仅 `ParseFunctionFactory` Bean）+ `META-INF/spring.factories`；
  - ANTLR 生成代码 `antlr/LogTemplateLexer.java`、`LogTemplateParser.java`、`LogTemplateBaseVisitor.java` 等（手写提交，无生成插件）。
- `demo`：`OrderController`、`OrderShipmentService`、`SearchSendInfo`、`SearchOrderFunction`、`OrderInfo`、`DemoApplication`（启动类在 `org.github.hoorf`，因此组件扫描覆盖了 `org.github.hoorf.logger`）。

### 1.3 现状问题清单（含代码位置与实测证据）

严重级别：Critical = 业务不可用/数据错误/可挂死；High = 明显违反 P0 目标；Medium = 健壮性/可维护性；Low = 清理项。

| 编号 | 级别 | 位置（文件 + 方法/行号） | 问题描述 | 实测/影响 |
|---|---|---|---|---|
| P0-01 | Critical | `aop/LogRecordAspect.java` `around` L45、L47–55、L72–74 | `LogRecordContext.open()` 在 `try` 之前；L47–55（参数名发现、注解读取、`hasBefore`）可能抛 NPE，此时 `finally` 的 `close()` 不会执行，栈帧永久泄漏 | 实测 JDK 代理调用后 NPE，反射读取 `contextLocal` 栈深度 0→1 |
| P0-02 | Critical | `LogRecordAspect.java` L28、L48–52（NPE 在 L49） | `LocalVariableTableParameterNameDiscoverer` 只读字节码 `LocalVariableTable`；接口抽象方法没有 Code 属性，永远返回 null（即使编译带 `-parameters` 也无效）；`parameterNames.length` 直接 NPE，业务方法根本不执行 | 实测 JDK 代理（接口方法）即使 `-g -parameters` 仍 NPE 在 L49 |
| P0-03 | Critical | `LogRecordAspect.java` L42、L54；`LogRecordOperationSource.java` L10–15 | JDK 代理下 `MethodSignature.getMethod()` 返回**接口方法**；`@LogRecord` 标在实现类方法上时 `method.getAnnotation(...)` 为 null，后续 `hasBefore()` 对 null annotation 解引用 NPE（参数名问题修复后仍会命中） | 代码路径确定；实测 JDK 代理先命中 P0-02，修复参数名后必命中此处 |
| P0-04 | Critical | `LogRecordAspect.java` L33–36 `logPointCut()` | `@Pointcut("@annotation(...)")` 在 Spring AOP 中按目标/实现方法匹配，**匹配不到标在接口方法上的 `@LogRecord`**；该 Bean 不会被代理，`@LogRecord` 静默不生效（JDK、CGLIB 均如此） | 实测 `IfaceAnnotatedImpl` 在 `proxyTargetClass=false/true` 下均未被代理、无日志 |
| P0-05 | Critical | `config/LogRecordProxyAutoConfiguration.java` L11–18、`META-INF/spring.factories` L1–2；`aop/LogRecordAspect.java` L23–24；`parse/ParseService.java` L20 | 自动配置只注册 `ParseFunctionFactory`；`LogRecordAspect`/`ParseService` 靠 `@Component`/`@Service` 被使用方组件扫描。消费方启动类不在 `org.github.hoorf` 包下时两者都不存在，`@LogRecord` 静默失效 | 实测消费方包 `probe` 的 Boot 应用：`LogRecordAspect`/`ParseService` Bean 均为空，方法未被代理、无日志 |
| P0-06 | Critical | `LogRecordAspect.java` L61–74 | 业务调用 `proceed()` 与成功日志 `log(success)` 在同一个 `try` 中；成功日志抛异常会被 `catch (Exception)` 当作业务失败：记录 error 模板并抛出日志异常，**吞掉业务返回值** | 实测注入抛异常的 `ParseService`：方法本应返回 `ret-999`，实际抛出 `RuntimeException("parse-service-boom")` |
| P0-07 | High | `LogRecordAspect.java` L67–71、L76–78 | 只 `catch (Exception)`：业务抛 `Error`（如 `AssertionError`）时不会输出 error 模板；error 日志渲染若抛异常会替换原始业务异常，违反“同一实例重抛”；`method.getAnnotation` 不支持组合注解 | 代码路径确定；日志异常替换原始异常可由 P0-06 同类机制复现；对应测试报告缺陷 8 |
| P0-08 | High | `LogRecordAspect.java` L57、L62–70；`model/MethodExecuteResult.java` L5–15 | `MethodExecuteResult` 构造后从未绑定到 `EvaluationContext`；L57 构造后在 L68 立即被覆盖（死赋值），`msg` 字段未使用；返回值未绑定；error 模板无法访问异常对象与消息 | 实测 CGLIB：success 模板 `{#result}` 输出 `result=null`；error 模板 `{#error}`/`{#errorMsg}` 输出 `null`/`null`；对应测试报告缺陷 3、8 |
| P0-09 | High | `LogRecordAspect.java` L85 | `log()` 先调用 `LogRecordContext.get()`，再交给 `ParseService`；栈空/失衡时 `get()` 抛 `EmptyStackException`，且不在 `ParseService` 的兜底范围内 | 实测空栈 `get/put/close` 均抛 `EmptyStackException` |
| P0-10 | High | `model/LogRecordContext.java` L10–15 | 裸 `InheritableThreadLocal` 未覆写 `childValue`，子线程继承的是**同一个 `Stack` 与同一批 `Map` 引用**；子线程 `put` 污染父线程，子线程 `close()` 会弹掉父线程的帧 | 实测：父 `open+put(outer=A)`，子线程看到 `outer=A` 且 `sameMap=true`，子线程 `put(fromChild=B)` 后父线程 map 出现 `fromChild=B` |
| P0-11 | High | `LogRecordContext.java` L17–31（L18/L22/L30） | 空栈 `get()`/`put()`/`close()` 直接 `peek()`/`pop()` 抛 `EmptyStackException`；`close()` 后不清理 ThreadLocal；`get()` 暴露内部可变 Map | 实测空栈三个操作均抛异常 |
| P0-12 | High | `parse/ParseService.java` L41–49（`parser.content()` L45）；`LogTemplateParser.java` L111–143 | 语法 `content: template+` 但解析后不校验 EOF，尾随无法解析的 token 被静默丢弃：普通文本中的 `()`、`}` 被吞；`ParseService` 因未报错直接返回被截断文本 | 实测：`订单(123)已生成`→`订单`；`订单#123已生成`→`订单`；`x={#orderNo}}`→`x=123`；`"100% 完成 (ok)"`→`"100% 完成 "`；`"文本}"`→`"文本"`（测试报告缺陷 7）；均无告警。P0 经 EOF 校验改为回退原模板 + WARN（不支持字面量） |
| P0-13 | Critical | `parse/ParseService.java` L42–49 | 使用 ANTLR 默认错误监听与默认错误恢复：错误信息直接打到 stderr；对部分畸形模板错误恢复不前进，**死循环**（CPU 空转） | 实测：`x={#orderNo + '!'}`、`x={#orderNo ?: 'a'}` 运行 >120 秒不返回（已强杀）；默认监听向 stderr 打印 `line 1:...` |
| P0-14 | High | `parse/ParseService.java` L32–39、L42 | 无 null/空白模板守卫：`null` 触发 `CharStreams.fromString(null)` NPE，被 catch 后打 ERROR 堆栈；空串 `""` 返回 `"<EOF>"` | 实测：`getExpression(null)` 打 ERROR 堆栈并返回 `null`；`getExpression("")` 返回 `"<EOF>"` |
| P0-15 | High | `parse/ParseFunctionFactory.java` L11、L13–16、L26–32 | 列表为 null/空时构造函数提前 return，`allFunctionMap` 保持 null；`getFunction`（L27）与 `isBeforeFunction`（L31）NPE。自动配置注入空列表是常态（无自定义函数 Bean 时） | 实测：无 `IParseFunction` Bean 的上下文正常启动并注入空列表，随后 `getFunction("x")` NPE |
| P0-16 | High | `parse/ParseService.java` L68–78 | `functionFactory.getFunction` 空工厂时 NPE；函数未注册（返回 null）时静默返回 `param`，丢弃函数名、无告警；与“未注册函数回退原始模板并告警”目标不符 | 实测：`x={unknownFn({#orderNo})}`→`x=123`；空工厂下 `x={searchSendInfo({#orderNo})}` 打 ERROR NPE 堆栈后回退原模板 |
| P0-17 | Medium | `parse/ParseService.java` L32–39（L36） | `log.error("template parse error for {}", e)` 占位符与 Throwable 参数用法错误，日志实际输出字面量 `template parse error for {}` + 堆栈；不包含模板内容；模板类问题用 ERROR 级别且堆栈噪音大 | 实测日志输出 `ERROR ... template parse error for {}` 后跟完整 NPE 堆栈 |
| P0-18 | Medium | `parse/ParseService.java` L24、L29、L50–87 | `Cache<String,Object> cache`（30s `expireAfterWrite`）从未读写，是死字段且误导；`spelExpressionParser` 非 static final；每次调用新建 visitor 与解析树 | 代码检查；Guava 依赖当前还被 `LogRecordContext` 的 `Maps.newHashMap()` 使用 |
| P0-19 | Medium | `antlr/LogTemplate.g4` L6、L10–14；`antlr/LogTemplateParser.java` L227–256（L238/L242）；`antlr/LogTemplateLexer.java` L19–20；`README.md` L83；`demo/.../OrderController.java` L49 | `.g4` 被改成 `method : FO methodName FO param FC FC` 并删掉 `MO/MC`，但已提交的生成代码仍要求 `{fn({#x})}`；pom 无 ANTLR 插件，构建使用旧生成代码。README/demo 被同步改成 `{searchSendInfo{{#orderInfo.id}}}`，实测语法错误、原样回退 | 实测：`{searchSendInfo{{#orderInfo.id}}}` → 语法告警 + 原样返回；`{searchSendInfo({#orderInfo.id})}` → 正常渲染 |
| P0-20 | Medium | `parse/ParseService.java` L81–86 | SpEL 每个表达式每次重新 parse；未定义变量返回 null 后 `StringBuilder.append((String)null)` 输出 `"null"`；属性访问 null/不存在属性抛 `SpelEvaluationException`，冒泡到外层导致**整条模板**回退；未区分“变量未定义”与“求值失败” | 实测：`{#result}`（未绑定）→`null`；`{#error.message}`（未绑定 error）→整条模板回退并打 ERROR 堆栈；`{#orderInfo.missing.deep}`→整条回退 |
| P0-21 | Medium | `LogTemplate.g4` L9–14；`ParseService.java` L84；`LogTemplateLexer.java` L19–20 | 语法/词法限制：`ID : [a-zA-Z0-9.]+` 先于 `STR`，单个 ASCII 单词（如 `"plain"`）被识别为 `ID` 而非纯文本，触发语法错误并打 WARN；函数实参内空格 `{fn( {#x} )}` 被识别为 `STR` 报错回退；`ID` 不支持 `_`、`$`、运算符、字符串、下标；`paramName : ROOT ID` 必须以 `#` 开头；`STR` 排除 `'`、`#`、`(`、`)`、`{`、`}`；`StandardEvaluationContext` 未注册 `MapAccessor`，Map 参数 `{#m.k}` 失败；空格留在 STR，Tab/换行被 WS 丢弃 | 实测：`{ #orderNo }`、`{#orderNo }`、`{#orderNo_1}`、`{#orderNo +}` 均回退原模板；`{#orderNo}` 正常；Map `{#m.k}` 整条回退；`"plain"` 被当 ID 报语法错误（回退原文本但每次 WARN）；`{fn( {#x} )}` 报错回退；`开始  生成\t订单\n第二行`→`开始  生成订单第二行`（测试报告缺陷 7）。**已确认：P0 不修 grammar，字面量与单单词告警回退放 P1 语法 v2** |
| P0-22 | Medium | `model/LogRecordOperationSource.java` L10–22 | 构造函数接受 null annotation，`hasBefore()` 等直接解引用；无 `hasAny()` 便捷方法；空白模板用 `StringUtils.hasText` 跳过（行为正确，需保留） | 代码检查；P0-03 的 NPE 即落在此处 |
| P0-23 | Low | `LogRecordAspect.java` L43；`annotation/LogRecord.java` L3；`LogRecordProxyAutoConfiguration.java` L4；`demo/DemoApplication.java` L4、L7；starter `pom.xml` L37–41 与 L48–52；根 `pom.xml` L19–21；`MethodExecuteResult.java` L9 | 未使用变量/导入（`clazz`、`AliasFor`、`ConditionalOnMissingBean`、`Import`）；starter pom 重复声明 `spring-boot-starter-test`；demo 不在根 reactor；`MethodExecuteResult.msg` 未使用 | 代码/配置检查（测试报告缺陷 10）。**已确认：starter pom 重复依赖可在 P0 清理；demo 纳入根 pom modules 放 P1，P0 不改根 pom modules** |
| P0-24 | Low | `src/test/.../ParseServiceTest.java` L9–15、`LogRecordExpressionEvaluatorTest.java` L11–14、`LogTemplateLexerTest.java` L15–61；测试工程师基线 `test-eng/docs/test-report.md` | 架构师工作区基线测试为占位/只打印；测试工程师已在 master 基线补齐 10 个测试类/102 个用例（全绿），但其中 `*_knownLimitation` 用例断言当前缺陷行为，修复后必须同步更新；当前缺少 `#result`/`#error`/`#errorMsg`、代理矩阵、自动配置消费方包、回退告警级别等新特性验收用例 | 运行 `mvn test` 仅见打印（架构师工作区）；测试报告 102 用例通过（测试工程师分支） |
| P0-25 | Medium | `LogRecordAspect.java` L47–52、L85；`ParseService.java` L83–84 | 预留变量名 `result`/`error`/`errorMsg` 可能与方法参数名或 `LogRecordContext` key 冲突，当前无优先级定义 | 设计需明确优先级（见 2.3） |
| P0-26 | Low | `LogRecordContext.java` L17–23；`LogRecordAspect.java` L85 | `get()` 返回内部可变 Map；`put()` 在无上下文时抛异常；无清理/移除 API | 代码检查 |

### 1.4 测试报告缺陷清单对齐（`test-eng/docs/test-report.md` 第 4 节 1–10）

测试工程师在 master 基线记录了 10 项缺陷（相关 `*_knownLimitation` 用例锁定当前行为）。下表给出与本设计问题编号、设计决策、验收用例的对应关系：

| 测试报告缺陷 | 报告级别 | 对应本设计编号 | P0 设计决策摘要 | 关联 knownLimitation 用例（修复后需改断言） |
|---|---|---|---|---|
| 1. README/demo 双花括号与生成 parser 不一致，`.g4` 与生成代码不一致 | 高 | P0-19 | **P0 以已提交生成 parser 的 `{fn({#x})}` 为唯一规范**；修正 README L83、demo `OrderController` L49 回 `{searchSendInfo({#orderInfo.id})}`；把 `.g4` 恢复为 `method : FO methodName MO param MC FC` 以匹配生成代码；**P0 不重新生成解析器**；重新生成方案（ANTLR 4.9.2 + 插件/手工命令、版本锁定、双语法兼容 grammar）见 2.5.7/P1 | `ParseServiceTest.readmeDoubleBraceFunctionTemplateFallsBackToOriginalTemplate`、`LogTemplateParserTest.rejectsReadmeDoubleBraceFunctionSyntax` |
| 2. 无自定义函数时 `ParseFunctionFactory` 内部 Map 为 null，查询 NPE | 高 | P0-15、P0-16 | 构造开始即 `new HashMap<>()`，空/null 列表得到空 Map；`getFunction` 返回 null、`isBeforeFunction` 返回 false；未注册函数统一 WARN + 返回原模板（不再静默返回实参） | `ParseFunctionFactoryTest.emptyFunctionListConstructorDoesNotThrowButLookupThrowsNullPointerException_knownLimitation`、`nullFunctionList..._knownLimitation`、`LogRecordProxyAutoConfigurationTest.createsParseFunctionFactoryBeanWithoutAnyFunctions`、`SimpleLoggerSpringBootStarterApplicationTests.starterContextHasNoCustomParseFunctionsByDefault` |
| 3. success 模板无法引用 `#result` | 中 | P0-08 | success 阶段绑定 `#result = 方法返回值`（void/null → `null`）；before/error 不绑定（SpEL null → 文本 `null`）；异常阶段绑定 `#error`/`#errorMsg` | `LogRecordAspectTest.successTemplateCannotReferenceReturnValue_resultRendersNull_knownLimitation` |
| 4. `LogRecordContext` 空栈抛 `EmptyStackException`；子线程共享同一 Stack 引用 | 中 | P0-10、P0-11、P0-26 | 空栈 `get()` 返回不可变空 Map、`put()` WARN 忽略、`close()` DEBUG 无操作；**P0 改为普通 `ThreadLocal`（不继承，childValue 方案不采用）**；若产品要求继承，给出 `InheritableThreadLocal.childValue` 深拷贝方案（2.5.4），但线程池/创建时机语义不一致，P1 用 `TaskDecorator` 显式传播 | `LogRecordContextTest.getOnEmptyStackThrowsEmptyStackException`、`putOnEmptyStackThrowsEmptyStackException`、`closeOnEmptyStackThrowsEmptyStackException`、`childThreadInheritsCurrentContext` |
| 5. 空字符串模板返回 `"<EOF>"` | 中 | P0-14 | `getExpression` 入口 `if (!StringUtils.hasText(template)) return template;`：`null` 返回 `null`、`""` 返回 `""`、纯空白原样返回，不解析、不告警 | `ParseServiceTest.emptyTemplateReturnsEofMarker_knownLimitation` |
| 6. 参数名发现可能 NPE；JDK 接口代理下注解获取可能 NPE | 中 | P0-02、P0-03、P0-04 | 切点改 `StaticMethodMatcherPointcut`；注解解析用 `AopUtils.getMostSpecificMethod` + `AnnotatedElementUtils.findMergedAnnotation` + 接口方法兜底；参数名用 `DefaultParameterNameDiscoverer`（最具体方法→当前方法），缺失回退 `p0..pN`，不 NPE；自动配置补齐 `ParseService`/advisor（修复消费方包静默失效） | 报告未列具体用例名；对应 `LogRecordAspectTest` 及新增代理/自动配置用例（3.3 R2） |
| 7. 词法/语法对普通文本标点、单词静默截断或误报 | 中 | P0-12、P0-13、P0-21 | **已确认：P0 不修改/不重新生成 grammar，不做快速路径**；`ParseService` 加 `BailErrorStrategy` + 移除默认监听 + EOF 校验：纯文本中的 `#`/`(`/`)`/`}`、单英文单词、函数实参内空白、花括号内空白一律 WARN + 返回整条原模板（不再静默截断/挂死，但仍每次 WARN）；字面量支持与误报消除放 P1 语法 v2 | 同左；`LogTemplateParserTest.silentlyDrops..._knownLimitation`、`silentlyIgnores..._knownLimitation`、`singleWord..._knownLimitation`、`LogTemplateLexerTest.singleWord..._knownLimitation`、`ParseServiceTest.singleWordEnglishPlainTextIsReturnedViaFallback`、`whitespaceInsideFunctionArgumentsFallsBackToOriginalTemplate` |
| 8. `LogRecordAspect` 只 `catch (Exception)`、`MethodExecuteResult` 死赋值、注解覆盖有限 | 低 | P0-07、P0-08、P0-03 | `catch (Throwable)` 记录 error 模板后原实例重抛；删除 `MethodExecuteResult` 使用并标 `@Deprecated`；`AnnotatedElementUtils.findMergedAnnotation` 支持组合注解 | 报告未列具体用例名；新增 R1-11（Error 重抛）、R2-05/R2-15 用例 |
| 9. `ParseService` 异常日志占位符不生效 | 低 | P0-17 | 统一改为 `log.warn("LogRecord template fallback, template=[{}], reason={}", template, e.getMessage())`，堆栈放 `DEBUG`；不再使用 `log.error("template parse error for {}", e)` 错误占位写法 | 报告未列具体用例名；新增日志捕获断言（3.3 R4） |
| 10. 死代码与工程卫生（cache、未用 import、starter pom 重复依赖、根 pom 未含 demo） | 低 | P0-18、P0-23 | **已确认**：P0 删除未使用的 Guava `cache` 字段与相关 import；使用并清理 `ConditionalOnMissingBean`；清理未使用 import；starter pom 重复 `spring-boot-starter-test` 可在 P0 清理；**demo 纳入根 pom modules 放 P1，P0 不改根 pom modules** | 报告未列具体用例名；静态检查/构建检查 |

---

## 2. P0 详细设计

### 2.1 是否需要改 API / 注解

| 对象 | 结论 |
|---|---|
| `@LogRecord` | **不改**。`before()` / `success()` / `error()` 名称、`String` 类型、默认 `""` 全部保留。模板变量是模板字符串内容，不需要新属性。`@Target` 保持 `METHOD`（组合注解支持放 P1）。可顺手删除未使用的 `AliasFor` import（不影响二进制兼容）。 |
| `IParseFunction` | **不改**。`functionName()`、`apply(String)`、`executeBefore()` 默认方法保留。`ParseFunctionFactory.isBeforeFunction` 保留并做空安全（当前未被使用，P1 再定义 `executeBefore` 语义）。 |
| `ParseFunctionFactory` | 公共构造 `ParseFunctionFactory(List<IParseFunction>)` 保留；内部保证 Map 非 null。 |
| `ParseService` | `getExpression(String, EvaluationContext)` 签名保留；新增构造 `ParseService(ParseFunctionFactory)`（`@Autowired`），保留无参构造（`functionFactory` 为 null 时按空工厂处理），便于单测与兼容。 |
| `LogRecordContext` | `get()` / `put(String,Object)` / `open()` / `close()` 签名保留；语义明确化（空栈安全、不再继承到子线程、空栈 `get()` 返回不可变空 Map）。 |
| `LogRecordOperationSource` | 构造保持 `LogRecordOperationSource(LogRecord)`；增加 `hasAny()`；构造改为 `Assert.notNull(annotation, ...)`，避免静默持有 null。 |
| `LogRecordAspect` | **保留类名与包名**（保持 README 样例中的 logger 名 `org.github.hoorf.logger.aop.LogRecordAspect` 与 `log.info("{}", rendered)` 格式），但改为 `implements MethodInterceptor`，移除 `@Aspect`/`@Component` 与 `around(ProceedingJoinPoint)` 方法；由自动配置注册为 `DefaultPointcutAdvisor`。新增 `LogRecordPointcut`。 |
| `MethodExecuteResult` | 保留类（公共 model，避免破坏潜在引用），标记 `@Deprecated`，切面不再使用。 |
| pom | **P0 无需改 pom**：`DefaultParameterNameDiscoverer`、`AnnotatedElementUtils`、`AopUtils`、`ClassUtils`、`ReflectionUtils`、`StaticMethodMatcherPointcut`、`DefaultPointcutAdvisor`、`MethodInterceptor` 均在现有 `spring-core`/`spring-aop`/`spring-context` 中；ANTLR、Guava 依赖保留。 |

### 2.2 总体结构与调用流程

```
Spring AOP 代理（JDK / CGLIB）
  │
  ├─ LogRecordPointcut.matches(method, targetClass)
  │     └─ findAnnotation: 最具体实现方法 > 当前方法 > 目标类所有接口同签名方法
  │          使用 AnnotatedElementUtils.findMergedAnnotation(m, LogRecord.class)
  │
  └─ LogRecordAspect.invoke(MethodInvocation)          // MethodInterceptor
        ├─ annotation == null            -> invocation.proceed()
        ├─ !source.hasAny()              -> invocation.proceed()（不 open 上下文）
        ├─ 构建 StandardEvaluationContext：绑定 p0..pN + 可发现的参数名
        ├─ LogRecordContext.open()
        ├─ try:
        │    ├─ before 有文本  -> safeLog(BEFORE)
        │    ├─ try { result = invocation.proceed(); }
        │    │  catch (Throwable ex) {
        │    │      error 有文本 -> safeLog(ERROR, ex)   // safeLog 内部吞掉渲染异常
        │    │      throw ex;                           // 原实例、原类型重抛
        │    │  }
        │    ├─ success 有文本 -> safeLog(SUCCESS, result)
        │    └─ return result;
        └─ finally: LogRecordContext.close()             // 必然配对
```

`safeLog` 内部：
```
rendered = template
try:
  合并 LogRecordContext 当前帧（后写覆盖参数）
  绑定阶段变量（result / error+errorMsg，覆盖 context 与参数）
  rendered = parseService.getExpression(template, ctx)   // 自身保证不抛异常
catch (Exception e):
  log.warn("LogRecord render failed, fallback raw template=[{}], reason={}", template, e.toString())
  log.debug(..., e)
finally:
  log.info("{}", rendered)                                // 日志失败不得影响业务（外层再兜底）
```

### 2.3 模板变量语义表

| 变量名 | 绑定值 / 类型 | before | success | error | 绑定规则与说明 |
|---|---|---|---|---|---|
| `#p0` … `#pN` | 第 i 个方法实参；运行时类型，可为 null | ✅ | ✅ | ✅ | **始终绑定**（N = `args.length - 1`）。位置回退别名；无参数方法不绑定任何 `#p*`（模板引用则 SpEL 返回 null → 文本 `null`）。 |
| `#<参数名>` | 同对应实参；运行时类型，可为 null | ✅（若可发现） | ✅（若可发现） | ✅（若可发现） | 通过 `DefaultParameterNameDiscoverer` 发现：优先最具体实现方法（`AopUtils.getMostSpecificMethod`），其次当前调用方法（JDK 代理下为接口方法）。发现不到时该名字不绑定，只能使用 `#p{i}`；不会抛异常。 |
| `#result` | 被拦截方法返回值；`Object`（基本类型自动装箱，`void`/返回 null 时为 null） | ❌ | ✅ | ❌ | 仅 success 阶段绑定。`{#result}` 对 POJO/数值通过 Spring 转换服务 `toString()` 渲染；null 渲染为文本 `null`。before/error 引用时为 SpEL 未定义变量 → 文本 `null`（不告警）。 |
| `#error` | 被拦截方法抛出的原始 `Throwable` 实例（与最终重抛的是同一实例） | ❌ | ❌ | ✅ | 仅 error 阶段绑定。`{#error}` 渲染为 `Throwable.toString()`（如 `java.lang.IllegalStateException: boom`）；可写 `{#error.message}` 访问消息属性（消息为 null 时属性返回 null → 文本 `null`）。 |
| `#errorMsg` | `String`：`error.getMessage()`；若为 null，回退 `error.getClass().getSimpleName()`（匿名类 simpleName 为空时回退 `getName()`） | ❌ | ❌ | ✅ | 仅 error 阶段绑定。避免无消息异常在日志中出现 `null`；提供 `#error` 仍可拿到完整异常对象。 |
| `LogRecordContext.put(k, v)` 写入的 key | 业务写入值；任意类型 | ✅（调用前已写入的值） | ✅（含方法执行期间写入的值） | ✅（含抛异常前已写入的值） | 不是注解变量，但等价于模板变量 `#k`。每次 `safeLog` 时合并当前帧，因此 before 看不到方法内部才 put 的值，success/error 能看到。 |

**命名论证**：
- `#result` 与 success 模板语义直接对应（方法返回值），短且符合主流日志组件（如 mzt-biz-log 等）的约定；相比 `#ret`/`#returnValue` 更简洁。
- `#error` 与注解属性 `error` 同名，语义即“异常对象”；`#errorMsg` 明确是字符串消息，避免使用 `#message`（容易与方法参数 `message`、日志框架概念混淆）。
- 预留名只有 `result`、`error`、`errorMsg` 三个，冲突面小；冲突规则见下。

**变量优先级（从高到低）**：
1. **阶段变量**：success 的 `result`，error 的 `error`、`errorMsg`（每次 `safeLog` 合并 context 之后再设置，因此覆盖同名 context 与参数）。
2. **`LogRecordContext` 当前帧条目**（保持现有行为：现有 `LogRecordAspect.log()` 在参数之后把 context 条目 `setVariable`，context 覆盖参数）。
3. **方法参数**（`#p{i}` 与可发现的 `#<参数名>`）。

**冲突示例（需在文档/测试中固定）**：
- 方法参数名为 `result`：before/error 阶段 `#result` 是参数值；success 阶段 `#result` 是方法返回值（阶段变量覆盖参数）。
- `LogRecordContext.put("operator", ...)` 与方法参数 `operator` 同名：模板 `{#operator}` 取 context 值（沿用现状）。
- `LogRecordContext.put("result", ...)` 在 success 阶段：`#result` 仍为方法返回值（阶段变量优先）。

**未定义变量规则**：`#foo` 未绑定（拼写错误、该阶段不可用、无参数时的 `#p0`）→ SpEL 求值为 null → 渲染文本 `null`，不告警（保持 SpEL 默认语义与现状；避免可选 context 值缺失时整条模板回退）。若对 null 做属性访问（`{#foo.bar}`）或访问不存在属性（`{#orderInfo.missing}`），SpEL 抛 `SpelEvaluationException` → 按“SpEL 求值失败”处理：WARN + 回退原始模板。

### 2.4 各场景行为规范

#### 2.4.1 代理与注解解析（需求 2）

| 场景 | 当前行为 | P0 行为 |
|---|---|---|
| CGLIB 代理 + `@LogRecord` 在实现类方法 | 可工作（前提：实现类有 LocalVariableTable 或参数名可发现） | 正常工作；注解取实现方法。 |
| JDK 代理 + `@LogRecord` 在实现类方法 | 代理能创建，但 `MethodSignature.getMethod()` 是接口方法：参数名 NPE（L49）或注解 null NPE（L58 → OperationSource L15），业务方法不执行 | 切点用 `AopUtils.getMostSpecificMethod` 解析到实现方法注解；参数名优先取实现方法；正常记录 before/success/error。 |
| JDK 代理 + `@LogRecord` 在接口方法 | 切点不匹配，Bean 不被代理，静默无日志 | 自定义 `LogRecordPointcut` 匹配接口方法注解；注解从接口方法解析；正常记录。 |
| CGLIB 代理 + `@LogRecord` 在接口方法 | 切点不匹配，Bean 不被代理，静默无日志 | 切点遍历 `ClassUtils.getAllInterfacesForClassAsSet(targetClass)` 查找同签名接口方法；正常记录。 |
| 接口与实现类方法同时标注 | 均失败（见上） | **实现类方法优先**（最具体方法优先），忽略接口注解；可预测。 |
| 参数名发现 | `LocalVariableTableParameterNameDiscoverer` 对接口方法恒为 null；缺失即 NPE | `DefaultParameterNameDiscoverer`（`-parameters` → `StandardReflectionParameterNameDiscoverer`；调试信息 → `LocalVariableTableParameterNameDiscoverer`；Kotlin 反射）；顺序：最具体实现方法 → 当前方法 → 均无则仅 `p0..pN`。**绝不 NPE**。 |
| 接口存在重载方法 | — | 按 `方法名 + 参数类型数组` 精确匹配接口方法；泛型桥接/擦除导致类型不一致时可能匹配不到接口注解（边界，P1 改进）；实现方法上的注解不受影响。 |
| 注解在 `private`/`final`/`static` 方法或同类自调用 | Spring AOP 本身无法拦截 | 保持不拦截；文档明确边界（非 P0 修复项）。 |
| 注解存在但三个模板全为空白 | 仍 open 上下文、构建 EvaluationContext | 直接 `invocation.proceed()`，不 open 上下文、不产生日志、不改变异常行为。 |

> 测试报告缺陷 6 补充：Spring Boot 2.x 默认 `spring.aop.proxy-target-class=true`（CGLIB）且 Maven 默认 `debug=true`，会掩盖 JDK 代理/参数名缺失问题；但 CGLIB 下接口方法注解同样不被 `@annotation` 切点匹配（P0-04），且显式配置 JDK 代理时必现 NPE（P0-02/P0-03）。因此测试矩阵必须同时覆盖 JDK/CGLIB 与接口/实现类注解四种组合（3.3 R2-01..R2-04）。

#### 2.4.2 参数名缺失场景（需求 2）

| 编译条件 / 调用形态 | 可发现的参数名 | P0 绑定结果 | 模板 `{#orderNo}` | 模板 `{#p0}` |
|---|---|---|---|---|
| 有 `-parameters`（Spring Boot Maven 默认开启） | 反射 `MethodParameters` 可得 | 真实名 + `p0..pN` | 参数值 | 参数值 |
| 无 `-parameters`，有调试信息（`-g` / Maven 默认 `debug=true`） | 实现类方法有 LocalVariableTable；接口方法无 | 真实名（取最具体实现方法）+ `p0..pN` | 参数值 | 参数值 |
| 无 `-parameters`，无调试信息（`-g:none`） | null | 仅 `p0..pN` | `null`（不抛异常、不告警） | 参数值 |
| 无参数方法 | 空数组/ null | 不绑定任何参数变量 | `null` | `null` |
| 发现数组长度 < 实参数（异常情况） | 不足部分为 null | 缺失下标用 `p{i}`；其余用发现名 | 视是否命中 | 参数值 |

> 说明：真实参数名缺失时模板 `{#orderNo}` 渲染 `null` 是“变量未定义”规则的必然结果；需要跨编译条件稳定的模板应使用 `#p0`，或在构建中开启 `-parameters`（Spring Boot 默认已开）。P0 不尝试从字节码/注解猜测参数名。

#### 2.4.3 成功/异常模板与重抛（需求 1）

| 场景 | P0 行为 |
|---|---|
| 方法正常返回 `v`，success 模板含 `{#result}` | 绑定 `#result = v` 后渲染并 `log.info("{}", rendered)`；返回 `v` 本身（不改变返回值）。`void` 方法 `v = null` → 文本 `null`。 |
| 方法抛异常 `ex`（`Exception` 子类） | 进入 error 分支：绑定 `#error = ex`、`#errorMsg = message 或类名`，渲染 error 模板并 `log.info`；随后 `throw ex`（**同一实例、同一类型**，不包装）。 |
| 方法抛 `Error`（如 `AssertionError`） | 同样进入 `catch (Throwable)`：渲染 error 模板后 `throw` 同一 `Error` 实例（当前实现只 catch `Exception`，会漏 error 日志）。 |
| error 模板为空/空白 | 不渲染 error 日志；异常仍原样重抛。 |
| error 模板语法错误 / SpEL 失败 / 函数失败 | `ParseService` 返回原始 error 模板字符串并 WARN；`safeLog` 以原始模板 `log.info`；原始业务异常仍原样重抛（日志失败绝不替换异常）。 |
| before 模板失败（语法/SpEL/函数/意外异常） | `safeLog` 吞掉异常并 WARN，继续执行 `proceed()`；业务结果不受影响。 |
| success 模板失败（含 `ParseService` 意外抛 RuntimeException） | `safeLog` 吞掉异常并 WARN，记录原始模板（或渲染结果若已生成）；**方法返回值正常返回**，不会进入 error 分支（修复 P0-06）。 |
| error 模板渲染期间 `safeLog` 自身意外抛异常（如 mock 抛错） | `safeLog` 捕获 `Exception`，WARN；`throw ex` 仍执行，原业务异常保留。 |
| 方法抛异常且 `before` 已记录 | before 日志保留；error 日志追加；返回给调用方仍为原异常实例。 |
| 返回值/异常对象 `toString()` 抛异常 | 在 SpEL 转换/渲染阶段抛出，被 `ParseService`/`safeLog` 捕获 → WARN + 回退原始模板；业务结果/异常不受影响。 |

#### 2.4.4 上下文栈（需求 3）

| 场景 | P0 行为 |
|---|---|
| 外层 `@LogRecord` 调用内层 `@LogRecord` | 外层 `open` 帧 A，内层 `open` 帧 B；内层日志只读 B（看不到 A 的 put），内层 `close` 弹 B 后外层日志读 A（看不到 B 的 put）；互不污染。 |
| 嵌套调用同一 key | 内层写自己的 B，外层 A 中的同名值不变。 |
| 内层抛异常 | 内层 error 日志使用 B → 内层 `finally` 弹 B → 外层 catch 收到同一异常，error 日志使用 A → 外层 `finally` 弹 A → 原异常继续上抛；栈深度回到调用前。 |
| 外层/内层 before、success、error 任意阶段抛异常（含日志渲染异常） | 由 `try/finally` 保证当前帧必然 `close`；外层帧不受影响。 |
| 空栈 `get()` | 返回 `Collections.emptyMap()`（不可变空 Map），不抛异常。 |
| 空栈 `put(k,v)` | 不抛异常；记录 WARN（`LogRecordContext` 无活动上下文，写入被忽略）。 |
| 空栈 `close()` | 不抛异常；DEBUG 级别记录（防御性，允许重复 close）；空栈时执行 `ThreadLocal.remove()`，避免线程池线程残留空 Deque。 |
| `open()`/`close()` 多次配对 | `open` push 新 `HashMap`；`close` pop 当前帧；栈空时 `close` 无操作；栈空时 `close` 会 `ThreadLocal.remove()`，避免线程池线程长期持有。 |
| 子线程/线程池 | 使用普通 `ThreadLocal`（不继承、不提供 `childValue`）：子线程看不到父线程上下文，子线程 `put` 不影响父线程，子线程 `open`/`close` 不会改变父线程栈，子线程 `close` 不会弹父线程帧（修复 P0-10）。`@Async` 方法自己的 `@LogRecord` 会创建独立帧；如需跨线程传播，P1 通过 `TaskDecorator` 显式复制。若产品要求保留继承语义，见 2.5.4 的 `childValue` 深拷贝方案（P0 不采用）。 |
| 线程池复用 | 每次拦截成功/异常均弹帧并在空栈时 `remove`；下一个任务不会看到上一个任务的残留值。 |
| 直接调用 `LogRecordContext.get().put(...)` | 空栈返回不可变 Map，直接 put 会 `UnsupportedOperationException`；这是有意的 API 引导（应使用 `LogRecordContext.put`）。非空栈返回当前帧 Map（保持兼容，但文档建议只读）。 |

#### 2.4.5 解析与函数（需求 4）

| 场景 | 输入示例 | P0 行为 |
|---|---|---|
| 模板为 null | `getExpression(null, ctx)` | 原样返回 `null`；不解析、不告警、不抛异常（修复 P0-14）。 |
| 模板为 `""` / 纯空白 | `getExpression("", ctx)` / `"   "` | 原样返回输入字符串；不解析、不告警（不再返回 `"<EOF>"`）。切面层 `hasText` 本就跳过空白模板。 |
| 纯文本中的字面量 `#`/`(`/`)`/`}`、单英文单词 | `"plain"`、`"100% 完成 (ok)"`、`"文本}"`、`"订单(123)已生成"`、`"订单#123"` | **P0 不支持字面量**（已确认，放 P1 语法 v2）：ANTLR 语法错误或 EOF 校验失败 → WARN + 返回**整条原始模板**；不再静默截断（`"100% 完成 (ok)"` 不再变成 `"100% 完成 "`），但每次调用会 WARN；`"plain"` 输出原文本 `"plain"` 且 WARN。 |
| 纯文本无特殊字符 | `"开始生成订单"`、`"开始  生成\t订单\n第二行"` | 合法 `STR` + `WS` 解析：空格保留在 `STR`，Tab/换行被 `WS` 跳过 → `"开始生成订单"`、`"开始  生成订单第二行"`；无 WARN（保持现状）。 |
| 正常模板 | `订单号: {#orderNo} 已生成` | 正常渲染 `订单号: 123 已生成`。 |
| 语法错误（词法/语法/未闭合/空 `{}`/带空格 `{ #x }`） | `订单号: {#orderNo`、`x={}y`、`{ #orderNo }`、`x={fn({#x})` | 捕获后 WARN（含模板与原因），**返回原始模板字符串**；不向 stderr 输出 ANTLR 错误；不抛异常；不挂死。 |
| 畸形但曾导致死循环 | `x={#orderNo + '!'}`、`x={#orderNo ?: 'a'}` | `BailErrorStrategy` 立即抛 `ParseCancellationException` → WARN + 原样返回；耗时 < 1s（实测开启 bail 后 0–67ms）。 |
| 尾随无法解析内容（含 `{` 或无 `{`） | `x={#orderNo}}`、`100% (ok) {#x}`、`文本} {#x}`、`订单#123 {#x}`、`订单(123)已生成`、`文本}` | EOF 校验失败 → WARN + 原样返回完整模板（修复静默截断；不再输出 `x=123`、`订单` 或截断文本）。 |
| 函数实参内空白/花括号内空白 | `{fn( {#x} )}`、`{ #x }`、`{#x }` | P0 已知限制：ANTLR 词法/语法报错（空格被识别为 `STR`/参数名不匹配）→ WARN + 返回原模板；不截断、不挂死。P1 grammar v2 支持。 |
| SpEL 求值失败 | `{#orderInfo.missing.deep}`、`{#orderInfo.id}`（orderInfo=null）、`{#orderNo +}` | WARN（含表达式与原因）+ 返回**整条**原始模板（不保留部分渲染结果）。 |
| SpEL 未定义变量 | `{#missing}`、`{#result}`（before 阶段） | 不告警；按 SpEL 语义 null → 渲染文本 `null`。 |
| 函数已注册 | `{searchSendInfo({#orderInfo.id})}` | 调用 `apply`，返回结果替换整个 `{...}`；`apply` 返回 null 按失败处理（见下）。 |
| 函数未注册 | `x={unknownFn({#orderNo})}` | WARN（含函数名）+ 返回整条原始模板 `x={unknownFn({#orderNo})}`；不再静默输出 `x=123`。 |
| 无任何 `IParseFunction` Bean | 自动配置注入空列表 | `ParseFunctionFactory` 空 Map，`getFunction` 返回 null（不 NPE）；不含函数调用的模板正常渲染；含函数调用的模板按“未注册函数”回退原模板 + WARN。 |
| 函数 `apply` 抛异常 | `apply` 抛 `IllegalStateException` | WARN（含函数名）+ 返回整条原始模板；不向外抛。 |
| 函数 `apply` 返回 null | `apply` 返回 null | 视为函数失败：WARN（含函数名）+ 返回整条原始模板。 |
| 函数名为 null/空白 | 注册时 `functionName()` 返回 null/"" | 跳过注册（DEBUG 记录），不进入 Map；模板调用时按未注册处理。 |
| 函数名重复 | 两个 Bean 同名 | 后注册者覆盖前者（保持现有 `put` 行为）+ WARN（含函数名）。 |
| 模板字符串含空格/Tab/换行 | `"开始  生成\t订单\n第二行"`、`"开始\t{#x}"` | 保持现有语法：空格保留在 `STR`，Tab/换行被 `WS` 跳过（`"开始  生成订单第二行"`、`"开始1"`）；无特殊字符时不告警。P0 不改语法，仅文档说明；P1 语法 v2 统一空白规则。 |
| 模板含字面量 `#`、`(`、`)`、`}` | `"订单(123)已生成"`、`"订单#123"`、`"文本}"`、`"x={#orderNo}}"`、`"100% (ok) {#x}"` | **P0 不支持字面量**：词法 token 冲突/EOF 校验失败 → WARN + 回退整条原模板（不再是截断）；P1 语法 v2 支持纯文本字面量。 |
| Map 参数属性访问 | `{#m.k}` | `StandardEvaluationContext` 未注册 `MapAccessor` → SpEL 失败 → 回退原模板 + WARN；P1 注册 `MapAccessor` 或语法支持下标。 |
| 渲染缓存 | 同一模板多次调用 | P0 不缓存（见 2.5.7）；每次解析。 |

#### 2.4.6 Starter 自动配置（需求 2 的基础）

| 场景 | 当前行为 | P0 行为 |
|---|---|---|
| 消费方启动类在 `org.github.hoorf` 包下（demo） | 组件扫描碰巧发现 `LogRecordAspect`/`ParseService`，可用 | 自动配置显式注册 `ParseService` 与 advisor；`@ConditionalOnMissingBean` 允许覆盖；不再依赖扫描。 |
| 消费方启动类在其它包（真实使用场景） | 无切面、无 `ParseService`，`@LogRecord` 静默失效 | 自动配置注册全部所需 Bean，`@LogRecord` 生效。 |
| 无任何 `IParseFunction` Bean | 上下文可启动，但 `getFunction` NPE | 上下文启动；空工厂；函数模板回退原模板 + WARN。 |
| 用户自定义 `ParseFunctionFactory`/`ParseService`/同名 advisor | 可能重复或未生效 | `@ConditionalOnMissingBean` 按类型/名称退让；用户 Bean 生效。 |
| `spring.aop.auto=false` 或排除 AOP 自动配置 | 切面不生效 | 仍不生效（框架前提）；README/文档说明。 |

### 2.5 关键实现要点（java-dev 对照实施）

#### 2.5.1 自动配置与 Bean 注册

`LogRecordProxyAutoConfiguration` 改为：

```java
@Configuration(proxyBeanMethods = false)
public class LogRecordProxyAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ParseFunctionFactory parseFunctionFactory(ObjectProvider<IParseFunction> parseFunctions) {
        return new ParseFunctionFactory(parseFunctions.orderedStream().collect(Collectors.toList()));
    }

    @Bean
    @ConditionalOnMissingBean
    public ParseService parseService(ParseFunctionFactory parseFunctionFactory) {
        return new ParseService(parseFunctionFactory);
    }

    @Bean
    @ConditionalOnMissingBean(name = "logRecordAdvisor")
    public Advisor logRecordAdvisor(ParseService parseService) {
        return new DefaultPointcutAdvisor(new LogRecordPointcut(), new LogRecordAspect(parseService));
    }
}
```

要点与理由：
- **已确认（6.1 第 6 条）：P0 必须把 `ParseService` 与 `logRecordAdvisor` 纳入 `LogRecordProxyAutoConfiguration`**，`@ConditionalOnMissingBean` 退让；advisor 按 name（`logRecordAdvisor`）退让。
- 用 `ObjectProvider<IParseFunction>` 而非 `@Autowired List<IParseFunction>`：无 Bean 时得到空流、支持 `@Order` 排序、避免字段注入；`ParseFunctionFactory(List)` 签名不变。
- advisor 的 `@ConditionalOnMissingBean` **必须按 name**（`logRecordAdvisor`）而不是按类型 `Advisor`：容器中通常已有事务等其它 `Advisor`，按类型会导致本 Bean 被错误跳过。
- `ParseService` 移除 `@Service`（或保留但由 `@ConditionalOnMissingBean` 退让）；`LogRecordAspect` 移除 `@Aspect`/`@Component`。这样 starter 的 Bean 完全由自动配置提供，不再依赖消费方包扫描；demo 的 `org.github.hoorf` 扫描也不会重复注册。保留 `LogRecordAspect` 类名与 logger 名。
- `spring.factories` 继续注册 `LogRecordProxyAutoConfiguration`（Boot 2.6.2 有效）；Boot 2.7+/3.x 的 `AutoConfiguration.imports` 兼容放 P1。
- `ParseService` 构造：
  ```java
  @Service
  public class ParseService {
      private final ParseFunctionFactory functionFactory;
      public ParseService() { this(null); }
      @Autowired
      public ParseService(ParseFunctionFactory functionFactory) { this.functionFactory = functionFactory; }
      // functionFactory == null 时按空工厂处理，不抛异常
  }
  ```
  若保留 `@Service`，需注意 `@Autowired` 构造在无 `ParseFunctionFactory` Bean 的独立测试上下文中会失败；测试应显式 `new ParseService(factory)` 或注册 Bean。推荐直接 `new ParseService(new ParseFunctionFactory(Collections.emptyList()))` 做单测。

#### 2.5.2 切点与拦截器（替代 `@Aspect` 的原因）

**为什么不用 AspectJ 表达式**：Spring AOP 的 `@annotation(...)` 按目标类方法匹配，接口方法上的注解匹配不到（P0-04 实测）；`AnnotationMatchingPointcut` 只检查传入的单个 `Method`，无法同时覆盖“JDK 代理下实现类注解”和“CGLIB 下接口注解”。自定义 `StaticMethodMatcherPointcut` 同时拿到 `method` 与 `targetClass`，可显式解析三处注解并复用给拦截器。

`LogRecordPointcut`：

```java
public class LogRecordPointcut extends StaticMethodMatcherPointcut {
    @Override
    public boolean matches(Method method, Class<?> targetClass) {
        return findAnnotation(method, targetClass) != null;
    }

    public static LogRecord findAnnotation(Method method, Class<?> targetClass) {
        Method specific = (targetClass != null)
                ? AopUtils.getMostSpecificMethod(method, targetClass) : method;
        LogRecord annotation = lookup(specific);
        if (annotation != null) return annotation;
        if (specific != method) {
            annotation = lookup(method);
            if (annotation != null) return annotation;
        }
        if (targetClass != null) {
            for (Class<?> iface : ClassUtils.getAllInterfacesForClassAsSet(targetClass)) {
                Method ifaceMethod = ReflectionUtils.findMethod(
                        iface, method.getName(), method.getParameterTypes());
                annotation = lookup(ifaceMethod);
                if (annotation != null) return annotation;
            }
        }
        return null;
    }

    private static LogRecord lookup(Method method) {
        return method == null ? null
                : AnnotatedElementUtils.findMergedAnnotation(method, LogRecord.class);
    }
}
```

- `AopUtils.getMostSpecificMethod(method, targetClass)`：处理 JDK 代理接口方法 → 实现方法，以及 CGLIB/桥接方法解析；Spring 自带工具，避免手写。
- `AnnotatedElementUtils.findMergedAnnotation`：相比 `Method.getAnnotation` 支持组合注解与 `@AliasFor` 合成属性（当前注解虽未用 `@AliasFor`，但为后续扩展留路；P0 不改变注解 target）。
- `ClassUtils.getAllInterfacesForClassAsSet` + `ReflectionUtils.findMethod`：覆盖 CGLIB 下“只在接口方法上标注”的场景。
- 实测验证（临时探测程序，未提交）：上述 `LogRecordPointcut` + `MethodInterceptor` + `DefaultPointcutAdvisor` 在 `proxyTargetClass=false` 与 `true` 两种配置下，`implAnnotated`、`ifaceAnnotated`、`bothAnnotated` 三类 Bean 全部被正确代理并渲染。

`LogRecordAspect`（保留类名，实现 `MethodInterceptor`）：

```java
@Slf4j
public class LogRecordAspect implements MethodInterceptor {
    private final ParseService parseService;
    private final ParameterNameDiscoverer parameterNameDiscoverer;

    public LogRecordAspect(ParseService parseService) {
        this(parseService, new DefaultParameterNameDiscoverer());
    }
    public LogRecordAspect(ParseService parseService, ParameterNameDiscoverer discoverer) {
        this.parseService = parseService;
        this.parameterNameDiscoverer = discoverer;
    }

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        Method method = invocation.getMethod();
        Object target = invocation.getThis();
        Class<?> targetClass = (target != null)
                ? AopUtils.getTargetClass(target) : method.getDeclaringClass();

        LogRecord annotation = LogRecordPointcut.findAnnotation(method, targetClass);
        if (annotation == null) {
            return invocation.proceed();
        }
        LogRecordOperationSource source = new LogRecordOperationSource(annotation);
        if (!source.hasAny()) {
            return invocation.proceed();
        }

        Method specificMethod = AopUtils.getMostSpecificMethod(method, targetClass);
        StandardEvaluationContext context =
                buildEvaluationContext(invocation.getArguments(), method, specificMethod);

        LogRecordContext.open();
        try {
            if (source.hasBefore()) {
                safeLog(source.getBefore(), context, Phase.BEFORE, null, null);
            }
            Object result;
            try {
                result = invocation.proceed();
            } catch (Throwable ex) {
                if (source.hasError()) {
                    safeLog(source.getAfterError(), context, Phase.ERROR, null, ex);
                }
                throw ex;                       // 同一实例、同一类型
            }
            if (source.hasSuccess()) {
                safeLog(source.getAfterSuccess(), context, Phase.SUCCESS, result, null);
            }
            return result;
        } finally {
            LogRecordContext.close();           // open 之后必然配对
        }
    }
}
```

`safeLog` 与辅助方法：

```java
private enum Phase { BEFORE, SUCCESS, ERROR }

private void safeLog(String template, StandardEvaluationContext context,
                     Phase phase, Object result, Throwable error) {
    String rendered = template;
    try {
        // 1. 合并上下文（context 覆盖参数）
        LogRecordContext.get().forEach(context::setVariable);
        // 2. 绑定阶段变量（阶段变量覆盖 context/参数）
        if (phase == Phase.SUCCESS) {
            context.setVariable("result", result);
        } else if (phase == Phase.ERROR) {
            context.setVariable("error", error);
            context.setVariable("errorMsg", errorMessage(error));
        }
        // 3. 渲染（ParseService 自身保证模板问题不抛异常；此处再兜底意外异常）
        rendered = parseService.getExpression(template, context);
    } catch (Exception e) {
        log.warn("LogRecord render failed, fallback raw template=[{}], reason={}",
                template, e.toString());
        log.debug("LogRecord render failure detail", e);
        rendered = template;
    }
    try {
        log.info("{}", rendered);               // 保持 README 样例的日志格式
    } catch (Exception e) {
        // 日志后端异常不得影响业务；无法再记录时直接忽略
    }
}

private static String errorMessage(Throwable error) {
    if (error == null) return "";
    String msg = error.getMessage();
    if (msg != null) return msg;
    String simple = error.getClass().getSimpleName();
    return simple.isEmpty() ? error.getClass().getName() : simple;
}
```

`buildEvaluationContext`：

```java
private StandardEvaluationContext buildEvaluationContext(
        Object[] args, Method method, Method specificMethod) {
    StandardEvaluationContext context = new StandardEvaluationContext();
    Object[] actualArgs = (args == null) ? new Object[0] : args;
    String[] names = discoverQuietly(specificMethod);
    if (names == null && specificMethod != method) {
        names = discoverQuietly(method);
    }
    for (int i = 0; i < actualArgs.length; i++) {
        context.setVariable("p" + i, actualArgs[i]);          // 位置别名始终绑定
        if (names != null && i < names.length && StringUtils.hasText(names[i])) {
            context.setVariable(names[i], actualArgs[i]);     // 真实名可用时同时绑定
        }
    }
    return context;
}

private String[] discoverQuietly(Method m) {
    try {
        return parameterNameDiscoverer.getParameterNames(m);
    } catch (Exception e) {
        log.warn("Parameter name discovery failed for {}, fallback to p0..pN", m, e);
        return null;
    }
}
```

要点：
- `LogRecordContext.open()` 在 `buildEvaluationContext` 之后、任何可能抛异常的操作之前，并且后续全部包在 `try/finally` 中；`buildEvaluationContext` 本身无业务副作用、不依赖上下文。
- 业务 `proceed()` 单独 `try/catch (Throwable)`，catch 内只做受保护的 error 日志，然后 `throw ex`；Java 的 `throws Throwable` 签名保证同实例重抛（无需包装）。
- `safeLog` 内层 `try/catch (Exception)`：模板渲染问题在 `ParseService` 内已转为 WARN + 原模板；这里只兜底 `ParseService` 自身/日志合并的意外 `RuntimeException`，保证“日志永远不改变业务结果/异常”。
- `log.info("{}", rendered)` 使用参数化占位，logger 名保持 `org.github.hoorf.logger.aop.LogRecordAspect`（README 样例输出第 51–52 行一致）。
- 未绑定 `#result`/`#error` 时 `context` 不设变量：SpEL 返回 null，`visitParam` 返回 null，`StringBuilder.append((String) null)` 输出 `"null"`，与现状一致。
- 线程安全：每次调用新建 `StandardEvaluationContext` 与 `LogRecordOperationSource`；`LogRecordAspect` 无可变实例状态（`ParameterNameDiscoverer` 为线程安全实现；`DefaultParameterNameDiscoverer` 内部各 discoverer 线程安全）。
- 清理测试报告缺陷 8：`MethodExecuteResult` 不再参与流程（删除 `around` 中 L57 构造后 L68 立即覆盖的死赋值及未使用 `msg` 字段）；类本身保留并标 `@Deprecated` 以免破坏外部引用。注解解析使用 `AnnotatedElementUtils.findMergedAnnotation`，为组合注解留出扩展点。

#### 2.5.3 参数名发现

- 选型：`new DefaultParameterNameDiscoverer()`（Spring 5.3 自带），顺序为 `StandardReflectionParameterNameDiscoverer`（读 `MethodParameters`，即 `-parameters`）→ `LocalVariableTableParameterNameDiscoverer`（读调试信息 `LocalVariableTable`）→ Kotlin 反射。理由：
  - 现有 `LocalVariableTableParameterNameDiscoverer` 只认 `LocalVariableTable`，接口抽象方法没有 Code 属性，永远 null（P0-02）；且该实现在 Spring 6 已被移除，换 `DefaultParameterNameDiscoverer` 同时为升级留路。
  - 不引入新依赖，无需改 pom。
- 发现顺序：先最具体实现方法（`AopUtils.getMostSpecificMethod(method, targetClass)`），为空再试当前调用方法（JDK 代理下为接口方法）。原因：实现类通常由 Maven 编译带调试信息/LVT，可拿到真实名；接口方法在仅 `-parameters` 时也可拿到。
- 空安全：`getParameterNames` 返回 null、数组长度不足、元素为 null/空白，全部按 `p{i}` 处理；`args` 为 null 按空数组处理；绝不出现 `parameterNames.length` NPE。`getParameterNames` 自身若抛异常（异常字节码/反射限制），捕获后按“发现失败”回退 `p{i}`，不得阻断业务方法执行。
- 绑定策略：`p{i}` 始终绑定；真实名非空时同时绑定（即使真实名等于 `result`/`error`/`errorMsg` 也先绑定，阶段变量在 success/error 阶段覆盖，见 2.3 优先级）。
- 可测试性：`LogRecordAspect` 提供接收 `ParameterNameDiscoverer` 的构造（或包级 setter），单测可注入返回 null 的 stub 验证回退 `p0..pN`。

#### 2.5.4 上下文 `LogRecordContext`

```java
@Slf4j
public final class LogRecordContext {
    private static final ThreadLocal<Deque<Map<String, Object>>> CONTEXT =
            ThreadLocal.withInitial(ArrayDeque::new);

    public static Map<String, Object> get() {
        Deque<Map<String, Object>> stack = CONTEXT.get();
        return stack.isEmpty() ? Collections.emptyMap() : stack.peek();
    }

    public static void put(String key, Object value) {
        Deque<Map<String, Object>> stack = CONTEXT.get();
        if (stack.isEmpty()) {
            log.warn("LogRecordContext.put ignored: no active LogRecord context, key=[{}]", key);
            return;
        }
        stack.peek().put(key, value);
    }

    public static void open() {
        CONTEXT.get().push(new HashMap<>());
    }

    public static void close() {
        Deque<Map<String, Object>> stack = CONTEXT.get();
        if (stack.isEmpty()) {
            log.debug("LogRecordContext.close ignored: context stack is empty");
            CONTEXT.remove();       // 空栈也清理 ThreadLocal
            return;
        }
        stack.pop();
        if (stack.isEmpty()) {
            CONTEXT.remove();       // 线程池场景避免残留空 Deque
        }
    }
}
```

- 选型：`ThreadLocal`（非 `InheritableThreadLocal`）+ `ArrayDeque`（`push/pop/peek` 等价栈，非同步、Java 8 可用）。理由：实测 `InheritableThreadLocal` 让子线程共享同一 Stack/Map（P0-10），造成跨线程污染与错误 pop；P0 不需要隐式跨线程传播（显式传播放 P1）。`ArrayDeque` 不允许 null 元素，但元素是 Map（非 null），Map 内 value 可为 null，不影响。
- 公共签名与 demo 用法 `LogRecordContext.put("operator", "张三")` 完全兼容；`get()` 在空栈时返回不可变空 Map，避免 `LogRecordAspect.log` 空栈异常（P0-09）。
- `open()` 放在拦截器 `try` 之前立即进入 `try`（见 2.5.2），`finally` 必 `close`；嵌套帧天然隔离。
- 兼容性提示：移除 `InheritableThreadLocal` 后，子线程不再自动看到父线程 put 的值（原实现是共享同一 Map 的错误行为）；见第 4 节不兼容点。

**`childValue` 方案评估（响应测试报告缺陷 4）**：

- **P0 决策：使用普通 `ThreadLocal`，不采用 `InheritableThreadLocal`。** 语义：上下文属于当前线程；子线程初始为空栈，`get()` 返回空 Map、`put()` WARN 忽略、`open/close` 只操作子线程自己的栈；子线程 `open/close` 对父线程栈零影响。这是唯一能保证线程池/并发场景不互相污染且行为确定的方案。
- **备选方案（若后续明确要求“创建子线程时继承父上下文快照”）**：保留 `InheritableThreadLocal`，必须覆写 `childValue` 做**深拷贝**，不能返回父引用：

  ```java
  private static final InheritableThreadLocal<Deque<Map<String, Object>>> CONTEXT =
          new InheritableThreadLocal<Deque<Map<String, Object>>>() {
              @Override
              protected Deque<Map<String, Object>> initialValue() {
                  return new ArrayDeque<>();
              }
              @Override
              protected Deque<Map<String, Object>> childValue(Deque<Map<String, Object>> parentValue) {
                  Deque<Map<String, Object>> copy = new ArrayDeque<>();
                  // ArrayDeque 迭代顺序为队首→队尾；逐帧复制 Map，保证子线程与父线程完全隔离
                  for (Map<String, Object> frame : parentValue) {
                      copy.addLast(new HashMap<>(frame));
                  }
                  return copy;
              }
          };
  ```

  该方案仍有三点局限，因此不作为 P0 默认：① 继承只发生在 `new Thread` 创建时刻，线程池线程通常早已创建，拿不到当前请求上下文；② 创建之后父线程再 `put` 的值不会同步到子线程（快照语义），与旧实现“同一 Map 实时共享”不同；③ 每创建一个子线程就复制全部栈帧，成本随帧数与 Map 大小增长。若业务需要跨线程传播，P1 用 `TaskDecorator` 在任务提交时显式捕获快照、任务结束后清理，语义更可控。

#### 2.5.5 `ParseFunctionFactory`

```java
@Slf4j
public class ParseFunctionFactory {
    private final Map<String, IParseFunction> allFunctionMap = new HashMap<>();

    public ParseFunctionFactory(List<IParseFunction> parseFunctions) {
        if (CollectionUtils.isEmpty(parseFunctions)) {
            return;                                  // Map 已初始化为空，不再为 null
        }
        for (IParseFunction function : parseFunctions) {
            if (function == null) continue;
            String name = function.functionName();
            if (!StringUtils.hasText(name)) {
                log.debug("Skip IParseFunction with blank functionName: {}", function.getClass().getName());
                continue;
            }
            if (allFunctionMap.containsKey(name)) {
                log.warn("Duplicate IParseFunction name [{}], later bean overrides earlier", name);
            }
            allFunctionMap.put(name, function);
        }
    }

    public IParseFunction getFunction(String functionName) {
        return allFunctionMap.get(functionName);      // 永不 NPE；未注册返回 null
    }

    public boolean isBeforeFunction(String functionName) {
        IParseFunction function = allFunctionMap.get(functionName);
        return function != null && function.executeBefore();
    }
}
```

- 空列表 / null 列表 / 全部函数名为空 → 空 Map；`getFunction` 返回 null；`isBeforeFunction` 返回 false。
- 重复名保持现有“后者覆盖”语义 + WARN；`StringUtils.hasText` 替代已废弃的 `isEmpty`。
- 构造完成后 Map 只读（不提供修改方法），线程安全；`IParseFunction` 实现自身需线程安全（文档说明）。
- `ParseService` 中查找函数前判空工厂：`IParseFunction fn = (functionFactory == null) ? null : functionFactory.getFunction(name);`。

#### 2.5.6 `ParseService` 解析管线、错误分类与缓存取舍

**处理流程**：

```java
@Service
@Slf4j
public class ParseService {
    private static final ExpressionParser SPEL_PARSER = new SpelExpressionParser();
    private final ParseFunctionFactory functionFactory;

    public ParseService() { this(null); }
    @Autowired
    public ParseService(ParseFunctionFactory functionFactory) {
        this.functionFactory = functionFactory;
    }

    public String getExpression(String template, EvaluationContext evaluationContext) {
        if (!StringUtils.hasText(template)) {
            return template;                       // null/""/空白原样返回，不解析、不告警
        }
        try {
            return getExpression0(template, evaluationContext);
        } catch (TemplateParseException e) {
            log.warn("LogRecord template fallback, template=[{}], reason={}", template, e.getMessage());
            log.debug("LogRecord template parse failure detail", e);
            return template;
        } catch (Exception e) {
            log.warn("LogRecord template fallback, template=[{}], reason=unexpected error: {}",
                    template, e.toString());
            log.debug("LogRecord template unexpected failure detail", e);
            return template;
        }
    }
```

`getExpression0` 的 ANTLR 配置与校验：

```java
private String getExpression0(String template, EvaluationContext evaluationContext) {
    LogTemplateLexer lexer = new LogTemplateLexer(CharStreams.fromString(template));
    lexer.removeErrorListeners();
    CollectingErrorListener errors = new CollectingErrorListener();
    lexer.addErrorListener(errors);

    CommonTokenStream tokens = new CommonTokenStream(lexer);
    LogTemplateParser parser = new LogTemplateParser(tokens);
    parser.removeErrorListeners();
    parser.addErrorListener(errors);
    parser.setErrorHandler(new BailErrorStrategy());

    LogTemplateParser.ContentContext content;
    try {
        content = parser.content();
    } catch (ParseCancellationException e) {
        Throwable cause = e.getCause() != null ? e.getCause() : e;
        throw new TemplateParseException("syntax error: " + cause.getClass().getSimpleName()
                + (cause.getMessage() != null ? " " + cause.getMessage() : ""), e);
    }
    if (!errors.isEmpty()) {
        throw new TemplateParseException("syntax error: " + errors.first());
    }
    if (parser.getNumberOfSyntaxErrors() > 0) {
        throw new TemplateParseException("syntax error: " + parser.getNumberOfSyntaxErrors() + " error(s)");
    }
    if (tokens.LA(1) != Token.EOF) {
        throw new TemplateParseException("unexpected trailing token: [" + tokens.LT(1).getText() + "]");
    }
    // visitor 见下；返回结果为空时回退 template
    ...
}
```

- **`BailErrorStrategy`**：首个语法错误立即抛 `ParseCancellationException`，避免默认错误恢复的死循环（P0-13 实测两类模板挂死；开启 bail 后 0–67ms 内失败）。代价是错误位置信息不如恢复模式丰富，但已足够 WARN。
- **移除默认监听**：`removeErrorListeners()` + 自定义 `BaseErrorListener`（收集 `line:charPositionInLine msg`），避免 stderr 噪声；`CollectingErrorListener` 为 `ParseService` 内部静态类即可。
- **EOF 校验**：`tokens.LA(1) != Token.EOF` 捕获尾随非法内容（P0-12 的 `x={#orderNo}}`、`订单(123)已生成`、`订单#123`、`文本}`、`100% 完成 (ok)`、`100% (ok) {#x}` 等），统一 WARN + 回退原模板，不再静默截断。注意：合法模板尾部空格属于 `STR`（token 被消费），尾部换行被 `WS` 跳过，均不会误报；合法纯文本（如 `"开始生成订单"`）由 `STR` 正常解析。
- **已确认不做“无 `{` 快速路径”**：纯文本中的字面量 `#`/`(`/`)`/`}` 与单英文单词在 P0 一律按“语法错误或 EOF 校验失败 → WARN + 返回整条原模板”处理（不截断、不静默支持）；字面量支持与误报消除放 P1 语法 v2（2.5.7）。
- **空串/空白**：入口 `hasText` 已拦截，不走 ANTLR（避免 `"<EOF>"` 与空输入错误）。

Visitor 规则：

```java
@Override
public String visitContent(LogTemplateParser.ContentContext ctx) {
    StringBuilder sb = new StringBuilder();
    for (LogTemplateParser.TemplateContext template : ctx.template()) {
        for (ParseTree child : template.children) {
            if (child instanceof ErrorNode) {
                throw new TemplateParseException("syntax error node: " + child.getText());
            } else if (child instanceof LogTemplateParser.MethodContext) {
                sb.append(visitMethod((LogTemplateParser.MethodContext) child));
            } else if (child instanceof LogTemplateParser.ParamContext) {
                sb.append(visitParam((LogTemplateParser.ParamContext) child));
            } else {
                sb.append(child.getText());
            }
        }
    }
    return sb.toString();
}

@Override
public String visitMethod(LogTemplateParser.MethodContext ctx) {
    String functionName = ctx.methodName().getText();
    IParseFunction function = (functionFactory == null) ? null : functionFactory.getFunction(functionName);
    if (function == null) {
        throw new TemplateParseException("function [" + functionName + "] is not registered");
    }
    String param = visitParam(ctx.param());
    String result;
    try {
        result = function.apply(param);
    } catch (Exception e) {
        throw new TemplateParseException("function [" + functionName + "] failed: " + e, e);
    }
    if (result == null) {
        throw new TemplateParseException("function [" + functionName + "] returned null");
    }
    return result;
}

@Override
public String visitParam(LogTemplateParser.ParamContext ctx) {
    String text = ctx.paramName().getText();
    try {
        return SPEL_PARSER.parseExpression(text).getValue(evaluationContext, String.class);
    } catch (Exception e) {
        throw new TemplateParseException("SpEL [" + text + "] failed: " + e.getMessage(), e);
    }
}
```

- 函数查找先于参数求值：未注册函数直接报“未注册”，不先做无意义的 SpEL；警告信息包含函数名。
- 函数 `apply` 异常/返回 null 都转为 `TemplateParseException` → 整条模板回退 + WARN（含函数名）。`apply` 返回 null 的决定见 2.4.5。
- SpEL 失败（`ExpressionException` 或转换异常）→ 整条模板回退；`visitParam` 返回 null 时 `StringBuilder.append((String)null)` 输出 `"null"`（保留现状）。
- 不在 visitor 内捕获 `TemplateParseException`（让它冒泡到 `getExpression` 统一 WARN + 回退），避免半截渲染结果。
- 若 `visitor.visit(content)` 返回 null（防御）则 `getExpression0` 返回 `template`。

**错误级别与日志格式**：
- 模板/SpEL/函数/语法问题：`WARN`，格式 `LogRecord template fallback, template=[{}], reason={}`；堆栈放 `DEBUG`，避免用户模板写错时刷 ERROR 堆栈（P0-17）。
- 意外内部异常（非 `TemplateParseException` 的 `Exception`）：`WARN`（或 ERROR）+ 原因；无论级别都返回原模板、不向外抛。统一用 WARN 便于“不向外抛异常并告警”的验收。
- `ParseService` 不吞 `Error`（`StackOverflowError` 等属于严重故障；P1 可加模板长度上限）。
- 针对测试报告缺陷 9：彻底移除 `log.error("template parse error for {}", e)` 写法（SLF4J 会把唯一 Throwable 当堆栈、消息残留字面量 `{}` 且不含模板）；统一使用上述带 `template=[{}]` 与 `reason={}` 的 WARN 模板。若 java-dev 暂时保留 ERROR 级别，最小修正是 `log.error("template parse error for template=[{}]", template, e)`，但本设计要求 WARN + DEBUG 堆栈。

**`ParseService.cache` 取舍（明确结论）**：
- 现有字段 `Cache<String, Object> cache = CacheBuilder.newBuilder().expireAfterWrite(30, TimeUnit.SECONDS).build();`（L24）**从未被读写**，属于死代码；保留会误导维护者以为有缓存，且 Guava 依赖仅为它和 `LogRecordContext.Maps.newHashMap()` 存在。
- **P0：删除该字段及其 `com.google.common.cache.*`、`TimeUnit` import。** 不缓存渲染结果，因为渲染结果依赖 `EvaluationContext`（方法参数、`LogRecordContext`、`#result`/`#error`），按模板字符串缓存必然串值；30 秒 TTL 对注解静态模板也没有意义。
- 如果后续要优化解析性能，正确缓存对象是**与上下文无关的编译结果**（例如模板 → 节点列表 `List<TemplateNode>`，节点含字面量、参数表达式文本、函数名+参数节点），key 为模板字符串，有界（如 `maximumSize(1024)`）、无短 TTL（注解模板集合有界且不可变）。这需要把 visitor 改成“先编译成节点再求值”，放 P1；P0 先保证正确性。
- `spelExpressionParser` 改为 `private static final ExpressionParser SPEL_PARSER = new SpelExpressionParser();`（`SpelExpressionParser` 可复用、线程安全）；`ParseService` 无可变状态，天然线程安全。
- Guava 依赖 P0 保持不动（`LogRecordContext` 可改用 `new HashMap<>()`，但 pom 不要求改；是否移除 Guava 放 P1）。

#### 2.5.7 模板语法与 README/demo 修正

**P0 语法层决策（响应测试报告缺陷 1、5、7）**：

1. **规范语法**：`{...}` 包裹表达式，`{#var}` / `{#obj.prop}` / `{#a.b.c}` 访问变量，`{fn({#x})}` 调用函数。以**仓库已提交的生成代码** `LogTemplateParser/Lexer`（认 `(`/`)`，token 含 `MO/MC`）为唯一事实来源，与任务描述、`LogTemplateLexerTest` 一致。
2. **P0 不新增 ANTLR 生成插件、不重新生成 Lexer/Parser（已确认）**：当前 pom 无生成配置，生成代码是手写提交的；重新生成风险高（会改变 token 集合与既有测试/行为），且 P0 里程碑目标不包含语法扩展。P0 只做三件事：
   - 同步 `.g4` 回生成代码语义：`LogTemplate.g4` 第 6 行恢复 `method : FO methodName MO param MC FC ;`，第 10–14 行恢复 `MO`/`MC` 与 `STR` 排除集合，**防止后续误用当前 `.g4` 重新生成**（当前 `.g4` 的 `FO...FO...FC FC` 是双花括号版本，与生成代码不一致）；
   - `ParseService` 增加 `BailErrorStrategy` + 移除默认监听 + EOF 校验 + WARN 回退（见 2.5.6；**不做无 `{` 快速路径**）；
   - 修正 README 第 83 行与 demo `OrderController` 第 49 行为 `{searchSendInfo({#orderInfo.id})}`（与 README 第 90 行样例输出对应），并在 README 增补语法限制说明。
3. **P0 已知语法限制（已确认不修，文档声明 + 回退告警；P1 grammar v2 修复）**：
   - 纯文本中的字面量 `#`、`(`、`)`、`}`、`'`：**P0 不支持**；会被词法识别为 `MO/MC/FC/ROOT` 等 token 或触发词法错误，经语法错误/EOF 校验后 → WARN + 返回整条原模板（不截断）；例如 `"100% 完成 (ok)"`、`"文本}"`、`"订单(123)已生成"`、`"订单#123"`、`"100% (ok) {#x}"`、`"文本} {#x}"`。
   - 单个 ASCII 单词（如 `"plain"`）被 `ID` 规则识别 → 语法错误 → WARN + 返回原文本 `"plain"`（文本正确但每次 WARN；P1 修复）。
   - 函数实参内空白 `{fn( {#x} )}`、花括号内空白 `{ #x }`、`{#x }`：空格被识别为 `STR` 或参数名不匹配 → 语法错误 → 回退原模板 + WARN。
   - 标识符仅支持 `[a-zA-Z0-9.]+`（不支持 `_`、`$`、运算符、字符串字面量、下标、三元表达式）；`paramName` 必须以 `#` 开头。
   - 模板中 Tab/换行仍被 `WS` 跳过、空格保留在 `STR`（纯空白模板被 `hasText` 跳过）。
   - `StandardEvaluationContext` 未注册 `MapAccessor`：Map 参数 `{#m.k}` 失败 → 回退原模板 + WARN。
4. **重新生成方案（P1 / 若负责人决定保留双花括号语法时执行）**：
   - 方式 A（推荐）：在 starter pom 增加 `antlr4-maven-plugin`（版本锁定 `4.9.2`，与 `antlr4` runtime 一致），配置 `sourceDirectory` 指向 `src/main/antlr4/org/github/hoorf/logger/antlr`（或把现有 `.g4` 迁到标准目录）、`outputDirectory` 指向 `target/generated-sources/antlr4`、开启 `visitor`；生成包名由 `.g4` 的 `@header {package org.github.hoorf.logger.antlr;}` 控制；构建时生成或生成后提交生成代码需二选一并固定。
   - 方式 B：离线执行 `java -jar antlr-4.9.2-complete.jar -visitor -package org.github.hoorf.logger.antlr -o <dir> LogTemplate.g4`，将生成文件覆盖回 `src/main/java/org/github/hoorf/logger/antlr/`，并提交。需在文档记录命令与版本。
   - 若同时兼容 `{fn({#x})}` 与 `{fn{{#x}}}`：grammar 改为 `method : FO methodName (MO param MC | FO param FC) FC ;` 并保留 `MO/MC`；**不能**直接采用当前磁盘 `.g4`（只支持双花括号）；生成后必须全量跑 `LogTemplateLexerTest`/`LogTemplateParserTest`/`ParseServiceTest`/README 样例。
   - 语法 v2 建议一并修复缺陷 7：把 `ID` 限定在表达式上下文（lexer mode 或 parser 引导）、`STR` 包含普通标点与空白、`WS` 在函数实参内跳过、支持 `_`/`$`/运算符/字符串/下标/`MapAccessor`；同步更新全部 `_knownLimitation` 断言。
5. 不改变 `LogTemplateLexerTest` 使用的 `{searchOrderNo({#orderId})}` 语法；测试工程师可将其从打印升级为断言。

### 2.6 兼容性 / 行为变更汇总

| 项目 | 现状 | P0 变更 | 是否兼容 README |
|---|---|---|---|
| `@LogRecord` 属性 | before/success/error | 不变 | 是 |
| 模板语法 | 生成代码为 `{fn({#x})}`；`.g4`/README/demo 被误改为双花括号 | 统一回 `{fn({#x})}`；修正 README/demo | 修正后与 README 样例输出一致 |
| 正常模板渲染 | 支持 `{#var}`、`{#obj.prop}`、`{fn({#x})}` | 不变（输出逐字符一致） | 是 |
| 日志 logger 名与格式 | `o.g.hoorf.logger.aop.LogRecordAspect`，`log.info("{}", rendered)` | 保留 | 是 |
| 未注册函数 | 静默返回参数值（丢弃函数名） | WARN + 返回原始模板 | README 未涉及 |
| 纯文本中的字面量 `#`/`(`/`)`/`}`、单英文单词 | 截断或误报：`订单(123)`→`订单`、`文本}`→`文本`、`"plain"` 报语法错误并 WARN | 语法错误/EOF 校验 → WARN + 返回**整条原始模板**（不截断；`"plain"` 输出原文本但仍 WARN）；P1 grammar v2 支持字面量/消除误报 | README 未涉及 |
| 含 `{` 模板中的字面量 `#`/`(`/`)`/`}` | 静默截断（如 `x={#x}}`→`x=123`） | EOF/语法校验 → WARN + 返回原始模板（不截断）；P1 grammar v2 支持字面量 | README 未涉及 |
| 含 `{` 模板中函数实参空白/花括号内空白 | 语法错误 → 回退原模板 + WARN | 同左（P0 已知限制，P1 grammar v2 修复） | README 未涉及 |
| SpEL 未定义变量 | 渲染 `"null"` | 不变 | 是 |
| SpEL 求值失败 | ERROR 堆栈 + 整条模板回退 | WARN + 整条模板回退 | 是 |
| 空模板 `""` | 返回 `"<EOF>"`（切面层空白模板会被跳过） | 原样返回 `""` | 是（切面层本来跳过） |
| null 模板 | ERROR 堆栈 + 返回 null | 原样返回 null，无日志 | 是 |
| `LogRecordContext.get()` 空栈 | 抛 `EmptyStackException` | 返回不可变空 Map | 是 |
| `LogRecordContext.put()` 空栈 | 抛 `EmptyStackException` | WARN + 忽略 | 是 |
| `LogRecordContext` 跨线程 | 子线程共享父线程 Stack/Map | 普通 ThreadLocal，不共享 | 变更（原行为是缺陷） |
| `LogRecordAspect` 类型 | `@Aspect @Component`，`around(ProceedingJoinPoint)` | `MethodInterceptor`，无 `@Aspect/@Component`，`invoke(MethodInvocation)` | 内部 API 变化；README 未引用 |
| 自动配置 Bean | 仅 `ParseFunctionFactory`；其余依赖扫描 | 自动注册 `ParseFunctionFactory`/`ParseService`/`logRecordAdvisor`，`@ConditionalOnMissingBean` | 是（demo 仍可用） |
| `MethodExecuteResult` | 切面内部使用 | 保留但 `@Deprecated`，不再使用 | 是 |
| 成功日志异常 | 吞掉返回值并抛日志异常 | 返回业务结果，日志异常仅 WARN | 修复缺陷 |
| `Error` 抛出 | 不记录 error 模板 | 记录 error 模板后原样重抛 | 修复缺陷 |
| 异常重抛 | `Exception` 同实例；error 日志异常可能替换原异常 | 始终同实例同类型；日志异常不替换 | 是（更严格） |

---

## 3. 验收标准与测试矩阵

### 3.1 分需求验收标准

**R1 成功/异常模板变量与原样重抛**
- success 模板可引用 `#result` 并渲染为方法返回值（字符串/数字/POJO 的 `toString()`；null/void → `null`）。
- error 模板可引用 `#error`（`Throwable` 实例，渲染 `toString()`）与 `#errorMsg`（消息；空消息回退类简单名）。
- 方法抛出的任何 `Throwable`（`Exception`、`Error`）均以**同一实例、同一类型**重抛给调用方；不包装、不吞掉、不被日志异常替换。
- before/error 引用 `#result`、before/success 引用 `#error`/`#errorMsg` 时不抛异常，渲染 `null`。
- 成功/失败/前置日志的渲染失败不改变业务返回值与业务异常。

**R2 注解解析健壮性**
- `@LogRecord` 标在实现类方法、接口方法上，在 JDK 动态代理与 CGLIB 代理下都能正确解析并记录日志；两者同时标注时实现类优先。
- 参数名发现不抛 NPE：无 `-parameters` 且无调试信息时使用 `#p0..#pN`；有 `-parameters` 或调试信息时真实名与 `#p0..#pN` 均可用。
- 消费方应用（启动类不在 `org.github.hoorf` 包）通过自动配置即可使用 `@LogRecord`；无自定义 `IParseFunction` Bean 时上下文正常启动。
- `@LogRecord` 现有属性名与默认值不变。

**R3 上下文栈健壮性**
- 嵌套 `@LogRecord` 内外层上下文互不可见、同 key 互不覆盖；内层返回/抛异常后外层帧完整。
- 任意路径（成功、异常、Error、before/success/error 渲染失败）open/close 配对，调用结束后线程上下文栈深度回到调用前。
- 空栈 `get`/`put`/`close` 不抛异常；重复 close 安全。
- 子线程与父线程上下文互不共享：子线程 `get`/`put`/`open`/`close` 均不影响父线程栈与 Map；线程池复用无线程残留。
- 若保留 `InheritableThreadLocal` 的 `childValue` 备选方案，则子线程拿到深拷贝快照，子线程 `open`/`close`/`put` 不影响父线程（P0 默认不采用，见 2.5.4）。

**R4 解析与函数健壮性**
- 无任何 `IParseFunction` Bean 或传入 null/空列表时 `ParseFunctionFactory` 不 NPE（`getFunction` 返回 null，`isBeforeFunction` 返回 false）。
- 模板 null/空白原样返回，无异常无 `<EOF>`。
- 语法错误、EOF 校验失败、SpEL 求值失败、函数未注册/执行异常/返回 null 均 WARN + 返回整条原始模板，不向外抛异常、不向 stderr 打印、不挂死、不静默截断。
- **已确认 P0 不支持纯文本字面量**（`#`/`(`/`)`/`}`/`'`）与单英文单词：`"plain"`、`"100% 完成 (ok)"`、`"文本}"`、`"订单(123)"` 一律 WARN + 返回整条原始模板（不再截断为 `订单`/`100% 完成 `，但每次 WARN）；P1 语法 v2 支持字面量/消除误报。
- P0 已知语法限制（函数实参内空白、花括号内空白、Map 属性、运算符/下标）按 WARN + 原模板回退处理并在 README 声明。
- 未定义变量按 SpEL 语义渲染 `null`（不告警）。
- 移除 `ParseService.cache` 死字段；`ParseService` 无共享可变状态，可并发调用。

**R5 向后兼容**
- README 三个样例（基础属性、对象属性、自定义函数）按修正后的 `{fn({#x})}` 语法渲染出与 README 第 52、72、90 行一致的输出；demo `fireMultiOne` 嵌套示例行为符合预期。
- `@LogRecord` 属性名、模板基本语法、`LogRecordContext.put` 用法、logger 名与日志格式不变。
- 现有 `LogTemplateLexerTest` 仍可运行（或升级为断言）；测试报告中的 `*_knownLimitation` 用例在修复对应缺陷后必须同步改为正确期望（见 3.4）。

### 3.2 测试基础设施建议（给测试工程师）

- 框架：JUnit 5 + AssertJ（`spring-boot-starter-test` 已包含）；建议测试类：
  - `LogRecordContextTest`（纯单元）
  - `ParseFunctionFactoryTest`（纯单元）
  - `ParseServiceTest`（在测试工程师基线 28 用例基础上扩展；架构师工作区原占位测试由基线覆盖）
  - `LogRecordAspectTest`（单元 + Spring AOP 集成：JDK / CGLIB）
  - `LogRecordProxyAutoConfigurationTest` / `LogRecordAutoConfigurationTest`（Boot 上下文/`ApplicationContextRunner`；测试类放在 `org.github.hoorf` 之外包）
  - `LogRecordCompatibilityTest`（README 样例与 demo 行为）
- 基线衔接：测试工程师已有 10 个测试类/102 用例（`test-eng/docs/test-report.md`），新增 P0 用例应优先复用其测试夹具（`SearchNoFunction`、`ListAppender`、`ReflectionTestUtils` 清理 ThreadLocal）。报告第 4 节的 `*_knownLimitation` 用例断言 master 缺陷行为，java-dev 修复后按 3.4 逐条更新断言，不要保留“错误行为锁定”。
- 日志断言：使用 Logback `ListAppender<ILoggingEvent>` 挂到 logger `org.github.hoorf.logger.aop.LogRecordAspect`（断言渲染后的日志内容）与 `org.github.hoorf.logger.parse.ParseService`（断言 WARN 回退）；测试结束 detach，避免互相污染。也可用 Boot 的 `OutputCaptureExtension`，但 ListAppender 更稳定。
- 代理测试：用 `AnnotationConfigApplicationContext` 注册配置类，分别 `@EnableAspectJAutoProxy(proxyTargetClass = false)` 与 `true`；配置类中注册 `ParseFunctionFactory`、`ParseService`、`DefaultPointcutAdvisor(new LogRecordPointcut(), new LogRecordAspect(parseService))` 以及测试 Bean。断言代理类型（`Proxy.isProxyClass` / CGLIB `$$`）和日志输出。
- 自动配置测试：测试类放在**非 `org.github.hoorf` 包**（如 `com.example.logger.consumer`），使用 `ApplicationContextRunner` 或 `SpringApplication`（`WebApplicationType.NONE`）加载 `LogRecordProxyAutoConfiguration`，断言 `LogRecordAspect` 相关 Advisor/`ParseService` 存在且方法被拦截；避免被 starter 内 `SimpleLoggerSpringBootStarterApplication` 的组件扫描干扰。
- 参数名缺失测试：通过 `new LogRecordAspect(parseService, stubDiscovererReturningNull)` 注入 stub，覆盖所有参数缺失分支；如需验证真实字节码，可用 `javax.tools.JavaCompiler` 以 `-g:none` 编译测试夹具到临时目录再反射调用（可选）。
- 挂死防护：畸形模板用例使用 `assertTimeoutPreemptively(Duration.ofSeconds(2), ...)`（JUnit 5），确保 P0-13 回归不会拖死 CI。
- 上下文隔离：测试线程中 `@AfterEach` 循环调用 `LogRecordContext.close()`（空栈安全）清理；跨线程用例显式 `new Thread`/`ExecutorService` 并 join；不要在多个测试间复用未清理的上下文。
- 函数测试夹具：复用/扩展 `SearchNoFunction`（现有测试夹具，`functionName=searchNo`），补充抛异常函数、返回 null 函数、重复名函数。

### 3.3 单元测试用例清单

> 说明：“输入/准备”列给出模板/调用方式/上下文；预期输出均指最终 `log.info` 的渲染文本或可观察行为；“回退原模板”指 `ParseService.getExpression` 返回与入参相同的原始模板字符串且记录 WARN。

#### R1 成功/异常模板变量与原样重抛

| 用例 ID | 类型 | 输入 / 准备 | 预期 |
|---|---|---|---|
| R1-01 | unit | `getExpression("结果={#result}", ctx with result="ok")` | 返回 `结果=ok` |
| R1-02 | unit | ctx `result` 为 POJO（`toString()` 返回固定串） | 渲染为 POJO `toString()` |
| R1-03 | unit | ctx `result=null`；模板 `结果={#result}` | `结果=null` |
| R1-04 | unit | ctx `error=IllegalStateException("boom")`；模板 `错误={#error}` | `错误=java.lang.IllegalStateException: boom` |
| R1-05 | unit | 同上；模板 `消息={#errorMsg}` | `消息=boom` |
| R1-06 | unit | `error=new NullPointerException()`（message null）；`{#errorMsg}` | `消息=NullPointerException`（类简单名） |
| R1-07 | unit | `error=IllegalStateException("boom")`；`{#error.message}` | `boom`；若 message=null → `null` |
| R1-08 | integration | success 模板 `{#result}`，方法返回 `"ret-1"` | 日志 `ret-1`，返回值 `"ret-1"` |
| R1-09 | integration | error 模板 `{#error}` + `{#errorMsg}`，方法抛 `IllegalStateException("boom")` | 日志含 `java.lang.IllegalStateException: boom` 与 `boom` |
| R1-10 | integration | 方法抛 `IllegalStateException` 实例 `ex` | 调用方捕获 `caught`；`assertSame(ex, caught)`；`assertSame(IllegalStateException.class, caught.getClass())` |
| R1-11 | integration | 方法抛 `AssertionError` 实例 `err` | error 模板已记录；`assertSame(err, caught)`；类型 `AssertionError` |
| R1-12 | integration | error 模板为空，方法抛异常 | 无 error 日志；异常同实例重抛 |
| R1-13 | integration | error 模板语法错误（`错误 {#error`），方法抛异常 `ex` | WARN 回退日志；`log.info` 输出原始 error 模板；`assertSame(ex, caught)` |
| R1-14 | integration | success 模板语法错误，方法返回 `"ret"` | WARN 回退；返回 `"ret"`，不抛异常，不进入 error 分支 |
| R1-15 | integration | before 模板语法错误，方法返回 `"ret"` | WARN 回退；before 日志输出原模板；方法正常执行返回 `"ret"` |
| R1-16 | integration | 注入 mock `ParseService` 在 success 阶段抛 `RuntimeException`，方法返回 `"ret"` | 返回 `"ret"`；仅 WARN；无异常抛出 |
| R1-17 | integration | 注入 mock `ParseService` 在 error 阶段抛 `RuntimeException`，方法抛 `ex` | `assertSame(ex, caught)`；原异常不被替换 |
| R1-18 | integration | 方法内 `LogRecordContext.put("k","v")`，success 模板 `{#k}` | 日志含 `v` |
| R1-19 | integration | 调用方在方法执行前已 put `k=before`；方法内改 put `k=after`；before 模板 `{#k}`、success 模板 `{#k}` | before 日志 `before`；success 日志 `after` |
| R1-20 | integration | before 模板引用 `{#result}`、`{#error}`、`{#errorMsg}` | 均渲染 `null`；无异常无 WARN |
| R1-21 | integration | success 模板引用 `{#error}`、`{#errorMsg}` | 均渲染 `null`；无异常无 WARN |
| R1-22 | integration | 方法参数名 `result`，success 模板 `{#result}`，返回 `"ret"` | success 日志 `ret`（阶段变量覆盖参数）；before 模板 `{#result}` 为参数值 |
| R1-23 | integration | `LogRecordContext.put("result","ctx")` 且 success 返回 `"ret"` | success 日志 `ret`（阶段变量优先于 context） |
| R1-24 | integration | 方法返回 `void`，success 模板 `结果={#result}` | 日志 `结果=null` |

#### R2 注解解析健壮性（代理、参数名、自动配置）

| 用例 ID | 类型 | 输入 / 准备 | 预期 |
|---|---|---|---|
| R2-01 | integration | CGLIB（`proxyTargetClass=true`），`@LogRecord` 在实现类方法 | 代理为 CGLIB；before/success 日志与返回值正确 |
| R2-02 | integration | JDK（`proxyTargetClass=false`），`@LogRecord` 在实现类方法 | 代理为 JDK；日志与返回值正确；无 NPE（回归 P0-02/P0-03） |
| R2-03 | integration | JDK，`@LogRecord` 在接口方法 | Bean 被代理；日志与返回值正确（回归 P0-04） |
| R2-04 | integration | CGLIB，`@LogRecord` 在接口方法 | Bean 被代理；日志与返回值正确 |
| R2-05 | integration | 接口与实现方法同时标注不同 success 模板 | 使用实现类模板（最具体优先） |
| R2-06 | integration | 接口方法标注 + 实现类无调试信息（stub `ParameterNameDiscoverer` 返回 null）；模板 `{#p0}` | 渲染实参；不 NPE |
| R2-07 | integration | 同上，模板 `{#orderNo}` | 渲染 `null`；不 NPE |
| R2-08 | unit | 构造 `LogRecordAspect(ps, discovererReturning(["orderNo"]))`，args=["123"] | `#orderNo` 与 `#p0` 均为 `123` |
| R2-09 | unit | discoverer 返回 `[null, "b"]`，args=["A","B"] | `#p0=A`、`#p1=B`、`#b=B`；不 NPE |
| R2-10 | unit | 无参数方法，模板 `{#p0}` | 渲染 `null`；不 NPE |
| R2-11 | integration | 消费方包 `com.example.logger.consumer` 的 Boot 上下文加载自动配置 | `ParseService`/advisor 存在；`@LogRecord` 方法产生日志 |
| R2-12 | integration | 自动配置 + 无任何 `IParseFunction` Bean | 上下文启动成功；无函数模板正常渲染 |
| R2-13 | integration | 用户自定义 `ParseFunctionFactory` Bean | 自动配置退让；使用自定义工厂 |
| R2-14 | unit | 反射检查 `@LogRecord` 属性：`before`/`success`/`error` 均为 `String`，默认 `""` | 通过 |
| R2-15 | integration | 泛型接口方法 + 实现类注解（桥接方法） | 仅记录一次日志；注解来自实现类（可选边界） |
| R2-16 | integration | 三个模板全为空白 | 方法正常执行；无日志；上下文栈深度不增加 |

#### R3 上下文栈健壮性

| 用例 ID | 类型 | 输入 / 准备 | 预期 |
|---|---|---|---|
| R3-01 | unit | `open(); put("k","outer"); open(); put("k","inner")` | 内层 `get().get("k")=="inner"`；`close()` 后外层 `"outer"`；再 `close()` 空 |
| R3-02 | unit | 外层 put `a=1`；内层不 put | 内层 `get()` 不含 `a`；内层 put `b=2` 后外层 `get()` 不含 `b` |
| R3-03 | integration | 外层调用内层；内层模板 `{#innerKey}`、外层模板 `{#operator}` | 内层日志 `inner`、外层日志 `outer`；互相不可见 |
| R3-04 | integration | 内层抛异常 `ex` | 内层 error 日志后外层 error 日志；`assertSame(ex, caught)`；调用后上下文栈深度 0 |
| R3-05 | integration | 连续 100 次触发 JDK 代理 NPE 场景（或参数缺失场景）后检查上下文 | 每次均正常完成/按预期重抛；最终栈深度 0（无泄漏） |
| R3-06 | unit | 新线程直接 `get()` | 返回空 Map；不抛异常 |
| R3-07 | unit | 新线程直接 `put("k","v")` | 不抛异常；记录 WARN；`get()` 仍为空 |
| R3-08 | unit | 新线程直接 `close()` | 不抛异常；重复 `close()` 仍不抛异常 |
| R3-09 | unit | 主线程 `open(); put("a","1")`；子线程 `get()`/`put("b","2")`；join 后主线程 `get()` | 子线程看到空 Map；子线程 put 被忽略（WARN）；主线程仍仅 `{a=1}`；子线程 `close()` 不影响主线程帧 |
| R3-10 | unit | 主线程 `open(); put("a","1")`；子线程 `open(); put("c","3"); close()` | 主线程帧仍为 `{a=1}`，栈深度 1；再 `close()` 后深度 0 |
| R3-11 | integration | 线程池（单线程）连续执行两次 `@LogRecord` 调用，第一次 put `k=v`，第二次模板 `{#k}` | 第二次日志 `null`（无线程残留） |
| R3-12 | integration | 异常路径（before 成功、业务抛异常、error 模板渲染失败） | 调用后上下文栈深度 0 |
| R3-13 | unit | 空栈 `get().put("x","y")` | 抛 `UnsupportedOperationException`（空 Map 不可变；文档约定） |
| R3-14 | unit | 主线程 `open(); put("a","1")`；子线程 `open(); put("b","2"); close(); close()`（多 close） | 子线程不抛异常；主线程帧仍为 `{a=1}`，栈深度 1；再主线程 `close()` 后深度 0（验证子线程 open/close 不影响父线程栈） |

#### R4 解析与函数健壮性

| 用例 ID | 类型 | 输入 / 准备 | 预期 |
|---|---|---|---|
| R4-01 | unit | `new ParseFunctionFactory(null)` / `new ParseFunctionFactory(emptyList())` | 不抛异常；`getFunction("x")==null`；`isBeforeFunction("x")==false` |
| R4-02 | unit | 空工厂 + 模板 `x={fn({#a})}` | 回退原模板 + WARN；无 NPE/ERROR 堆栈 |
| R4-03 | unit | 已注册 `searchNo`；模板 `x={unknownFn({#a})}` | 回退原模板 `x={unknownFn({#a})}` + WARN（含 `unknownFn`） |
| R4-04 | unit | 已注册 `searchNo`；模板 `x={searchNo({#a})}`，`a="123"` | `x=查询号为: 123` |
| R4-05 | unit | 注册抛 `IllegalStateException("fn-boom")` 的函数；模板 `x={boom({#a})}` | 回退原模板 + WARN（含函数名）；不抛异常 |
| R4-06 | unit | 注册返回 null 的函数；模板 `x={nilFn({#a})}` | 回退原模板 + WARN |
| R4-07 | unit | 列表含 null 元素、空白 functionName、重复 functionName | null/空白跳过；重复后者覆盖 + WARN；不抛异常 |
| R4-08 | unit | `getExpression(null, ctx)` | 返回 null；无 WARN/ERROR；不抛异常 |
| R4-09 | unit | `getExpression("", ctx)`、`getExpression("   ", ctx)` | 分别返回 `""`、`"   "`；不返回 `<EOF>`；无告警（修复测试报告缺陷 5） |
| R4-10 | unit | 语法错误：`"订单号: {#orderNo"`、`"x={}y"`、`"x={ #orderNo }"`、`"x={#orderNo }"`、`"x={fn({#a})"` | 均返回原模板 + WARN；不抛异常；无 stderr 输出 |
| R4-11 | unit | 死循环回归：`"x={#orderNo + '!'}"`、`"x={#orderNo ?: 'a'}"`，`assertTimeoutPreemptively(2s)` | 2 秒内返回原模板 + WARN |
| R4-12 | unit | 尾随内容（含 `{` 或无 `{`）：`"x={#orderNo}}"`、`"订单(123)已生成"`、`"订单#123已生成"`、`"文本}"`、`"100% 完成 (ok)"`、`"100% (ok) {#x}"` | 均返回整条原模板（不截断为 `x=123`/`订单`/`100% 完成 `）+ WARN（EOF 校验修复静默截断；P0 不支持字面量） |
| R4-13 | unit | SpEL 失败：`{#orderInfo.missing.deep}`、`orderInfo=null` 时 `{#orderInfo.id}`、`{#a +}` | 返回原模板 + WARN；不抛异常 |
| R4-14 | unit | 未定义变量：`{#missing}` | 返回 `null`（字符串 `"null"`）；无 WARN |
| R4-15 | unit | 混合模板 `"ok={#orderNo}, bad={#orderInfo.missing.deep}"` | 整条回退原模板 + WARN（不返回半截 `ok=123, bad=`） |
| R4-16 | unit | `"开始  生成\t订单\n第二行"`、`"开始\t{#x}"`（`x=1`）、`"开始生成订单"` | 空格保留、Tab/换行被 `WS` 跳过：`"开始  生成订单第二行"`、`"开始1"`、`"开始生成订单"`；无 WARN（合法 STR/WS；P0 不改语法） |
| R4-17 | unit | 并发 16 线程各自不同 ctx 调用 `getExpression("v={#x}", ctx)` | 每线程返回自身 `x`；无串值、无异常 |
| R4-18 | unit | 反射检查 `ParseService` 不再有 `cache` 字段 | 字段不存在（或至少无未使用 Guava cache 字段） |
| R4-19 | unit | README 基础模板 `订单号: {#orderNo} 已生成`，`orderNo="123"` | `订单号: 123 已生成` |
| R4-20 | unit | README 对象模板 `订单id->{#orderInfo.id},优惠总额->{#orderInfo.discount.discountAmount} 元`，POJO 值 17208/100 | `订单id->17208,优惠总额->100 元` |
| R4-21 | unit | Map 参数 `m={k:v}`，模板 `x={#m.k}` | 回退原模板 + WARN（P0 已知限制；P1 支持） |
| R4-22 | unit | 模板 `x={ #orderNo }`（花括号内含空格） | 回退原模板 + WARN（语法不支持空格；文档说明） |
| R4-23 | unit | `getExpression` 传入 null `EvaluationContext` 且模板含 `{#a}` | 回退原模板 + WARN；不抛异常（防御） |
| R4-24 | unit | 纯文本无 `{`：`"plain"`（单 ASCII 单词） | P0 已知限制：`ID` 语法错误 → WARN + 返回原文本 `"plain"`（文本正确但每次 WARN；P1 语法 v2 消除误报） |
| R4-25 | unit | 纯文本无 `{`：`"100% 完成 (ok)"` | P0 已知限制：EOF 校验失败 → WARN + 返回 `"100% 完成 (ok)"`（不截断 `(ok)`；P1 语法 v2 支持字面量） |
| R4-26 | unit | 纯文本无 `{`：`"文本}"`、`"订单(123)已生成"`、`"订单#123已生成"` | P0 已知限制：WARN + 返回整条原模板（不截断；P1 语法 v2 支持字面量） |
| R4-27 | unit | 函数实参内空白：`"{fn( {#x} )}"`（`x=1`，`fn` 已注册） | P0 已知限制：语法错误 → 回退原模板 + WARN；不挂死、不截断；P1 grammar v2 修复（修复后为 `F[1]`） |
| R4-28 | unit | 含 `{` 文本带括号：`"100% (ok) {#x}"`（`x=1`） | P0 已知限制：回退原模板 + WARN（不输出截断文本）；P1 修复后为 `"100% (ok) 1"` |
| R4-29 | unit | 含 `{` 文本带 `}`：`"文本} {#x}"`（`x=1`） | P0 已知限制：回退原模板 + WARN；P1 修复后为 `"文本} 1"` |
| R4-30 | unit | 含 `{` 文本带 `#`：`"订单#123 {#x}"`（`x=1`） | P0 已知限制：回退原模板 + WARN；P1 修复后为 `"订单#123 1"` |
| R4-31 | unit | 模板 Tab/换行：`"开始\t{#x}"`（`x=1`） | `"开始1"`（Tab 被 `WS` 跳过；P0 已知限制，P1 语法 v2 统一） |
| R4-32 | unit | 单字符 `"{"`、`"a{b"` | 语法错误 → 回退原模板 + WARN；不抛异常 |
| R4-33 | unit | 合法纯文本：`"开始生成订单"`（无 `{` 且无 `# ( ) }` 等字面量） | 返回 `"开始生成订单"`；无 WARN |

#### R5 向后兼容与样例

| 用例 ID | 类型 | 输入 / 准备 | 预期 |
|---|---|---|---|
| R5-01 | unit/integration | `@LogRecord(before="开始生成订单", success="订单号: {#orderNo} 已生成", error="生成订单失败")`，`create("123")` | 日志依次 `开始生成订单`、`订单号: 123 已生成`；返回 `"123"` |
| R5-02 | unit/integration | discount 模板（README 第 64 行）与 `OrderInfo(id=17208, orderNo=C1720817208, discount.discountAmount=100)` | 日志 `开始计算订单->C1720817208的优惠总额`、`订单id->17208,优惠总额->100 元` |
| R5-03 | unit/integration | fireSend 修正后模板 `订单id->{#orderInfo.id},开始发货,发货信息->{searchSendInfo({#orderInfo.id})}`，`id=17208` | 日志 `订单id->17208,开始发货,发货信息->发货人: 张三 发货时间: 20211202` |
| R5-04 | unit | 当前 README 双花括号 `{searchSendInfo{{#orderInfo.id}}}` | 语法错误 → 原模板回退 + WARN（证明必须修正文档；若负责人选择双花括号方案则需重生成解析器并改此用例） |
| R5-05 | integration | demo `fireMultiOne`：外层 put `operator=张三`，调用 `shipment`（内层 put `operator=李四`，desc 追加 `==>已处理`） | 内层日志 `2.订单id->17208,订单备注->请发货==>已处理 操作人->李四`；外层日志 `1.订单id->17208,订单备注->请发货==>已处理,操作人->张三`（外层模板 `{#operator}` 取外层帧） |
| R5-06 | unit | 注解反射属性检查（同 R2-14） | 属性名/默认值不变 |
| R5-07 | unit | 运行现有 `LogTemplateLexerTest`（旧语法 `{searchOrderNo({#orderId})}`） | 通过（或升级为断言后通过） |
| R5-08 | integration | 捕获 `LogRecordAspect` logger 名与消息格式 | logger 名 `org.github.hoorf.logger.aop.LogRecordAspect`；消息为渲染后文本（`log.info("{}", rendered)` 格式） |

### 3.4 测试基线 `*_knownLimitation` 用例更新清单（对应 `test-eng/docs/test-report.md` 第 4 节）

> 测试工程师报告第 4 节共 10 项缺陷；下列 `*_knownLimitation` 用例当前锁定 master 缺陷行为，java-dev 按本设计修复后，测试工程师需逐条改为正确期望。未列出的既有 102 用例中正常行为用例应保持通过（除文档明确的行为变更项，见 4.3）。

| 测试报告缺陷 | knownLimitation 用例（测试报告列出） | 修复后应改为的期望 |
|---|---|---|
| 1 双花括号语法 | `ParseServiceTest.readmeDoubleBraceFunctionTemplateFallsBackToOriginalTemplate`、`LogTemplateParserTest.rejectsReadmeDoubleBraceFunctionSyntax` | 保留“双花括号不支持”的语法断言（P0 规范为 `{fn({#x})}`）；另增 README/demo 修正后 `{searchSendInfo({#orderInfo.id})}` 成功渲染用例；README/demo 文本同步修正 |
| 2 空函数工厂 NPE | `ParseFunctionFactoryTest.emptyFunctionListConstructorDoesNotThrowButLookupThrowsNullPointerException_knownLimitation`、`nullFunctionList..._knownLimitation`、`LogRecordProxyAutoConfigurationTest.createsParseFunctionFactoryBeanWithoutAnyFunctions`、`SimpleLoggerSpringBootStarterApplicationTests.starterContextHasNoCustomParseFunctionsByDefault` | 构造不抛异常且 `getFunction("x")==null`、`isBeforeFunction("x")==false`；空工厂下函数模板回退原模板 + WARN（不再 ERROR NPE 堆栈） |
| 3 `#result` 为 null | `LogRecordAspectTest.successTemplateCannotReferenceReturnValue_resultRendersNull_knownLimitation` | success 模板 `{#result}` 渲染方法返回值；error 模板 `{#error}`/`{#errorMsg}` 同理（新增用例） |
| 4 上下文空栈/子线程共享 | `LogRecordContextTest.getOnEmptyStackThrowsEmptyStackException`、`putOnEmptyStackThrowsEmptyStackException`、`closeOnEmptyStackThrowsEmptyStackException`、`childThreadInheritsCurrentContext` | 空栈 `get()` 返回空 Map、`put()` 不抛异常并 WARN 忽略、`close()` 不抛异常；子线程 `get()` 为空、父线程 map 不被子线程修改、子线程 `open/close` 不影响父线程栈（原 `childThreadInheritsCurrentContext` 改为“子线程不继承”或按备选 `childValue` 深拷贝断言） |
| 5 空串 `<EOF>` | `ParseServiceTest.emptyTemplateReturnsEofMarker_knownLimitation` | `getExpression("", ctx)` 返回 `""`；`getExpression(null, ctx)` 返回 `null`；无告警/异常 |
| 6 参数名/注解 NPE | 报告未列具体用例名（`LogRecordAspectTest` 现有 12 用例为基础） | 新增 JDK/CGLIB × 接口/实现类注解矩阵（R2-01..R2-10）；参数名缺失回退 `p0..pN` 不 NPE；接口注解可被代理 |
| 7 词法/语法截断误报 | `LogTemplateParserTest.silentlyDropsPlainTextAfterParenthesisToken_knownLimitation`、`silentlyIgnoresBareClosingBraceInPlainText_knownLimitation`、`singleWordPlainTextProducesSyntaxError_knownLimitation`、`LogTemplateLexerTest.singleWordPlainTextIsLexedAsIdentifier_knownLimitation`、`ParseServiceTest.singleWordEnglishPlainTextIsReturnedViaFallback`、`whitespaceInsideFunctionArgumentsFallsBackToOriginalTemplate` | **已确认 P0 不做快速路径、不支持字面量**：`"100% 完成 (ok)"`、`"文本}"`、`"订单(123)"`、`"订单#123"` 等由 EOF 校验转为“WARN + 返回整条原模板”（不再截断，但仍 WARN）；`"plain"` 仍 WARN + 返回原文本（P1 消除误报）；`{fn( {#x} )}` 仍回退（P1 修复）；词法层 token 断言保持（P0 不改 grammar），新增 `ParseService` 用例 R4-12、R4-24..R4-33 断言回退告警行为 |
| 8 catch 范围/死赋值/组合注解 | 报告未列具体用例名 | 新增 Error 原样重抛 + error 模板输出用例（R1-11）；`MethodExecuteResult` 不再参与流程（反射/静态检查可选）；组合注解（P1）不阻塞 P0 |
| 9 日志占位符 | 报告未列具体用例名 | 用 `ListAppender` 断言模板回退日志包含 `template=[...]` 与 `reason=...`，不再出现字面量 `template parse error for {}` |
| 10 工程卫生 | 报告未列具体用例名 | 反射断言 `ParseService` 无 `cache` 字段；静态检查/编译确认无未使用 import；starter pom 重复 `spring-boot-starter-test` 可在 P0 清理；demo 入根 pom modules 放 P1（P0 不改根 pom modules） |

---

## 4. 风险、边界情况与不兼容点

### 4.1 高风险问题（需优先处理/回归）

1. **畸形模板死循环（P0-13）**：`{#orderNo + '!'}`、`{#orderNo ?: 'a'}` 实测可无限占用 CPU。P0 必须使用 `BailErrorStrategy`（或等价的自定义 ErrorStrategy 保证 token 前进），并用 `assertTimeoutPreemptively` 建回归用例。这是本次发现的最高风险缺陷。
2. **语法/生成代码不一致（P0-19）**：`.g4` 与已提交的 `LogTemplateParser/Lexer` 不一致，README/demo 已按错误语法修改。若 java-dev 误用当前 `.g4` 重新生成解析器，会导致 `{fn({#x})}` 全面失效。P0 必须先同步 `.g4` 回生成代码语义并修正 README/demo；任何“重新生成”都要单独评审。
3. **静默截断（P0-12）**：`订单(123)已生成` 实测输出 `订单`，`"100% 完成 (ok)"` 实测输出 `"100% 完成 "`，`"文本}"` 实测输出 `"文本"`，日志数据丢失且无告警。P0 修复：语法错误/EOF 校验使这些模板统一变为“WARN + 返回整条原模板”（不截断；P0 不支持字面量，已确认放 P1 语法 v2）。
4. **JDK 代理路径全面不可用（P0-02/P0-03/P0-04）**：当前 JDK 代理下接口方法无 LVT → NPE；实现类注解在 JDK 代理下取不到；接口方法注解完全不匹配。P0 必须同时修切点、注解解析、参数名发现三处，缺一不可。
5. **Starter 在真实消费方静默失效（P0-05）**：只有 demo 因包名碰巧可用。P0 必须把 `ParseService`、advisor 纳入自动配置并加条件退让；测试必须放在 `org.github.hoorf` 之外的包验证。
6. **日志异常掩盖业务结果/异常（P0-06/P0-07）**：必须将业务 `proceed()` 与日志渲染隔离，`catch (Throwable)` 后原样重抛；`safeLog` 内吞掉所有渲染异常。
7. **`InheritableThreadLocal` 跨线程共享（P0-10）**：实测子线程可直接改写父线程上下文并弹父帧。改为普通 `ThreadLocal`；这是有意的行为变化，需在 README/发布说明标注。
8. **空函数工厂 NPE（P0-15）**：自动配置在无自定义函数时必然触发；必须保证 `allFunctionMap` 非 null。
9. **测试基线 `*_knownLimitation` 断言与修复后的行为相反（P0-24）**：测试工程师已提交 102 用例基线，其中 10 余条锁定当前缺陷。java-dev 修复后若不同步更新这些断言，CI 会“正确地变红”；合并顺序应由协调者安排（先合并实现分支或同步改断言），见 3.4。

### 4.2 边界情况（P0 明确不支持/按约定处理）

- **Spring AOP 固有限制**：`private`/`final`/`static` 方法、同类自调用（`this.method()`）、非 Spring 管理的对象不会被拦截；`final` 类/方法无法 CGLIB 代理；无接口的类在 `proxyTargetClass=false` 下不代理。P0 文档说明，不修复。
- **JDK 代理 + 实现类注解 + 接口无 `-parameters`**：参数名取实现类调试信息/LVT；若实现类也无调试信息，则只能 `p0..pN`。
- **泛型/桥接方法**：接口方法按“名称 + 参数类型数组”匹配；擦除/泛型导致类型不匹配时可能找不到接口方法注解（实现类方法注解仍正常）。P1 改进为签名兼容匹配。
- **重载接口方法**：按精确参数类型匹配；无法区分同名同参数类型（Java 本身不允许）以外的情况。
- **模板语法限制（已确认 P0 不支持字面量，放 P1 语法 v2）**：`ID` 仅 `[a-zA-Z0-9.]+`（不支持 `_`/`$`、运算符、字符串字面量、下标、三元表达式）；`paramName` 必须以 `#` 开头；`{ #x }`、`{#x }` 花括号内空格不支持；纯文本中的 `#`/`(`/`)`/`}`/`'`、单个 ASCII 单词（`"plain"`）及函数实参内空白（`{fn( {#x} )}`）触发语法错误或 EOF 校验失败 → WARN + 返回整条原模板（不截断、不挂死；P1 语法 v2 支持字面量并消除单单词误报）；Map 参数 `{#m.k}` 不支持（P1 注册 `MapAccessor`）。
- **空白处理**：模板中空格保留在 `STR`，Tab/换行被 `WS` 跳过（`"开始  生成\t订单\n第二行"`→`"开始  生成订单第二行"`）；纯空白模板在切面层被 `hasText` 跳过，直接调用 `ParseService` 原样返回。P0 不做无 `{` 快速路径。
- **超长/深度嵌套模板**：可能触发 ANTLR 递归过深 `StackOverflowError`（`Error`，不被 `getExpression` 的 `Exception` 捕获）；P1 增加模板长度上限/迭代式解析。P0 文档标注。
- **`#errorMsg` 空消息**：回退类简单名（匿名类回退全限定名）；**已确认接受**（见 6.1 第 4 条）。
- **保留变量名冲突**：参数/context 名为 `result`/`error`/`errorMsg` 时按优先级覆盖；`before`/`error` 阶段参数名 `result` 仍可访问（无阶段变量），`success` 阶段被返回值覆盖。属于潜在不兼容点（此前无这些变量）。
- **未注册函数行为变化**：此前静默输出参数值（丢弃函数名），P0 改为整条原模板回退 + WARN；若既有用户依赖旧行为需评审确认（README 未涉及）。
- **字面量 `(`/`#`/`}` 行为变化**：任何包含这些字面量的模板由“截断”变为“WARN + 返回整条原模板”（不截断；P0 仍不支持字面量，`"plain"` 仍 WARN，P1 语法 v2 修复）。
- **`LogRecordContext.get()` 空栈返回不可变空 Map**：若外部代码在无上下文时调用 `get().put(...)` 会得到 `UnsupportedOperationException`；官方 API 为 `put`，README 未暴露 `get`。
- **`LogRecordContext.put` 空栈**：此前抛 `EmptyStackException`，P0 WARN + 忽略；调用方不会再因未拦截方法内 put 而崩溃，但值不会生效。
- **异步/线程池**：不再隐式继承上下文；`@Async` 方法内部 `put` 仅其自身 `@LogRecord` 帧可见；需要跨线程传播时 P1 提供 `TaskDecorator`/显式 API。
- **日志后端异常**：`log.info` 本身抛异常被 `safeLog` 兜底吞掉（保证业务）；若日志框架持续失败，日志会丢失但业务不受影响。
- **Spring AOP 关闭**：`spring.aop.auto=false` 或未引入 AOP 自动配置时 advisor 不生效；starter 依赖 `spring-boot-starter-aop`，正常 Boot 应用默认开启。
- **Boot/Spring 版本**：P0 基于 Boot 2.6.2 / Spring 5.3.14；`DefaultParameterNameDiscoverer` 在 Spring 6 仍可用（内部实现调整，不再有 LVT discoverer）；`spring.factories` 在 Boot 2.7+ 被 `AutoConfiguration.imports` 取代（P1 兼容）。`javax` → `jakarta` 升级不在 P0。
- **线程安全**：`ParseFunctionFactory` 构造后只读；`IParseFunction` 实现由使用方保证线程安全；`LogRecordAspect`/`ParseService` 无可变状态。

### 4.3 不兼容点清单（需要发布说明/负责人确认）

| 序号 | 变更 | 影响 | 建议 |
|---|---|---|---|
| 1 | 未注册函数：返回参数值 → 原模板回退 + WARN | 依赖静默降级的模板输出改变 | 确认；README 未示例未注册函数 |
| 2 | 含字面量 `#`/`(`/`)`/`}` 或单英文单词：截断/误报 → WARN + 返回整条原模板（不再截断） | 日志文本恢复完整但每次 WARN；`"plain"` 输出原文本但仍 WARN | **已确认**：P0 不支持字面量、不做快速路径；P1 语法 v2 支持字面量并消除误报 |
| 3 | `InheritableThreadLocal` → `ThreadLocal` | 子线程不再继承父上下文 | 确认；P1 提供显式传播 |
| 4 | `LogRecordAspect` 不再是 `@Aspect/@Component`，无 `around(ProceedingJoinPoint)` | 直接引用/扫描该类的用户需改用自动配置 Bean | README 未暴露；保留类名/logger 名 |
| 5 | `LogRecordContext.get()` 空栈返回不可变空 Map；`put` 空栈 WARN 忽略 | 原抛异常行为改变 | 确认（更安全） |
| 6 | 模板 `""` 返回 `""`（原 `<EOF>`）；null 无 ERROR 堆栈 | 仅直接调用 `ParseService` 可感知 | 切面层本来跳过空白模板，无影响 |
| 7 | 保留变量名 `result`/`error`/`errorMsg` 覆盖同名参数/context | 极少见命名冲突 | 文档说明；确认优先级 |
| 8 | 自动配置注册 `ParseService`/advisor | 使用方若自定义同名 Bean 需依赖 `@ConditionalOnMissingBean` | 提供覆盖测试 |

---

## 5. P1 后续建议（3–5 条）

1. **模板语法 v2 + 解析器生成工程化**：修复测试报告缺陷 7 剩余项——让 `ID` 仅在表达式上下文生效、`STR` 包含普通标点（`()`、`}`、`#`、`'`）与空白、函数实参内跳过 `WS`；支持 `_`/`$`、SpEL 运算符/字符串/下标（如 `{#a ?: '未知'}`、`{#list[0]}`）、`MapAccessor`；引入 `antlr4-maven-plugin`（锁定 4.9.2）使 `.g4` 与生成代码单一来源；补齐语法单测并移除对应 P0 已知限制。
2. **编译模板缓存与表达式缓存**：把模板编译为上下文无关的节点 AST（字面量/参数/函数节点），用有界缓存（模板字符串 → AST，`maximumSize`、无短 TTL）替代每次 ANTLR 解析；SpEL `Expression` 按表达式文本缓存；评估是否移除 Guava 依赖（`LogRecordContext` 改 `HashMap`）。
3. **异步上下文传播与可配置输出**：提供 `TaskDecorator`/显式上下文快照传播以支持 `@Async`/线程池；提供 `LogRecordLogger` SPI 或配置项（logger 名、级别、是否输出到 MDC/消息队列），并落实 `IParseFunction.executeBefore()`（`isBeforeFunction` 当前未使用）语义。
4. **模板校验与严格模式**：启动时扫描 `@LogRecord` 模板做预解析/告警（fail-fast 可选）；提供配置开关控制“未定义变量渲染 `null`” vs “回退原模板 + WARN”；为模板回退/渲染耗时增加 Micrometer 指标。
5. **Starter 工程清理与升级**：移除 starter 内的 `SimpleLoggerSpringBootStarterApplication`（库不应带 `@SpringBootApplication`）；补充 Boot 2.7+/3.x `AutoConfiguration.imports`；清理重复测试依赖、未使用导入；支持组合注解（`@Target(ANNOTATION_TYPE)`）；在 JDK 17 + Spring 6 上跑回归。

---

## 6. 已确认决策与后续事项

### 6.1 已确认决策（项目负责人确认，已同步正文）

1. **已确认：函数模板语法采用 `{fn({#x})}`**（与已提交生成代码/任务描述一致）；`README.md` 第 83 行与 demo `OrderController` 第 49 行修正为 `{searchSendInfo({#orderInfo.id})}`；`LogTemplate.g4` 同步回与生成代码一致的语法（`method : FO methodName MO param MC FC` 等）；不得用旧 `.g4` 重新生成解析器。正文见 2.5.7、P0-19、3.4 缺陷 1。
2. **已确认：未注册函数接受 WARN + 返回整条原始模板**（替代静默返回参数值）。正文见 2.4.5、2.5.6、P0-16。
3. **已确认：纯文本字面量 `#`/`(`/`)` 等 P0 采用 EOF 校验做到“回退原模板 + WARN”，不支持字面量，放 P1 语法 v2**；P0 **不做无 `{` 快速路径**，单英文单词 `"plain"` 同样 WARN + 返回原文本（P1 语法 v2 消除误报）；函数实参内空白、花括号内空白同属 P0 已知限制。正文见 2.4.5、2.5.6、2.5.7、3.3 R4-12/R4-24..R4-33、4.2。
4. **已确认：`#errorMsg` 在 `error.getMessage()` 为 null 时回退异常类简单名**（匿名类回退全限定名）。正文见 2.3、2.5.2 `errorMessage`。
5. **已确认：变量优先级为阶段变量 > LogRecordContext > 方法参数**；参数名可用时始终绑定真实名 + 位置别名 `p0..pN`。正文见 2.3、2.5.3。
6. **已确认：P0 必须把 `ParseService` 与 `logRecordAdvisor` 纳入 `LogRecordProxyAutoConfiguration`**（`@ConditionalOnMissingBean`；advisor 按 name 退让，如 `logRecordAdvisor`）。正文见 2.5.1、P0-05。
7. **已确认：P0 上下文采用普通 `ThreadLocal`（不隐式跨线程继承）**；显式 `TaskDecorator` 传播放 P1。正文见 2.5.4、2.4.4。
8. **已确认：空栈语义按设计**：`get()` 返回不可变空 Map；`put` 空栈 WARN 忽略；`close` 空栈 DEBUG 无操作、重复 close 安全、空栈时 `ThreadLocal.remove()`。正文见 2.5.4、2.4.4。
9. **已确认：保留类名 `LogRecordAspect`（改为 `MethodInterceptor`）**，保持 logger 名 `org.github.hoorf.logger.aop.LogRecordAspect` 与 `log.info("{}", rendered)` 输出格式。正文见 2.1、2.5.2。
10. **已确认：demo 纳入根 pom modules 放 P1，P0 不改根 pom modules**；starter pom 重复的 `spring-boot-starter-test` 依赖可在 P0 清理。正文见 P0-23、1.4 缺陷 10、3.4。

### 6.2 仍需确认/后续事项

1. **测试基线合并顺序**：测试工程师已有 102 用例基线且含 `*_knownLimitation` 断言；请确认实现分支与测试分支的合并/断言更新由谁在何时执行（见 3.4），避免 CI 因“旧行为断言”误报。
2. **P1 语法 v2 目标版本**：字面量 `#`/`(`/`)`/`}`/`'`、单英文单词误报、函数实参内空白、花括号内空白、运算符/下标、`MapAccessor` 统一在 P1 语法 v2 修复；需确认 P1 排期与 ANTLR 生成插件（4.9.2）引入方式。
3. **`childValue` 备选是否排期**：P0 已确认普通 `ThreadLocal`；若后续有“创建子线程时继承父快照”诉求，按 2.5.4 的 `InheritableThreadLocal.childValue` 深拷贝方案另行评估（P1，优先 `TaskDecorator`）。
4. **P1 工程清理排期**：demo 纳入根 reactor、移除 starter 内 `SimpleLoggerSpringBootStarterApplication`、Boot 2.7+/3.x `AutoConfiguration.imports`、Guava 依赖去留。

---

## 附录 A：探测实验摘要（临时程序，未提交）

> 目的：在设计前验证现状行为与推荐方案的可行性。探测程序放在系统临时目录，不修改仓库源码；基线 `mvn -q test` 通过。

| 编号 | 验证内容 | 方式 | 关键结果 |
|---|---|---|---|
| A1 | 基线构建 | `C:\develop\apache-maven-3.9.6\bin\mvn.cmd -q test`（JDK 1.8.0_422） | 构建通过；现有测试仅打印，无断言 |
| A2 | 模板正常渲染 | `ParseService` + `StandardEvaluationContext` | `订单号: {#orderNo} 已生成`→`订单号: 123 已生成`；对象属性模板正常 |
| A3 | 函数语法不一致 | 同上，注册 `searchSendInfo` | `{searchSendInfo({#orderInfo.id})}`→`Fn[17208]`；`{searchSendInfo{{#orderInfo.id}}}`→语法告警+原模板 |
| A4 | 尾随截断 | 同上 | `订单(123)已生成`→`订单`；`订单#123已生成`→`订单`；`x={#orderNo}}`→`x=123`；无告警 |
| A5 | 死循环 | 线程 + `join(1500)` | `x={#orderNo + '!'}`、`x={#orderNo ?: 'a'}` 挂死；开启 `BailErrorStrategy` 后 0–67ms 抛 `InputMismatchException` |
| A6 | EOF 校验 | 自定义监听 + Bail + `tokens.LA(1)==EOF` | `订单(123)已生成`、`订单#123`、`x={#orderNo}}` 均 `eof=false` 可检出；合法模板 `eof=true` |
| A7 | 空模板 | `getExpression("")` / `null` | `""`→`<EOF>`；`null`→ERROR 堆栈 + 返回 null |
| A8 | 空函数工厂 | 无 `IParseFunction` 的 Spring 上下文 + `ParseFunctionFactory` | 上下文启动成功并注入空列表；`getFunction` NPE；函数模板 ERROR 堆栈后回退原模板 |
| A9 | 上下文栈 | `LogRecordContext` | 空栈 `get/put/close` 均 `EmptyStackException`；嵌套帧正常；子线程与父线程共享同一 Map（`sameMap=true`），子线程写入父线程可见 |
| A10 | 代理现状 | Spring 上下文 + 现有切面（`@EnableAspectJAutoProxy` false/true） | CGLIB+实现类注解：成功（`#result`/`#error` 为 null）；JDK+实现类注解：NPE（接口方法无 LVT；`-g -parameters` 仍 NPE 在 L49）；接口方法注解：Bean 不被代理，无日志 |
| A11 | 异常/日志异常 | CGLIB + 现有切面 + 注入抛异常的 `ParseService` | 业务异常同实例重抛（`IllegalStateException: boom-789`）；success 日志抛异常时返回值被替换为 `RuntimeException("parse-service-boom")` |
| A12 | 自动配置消费方 | 启动类在 `probe` 包的 Boot 应用 | `LogRecordAspect`/`ParseService` Bean 为空；`ParseFunctionFactory` 存在；`@LogRecord` 无日志 |
| A13 | 推荐切点/拦截器方案 | 自定义 `StaticMethodMatcherPointcut` + `MethodInterceptor` + `DefaultPointcutAdvisor`，JDK/CGLIB 双配置 | `implAnnotated`、`ifaceAnnotated`、`bothAnnotated` 三类全部被代理并正确渲染；`both` 取实现类模板；JDK/CGLIB 结果一致 |
| A14 | Map 参数 | `StandardEvaluationContext` + `#m.k` | SpEL 失败 → 整条模板回退（无 `MapAccessor`） |
| A15 | 测试基线对齐 | 阅读 `C:/Users/hrf/orca/workspaces/simple-logger/test-eng/docs/test-report.md` | 10 个测试类 / 102 用例全绿；第 4 节 10 项缺陷已逐条映射到本设计 1.4 与 3.4；`*_knownLimitation` 断言当前缺陷行为，修复后需更新 |
| A16 | P0 纯文本字面量处理（已确认决策，未改 master 源码运行） | 不做无 `{` 快速路径；`BailErrorStrategy` + EOF 校验统一回退 | `"plain"`、`"100% 完成 (ok)"`、`"文本}"`、`"订单(123)"`、`"订单#123"` 均 WARN + 返回整条原模板（不截断）；合法纯文本 `"开始生成订单"` 正常返回无 WARN |
