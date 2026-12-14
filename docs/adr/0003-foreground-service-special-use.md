# 常驻服务使用 specialUse 前台服务类型

**服务进程**要求 7×24 常驻在这台电视盒上，因此清单 `foregroundServiceType` 采用 `specialUse`，而不是语义上更贴切的 `dataSync`。

## Considered Options

- **dataSync**：语义最接近「同步云端数据」，但 `targetSdk` 提到 35 后，`dataSync` 被限制为 24 小时内累计 6 小时，超时系统回调 `Service.onTimeout` 并强制降级。对一个要一直开着的服务是致命的。

## Consequences

- `specialUse` 需要在上架 Google Play 时说明理由；本项目走 sideload 分发，不受此约束。
- 开机自启靠 `BOOT_COMPLETED`，但 Android 12+ 禁止后台启动前台服务，仍需用户在首次安装后手动启动一次（这也是**管理页**存在的原因之一）。
- 国产 ROM 的额外后台清理无法从应用侧根治，第一版不投入保活对抗，改为在管理页暴露「服务是否在运行」的真实状态。
