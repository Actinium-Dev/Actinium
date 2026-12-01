# 1.12.2 资源包差异审计

本地代码基线为 `ebd61d522`。OptiFine 对照 Minecraft 1.12.2 HD U G5，旧 MCPatcher 对照 Angelica `996fb54c` 的移植。Forge CTM 分别对照 ConnectedTexturesMod `8b4f74a5` 的经典格式与 CTM Vintage `97216406` 的自定义规则。Continuity 对照 `1.20.1/dev` 的 `e283f6e5`，检查可在 1.12.2 表达的资源配置。已经引入的新版扩展（例如随机实体的 `blocks.N`）单独保留。已实现功能和测试见[资源包兼容记录](resource-pack-features.md)。

## 已定位的行为差异

以下用例由代码对照得出，供修复前建立回归测试。表中区分了能改变有效资源包结果的差异、两套格式的默认值冲突，以及只影响错误配置的差异。

| 范围 | 上游与本地行为 | 验收输入与观察点 |
| --- | --- | --- |
| 随机实体，基础纹理名称以数字结尾（已修复） | 加载器遍历文件名末尾的数字，向每个存在的基础纹理登记对应的变体编号。[资源发现](../../src/main/java/com/dhj/actinium/resourcepack/entity/RandomTexturePack.java) | 目录包同时提供 `part.png`、`part1.png` 和变体 `part12.png`。前两个基础纹理分别显式指定编号 12 和 2，两者均选到 `part12.png`。[目录包测试](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java) |
| 随机实体，无属性文件时的编号范围 | `optifine/random` 从 2 探测到 11，每找到一张图就将上限增加 1。显式规则仍可指定范围外的编号。`mcpatcher/mob` 当前保留扫描到的全部编号；旧 MCPatcher 在第一个缺号处停止，G5 读取同一目录时允许跳号。[资源发现](../../src/main/java/com/dhj/actinium/resourcepack/entity/RandomTexturePack.java) | 新目录中只有 12 号图时，使用基础纹理或旧目录中的有效规则。加入 11 号图后，12 号进入随机池，14 号仍在范围外。移除 11 后，显式 `textures.1=12` 仍选中 12 号图。[目录包回归](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java) |
| Forge CTM，同一批世界模型面混用多种纹理类型 | 每次 `getQuads` 返回的面共用该批纹理要求的最大细分数量。数量为 4 时，`pattern`、`random`、`normal` 和 `edges_full` 按方块坐标细分并保留纹理取样位置。[地形处理](../../src/main/java/com/dhj/actinium/resourcepack/ctm/TerrainPackRules.java) | 两个朝南的整面分别使用模型内联的经典 CTM 和旋转 90 度的 `pattern`，世界模型共输出 8 个面，四片 `pattern` 的中心顶点取样相同。单独提交 `pattern` 时输出 1 个面，混合模型的物品预览保留 2 个面。[模型回归](../../src/test/java/com/dhj/actinium/resourcepack/ctm/CtmModelsTest.java) |
| Forge CTM，混合模型中的普通纹理 | 同批经典 CTM 面要求四分时，无 `.mcmeta` 的普通面按其覆盖的方块区域细分。 | 局部面只跨过水平中点时输出两片，分别覆盖 U 坐标 2 至 8、8 至 14，保留原纹理和染色索引。单独提交该面或渲染物品预览时保留原四边形。[模型回归](../../src/test/java/com/dhj/actinium/resourcepack/ctm/CtmModelsTest.java) |
| Continuity，`resourceCondition` 的资源包身份（已修复） | 省略包名或写 `@default` 时，比较最高优先级资源提供者与原版默认包对象。`@programmer_art` 精确匹配提供者名称。目标资源缺失时，该项允许规则继续生效。[条件解析](../../src/main/java/com/dhj/actinium/resourcepack/ctm/client/properties/BaseCtmProperties.java) | 目录包测试覆盖同名第三方 `Default`、准确与近似的 `programmer_art` 名称、多个条件以及移除覆盖包后的重新判定。[资源包身份测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/client/properties/ResourceConditionTest.java) |
| Forge CTM，纹理元数据的数量校验（已修复） | 加载 `.png.mcmeta` 时按类型校验纹理总数，基础纹理占一张。代理按最终目标校验。模型直接内联的元数据仍按内联规则解析。[元数据加载](../../src/main/java/com/dhj/actinium/resourcepack/ctm/TerrainCtmModule.java) | 目录包测试覆盖 `pillar` 的不足、正确和多余数量，自定义规则的正确和多余数量，以及分别指向有效和无效目标的代理。错误规则跳过，同包有效规则继续加载。[加载回归](../../src/test/java/com/dhj/actinium/resourcepack/ctm/CtmModelsTest.java) |

