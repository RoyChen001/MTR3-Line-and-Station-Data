# MTR3-Line-and-Station-Data

[![License: GPL-3.0-or-later](https://img.shields.io/badge/License-GPL--3.0--or--later-blue.svg)](LICENSE)

面向 **MTR 3.x（MC 1.20 / 1.20.1，Forge + Fabric 双端合并）** 的结构化车站与线路数据核心模组。

## 核心特性

### 车站数据（`stations.json` / 全局 `StationData`）
- **实时双向同步**：以 MTR `stationId` 为唯一主键，监听 MTR 车站的增、删、改，自动去重同步至 `<world>/data/stationdata/stations.json` 并实时广播到客户端；回传 MTR 时现场拼接基础双语名称与外接范围（不存储冗余 `_mtrName`）。
- **四语分离与关联换乘**：支持 `ja` / `en` / `zh` / `ko` 四语（任填其一即可保存，不强制日文）+ 平假名注音（`ruby`），以及显式 `connectedStationIds` 关联多站换乘枢纽。
- **扁平原子化 `Numbering`**：`numberings[]` 采用无上限扁平数组，每条直接存储 `lineId`、`prefix`、`number`、`shape`（圆形/方形）与三色字段，原生支持同站同线多编号（如 `C-01` + `Cb-01`）；`default` / 空 / 未匹配恒返回空数组。
- **3D 多矩形车站范围、地图框选与世界 3D 预览**：支持任意数量的 3D 长方体区域（`x1/y1/z1..x2/y2/z2`，默认 `y = -64..320`）精确描述 L 形 / T 形 / 叠层大站，接管 MTR `inArea` / `intersecting` 判定并在原版仪表盘地图上逐一渲染全部子矩形；提供交互式 `StationAreaMapScreen`（保留被替换框自身 Y 范围并统一校验行坐标），以及单站 **「3D预览: 开/关」**（`StationAreaWorldRenderer`，实时绘制子区域线框及 `P1` 红 / `P2` 绿角点方块，关闭编辑器后仍可常驻显示方便飞行标点）。
- **全面接管新建与编辑车站界面**：在 MTR 仪表盘点击「添加车站」或已有车站「画框」按钮时直接进入 `StationEditorScreen`；新建车站默认填充玩家当前所在 1×1×1 方块坐标（防止空范围 Bug），保存后即时刷新客户端仪表盘列表并回传服务端创建 MTR 车站。保留原版 `color` / `zone` / `原版出口` 编辑入口，站号页签统一称为 **「车站编号」**。

### 线路数据（`lines.json` / 全局 `LineData`）
- **以线路为主的编辑工作流**：在 MTR 仪表盘「线路」页签点击 **「编辑线路」** 或 **「新增路线」** 均直接打开独立 `LineEditorScreen`，按内部唯一 `lineId` 标识线路，允许不同线路重名或使用相同的线路代号（`Numbering`）。
- **三列式车站与多编组停车轨**：
  - 列 1 维护主线车站顺序（纯车站列表搜索或 `LineMapPickerScreen` 地图选站）；
  - 列 2 / 列 3 分别为选中车站配置下行与上行默认站台（自动显示轨道物理长度如 `#1 (120m)`）以及按需自由增删的编组专用停车轨（如 6 / 8 / 10 / 12 辆），未配置编组时自动回退默认站台。
- **多种别与独立停靠车站窗口**：左侧种别列表 + 右侧四语种别名、颜色、方向模式（`双向` / `仅下行` / `仅上行`）、自动匹配停靠站编组轨的编组配置（无编组轨时默认 `0`）与 MTR 路线开关；点击 **「编辑停靠车站」** 打开独立双列网格窗口 `ServiceStopsScreen`（支持搜索、全停、反选、全过、翻页）。
- **自动回传 MTR 与防重复建线**：保存时按「线路 × 种别 × 方向 × 编组」以 **「线路名 + 种别名」** 自动原地更新或创建标准 MTR `Route`（保留已有单站自定义参数），卸载本模组后 MTR 存档中的路线数据依然完整保留；服务端按 `service.id` 自动继承既有绑定，避免反复修改导致重复新建。
- **低占用事件同步**：仅在 MTR 服务端实际删除路线时通过倒排索引 O(1) 清理绑定，无定时扫描开销。

### 运行图与车厂真实时刻表（`diagrams.json` / 日式ダイヤ）
- **多入口与独立选择页**：在 MTR 仪表盘「车厂」页签、原版车厂编辑界面 `EditDepotScreen` 右下角（自动绑定 `sourceDepotId` 并继承源车厂范围）或线路编辑器底部点击 **「运行图排班」** 打开 `DiagramEditorScreen`；顶部按钮打开独立的 **「选择线路」**（`DiagramLineSelectScreen`）与 **「选择运行图」**（`DiagramSelectScreen`，显示使用中/新建/删除）页面。顶部页签栏右侧内置 **「下行 / 上行」** 双表切换，三视图按方向完全独立管理。
- **逐班独立排班 + 周期模板自动展开**：每趟车可独立指定车次号、种别、编组、始发/行先终到站（支持中途折返区间车）与精确到秒的真实发车时刻，切页或保存时自动展开所有已编辑/未展开模板（保留手动单班）。
- **三视图可视化**：
  - **运行图（ダイヤグラム）**：纵轴车站 × 横轴 24 小时真实时间，支持滚轮缩放、右键拖拽平移、实时红色时间线、按种别色绘制折线（停靠圆点 / 通过直穿 / 终到截断标注）及点击选中底部快捷编辑。
  - **时刻表（時刻表）**：OuDia 风格纵表矩阵（`HH:MM` / 通过 `レ` / 区间外 `||`），支持列翻页与一键跳转至运行图编辑。
  - **周期模板（パターン）**：左侧自动按时间排序并直接以 `HH:MM-HH:MM` 命名；支持 **「偏移循环（相对周期 `0:00`，支持 `M:SS` 如 `3:30`）」** 与 **「顺序轮发」** 两种模式，完整展示 `偏移/顺序`、`种别`、`行先`、`编组`、`车次`、`后缀` 列头并实时预览预计生成趟数，支持一键「全部展开」。
- **原生 MTR 3 回传与存车线独占防抢线**：按 `(种别 × 方向 × 编组 × 始发/行先)` 分组原地生成/更新区间 MTR `Route` 与真实时间 `Depot`（`useRealTime = true`，按本地 `Calendar` 对齐精确发车毫秒）。存车线归属（`sidingAssignments`）直接内置于 `diagrams.json`：仅改时刻时原样复用；增删组合时自动全量重平衡分配（每组保底 1 条、余线按班次权重分配）；物理存车线不足时高频优先并在编辑器底部标红告警。通过 `MixinDataCache` 与 `MixinDepot` 强绑定 `sidingIdToDepot`、`requestDeploy` 与 `generateMainRoute`，彻底杜绝重叠车厂抢线。

### 职责隔离的只读 API
本模组只提供原始只读数据
- **`StationData`（只管车站）**：`com.stationdata.api.StationDataApi` / `StationDataJsApi`
  - `isAvailable()`、`version()`、`station(stationId)`、`numberings(stationId, lineId)`、`allStations()`
- **`LineData`（专管线路）**：`com.stationdata.api.LineDataApi` / `LineDataJsApi`
  - `isAvailable()`、`version()`、`line(lineId)`、`lineForRoute(routeId)`、`serviceForRoute(routeId)`、`allLines()`（不暴露内部 `mtrRouteIds`）

## 常用指令
需要 OP 权限等级 2：
- `/stationdata edit <stationId>` — 打开指定车站的统一编辑界面
- `/stationdata lines` — 打开独立线路编辑器（`LineEditorScreen`）
- `/stationdata line list|bind|unbind|delete ...` — 查看、绑定/解绑 `routeId` 或删除线路
- `/stationdata reload` — 热重载外部手动修改的 `stations.json` / `lines.json` 并同步客户端
- `/stationdata bounds set|add|clear <stationId> ...` — 精确增改/清除车站子矩形范围
- `/stationdata inspect station <stationId>` / `route <routeId>` — 查看结构化数据与 `Numbering` 匹配结果

## 版本号规则
- **Modrinth（正式版）**：纯语义化版本号 `MAJOR.MINOR.PATCH`（当前基线 `0.2.0`），仅在 Modrinth 正式发布时递增语义化版本号。
- **GitHub（Beta 构建）**：每次推送到 `main` 由 GitHub Actions 自动构建并标记为预发布（`prerelease`），版本号格式为 `MAJOR.MINOR.PATCH-beta.yyMMdd-NN`（如 `0.2.0-beta.261231-01`），与当前基线语义化版本一一对应。

## 构建
```powershell
.\gradlew.bat clean test build --no-daemon --max-workers=1 --offline
```
构建产物位于 `build/MTR3-Line-and-Station-Data-1.20-<version>.jar`（`modid` 保持为 `stationdata`）。

## 致谢
- **[Minecraft Transit Railway (MTR)](https://github.com/jonafanho/Minecraft-Transit-Railway)** — Copyright (c) 2022 Jonathan Ho，采用 MIT License。
- **Yomi's Minecraft Transit Railway (YMTR)** — Yomi_307（MTR 衍生部分 MIT，YMTR 原创部分 GPL-3.0-or-later）。

## AI 声明
本项目在开发、问题排查、代码修改及文档编写过程中使用了 AI 辅助工具（AI-Assisted Development）。

## 许可证
本项目采用 **[GNU General Public License v3.0 or later (`GPL-3.0-or-later`)](LICENSE)** 开源协议，详见 [LICENSE](LICENSE)。
