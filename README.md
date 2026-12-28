# 云轨应召 · Skyrail On Call

模组 ID 为 `skyrail_on_call`。这是《天空开拓者：耕云纪元》v0.2.6 的通达铁路附属。新生成的通达铁路站台自带叫车牌，玩家也可以给旧站和自铺线路手动加牌。默认召唤一节带两个青色座椅和双向驾驶台的临时列车，可通过配置切换模板。

## 开发与构建

- Minecraft 1.21.1、JDK 21、NeoForge 21.1.256、FML 4.0.45。开发机使用 OpenJDK 21.0.2。
- 将原整合包的 `tongdarailway-1.1.6-mc21.1-skyexplorer.7.jar` 复制到项目根目录的 `libs/`。其模组元数据版本为 `1.1.6+mc21.1.skyexplorer.7`。
- 将原整合包的 `[机械动力] create-1.21.1-6.0.10.jar` 放入 `libs/`。Gradle 从本地 JAR 提取 Create 的内嵌库供编译使用。开发运行依赖也从 `libs/` 加载，所需文件名见 [build.gradle](build.gradle)。依赖 JAR 独立于成品打包。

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

脚本从整合包复制羽毛门、Terralith 和铁路世界生成所需的八个辅助模组到 `libs/`，并将云海浮陆维度数据安装到 Moonlight 全局数据包目录。IDEA 的 `runClient` 和 `runServer` 共用项目的 `run/`。重启开发游戏后重新进入存档。

在主世界搭建羽毛块门框，门洞至少宽 2 格、高 3 格。用装水的水桶右键底边羽毛块的顶面，再走进门洞。

### 用 MCPFabric 调试开发存档