两个随机实体目录均按不带前导零的十进制编号查找 PNG。当 `wolf.png` 和 `wolf0.png` 同时存在时，`wolf02.png` 只作为 `wolf0.png` 的 2 号图。为 `wolf.png` 写 `skins.1=2` 时，需要另提供 `wolf2.png`。[目录包回归](../../src/test/java/com/dhj/actinium/resourcepack/entity/RandomTextureRulesTest.java)

旧 MCPatcher 天空在省略 `fade` 时的默认曲线也与 G5 不同。当前实现选用 G5 曲线，旧包可显式写 `fade=true`。这是已有记录的兼容选择，与随机变体缺号规则一样，需要先明确共享语法的预期。[天空兼容记录](resource-pack-features.md)

### MCPatcher CTM 方法名与底面选图

`mcpatcher/ctm/` 的 `method` 忽略大小写，支持 `default`（`ctm`）、`static`（`fixed`）、`sandstone`（`top`）和 `pattern`（`repeat`）。目录包回归覆盖四种写法的地形选图。使用 `method=PaTtErN`、5×3 网格和 `symmetry=opposite` 时，坐标 `(-9, 11, -6)` 的南面选中 8 号贴图。可用带编号的贴图在游戏内核对。[规则加载](../../src/main/java/com/dhj/actinium/resourcepack/ctm/TerrainCtmModule.java) · [目录包回归](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

普通石块使用 `method=repeat` 时，Actinium 和 G5 都按 `(x, -z-1)` 选取底面贴图。Angelica 的 MCPatcher 移植按相邻方块的方向计算：`fixBottomFaceUV` 关闭时底面使用顶面的方向表，取 `(x, z)`；开启时使用底面的方向表，取 `(-x, z)`。以 `tiles=0-14`、`width=5`、`height=3` 为例，在 `(-9, 11, -6)` 从下方看石块，Actinium 的模型测试选中 11 号；按 Angelica 两种设置的公式分别得到 1 号和 4 号。实机对照时须记录该开关状态。[底面投影](../../src/main/java/com/dhj/actinium/resourcepack/ctm/client/processor/simple/RepeatSpriteProvider.java) · [六面选图测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

### CTM 单贴图随机规则

`mcpatcher/ctm/` 的 `random` 和 `overlay_random` 使用 `linked=true` 时，多张候选贴图需要区块构建保存方块列信息。将 `tiles=0-2` 改为 `tiles=7` 并重载，即使保留 `linked=true` 和原来的权重列表，也只选用 7 号贴图，新快照不再请求方块列信息。目录包回归在相隔 16 格的两个高度检查最终模型面：`random` 替换基础面，`overlay_random` 保留基础面并追加一个使用 7 号贴图的面。[重载与选图测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/TerrainOverlayMethodsTest.java)

### CIT 物品与模型

普通 CIT 规则已按格式排序。G5 先比较 `layer`（升序）和 `weight`（降序），再按目录和文件名选择。旧 MCPatcher 先比较权重，再按完整资源名选取。多个包提供同一路径时，加载高优先级包中的文件。两种格式的不同路径同时匹配且排序层与权重相同时，本地优先选择 `optifine/`。目录包测试覆盖盔甲纹理的层、权重、子目录顺序、跨包选择和同路径覆盖。[普通规则排序](../../src/main/java/com/dhj/actinium/resourcepack/item/CitModule.java) · [目录包测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java)

CIT 的 `model` 和 `model.<状态>` 已支持从模型根目录引用 `item/` 和 `block/`。显式写 `./item/` 时，从规则所在目录查找。目录包回归验证了同一条弓规则的三个引用：基础模型 `item/shared`、第一阶段拉弓的相对模型 `./item/shared`，以及第二阶段的 `block/charged.json`。实机待验弓在各拉弓阶段的显示结果。[模型路径解析](../../src/main/java/com/dhj/actinium/resourcepack/item/CitPaths.java) · [资源选择测试](../../src/test/java/com/dhj/actinium/resourcepack/item/CitItemFilterTest.java)

铁剑的 CIT 规则选用 `optifine/cit/blade.png` 时，可由上层包单独提供同目录的 `blade_glow.png`。离屏测试在同一图集上执行两次拼接：启用上层包时，检查发光图的像素及替换后的模型面所用的发光精灵；移除上层包后，模型面继续使用 `blade.png`，图集中的发光配对为空。实机待验：在暗处手持铁剑，切换上层包，观察发光区域是否随之变化。[图集与物品模型回归](../../src/glIntegrationTest/java/com/dhj/actinium/resourcepack/item/CitEmissiveReloadTest.java)

### 独立实体发光纹理

设置 `optifine/emissive.properties` 的 `suffix.emissive=_glow` 后，绑定 `example:textures/entity/coat.png` 会从当前资源包中查找同目录的 `coat_glow.png`。目录包测试覆盖基础纹理和发光图分属两个包、添加和移除发光图所在包，以及直接绑定 `coat_glow.png` 时跳过二次配对。实机待验：在暗处观察实体，按 F3+T 移除发光图后确认基础纹理仍正常显示。[资源配对](../../src/main/java/com/dhj/actinium/resourcepack/entity/IndependentEmissive.java) · [目录包回归](../../src/test/java/com/dhj/actinium/resourcepack/entity/IndependentEmissiveTest.java)

### 自定义颜色与光照图

旧包只放置 `assets/minecraft/mcpatcher/colormap/blocks/rock/stone.png`，也能为石头指定调色板。加载器按图片所属命名空间和文件名匹配方块，子目录名不参与匹配。若上层包通过 `blocks=minecraft:dirt` 和 `source=./rock/stone.png` 将这张图用于泥土，它只给泥土取色；移除上层包后恢复给石头取色。[方块调色板加载](../../src/main/java/com/dhj/actinium/resourcepack/color/ColorPackModule.java) · [目录包重载测试](../../src/test/java/com/dhj/actinium/resourcepack/color/ColorPaletteTest.java)

`palette.block.~/colormap/tiles.png=minecraft:stone` 按 `tiles.properties` 的设置给石头取色。上层包可以只提供这个属性文件：`format=fixed` 配合 `color=00ff00` 得到绿色，`source=./alternate.png` 从调色板所在目录查找替代图。目录包测试验证了这两种覆盖，以及移除上层包后恢复 `tiles.png` 的颜色。`optifine/color.properties` 要求键名引用的 PNG 存在；`mcpatcher/color.properties` 也允许直接引用固定颜色的 `.properties`，无需配图。[调色板加载](../../src/main/java/com/dhj/actinium/resourcepack/color/ColorPackModule.java) · [跨包取色测试](../../src/test/java/com/dhj/actinium/resourcepack/color/ColorPaletteTest.java)

`color.properties` 的 `egg.shell.<实体名>` 和 `egg.spots.<实体名>` 同时支持注册名及 1.12.2 的实体旧名。用 `egg.shell.PigZombie=112233` 和 `egg.spots.PigZombie=00ff00` 可分别修改僵尸猪人刷怪蛋的底色和斑点色。对同一图层，带命名空间的注册名优先，其次是省略命名空间的路径，最后是旧名。在 `.properties` 键中写完整注册名时，冒号须转义，如 `egg.shell.minecraft\:zombie_pigman=221100`。目录包回归使用实际刷怪蛋物品栈检查两层取色，并验证移除包后恢复原色。[颜色加载](../../src/main/java/com/dhj/actinium/resourcepack/color/ColorPackModule.java) · [刷怪蛋回归](../../src/test/java/com/dhj/actinium/resourcepack/color/ColorPaletteTest.java)

G5 的命名调色板还识别以下旧文件名：`pinecolor.png`、`birchcolor.png`、`swampgrasscolor.png`、`swampfoliagecolor.png`、`skycolor0.png`、`fogcolor0.png`、`underwatercolor.png`、`underlavacolor.png`、`redstonecolor.png`、`stemcolor.png`、`myceliumparticlecolor.png`。加载器已支持这十一项别名，主文件名优先。验收时可仅提供纯红的 `colormap/birchcolor.png`，检查白桦叶取色；再添加纯蓝的 `birch.png`，应选主文件。对两张图片各配一个同名属性文件，可同时检查属性是否来自实际选中的调色板。[颜色资源加载](../../src/main/java/com/dhj/actinium/resourcepack/color/ColorPackModule.java)

水粒子颜色键 `drop.water` 是 `particle.water` 的旧写法。加载器已将旧键映射到 `particle.water`，两个有效键同时出现时使用 `particle.water`。可在同一测试包中用白色水调色板排除水体染色干扰，单设 `drop.water=ff0000` 时检查粒子为红色，再增加 `particle.water=0000ff` 检查蓝色优先。[颜色属性筛选](../../src/main/java/com/dhj/actinium/resourcepack/color/ColorPackModule.java) · [粒子取色](../../src/main/java/com/dhj/actinium/resourcepack/color/ResourcePackColors.java)

基础光照图 `optifine/lightmap/world<N>.png` 至少需要 16 列。选中的图过窄时，加载器记录宽度和资源路径，该维度使用原版光照图。`mcpatcher/lightmap` 保留窄图支持。目录包回归覆盖同一维度的三次加载：优先选中的 15 列 OptiFine 图被跳过；替换为 16 列图后取到该图的颜色；移除该图后取到 15 列 MCPatcher 图的颜色。[加载回归](../../src/test/java/com/dhj/actinium/resourcepack/color/ColorPaletteTest.java)

开启夜视时，`optifine/lightmap` 直接使用第 33 至 64 行。高度不足 64 的图跳过本次夜视更新；当天气图也无法提供夜视颜色时，保留原版算出的像素。`mcpatcher/lightmap` 的 32 行图仍按夜视强度提亮，64 行图仍按强度混合普通行与夜视行。[光照图更新](../../src/main/java/com/dhj/actinium/resourcepack/color/ResourcePackColors.java) · [旧格式夜视测试](../../src/test/java/com/dhj/actinium/resourcepack/color/LightmapPaletteTest.java)

目录包测试使用红色晴天图和带蓝色夜视行的绿色雨图。晴雨各半时，普通视野混合红绿；夜视强度为 0.5 时，只有雨图提供夜视行，直接输出蓝色。将雨图缩到 15 列后，普通视野在半雨时使用晴天图，在全雨时保留原版像素；移除雨图后，全雨时也使用晴天图。实机待验：夜视药水临近结束时切换天气，核对颜色变化，并用 F3+T 验证增删雨图后的结果。[目录包测试](../../src/test/java/com/dhj/actinium/resourcepack/color/ColorPaletteTest.java)

天气光照图按晴天、雨天和雷暴权重混合，权重大于 `0.0001` 的图参与计算。只剩一张图时直接取其颜色，多张图混合时截断通道值。例如晴天与雨天的红色通道分别为 0 和 255，晴雨各半、无雷暴且 gamma 为 0 时，输出 127。缺少雨图时使用晴天图，缺少雷暴图时使用雨图。回归用例覆盖了两图和三图混合、缺图以及接近全雨时的单图取色。[天气混合实现](../../src/main/java/com/dhj/actinium/resourcepack/color/LightmapPalette.java) · [天气测试](../../src/test/java/com/dhj/actinium/resourcepack/color/LightmapWeatherTest.java)

光照图文件按维度编号选择，天气混合按维度类型判断。下界和末地始终使用各自的基础图。回归测试将基础图设为红色、雷暴图设为蓝色；雨量和雷暴强度均为 1 时，主世界输出蓝色，下界和末地输出红色。[维度取色测试](../../src/test/java/com/dhj/actinium/resourcepack/color/LightmapWeatherTest.java)

### CEM 部件继承与动画表达式

外部 `.jpm` 缺失、JSON 解析失败或根节点不是对象时，加载器记录引用方和文件路径，继续使用 `.jem` 中已定义的部件属性。目录包回归覆盖 `wolf.jem` 引用 `ear.jpm`：文件缺失或损坏时，头部和身体保留各自的位移；补回有效文件后，头部采用其中的 90 度旋转，位移仍取 `.jem` 的显式值。实机可在补回文件后按 F3+T 观察头部朝向。[外部模型读取](../../src/main/java/com/dhj/actinium/resourcepack/cem/CemDefinition.java) · [模型绑定回归](../../src/test/java/com/dhj/actinium/resourcepack/cem/CemModelTest.java)

同一份 JEM 的两个顶层部件可以使用相同的 `id`：两个部件都参与模型绑定，后续 `baseId` 继承首次定义。空 `id` 不参与继承；找不到 `baseId` 时，加载器记录警告，继续使用当前部件的显式属性，部件仍须提供或继承 `part`。狼模型回归覆盖头部追加两个同名部件、身体继承第一个部件的位移。实机可为两个头部部件设置不同大小的盒体，确认重载后两者均可见。[部件加载](../../src/main/java/com/dhj/actinium/resourcepack/cem/CemDefinition.java) · [模型绑定回归](../../src/test/java/com/dhj/actinium/resourcepack/cem/CemModelTest.java)

G5 实体动画的 18 个数值参数和 14 个布尔参数在本地均有对应名称。`partial_ticks` 在该版本求值为 0，`swing_progress` 才使用渲染帧的部分刻。方块实体模型仅解析部件属性和通用函数。部件的 `tx/ty/tz`、`rx/ry/rz`、`ox/oy/oz` 和 `sx/sy/sz` 均可读写；动画目标要求数值表达式。现有回归覆盖运算符优先级、条件短路、部件路径、负数取余和跨模型共享平滑编号。[实体参数](../../src/main/java/com/dhj/actinium/resourcepack/cem/CemRenderContext.java) · [模型绑定](../../src/main/java/com/dhj/actinium/resourcepack/cem/CemModel.java) · [表达式测试](../../src/test/java/com/dhj/actinium/resourcepack/cem/CemExpressionTest.java)

双参数 `min` 和 `max` 已按 G5 的浮点最值规则处理 NaN 和正负零。回归测试验证 `if(min(1,sqrt(-1)) == 1, 2, 3)` 返回 3，`1/min(0,-0)` 返回负无穷。三个及以上参数仍按顺序比较，`min(1,sqrt(-1),2)` 返回 1。[最值求值](../../src/main/java/com/dhj/actinium/resourcepack/cem/CemExpressionCompiler.java)

平滑时间已经过去时，`smooth` 直接取目标值。回归测试用同一个编号计算 `smooth(42,input,1)`，先输入 100000000，两秒后输入 1，结果精确等于 1。同一毫秒内再次改变输入时，沿用上次求值结果。[表达式回归测试](../../src/test/java/com/dhj/actinium/resourcepack/cem/CemExpressionTest.java)

### HD 独立纹理动画

下表的验收输入均可使用两帧颜色不同的源图和独立目标纹理。已有目录包和 ZIP 测试覆盖相对路径、命名空间、覆盖包移除、相交区域的选择和帧重排。[加载测试](../../src/test/java/com/dhj/actinium/resourcepack/hd/HdTextureAnimationTest.java) · [帧播放测试](../../src/test/java/com/dhj/actinium/resourcepack/hd/HdAnimationTest.java)

| 配置与验收输入 | G5 与旧 MCPatcher 的行为 | 当前分支 |
| --- | --- | --- |
| 默认帧时长 `duration=0`，或单帧 `duration.1=0`（已修复） | 两者都将对应时长提升到 1 tick。默认时长为 3、单帧值为非数字时，两者都让该帧使用 3 tick。 | 两个目录均通过两帧目录包的连续两周期测试。`optifine/` 接受带符号整数并将小于 1 的值提升到 1；`mcpatcher/` 的逐帧值只接受无符号十进制数字，无效时沿用默认时长。 |
| 省略目标坐标 `x`、`y`（已修复） | 旧 MCPatcher 使用左上角 (0, 0)，G5 要求显式指定两个坐标。 | `mcpatcher/anim` 中每个缺省坐标取 0；`optifine/anim` 要求两个坐标均存在。 |
| 下层包提供目标图，上层包只提供配置和源图 | G5 要求提供配置的包同时是目标纹理的实际提供者。旧 MCPatcher 通过当前资源栈找到目标纹理。 | 两个包提供同名 `optifine/anim` 配置时，使用目标图所在包的配置；若目标图被第三个无配置的包覆盖，则两份动画均跳过。`mcpatcher/anim` 仍允许上层包替换下层目标图的局部动画。目录包和 ZIP 测试覆盖添加与移除覆盖包。 |
| 将 4×6 源图缩至宽 2，每帧高 1 | G5 先用整数除法计算高宽比，缩放后高 2；旧 MCPatcher 先乘目标宽度再除源宽度，缩放后高 3。 | 将中央两行设为透明，`optifine/anim` 得到两个不透明帧，`mcpatcher/anim` 得到三个帧，中间一帧透明。像素测试同时检查水平方向的双线性取样。 |
| 两帧源图设置 `tile.0=2`、`tile.1=1`（已修复） | 旧 MCPatcher 将编号按源图帧数取余，得到 0、1。G5 保留编号，正向越界帧在上传时跳过，后续有效帧继续播放。 | `mcpatcher/anim` 对有效编号取余；`optifine/anim` 保留越界帧的时长，跳过涉及它的上传和插值。省略 `tile.0` 时，前者播放源图默认序列，后者可用 `tile.1` 单独替换第二帧。 |

`optifine/anim` 在资源快照发布时更新一次。若每帧时长为 2 tick 且关闭插值，重载时保留目标图原色，下一个纹理 tick 上传第 1 帧。`mcpatcher/anim` 在目标纹理加载后的第一次纹理 tick 上传第 0 帧。开启插值后，离屏测试覆盖普通纹理和两级 mipmap，分别在红蓝立体模式开启和关闭时读取插值结果。实机可用绿色目标图和红、蓝两张源帧核对 F3+T 前后的显示顺序。[播放入口](../../src/main/java/com/dhj/actinium/resourcepack/hd/ResourcePackHd.java) · [帧游标](../../src/main/java/com/dhj/actinium/resourcepack/hd/HdAnimation.java) · [像素回读](../../src/glIntegrationTest/java/com/dhj/actinium/resourcepack/hd/HdAnimationGLTest.java)

## 覆盖范围与剩余核对

| 功能组 | 已有证据 | 集中核对的剩余内容 |
| --- | --- | --- |
| CTM 方法与方块图层 | Continuity 基线注册的 25 个方法名和别名均能在本地注册代码找到。已有方向叠层、紧凑 CTM、玻璃板、Better Grass、自然纹理及 Better Glass 测试。[方法注册](../../src/main/java/com/dhj/actinium/resourcepack/ctm/client/CtmRuleTypes.java) | 逐方法对照默认材质、方向、连接状态、资源包优先级和多轮匹配；从现有测试提取已覆盖的组合。 |
| Forge CTM 模型与元数据 | 已有清单叠加、内置连接规则、物品预览、六面裁切、破坏粒子、混合模型细分与重载的入口测试。[模型测试](../../src/test/java/com/dhj/actinium/resourcepack/ctm/CtmModelsTest.java) | 实机检查混合面接缝处的纹理和光照，继续核对各纹理类型与内联覆盖的组合。 |
| 随机实体和容器 GUI | 已有方块实体、马匹、村民职业、名称、染色、出生条件和 NBT 等测试。[实体与容器记录](resource-pack-features.md) | 先核对文件发现和跨包优先级，再按实体、方块实体和容器类型核对条件适用范围。 |
| CIT、发光纹理、CEM | 已有 CIT 物品筛选、附魔、自动药水、模型选择、图集发光、CEM 模型与表达式测试。[测试目录](../../src/test/java/com/dhj/actinium/resourcepack) | 从 G5 的资源名和属性逐项对应到物品栏、手持、盔甲及实体入口，标记仅覆盖解析的用例。 |
| 自定义颜色、光照图、天空、动态光源 | 已有颜色调色板、天气光照图、天空渐变及动态光源定义的实现记录。[兼容记录](resource-pack-features.md) | 核对颜色键到实际调用方的对应关系，同场景切换天气、维度及资源包时的重载结果。 |
| 动画、表盘、字体、mipmap、全景、加载背景、语言 | 已有独立纹理动画、表盘、字体、背景和语言重载测试。[测试目录](../../src/test/java/com/dhj/actinium/resourcepack) | 逐项核对旧目录与新目录同时存在、同名资源跨包覆盖以及移除高优先级文件后的结果。 |

## 修复顺序

集中核对结束时，每个功能组应能列出上游条目、本地入口、匹配结果和验证场景。对已有实现但证据仅到解析层的条目，先补入口验证。通过自动化验证后仍依赖实际画面的项目进入实测清单。

已定位的差异可分三批验收。先处理改变有效包选图的文件发现和资源包身份判断；共享语法的默认值在修改前明确选择。再处理需要模型级信息的混合 CTM 几何，使用固定的世界模型与物品预览比对。最后集中处理无效配置的校验、日志及同包规则隔离。后续确认的新差异应补到对应功能组，并写明能区分两种行为的输入。
