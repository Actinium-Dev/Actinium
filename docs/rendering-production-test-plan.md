# 真实游戏调用链渲染测试方案

2026-12-01 起，后续实现与测试顺序以 [混合实体场景热点优化计划](rendering-hotspot-plan.md) 为准，优先验证客户端数据读取、渲染线程身份、名称翻转和重复 renderer 查询。本页保留现有真实游戏入口、场景隔离与后端正确性测试方法。

更新于 2026-11-30。当前计划对应 `eedf5900` 人工验证包及用户新布置的混合实体环境。原直接 pose、动画复用、SHADOW 与旧爬行者场景的测试结果继续作为历史记录。GPU 紧凑提交、层级 pose、软件预变换和静态源面处理的验证尚待实施，依赖与改动见 [模型 GPU 计划](F:/clone/Actinium/docs/rendering-optimization-plan.md)，实测见 [验证记录](F:/clone/Actinium/docs/rendering-optimization-validation.md)。

目标是从正常初始化的 Minecraft 进入原游戏 renderer，执行生产 Mixin/ASM、模型与材质、已有批处理、真实 OpenGL 或 SDL GPU 提交，并校验图像与完整帧成本。测试只控制场景、时间、输入和资源来源；实际 renderer、动画调用、缓存、批次选择和 backend 保持生产实现。

## 新计划的验证入口与执行顺序

首先扩展现有 JUnit、GL 集成和 SDL native fixtures。普通单 cube、多 cube、混合 mesh/皮肤、深层父子和自定义即时 child 分别通过真实 `ModelPartRenderer → ModelPartBatcher → RetainedTesrGroups → backend` 提交。GPU 软件预变换直接从软件生产入口加入，和原 scalar/native 输出逐项比较。局部姿态同时验证当前原版旋转顺序和按需 CPU 矩阵路径。新 fixture 只为验证现有 fixture 未覆盖的行为创建。

| 改动 | 需要证明的操作变化 | 正确性对照 |
| --- | --- | --- |
| 静态 mesh 共享 | 相同内容的模板共用真实 GPU mesh，命中时无顶点 hash | 不同 UV/normal/scale/扩展属性分别注册，最后引用释放与重载正确 |
| 紧凑部件与共享描述 | 一次最终格式构造，单列批量复制，减少矩阵列暂存、descriptor 查询和 SDL reference 重写 | 全 cube 与共享部件的 color/depth/IDs、atlas 与 tangent/mid-UV、本段 part 基址一致 |
| GPU 准备与绘制分离 | 同一合法段集中 dispatch/bind，记录复制、barrier、pass break 及峰值 | 材质/透明顺序、即时绘制、嵌套、glint/peel/shadow replay |
| GPU 层级 pose | 正常接受部件的 CPU 最终矩阵次数下降，GPU 每 part 生成一次，派生矩阵按实际使用共享 | 多父子深度、hidden 空父节点、幼体、单部件旋转、自定义 child、matrix read、normal/inverse 语义 |
| GPU 软件顶点 | 原 CPU 逐顶点数量下降，计入动态源上传与结果输出 | 位置与法线、UV/颜色量化、light、IDs、原 shader 坐标空间、non-vertex MV 条件 |
| GPU 阴影投影 | receiver 采样量符合缓存规则，CPU 投影次数下降 | 原接收面集合、矩形/UV/alpha、bounds、size 和嵌套 model-view |
| 静态透明面 | 真实 primitive/顶点数减少，冷扫描与重建成本单列 | 主视图和 shadow、纹理动画/写入/mipmap/filter 变化、资源 reload |
| API 与其它域 | 外部相同输入走两后端，静态物品/文本复用减少重建 | 动态 tint、字形、终点坐标、GUI 顺序与资源生命周期 |

离线基准按生产输入同时计入准备、分组、源与 pose 收集、写入/复制、upload、prepare、draw 和完成回收。CPU 数值测试覆盖 Java 25/26/27 的最终分发 JAR，在有无 Vector 模块两种状态下执行。Java 27 使用独立任务 `numericVectorTest27` 和 `verifyDistributedNumericKernels27`，默认 `check` 继续使用 Java 25/26。同一设备单独运行 Gradle/native/JMH，结果记录实际执行的层级。

源码计时中 `EntityGatherer` 在原 `entities-loop-total` 起点之前，原计时又包含最终 flush。新增诊断从 gather 前开始，分别记录收集、可见性、renderer、pose、packing、最终 flush 和 backend 编码。每段按帧或批次计时，逐 part/cube 只累加 primitive 计数。GL 状态查询、像素回读与 JFR 独立于主要帧率对照。真实纹理绑定按 backend 调用计数，逻辑皮肤选择另计。

