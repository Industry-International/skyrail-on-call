# 列车 ECS 架构示意图

## ECS 架构总览

**实线**表示调用或事件触发，**虚线**表示数据传递，箭头指向接收方。橙色标出 Create 列车实体，蓝色表示系统与运行时入口，绿色表示组件、索引和共享状态。

```mermaid
flowchart TB
    subgraph entity["实体与事件入口"]
        Tick["NeoForge 服务端事件<br/>启动、Pre、Post、停止"]
        Train["Create Train · UUID + 实例<br/>车厢、轨道、导航目标、速度<br/>认领信息、生成标记、JourneyState"]
        Hooks["Create Mixins<br/>注册变更、驾驶、移动、碰撞"]
        Wheel["Create TravellingPoint.travel<br/>实际轮对位移"]
    end
    subgraph business["行程、导航与驾驶系统"]
        Life["TemporaryTrains"]
        Journey["CallJourney"]
        Cab["DriverCruise"]
        Nav["NavigationTrips · 正式行程<br/>PreviewScheduler · 菜单预检"]
        Stops["StationStops<br/>巡航停站与轮位核验"]
    end
    subgraph control["Create 列车的运动控制与安全系统"]
        Resolve["MotionResolver<br/>移动前检查与请求裁决"]
        Auth["MotionAuthority<br/>当前控制者与自动来源"]
        Traffic["RailTraffic"]
        Signal["SignalControl"]
        Safety["TrainSafety"]
        Passing["PassingMove"]
        Limits["MotionConstraints<br/>双向速度与位移上限"]
        SignalsEnd["SignalComponents.finishTick"]
    end
    subgraph components["JourneyComponents 持有的运行时组件"]
        DriveData["DrivingComponents<br/>会话、巡航与停站"]
        NavData["NavigationComponents<br/>Trip 与 CollectionRun"]
        RoadData["TrafficComponents<br/>RouteIndex 与让行关系"]
        SignalData["SignalComponents<br/>扫描与预留"]
        BodyData["BodyComponents · TrainBodyGrid<br/>SafetyComponents · 接触与警告"]
        MotionData["MotionComponents<br/>控制权与本刻约束"]
        PhysData["PhysicsDrivingComponents<br/>物理驾驶会话"]
        MotionReport["上一完整刻运动报告<br/>MotionConstraints.Report"]
    end
    Runtime["TrainRuntime<br/>调度系统、释放旧实例、记录耗时"]
    Query["TrainIdentity · TrainActivity<br/>TrainProtection"]
    Index["TrainIndex<br/>UUID、车主、站点、维度、信号候选"]
    Context["TrainTickContext<br/>时间与乘客信息"]
    Dispatch["LifecycleComponents.dispatch<br/>CallDispatch 与生成准备任务"]
    Physics["PhysicsDriving"]
    Bogey["Simurail 转向架"]
    Changes["TrainChanges<br/>注册、移动及业务变更"]
    Sync["TrainSyncQueue<br/>菜单失效与广播入口"]
    Events["ComponentLifecycle<br/>开始、刻末、释放、退出与停服"]
    Tracks["TrackConnections<br/>轨道连接复核"]
    Timings["TrainTimings · PerformanceHistory"]
    PhysSession["PhysicsSession<br/>动力、制动、转向与转速控制"]
    Train -->|原生更新| Hooks
    Tick --> Runtime
    Train -.->|身份、任务与在轨状态| Query
    Runtime -->|刷新与复核| Index
    Runtime -.->|本刻共享数据| Context
    Life -->|推进行程| Journey
    Cab -->|驾驶台巡航| Journey
    Index -.->|候选列车| Life
    Runtime -->|派车与生成准备| Dispatch
    Runtime -->|可选回调| Physics
    Resolve -->|检查控制权| Auth
    Resolve -->|交通限速| Traffic
    Resolve -->|信号检查| Signal
    Resolve -->|防撞预判| Safety
    Traffic -->|启动退让| Passing
    Passing -->|停车与等待| Resolve
    Limits -.->|限幅依据| Resolve
    Hooks -->|玩家输入、移动前、轮对移动| Resolve
    Hooks -->|实际碰撞| Safety
    Query -.->|保护资格| Safety
    Runtime -->|刻末清理与会车规划| Traffic
    Journey -->|提交运动请求| Resolve
    Nav -->|登记路线| Traffic
    Nav -->|停车| Resolve
    Cab -.->|更新巡航| DriveData
    Stops -.->|更新停站| DriveData
    Nav -.->|更新任务| NavData
    NavData -.->|会车状态| Auth
    Traffic -.->|登记路线与阻塞关系| RoadData
    Signal -.->|更新预留| SignalData
    BodyData -.->|附近车体与已有接触| Safety
    Safety -.->|记录接触与警告| BodyData
    MotionData -.->|本刻控制者| Auth
    MotionData -.->|按实例取约束| Limits
    Physics -.->|更新会话| PhysData
    Hooks -->|注册、移动、信号与身份变化| Runtime
    Runtime -->|转交注册、移动与业务变更| Changes
    Changes -->|注册、位置与信号通知| Index
    Changes -->|更新车体索引与保护资格| BodyData
    Changes -->|交付可同步变更| Sync
    Changes -->|注册实例变化使任务快照失效| NavData
    Runtime -->|Pre、释放、FINISH、退出与停服| Events
    Index -.->|离开注册表的旧实例| Events
    Events -->|标记车体待复核及清理实例| BodyData
    Events -->|刻末保存报告并清空约束| MotionData
    Events -->|刻末刷新及释放或停服清理| Sync
    Events -->|刻末或停服清空| Context
    Events -->|释放列车资源或停服关闭| Dispatch
    Events -->|清理旧实例的驾驶会话与巡航| DriveData
    Events -->|撤销旧实例预留或停服清理| SignalData
    Events -->|清理旧实例路线及让行| RoadData
    Events -->|清理旧实例任务关联| NavData
    Events -->|玩家退出与停服回调| Physics
    Runtime -->|Post 处理轨道连接| Tracks
    Runtime -->|推进临时车行程| Life
    Runtime -->|推进导航与接客后轮转预检| Nav
    Runtime -->|更新巡航与驾驶提示| Cab
    Runtime -->|推进停站| Stops
    Runtime -->|清理过期信号预留| SignalsEnd
    SignalsEnd -->|通知信号变化| Runtime
    SignalsEnd -.->|过期扫描与预留| SignalData
    Runtime -.->|阶段耗时与刻末采样| Timings
    Context -.->|时间与乘客候选| Life
    Context -.->|乘客提示候选| Cab
    Context -.->|当前游戏刻时间| Dispatch
    Hooks -->|earlyTick 恢复预留| Signal
    Hooks -->|传入裁剪后的位移| Wheel
    Train -.->|原生速度和目标速度| Resolve
    Resolve -.->|回写速度和目标速度| Train
    Resolve -.->|返回允许位移| Hooks
    Resolve -.->|合并双向约束| Limits
    Traffic -->|经限速入口提交交通约束| Resolve
    Signal -->|经裁决入口提交信号约束| Resolve
    Safety -->|经裁决入口提交防撞与接触约束| Resolve
    MotionData -.->|刻末约束和裁决结果| MotionReport
    Nav -->|推进任务中的退让| Passing
    Passing -.->|退让状态与原目标| NavData
    Physics -->|调用 apply 或清理覆盖| PhysSession
    PhysSession -.->|动力、制动、转向与转速覆盖| Bogey
    Dispatch -->|通过 CallDispatch 查找已有列车| Life
    NavData -.->|活动任务与接客运行| Nav
    SignalData -.->|扫描与预留| Signal
    classDef trainEntity fill:#ffedd5,stroke:#c2410c,color:#7c2d12
    class Train trainEntity
    classDef systemNode fill:#dbeafe,stroke:#2563eb,color:#1e3a8a
    class Hooks,Runtime,Query,Life,Journey,Cab,Nav,Stops,Dispatch,Physics,Resolve,Auth,Traffic,Signal,Safety,Passing,Changes,Sync,Events,Tracks,Wheel,SignalsEnd systemNode
    classDef dataNode fill:#dcfce7,stroke:#15803d,color:#14532d
    class Index,Context,Limits,DriveData,NavData,RoadData,SignalData,BodyData,MotionData,PhysData,Timings,PhysSession,MotionReport dataNode
```

