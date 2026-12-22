# Changelog

All notable changes to the ApiMocktle plugin will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [3.3.1] - 2026-12-22

### 修复（嵌套目录标签）
- Swagger 2 的 `@Api(value = "…")` / `@Api("…")`（默认 `value` 属性）也会作为类目录显示名；同时写 `tags` 与 `value` 时 `tags` 优先。默认/空 `tags` 数组经规则合并后的 `[]` 占位不再遮挡 `value`（此前会表现为目录名变成 `]` 或回退类名）
- Swagger 3 的 `@Tags(...)` 容器（含单个 `@Tag` 与数组写法）在 `swagger3.config` 里此前因 Groovy 表达式写成无效的 `@it…` 而取不到标签，现已修复
- 类标签支持从父类、接口（如注解在 API 接口上的 `@Tag`/`@Api`）及自定义组合注解（Meta-annotation）继承；控制器自身的标签优先
- `UnifiedAnnotationHelper` 支持把嵌套注解归一化为属性映射（`@Tags` 内嵌 `@Tag` 的求值基础）

## [3.3.0] - 2026-12-21

### 新增（导出目录）
- 导出到 ApiMocktle 时目录改为「模块 → 类 → 方法」嵌套：多模块工程一级用 Maven 模块名（artifactId / IDE 模块名），单模块工程用包派生的业务模块名；二级目录取类上 `@Api(tags = "…")` / `@Tag(name = "…")` 的显示名（无注解回退类名）；接口条目挂在类目录下
- 旧版平铺分类（名称 = `xxxController`）里的接口在下次导出时按记录 id 迁移到新类目录（服务端显式带 id 的 save 允许改归属）；不支持 `parentId` 的旧服务端/标准 YApi 退回旧的平铺分类
- `getCatMenu` 解析 `parentId`，`add_cat` 支持 `parent_id`；目录解析按（父目录 id，名称）匹配
- API 仪表盘树同步改为「模块 → 类（`@Api(tags)` / `@Tag(name)` 显示名）→ 接口」分组；扫描阶段统一补全 Maven 模块与类级注解显示名，仪表盘与导出共用同一套分组规则
- 清理旧导出流程遗留：删除无调用方的 `findOrCreateCart` 与旧的两参 `uploadApi` 及对应陈旧测试，模块解析逻辑统一到 `EndpointGroupingEnricher`

### 修复（日志刷屏）
- 热路径逐条追踪日志由 `INFO` 降级为 `DEBUG`，`src/main` 的 `LOG.info` 从 66 处降至 35 处
- 涉及 `SpringMvcClassExporter`(9)、`FeignClassExporter`(8)、`EndpointBuilder`(4)、
  `DefaultPsiClassHelper`(3)、`ApiScanner`(5)、`RegexParser`(1)、`ExtensionConfigSource`(1)
- 消息含递归 `ObjectModel.toString()` 的 2 处日志加 `LOG.isDebugEnabled` 守卫，避免 debug 关闭时仍付出序列化代价
- 统一 `ApiScanner` 中 `Enabled exporters` 的级别不一致（一处 info 一处 debug）
- 保留符合规范的 `INFO`：扫描开始/完成、控制器类与端点计数、元素数超限告警

### 修复（规则引擎）
- `RegexParser` 不再静默吞掉非法正则：配置里写错的 pattern 以前会让规则**完全无声地失效**
  （每次求值都返回 null，看起来像"规则不适用"而非"规则写错了"），现在会以 `WARN` 报出 pattern 与原因
- 告警按 pattern 去重，**同一错误 pattern 只告警一次**，避免修复本身在热循环里造成新的日志刷屏
- 顺带覆盖正则求值期异常（如灾难性回溯导致的 `StackOverflowError`）：跳过该规则并告警一次，不再无声丢失

> 背景：实测一次导出/扫描曾产生 **37,733 行**插件日志，占 `idea.log` 的 **96.4%**。
> `idea.log` 按 10MB 轮转，插件垃圾日志在约 30 分钟内吃光 12 个滚动位，
> 导致用户排查 IDE 闪退时找不到任何崩溃上下文。降级后同类扫描的插件日志降至数十行量级。
> 需要逐条追踪时，可在 `Help → Diagnostic Tools → Debug Log Settings` 添加 `#com.apimocktle` 临时开启。

---

## [3.2.0] - 2026-11-20

