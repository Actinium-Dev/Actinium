# 内置资源包功能

Actinium 内置 Continuity 和 MCPatcher 资源包功能。资源格式以 Continuity-For-Actinium `4281538`、Angelica `996fb54c` 和 OptiFine 1.12.2 HD U G5 为基线。旧 MCPatcher 的 Better Glass 已接入地形构建与绘制，CEM 自定义实体模型与动画接入实体、方块实体及其物品模型。

升级时先卸载独立 `continuity`。Actinium 从 `config/continuity.json` 导入开关，不改写原配置文件或已选资源包列表。资源包选择菜单中可单独启用默认连接纹理和玻璃板修复。CTM Mod 存在时由它处理 `.png.mcmeta` 等 CTM 元数据；CleanSkyboxes 存在时由它处理天空层。OptiFine 本体不属于此验证组合。

`Actinium-Connected-Textures.zip` 使用 Angelica 的默认连接贴图，覆盖普通玻璃、16 色染色玻璃及其玻璃板、书架和普通砂岩。从旧版默认包升级时，先删除 `resourcepacks/Actinium-Connected-Textures.zip`，再启动新版 Actinium 安装同名资源包。已选资源包顺序继续生效。

已启用的包提供规则时，Actinium 自动应用对应功能。视频设置的「资源包」页可按功能关闭，保存设置后重载资源。

旧玻璃板规则为匹配的原版玻璃板生成 MCPatcher 网格。透明玻璃板使用薄面，染色玻璃板保留 1/8 厚度和端面，兼容内置的玻璃板修复包。资源包提供自定义玻璃板模型时保留其几何。

随机实体以客户端首次收到实体时的位置和群系执行出生条件。村民子职业可从集成服务端读取；远程服务器未下发子职业时，只按客户端可用的职业信息匹配。`mcpatcher/line/fishingline.png` 和 `mcpatcher/line/lead.png` 由随机实体开关控制。