以驾驶台巡航为例，沿 `DriverCruise → CallJourney → MotionResolver` 可以追踪速度请求。沿 `TrainSafety → MotionResolver → MotionConstraints` 可以找到同一辆车被限速的原因。实际碰撞由 `TrainMixin` 直接调用 `TrainSafety.intercept`，双方的接触记录会影响后续判断。

[总图拆分与逐项索引](列车ECS总图拆分.md) · [架构详解与验收步骤](../指南/列车ECS架构.md) · [自动调度与单线会车](../指南/自动调度与单线会车.md) · [返回文档导航](../../README.md)

## ECS 核心概念图

以一辆正在巡航的列车为例。**实体**标识是哪辆车，**组件**保存这辆车的状态，**系统**读取这些状态并决定如何行驶。

```mermaid
flowchart TB
    E["实体 Entity<br/>列车 A"]
    subgraph Components["组件 Component · 这辆车有哪些状态"]
        D["驾驶状态<br/>巡航挡位"]
        S["安全信息<br/>附近车体与接触记录"]
        M["运动状态<br/>速度与行驶方向"]
    end
    subgraph Systems["系统 System · 如何处理这些状态"]
        Cruise["巡航系统"]
        Safety["防撞系统"]
        Motion["运动控制系统"]
    end
    E -->|关联| D
    E -->|关联| S
    E -->|关联| M
    D -.->|当前挡位| Cruise
    S -.->|车体位置与接触记录| Safety
    M -.->|当前车速| Safety
    Cruise -.->|期望速度| Motion
    Safety -.->|安全上限| Motion
    Motion -.->|更新车速| M

    classDef trainEntity fill:#ffedd5,stroke:#c2410c,color:#7c2d12
    classDef dataNode fill:#dcfce7,stroke:#15803d,color:#14532d
    classDef systemNode fill:#dbeafe,stroke:#2563eb,color:#1e3a8a
    class E trainEntity
    class D,S,M dataNode
    class Cruise,Safety,Motion systemNode
```

