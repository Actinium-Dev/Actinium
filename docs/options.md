# 渲染选项与实现位置

记录 Actinium 自有 GUI 选项及其实现位置。选项模型与页面框架来自
`celeritas-common`，页面以 `OptionIdentifier` 绑定到 `SodiumGameOptions` 的持久化字段。

## 主配置文件

视频设置保存在 `config/actinium-options.toml`。手动编辑前请退出客户端，按分组查找选项。
例如，`performance.deferred_block_ids` 对应 `[performance]` 下的 `deferred_block_ids`。
新建或迁移配置时，每个选项上方都会生成一行英文说明。已有 TOML 会在下次保存设置时补齐缺失的说明，并保留手写注释。

```toml
[performance]
# Capture these block models on the render thread, e.g. ["example:machine"].
deferred_block_ids = ["example:machine"]

[performance_indicator]
# Show the performance overlay.
enabled = true
# List metrics in display order (fps, fps_low, memory, cpu, gpu, vram).
rows = ["fps"]
```

首次启动时，若 TOML 文件尚未创建，Actinium 会优先导入同目录的 `actinium-options.json`，
缺少该文件时读取 `embeddium-options.json`。若存在 `actinium-options.json5`，其中明确设置的
Redirector、LWJGL 和 RenderDoc 启动调试项会覆盖同名值。迁移完成后保留旧文件，后续启动和游戏内保存都使用 TOML。

解析失败时，客户端会记录错误，使用只读的默认设置并保留原文件。修正配置后重启客户端即可恢复保存。

## 选项的组织方式

- 持久化字段：`celeritas-common` 的 `dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions`，
  按 `Performance / Advanced / Quality / Notification / Debug / Window` 分段。
- 选项 ID：`dhj.embeddedt.embeddium.api.options.structure.StandardOptions`。
  Actinium 自有选项使用 `actinium` 命名空间（`ACTINIUM_MOD_NAME`）。
- `ActiniumGameOptionPages` 构建常规、质量、性能和高级页。性能页由 `CommonOptionPages` 组装，区块组还包含快速方块渲染器和延迟捕获方块编辑入口。
- `src/debug` 中的 `DebugOptionPage` 构建 DEBUG 页。
- 选项和子 Tab 的翻译位于 `src/main/resources/assets/{actinium,celeritas,iris,reeses-sodium-options}/lang/`。
- 构建期守卫：`MixinConfigurationTest` 要求每个已编译 Mixin 恰好在配置文件中声明一次，
  新增 Mixin 类必须同步 `src/main/resources/mixins.actinium.vintage.json`。

## 纹素混合

质量页的 `quality.texel_sampling` 控制内置地形渲染器的采样方式。新配置默认使用最近邻，已开启 RGSS 的旧配置首次加载时沿用线性过滤。切换后重建地形渲染器。

`VintageRenderPassConfigurationBuilder` 在支持图集边界掩码的 OpenGL 后端启用线性过滤。`terrain_sampling.glsl` 在纹素交界处混合颜色，逐层限制采样范围以避免相邻贴图串色。线性模式可以配合 RGSS 和各向异性过滤使用。关闭 Mipmap 时只采样第零级。启用 Iris 光影包时，采样方式由光影包控制。

## 光影包选项搜索

在光影包设置的任意菜单点击 `搜索` 或按 `Ctrl+F`（macOS 使用 `Cmd+F`），即可按当前语言名称、英文名称、选项 ID 或说明搜索整个光影包。输入单个 ASCII 字符时只匹配名称和 ID 的开头。悬停在结果上可查看所属子菜单路径。

搜索结果使用原选项的开关、滑块和取值列表。点击 `清空` 或按 `Esc` 返回原菜单，已修改的值仍可通过 `应用` 保存。

## DEBUG 页与构建变体

在普通 Actinium Jar 旁安装 `actinium-debugger-<version>.jar` 后，视频设置自动显示 DEBUG 页。诊断项首次启动全部关闭，
由用户手动启用；后续启动恢复已保存的选择。未安装附属包时，诊断能力关闭，已保存的选择不会启动诊断。
旧 `enable_debug_tab` 字段不再决定页面可见性。

主包通过 `DebugExtension` 加载附属包提供的诊断实现；debugger core plugin 注册专属 Mixin，
`DebugCapabilities` 向底层模块提供产物能力，`DebugSettings` 的访问方法将能力与用户选择合并。
新增诊断调用必须使用有效值访问方法，禁止直接读取持久化布尔字段绕过能力检查。

