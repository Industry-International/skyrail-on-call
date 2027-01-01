# 列车 ECS 架构示意图

[架构详解与验收步骤](列车ECS架构.md) · [自动调度与单线会车](自动调度与单线会车.md) · [返回文档导航](../README.md)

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

源码入口见 [TrainRuntime](../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainRuntime.java) 和 [JourneyComponents](../src/main/java/com/xkmxz/skyrail_on_call/server/train/component/JourneyComponents.java)。

## 一个服务端刻

```mermaid
flowchart TD
    A["Pre · 标记车体网格待复核，开始索引检查"] --> B["Create · earlyTick 恢复信号预留"]
    B --> C["移动前 · 交通限速 → 信号检查 → 防撞预判"]
    C --> D["裁决当前速度和目标速度"]
    D --> E["移动车厢 · 限制轮对位移，检测碰撞"]
    E --> F["Post · 更新上下文，检查轨道连接"]
    F --> G["刷新索引，释放旧实例，清理防撞和交通状态"]
    G --> H["临时车行程 → 派车与生成准备 → 导航任务"]
    H --> I["驾驶台巡航 → 信号清理 → 停站与驾驶提示"]
    I --> J["执行已注册的物理驾驶回调"]
    J --> K["finally · 清空本刻运动状态与上下文，提交计时"]
```

Create 阶段展示单辆车的关键钩子。刻末的巡航请求仍受移动前建立的约束限制。只有执行到 `finishMotion()`，本刻的控制权和限速才一起清空。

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

源码入口见 [MotionAuthority](../src/main/java/com/xkmxz/skyrail_on_call/server/train/motion/MotionAuthority.java) 和 [MotionResolver](../src/main/java/com/xkmxz/skyrail_on_call/server/train/motion/MotionResolver.java)。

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

源码入口见 [TrainProtection](../src/main/java/com/xkmxz/skyrail_on_call/server/train/safety/TrainProtection.java) 和 [TrainSafety.intercept](../src/main/java/com/xkmxz/skyrail_on_call/server/train/safety/TrainSafety.java)。

## 同一 UUID 换车时如何释放状态

```mermaid
flowchart TD
    A["注册表移除或替换列车"] --> B["TrainIndex 暂存旧实例"]
    B --> C{"刻末 releaseRetired 复查<br/>该 UUID 仍指向旧实例？"}
    C -->|是| D["保留该实例的运行状态"]
    C -->|否| E["TrainRuntime.detach"]
    E --> F["LifecycleComponents.detach<br/>归还旧车票据"]
    F --> G["旧车有巡航时请求释放控制权"]
    G --> H["JourneyComponents.detach<br/>清理驾驶、信号、防撞、运动、交通和导航关联"]
```

同一 UUID 可以定位到新车，但旧任务还会核对绑定的对象。旧车消失后，界面可以暂时显示任务中断结果。关服时，运行时先关闭派车和生成资源，再关闭组件，服务端停止后重置运行时。

源码入口见 [TrainIndex](../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainIndex.java)。