完整游戏使用用户最终准备的混合实体世界创建新的独立副本，原场景由用户布置。人工测试入口和自动入口使用相同诊断设置、Java/module、相机和优化有效状态。复制前保存原世界文件 hash，结束时核对原世界，测试后的副本独立归档。现有 `GuardianBenchmarkScene` 和旧爬行者快照作为独立历史场景保留，新场景种类和数量由实际保存及绘制计数记录。

整包实现冻结、原生正确性通过后集中执行游戏对照。当前参考为安装包 `eedf5900`，可选资源功能分别比较有效 off/on，纯优化采用同条件构建包配对。OpenGL 与 SDL Vulkan 各自执行 ABBA 并保留原始数据；0.1.1 的累计变化另列比较。可见/已提交实体、部件、cube、软件顶点、纹理变化和主要服务端 tick 状态同时记录。世界内主动 AI 与移动状态按相同复制起点开始，诊断和主测各自登记运行时间。

记录三类实体的实际绘制数量、幼体比例与 layer 状态。实体死亡、生成或成熟造成两侧工作量明显不同的轮次保留为诊断数据，从相同副本起点重新配对。场景统计和模型提交计数共同解释每轮结果。

## 现有实例与历史验证

当前使用 LunaLauncher 的 `outlands测试` 实例和用户新布置的混合实体环境。专用子 JVM 场景 runner 补充可重复边界回归，组件正确性与离线开销通过后集中比较整包。

此前该实例已完成 typed 调用、直接 pose、动画复用与 SHADOW 记录的组件及双后端配对。下列初始环境、旧快照与旧候选均属历史记录，当前每轮重新记录实际包、配置、场景及完整计数。新增 GPU 路线的具体矩阵按本文件顶部执行。

2026-11-29 已通过本机 CLI 帮助和 `instance info` 核实：

| 项目 | 已核实值 |
| --- | --- |
| CLI | `D:/LunaLauncher/lunalauncher-cli.exe` |
| 启动器版本 | `11.0.2-20261119` |
| instance ID | `outlands测试` |
| 实例根目录 | `D:/LunaLauncherData/instances/outlands测试` |
| 游戏目录 | `D:/LunaLauncherData/instances/outlands测试/minecraft` |
| 游戏版本 | `1.12.2` |
| CLI 返回的 loaderVersion | `2026.11.26-3` |
| 当前存档目录 | `D:/LunaLauncherData/instances/outlands测试/minecraft/saves/新的世界` |

实施前的实例检查记录了以下初始状态，实际实验使用的 Jar、场景和配置以各运行目录为准：

- 初查时 `mods` 活动文件为 `Actinium-beta-0.1.1-test.jar`，19,173,943 bytes，SHA-256 为 `25d56144eb588b38582169b7aa11467e1f33552ecfc8f76043c33fd13ed34b52`。正式对照使用基线源码构建的参考 Jar 与 candidate，分别记录产物 hash。
- 初查 `latest.log` 记录后端 `vanilla-gl` / OpenGL LWJGL3，实际创建 OpenGL 4.5，GPU 为 RTX 4060 Laptop，驱动 566.26。初始配置 `render_backend_sdl_gpu=false`；SDL driver 字段为 `vulkan` 只描述选用 SDL 后的 driver。
- 初始光影配置 `enableShaders=false`，render distance 为 12，particles 为 0，fancy graphics 为 true，AO 为 2，FBO/VBO 开启。实体渲染诊断与多项 GL/perf debug 初始关闭；诊断运行从游戏 GUI 开启所需项目，最终性能运行恢复对应关闭状态并记录。
- 存档玩家 Dimension 为 0，位置约 `(-1159.65, 13.24, 1572.45)`，朝向约 `(yaw 272.25°, pitch 49.80°)`。爬行者数量来自用户场景说明，实测时另记录可见数与实际实例数。

PowerShell 启动命令使用已验证的 CLI 语法，沿用该实例已有账号与启动配置：

```powershell
& 'D:/LunaLauncher/lunalauncher-cli.exe' --dir 'D:/LunaLauncherData' --cli instance info 'outlands测试'
& 'D:/LunaLauncher/lunalauncher-cli.exe' --dir 'D:/LunaLauncherData' --cli launch 'outlands测试' --wait
```

CLI 启动后，`AutoEnterRecentWorldDebug` 通过正常客户端和 integrated server 入口打开最近游玩的本地存档。`AutoEnterWorldBenchmark` 等待 world/player 就绪，暖机完成后保存截图，再开始有限时长采样。采样以相邻 `RenderTickEvent.END` 的时间间隔记录完整显示帧周期，覆盖正常 tick、渲染、提交与 present；backend 内部分阶段成本另行计量。结束时写入逐帧 CSV、恢复临时暂停设置并调用正常 `Minecraft.shutdown()`，启动器通过 `--wait` 等待退出。