DEBUG 页原先与高级/性能页重复的 5 项（模型渲染器批处理、模型渲染器显示列表、快速光照物品
渲染、快速光照物品显示列表、渲染通道优化）已移除；这些开关继续在高级页（前四项）与性能页
（渲染通道优化）调整，对应的 `sodium.options.actinium.shader_debug.*` tooltip 键已删除。

崩溃前记录通过 `debug.enable_crash_recording` 单独开启，记录器实现在 `debugger` 子项目。
日志由对应诊断开关控制，已生成消息持续输出，禁止按条数或重复内容停止记录。

GL 绘制、纹理单元、末地传送门和字体诊断统一使用手动渲染现场的状态证据。
事件保存对象关联、绘制参数、顶点属性、shader 选择与字体纹理信息，按当前对象筛选采集。
旧 GL、纹理单元和传送门独立开关已删除。字体事件逐次保存，已删除条数上限与 `actinium.fontDebug` JVM 开关。
实体批处理诊断使用同一手动会话，记录资格变化、提前提交、模型输入格式与序列化字节数、
材质拒绝、阴影重放拒绝、物品即时绘制和延迟纹理绑定。状态变化位置与检测位置分别标记调用栈，
相同事件逐次保存。原实体诊断开关与定时汇总已删除。
采集启动时保存环境、模组版本、图形设备、光影包、配置和满足加载条件的 Mixin 配置列表；
`eligibleMixinConfigs` 表示配置选择结果。Gibbed 绘制路径进入当前实体操作的事件流。
原生产诊断开关与重复启动日志已删除。
SDL 管线、顶点输入、FFP uniform、实例数和间接绘制参数进入同一会话。
`sdl_state_difference` 记录 GLSM 缓存与 SDL ContextState 的差异，调用栈标记检测位置。
这些诊断统一使用 GUI 保存值，旧 `actinium.debug.textureUnitLogs`、`actinium.debug.portalRenderLogs`
和 `actinium.productionDiagnostics` JVM 参数已移除。

LWJGL 调试上下文（`debug.enable_lwjgl_debug`）在启动时读取保存值，控制 OpenGL 驱动回调、
对象名称、阶段分组和事件标记，修改后需要重启。SDL 设备验证与标记初始化读取该开关。
普通产物的启动诊断配置始终关闭；标记初始化不再扫描环境变量和 Linux 进程映射。
重定向器的日志和 class 导出读取同一份启动配置，修改后需要重启；未映射调用按发生次数记录。

自动进世界和有限时长基准测试仅包含在 DEBUG 产物中，由 `DebugEntrypoint.registerStartupActions()`
按 GUI 选择注册。世界启动、截图和场景准备位于 `src/debug`；`debugger` 的 `BenchmarkSession`
保存预热状态、截图完成后的采样起点与完整帧间隔，并在结束后生成 UTF-8 CSV。
采样包含达到时限的最后一帧，完成后固定帧数和耗时，重复导出创建独立文件。

启用可用的 Tracy 或 JFR 后记录主帧、tick、世界渲染、阴影、合成、帧输出、呈现和限帧等待，
以及区块构建、排序和上传。JGDT 事件保留区间编号、父区间、任务编号、提交帧和排队耗时；入队时未开启诊断的任务
将排队耗时标为未采集。上传字节包含顶点和索引，每个区域的同一上传批次按 section 去重计数。
CPU 区间交给 JGDT，工作量和辅助计数通过数值曲线输出；关闭后结束已开始的区间。
累计快照不清空其它消费者的数据，高频采样点的总耗时只累计实际样本，不外推为全部调用耗时。
云网格、TESR、实体重放及 SDL 的管线创建、状态提交、上传和等待使用相同的工具选择。
异步云任务与 SDL 上传保留提交帧号和排队时间；提交时采样关闭则将排队时间标为缺失。
SDL 状态提交、uniform 提交和实体重放每 256 次调用采样一次。

Tracy GPU 开关控制 timestamp，并要求启用 Tracy。
DEBUG 页显示打开页面时的能力状态。OpenGL 时间线保留原始帧号、视图、阶段和地形通道名称；
SDL GPU 显示不支持。关闭开关后停止创建区间，已提交查询继续非阻塞读取，完成后释放查询对象。
每个上下文最多保留 256 对查询，耗尽时记录缺失证据；该预算只限制待处理查询，日志持续输出。

## 性能分析与手动抓帧

