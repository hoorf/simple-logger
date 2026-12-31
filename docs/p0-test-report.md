# simple-logger P0 验收测试报告（第二轮，测试工程师）

## 1. 基本信息与验证结果

- 工作区：`C:\Users\hrf\orca\workspaces\simple-logger\test-eng`，分支 `hoorf/test-eng`。
- 合并来源：`hoorf/java-dev` 最新提交 `a025b14`（P0 对齐设计 v1.2）；合并前本分支最新提交 `960952c`（master 基线 102 用例）。
- 设计依据：`C:\Users\hrf\orca\workspaces\simple-logger\architect\docs\p0-design.md` v1.2（R1–R5、3.3 测试矩阵、3.4 knownLimitation 更新清单）。
- 环境：OpenJDK 1.8.0_422，Apache Maven 3.9.6（`C:\develop\apache-maven-3.9.6\bin\mvn.cmd`），Spring Boot 2.6.2。
- 验证命令：仓库根目录 `mvn clean test`，连续执行 2 次：
  - 第 1 次：`Tests run: 190, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`；
  - 第 2 次：`Tests run: 190, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`。
- 约束遵守：仅修改/新增 `simple-logger-spring-boot-starter/src/test` 下的测试与测试辅助类，以及本报告；未改 `src/main`，未改任何 pom，未新增依赖；未 push、未建 PR。

## 2. 合并与冲突处理

- `git merge hoorf/java-dev` 产生 3 个测试文件冲突，均合并为单套更完整测试并按 P0 新行为更新断言：
  - `parse/ParseServiceTest.java`（content 冲突）：保留测试工程师覆盖更全的版本并按 P0 语义更新（48→49 用例），同时覆盖 java-dev 版本中的 null/空白、尾随回退、死循环回归等断言点。
  - `model/LogRecordContextTest.java`（add/add）：合并为 11 用例版本，覆盖空栈安全、不可变空 Map、嵌套隔离、子线程不继承/不影响父栈、线程池无残留。
  - `parse/ParseFunctionFactoryTest.java`（add/add）：合并为 9 用例版本，覆盖 null/空列表安全、空白函数名过滤、null 元素跳过、重名后者覆盖 + WARN。
- java-dev 新增测试类与夹具全部保留并继续通过：`aop/LogRecordAspectUnitTest`（5）、`aop/LogRecordAspectSmokeTest`（4）、`aop/LogRecordAspectJdkProxySmokeTest`（2）及 `OrderLike`、`SmokeMainService`、`SmokeInnerService`、`SmokeJdkApi`、`SmokeJdkService`、`SmokeIfaceOnlyApi`、`SmokeIfaceOnlyService`。
- 3.4 `*_knownLimitation` 断言已更新为 P0 正确期望（不保留错误行为锁定）：
  - 缺陷 1 README/demo 语法：`readmeDoubleBraceFunctionTemplateFallsBackWithWarn` 保留“双花括号不支持”，新增修正后 `{searchSendInfo({#orderInfo.id})}` 渲染成功用例；验证 README 第 83 行、demo `OrderController` 第 49 行与 `.g4` 已同步为 `{fn({#x})}` / `method : FO methodName MO param MC FC`。
  - 缺陷 2 空函数工厂：改为 `getFunction()==null`、`isBeforeFunction()==false`，空工厂函数模板回退原模板 + WARN（不再 NPE/ERROR 堆栈）。
  - 缺陷 3 `#result`：改为 success 绑定返回值；新增 `#error`/`#errorMsg`/`#error.message` 用例。
  - 缺陷 4 上下文：改为空栈 `get()` 不可变空 Map、`put()` WARN 忽略、`close()` 安全、子线程不继承且不影响父栈、线程池无残留。
  - 缺陷 5 空串：改为 `""` 返回 `""`、`null` 返回 `null`、空白原样返回且无告警。
  - 缺陷 6 参数名/注解 NPE：新增 JDK/CGLIB × 接口/实现类注解矩阵、stub discoverer 回退 `p0..pN`、消费方包自动配置用例。
  - 缺陷 7 词法/语法截断误报：词法/parser 层仍断言 P0 不变 grammar 的事实；`ParseService` 新增 EOF/语法回退整条原模板 + WARN 断言（不再截断）。
  - 缺陷 8 catch 范围/死赋值：新增 `Error`（`AssertionError`）记录 error 模板后同实例重抛、`MethodExecuteResult` 标记 `@Deprecated` 反射断言。
  - 缺陷 9 日志占位符：改用 `ListAppender` 断言 WARN 消息包含 `template=[...], reason=...`，且不出现 `template parse error for {}`。
  - 缺陷 10 工程卫生：反射断言 `ParseService` 无 `cache` 字段；检查 starter pom 去重、未使用 import 已清理；demo 未入根 reactor 按决策留 P1。

