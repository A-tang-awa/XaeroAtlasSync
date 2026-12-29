# Xaero Atlas Sync

**在 Xaero 地图里查看服务器已经生成的地形。** 服务端从存档绘制缩略图，玩家按需下载选区、当前维度或所有开放维度。支持中文和英文界面。

[下载各版本 JAR](https://github.com/A-tang-awa/XaeroAtlasSync/releases) · [版本与测试记录](docs/compatibility.md) · [反馈问题](https://github.com/A-tang-awa/XaeroAtlasSync/issues)

> **开服前请确认地图的公开范围。** 默认允许所有安装本模组的玩家下载已保存的地表，包括从未到过的建筑和基地。需要限制时，先设置 `operatorsOnly=true` 或指定开放维度。已经下载到玩家电脑的地图无法远程收回。

![Xaero Atlas Sync 同步面板，显示下载进度、速率和两级带宽上限](docs/transfer.png)

## 安装

1. 选用对应 Minecraft 版本的 Fabric Loader 和 [Fabric API](https://modrinth.com/mod/fabric-api)。在 Releases 里找文件名以 `+mc游戏版本.jar` 结尾的文件。例如 26.3 选择 `XaeroAtlasSync-1.0.1+mc26.3.jar`。
2. **服务器和客户端**的 `mods` 文件夹各放一份同版本的 Xaero Atlas Sync 和 Fabric API。在启动器中启用版本隔离时，放到对应实例的 `mods` 目录。
3. 客户端安装 [Xaero's World Map](https://modrinth.com/mod/xaeros-world-map)，它提供全屏地图和同步入口。想在 HUD 上也看到地形，再安装 [Xaero's Minimap](https://modrinth.com/mod/xaeros-minimap)，启用它与世界地图的联动。服务端无需安装这两个地图模组。
4. 重启服务端和客户端。没有安装附属的玩家仍可加入，只是没有同步功能。

**从 1.0.0 升级**　如果 26.3 服务器已经运行 1.0.0，只需关闭游戏，替换客户端 `mods` 中的旧 JAR，再启动游戏即可。服务端可继续运行，配置和已下载的地图都能保留。

覆盖 23 个 Fabric 游戏版本，包含 1.20 至 1.20.6、1.21、1.21.1、1.21.3 至 1.21.11、26.1、26.1.1、26.1.2、26.2 和 26.3。1.21.2 缺少匹配的 Xaero Fabric 版本，未提供构建。每次只安装一个游戏版本的 JAR。

本模组的元数据要求 Fabric Loader 0.15.0 或以上，未锁定 Fabric API 和 Xaero 的具体发行号。请按游戏版本选择彼此兼容的依赖，其他模组自身的版本要求仍然生效。Xaero 内部绘图接口变更可能需要重新适配。

## 同步地图

打开 Xaero 全屏地图（默认 `M`），点击左下角工具栏的 **白色循环双箭头**。通常在从下往上第 4 个位置，鼠标悬停时显示「地图同步」。如果该位置被其他附属占用，图标会向上寻找空位。

![左下角的同步双箭头，悬停显示地图同步](docs/toolbar.png)

- **选定区域**可以直接用当前视野，也可以输入两角的方块坐标 `X1 Z1 X2 Z2`。在大地图上按住右键拖动框选，关闭右键菜单后打开同步面板即可使用上次框选。选区按 256 × 256 方块网格向外取整，面板会显示最多涉及的图块数。
- **整个维度**使用当前浏览的地图维度。**全部维度**覆盖服务器允许的所有维度，包括玩家当前没有打开的维度。
- 点击 **开始同步**。面板会显示服务端绘制、缓存比对、传输及写入进度。可以取消或退到后台，重新打开面板查看状态。再次同步时自动跳过内容相同的完整图块，未完成的图块会重新下载。
- 默认 **本地优先**，已探索地形沿用 Xaero 自己的画面。切到 **服务器优先** 可核对服务器快照，点击 **隐藏同步图** 可关闭同步图层。小地图保留本地地形优先。标记、玩家图标和路径点仍由 Xaero 管理。

![选择区域和图层顺序](docs/area.png)

![在 Xaero 全屏地图中查看服务器地表，保留原有的玩家和地点标记](docs/map.png)

## 给服主

首次启动后编辑 `config/xaero-atlas-sync.properties`，重启生效。也可在第一次启动前复制[带中文注释的配置示例](examples/xaero-atlas-sync.properties)，缺省项沿用默认值。

| 配置 | 默认值 | 作用 |
| --- | ---: | --- |
| `uploadKiBps` | 128 | 全服共享的地图同步上限，4–32768 KiB/s |
| `perPlayerKiBps` | 64 | 单人上限，4–32768 KiB/s，同时受全服限制 |
| `uplinkMbps` | 0 | 线路实测可持续上行速率，单位 Mbps。0 表示只用固定上限 |
| `maxUplinkPercent` | 20 | 已填写正数上行速率时，地图最多使用的百分比，1–90 |
| `maxTransfers` | 8 | 同步并发人数，1–128 |
| `requestCooldownSeconds` | 3 | 单人两次请求之间的冷却秒数，1–300 |
| `chunksPerSecond` | 256 | 绘制线程每秒读取区块的目标上限，8–10000 |
| `rescanSeconds` | 120 | 一轮扫描结束后再次扫描的间隔秒数，10–86400 |
| `operatorsOnly` | false | 设为 `true` 仅允许 OP 请求 |
| `dimensions` | 空 | 空值表示全部。填写逗号分隔的维度 ID，例如 `minecraft:overworld,minecraft:the_end` |

### 带宽怎么设置

如果服务器实际可持续上行是 2 Mbps，可这样配置，其他项目沿用默认值。

```properties
uplinkMbps=2
maxUplinkPercent=20
uploadKiBps=128
perPlayerKiBps=32
```

这组设置下，比例折算为每秒 48 KiB，全服共享上限取 48 和 128 中较低的 48，单人最多 32 KiB/s。比例折算结果至少需要 4 KiB/s。模组不会主动向外部服务测速。建议按实际稳定上行设置，并为游戏、语音和其他服务留出余量。

全服和每位玩家分别使用按实际经过时间补充的令牌桶，按轮次分配发送机会。控制消息、清单和分片都计费，每个包另预留 96 字节开销。进度面板的速率只统计地图数据。实际网卡用量还包含 Minecraft 协议、网络重传和其他流量，短时间内可能有波动。

### 绘制范围与缓存

- 只读服务端维度中已保存为 `full` 的 Anvil 区块。不会为同步强制加载或生成新区块。刚建的世界或刚修改的地形，需要等待存档写入和下一次扫描。
- 后台线程以每方块 1 像素绘制，每张 256 × 256 像素。首次扫描时，最多 1024 张图的矩形请求会优先处理相交区域。大范围请求可在面板查看首次绘制进度。
- 按方块地图色、群系、水深和坡度近似地表。带顶维度从高度 120 以下寻找有空间的地面。服务器无法读取客户端的资源包、光影和个性化设置，颜色可能有差别。同步内容不包括洞穴层、实体、玩家位置或个人路径点。
- 保留 Xaero 原地图文件，单独缓存服务器图层。服务端缓存位于 `<世界目录>/xaero-atlas-sync/v2/`，客户端位于 `<游戏实例>/xaero-atlas-sync/v2/`，按服务器地址、世界 ID 和维度隔离。客户端额外生成四级缩略图，缩小时减少加载量。
- 服务端配置错误会停用地图同步并写日志，不会放宽权限。`Atlas ready` 日志显示该轮的图块和读取错误数量。存档正被写入时会重读，异常持续的图块优先沿用可用缓存。
- 服务器删区或回档后，如需完全清理旧快照，在停服时备份并移走该世界的 `xaero-atlas-sync/v2/`。重启后生成新世界 ID，旧客户端缓存不再用于该世界。清理本地缓存请先退出游戏，只移走本附属的缓存目录。

## 从源码构建

安装 JDK 25 并让 `JAVA_HOME` 指向它。仓库带 Gradle Wrapper。首次构建需要联网。[versions.json](versions.json) 包含构建组合，以及从 Modrinth 下载的依赖的地址和 SHA-512。26.x 的 Fabric API 通过 Fabric Maven 仓库获取。编译期用到的第三方模组存放在忽略的 `.local/versionmods/` 下，产物仅包含本附属的代码和资源。

```powershell
.\gradlew.bat "-Pmc=26.3" build
.\gradlew.bat "-Pmc=1.20" build
```

Linux 和 macOS 使用 `./gradlew -Pmc=26.3 build`。构建结果在 `build/<游戏版本>/libs/`，安装不带 `-sources` 的 JAR。`build` 包含 `verifyAtlas` 自动测试。可用 `python tools/build_all.py` 逐个构建全部版本，JAR 和校验和按发行版本保存在 `dist/<模组版本>/`。

本项目是非官方 Fabric 附属，与 Xaero、Mojang 和 Microsoft 无隶属关系。