### 新增（国际化）
- 插件界面文案全面外部化到资源包 `messages/ApiMocktleBundle`，跟随 **IDE 界面语言**切换
- 英文为基线（`ApiMocktleBundle.properties`），中文为覆盖层（`ApiMocktleBundle_zh_CN.properties`），各 282 条
- 菜单与 action 文案按平台约定本地化（`<resource-bundle>` + `action.<id>.text` / `group.<id>.text`）
- 插件说明改为中英双语（先英文后中文）
- README 改为中英双语，新增 `README.zh-CN.md` 与顶部语言切换链接

### 修复
- 修复菜单直接显示 `%action.xxx.text` 字面量的问题（`plugin.xml` 不支持 `%key` 语法）
- 修复 action 文案 key 改名导致 `ExportToYapiAction` 无法实例化的问题
- 修复 `AddRepoDlg` 用中文字面量判断仓库类型的问题（翻译后类型会全部落回 `CUSTOM`）
- 修复设置页 tab 定位依赖显示文案的问题

### 测试
- 新增 `ActionLocalizationTest`：通过平台 `ActionManager` 验证 action/group 文案确实被解析
- 新增 `ApiMocktleBundleTest`：校验中英文 key 集合、占位符、重复 key、编码一致性

### 文档
- README 修正 10 处与当前代码不符的描述（JAX-RS、gRPC、Scala/Groovy、已移除的功能、兼容性版本等）
- 新增 `.trellis/spec/backend/i18n-guidelines.md` 记录国际化约定与踩坑

---

## [3.0.0] - 2026-06-13

### 精简（移除）
- 移除 JAX-RS 支持（6 文件 + 测试）
- 移除 Spring Actuator 端点支持（3 文件 + 测试）
- 移除 Groovy/Scala PSI 适配器（2 文件 + 空壳 XML）
- 移除 IntelliJHttpClient（仅保留 Apache HttpClient）
- 移除 Dashboard API 调试功能（请求执行、环境变量、编辑缓存、请求历史、Cookie 持久化、脚本拦截器）
- 移除 PmScript 脚本执行器全套（~15 文件）
- 移除脚本执行器（ScriptExecutorDialog）
- 移除 API Search Everywhere
- 移除远程配置（RemoteConfigSource）
- 移除 PropertiesFormatter（死代码）
- 移除 POSTMAN_* RuleKeys
- 移除空壳服务（ApiMocktleApplicationService、ApiMocktleProjectService）

### 优化
- 设置面板重组：新标签页结构（API 扫描 / YAPI 导出 / Mock Agent / 扩展配置 / 高级）
- 每个设置项增加 ? 说明弹窗
- 删除内置配置、远程配置标签页（功能已移除）
- EndpointDetailsPanel 从可编辑改为只读详情展示
- Jackson → Gson 统一（MockAgentManager 迁移）

### 修复
- 修复 ResolvedTypes.superClasses() 中 PSI read action 线程模型违规

### 依赖变更
- 移除 Jackson 依赖（jackson-databind、jackson-annotations、jackson-core）
- 移除 Scala 插件依赖（org.intellij.scala:2023.3.19）
- 移除 Groovy 可选插件依赖（org.intellij.groovy）

---

## [3.1.1] - 2026-04-28

### Added
-  show response JSON demo when viewing API endpoint
-  add depth and element count limits to prevent OOM in object model building

### Fixed
-  fix config parsing and extension sources loading issues
-  keep api dashboard in bottom tool window

---

## [3.1.0] - 2026-04-26

### Added
-  add Postman-compatible script execution with PmScriptExecutor as project service
-  support Scala/Kotlin/Groovy language adapters for PSI integration
-  improve settings panel usability
-  extract ClassNameConstants and InheritanceHelper with cached inheritance checks

### Changed
-  extract shared EndpointBuilder from ClassExporters

### Improved
- test: add unit tests for ScriptSupport, EventBus, RequestPersistence, RepositoryService, MavenHelper, ModuleHelper
- docs: update README files with comprehensive feature documentation

---

## [3.0.9] - 2026-04-20

### Fixed
-  use full version in release download link

