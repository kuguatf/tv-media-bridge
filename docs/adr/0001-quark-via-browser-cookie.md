# 夸克通过浏览器 Cookie 接入，藏在 CloudProvider 接口后面

夸克没有面向个人开发者的稳定开放平台，社区方案一律是抓浏览器 Cookie + 调用其 web 接口。我们第一版就走 Cookie：用户在管理页粘贴 Cookie，`Credential` 归属于**挂载点**，过期后由管理页提示重新粘贴。

## Considered Options

- **官方开放平台**：需要开发者资质与应用审核，个人基本拿不到，且拿到前无法开工。
- **用 gomobile 把 AList 的 Go 驱动编进 APK**：稳定性最高（社区持续跟进夸克改版），但要在 APK 里塞 Go 运行时与 JNI 桥接，体积增加约 15–25MB，调试与崩溃定位成本显著上升。

## Consequences

- 「Cookie 过期」是常态功能而非缺陷：管理页必须有显式的失效状态与一键更新入口，WebDAV 侧必须以可诊断的方式失败而不是假装空目录。
- 网盘访问统一抽象为 `CloudProvider`，夸克只是「Cookie 凭据的一种实现」；将来换官方 API 或换驱动，不改上层 WebDAV 与代理逻辑。
