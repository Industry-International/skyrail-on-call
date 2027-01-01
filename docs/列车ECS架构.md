# 列车 ECS 架构

云轨应召在逻辑服务端复用 Create 的 `Train` 实例。Create 负责原生驾驶、导航和车厢移动，云轨通过 Mixin 在移动前、轮对移动时和碰撞检测时介入。服务端刻末由 `TrainRuntime` 推进行程、派车、导航和巡航。

这套混合式 ECS 有两个入口。排查本刻列车为什么移动或停车，先看 [MotionResolver](../src/main/java/com/xkmxz/skyrail_on_call/server/train/motion/MotionResolver.java)。排查任务推进、状态残留或系统执行顺序，先看 [TrainRuntime](../src/main/java/com/xkmxz/skyrail_on_call/server/train/runtime/TrainRuntime.java)。

## 一辆列车的三种判断

| 问题 | 查询入口 | 判断依据 |
| --- | --- | --- |
| 这是谁的车 | `TrainIdentity.of` | 优先读取认领人，其次检查叫车站点或命令生成标记，其余归为普通车。 |
| 车正在做什么 | `TrainActivity` | 分别查询驾驶员、巡航挡位、行程阶段、Create 目的地和云轨任务。驾驶员仍在驾驶位时也可以巡航。 |
| 相遇时是否保护 | `TrainProtection.isProtected` | 列车有效、未脱轨且有轨道图，同时满足临时车、已认领、正在导航或正在进站中的任一项。 |

例如，玩家接管已认领列车后，即使 Create 清除了目的地，认领身份仍然有效。另一辆普通手动车从后方靠近时，双方中已有一辆符合保护条件。主动防撞和实际碰撞拦截分别读取对应的配置开关。两辆普通车都没有导航或进站任务时，沿用 Create 的碰撞规则。

## 每个服务端刻发生什么

| 时机 | 执行顺序 |
| --- | --- |
| `ServerTickEvent.Pre` | 标记已有车体网格待复核，通知列车索引开始新的一刻。 |
| Create 更新列车 | `earlyTick` 恢复信号预留。移动前依次执行交通限速、信号检查、防撞预判，再约束实际速度和目标速度。 |
| Create 移动车厢 | `CarriageTravelMixin` 检查轮对位移并记录移动维度。Create 检测到碰撞时，`TrainMixin` 调用 `TrainSafety.intercept` 判断是否拦截。 |
| `ServerTickEvent.Post` 前半段 | 更新共享上下文，处理轨道连接检查，刷新索引并释放旧实例，清理防撞记录和交通状态，推进临时列车、派车及生成准备。 |
| `ServerTickEvent.Post` 后半段 | 推进导航任务、驾驶台巡航，释放过期信号预留，处理停站与驾驶提示，最后执行已注册的物理驾驶回调。 |
| 刻末清理 | 在 `finally` 中清空本刻运动状态和共享上下文，提交耗时样本。 |

运动约束一直保留到刻末。因此，移动前已经触发强制停车的列车，即使在刻末收到巡航请求，本刻也无法重新加速。下一刻重新检查轨道、信号和车距。

## 运动请求与安全约束

同一辆车的控制权由 `MotionAuthority` 按 [MotionSource](../src/main/java/com/xkmxz/skyrail_on_call/server/train/motion/MotionSource.java) 比较。相同来源可以更新请求，更高优先级可以接管。不同列车之间谁先通过冲突区，由 [交通调度与会车规则](自动调度与单线会车.md) 决定。

| 优先级 | 来源 | 生效路径 |
| --- | --- | --- |
| 4 | `PLAYER` | Create 处理驾驶输入并调用 `approachTargetSpeed` 后，`CarriageDrivingMixin` 记录玩家控制权并重新限速。 |
| 3 | `PASSING` | 当前实例绑定的云轨任务正在会车退让，包括退让后停车等待。 |
| 2 | `NAVIGATION` | Create 存在导航目的地，或叫车行程提交进站请求。 |
| 1 | `CRUISE` | 驾驶台巡航、临时车载客巡航及巡航释放请求。 |
| 0 | `IDLE` | 空车减速或没有更高优先级请求的默认状态。 |

`MotionResolver.accepts` 让巡航等系统在扫描轨道和申请信号预留前检查控制权。提交 `MotionIntent` 时再检查一次。Create 已计算出的原生速度由移动前钩子读取并限幅。云轨任务在等候时可能仍有防撞资格，控制权判断则要看当前退让状态、目的地和实际请求。

