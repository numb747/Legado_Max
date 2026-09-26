# 协程使用规范（项目级约定）

> 本文件是 Legado_Max 的强制协程约定。项目有一套**自研的链式协程包装**（`io.legado.app.help.coroutine.Coroutine`），
> 与原生 `launch`/`async` 的用法和语义都不同。新人不看本文档极易写错。

## 1. 项目协程 API 总览

所有 `execute` 方法最终都收敛到 `Coroutine.async()`：

```kotlin
// BaseViewModel.kt（Activity/Fragment/DialogFragment/Service/BaseViewModel 中同名方法语义一致）
fun <T> execute(
    scope: CoroutineScope = viewModelScope,   // 各宿主类默认值不同，见下
    context: CoroutineContext = Dispatchers.IO,   // 业务逻辑执行线程
    start: CoroutineStart = CoroutineStart.DEFAULT,
    executeContext: CoroutineContext = Dispatchers.Main, // 回调执行线程
    semaphore: Semaphore? = null,
    block: suspend CoroutineScope.() -> T
): Coroutine<T>
```

| 宿主类                          | `scope` 默认值   | 文件                         |
| ------------------------------- | ---------------- | ---------------------------- |
| `BaseViewModel`                 | `viewModelScope` | `base/BaseViewModel.kt`      |
| `BaseActivity` / `BaseFragment` | `lifecycleScope` | `base/` 对应文件             |
| `BaseDialogFragment`            | `lifecycleScope` | `base/BaseDialogFragment.kt` |
| `BaseService`                   | `lifecycleScope` | `base/BaseService.kt`        |

返回的 `Coroutine<T>` 是**链式包装类**，不是 `kotlinx.coroutines.Coroutine<T>`（接口），别混淆。支持链式方法：

```kotlin
execute {
    // Dispatchers.IO 上执行，suspend 写法
    repository.loadBook()
}
.timeout(8_000)              // 可选，超时控制
.onStart { /* 开始回调，默认 Main */ }
.onSuccess { value ->        // 默认 Dispatchers.Main 回调
    updateUI(value)
}
.onError { t ->              // 默认 Dispatchers.Main 回调
    toastIt(t)
}
.onFinally { /* 必执行 */ }
.onErrorReturn(fallback)     // 出错时返回兜底值，不再抛给 onError 链
```

每个回调可单独指定 `context` 参数切换线程，例如 `.onSuccess(context = Dispatchers.Default) { ... }`。

## 2. 强制规则

1. **View 系屏幕（Activity/Fragment，以及继承 `BaseViewModel` 的 ViewModel）里启动一次性任务，用 `execute`，不要裸 `viewModelScope.launch { }`。**
   理由：项目里 99% 的现有代码是 `execute` 链式风格，错误处理、线程切换、取消语义已统一。混用裸 `launch` 会让错误处理散落各处。
   **例外——Compose 屏幕**：Compose 侧的 ViewModel 不继承 `BaseViewModel`，没有 `execute` 可用；一次性增删改用 `viewModelScope.launch` + `try-catch`（更新 `UiState` + 抛 `Event`），见 `compose/state-events.md` §4.1.1。两者不冲突：`execute` 的 scope 默认就是 `viewModelScope`，取消语义相同，区别只在错误出口（回调链 vs try-catch）。
2. **`execute` 内禁止在 UI 线程做耗时操作。** 默认 `context = Dispatchers.IO`，网络/DB/文件 IO 直接写；CPU 密集（EPUB 解析、大量文本处理）显式传 `context = Dispatchers.Default`。
3. **禁止 `GlobalScope`、禁止 `CoroutineScope(Dispatchers.Main + SupervisorJob())` 手动全局 scope。**
   需要 Application 级后台任务（如缓存清理、定时同步）用 **WorkManager**，不要用长生命周期协程硬扛。
4. **禁止 `runBlocking` 出现在任何非测试代码中。**
   唯一例外是被**同步 API 契约**钉死的位置，逐条列在 §2.1 白名单里；不在名单里的一律改掉。
