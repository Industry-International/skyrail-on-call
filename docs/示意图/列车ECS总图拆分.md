# 列车 ECS 总图拆分

与基础运动、任务和组件总图配套的配置发布、路线与车厢队列见[缓存与配置快照](列车ECS架构示意图.md#缓存与配置快照)。刻初发布、刻末预热、维度卸载及停服交接见[统一缓存与配置快照](../指南/列车ECS架构.md#统一缓存与配置快照)。

## 复杂总表

[ECS 架构总览](列车ECS架构示意图.md#ecs-架构总览)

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

- 节点 38 个，连线 82 条。
- 子图 4 个，`entity` 实体与事件入口、`business` 行程、导航与驾驶系统、`control` Create 列车的运动控制与安全系统、`components` JourneyComponents 持有的运行时组件。
- 颜色类别 3 个，`trainEntity`、`systemNode`、`dataNode`。

## 简易版两拆分量表

选 A（按线型拆）。原图以实线表示调用或事件触发，以虚线表示数据传递。按原线型分组能让每条边只进入一张简表。

节点显示名称以代码样式保留原始字符串，其中 `<br/>` 是原图换行标记。无标签表示原连线没有标签。职责、关键状态和读写方参照当前源码，相应入口见模块细表。

### 实线表

**实线**表示调用或事件触发，**虚线**表示数据传递，箭头指向接收方。橙色标出 Create 列车实体，蓝色表示系统与运行时入口，绿色表示组件、索引和共享状态。

本表收录 51 条边。使用边号可在细表或交叉索引定位同一条边。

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
        SignalsEnd["SignalComponents.finishTick"]
    end
    subgraph components["JourneyComponents 持有的运行时组件"]
        DriveData["DrivingComponents<br/>会话、巡航与停站"]
        NavData["NavigationComponents<br/>Trip 与 CollectionRun"]
        RoadData["TrafficComponents<br/>RouteIndex 与让行关系"]
        SignalData["SignalComponents<br/>扫描与预留"]
        BodyData["BodyComponents · TrainBodyGrid<br/>SafetyComponents · 接触与警告"]
        MotionData["MotionComponents<br/>控制权与本刻约束"]
    end
    Runtime["TrainRuntime<br/>调度系统、释放旧实例、记录耗时"]
    Index["TrainIndex<br/>UUID、车主、站点、维度、信号候选"]
    Context["TrainTickContext<br/>时间与乘客信息"]
    Dispatch["LifecycleComponents.dispatch<br/>CallDispatch 与生成准备任务"]
    Physics["PhysicsDriving"]
    Changes["TrainChanges<br/>注册、移动及业务变更"]
    Sync["TrainSyncQueue<br/>菜单失效与广播入口"]
    Events["ComponentLifecycle<br/>开始、刻末、释放、退出与停服"]
    Tracks["TrackConnections<br/>轨道连接复核"]
    PhysSession["PhysicsSession<br/>动力、制动、转向与转速控制"]
    Train -->|原生更新| Hooks
    Tick --> Runtime
    Runtime -->|刷新与复核| Index
    Life -->|推进行程| Journey
    Cab -->|驾驶台巡航| Journey
    Runtime -->|派车与生成准备| Dispatch
    Runtime -->|可选回调| Physics
    Resolve -->|检查控制权| Auth
    Resolve -->|交通限速| Traffic
    Resolve -->|信号检查| Signal
    Resolve -->|防撞预判| Safety
    Traffic -->|启动退让| Passing
    Passing -->|停车与等待| Resolve
    Hooks -->|玩家输入、移动前、轮对移动| Resolve
    Hooks -->|实际碰撞| Safety
    Runtime -->|刻末清理与会车规划| Traffic
    Journey -->|提交运动请求| Resolve
    Nav -->|登记路线| Traffic
    Nav -->|停车| Resolve
    Hooks -->|注册、移动、信号与身份变化| Runtime
    Runtime -->|转交注册、移动与业务变更| Changes
    Changes -->|注册、位置与信号通知| Index
    Changes -->|更新车体索引与保护资格| BodyData
    Changes -->|交付可同步变更| Sync
    Changes -->|注册实例变化使任务快照失效| NavData
    Runtime -->|Pre、释放、FINISH、退出与停服| Events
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
    Hooks -->|earlyTick 恢复预留| Signal
    Hooks -->|传入裁剪后的位移| Wheel
    Traffic -->|经限速入口提交交通约束| Resolve
    Signal -->|经裁决入口提交信号约束| Resolve
    Safety -->|经裁决入口提交防撞与接触约束| Resolve
    Nav -->|推进任务中的退让| Passing
    Physics -->|调用 apply 或清理覆盖| PhysSession
    Dispatch -->|通过 CallDispatch 查找已有列车| Life
    classDef trainEntity fill:#ffedd5,stroke:#c2410c,color:#7c2d12
    class Train trainEntity
    classDef systemNode fill:#dbeafe,stroke:#2563eb,color:#1e3a8a
    class Hooks,Runtime,Life,Journey,Cab,Nav,Stops,Dispatch,Physics,Resolve,Auth,Traffic,Signal,Safety,Passing,Changes,Sync,Events,Tracks,Wheel,SignalsEnd systemNode
    classDef dataNode fill:#dcfce7,stroke:#15803d,color:#14532d
    class Index,Context,DriveData,NavData,RoadData,SignalData,BodyData,MotionData,PhysSession dataNode
```

| 节点 ID | 名称 | 职责 | 颜色类别 | 所属子图 |
| --- | --- | --- | --- | --- |
| `Tick` | `NeoForge 服务端事件<br/>启动、Pre、Post、停止` | 发出服务端事件 | 无显式类别 | `entity` 实体与事件入口 |
| `Train` | `Create Train · UUID + 实例<br/>车厢、轨道、导航目标、速度<br/>认领信息、生成标记、JourneyState` | Create 列车实体 | `trainEntity` | `entity` 实体与事件入口 |
| `Hooks` | `Create Mixins<br/>注册变更、驾驶、移动、碰撞` | 将 Create 的注册、驾驶、移动和碰撞回调交给服务端系统 | `systemNode` | `entity` 实体与事件入口 |
| `Life` | `TemporaryTrains` | 生成、查找和回收临时列车，并推进叫车行程 | `systemNode` | `business` 行程、导航与驾驶系统 |
| `Journey` | `CallJourney` | 推进叫车行程并计算巡航和进站的运动请求 | `systemNode` | `business` 行程、导航与驾驶系统 |
| `Cab` | `DriverCruise` | 管理 Create 驾驶台会话、巡航挡位和驾驶提示 | `systemNode` | `business` 行程、导航与驾驶系统 |
| `Nav` | `NavigationTrips`、`PreviewScheduler` | 推进行程、接客与中断恢复，随后轮转处理菜单预检 | `systemNode` | `business` 行程、导航与驾驶系统 |
| `Stops` | `StationStops` | 处理巡航停站、跳站、发车时机和实际轮位核验 | `systemNode` | `business` 行程、导航与驾驶系统 |
| `Resolve` | `MotionResolver<br/>移动前检查与请求裁决` | 检查和裁决运动请求，裁剪速度与轮对位移 | `systemNode` | `control` Create 列车的运动控制与安全系统 |
| `Auth` | `MotionAuthority<br/>当前控制者与自动来源` | 按当前控制者和自动来源检查请求优先级 | `systemNode` | `control` Create 列车的运动控制与安全系统 |
| `Traffic` | `RailTraffic` | 交通限速与会车 | `systemNode` | `control` Create 列车的运动控制与安全系统 |
| `Signal` | `SignalControl` | 信号检查 | `systemNode` | `control` Create 列车的运动控制与安全系统 |
| `Safety` | `TrainSafety` | 防撞预判和碰撞拦截 | `systemNode` | `control` Create 列车的运动控制与安全系统 |
| `Passing` | `PassingMove` | 搜索侧线并执行倒车退让、等待通过和恢复原路线 | `systemNode` | `control` Create 列车的运动控制与安全系统 |
| `DriveData` | `DrivingComponents<br/>会话、巡航与停站` | 保存驾驶状态 | `dataNode` | `components` JourneyComponents 持有的运行时组件 |
| `NavData` | `NavigationComponents<br/>Trip 与 CollectionRun` | 保存导航状态 | `dataNode` | `components` JourneyComponents 持有的运行时组件 |
| `RoadData` | `TrafficComponents<br/>RouteIndex 与让行关系` | 保存路线和让行状态 | `dataNode` | `components` JourneyComponents 持有的运行时组件 |
| `SignalData` | `SignalComponents<br/>扫描与预留` | 保存信号状态 | `dataNode` | `components` JourneyComponents 持有的运行时组件 |
| `BodyData` | `BodyComponents · TrainBodyGrid<br/>SafetyComponents · 接触与警告` | 保存车体和防撞状态 | `dataNode` | `components` JourneyComponents 持有的运行时组件 |
| `MotionData` | `MotionComponents<br/>控制权与本刻约束` | 保存运动状态 | `dataNode` | `components` JourneyComponents 持有的运行时组件 |
| `Runtime` | `TrainRuntime<br/>调度系统、释放旧实例、记录耗时` | 管理服务端运行时，按阶段调度系统和生命周期回调 | `systemNode` | 图顶层 |
| `Index` | `TrainIndex<br/>UUID、车主、站点、维度、信号候选` | 维护列车注册快照、分类查询索引和待释放实例 | `dataNode` | 图顶层 |
| `Context` | `TrainTickContext<br/>时间与乘客信息` | 在服务端 Post 阶段共享时间并按需采样乘客 | `dataNode` | 图顶层 |
| `Dispatch` | `LifecycleComponents.dispatch<br/>CallDispatch 与生成准备任务` | 释放已完成派车的占用，推进入队请求和生成准备 | `systemNode` | 图顶层 |
| `Physics` | `PhysicsDriving` | 管理 Simurail 物理驾驶、巡航、输入超时和退出制动 | `systemNode` | 图顶层 |
| `Changes` | `TrainChanges<br/>注册、移动及业务变更` | 统一处理列车变更 | `systemNode` | 图顶层 |
| `Sync` | `TrainSyncQueue<br/>菜单失效与广播入口` | 按变更分类安排同步 | `systemNode` | 图顶层 |
| `Events` | `ComponentLifecycle<br/>开始、刻末、释放、退出与停服` | 执行组件生命周期回调 | `systemNode` | 图顶层 |
| `Tracks` | `TrackConnections<br/>轨道连接复核` | 处理轨道连接检查队列 | `systemNode` | 图顶层 |
| `PhysSession` | `PhysicsSession<br/>动力、制动、转向与转速控制` | 向 Simurail 转向架应用驾驶覆盖 | `dataNode` | 图顶层 |
| `Wheel` | `Create TravellingPoint.travel<br/>实际轮对位移` | 执行 Create 轮对移动 | `systemNode` | `entity` 实体与事件入口 |
| `SignalsEnd` | `SignalComponents.finishTick` | 清理信号扫描与过期预留 | `systemNode` | `control` Create 列车的运动控制与安全系统 |

| 序号 | 起点 | 终点 | 线型 | 标签 | 说明 |
| --- | --- | --- | --- | --- | --- |
| `E01` | `Train` | `Hooks` | 实线 `-->` | `原生更新` | [细表 1](#细表-1) → [细表 1](#细表-1) |
| `E02` | `Tick` | `Runtime` | 实线 `-->` | 无标签 | [细表 1](#细表-1) → [细表 5](#细表-5) |
| `E04` | `Runtime` | `Index` | 实线 `-->` | `刷新与复核` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E06` | `Life` | `Journey` | 实线 `-->` | `推进行程` | [细表 2](#细表-2) → [细表 2](#细表-2) |
| `E07` | `Cab` | `Journey` | 实线 `-->` | `驾驶台巡航` | [细表 2](#细表-2) → [细表 2](#细表-2) |
| `E09` | `Runtime` | `Dispatch` | 实线 `-->` | `派车与生成准备` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E10` | `Runtime` | `Physics` | 实线 `-->` | `可选回调` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E11` | `Resolve` | `Auth` | 实线 `-->` | `检查控制权` | [细表 3](#细表-3) → [细表 3](#细表-3) |
| `E12` | `Resolve` | `Traffic` | 实线 `-->` | `交通限速` | [细表 3](#细表-3) → [细表 3](#细表-3) |
| `E13` | `Resolve` | `Signal` | 实线 `-->` | `信号检查` | [细表 3](#细表-3) → [细表 3](#细表-3) |
| `E14` | `Resolve` | `Safety` | 实线 `-->` | `防撞预判` | [细表 3](#细表-3) → [细表 3](#细表-3) |
| `E15` | `Traffic` | `Passing` | 实线 `-->` | `启动退让` | [细表 3](#细表-3) → [细表 3](#细表-3) |
| `E16` | `Passing` | `Resolve` | 实线 `-->` | `停车与等待` | [细表 3](#细表-3) → [细表 3](#细表-3) |
| `E18` | `Hooks` | `Resolve` | 实线 `-->` | `玩家输入、移动前、轮对移动` | [细表 1](#细表-1) → [细表 3](#细表-3) |
| `E19` | `Hooks` | `Safety` | 实线 `-->` | `实际碰撞` | [细表 1](#细表-1) → [细表 3](#细表-3) |
| `E21` | `Runtime` | `Traffic` | 实线 `-->` | `刻末清理与会车规划` | [细表 5](#细表-5) → [细表 3](#细表-3) |
| `E22` | `Journey` | `Resolve` | 实线 `-->` | `提交运动请求` | [细表 2](#细表-2) → [细表 3](#细表-3) |
| `E23` | `Nav` | `Traffic` | 实线 `-->` | `登记路线` | [细表 2](#细表-2) → [细表 3](#细表-3) |
| `E24` | `Nav` | `Resolve` | 实线 `-->` | `停车` | [细表 2](#细表-2) → [细表 3](#细表-3) |
| `E36` | `Hooks` | `Runtime` | 实线 `-->` | `注册、移动、信号与身份变化` | [细表 1](#细表-1) → [细表 5](#细表-5) |
| `E37` | `Runtime` | `Changes` | 实线 `-->` | `转交注册、移动与业务变更` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E38` | `Changes` | `Index` | 实线 `-->` | `注册、位置与信号通知` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E39` | `Changes` | `BodyData` | 实线 `-->` | `更新车体索引与保护资格` | [细表 5](#细表-5) → [细表 4](#细表-4) |
| `E40` | `Changes` | `Sync` | 实线 `-->` | `交付可同步变更` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E41` | `Changes` | `NavData` | 实线 `-->` | `注册实例变化使任务快照失效` | [细表 5](#细表-5) → [细表 4](#细表-4) |
| `E42` | `Runtime` | `Events` | 实线 `-->` | `Pre、释放、FINISH、退出与停服` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E44` | `Events` | `BodyData` | 实线 `-->` | `标记车体待复核及清理实例` | [细表 5](#细表-5) → [细表 4](#细表-4) |
| `E45` | `Events` | `MotionData` | 实线 `-->` | `刻末保存报告并清空约束` | [细表 5](#细表-5) → [细表 4](#细表-4) |
| `E46` | `Events` | `Sync` | 实线 `-->` | `刻末刷新及释放或停服清理` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E47` | `Events` | `Context` | 实线 `-->` | `刻末或停服清空` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E48` | `Events` | `Dispatch` | 实线 `-->` | `释放列车资源或停服关闭` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E49` | `Events` | `DriveData` | 实线 `-->` | `清理旧实例的驾驶会话与巡航` | [细表 5](#细表-5) → [细表 4](#细表-4) |
| `E50` | `Events` | `SignalData` | 实线 `-->` | `撤销旧实例预留或停服清理` | [细表 5](#细表-5) → [细表 4](#细表-4) |
| `E51` | `Events` | `RoadData` | 实线 `-->` | `清理旧实例路线及让行` | [细表 5](#细表-5) → [细表 4](#细表-4) |
| `E52` | `Events` | `NavData` | 实线 `-->` | `清理旧实例任务关联` | [细表 5](#细表-5) → [细表 4](#细表-4) |
| `E53` | `Events` | `Physics` | 实线 `-->` | `玩家退出与停服回调` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E54` | `Runtime` | `Tracks` | 实线 `-->` | `Post 处理轨道连接` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E55` | `Runtime` | `Life` | 实线 `-->` | `推进临时车行程` | [细表 5](#细表-5) → [细表 2](#细表-2) |
| `E56` | `Runtime` | `Nav` | 实线 `-->` | `推进导航与接客后轮转预检` | [细表 5](#细表-5) → [细表 2](#细表-2) |
| `E57` | `Runtime` | `Cab` | 实线 `-->` | `更新巡航与驾驶提示` | [细表 5](#细表-5) → [细表 2](#细表-2) |
| `E58` | `Runtime` | `Stops` | 实线 `-->` | `推进停站` | [细表 5](#细表-5) → [细表 2](#细表-2) |
| `E59` | `Runtime` | `SignalsEnd` | 实线 `-->` | `清理过期信号预留` | [细表 5](#细表-5) → [细表 3](#细表-3) |
| `E60` | `SignalsEnd` | `Runtime` | 实线 `-->` | `通知信号变化` | [细表 3](#细表-3) → [细表 5](#细表-5) |
| `E66` | `Hooks` | `Signal` | 实线 `-->` | `earlyTick 恢复预留` | [细表 1](#细表-1) → [细表 3](#细表-3) |
| `E67` | `Hooks` | `Wheel` | 实线 `-->` | `传入裁剪后的位移` | [细表 1](#细表-1) → [细表 1](#细表-1) |
| `E72` | `Traffic` | `Resolve` | 实线 `-->` | `经限速入口提交交通约束` | [细表 3](#细表-3) → [细表 3](#细表-3) |
| `E73` | `Signal` | `Resolve` | 实线 `-->` | `经裁决入口提交信号约束` | [细表 3](#细表-3) → [细表 3](#细表-3) |
| `E74` | `Safety` | `Resolve` | 实线 `-->` | `经裁决入口提交防撞与接触约束` | [细表 3](#细表-3) → [细表 3](#细表-3) |
| `E76` | `Nav` | `Passing` | 实线 `-->` | `推进任务中的退让` | [细表 2](#细表-2) → [细表 3](#细表-3) |
| `E78` | `Physics` | `PhysSession` | 实线 `-->` | `调用 apply 或清理覆盖` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E80` | `Dispatch` | `Life` | 实线 `-->` | `通过 CallDispatch 查找已有列车` | [细表 5](#细表-5) → [细表 2](#细表-2) |

| 类别名 | fill | stroke | color | 应用节点 |
| --- | --- | --- | --- | --- |
| `trainEntity` | `#ffedd5` | `#c2410c` | `#7c2d12` | `Train` |
| `systemNode` | `#dbeafe` | `#2563eb` | `#1e3a8a` | `Hooks`、`Runtime`、`Life`、`Journey`、`Cab`、`Nav`、`Stops`、`Dispatch`、`Physics`、`Resolve`、`Auth`、`Traffic`、`Signal`、`Safety`、`Passing`、`Changes`、`Sync`、`Events`、`Tracks`、`Wheel`、`SignalsEnd` |
| `dataNode` | `#dcfce7` | `#15803d` | `#14532d` | `Index`、`Context`、`DriveData`、`NavData`、`RoadData`、`SignalData`、`BodyData`、`MotionData`、`PhysSession` |
| 无显式类别 | — | — | — | `Tick` |

追踪路径 `Cab → Journey → Resolve → Auth`。

见另一张表 [虚线表](#虚线表)。本表未列出的节点为 `Query`、`Bogey`、`Limits`、`PhysData`、`Timings`、`MotionReport`。本表未列出的连线为 `E03`、`E05`、`E08`、`E17`、`E20`、`E25`、`E26`、`E27`、`E28`、`E29`、`E30`、`E31`、`E32`、`E33`、`E34`、`E35`、`E43`、`E61`、`E62`、`E63`、`E64`、`E65`、`E68`、`E69`、`E70`、`E71`、`E75`、`E77`、`E79`、`E81`、`E82`。

### 虚线表

**实线**表示调用或事件触发，**虚线**表示数据传递，箭头指向接收方。橙色标出 Create 列车实体，蓝色表示系统与运行时入口，绿色表示组件、索引和共享状态。

本表收录 31 条边。使用边号可在细表或交叉索引定位同一条边。

```mermaid
flowchart TB
    subgraph entity["实体与事件入口"]
        Train["Create Train · UUID + 实例<br/>车厢、轨道、导航目标、速度<br/>认领信息、生成标记、JourneyState"]
        Hooks["Create Mixins<br/>注册变更、驾驶、移动、碰撞"]
    end
    subgraph business["行程、导航与驾驶系统"]
        Life["TemporaryTrains"]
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
    Events["ComponentLifecycle<br/>开始、刻末、释放、退出与停服"]
    Timings["TrainTimings · PerformanceHistory"]
    PhysSession["PhysicsSession<br/>动力、制动、转向与转速控制"]
    Train -.->|身份、任务与在轨状态| Query
    Runtime -.->|本刻共享数据| Context
    Index -.->|候选列车| Life
    Limits -.->|限幅依据| Resolve
    Query -.->|保护资格| Safety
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
    Index -.->|离开注册表的旧实例| Events
    SignalsEnd -.->|过期扫描与预留| SignalData
    Runtime -.->|阶段耗时与刻末采样| Timings
    Context -.->|时间与乘客候选| Life
    Context -.->|乘客提示候选| Cab
    Context -.->|当前游戏刻时间| Dispatch
    Train -.->|原生速度和目标速度| Resolve
    Resolve -.->|回写速度和目标速度| Train
    Resolve -.->|返回允许位移| Hooks
    Resolve -.->|合并双向约束| Limits
    MotionData -.->|刻末约束和裁决结果| MotionReport
    Passing -.->|退让状态与原目标| NavData
    PhysSession -.->|动力、制动、转向与转速覆盖| Bogey
    NavData -.->|活动任务与接客运行| Nav
    SignalData -.->|扫描与预留| Signal
    classDef trainEntity fill:#ffedd5,stroke:#c2410c,color:#7c2d12
    class Train trainEntity
    classDef systemNode fill:#dbeafe,stroke:#2563eb,color:#1e3a8a
    class Hooks,Runtime,Query,Life,Cab,Nav,Stops,Dispatch,Physics,Resolve,Auth,Traffic,Signal,Safety,Passing,Events,SignalsEnd systemNode
    classDef dataNode fill:#dcfce7,stroke:#15803d,color:#14532d
    class Index,Context,Limits,DriveData,NavData,RoadData,SignalData,BodyData,MotionData,PhysData,Timings,PhysSession,MotionReport dataNode
```

| 节点 ID | 名称 | 职责 | 颜色类别 | 所属子图 |
| --- | --- | --- | --- | --- |
| `Train` | `Create Train · UUID + 实例<br/>车厢、轨道、导航目标、速度<br/>认领信息、生成标记、JourneyState` | Create 列车实体 | `trainEntity` | `entity` 实体与事件入口 |
| `Hooks` | `Create Mixins<br/>注册变更、驾驶、移动、碰撞` | 将 Create 的注册、驾驶、移动和碰撞回调交给服务端系统 | `systemNode` | `entity` 实体与事件入口 |
| `Life` | `TemporaryTrains` | 生成、查找和回收临时列车，并推进叫车行程 | `systemNode` | `business` 行程、导航与驾驶系统 |
| `Cab` | `DriverCruise` | 管理 Create 驾驶台会话、巡航挡位和驾驶提示 | `systemNode` | `business` 行程、导航与驾驶系统 |
| `Nav` | `NavigationTrips`、`PreviewScheduler` | 推进行程、接客与中断恢复，随后轮转处理菜单预检 | `systemNode` | `business` 行程、导航与驾驶系统 |
| `Stops` | `StationStops` | 处理巡航停站、跳站、发车时机和实际轮位核验 | `systemNode` | `business` 行程、导航与驾驶系统 |
| `Resolve` | `MotionResolver<br/>移动前检查与请求裁决` | 检查和裁决运动请求，裁剪速度与轮对位移 | `systemNode` | `control` Create 列车的运动控制与安全系统 |
| `Auth` | `MotionAuthority<br/>当前控制者与自动来源` | 按当前控制者和自动来源检查请求优先级 | `systemNode` | `control` Create 列车的运动控制与安全系统 |
| `Traffic` | `RailTraffic` | 交通限速与会车 | `systemNode` | `control` Create 列车的运动控制与安全系统 |
| `Signal` | `SignalControl` | 信号检查 | `systemNode` | `control` Create 列车的运动控制与安全系统 |
| `Safety` | `TrainSafety` | 防撞预判和碰撞拦截 | `systemNode` | `control` Create 列车的运动控制与安全系统 |
| `Passing` | `PassingMove` | 搜索侧线并执行倒车退让、等待通过和恢复原路线 | `systemNode` | `control` Create 列车的运动控制与安全系统 |
| `Limits` | `MotionConstraints<br/>双向速度与位移上限` | 记录正反方向的最严速度与位移约束，并汇总运动诊断 | `dataNode` | `control` Create 列车的运动控制与安全系统 |
| `DriveData` | `DrivingComponents<br/>会话、巡航与停站` | 保存驾驶状态 | `dataNode` | `components` JourneyComponents 持有的运行时组件 |
| `NavData` | `NavigationComponents<br/>Trip 与 CollectionRun` | 保存导航状态 | `dataNode` | `components` JourneyComponents 持有的运行时组件 |
| `RoadData` | `TrafficComponents<br/>RouteIndex 与让行关系` | 保存路线和让行状态 | `dataNode` | `components` JourneyComponents 持有的运行时组件 |
| `SignalData` | `SignalComponents<br/>扫描与预留` | 保存信号状态 | `dataNode` | `components` JourneyComponents 持有的运行时组件 |
| `BodyData` | `BodyComponents · TrainBodyGrid<br/>SafetyComponents · 接触与警告` | 保存车体和防撞状态 | `dataNode` | `components` JourneyComponents 持有的运行时组件 |
| `MotionData` | `MotionComponents<br/>控制权与本刻约束` | 保存运动状态 | `dataNode` | `components` JourneyComponents 持有的运行时组件 |
| `PhysData` | `PhysicsDrivingComponents<br/>物理驾驶会话` | 保存物理驾驶状态 | `dataNode` | `components` JourneyComponents 持有的运行时组件 |
| `Runtime` | `TrainRuntime<br/>调度系统、释放旧实例、记录耗时` | 管理服务端运行时，按阶段调度系统和生命周期回调 | `systemNode` | 图顶层 |
| `Query` | `TrainIdentity · TrainActivity<br/>TrainProtection` | 按需查询列车归属、驾驶活动和防撞资格 | `systemNode` | 图顶层 |
| `Index` | `TrainIndex<br/>UUID、车主、站点、维度、信号候选` | 维护列车注册快照、分类查询索引和待释放实例 | `dataNode` | 图顶层 |
| `Context` | `TrainTickContext<br/>时间与乘客信息` | 在服务端 Post 阶段共享时间并按需采样乘客 | `dataNode` | 图顶层 |
| `Dispatch` | `LifecycleComponents.dispatch<br/>CallDispatch 与生成准备任务` | 释放已完成派车的占用，推进入队请求和生成准备 | `systemNode` | 图顶层 |
| `Physics` | `PhysicsDriving` | 管理 Simurail 物理驾驶、巡航、输入超时和退出制动 | `systemNode` | 图顶层 |
| `Bogey` | `Simurail 转向架` | 为物理载具提供轴端轨道状态并执行驱动、制动和转向控制 | 无显式类别 | 图顶层 |
| `Events` | `ComponentLifecycle<br/>开始、刻末、释放、退出与停服` | 执行组件生命周期回调 | `systemNode` | 图顶层 |
| `Timings` | `TrainTimings · PerformanceHistory` | 记录阶段耗时并提交历史采样 | `dataNode` | 图顶层 |
| `PhysSession` | `PhysicsSession<br/>动力、制动、转向与转速控制` | 向 Simurail 转向架应用驾驶覆盖 | `dataNode` | 图顶层 |
| `SignalsEnd` | `SignalComponents.finishTick` | 清理信号扫描与过期预留 | `systemNode` | `control` Create 列车的运动控制与安全系统 |
| `MotionReport` | `上一完整刻运动报告<br/>MotionConstraints.Report` | 保留上一完整刻诊断供命令读取 | `dataNode` | `components` JourneyComponents 持有的运行时组件 |

| 序号 | 起点 | 终点 | 线型 | 标签 | 说明 |
| --- | --- | --- | --- | --- | --- |
| `E03` | `Train` | `Query` | 虚线 `-.->` | `身份、任务与在轨状态` | [细表 1](#细表-1) → [细表 5](#细表-5) |
| `E05` | `Runtime` | `Context` | 虚线 `-.->` | `本刻共享数据` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E08` | `Index` | `Life` | 虚线 `-.->` | `候选列车` | [细表 5](#细表-5) → [细表 2](#细表-2) |
| `E17` | `Limits` | `Resolve` | 虚线 `-.->` | `限幅依据` | [细表 3](#细表-3) → [细表 3](#细表-3) |
| `E20` | `Query` | `Safety` | 虚线 `-.->` | `保护资格` | [细表 5](#细表-5) → [细表 3](#细表-3) |
| `E25` | `Cab` | `DriveData` | 虚线 `-.->` | `更新巡航` | [细表 2](#细表-2) → [细表 4](#细表-4) |
| `E26` | `Stops` | `DriveData` | 虚线 `-.->` | `更新停站` | [细表 2](#细表-2) → [细表 4](#细表-4) |
| `E27` | `Nav` | `NavData` | 虚线 `-.->` | `更新任务` | [细表 2](#细表-2) → [细表 4](#细表-4) |
| `E28` | `NavData` | `Auth` | 虚线 `-.->` | `会车状态` | [细表 4](#细表-4) → [细表 3](#细表-3) |
| `E29` | `Traffic` | `RoadData` | 虚线 `-.->` | `登记路线与阻塞关系` | [细表 3](#细表-3) → [细表 4](#细表-4) |
| `E30` | `Signal` | `SignalData` | 虚线 `-.->` | `更新预留` | [细表 3](#细表-3) → [细表 4](#细表-4) |
| `E31` | `BodyData` | `Safety` | 虚线 `-.->` | `附近车体与已有接触` | [细表 4](#细表-4) → [细表 3](#细表-3) |
| `E32` | `Safety` | `BodyData` | 虚线 `-.->` | `记录接触与警告` | [细表 3](#细表-3) → [细表 4](#细表-4) |
| `E33` | `MotionData` | `Auth` | 虚线 `-.->` | `本刻控制者` | [细表 4](#细表-4) → [细表 3](#细表-3) |
| `E34` | `MotionData` | `Limits` | 虚线 `-.->` | `按实例取约束` | [细表 4](#细表-4) → [细表 3](#细表-3) |
| `E35` | `Physics` | `PhysData` | 虚线 `-.->` | `更新会话` | [细表 5](#细表-5) → [细表 4](#细表-4) |
| `E43` | `Index` | `Events` | 虚线 `-.->` | `离开注册表的旧实例` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E61` | `SignalsEnd` | `SignalData` | 虚线 `-.->` | `过期扫描与预留` | [细表 3](#细表-3) → [细表 4](#细表-4) |
| `E62` | `Runtime` | `Timings` | 虚线 `-.->` | `阶段耗时与刻末采样` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E63` | `Context` | `Life` | 虚线 `-.->` | `时间与乘客候选` | [细表 5](#细表-5) → [细表 2](#细表-2) |
| `E64` | `Context` | `Cab` | 虚线 `-.->` | `乘客提示候选` | [细表 5](#细表-5) → [细表 2](#细表-2) |
| `E65` | `Context` | `Dispatch` | 虚线 `-.->` | `当前游戏刻时间` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E68` | `Train` | `Resolve` | 虚线 `-.->` | `原生速度和目标速度` | [细表 1](#细表-1) → [细表 3](#细表-3) |
| `E69` | `Resolve` | `Train` | 虚线 `-.->` | `回写速度和目标速度` | [细表 3](#细表-3) → [细表 1](#细表-1) |
| `E70` | `Resolve` | `Hooks` | 虚线 `-.->` | `返回允许位移` | [细表 3](#细表-3) → [细表 1](#细表-1) |
| `E71` | `Resolve` | `Limits` | 虚线 `-.->` | `合并双向约束` | [细表 3](#细表-3) → [细表 3](#细表-3) |
| `E75` | `MotionData` | `MotionReport` | 虚线 `-.->` | `刻末约束和裁决结果` | [细表 4](#细表-4) → [细表 4](#细表-4) |
| `E77` | `Passing` | `NavData` | 虚线 `-.->` | `退让状态与原目标` | [细表 3](#细表-3) → [细表 4](#细表-4) |
| `E79` | `PhysSession` | `Bogey` | 虚线 `-.->` | `动力、制动、转向与转速覆盖` | [细表 5](#细表-5) → [细表 5](#细表-5) |
| `E81` | `NavData` | `Nav` | 虚线 `-.->` | `活动任务与接客运行` | [细表 4](#细表-4) → [细表 2](#细表-2) |
| `E82` | `SignalData` | `Signal` | 虚线 `-.->` | `扫描与预留` | [细表 4](#细表-4) → [细表 3](#细表-3) |

| 类别名 | fill | stroke | color | 应用节点 |
| --- | --- | --- | --- | --- |
| `trainEntity` | `#ffedd5` | `#c2410c` | `#7c2d12` | `Train` |
| `systemNode` | `#dbeafe` | `#2563eb` | `#1e3a8a` | `Hooks`、`Runtime`、`Query`、`Life`、`Cab`、`Nav`、`Stops`、`Dispatch`、`Physics`、`Resolve`、`Auth`、`Traffic`、`Signal`、`Safety`、`Passing`、`Events`、`SignalsEnd` |
| `dataNode` | `#dcfce7` | `#15803d` | `#14532d` | `Index`、`Context`、`Limits`、`DriveData`、`NavData`、`RoadData`、`SignalData`、`BodyData`、`MotionData`、`PhysData`、`Timings`、`PhysSession`、`MotionReport` |
| 无显式类别 | — | — | — | `Bogey` |

追踪路径 `Limits → Resolve → Train`。

见另一张表 [实线表](#实线表)。本表未列出的节点为 `Tick`、`Journey`、`Changes`、`Sync`、`Tracks`、`Wheel`。本表未列出的连线为 `E01`、`E02`、`E04`、`E06`、`E07`、`E09`、`E10`、`E11`、`E12`、`E13`、`E14`、`E15`、`E16`、`E18`、`E19`、`E21`、`E22`、`E23`、`E24`、`E36`、`E37`、`E38`、`E39`、`E40`、`E41`、`E42`、`E44`、`E45`、`E46`、`E47`、`E48`、`E49`、`E50`、`E51`、`E52`、`E53`、`E54`、`E55`、`E56`、`E57`、`E58`、`E59`、`E60`、`E66`、`E67`、`E72`、`E73`、`E74`、`E76`、`E78`、`E80`。

## 细分拆分表

按原图四个子图和图顶层拆分。跨界边同时列在起点和终点所属细表，使用同一边号。

### 细表 1

**实体与事件入口**。列车实体与 NeoForge、Create 回调。外部入口来自 NeoForge 与 Create。

**实线**表示调用或事件触发，**虚线**表示数据传递，箭头指向接收方。橙色标出 Create 列车实体，蓝色表示系统与运行时入口，绿色表示组件、索引和共享状态。

总图位置为子图 `entity` 实体与事件入口。

图中保留跨界连线的对端节点及其原始归属。

```mermaid
flowchart TB
    subgraph entity["实体与事件入口"]
        Tick["NeoForge 服务端事件<br/>启动、Pre、Post、停止"]
        Train["Create Train · UUID + 实例<br/>车厢、轨道、导航目标、速度<br/>认领信息、生成标记、JourneyState"]
        Hooks["Create Mixins<br/>注册变更、驾驶、移动、碰撞"]
        Wheel["Create TravellingPoint.travel<br/>实际轮对位移"]
    end
    subgraph control["Create 列车的运动控制与安全系统"]
        Resolve["MotionResolver<br/>移动前检查与请求裁决"]
        Signal["SignalControl"]
        Safety["TrainSafety"]
    end
    Runtime["TrainRuntime<br/>调度系统、释放旧实例、记录耗时"]
    Query["TrainIdentity · TrainActivity<br/>TrainProtection"]
    Train -->|原生更新| Hooks
    Hooks -->|传入裁剪后的位移| Wheel
    Tick --> Runtime
    Train -.->|身份、任务与在轨状态| Query
    Hooks -->|玩家输入、移动前、轮对移动| Resolve
    Hooks -->|实际碰撞| Safety
    Hooks -->|注册、移动、信号与身份变化| Runtime
    Hooks -->|earlyTick 恢复预留| Signal
    Train -.->|原生速度和目标速度| Resolve
    Resolve -.->|回写速度和目标速度| Train
    Resolve -.->|返回允许位移| Hooks
    classDef trainEntity fill:#ffedd5,stroke:#c2410c,color:#7c2d12
    class Train trainEntity
    classDef systemNode fill:#dbeafe,stroke:#2563eb,color:#1e3a8a
    class Hooks,Runtime,Query,Resolve,Signal,Safety,Wheel systemNode
    classDef dataNode fill:#dcfce7,stroke:#15803d,color:#14532d
```

| 节点 ID | 名称 | 职责 | 颜色类别 | 关键状态 | 读写方 | 所属子图 |
| --- | --- | --- | --- | --- | --- | --- |
| `Tick` | `NeoForge 服务端事件<br/>启动、Pre、Post、停止` | 发出服务端事件 | 无显式类别 | 启动、Pre、Post、停止 | NeoForge 发出，`Runtime` 接收 | `entity` 实体与事件入口 |
| `Train` | `Create Train · UUID + 实例<br/>车厢、轨道、导航目标、速度<br/>认领信息、生成标记、JourneyState` | Create 列车实体 | `trainEntity` | 车厢、轨道、导航目标、速度；认领信息、生成标记、JourneyState | Create 更新；`Resolve` 提供速度与位移结果 | `entity` 实体与事件入口 |
| `Hooks` | `Create Mixins<br/>注册变更、驾驶、移动、碰撞` | 将 Create 的注册、驾驶、移动和碰撞回调交给服务端系统 | `systemNode` | 回调参数中的列车实例、驾驶输入、轮对位移和碰撞双方 | `RailwayManagerMixin` 通知 `TrainRuntime`，`CarriageDrivingMixin` 和 `CarriageTravelMixin` 调用 `MotionResolver`，`TrainMixin` 调用 `TrainSafety`。[RailwayManagerMixin](../../src/main/java/com/xkmxz/skyrail_on_call/mixin/create/RailwayManagerMixin.java) · [CarriageDrivingMixin](../../src/main/java/com/xkmxz/skyrail_on_call/mixin/create/CarriageDrivingMixin.java) · [CarriageTravelMixin](../../src/main/java/com/xkmxz/skyrail_on_call/mixin/create/CarriageTravelMixin.java) · [TrainMixin](../../src/main/java/com/xkmxz/skyrail_on_call/mixin/create/TrainMixin.java) | `entity` 实体与事件入口 |
| `Wheel` | `Create TravellingPoint.travel<br/>实际轮对位移` | 执行 Create 轮对移动 | `systemNode` | 原始位移、跟随点和轨道图 | `CarriageTravelMixin` 以允许位移调用原始移动。[CarriageTravelMixin](../../src/main/java/com/xkmxz/skyrail_on_call/mixin/create/CarriageTravelMixin.java) | `entity` 实体与事件入口 |

**内部连线**

| 序号 | 起点 | 终点 | 线型 | 标签 |
| --- | --- | --- | --- | --- |
| `E01` | `Train` | `Hooks` | 实线 `-->` | `原生更新` |
| `E67` | `Hooks` | `Wheel` | 实线 `-->` | `传入裁剪后的位移` |

**跨界连线**

| 序号 | 起点 | 终点 | 线型 | 标签 | 方向 | 对端细表 |
| --- | --- | --- | --- | --- | --- | --- |
| `E02` | `Tick` | `Runtime` | 实线 `-->` | 无标签 | 出 | [细表 5](#细表-5) |
| `E03` | `Train` | `Query` | 虚线 `-.->` | `身份、任务与在轨状态` | 出 | [细表 5](#细表-5) |
| `E18` | `Hooks` | `Resolve` | 实线 `-->` | `玩家输入、移动前、轮对移动` | 出 | [细表 3](#细表-3) |
| `E19` | `Hooks` | `Safety` | 实线 `-->` | `实际碰撞` | 出 | [细表 3](#细表-3) |
| `E36` | `Hooks` | `Runtime` | 实线 `-->` | `注册、移动、信号与身份变化` | 出 | [细表 5](#细表-5) |
| `E66` | `Hooks` | `Signal` | 实线 `-->` | `earlyTick 恢复预留` | 出 | [细表 3](#细表-3) |
| `E68` | `Train` | `Resolve` | 虚线 `-.->` | `原生速度和目标速度` | 出 | [细表 3](#细表-3) |
| `E69` | `Resolve` | `Train` | 虚线 `-.->` | `回写速度和目标速度` | 入 | [细表 3](#细表-3) |
| `E70` | `Resolve` | `Hooks` | 虚线 `-.->` | `返回允许位移` | 入 | [细表 3](#细表-3) |

| 类别名 | fill | stroke | color | 应用节点 |
| --- | --- | --- | --- | --- |
| `trainEntity` | `#ffedd5` | `#c2410c` | `#7c2d12` | `Train` |
| `systemNode` | `#dbeafe` | `#2563eb` | `#1e3a8a` | `Hooks`、`Runtime`、`Query`、`Resolve`、`Signal`、`Safety`、`Wheel` |
| `dataNode` | `#dcfce7` | `#15803d` | `#14532d` | 无 |
| 无显式类别 | — | — | — | `Tick` |

### 细表 2

**行程、导航与驾驶系统**。行程、巡航、导航和停站。依赖顶层运行时、索引与上下文。

**实线**表示调用或事件触发，**虚线**表示数据传递，箭头指向接收方。橙色标出 Create 列车实体，蓝色表示系统与运行时入口，绿色表示组件、索引和共享状态。

总图位置为子图 `business` 行程、导航与驾驶系统。

图中保留跨界连线的对端节点及其原始归属。

```mermaid
flowchart TB
    subgraph business["行程、导航与驾驶系统"]
        Life["TemporaryTrains"]
        Journey["CallJourney"]
        Cab["DriverCruise"]
        Nav["NavigationTrips · 正式行程<br/>PreviewScheduler · 菜单预检"]
        Stops["StationStops<br/>巡航停站与轮位核验"]
    end
    subgraph control["Create 列车的运动控制与安全系统"]
        Resolve["MotionResolver<br/>移动前检查与请求裁决"]
        Traffic["RailTraffic"]
        Passing["PassingMove"]
    end
    subgraph components["JourneyComponents 持有的运行时组件"]
        DriveData["DrivingComponents<br/>会话、巡航与停站"]
        NavData["NavigationComponents<br/>Trip 与 CollectionRun"]
    end
    Runtime["TrainRuntime<br/>调度系统、释放旧实例、记录耗时"]
    Index["TrainIndex<br/>UUID、车主、站点、维度、信号候选"]
    Context["TrainTickContext<br/>时间与乘客信息"]
    Dispatch["LifecycleComponents.dispatch<br/>CallDispatch 与生成准备任务"]
    Life -->|推进行程| Journey
    Cab -->|驾驶台巡航| Journey
    Index -.->|候选列车| Life
    Journey -->|提交运动请求| Resolve
    Nav -->|登记路线| Traffic
    Nav -->|停车| Resolve
    Cab -.->|更新巡航| DriveData
    Stops -.->|更新停站| DriveData
    Nav -.->|更新任务| NavData
    Runtime -->|推进临时车行程| Life
    Runtime -->|推进导航与接客后轮转预检| Nav
    Runtime -->|更新巡航与驾驶提示| Cab
    Runtime -->|推进停站| Stops
    Context -.->|时间与乘客候选| Life
    Context -.->|乘客提示候选| Cab
    Nav -->|推进任务中的退让| Passing
    Dispatch -->|通过 CallDispatch 查找已有列车| Life
    NavData -.->|活动任务与接客运行| Nav
    classDef trainEntity fill:#ffedd5,stroke:#c2410c,color:#7c2d12
    classDef systemNode fill:#dbeafe,stroke:#2563eb,color:#1e3a8a
    class Runtime,Life,Journey,Cab,Nav,Stops,Dispatch,Resolve,Traffic,Passing systemNode
    classDef dataNode fill:#dcfce7,stroke:#15803d,color:#14532d
    class Index,Context,DriveData,NavData dataNode
```

| 节点 ID | 名称 | 职责 | 颜色类别 | 关键状态 | 读写方 | 所属子图 |
| --- | --- | --- | --- | --- | --- | --- |
| `Life` | `TemporaryTrains` | 生成、查找和回收临时列车，并推进叫车行程 | `systemNode` | 临时列车标记、叫车站点、乘客和空置回收状态 | `TrainRuntime` 调用 `tick`，读取 `TrainIndex` 与 `TrainTickContext`，更新临时列车数据并调用 `CallJourney`。[TemporaryTrains](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/lifecycle/TemporaryTrains.java) | `business` 行程、导航与驾驶系统 |
| `Journey` | `CallJourney` | 推进叫车行程并计算巡航和进站的运动请求 | `systemNode` | `JourneyState` 中的停车点、方向、站台、行程阶段、阶段起点和等灯计数 | `TemporaryTrains.tick` 调用 `tick`，`DriverCruise.tick` 调用 `driveFromCab`。`CallJourney` 更新行程并向 `MotionResolver` 提交请求。[CallJourney](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/journey/CallJourney.java) · [JourneyState](../../src/main/java/com/xkmxz/skyrail_on_call/train/state/JourneyState.java) | `business` 行程、导航与驾驶系统 |
| `Cab` | `DriverCruise` | 管理 Create 驾驶台会话、巡航挡位和驾驶提示 | `systemNode` | 驾驶员、驾驶台会话、挡位和巡航方向 | 驾驶钩子和 `CruiseInputPayload` 提供输入，`DriverCruise` 更新 `DrivingComponents` 并调用 `CallJourney.driveFromCab`。[DriverCruise](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/driving/DriverCruise.java) · [CruiseInputPayload](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/network/CruiseInputPayload.java) | `business` 行程、导航与驾驶系统 |
| `Nav` | `NavigationTrips`、`PreviewScheduler` | 推进行程、接客与中断恢复，随后轮转处理菜单预检 | `systemNode` | `Trip`、`CollectionRun`、计划路线、目的地、接客和退让阶段 | [预检调度、缓存与轨道索引](列车ECS架构示意图.md#导航预检与轨道空间索引)。菜单和派车逻辑提交任务，`TrainRuntime` 刻末推进。`NavigationTrips` 更新 `NavigationComponents` 并登记交通路线。[NavigationTrips](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/navigation/NavigationTrips.java) · [NavigationComponents](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/component/NavigationComponents.java) | `business` 行程、导航与驾驶系统 |
| `Stops` | `StationStops` | 处理巡航停站、跳站、发车时机和实际轮位核验 | `systemNode` | 停站时长、跳站和反向设置、即将到达及当前停靠站、发车时间 | 驾驶与设置入口更新配置，`StationStops` 在 `DrivingComponents` 中读写停站状态。显示链接器经 `TrainStatus` 只读核验轮位。[站名与到站流程](列车ECS架构示意图.md#叫车牌站名与翻牌显示器) · [StationStops](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/journey/StationStops.java) · [DrivingComponents](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/component/DrivingComponents.java) | `business` 行程、导航与驾驶系统 |

**内部连线**

| 序号 | 起点 | 终点 | 线型 | 标签 |
| --- | --- | --- | --- | --- |
| `E06` | `Life` | `Journey` | 实线 `-->` | `推进行程` |
| `E07` | `Cab` | `Journey` | 实线 `-->` | `驾驶台巡航` |

**跨界连线**

| 序号 | 起点 | 终点 | 线型 | 标签 | 方向 | 对端细表 |
| --- | --- | --- | --- | --- | --- | --- |
| `E08` | `Index` | `Life` | 虚线 `-.->` | `候选列车` | 入 | [细表 5](#细表-5) |
| `E22` | `Journey` | `Resolve` | 实线 `-->` | `提交运动请求` | 出 | [细表 3](#细表-3) |
| `E23` | `Nav` | `Traffic` | 实线 `-->` | `登记路线` | 出 | [细表 3](#细表-3) |
| `E24` | `Nav` | `Resolve` | 实线 `-->` | `停车` | 出 | [细表 3](#细表-3) |
| `E25` | `Cab` | `DriveData` | 虚线 `-.->` | `更新巡航` | 出 | [细表 4](#细表-4) |
| `E26` | `Stops` | `DriveData` | 虚线 `-.->` | `更新停站` | 出 | [细表 4](#细表-4) |
| `E27` | `Nav` | `NavData` | 虚线 `-.->` | `更新任务` | 出 | [细表 4](#细表-4) |
| `E55` | `Runtime` | `Life` | 实线 `-->` | `推进临时车行程` | 入 | [细表 5](#细表-5) |
| `E56` | `Runtime` | `Nav` | 实线 `-->` | `推进导航与接客后轮转预检` | 入 | [细表 5](#细表-5) |
| `E57` | `Runtime` | `Cab` | 实线 `-->` | `更新巡航与驾驶提示` | 入 | [细表 5](#细表-5) |
| `E58` | `Runtime` | `Stops` | 实线 `-->` | `推进停站` | 入 | [细表 5](#细表-5) |
| `E63` | `Context` | `Life` | 虚线 `-.->` | `时间与乘客候选` | 入 | [细表 5](#细表-5) |
| `E64` | `Context` | `Cab` | 虚线 `-.->` | `乘客提示候选` | 入 | [细表 5](#细表-5) |
| `E76` | `Nav` | `Passing` | 实线 `-->` | `推进任务中的退让` | 出 | [细表 3](#细表-3) |
| `E80` | `Dispatch` | `Life` | 实线 `-->` | `通过 CallDispatch 查找已有列车` | 入 | [细表 5](#细表-5) |
| `E81` | `NavData` | `Nav` | 虚线 `-.->` | `活动任务与接客运行` | 入 | [细表 4](#细表-4) |

| 类别名 | fill | stroke | color | 应用节点 |
| --- | --- | --- | --- | --- |
| `trainEntity` | `#ffedd5` | `#c2410c` | `#7c2d12` | 无 |
| `systemNode` | `#dbeafe` | `#2563eb` | `#1e3a8a` | `Runtime`、`Life`、`Journey`、`Cab`、`Nav`、`Stops`、`Dispatch`、`Resolve`、`Traffic`、`Passing` |
| `dataNode` | `#dcfce7` | `#15803d` | `#14532d` | `Index`、`Context`、`DriveData`、`NavData` |
| 无显式类别 | — | — | — | 无 |

### 细表 3

**Create 列车的运动控制与安全系统**。裁决 Create 列车运动，检查信号、防撞及会车。与原生列车钩子、行程及运行时组件相接。

**实线**表示调用或事件触发，**虚线**表示数据传递，箭头指向接收方。橙色标出 Create 列车实体，蓝色表示系统与运行时入口，绿色表示组件、索引和共享状态。

总图位置为子图 `control` Create 列车的运动控制与安全系统。

图中保留跨界连线的对端节点及其原始归属。

```mermaid
flowchart TB
    subgraph entity["实体与事件入口"]
        Train["Create Train · UUID + 实例<br/>车厢、轨道、导航目标、速度<br/>认领信息、生成标记、JourneyState"]
        Hooks["Create Mixins<br/>注册变更、驾驶、移动、碰撞"]
    end
    subgraph business["行程、导航与驾驶系统"]
        Journey["CallJourney"]
        Nav["NavigationTrips · 正式行程<br/>PreviewScheduler · 菜单预检"]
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
        NavData["NavigationComponents<br/>Trip 与 CollectionRun"]
        RoadData["TrafficComponents<br/>RouteIndex 与让行关系"]
        SignalData["SignalComponents<br/>扫描与预留"]
        BodyData["BodyComponents · TrainBodyGrid<br/>SafetyComponents · 接触与警告"]
        MotionData["MotionComponents<br/>控制权与本刻约束"]
    end
    Runtime["TrainRuntime<br/>调度系统、释放旧实例、记录耗时"]
    Query["TrainIdentity · TrainActivity<br/>TrainProtection"]
    Resolve -->|检查控制权| Auth
    Resolve -->|交通限速| Traffic
    Resolve -->|信号检查| Signal
    Resolve -->|防撞预判| Safety
    Traffic -->|启动退让| Passing
    Passing -->|停车与等待| Resolve
    Limits -.->|限幅依据| Resolve
    Resolve -.->|合并双向约束| Limits
    Traffic -->|经限速入口提交交通约束| Resolve
    Signal -->|经裁决入口提交信号约束| Resolve
    Safety -->|经裁决入口提交防撞与接触约束| Resolve
    Hooks -->|玩家输入、移动前、轮对移动| Resolve
    Hooks -->|实际碰撞| Safety
    Query -.->|保护资格| Safety
    Runtime -->|刻末清理与会车规划| Traffic
    Journey -->|提交运动请求| Resolve
    Nav -->|登记路线| Traffic
    Nav -->|停车| Resolve
    NavData -.->|会车状态| Auth
    Traffic -.->|登记路线与阻塞关系| RoadData
    Signal -.->|更新预留| SignalData
    BodyData -.->|附近车体与已有接触| Safety
    Safety -.->|记录接触与警告| BodyData
    MotionData -.->|本刻控制者| Auth
    MotionData -.->|按实例取约束| Limits
    Runtime -->|清理过期信号预留| SignalsEnd
    SignalsEnd -->|通知信号变化| Runtime
    SignalsEnd -.->|过期扫描与预留| SignalData
    Hooks -->|earlyTick 恢复预留| Signal
    Train -.->|原生速度和目标速度| Resolve
    Resolve -.->|回写速度和目标速度| Train
    Resolve -.->|返回允许位移| Hooks
    Nav -->|推进任务中的退让| Passing
    Passing -.->|退让状态与原目标| NavData
    SignalData -.->|扫描与预留| Signal
    classDef trainEntity fill:#ffedd5,stroke:#c2410c,color:#7c2d12
    class Train trainEntity
    classDef systemNode fill:#dbeafe,stroke:#2563eb,color:#1e3a8a
    class Hooks,Runtime,Query,Journey,Nav,Resolve,Auth,Traffic,Signal,Safety,Passing,SignalsEnd systemNode
    classDef dataNode fill:#dcfce7,stroke:#15803d,color:#14532d
    class Limits,NavData,RoadData,SignalData,BodyData,MotionData dataNode
```

| 节点 ID | 名称 | 职责 | 颜色类别 | 关键状态 | 读写方 | 所属子图 |
| --- | --- | --- | --- | --- | --- | --- |
| `Resolve` | `MotionResolver<br/>移动前检查与请求裁决` | 检查和裁决运动请求，裁剪速度与轮对位移 | `systemNode` | 当前和目标速度、`MotionIntent`、双向约束、请求裁决和轮对结果 | 驾驶和移动钩子、行程及交通等系统调用。`MotionResolver` 读写 `MotionComponents` 并回写列车速度。[MotionResolver](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/motion/MotionResolver.java) · [MotionComponents](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/component/MotionComponents.java) | `control` Create 列车的运动控制与安全系统 |
| `Auth` | `MotionAuthority<br/>当前控制者与自动来源` | 按当前控制者和自动来源检查请求优先级 | `systemNode` | 当前控制来源 `owner`、最近被拒绝来源 `rejected` 和阻止来源 `blocker` | `MotionResolver` 查询和申请控制权，自动来源由当前导航和退让状态决定。[MotionAuthority](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/motion/MotionAuthority.java) · [MotionResolver](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/motion/MotionResolver.java) | `control` Create 列车的运动控制与安全系统 |
| `Traffic` | `RailTraffic` | 交通限速与会车 | `systemNode` | 路线与阻塞关系 | `Resolve` 调用，向 `Limits` 和 `RoadData` 写入数据 | `control` Create 列车的运动控制与安全系统 |
| `Signal` | `SignalControl` | 信号检查 | `systemNode` | 红灯、安全距离与预留 | `Resolve` 调用，向 `Limits` 和 `SignalData` 写入数据 | `control` Create 列车的运动控制与安全系统 |
| `Safety` | `TrainSafety` | 防撞预判和碰撞拦截 | `systemNode` | 车距、接触与警告 | 读取 `BodyData`，写入 `Limits` 和 `BodyData` | `control` Create 列车的运动控制与安全系统 |
| `Passing` | `PassingMove` | 搜索侧线并执行倒车退让、等待通过和恢复原路线 | `systemNode` | 对向列车实例、原目的地、是否已停稳和下次检查时间 | `RailTraffic` 启动退让，退让状态绑定到 `Trip`，`NavigationTrips` 推进任务，`MotionResolver` 执行停车约束。[PassingMove](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/traffic/PassingMove.java) · [RailTraffic](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/traffic/RailTraffic.java) · [NavigationTrips](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/navigation/NavigationTrips.java) | `control` Create 列车的运动控制与安全系统 |
| `Limits` | `MotionConstraints<br/>双向速度与位移上限` | 记录正反方向的最严速度与位移约束，并汇总运动诊断 | `dataNode` | 双向速度与位移上限、约束来源、停车原因、接触标记、请求与裁决结果 | 交通、信号和防撞经 `MotionResolver` 写入约束。裁决与轮对逻辑读取，`MotionComponents` 刻末保存诊断并清理。[MotionConstraints](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/motion/MotionConstraints.java) · [MotionResolver](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/motion/MotionResolver.java) · [MotionComponents](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/component/MotionComponents.java) | `control` Create 列车的运动控制与安全系统 |
| `SignalsEnd` | `SignalComponents.finishTick` | 清理信号扫描与过期预留 | `systemNode` | 扫描缓存、预留及其有效性 | `TrainRuntime` 刻末调用，并通知信号变化。[SignalComponents](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/component/SignalComponents.java) | `control` Create 列车的运动控制与安全系统 |

**内部连线**

| 序号 | 起点 | 终点 | 线型 | 标签 |
| --- | --- | --- | --- | --- |
| `E11` | `Resolve` | `Auth` | 实线 `-->` | `检查控制权` |
| `E12` | `Resolve` | `Traffic` | 实线 `-->` | `交通限速` |
| `E13` | `Resolve` | `Signal` | 实线 `-->` | `信号检查` |
| `E14` | `Resolve` | `Safety` | 实线 `-->` | `防撞预判` |
| `E15` | `Traffic` | `Passing` | 实线 `-->` | `启动退让` |
| `E16` | `Passing` | `Resolve` | 实线 `-->` | `停车与等待` |
| `E17` | `Limits` | `Resolve` | 虚线 `-.->` | `限幅依据` |
| `E71` | `Resolve` | `Limits` | 虚线 `-.->` | `合并双向约束` |
| `E72` | `Traffic` | `Resolve` | 实线 `-->` | `经限速入口提交交通约束` |
| `E73` | `Signal` | `Resolve` | 实线 `-->` | `经裁决入口提交信号约束` |
| `E74` | `Safety` | `Resolve` | 实线 `-->` | `经裁决入口提交防撞与接触约束` |

**跨界连线**

| 序号 | 起点 | 终点 | 线型 | 标签 | 方向 | 对端细表 |
| --- | --- | --- | --- | --- | --- | --- |
| `E18` | `Hooks` | `Resolve` | 实线 `-->` | `玩家输入、移动前、轮对移动` | 入 | [细表 1](#细表-1) |
| `E19` | `Hooks` | `Safety` | 实线 `-->` | `实际碰撞` | 入 | [细表 1](#细表-1) |
| `E20` | `Query` | `Safety` | 虚线 `-.->` | `保护资格` | 入 | [细表 5](#细表-5) |
| `E21` | `Runtime` | `Traffic` | 实线 `-->` | `刻末清理与会车规划` | 入 | [细表 5](#细表-5) |
| `E22` | `Journey` | `Resolve` | 实线 `-->` | `提交运动请求` | 入 | [细表 2](#细表-2) |
| `E23` | `Nav` | `Traffic` | 实线 `-->` | `登记路线` | 入 | [细表 2](#细表-2) |
| `E24` | `Nav` | `Resolve` | 实线 `-->` | `停车` | 入 | [细表 2](#细表-2) |
| `E28` | `NavData` | `Auth` | 虚线 `-.->` | `会车状态` | 入 | [细表 4](#细表-4) |
| `E29` | `Traffic` | `RoadData` | 虚线 `-.->` | `登记路线与阻塞关系` | 出 | [细表 4](#细表-4) |
| `E30` | `Signal` | `SignalData` | 虚线 `-.->` | `更新预留` | 出 | [细表 4](#细表-4) |
| `E31` | `BodyData` | `Safety` | 虚线 `-.->` | `附近车体与已有接触` | 入 | [细表 4](#细表-4) |
| `E32` | `Safety` | `BodyData` | 虚线 `-.->` | `记录接触与警告` | 出 | [细表 4](#细表-4) |
| `E33` | `MotionData` | `Auth` | 虚线 `-.->` | `本刻控制者` | 入 | [细表 4](#细表-4) |
| `E34` | `MotionData` | `Limits` | 虚线 `-.->` | `按实例取约束` | 入 | [细表 4](#细表-4) |
| `E59` | `Runtime` | `SignalsEnd` | 实线 `-->` | `清理过期信号预留` | 入 | [细表 5](#细表-5) |
| `E60` | `SignalsEnd` | `Runtime` | 实线 `-->` | `通知信号变化` | 出 | [细表 5](#细表-5) |
| `E61` | `SignalsEnd` | `SignalData` | 虚线 `-.->` | `过期扫描与预留` | 出 | [细表 4](#细表-4) |
| `E66` | `Hooks` | `Signal` | 实线 `-->` | `earlyTick 恢复预留` | 入 | [细表 1](#细表-1) |
| `E68` | `Train` | `Resolve` | 虚线 `-.->` | `原生速度和目标速度` | 入 | [细表 1](#细表-1) |
| `E69` | `Resolve` | `Train` | 虚线 `-.->` | `回写速度和目标速度` | 出 | [细表 1](#细表-1) |
| `E70` | `Resolve` | `Hooks` | 虚线 `-.->` | `返回允许位移` | 出 | [细表 1](#细表-1) |
| `E76` | `Nav` | `Passing` | 实线 `-->` | `推进任务中的退让` | 入 | [细表 2](#细表-2) |
| `E77` | `Passing` | `NavData` | 虚线 `-.->` | `退让状态与原目标` | 出 | [细表 4](#细表-4) |
| `E82` | `SignalData` | `Signal` | 虚线 `-.->` | `扫描与预留` | 入 | [细表 4](#细表-4) |

| 类别名 | fill | stroke | color | 应用节点 |
| --- | --- | --- | --- | --- |
| `trainEntity` | `#ffedd5` | `#c2410c` | `#7c2d12` | `Train` |
| `systemNode` | `#dbeafe` | `#2563eb` | `#1e3a8a` | `Hooks`、`Runtime`、`Query`、`Journey`、`Nav`、`Resolve`、`Auth`、`Traffic`、`Signal`、`Safety`、`Passing`、`SignalsEnd` |
| `dataNode` | `#dcfce7` | `#15803d` | `#14532d` | `Limits`、`NavData`、`RoadData`、`SignalData`、`BodyData`、`MotionData` |
| 无显式类别 | — | — | — | 无 |

### 细表 4

**JourneyComponents 持有的运行时组件**。保存运行时组件。原图用子图表达组件归属。

**实线**表示调用或事件触发，**虚线**表示数据传递，箭头指向接收方。橙色标出 Create 列车实体，蓝色表示系统与运行时入口，绿色表示组件、索引和共享状态。

总图位置为子图 `components` JourneyComponents 持有的运行时组件。

图中保留跨界连线的对端节点及其原始归属。

```mermaid
flowchart TB
    subgraph business["行程、导航与驾驶系统"]
        Cab["DriverCruise"]
        Nav["NavigationTrips · 正式行程<br/>PreviewScheduler · 菜单预检"]
        Stops["StationStops<br/>巡航停站与轮位核验"]
    end
    subgraph control["Create 列车的运动控制与安全系统"]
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
    Physics["PhysicsDriving"]
    Changes["TrainChanges<br/>注册、移动及业务变更"]
    Events["ComponentLifecycle<br/>开始、刻末、释放、退出与停服"]
    MotionData -.->|刻末约束和裁决结果| MotionReport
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
    Changes -->|更新车体索引与保护资格| BodyData
    Changes -->|注册实例变化使任务快照失效| NavData
    Events -->|标记车体待复核及清理实例| BodyData
    Events -->|刻末保存报告并清空约束| MotionData
    Events -->|清理旧实例的驾驶会话与巡航| DriveData
    Events -->|撤销旧实例预留或停服清理| SignalData
    Events -->|清理旧实例路线及让行| RoadData
    Events -->|清理旧实例任务关联| NavData
    SignalsEnd -.->|过期扫描与预留| SignalData
    Passing -.->|退让状态与原目标| NavData
    NavData -.->|活动任务与接客运行| Nav
    SignalData -.->|扫描与预留| Signal
    classDef trainEntity fill:#ffedd5,stroke:#c2410c,color:#7c2d12
    classDef systemNode fill:#dbeafe,stroke:#2563eb,color:#1e3a8a
    class Cab,Nav,Stops,Physics,Auth,Traffic,Signal,Safety,Passing,Changes,Events,SignalsEnd systemNode
    classDef dataNode fill:#dcfce7,stroke:#15803d,color:#14532d
    class Limits,DriveData,NavData,RoadData,SignalData,BodyData,MotionData,PhysData,MotionReport dataNode
```

| 节点 ID | 名称 | 职责 | 颜色类别 | 关键状态 | 读写方 | 所属子图 |
| --- | --- | --- | --- | --- | --- | --- |
| `DriveData` | `DrivingComponents<br/>会话、巡航与停站` | 保存驾驶状态 | `dataNode` | 会话、巡航与停站 | `Cab`、`Stops` 更新 | `components` JourneyComponents 持有的运行时组件 |
| `NavData` | `NavigationComponents<br/>Trip 与 CollectionRun` | 保存导航状态 | `dataNode` | Trip 与 CollectionRun | `Nav` 更新，`Auth` 读取会车状态 | `components` JourneyComponents 持有的运行时组件 |
| `RoadData` | `TrafficComponents<br/>RouteIndex 与让行关系` | 保存路线和让行状态 | `dataNode` | RouteIndex 与让行关系 | `Traffic` 更新 | `components` JourneyComponents 持有的运行时组件 |
| `SignalData` | `SignalComponents<br/>扫描与预留` | 保存信号状态 | `dataNode` | 扫描与预留 | `Signal` 更新 | `components` JourneyComponents 持有的运行时组件 |
| `BodyData` | `BodyComponents · TrainBodyGrid<br/>SafetyComponents · 接触与警告` | 保存车体和防撞状态 | `dataNode` | TrainBodyGrid、接触与警告 | `Safety` 读取和更新 | `components` JourneyComponents 持有的运行时组件 |
| `MotionData` | `MotionComponents<br/>控制权与本刻约束` | 保存运动状态 | `dataNode` | 控制权与本刻约束 | `Auth`、`Limits` 读取 | `components` JourneyComponents 持有的运行时组件 |
| `PhysData` | `PhysicsDrivingComponents<br/>物理驾驶会话` | 保存物理驾驶状态 | `dataNode` | 物理驾驶会话 | `Physics` 更新 | `components` JourneyComponents 持有的运行时组件 |
| `MotionReport` | `上一完整刻运动报告<br/>MotionConstraints.Report` | 保留上一完整刻诊断供命令读取 | `dataNode` | `MotionConstraints.Report`，按列车实例存取 | `MotionComponents.finishTick` 保存，`MotionCommand` 查询。[MotionComponents](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/component/MotionComponents.java) · [MotionCommand](../../src/main/java/com/xkmxz/skyrail_on_call/server/command/MotionCommand.java) | `components` JourneyComponents 持有的运行时组件 |

**内部连线**

| 序号 | 起点 | 终点 | 线型 | 标签 |
| --- | --- | --- | --- | --- |
| `E75` | `MotionData` | `MotionReport` | 虚线 `-.->` | `刻末约束和裁决结果` |

**跨界连线**

| 序号 | 起点 | 终点 | 线型 | 标签 | 方向 | 对端细表 |
| --- | --- | --- | --- | --- | --- | --- |
| `E25` | `Cab` | `DriveData` | 虚线 `-.->` | `更新巡航` | 入 | [细表 2](#细表-2) |
| `E26` | `Stops` | `DriveData` | 虚线 `-.->` | `更新停站` | 入 | [细表 2](#细表-2) |
| `E27` | `Nav` | `NavData` | 虚线 `-.->` | `更新任务` | 入 | [细表 2](#细表-2) |
| `E28` | `NavData` | `Auth` | 虚线 `-.->` | `会车状态` | 出 | [细表 3](#细表-3) |
| `E29` | `Traffic` | `RoadData` | 虚线 `-.->` | `登记路线与阻塞关系` | 入 | [细表 3](#细表-3) |
| `E30` | `Signal` | `SignalData` | 虚线 `-.->` | `更新预留` | 入 | [细表 3](#细表-3) |
| `E31` | `BodyData` | `Safety` | 虚线 `-.->` | `附近车体与已有接触` | 出 | [细表 3](#细表-3) |
| `E32` | `Safety` | `BodyData` | 虚线 `-.->` | `记录接触与警告` | 入 | [细表 3](#细表-3) |
| `E33` | `MotionData` | `Auth` | 虚线 `-.->` | `本刻控制者` | 出 | [细表 3](#细表-3) |
| `E34` | `MotionData` | `Limits` | 虚线 `-.->` | `按实例取约束` | 出 | [细表 3](#细表-3) |
| `E35` | `Physics` | `PhysData` | 虚线 `-.->` | `更新会话` | 入 | [细表 5](#细表-5) |
| `E39` | `Changes` | `BodyData` | 实线 `-->` | `更新车体索引与保护资格` | 入 | [细表 5](#细表-5) |
| `E41` | `Changes` | `NavData` | 实线 `-->` | `注册实例变化使任务快照失效` | 入 | [细表 5](#细表-5) |
| `E44` | `Events` | `BodyData` | 实线 `-->` | `标记车体待复核及清理实例` | 入 | [细表 5](#细表-5) |
| `E45` | `Events` | `MotionData` | 实线 `-->` | `刻末保存报告并清空约束` | 入 | [细表 5](#细表-5) |
| `E49` | `Events` | `DriveData` | 实线 `-->` | `清理旧实例的驾驶会话与巡航` | 入 | [细表 5](#细表-5) |
| `E50` | `Events` | `SignalData` | 实线 `-->` | `撤销旧实例预留或停服清理` | 入 | [细表 5](#细表-5) |
| `E51` | `Events` | `RoadData` | 实线 `-->` | `清理旧实例路线及让行` | 入 | [细表 5](#细表-5) |
| `E52` | `Events` | `NavData` | 实线 `-->` | `清理旧实例任务关联` | 入 | [细表 5](#细表-5) |
| `E61` | `SignalsEnd` | `SignalData` | 虚线 `-.->` | `过期扫描与预留` | 入 | [细表 3](#细表-3) |
| `E77` | `Passing` | `NavData` | 虚线 `-.->` | `退让状态与原目标` | 入 | [细表 3](#细表-3) |
| `E81` | `NavData` | `Nav` | 虚线 `-.->` | `活动任务与接客运行` | 出 | [细表 2](#细表-2) |
| `E82` | `SignalData` | `Signal` | 虚线 `-.->` | `扫描与预留` | 出 | [细表 3](#细表-3) |

| 类别名 | fill | stroke | color | 应用节点 |
| --- | --- | --- | --- | --- |
| `trainEntity` | `#ffedd5` | `#c2410c` | `#7c2d12` | 无 |
| `systemNode` | `#dbeafe` | `#2563eb` | `#1e3a8a` | `Cab`、`Nav`、`Stops`、`Physics`、`Auth`、`Traffic`、`Signal`、`Safety`、`Passing`、`Changes`、`Events`、`SignalsEnd` |
| `dataNode` | `#dcfce7` | `#15803d` | `#14532d` | `Limits`、`DriveData`、`NavData`、`RoadData`、`SignalData`、`BodyData`、`MotionData`、`PhysData`、`MotionReport` |
| 无显式类别 | — | — | — | 无 |

### 细表 5

**图顶层**。调度与查询入口、共享数据、派车以及可选物理驾驶。外部转向架来自 Simurail。

**实线**表示调用或事件触发，**虚线**表示数据传递，箭头指向接收方。橙色标出 Create 列车实体，蓝色表示系统与运行时入口，绿色表示组件、索引和共享状态。

总图位置为图顶层。

图中保留跨界连线的对端节点及其原始归属。

```mermaid
flowchart TB
    subgraph entity["实体与事件入口"]
        Tick["NeoForge 服务端事件<br/>启动、Pre、Post、停止"]
        Train["Create Train · UUID + 实例<br/>车厢、轨道、导航目标、速度<br/>认领信息、生成标记、JourneyState"]
        Hooks["Create Mixins<br/>注册变更、驾驶、移动、碰撞"]
    end
    subgraph business["行程、导航与驾驶系统"]
        Life["TemporaryTrains"]
        Cab["DriverCruise"]
        Nav["NavigationTrips · 正式行程<br/>PreviewScheduler · 菜单预检"]
        Stops["StationStops<br/>巡航停站与轮位核验"]
    end
    subgraph control["Create 列车的运动控制与安全系统"]
        Traffic["RailTraffic"]
        Safety["TrainSafety"]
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
    Runtime -->|刷新与复核| Index
    Runtime -.->|本刻共享数据| Context
    Runtime -->|派车与生成准备| Dispatch
    Runtime -->|可选回调| Physics
    Runtime -->|转交注册、移动与业务变更| Changes
    Changes -->|注册、位置与信号通知| Index
    Changes -->|交付可同步变更| Sync
    Runtime -->|Pre、释放、FINISH、退出与停服| Events
    Index -.->|离开注册表的旧实例| Events
    Events -->|刻末刷新及释放或停服清理| Sync
    Events -->|刻末或停服清空| Context
    Events -->|释放列车资源或停服关闭| Dispatch
    Events -->|玩家退出与停服回调| Physics
    Runtime -->|Post 处理轨道连接| Tracks
    Runtime -.->|阶段耗时与刻末采样| Timings
    Context -.->|当前游戏刻时间| Dispatch
    Physics -->|调用 apply 或清理覆盖| PhysSession
    PhysSession -.->|动力、制动、转向与转速覆盖| Bogey
    Tick --> Runtime
    Train -.->|身份、任务与在轨状态| Query
    Index -.->|候选列车| Life
    Query -.->|保护资格| Safety
    Runtime -->|刻末清理与会车规划| Traffic
    Physics -.->|更新会话| PhysData
    Hooks -->|注册、移动、信号与身份变化| Runtime
    Changes -->|更新车体索引与保护资格| BodyData
    Changes -->|注册实例变化使任务快照失效| NavData
    Events -->|标记车体待复核及清理实例| BodyData
    Events -->|刻末保存报告并清空约束| MotionData
    Events -->|清理旧实例的驾驶会话与巡航| DriveData
    Events -->|撤销旧实例预留或停服清理| SignalData
    Events -->|清理旧实例路线及让行| RoadData
    Events -->|清理旧实例任务关联| NavData
    Runtime -->|推进临时车行程| Life
    Runtime -->|推进导航与接客后轮转预检| Nav
    Runtime -->|更新巡航与驾驶提示| Cab
    Runtime -->|推进停站| Stops
    Runtime -->|清理过期信号预留| SignalsEnd
    SignalsEnd -->|通知信号变化| Runtime
    Context -.->|时间与乘客候选| Life
    Context -.->|乘客提示候选| Cab
    Dispatch -->|通过 CallDispatch 查找已有列车| Life
    classDef trainEntity fill:#ffedd5,stroke:#c2410c,color:#7c2d12
    class Train trainEntity
    classDef systemNode fill:#dbeafe,stroke:#2563eb,color:#1e3a8a
    class Hooks,Runtime,Query,Life,Cab,Nav,Stops,Dispatch,Physics,Traffic,Safety,Changes,Sync,Events,Tracks,SignalsEnd systemNode
    classDef dataNode fill:#dcfce7,stroke:#15803d,color:#14532d
    class Index,Context,DriveData,NavData,RoadData,SignalData,BodyData,MotionData,PhysData,Timings,PhysSession dataNode
```

| 节点 ID | 名称 | 职责 | 颜色类别 | 关键状态 | 读写方 | 所属子图 |
| --- | --- | --- | --- | --- | --- | --- |
| `Runtime` | `TrainRuntime<br/>调度系统、释放旧实例、记录耗时` | 管理服务端运行时，按阶段调度系统和生命周期回调 | `systemNode` | 当前 `TrainPhase`、索引、组件、上下文、耗时、连接会话和同步队列 | 模组入口注册 NeoForge 回调。`TrainRuntime` 推进各阶段，调用 `ComponentLifecycle` 释放实例和清理刻末状态。[Skyrail_on_call](../../src/main/java/com/xkmxz/skyrail_on_call/Skyrail_on_call.java) · [TrainRuntime](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainRuntime.java) · [ComponentLifecycle](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/ComponentLifecycle.java) | 图顶层 |
| `Query` | `TrainIdentity · TrainActivity<br/>TrainProtection` | 按需查询列车归属、驾驶活动和防撞资格 | `systemNode` | 认领人、生成标记、列车有效性和在轨状态、驾驶员、巡航、导航及进站状态 | 读取列车存档字段和运行时任务。`TrainProtection` 调用身份和活动查询，供防撞逻辑读取。[TrainIdentity](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainIdentity.java) · [TrainActivity](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainActivity.java) · [TrainProtection](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/safety/TrainProtection.java) · [TrainSafety](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/safety/TrainSafety.java) | 图顶层 |
| `Index` | `TrainIndex<br/>UUID、车主、站点、维度、信号候选` | 维护列车注册快照、分类查询索引和待释放实例 | `dataNode` | UUID 到实例的映射、认领人与站点维度分桶、登记顺序、退休实例和复核计数 | `TrainChanges` 写入注册、移动和信号变化，`TrainRuntime` 刷新并释放旧实例，临时车和导航等逻辑读取候选。[TrainIndex](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainIndex.java) · [TrainChanges](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainChanges.java) · [TrainRuntime](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainRuntime.java) | 图顶层 |
| `Context` | `TrainTickContext<br/>时间与乘客信息` | 在服务端 Post 阶段共享时间并按需采样乘客 | `dataNode` | 服务端刻数、主世界游戏时间、列车实例到乘客的映射和乘客候选 | `TrainRuntime` 更新并清空，玩家上下车使采样失效，`TemporaryTrains` 与 `DriverCruise` 读取。[TrainTickContext](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainTickContext.java) · [TrainRuntime](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainRuntime.java) · [TemporaryTrains](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/lifecycle/TemporaryTrains.java) · [DriverCruise](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/driving/DriverCruise.java) | 图顶层 |
| `Dispatch` | `LifecycleComponents.dispatch<br/>CallDispatch 与生成准备任务` | 释放已完成派车的占用，推进入队请求和生成准备 | `systemNode` | `CallDispatch` 派车状态、`TrainPreparation` 准备任务及区块资源 | `TrainRuntime` 在 `LIFECYCLE` 阶段调用，`LifecycleComponents` 调用两者的更新及清理方法。[LifecycleComponents](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/lifecycle/LifecycleComponents.java) · [CallDispatch](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/lifecycle/CallDispatch.java) · [TrainPreparation](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/lifecycle/TrainPreparation.java) | 图顶层 |
| `Physics` | `PhysicsDriving` | 管理 Simurail 物理驾驶、巡航、输入超时和退出制动 | `systemNode` | `PhysicsSession` 的按键、挡位、最后输入时间、停站设置及待制动会话 | `PhysicsDrivePayload` 提供输入，`TrainRuntime` 执行刻末回调，`PhysicsDriving` 更新会话并向 `PhysicsSession` 提交动力控制。[PhysicsDriving](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/physics/PhysicsDriving.java) · [PhysicsSession](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/physics/PhysicsSession.java) · [PhysicsDrivePayload](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/network/PhysicsDrivePayload.java) | 图顶层 |
| `Bogey` | `Simurail 转向架` | 为物理载具提供轴端轨道状态并执行驱动、制动和转向控制 | 无显式类别 | 在轨状态、转向架方向、驱动选项和有效转速 | `PhysicsDriving` 读取转向架状态，`PhysicsSession` 设置和清理控制覆盖，`PhysicsBogeyAxleMixin` 应用物理驱动覆盖。[PhysicsDriving](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/physics/PhysicsDriving.java) · [PhysicsSession](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/physics/PhysicsSession.java) · [PhysicsBogeyAxleMixin](../../src/main/java/com/xkmxz/skyrail_on_call/mixin/simurail/PhysicsBogeyAxleMixin.java) | 图顶层 |
| `Changes` | `TrainChanges<br/>注册、移动及业务变更` | 统一处理列车变更 | `systemNode` | 列车实例、变更分类、旧所有者 | `TrainRuntime` 转交；更新索引、车体状态和同步队列。[TrainChanges](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainChanges.java) | 图顶层 |
| `Sync` | `TrainSyncQueue<br/>菜单失效与广播入口` | 按变更分类安排同步 | `systemNode` | 选中列车、列表失效和共享排序缓存 | `TrainChanges` 写入，刻末通知菜单；整车变化转交调度器。[TrainSyncQueue](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/network/TrainSyncQueue.java) | 图顶层 |
| `Events` | `ComponentLifecycle<br/>开始、刻末、释放、退出与停服` | 执行组件生命周期回调 | `systemNode` | 按阶段及事件登记的回调 | `TrainRuntime` 调用；组件和网络队列在构造阶段注册。[ComponentLifecycle](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/ComponentLifecycle.java) | 图顶层 |
| `Tracks` | `TrackConnections<br/>轨道连接复核` | 处理轨道连接检查队列 | `systemNode` | 待检查的轨道连接 | `TrainRuntime` 在 Post 调用；队列由 `LifecycleComponents` 持有。[TrackConnections](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/lifecycle/TrackConnections.java) | 图顶层 |
| `Timings` | `TrainTimings · PerformanceHistory` | 记录阶段耗时并提交历史采样 | `dataNode` | 当刻阶段耗时、滚动统计和历史 | 运行时与移动钩子记录；性能命令和监测载荷读取。[TrainTimings](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainTimings.java) · [PerformanceHistory](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/PerformanceHistory.java) | 图顶层 |
| `PhysSession` | `PhysicsSession<br/>动力、制动、转向与转速控制` | 向 Simurail 转向架应用驾驶覆盖 | `dataNode` | 按键、挡位、转向架及退出制动时间 | `PhysicsDriving` 调用；会话设置与清理转向架覆盖。[PhysicsSession](../../src/main/java/com/xkmxz/skyrail_on_call/server/train/physics/PhysicsSession.java) | 图顶层 |

**内部连线**

| 序号 | 起点 | 终点 | 线型 | 标签 |
| --- | --- | --- | --- | --- |
| `E04` | `Runtime` | `Index` | 实线 `-->` | `刷新与复核` |
| `E05` | `Runtime` | `Context` | 虚线 `-.->` | `本刻共享数据` |
| `E09` | `Runtime` | `Dispatch` | 实线 `-->` | `派车与生成准备` |
| `E10` | `Runtime` | `Physics` | 实线 `-->` | `可选回调` |
| `E37` | `Runtime` | `Changes` | 实线 `-->` | `转交注册、移动与业务变更` |
| `E38` | `Changes` | `Index` | 实线 `-->` | `注册、位置与信号通知` |
| `E40` | `Changes` | `Sync` | 实线 `-->` | `交付可同步变更` |
| `E42` | `Runtime` | `Events` | 实线 `-->` | `Pre、释放、FINISH、退出与停服` |
| `E43` | `Index` | `Events` | 虚线 `-.->` | `离开注册表的旧实例` |
| `E46` | `Events` | `Sync` | 实线 `-->` | `刻末刷新及释放或停服清理` |
| `E47` | `Events` | `Context` | 实线 `-->` | `刻末或停服清空` |
| `E48` | `Events` | `Dispatch` | 实线 `-->` | `释放列车资源或停服关闭` |
| `E53` | `Events` | `Physics` | 实线 `-->` | `玩家退出与停服回调` |
| `E54` | `Runtime` | `Tracks` | 实线 `-->` | `Post 处理轨道连接` |
| `E62` | `Runtime` | `Timings` | 虚线 `-.->` | `阶段耗时与刻末采样` |
| `E65` | `Context` | `Dispatch` | 虚线 `-.->` | `当前游戏刻时间` |
| `E78` | `Physics` | `PhysSession` | 实线 `-->` | `调用 apply 或清理覆盖` |
| `E79` | `PhysSession` | `Bogey` | 虚线 `-.->` | `动力、制动、转向与转速覆盖` |

**跨界连线**

| 序号 | 起点 | 终点 | 线型 | 标签 | 方向 | 对端细表 |
| --- | --- | --- | --- | --- | --- | --- |
| `E02` | `Tick` | `Runtime` | 实线 `-->` | 无标签 | 入 | [细表 1](#细表-1) |
| `E03` | `Train` | `Query` | 虚线 `-.->` | `身份、任务与在轨状态` | 入 | [细表 1](#细表-1) |
| `E08` | `Index` | `Life` | 虚线 `-.->` | `候选列车` | 出 | [细表 2](#细表-2) |
| `E20` | `Query` | `Safety` | 虚线 `-.->` | `保护资格` | 出 | [细表 3](#细表-3) |
| `E21` | `Runtime` | `Traffic` | 实线 `-->` | `刻末清理与会车规划` | 出 | [细表 3](#细表-3) |
| `E35` | `Physics` | `PhysData` | 虚线 `-.->` | `更新会话` | 出 | [细表 4](#细表-4) |
| `E36` | `Hooks` | `Runtime` | 实线 `-->` | `注册、移动、信号与身份变化` | 入 | [细表 1](#细表-1) |
| `E39` | `Changes` | `BodyData` | 实线 `-->` | `更新车体索引与保护资格` | 出 | [细表 4](#细表-4) |
| `E41` | `Changes` | `NavData` | 实线 `-->` | `注册实例变化使任务快照失效` | 出 | [细表 4](#细表-4) |
| `E44` | `Events` | `BodyData` | 实线 `-->` | `标记车体待复核及清理实例` | 出 | [细表 4](#细表-4) |
| `E45` | `Events` | `MotionData` | 实线 `-->` | `刻末保存报告并清空约束` | 出 | [细表 4](#细表-4) |
| `E49` | `Events` | `DriveData` | 实线 `-->` | `清理旧实例的驾驶会话与巡航` | 出 | [细表 4](#细表-4) |
| `E50` | `Events` | `SignalData` | 实线 `-->` | `撤销旧实例预留或停服清理` | 出 | [细表 4](#细表-4) |
| `E51` | `Events` | `RoadData` | 实线 `-->` | `清理旧实例路线及让行` | 出 | [细表 4](#细表-4) |
| `E52` | `Events` | `NavData` | 实线 `-->` | `清理旧实例任务关联` | 出 | [细表 4](#细表-4) |
| `E55` | `Runtime` | `Life` | 实线 `-->` | `推进临时车行程` | 出 | [细表 2](#细表-2) |
| `E56` | `Runtime` | `Nav` | 实线 `-->` | `推进导航与接客后轮转预检` | 出 | [细表 2](#细表-2) |
| `E57` | `Runtime` | `Cab` | 实线 `-->` | `更新巡航与驾驶提示` | 出 | [细表 2](#细表-2) |
| `E58` | `Runtime` | `Stops` | 实线 `-->` | `推进停站` | 出 | [细表 2](#细表-2) |
| `E59` | `Runtime` | `SignalsEnd` | 实线 `-->` | `清理过期信号预留` | 出 | [细表 3](#细表-3) |
| `E60` | `SignalsEnd` | `Runtime` | 实线 `-->` | `通知信号变化` | 入 | [细表 3](#细表-3) |
| `E63` | `Context` | `Life` | 虚线 `-.->` | `时间与乘客候选` | 出 | [细表 2](#细表-2) |
| `E64` | `Context` | `Cab` | 虚线 `-.->` | `乘客提示候选` | 出 | [细表 2](#细表-2) |
| `E80` | `Dispatch` | `Life` | 实线 `-->` | `通过 CallDispatch 查找已有列车` | 出 | [细表 2](#细表-2) |

| 类别名 | fill | stroke | color | 应用节点 |
| --- | --- | --- | --- | --- |
| `trainEntity` | `#ffedd5` | `#c2410c` | `#7c2d12` | `Train` |
| `systemNode` | `#dbeafe` | `#2563eb` | `#1e3a8a` | `Hooks`、`Runtime`、`Query`、`Life`、`Cab`、`Nav`、`Stops`、`Dispatch`、`Physics`、`Traffic`、`Safety`、`Changes`、`Sync`、`Events`、`Tracks`、`SignalsEnd` |
| `dataNode` | `#dcfce7` | `#15803d` | `#14532d` | `Index`、`Context`、`DriveData`、`NavData`、`RoadData`、`SignalData`、`BodyData`、`MotionData`、`PhysData`、`Timings`、`PhysSession` |
| 无显式类别 | — | — | — | `Tick`、`Bogey` |

## 交叉索引

| 总图节点 | 所属子图 | 简表 | 细表 |
| --- | --- | --- | --- |
| `Tick` | `entity` 实体与事件入口 | [实线表](#实线表) | [细表 1](#细表-1)、[细表 5](#细表-5) |
| `Train` | `entity` 实体与事件入口 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 1](#细表-1)、[细表 3](#细表-3)、[细表 5](#细表-5) |
| `Hooks` | `entity` 实体与事件入口 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 1](#细表-1)、[细表 3](#细表-3)、[细表 5](#细表-5) |
| `Runtime` | 图顶层 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 1](#细表-1)、[细表 2](#细表-2)、[细表 3](#细表-3)、[细表 5](#细表-5) |
| `Query` | 图顶层 | [虚线表](#虚线表) | [细表 1](#细表-1)、[细表 3](#细表-3)、[细表 5](#细表-5) |
| `Index` | 图顶层 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 2](#细表-2)、[细表 5](#细表-5) |
| `Context` | 图顶层 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 2](#细表-2)、[细表 5](#细表-5) |
| `Life` | `business` 行程、导航与驾驶系统 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 2](#细表-2)、[细表 5](#细表-5) |
| `Journey` | `business` 行程、导航与驾驶系统 | [实线表](#实线表) | [细表 2](#细表-2)、[细表 3](#细表-3) |
| `Cab` | `business` 行程、导航与驾驶系统 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 2](#细表-2)、[细表 4](#细表-4)、[细表 5](#细表-5) |
| `Nav` | `business` 行程、导航与驾驶系统 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 2](#细表-2)、[细表 3](#细表-3)、[细表 4](#细表-4)、[细表 5](#细表-5) |
| `Stops` | `business` 行程、导航与驾驶系统 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 2](#细表-2)、[细表 4](#细表-4)、[细表 5](#细表-5) |
| `Dispatch` | 图顶层 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 2](#细表-2)、[细表 5](#细表-5) |
| `Physics` | 图顶层 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 4](#细表-4)、[细表 5](#细表-5) |
| `Bogey` | 图顶层 | [虚线表](#虚线表) | [细表 5](#细表-5) |
| `Resolve` | `control` Create 列车的运动控制与安全系统 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 1](#细表-1)、[细表 2](#细表-2)、[细表 3](#细表-3) |
| `Auth` | `control` Create 列车的运动控制与安全系统 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4) |
| `Traffic` | `control` Create 列车的运动控制与安全系统 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 2](#细表-2)、[细表 3](#细表-3)、[细表 4](#细表-4)、[细表 5](#细表-5) |
| `Signal` | `control` Create 列车的运动控制与安全系统 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 1](#细表-1)、[细表 3](#细表-3)、[细表 4](#细表-4) |
| `Safety` | `control` Create 列车的运动控制与安全系统 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 1](#细表-1)、[细表 3](#细表-3)、[细表 4](#细表-4)、[细表 5](#细表-5) |
| `Passing` | `control` Create 列车的运动控制与安全系统 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 2](#细表-2)、[细表 3](#细表-3)、[细表 4](#细表-4) |
| `Limits` | `control` Create 列车的运动控制与安全系统 | [虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4) |
| `DriveData` | `components` JourneyComponents 持有的运行时组件 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 2](#细表-2)、[细表 4](#细表-4)、[细表 5](#细表-5) |
| `NavData` | `components` JourneyComponents 持有的运行时组件 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 2](#细表-2)、[细表 3](#细表-3)、[细表 4](#细表-4)、[细表 5](#细表-5) |
| `RoadData` | `components` JourneyComponents 持有的运行时组件 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4)、[细表 5](#细表-5) |
| `SignalData` | `components` JourneyComponents 持有的运行时组件 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4)、[细表 5](#细表-5) |
| `BodyData` | `components` JourneyComponents 持有的运行时组件 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4)、[细表 5](#细表-5) |
| `MotionData` | `components` JourneyComponents 持有的运行时组件 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4)、[细表 5](#细表-5) |
| `PhysData` | `components` JourneyComponents 持有的运行时组件 | [虚线表](#虚线表) | [细表 4](#细表-4)、[细表 5](#细表-5) |
| `Changes` | 图顶层 | [实线表](#实线表) | [细表 4](#细表-4)、[细表 5](#细表-5) |
| `Sync` | 图顶层 | [实线表](#实线表) | [细表 5](#细表-5) |
| `Events` | 图顶层 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 4](#细表-4)、[细表 5](#细表-5) |
| `Tracks` | 图顶层 | [实线表](#实线表) | [细表 5](#细表-5) |
| `Timings` | 图顶层 | [虚线表](#虚线表) | [细表 5](#细表-5) |
| `PhysSession` | 图顶层 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 5](#细表-5) |
| `Wheel` | `entity` 实体与事件入口 | [实线表](#实线表) | [细表 1](#细表-1) |
| `SignalsEnd` | `control` Create 列车的运动控制与安全系统 | [实线表](#实线表)、[虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4)、[细表 5](#细表-5) |
| `MotionReport` | `components` JourneyComponents 持有的运行时组件 | [虚线表](#虚线表) | [细表 4](#细表-4) |

| 总图连线 | 起点 → 终点 | 简表 | 细表 |
| --- | --- | --- | --- |
| `E01` | `Train` → `Hooks` | [实线表](#实线表) | [细表 1](#细表-1) |
| `E02` | `Tick` → `Runtime` | [实线表](#实线表) | [细表 1](#细表-1)、[细表 5](#细表-5) |
| `E03` | `Train` → `Query` | [虚线表](#虚线表) | [细表 1](#细表-1)、[细表 5](#细表-5) |
| `E04` | `Runtime` → `Index` | [实线表](#实线表) | [细表 5](#细表-5) |
| `E05` | `Runtime` → `Context` | [虚线表](#虚线表) | [细表 5](#细表-5) |
| `E06` | `Life` → `Journey` | [实线表](#实线表) | [细表 2](#细表-2) |
| `E07` | `Cab` → `Journey` | [实线表](#实线表) | [细表 2](#细表-2) |
| `E08` | `Index` → `Life` | [虚线表](#虚线表) | [细表 2](#细表-2)、[细表 5](#细表-5) |
| `E09` | `Runtime` → `Dispatch` | [实线表](#实线表) | [细表 5](#细表-5) |
| `E10` | `Runtime` → `Physics` | [实线表](#实线表) | [细表 5](#细表-5) |
| `E11` | `Resolve` → `Auth` | [实线表](#实线表) | [细表 3](#细表-3) |
| `E12` | `Resolve` → `Traffic` | [实线表](#实线表) | [细表 3](#细表-3) |
| `E13` | `Resolve` → `Signal` | [实线表](#实线表) | [细表 3](#细表-3) |
| `E14` | `Resolve` → `Safety` | [实线表](#实线表) | [细表 3](#细表-3) |
| `E15` | `Traffic` → `Passing` | [实线表](#实线表) | [细表 3](#细表-3) |
| `E16` | `Passing` → `Resolve` | [实线表](#实线表) | [细表 3](#细表-3) |
| `E17` | `Limits` → `Resolve` | [虚线表](#虚线表) | [细表 3](#细表-3) |
| `E18` | `Hooks` → `Resolve` | [实线表](#实线表) | [细表 1](#细表-1)、[细表 3](#细表-3) |
| `E19` | `Hooks` → `Safety` | [实线表](#实线表) | [细表 1](#细表-1)、[细表 3](#细表-3) |
| `E20` | `Query` → `Safety` | [虚线表](#虚线表) | [细表 3](#细表-3)、[细表 5](#细表-5) |
| `E21` | `Runtime` → `Traffic` | [实线表](#实线表) | [细表 3](#细表-3)、[细表 5](#细表-5) |
| `E22` | `Journey` → `Resolve` | [实线表](#实线表) | [细表 2](#细表-2)、[细表 3](#细表-3) |
| `E23` | `Nav` → `Traffic` | [实线表](#实线表) | [细表 2](#细表-2)、[细表 3](#细表-3) |
| `E24` | `Nav` → `Resolve` | [实线表](#实线表) | [细表 2](#细表-2)、[细表 3](#细表-3) |
| `E25` | `Cab` → `DriveData` | [虚线表](#虚线表) | [细表 2](#细表-2)、[细表 4](#细表-4) |
| `E26` | `Stops` → `DriveData` | [虚线表](#虚线表) | [细表 2](#细表-2)、[细表 4](#细表-4) |
| `E27` | `Nav` → `NavData` | [虚线表](#虚线表) | [细表 2](#细表-2)、[细表 4](#细表-4) |
| `E28` | `NavData` → `Auth` | [虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4) |
| `E29` | `Traffic` → `RoadData` | [虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4) |
| `E30` | `Signal` → `SignalData` | [虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4) |
| `E31` | `BodyData` → `Safety` | [虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4) |
| `E32` | `Safety` → `BodyData` | [虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4) |
| `E33` | `MotionData` → `Auth` | [虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4) |
| `E34` | `MotionData` → `Limits` | [虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4) |
| `E35` | `Physics` → `PhysData` | [虚线表](#虚线表) | [细表 4](#细表-4)、[细表 5](#细表-5) |
| `E36` | `Hooks` → `Runtime` | [实线表](#实线表) | [细表 1](#细表-1)、[细表 5](#细表-5) |
| `E37` | `Runtime` → `Changes` | [实线表](#实线表) | [细表 5](#细表-5) |
| `E38` | `Changes` → `Index` | [实线表](#实线表) | [细表 5](#细表-5) |
| `E39` | `Changes` → `BodyData` | [实线表](#实线表) | [细表 4](#细表-4)、[细表 5](#细表-5) |
| `E40` | `Changes` → `Sync` | [实线表](#实线表) | [细表 5](#细表-5) |
| `E41` | `Changes` → `NavData` | [实线表](#实线表) | [细表 4](#细表-4)、[细表 5](#细表-5) |
| `E42` | `Runtime` → `Events` | [实线表](#实线表) | [细表 5](#细表-5) |
| `E43` | `Index` → `Events` | [虚线表](#虚线表) | [细表 5](#细表-5) |
| `E44` | `Events` → `BodyData` | [实线表](#实线表) | [细表 4](#细表-4)、[细表 5](#细表-5) |
| `E45` | `Events` → `MotionData` | [实线表](#实线表) | [细表 4](#细表-4)、[细表 5](#细表-5) |
| `E46` | `Events` → `Sync` | [实线表](#实线表) | [细表 5](#细表-5) |
| `E47` | `Events` → `Context` | [实线表](#实线表) | [细表 5](#细表-5) |
| `E48` | `Events` → `Dispatch` | [实线表](#实线表) | [细表 5](#细表-5) |
| `E49` | `Events` → `DriveData` | [实线表](#实线表) | [细表 4](#细表-4)、[细表 5](#细表-5) |
| `E50` | `Events` → `SignalData` | [实线表](#实线表) | [细表 4](#细表-4)、[细表 5](#细表-5) |
| `E51` | `Events` → `RoadData` | [实线表](#实线表) | [细表 4](#细表-4)、[细表 5](#细表-5) |
| `E52` | `Events` → `NavData` | [实线表](#实线表) | [细表 4](#细表-4)、[细表 5](#细表-5) |
| `E53` | `Events` → `Physics` | [实线表](#实线表) | [细表 5](#细表-5) |
| `E54` | `Runtime` → `Tracks` | [实线表](#实线表) | [细表 5](#细表-5) |
| `E55` | `Runtime` → `Life` | [实线表](#实线表) | [细表 2](#细表-2)、[细表 5](#细表-5) |
| `E56` | `Runtime` → `Nav` | [实线表](#实线表) | [细表 2](#细表-2)、[细表 5](#细表-5) |
| `E57` | `Runtime` → `Cab` | [实线表](#实线表) | [细表 2](#细表-2)、[细表 5](#细表-5) |
| `E58` | `Runtime` → `Stops` | [实线表](#实线表) | [细表 2](#细表-2)、[细表 5](#细表-5) |
| `E59` | `Runtime` → `SignalsEnd` | [实线表](#实线表) | [细表 3](#细表-3)、[细表 5](#细表-5) |
| `E60` | `SignalsEnd` → `Runtime` | [实线表](#实线表) | [细表 3](#细表-3)、[细表 5](#细表-5) |
| `E61` | `SignalsEnd` → `SignalData` | [虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4) |
| `E62` | `Runtime` → `Timings` | [虚线表](#虚线表) | [细表 5](#细表-5) |
| `E63` | `Context` → `Life` | [虚线表](#虚线表) | [细表 2](#细表-2)、[细表 5](#细表-5) |
| `E64` | `Context` → `Cab` | [虚线表](#虚线表) | [细表 2](#细表-2)、[细表 5](#细表-5) |
| `E65` | `Context` → `Dispatch` | [虚线表](#虚线表) | [细表 5](#细表-5) |
| `E66` | `Hooks` → `Signal` | [实线表](#实线表) | [细表 1](#细表-1)、[细表 3](#细表-3) |
| `E67` | `Hooks` → `Wheel` | [实线表](#实线表) | [细表 1](#细表-1) |
| `E68` | `Train` → `Resolve` | [虚线表](#虚线表) | [细表 1](#细表-1)、[细表 3](#细表-3) |
| `E69` | `Resolve` → `Train` | [虚线表](#虚线表) | [细表 1](#细表-1)、[细表 3](#细表-3) |
| `E70` | `Resolve` → `Hooks` | [虚线表](#虚线表) | [细表 1](#细表-1)、[细表 3](#细表-3) |
| `E71` | `Resolve` → `Limits` | [虚线表](#虚线表) | [细表 3](#细表-3) |
| `E72` | `Traffic` → `Resolve` | [实线表](#实线表) | [细表 3](#细表-3) |
| `E73` | `Signal` → `Resolve` | [实线表](#实线表) | [细表 3](#细表-3) |
| `E74` | `Safety` → `Resolve` | [实线表](#实线表) | [细表 3](#细表-3) |
| `E75` | `MotionData` → `MotionReport` | [虚线表](#虚线表) | [细表 4](#细表-4) |
| `E76` | `Nav` → `Passing` | [实线表](#实线表) | [细表 2](#细表-2)、[细表 3](#细表-3) |
| `E77` | `Passing` → `NavData` | [虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4) |
| `E78` | `Physics` → `PhysSession` | [实线表](#实线表) | [细表 5](#细表-5) |
| `E79` | `PhysSession` → `Bogey` | [虚线表](#虚线表) | [细表 5](#细表-5) |
| `E80` | `Dispatch` → `Life` | [实线表](#实线表) | [细表 2](#细表-2)、[细表 5](#细表-5) |
| `E81` | `NavData` → `Nav` | [虚线表](#虚线表) | [细表 2](#细表-2)、[细表 4](#细表-4) |
| `E82` | `SignalData` → `Signal` | [虚线表](#虚线表) | [细表 3](#细表-3)、[细表 4](#细表-4) |

仅在总图出现的节点或连线：无。

## 一致性校验清单

| 检查项 | 结果 | 说明 |
| --- | --- | --- |
| 节点总数一致 | 通过 | 总图、简表和细表去重后均为 38 个。 |
| 连线总数一致 | 通过 | 总图、简表和细表去重后均为 82 条。 |
| 起点、终点、线型、标签逐字一致 | 通过 | 按边号核对原端点 ID、原箭头和原标签。无标签边保留空缺语义。 |
| 名称、职责、颜色类别、子图归属一致 | 通过 | 逐项核对原始节点标签、显式类别和归属。职责与状态按源码核对，补充项附源码链接。 |
| 子图列表一致 | 通过 | 4 个子图均有对应细表，另外单列图顶层节点。 |
| 颜色 classDef 与应用节点一致 | 通过 | 3 个类别的 fill、stroke、color 与原图逐项相同，未分配类别的节点单独标出。 |
| 两张简表覆盖全部连线 | 通过 | 51 + 31 = 82。 |
| 细表覆盖全部节点与连线 | 通过 | 5 张细图覆盖 38 个节点和 82 条连线，跨界连线按编号去重。 |
| 无静默删减、概括改写或标签丢失 | 通过 | 原 Mermaid 代码块完整保留，表中的原始标签、线型和箭头均可在交叉索引追踪。 |
| Mermaid 实际渲染 | 通过 | Chrome 与 Mermaid 11.17.2 已生成总图及 7 张拆分图的 SVG，校验子图标题、箭头、线型、标签和节点颜色。 |