`optifine/random` 支持较新版 OptiFine 的 `blocks.N`。普通实体按当前脚下的方块匹配，方块实体按自身位置匹配。该属性沿用 CTM 的 `matchBlocks` 语法。例如在羊的规则中设置 `textures.1=2` 和 `blocks.1=minecraft:wool:color=red`，将羊从红色羊毛引到蓝色羊毛上，可检查纹理是否从编号 2 切回原图。[随机实体格式](https://github.com/sp614x/optifine/blob/master/OptiFineDoc/doc/random_entities.properties) · [实体与方块实体测试](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureSubjectsTest.java)

方块实体按自身坐标和方块元数据选择随机纹理。使用 `textures.1=1 2 4` 并提供编号 2 和 4 的箱子贴图时，位于 `(-3, 64, 11)` 的单箱朝北显示编号 4，朝南显示原图。将朝南的箱子移至 `(9, 65, -12)` 后显示编号 4。[箱子选图测试](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureSubjectsTest.java)

马匹按基础毛色查找随机实体规则。例如白马读取 `optifine/random/entity/horse/horse_white.properties`。规则选中编号 2 时使用 `horse_white2.png`，显式选中编号 1 时使用 `textures/entity/horse/horse_white.png`，两者都会替换整张合成纹理。没有规则命中时继续使用原版合成纹理，保留花纹和马铠。实机可给带花纹的白马装备马铠，再用命名牌切换名称条件，观察三种结果。[马匹选图测试](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureSubjectsTest.java)

CTM 的 `matchBlocks`、`connectBlocks` 和随机实体的 `blocks.N` 都按空白分隔方块选项，每个选项内的属性须同时满足。例如 `log:variant=oak:axis=x,z log:variant=spruce:axis=y` 匹配横放的橡木原木和竖放的云杉原木。实机可将两种原木各横放和竖放一次，检查四种组合中只有上述两种应用规则。[方块匹配测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/LegacyCtmPropertiesTest.java)

`optifine/random` 的 `nbt.N.<路径>` 匹配客户端实体或方块实体的 NBT。同一编号的条件必须全部满足。例如在羊的规则中设置 `textures.1=2`、`nbt.1.Color=raw:14b` 和 `nbt.1.CustomName=exists:false`，未命名的红色羊选用纹理 2，染成其他颜色或命名后继续检查下一条规则。信标可用 `nbt.1.x=range:(-16)-(-1)` 限制横坐标。路径支持嵌套键、列表下标、列表的 `count` 和末级 `*`，值支持精确匹配、通配符、正则、整数范围、存在性、原始 NBT 文本和 `!` 取反。[属性语法](https://github.com/sp614x/optifine/blob/master/OptiFineDoc/doc/cit_single.properties) · [选图测试](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureSubjectsTest.java)

容器 GUI 的 `professions` 和随机实体的 `professions.<序号>` 支持非负子职业编号。随机实体也支持 G5 的数字职业编号写法，例如 `6` 匹配职业编号 6，`6:2` 匹配其子职业 2。`farmer:0` 匹配客户端读到子职业为 0 的农民，命名空间职业也可使用 `test:merchant:0`。客户端尚未收到服务端子职业时，该值同样为 0。未知子职业名称或负编号会记录错误并跳过对应规则。[GUI 规则测试](../../src/test/java/com/dhj/actinium/resourcepack/gui/ContainerGuiTest.java) · [随机实体规则测试](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java)

`optifine/random/entity` 的 `name.<序号>` 与容器 GUI 共用 G5 名称值匹配，支持 Java 转义和跨行通配符。忽略大小写时，先将配置与名称转换为小写再匹配。前导 `!` 在名称值匹配中被去除，例如 `!pattern:Ash*` 匹配以 `Ash` 开头的名称。名称缺失时跳过该规则。`mcpatcher/mob` 的前导 `!` 沿用取反处理。[名称匹配](../../src/main/java/com/dhj/actinium/resourcepack/PackNameMatcher.java) · [目录包回归](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java)

`optifine/random/entity` 的 `heights`、`health`、`dayTime` 和 `moonPhase` 支持逗号与空白分隔，倒序区间按较小端至较大端匹配，显式空列表匹配不到任何值。无效范围记录警告后忽略该属性，同条规则的名称等其他条件继续生效。`heights` 缺省或无效时读取 `minHeight`、`maxHeight`，默认边界为 0 和 256，显式空 `heights` 优先于这两个属性。高度区间支持负数，旧式单独边界属性要求非负整数。[范围解析](../../src/main/java/com/dhj/actinium/resourcepack/LegacyIntRange.java) · [实体选图回归](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java)

`optifine/random/entity` 的 `weather` 省略时匹配所有天气，显式空列表匹配不到任何天气。`clear`、`rain`、`thunder` 忽略大小写，列表包含未知词时记录警告并忽略整个天气条件。`baby` 去除首尾空白后接受大小写不敏感的 `true`、`false`，无效值记录警告并忽略该条件。同条规则的其他条件继续生效，例如 `weather.1=rain` 与 `baby.1=yes` 组合时仍要求雨天。实机待验证命名狼在晴雨切换和成年、幼年状态下的选图，以及 F3+T 后修改条件的更新。[目录包选图回归](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java)

`optifine/random/entity` 按实体类型应用专用条件。`professions` 约束村民，`collarColors` 约束狼，`baby` 约束活体实体。例如羊匹配同时带职业、项圈和年龄条件的规则时，只检查年龄。项圈条件要求狼已驯服，颜色名忽略大小写，使用 1.12.2 的 `silver` 等名称。显式空颜色列表匹配不到任何狼，含未知颜色的列表会记录错误并跳过整条规则。`colors` 扩展继续按羊毛、羊驼地毯等实际颜色匹配。[条件匹配](../../src/main/java/com/dhj/actinium/resourcepack/entity/RandomTextureRules.java)

2026-11-30，随机实体补齐条件的类型适用范围和项圈颜色校验。153 项规则测试及 3 项实际实体入口测试通过，覆盖全部原版项圈颜色、空值与无效列表、多个条件组合，以及狼、羊、掉落物和信标的选图。实机待验证野狼与驯服狼、项圈染色、羊的成年与幼年状态，以及为掉落物或方块实体配置活体专用条件后的纹理选择。[规则测试](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java) · [实体入口测试](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureSubjectsTest.java)

`optifine/random/entity` 的 `textures` 与 `skins` 列表支持 `0` 和 `1` 指向原始纹理，重复编号保留各自的权重位置。例如 `textures.1=0-2` 配合 `weights.1=0 0 9` 只选择编号 2。列表中的无效词、倒序区间或溢出整数逐项记录警告并跳过，其余有效编号继续参与选择。有效编号引用缺失 PNG 时跳过整条规则。2026-11-30，新增 27 项回归，覆盖编号与权重位置、极大范围的缺图检查、目录包重载及移除规则。实机待验证原图与变体混合、修改权重后执行 F3+T，以及补入缺失 PNG 后规则恢复。[纹理选取回归](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java)

`optifine/random/entity` 的 `weights` 与纹理编号共用整数列表解析，接受带正号的整数和区间。无效词和溢出整数逐项记录警告并跳过，例如 `weights.1=0 2147483648 6 0` 按 `0 6 0` 分配权重。缺项按有效权重的整数平均值补齐，全零权重记录警告并选择首张纹理。区间只展开到本规则的纹理数量。2026-11-30，新增 24 项回归，覆盖正号、无效项、补齐、全零、较大累计权重，以及目录包中的实际选图。实机待验证修改带正号或混合无效项的权重后执行 F3+T，以及同条规则的名称条件继续生效。[权重解析与选图测试](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java)

2026-11-30，随机实体职业筛选补齐 G5 的数字职业编号。任意非负编号都按村民的数值职业 ID 匹配，包含 Forge 新增职业；可附加逗号分隔的子职业编号。负编号和超出整数范围的编号会记录警告并跳过对应规则。回归覆盖扩展职业编号、子职业、正号和无效编号。[规则测试](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java)

扩展纹理开启时，独立纹理按 MCPatcher 的目录规则使用 mipmap，层数受游戏 mipmap 设置和图像尺寸限制。实体等纹理默认启用，GUI、字体、天空、物品和表盘图层默认关闭。可用 `mipmap.properties` 按路径覆盖默认规则。方块与物品共用原版图集，`textures/atlas/blocks.png` 或旧 `terrain.png` 的规则应用于整个图集。

天空规则显式设置 `fade=false` 时全天显示，允许省略全部渐变时间。显式 `fade=true` 使用 MCPatcher 的余弦曲线，由 `startFadeIn`、`endFadeIn`、`endFadeOut` 确定，并在乘天气权重后限制亮度。省略 `fade` 时沿用 G5 的分段线性曲线和 `startFadeOut`。两种上游对省略 `fade` 的配置采用不同默认曲线，旧 MCPatcher 包需要添加 `fade=true` 来选择原曲线。该规则同时适用于 `mcpatcher/sky` 和 `optifine/sky`。`fade=false` 与天数条件组合时，每个循环日从世界时间 0 tick 开始。

天空混合支持九种命名方式、`color` / `none` 别名及两个十进制 OpenGL 因子。显式 `fade`、太阳与月亮配置、烟花配置，以及别名和数字写法使用 MCPatcher 的独立 alpha 混合因子 `ONE, ONE_MINUS_SRC_ALPHA`。其余天空层沿用 G5 的两因子混合，RGB 与 alpha 共用所选因子。`replace` 将亮度乘入纹理 alpha，MCPatcher 模式使用 `alpha > 0.01`，G5 模式沿用调用方的 alpha 阈值。

自定义天空在原版绕 Y 轴旋转 `-90°` 后绘制，随后应用光影包的太阳轨迹角度和原版天体旋转。当前维度只要加载了有效 `sky*.properties` 层，就按 G5 规则关闭原版星星，天空层处于时段或天气条件外时也执行该规则。

## Forge 1.12.2 资源加载兼容

2026-12-06，用户在 Windows 的 `crl_t` 实例中验证通过。报告环境为 Minecraft 1.12.2、Forge
14.23.5.2864、Java 8、fastutil 7.1.0 和 Gson 2.8.0。实测产物
`Actinium-beta-0.1.1-86d54afd3.jar` 基于提交 `86d54afd3`，包含本节记录的 Gson 修复，
SHA-256 为 `7b312db0dea1ea0b98d0a360d84ea5f08a0f84c3f1d71bc666263132531313a6`。

资源包索引在解包旧格式资源包、读取目录或 ZIP 路径时，曾调用 Cleanroom 提供的
`LegacyV2Adapter.getUnadaptedPack()` 和 `AbstractResourcePack.getResourcePackFile()`。
Forge 1.12.2 缺少这两个方法，资源加载会抛出 `NoSuchMethodError`。现在通过 AT 开放
`LegacyV2Adapter.pack` 和 `AbstractResourcePack.resourcePackFile`，直接读取字段。
发布包使用对应的 SRG 字段名 `field_191383_a` 和 `field_110597_b`。

CTM 逻辑加载随后因 Gson 2.8.0 缺少静态 `JsonParser.parseReader(Reader)` 而中断。
资源包配置、CTM 和 CEM 解析统一使用实例 `JsonParser.parse(Reader)`。该版本的
`deepCopy()` 为包内访问，CTM 覆盖数据和 CEM 继承数据改用 `JsonCopies` 递归复制对象与数组，
保留不同模型之间的数据独立性。

`./gradlew check build --no-daemon --no-parallel --max-workers=1` 通过。Forge 加载回归通过
移除测试环境中的两个 Cleanroom getter 验证字段访问。`testLegacyGson` 使用 Gson 2.8.0
执行真实 CTM 加载和 CEM 继承入口，验证内置与资源包自定义逻辑、外部 JPM 以及嵌套数据独立性。
发布 Jar 的 50 个 Gson 成员引用均已核对为 Gson 2.8.0 中可公开访问的成员。

### CTM 规则引用的贴图缺失

在 Cleanroom 0.6.13-alpha 和 Actinium `beta-0.2.3` 下，资源包缺少
`mcpatcher/ctm/random/cloth/11.png` 时，加载器仍将零帧贴图交给图集拼接。
`TextureMap.finishLoading` 上传第 0 帧时抛出 `IndexOutOfBoundsException`，客户端启动中断。

Forge 1.12.2 的 `TextureMap.loadTexture` 在自定义加载器返回 `true` 时跳过拼接。
重定向贴图读取失败时，Actinium 记录错误并返回 `true`。随机纹理规则选到缺图时跳过这次替换。
[回归测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/LegacyCtmPropertiesTest.java)覆盖缺图时的返回值。
FCL 实机待验证原资源包组合下的启动和 F3+T 重载。

## 四种资源包格式的代码覆盖

以下记录对应合并提交 `4ddab3720`，由资源包分支 `9d584293d6ae` 合入 `main` 的 `140749f91`。2026-11-29 完成合并后的代码复核，`./gradlew check --no-daemon` 通过，包含自动化测试、分发包结构、Forge 加载、shader 依赖与模块边界检查。

启动时，`Actinium` 注册地形、物品、颜色、实体、天空、HD 纹理、加载背景、主菜单全景和容器 GUI 的重载模块。已有代码处理连接纹理、方块图层、Better Grass、自然纹理、CIT、发光贴图、随机实体、自定义颜色与光照图、天空、动画、字体、按维度加载背景、主菜单全景和自定义容器界面。内置动态光源在初始化时另行注册资源重载监听器。下表记录能从上下游代码对应到具体资源文件的差异。[模块注册](../../src/main/java/com/dhj/actinium/Actinium.java) · [动态光源初始化](../../src/main/java/com/dhj/actinium/render/dynamiclights/DynamicLights.java)

| 对照版本 | 资源包写法 | 当前分支的行为 |
| --- | --- | --- |
| OptiFine 1.12.2 HD U G5 | `assets/minecraft/optifine/lang/<语言>.lang` | 原版语言加载后，按资源包优先级从低到高合并译文。每个包先读取 `en_us.lang`，再读取所选语言，例如 `ru_ru.lang`。同一包中的俄文可覆盖英文，高优先级包中的英文也可覆盖低优先级包中的俄文。支持 UTF-8 和带位置编号的格式占位符。[语言重载测试](../../src/test/java/com/dhj/actinium/resourcepack/PackLanguagesTest.java) |
| OptiFine 1.12.2 HD U G5、MCPatcher 路径 | `mcpatcher/sky/world<维度>/sky<N>.properties`，同时支持 `optifine/sky` | 支持六面天空、时段与天数循环、天气、群系及排除条件、高度和空间平滑。小数 `speed` 按 G5 的正午边界推进累计旋转，群系与高度取实体脚下位置，`transition` 使用实时时钟。支持命名空间、相对路径、扩展目录和旧纹理前缀。[天空规则与绘制](../../src/main/java/com/dhj/actinium/resourcepack/sky/ResourcePackSky.java) |
| MCPatcher Fancy Dial | `mcpatcher/dial/clock.properties`、`compass.properties`，同时支持 `optifine/dial` | 支持从 `source.0` 或 `source.1` 起的连续图层、缩放与镜像、偏移、旋转速度和初始角度。九种命名混合方式、`color` / `none` 别名及数字因子按上游 OpenGL 公式合成，使用 `alpha > 0.01`。按目标纹理尺寸生成 64 张时钟帧和 32 张指南针帧，由原版模型属性选择。包优先级相同时选择 `optifine` 配置。[分层绘制](../../src/main/java/com/dhj/actinium/resourcepack/hd/HdDial.java) · [图集加载](../../src/main/java/com/dhj/actinium/resourcepack/hd/DialSprite.java) |
| OptiFine 1.12.2 HD U G5、MCPatcher | `mcpatcher/anim/*.properties` 和 `optifine/anim/*.properties` | 独立纹理动画支持按目标宽度双线性缩放源图、帧重排、逐帧时长和 RGBA 插值。`skip=0/1` 每 tick 插值，较大值按计数倍数更新，帧切换始终上传。支持命名空间、相对路径、`~/`、`assets/minecraft/` 与旧绝对路径。独立纹理及 mipmap 动画均应用红蓝立体转换。[加载](../../src/main/java/com/dhj/actinium/resourcepack/hd/HdTextureAnimation.java) · [帧播放](../../src/main/java/com/dhj/actinium/resourcepack/hd/HdAnimation.java) |
| OptiFine 1.12.2 HD U G5、MCPatcher | `mcpatcher/font/*.png` 与相邻 `.properties`，同时支持 `optifine/font` 和 `textures/font` | 已支持非负小数字宽 `width.<glyph>`、`offsetBold` 和 `blend=true/on/false/off`。普通与批处理绘制共享小数度量，测量、裁剪、换行和粗体间距对应实际绘制。Unicode 页面可独立替换，重载同步 `glyph_sizes.bin`。同一路径的属性按包优先级继承，同优先级纹理按 `optifine`、`mcpatcher`、`textures` 选择。[字体加载](../../src/main/java/com/dhj/actinium/resourcepack/hd/HdFont.java) · [文本布局](../../src/main/java/com/dhj/actinium/resourcepack/hd/HdFontLayout.java) |
| OptiFine 1.12.2 HD U G5 | `optifine/cem/*.jem` 及其引用的 `.jpm` | 已支持 G5 注册的实体与方块实体模型名称、顺序继承、外部模型、替换与追加部件、盒体与逐面 UV、sprite、嵌套部件、独立纹理及动画表达式。资源包页提供独立开关和中、英、俄、日文翻译。[加载与模型绑定](../../src/main/java/com/dhj/actinium/resourcepack/cem/CemPack.java) · [动画表达式](../../src/main/java/com/dhj/actinium/resourcepack/cem/CemExpressionCompiler.java) |
| OptiFine 1.12.2 HD U G5 | `optifine/gui/container/*.properties` | 已支持 14 种原版容器、默认与逐纹理映射、名称模式、群系和高度、大小箱子、陷阱箱、圣诞箱、末影箱、信标等级、村民职业与子职业、马匹与投掷器种类、潜影盒及羊驼颜色。按包优先级与文件名选取首条匹配规则，骑乘时打开马匹背包使用窗口绑定的实体。资源包页提供独立开关及中、英、俄、日文翻译。[规则加载](../../src/main/java/com/dhj/actinium/resourcepack/gui/ContainerPack.java) · [容器与纹理入口](../../src/main/java/com/dhj/actinium/resourcepack/gui/ResourcePackGuis.java) |
| OptiFine 1.12.2 HD U G5 | `optifine/natural.properties` | 已支持 `2`、`4`、`F`、`2F`、`4F`，按方块坐标与面方向稳定选择旋转和翻转。裁切 UV 保留旋转，仅应用规则允许的翻转。CTM 替换结果优先，普通面与仅追加叠层的基础面应用自然纹理。资源包页提供独立开关。[规则与变换](../../src/main/java/com/dhj/actinium/resourcepack/ctm/NaturalTextures.java) |
| OptiFine 1.12.2 HD U G5 | `optifine/gui/background<N>/` | 已支持 `background0` 至 `background99` 的六面全景、默认全景参与的权重选择、全局与目录配置、`blur1/2/3` 和两层渐变颜色。每次资源重载选择一次，由扩展纹理开关控制。[资源选择](../../src/main/java/com/dhj/actinium/resourcepack/gui/ResourcePackPanorama.java) · [绘制](../../src/main/java/com/gtnewhorizons/angelica/render/PanoramaRenderer.java) |
| OptiFine 1.12.2 HD U G5 | `optifine/gui/loading/background<维度>.png` 与同目录的 `loading.properties` | 已支持按目标维度选择背景，覆盖地形下载、工作进度界面和世界加载进度条。支持 `scaleMode=fixed/full/stretch`、`scale`、`center` 及 `dim<维度>.*` 覆盖，由扩展纹理开关控制。[资源与绘制入口](../../src/main/java/com/dhj/actinium/resourcepack/gui/ResourcePackLoadingScreens.java) |
| OptiFine 1.12.2 HD U G5 | 已加载模组命名空间下的 `optifine/dynamic_lights.properties`，其中的 `entities` 和 `items` 指定光源亮度 | 已接入各资源命名空间的 `.properties`，支持 0 至 15 级物品与精确实体类型亮度。JSON 支持任意命名空间和嵌套目录新增文件。两种格式按资源包优先级选择，同优先级下 `.properties` 优先。规则重载后整体替换，移除文件后恢复内置行为。[资源读取入口](../../src/main/java/com/dhj/actinium/render/dynamiclights/rules/PackLightDefinitions.java) · [资源规则查询](../../src/main/java/com/dhj/actinium/api/dynamiclights/ItemLightSources.java) |
| OptiFine 1.12.2 HD U G5 | 标准 `method=overlay` 省略 `layer` | 已补齐默认 `CUTOUT_MIPPED`，同时应用于 `overlay_*` 方法。显式 `layer` 覆盖默认值。[叠层属性](../../src/main/java/com/dhj/actinium/resourcepack/ctm/client/properties/overlay/StandardOverlayCtmProperties.java) |
| 旧 MCPatcher，以 Angelica `996fb54c` 的移植为对照 | Better Glass 的 `renderPass` 和 `mcpatcher/renderpass.properties`，CTM 规则的 `weight`，以及省略 `tiles` 的连续编号贴图 | `weight` 在 `prioritize` 和包优先级相同的规则中从高到低应用，同权重按资源名排序。`mcpatcher/` 规则省略或留空 `tiles` 时，从同目录 `0.png` 起连续发现图片，在缺号或图片读取失败处停止。Better Glass 支持六种阶段名称、旧数字写法与 `renderpass.properties`。`backface` 使用双面 cutout 并写入深度，`overlay` 保留基础面，在透明场景之后追加绘制，支持混合方式、光照、染色和背面剔除设置。[阶段设置](../../src/main/java/com/dhj/actinium/resourcepack/ctm/BetterGlass.java) · [本地属性解析与排序](../../src/main/java/com/dhj/actinium/resourcepack/ctm/client/properties/BaseCtmProperties.java) · [上游规则](https://github.com/GTNewHorizons/Angelica/blob/996fb54c/src/main/java/com/prupe/mcpatcher/ctm/TileOverride.java) |
| Forge ConnectedTexturesMod 1.12 | 纹理旁的 `.png.mcmeta`，以及模型 JSON 内的 `ctm_version: 1` 和 `ctm_overrides` | 已支持纹理元数据、`proxy`、清单声明的连接逻辑，以及模型内按 `tintindex` 指定的纹理字符串或内联元数据。模型覆盖可省略 `texture`，支持父模型和重贴图变量，保留原模型几何、变换、UV lock 与动画。物品预览按纹理类型选取贴图区域并应用亮度。检测到 `ctm` 或 `ctm_vintage` 时，由独立模组处理 CTM 格式。[模型加载](../../src/main/java/com/dhj/actinium/resourcepack/ctm/CtmModels.java) · [模型变换与烘焙](../../src/main/java/com/dhj/actinium/resourcepack/ctm/CtmModel.java) · [上游模型解析](https://github.com/Chisel-Team/ConnectedTexturesMod/blob/8b4f74a575e3eb4bb93cea359b31759c61a04da0/src/main/java/team/chisel/ctm/client/model/parsing/ModelParserV1.java) |
| Continuity 上游 `1.20.1/dev`，`e283f6e5` | `overlay_horizontal`、`overlay_vertical`、`overlay_horizontal+vertical`、`overlay_vertical+horizontal`，以及别名 `overlay_h+v`、`overlay_v+h` | 已补齐六个方法名。方向叠层默认按方块面的方向连接，显式 `orient` 可覆盖；组合方法检查次轴及其斜角邻居。追加面保留独立图层、染色与标准朝向 UV，支持 `<skip>`、`<default>` 和缺失贴图跳过。[本地方法注册](../../src/main/java/com/dhj/actinium/resourcepack/ctm/client/CtmRuleTypes.java) · [上游方法注册](https://github.com/PepperCode1/Continuity/blob/e283f6e5ba2972d943be28809d80061974f0a6c4/src/main/java/me/pepperbell/continuity/client/ContinuityClient.java) |

OptiFine 资源包的路径、属性语法和配置示例可查阅官方文档和 OptiDocs。表中各项记录 Actinium 在 Minecraft 1.12.2 上的支持情况，Better Glass 的 `renderPass` 使用旧版 MCPatcher 的阶段定义。[OptiFine 官方资源包文档](https://github.com/sp614x/optifine/tree/master/OptiFineDoc/doc) · [OptiDocs](https://optifine.readthedocs.io/)

### CTM Vintage 自定义连接规则

在 Minecraft 1.12.2 上单独安装 Actinium 时，纹理的 `.png.mcmeta` 可直接引用 `ctm:ctm`、`ctm:optifine_full` 和 `ctm:optifine_full_3tile`。资源包可用 `assets/ctm/ctm_logic/<名称>.json` 覆盖对应的内置定义。新增类型须在所属命名空间的 `ctm.json` 中声明。同一命名空间下各资源包声明的名称合并加载，每个名称使用优先级最高的定义文件。自动化测试覆盖了三种内置规则各自的 256 种邻接组合，以及底层声明被顶层定义覆盖、中间层清单损坏时其余清单仍能加载的情况。[规则加载](../../src/main/java/com/dhj/actinium/resourcepack/ctm/TerrainCtmModule.java) · [模型与资源包测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/CtmModelsTest.java)

地形面按邻接条件选择输出。`faces` 指定方块面上的几何区域，裁切后使用该输出指定的纹理和 UV。经典 CTM 和 `eldritch` 在纹理中线处分割局部模型面，完全位于一个象限的面保留原有覆盖范围。回归测试检查了自定义区域在六个朝向上的顶点边界，以及局部面只跨一条中线时的输出。[裁切实现](../../src/main/java/com/dhj/actinium/resourcepack/ctm/client/ctm/QuadClipper.java) · [几何与 UV 测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/CtmModelsTest.java)

自定义规则的物品预览使用第一个输出指定的纹理和 UV。模型的粒子纹理对应同一条纹理元数据时，方块破坏粒子也从该区域取样。实机待验时可将地形输出和默认输出设为两种颜色，分别观察放置后的方块、物品栏和破坏粒子，再更换默认输出并按 `F3+T` 重载。[默认输出与预览](../../src/main/java/com/dhj/actinium/resourcepack/ctm/client/ctm/CtmQuadProcessor.java) · [粒子取样](../../src/main/java/com/dhj/actinium/resourcepack/ctm/client/ctm/CtmParticleSprite.java)

### 缺少贴图的模型面

第三方模型可以返回没有贴图的 `BakedQuad`。连接纹理按染色索引匹配局部规则或查询物品贴图规则时，
直接读取空贴图的名称会抛出空指针异常。`CtmBakedModel` 保留这种面和原有顺序，继续为其他面匹配规则。

快速区块构建在写入顶点后还会为当前区块登记动画贴图。缺图面已经有模型提供的位置和 UV，
[快速渲染器](../../src/main/java/com/dhj/actinium/render/terrain/compile/pipeline/VintageBlockRenderer.java)
照常提交它的四个顶点，只在贴图存在时查询动画信息。

[模型测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/CtmModelsTest.java)核对原列表、物品面的方向、
染色索引、UV 和重复查询。[区块测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/MissingSpriteMeshProbe.java)
在 1.12.2 的隔离开发环境中启用内置 CTM，用一个北面缺图、南面经 CTM 代理替换为动画贴图的模型调用
`VintageBlockRenderer.renderModel`。测试比较编码器收到的北面位置和 UV、南面的替换 UV、两个面的顶点数、
区块动画列表和物品模型查询结果。

资源包只要有一条生效的自然纹理规则，未被 CTM 替换的原面就可能在写入网格前进入
[自然纹理处理](../../src/main/java/com/dhj/actinium/resourcepack/ctm/NaturalTextures.java)。
开发环境中，JDK 的 `Map.copyOf` 返回的规则表在查询空键时抛出空指针异常。
缺少贴图时直接返回原面，让其他面继续执行自然纹理或 CTM 规则。
区块测试同时加载 `optifine/natural.properties` 中的 `stone=F`，先检查石头面的 UV 确实翻转，
再验证缺图面和 CTM 替换面的输出。

2026-12-23，在 Minecraft 1.12.2、Outlands 2026.12.11-2 的开发环境和重映射发行包上完成离屏回归。
测试用 IndustrialCraft 2 2.8.188-ex112 的 `BasicBakedItemModel.createQuad` 生成北面的空贴图面，
南面使用 Modernity Adjunct f3-1.3 的天根木书架纹理、代理和横向连接规则。在内存区块中通过
`ItemBlock.placeBlockAt` 放置石头并为它提供上述混合模型。快速构建的顶点送入离屏绘制，
物品栏通过 `RenderItem.renderItemIntoGUI` 绘制。东侧增加相邻方块后，南面切换到预期的连接纹理，
北面和物品栏两面保持原样。四张 128 × 128 画面逐像素通过，未报告 GL 错误。
该场景单独加载模型代码和纹理资源，未启动完整整合包。

### 缺少粒子贴图的方块模型

Avaritiaddons 1.12.2-1.9 的无限箱使用 `builtin/entity` 模型，没有声明粒子贴图。
在 Cleanroom 0.6.13-alpha 中，创造模式破坏箱子时，`BlockModelShapes.getTexture` 从模型得到空值。
连接纹理规则直接读取贴图名会导致事件 2001 抛出空指针异常。Xaero 地图查询方块颜色也会经过这个入口。

模型没有粒子贴图时，连接纹理规则保留空值，让 `ParticleDigging` 沿用自身的纹理坐标。
[模型回归测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/CtmModelsTest.java)在同一组规则下检查空值、匹配贴图和未匹配贴图。
实机可在创造模式放置并破坏无限箱，再检查普通方块和连接纹理方块的破坏粒子。

## 实测清单

容器规则的 `large`、`trapped`、`christmas`、`ender` 接受大小写不敏感的 `true` 和 `false`。无效值会记录警告并跳过对应条件。例如 `large=yes` 与 `trapped=true` 并用时，大小陷阱箱都显示指定纹理，普通箱子保留原纹理。[箱子纹理选择测试](../../src/test/java/com/dhj/actinium/resourcepack/gui/ContainerGuiTest.java)

容器 GUI 的 `name` 按显示名称匹配。`name=!ipattern:Secret*` 会移除前导 `!`，匹配以 `Secret` 开头的名称，忽略大小写。通配符可匹配换行。缺少显示名称的容器会跳过这条规则。[容器名称测试](../../src/test/java/com/dhj/actinium/resourcepack/gui/ContainerGuiTest.java)

每个维度的天空层从 `sky1.properties` 开始连续编号。只有 `sky1` 和 `sky3` 时显示第一层；另一资源包提供 `sky2.properties` 后，重载即可显示到第三层。配置存在但纹理缺失时仅跳过该层。MCPatcher 的 `sky.properties`、`sky0.properties`、太阳与月亮独立加载。[天空层重载测试](../../src/test/java/com/dhj/actinium/resourcepack/sky/SkyLayerTest.java)

连接纹理按方块实体的自定义名称匹配。Actinium 在 `mcpatcher/ctm` 使用 G5 的名称语义：读取属性后再解析 Java 转义，前导 `!` 会被移除，随后按正向条件匹配。例如 `name=!ipattern:ore*` 匹配名为 `Ore Box` 的箱子。`optifine/ctm` 沿用 Continuity 语义，`name=!Ore` 匹配字面名称 `!Ore`。未命名的方块实体会跳过名称规则。[命名箱子面片测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

`method=random` 在 `mcpatcher/ctm` 按 OptiFine G5 的顺序读取权重。`tiles=0-2` 配合 `weights=0 1 0` 只显示贴图 `1`，权重全零时显示首张贴图。缺项按已给权重的整数平均值补齐。在 `optifine/ctm` 中，Continuity 会跳过零值，同一配置下三张贴图均可出现。权重区间最多展开到规则的贴图数。[随机贴图选取测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

`random` 和 `overlay_random` 均接受 `randomLoops=0` 至 `9`。`mcpatcher/ctm` 中大于 9 的有效整数会使整条规则失效，负数及无法解析的值使用默认值 0。`optifine/ctm` 中超出范围的整数使用默认值 0。[随机规则加载测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

`mcpatcher/ctm` 按 G5 的面方向、X、Z、Y 顺序生成随机种子，再执行 `randomLoops` 指定的散列次数。对于 `tiles=0-16`，坐标 `(5, 70, 8)` 的南面在默认设置下选中贴图 `8`，使用 `symmetry=all` 和 `randomLoops=9` 时选中贴图 `3`。`optifine/ctm` 使用 Continuity 的坐标算法。[坐标选图测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

`mcpatcher/ctm` 中的 `linked=true` 让竖直相连的同类方块按柱底坐标选图。柱子跨越区段时，区块构建线程从快照读取下方柱底。拆掉柱中一格后，上半段改为按断口上方的坐标选图；补回同种方块后恢复。`optifine/ctm` 沿用 Continuity 向下最多两格的选择范围。实机可用各张贴图颜色不同的 `random` 规则，检查跨越多个区段的石柱。[跨区段拆除与恢复测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

`mcpatcher/ctm` 的 `repeat` 和 `overlay_repeat` 按实际方块面选择网格坐标，`symmetry=all` 和 `orient` 均不改变投影。普通 `repeat` 显式指定 `symmetry=opposite` 时采用 MCPatcher 的对面分组，`overlay_repeat` 始终使用 G5 的实际面方向。`optifine/ctm` 保留 Continuity 的 `symmetry` 与 `orient`。[负坐标与六面选图测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

`tiles` 和 `matchTiles` 中的 `~/` 与 `/` 指向规则所属命名空间下的 `mcpatcher/` 或 `optifine/` 目录。旧版 G5 规则也接受 `/~/`。例如，`assets/example/mcpatcher/ctm/walls/rule.properties` 中的 `tiles=~/ctm/shared/brick.png` 使用 `assets/example/mcpatcher/ctm/shared/brick.png`，后续规则可用同一路径匹配该贴图。[路径重定向与多次匹配测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

地形 CTM 首次替换单张贴图后，后续 `matchTiles` 规则最多再替换三次。例如五条规则依次输出 `a`、`b`、`c`、`d`、`e` 时，最终显示 `d`。两条规则循环引用时同样在第四轮结束。[规则链与循环引用测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java) · [Continuity 上游实现](https://github.com/PepperCode1/Continuity/blob/e283f6e5ba2972d943be28809d80061974f0a6c4/src/main/java/me/pepperbell/continuity/client/model/CtmBakedModel.java)

区块构建时，多条 CTM 规则会检查同一个面，过去每次检查都从贴图名构造 `ResourceLocation`。现在每个构建线程按贴图对象缓存解析结果，CTM 和标准叠层共用该缓存。弱引用键允许旧图集的贴图在资源重载后被回收。回归测试检查同一线程跨规则和多轮匹配时每张贴图只读取一次名称，并验证方块条件和命名空间仍能区分匹配结果。[贴图匹配测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainPackRulesTest.java)

`mcpatcher/ctm` 的 `ctm_compact` 在首轮拆分基础面片后，每个子面片按自己的贴图独立匹配后续三轮规则。资源包可以分别替换边缘和连接处的贴图。旧版紧凑规则只在首轮参与匹配。[紧凑面片规则链测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

连接纹理的 `biomes` 支持群系注册名、旧显示名和 G5 的 `Nether` 别名。旧 MCPatcher 的 `mcpatcher/ctm` 还支持 `biomes=Extreme Hills, Ice Plains` 这样的逗号列表，空值表示不限群系。`!Nether minecraft:plains` 会排除下界和平原，未知名称会记录警告并保留列表中的有效项。[群系面片选择测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

旧 MCPatcher 的 `mcpatcher/ctm` 支持省略高度区间的一端。例如 `heights=-64,192-` 匹配 Y=0 至 64 和 192 至 255，包含端点。非空列表优先于 `minHeight` 和 `maxHeight`，列表为空时读取这两个边界。旧格式中颠倒上下限会匹配不到方块。`optifine/ctm` 保留 Continuity 的有符号高度和 `..` 区间写法。[地形高度选择测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

连接纹理的 `faces` 和 `orient=state_axis` 支持 1.12.2 原木及石英柱的方块状态。横放时，`faces=top` 匹配 X 轴的西端或 Z 轴的北端，`bottom` 匹配另一端，`sides` 匹配其余四面。竖放柱体、全树皮原木与非柱形石英仍以世界上方为顶面。[地形规则面片测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

旧 MCPatcher 的全局 CIT 设置优先读取 `mcpatcher/cit.properties`。启用的资源包均未提供该路径时，才读取 `mcpatcher/cit/cit.properties`。选出的旧格式文件与 `optifine/cit.properties` 按包优先级选择，同包优先使用 OptiFine 配置。旧格式规则扫描会跳过名为 `cit.properties` 的文件。[双资源包重载测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java)

G5 的 CIT 高光按物品附魔列表的顺序绘制，每个不同的附魔 ID（0 至 255）取一条候选规则。候选规则按 `layer` 升序、`weight` 降序、目录名和文件名排序。首条规则条件失配时跳过该 ID。不同 ID 即使选中相同图层或同一张纹理，也分别以全强度绘制。Actinium 同时加载两种目录时，先绘制受 `cap` 和 `method` 控制的旧 MCPatcher 图层，再绘制 G5 高光。[多重附魔目录包测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java) · [混合绘制测试](../../src/glIntegrationTest/java/com/dhj/actinium/resourcepack/item/CitGlintGLTest.java)

G5 的 CIT 高光使用所选 PNG 的宽度计算纹理坐标。物品沿 X 轴滚动，两轴按宽度的一半缩放；穿戴盔甲时沿 Y 轴滚动，横纵轴分别按宽度的 1/8 和 1/16 缩放。两种绘制均支持 `rotation`、负 `speed` 和三秒滚动周期。重载不同宽度的同名贴图后会重新计算缩放。[目录包重载测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java) · [离屏矩阵测试](../../src/glIntegrationTest/java/com/dhj/actinium/resourcepack/item/CitGlintGLTest.java)

旧 MCPatcher 的 CIT 盔甲高光支持成对设置 `armorScaleX` 和 `armorScaleY`，允许负数镜像和零缩放。省略或只提供一个分量时，默认横向比例为 1，纵向为 0.5。高光 PNG 某一边小于当前资源包铁甲第一层的对应边时，该轴再乘以两者的尺寸比。手持同一装备使用物品高光坐标。[资源包重载测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java) · [离屏纹理矩阵测试](../../src/glIntegrationTest/java/com/dhj/actinium/resourcepack/item/CitGlintGLTest.java)

旧 MCPatcher 的 CIT 高光支持 `blend=color`（overlay）、`blend=none`（replace）以及两个十进制 OpenGL 混合因子。数字写法按指定因子混合 RGB，并单独使用 `ONE, ONE_MINUS_SRC_ALPHA` 混合 alpha。例如 `774 771` 与命名方式 `multiply` 的 RGB 因子相同，淡化时数字写法只调整 RGB，命名方式同时调整 RGB 和 alpha。`optifine/cit` 遇到未知混合名称时记录警告并使用 `add`。[离屏高光测试](../../src/glIntegrationTest/java/com/dhj/actinium/resourcepack/item/CitGlintGLTest.java)

旧 MCPatcher 的附魔高光先按 `cap` 选择图层，再用匹配的附魔等级计算强度。`average` 按等级总和分配亮度，`layered` 按最高等级缩放。例如锋利 I 和耐久 III 各匹配一个可淡化图层时，`average` 的强度分别为 25% 和 75%。`replace` 始终全强度且不计入分母。`cycle` 按各层时长和 `fade` 计算正弦淡化。[多层附魔回归测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java)

CIT 全局配置 `cit.properties` 逐项读取高光设置。`method`、`cap` 或 `fade` 格式错误时，仅该项使用默认值，日志记录属性和文件位置。若图层 1、3、5 同时命中且 `cap=2`，则依次绘制 3 和 5。配置中其他有效设置（包括 `useGlint=false`）继续生效。[多图层目录包测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java)

旧 MCPatcher 的 `mcpatcher/cit` 支持用 `type=overlay` 声明附魔高光，与 `type=enchantment` 共用纹理、附魔条件和图层设置。`optifine/cit` 使用 G5 的 `type=enchantment`。[目录包高光选择测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java)

CIT 的默认纹理在 `mcpatcher/cit` 中依次取非空的 `source`、`texture`、`tile`，在 `optifine/cit` 中依次取已声明的 `texture`、`tile`、`source`。旧格式还支持 `source.<名称>`、`texture.<名称>`、`tile.<名称>`。同一目标有多个别名时，Actinium 按上述顺序选择。盔甲可用完整纹理路径限定命名空间，例如 `source.textures/models/armor/iron_layer_1.png` 匹配原版铁甲第一层。[目录包盔甲图层测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java)

CIT 的 `hand=main` 适用于主手、物品栏、掉落物及穿戴装备。`hand=off` 仅在副手绘制时匹配，第一和第三人称均按实体惯用手判断。未知 `hand` 值会记录警告，其余条件继续参与选择。可为同一物品设置两张不同的主副手纹理，在左惯用手下交换物品，再检查物品栏与地面上的纹理。[目录包与绘制上下文测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java)

CIT 的 NBT 条件按目录解释。在 `mcpatcher/cit` 中，数值按标签类型比较，字节值 1 可以匹配 `001`。路径中间的 `*` 可遍历列表或复合标签，字符串通配模式支持反斜杠转义。在 `optifine/cit` 中，`*` 在路径末尾遍历子标签，`count` 读取列表长度，条件值支持 Java 转义和前导 `!` 取反。整数颜色可用六位小写十六进制精确匹配，通配模式按十进制匹配整数。[目录包盔甲纹理选择测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java)

CIT 附魔条件对普通物品读取 `ench`，对附魔书读取 `StoredEnchantments`。`optifine/cit` 分别检查 ID 和等级，两条附魔可以各满足一个条件。该目录中的 `type=enchantment` 需要 `enchantmentIDs`。`mcpatcher/cit` 按 ID 累加重复附魔的等级，只指定 `enchantmentLevels` 时检查等级总和。实机可用锋利 I、耐久 III 的剑验证：指定锋利和等级 3 时，G5 规则命中，旧 MCPatcher 规则跳过；旧规则单独指定等级 4 时命中。[附魔条件测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitConditionsTest.java) · [目录包高光选择测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java)

CIT 的 `damage` 和 `stackSize` 支持倒序闭区间，`n-` 的另一端为 65535。两个目录都允许省略条件。G5 和旧 MCPatcher 对空值与百分比的处理不同，Actinium 按目录选择：`optifine/cit` 的显式空值匹配不到物品，损伤百分比在应用非零 `damageMask` 后计算；`mcpatcher/cit` 的空值忽略该条件，百分比直接取原始损伤值，最高为 100%。[目录包匹配测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java)

CIT 的 `items` 和旧名 `matchItems` 可混用物品注册名、数字 ID 和包含端点的数字区间，区间允许倒序。未知物品会记录警告，列表中其余物品继续匹配。显式空列表不选择任何物品。省略列表时，普通物品与盔甲规则按配置文件名推断物品，鞘翅规则默认选择原版鞘翅。[目录包选择测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java)

显式 `fade` 的 MCPatcher 天空层支持负转速，旋转角由当日天体角度和 `speed` 计算。`rotate=false` 时跳过速度和轴的读取。省略 `fade` 的 G5 天空层使用跨日累计小数角度，负速度会使该层失效，轴无效时记录警告并使用默认轴。两种格式均支持 `axis` 的三个分量。实机可用带方向标记的贴图，分别检查静止层和 `speed=-0.5` 的旧格式层。[资源加载与旋转测试](../../src/test/java/com/dhj/actinium/resourcepack/sky/SkyLayerTest.java)

容器的 `heights` 与信标的 `levels` 支持逗号、空白和倒序区间端点。例如 `levels=0,4-2` 匹配等级 0、2、3、4。显式空列表匹配不到任何值。格式错误会记录配置文件及属性名，并仅忽略该属性。目录包测试按信标位置和等级验证最终选中的 GUI 纹理。[信标范围测试](../../src/test/java/com/dhj/actinium/resourcepack/gui/ContainerGuiTest.java)

容器 GUI 的 `biomes` 支持旧群系名、`Nether` 和排除列表。未知名称会记录警告，其余群系条件继续生效。目录包测试验证 `biomes=unknown Nether` 在下界选择专用熔炉纹理，在平原继续匹配下一条规则。实机可分别在两个维度打开熔炉并重载资源包核对。[容器纹理选择测试](../../src/test/java/com/dhj/actinium/resourcepack/gui/ContainerGuiTest.java)

随机实体的 `biomes.N` 与天空的 `biomes` 在重载时按注册名、旧显示名或 `Nether` 别名解析。随机实体按出生群系匹配，`IcePlains`、`IceFlats` 和 `minecraft:ice_flats` 都可选中冰原。`!` 取排除列表，普通空列表不匹配任何群系。未知名称记录警告，其余名称继续参与匹配。[随机实体群系回归](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java)

随机实体的 `health.N` 使用 G5 的整点生命值。当前与最大生命值先分别取整数，再计算百分比。例如生命值 10.9、上限 20.1 匹配 `health.1=10` 和 `health.1=50%`。非 `EntityLiving` 实体按 0 匹配，方块实体按 -1 匹配，显式空范围匹配不到任何值。可用受伤生物在整数边界前后的纹理变化做实机验证。[生命值条件回归](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java)

随机实体的眼睛、项圈等叠层优先读取自己的配置，缺失时从同一命名空间和资源目录读取父纹理配置。每层使用自身的 PNG 编号验证规则。例如基础层只有 `wolf3.png`、眼睛层只有 `wolf_eyes2.png` 时，共用的两条规则可分别选中编号 3 和 2。移除所有配置后，每层按自己的变体列表选择。目录包测试覆盖两种目录的父规则、子规则覆盖和配置移除。实机可切换资源包并按 F3+T，检查眼睛或项圈是否随规则更新。[随机纹理测试](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java)

两种目录均允许 `_eyes`、`_collar`、`_tame`、`_angry`、`_fur`、`_shooting` 和 `_invulnerable` 继承主体配置。`optifine/random` 还允许 `_armor` 和 `_exploding` 继承，`mcpatcher/mob` 还允许 `_overlay` 继承。低优先级包中仍有图层专用配置时，优先使用该配置。移除它后，支持继承的图层读取主体配置，其他图层按自身的编号变体选图。

随机实体按配置所在目录解释 `weights.N`。在 `optifine/random` 中，`0-2` 展开为三个权重 `0 1 2`，缺项按已给权重的整数平均值补齐，全零时选规则中的首张纹理。在 `mcpatcher/mob` 中，缺项按 1 补齐，所有权重相等或全零时按变体数取模选择。G5 也能读取旧目录，遇到两种上游计算结果相异的配置时，Actinium 为旧目录选择 MCPatcher 行为。目录包回归覆盖这两种来源的范围、等权、全零与缺项配置。[随机实体权重测试](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java)

天空层的 `heights` 和 `days` 接受逗号、空白或两者混用。省略属性时匹配全部值，显式空列表匹配不到任何值。某个范围格式错误时，按 G5 行为记录警告并忽略该属性，另一项条件继续生效。高度范围保留 Actinium 已支持的负数写法。[高度与循环日测试](../../src/test/java/com/dhj/actinium/resourcepack/sky/SkyLayerTest.java)

天空规则按 G5 逐词读取天气条件。`weather=clear snow` 会记录未知词 `snow` 并保留晴天条件。省略 `weather` 时默认为晴天，显式空列表或全部为未知词时，天空层仍加载，所有天气下亮度均为零。非正的 `transition` 会在实时时钟下一次推进时直接应用新的群系与高度匹配结果。可用该混合天气规则切换晴天和雨天，再用负过渡时间跨越群系边界验证。[资源模块测试](../../src/test/java/com/dhj/actinium/resourcepack/sky/SkyLayerTest.java)

2026-11-29，修正自定义天空绘制入口早于原版 Y 轴旋转的问题，恢复六面贴图相对于世界方向的朝向，并补齐存在自定义天空层时隐藏原版星星的条件。独立 JVM 使用真实 1.12.2 `RenderGlobal` 字节码同时应用天空与 Iris 的生产 Mixin，验证天空位于第四次旋转之后、光影太阳轨迹旋转之前，星光亮度经过资源包条件处理，太阳和月亮的混合包装继续调用 Iris redirect。Minecraft Dev 的目标检查通过。实机待验证标注东南西北的静态天空、带倾斜太阳轨迹的光影、天空层非活动时段的星星、资源包移除与 F3+T。[联合注入测试](../../src/test/java/com/dhj/actinium/test/sky/SkyMixinProbe.java)

2026-11-29，天空混合补齐 `color` / `none` 和数字因子，修正 `replace` 未随亮度变化的 alpha，以及混合目标 alpha 固定使用 `ONE, ZERO` 的差异。真实资源模块回归覆盖天空、太阳和烟花配置的混合选择。26 项离屏 OpenGL 测试通过 GLSM 固定管线着色器验证实际 RGBA、亮度与 alpha 阈值、混合状态保存恢复及绘制异常后的恢复。实机待验证日出日落的半透明天空、多层叠加、太阳与月亮、烟花，并交叉切换光影和 SDL-GPU 后端。[资源模块回归](../../src/test/java/com/dhj/actinium/resourcepack/sky/SkyLayerTest.java) · [离屏混合回归](../../src/glIntegrationTest/java/com/dhj/actinium/resourcepack/sky/SkyBlendGLTest.java)

2026-11-29，天空渐变补齐 `fade=false` 的无时段规则和显式 `fade=true` 的 MCPatcher 余弦曲线。旧曲线保留秒级时间精度和帧插值，先乘天气权重再截取亮度，避免雨天的平台期过暗。自动化回归覆盖全天显示、跨午夜、日循环、雨量、负亮度、超出 1 的原始强度、秒字段、帧插值，以及 ZIP 包内无时段规则的实际加载。实机待验证晴雨切换时的旧天空亮度、无渐变全天层、日循环边界与 F3+T。[渐变回归](../../src/test/java/com/dhj/actinium/resourcepack/sky/SkyFadeTest.java) · [资源模块回归](../../src/test/java/com/dhj/actinium/resourcepack/sky/SkyLayerTest.java)

2026-11-29，自定义天空修正小数转速在清晨跨天时跳变、条件读取眼睛高度、空间渐变按游戏 tick 线性推进，以及雷雨权重重复乘雨量的问题。补齐 `ExtremeHills`、`IcePlains`、`Nether` 等旧群系名、`!` 排除列表、瞬时淡入淡出和省略 `startFadeOut` 时的重叠修正。资源模块测试覆盖正午与跨天旋转连续性、空间平滑反转、天数循环、天气组合、目录包与 ZIP 优先级、路径与资源移除，以及外部天空模组存在时保留烟花设置。裸文件名优先选择 G5 的命名空间根目录文件，缺失时选择 MCPatcher 的配置相邻文件；绝对路径沿用动画模块的根目录优先规则。实机待验证慢速天空经过正午、跨群系与高度边界、雨转雷暴、暂停后恢复和 F3+T。[规则回归](../../src/test/java/com/dhj/actinium/resourcepack/sky/SkyLayerTest.java) · [渐变时段回归](../../src/test/java/com/dhj/actinium/resourcepack/sky/SkyFadeTest.java)

2026-11-29，独立纹理规则在缺少 `mipmap.properties` 时原先返回空值，使默认启用的实体纹理也关闭 mipmap。现在缺省配置发布完整默认规则，显式 PNG 规则继续覆盖目录默认值。真实资源模块回归覆盖缺省配置、目录包与 ZIP 优先级、共享图集规则、包移除后恢复默认过滤。实机待验证无 `mipmap.properties` 的实体纹理远景，以及切换扩展纹理、mipmap 层数和资源包后的过滤状态。[规则与加载测试](../../src/test/java/com/dhj/actinium/resourcepack/hd/HdMipmapRulesTest.java)

2026-11-29，Fancy Dial 修正图层 Y 偏移与旋转方向、`add` / `dodge` 混合差异和半透明 RGB 计算，并按目标物品 PNG 的尺寸及动画元数据生成图像。自动化回归验证相对路径和旧前缀、目录包与 ZIP 优先级、资源移除、零缩放与负缩放、alpha 阈值，以及资源模块注册的全部 96 帧与原版模型 JSON 的对应关系。13 组离屏 OpenGL 绘制覆盖混合方式、非等比缩放、镜像、旋转与偏移，CPU 生成图像与 framebuffer 每通道误差最多 1。实机待验证主副手、物品栏、掉落与展示框的时间和朝向，切换资源包与 F3+T 后确认图集更新。[行为测试](../../src/test/java/com/dhj/actinium/resourcepack/hd/HdDialTest.java) · [离屏绘制测试](../../src/glIntegrationTest/java/com/dhj/actinium/resourcepack/hd/HdDialGLTest.java)

Fancy Dial 支持包作者工具 `debug.<图层>=true` 和 `outputFrames=<数量>`。方向键调整调试图层的偏移，数字键盘 2/8 调整纵向缩放，4/6 调整横向缩放，乘号键恢复初始参数，每次按下调整 0.01 并记录日志。`outputFrames` 按实际拼接尺寸导出一整圈的帧条，在游戏目录写入 `custom_clock.png` 或 `custom_compass.png`，每次资源重载导出一次。

2026-11-29，包作者工具回归覆盖按键边沿、组合键优先级、调试图层选择、参数恢复、导出尺寸与帧顺序，以及重复 tick 和资源重载后的文件覆盖。离屏 OpenGL 新增普通与红蓝立体模式的图集区域更新及三级 mipmap 像素验证，表盘离屏测试共 15 项。生成帧的 mip 数组原先只有第 0 级，原版 `TextureUtil.generateMipmapData` 访问下一层时越界；现在在 `DialSprite.generateMipmaps` 中按请求层数扩展数组，首次加载和调试重绘共用该入口。实机待验证按键调整与日志、导出 PNG、开启 mipmap 后的 F3+T，以及 OpenGL、光影模式和 SDL-GPU 下的重绘。[工具与导出测试](../../src/test/java/com/dhj/actinium/resourcepack/hd/HdDialEditorTest.java)

2026-11-29，自定义动画回归覆盖不同宽度与非方形源图、双线性采样、重排与逐帧时长、插值间隔、游标重置、目录包与 ZIP 优先级、重叠区域选择、目标纹理覆盖和资源移除。以 `/` 开头的路径优先采用 MCPatcher 的命名空间根目录文件，文件缺失时采用 G5 的扩展目录写法。离屏 OpenGL 验证普通纹理和 mipmap 纹理在红蓝立体模式开关下的首帧、插值帧和下一帧像素，并确认目标矩形外的内容及远级 mipmap 更新。实机待验证 GUI、实体与天空的独立动画纹理，切换资源包和 F3+T 后确认动画重新播放。[资源加载回归](../../src/test/java/com/dhj/actinium/resourcepack/hd/HdTextureAnimationTest.java) · [离屏上传测试](../../src/glIntegrationTest/java/com/dhj/actinium/resourcepack/hd/HdAnimationGLTest.java)

2026-11-29，HD 字体按 G5 的 alpha 阈值、图像尺寸和空格公式计算默认度量，允许超过单元宽度的字距，字形绘制范围保持 G5 的固定 UV。布局使用绘制采用的 `offsetBold`，修正 G5 部分测量和裁剪入口固定增加 1 像素的差异。目录包与 ZIP 回归覆盖相邻属性、命名空间、优先级、无效参数和资源移除。独立测试进程对普通、批处理两条真实 `FontRenderer` 路径验证 Mixin 转换、小数字距、格式、换行、零字宽、空格、强制 Unicode、俄文字形和短读资源流。离屏 OpenGL 验证半透明像素、嵌套调用异常后的混合状态恢复，以及批处理入队后保留 `blend=off` 调用方状态与 `blend=on` 混合因子。[入口回归](../../src/test/java/com/dhj/actinium/test/font/HdFontProbe.java) · [混合绘制测试](../../src/glIntegrationTest/java/com/dhj/actinium/resourcepack/hd/HdFontDrawingGLTest.java) · [批处理状态测试](../../src/glIntegrationTest/java/com/gtnewhorizons/angelica/client/font/FontBlendStateGLTest.java)

字体实机待验证聊天、告示牌、书本和附魔台文字，使用带小数字宽、半透明边缘和自定义俄文 Unicode 页的资源包，切换强制 Unicode 并执行 F3+T。分别确认 OpenGL、光影模式和 SDL-GPU 下的字距、阴影、粗体、裁剪及资源移除后的恢复。

2026-11-29，CEM 自动化回归覆盖目录包和 ZIP 的跨包 JPM 引用、顺序继承、部件替换与追加、嵌套名称、动画赋值顺序、表达式类型和短路、共享平滑状态、逐面 UV、镜像 sprite 与不同绘制比例，以及渲染器继承缓存的安装和恢复。离屏 OpenGL 验证所有注册模型及渲染器构造、共享羊毛和末地水晶模型、头颅模型、动画与矩阵顺序、子部件异常后的矩阵恢复、眼睛叠层和嵌套纹理恢复。新增注入与访问字段按 1.12.2 源码核对，泛型方法及眼睛层调用通过字节码签名测试验证。[模型测试](../../src/test/java/com/dhj/actinium/resourcepack/cem/CemModelTest.java) · [表达式测试](../../src/test/java/com/dhj/actinium/resourcepack/cem/CemExpressionTest.java) · [离屏测试](../../src/glIntegrationTest/java/com/dhj/actinium/resourcepack/cem/CemModelsGLTest.java)

CEM 使用 G5 的模型名称和部件名称。`partial_ticks` 保持 G5 的零值行为，`swing_progress` 使用当前绘制的插值时间。显式 `smooth` ID 在同一资源快照内共享，资源重载后重建。`sheep_wool.jem` 的整体纹理按 G5 作用于羊的实体基础纹理，羊毛部件可使用自己的局部纹理。方块实体 JEM 的整体纹理应用于该模型的根部件，破坏叠层保留破坏纹理。末地水晶的整体纹理接入模型绘制前的首次纹理绑定，光束使用独立的绑定调用。实机待验证幼年与成年实体动画、羊毛染色、船桨、水晶底座与整体纹理、大小箱子与头颅物品、局部发光及眼睛叠层，并交叉切换实体批处理、光影和 SDL-GPU。切换资源包开关与 F3+T 后检查模型和原版渲染器恢复。

2026-11-29，方向叠层补齐后的自动化回归覆盖方法注册、邻块与斜角选择、基础面保留、多叠层图层与染色、旋转 UV、特殊贴图标记、局部几何和资源重载。实机待验证的场景包括旋转模型上的水平与垂直叠层、组合条带连接拐角，以及远距离默认 mipmap 叠层。[行为测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

2026-11-29，MCPatcher 规则回归覆盖目录包与 ZIP 的连续贴图发现、跨包取图、缺号与损坏图片停止、显式 `tiles` 顺序、有符号极值权重及实际资源模块的规则选择。OptiFine G5 在 `ConnectedProperties.isValid` 入口要求显式非空 `tiles`，自动发现按旧 MCPatcher 路径启用。实机待验证同方块的不同权重规则，以及只提供 `0.png` 的旧 `fixed` 规则。[行为测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/LegacyCtmPropertiesTest.java)

2026-11-29，动态光源回归覆盖 `.properties` 的物品与实体亮度、无效条目、燃烧优先级、规则移除，以及目录包和 ZIP 中新增 JSON 的发现和跨格式包优先级。实机待验证持有与掉落木棍的 15 级光源、关闭光灵箭亮度，以及 F3+T 后原光斑刷新。[行为测试](../../src/test/java/com/dhj/actinium/render/dynamiclights/DynamicLightRulesTest.java)

2026-11-29，自然纹理回归覆盖五种配置、裁切与完整 UV、面方向与三轴坐标、顶点属性保留、CTM 替换与叠层、目录包和 ZIP 优先级、开关及重载缓存。实机待验证大面积石头的稳定随机旋转、矩形贴图的翻转，以及快速方块渲染与 Forge 模型路径的一致性。[行为测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/NaturalTexturesTest.java)

2026-11-29，加载背景回归覆盖三种缩放模式的实际顶点与 UV、居中、逐维度配置、无效参数、目录包和 ZIP 覆盖、稀疏维度 ID 及规则移除。Minecraft Dev 的 1.12.2 Mixin 校验通过。实机待验证进入单人世界、远程登录、跨维度传送和工作进度界面的背景、文字与进度条。[行为测试](../../src/test/java/com/dhj/actinium/resourcepack/gui/LoadingBackgroundTest.java)

2026-11-29，主菜单全景回归覆盖目录包与 ZIP 优先级、默认全景的权重、超过 int 范围的总权重、全局与目录配置、无效参数、全零权重及规则移除。离屏 OpenGL 使用 NVIDIA GeForce RTX 5070 Laptop GPU，以 G5 的逐采样绘制和模糊顺序为对照，验证 `blur1=0/1/16/64/100` 及 `blur2=0/1/3/5`、`blur3=0/1/3` 的最终纹理，逐像素一致。GLSL 编译链接通过，两处渐变调用已核对 1.12.2 字节码。实机待验证菜单渐变、资源重载后的选择和 SDL-GPU 绘制。[行为测试](../../src/test/java/com/dhj/actinium/resourcepack/gui/PanoramaTest.java)

2026-11-29，CTM 模型回归覆盖按面隔离、父模型上的多个源纹理、字符串与内联元数据优先级、重贴图变量、旋转、代理与资源重载、模型规则独立发布、功能开关，以及物品预览 UV 和亮度。自定义逻辑实际参与连接处理，单面更换纹理后保留目标层和亮度。实机待验证 Chisel 风格模型的世界连接、跨层面、物品栏和手持预览，以及 F3+T 后的模型更新。[行为测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/CtmModelsTest.java)

2026-11-29，全局 CTM 元数据补入最终物品模型。原处理入口只对模型内的 `ctm_overrides` 生成物品预览，普通模型引用的 `.png.mcmeta` 仅参与地形处理。现在全局规则按源纹理匹配物品四边形，保留模型局部覆盖的优先级，并处理视角替代模型。自动化回归覆盖 preview UV、Forge 顶点管线读取光照、普通物品格式转换、委托模型重复包装、proxy、快照隔离和规则移除。含光照数据的模型由 Forge 物品光照分段绘制，普通 UV 预览沿用 ITEM 格式。实机待验证只提供 `.png.mcmeta` 的方块在物品栏、主副手和掉落状态下的贴图与亮度，切换物品实例化与 F3+T 后复查。[物品包装](../../src/main/java/com/dhj/actinium/resourcepack/ctm/CtmBakedModel.java) · [行为测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/CtmModelsTest.java)

2026-11-29，容器 GUI 自动化覆盖 14 种容器的纹理映射、名称匹配、群系和高度、容器专用条件、职业规则、真实方块实体属性、目录包与 ZIP 优先级、首条匹配规则及资源移除。四处 Mixin 通过 Minecraft Dev 1.12.2 校验。实机待验证铁砧命名后的大小箱子、信标等级、各色潜影盒与羊驼地毯、交易界面、骑乘时打开马匹背包、创造模式页签，以及切换开关与 F3+T 后的纹理更新。[行为测试](../../src/test/java/com/dhj/actinium/resourcepack/gui/ContainerGuiTest.java)

2026-11-30，容器 GUI 规则保留全部目标纹理映射，缺失 PNG 由纹理加载器记录读取错误。同一规则中的有效映射继续生效，首条规则匹配后按其映射返回资源路径。目录包回归覆盖同条规则同时引用有效 PNG 和缺失 PNG，以及两条规则同时匹配时的选择结果。2026-12-01，资源索引改为保留同一路径在不同资源包中的规则副本；上层名称条件不匹配时，继续尝试下层规则。实机待验证缺图显示、同条规则的其他界面纹理、跨包条件和 F3+T 后补图恢复。[规则加载](../../src/main/java/com/dhj/actinium/resourcepack/gui/ContainerPack.java) · [行为测试](../../src/test/java/com/dhj/actinium/resourcepack/gui/ContainerGuiTest.java)

2026-11-29，Better Glass 自动化回归覆盖真实 CTM 规则的阶段选择、默认与显式阶段隔离、overlay 与基础面独立匹配、面限制、特殊贴图标记、紧凑 CTM 的空白分区、邻块面保留、目录包与 ZIP 优先级、旧属性名及移除后的恢复。14 项离屏 GL 测试验证 12 种混合写法的实际像素、shader 混合覆盖后的设置顺序、深度与剔除恢复、关闭 lightmap 时的白纹理绑定及释放。实机待验证玻璃正反面、相邻实体和雨雪、远景与水下雾效、资源重载、光影模式和 SDL-GPU，并交叉切换快速方块渲染与延迟构建。[规则测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/BetterGlassTest.java) · [离屏绘制测试](../../src/glIntegrationTest/java/com/dhj/actinium/render/terrain/BetterGlassPipelineGLTest.java)

在 Cleanroom OpenGL 和 Outlands SDL-GPU 上分别运行无光影模式与该后端支持的光影包。使用同一存档与资源包，同一场景分别启用和关闭快速方块渲染。选择用户已经安装的光影包，并记录具体版本。用同一版本的无规则资源包作为画面对照。

- **重载**：分别启用目录包、ZIP、服务端资源包，验证同名规则的优先级。切换资源包两次并重进世界，检查旧纹理、旧色图和物品网格均已失效。
- **地形**：并排放置玻璃、玻璃板、书架、砂岩以及跨区块边界的 `ctm_compact` 和 `overlay_*` 样例。交叉摆放并上下堆叠普通和染色玻璃板，检查连接臂、顶边和色调。为草方块、灰化土和草径各布置平地、斜坡与积雪场景，切换 Better Grass 的 `fast`、`fancy` 和多层草侧面。切换群系与光照，核对 `tintBlock`、自定义光照、图层覆盖、CTM 图集发光和 Bloom。将其中一个方块设为延迟构建，检查追加面在目标层出现一次。
- **物品与装备**：检查 GUI、主副手和掉落实体。覆盖损坏值、NBT、JSON 模型、附魔叠加、盔甲、鞘翅及最终模型的发光贴图；启用、关闭实例化分别对比。单独验证玻璃瓶及普通、喷溅、滞留药水的自动纹理，检查液体颜色和显式规则优先级。
- **颜色与随机纹理**：检查相邻群系的植物和水色、昼夜与雨雷光照、夜视和水下雾色。对普通石头应用固定色图，对格式化文本配置正文及阴影色，重载后检查已有旗帜和盾牌的染色。检查同一实体的基础纹理与叠层、随机画及方块实体，记录进出渲染距离前后的结果。检查鱼线和拴绳的纹理重复、宽度和弧度，确认画完线条后实体与后续透明物体仍正确显示。
- **天空与扩展纹理**：验证晴雨交替、日出日落、七天循环、太阳与月亮、烟花混合和动画帧时长。检查 Unicode 字体贴图、普通字体小数字宽、时钟和指南针，并在资源重载后复查。比较远距离独立纹理、动画的 mip 层和共享图集开关。

需要记录后端、光影包版本、资源包和对应的可复现场景。通过后再更新兼容矩阵与发布记录。