DEBUG 页的性能分析与基准测试组提供 Tracy、Tracy GPU、JFR 录制与导出、JVM 指标、预热时间和测试时长。
Tracy GPU 时间线需要同时选择 Tracy 输出，使用现有 OpenGL 查询结果。SDL GPU 当前报告 timestamp 不可用。
JFR 录制同时启用 JGDT 游戏事件。工具状态显示启用、关闭、不可用或失败。
DEBUG Jar 内置全部 JGDT 库模块及其原生桥接库，使用者无需另装 JGDT。
RenderDoc 等外部工具及其运行库由对应工具安装提供。

JFR 手动开启，页面设置历史时长及容量，导出按钮保存当前快照，关闭录制时保存保留历史至
`diagnostics/jfr/`。JVM 指标每 250 毫秒采样一次，输出到已启用且可用的工具；关闭全部工具时停止采样。
诊断事件逐条进入游戏日志，无条数限制。

RenderDoc 开关、Vulkan 层及库路径在重启后生效，库在图形设备创建前通过 JGDT 加载。
抓帧按钮提交单帧请求，帧边界调用 RenderDoc，结果写入 `diagnostics/captures/`。
抓帧过程中重复请求返回未接受，失败状态包含错误，界面状态和路径可在重新打开页面时查看。

诊断功能统一在视频设置的 DEBUG 页启用；控制设置绑定 RenderDoc 单帧抓取、JFR 快照导出、
渲染现场单帧抓取和连续记录按键。四项热键仅在 DEBUG 版注册，默认未绑定。进入世界、关闭菜单后按键，
RenderDoc 请求在下一帧处理，JFR 快照异步写入。
按键复用已启用的诊断功能；RenderDoc 需先启用并重启，JFR 需先开启录制。
屏幕显示简短请求状态，完成后的文件路径记入日志。

渲染现场抓取页保存对象类型、精确字段筛选和证据选择。筛选采用 `id=42;dimension=0` 格式，
多个条件同时匹配；地形坐标使用 section 坐标。启用后需要手动抓下一帧或开始连续记录。
记录期间修改筛选与证据选择只影响下一次请求；关闭采集会结束当前记录。
输出位于 `diagnostics/render/render-<sessionId>.jsonl`，采用 UTF-8 和英文结构化字段，每个事件独立保存。
连续记录在每帧结束时刷新文件，手动停止、退出世界和关闭游戏时结束会话。
记录失败会停止采集并显示错误；完成后显示文件路径及记录数。像素读取和调用栈须按需要选择。
对象、GL 与资源证据的调用点接入进度见 [调试工具精简计划](debugger-tool-consolidation-plan.md)。

选择实体后，状态证据包含颜色、受伤状态和当前光影材质 ID。选择 pass 时，名称使用光影源程序名，
例如 `name=composite5`；阴影视图名称为 `shadow`。程序选择与输出附件使用资源证据记录。
PBR 生命周期使用资源证据，可先用 `type=NORMAL` 抓取法线资源，再按事件中的实际名称追加 `name` 条件。
记录开始后执行资源重载才能捕获加载过程。GL marker 与 JSONL 共用会话、帧、视图和操作编号。
资源证据还包含 FFP 源码、兼容变换前后源码、SDL 链接与程序变体、SPIR-V、HLSL、MSL 和 DXBC 编译结果。
这些数据使用 `shader_source` 事件，二进制结果标记 `encoding=base64`；相同输入重复编译分别记录。
源码抓取依赖实际编译或转换调用，使用已缓存程序的单帧抓取保留现有程序身份。
原 `angelica.dumpShaders` JVM 参数和独立 shader dump 目录已移除。

地形筛选使用 section 坐标，例如 `x=3;y=4;z=5;dimension=0`。构建与上传过程需在连续记录期间触发重建；
单帧抓取记录已安装网格的代次和绘制命令范围。构建未被采集会话记录时，`buildObserved` 为 `false`；
已有来源通过 `sessionId` 引用对应记录文件。
共享批次记录全部成员并标明 `stateScope=shared_batch`；GPU 裁剪保留输出槽位与实际命令，
通过 `elementCount` 和 `instanceCount` 检查该槽位是否产生绘制。
SDL 阴影体素化使用 `terrain_voxel_batch` 记录输入范围，`terrain_voxel_dispatch` 记录实际提交；
两者使用同一操作编号，`regionIndex` 与 `firstInvocation` 标识 section 对应的 compute 调用范围。
地形资源证据包含 `terrain_quad` 和 `ao_*`。前者保存编码前的材质、pass、位置、UV、颜色、光照与法线，
覆盖模型 quad 和 vanilla 缓冲转换；后者保存 AO 决策、邻居光照、面插值与顶点颜色。
位置字段标明世界坐标或 section 局部坐标，事件关联所属构建任务，光影关闭时仍可采集。
AO 原有的条数限制和 `actinium.aoDebug` 参数已删除。