## 3. 测试类清单与用例数

| 测试类（`simple-logger-spring-boot-starter/src/test/java/` 下） | 测试方法数 | 实际执行用例数 |
|---|---:|---:|
| `com/example/logger/consumer/LogRecordConsumerAutoConfigurationTest.java` | 4 | 4 |
| `org/github/hoorf/logger/LogRecordCompatibilityTest.java` | 3 | 3 |
| `org/github/hoorf/logger/SimpleLoggerSpringBootStarterApplicationTests.java` | 5 | 5 |
| `org/github/hoorf/logger/antlr/LogTemplateLexerTest.java` | 10 | 10 |
| `org/github/hoorf/logger/antlr/LogTemplateParserTest.java` | 15 | 20 |
| `org/github/hoorf/logger/aop/LogRecordAspectJdkProxySmokeTest.java`（java-dev） | 2 | 2 |
| `org/github/hoorf/logger/aop/LogRecordAspectParameterNameTest.java` | 7 | 7 |
| `org/github/hoorf/logger/aop/LogRecordAspectProxyMatrixTest.java` | 6 | 6 |
| `org/github/hoorf/logger/aop/LogRecordAspectSmokeTest.java`（java-dev） | 4 | 4 |
| `org/github/hoorf/logger/aop/LogRecordAspectTest.java` | 36 | 36 |
| `org/github/hoorf/logger/aop/LogRecordAspectUnitTest.java`（java-dev） | 5 | 5 |
| `org/github/hoorf/logger/config/LogRecordProxyAutoConfigurationTest.java` | 8 | 8 |
| `org/github/hoorf/logger/model/LogRecordContextTest.java` | 11 | 11 |
| `org/github/hoorf/logger/model/LogRecordOperationSourceTest.java` | 5 | 5 |
| `org/github/hoorf/logger/parse/LogRecordExpressionEvaluatorTest.java` | 6 | 6 |
| `org/github/hoorf/logger/parse/ParseFunctionFactoryTest.java` | 9 | 9 |
| `org/github/hoorf/logger/parse/ParseServiceTest.java` | 45 | 49 |
| **合计（17 个测试类）** | **181** | **190** |

测试辅助类/夹具：`testsupport/LogCapture.java`（logback 捕获 + 级别恢复）、`parse/SearchSendInfoFunction.java`、`parse/SearchNoFunction.java`（既有）、java-dev 的 `aop/OrderLike` 与 `Smoke*` 系列，以及 `com/example/logger/consumer/ConsumerApplication`、`ConsumerService`（消费方包夹具）。

## 4. R1–R5 测试矩阵覆盖对照

> 结论：设计 v1.2 第 3.3 节 R1–R5 的全部用例均已覆盖并通过；无未覆盖项。唯一需说明的是 R1-19 与 2.4.4 帧隔离的语义冲突，见第 5 节。

- **R1 成功/异常模板变量与原样重抛**（R1-01..R1-24）：全部覆盖。
  - 单元：`ParseServiceTest` 的 `rendersResultVariable`、`rendersResultPojoUsingToString`、`rendersNullResultAsNullLiteral`、`rendersErrorObjectAndErrorMessage`、`rendersErrorMessagePropertyIncludingNullMessage`、`rendersErrorMsgClassSimpleNameFallbackValue`、`undefinedVariablesRenderNullWithoutWarn`。
  - 集成：`LogRecordAspectTest` 的 `rendersResultVariableInSuccessTemplate`、`rendersVoidResultAsNull`、`rendersPojoResultUsingToString`、`rendersNullResultAsNullLiteral`、`logsErrorWithErrorObjectAndErrorMessageAndRethrowsSameInstance`、`errorMsgFallsBackToExceptionSimpleNameWhenMessageIsNull`、`errorMsgFallsBackToClassSimpleNameAndThenFullNameForAnonymousClass`、`errorIsRecordedAndRethrownAsSameInstanceForErrorSubclass`（Error）、`checkedExceptionIsRethrownUnchangedAndErrorTemplateWorks`、`emptyErrorTemplateProducesNoErrorLogButStillRethrows`、`syntaxErrorSuccessTemplateFallsBackButReturnsBusinessResult`、`syntaxErrorBeforeTemplateFallsBackAndBusinessContinues`、`syntaxErrorErrorTemplateFallsBackAndOriginalExceptionIsRethrown`、`parseServiceExceptionDuringSuccessIsSwallowedAndBusinessResultReturned`、`parseServiceExceptionDuringErrorDoesNotReplaceBusinessException`、`beforeAndSuccessUndefinedStageVariablesRenderNullWithoutWarn`、`errorTemplateResultReferenceRendersNull`、`stageVariableResultOverridesParameterWithSameNameInSuccessOnly`、`stageVariableResultOverridesContextValueInSuccess`、`contextValueOverridesMethodParameterWithSameNameInSuccess`。