自动入口、暖机秒数和采样秒数均在 `SodiumGameOptions.debug` 的游戏内调试页面设置，修改后提示重启。默认 `autoEnterRecentWorld=false`、`benchmarkDurationSeconds=0`；时长大于零时执行有限采样，时长为零时只执行已开启的自动进世界。每次实验从同一份已确认的新场景快照创建测试副本，并核对所选世界、相机和实体状态，结果写入日志、`screenshots` 与 `logs/actinium-benchmarks`。逐帧数据先写入复用的 primitive 缓冲，结束后集中生成 CSV。

相机修正仅用于有限采样：在 `RenderTickEvent.START` 检查 world/player 就绪且 `inGameHasFocus=true` 时，调用公开 `setIngameNotInFocus()` 释放鼠标。配合采样期间 `pauseOnLostFocus=false`，世界继续正常渲染，视角使用存档加载结果。参考与候选使用同样的修正，并记录采样开始和结束的相机值。

实测按以下流程执行：

1. 游戏退出状态下生成已确认场景的独立测试副本，记录原世界、基线 Jar、配置、资源包、shaderpack 与存档快照 hash。每轮从同一快照创建新副本，正常模拟及自动保存写入该副本。
2. 核对 `mods` 中实际加载的 Actinium Jar 与构建产物 hash，每次只安装待测的一份。进入存档后保存主体画面、相机/分辨率/距离/光影与有效优化配置。
3. 分别在 OpenGL 和 SDL Vulkan 跑同场景参考包，再与整包 candidate 配对。backend 切换按其正常重启要求执行，诊断与主要性能采样分开运行。
4. 使用自动会话的逐帧 CSV、截图和采样边界记录真实帧周期；计时器与 JFR 单独用于诊断。启动前归档旧日志，每次结束单独保存 `minecraft/logs/latest.log`。记录实测 Jar、后端、采样起止与是否发生 GC、资源重载或 shader 编译。
5. 以同一相机、存档快照和游戏配置执行 ABBA，比较完整帧时间分布、主体可见性、可见实体/实例、draw、上传和分配。停在菜单、窗口失焦、限帧和日志每秒刷新等状态均须在记录中明确。

历史会话通过 LunaLauncher CLI 执行，其旧存档备份位于 `D:/gradle/actinium-implementation-20261129/baseline-instance-snapshot/world`。v3 中间配对已归档，首次视角偏移的 `vk-a1` 已排除。修正相机的参考包与整包候选已完成 GL/SDL Vulkan ABBA，八次会话均可比较。最终候选已安装，原配置、`options.txt`、`instance.cfg` 和存档 31 个文件均已恢复；安装 hash 与候选日志位置见验证记录。

## 1. 覆盖层次与现有缺口

| 层次 | 执行入口及覆盖范围 | 用途 |
| --- | --- | --- |
| 已有组件回归 | 直接调用 part capture、retained groups、掉落物实例化、backend；部分 hidden GL 像素测试 | 小范围数学、状态、资源和 native draw 回归 |
| 正常初始化后的真实 world render | 生产客户端初始化，从公开 `EntityRenderer.renderWorld` 进入 `renderWorldPass` 及其原调用链 | 生产注入绑定、实际 renderer、分组、pass 和像素正确性 |
| 完整渲染与提交帧 | 正常帧 begin、world/GUI render、flush、维护、资源回收和 backend submit；允许独立抑制 present | CPU 编码、上传、GPU 工作量和离屏吞吐 |
| 完整客户端显示帧 | 正常 `Minecraft.runGameLoop`，含正常世界/tick、swapchain、present 与帧率控制 | 游戏端到端 A/B，与用户实机场景对照 |

现有 `ShadowFastTesrIntegrationTest` 通过 Foundation/LaunchWrapper 子 JVM 跑生产 dispatcher 注入，但 fixture 替换上传/driver 等环境。现有 GL fixture 常手动设置 BufferBuilder route；`GlsmRedirectAgent` 只覆盖相应重定向。`ModelPartCaptureGLTest`、`RetainedTesrGroupsGLTest` 和 `DroppedItemInstancingGLTest` 验证了真实组件，其工作负载由测试直接提交。新方案补充原 renderer 到这些组件之间的真实调用与选择过程。[ShadowFastTesrIntegrationTest](F:/clone/Actinium/src/test/java/com/dhj/actinium/test/shadow/ShadowFastTesrIntegrationTest.java)、[现有 GL fixture](F:/clone/Actinium/src/glIntegrationTest/java/com/gtnewhorizons/angelica/glsm/GLStateManagerIntegrationFixture.java)、[GlsmRedirectAgent](F:/clone/Actinium/src/glIntegrationTest/java/com/dhj/actinium/test/GlsmRedirectAgent.java)

报告必须标明实际执行层次。真实 pass 的通过条件是相应调用链及像素通过；完整帧的通过条件还包括生产 begin/end、维护与 submit。只有完整客户端显示帧包含 present 和正常客户端 tick。

## 2. 启动、初始化与世界构造

### 2.1 启动顺序

