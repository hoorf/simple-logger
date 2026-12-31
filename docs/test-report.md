# simple-logger 单元测试基线报告（master 基线）

## 1. 基本信息

- 工作区分支：`hoorf/test-eng`（基于 master `073daaf`），仅修改 `simple-logger-spring-boot-starter/src/test` 与本文档，未改 `src/main`、未改 pom、未新增依赖。
- 环境：OpenJDK 1.8.0_422，Apache Maven 3.9.6，Spring Boot 2.6.2。
- 测试依赖（全部来自现有 pom）：JUnit Jupiter 5.8.2、AssertJ 3.21.0、spring-boot-starter-test、spring-test（`ReflectionTestUtils`）、logback-classic（`ListAppender`）。
- 验证命令：`mvn test`（仓库根目录）。
- 结果：`Tests run: 102, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`；连续执行两次结果一致。

## 2. 测试文件清单与用例数

| 测试文件（相对仓库根目录） | 测试方法数（注解） | 实际执行用例数 |
| --- | ---: | ---: |
| `simple-logger-spring-boot-starter/src/test/java/org/github/hoorf/logger/antlr/LogTemplateLexerTest.java` | 10 | 10 |
| `simple-logger-spring-boot-starter/src/test/java/org/github/hoorf/logger/antlr/LogTemplateParserTest.java` | 15 | 20 |
| `simple-logger-spring-boot-starter/src/test/java/org/github/hoorf/logger/parse/ParseServiceTest.java` | 23 | 28 |
| `simple-logger-spring-boot-starter/src/test/java/org/github/hoorf/logger/parse/ParseFunctionFactoryTest.java` | 8 | 8 |
| `simple-logger-spring-boot-starter/src/test/java/org/github/hoorf/logger/parse/LogRecordExpressionEvaluatorTest.java` | 6 | 6 |
| `simple-logger-spring-boot-starter/src/test/java/org/github/hoorf/logger/model/LogRecordContextTest.java` | 7 | 7 |
| `simple-logger-spring-boot-starter/src/test/java/org/github/hoorf/logger/model/LogRecordOperationSourceTest.java` | 3 | 3 |
| `simple-logger-spring-boot-starter/src/test/java/org/github/hoorf/logger/aop/LogRecordAspectTest.java` | 12 | 12 |
| `simple-logger-spring-boot-starter/src/test/java/org/github/hoorf/logger/config/LogRecordProxyAutoConfigurationTest.java` | 4 | 4 |
| `simple-logger-spring-boot-starter/src/test/java/org/github/hoorf/logger/SimpleLoggerSpringBootStarterApplicationTests.java` | 4 | 4 |
| **合计** | **92** | **102** |

说明：参数化用例（`@ParameterizedTest`）按数据集展开计入“实际执行用例数”。既有测试辅助类 `parse/SearchNoFunction.java` 保留并复用。

## 3. 覆盖点

### 3.1 ANTLR 模板词法/语法
- 纯文本、`{#param}`、`{#obj.field}`、`{fn({#x})}`、多段混合、相邻表达式、空白跳过。
- 词法 token 序列（FO/ROOT/ID/FC/MO/MC/STR/EOF）与文本断言。
- 语法错误模板：`{#orderNo`、`{}`、`{#}`、`{searchNo({#orderNo})`、`\t\n`、函数参数内空白、README/demo 双花括号写法。

### 3.2 ParseService
- 普通属性模板、多参数、对象属性/多级属性、非 String 属性转文本。
- 自定义函数模板、函数实参为 SpEL 求值结果、多个函数/参数混合、相邻模板拼接、未知函数回退为实参值。
- 语法错误回退原始模板；SpEL 属性不存在回退；函数抛异常回退且不向外抛；缺失变量渲染为 `null`、传给函数为 `null`；null 模板；空模板（记录当前实现行为）；functionFactory 未注入或函数列表为空时的回退行为。
- `LogRecordExpressionEvaluatorTest` 覆盖 ParseService 依赖的 SpEL 语义（变量、嵌套属性、类型转换、缺失变量、属性不存在抛 `SpelEvaluationException`）。

### 3.3 ParseFunctionFactory
- 按 `functionName()` 注册与查找、未知名称返回 null、`getFunction(null)` 返回 null。
- 空/`null` 函数名被过滤；仅剩空名函数时查找返回 null 不抛异常。
- 重名函数后者覆盖前者；`executeBefore()` 与 `isBeforeFunction()`。
- 空函数列表 / null 函数列表：构造不抛异常，查找抛 `NullPointerException`（记录当前行为）。