- **R2 注解解析健壮性**（R2-01..R2-16）：全部覆盖（含可选 R2-15 桥接方法）。
  - 代理矩阵：`LogRecordAspectProxyMatrixTest`（JDK/CGLIB × 实现类注解/接口注解、双标注实现类优先、泛型桥接接口）。
  - 参数名：`LogRecordAspectParameterNameTest`（stub 返回真实名、null/空白名、短数组、全 null、发现器抛异常、无参方法、100 次 JDK 代理参数缺失回归）；java-dev `LogRecordAspectUnitTest`。
  - 自动配置：`LogRecordProxyAutoConfigurationTest`（factory/ParseService/advisor 注册、无函数、自定义函数、按类型退让 ParseFunctionFactory/ParseService、按名称退让 `logRecordAdvisor`、无关 Advisor 不误退让）；`LogRecordConsumerAutoConfigurationTest`（消费方包 `com.example.logger.consumer`、不扫描 starter 包、无自定义函数）；`SimpleLoggerSpringBootStarterApplicationTests`；`LogRecordCompatibilityTest`（注解属性/默认值/Target/Retention）。
- **R3 上下文栈健壮性**（R3-01..R3-14）：全部覆盖。
  - `LogRecordContextTest`：空栈安全/不可变空 Map/WARN/重复 close、嵌套隔离、子线程不继承/不污染/不影响父栈、线程池复用无残留。
  - `LogRecordAspectTest`：`nestedAnnotatedMethodsUseStackedContextsAndDoNotLeakValues`、`nestedInnerExceptionIsLoggedInBothFramesAndRethrownSameInstance`、`contextIsCleanAfterFailurePathEvenWithSyntaxErrorTemplate`、`threadPoolReuseDoesNotLeakContextValues`、`blankTemplatesDoNotOpenContextFrame`；`LogRecordAspectParameterNameTest.repeatedInvocationsWithMissingParameterNamesKeepContextClean`。
- **R4 解析与函数健壮性**（R4-01..R4-33）：全部覆盖。
  - `ParseServiceTest`：null/空白模板、合法纯文本/空白规则、参数/对象属性/多级属性、函数正常/未注册/抛异常/返回 null/空工厂、语法错误与尾随内容回退、死循环 `assertTimeoutPreemptively(2s)` 回归、`SpEL` 各类失败与整条回退、未定义变量 `null`、16 线程并发、无 `cache` 字段、`stderr` 无输出、Map 属性限制、null EvaluationContext、README 样例与双花括号回退、WARN 消息格式断言。
  - `ParseFunctionFactoryTest`：null/空列表、空白名、null 元素、重名覆盖 + WARN、`executeBefore`。
  - `LogRecordExpressionEvaluatorTest`、`LogTemplateLexerTest`、`LogTemplateParserTest`：SpEL 语义与 P0 不变 grammar 的词法/解析事实。
- **R5 向后兼容与样例**（R5-01..R5-08）：全部覆盖。
  - `LogRecordAspectTest`：`readmeDiscountSampleLogsBeforeAndSuccess`、`readmeFireSendSampleWithRegisteredFunctionRenders`、`demoFireMultiOneNestedSampleOutputsInnerAndOuterContexts`（demo fireMultiOne 输出与设计逐字一致）、`logEventsUseLogRecordAspectLoggerNameAndRenderedMessageFormat`、`logsBeforeAndSuccessInOrderAndPassesThroughReturnValue`。
  - `ParseServiceTest.readmeDoubleBraceFunctionTemplateFallsBackWithWarn`、`correctedReadmeFunctionTemplateRenders`、`readmeBasicAndObjectTemplatesRender`；`LogRecordCompatibilityTest`；现有 `LogTemplateLexerTest` 升级为断言后通过。