JUnit 父进程只管理 manifest、子进程、结果文件与退出码，禁止提前加载 Minecraft/renderer 类。子 JVM 通过当前项目真实 Foundation、LaunchWrapper、FML/Outlands 启动链，加载生产 coremod、ASM redirector 与 Mixin 配置；测试专用资源、观测 Mixin 和场景模组由独立 test source set 提供，发布 Jar 排除这些内容。

Minecraft 的正常构造建立 singleton，`run()` 调用初始化，初始化建立 TextureManager、ModelManager、RenderItem、RenderManager、EntityRenderer、RenderGlobal 和 ParticleManager。测试在 init 完成后的第一个受控游戏循环边界进入场景控制。所有目标类须经过生产转换器再加载，禁止测试预装未转换的同名类。

源码核对依据为本机 Outlands 1.12.2 MCP sources：

`D:/gradle/caches/unimined/net/minecraft/minecraft/1.12.2/Outlands-FG3/2026.11.11/mcp-stable-39-1.12-searge-1.12.2-20261022.224414/outlands-2026.11.11-materialized+fixForge+asmFixes-mcp-at+a3a5dcb-sources.jar`

其中 `Minecraft.run` 位于 368–399 行，renderer 初始化位于 501–529 行，`loadWorld` 的玩家创建和视角初始化位于 2514–2524 行。实现时再次按实际 materialized sources 确认对应注入位置，记录源 Jar hash。

### 2.2 受控 WorldClient 与正常单人世界分别使用

真实 pass 测试可以使用公开构造入口：`NetworkManager`、`NetHandlerPlayClient`、`WorldClient` 与 `PlayerControllerMP`。先安装真实 playerController，再经 `Minecraft.loadWorld(world)` 进入世界，正常创建玩家、设置 viewEntity、通知 RenderGlobal、ParticleManager 和 TESR dispatcher。场景通过 `doPreChunk`、`setBlockState`、`setLightFor`、`addEntityToWorld` 等正常 API 准备，renderer 和模型注册走正常 FML 生命周期。

该受控世界先用于 render pass 和提交测试，网络连接、正常 gameplay tick 和完整 run loop 的覆盖分别登记。完整客户端显示帧模式加载正常单人测试存档，使用 integrated server 的正常登录、世界与玩家生命周期；场景模组通过正常客户端/服务端调度创建场景，再驱动正常显示帧。这样网络、玩家控制器和 tick 都由实际游戏流程提供。

禁止通过伪造 `SPacketJoinGame` 调用 `handleJoinGame` 建立无真实 channel 的世界，Forge patch 会读取 NetworkDispatcher 的 dimension override。禁止反射替换 Minecraft singleton、Unsafe 分配未初始化对象、伪造 RenderManager 私有字段或绕过 renderer registry。

`RenderManager` 的公开构造器适合部分局部测试；真实 `RenderLivingBase.canRenderName`、不可见分支和 `LayerCustomHead` 会访问 `Minecraft.getMinecraft().player` 等客户端状态，完整实体测试统一使用正常初始化后的对象。

### 2.3 最先验证的可行性门槛

专用场景 runner 首先实施一个普通实体场景，验收以下步骤：

1. 启动日志记录生产 transformer/Mixin 顺序、实际配置与测试钩子入口，Minecraft 初始化完成。
2. 世界、player、view entity、资源与 renderer 注册正常，所需 chunks 已加载且出现在真实可见列表。
3. 从公开 `EntityRenderer.renderWorld` 进入 `renderWorldPass`、`RenderGlobal`、`RenderManager`、`RenderLivingBase`、`ModelRenderer`，真实生产批处理收到工作。
4. 原 backend 绘制、帧末维护和提交完成，回读显示实体主体及地面；主体覆盖检测独立于脚下阴影。
5. 同一 manifest 在 OpenGL 与 SDL Vulkan 各跑通，并分别保存 backend/device、资源及结果。

每一步有明确日志或语义输出。某一步未完成时，报告准确停在该层，不将低层组件结果标为完整游戏链通过。

## 3. 生产入口与帧生命周期

### 3.1 需要真实执行的调用链

```mermaid
flowchart TD
    A[正常客户端启动 / 资源与世界初始化] --> B[Minecraft.runGameLoop]
    B --> C[生产帧 begin 与 EntityRenderer]
    C --> D[主视图实体 pass 0 / 1]
    C --> E[地形 / TESR / 粒子 / 天气 / 云]
    C --> F[Iris shadow 与其它 pass]
    D --> G[RenderManager 与真实实体 renderer]
    G --> H[动画 / ModelBase / layers / ModelRenderer]
    H --> I[生产 Mixin: 原缓存与实际 batch 选择]
    I --> J[既有 collector / retained / instance draw]
    E --> J
    F --> J
    J --> K[GLSM 与真实 backend]
    K --> L[帧末 flush / 维护 / 资源回收 / submit]
    L --> M[可选 present / 正常显示帧]
```

