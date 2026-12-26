# 云轨应召 · Skyrail On Call

模组 ID 为 `skyrail_on_call`。这是《天空开拓者：耕云纪元》v0.2.6 的通达铁路附属。管理员可在现有线路旁放置叫车牌，玩家可召唤一节带两个座椅和双向驾驶台的临时列车。

## 开发与构建

- Minecraft 1.21.1、JDK 21、NeoForge 21.1.256、FML 4.0.45。开发机使用 OpenJDK 21.0.2。
- 将原整合包的 `tongdarailway-1.1.6-mc21.1-skyexplorer.7.jar` 复制到项目根目录的 `libs/`。其模组元数据版本为 `1.1.6+mc21.1.skyexplorer.7`。
- 将原整合包的 Create 6.0.10 JAR 也复制到 `libs/`，可保留整合包里的原文件名。Gradle 会提取其内嵌库供编译使用。也可设置 `SKYEXPLORER_MODS_DIR` 或本机 Gradle 属性 `skyExplorerModsDir`，从指定的 `mods` 目录读取 Create。两个依赖 JAR 均独立于成品打包。

PowerShell 示例：

```powershell
.\gradlew.bat build
```

成品位于 `build/libs/skyrail_on_call-0.1.0.jar`。在整合包副本的客户端及服务端安装该文件。

### 在开发环境进入云海浮陆

在项目根目录运行以下命令，把示例路径换成本机的 v0.2.6 整合包实例目录。

```powershell
.\scripts\Prepare-Cloudreach.ps1 -ProfileDir 'D:\Minecraft\SkyExplorer-v0.2.6'
.\gradlew.bat runClient
```

脚本从整合包复制羽毛门、Terralith 和铁路世界生成所需的八个辅助模组到 `libs/`。Gradle 将这些 JAR 加入开发运行依赖。脚本同时将云海浮陆维度数据安装到 Moonlight 全局数据包目录。IDEA 的 `runClient` 和 `runServer` 共用项目的 `run/`。重启开发游戏后重新进入存档。

在主世界搭建羽毛块门框，门洞至少宽 2 格、高 3 格。用装水的水桶右键底边羽毛块的顶面，再走进门洞。

## 放置和绑定两个叫车点

1. 在同一条已生成线路上选择两处有平台、相隔足够远的平直区段。首版支持东西或南北向的 Create 标准轨道。以绑定轨道为基准，向西或向北至少连续四格，向东或向南至少连续一格，共六格同种同向轨道。两处车位上方各留出四格净空，叫车牌放在轨道侧边，绑定距离最多 16 格。
2. 用 `/give @s skyrail_on_call:call_sign 2` 取得叫车牌，也可直接用 `/setblock` 放置。管理员权限等级 2 可在同一维度执行 `/skyrail bind <牌X> <牌Y> <牌Z> <轨X> <轨Y> <轨Z>`。例如：

   ```mcfunction
   /give @s skyrail_on_call:call_sign 2
   /skyrail bind 100 81 202 100 80 200
   /skyrail bind 140 81 202 140 80 200
   ```

   示例坐标须换成存档内的实际位置。绑定时应保持两处区块已加载。叫车点有临时列车期间，需等待列车回收或由外部移除后才能改绑。
3. 玩家走近并空手右键叫车牌。右键青色座椅可乘坐。右键车头或车尾的 Create 驾驶台取得控制，沿现有线路驾驶。按潜行键下车。

## 游戏内验收

- 未绑定、轨道拆除或车位堵塞时右键，分别核对中文提示。恢复车位后，分别在两处成功叫车。
- 同一处连续右键或两名玩家同时右键，检查只生成一列，后续提示「本站已派车」。
- 双人分别坐下，驶过平直区段和线路转弯。第一人下车后保留另一人，等 120 秒确认仍在；最后一人下车后等 120 秒确认整列回收。另测召出后一直无人上车。
- 召车后卸载叫车牌区块，再返回核对重复呼叫。分别在空置和有人乘坐时保存并重启，核对原列车、空置计时和登录后的乘坐状态。再用 Create 的拆解流程外部移除临时车，回到叫车点确认恢复可用。
- 在临时车附近放置自有 Create 列车，确认阻塞时无法召唤，且空置回收只处理带有本模组归属标记的列车。

## 实现与存档

定制通达铁路使用 `CloudLines.finishNewChunk` 和 `finishGraph` 铺设线路并注册 Create 轨道图。叫车点以实际轨道方块和 `TrackGraphHelper.getGraphLocationAt` 解析出的轮点为准。Create 的 `Carriage.setContraption`、`GlobalRailwayManager.addTrain` 和列车同步包负责生成车厢并同步给客户端。

叫车牌方块实体保存绑定轨道。列车归属和空置计时由 `Train.write/read` 一并保存在 Create 列车数据中。服务端通过维度、叫车牌坐标和 Create 当前管理的列车核对关联。牌所在区块卸载或牌被拆掉后，列车仍受管理。Create 从全局列车表移除该车后，原位置即可再次叫车。

计时采用主世界的游戏时间。正常运行时 2,400 tick 约为 120 秒，服务器停机时间不计入。任一车厢中存在实时乘客，或 Create 暂存了未加载的乘客数据时，取消空置计时。恢复为空置后才重新计时。回收到期时再次核对乘客，随后退出 Create 车站、从列车管理器移除、清理仍加载的车厢并同步客户端。首版由管理员手动部署叫车牌。