5. **`Coroutine<T>` 的坑（源码注释原话）：如果协程太快完成，回调可能不执行。**
   即 `onSuccess` 依赖"任务还没完成时挂上回调"这个时序。不要在 `execute { }` 返回后**另起一个延迟任务**再去挂 `.onSuccess`。回调必须在返回值的同步链上挂完。
   需要"启动后立刻返回、稍后再处理结果"的场景，改用 `executeLazy`（`CoroutineStart.LAZY`）或 `submit`。
6. **取消跟随 Scope 走**：`viewModelScope` 在 ViewModel clear 时取消，`lifecycleScope` 在宿主销毁时取消。不要在 `onDestroy` 里手动 cancel 这些 scope。
   需要手动取消单个任务时，持有 `execute` 返回的 `Coroutine<T>` 实例调用其取消方法。

### 2.1 `runBlocking` 豁免白名单

判据是**调用点所在的 API 本身没有 suspend 变体**，且改造它要牵动第三方接口或跨模块契约。
名单外的 `runBlocking` 一律视为违规。新增豁免必须在本文档登记，否则 review 打回。

> 盘点于 2026-09-26。名单里的行号会随迭代漂移，以文件与函数名为准。

| 位置 | 为什么不能改 |
| --- | --- |
| `lib/cronet/CronetCoroutineInterceptor.kt` `intercept` | OkHttp `Interceptor.intercept` 是同步契约，没有 suspend 变体。**其中的超时缺失见下方「已知待修」** |
| `ui/rss/read/ReadRssActivity.kt` `shouldInterceptRequest` | WebView 的 `shouldInterceptRequest` 必须同步返回 `WebResourceResponse?`。注意它在 WebView 内部线程（非主线程）被调用，阻塞的是 WebView 线程池而非 UI |
| `ui/widget/dialog/BottomWebViewDialog.kt` `shouldInterceptRequest` | 同上 |
| `api/ReaderProvider.kt` `insert` | `ContentProvider` 的同步契约（values 进、`Uri?` 出），改成 suspend 就要改 ContentProvider 契约本身 |
| `web/HttpServer.kt` `serve` | NanoHTTPD 的回调是同步的，换异步要重启 server 或换 Web 框架 |
| `help/AppWebDav.kt` `init` | `object` 初始化块由 JVM 同步执行，且内部 `upConfig()` 走网络。改成非阻塞要把 `authorization`/`defaultBookWebDav` 变成 `Deferred`，而它们在 `ReadBook`、`BookController`、`Backup` 等十余处被当非空对象同步使用 |
| `model/remote/RemoteBookWebDav.kt` `init` | 构造函数不能是 suspend。与上一条同批改造，只改一边没用 |
| `utils/RegexExtensions.kt` `replace` | 自研 `Coroutine.async` + `select { onTimeout }` 的组合，超时语义依赖同步阻塞（3 秒后重启应用）。调用方 `BookChapter.getDisplayTitle`、`ContentProcessor.getContent` 都是非 suspend 且被数十处调用，suspend 化是雪崩式改动 |
| `model/ReadSessionRecorder.kt` `saveLocked` | 跑在单线程 `globalExecutor`（非协程环境）上，而 `saveReadSession` 依赖的 DAO 方法全是 `suspend`。改造路径是给 DAO 加非挂起的批量入口，属独立课题 |
| `model/localBook/LocalBook.kt` `downloadRemoteBook` | 非挂起的私有函数，由同为非挂起的导入流程调用；底下的 WebDav 下载是 suspend。与 `AppWebDav` 同类 |
| `modules/rhino/.../RhinoExtensions.kt` 的 `runBlocking` 兜底 | Rhino 的 `captureContinuation` 失败时的兜底路径，JS 侧是同步调用，没有 suspend 可用 |
| `model/SharedJsScope.kt` `resolveJsLibString` | 调用链深（`getScope` → `AnalyzeRule` 的 scope 解析）。改造前只能先加进程内内存缓存降低阻塞频率 |
| `service/HttpReadAloudService.kt` `createDataSourceFactory` | ExoPlayer `DataSource.Factory#createDataSource` 是同步契约。已尽量降低影响：提前 `lifecycleScope.async` 预取，闭包内只做 `withTimeout` 有界等待 |
| `help/JsExtensions.kt` 中 `runBlocking(context)` 的若干绑定 | Rhino JS 语言层面没有 await，JS 侧同步调用 `java.ajax(...)`。要清掉需给规则层提供 `*Await` 版本，属规则书写者的破坏性变更 |
| `model/analyzeRule/AnalyzeUrl.kt` `getStrResponse` / `getResponse` / `getByteArray` / `getInputStream` | 上面那批 JS 绑定的同步桥接。对应的 `*Await` 版本已存在，清理路径是让 JS 绑定层改用 await 版 |
| `model/analyzeRule/AnalyzeRule.kt` `getWebJsResult` / `reGetBook` / `refreshTocUrl` | 同上（`reGetBook`/`refreshTocUrl` 只能在 `preUpdateJs` 里调用） |
| `api/controller/BookController.kt` 的 `getImg` / `refreshToc` / `getBookContent` | 调用方是 `ReaderProvider` 与 `HttpServer` 这两个同步边界（见上）。同步边界本身是豁免理由；**其中的实现问题见下方「已知待修」** |
| `data/entities/BaseSource.kt` `refreshExplore` / `refreshJSLib` | 已有「禁止主线程」前置检查。但调用来源疑似 JS 绑定反射，动手前需先确认 |