主视图 pass 0/1、multipass、Forge 事件、模型 layer、TESR 和 shadow 各按正常入口执行。测试 runner 禁止直接调用 `ModelPartBatcher.begin/partDraw/queueTemplate`、`TesrBatchRenderer.beginPass/queue` 或 `DroppedItemInstancer.renderItemPart` 生成完整链工作负载。动画由真实 renderer 计算，经 `PreparedModelAnimation` 保留本次主模型调用的复用规则；pose 来自生产 `ModelPartRendererImpl` 递归，测试驱动保持正常模型入口。

正常 world-render runner 调用公开 `EntityRenderer.renderWorld(partialTicks, finishTimeNano)`，保留其 lightmap 更新、renderViewEntity 初始化、mouse-over、depth/alpha 与 profiler 前置处理，再进入 private `renderWorldPass`。非 anaglyph 场景的 world pass 参数为 2，Forge entity pass 0/1 在内部执行，两者分别记录。直接调用 private pass 的 Invoker 只适合专门的内部方法测试，不作为本方案真实 world-render 门槛。完整帧 runner 通过真实循环完成边界，不用手工调用 batch begin/end 补齐结果。

### 3.2 提交和 present 的计量边界

当前 `MixinMinecraft` 在 `runGameLoop` 和 `updateDisplay` 周围驱动 SDL frame lifecycle，并执行 texture lifetime、ShaderManager 与 streaming 维护。SDL `onFrameEnd` 完成上传/clear 等准备，进入 `FrameManager.endFrame` 关闭 pass、提交 command buffer，然后处理 present。完整提交测试必须走过这些方法。抑制 present 也要在提交之后按正常 backend 规则处理。[MixinMinecraft](F:/clone/Actinium/src/main/java/com/dhj/actinium/mixin/vintage/core/MixinMinecraft.java:67)、[SDLGPURenderBackend](F:/clone/Actinium/sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/SDLGPURenderBackend.java:811)、[FrameManager](F:/clone/Actinium/sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/frame/FrameManager.java:530)

GL 路径同样包含现有 streaming/ring 帧末处理和资源回收。记录 `CPU render`、`CPU frame total`、`submit/wait`、`present/pacing` 各区间，完整帧主指标覆盖全部区间。禁止仅计量已准备好的 draw 循环，然后以此作为游戏帧率收益。

## 4. 场景描述与测试数据

统一 manifest 描述几何与游戏状态，不保存原项目内部 mesh 或 buffer 数据。每次结果记录以下字段：

- 版本：Actinium commit、dirty 状态、Jar SHA-256、MC/loader/Java、测试协议版本和场景版本。
- 设备：OS、CPU、GPU/driver、实际 backend/driver、实际 GL version/extensions/limits 或 SDL 可验证能力。
- 环境：分辨率、GUI scale、render distance、视角、相机、FOV、时间/天气、light、资源包与 shaderpack hash、VSync/限帧/present 模式。
- 工作负载：实体类型/数量/空间分布、模型 part/cube/vertex 描述、layer、纹理数量、TESR/FastTESR、粒子/物品/文本等规模。
- 行为：动画时间、partialTicks、随机种子、材质/纹理更新、spawn/despawn、相机移动、缓存与资源重载事件。

单版本精确像素场景固定可控输入，使用测试自有资源消除系统字体和外部下载差异。性能场景保留正常动画和动态更新，持续运行跨越 cache TTL、预算清理、arena 扩容与 GPU 回收时段。静态、动态和资源维护分别出报告。

## 5. 场景矩阵

### 5.1 实体、模型与 TESR

| 场景组 | 变化因素 | 主要检测点 |
| --- | --- | --- |
| 无请求与稀疏 | 0、1、16、64 实体；可选功能关闭/能力不足 | 额外分配、后台 CPU、任务、资源和稀疏回归 |
| 密集单模型 | 400、1294 实体，同模型/纹理，正常动画 | 有效可见数、主体像素、P/C/B/R、instance bytes、draw/dispatch、完整帧 |
| 多 cube / 多模型 | 每 part cube 数、部件数、unique mesh 数分别变化 | CUBE/TEMPLATE 带宽与 draw 分界，pose 重复写入 |
| 父子变换 | 非均匀 scale、旋转 child、mirror、空部件、隐藏部件、不同 scale 调用 | 递归矩阵、法线、child 顺序、缓存与原路径一致性 |
| 材料与 layer | 多纹理、armor、eyes、glint、透明、outline、火焰、脚下阴影 | batch 切分、颜色/overlay/light/IDs、透明顺序、主体与阴影分别存在 |
| pass 与可见性 | pass 0/1、multipass、相机视角、视锥边缘、距离、未加载 chunk | 有效 renderer invocation 与真正可见几何，不用 spawn 数冒充 draw 数 |
| 模组 renderer | 自定义 ModelRenderer subclass、原地可变 geometry、混合 immediate draw | 注入顺序、资格选择、显式更新与 unsupported 原路径 |
| TESR | 普通模型、immediate、FastTESR、空/非空共享 buffer | callback 类型、格式、batch 生命周期和 draw 数 |
| 嵌套与失败 | TE 内实体/TE、父子不同 ID、嵌套 drawBatch、callback 抛错 | 父子几何、ID 恢复、已结束 buffer、未提交几何清理和原异常 |
| Iris shadow | 主视图与 shadow 实体/TE/FastTESR 分开，发光与延迟透明 | shadow framebuffer/program/矩阵/ID，主视图 flush 边界 |