### Improved
- amend: improve YapiUpdateConfirmationDialog UI layout (#1322)
- test: add unit tests for IDE actions, settings, and utilities

---

## [3.0.8] - 2026-04-19

### Added
-  add YAPI mock rules support with separate extension config (#1320)
-  add variable resolution support in ApiDashboard
-  handle properties.prefix rule in FieldsToPropertiesAction
-  render markdown to HTML when exporting APIs to YAPI (#1318)
-  enhance script PSI context with class introspection methods and fix Swing dispatcher modality
-  remember export dialog options for better UX
-  add concurrent API scanning option for better performance
-  add rule-based configuration support with cache invalidation

### Improved
- amend: rename rule key 'module' to 'yapi.project' with backward-compatible aliases (#1319)
- test: add missing unit tests and fix test failures
- test: improve test coverage across multiple packages
- perf: optimize rule engine with Flow-based lazy evaluation
- perf: optimize exporter selection with framework availability caching

---

## [3.0.7] - 2026-04-15

### Added
-  add YAPI API update confirmation with multiple export modes (#1311)

### Fixed
- fix(extension): add fastjson and yapi to known extensions
-  Postman workspace and collections stuck on loading in modal dialog
-  add missing same-package imports in test resources

### Changed
-  remove enum mapping extensions and related configs (#1312)

---

## [3.0.6] - 2026-04-15

### Added
-  support URL paste in API Search Everywhere with path variable matching
-  support api.status&api.open rule and fix tag export for YAPI (#1307)

### Fixed
-  resolve JacksonConfigIntegrationTest failures for @JsonUnwrapped and @JsonView
-  implement proper enum.use.custom resolution with unified enum handling
-  ensure fieldContext is always available for field rule evaluation
-  inject fieldContext correctly into Groovy rule engine scripts
-  resolve EDT threading violations in API dashboard navigation (#652)

### Improved
- chore: cleanup unused test resource files
- amend: remove Recommend settings from plugin configuration
- amend: simplify SettingBinder and RuleEngine APIs

---

## [3.0.4] - 2026-04-13

### Added
-  add API endpoint selection panel to ExportDialog
-  add PsiType-aware rule evaluation for json.rule.convert
-  replace recommend config system with extension-based system
-  add ConfigSyncService with coroutine-based debounce for config reload
-  add on-demand Swagger config loading and API lifecycle events

### Fixed
-  resolve generic types in API method params
-  export multipart and file-like params as FILE type
-  NegationParser should return null for null input
-  respect ExportDialog output path and handle user cancellation properly
-  resolve IDE freeze on startup (issue #1299) and improve script engine management
-  prevent OOM from circular ObjectModel references in markdown formatter
-  resolve export silent failure and threading issues

### Changed
-  refactor event system and remove deprecated ActionContext

### Improved
- perf: use fine-grained ReadAction scoping in API exporters (#646)
- chore: remove unused SPI infrastructure and MethodFilter
- chore: remove redundant documentation
- chore: update project branding from EasyAPI to EasyYapi

---

## [3.0.3] - 2026-04-08

### Fixed
-  support inherited method annotations and dashboard navigation
-  support forked yapi success response format (#1296)
-  support inherited API mappings and correct Feign metadata access (#633)

---

## [3.0.2] - 2026-04-06

### Added

- add gRPC support
- support file-type form params in API dashboard
- refactor YapiApiClient - extract interface, add provider, fix project ID resolution

### Fixed

- correct version extraction in release workflow
- catch CancellationException in ReadActionDispatcher to prevent unhandled coroutine exception

### Improved

- amend: improve HTTP client export and add format filtering

---

## [3.0.1] - 2026-04-02

### Added

- add toString() methods to ScriptPsi contexts

### Fixed

- expire setting binder cache after timeout
- improve yapi token diagnostics and test coverage (#1292)
- improve API scan performance and add auto-scan toggle
- inherited controller export — superMethod perf, generic param scoping, resolver early-exit
- add path formatting/sanitization for YAPI export (#1288)

---

## [3.0.0] - TBD

### Added

- Complete rewrite with modern Kotlin architecture
- Kotlin coroutines for all async operations
- Structured concurrency with custom IdeDispatchers
- Type-safe API models using sealed classes
- Hybrid dependency injection (IntelliJ services + OperationScope)
- Improved PSI threading with self-contained read/write actions
- Enhanced type resolution system with generic context support
- Modern event bus implementation using Kotlin Flow

### Changed

- Migrated from Java/Guice to Kotlin/coroutines
- Replaced ThreadPool with CoroutineScope
- Updated minimum IDE version to 2023.1.3
- Updated minimum JDK version to 17
- Kotlin version updated to 2.1.0

### Improved

- Better error handling with Result types
- More maintainable code structure
- Improved performance with structured concurrency
- Enhanced language adapter system (Java, Kotlin, Scala, Groovy)

### Migration Notes

- This is a major version with breaking changes in internal APIs
- Plugin ID remains the same for seamless user migration
- All user-facing features from v2.x are preserved
- Configuration and settings are compatible with previous versions

---

## [2.8.4] - Previous Release

For changes in version 2.x and earlier, please refer to
the [easy-yapi repository](https://github.com/tangcent/easy-yapi).
