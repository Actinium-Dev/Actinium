# 1.12.2 资源包差异审计

本地代码基线为 `ebd61d522`。OptiFine 对照 Minecraft 1.12.2 HD U G5，旧 MCPatcher 对照 Angelica `996fb54c` 的移植。Forge CTM 分别对照 ConnectedTexturesMod `8b4f74a5` 的经典格式与 CTM Vintage `97216406` 的自定义规则。Continuity 对照 `1.20.1/dev` 的 `e283f6e5`，检查可在 1.12.2 表达的资源配置。已经引入的新版扩展（例如随机实体的 `blocks.N`）单独保留。已实现功能和测试见[资源包兼容记录](resource-pack-features.md)。

## 已定位的行为差异

以下用例由代码对照得出，供修复前建立回归测试。表中区分了能改变有效资源包结果的差异、两套格式的默认值冲突，以及只影响错误配置的差异。

| 范围 | 上游与本地行为 | 验收输入与观察点 |
| --- | --- | --- |
| 随机实体，基础纹理名称以数字结尾（已修复） | 加载器遍历文件名末尾的数字，向每个存在的基础纹理登记对应的变体编号。[资源发现](../../src/main/java/com/dhj/actinium/resourcepack/entity/RandomTexturePack.java) | 目录包同时提供 `part.png`、`part1.png` 和变体 `part12.png`。前两个基础纹理分别显式指定编号 12 和 2，两者均选到 `part12.png`。[目录包测试](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java) |
| 随机实体，无属性文件时的编号范围 | G5 从 2 起探测，找到变体后延长搜索范围。旧 MCPatcher 从 2 起在第一个缺号处停止。本地把扫描到的全部编号加入随机池。G5 本身也支持旧目录，单凭 `mcpatcher/mob` 路径无法识别作者期望的行为。[本地选图](../../src/main/java/com/dhj/actinium/resourcepack/entity/RandomTextureRules.java) | 基础图之外只提供编号 11 时，G5 会找到它；只提供编号 12 时，G5 会停止在它之前。旧 MCPatcher 在这两种情况下都使用基础图。另测显式规则引用 12，防止隐式发现规则误伤显式选图。 |
| Forge CTM，同一朝向混用多种纹理类型 | 有世界上下文时，CTM Vintage 的 `ModelBakedCTM` 对同一朝向这一批纹理取最大的 `getQuadsPerSide()`，再将 `quadGoal` 传给各纹理。本地逐面处理，`handleMap` 为 `pattern` 和 `random` 各输出一个面。[地形处理](../../src/main/java/com/dhj/actinium/resourcepack/ctm/client/ctm/CtmQuadProcessor.java) | 同一朝向放两个整面，一个使用经典 CTM，一个使用 `pattern`。在世界模型中比较两个面的顶点、数量和 UV，再检查物品预览及只含 `pattern` 的模型。已确认输出几何数量有差异，画面影响待实测。 |
| Continuity，`resourceCondition` 的资源包身份 | 上游的 `@programmer_art` 要求包名精确相等；本地使用子串匹配。`@default` 上游检查默认包对象，本地比较名称 `Default`。命名相似的第三方包可使不该启用的规则生效。[条件解析](../../src/main/java/com/dhj/actinium/resourcepack/ctm/client/properties/BaseCtmProperties.java) | 在高优先级包 `my_programmer_art_extra` 放入被检测的纹理，条件为 `纹理路径@programmer_art`，规则应失效。分别用真实默认包、同名第三方包和缺失资源验证 `@default`。 |
| Forge CTM，错误的纹理数量 | CTM Vintage 的 `ModelCTM` 检查实际纹理数与类型要求完全相等。本地元数据解析对自定义规则仅检查数量不足，经典类型走各自的处理路径。[元数据解析](../../src/main/java/com/dhj/actinium/resourcepack/ctm/client/ctm/CtmMcmetaParser.java) | 对 `pillar` 和自定义类型分别提供少一张、数量正确、多一张的配置。记录加载结果、诊断和同包其他纹理的可用性。数量多于要求属于宽松接受，优先级低于有效包的选图差异。 |

旧 MCPatcher 天空在省略 `fade` 时的默认曲线也与 G5 不同。当前实现选用 G5 曲线，旧包可显式写 `fade=true`。这是已有记录的兼容选择，与随机变体缺号规则一样，需要先明确共享语法的预期。[天空兼容记录](resource-pack-features.md)

### CIT 物品与模型

G5 的普通物品规则按 `layer` 升序、`weight` 降序，再按目录和文件名比较。旧 MCPatcher 的普通规则先比较权重，再比较资源名。本地普通规则先比较选择组、权重和包优先级，普通物品规则没有保存 `layer`。例如同一包中给同一物品提供 `a.properties`（`layer=1`）与 `z.properties`（`layer=0`），权重相同且纹理不同，G5 选择后者，本地选择前者。旧 MCPatcher 的验收样例可让低优先级包提供 `a.properties`、高优先级包提供 `z.properties`，保持相同权重。附魔光效另有按附魔或按层的选择入口，调整普通规则排序时应保留两组现有光效测试。[普通规则排序](../../src/main/java/com/dhj/actinium/resourcepack/item/CitModule.java) · [光效规则选择](../../src/main/java/com/dhj/actinium/resourcepack/item/CitGlintRules.java)

CIT 的 `model` 和 `model.<状态>` 已支持从模型根目录引用 `item/` 和 `block/`。显式写 `./item/` 时，从规则所在目录查找。目录包回归验证了同一条弓规则的三个引用：基础模型 `item/shared`、第一阶段拉弓的相对模型 `./item/shared`，以及第二阶段的 `block/charged.json`。实机待验弓在各拉弓阶段的显示结果。[模型路径解析](../../src/main/java/com/dhj/actinium/resourcepack/item/CitPaths.java) · [资源选择测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java)