`MotionConstraints` 对正反方向分别取最严格的速度上限。若前方调度限速为 0.8、信号限速为 0.5，前进速度最多为 0.5。防撞再将前进上限收紧到 0 时，倒车仍取决于反向约束。强制停车 `hold` 会同时限制两个方向的速度和轮对位移。

碰撞发生时，首节车厢可能已经移动。`contact` 将速度和目标速度置零，同时允许后续车厢完成必要的跟随位移。排查车厢间距异常时，还要检查 `limitTravel` 收到的轮对、跟随点和实际位移。

## 数据归属与释放

UUID 用于存档、所有权和任务查询。列车被拆除后，即使另一辆车复用了相同 UUID，运行时仍需按实例核对。`Trip.currentTrain()` 会检查注册表中的对象是否与任务绑定的实例相同。

| 数据 | 持有者 | 生命周期 |
| --- | --- | --- |
| 认领、生成标记、叫车行程 | `TrainMixin`、`TemporaryTrain`、`JourneyState` | 随列车存档读写。 |
| 驾驶会话、巡航、停站 | `DrivingComponents` | 按列车实例保存，在会话结束、巡航退出或实例释放时按职责清理。 |
| 控制权、限速、位移上限 | `MotionComponents` | 按实例按需创建，刻末统一清空。 |
| 接触、警告、信号预留 | `SafetyComponents`、`SignalComponents` | 按刻检查有效期，旧实例释放时清理。信号预留撤销时调用 `withdraw`。 |
| 路线、让行、阻塞依赖 | `TrafficComponents`、`RouteIndex`、`Dispatch` | 路线失效或实例移除时清理，巡航标记按刻更新。 |
| 导航和接客 | `NavigationComponents`、`Trip`、`CollectionRun` | 维护玩家任务、列车和站点索引。注册或移除任务时使遍历快照失效。旧车消失后可暂留中断结果供界面读取。 |
| 派车、区块票据、生成准备 | `LifecycleComponents` | 释放列车时归还对应票据，关服时关闭准备任务和派车资源。 |

[JourneyComponents](../src/main/java/com/xkmxz/skyrail_on_call/server/train/component/JourneyComponents.java) 聚合运行时组件。`TrainIndex.releaseRetired` 在刻末复查待释放实例，确认注册表已移除或替换该对象后调用 `TrainRuntime.detach`。服务端停止时先关闭生命周期资源和组件，停止完成后重置运行时。

同时加载 `simurail` 和 `sable` 时，模组入口注册 `PhysicsDriving.tick`。物理驾驶与 Create 列车共用服务端刻末调度和计时，驾驶会话由 `PhysicsDrivingComponents` 管理，实际驱动通过转向架的动力、制动和转向控制完成。上表的 `MotionSource` 优先级适用于 Create 列车。

## 索引与性能排查

使用 2 级权限运行 `/skyrail query performance`。开服累计值和最近 1,200 刻的读法见[游戏玩法与管理](游戏玩法与管理.md#列车和叫车牌命令)。

| 观察到的现象 | 排查位置 |
| --- | --- |
| 全表访问次数增长 | `TrainIndex` 接收注册、身份、移动和信号变化通知。每 200 刻标记一次全量复核，注册表对象或数量变化也会触发刷新。全表访问还包含车体候选遍历和登记顺序重建。 |
| 车体复核耗时高 | `BodyComponents` 跨刻复用每个维度的网格。已有网格在本刻首次查询时共享一次注册表遍历，以发现绕过通知的轮点变化。跨维度或轮点不完整的列车可能需要逐网格核对。新维度首次建表会额外遍历候选车。 |
| 建表次数增长 | 查看是否首次查询了新维度，或索引全量刷新后清空了网格。普通移动会标记受影响的车体，查询时增量更新。受保护列车与全部列车共用网格。 |
| 路线候选数接近筛选前总数 | `RouteIndex` 按维度和水平 64 格网格收集候选，再用三维包围盒和 2.5 格间距筛选。已有让行关系的远车仍需参与检查，以便撤销让行。候选密集时回退到登记顺序扫描，大量路线真实重叠时仍可能出现近似平方级比较。 |

## 修改后的游戏内验收

1. 用普通手动车靠近停稳的已认领车，再交换行驶方。分别检查主动减速和碰撞拦截，并用两辆无导航的普通车对照。
2. 让驾驶员留在驾驶位开启巡航，再按前进、后退或刹车接管。检查巡航退出、挡位提示和停车后的重新起步。
3. 在会车退让、红灯和前车停车场景中，检查低优先级请求能否覆盖当前控制权，以及前方解除阻塞后能否恢复行驶。
4. 拆除正在执行任务的列车，检查旧任务、信号预留和驾驶会话。重新进入存档后，核对认领信息和驾驶台巡航状态。
