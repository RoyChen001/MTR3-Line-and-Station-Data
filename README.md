# MTR3-Line-and-Station-Data

[![License: MITNC-1.1](https://img.shields.io/badge/License-MITNC--1.1-red.svg)](https://github.com/the-shop/mitnc/blob/v1.1/LICENSE)

面向 **MTR 3.x（MC 1.20 / 1.20.1，Forge + Fabric 双端合并）** 的结构化车站与线路数据核心模组。

## 核心特性

### 车站数据（`stations.json`）
- **实时双向同步**：监听 MTR 车站的增、删、改，按 `stationId` 自动去重同步至 `<world>/data/stationdata/stations.json` 并实时广播到客户端，同时将基础名称与范围回写至 MTR。
- **四语分离与无上限 Numbering**：支持 `ja` / `en` / `zh` / `ko` 四语（任填其一即可保存，不强制日文）+ 平假名注音（`ruby`）、换乘枢纽归组（`interchangeGroup`）、无上限多线 `Numbering`（连字符格式如 `JY-20`、`F-16`，圆形/方形切换），且 **`default` 永远不显示 Numbering**。
- **多矩形车站范围与地图框选**：支持用任意数量子矩形（`areas[]`）精确描述 L 形 / T 形 / 不规则大站，接管 MTR `inArea` / `intersecting` 判定并在原版仪表盘地图上逐一渲染全部子矩形；提供交互式 `StationAreaMapScreen` 支持连续框选、单区重选、平移缩放与撤销。
- **统一车站编辑界面**：在 MTR 仪表盘编辑车站时自动进入 `StationEditorScreen`，并保留原版 `color` / `zone` / `原版出口` 编辑入口。

### 线路数据（`lines.json`）
- **以线路为主的编辑工作流**：在 MTR 仪表盘「线路」页签点击 **「编辑线路」** 打开独立 `LineEditorScreen`，按 `lineId`（内部唯一 ID）标识线路，允许不同线路重名或使用相同的线路代号（`Numbering`）。
- **三列式车站与多编组停车轨**：
  - 列 1 维护主线车站顺序（纯车站列表搜索或 `LineMapPickerScreen` 地图选站）；
  - 列 2 / 列 3 分别为选中车站配置下行与上行默认站台（自动显示轨道物理长度如 `#1 (120m)`）以及按需自由增删的编组专用停车轨（如 6 / 8 / 10 / 12 辆），未配置编组时自动回退默认站台。
- **多种别与独立停靠车站窗口**：左侧种别列表 + 右侧四语种别名、颜色、方向模式（`双向` / `仅下行` / `仅上行`）、可选编组辆数与 MTR 路线开关；点击 **「编辑停靠车站」** 打开独立双列网格窗口 `ServiceStopsScreen`（支持搜索、全停、反选、全过、翻页）。
- **自动回传 MTR 与防重复建线**：保存时按「线路 × 种别 × 方向 × 编组」以 **「线路名 + 种别名」** 自动原地更新或创建标准 MTR `Route`（保留已有单站自定义参数），卸载本模组后 MTR 存档中的路线数据依然完整保留；服务端按 `service.id` 自动继承既有绑定，避免反复修改导致重复新建。
- **低占用事件同步**：仅在 MTR 服务端实际删除路线时通过倒排索引 O(1) 清理绑定，无定时扫描开销。
- **向后兼容**：自动无损迁移旧版 v1 `lines.json` 数据结构。

### API 与集成
- 为 `YJCM-PIDS-Addon` 等下游模组与脚本提供线程安全的只读接口：`com.stationdata.api.StationDataApi` / `StationDataJsApi`（不暴露内部路线同步键）。

## 常用指令
需要 OP 权限等级 2：
- `/stationdata edit <stationId>` — 打开指定车站的统一编辑界面
- `/stationdata lines` — 打开独立线路编辑器（`LineEditorScreen`）
- `/stationdata line list|bind|unbind|delete ...` — 查看、绑定/解绑 `routeId` 或删除线路
- `/stationdata reload` — 热重载外部手动修改的 `stations.json` / `lines.json` 并同步客户端
- `/stationdata bounds set|add|clear <stationId> ...` — 精确增改/清除车站子矩形范围
- `/stationdata inspect station <stationId>` / `route <routeId>` — 查看结构化数据与 `Numbering` 解析结果

## 构建
```powershell
.\gradlew.bat clean test build --no-daemon --max-workers=1 --offline
```
构建产物位于 `build/MTR3-Line-and-Station-Data-1.20-1.0.0.jar`（`modid` 保持为 `stationdata` 以兼容存档与下游模组）。

## AI 声明
本项目在开发、问题排查、代码修改及文档编写过程中使用了 AI 辅助工具（AI-Assisted Development）。

## 许可证
本项目采用 **[MIT + No Capture License (MITNC-1.1)](LICENSE)**。