给定数量指场景创建数。报告额外列出距离/视锥/pass 筛选后 renderer 调用数、可绘制主体数和真实实例数；1294 个相互遮挡实体的最终像素无法单独证明每个实体都提交，因此同时使用低遮挡诊断布局和调用归属观测。

### 5.2 非实体域

| 域 | 必须覆盖的真实入口与场景 | 结果与成本检查 |
| --- | --- | --- |
| 物品 | RenderEntityItem、RenderItem GUI/手持、override；稳定/动态模型、tint/glint、Pulsar、Extra LOD；成功/资格早拒绝/格式拒绝 | `getQuads` 次数、采样复用、拒绝路径采样成本、tint 动态结果、sprite 活跃、format 与 cache key 生命周期 |
| 字体 | FontRenderer 正常 draw/width，ASCII/CJK/Unicode、bidi、换行、bold/italic、underline/strike、shadow、`§k` | 字形位置、返回终点、宽度、装饰和动态随机字形；解析/分配/VBO/draw |
| 字体兼容 | NFR、Emojicord、DragonCore，资源 reload/font 切换 | 既有 bypass 选择，旧缓存失效，glyph 资源回收 |
| GUI | 正常 GuiScreen/HUD，fill/blit/text/item 交错、alpha、scissor、tooltip、嵌套 FBO、Revo surface | 原顺序与 scissor/FBO 恢复、相邻合批、flush 原因、读写正确性 |
| 粒子 | ParticleManager，direct descriptor 类型、自定义 capture、深度/透明混合 | direct/capture 比例、真实 quad 生成/解码、run 顺序与 viewport 筛选 |
| 天气 | EntityRenderer，静止/跨 column 移动、雨雪切换、维度/provider 更新 | column hit/miss、条带更新、BuildKey 失效和上传 |
| 云 | 原云入口，多层/动态 shape、相机穿越、资源/天气变化 | mesh 复用、异步/分片上传、透明排序和 generation |
| 地形 | 正常可见 chunk，静止/移动/方块变化，主视图/透明/shadow/DH | rebuild 与 draw 分开，arena/upload/MDI/culling、层次顺序 |

未安装的可选模组采用明确的场景缺席记录。兼容场景由对应模组存在性保护，生产 Mixins 继续按 late/conditional 配置加载。所有新测试 Mixin 加入测试配置并受 `MixinConfigurationTest` 的相应检查覆盖，测试辅助逻辑放在 mixin 包外。

### 5.3 能力、预算与生命周期

OpenGL 3.3 基础实例、4.3 MDI/compute、4.4 buffer storage、4.5 DSA、4.6/扩展 draw parameters 分别验证。通过请求低版本 profile 测试时记录驱动实际返回的版本与扩展；软件驱动用于功能覆盖，其性能报告独立。capability predicate 的单元测试只验证选择逻辑，真实 native API 验证由对应设备/profile 完成。

SDL 记录真实 Vulkan driver、可用 shader format 与实际功能路径；不能把其模拟 GL version 当成硬件 OpenGL 能力。配置请求为 true 但能力不足时，有效功能关闭，场景应在基础路径输出相同结果；记录没有创建该功能资源和提交该功能命令。

生命周期场景包含资源 reload、shaderpack 切换、world unload/reload、显存预算逼近、cache eviction、实例突增突减、GPU 落后和正常 shutdown。检查 fence 完成前 slice 未被复用，结束后资源可回收，cache miss/更新后再次输出正确主体。

## 6. 绑定证据与正确性 oracle

### 6.1 真实执行证明

Mixin 配置和 audit 记录证明转换已安装。测试专用 observer 再记录实际调用路径和计数：

`EntityRenderer → RenderGlobal → RenderManager → entity renderer → 动画/ModelRenderer → 当前 batch accepted 或原路径 → RenderBackend → native submit`

观察点使用 primitive counters 或预分配事件缓冲，至少包含 frame/pass、renderer 类型、part/层归属、accepted/unsupported 原因、实际 draw 与提交。性能运行关闭逐部件 observer，粗粒度 phase 统计与详细诊断分别运行。collector accepted 必须与实际 backend geometry、draw 及像素对应，禁止将单纯调用成功视为渲染完成。

### 6.2 图像与语义