**已知待修（不算豁免理由，是因为实现有问题而非 API 契约所致）**：

- `CronetCoroutineInterceptor` 的 `runBlocking()` 未传超时上下文，内部 `withTimeout` 依赖 `chain.call().timeout()`；上游未设超时时 `timeout > 0` 为假，会走 else 分支无限等
- `BookController.getBookContent` 内有 30 秒轮询循环（`runBlocking` + `delay`），会真占住一个线程 30 秒，应改为 `withTimeoutOrNull`
- `BaseSource.refreshExplore` / `refreshJSLib` 的调用来源疑似 JS 绑定反射，确认前无法判断能否 suspend 化
- `RegexExtensions.replace` 与 `SharedJsScope.resolveJsLibString` 的调用链过深，改造前应先加进程内缓存降低阻塞频率

**已清理、不要回退**：`model/Debug.kt` 与 `utils/ToastUtils.kt` 的调试上报走 `DebugLogScope`（专门的进程级 scope，**不是** `GlobalScope`）；`model/ReadBook.kt` 用自身的 `MainScope()`；`Layout` 侧的追加任务用传入的宿主 scope。

## 3. Flow 使用位置

- **Repository 层**对外暴露 `Flow`（数据库监听、网络流），ViewModel 层消费。
- ViewModel 中消费 Flow 订阅 UI 状态：`execute { collect }` 或 `lifecycleScope` + `repeatOnLifecycle(STARTED)`（Compose 场景）。
- **禁止**在 Composable 函数体内直接 `collect` 或读数据库；用 `collectAsStateWithLifecycle()` 之类的桥接。
- 一次性事件（导航、toast）不要塞进 `StateFlow`：View 侧走 `LiveEventBus`，Compose 侧走 `Channel<Event>`（缓冲区分档见 compose/state-events.md §4.1，双轨选型裁决见 live-event-bus-rules.md §3 与 README 速查表）。

## 4. Compose 场景红线

Compose 侧的规则以 compose 目录为准，本文件不再重复维护：

- Composable 禁止直接读 DB / 做耗时计算、`remember` / `derivedStateOf` 使用边界 → [compose/performance.md](compose/performance.md)
- 状态收集必须 `collectAsStateWithLifecycle()`、`LazyColumn` key + stable 参数、事件消费绑定生命周期 → [compose/state-events.md](compose/state-events.md)

## 5. 反面示例（看到就改）

```kotlin
// ❌ GlobalScope
GlobalScope.launch { ... }

// ❌ UI 线程读文件
override fun onCreate(...) {
    val txt = File(path).readText()   // 文件在 UI 线程读，ANR 预定
}

// ❌ 裸 launch 且不处理异常
viewModelScope.launch {
    val book = repo.load()
    updateUI(book)   // 抛异常直接崩，无人接
}

// ✅ 项目标准写法
execute {
    repo.load()
}.onSuccess { book -> updateUI(book) }.onError { t -> toastIt(t) }
```

## 6. 测试

- 单测中用 `kotlinx-coroutines-test` 的 `runTest`，配合 `Dispatchers.setMain`。
- `execute` 链在测试中通过 `context = UnconfinedTestDispatcher` 注入，验证 `onSuccess`/`onError` 链路。
