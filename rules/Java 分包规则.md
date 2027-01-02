# Java 分包规则

适用于 `src/main/java/com/xkmxz/skyrail_on_call`。先按运行侧划分，再按职责划分。整个模组使用一个 JAR，单人游戏的集成服务端和专用服务端共用服务端逻辑。

| 包 | 职责 |
| --- | --- |
| 根包 | 模组入口，连接内容注册、配置和事件。 |
| `config` | 两端共用的配置定义、默认值和读取接口。 |
| `block`、`block.entity`、`item` | 共用的方块、方块实体和物品。当前内容统一从 `block.CallSigns` 注册。 |
| `train.state`、`train.template` | 共用的列车状态、存档读写、模板数据与读取。 |
| `server.command` | `/skyrail` 命令树、命令权限和参数处理。 |
| `server.callsign` | 叫车牌的服务端交互、选轨和放置校验。 |
| `server.train.cache` | 服务端缓存注册、容量控制、过期淘汰和统计。 |
| `server.train.lifecycle` | 选轨、组装车厢、生成、查找、清除和空置回收。 |
| `server.train.runtime` | 管理列车索引、活动与状态查询、每刻执行顺序和组件生命周期。 |
| `server.train.component` | 按驾驶、导航、防撞、调度、信号和运动职责存储运行时组件。 |
| `server.train.motion` | 按来源仲裁本刻控制权，合并方向约束，裁决速度和轮对位移。 |
| `server.train.safety` | 判断防撞资格，维护车体空间网格，执行预判和碰撞拦截。 |
| `server.train.driving` | 处理驾驶台接管、挡位和自动巡航。 |
| `server.train.physics` | 管理 SimuRail 物理驾驶组件、巡航控制和停站。 |
| `server.train.navigation` | 管理导航任务、登记列车操作和远程轨道目标。 |
| `server.train.traffic` | 处理路线冲突、交通调度和会车退让。 |
| `server.train.signal` | 扫描信号、管理预留和红灯制动。 |
| `server.train.network` | 注册和处理巡航、停站、物理驾驶数据包。 |
| `server.train.journey` | 推进叫车行程，处理车站停靠和发车。 |
| `server.train.claim` | 认领资格、扣费、归属、名额和删除。 |
| `server.menu` | 组装认领菜单、处理点击并调用认领逻辑。当前客户端使用原版箱子界面。 |
| `server.worldgen` | 站台生成时放置和绑定叫车牌。 |
| `client.config` | 客户端模组配置界面。新增自定义界面时归入 `client.screen`。 |
| `mixin.create`、`mixin.tongdarailway`、`mixin.simurail` | 按目标模组归类。加载范围由 Mixin 配置决定。 |

## 运行侧与依赖

列车系统的调用顺序、状态归属和释放时机见[列车 ECS 架构](../docs/列车ECS架构.md)。

- 服务端和共用代码不得引用 `client` 包或客户端专用 API。客户端专用入口声明 `Dist.CLIENT`。
- 共用方块和物品可在确认处于逻辑服务端的交互分支中调用服务端逻辑。权限、扣费和世界状态修改由服务端决定。
- 列车存档状态与编解码放在共用层，轨道扫描、车厢装配和行程推进放在服务端。
- 包名用小写单数。已有包能清楚表达职责时沿用，职责明显分化时再拆子包。

## 迁移兼容性

移动类时，同步更新包声明、导入和 Mixin 配置中的类路径。保留模组与内容注册 ID、命令及权限、配置文件路径与键名、存档字段及其含义。完成后运行构建和服务端回归测试。