### 3.4 LogRecordContext
- open/put/get/close 栈语义；嵌套 open 使用独立 Map、close 恢复外层上下文；`put` 写入当前栈顶；空栈 `get`/`put`/`close` 均抛 `EmptyStackException`；子线程继承当前上下文值。
- 测试通过 `@BeforeEach`/`@AfterEach` 清空线程上下文，避免静态 ThreadLocal 状态串扰。

### 3.5 LogRecordAspect（AspectJProxyFactory + logback ListAppender）
- before/success 日志顺序（方法体内无日志时断言 before 已输出）；返回值透传。
- 成功路径 success 模板可读取方法内 `LogRecordContext.put` 的值。
- 失败路径：异常模板输出、异常原样重抛（RuntimeException 与受检 IOException 均按同一实例断言）、未配置 error 模板时仅输出 before；异常后上下文已出栈。
- 嵌套 `@LogRecord` 调用：内层/外层各自上下文与日志顺序（inner:李四 → outer:张三），外层上下文在内层 close 后恢复。
- 自定义函数模板、未知函数回退、语法错误模板原样输出、无模板/纯空白模板不输出日志。
- success 模板引用 `#result` 当前渲染为 `null`（已知缺陷，见第 4 节）。
- 日志捕获使用 logback `ListAppender` 挂载到 `LogRecordAspect` 专属 logger，测试结束 detach 并恢复日志级别，不依赖日志文件与系统时间。

### 3.6 自动配置 / Spring 上下文冒烟
- `LogRecordProxyAutoConfiguration` 在无 `IParseFunction` Bean 时仍创建 `ParseFunctionFactory`；存在自定义函数 Bean 时按名称注册并被 `ParseService` 正确装配。
- `SimpleLoggerSpringBootStarterApplicationTests` 加强为：上下文与 `ParseService`/`ParseFunctionFactory`/`LogRecordAspect` Bean 存在断言；参数模板与纯文本求值断言；默认无自定义函数时的行为断言。

## 4. 缺陷清单（未修改主代码，仅记录；相关测试以 `_knownLimitation` 命名锁定当前行为）

> 注意：第 4 节中的 `_knownLimitation` 测试断言的是 **master 当前行为**，修复缺陷时需同步更新这些断言。

1. **[高] README/demo 自定义函数语法与生成代码不一致，文档示例实际不生效**
   - 位置：`README.md` 第 83、90 行；`demo/src/main/java/org/github/hoorf/controller/OrderController.java` 第 49 行；`simple-logger-spring-boot-starter/src/main/java/org/github/hoorf/logger/antlr/LogTemplate.g4` 第 6 行；生成类 `LogTemplateParser.java`/`LogTemplateLexer.java`（含 `MO`/`MC` 括号 token）。
   - 现象：README/demo 使用 `{searchSendInfo{{#orderInfo.id}}}`（双花括号），但当前生成 parser 要求 `{methodName({#param})}`（单花括号 + 圆括号）。demo 模板产生 3 个语法错误，`ParseService` 回退输出原始模板，自定义函数根本不被调用。另外磁盘上的 `.g4` 文法仍是旧版（`method : FO methodName FO param FC FC`），与生成的 `LogTemplateParser.java`（认 `(`/`)`）不一致，用该 `.g4` 重新生成会破坏现有 `{fn({#x})}` 语法。
   - 复现：`new ParseService().getExpression("订单id->{#orderInfo.id},开始发货,发货信息->{searchSendInfo{{#orderInfo.id}}}", ctx)` 返回原模板；`LogTemplateParser` 报 3 个 syntax error。
   - 测试：`ParseServiceTest.readmeDoubleBraceFunctionTemplateFallsBackToOriginalTemplate`、`LogTemplateParserTest.rejectsReadmeDoubleBraceFunctionSyntax`。
   - 建议：统一 README、demo 与 `.g4` 文法，并补齐 grammar 生成插件/版本锁定。