## 5. 缺陷/偏差与遗留问题

本轮验收测试未发现导致测试失败的新实现缺陷；以下为测试中确认的偏差/设计澄清项：

1. **[设计澄清 / 中] 测试矩阵 R1-19 与 2.4.4 帧隔离语义冲突**：R1-19 期望“调用方在方法执行前已 `put(k,before)`，before 模板看到 `before`，方法内改 `put(k,after)` 后 success 看到 `after`”。但 P0 实现（符合 2.4.4 与 2.5.2）在切面入口 `open()` 压入全新空帧，调用方所在外层帧/提前 put 的上下文对本次切面的 before 帧不可见；before 日志只能看到本帧（恒为空）与参数，success 才能看到方法内 put。测试按实际帧隔离语义覆盖为 `beforeTemplateCannotSeeContextValuePutLaterInMethodWhileSuccessDoes`（before:null → success:after）及 R3-03 内外层互不可见；若产品确需“调用方预设上下文对 before 可见”，需要设计明确是复用外层帧还是显式传参，当前实现不满足 R1-19 字面描述。非实现违背 2.4.4，属矩阵行笔误/设计待澄清。
2. **[低 / 偏差] WARN 失败缺少 DEBUG 堆栈**：设计 2.5.2/2.5.6 要求模板/渲染失败除 WARN 摘要外还 `log.debug(..., e)` 输出堆栈；当前 `ParseService` 与 `LogRecordAspect.safeLog` 仅输出 WARN（无 DEBUG 堆栈）。行为（WARN + 回退原模板/原值）与验收一致，仅诊断信息少于设计。
3. **[信息] R1-16 “仅 WARN”与 2.4.3/2.5.2 的 INFO 原始模板输出**：设计 R1-16 写“仅 WARN”，但 2.4.3/2.5.2 规定 safeLog 捕获异常后以原始模板 `log.info`。实现按后者执行；测试断言 WARN（render failed）+ INFO 原始模板 + 业务返回值正常。两者文本略有矛盾，以 2.5.2 为准。
4. **[信息 / 低] `{#a +}` 错误分类**：R4-13 将其列在 SpEL 失败，实际因 grammar `ID` 限制被词法/语法层先拒绝，WARN reason 为 `syntax error: ...`；结果仍是整条原模板回退 + WARN，符合 R4 验收。
5. **[信息 / P1] 已知语法限制仍按 P0 决策保留**：纯文本字面量 `# ( ) } '`、单英文单词 `plain`、函数实参内空白、花括号内空白、Map 属性 `{#m.k}`、不支持运算符/下标等仍 WARN + 回退原模板（P1 语法 v2）。测试同时断言 `stderr` 无 ANTLR 错误输出、无死循环。
6. **[信息 / P1] 工程遗留（非 P0 范围，出自设计/java-dev 报告）**：starter 保留 `SimpleLoggerSpringBootStarterApplication`；demo 未纳入根 pom `<modules>`（根 `mvn clean test` 仅编译/测试 starter）；starter 的 `spring-boot-maven-plugin` 默认 repackage 可能产出 BOOT-INF 布局 jar 影响 reactor 外消费方（java-dev 报告 P1 候选）；`IParseFunction.executeBefore()`/`isBeforeFunction` 仍未被切面使用（P1）。
7. **[信息] `ParseService` 仍保留 `@Service`**：设计 2.5.1 允许“保留但由 `@ConditionalOnMissingBean` 退让”；实测 starter 自身上下文（组件扫描）与消费方包上下文（纯自动配置）均只注册单个 `ParseService` Bean，无重复冲突。

## 6. 遗留问题

- R1-19 语义需架构师/负责人确认（见第 5 节第 1 条）；确认后如需调整实现再补对应用例。
- P1 语法 v2、缓存/AST、`TaskDecorator` 异步传播、`AutoConfiguration.imports`、demo 入 reactor 等按设计留待后续迭代；对应 P0 已知限制测试当前断言“回退原模板 + WARN”，P1 修复后需同步更新为字面量/运算符/MapAccessor 正常渲染断言。
- 本轮未修改 `src/main` 与 pom，未 push、未建 PR。