实体与方块实体的类型、Java 类、renderer 和位置从手动采集 JSONL 的操作记录读取。
实体重放保留独立操作；地形按构建任务、网格代次和实际绘制批次关联。

## 性能页 → 可见性与剔除

遮挡流体面剔除（`actinium:hidden_fluid_culling`）默认开启，对应
`SodiumGameOptions.performance.useHiddenFluidCulling`，配置文件字段为
`performance.use_hidden_fluid_culling`。满格流体表面被不透明方块覆盖，且同高度两格范围内
没有相连开口时省略该表面；气体按密度方向检查下表面。Fluidlogged 旁存流体从构建快照读取。
启用时方块变化和区域刷新会把 X/Z 重建范围从一格扩大到两格，Y 保持一格。
该选项减少生成的流体几何，并增加邻域查询和部分区块重建成本。修改后应用设置会重建地形。

异步遮挡剔除（`performance.asyncOcclusionMode`）由 `RenderListManager` 控制，`SectionGraph` 提供共享搜索线程。
新配置和界面恢复默认时，`performance.async_occlusion_mode` 均为全部（`AsyncOcclusionMode.EVERYTHING`），
为主地形和阴影启用异步搜索。已有配置沿用保存的选择，缺少该字段时使用默认值。应用更改后会重载渲染器。

## 性能页 → 区块构建与渲染

| 选项 | 字段 | 实现位置 |
| --- | --- | --- |
| 释放过大的区块构建缓冲（`actinium:trim_chunk_build_scratch`，默认开） | `performance.trimChunkBuildScratch` | `ScratchRetentionWindow`（开关 + 连续两个 64 任务窗口低负载才释放的判定）、`ChunkMeshBufferBuilder.finishTask` 与 `TranslucentQuadRecorder.finishTask`（释放点，分别回收原生顶点缓冲与半透明排序暂存数组）、`ActiniumRuntime.loadConfig`（配置装载出口统一同步开关） |

释放后容量不丢：后续构建任务需要更大缓冲时按原有扩容路径重新分配。关闭选项只停用
释放判定，不影响已保留缓冲的复用。

## 质量页 → 画面细节

| 选项 | 字段 | 实现位置 |
| --- | --- | --- |
| 天气质量 | `quality.weatherQuality` | `WeatherRenderer` 决定实例化雨雪范围。原版雨雪和粒子使用 `mixin.vintage.features.options.MixinEntityRenderer` 对 `fancyGraphics` 的重定向 |
| 树叶质量 | `quality.leavesQuality` | `render/terrain/LeafRenderQuality`（由 `MixinRenderGlobal.onReload` 在 `loadRenderers` 返回后套用） |
| 生物群系颜色噪声 | `quality.useBiomeColorNoise` 等 | 生物群系染色计算 |
| 暗角 | `quality.enableVignette` | `mixin.vintage.features.options.MixinGuiIngameForge` |

## 高级页 → 绘制与上传

天气实例化（`advanced.useInstancedWeather`）默认开启。
`WeatherRenderer` 控制原版雨雪和模组降水列的实例化，关闭后执行原有 `renderRainSnow`。

## 质量页总开关

质量页不再提供原版 `options.graphics`（`StandardOptions.Option.GRAPHICS_MODE`，绑定
`GameSettings.fancyGraphics`）的入口，承载它的 GRAPHICS 分组一并移除；`GRAPHICS_MODE` 标识仍保留在
`StandardOptions`，`sodium.options.graphics_quality.tooltip` 因全仓无其它引用一并删除。总开关默认由
Actinium 接管：`MixinRenderGlobal` 在 `loadRenderers` 的 HEAD 注入把 `mc.gameSettings.fancyGraphics`
置为 `true`，vanilla 方法体随后按 fancy 初始化全部质量效果（树叶、雨雪等），选择原版 fast 路径的
入口不再存在。

## 树叶质量（`quality.leavesQuality`）