### 自定义颜色与光照图

G5 的命名调色板还识别以下旧文件名：`pinecolor.png`、`birchcolor.png`、`swampgrasscolor.png`、`swampfoliagecolor.png`、`skycolor0.png`、`fogcolor0.png`、`underwatercolor.png`、`underlavacolor.png`、`redstonecolor.png`、`stemcolor.png`、`myceliumparticlecolor.png`。加载器已支持这十一项别名，主文件名优先。验收时可仅提供纯红的 `colormap/birchcolor.png`，检查白桦叶取色；再添加纯蓝的 `birch.png`，应选主文件。对两张图片各配一个同名属性文件，可同时检查属性是否来自实际选中的调色板。[颜色资源加载](../../src/main/java/com/dhj/actinium/resourcepack/color/ColorPackModule.java)

水粒子颜色键 `drop.water` 是 `particle.water` 的旧写法。加载器已将旧键映射到 `particle.water`，两个有效键同时出现时使用 `particle.water`。可在同一测试包中用白色水调色板排除水体染色干扰，单设 `drop.water=ff0000` 时检查粒子为红色，再增加 `particle.water=0000ff` 检查蓝色优先。[颜色属性筛选](../../src/main/java/com/dhj/actinium/resourcepack/color/ColorPackModule.java) · [粒子取色](../../src/main/java/com/dhj/actinium/resourcepack/color/ResourcePackColors.java)

光照图的尺寸和夜视行为需要分版本验收。本地接受高度 32 或 64 的图片，宽度可小于 16；32 行图按夜视强度提亮，64 行图按强度混合普通行和夜视行。这与旧 MCPatcher 的规则一致。G5 要求宽度至少为 16，夜视更新要求高度至少为 64。验收输入包括宽 15、高 32 的白天图，以及宽 16 的 32 行和 64 行图。后两者分别检查夜视时是否应用自定义图，以及夜视行的颜色。已有单元测试覆盖本地夜视混合；对照两套格式时还须从实际光照图更新入口检查最终结果。[光照图更新](../../src/main/java/com/dhj/actinium/resourcepack/color/ResourcePackColors.java) · [夜视测试](../../src/test/java/com/dhj/actinium/resourcepack/color/LightmapPaletteTest.java)

G5 在天气混合后将通道值截断为整数，本地使用四舍五入。设晴天图的红色通道为 0，雨天图为 255，降雨强度为 0.5、雷暴强度为 0、gamma 为 0，G5 的红色通道为 127，本地为 128。该差异只有一个色阶，可在补光照图回归时一起验证。已有天气测试检查了雷暴强度和通道隔离。[天气混合实现](../../src/main/java/com/dhj/actinium/resourcepack/color/LightmapPalette.java) · [天气测试](../../src/test/java/com/dhj/actinium/resourcepack/color/LightmapWeatherTest.java)

## 覆盖范围与剩余核对

| 功能组 | 已有证据 | 集中核对的剩余内容 |
| --- | --- | --- |
| CTM 方法与方块图层 | Continuity 基线注册的 25 个方法名和别名均能在本地注册代码找到。已有方向叠层、紧凑 CTM、玻璃板、Better Grass、自然纹理及 Better Glass 测试。[方法注册](../../src/main/java/com/dhj/actinium/resourcepack/ctm/client/CtmRuleTypes.java) | 逐方法对照默认材质、方向、连接状态、资源包优先级和多轮匹配；从现有测试提取已覆盖的组合。 |
| Forge CTM 模型与元数据 | 已有清单叠加、内置连接规则、物品预览、六面裁切、破坏粒子与重载的入口测试。[模型测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/CtmModelsTest.java) | 同向混合模型的细分、各纹理类型的数量要求，以及模型内联覆盖与全局元数据组合。 |
| 随机实体和容器 GUI | 已有方块实体、马匹、村民职业、名称、染色、出生条件和 NBT 等测试。[实体与容器记录](resource-pack-features.md) | 先核对文件发现和跨包优先级，再按实体、方块实体和容器类型核对条件适用范围。 |
| CIT、发光纹理、CEM | 已有 CIT 物品筛选、附魔、自动药水、模型选择、图集发光、CEM 模型与表达式测试。[测试目录](../../src/test/java/com/dhj/actinium/resourcepack) | 从 G5 的资源名和属性逐项对应到物品栏、手持、盔甲及实体入口，标记仅覆盖解析的用例。 |
| 自定义颜色、光照图、天空、动态光源 | 已有颜色调色板、天气光照图、天空渐变及动态光源定义的实现记录。[兼容记录](resource-pack-features.md) | 核对颜色键到实际调用方的对应关系，同场景切换天气、维度及资源包时的重载结果。 |
| 动画、表盘、字体、mipmap、全景、加载背景、语言 | 已有独立纹理动画、表盘、字体、背景和语言重载测试。[测试目录](../../src/test/java/com/dhj/actinium/resourcepack) | 逐项核对旧目录与新目录同时存在、同名资源跨包覆盖以及移除高优先级文件后的结果。 |

## 修复顺序

集中核对结束时，每个功能组应能列出上游条目、本地入口、匹配结果和验证场景。对已有实现但证据仅到解析层的条目，先补入口验证。通过自动化验证后仍依赖实际画面的项目进入实测清单。

已定位的差异可分三批验收。先处理改变有效包选图的文件发现和资源包身份判断；共享语法的默认值在修改前明确选择。再处理需要模型级信息的混合 CTM 几何，使用固定的世界模型与物品预览比对。最后集中处理无效配置的校验、日志及同包规则隔离。后续确认的新差异应补到对应功能组，并写明能区分两种行为的输入。
