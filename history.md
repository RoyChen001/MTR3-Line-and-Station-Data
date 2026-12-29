# StationData 开发历史记录

本文档按时间顺序记录了围绕 **MTR 3 (YMTR 3.6.3) + YJCM-PIDS-Addon + 日本铁路生态** 调研、设计、创建 **`StationData`** 模组并集成至 **`YJCM-PIDS-Addon`** 的全部工作。

---

## 阶段 0：全生态只读审计（`TokyoMetro-PIDS` / `00 PIDS扩展包` / `01 车包`）

1. 完整阅读 `TokyoMetro-PIDS`、`00 PIDS扩展包`（10 个扩展包）与 `01 车包`（6 个车包）的全部脚本、配置文件与文档，同时结合 `YJCM-PIDS-Addon` 源码核对运行时接口。
2. 定位并总结跨 17 个资源包的显示兼容性规则、硬冲突与原包固有缺陷：
   - **最大公约数基础格式**：车站名/路线名 `日本語|English`、路线编号 `日本語種別|EnglishType`（如 `普通|Local`、`快速|Rapid`）、站台号纯整数 `1~15`。
   - **不可调和的字段方言冲突**：`TokyoMetro-PIDS`（`[站号]{假名}|四语|key=value`）、`JREAST`/`MCTQ`（`||站号`）、`JRWest`（路线名/编号职责反置）与其余包互斥。
   - **资源包覆盖冲突**：`JPN_PIDS_HKL_IKST` 与 `Kintetsu_Pids` 同路径覆盖 `pids_bell_base.js` 与 `din.json`（且后者 `din.json` 格式错误）；`MCT-B` `sounds.json` 含大量重复与漏配条目。
   - 严格保持 `00 PIDS扩展包`、`01 车包`、`TokyoMetro-PIDS` 全程只读，零改动。

## 阶段 1：架构探讨与方案定稿（`/plan`）

1. 与用户对齐“单一结构化数据源 + 双出口”架构，并经多轮批注收紧设计边界：
   - 聚焦**车站输入端数据**（四语、假名注音、换乘归组、无上限多线 `Numbering`、无上限多矩形车站范围），不为任何特定资源包添加专属字段，不混入种别词典或运行期动态变量（末班车、回送、晚点）。
   - 统一术语与格式为 **`Numbering`**（连字符格式如 `JY-20`、`F-16`），且 **`default` 永远不显示任何 Numbering**。
   - 保留轻量 `lines.json` 扩展能力，支持将同一条线路下多种别的多个 MTR `routeId` 归组到同一线路键。
   - 接管 MTR 3 车站大小与不规则形状（通过核对 YMTR 3.6.3 `AreaBase`、`Station`、`DataCache` 字节码确认技术方案）。
   - 直接替换 MTR 仪表盘的车站编辑界面，并在服务端实现与 MTR 车站增删改的**实时双向同步**（按 `stationId` 去重，杜绝重复添加）。
   - 明确新模组命名为 **`StationData`**，使用独立 Git 仓库管理（便于后续发布 GitHub）。

## 阶段 2：`StationData` 模组开发与验证