原版 `RenderGlobal.loadRenderers()` 只用 `gameSettings.fancyGraphics` 调 `Blocks.LEAVES.setGraphicsLevel`
与 `Blocks.LEAVES2.setGraphicsLevel`，`BlockLeaves.getRenderLayer()` 据此返回 `CUTOUT_MIPPED` 或
`SOLID`，`BlockLeaves.isOpaqueCube` 同步取反。选项在 `MixinRenderGlobal` 的 `loadRenderers` 返回处、
`this.renderer.reload()` 之前调用 `LeafRenderQuality.apply`，对 `Blocks.LEAVES` 与
`Blocks.LEAVES2` 覆写这一结果：

| 选项值 | 写入 `setGraphicsLevel` 的值 | 结果 |
| --- | --- | --- |
| `DEFAULT` | `fancyGraphics`（加载时已被钉为 `true`） | 默认镂空 |
| `FANCY` | `true` | 始终镂空 |
| `FAST` | `false` | 始终实心 |

选项带 `REQUIRES_RENDERER_RELOAD`，切换后经 `ActiniumApplyActionsImpl.reloadRenderer()` 触发
`loadRenderers`，因此不需要额外的重建入口。区块构建读取同一判定：`ChunkBuilderMeshingTask` 用
`block.canRenderInLayer`（Forge 补丁方法，等价于 `getRenderLayer() == layer`）把方块分派到
`SOLID` 或 `CUTOUT_MIPPED` 材质，`isOpaqueCube` 决定是否写入遮挡图。

## 快速方块渲染器

性能页区块构建与渲染组的 `celeritas:fast_block_renderer`（`performance.useFastBlockRenderer`，默认开）
决定 `EnumBlockRenderType.MODEL` 的方块走哪条构建路径：开启时由 `VintageBlockRenderer` 接管，
关闭时回落到 vanilla `BlockRendererDispatcher`。这是有意的兼容入口，用于在快速渲染器与模组
模型行为不一致时退回原版路径，切换带 `REQUIRES_RENDERER_RELOAD`。

`SnowRealMagicCompat` 与 `ArchitectureCraftCompat` 声明必须走原版路径的方块不受该开关影响，
始终落到 dispatcher；非 `MODEL` 渲染类型（流体、`ENTITYBLOCK_ANIMATED` 等）同样只走 dispatcher。
`ActiniumConfig.enableCeleritas` 是 debug bridge 的能力标记，与这个开关无关。

## 实体批处理（高级页 → 实体与物品）

高级页的实体与物品组（`actinium:entity_batching_group`）提供 TESR 与实体实例化路径的开关。
开关只保存 `SodiumGameOptions` 的字段：立方体实例化、图集与阴影回放在 GUI 里以
`enableEntityBatching` 为可用条件（图集再以 `cubeInstancingEnabled` 为条件），读取集中在
`src/main/java/com/gtnewhorizons/angelica/config/AngelicaConfig.java`。
`cubeInstancingEnabled()` 与 `entityShadowReplayEnabled()` 把从属开关与主开关取交集：
`Actinium.onConstruct` 把前者注册为 `InstancingSupportProvider` 的立方体变体能力，阴影回放的
判定全部走后者。图集没有交集谓词，`ModelPartBatcher` 直接读 `enableEntityTextureAtlas()`，
能否分到图集槽另由材质是否走立方体实例化决定。

| 选项 | 字段与默认值 | 实现位置 |
| --- | --- | --- |
| 实体批处理（`actinium:entity_batching`，需重启） | `performance.enableEntityBatching`，默认 `true`，TOML 键 `performance.enable_entity_batching` | `rendering/tesr/TesrBrackets.renderTileEntity` 决定方块实体渲染器是否进入批处理括号；`ModelPartBatcher.begin` 在既无实例化能力又无延迟管线时把本次批处理标为不活跃；`ModelRendererIrisMixin.actinium$drawModel` 先请求 `ModelPartBatcher.partDraw`，被拒绝才走模型渲染器路径；`DroppedItemInstancer.renderItemPart` 在批处理未激活时以 `BailReason.NOT_ALLOWED` 交回原版 |
| 立方体实例化（`actinium:cube_instancing`，需重启，仅在实体批处理开启时可用） | `performance.enableCubeInstancing`，默认 `true` | `rendering/tesr/ModelBoxCapture` 把 `ModelBox` 捕获成 `CubeParams`，`ModelPartBatcher` 用 `Instancing.CUBE` 变体按 `a_CubeMid` 与 `a_CubeDelta` 重建 UV 与法线；关闭时部件走 `Instancing.TEMPLATE` 模板 |
| 实体纹理图集（`actinium:entity_texture_atlas`，需重启，仅在立方体实例化可用时） | `performance.enableEntityTextureAtlas`，默认 `true` | `rendering/tesr/EntityTextureAtlas` 分配图集槽，`ModelPartBatcher.atlasSlotFor` 只给能走立方体实例化的普通材质分配；glint、overlay 与自定义着色器材质继续各自绑定纹理 |
| 实体阴影回放（`actinium:entity_shadow_replay`，需重启，仅在实体批处理开启时可用） | `performance.enableEntityShadowReplay`，默认 `false` | `rendering/tesr/EntityShadowReplay` 记录阴影 pass 的实体调用，主视图由 `EntityShadowBatcher` 重放模型、火焰与延迟 overlay，不重跑渲染器 |
| 阴影回放排除类（编辑按钮） | `performance.entityShadowReplayExcludedClasses`，默认 `twilightforest.entity.passive.EntityTFMobileFirefly` 与 `gregtech.common.entity.EntityDrone` | `EntityShadowReplayExcludedClassesScreen` 编辑列表，`EntityShadowReplay` 按类名判断排除；省略该项时使用默认列表，写入 `[]` 可清空列表 |
| 物品渲染缓存上限（滑杆 256~1024，步长 64） | `performance.itemRendererCacheSize`，默认 `512` | `rendering/items/ItemPropCache` 按条目数限制掉落物网格缓存，每次插入读取当前值；`DroppedItemInstancer` 用 `AngelicaConfig::itemRendererCacheSize` 建缓存 |

