# HTTP 层用 NanoHTTPD，不用 Ktor

WebDAV 端点、清单端点、管理页、状态页共用一个内嵌 HTTP server，选 NanoHTTPD（约 3 个文件、零传递依赖）。代价明确：每个连接一个线程（需换成固定线程池 runner）、`Range`/`206`/`Content-Range` 必须自己实现、无内置 chunked 响应（`Content-Length` 必须算准）、中文路径要自行按 `UTF-8` 解码。

## Considered Options

- **Ktor（CIO 引擎）**：`respondOutputStream`、`Range`、路由都是现成的，能少写约一半代码；但会拖进一整套 Kotlin 协程 HTTP 栈，APK 体积与冷启动都更重，且对 minSdk 26 的盒子没有额外收益。

## Consequences

- 代理模式必须实现：`Range` 解析、`206` + `Content-Range`、上游 5xx 透传、客户端断开时取消上游请求（否则线程与连接泄漏）。
- 每个连接占一个线程，所以流式响应期间该线程被独占：线程池必须固定大小，且管理页与清单请求不能被一个 4K 流饿死。
- 不再有中间件生态：认证、日志、错误体全部手写。