同 backend 的 baseline/candidate 配对输出 color、可用的 depth 和诊断归属。简单确定性材质使用自有 reference 场景；复杂 shaderpack 使用同版本基线与关键语义检查。验证内容包括：

- 实体主体覆盖 mask、轮廓、主体关键色区、遮挡与线性 view depth；地面阴影/火焰另设区域，主体空白立即失败。
- 几何位置、UV、纹理 layer、颜色、light、overlay、entity/block/item IDs、glint/eyes 和 shadow pass。
- 外部 API 的数据范围、buffer 借用期限和更新/释放顺序；ID 在实际编码边界附近保持三个字段独立，超出声明范围按接口规则处理。
- 透明图元顺序与 alpha 结果、GUI 前后遮挡、scissor/viewport/FBO 边界。
- draw/callback 次数与 scope 平衡、nested buffer 完成状态、资源存活和释放顺序。
- 各 owner 声明应恢复的状态，以及同版本 baseline 的末态。世界绘制会正常改变状态，测试按 owner 的实际要求比较。

GL/Vulkan 结果先统一 origin、颜色空间/sRGB、alpha 约定与 depth 表示，再比较共同语义 oracle。两个后端分别有 off/on A/B，同时比较规范化轮廓、遮挡、关键色区和线性深度，避免各自重复既有错误而通过。

离散语义、scope、资源所有权和显式顺序精确断言。颜色、深度和边缘容差通过 baseline 重复运行、量化和后端舍入差异校准，采样前登记误差预算；禁止为了让 candidate 通过而扩大容差。复杂 pack 的时间噪声由固定输入或指定区域处理并在报告登记。

## 7. 性能与分配计量

### 7.1 指标与采集方式

| 指标 | 采集方式及解释 |
| --- | --- |
| CPU 完整帧与分阶段 | 原帧入口/出口及粗粒度 render、packing、upload、submit、maintenance、present；render thread 与其它工作线程分别记录 |
| 分配与 GC | 顶层 ThreadMXBean/JFR 的分配量和对象样本，记录 steady bytes/frame、resize 与 eviction；不在每 part 调 nanoTime 或构造日志 |
| CPU 工作量 | quad 查询/解码/tint/hash、part/cube/instance、cache hit/miss、dirty rebake、fallback 归因 |
| GPU 命令与数据 | 实际 draw/compute、vertex/index invocation 可用统计、upload bytes/copies、barrier、render/copy/compute pass、pipeline/buffer/texture bind |
| GPU 时间 | GL 使用实际支持的延迟 timer query；SDL 使用支持的外部 profiler 或记录端到端吞吐；query 与 readback 开销另列 |
| 等待与显存 | CPU fence wait、队列延迟、arena/ring 峰值、常驻 mesh/atlas/output/scratch 和资源回收 |