### 与模型渲染器批处理的分工

高级页的 `MODEL_RENDERER_BATCHING`（字段 `advanced.useModelRendererBatching`，默认 `true`，启动期
可用 `-Dactinium.modelRendererBatching` 覆盖）是旧的逐 quad 路径：
`ModelRendererIrisMixin` 把 `ModelRenderer` 的零散四边形合并成一次 `BufferBuilder` 绘制，或经
`modelRendererDisplayLists` 编译成显示列表。

实体批处理是上层路径，顺序在 `ModelRendererIrisMixin.actinium$drawModel` 里固定：先请求
`ModelPartBatcher.partDraw` 接管整个模型部件，命中即返回，旧路径与显示列表都不执行；被拒绝的
部件仍由 `modelRendererBatching` 与 `modelRendererDisplayLists` 处理。两个开关互不依赖，都关闭时
模型部件走原版逐 quad 绘制。实体批处理不活跃时，光影包启用或 `modelRendererBatching` 关闭都会让
`ModelRenderer.render` 直接交回原版，旧路径不接管。

### 世界物品光效（`quality.glintWorld`）

质量页的 `actinium:glint_world` 绑定 `SodiumGameOptions.quality.glintWorld`（TOML 键
`quality.glint_world`），默认 `true`。读取入口是 `AngelicaConfig.glintWorld()`，
`rendering/items/ItemGlint` 的 `eligible` 与 `needsImmediateBase` 用它决定世界内物品的附魔光效是否
进入批处理光效路径；`eligible` 为 `false` 时 `ItemGlint.begin` 直接返回。

`DroppedItemInstancer.shouldRenderEffect()` 还控制原版 `renderEffect` 与 Iris 的
`SpecialCondition.GLINT` 作用域。它只在掉落物作用域内尊重该开关，手持和背包绘制保持原有光效。
`beginGlintScope` 与 `endGlintScope` 共用同一判定，因此关闭世界光效后，取消 `renderEffect`
不会把 `GLINT` 留给后续实体（2026-11-18，修复 commit `8c3553a7`）。

## 地形 alpha 语义（`CeleritasTerrainPipeline`）

原版在 `EntityRenderer.renderWorld` 里先用 `disableAlpha()` 画 `SOLID` 层，之后 `enableAlpha()`
再画 `CUTOUT_MIPPED` 与 `CUTOUT`。因此 `GBUFFER_SOLID` 与 `SHADOW`（共享 terrain/shadow 源的
非镂空半边）必须保持不透明语义：

- `resolveAlphaTestOverride` 对这两个 pass 恒返回 `AlphaTestOverride.OFF`，包为
  `gbuffers_terrain` / `gbuffers_shadow` 声明的 `alphaTest` 只在 CUTOUT 侧生效。
- `SolidPassAlphaDiscardTransformer` 在 `CeleritasTerrainPipeline.processShaderFuture` 中对这两个
  pass 的 fragment 做 AST 变换，删除条件读 alpha 且分支只有 `discard` 与裸 `return` 的选择语句。
  Derivative 的 `shaders/program/Gbuffers/Terrain.frag` 在 `albedo *= ReadTexture(tex)` 之后执行
  `if (albedo.a < 0.1) { discard; return; }`，仅关闭 GL alpha test 无法阻止它掏空 fast 树叶。