1. 在 `c:\Users\RoyChen\Desktop\Temp2\StationData\` 初始化 Git 仓库（`main` 分支），搭建与 `YJCM-PIDS-Addon` 一致的 Architectury + Loom 1.6-SNAPSHOT + Forgix 1.2.6 双端（MC 1.20 / 1.20.1、Java 17、YMTR 3.6.3）构建体系，配置 `.gitignore`、`LICENSE`（MIT）与 `README.md`。
2. 实现核心数据模型（`com.stationdata.data.*`）：
   - `LocalizedNames`、`StationNumbering`（强制过滤 `default`）、`StationArea`、`StationRecord`、`LineRecord`、`StationDataSnapshot`（支持 `<world>/data/stationdata/{stations,lines}.json` 持久化与网络序列化）。
3. 实现实时同步、MTR 注入与指令（`com.stationdata.core.*`、`com.stationdata.command.*`）：
   - `StationDataStore`：按 `stationId` 实时去重增量导入、外部改名/单矩形拖拽同步、按维度实时删除。
   - `StationDataRuntime`：服务端与客户端无锁不可变快照管理。
   - `StationMtrBridge`：将干净 `ja|en`、外接包围盒 `corner1`/`corner2`、`color`/`zone` 注入 MTR `Station` 并广播 `PACKET_UPDATE_STATION` 与触发双端 `DataCache.sync()`。
   - `StationDataNetwork`：GZIP 压缩 S2C 快照同步、带 MTR 权限校验的 C2S 保存包、S2C 打开编辑器包。
   - `StationDataCommands`：`/stationdata edit|reload|bounds set|bounds add|bounds clear|inspect`。
4. 实现 MTR 3 Mixins 与统一车站编辑 GUI（`com.stationdata.mixin.*`、`com.stationdata.client.screen.*`）：
   - `MixinAreaBase`：拦截 `AreaBase.inArea(II)Z` 与 `AreaBase.intersecting(AreaBase)Z`，支持 L 形/T 形等无上限多矩形不规则车站范围。
   - `MixinDataCache`：拦截 `DataCache.sync()` 尾部，实时联动车站增删改同步。
   - `MixinMinecraftClient` + `EditNameColorScreenBaseAccessor`：拦截 `EditStationScreen` 并替换为统一 **`StationEditorScreen`**（基础信息、无上限 Numbering、无上限多矩形范围 + 一键填入当前玩家坐标 + 原版出口入口按钮），同时在退服时重置客户端缓存。
5. 实现公开只读 Java / JS API（`com.stationdata.api.*`）：`StationDataApi`、`StationDataJsApi`、`StationView`、`LineView`、`NumberingView`、`AreaView`。
6. 编写并运行 JUnit 5 单元测试 `StationDataTest`（4/4 通过：实时去重与按维删除、`default` 永不返回 Numbering + 5 线换乘 + 同线多种别、L 形多矩形精确包含与不相交判定、JSON + GZIP 往返），完成双端构建与 Forgix 合并（`build\StationData-1.20-1.0.0.jar`），并完成初始 Git 提交 `a1e7992`。

## 阶段 3：`YJCM-PIDS-Addon` 集成 `StationData`

1. 新增 `com.jspids.script.StationDataScriptBridge`：自动探测独立包与 Forgix 重定位包名（`com.stationdata.api.*` / `fabric.com.stationdata.api.*` / `forge.com.stationdata.api.*`），向外提供不可变只读 DTO（`StationExt`、`LineExt`、`NumberingExt`、`AreaExt`）。
2. 修改 `ScriptEngine`（注册全局对象 `StationData`）、`ScriptClassShutter`（放行 `StationData` 只读 API 包）与 `PIDSWrapper`（在 `StationInfo`、`RouteInfo`、`RouteStopInfo`、`Arrival` 快照中挂接扩展车站/线路/站号数据）。
3. 新增无头测试 `StationDataApiCheck` 并接入 `tools/run-pids-check.ps1`；通过双端构建与 `StationDataApiCheck`（无 `StationData` 降级模式与有 `StationData` 实连模式均通过）。

## 阶段 4：真机启动日志排障与 Refmap 冲突修复

1. 阅读客户端启动日志 `latest.log` / `debug.log`，定位 Forge 1.20.1 启动报错原因：
   - `StationData` 与 `YJCM-PIDS-Addon`（及同类 Architectury + Forgix 模组）均未显式配置 Loom `defaultRefmapName`，导致多个 JAR 根目录都生成了同名的 `forge-common-common-refmap.json`（Fabric 侧 `fabric-common-common-refmap.json`）。
   - Mixin 按文件名读取到前面加载模组的同名 refmap，找不到 `StationData` 的 `MixinMinecraftClient -> setScreen (m_91152_)` 映射，触发 `InvalidInjectionException`。
2. 分别配置带 Mod ID 前缀的全局唯一 refmap 文件名：
   - `StationData/common/build.gradle` → `stationdata-common-refmap.json`
   - `YJCM-PIDS-Addon/common/build.gradle` → `jspids-common-refmap.json`
   - `YJCM-PIDS-Addon/fabric/build.gradle` → `jspids-fabric-refmap.json`
   - `YJCM-PIDS-Addon/forge/build.gradle` → `jspids-forge-refmap.json`
3. 按用户要求不执行自动构建，保留手工构建指令由用户按需打包验证。

## 阶段 5：真机启动 `ResourcePackInfo` 警告排查与修复

1. 阅读重构建后的真机启动日志 `latest.log`：
   - 确认之前的 Mixin refmap 冲突已彻底解决，`StationData` 与 `YJCM-PIDS-Addon` 均正常初始化并完成网络通道与 20 个扩展 PIDS 预设加载。
   - 定位 Forge 1.20.1 提示 `未能为文件 Mod File: ...StationData-1.20-1.0.0.jar 加载有效的 ResourcePackInfo` 的原因：`latest.log:201` 报 `Missing metadata in pack mod:stationdata`，检查打包产物确认 `StationData` 缺少根目录资源元数据文件 `pack.mcmeta`。
2. 新增 `StationData/common/src/main/resources/pack.mcmeta`（`pack_format: 15`，与 MC 1.20 / 1.20.1 及 `YJCM-PIDS-Addon` 对齐），确保 Forge/Fabric 正常识别模组资源包并加载 `assets/stationdata/lang/*.json`。
3. 按约定不自动执行构建，仅提交 Git 变更并提供构建与校验命令。

## 阶段 6：进存档 `StackOverflowError` 崩溃排障与多维度并发安全加固

1. 完整阅读真机崩溃后的全部 4 份日志（`crash-2026-12-29_17.24.28-server.txt`、`latest.log`、`debug.log`、`游戏崩溃前的输出.txt`）：
   - 确认 `StationData` 全部 4 个 Mixin（`MixinMinecraftClient`、`MixinDataCache`、`MixinAreaBase`、`EditNameColorScreenBaseAccessor`）及 `YJCM-PIDS-Addon` 均在 Forge 1.20.1 + Sinytra Connector + YMTR 3.6.7.4 下零报错成功应用。
   - 定位进存档崩溃根因：`ServerStartingEvent` 调用 `RailwayData.getInstance(level)` 首次加载维度数据时，`DimensionDataStorage.computeIfAbsent` 在将 `RailwayData` 写入缓存前调用了 `RailwayData.load() -> dataCache.sync()`，触发 `MixinDataCache -> StationMtrBridge.onDataCacheSynced()`；而 `onDataCacheSynced` 对未登记的 `DataCache` 遍历维度再次调用 `RailwayData.getInstance(candidate)`，形成无限递归导致 `StackOverflowError`。
   - 核实日志中仍出现 `Missing metadata in pack mod:stationdata`：经 Forge `SecureJar` 实测本地 `StationData/build/StationData-1.20-1.0.0.jar` 的 `pack.mcmeta` 可正常识别，与 `YJCM-PIDS-Addon` 完全一致，判定为游戏 `mods` 目录尚未覆盖替换最新 JAR。
2. 实施根治性修复与额外防御加固：
   - `StationMtrBridge`：严禁在 `onDataCacheSynced` 中调用 `RailwayData.getInstance`；引入可重入深度计数器 `SUPPRESS_HOOK_DEPTH` 保护全部 `RailwayData.getInstance` / `reconcile` / `apply` 路径；对首次加载的未知服务端 `DataCache` 通过 `pendingReconcileAll` 延迟至下一个 Server tick 安全登记与同步。
   - `StationDataMod`：在 Server tick 中即时消费 `StationMtrBridge.consumePendingReconcile()`（无需等待 40 ticks）。
   - `StationDataStore`：修复单维度 `reconcileDimension` 在多维度存档下可能误删未指定 `dimension` 手工条目的隐患，新增 `pruneUnassignedMissing(allLiveIds)` 供全维度扫描后安全清理，并补充单元测试覆盖。
   - `StationDataForge`：增加 `FMLEnvironment.dist == Dist.CLIENT` 守卫，确保专用服务端不触发客户端类加载。
3. 按约定不自动执行构建，提交 Git 变更并提供重构建与覆盖替换指引。

## 阶段 7：车站编辑器 UI 优化（Numbering 形状切换按钮）

1. 将 `StationEditorScreen` 中站号（Numbering）标签页的“形状”输入框改为圆形（`circle`）/ 方形（`square`）点击切换按钮，新建行默认圆形，保存时自动规范化为 `circle` 或 `square`。
2. 在 `zh_cn.json`、`en_us.json`、`ja_jp.json` 中补充 `gui.stationdata.shape.circle` 与 `gui.stationdata.shape.square` 多语言词条。

## 阶段 8：车站范围支持地图交互式框选

1. 新增 `StationAreaMapScreen`：复用 MTR 3 原生 `WidgetMap` 渲染实时世界地形、铁轨、站台与现有车站，并在画布上叠加可视化渲染当前车站的全部多矩形（L/T 形）子区域编号与外接包围盒。
2. 支持两类入口（位于 `StationEditorScreen`「车站范围」页）：
   - 顶部「地图框选」按钮：进入自由多区域框选模式，支持左键连续画多个子矩形、撤销（含 `Ctrl+Z`）、清空、右键/中键随时平移、滚轮与 `+/-` 缩放、定位车站/定位玩家，以及反射不可用时自动降级到 `WidgetMap` 公开回调接口。
   - 每行子矩形的「地图」按钮：直接定位并高亮重选该行对应的单个子矩形，支持一键还原。
3. 在 `zh_cn.json`、`en_us.json`、`ja_jp.json` 中补充地图界面多语言词条。
