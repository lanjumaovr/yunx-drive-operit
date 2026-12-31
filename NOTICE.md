# 版权、改动与第三方依赖 / Legal notices

**云析助手 · 网盘下载（yunx_drive）** 的本项目部分按 GNU Affero General Public License 第 3 版（`AGPL-3.0-only`）发布。许可证正文见 `LICENSE`，本程序不附带担保。下列上游部分的原有版权和许可声明不变。

## 上游：YunX（云析）

**Copyright (C) 2026 CYQawa.** 参考 [YunX 1.3.1 源码快照](https://github.com/CYQawa/YunX/tree/ae85eb0354f12835edeb3ed219dff316bfadeb43)；上游相关源文件保留 GNU AGPL 第 3 版或（可选）后续版本（`AGPL-3.0-or-later`）的声明。[上游许可正文](https://github.com/CYQawa/YunX/blob/ae85eb0354f12835edeb3ed219dff316bfadeb43/LICENSE)。

本项目为非官方 Operit 移植。改动记录（截至 2026-12-31）：将分享链接识别、公开目录请求和分片规划适配到 Operit；使用 TypeScript 重写工具与界面、Java 实现下载和网页会话管理，并以标准库实现 `.yunx` V1/V2 格式互操作；不附带原版 YunX 应用、资源或上游完整源码。1.3.3 增加蓝奏云会话兼容并补齐许可证与对应源码分发。1.3.4 修正原生下载的分片版本一致性和续传校验，新增离线回归。

## 独立依赖 / Separate dependencies

- Operit 是独立的运行宿主，本发布不附带其应用、SDK 文件或标志。`src/host-api.d.ts` 是本项目维护的最小编译期接口声明。
- Node.js、TypeScript、Python、Bash、JDK 和 curl 是独立构建工具，不随包分发。Java DEX 构建还使用 R8 8.7.18（R8 自身为 BSD-3-Clause，包含其他许可证的组件，见其 JAR 内 `LICENSE`）、AOSP API 28 公共 Android 桩（见其 JAR 内 `NOTICES`）和 AndroidX WebKit 1.12.1（Apache-2.0，见发布 AAR 内的许可）。获取地址、固定版本与校验见 `fetch-build-deps.py`；这些 JAR/AAR 不随包分发。运行时由 Android 和 Operit 提供对应实现。
- 发布包的云下载图标由本项目的 `make-logo.py` 生成，不使用 Operit、YunX 或网盘服务商标志。

## 对应源码 / Corresponding Source

本版本的对应源码为同目录或同一发布页面的 `yunx_drive-v1.3.4-agpl-source.zip`，包括 TypeScript、Java、编译期接口、图标生成器、构建与测试脚本。安装包本身是 ZIP，也含对应源码。重建与分发办法见 `README.md`。