- `GBUFFER_CUTOUT` 与 `SHADOW_CUTOUT` 的源码与阈值保持不变，继续按包的 `alphaTest` 指令剪纸。
- 非 alpha 的 `discard`、含其它语句的分支、带非 discard `else` 的选择语句都不改动。

## 动态光源

视频设置的「动态光源」页沿用 `config/celeritasdynamiclights.cfg` 的 `general` 类别。更新模式控制最低采样间隔，`adaptiveTicking` 按距离和朝向进一步降低采样频率；`frustumCulling` 延迟视野外的地形更新，`maxWaitTicks` 限制等待时间。安装独立附属时由附属提供设置页。完整配置与验证场景见[动态光源](compat/celeritas-dynamic-lights.md)。

## 动态视野（`quality.dynamicFov`）

常规页视角组的动态视野默认开启，关闭后视野锁定在 `fovSetting`。
`MixinEntityRendererDynamicFov` 读取 `quality.dynamicFov`。

原版 1.12.2 的动态视野由三段构成，选项只作用于中间那一段：

1. `AbstractClientPlayer.getFovModifier()` 计算因子 —— 飞行 ×1.1、移动速度属性折算
   （含疾跑与速度效果）、拉弓最多 ×0.85。
2. `EntityRenderer.updateFovModifierHand()` 做缓动（系数 0.5）并钳制到 0.1~1.5。
   **这是该因子唯一的写入点，且只被 `updateRenderer()` 调用。**
3. `EntityRenderer.getFOVModifier(float, boolean)` 仅当 `useFOVSetting == true` 时把因子
   乘到 `fovSetting` 上。

`MixinEntityRendererDynamicFov` 在 `updateFovModifierHand()` 头部取消该方法并把
`fovModifierHand` / `fovModifierHandPrev` 都置为 1.0，于是第 3 步的插值恒为 1.0。
选择这个注入点而非在读取处替换表达式，是因为它无需访问局部变量、也不做"先乘后除"的
浮点往返（后者可能产生 1 ulp 偏差）。

同一方法内另外两项缩放**不受该选项影响**，与 OptiFine / Sodium 的 `dynamicFov` 语义一致：

- 死亡镜头（`getHealth() <= 0` 时的除法）；
- 水下（`Material.WATER` 的 ×60/70）。

`useFOVSetting == false` 的调用（手部渲染、Iris 的 `HandRenderer`）本来就不消费该因子。
该选项在光影包激活时同样生效——它只影响传入投影矩阵的 FOV 值。

**维护提示**：`fovModifierHand` 的写入点一旦被上游或其它补丁挪出
`updateFovModifierHand()`，该 Mixin 会静默失去作用（不会报错），需同步检查。

## GPU 剔除模式（`performance.gpuCullingMode`）

高级页的 `actinium:gpu_culling_mode` 绑定 `SodiumGameOptions.performance.gpuCullingMode`
（枚举 `dhj.embeddedt.embeddium.impl.render.culling.GpuCullingMode`）。新配置和缺少该项的配置默认使用
`COMPUTE`，已有的 `CPU_ONLY` 设置会保留。标签键为 `options.actinium.gpuCullingMode` 与
`options.actinium.gpuCullingMode.{tooltip,cpu_only,compute}`，六份 lang 文件均已登记。

`Actinium.onInit` 在图形上下文就绪后检查后端能力。缺少间接多重绘制时，配置中的 `INDIRECT` 改为
`DIRECT`；缺少 GPU 剔除所需能力时，`COMPUTE` 改为 `CPU_ONLY`。这些调整在内存中生效。手动选择的模式保存在
`config/actinium-options.toml`。高级页恢复默认时同样检查设备能力。临时指定多重绘制模式的系统属性只影响本次运行。

选项的可选性由 `GpuCulling::isAvailable` 决定：间接多重绘制、计算着色器与 SSBO 任一缺失时
整项禁用，`CPU_ONLY` 不受影响。`CPU_ONLY` 下 `getRegionBatch` 仍走
`DefaultChunkRenderer` 的缓存批次，`MultiDrawMode`、ChunkAnimator 的逐区段偏移绘制与阴影调度
都不经过剔除器。

section metadata 仅在 compute 可用且启用时发布，CPU 路径不为每个 section 分配镜像槽。主地形 setup
只记录待准备状态，阴影后的首次主地形绘制再准备全部 pass 的 GPU 命令区间；每个排序 pass 独立保存
这些区间，DIRECT、INDIVIDUAL 和 ChunkAnimator 路径不经过 compute。