沿虚线看一次减速过程。列车 A 追近前车时，防撞系统降低安全上限，运动控制系统据此下调车速。巡航挡位可以保持原值，车距恢复后，巡航系统继续按该挡位请求加速。

## 运行时与组件

Create 的 `Train` 是实体。云轨按需给列车关联组件，业务系统在 Create 更新列车时或服务端刻末读写这些状态。下图的箭头表示运行时持有的数据。

```mermaid
flowchart LR
    R["TrainRuntime"] --> I["TrainIndex<br/>UUID、实例与查询索引"]
    R --> C["JourneyComponents<br/>运行时组件"]
    R --> L["LifecycleComponents<br/>派车、区块票据、生成准备"]
    R --> T["TrainTickContext 与 TrainTimings<br/>共享上下文与耗时统计"]
    C --> D["DrivingComponents<br/>驾驶、巡航、停站"]
    C --> N["NavigationComponents<br/>导航任务与接客"]
    C --> F["TrafficComponents<br/>路线与让行"]
    C --> M["MotionComponents<br/>控制权与运动约束"]
    C --> S["SafetyComponents<br/>接触与警告"]
    C --> B["BodyComponents<br/>各维度车体网格"]
    C --> G["SignalComponents<br/>信号扫描与预留"]
    C --> P["PhysicsDrivingComponents<br/>物理驾驶会话"]
```

认领人、生成标记和叫车行程随列车存档保存。物理驾驶使用独立会话，加载 Simurail 和 Sable 后通过刻末回调控制转向架。下文的运动裁决针对 Create 列车。

源码入口见 [TrainRuntime](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainRuntime.java) 和 [JourneyComponents](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/component/JourneyComponents.java)。

## 一个服务端刻

```mermaid
flowchart TD
    A["Pre · 发布配置快照，执行组件回调并推进索引"] --> B["Create · earlyTick 恢复信号预留"]
    B --> C["移动前 · 交通限速 → 信号检查 → 防撞预判"]
    C --> D["裁决当前速度和目标速度"]
    D --> E["移动车厢 · 限制轮对位移，检测碰撞"]
    E --> F["Post · 更新上下文，检查轨道连接"]
    F --> G["刷新索引，释放旧实例，清理防撞和交通状态"]
    G --> H["临时车行程 → 派车与生成准备 → 导航任务"]
    H --> Preview["PreviewScheduler · 按玩家轮转导航预检"]
    Preview --> I["驾驶台巡航 → 信号清理 → 停站与驾驶提示"]
    I --> J["执行已注册的物理驾驶回调"]
    J --> Warmup["按负载和预算推进缓存预热"]
    Warmup --> K["finally · FINISH 生命周期回调<br/>清空运动状态与上下文，处理广播及菜单失效，采集计时与内存"]
```

