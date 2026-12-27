# YinwuShulkerBox · 随身潜影盒

[下载 1.0.21 版](https://github.com/YinwuPotato/YinwuShulkerBox/releases/latest) · [第三方许可](THIRD-PARTY.md)

把手上的潜影盒**直接打开**：生存/冒险模式里手持**单个**原版潜影盒**右键空气**，进入事务式虚拟界面；
**只有正常关闭界面才提交**。死亡、传送、换世界、退出、执行命令、外部背包操作或闲置超时会中断编辑。崩溃后会按事务阶段恢复，无法确认背包状态时转交管理员处理。

- **当前版本**：`1.0.21` · **目标服务端**：Canvas 26.4.1（Folia 区域线程）· **构建**：JDK 25 / `--release 21`
- **上游**：`timename/OpenShulker` → 二次开发版 `mmmOpenShulker 3.0.0`（MIT，见 `THIRD-PARTY.md`）

---

## 1.0.21 更新

- 修复数字键和 F 键换物时对潜影盒嵌套及来源槽的检查，普通物品仍可正常交换。
- 打开、关闭和提交的异步回调会核对当前会话与背包。旧回调不会关闭后来打开的窗口，也不会用过期快照覆盖玩家的新物品。
- 恢复时逐槽核对最近写入数据库的背包与光标。无法确认的记录转为 `PENDING`，等待管理员核对。

## 功能与安全边界

| 项 | 行为 |
|---|---|
| **触发** | 只响应 `RIGHT_CLICK_AIR`；右键**方块**完全交给原版与 WorldGuard/Residence 等保护插件，本插件不插手 |
| **唯一性** | 只有**数量为 1** 的潜影盒能开（堆叠的会被拒绝并提示） |
| **界面** | 顶部 27 格 = 虚拟潜影盒；下面是**真实玩家背包**（不复制、不分页） |
| **操作** | 支持左键、右键、**Shift 左/右键（两侧都可搬）**、数字键、F 键；支持双击收集、拖拽和 Q 丢弃，禁止丢弃来源盒和创造复制 |
| **嵌套** | 不允许把潜影盒放进潜影盒（Shift 搬潜影盒会提示拒绝）；作为来源的那格潜影盒**锁定**，不能移动/交换/再次打开 |
| **放弃条件** | 闲置 10 分钟、死亡、传送、换世界、退出、命令、外部容器行为，全部放弃虚拟编辑 |
| **邻居安全** | 玩家社区里只能开自己背包里的潜影盒，不能借本插件绕过区域保护放方块 |

## 安装与升级

1. 使用 Canvas 后端，确认运行环境提供 SQLite JDBC 驱动。请先备份 `plugins/YinwuShulkerBox/` 及其事务数据库。
2. 停服后移出旧版，将 `yinwu-shulkerbox-1.0.21.jar` 放进生存或冒险后端的 `plugins/`，然后重启。请勿安装到 Velocity 代理或登录服。
3. 首次启动生成 `config.yml`、`messages.yml`、`transactions.db`。在生存模式下手持一个潜影盒，右键空气打开，关闭后再次打开确认内容。

> 从 mmmOpenShulker 迁移时，旧数据库和物品标记无法由本插件识别。请先在旧版处理完所有待恢复事务。

## 命令与权限

| 命令 | 说明 |
|---|---|
| `/shulkerbox recovery list [页码]` | 列出未完成事务；ID 可悬停看玩家/UUID/世界/时间/状态/原因，点击只填充检查命令 |
| `/shulkerbox recovery inspect <ID>` | 查看单条事务详情 |
| `/shulkerbox recovery complete <ID> confirm` | 仅 `COMMITTING` 可 complete |
| `/shulkerbox recovery abort <ID> confirm` | 放弃未完成的提交，按事务状态核对和清除标记 |

| 权限 | 默认 | 说明 |
|---|---|---|
| `yinwu.shulkerbox.admin.recovery` | OP | 上述恢复命令 |

玩家必须在线且没有其他正在处理的潜影盒。`complete` 仅用于 `COMMITTING`。处理 `PENDING` 前请人工核对物品，此时 `abort` 只清除会话标记和事务记录，保留现有物品。

## 诊断开关

排查客户端与服务器不一致（搬运闪烁、物品错位）时，可在启动参数加 `-Dyinwu.shulkerbox.trace=true`：
插件会把发往玩家的每个容器包（`SET_SLOT` / `SET_CONTENT`，谁发的都记）和每次点击/持久化的虚拟盒内容写进日志，
用于逐包对照。默认关闭。

## 配置

```yaml
database: transactions.db          # 必须位于插件数据目录内
timezone: Asia/Shanghai            # 恢复记录里的时间显示
session:
  idle-timeout-minutes: 10         # 闲置多久放弃编辑
  persistence-retries: 3           # 持久化失败的重试次数
```

## 数据与事务模型

- **打开**时先写入 `OPEN` 记录，再标记来源盒并显示界面。等待数据库回调期间若背包或光标发生变化，本次打开会取消。
- **编辑**时同步更新背包、光标与虚拟盒，数据库通过独立的串行任务合并写入最新快照。SQLite 使用 WAL 与 `synchronous=FULL`。
- **正常关闭**时先记录 `COMMITTING` 和目标快照，核对会话及当前背包后再提交。无法确认当前状态时保留事务供恢复。
- **恢复**时，`OPEN` 若无标记，只清理记录。若标记唯一、来源槽正确且背包和光标匹配最近保存的快照，则解除标记。`COMMITTING` 若已提交，只清理记录，尚未提交时需通过同样的核对才写入目标。
- **人工核对**用于无法确认的 `PENDING` 记录。管理员可先执行 `/shulkerbox recovery inspect <ID>`。插件不会自动补发或删除物品。

## 模块边界

| 类 | 职责 |
|---|---|
| `VirtualInventory` | 无 Bukkit 依赖的虚拟槽位与堆叠移动规则 |
| `ShulkerTransaction` | 事务身份、来源槽锁定、闲置超时、状态机 |
| `TransactionStore` | SQLite WAL / `FULL` 同步提交 / 单线程写入队列 |
| `TransactionCoordinator` | 玩家调度器事件、虚拟 GUI 与持久化边界的连接处（点击/Shift/拖拽规则都在这里） |
| `PlayerInventorySnapshot` | 41 个背包槽 + 鼠标光标的可编码快照与指纹 |
| `ShulkerAdminCommand` | `/shulkerbox recovery ...` 管理端恢复入口 |
| `YinwuShulkerBox` | 插件入口：建库、注册监听、装配协调器 |

## 与上游的差异

### 行为修复（`1.0.1`–`1.0.15`）

下表保留旧版本的处理方式。当前换物限制、快照检查和恢复流程以本页前半部分为准。

上游只处理左/右键，Shift 点击在两侧都不可用或顺序不对；本版按**原版箱子**的语义补齐：

| 问题（上游 `3.0.0`） | 现象 | 本版行为 |
|---|---|---|
| `handleBottomClick` 直接忽略 `SHIFT_LEFT/SHIFT_RIGHT` | 在**自己背包**里 Shift 点击物品，物品不动（事件被取消但没人接管） | 照原版 `moveItemStackTo(0, 27, false)`：正序先并入同类未满堆、再找空位；潜影盒本身会被拒绝并提示 |
| `transferToFirstPlayerSlot` 正序 `0→41` 找第一个空位，且**包含护甲与副手** | 从盒子里 Shift 取出时物品先在客户端预测的格子（快捷栏第 9 格）闪一下，再跳到服务端选的格子（第 8 格） | 照原版 `moveItemStackTo(27, 63, reverse=true)`：快捷栏倒序 9→1、再主背包倒序 36→10，每段先并堆再找空位；**不再涉及护甲与副手** |
| 改动推迟到数据库回调之后才应用（`persistTransfer` → 异步 `updateOpen`） | 每次搬运都**闪烁**：客户端先画出预测结果 → 被服务端修正包弹回原样 → 我们异步回包再落位。只修"落到哪一格"消不掉它 | 在事件处理期间**同步**落地（真实背包 + 虚拟盒 + 光标），修正包无差异可发，客户端预测即最终状态；持久化依旧异步，彻底失败时回滚到上一次已持久化的状态 |
| 交还原版后要等下一 tick 才读回结果，期间**没有闸门**（`1.0.12`~`1.0.14`） | 同一 tick 内再来一次点击/拖拽，会拿**还没更新的** `session.contents` 去 `render`，把原版刚改好的视图覆盖 → 那一叠物品可能变两份或消失，随后还被落库 | `1.0.15` 新增 `syncPending` 闸：读回完成前拒绝点击与拖拽，关闭也延后提交；`syncFromView` 用 `finally` 保证解锁 |
| `vanillaSafe` 把菜单槽号当背包索引比较（`raw-27` 对 `sourceSlot`） | 潜影盒放在**主背包**时守卫落在错格，数字键交换可能把盒子本身换走 → 之后每次落库抛"源潜影盒不可用"，会话卡住、编辑被回退 | 按菜单布局换算：27..53→9..35、54..62→0..8 |
| （仅 `1.0.12`/`1.0.13` 中间版本）交给原版那条路忘了 `event.setCancelled(alreadyCancelled)` | 数字键、双击"回弹"：CraftBukkit 只看 Result 是否 DENY，事件仍被取消 → 原版点击根本没执行 → 客户端预测被弹回 | `1.0.14` 在放行前还原取消标记 |
| （仅 `1.0.12` 中间版本）`handleBottomClick` 的 Shift 分支被误删 | 底背包 Shift 搬入盒子整个失效 | `1.0.13` 恢复该分支 |
| 数字键 / F 键在目标格已有不同物品时"什么都不做"、双击收集被整个拦掉 | 原版这些是**整堆交换 / 换副手 / 收集同类到光标**；拦掉后客户端预测被回退，表现为"没反应/被拒绝" | 除左·右键与 Shift 搬运（盒子侧必须由插件处理）外**全部放行给原版执行**，下一 tick 用 `syncFromView` 把真实结果读回模型并落库；只有可能碰到"来源潜影盒那一格"、光标持潜影盒、或 Q 丢弃 / 创造复制 / 窗口外点击时才拦（后三者与整包回滚叠加会变成复制） |
| `handleDrag` 只做 `setCancelled(true)` | **拖拽被整个回退**：按住右键扫过多格"逐格放 1 个"、左键均分 —— 客户端已预测、服务端什么都没做 → 修正包全弹回 | 放行让原版落地，下一 tick 把真实结果（顶格 + 背包 + 光标）读回模型并落库；创造模式拖拽与光标持潜影盒仍拒绝 |
| `closeAllForDisable` 在 onDisable 里遍历在线玩家做 abort（`closeInventory` / 写真实背包 / 清令牌） | onDisable 跑在主线程，而 Player/Inventory 只能在玩家自己的区域线程访问 —— Folia 系属跨线程违规（可能抛错或竞态） | 关服只删"还没写令牌"的挂起 OPEN 记录；未关闭的会话保留 OPEN 记录，玩家下次进服由 `recoverRecord` 恢复打开前状态并清令牌（语义一致且线程安全） |
| `clearToken` 只清"会话记录的那个槽位" | 潜影盒被外部挪到别的槽位时，令牌残留在物品上而记录已删 → 该盒子**永久打不开**（右键空气被静默取消，管理员也没有清令牌的命令） | 清令牌改为全背包扫描同一令牌（`tokenSlots`），在哪一格就清哪一格 |
| 快照/光标沿用 `item == null` 判断 | Paper 的 `getItemOnCursor()` 空手返回 **Material.AIR、数量 0** 的 ItemStack（不是 null）→ "右键拿一半"分支永远进不去，落进"与光标物品不相似 → 什么都不做"，右键像被拒绝；左键还会往格子里塞 AIR 物品 | 快照统一归一化：`null` / `AIR` / `amount <= 0` 一律当空格（`PlayerInventorySnapshot.copyItem`） |
| 盒子↔光标的操作只改内存，且 `Player#setItemOnCursor` **不发包** | 客户端光标完全靠自己的预测显示，一旦分歧就**永久掰不回来**：此后右键取一半会因为"服务端光标里还攥着别的东西"（与原格不相似）而什么都不做，看着像被拒绝 | 每次改光标都补发原版 carried 包 `ClientboundSetCursorItemPacket(cursor)`（26.3 的专用光标包；**不要**用老式 `ContainerSetSlot(-1,…)`，客户端会直接报"网络协议错误"掉线） |
| `handleClick` 在 `session.saving` 时**直接丢弃点击** | 数据库写入在飞的那 ~1 个 tick 内，Shift 连点被静默丢弃：客户端已预测搬运、服务端什么都没做 → 修正包把它弹回去，**连点就一闪一闪**（实测一次开盒里 23 次点击被丢） | 点击永不丢弃：立即落地 + 脏标记，写入串行合并（`dirty` / `pendingEncoded` / `pendingPrevious`）；关闭提交也不再丢，改为等写入落地后接着执行（`closeRequested`） |
| `persistTransfer` 先 `safe.apply(player)`（内部 `Player.updateInventory()` = `containerMenu.sendAllDataToRemote()`，会把**当前打开的界面整包重发**）**之后**才 `render` 虚拟盒 | 那一包里客户端看到"同一件物品同时在盒子和背包里"，下一包才修掉盒子那格 —— **取和放都闪一次** | 先 `render(session)`（只改服务端、不发包），最后才 `safe.apply(player)`：一包携带完整最终状态，没有中间态可看 |

> 闪烁的机制写在服务端字节码里：`ServerGamePacketListenerImpl.handleContainerClick` 先 `callEvent`，
> 我们 `setCancelled(true)` 使其 Result 为 `DENY`、原版点击不执行；随后它按客户端上报的变更槽位
> `setRemoteSlotUnsafe(...)` 再 `broadcastChanges()`，服务端真实状态与客户端声称不一致就补发修正包。
> 所以"服务端何时改"决定客户端看到几步 —— **与反作弊（GrimAC）无关，停掉它一样闪**。

> 顺序也必须与客户端预测一致：只要服务端落地的格子与预测相同，修正包就没有差异可发。

### 身份差异（`1.0.0`）

| 项 | 上游 mmmOpenShulker 3.0.0 | 本仓库 |
|---|---|---|
| 包名 | `xiaomenxin.mmmopenshulker` | `io.yinwu.shulkerbox` |
| 插件名 / 主类 | `mmmOpenShulker` / `MmmOpenShulkerPlugin` | `YinwuShulkerBox` / `YinwuShulkerBox` |
| 作者 | Xiaomenxin | Yinwu |
| 命令 | `/mmmopenshulker` | `/shulkerbox` |
| 权限 | `mmmopenshulker.admin.recovery` | `yinwu.shulkerbox.admin.recovery` |
| 数据库 | `transactions-v3.db` | `transactions.db` |
| PDC 命名空间 | `mmmopenshulker:session_id` | `yinwushulkerbox:session_id` |
| `api-version` | `1.21.11`（Purpur 目标） | `26.3`（API 声明，当前构建目标为 Canvas 26.4.1） |
| 构建 | Maven（system scope 指向 本地 Purpur 库） | `build-javac.bat`（读 `YINWU_SERVER_ROOT`） |

> 命名空间与数据目录都变了：**旧 mmmOpenShulker 的 `OPEN` 记录不会被本插件读取**。切换前请确认旧库里没有待恢复事务。

## 历史验证记录

`1.0.14`（2026-10-14，Canvas 26.3-971，**生存模式**实测）记录如下，未单独确认的项目已标注。

- **基础**：加载启用、右键空气开盒、关界面提交（内容真实写回并落库）、堆叠盒拒绝、嵌套盒拒绝、
  改名盒标题、右键方块不插手、外部操作（传送 / 死亡 / 退出 / 命令 / 开别的容器）放弃编辑。
- **左·右键**：左键拿整叠、右键拿一半、右键逐个放 1 个、左键整叠放下；光标内容与客户端一致（补发 carried 包，
  用 26.3 的 `ClientboundSetCursorItemPacket`）。
- **Shift 搬运**：盒 ↔ 背包双向、落位顺序与原版 `moveItemStackTo` 一致（不闪格）、连点不丢、水平合并不会塞进护甲槽。
- **拖拽**：右键逐格放 1 个 / 左键均分 —— 交还原版落地，下一 tick 读回模型（`1.0.11`）。
- **数字键 1–9 与双击**：整堆交换 / 收集同类到光标 —— 同样交还原版执行（`1.0.14`）。
- **崩溃恢复**：硬杀后重连回到打开前状态（该路径未单独确证，属预期行为）；管理员 `recovery list|inspect|complete|abort`，
  `PENDING` 记录可用 `abort` 解锁（清理令牌，物品保持原样待人工核对）。
- 排查手段：启动加 `-Dyinwu.shulkerbox.trace=true` 打开包追踪（默认关），会记录点击分支与发往客户端的容器包。
- 上游 `3.0.0` 的单元测试（`src/test/java`，需 JUnit）未纳入 `build-javac.bat`，保留作行为说明。

## 当前限制

- 禁止创造模式复制和窗口外点击。
- **拖拽在创造模式**：同样是克隆语义，拦下。
- 恢复会检查整份背包和光标。其他插件修改无关槽位时也可能需要人工核对。
- 死代码：`VirtualInventory` / `ShulkerTransaction` / `VirtualPage` / `BukkitStackRules` 等只被测试引用，为保持与上游逐行对照而保留。

## 1.0.16（2026-10-19，Canvas 26.3-979，生存模式实测）

**修复：Shift 取出只搬一个格子。**
原版 `moveItemStackTo(27, 63, reverse=true)` 是两遍：先把物品并入**所有**同类未满堆
（快捷栏倒序 → 主背包倒序），再把剩余放进第一个空位。`1.0.15` 只挑了**一个**目标格
（`quickMoveTarget`），于是背包里已有 32 个时 shift 取出只补到 64（搬 32 个）就停，
表现成"一次只取 64 - 背包内数量"，甚至看起来像物品被搬回潜影盒。

`1.0.16` 改成和原版一致的两遍分配（`playerSlotOrder()` + 两遍扫描），实测：
- 背包 32 个 + 盒内满组 → 取出后背包 **64 + 32**；
- 背包 3 个 + 盒内满组 → 取出后背包 **64 + 3**。

## 1.0.17 / 1.0.18（2026-10-26，Canvas 26.3-979，生存模式实测）

**修复：界面里按 Q 丢物品失效。**
`ClickType.DROP`（Q）落到 `vanillaSafe` 的 `default -> false` → 被整个取消。

- `1.0.17`：上半区（潜影盒，虚拟容器）由插件按会话模型扣减后丢出；下半区（玩家背包）放行交还原版；
  唯一保留的拦截是不能丢"正在使用的那个潜影盒"本身。
- `1.0.18`（修 `1.0.17` 的副作用）：
  - `PlayerDropItemEvent` 不再 `cancel` + `abortForExternalEffect` —— 旧写法会"物品丢出后立刻回滚并关闭界面"，
    表现为"按 Q 掉一个、界面被关、物品回到背包"；
  - 掉落改为 `dropItem(眼睛位置)` + `setVelocity(朝向 × 0.3)`，不再用 `dropItemNaturally`（原地随机散落）。

## 1.0.20（2026-12-27）

**修复启动时的两条日志报错。**

- `sqlite-jdbc` 默认把本地库解压到 `%TEMP%`，加载时会清理该目录下所有旧的 `sqlite-*.dll`。
  Windows 上多个服务端（Van / Lobby 等）共用同一临时目录时，别的进程正在使用的 DLL 删不掉，
  每次启动都会刷 `[org.sqlite.SQLiteJDBCLoader] Failed to delete old native lib` 与一长串
  `AccessDeniedException` 堆栈（不影响连接，但会一直报错）。`1.0.20` 在首次连接前把
  `org.sqlite.tmpdir` 指向本插件数据目录下的 `.native\`，只清理自己的原生库目录；
  若启动参数已显式指定 `org.sqlite.tmpdir` 则沿用显式配置。
- `messages.yml` 已存在时不再调用 `saveResource`，去掉每次启动的
  `Could not save messages.yml ... because messages.yml already exists` 警告。

## 从源码构建

使用 JDK 25，在项目根目录打开 Windows 命令提示符。示例中 `%USERPROFILE%\Minecraft\Van` 是已启动过的 Canvas 服务端目录，需包含 `libraries` 和 `versions`。请将路径替换为自己的目录。

```bat
set "YINWU_SERVER_ROOT=%USERPROFILE%\Minecraft"
build-javac.bat
```

构建脚本读取 Canvas API、服务端 JAR 和依赖库，使用 `javac --release 21` 编译，生成 `yinwu-shulkerbox-1.0.21.jar`。请使用与目标服务端匹配的依赖版本。

## 许可证

详见 [LICENSE](LICENSE)。
