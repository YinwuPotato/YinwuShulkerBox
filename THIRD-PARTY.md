# 第三方代码与许可

## OpenShulker / mmmOpenShulker

- 上游项目：`timename/OpenShulker`
- 上游原作者：`mc506lw`
- 二次开发版：`mmmOpenShulker 3.0.0`，维护者 `Xiaomenxin`（本仓库源码直接来源）
- 许可：**MIT License**，Copyright (c) 2026 mc506lw / Copyright (c) 2026 Xiaomenxin (modifications)（见 `LICENSE`）

本项目的 21 个主源文件由上述 `mmmOpenShulker 3.0.0` 逐行同步改写而来：文件行数与上游一致，
`1.0.0` 时差异仅为身份相关行（package、类名、插件名、命令、权限、线程名、日志文案、数据库文件名）；
`1.0.1` 起另有 `TransactionCoordinator` / `PlayerInventorySnapshot` 两处**行为修复**（Shift 点击，见 `README.md`）。
事务状态机、SQLite 参数、线程模型与判定条件未改动。类与上游的对应关系：

| 本仓库 | 上游 |
|---|---|
| `YinwuShulkerBox` | `MmmOpenShulkerPlugin` |
| `ShulkerAdminCommand` | `MmmOpenShulkerCommand` |
| 其余 19 个类 | 同名 |

按 MIT 要求，**保留上游版权与许可声明**（`LICENSE` 原文未改动）。本插件当前以 MIT 使用；
OpenShulker 与 mmmOpenShulker 是各自作者的作品，与本项目无隶属关系。


## 后续维护

新版使用 `build-javac.bat` 和本地 Canvas 依赖完成编译。交互、恢复、包追踪与启动流程的后续改动见 [README](README.md)。