Create 阶段展示单辆车的关键钩子。刻末的巡航请求仍受移动前建立的约束限制。`ComponentLifecycle` 在 `FINISH` 阶段调用 `MotionComponents` 的刻末清理，本刻的控制权和限速在此时一起清空。

## 缓存与配置快照

```mermaid
flowchart TD
    Edit["远程保存、历史回滚、TOML 导入"] --> Transaction["配置后台队列校验并提交"]
    Transaction --> Accepted["完整的已接受配置"]
    Accepted --> Tick["TrainRuntime 刻初使用快照"]
    Tick --> Manager["CacheManager 与组件调度"]
    Dispatch["叫车与动态改道"] --> Manager
    Manager --> Memory["进站候选、改道出口与几何内存缓存"]
    Manager --> RouteIO["路线磁盘队列"]
    Manager --> CarriageIO["车厢磁盘队列"]
    RouteIO --> Bind["服务端线程重绑轨道、校验拓扑"]
    Bind --> Memory
    Memory --> Review["实时复核信号、区间预留与交通"]
    CarriageIO --> Assemble["服务端线程装配车厢"]
```

[组件生命周期与会话交接](../指南/列车ECS架构.md#统一缓存与配置快照)

## 导航预检与轨道空间索引

总图的导航节点包含正式行程和菜单预检。登记交通路线、停车和退让由正式行程处理。下图展开菜单预检分支。[四阶段实现与压测](../指南/列车ECS架构.md#导航预检四阶段优化)

```mermaid
flowchart TD
    Menu["NavigationMenu · 试选与确认"] --> Queue["PreviewScheduler · 同类覆盖并保留队位"]
    Post["TrainRuntime · 正式行程更新后"] --> Queue
    Queue --> Budget{"本刻仍有计算预算？"}
    Budget -->|否| Later["剩余请求顺延至下一刻"]
    Budget -->|是| Check["轮转取下一位玩家，复核请求"]
    Check -->|有效| Cache{"PreviewCache · 40 刻内仍有效？"}
    Cache -->|命中| Result["菜单取得计划与路线几何"]
    Cache -->|未命中| Target{"目标定位方式"}
    Target -->|绑定站台或精确锚点| Direct["直接定位"]
    Target -->|有界搜索| Grid["TrackSpatialIndex · 按维度查询附近网格"]
    Graph["TrackGraph · 变更失效，按需重建"] -.-> Grid
    Grid --> Merge["合并长边与坡道候选，按原顺序去重"]
    Merge --> Filter["投影、距离筛选与排序"]
    Target -->|远程叫车| Full["无界搜索"]
    Full --> Filter
    Direct --> Path["Create 寻路与路径比较"]
    Filter --> Path
    Path -->|成功| Geometry["生成胜出路线几何，更新菜单缓存"]
    Geometry --> Result
    Result --> Send["快照同步决策与按连接发送预算"]
    Check -.-> Metrics["PreviewTimings · 预检耗时、寻路、候选、几何和峰值"]
    Metrics -.->|查看页面时拉取| Screen["性能总览 → 导航预检"]
```

## 谁能驾驶，列车能走多快

请求优先级从高到低为 **玩家 → 会车退让 → 导航 → 巡航 → 空车减速**。同一来源可以更新请求。玩家接管后也要遵守当刻的信号和防撞约束。

```mermaid
flowchart TD
    A["云轨提交 MotionIntent"] --> B{"请求优先级同时达到<br/>自动来源和当前控制者的要求？"}
    B -->|否| C["拒绝本次请求"]
    B -->|是| D["MotionAuthority.claim<br/>登记控制者"]
    E["Create 原生驾驶或导航<br/>已算出速度"] --> F["玩家输入或移动前钩子<br/>登记相应控制权"]
    D --> H["MotionResolver.clamp<br/>按方向限制速度"]
    F --> H
    G["调度、信号、防撞和停车"] --> L["MotionConstraints<br/>正反向分别取最严上限"]
    L --> H
    H --> I["写入 speed 和 targetSpeed"]
    I --> J["Create 计算轮对位移"]
    L --> K["limitTravel<br/>位移上限 → 防撞 → 信号"]
    J --> K
    K --> M["轮对实际移动"]
```

例如调度允许前进 0.8，信号只允许 0.5，则前进上限为 0.5。若防撞再把前进上限压到 0，反向仍按反向约束判断。`hold` 会把两个方向的速度和位移上限都设为 0。

源码入口见 [MotionAuthority](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/motion/MotionAuthority.java) 和 [MotionResolver](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/motion/MotionResolver.java)。

## 叫车牌站名与翻牌显示器

站名由客户端按语言解析，停靠状态由逻辑服务端判定。[判定规则与容差](../指南/列车ECS架构.md#站名翻译与停靠查询) · [显示链接器设置](../指南/游戏玩法与管理.md#叫车牌站名与翻牌显示器)

### 站名如何传到客户端

```mermaid
flowchart LR
    Sign["普通叫车牌 · 轨道位置"] --> Names["CallStopNames"]
    Link["绑定站台"] --> Key["StationBindings.nameKey"] --> Names
    Names --> Cab["驾驶台提示与停车会话"]
    Names --> Cruise["自动巡航与物理驾驶台"]
    Names --> Display["RailDisplayData.stopName"]
    Cab -->|Component| Client["客户端按当前语言显示"]
    Cruise -->|Component| Client
    Display -->|显示链接器| Flap["翻牌显示器"] --> Client
```

### 调度状态如何判定

```mermaid
flowchart TD
    Source["RailDisplaySource → RailDisplayData"] --> Service["TrainStatus.service"]
    Service --> Present{"Create 车站已有停靠列车？"}
    Present -->|有| Bound{"绑定了叫车牌？"}
    Bound -->|否| Arrived["已到站"]
    Bound -->|是| Valid{"站台匹配且车头按规定方向停稳对位？"}
    Valid -->|是| Arrived
    Valid -->|否| Occupied["站点占用中"]
    Present -->|无| Anchor{"能解析叫车牌停车点？"}
    Anchor -->|能| Grid["TrainBodyGrid · 按维度筛选附近列车"]
    Grid --> Check{"StationStops.parkedAt<br/>同图停稳且轮位匹配？"}
    Check -->|普通轨道车头或车尾对位| Arrived
    Check -->|绑定站台车头正向对位| Arrived
    Check -->|未匹配| Tasks["查询接近、叫车、接客及派车状态"]
    Anchor -->|不能| Tasks
    Tasks --> Other["按任务或占用显示，空闲时回落到空闲状态"]
```

## 两车相遇时如何拦截

主动防撞通过 `preventCollisions` 控制，在移动前和轮对移动时检查车距。下图从 **Create 已检测到碰撞** 开始，展示独立的碰撞拦截路径。

```mermaid
flowchart TD
    A["Create 检测到两车碰撞"] --> B{"interceptCollisions 已开启？"}
    B -->|否| C["交给 Create 处理"]
    B -->|是| D{"至少一辆车符合保护条件？"}
    D -->|否| C
    D -->|是| E["拦截碰撞，分别记录双方接触方向"]
    E --> F{"对当前车而言，是否首次接触、<br/>仍向接触方向行驶或需自动保持停车？"}
    F -->|是| G["contact · 当前速度和目标速度归零"]
    F -->|否| H["允许在其他约束范围内反向退出"]
```

保护条件按每辆车独立判断。列车须有效、在轨且有轨道图，同时属于临时车、已认领车、导航中或进站中的任一种。普通手动车撞上停稳的已认领车，或双方交换行驶方向，都能通过配对检查。手动接管后，临时车和已认领车仍凭身份获得保护。

首次接触时首节车厢可能已经移动，`contact` 允许后续车厢完成必要的跟随位移。持续接触时，无驾驶员的导航车或进站车保持停车。

源码入口见 [TrainProtection](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/safety/TrainProtection.java) 和 [TrainSafety.intercept](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/safety/TrainSafety.java)。

## 同一 UUID 换车时如何释放状态

```mermaid
flowchart TD
    A["注册表移除或替换列车"] --> B["TrainIndex 暂存旧实例"]
    B --> C{"刻末 releaseRetired 复查<br/>该 UUID 仍指向旧实例？"}
    C -->|是| D["保留该实例的运行状态"]
    C -->|否| E["ComponentLifecycle.detach"]
    E --> F["LifecycleComponents.detach<br/>归还旧车票据"]
    F --> G["旧车有巡航时请求释放控制权"]
    G --> H["各组件注册的 onDetach 回调<br/>清理驾驶、信号、防撞、运动、交通和导航关联"]
```

同一 UUID 可以定位到新车，但旧任务还会核对绑定的对象。旧车消失后，界面可以暂时显示任务中断结果。关服时，运行时先关闭派车和生成资源，再关闭组件，服务端停止后重置运行时。

源码入口见 [TrainIndex](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainIndex.java)。