1. 下载 Minecraft 1.21.1 对应的 [MCPFabric 1.2.0 NeoForge 版](https://modrinth.com/mod/mcpfabric/version/ZIeJL3fu)，将 `mcpfabric-neoforge-1.2.0+1.21.1.jar` 放入项目的 `libs/`。开发客户端通过 Gradle 加载此文件。
2. 正常启动 IDEA 的 `runClient`，或在项目根目录运行 `.\gradlew.bat runClient`。启动后在 `run/logs/latest.log` 查找 MCPFabric 的桥接地址。默认地址为 `http://127.0.0.1:25599`，游戏端配置在 `run/config/mcpfabric.config.json`。
3. 本机 Codex 如已配置 `mcpfabric`，可直接用 `get_status` 确认连接，进入存档后再读取世界状态。新环境可用 `codex mcp add mcpfabric -- npx -y mcpfabric-mcp-server@1.1.0` 注册工具。MCP 服务会从本机发现文件读取地址和令牌。

## 配置与列车模板目录

首次启动游戏或服务端后，实例目录下会生成以下文件和目录。

```text
config/
└── skyrail_on_call/
    ├── common.toml
    ├── train_names.json
    └── train_templates/
        ├── imported/
        │   └── default.nbt
        └── style_packs/
            ├── cloud_shuttle.zip
            └── cat_train.zip
```

每次启动都会检查 `train_templates/imported/default.nbt`。缺失时从模组 JAR 内的 `cloud_shuttle.zip` 提取 `blueprints/heads/shuttle_head.nbt` 来补写，已有文件会保留。配置界面和列车生成按模板 ID 从 `train_templates/imported/<模板ID>.nbt` 读取蓝图，`default` 对应内置单节车，也是新配置唯一默认启用的模板。

在游戏主菜单打开「模组 → 云轨应召 → 配置 → 通用配置 → 临时列车」。点击「叫车列车模板」循环切换已安装的模板，悬停可查看模板 ID。也可编辑「空置回收时间（秒）」，默认值为 `120`。逐级点击「完成」返回，设置保存到当前实例的 `common.toml`。

同一页面可调整「最高巡航速度（格/秒）」，默认 12，范围 1 至 40。专用服务器可修改 `config/skyrail_on_call/common.toml` 中 `[temporaryTrain]` 下的 `maxCruiseSpeed = 12.0`。该速度用于叫车牌列车载客直线巡航，也是驾驶台巡航五挡的目标速度。

### 随机列车名称

启动服务端或进入单人存档时，模组会创建缺失的 `config/skyrail_on_call/train_names.json`。编辑负责生成列车的实例中的文件，重启服务端或重新进入单人存档后生效。叫车牌和 `/skyrail spawn` 共用名称池，每辆新车等概率抽取一次，允许重名。已有列车继续使用存档里的名称。

```json
{
  "names": [
    "云海接驳车",
    {"text": "浮云号", "color": "gold", "bold": true},
    {"text": "乘风号", "color": "#55C9DE"}
  ]
}
```

名称可以是纯文本，也可以使用 Minecraft JSON 文本组件设置样式，例如 `color`、`bold` 和 `italic`。新生成的名称池使用 `translate` 键，客户端按游戏语言显示内置车名。可在自定义条目中使用 `{"translate": "skyrail_on_call.train.name.cloud_shuttle"}`。无效条目会写入服务端日志并跳过。配置无法读取或没有可用名称时，使用原来的默认翻译名称。

### 导入机械动力蓝图

1. 用 Create 的「蓝图与笔」导出一节车厢。选区包含两个同高、同轴的标准小转向架，间距 3 至 16 格，并至少包含一个座椅和一个沿轨道方向的驾驶台。可以框入转向架下方的 Create 铁轨，导入时会略过。
2. 将导出的 `.nbt` 放入负责生成列车的实例的 `config/skyrail_on_call/train_templates/`。模板 ID 取自文件名，须以小写英文字母或数字开头，最多 64 个字符，可包含小写英文字母、数字、下划线和连字符。
3. 使用 2 级权限执行 `/skyrail template import oak_shuttle.nbt`。单向驾驶台自动识别车头。双向驾驶台需追加车头在蓝图原坐标中的方向，例如 `/skyrail template import oak_shuttle.nbt east`。可选方向为 `east`、`west`、`south`、`north`。
4. 导入成功后，聊天显示模板 ID、蓝图车头、转向架间距、车身尺寸和座椅数。结果保存至 `train_templates/imported/oak_shuttle.nbt`，再次导入同名蓝图会更新模板。
5. 在模组配置的「生成与启用 → 启用配置」展开「单节蓝图」，启用导入的模板。专用服务器可在 `common.toml` 的 `enabledGroups` 中加入 `"oak_shuttle=1"`。更换模板只影响之后生成的列车。

单节车身最多 256 个方块，蓝图选区每边最多 64 格，压缩文件最多 1 MiB。车身可从前转向架向前伸出 2 格、从后转向架向后伸出 2 格，左右各伸出 2 格，向上延伸 5 格。导入会丢弃实体和方块实体数据，箱子、机器、流体和车内铁轨会触发校验错误。

旧 JSON 模板格式已移除。自定义车厢需要用 Create 导出为 `.nbt` 后重新导入。配置值 `default` 对应 `imported/default.nbt`。

### 多车厢列车风格包

模组内置 `cloud_shuttle.zip`，每次启动时仅在 `style_packs/` 下缺少同名文件时补写。已有同名文件会保留，安装步骤不检查其内容。示例的三种角色均复用内置短车蓝图。启用 `cloud_shuttle:shuttle` 后可生成车头 → 0～2 节中间车厢 → 车尾，共 2～4 节。

第二个内置包 `cat_train.zip` 显示为「猫猫列车组」，同样在启动时按文件名补写。提供红皮快车（`cat_train:red_express`）、绿皮慢车（`cat_train:green_local`）、蓝皮特快（`cat_train:blue_express`）和白色单机（`cat_train:white_shuttle`）。蓝图采用原版和 Create 方块，车身保留主要涂装，部分附属模组部件使用替代方块。

两个内置风格包的各系列均设有固定认领费用。

| 列车系列 ID | 认领费用 |
| --- | ---: |
| `cloud_shuttle:shuttle` | 16 个金锭 |
| `cat_train:red_express` | 32 个金锭 |
| `cat_train:green_local` | 16 个金锭 |
| `cat_train:blue_express` | 24 个金锭 |
| `cat_train:white_shuttle` | 8 个金锭 |

已安装旧版内置包的实例，可将要更新的同名 ZIP 移出 `train_templates/style_packs/`，再重启让模组补写新版。

### 单节蓝图的认领费用

在 `config/skyrail_on_call/train_templates/blueprint_claim_costs.json` 中，用模板 ID 为 `imported/` 内的独立 NBT 设置认领费用。ID 是去掉 `.nbt` 的文件名，`default` 对应 `default.nbt`。

```json
{
  "default": {"item": "minecraft:gold_ingot", "count": 16},
  "oak_shuttle": {"item": "minecraft:iron_ingot", "count": 24}
}
```

也可以在本地配置的「风格包与蓝图 → 单节蓝图 → 查看蓝图 → 编辑认领费用」修改。保存「使用全局默认」会移除该 ID 的配置。文件缺失、模板未配置或对应价格无效时，使用 `common.toml` 的全局默认费用。自定义物品和数量的校验规则与风格包相同。专用服务器读取服务器自身的配置文件，变更后重新打开认领界面即可看到新价格。


把 ZIP 放入负责生成列车的实例的 `config/skyrail_on_call/train_templates/style_packs/`，然后重启实例。多人客户端可以安装同一 ZIP，读取本地语言和配置预览。没有安装 ZIP 的客户端使用列车名称随存档和网络传输时附带的英文或系列保底名称。

```text
coastal_rail.zip
├── pack.json
├── train_names.json
├── station_names.json
├── blueprints/
│   ├── series.json
│   ├── heads/
│   │   └── express_head.nbt
│   ├── carriages/
│   │   ├── passenger_car.nbt
│   │   └── dining_car.nbt
│   └── tails/
│       └── express_tail.nbt
└── lang/
    ├── en_us.json
    └── zh_cn.json
```

`pack.json` 放在 ZIP 根目录，声明格式版本和包 ID。包 ID、系列 ID、蓝图 ID 和名称 ID 都以小写英文字母开头，最多 64 个字符，可包含小写英文字母和下划线。包 ID 在实例内唯一，系列 ID 在包内唯一。

```json
{
  "format_version": 1,
  "id": "coastal_rail",
  "use_station_names": true,
  "use_train_names": true
}
```

两个开关独立生效，省略时各自默认为 `true`，可以同时打开或关闭。开关只影响命名，风格包的显示名称、列车生成开关和权重仍按原配置处理。

- `use_station_names` 决定是否将本包的站名加入服务端共用池。即使整个包都未启用生成，也可以提供站名。
- `use_train_names` 决定是否使用本包的列车名。关闭后，本包新生成的列车从全局 `config/skyrail_on_call/train_names.json` 抽名。已有列车保留存档里的名称。

`station_names.json` 放在 ZIP 根目录，可以省略。条目可使用纯文本，或 Minecraft 文本组件 JSON，例如 `{"translate":"skyrail_on_call.style_pack.coastal_rail.station_name.fish_dock"}`、`{"text":"鱼干码头","color":"gold","bold":true}`。风格包可在 `lang/en_us.json` 和 `lang/zh_cn.json` 中分别提供 `station_name.<包ID>.<名称ID>` 的译文。文本显示长度须为 1 至 64 个字符，且不能包含控制字符。

```json
{
  "names": [
    {"translate": "skyrail_on_call.style_pack.coastal_rail.station_name.cat_paw_square"},
    {"text": "鱼干码头", "color": "gold"},
    "月影台"
  ]
}
```

临时车或认领车巡航时，Create 原生车站显示原名。叫车牌绑定的停靠点首次需要显示站名时，从所有启用了站名的风格包中合并去重并等概率抽取，允许不同站点重名。站名按维度和绑定轨道坐标存入世界存档。多个叫车牌绑定同一轨道时共用站名，后续关闭开关、修改站名池或移除风格包后，已保存的名称仍有效。没有可用站名时，未命名的停靠点显示「叫车牌站台」，以后有可用站名时再分配。

以上站名已内置于新版 `cat_train.zip`。启动时只补写缺失的 ZIP，已有同名文件保留。已有实例可以给自己的包加入上述文件，或手动换成新版内置包。

在单人游戏或主菜单打开「模组 → 云轨应召 → 配置 → 站点名称」，可以搜索风格包或站名，添加、重命名、删除站名，以及按组控制是否参与抽取。组内编辑完成后点击页面右下角的「保存」。风格包组直接写回对应 ZIP 的 `station_names.json` 和 `pack.json`。没有风格包归属的名称集中写入 `config/skyrail_on_call/station_names.json` 的临时名称组，文件示例如下。

```json
{
  "enabled": true,
  "names": [
    {"translate": "skyrail_on_call.style_pack.cloud_shuttle.station_name.north_loop_junction"},
    "河湾站"
  ]
}
```

新增和编辑页沿用列车名称的「普通文字、翻译键、文本组件 JSON」录入方式，预览当前客户端的显示结果。风格包组和临时名称组都支持这些形式。已有双语站名读取时会折叠为单个站名，旧世界存档继续读取，并在世界数据下次写回时迁移为文本组件 JSON。新分配的站名以文本组件形式写入世界存档，翻译键由接收玩家的客户端按自身语言显示。

名称组开关和池内的改名、删除只影响之后分配的站名。专用服务器玩家的配置页面保持只读，由服务器管理员编辑服务器上的 ZIP 或临时名称组文件，重启服务器后生效。

`blueprints/series.json` 声明各系列的编组。

```json
{
  "series": [
    {
      "id": "express_solo",
      "head": {"blueprint": "express_head", "front": "east"}
    },
    {
      "id": "express_pair",
      "head": {"blueprint": "express_head", "front": "east"},
      "tail": "express_tail"
    },
    {
      "id": "express_local",
      "head": {"blueprint": "express_head", "front": "east"},
      "carriages": ["passenger_car", "passenger_car"]
    },
    {
      "id": "express_full",
      "claimCost": {"item": "minecraft:gold_ingot", "count": 32},
      "head": {"blueprint": "express_head", "front": "east"},
      "carriages": [
        {"blueprint": "passenger_car", "min": 1, "max": 3},
        {"blueprint": "dining_car", "min": 0, "max": 1},
        {"blueprint": "passenger_car", "min": 1, "max": 2}
      ],
      "tail": "express_tail"
    }
  ]
}
```

- `head` 必填，`tail` 可省略。`carriages` 省略或写成空数组时没有中间车厢，仍可直接把车头和车尾编在一起。
- 蓝图引用省略 `.nbt`。车头、中间车厢、车尾分别在 `heads/`、`carriages/`、`tails/` 下查找。中间车厢写成字符串时固定生成一节。
- 范围必须满足 `0 ≤ min ≤ max`，最长编组含首尾最多 16 节。生成时逐段独立等概率抽取范围内的整数，按顺序装配。上例 `express_full` 的顺序为车头 → 1～3 节客厢 → 0～1 节餐车 → 1～2 节客厢 → 车尾，共 4～8 节。
- 每份蓝图是一节车，需要两个标准小转向架。风格包允许转向架间距 3 至 24 格，车身最多 768 个方块，前后各可伸出 8 格。车头必须有驾驶台和座椅，中间车厢和车尾可省略。单向驾驶台可用于自动识别方向，双向驾驶台可通过对象里的 `front` 指定方向。没有驾驶台时默认取转向架轴的正方向（东或南），也可填写 `front`。车尾的 `front` 指向整列车的车头。
- `claimCost` 为系列的可选认领费用。填写一个带命名空间的已注册物品 ID（如 `minecraft:gold_ingot`）和正整数 `count`。数量最多为该物品默认堆叠上限的 36 倍，以装入认领提交槽。不同编组节数使用同一价格。省略时使用 `common.toml` 的 `trainClaims.costItem` 和 `trainClaims.costCount`。导入时会校验字段，编组预览和认领界面都会显示物品与数量，最终由服务端扣费。
- 叫车和 `/skyrail spawn` 每次只抽取一次编组，并按抽到的长度检查轨道和车位。可按预览的最大节数预留空间。

`train_names.json` 声明包内共用的随机名称池。启用风格包列车名时，优先使用系列在 `lang/` 中声明的名称。系列没有声明名称时，从包内名称池等概率抽取，池为空或文件省略时使用系列 ID。

```json
{
  "names": ["morning_tide", "sea_breeze"]
}
```

**`lang/zh_cn.json`**

```json
{
  "pack.coastal_rail.name": "滨海铁路",
  "series.coastal_rail.express_solo": "滨海快车·单车头",
  "series.coastal_rail.express_pair": "滨海快车·首尾编组",
  "series.coastal_rail.express_local": "滨海快车·客运编组",
  "series.coastal_rail.express_full": "滨海快车·完整编组",
  "train_name.coastal_rail.morning_tide": "晨潮号",
  "train_name.coastal_rail.sea_breeze": "海风号"
}
```

**`lang/en_us.json`**

```json
{
  "pack.coastal_rail.name": "Coastal Railway",
  "series.coastal_rail.express_solo": "Coastal Express · Locomotive",
  "series.coastal_rail.express_pair": "Coastal Express · Head and Tail",
  "series.coastal_rail.express_local": "Coastal Express · Passenger Service",
  "series.coastal_rail.express_full": "Coastal Express · Full Formation",
  "train_name.coastal_rail.morning_tide": "Morning Tide",
  "train_name.coastal_rail.sea_breeze": "Sea Breeze"
}
```

显示名称依次查找当前语言和 `en_us`。两者都没有车名时使用系列名，系列和包也没有翻译时使用各自的 ID。

单人游戏从「模组 → 云轨应召 → 配置」进入配置总览。通过「风格包与蓝图」查看编组，也可将 ZIP 或 NBT 拖入界面导入。名称池使用 `train_names.json`，运行、生成和认领使用 `common.toml`。连接专用服务器时由服务端管理员配置文件。2 级权限玩家也可用 `/skyrail template preview "coastal_rail:express_full"` 查询服务端上的编组。

专用服务器的 `common.toml` 在 `[temporaryTrain]` 下使用以下格式。旧的 `trainTemplate` 单选值不迁移。

```toml
packWeights = ["cloud_shuttle=40"]
enabledGroups = ["cloud_shuttle:shuttle=1", "cat_train:red_express=30", "cat_train:green_local=20", "cat_train:blue_express=10", "cat_train:white_shuttle=-1"]
```

在 `packWeights` 中的风格包使用包权重参与全局抽选，包内再按启用组的权重分配。其他包的启用组和独立蓝图直接按组权重参与全局抽选。负值代表禁用并保留权重，所有权重的绝对值为 1 至 1,000,000。以上示例的全局概率依次为 40%、30%、20%、10%。模板不可用的组会跳过，所有组均不可用或禁用时暂停生成。

## 放置和绑定叫车牌

通达铁路生成新站台时，会在站台侧边放一块叫车牌，自动绑定该站台的轨道。已经生成的车站可以按下面的步骤手动补牌。

1. 从「云轨应召」创造物品栏取得叫车牌，也可由管理员用 `/give @s skyrail_on_call:call_sign 2` 发放。可以直接放在轨道附近，召车时以牌为中心寻找 8 格内的可用停车轨道。需要指定停车位置时，手持叫车牌右键 Create 铁轨选轨。普通玩家有物品和当地放置权限即可操作，自己铺的 Create 铁轨也能绑定。
2. 在同一维度、距离选中铁轨 16 格以内，把叫车牌放在轨道侧边。选轨信息显示在物品提示上，手里剩余的同一叠叫车牌可以继续使用该选点。再次手持右键铁轨即可换选点。
3. 选择已接入 Create 轨道图的单向轴轨道方块（含直坡）作为停车点，并为到站后的车身留出空间。叫车牌沿轨道向两侧搜索 24 至 256 格，寻找能容纳整列车的发车轨段，优先尝试距站点约 48 格的位置。发车和进站路径支持平直轨、平面弯轨、直坡和弯坡，搜索会在需要选择分支的岔口停止。发车点需按编组尺寸留出净空。模组会临时加载发车和进站所需区块，并在到站、取消、失败或超时时释放区块票据。
4. 走近后空手右键叫车牌。绑定了轨道的牌使用绑定轨道作为停车点。没有绑定轨道的牌会以叫车牌坐标为中心，在附近寻找可用停车轨道。列车从停车点外侧沿连续轨道驶入并停靠，进站期间不会开始空置回收计时。
5. 右键座椅上车，列车沿进站方向开始加速，在畅通直轨上达到设定速度后匀速巡航。弯道按 Create 的过弯限速减速，遇到岔路分支、红信号、前车、轨道尽头或未加载区块会停车。右键 Create 驾驶台后由玩家手动接管，松开方向键仍保持手动模式。最后一名乘客下车后，列车减速停车并重新开始空置回收倒计时。停稳后重新上车可再次自动出发。

进站超过 120 秒仍未到达时，列车停止进站并转入空置回收。旧存档中已经生成的临时列车继续使用原有回收逻辑，新叫车行程保存当前阶段和方向。

管理员也可用 `/skyrail bind <牌X> <牌Y> <牌Z> <轨X> <轨Y> <轨Z>` 绑定已放置的牌。叫车点有临时列车时，需等列车离开 Create 的列车管理器后再改绑。

管理员可以用 `/skyrail stationname <牌X> <牌Y> <牌Z> <站名>` 手动设置已绑定停靠点的名称。站名可包含空格，继续按绑定轨道保存。

## 驾驶台自动巡航

1. 右键云轨应召列车的 Create 驾驶台接管驾驶。按 `B` 从一挡开启自动巡航，默认沿当前驾驶台朝向行驶。可在「选项 → 控制 → 按键绑定 → 云轨应召」中修改按键。
2. 巡航时向上滚动鼠标滚轮升挡，向下降挡。五个挡位分别对应最高巡航速度的 20%、40%、60%、80% 和 100%。快捷栏上方显示当前模式、挡位和目标速度，停车时会显示原因。手动驾驶时滚轮沿用 Create 的油门调节。
3. 再按 `B`，或按前进、后退、刹车键，可切回手动。遇到需要选向的岔路，切回手动后通过。操作云轨应召列车的驾驶台时，巡航快捷键会在一般的游戏快捷键之前处理。
4. 退出驾驶台后，列车保留巡航方向和挡位。再次操作驾驶台可继续换挡或切回手动。认领列车可在无人乘坐时继续巡航，临时列车清空后会停车并按原规则回收。重启服务端或重新加载单人存档会结束驾驶台巡航。

自动巡航默认停靠沿途的 Create 列车站和绑定轨道的叫车牌。停稳后默认等候 30 秒，再以当前挡位继续行驶。服务端可在 `[temporaryTrain]` 下修改 `stationStopSeconds`，范围 1–600 秒。

- 短按 `N` 跳过下一站，已停靠时则结束本站等候。长按约一秒打开列车设置，可调整停站时间、连续跳站和行驶方向。按键可在「选项 → 控制 → 按键绑定 → 云轨应召」修改。
- 「行驶方向」只有正向和负向。正向沿启动巡航时所用驾驶台的朝向，负向沿其反方向。巡航中改向时，列车会先减速停车，再按当前挡位向新方向加速。叫车列车进站后自动出发时，以车头为正向。
- 临时车的设置在本次乘车结束后重置。认领车的车主和管理员可按辆保存设置。连续跳站时仍遵守信号、前车和岔路的停车规则。

## 列车和叫车牌命令

以下命令需要 2 级权限，按执行位置和当前维度计算三维距离。`spawn` 由玩家执行，始终以该玩家的实际位置为中心。

| 命令 | 用途 |
| --- | --- |
| `/skyrail spawn [半径]` | 在最近的可用已加载轨道生成一列临时列车。半径默认 16 格，可设为 1 至 16 格。 |
| `/skyrail clear <半径>` | 清除指定半径内的临时列车，包括命令生成和叫车牌召出的列车。半径为正整数，车上有人时也会清除。 |
| `/skyrail query train [半径]` | 查询临时列车当前所在的坐标，按距离从近到远显示。 |
| `/skyrail query sign [半径]` | 查询已加载区块内的叫车牌坐标，按距离从近到远显示。 |

两种查询的半径默认 64 格，可设为 1 至 256 格。点击聊天结果中的「传送」，即可传送到对应坐标上方一格。列车移动后可重新查询以更新坐标。命令生成的临时列车同样使用配置中的模板和空置回收时间。

## 认领列车

对可认领的临时车厢按住 Shift，用主手右键可直接打开认领详情。也可以执行 `/skyrail claims` 打开个人菜单。点击「附近临时列车」查看同一维度 16 格内的可认领列车。点选一列可查看名称、位置、认领人、车厢数、乘客状态和 UUID。把背包里的指定物品拖入提交槽，凑齐后点击「确认认领」。关闭界面时，未消耗的物资会退回。叫车牌召出的车和 `/skyrail spawn` 生成的车都可以认领。

- 「我的已认领列车」显示个人名下的列车。`/skyrail claims <关键词>` 可按名称或 UUID 筛选。
- 在个人列车登记表中选中自己的列车，或在列车登记管理器的「全部」列表中选中任意已认领列车，可点击「远程呼叫」。空车使用 Create 导航驶向离点击时的玩家坐标最近的同维度可达轨道点，无需设置车站或叫车牌。出发时会暂停已有时刻表，远程呼叫行程在服务器重启后结束。
- 点击「紧急停车」会立即停车，退出驾驶台控制和自动巡航，取消当前导航并暂停时刻表。停车后可以重新接管或再次呼叫。
- 管理员可在客户端「选项 → 控制」中开启「管理员物品栏」，然后重新打开创造物品栏，在「云轨应召」分类中取得「列车登记管理器」（`skyrail_on_call:train_registry_manager`）。手持管理器右键可打开管理员列车管理界面，使用时需要服务端 2 级或以上权限。
- 2 级权限管理员可点击认领界面中的「管理列车」，或执行 `/skyrail claimadmin` 查看全部已认领列车。执行 `/skyrail claimadmin search <关键词>` 可按名称、UUID 或认领人筛选。在附近列车的详情中点击「选择认领人」，即可免费为在线玩家登记，也可以执行 `/skyrail claimadmin add <玩家> <列车UUID>`。登记仍受每人上限和 16 格距离限制。
- 个人可解除自己的认领，管理员可解除任意认领。在详情中选择「解除认领」并确认，车辆留在原处并释放名额，无人乘坐时启动空置回收倒计时。
- 个人可删除自己的车，管理员可删除任意已认领列车。详情中需要点击「删除列车」再点「确认删除列车」。车上有乘客时无法删除，删除后释放一个认领名额，物资不退还。

认领成功后，列车保存在 Create 的世界数据中，释放原叫车点，退出自动进站和巡航，供玩家使用 Create 驾驶台。认领车免于空置回收和 `/skyrail clear`，可通过对应认领菜单查询。

服务端使用 `config/skyrail_on_call/common.toml` 中的以下默认设置。将 `maxPerPlayer` 设为 `0` 可暂停新增认领。调低上限时，已有认领继续保留。

```toml
[trainClaims]
maxPerPlayer = 3
costItem = "minecraft:gold_ingot"
costCount = 16
```

## 游戏内验收

- 导入一份更换底板颜色或转向架间距的蓝图，在配置页选中并保存。呼叫新车，检查方块、座椅和转向架位置，再切回默认短编组。将所选模板移出 `imported/`，下一次召车应改用 `imported/default.nbt`。
- 在安装模组前已探明的旧站确认可手动补牌。探索未生成区块的新站，检查每个站台的叫车牌及其绑定轨道。若同一车站有多个独立站台，逐一呼叫并确认车出现在各自的轨道上。
- 以普通玩家身份连续完成选轨、放牌和叫车。选轨后在超出 16 格或另一维度尝试放牌，并在选中铁轨被拆除后验证错误提示。
- 分别验证未选轨自动寻找停车点、手动绑定、轨道拆除、无进站直线和车位堵塞的提示。恢复车位后，分别在两处成功叫车。
- 同一处连续右键或两名玩家同时右键，检查只生成一列，后续提示「本站已派车」。
- 双人分别坐下，驶过平直区段和线路转弯。第一人下车后保留另一人，等 120 秒确认仍在；最后一人下车后等 120 秒确认整列回收。另测召出后一直无人上车。
- 召车后卸载叫车牌区块，再返回核对重复呼叫。分别在空置和有人乘坐时保存并重启，核对原列车、空置计时和登录后的乘坐状态。再用 Create 的拆解流程外部移除临时车，回到叫车点确认恢复可用。
- 在临时车附近放置自有 Create 列车，确认阻塞时无法召唤，且空置回收只处理带有本模组归属标记的列车。

## 实现与存档

定制通达铁路在 `RailwayFeature.station` 中写入站体和轨道。本模组在该方法完成当前区块的写入时，从站台模板选定唯一落点，把 `CloudLines.Station.track()` 写入新叫车牌。牌和轨道可以位于不同区块。若站台附近找不到有支撑的空位，该站台可手动补牌。召车时使用实际轨道方块和 `TrackGraphHelper.getGraphLocationAt` 解析轮点。Create 的 `Carriage.setContraption`、`GlobalRailwayManager.addTrain` 和列车同步包负责生成车厢并同步给客户端。

叫车牌方块实体保存绑定轨道。未绑定轨道时，召车流程使用叫车牌坐标附近的可用轨道方块作为停车点。进站行程由 `Train.write/read` 一并保存在 Create 列车数据中。区块票据随本次进站任务释放。服务端重启后，仍在进站的新行程会停车并进入空置回收流程。服务端通过维度、叫车牌坐标和 Create 当前管理的列车核对关联。牌所在区块卸载或牌被拆掉后，已生成的列车仍受管理。Create 从全局列车表移除该车后，原位置即可再次叫车。

计时采用主世界的游戏时间。默认 2,400 tick，正常运行时约为 120 秒，可在配置文件中调整。服务器停机时间不计入。任一车厢中存在实时乘客，或 Create 暂存了未加载的乘客数据时，取消空置计时。恢复为空置后才重新计时。回收到期时再次核对乘客，随后退出 Create 车站、从列车管理器移除、清理仍加载的车厢并同步客户端。