2. **[高] 无自定义函数时 `ParseFunctionFactory` 内部 Map 为 null，查询抛 NPE**
   - 位置：`ParseFunctionFactory.java` 第 13-17 行（`CollectionUtils.isEmpty` 直接 `return`，未初始化 `allFunctionMap`）、第 26-32 行（`getFunction`/`isBeforeFunction` 直接解引用）；`LogRecordProxyAutoConfiguration.java` 第 15 行在无 `IParseFunction` Bean 时必然传入空 List；`ParseService.java` 第 72 行调用并依赖第 35 行兜底。
   - 现象：`new ParseFunctionFactory(Collections.emptyList())` 或 `null` 构造成功，但 `getFunction`/`isBeforeFunction` 抛 `NullPointerException`。集成到 Spring 后，应用若未注册任何自定义函数，任何 `{fn({#x})}` 模板都会在 ParseService 内部抛 NPE 并被整体回退为原模板（而注册了任意一个函数时，未知函数会回退为实参值，两种行为不一致），同时每次调用产生 ERROR 日志与堆栈。
   - 复现：`ParseFunctionFactory f = new ParseFunctionFactory(Collections.emptyList()); f.getFunction("x");`
   - 测试：`ParseFunctionFactoryTest.emptyFunctionListConstructorDoesNotThrowButLookupThrowsNullPointerException_knownLimitation`、`nullFunctionListConstructorDoesNotThrowButLookupThrowsNullPointerException_knownLimitation`、`LogRecordProxyAutoConfigurationTest.createsParseFunctionFactoryBeanWithoutAnyFunctions`、`SimpleLoggerSpringBootStarterApplicationTests.starterContextHasNoCustomParseFunctionsByDefault`。
   - 建议：构造开始即 `allFunctionMap = Collections.emptyMap()`（或 `new HashMap<>()`）；`getFunction`/`isBeforeFunction` 对 null Map 做空安全处理。

3. **[中] success 模板无法引用方法返回值 `#result`**
   - 位置：`LogRecordAspect.java` 第 47-65 行。`evaluationContext` 仅写入方法参数与 `LogRecordContext` 内容，`joinPoint.proceed()` 的返回值未放入上下文。
   - 现象：`@LogRecord(success = "结果:{#result}")` 输出 `结果:null`，无法在成功日志中记录返回值。
   - 复现：`LogRecordAspectTest.successTemplateCannotReferenceReturnValue_resultRendersNull_knownLimitation`。
   - 建议：`proceed()` 之后、输出 success 日志之前 `evaluationContext.setVariable("result", result)`，并在 README 说明。

4. **[中] `LogRecordContext` 空栈操作直接抛 `EmptyStackException`；子线程共享同一 Stack 引用**
   - 位置：`LogRecordContext.java` 第 10-15 行（`InheritableThreadLocal` 未重写 `childValue`）、第 17-31 行（`get` 直接 `peek`、`put` 直接 `peek`、`close` 直接 `pop`）。
   - 现象：未 `open()` 时调用 `get()`/`put()`/`close()` 抛 `EmptyStackException`；业务代码在未被 `@LogRecord` 代理的方法中调用 `LogRecordContext.put(...)` 会直接失败。子线程继承的是父线程 Stack 同一引用，子线程 `open`/`close` 会影响父线程栈（并发/线程池场景有污染风险）。
   - 复现：`LogRecordContext.get()`（空栈）；`LogRecordContextTest.*`。
   - 测试：`LogRecordContextTest.getOnEmptyStackThrowsEmptyStackException`、`putOnEmptyStackThrowsEmptyStackException`、`closeOnEmptyStackThrowsEmptyStackException`、`childThreadInheritsCurrentContext`。
   - 建议：`get` 空栈返回空 Map 或给出明确异常/自动 open 策略；`childValue` 复制 Map/Stack 或文档声明不支持异步线程。

5. **[中] 空字符串模板返回 `"<EOF>"` 而非空字符串**
   - 位置：`ParseService.java` 第 41-66 行（`CharStreams.fromString("")` 后 ANTLR 生成 EOF 错误节点，visitor 第 61 行追加 `child.getText()` 得到 `"<EOF>"`）。
   - 现象：`parseService.getExpression("", ctx)` 返回 `"<EOF>"`；`null` 模板则经异常兜底返回 `null`（并打 ERROR 日志）。
   - 复现：`ParseServiceTest.emptyTemplateReturnsEofMarker_knownLimitation`。
   - 建议：入口对 `null`/空串直接返回原值（空串返回 `""`），避免无意义的解析与异常日志。

6. **[中] 参数名发现可能 NPE；JDK 接口代理下注解获取可能 NPE**
   - 位置：`LogRecordAspect.java` 第 28 行 `LocalVariableTableParameterNameDiscoverer`、第 48-52 行（`parameterNames` 为 null 时 `parameterNames.length` NPE）、第 42/54 行（`MethodSignature.getMethod()` 在 JDK 接口代理下是接口方法，`method.getAnnotation(LogRecord.class)` 可能为 null，第 55 行 `new LogRecordOperationSource(null)` 后在 `hasBefore()` 抛 NPE）。
   - 现象：测试/生产代码若以 `-g:none` 编译（无 LocalVariableTable）、使用接口方法或无调试信息类，切面抛 NPE，方法无法执行。Spring Boot 默认 `proxyTargetClass=true` 且 Maven 默认 `debug=true` 可掩盖该问题。
   - 建议：`getParameterNames` 结果判空（可回退 `DefaultParameterNameDiscoverer`）；用 `AopUtils.getMostSpecificMethod`/`AnnotatedElementUtils.findMergedAnnotation` 获取真实方法与注解。