`GpuCulling.setMode` 在切到 `CPU_ONLY` 时释放 section 镜像与共享 compute 程序/缓冲，再次切回
`COMPUTE` 时由 `GpuCulling.culler()` 重新创建，因此两个模式之间来回切换不会累积 GPU 资源。
`ChunkRenderer.createCuller` 在能力探测失败时同样调用 `GpuCulling.shutdown()`，释放上一个渲染器
留下的镜像与程序，已选中的模式保持不变。

## 延迟方块（`performance.deferred_block_ids`）

性能页区块构建与渲染组的延迟捕获方块编辑入口对应 `SodiumGameOptions.performance.deferredBlockIds`，TOML 数组键为
`performance.deferred_block_ids`，默认空数组。编辑页接收以逗号或空白分隔的 `namespace:block`，
保存时校验格式、去重并保留输入顺序；取消与 Escape 不保存，调整窗口大小保留草稿。

空列表时全部方块沿用构建线程渲染。列表中的方块在区块预扫命中后，经主线程捕获原始顶点，
再由构建线程编码为正式区块网格。`BlockRenderSafetyRegistry` 按配置列表的身份和大小缓存解析结果；
不合法的手写 id 会记录警告并被忽略。保存有变化时重载区块渲染器；主菜单没有世界渲染器时只保存。

## 圆形雾（`quality.circularFog`）

默认关闭。开启后，无光影包时的原版雾使用相机到顶点的径向距离：固定管线着色器通过
`FogDistanceModeBridge` 选择 GLSM 的 eye-radial fog variant，Celeritas 区块着色器通过
`GLStateManagerFogService` 选择 spherical fog shape。应用设置时重载区块渲染器，以刷新受雾遮挡
影响的区块搜索范围。光影包自带的雾逻辑不读取该选项。

## 性能指示器

General 页 INDICATORS 组提供性能指示器总开关与独立设置界面入口。配置保存在
`config/actinium-options.toml` 的 `performance_indicator` 段：`enabled` 默认 `false`，
`refresh_interval_millis` 默认 `500`，`rows` 默认 `["fps"]`。界面左列是启用行，右列是候选项，
支持左列内拖动排序、右到左启用和左到右移除。布局只保存启用行，右列由六类指标减去启用行生成，
因此每类最多出现一次。Save 写入草稿，Cancel 和 Escape 放弃草稿，空左列表示不绘制任何行。

| 行 id | 游戏内显示内容 |
| --- | --- |
| `fps` | 当前 FPS、会话 min/max |
| `fps_low` | 当前 1% Low FPS、会话 min/max |
| `memory` | 系统物理内存占用、会话 min/max |
| `cpu` | 全系统 CPU 占用、有效逻辑核心的平均当前频率 |
| `gpu` | 当前渲染 GPU 的占用与核心频率 |
| `vram` | 当前渲染 GPU 的专用显存占用、可用总容量与显存频率 |

FPS 使用 1 秒滑动窗口。1% Low 使用 10 秒窗口，至少有 100 个帧间隔样本时才计算，取最差 1%
帧的平均帧时长再换算为 FPS。min/max 只统计当前世界会话中的有效发布值，世界对象变化或总开关
从关到开时重置，`N/A` 不参与极值。F1、F3 和任意 GUI 屏幕只隐藏 HUD，不重置统计；F2 截图包含 HUD。

刷新间隔控制文本发布和 OSHI 采样周期。独立界面滑块范围为 100–2000ms，步进 100ms；调整间隔时
重排原采样任务，保留已有采样值和 CPU/GPU 差分基线。手工写入的非步进值在只修改布局时保持原值，
运行时仍按 100–2000ms 范围读取。

硬件数据由 Cleanroom/Outlands 运行时提供的 OSHI 7.3.2 采集，Actinium 只声明 `compileOnly` 依赖。
系统硬件采样要求 Java 25；低版本、缺少 OSHI、初始化失败或单个字段不受支持时，对应子项显示 `N/A`。
每个不支持的字段在一次采样生命周期内记录一次日志。多 GPU 环境按渲染器名称唯一匹配显卡，无法唯一
匹配时 GPU 与显存子项显示 `N/A`，不选择其他显卡代替。Windows Intel、部分 Linux 驱动和 macOS 的某些
占用或频率字段可能不受支持，实际表现以硬件与驱动返回的数据为准。