SDL GPU 当前没有 timestamp query，CPU fence wait 单独报告为完成等待。基于现有 API 的这一限制见 [SDL 后端查询处理](F:/clone/Actinium/sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/SDLGPURenderBackend.java:3762)。命令提交遵守同 acquire 线程要求，fence 完成后才能回收受保护的 slice。[SDL 提交规则](https://wiki.libsdl.org/SDL3/SDL_SubmitGPUCommandBufferAndAcquireFence)

正确性运行允许同步回读；性能运行禁止每帧 glFinish/fence wait 后读像素。异步 readback ring 若使用也单独报告开销，场景的最终像素校验在独立正确性运行完成。

### 7.2 配对实验

同设备、同场景和配置下进行 baseline/candidate 的随机配对或 ABBA，多次独立进程运行。保存原始 frame-time CSV/JSON、median、p95/p99、置信区间、运行顺序和各阶段计数。FPS 由帧时间换算，报告以毫秒和相对变化为主。

暖机分开记录 JIT、shader 编译、初次 mesh/texture、缓存稳定阶段。冷启动、steady render、动态更新和资源维护分别测量；长场景覆盖原缓存 TTL 与清理周期。模型保持动画，动态源按 manifest 更新，预期重新采集次数按其更新规则判断。

整包比较组如下。

1. 当前人工验证参考包 `eedf5900`，使用和候选相同的会话入口、配置与相机规则。
2. 集中完成的 GPU 模型整包 candidate，使用同一新场景快照生成的副本、资源、配置与采样入口。

关闭已有实例化/缓存的会话单独归入路径诊断。后续可选显存/compute 功能使用其实际 off/on 配置，各自在相同 backend 下配对。

纯优化通过独立构建/Jar 比较，不为 A/B 新增长期生产开关。高资源功能使用其实际 GUI 配置。记录 Jar hash 和资源 hash，确保用户设备上的包与实验对应。

### 7.3 进入默认路径的判据

整包按领域登记目标工作量变化、接受的稀疏/其它域回归预算、资源预算和测试设备。逻辑与 native 检查验证对应数据和状态，客户端统一验证整包的正确性、实际工作减少与完整帧表现。统计区间和帧尾分布对应实际运行结果，固定通用百分比或任意像素阈值不作为本方案事实。

共享 pose/compute/MDI 分界由实际 P、C、V、B、R、CPU 提交和资源带宽决定。原项目 sparse=64 可作为采样点，当前选择规则由当前后端结果确定。若收益随场景反转，按便宜且已知的模型/材质结构选择路径，避免每帧重新分析顶点或动态运行基准。

## 8. 与原项目对照的双版本测试

两边使用同一 scene manifest 和报告 schema，各自通过本版本正常 client、loader 和生产 Mixin 进入 renderer：

- Actinium 1.12.2：`EntityRenderer → RenderGlobal → RenderManager → RenderLivingBase/ModelRenderer → 当前 collector → backend`。
- AcceleratedRendering 1.21.1：`GameRenderer/LevelRenderer → EntityRenderDispatcher → 实体 renderer/ModelPart → AcceleratedBufferSource → prepare/draw/clear`。

定义测试自有同构模型：相同部件树、cube 数、UV、动画曲线、纹理和实体布局。两版本分别用正常 ModelBase/ModelRenderer 与 ModelPart/模型构造入口建立模型，独立实现适配和场景驱动。原版羊、鸡等作为补充场景，记录版本模型结构差异。

每版本内部比较 stock/off、现有优化和该版本 candidate 的相对帧时间与工作量。跨版本比较 P/C/V、CPU 提交、上传、实际 GPU 命令和相对改善，图像按共同几何与材质语义检查。禁止把跨版本绝对 FPS 或不同光照系统的原始像素作为同一基线。

原项目侧也从真实 renderer 发起，禁止直接创建 CoreBuffers、喂 mesh 后把结果称为完整游戏链。保持其 BASEVERTEX、SERVER、sparse/dense、Iris、INDIRECT/culling 的实际配置分别登记；逐 context draw 与真实 GPU dispatch 分开计数。测试协议、资源和驱动代码由本项目自行设计，上游实现仅用于理解与观察。

## 9. 建议源码组织与实施依赖

以下为专用场景 runner 的拟新增位置。现有实例已使用 `src/main/java/com/dhj/actinium/debug` 下的自动会话入口，这些专用测试位置继续按下表规划：

| 位置 | 职责 |
| --- | --- |
| `src/renderChainTest` | 正常客户端子 JVM 启动、scene manifest、测试 observer、结果采集和仅测试使用的资源/场景模组 |
| 其中独立 `mixins` / `mixinterface` | 只放 init/loop 测试注入与必要 Invoker；场景和采集逻辑放包外 |
| 其中 backend-neutral oracle | 规范化 color/depth/归属，语义断言和结果文件 |
| 其中 GL / SDL fixture | 设备、离屏目标、提交和 readback 适配；实际绘制调用现有 backend |
| 单独上游测试工作目录 | 1.21.1 正常启动适配，共享自有 manifest/schema，不进入 Actinium 产品 Jar |
| Gradle 专用测试任务 | 声明 Java 25、D:/gradle 缓存、进程/设备/profile、测试运行目录与结果；不写诊断 JVM 参数进生产配置 |

先通过 LunaLauncher 现有实例取得完整游戏基线。专用 runner 按依赖依次实施：启动与单实体门槛 → 真实 pass/像素 → 完整提交与维护 → 多域/生命周期场景 → 统计与跨后端 oracle → 原项目双版本对照。场景和 oracle 可在入口门槛通过后并行增加；各后端 readback 和计量可独立实现。

现有组件回归继续保留，承担快速定位。新测试只验证调用行为、数据、图像、资源和成本，禁止源码 contains、删除功能断言、常量相等测试和反射构造私有状态。异常日志、子进程退出码与未完成阶段写入结果；程序结束后正常释放世界、资源、GPU device 和窗口。

早期共通优化和阴影中间包已有构建及相应记录，真实客户端已产生中间版本的截图、逐帧 CSV 与 JFR 诊断。统一构建和 native 检查已通过，结果保存在 `bulk-build.log` 与 `bulk-build-summary.json`；GL/SDL Vulkan 整包结果保存在 `bulk-series-summary.json`。专用 runner、完整场景矩阵、像素 oracle、跨后端规范化与双版本对照继续按本方案实施。

## 10. 每次实验的交付记录

结果目录包含 manifest、Jar/资源 hash、启动与 Mixin 绑定记录、实际 backend/能力、逐阶段统计、frame-time 原始序列、配对分析、语义/像素差异图、资源峰值及退出/清理结果。报告先给出实际执行层次和通过的场景，再列出未执行的具体场景及原因。

性能结论对应整包实际运行，并用采样次数、复制与分配、上传 bytes 和状态提交解释工作量变化。实体记录同时给出主体可见、P/C/B/R、draw/compute 和维护成本。数据由实际运行生成。