7. **[中] 词法/语法对普通文本中的标点、单词处理存在静默截断或误报**
   - 位置：`LogTemplate.g4` 第 14 行 token 定义；生成的 `LogTemplateLexer.java`（`ID` 规则先于 `STR`、`STR` 排除 `{ } #`，`STR` 先于 `WS` 导致单个空格匹配为 STR）；`LogTemplateParser.java` 第 111-143 行 `content()` 遇到非 `FO/STR` token 直接结束且不报错。
   - 现象：
     - `"100% 完成 (ok)"` 解析无语法错误，但输出 `"100% 完成 "`（`(ok)` 被静默丢弃）；
     - `"文本}"` 输出 `"文本"`（`}` 被静默丢弃）；
     - 单个 ASCII 单词 `"plain"` 被识别为 `ID` 而非 `STR`，产生语法错误（`ParseService` 因回退恰好返回原文，但每次调用打 WARN 日志）；
     - 函数参数内带空格 `{fn( {#x} )}` 因空格被识别为 `STR` 而报语法错误并回退。
   - 测试：`LogTemplateParserTest.silentlyDropsPlainTextAfterParenthesisToken_knownLimitation`、`silentlyIgnoresBareClosingBraceInPlainText_knownLimitation`、`singleWordPlainTextProducesSyntaxError_knownLimitation`；`LogTemplateLexerTest.singleWordPlainTextIsLexedAsIdentifier_knownLimitation`；`ParseServiceTest.singleWordEnglishPlainTextIsReturnedViaFallback`、`whitespaceInsideFunctionArgumentsFallsBackToOriginalTemplate`。
   - 建议：调整 lexer 规则（限定 `ID` 仅在模板语法上下文使用，或让 `STR` 优先级/字符集更合理），parser 对未消费 token 报错；普通文本中的 `()`、`#`、`}` 不应被吞掉。

8. **[低] `LogRecordAspect` 的异常与注解覆盖范围有限**
   - 位置：`LogRecordAspect.java` 第 67 行仅 `catch (Exception e)`（`Error` 不记录 error 日志，但 finally 仍会 close）、第 54 行直接 `method.getAnnotation` 不支持组合注解、第 57/68 行 `MethodExecuteResult` 构造后立即被覆盖、`msg` 字段未使用。
   - 建议：按需捕获 `Throwable` 或明确文档边界；使用 `AnnotatedElementUtils`；清理无用赋值。

9. **[低] `ParseService` 异常日志占位符不生效**
   - 位置：`ParseService.java` 第 36 行 `log.error("template parse error for {}", e);`。
   - 现象：SLF4J 将唯一 Throwable 参数作为异常堆栈，消息中残留字面量 `{}`（测试日志可见 `template parse error for {}` 后跟堆栈），且未打印模板内容。
   - 建议：改为 `log.error("template parse error for {}", template, e)`。

10. **[低] 死代码与工程卫生**
    - `ParseService.java` 第 24 行注入的 Guava `cache`（30s 过期）从未读写，模板缓存实际未实现；
    - `LogRecordProxyAutoConfiguration.java` 第 5 行导入 `ConditionalOnMissingBean` 未使用；
    - `simple-logger-spring-boot-starter/pom.xml` 第 37-41 行与 48-52 行重复声明 `spring-boot-starter-test`；
    - 根 `pom.xml` 的 `<modules>` 未包含 `demo`（demo 模块不会被根构建编译）。

## 5. 遗留问题 / 说明

- 本轮仅建立 master 基线测试，未涉及 java-dev 正在开发的新特性分支；后续特性合并后需在新分支上补充/更新测试。
- 上述 `_knownLimitation` 用例用于锁定当前行为，若主代码修复对应缺陷，这些断言需要同步修改为期望的正确行为。
- 测试完全离线、不依赖日志文件/系统时间/执行顺序；`LogRecordContext` 的 ThreadLocal 在各测试前后均清空；logback appender 与 logger 级别均在 `@AfterEach` 恢复。
- 未修改 `src/main`，未修改任何 pom，未新增依赖；未 push、未建 PR。
