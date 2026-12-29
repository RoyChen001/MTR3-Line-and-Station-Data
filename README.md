# MTR3-Line-and-Station-Data

[![License: MITNC-1.1](https://img.shields.io/badge/License-MITNC--1.1-red.svg)](https://github.com/the-shop/mitnc/blob/v1.1/LICENSE)

面向 **MTR 3.x (MC 1.20 / 1.20.1, Forge + Fabric 双端合并)** 的结构化车站数据核心模组。

## 核心特性
- **实时双向同步**：监听 MTR 车站的增、删、改，按 `stationId` 自动去重同步至 `<world>/data/stationdata/stations.json` 并实时广播到客户端。
- **结构化多语与无上限 Numbering**：支持四语（`ja`/`en`/`zh`/`ko`）+ 平假名注音（`ruby`）、换乘枢纽归组（`interchangeGroup`）、无上限多线 `Numbering`（如 `JY-20`、`F-16`），且 **`default` 永远不显示 Numbering**。
- **接管 MTR 车站大小与不规则范围**：支持用任意数量的子矩形（`areas[]`）构建 L 形/T 形/不规则大站，通过 `MixinAreaBase` 接管 `inArea` / `intersecting` 判定并同步刷新外接包围盒与 `DataCache`。
- **替换 MTR 仪表盘车站编辑界面**：在 MTR 仪表盘编辑车站时直接进入统一的 `StationEditorScreen`，同时保留原版 `color`/`zone`/`exits` 编辑能力。
- **保留线路扩展能力**：支持在 `lines.json` 中把同一条线路下的多种别 `routeId` 归组到同一线路键，实现精确 Numbering 匹配与后续线路扩展。
- **只读公共 API**：为 `YJCM-PIDS-Addon` 等下游模组与脚本提供线程安全的 `com.stationdata.api.StationDataApi` / `StationDataJsApi`。

## 常用指令
- `/stationdata edit <stationId>` — 打开指定车站的统一编辑界面
- `/stationdata lines` — 打开游戏内线路分组编辑器（可视化管理 `lines.json` 与多路线归组）
- `/stationdata line list|bind|unbind|delete ...` — 快捷查看、绑定/解绑 `routeId` 或删除线路分组
- `/stationdata reload` — 热重载外部手动修改的 `stations.json` / `lines.json` 并同步客户端
- `/stationdata bounds set|add|clear <stationId> ...` — 精确增改/清除车站子矩形范围
- `/stationdata inspect station <stationId>` / `route <routeId>` — 查看结构化输出与 Numbering 解析结果

## 构建
```powershell
.\gradlew.bat test build --no-daemon --max-workers=1
```
## AI 声明
本项目在开发、问题排查、代码修改及文档编写过程中使用了 AI 辅助工具（AI-Assisted Development）。


## 许可证
本项目采用 **[MIT + No Capture License (MITNC-1.1)](LICENSE)**。
