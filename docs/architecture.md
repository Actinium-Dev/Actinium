# Actinium 架构说明

最后更新于 2026 年 12 月 19 日。

## 概述

Actinium 是一个客户端模组兼 coremod（`@Mod(clientSideOnly = true)` + `IFMLLoadingPlugin`），面向
Minecraft 1.12.2 / Cleanroom Loader。目标是在旧版客户端引入现代化渲染管线，同时保持光影包、
经典模组内容与性能渲染共存。

渲染栈由根项目与内嵌 Gradle 子项目组成，内嵌模块的 class 合并进同一个 Actinium jar；`moltenvk` 生成独立分发 jar：

- 根项目 `src/main/`：生命周期、配置、兼容层、Mixin 注册与 Actinium 自有渲染代码。
- `shader/`：Iris 风格光影管线（光影包解析、GLSL 变换、render targets、uniform、pipeline）。
- `celeritas-common/`：区块构建、上传、裁剪与绘制引擎（几乎不依赖 Minecraft 类）。
- `glsm/`：OpenGL 状态跟踪、重定向、固定管线模拟与调试设施。
- `GTNHLib/`：渲染原语库（tessellator / VBO / VAO / 后处理 / 顶点格式）。
- `spirv-shader/`：GLSL 变换、SPIR-V 编译与反射、程序链接和预热缓存。
- `sdl-gpu/`：SDL GPU device、资源、管线、材质与交换链后端。
- `lwjgl2-backend/`：原版 Forge LWJGL 2 启动路径的渲染后端。
- `debugger/`：DEBUG 产物专属的诊断实现，依赖 glsm 公共接口；根项目 `src/debug/` 负责页面、配置与 Minecraft 装配。普通入口位于 `src/normal/`。
  自动基准测试的预热、采样状态、帧间隔缓冲和 CSV 导出由 `BenchmarkSession` 负责；
  世界选择、截图、场景准备和客户端退出位于 `src/debug`。普通变体的启动动作入口为空。
  手动渲染现场由 `CaptureSession` 管理请求、帧边界、线程上下文、筛选与 JSONL 输出。
  公共入口位于 glsm 的 `debug.capture`；根项目读取 GUI 配置、处理热键与世界卸载事件。
  会话冻结请求时的筛选条件，按 session、frame、view、operation 关联证据；异步任务显式复制并绑定提交上下文。
  过期与空任务上下文抑制采集，线程退出作用域时恢复原上下文。写入失败结束会话，文件路径和失败状态保留供界面展示。
  调用栈定义按内容共享，每次事件保留独立序号；输出持续写入文件，未设置记录条数上限。
  世界、实体与方块实体入口建立嵌套操作；GLSM 在状态修改位置记录缓存旧值、请求新值及修改栈。
  入口和出口快照直接复制 GLSM 缓存，通过后端查询实际 GL 状态，避免查询触发延迟纹理绑定。
  已知缓存与驱动值分别保存，未知 capability、混合因子和延迟纹理绑定跳过差异判定；SDL 后端标明未执行驱动查询。
  驱动回调保留每次消息，关联回调线程上的当前操作，无法关联时省略操作身份并标明来源。
  资源身份按会话、图形上下文、类型和 native 名称管理，创建分配新身份，存储更新增加代次，删除请求独立记录。
  上下文销毁时移除其资源身份；同号重建与已删除但仍被 GL 引用的对象分别处理。
  program 链接和二进制加载成功后更新可执行资源代次，失败事件保留原代次。
  buffer 可变、不可变及 DSA 存储分配记录提交参数与后端绑定对象，`phase=submitted` 表示分配调用已提交；
  sub-data 写入保留存储代次。手动采集关闭时跳过额外绑定和链接状态查询，证据读取失败结束采集并记录错误。
  纹理分配在实际提交入口记录 mip 层、立方体面、尺寸和格式，DSA 使用显式对象编号；
  绑定式分配查询后端对应目标，proxy 查询跳过记录，缓存更新不重复增加存储代次。
  像素证据只在手动会话选中对象且启用 `PIXELS` 时采集。pass 读取已分配的颜色、深度目标与活跃 2D sampler，
  同次采集的纹理别名共用读取；不同采集事件分别保存。framebuffer 采样使用当前绘制目标，保留 viewport 偏移。
  像素读取直接调用后端并恢复临时绑定，避免产生额外的游戏状态变化事件；整数颜色保留完整 32 位取值。
  PBR 图集上传时按需导出各 mip 的 PNG，保存到会话旁的 `.images` 目录，JSONL 记录相对路径和资源身份。
  读取、保存或恢复失败结束会话；SDL GPU 暂无同步像素读取，事件记录 `backend_readback_unavailable`。
- `moltenvk/`：macOS MoltenVK 原生库与独立 core plugin 分发 jar，不并入主 jar。

## 构建模型

### 子项目依赖方向

```
GTNHLib ← glsm ← celeritas-common ← shader ← 根项目 src/main（compileOnly）
          ├─── lwjgl2-backend
          └─── spirv-shader ← sdl-gpu

moltenvk（独立分发，不参与主 jar 合并）
```

- `GTNHLib`：零子项目依赖，仅测试用 JUnit + LWJGL natives。
- `glsm`：`api project(':GTNHLib')`，并把根项目 `src/lwjglCommon/java`、`src/lwjgl3/java`
  两个 source set 直接并入 main（LWJGL 服务抽象层，Angelica 遗留）。
- `celeritas-common`：`api project(':glsm')`，无 resources。
- `shader`：`api project(':glsm') + project(':GTNHLib') + project(':celeritas-common')`，无 resources。
- `lwjgl2-backend` 和 `spirv-shader` 依赖 `glsm`。`sdl-gpu` 通过 `api project(':spirv-shader')` 使用共享编译器和 GLSM。
- CPU 计时经 `RenderProfiling` 进入 debugger 的 `JgdtRenderProfilerImpl`，由 JGDT 分发
  区间、标记、帧和数值指标。每线程仅保存关联帧号、任务编号与 scope 所需的嵌套状态，
  关闭开关后仍结束已有区间。业务计数器累计快照供各消费者独立计算增量。
  区块任务同时记录排队与执行耗时，上传记录顶点和索引字节及去重后的 section 数。
  `TaskTrace` 保存提交编号、帧号与时间，随构建结果进入上传队列；执行区间及其嵌套区间保留任务编号。
  debugger 通过 JGDT 标记发送带任务与帧关联的排队、执行、取消、失败、结果丢弃与上传事件。上传结果关联共享批次 CPU 区间，
  每个结果分别记录提交字节数；批次结束时记录提交成功或批次失败，GPU 完成时间由 GPU 证据提供。
  关闭采集后已有任务继续记录终态，新任务停止分配编号；世界退出时待上传结果记录为丢弃。
  队列长度与忙碌 worker 数按 builder 分别保存并求和，builder 销毁时删除对应记录。
  云网格、TESR、实体重放和 SDL 后端沿同一接口提交区间与指标；异步云任务和 SDL 上传
  在入队时保存帧号与可选时间戳，子区间继承父任务帧号。动态对象说明仅写入采样区间的 detail。
  SDL 帧指标按 FrameState 分别保存，传输指标按线程对象保存，生命周期结束时移除。
  `GLSMPerfDebug` 经 `GlPerfDiagnostics` 委托 debugger 中的 GL 诊断实现，FFP、流式绘制、
  客户端数组上传与 fence 时间进入同一个 CPU collector。已测量的起止时间直接录入，
  保留执行线程和父区间帧号。辅助来源计数按线程汇总，使用独立的全局计数器基线；
  来源由调用方显式提供，辅助计数、缓存与调度器数据发送为 JGDT 数值指标。不同 provider 使用稳定编号，
  线程计数在空闲时归零，退出线程在最后一次归零后移除。遮挡搜索在执行线程结束区间，并记录提交帧和排队耗时。
- PBR 资源和 shader 状态经 `PbrDiagnostics`、`ShaderDiagnostics` 写入手动现场采集。
  shader 复制颜色、坐标、阶段和材质 ID，事件继承当前对象与异步任务的操作身份。
  PBR 加载、缺失、失败、图集上传与关闭使用资源名称和类型筛选，异常保留完整异常栈。
  每次事件独立保存，共用会话序号；普通产物未安装接收器，关闭采集时跳过对象读取。
  阴影视图与 composite、shadow composite、final 操作按实际执行范围建立作用域，纯 compute pass 同样记录。
  程序选择关联资源身份与输出附件，选中操作在支持的 GL 后端发出包含 session、frame、view、operation 的 marker，
  JSONL 保存相同标签及发送结果，供外部抓帧对照。异常退出恢复父操作。
- 地形现场证据经 `TerrainCapture` 关联任务提交、worker 执行、延迟捕获、网格安装和绘制批次。
  异步操作保存提交时的帧与对象，通过父操作编号关联；旧会话任务进入新会话时停止采集。
  DEBUG 产物为 section 生命周期及每个 pass 的网格分配身份；透明排序更新索引代次并保留构建来源。
  批次缓存保存实际命令对应的 section，筛选匹配任一成员时记录整批状态，字段标明 `shared_batch`。
  GPU 裁剪分别保存输出槽位归属和实际间接命令；按需读取后恢复原 buffer 绑定。
  SDL 阴影体素化记录 section 提供的顶点范围和 region 内调用偏移，随后在同一操作中记录程序与实际 compute 提交。
  相邻范围合并后仍保留每个 section 的贡献，按成员筛选时状态归属为整个共享批次。
  可选 GPU 命令读取抛出异常时，采集写入失败事件与终态并输出日志，渲染继续执行。
  普通产物跳过诊断编号分配、网格来源数组与批次成员列表。
  地形资源证据在模型 quad 和 vanilla 缓冲编码前复制材质、位置、UV、颜色、光照与法线，
  AO 决策、光照缓存和面插值按发生次数写入同一构建操作。记录分别标明世界与 section 局部坐标。
  shader 源码、兼容变换和 SDL 交叉编译结果通过 `ShaderCapture` 写入资源事件，二进制使用 Base64。
  重定向器的启动配置由 DEBUG 入口传入；Celeritas 的 GL 对象名称和阶段分组统一调用 GLSM `GLDebug`。
- Iris 阶段计时经 `RenderStageDiagnostics` 进入统一 CPU collector。世界 pass 按线程保存嵌套状态，
  finally 结束内层 pass 后恢复外层阶段。RenderGlobal 保留原始起止时间；实体与地形的分段累计时间
  作为独立工作量，按线程、阶段和 pass 向 JGDT 输出总量、最大值、样本数及帧范围。
  主循环细分阶段由 debugger 保存时间戳，在帧区间结束前清理未结束阶段；任务队列计时保留首次
  条件检查的开始时间，并在 tick 之前结束。跳过世界渲染时，渲染准备阶段仍正常结束。
- GL 状态诊断经 `RenderStateDiagnostics` 进入 debugger，shader 复制主 framebuffer、
  顶点属性名和 fullscreen 历史纹理等数据。debugger 保存阶段和事件计数，使用 GLSM 查询状态，
  临时纹理单元在 finally 中恢复。实时开关关闭时跳过查询，重复事件逐条输出。
- 像素探针经 `RenderPixelDiagnostics` 进入 debugger，shader 复制纹理编号、尺寸和 DH 状态。
  每个同步探针通过 `PixelReadSession` 管理临时 framebuffer，并在同一次调用结束时删除，
  恢复读写 framebuffer、read buffer、纹理绑定和 pixel-pack 状态。颜色、深度读取分别选择
  对应附件，当前 framebuffer 采样包含 viewport 偏移；不完整附件与读取异常持续记录。
- GPU 计时调用经 glsm/profiling/GpuTimings 进入 debugger 的 OpenGlGpuProfilerImpl。
  查询按原生上下文生命周期保存，以起止查询均可用作为读取条件。结果携带原始帧号、视图、阶段、
  地形通道名称、线程与上下文代次。完成结果发送到 Tracy，失败、取消和容量不足逐次记录日志。
  普通变体未安装实现时直接返回关闭状态。
  上下文销毁前删除当前查询；原生销毁已完成时取消对应记录，禁止访问其他上下文的同号查询。
  `TracyGpuTimelineImpl` 通过 JGDT 发布同一组查询结果，独立分配 16 位查询编号，
  结果发布后释放编号。每个真实上下文首次连接 Tracy GPU 时读取一次驱动时间进行校准。
  GPU 区间必须属于当前 Tracy 连接，重连后丢弃旧连接的延迟结果并重置查询编号。
- 调试通过手动启用工具复现问题。自动掉帧监测、报告和专用会话日志已移除；
  诊断消息逐条进入游戏日志。呈现事件直接交给崩溃记录，保留帧号与提交会话关联。
  性能 HUD 的 FPS、1% low 与轻量统计位于公共模块，普通 Jar 可独立使用。
- `RecordingExports` 管理 JDK Recording 生命周期，JGDT 负责 JFR 事件。`FrameCapture`
  通过 JGDT 加载 RenderDoc、触发抓帧并读取文件结果；根项目负责启动配置和帧边界。
- `debuggerAddonJar` 将诊断实现、JGDT 和专属 Mixin 打成可选附属包。Forge core plugin 注册早期 Mixin，
  主包通过 `DebugExtension` 和 `ServiceLoader` 接入页面、帧回调与热键；未安装附属包时主包不加载诊断实现。
- `moltenvk`：只打包 core plugin 与 macOS 原生库，输出独立 jar。

### 打包

JGDT 全部模块使用官方 Maven 仓库 `https://repo.morphismmc.net/releases`，group 为
`net.morphismmc.jgdt`。八个模块固定为 `0.1.0`，Tracy 固定为 `0.15.0-0.1.0`，
连接生命周期与验证方式见 [Tracy 连接修复](compat/tracy.md)。
依赖的 SHA-256 在构建时校验。全部九个 Java 模块和
Tracy 的六个平台 native 分类器在业务字节码降级后并入 debugger 附属 Jar。保留 JGDT 原包名、
service 注册、Java 11/25 版本化类和 native 校验文件，JFR 录制实现放在 Java 21 目录。
早期入口将 JGDT 和 JFR 包排除出 LaunchClassLoader 转换，将 `jdk.jfr` 委托给平台类加载器，
确保版本化类通过 URLClassLoader 加载。`verifyJgdtArtifacts` 在 Java 21/25 验证实际
Tracy native、JGDT JFR 事件和完整资源；普通包同时检查依赖隔离。`verifyDebuggerAddon` 使用普通主包和
debugger 附属包验证扩展发现，并检查 addon 不包含主模组类。

`remapDebugJar` 为诊断源码生成映射输出，`remapJar` 按诊断编译输出移除专属类、资源和 refmap 条目，再放入普通入口。正式分发产物为普通主 Jar 与 `actinium-debugger-<version>.jar`；完整合并的 DEBUG Jar 仅输出到构建中间目录，供变体验证使用。`verifyDebugVariants` 检查专属内容与 refmap，并在 Java 21、25 子进程验证入口能力和默认关闭状态。详见 `docs/jgdt-debugger-refactor-plan.md`。

- 根项目通过 `mergeEmbeddedLibraryClasses` 将内嵌子项目的输出合并进原始 JAR（`DuplicatesStrategy.FAIL`）。`jar` 写入 `build/intermediates/unmapped`，`remapJar` 生成 `-thin.jar`，`shadowRemapJar` 写入 `build/intermediates/shadow-remapped`；`downgradeJar` 将 Java 8 基础产物写入 `build/intermediates/java8`。`distributionJar` 合并版本化计算实现，独占 `build/libs/Actinium-<version>.jar` 的最终分发路径。
- 必须在配置阶段填写 manifest 的版本、coremod、AT 与内含依赖属性，禁止放入 `jar.doFirst`；否则 `jar` 跳过执行、仅重新打包 Shadow 产物时会丢失 coremod 声明。
- `apiElements`、`runtimeElements` 与 Maven publication 的主归档统一引用 `distributionJar` 的输出及任务依赖。已禁用的 `shadowJar` 不提供发布变体；sources 和 javadocs 按原开关保留。
- GLSM 的 `vector25` source set 使用 Java 25 编译，经单独 Shadow relocation 后放入 `META-INF/versions/25`，避开 Java 8 降级。基础与版本化 `NumericKernels` 使用相同公开签名；Java 25/26/27 已解析 `jdk.incubator.vector` 模块时选择向量实现，普通启动使用标量实现。模块参数由用户提供。
- SDL 的外部 Minecraft 编译文件通过 `sharedMinecraftCompileClasspath(excludedFilePrefixes)` 获取，生产与测试均传入 `['lwjglx-']` 排除相应外部文件。必须在提取外部文件时应用排除规则，禁止过滤整个 `JavaCompile.classpath`；否则会丢失标准项目依赖并使 IDE 模块引用消失。
- `moltenvk` 通过自己的 `distJar` 生成独立分发产物，不进入主 jar。

CPU 测试使用 Gradle 用户目录下的 `actinium-test-runs/<checkout SHA-256>` 作为工作目录，按工作树规范路径隔离。Gradle 缓存位于 D 盘 NTFS 时，配置序列化测试也在该文件系统执行，避免 F 盘 ReFS 的原子替换操作触发 `AccessDeniedException`。

开发约束：

- 子项目不得引用 `com.dhj.actinium` 实现类（`DependencyDirectionTest` 在字节码层检查）；
  跨边界行为通过 bridge、provider 或小接口注入（约定见 `docs/bridges.md`）。
- 新增 render pass 必须明确 framebuffer、program、texture unit、viewport 与混合/深度状态归属。
- 新增 Mixin 必须加入 `MixinConfigurationTest` 覆盖的配置文件。
- 发布前运行 `build`；`check` 会验证自动化测试及 remap jar 结构。

渲染选项的持久化字段、注册页面与实现位置见 `docs/options.md`。

启用 FPS 减速器后，`reducer.guiWorldFpsLimit` 控制窗口可见且有焦点时游戏内界面背后的世界帧率。默认值为 15，设为 0 关闭。渲染线程在世界后处理结束后、HUD 开始前复制主 framebuffer 的颜色。复用帧通过 GLSM 的全屏颜色 blit 恢复背景，随后继续执行物品激活动画、HUD、界面和呈现。blit 使用显式读写 framebuffer 和像素范围，临时关闭裁剪，保留调用方的 viewport、program、纹理单元、混合和深度状态。关闭界面或离开限帧模式时释放颜色纹理。

打开 F3 后，`Display`、`World` 和 `Reuse` 分别显示采样期间每秒呈现、实际绘制世界和复用背景的次数。括号内为对应帧从主循环开始到呈现完成的平均耗时。实机验证场景见[世界与 GUI 绘制频率](fps-reducer-world-render-rate.md)。

## SDL-GPU 后端

根项目将 `spirv-shader` 和 `sdl-gpu` 合并进分发 jar。Iris 通过 GLSM 注册的处理器预热光影程序。`spirv-shader` 负责变换、编译和链接，`sdl-gpu` 负责设备、命令缓冲、纹理与缓冲资源、管线与交换链呈现。开发环境使用 Outlands `feat/non-gl-render-backend-lifecycle` 的窗口事件接口（本地依赖 `2026.11.11-2`），LWJGL Java 绑定与 native 包统一为 `3.4.3`。

后端候选由启动代码检查宿主和依赖后注册到 `RenderBackendCandidates`。SDL provider 不写入分发服务清单，旧 Cleanroom 保留原 OpenGL 服务。SDL 类型只从宿主检查通过的分支加载。视频设置的「图形」页将后端选择、驱动、并行帧数、呈现线程和 OpenGL 版本保存到 `advanced`。启动代码在窗口创建前读取这些设置，修改后须重启。`advanced.gl_version` 控制 OpenGL 核心上下文的探测上限，`0` 从平台上限开始自动探测。

Outlands 管理窗口和输入，并提供与 lwjgl3ify 对应的创建、销毁、能力覆盖及共享 drawable 入口。Actinium 通过回调认领无 GL 窗口，显式 transformer 负责 SDL 专用的呈现与共享 drawable 生命周期。GLSM 继续持有每个 drawable 的逻辑状态，SDL 后端将其应用到自己的 frame/context。退出前必须等待执行中的 GPU 提交并释放窗口认领，再销毁宿主窗口。

GLSM 在初始化时查询设备可用的原生裁剪平面数。少于八个时，固定管线与 Iris 的顶点、片元两阶段属性程序通过插值距离和片元舍弃实现裁剪。SDL Vulkan 在创建设备时协商原生裁剪能力。[裁剪状态与程序变体](mobileglues-clip-cull-distance.md)

SDL 的同次 clear 复用一份 transfer 数据，同次顶点输入 rebind 共用已解析的 VBO native handle。像素上传将 unpack 与 swizzle 合并到一次转换。资源继续由 `ResourceManager` 持有，上传、copy pass 和 fence 回收沿现有 `FrameManager` 生命周期执行。

SDL 3.4.18 之前的 Metal 驱动在释放 fence 时会清除命令缓冲。`FrameManager` 按交换链实际允许的并行帧数持有呈现 fence，等旧帧完成后提交空命令缓冲，促使 SDL 清理已完成的提交，再获取交换链纹理并释放对应 fence。`Submits` 在该驱动范围内用同一把锁保护提交、显式释放 fence、等待设备空闲和修改交换链参数。关闭时先排空呈现请求，再等待设备空闲并释放保留的 fence。

## 初始化链路

1. **`MixinEarly`**（`mixins/` 包，FML plugin 阶段）：实现 `IFMLLoadingPlugin` + `IEarlyMixinLoader`。
   注册 `mixins.actinium.vintage.json` 与 `mixins.actinium.iris.json` 两个 early 配置；
   注册 ASM transformer（`MacDisplayForwardCompatTransformer`、Angelica EarlyRedirector）；
   追加 AngelicaLateTweaker；设 mixin 兼容到 JAVA_11。
2. **`MixinLate`**（late 阶段）：读取 `mixins.actinium.conditions.properties` 的 mod id 门控，
   挑选 conditional 配置加载。
3. **`Actinium.onConstruct`**（`@Mod` 主类）：挂载全部第三方 bridge
   （`RuntimeOptionsBridge`、`EmbeddiumRuntimeOptions`、
   `PostProcessingBridge`、`WorldRendererCompatBridge`、`IrisDebugOptions.Bridge`、
   `GLSMPerfDebugHooks`）；初始化 DH / NeoFontRender 兼容。
4. **`onInit`**：NeoFontRender 初始化、dev 命令注册、Iris fmlInitEvent。

`ActiniumRuntime`（`runtime/` 包）在类加载时静态装载 `SodiumGameOptions` 配置与版本信息，
失败时降级为只读默认值，是全局状态的静态持有者。

## 渲染执行链路

1. `EntityRendererIrisMixin` 在世界渲染中驱动 pipeline：开始世界、prepare、shadow、
   半透明阶段与最终合成。
2. 光影启用时，`CeleritasTerrainPipeline`（shader 子项目）为区块 pass 提供变换后的
   shader program；无光影时使用 `FixedFunctionWorldRenderingPipeline`。
3. `ActiniumWorldRenderer`（根项目 `render/terrain/`）作为区块渲染主入口，实现 Iris 的
   `WorldRendererCompat`，通过 `WorldRendererCompatBridge` 注册给 shader 侧。
4. `PipelineManager` 在维度切换时复用已缓存的管线，并恢复对应的地形设置和上一帧矩阵。光影包重载时销毁管线及其资源，恢复 Minecraft 主 framebuffer。
5. `AdaptiveShadowBoundsTransformer` 在可识别的 PCF helper 入口加入 shadow-map bounds
   early return；仅当 GLSM 性能调试开启且 SSBO/GLSL 4.30 可用时，
   `DeferredWorldRenderingPipeline` 才分配独立 SSBO 并注入运行期 `atomicAdd` 统计。

启用「在半透明地形前绘制方块实体」时，`MixinRenderGlobal.renderBlockLayer` 在 Iris deferred 和原有延迟批次提交之后、半透明地形之前调度区块的 Forge pass 1 TESR。准备和去重状态按外层 `renderWorldPass` 记录，只有同一视图完成 pass 0 的区块 TESR 绘制后才能提前绘制。原位置继续处理普通实体、模组加入 `setTileEntities` 的方块实体以及兼容回调。

提前绘制使用当前世界 framebuffer 与视口。Iris 在 `BLOCK_ENTITIES` 阶段选择 program 和目标；`EarlyBlockEntityRendering` 在返回前恢复读写 framebuffer、program、视口、纹理单元、光照贴图矩阵与亮度坐标，以及深度和混合状态。半透明地形随后按自己的阶段配置绘制状态。

「半透明渲染模式」设为「精细」时，无光影 OpenGL 外层视图按地形、区块 pass 1 TESR、粒子、雨雪和晚绘制云层分别采集颜色与深度。每个分层目标在首次使用时复制主 framebuffer 的深度，GLSM 在分层目标内累积预乘 alpha。地形 shader 按 TESR 深度把后方片元写入第二个颜色附件。合成在 Forge `RenderWorldLastEvent` 和手部绘制前按像素深度混合各层，并写回最近的有效深度。采集与合成结束时恢复 framebuffer、program、纹理绑定、视口和所用的混合与深度状态。

区块 pass 1 TESR 中开启混合和深度测试、关闭深度写入的发光绘制，由 GLSM 把深度采集到独立 framebuffer。普通 TESR 仅在检测到这类绘制后重放，延迟批次和排除重放的 TESR 在提交几何时直接采集。重放期间暂停粒子和声音提交。TESR 层关闭前将发光深度与原深度逐像素取较近值，供地形拆分和分层合成使用。

TESR 实例化批次不新增 pass：`DeferredWorldRenderingPipeline` 为 `Instancing.TEMPLATE` 与
`Instancing.CUBE` 从 `Block`、`BlockTrans`、`Entities`、`EntitiesTrans`、`Shadow`、
`ShadowWater`、`ArmorGlint`、`SpiderEyes` 的程序源码另做一份属性变换，首次查询时链接为
变体程序，并按 `(sourceName, availability, shadow, kind)` 共享，引用模型视图内置量的
非顶点阶段会让该来源退回逐实例绘制。变体沿用所属 pass 的 framebuffer、viewport、
alpha test 与混合覆盖，只替换 program，因此状态归属仍在 `Pass`。CUBE 变体由
`InstancingSupportProvider` 的宿主开关决定可用性。

模型静态源由 `TemplateMeshRegistry` 在注册或更新时按完整顶点、primitive 与扩展属性内容共享。`TemplateBuffer` 保留所有者引用与按需创建的软件工作区；最后一个所有者释放后，GPU 资源按现有帧生命周期退休。模型注册 API 通过 `ModelGeometryProvider` 提交普通矩阵、批量实例或局部树，复用同一队列。当前程序无法保留共享矩阵语义时，API 在入队前返回拒绝。

`TEMPLATE_ATLAS` 使用 88B 实例记录保存原 72B 属性与 atlas 区域，静态源 UV 保持不变。`SHARED_CUBE` 使用 80B 部件与 8B cube 引用，OpenGL 4.3 的顶点 storage 与 SDL GPU 各自直接读取静态描述。普通 `TEMPLATE/CUBE` 继续使用自身能力范围。准备阶段按合法段和实际容量分片，完成需要的上传和 compute 后再沿原顺序绘制；重放引用保留原 buffer、偏移、epoch 与完成同步。

默认关闭的 GPU 模型数据选项控制局部姿态和软件顶点预变换等额外资源。脚下阴影投影由独立的 GPU 阴影投影选项控制，默认关闭，运行时还须满足后端顶点 storage 与当前程序变体要求。标准模型将局部 offset、pivot、角度与父节点提交到 GPU，根矩阵、节点和求值顺序仅追加上传；自定义调用所需矩阵按需在 CPU 合成。软件 compute 输出既有 36B 顶点格式，按真实 pass 的格式与扩展属性要求选择。临时绘制借用输出范围，retained rebake 将结果复制到持久 mesh。脚下阴影保留 CPU 方块采样，由 GPU 计算接收面的投影属性。

`ModelPoseSource` 可提供借用的节点深度数组，本地模型收集直接提供已维护的数据。全量求值借用 source 的 depth order 与分组；增量按已有深度只组织新增节点，通用 source 从自身 depth order 筛选新增范围。dispatch 不再保留第二份节点深度缓存。GL/SDL 的稳定 source 调用仅保存恢复其实际修改的 SSBO 槽位 3、4；source 更新时完整处理求值需要的绑定。

GL 的普通 FFP 实体模型可在原纹理虚调用期间记录已加载静态纹理，再由 atlas 绘制设置物理绑定。逻辑材质保存在收集状态，GLSM 物理绑定只随真实后端调用更新。即时绘制、纹理操作、公开查询和实际外部事件回调会消费待绑定材质；SDL 保留自身原有的延迟原生绑定方式。

透明面裁减默认关闭，使用 32MiB 有界缓存，仅接受已确认的静态 cutout 采样条件。纹理写入、删除和资源重载使相关变体失效。设置界面的 GUI 图元只合并原顺序中相邻且状态相容的内容，在文字、物品、scissor 和自定义回调前提交。

阴影方块实体沿 Forge 的 `hasFastRenderer()` 选择普通或 fast 回调。根项目在
`ShadowRenderer.renderTileEntity` 的 dispatcher 调用范围启用 `ShadowFastTesr`，fast 回调借用
按嵌套深度复用的独立 `Tessellator`，由 AT 开放的 `batchBuffer`、`drawingBatch` 字段保存并恢复
父批次。动画模型继续使用全局缓冲，图集顶点在当前方块实体的 NBT 优先 ID 有效时逐个提交。
提交前恢复阴影入口状态，沿用 Forge `drawBatch(0)` 的图集绑定和绘制状态；覆盖层没有顶点时
直接关闭空批。模型和 TESR 队列分别检查待绘制内容后提交，并保持阴影 pass 开启。
子分派前提交父模型，子调用结束后恢复父 ID 和 GL 状态，父图集缓冲保留到父回调结束。
异常只清理当前调用尚未提交的几何，世界卸载时释放复用缓冲。具体机制与验证场景见
`docs/compat/thebetweenlands.md`。

变体程序与基程序走同一条 `ProgramBuilder`/`ProgramCreator` 路径，因此
`ProgramBinaryCache` 会缓存它们。`Iris.compilePackFolder` 为每个 folder 构建一次性
pipeline 时先调用 `compileInstancedVariants()` 再编译地形程序，使这些二进制在预编译阶段
写入缓存；`compileInstancedVariants()` 只执行一次，之后由各 pass 惰性查询。
`TesrBatchRenderer.beginPass` 也调用它以便批次记录前完成链接；主视图批次与阴影批次都从该入口
进入，两条生产路径均已接线。

粒子实例化同样不新增 pass：`Instancing.PARTICLE` 只变换 `gbuffers_particles` 与
`gbuffers_particles_translucent` 的顶点阶段，可用性恒为尝试状态，链接失败时自动退回。
`ParticleManagerIrisMixin` 在 `renderParticles` 的每个 `BufferBuilder.begin` 之后开启
批次、在对应 `Tessellator.draw` 之前收尾，所以批次边界就是原版 6 个 run。
`ParticleManagerCullingMixin` 在普通与 lit 两个 `Particle.renderParticle` 调用点通过
`@WrapOperation` 接入 `ParticleRunSplitter`。普通入口先做本地视锥判断，
可见粒子再按独立绘制、实例化或原 renderer 路径执行；lit 入口保留粒子自有缓冲和提交规则。
实现 `IndependentParticleDraw` 的粒子使用独立 draw 边界，返回后恢复所属 run。
ReplayMod 全景和 Blender 导出需要逐粒子回调。仅在这两种捕获期间，通过 `Operation` 调用
ReplayMod 的重定向，暂停主视角剔除、实例化和延迟合批。普通录制、回放、平面视频和游戏画面
使用 `Particle::renderParticle`。Blender 导出时模型部件走含原版显示列表调用的路径。
ReplayMod 导出时，地形构建器会等当前视角的搜索完成，按队列上限分批构建并上传新发现的区块。
同一入口里 `ParticleRunSplitter` 按 sprite 透明度切换 `gbuffers_particles(_translucent)` 的
声明并在 `renderParticles` 返回时恢复，切分只取决于是否存在延迟管线，与批次开关无关：
关闭批次时 translucent 粒子仍会切到 translucent 程序。粒子 quad 网格只有位置与角点 UV，
中心、半宽、颜色与 lightmap 来自实例属性，FFP 顶点着色器为 `PARTICLE` 单独声明
`vec2 a_TexCoord0`，不声明顶点色、lightmap 与法线属性以免与实例属性共用槽位；网格没有法线，
pack 变体与 FFP 都用常量法线 `(0, 0, 1)`，与 billboard 朝向一致，不再读取未提供的 location 4。

粒子在确认原版取光指令和调用包装后，按三轴向下取整的结果复用不可变的 `BlockPos`。每次仍检查区块是否加载、获取世界亮度并合并动态光。每个粒子首次绘制时保存同类共享的描述符绑定，注册与重载使旧绑定失效。已有绑定通过一次 volatile 读取取得描述符，首次绑定与清空操作使用同一把锁。

第 0 至 2 层的自定义粒子直接写入共享 `BufferBuilder`。当缓冲区为空且使用标准粒子格式时，
`ParticleQuadDecoder` 逐面验证本次追加的四边形。全部符合相机朝向、矩形 UV、逐面同色和同光照要求时，
`ParticleInstancer` 才撤回顶点。任一面解码失败时保留本次全部顶点，后续粒子继续追加到原缓冲区，
直到下一次共享提交。实例按原顺序存入连续缓冲区，只有相邻且实际应用的渲染状态和透明度声明一致的实例才共用一次绘制。关闭 alpha test 或混合时，分组忽略对应的函数、阈值或因子。

粒子自行提交共享缓冲区时，`ParticleDrawBoundary` 先绘制已积累的实例。粒子继续执行自己的
`draw()` 和 `begin()`，返回后恢复收集。独立缓冲区的提交排在尚未提交的共享缓冲区之前。
自定义粒子切换帧缓冲、视口、着色程序或模型视图矩阵后，后续顶点留在共享缓冲区。
提交此前的实例时临时恢复该层的绘制环境，结束后恢复自定义粒子的状态。
第 3 层（`renderLitParticles`）继续由粒子自行管理缓冲区。禁止在回调前对共享缓冲区执行 `begin()`，
否则原版大爆炸等自绘粒子会抛出 `Already building!`。

无光影且开启延迟粒子合批和直接内存访问时，`DeferredDrawBatcher` 可合并独立缓冲区和第 3 层已提交的
连续 `GL_QUADS`。它要求固定管线光照关闭、纹理单元 0 激活，接受 `POSITION_TEX_COLOR`、
`POSITION_TEX_LMAP_COLOR`、`POSITION_TEX_COLOR_NORMAL`、标准粒子格式及追加法线和填充的原版爆炸格式。
GLSM 在改变绘制状态、矩阵、纹理内容、framebuffer 或执行外部绘制前提交当前批次。光影包、外部程序、
显示列表和带额外方块元数据的提交沿原绘制路径执行。

外部队列可在客户端渲染线程调用 `com.gtnewhorizons.angelica.api.particles.ParticleRendering.renderBatch(boolean translucent, Runnable draw)`。
例如 `ParticleRendering.renderBatch(true, queue::draw)` 将整个队列放入半透明粒子阶段。调用方负责配对
`begin()` 和 `draw()` 并恢复自有 GL 状态。Actinium 在回调退出时恢复外层阶段。关闭合批时回调仍执行一次。
只需切换粒子阶段的调用方可继续使用 `beginParticleDraw()` 和 `endParticleDraw(token)`。

普通实体的 `Tessellator.draw()` 使用当前实体或附加层的批处理资格。首次观察时执行原绘制，
通过检查后，后续同材质、同实体分组的连续纹理四边形可以共用顶点流。物品与模型、外部绘制、
纹理更新和目标切换会结束当前片段。每个附加层独立记录即时绘制次数并在退出时恢复父级资格。
带光照的几何必须满足当前 pass 的光源、材质和法线变换要求。箭在关闭固定管线光照时可合批，
经验球在光照开启且缩放后的法线长度需要保留时沿原路径绘制。

掉落物、第三人称手持物和普通实体绘制的物品共用 `ItemModelGeometry`。启用 Forge 的 `allowEmissiveItems` 时，
所有方向及通用面的顶点都使用 `ITEM` 格式且允许漫反射的稳定模型可实例化。带独立光照坐标或关闭漫反射的面
由 Forge 绘制整个模型。资源重载会清除缓存，后续绘制重新采样模型，每次提交使用当前实体光照。

当掉落物模型无法确认稳定性时，`FastLitItemRenderer` 仍执行模型和逐面的着色回调。最外层绘制完成后，`DroppedItemInstancer` 核对实际输出的 `ITEM` 顶点数和全部顶点数据。每个模型只保存一份首次提交的模板。顶点有变化、光照或法线不符合要求、GTNHLib 正在编译、资源包要求即时绘制时，继续提交原缓冲区。资源重载清除模板。

世界实体的最外层 `Render.doRender` 及其附加层可直接调用 `RenderItem.renderItem(stack, transform)`
或带实体参数的重载，使用 `GROUND`、`NONE`、`FIXED`、`HEAD`。Actinium 在 Forge 返回视角变换后的模型时
检查物品图集、颜色、法线变换、光源、程序、绘制目标和材质。通过检查的物品沿用手持物附魔效果，
只对掉落物应用 `glintWorld`。首次观察执行原绘制，后续同一实体使用同一渲染器时可提交实例。
更换渲染器后重新观察。共享渲染器的不同实体分别记录资格。
GUI、第一人称、轮廓、阴影、递归绘制、嵌套 TESR、自定义物品绘制和资源包专用效果沿原路径执行。
展示框重新设置灯光后若与实体阶段不符，或头部透明物品关闭深度写入时，也执行原绘制。
启用光影时，新接入的四种变换仅接受正交且单位长度的模型基向量。

主视图的原始 model-view 以实体脚部为输入原点。捕获相机时从逆矩阵求出实际相机位置，缓存以该相机为原点的矩阵，供主地形、`gbufferModelView` 与阴影裁剪使用。阴影矩阵、网格吸附和阴影绘制原点使用同一实际相机位置。原版实体裁剪保留完整 model-view，Celeritas viewport 的裁剪平面与 raster occluder 则使用相机相对矩阵。[第三人称阴影坐标与验证方案](compat/third-person-shadows.md)

`TesrBrackets` 为启用批处理的主模型和每次实际执行的 layer 建立模型提交范围。`ModelPartBatcher` 在首个有效部件解析 `GLContextState`、材质、pass 与实例属性，按普通纹理和 atlas 分别绑定 `RetainedTesrGroups.ModelTarget`。后续部件直接使用已绑定的 group，继续提交自己的 mesh、pose 和原有 run、Peel、glint、阴影记录。地形每个 layer 共用一份矩阵，并在后续准备前检查 pending；世界 min/max height 在 `initRenderer` 缓存，随世界切换和 renderer reload 更新。上述 CPU 数据准备使用所属 pass 的 framebuffer、program、viewport、texture unit 与深度/混合设置。

模板缓存命中的首部件共用一次资格检查，冷 capture 在外部 builder 回调后重新解析其实际状态。local-pose 资格与普通纹理、atlas 的模板变体能力由模型目标绑定和 refresh 保存，已有状态失效通知负责更新。多 cube 的 mesh/run 成本继续按实际提交计算。CPU 姿态合成由父矩阵直接写出首个有效平移，随后按原顺序执行剩余变换，工作矩阵沿原池复用。已清空的提交范围直接返回，常规 packed 收集复用 group 构造时已有的 shader 解析结果。

MV 与 UV 矩阵缓存同时比较 `GLContextState` 对象身份和对应 generation，切换上下文时重新读取。模型提交目标由 `ModelDrawInputsInvalidator` 主动失效：GLSM 在有效输入实际改变时清除 context 订阅并通知，shader 和其它逻辑状态通过轻量 `ModelDrawInputs` 通知当前订阅者。该桥接类只持通知接口；没有活动提交目标时，通知直接返回。模型范围重新解析目标后再订阅。

提交目标的失效覆盖材质与纹理、UV、实例属性、ID、pass、资格、资源变更，以及属性恢复、批次切换和递归调用。模型位姿以显式矩阵逐部件传入。范围栈与目标对象预分配并复用，嵌套进入时解除父目标，结束时清理当前引用；入队过程中收到通知时，在完成当前记录的 `finally` 中清理，以保留该次记录使用的输入。

`EntityVisibility` 先判断有效 bounding box 的地形可见性，可见时直接返回，遮挡时再查询 glowing 和 always-visible-name metadata。`EntityDataEntriesTransformer` 将 `EntityDataManager` 构造时的 Map 替换为 fastutil `Int2ObjectOpenHashMap`，客户端主线程的 `getEntry` 通过 `Int2ObjectMap.get(int)` 读取同一份存储，跳过单值读锁和装箱。注册、dirty、通知、序列化与原异常报告继续使用该存储，集合自身接受任意 int 键，metadata 协议范围由上层数据管理器决定。服务端和其他线程执行原锁路径。客户端直读采用主线程更新规则，外部异步 metadata 写入与该路径不互斥。

`LivingRenderEvents` 在首次取得各事件 `ListenerList` 后，按实际 bus ID 查询当前监听器。`RenderLivingEvent.Pre/Post` 与 `Specials.Pre/Post` 的空监听路径跳过事件构造；有监听时创建原事件并交给真实 `EventBus.post`，保留动态注册、取消与异常处理。

`ClientRenderThread` 由显示创建与 GLSM 初始化显式注册，类本身不依赖 Minecraft 或 GL 初始化。GLSM 注册时先采用调用线程已绑定的 context，再更新主线程身份与 `mainCtx`；辅助 drawable、splash 的绑定不改变主线程身份。SDL 的渲染线程与窗口线程分别沿原有 frame 生命周期和 `MainThreadPump` 执行。

`EntityRenderCalls` 在主绘制和 multipass 入口开启 `EntityLighting` scope，复用坐标、World 与已定位 Chunk。已注册客户端线程直接取得稳定实例，其他线程使用独立 ThreadLocal，嵌套调用保留父 scope。packed light 与 float brightness 分别缓存；float 按需通过 Chunk 的 `getLightSubtracted` 和当前天空衰减取亮度，或沿 World 亮度入口采样，动态实体光照在 packed 路径合并。五邻点采光中，与中心同区块的有效位置直接复用已定位 Chunk，跨区块位置继续检查加载状态。scope 结束清除实体、World 与 Chunk 引用。

`EntityNames` 在已注册的 `EntityEntry` 上复用默认译文，语言替换或注入时更新 generation。自定义名称与子类 `getName()` 继续执行原虚方法。`applyRotations` 的 Dinnerbone/Grumm 判断在名称含有 `§` 时调用原版去格式方法，否则直接使用原字符串，保留 cape 条件。观察者与创造模式按连接、player-info revision 和 UUID 复用同一 `NetworkPlayerInfo` 活对象；ADD/REMOVE 使引用更新，游戏模式从该对象当前字段读取，其他 UUID 的查询不替换实体皮肤字段。

实体循环对一次访问只解析一个 renderer，`shouldRender`、主绘制与 multipass 判断共用一次 `EntityRendererSelection`，仍执行 RenderManager 原方法主体。普通访问使用直接字段，嵌套时保存父选择，异常结束时恢复；outline 和 multipass 的原实体列表配合复用的平行 renderer 数组保持顺序。同次访问保持初选 renderer，下次访问重新解析动态注册与玩家皮肤。

`WorldClient` 通过 `ClientWorldEntityQueries` 提供活体推挤候选查询，由客户端世界持有 `ClientEntityQueries` 状态。查询使用区块已有的玩家类型索引，保留原 X/Z 闭区间、section 顺序和原队伍谓词，在调用谓词前按引用排除当前实体；预分配的查询状态支持同步重入，结束清除引用，结果列表保持独立可变。活体调用点仅分派到世界接口，逻辑服务端继续调用原世界查询，碰撞和挤压处理仍由原方法执行。

`ClientVisibleChunks` 按玩家所在 chunk 与渲染距离复用客户端可见区块 Set。输入变化时在原 Set 中重建范围并裁剪上一轮活动集合，范围不变时跳过坐标构造与无效 `retainAll`；后续区块更新和每次 `buildList` profiler 配对继续执行。缓存由每个客户端世界独立持有。 `MixinWorldClient` 保留显式构造器，以将字段初始化行号与 Sponge 识别的构造器正文范围分开，确保原 tracker 和新增查询状态都合并到目标构造器。

`ShadowRenderingState` 直接读取 GLSM 与内置 Iris API 的阴影状态。主实体循环按当前 pass 读取一次状态，阴影可见性规则位于 `EntityVisibility`；睡眠状态在循环入口读取，outline 列表仅在消费它的 pass 0 收集。

实体投影阴影通过显式材质、纹理和 pass 输入取得 `ShadowInstanceWriter`，实例记录期间保留入口纹理绑定，批次绘制负责应用阴影纹理、混合与深度写入状态。GLSM 跟踪与实际后端绑定保持一致，首次加载阴影纹理后恢复调用者绑定；即时 Tessellator 路径继续执行原有状态设置。阴影调用结束时仍恢复白色、关闭混合并开启深度写入。

FFP 原生流式模型组使用 `PackedInstanceRecords` 直接记录最终 TEMPLATE/CUBE 实例格式，按原有 group、纹理矩阵 run 和模板桶绘制。需要 retained 快照、glint、光影或阴影录制的提交继续保存对应列数据；同帧混合记录保持统一的部件索引。最终记录缓冲由 group 复用，在 TTL 清理和整体销毁时释放，容量计入缓存内存统计。

`InstanceRing` 通过后端提供的 `InstanceUploadBuffer` 预留并提交实例范围。GL 使用原有能力检测、持久映射和 fence；SDL 直接写现有 transfer arena，在提交时记录 GPU 上传。SDL GPU 目标范围跨帧连续追加，仅在容量绕回时 cycle 并更新重放代次，已编码命令继续引用原资源。通用 persistent map 的稳定指针语义保持原有实现。

主视图与阴影视图分别在 `prepareFrame` 消费地形异步任务；渲染距离变化时先消费旧 section manager 的队列，再执行 reload。动态光源完成本 tick 的采集后，仅在存在待重建 section 时创建可见性查询并消费队列，非空队列继续每帧处理。

`ModelRendererIrisMixin` 的 `render` / `renderWithRotation` 仅委托给 mixin 包外的 `ModelPartRendererImpl`。批次开启、当前为 model-view 且未录制 display list 时，预分配 pose 栈计算部件变换，以显式 `Matrix4fc` 传给 `ModelPartBatcher`。标准 child 直接递归，自定义 child 恢复父 pose 后执行真实虚调用；某个 part 被批次拒绝时，只在该 pose 下绘制这个 part 的几何，随后继续处理 children。普通入口与单部件入口分别保持原版 offset 和旋转顺序，原 display-list / immediate 路径继续服务对应场景。

`ModelAnimationReuseTransformer` 只修改 `VanillaModelAnimationTargets` 中已分析原版模型的 `render` 内 `setRotationAngles` 调用。renderer 原始计算由 `PreparedModelAnimation.prepare` 执行，主模型 scope 仅在同一 model、entity 与六个 float 输入完全匹配时消费一次结果；其它调用执行原 typed 动画方法。scope 与嵌套栈复用预分配状态，结束或异常时清除引用。

固定功能管线已绑定实例目标时，`RetainedTesrGroups` 直接记录模板或立方体属性。附魔、重放、可编程光影和分层透明沿原模型提交顺序绘制。充能苦力怕与凋灵护盾先匹配内置图层，扩展图层按注册顺序查找。实体纹理仍按线程独立维护嵌套作用域，渲染线程只复用自己的栈引用。

实体调用由 `EntityRenderCalls` 与 `TesrBrackets` 接收 primitive 参数，直接执行主模型、layer、颜色、nameplate、RenderManager 模型/effects/bounds/multipass，并管理掉落物 scope。普通/fast TESR 与 Beacon、chest、ender chest、sign、skull 经 typed `TileEntityRenderCalls` 和访问接口执行；手持物品与 armor glint 使用 typed `ItemRenderCalls`。粒子的逐对象选择与直接调用位于 `ParticleRunSplitter`，shadow pass 的逐实体和方块实体调用同样保留 primitive 签名。阴影、火焰和 TESR 光照缓存直接调用 `World`，未改变的 `EntityPhase` 共用不变实例。

除上述导出回调外，逐实体、部件、layer、particle 和 TESR 热路径必须使用 typed 入口，禁止通过 `Operation.call(Object...)` 传递 primitive，禁止逐次创建捕获 callback；否则会生成 `Object[]`、装箱值和 closure。Mixin 只连接 typed 调用与访问接口，业务逻辑放在 mixin 包外。每 pass 外围的 `WrapMethod` 继续管理整体 scope，glow 重放使用既有 entry 自身的 `Runnable` 实现。

`InstancedTemplateRenderer` 从 `InstanceRing.reserve` 取得现有持久 ring 的 mapped 地址，TEMPLATE/CUBE gather 直接写入该范围；`commit` 调用后端的 `onPersistentBufferWrite` 发布已完成的写入。原列数据继续服务 retained、分组与重放，slice 沿已有 fence 回收。持久映射不可用或 ring 范围不足时，按原 staging/upload/orphan 选择规则执行。

`VertexTransform` 将常用 batch 格式的变换和 native 输出合为一遍，连续相同 packed normal 共用变换结果，`SegmentedBufferBuilder` 使用同一写入实现。`FastVertexLayout` 在格式构建时保存预选的 `VertexWriter[]`；`TessellatorStreamingDrawer` 对 16 种 canonical 格式直接打包，custom 与 `LIGHTF` 使用 generic writer。
原版 `BufferBuilder` 的 `ITEM` 立即绘制在共享数组尚未生成时直接重排原始字节。已生成的共享数组继续用于绘制，保留调用方对顶点的修改。即时打包可借用 `SharedVertexLayout.PackedVertices` 的复用数组，`reset` 结束借用期限。retained、录制和模板在保留数据前取得自有副本。

实体脚下阴影由薄 `MixinRenderEntityShadowBatch` 委托 `EntityShadowRendererImpl`，按 1.12.2 的实体插值、采样范围、接收面条件、亮度与 alpha 生成矩形。`TesrLightCache` 按帧与世界复用 `ShadowReceiver`，一次取得接收面条件、邻居光照与 bounds，帧开始或世界切换时使样本失效。每个有效 receiver 写一条 56B `Instancing.SHADOW` 记录，包含 origin/span、UV 范围、颜色、light、IDs 与 overlay；顶点 shader 展开四个 corner、UV 并应用所属 run 的 model-view。

`RetainedTesrGroups` 通过既有 `LayerDrawHook` 在原 layer 顺序中提交阴影实例，按连续 model-view 分 run，复用实体 `InstanceRing` 和 fence。framebuffer、viewport、program、纹理与深度/混合状态继续归所属 layer/pass，GL 与 SDL 经各自 native 实例路径执行。基础 shader 为 GLSL 330，需后端实例化及 FFP shader 支持；Iris 按当前 pass 的 SHADOW variant 动态判断，资格不足时生成四顶点并沿既有 `queueEntityEffect` / 原 draw 路径提交。

GUI 在同一帧共用 scale 计算结果。格式码移除与倒置名称匹配沿用原版文本处理。各组构建、行为测试和实机对照见 [渲染优化验证记录](rendering-optimization-validation.md)。

### 世界渲染扩展

超分和帧生成分别由 `WorldRenderingApi`、`FrameGenerationApi` 注册与选择。渲染线程在
`WorldPass.renderOuter()` 进入主显示目标的 pass 2 时应用选择。两者都停用时，世界直接绘制到
原版目标。扩展要求桌面 OpenGL 3.0 或更高版本、可采样的颜色与深度附件。SDL GPU、OpenGL ES、
立体色差和嵌套视图各自沿用原有绘制流程。

`WorldFrameDispatch` 调用 `plan()` 选择输入尺寸。单独启用帧生成或超分选择
`FramePlan.bypass()` 且仍需插帧时，世界目标保持原生尺寸。时序超分通过 `TemporalSession`
接收历史失效通知，再选择投影抖动。检测到光影包的 `TAA`、`TEMPORAL_AA` 或
`TEMPORAL_ANTIALIASING` 已启用时，时序 provider 必须通过
`toleratesShaderPackTemporalAA()` 明确允许叠加时域滤波。

Iris 通过 `WorldViewBridge` 读取当前世界目标。普通光影包在 final 后执行超分。光影包声明
`actinium.temporal.scene` 且 provider 接受格式和颜色空间时，Actinium 在 final 前执行一次重建，
Iris 用原生分辨率完成 final。原始 composite 附件仍用于下帧历史。原版后处理、Forge 世界叠加和
界面使用原生目标。回调失败时记录错误、关闭失败会话，并尽可能用已有场景颜色完成本帧。

### 运动矢量与帧生成

`TemporalFrameInputs` 汇集光影包、外部数据源和内置渲染结果。相机重投影使用深度、逆矩阵以及
双精度渲染原点差，天空只跟随方向变化。动态几何按对象和部件配对，在可见深度上写入运动。
`RG16F` 矢量从当前帧指向上一帧，单位为输入像素，向右、向上为正。首帧与历史重置帧使用零矢量。
Iris 手部随世界绘制，原版手部另有原生尺寸的运动、覆盖和深度图。

`FrameGenerationDispatch` 在超分前调用 `prepare()`。原版后处理结束后，`PresentationImages`
保存无 HUD 画面，在主 framebuffer 的 alpha 通道采集界面覆盖率，提取预乘 alpha 的 UI 后恢复原始
alpha。生成器在 `generate()` 借用完整画面、无 HUD 画面和 UI，按显示顺序返回中间图像。
`FramePacer` 将这些图像和真实帧安排在同一个限帧周期内。生成帧不推进游戏逻辑或帧历史。

默认由 OpenGL 窗口交换缓冲区。Windows 上的 Outlands SDL 窗口还可通过
`VulkanFrameGenerationSession` 选择独立 Vulkan 子窗口。Actinium 管理窗口、交换链与呈现，
addon 管理 Vulkan 设备、跨 API 共享和算法资源。只有真实帧完成交换后，`WorldRenderFrames.displayed()`
才提交相机、几何和生成器历史。界面复用世界背景、帧中断或跳过交换时清除连续性。

[世界渲染扩展开发指南](world-rendering-extension.md) 列出接口时序、光影包声明、纹理归属、
Vulkan 同步要求和验证场景。

## 根项目包详解（`com.dhj.actinium`）

### 顶层与生命周期

- **根包**：`Actinium`（`@Mod` 主类，FML 生命周期事件挂 bridge、F3 渲染器信息）。
- **`runtime/`**：`ActiniumRuntime` —— 静态持有 MODID、logger、版本号与 `SodiumGameOptions`。
- **`loading/fml/`**：`transformers/MacDisplayForwardCompatTransformer` —— ASM transformer，
  为 macOS 的 `Display.create()` 注入 `GLFW_OPENGL_FORWARD_COMPAT` hint，防止 core context
  回退到 2.1；由 `MixinEarly` 注册。

### Mixin 组织

- **`mixins/`（复数，装载器）**：`MixinEarly`、`MixinLate` —— early/late 配置注册与条件门控。
- **`mixin/`（单数，注入类本体）**：
  - `mixin/core/terrain`：`BufferBuilderMixin`（经 iris.json 注册）。
  - `mixin/core/vertex`：`MixinVertexFormat`（经 iris.json 注册）——在 `addElement`/`clear`
    时重建挂在格式上的预计算布局数组。
  - `mixin/features/iris`（含 `startup/`）：约 35 个 Iris 兼容注入
    （实体、粒子、渲染器、纹理地图接入与启动期纹理注入）。
  - `mixin/mod/`：按模组分组的 conditional 注入 —— `betterfoliage`、`ccl`、`dh`（7 个）、
    `gibbed`、`hbm`（2 类，机器状态与世界光照兼容）、`ichunutil`、`littletiles`（2 类，
    TE 顶点缓存接入区块网格）、`lumenized`、`revoui`、
    `voxelmap`（3 类，小地图兼容）；
    `stellarcore` 为空目录（规划占位）。
  - `mixin/vintage/`：原版 1.12.2 注入分支 —— `core`（Minecraft/RenderGlobal/Tessellator/
    纹理上传）、`core/collections`、`core/crash`（SplashProgress）、`core/frustum`、
    `core/startup`（启动序列）、`core/terrain`（大量 Accessor + RenderGlobal/
    ClientChunkManager 等）、`core/vertex`、`features/mipmaps`、`features/options`、
    `features/render/tileentity/piston`、`features/textures`、`fontrenderer`、`gui`；
    `diagnostics` 为空目录。
  - `mixin/dediag`：空目录（dedicated-server 诊断分支预留）。

### 配置

- **`config/`**：`ActiniumConfig`（静态功能开关：enableIris、enableCeleritas、
  enableThreadedChunkBuilding 等）、`ActiniumRuntimeOptions`（运行时选项，`actinium.*`
  系统属性优先，回退 `SodiumGameOptions`）、`AnimationMode` / `ManagedEnum`（动画模式枚举）。

内存访问、模型批次/显示列表、快速物品渲染/显示列表、延迟粒子批次共六项功能 override 在启动时解析一次；未提供 override 时继续读取 GUI 当前值。长期 debug 开关继续按各自现有 GUI 设置处理。

### 兼容层（业务逻辑，mixin 只做注入）

- **`compat/` 根**：`MixinReEntranceLockFix` —— late mixin 配置入队前的 re-entrance lock
  清理与类预加载修复。
- **`compat/ccl/`**：`GlStateTrackerSnapshot` —— CCL 状态跟踪快照（配 `mixin/mod/ccl`）。
- **DH 兼容**由 `shader` 子项目的 `net.coderbot.iris.compat.dh` 通过 DH API 实现。
  `DhRenderer` 在启用光影时请求延迟绘制透明 LOD，并在 DH API 7.3 及以上指定带偏移的顶点格式。
  `LodRendererEvents` 在每次绘制前注册对应的地形程序和帧缓冲，清理时注销。
  `IrisLodRenderProgram` 通过 `IDhApiShaderProgram` 绑定与顶点格式匹配的 VAO。
  DH 负责上传顶点、绑定索引缓冲和发起绘制。兼容记录见 `docs/compat/dh.md`。
- **`compat/farmersfuturedelight/`**：`FarmersFutureDelightCompat` —— 含水方块识别（`waterlogged`
  属性、`Material.WATER` 方块、水面模型类名）与 translucent 层判定，供 mesher 与
  `VintageBlockRenderer` 把含水方块的水面按水身份与 fluid 材质写出。
- **`compat/fluidlogged/`**：`FluidloggedCompat`、`FluidStateStorage`、`FluidloggedBlockAccess`
  —— 流体方块状态存取，供区块克隆离线读取。
- **`compat/gibbed/`**：`ActiniumModelRenderer` —— Gibbed 尸块渲染模型扩展。
- **`compat/hbm/`**：`HbmRenderStateCompat` —— HBM attribute scope 到 GLSM 状态栈的映射，
  以及方块实体世界 lightmap 同步（RenderUtil 走 `mixin/mod/hbm`，方块实体侧走
  `mixin/early/hbm`，后者按 `isHbmInstalled()` 运行时门控）；`HbmWeaponDepthCompat` ——
  Sedna 武器第一人称渲染的手部深度接管（用 Actinium 的光影状态回答 HBM 的 OptiFine 探针，
  避免它在 Iris 手部 pass 内清空世界深度），配 `mixin/mod/hbm` 的 `MixinItemRenderWeaponBase`。
- **`compat/ichunutil/`**：`PortalViewportFactory` / `PortalViewportProvider` /
  `PortalChunkRenderMatrices` / `PortalRenderState` / `WorldBoxVisibility`
  —— 传送门视口与渲染状态管理。
- **`compat/lumenized/`**：GTCEu 和 Lumenized 共用 `BloomPass`。场景尺寸、颜色与 FBO 编号取自
  `TranslucencyLayers.worldFramebuffer()`。首次清颜色前，`BloomDepthAttachment` 按本视图实际的深度和模板
  更新附件并检查完整性。`BloomStateGuard` 退出时解除借用，恢复读写目标、着色程序、视口、纹理和绘制状态。
  嵌套调用使用独立泛光目标。空组判定和遮挡测试见 [Bloom 兼容说明](compat/lumenized.md)。
- **`compat/modernui/`**：`MuiGuiScaleHook` —— ModernUI 界面缩放钩子。
- **`compat/neofontrender/`**：`NeoFontRenderCompat` —— NeoFontRender 初始化兼容。
- **`compat/rfp2/`**：空目录（规划占位）。
- **`compat/voxelmap/`**：`VoxelMapCompat` —— VoxelMap 小地图兼容桥（CPU 纹理路径
  强制、mipmap 回退判定、跨 mixin 共享的 scissor 活动标志，配 `mixin/mod/voxelmap`）。
- **`compat/sodium/`**：Embeddium/钠配置引导与选项扩展收集 —— `ActiniumConfigBootstrap`、
  `ActiniumApplyActions(Impl)`、`ActiniumFlagHook`、`LegacyExtensionEntryPoint` /
  `LegacyOptionAdapter`、`OptionGUIConstructionBridge`。

### 渲染

- **`render/` 根**：`EndPortal*` 一组（CompositeLogic/CompositeRenderer/Geometry/Layers/Mesh/
  Projection/Renderer/ActivePassScope/BlockEntityIdScope —— 末地传送门复合渲染管线）、
  `FastLitItemDisplayListCache`、`BufferBuilderStreamingDrawer`、`VanillaBufferBuilderRenderer` /
  `VanillaVertexBufferRenderer`、`ProjectiveTexCoordBuffer/Writer`、`GuiGlStateBoundary`、
  `RevoScreenEffectsGradient`。
- **`render/vertex/`**：`BufferBuilder` 写入热路径的直接内存化 —— `DirectBufferAddress`
  （共享 `sun.misc.Unsafe` 的唯一持有点；buffer 地址解析复用 GTNHLib
  `MemoryUtilities.memAddress0`）、`FastVertexLayout` +
  `FastVertexLayoutCalculator`（每格式预计算的元素偏移与跳 PADDING 推进环，状态挂在
  `VertexFormat` 上而非共享的 element 实例）、`VertexWriter` 接口与按元素类型的
  预构建单例（`Byte/Short/Int/FloatVertexWriter` + `VertexWriters` 工厂），由
  `BufferBuilderMixin` 的 overwrite 消费。
- **`render/entity/`**：`EntityGatherer` —— 按两个 pass 收集待渲染实体。
- **`render/frustum/`**：`IClippingHelper` —— 裁剪辅助接口（配 `mixin/vintage/core/frustum`）。
- **`render/terrain/`**：`ActiniumWorldRenderer`（`SimpleWorldRenderer` 扩展，区块渲染主入口，
  implements Iris `WorldRendererCompat`）、`CameraHelper`、`TileEntityBatchDrawGuard`、
  `VintageRenderPassConfigurationBuilder`、`VintageRenderSectionManager`。
- **`render/terrain/compile/`**：`VintageChunkBuildContext`、`ChunkBufferBuilder`（交给
  `BlockRendererDispatcher` 的区块构建 buffer，携带构建上下文、render layer 与原版回退标记）、
  `ChunkBlockRendererRouter`（dispatcher 快速路径的资格判定）；`compile/light/`：`LightDataCache`、
  `VintageDiffuseProvider`；`compile/pipeline/`：`VintageBlockRenderer`；`compile/task/`：
  `ChunkBuilderMeshingTask`（区块网格构建任务，同时承担延迟方块的扫描、主线程捕获与构建线程收尾）。
  普通 `LAYERS` 分支由 `ChunkBuilderMeshingTask.renderBlockLayer` 统一调用
  `BlockRendererDispatcher.renderBlock`，
  `MixinBlockRendererDispatcher` 只包裹该方法内部的 `BlockModelRenderer.renderModel` 调用点：
  谓词命中时交给 `VintageBlockRenderer.renderModel` 用 dispatcher 已选模型渲染，否则原样调用；
  shader layer override 不经 dispatcher，直接调用 `renderBlock(..., false)` 保留
  `allowRenderPassOptimization=false`。Snow Real Magic、ArchitectureCraft 与 Fluidlogged 的状态经
  `beginVanillaBlockRender` / `beginVanillaFluidRender` 写在 buffer 上，把该次渲染留在原版路径；
  Better Foliage 与 RLFoliage 的适配器注入 `renderBlockLayer`，因此构建线程渲染与延迟方块的主线程
  捕获走同一条判定与渲染调用链。
- **`render/terrain/deferred/`**：`DeferredMeshScheduler`（池化 buffers、快照与 capture 的所有者，
  important 队列与按距离排序的普通队列）、`DeferredSectionMesh`（跨线程传递的 mesh，内含
  `DeferredCapture` 原始顶点池）、`DeferredFinishTask`（构建线程收尾任务）、`DeferredBlock`、
  `ObjectPool`。判据由 `rendering/BlockRenderSafetyRegistry` 提供。
- **`render/terrain/fog/`**：`GLStateManagerFogService`，FogService SPI 实现。
- **`render/terrain/sprite/`**：`SpriteUtil`。

### 性能指示器

`com.dhj.actinium.hud` 按职责拆为六个子包：`layout` 保存行类型与唯一布局，`frame` 统计帧时间窗口，`system` 在独立守护线程采集 OSHI 硬件数据，`metric` 按刷新间隔发布快照并维护世界会话极值，`render` 生成文本与绘制 HUD，`runtime` 接入 Forge 渲染事件、应用配置并管理采样生命周期。独立双列拖放界面位于 `gui/IndicatorScreen`，配置仅保存字符串行 id、启用状态与刷新间隔。

HUD 在 `RenderTickEvent.END` 绘制，此时 StellarCore/Gnetum 的 HUD 缓存合成已完成，Minecraft 主 framebuffer 尚未解绑，因此文本进入 F2 截图且不受缓存刷新频率影响。pass 绑定主 framebuffer 并保留其 display viewport，使用 program 0、texture unit 0、straight-alpha blend 和 GUI 正交投影；depth test 与 depth write 在绘制期间关闭，矩阵、深度与固定管线状态在返回前恢复。F1、F3 或任意 GUI 屏幕打开时隐藏 HUD，世界为空时停止硬件采样。采样线程只发布不可变快照，不访问 Minecraft、GL 或 GLSM；客户端退出时关闭执行器与 `GpuStats` 会话。

### 世界与数据

- **`world/`**：`WorldSlice`（世界状态切片，离线程拷贝 blockState/biome/light）、
  `BiomeLookup`（切片 biome 查询，越界坐标夹到快照边缘而非越界索引）、`EmptyBlockAccess`。
- **`world/biome/`**：每个 `WorldSlice` 独占一个 `BiomeColorCache`。`copyData` 开始新快照时使各高度、各颜色解析器的缓存失效。延迟建网移交整个切片，接收方继续使用同一份颜色缓存。
  零半径按坐标首次取色，重复查询复用最终颜色。开启混色后，每个用到的高度和解析器采样边长为 `20 + 2r` 的区域，横向和纵向滑窗分别保留原有整数取整规则，最终只保存含两格邻边的 `20 × 20` 区域。
  `BiomeColorNoise` 在混色后按需应用，同一切片的各高度和解析器共享 X/Z 噪声值。普通 `IBlockAccess` 由 `BiomeColorSampler` 逐次读取世界数据，混色窗口累加后只做一次整除，线程内可复用采样坐标和最近一次噪声值。
- **`world/cloned/`**：`ActiniumBlockAccess`、`ChunkRenderContext`、`ClonedChunkSection`、
  `ClonedChunkSectionCache` —— 克隆区块段数据，供离线构建线程使用（依赖 `compat/fluidlogged`）。

### 其它

- **`api/render/terrain/`**：`BlockQuadTransformer`（区块 quad 上传前变换钩子，供 addon 做
  CTM/emissive 类处理）、`BlockQuadTransformerHolder`（注册与分发）和 `TerrainRenderApi`。
  `TerrainRenderApi` 在创建渲染器时选用 `TerrainPipeline`，调用时机与线程限制见[区块渲染扩展](terrain-render-api.md)。
- **`celeritas/`**：`Shaders` —— 注册/清除 Embeddium 的 `ShaderProvider` 挂载点。
- **`command/`**：`TogglePassCommand` —— dev 环境调试命令，切换渲染 pass。
- **`debug/`**：`MinecraftRenderCaptures`（游戏对象身份）、`ActiniumStartupDebugConfig`、
  `CoreProfileContextAttributes`、`OpenGlVersion`（GL 版本检测）。
  手动采集将构建任务、网格代次、实际绘制批次与实体渲染操作写入同一会话。
- **`gui/`**：`ActiniumVideoOptionsScreen`（自绘视频选项屏）、`ActiniumGameOptionPages`、
  `ActiniumWindowModeController` / `FullscreenMode`、`MinecraftOptionsStorage` /
  `VanillaBooleanOptionBinding`、`VintageDrawContext` / `VintageInteractionContext`。
- **`shadows/`**：`ShadowRenderingState`（兼容 Iris 新旧 API 的阴影状态查询）、
  `ShadowMatrixAccess`（依赖 glsm 的 `InternalShadowRenderingState`）。
- **`texture/`**：`SpriteExtension`、`TextureMapExtension` —— 精灵/纹理地图扩展
  （动画帧、mipmap、上传数据访问）。`SpriteMipPixels` 先汇总各动画帧的透明度，再为方块精灵选择 mipmap
  策略。二值 alpha 的树叶按各帧第零级的覆盖率生成缺失层；普通精灵沿用 Minecraft 的 mip 生成入口，
  使用按 alpha 加权的颜色混合。资源包提供的 mip 层由生成器保留，Iris 单独生成 PBR 图集。

## shader/ 子项目（Iris 风格光影管线）

光影包接口、Minecraft 1.12.2 的版本差异与性能日志见 [Iris 1.12.5 兼容记录](iris-capabilities.md)。

主场景和阴影各自选择不透明、镂空、水面与闪电程序。颜色目标编号为 0 至 31，`RenderTargets` 按采样、图像读写和 framebuffer 附件的实际需求分配主、副纹理。清除列表只包含已分配的目标。首次清除后才创建的目标在首次使用前单独初始化，保留其他目标的跨帧内容。

SDL GPU 的 `FullscreenReplay` 处理全屏阶段的存储写入。独立的片元写入安排在绘制之后，原程序可先读取旧值。颜色、深度或丢弃条件依赖写入结果时，计算程序在绘制前执行一次片元逻辑，光栅化程序读取结果。顶点写入会影响片元计算，或顶点需要读取片元将修改的数据时，先派发四个顶点并插入存储屏障。同一渲染器的各阶段共用 `PassPrograms` 持有的结果缓冲，按视口和目标的交集分配。绘制结束或异常退出时恢复 SSBO 绑定点 16 的原缓冲、范围和通用绑定。

原合成阶段负责 framebuffer、视口和混合设置，`FullScreenQuadRenderer` 负责 VAO、矩阵栈和深度测试。每次重放开始时由 `ComputeProgram` 绑定程序、采样器与图像，派发结束后解除程序绑定。合成阶段在绘制时重新绑定光栅化程序和对应的纹理单元。

源码含多个命名空间：`net.coderbot.iris`（主体）、`net.irisshaders.iris.api.v0`（对外公共 API）、
`kroppeb.stareval`（自带表达式解析器，供 `#define` 常量表达式与自定义 uniform 解析）、
`com.github.bsideup.jabel`（Jabel 降级工具）与少量 `com.gtnewhorizons.angelica.*` 补充类。
主体按职责分组：

- **顶层**：`Iris`（模组入口与启动）、`IrisLogging`、`JomlConversions`。
- **`apiimpl/`** 实现 `IrisApi` v0.4 和配置接口（`IrisApiV0Impl`、`IrisApiV0ConfigImpl`）。
- **`shaderpack/`** 负责目录发现、ProgramSet、指令（directives）、
  材质 ID 映射、include 处理、C 预处理器（jcpp）、选项系统与选项菜单、纹理定义、
  字符串变换（`ShaderPack`、`ProgramSource`、`PackDirectives`、`ShaderProperties`、
  `OptionSet`、`IncludeGraph`、`JcppProcessor`、`FlatteningMap`）。
- **`parsing/`**：Iris 自定义函数/向量类型解析（`IrisFunctions`、`VectorConstructor`、
  `SmoothFloat`）。
- **`pipeline/`** 负责世界渲染、天空、手持物品、阴影、clear pass
  调度（`DeferredWorldRenderingPipeline`、`FixedFunctionWorldRenderingPipeline`、
  `PipelineManager`、`ShadowRenderer`、`HandRenderer`）。
- **`pipeline/transform/`** 负责属性、顶点布局、计算、DH 和 Celeritas 程序的 GLSL 源码变换
  （`ShaderTransformer`、`AttributeTransformer`、`CeleritasTransformer`、`CommonTransformer`、`EntityPatcher`）。
- **`postprocess/`** 负责后处理合成与色域转换（`CompositeRenderer`、
  `FinalPassRenderer`、`FullScreenQuadRenderer`、`ColorSpaceConverter`）。
- **`rendertarget/`** 管理渲染目标与帧缓冲（`RenderTargets`、`ColorTexture`、
  `DepthTexture`、`NoiseTexture`）。
- **`shadows/` + `shadow/`** 负责阴影视锥裁剪、渲染目标和合成
  （`ShadowCompositeRenderer`、`ShadowRenderTargets`、`AdvancedShadowCullingFrustum`、
  `ShadowMatrices`）。
- **`uniforms/`** 负责内置 uniform 更新（相机、时间、雾、ID 映射）与自定义 uniform
  求值/缓存（`CameraUniforms`、`WorldTimeUniforms`、`IdMapUniforms`、`CustomUniforms`、
  `FloatCachedUniform`）。
- **`gl.*/`** 封装 program/shader/sampler/texture/framebuffer/buffer/
  image/blending/uniform（`Program`、`ComputeProgram`、`GlTexture`、`GlFramebuffer`、`BlendModeStorage`、
  `UniformHolder`）。
- **`gbuffer_overrides.*/`**：gbuffer 程序匹配与渲染状态跟踪（`ProgramTable`、
  `RenderCondition`、`StateTracker`）。
- **`block_rendering/`**：方块渲染设置与材质 ID 映射（`BlockMaterialMapping`、
  `BlockRenderingSettings`）。
- **`celeritas*`**（12 类）：与 celeritas-common 的桥接层（`WorldRendererCompatBridge`、
  `IrisCeleritasShaderProvider`、`CeleritasTerrainPipeline`、`ExtendedChunkVertexEncoder`）。
- **`vertices/`**（10 类）：顶点构建 / QuadView 视图（`IrisQuadView`、
  `BufferBuilderPolygonView`、`ImmediateState`）。
- **`texture.*/`**：PBR 纹理系统（LabPBR）、mipmap、纹理导出（`PBRAtlasTexture`、
  `LabPBRTextureFormat`、`AbstractMipmapGenerator`）。
- **`fantastic/`**：粒子渲染封装（`IrisParticleRenderTypes`、`PhasedParticleEngine`）。
- **`layer/`**：gbuffer 层枚举（`GbufferPrograms`、`RenderLayer`）。
- **`config/`**：本地配置持久化（`IrisConfig`）。
- **`gui.*/`**：光影包选择/选项 GUI（`ShaderPackScreen`、`IrisVideoSettings`、
  `ShaderPackOptionList`）。
- **`debug/`** 负责 GL 错误检查、着色器回归测试和渲染现场抓取（`IrisDebugOptions`、
  `IrisGlDebug`、`ShaderRegressionDebug`、`ShaderRenderCaptures`）。`debugger/` 中的
  `GlFlightRecorder` 通过 `glsm/` 的 `GlFlightGpuCommandRecorder` 和 `GlFlightRecording` 记录 GL 命令。
- **`compat/dh/`、`compat/rfp2/`**：Distant Horizons 与 Rfp2 兼容（`DHCompat`、
  `IrisLodRenderProgram`、`Rfp2Compat`）。
- **`samplers/`**：全局 sampler/image 绑定（`IrisSamplers`、`IrisImages`）。

## celeritas-common/ 子项目（区块构建与绘制引擎）

区块上传的完成同步以 `RenderRegionManager.uploadMeshes` 为作用域：
`MappedStagingBuffer.flush` 仍在每次 arena 刷新时提交 mapped range 与 copy 命令，
但同一最外层上传批次只为累计字节创建一个 fence。`flip()` 必须等 fence 完成才归还
暂存容量，不能在批次结束时提前复用。批次外 flush 保留立即 fence 行为；空批次不创建
fence。环绕刷新按实际复制字节数计算，避免满环时起止位置相等的歧义。
环绕复制使用源 buffer 当前 position 加相对偏移，不创建 slice；连续复制在入队时合并，
累计字节数同时维护。fallback storage 仅实际使用后释放，空刷新不再重新分配。

每个 `RenderRegion` 的地形 pass 共享顶点缓冲页和一个索引缓冲。页的公共元素大小取各 pass
图元字节数的最小公倍数，保证 base vertex 位于完整图元边界。页容量取各 pass 读取方式允许的
最小上限。每个 section 在同一 pass 的顶点连续存放在一页内，排序更新只替换索引。
tessellation 按页和 `TerrainRenderPass.TessellationKey` 缓存。缓冲重分配时重算偏移并使批次失效；
空页和空索引缓冲释放时一并丢弃相关视图。绘制按 section 顺序连续分段，因此透明批次可以反复切换同一页。
GPU 裁剪处理单页区域，多页区域由 CPU 组装命令。阴影体素化每次切页时重新选择顶点缓冲。
网格变动会标记主视图和阴影的批次缓存失效。下次读取或重建批次时，有命令列表的入口回收旧命令缓冲。
缓存和回收池释放缓冲时使用 `CommandList.deleteBuffer`，同步清除 Celeritas 的缓冲绑定记录。
`DeviceMemoryStats` 累计所有页和共享索引缓冲的字节。方块实体经 `renderSectionBlockEntities` 分派，
阴影收集复用该入口但不执行 TESR 绘制。

`NativeBuffer` 的显式 free 同时撤销 phantom 回收登记，未显式释放的分配仍由回收队列处理；
分配字节使用原子计数，适配 worker 分配与主线程释放。纯内存操作依赖 GTNHLib 的
`MemoryUtilities`，其底层仍是 LWJGL 分配器，避免首次内存操作依赖当前线程的 GL 上下文。
扩容直接复制地址范围，不创建临时 ByteBuffer。区块上传结果在 finally 中释放，过滤结果
直接消费 fastutil map 的 values 视图；全局方块实体列表变空时同步移除全局 section 登记。

通用 `BufferBuilderStreamingDrawer` 仅在确实使用 orphan 路径时分配备用 VBO/VAO，
bounded ByteBuffer 视图由 drawRaw 统一创建。此改动已通过自动化检查，实机渲染回归待完成。

几乎不 import Minecraft 类（仅 2 处），是脱离 Minecraft 的纯 GL 渲染引擎
（JOML 20 处、LWJGL 3 处 import）。

- **`dhj.embeddedt.embeddium.api.*`**（9 个包，对外 API）：
  - `eventbus`：精简事件总线（`EmbeddiumEvent`、`EventHandlerRegistrar`）与选项事件。
  - `options.*`：选项系统（`Option`/`OptionGroup`/`OptionPage`、binding、control 控件、
    `StandardOptions`）。
  - `shader`：着色器接入点 —— `ShaderProvider` + `ShaderProviderHolder`（静态注册点）、
    `BlockRenderLayer`、`shader.buffer.*`、`shader.vertex.*`。
  - `debug`：`RenderDebugHooks`；`util`：`ColorABGR`/`NormI8` 等颜色工具。
- **`dhj.embeddedt.embeddium.impl.*`**（实现）：
  - `gl.*`：GL 设备抽象与状态管理 —— `device.RenderDevice`/`DrawCommandList`（命令列表
    架构）、`arena.GlBufferArena` + `staging.*`（缓冲竞技场与映射暂存）、`buffer.*`
    （immutable/mutable buffer）、`state.GlStateTracker`、`shader.*`/`shader.uniform.*`、
    `tessellation.*`、`sync.GlFence`、`profiling.GpuTimings`、`debug.GLDebug`、
    `attribute/array/functions/util`。
  - `render.chunk.*`：区块渲染核心 —— `region.RenderRegionManager`（区域管理）、
    `compile.executor.ChunkBuilder`（异步编译线程池）、`compile.buffers.ChunkModelBuilder`、
    `data.*`、`occlusion.*`（八叉树遮挡剔除）、`multidraw.*`（MultiDraw 发射器）、
    `lists.*`（渲染列表/可见区块收集）、`shader.*`（区块着色器接口）、`terrain.*`
    （地形 pass 与材质）、`vertex.*`（顶点格式与编码器）、`sorting.*`（半透明排序）、
    `map.ChunkTracker`、`fog.FogService`、`metrics.*`、`sprite.*`。
  - `render.*`：`terrain.SimpleWorldRenderer`、`frame.RenderAheadManager`、`viewport.*`
    （`CameraTransform`、`ViewportProvider`）、`ShaderModBridge`。
  - `model.*`：方块模型与光照 —— `light.smooth.SmoothLightPipeline`、
    `light.flat.FlatLightPipeline`、`light.LightPipelineProvider`、`quad.ModelQuad`、
    `quad.properties.ModelQuadFacing`。
  - `gui.*`：选项 GUI 框架（framework/frame/widgets/options/theme/console）、
    `SodiumGameOptions`。
  - 其它：`asm.ProxyClassGenerator`、`biome.BiomeColorCache`、`runtime.EmbeddiumRuntimeOptions`、
    `texture.MipmapStrategy`、`util.*`（集合、颜色、迭代器、随机、排序、任务）。

### 地形顶点读取

注册了 `TerrainPipeline` 的渲染器按区段实例、槽位与提交序号核对上传。`TerrainUploadBatch`
先传输并检查整组新范围，随后替换几何、索引和区段元数据。旧范围和放弃安装的范围等待 GPU fence。
主视图与副视图共享常驻几何，副视图可在计算剔除和绘制期间临时选用独立索引。
计算剔除和普通绘制都使用同一视图的派生列表，`TerrainBatch` 提供实际提交的成员和命令区间。

地形 pass 记录顶点布局和读取方式。四边形布局把公用数据写入图元头，其余值写入四个顶点记录。绘制命令继续使用顶点编号；顶点着色器用 `gl_VertexID` 定位图元头和对应顶点。区域绘制结束后恢复原有 SSBO 或 buffer texture 绑定。

Iris 先分析主视图和阴影程序实际使用的属性，再按共享布局生成顶点读取代码。采样器只在使用 buffer texture 读取顶点的程序中预留对应单元。程序二进制缓存使用实际编译的源码，以区分顶点布局和读取方式。

OpenGL 优先使用 SSBO 读取顶点，其次使用 buffer texture。两种方式的可用容量均低于 32 MiB 时使用逐顶点属性，SDL GPU 始终使用逐顶点属性。内置地形还需开启紧凑顶点格式选项，Iris 根据光影包的属性需求选择布局。

地形淡入时长由 `TerrainRenderPass` 提供。CPU 与 GPU 剔除共用 `DefaultChunkRenderer` 的区域绘制入口，传入各 section 首次建网时间及区域最近的加载时间。内置地形程序将时间转换为 0 到 1 的进度，着色器据此混合雾色与地形 RGB，保留 alpha。每个 program 独立记录当前 uniform 是否全为 1，连续绘制已完成淡入的区域时跳过数组上传。关闭雾效或淡入时，着色器省略该 uniform。Iris 通过 `FADE_VARIABLE` 声明区块淡入支持。光影包的顶点程序读取 `mc_chunkFade` 时，主地形程序根据顶点中的区段编号从同一份区域进度数据读取 `0..1`。逐顶点属性、纹理缓冲拉取与 SSBO 拉取使用同一区段编号。阴影地形和常规非地形属性程序固定为 `-1.0`。淡入时长为 `0` 时主地形读取 `1.0`。

`celeritas_ChunkFade` 和 `iris_ChunkFade` 必须用 `glUniform4fv` 按区块段编号顺序上传，每个 `vec4` 保存同一列自下而上的四个进度值。禁止改用 `float[256]`，否则 `std140` 的数组对齐会使顶点 uniform 块超出 [SDL Vulkan 的绑定范围](compat/sdl-gpu.md#地形淡入)。

### GPU 地形剔除

`RenderSystem.supportsCompute()` 在 GLSM 初始化前后都按同一规则检测计算着色器：OpenGL 4.3 及以上提供核心支持，较低版本可通过 `ARB_compute_shader` 提供支持。

地形剔除着色器 `chunk_cull.csh` 声明 `#version 430 core`，因此 `GpuCulling` 要求 OpenGL 4.3 及以上。仅当后端支持计算调度、SSBO 和间接多重绘制，且绘制模式为 `MultiDrawMode.INDIRECT`、剔除模式为 `COMPUTE` 时，区块存储才发布 section metadata 并执行 GPU 剔除。其余情况使用 `DefaultChunkRenderer` 的 CPU 批次。
批量绘制设置默认使用 `AUTO`。支持间接绘制的 AMD Mesa OpenGL 驱动选择 `INDIRECT`，其余 OpenGL 驱动选择 `DIRECT`；SDL GPU 要求 `INDIRECT`。已保存的手动模式继续生效，硬件预设沿用普通预设只修改默认值、强制预设覆盖已保存值的规则。系统属性 `actinium.chunkMultiDrawMode` 优先于配置，后端要求优先于系统属性。批次组装与 GPU 剔除使用同一个解析结果。

每个地形 pass 都有独立的可见条目与 indirect 命令区间，本地的 `water` 和 `translucent` 排序 pass
分别准备、派发和选择，避免漏画或重复绘制。阴影 pass 使用自身列表并跳过玩家视锥的第二次剔除。
`VintageRenderSectionManager` 持有剔除器并负责其生命周期，主地形 setup 只标记待准备状态，阴影后的
首次主地形绘制再执行一次全 pass 准备，避免阴影列表使命中准备失效。
单独追加绘制某个 pass 时，所有 GPU 命令区间失效，仅轮换该 pass 的 CPU 记录。
下一次遍历仍按区段实例、分配范围和槽位核对成员，正在绘制或执行提交回调的记录由外层持有。
compute 调用保存并恢复 program
与 UBO/SSBO 索引绑定；世界卸载和客户端退出、切回 `CPU_ONLY`、以及新渲染器构造时能力探测失败，
都释放镜像、暂存区和 GL 缓冲。切回 `CPU_ONLY` 后再次选择 `COMPUTE` 时，`GpuCulling.culler()`
重建 compute 程序与缓冲，镜像从空表重新分配槽位。

### 遮挡搜索的并发调用规则

地形 pass 与阴影 pass 共享同一个 `occlusion.SectionLattice` 和 `lists.SectionGraph` 的单线程执行器。
渲染线程在 join 时可以领取尚未开始的搜索。每项搜索只允许一个线程领取，阴影搜索必须等待前面的
地形搜索结束，即使两个任务由不同线程领取。一次可见性搜索会读写 lattice 的平行数组
（`visitState`/`sectionMeta`/`regionOfCell`/`latticeSection`），因此自搜索提交到 join 期间
这些数组必须保持结构稳定：

- `attach/detach` 由 `SectionGraph.assertSearchNotRunning()` 拦截，搜索在飞时抛异常；
- 元数据更新由 `SectionGraph.submitUpdateTask` 延迟到所有搜索 join 后执行；
- 窗口准备（`SectionLattice.ensureWindowCovers`，可能触发 allocate/shiftRebase/rebase 就地
  改写数组）只能经 `SectionGraph.prepareWindow` 在无搜索在飞时执行。两个 pass 的窗口准备
  统一在 `RenderSectionManager.updateForShadowPass` 提交任何搜索之前完成，因此
  `startShadowGraphUpdate` 不再自行准备窗口。

`WorldHeight` 通过 `World.isOutsideBuildHeight` 查找连续建造范围的两个边界。方块和区块段范围均左闭右开。
地形构建、实体可见性和遮挡搜索共用这组边界。服务端同步高度后，如果边界发生变化，渲染器会重建区块段和快照缓存。

读取区块时必须核对 `ExtendedBlockStorage.getYLocation()`。同一建造范围可能对应按最低段平移的数组，
也可能对应负段反序追加的数组。部分区块包解码后，负段记录的是数组槽位对应的高度，索引换算还需核对数组长度和段基址。
当数组容纳不了整列时，判空和快照通过 `Chunk` 的世界坐标接口读取方块和光照。空段仍保留邻段传入的光照。
`WorldClient.tick` 结束时按已加载列核对 `ChunkTracker`，覆盖自定义区块提供器跳过原版加载回调的情况。
世界独占登记 `TerrainColumns.Source` 后，由该数据源核对列及邻接输入，`ChunkTracker` 按代次顺序向各渲染器分发事件。

地形和阴影搜索使用各自的 viewport。`RenderListManager.prepareSearchWindow` 在提交搜索前让窗口覆盖两者的起点。
相机在建造范围外时，Y 起点取最近的有效区块段。`SectionLattice` 在单轴坐标和总槽位允许时覆盖整个世界高度，
包含上下各一层哨兵，`baseY` 为 `minSectionY - 1`。这样低水平视距下也能搜索整列。
超过容量时，Y 窗口按搜索起点的垂直跨度独立调整，区块列只在窗口与建造范围的交集内创建渲染段。

阴影搜索（`ShadowOcclusionCuller`）消费地形搜索当帧写出的 `visibleCells` 根集。两次搜索之间仍不允许
`attach/detach` 与元数据改写；窗口实际移动时，`ensureWindowCovers` 在 `rebase` 或 `shiftRebase` 之后调用
`remapVisibleCells`：按旧原点把每个根解回世界坐标，用新窗口重新解析槽位并按新原点重写打包坐标，落出
窗口的根被丢弃，`visibleCount` 同步收缩。窗口没有变化时提前返回，根集保持原样。

本地主地形 setup 先于阴影渲染，阴影地形绘制先于主地形绘制。阴影渲染在重建 frustum 前 join
上一轮的搜索，随后由 `SimpleWorldRenderer.setupShadowTerrain` 在提交新搜索之前上传构建结果。
下一次主地形 setup 消费 `shadowPassRanThisFrame`，只在存在等待过且尚未上传的构建结果时补传，
避免无结果的 `uploadChunks` 等待本轮搜索。阴影视口提交计数关联搜索结果与对应的光照角度，
地形矩阵和 shadow uniform 使用该角度；主地形 setup 复用阴影 pass 的 `CameraState`，避免雾参数差异
重复标记图 dirty。子类可通过 `canSubmitShadowGraphSearch` 保留上一轮阴影列表。

## 延迟区块构建（C09）

`render/terrain/deferred/` 实现延迟方块路径：默认所有方块保持构建线程路径，只有
`performance.deferred_block_ids` 列出的 `namespace:block` 交给主线程捕获。判据由
`BlockRenderSafetyRegistry.canRenderOffThread(Block)` 提供，列表为空时不预扫、不取池。
接入区块渲染扩展时，`TerrainWork.deferBlocks` 可以追加需要主线程捕获的位置。建网和延迟编码分别交付执行器结果，
共用一次请求的快照身份与终态通知。阻塞提交等待相应的主线程捕获与编码完成。

线程阶段固定为三步：

1. **构建线程扫描**：`ChunkBuilderMeshingTask.execute` 先做一次 16³ 的 `IBlockState` 预扫，把
   命中的方块写成 `VintageChunkBuildContext` 持有的 `long[64]` 位掩码，再从 scheduler 取池化
   `ChunkBuildBuffers`。命中的方块在该阶段不调用 `canRenderInLayer`，也不调用任何渲染方法；
   pass mask 记为待渲染的层，由主线程按谓词决定实际渲染哪些层。Fluidlogged 的宿主或存储流体
   方块任一个命中配置，整格交给主线程；隐藏宿主的 pass mask 为零，仍可捕获存储流体。
   其余方块照原路径立即渲染。扫描结束后先把留在构建线程的原版顶点
   `convertVanillaDataToCeleritasData` 编码进池化 buffers（LittleTiles 的追加点也在此），再把
   context 快照 `swapWorldSlice` 到 `DeferredSectionMesh` 并提交。没有命中方块时完全不进入该路径。
2. **主线程捕获**：`DeferredMeshScheduler.runImportant()`（important，`updateChunks` 内调用）与
   共享 `runNext`（普通队列，按距离优先，经 `scheduleAsyncTask` 投递）在渲染线程调用
   `captureDeferred`。普通队列每次 `runAsyncTasks` 最多捕获一个 section，后续捕获由
   `DeferredMeshScheduler.update()` 在 `updateChunks` 中安排，空队列不投递任务。捕获使用 manager 构造时创建的独立 `VintageChunkBuildContext`：换到 mesh 的
   快照、设置 handoff buffers 与 translation，随后逐方块逐 layer 渲染，用渲染前后的顶点数差值把
   该方块自己的字节追加到 `DeferredCapture` 并消费 buffer 上的 `VanillaQuadContext`。捕获结束不调用
   `convertVanillaDataToCeleritasData`，还原 slice 与 handoff 指针，并清空本层的原版 buffer。
   Fluidlogged 的流体渲染属于同一阶段，逐 layer 记录独立区间。
3. **构建线程收尾**：`DeferredFinishTask` 在构建线程调用 `finishDeferred`，把 context 换到 mesh 快照，
   按 capture entry 的有界 ByteBuffer 视图逐条调用 `VintageChunkBuildContext.copyBlockData`，
   校验每个 entry 的 quad context 数量与字节区间一致，最后 `groupFromBuildBuffers` 生成
   `ChunkBuildOutput`。结果进入正常 `buildResults`，`blockingResultsPending` 与阴影上传顺序不变。

资源所有权：池化 buffers、快照与 capture 归 `DeferredMeshScheduler` 所有，`inFlight` 是唯一决定
谁释放的集合，每条 mesh 恰好释放一次；构建在提交前失败时由 mesher 调 `releaseBuffers` 归还池化
buffers。worker 的 `ChunkBuilder` context 与捕获 context 分离，捕获不会与交出 mesh 的构建或该线程
的下一个任务共享渲染状态。`DeferredSectionMesh.isObsolete()` 同时检查提交时的取消 token、
`render.isDisposed()` 与 `render.getLastBuiltFrame() > buildTime`，捕获与收尾各检查一次。

普通队列超出 `minFree`（worker 数 × 2，至少 2）时，`update()` 先释放所有失效的 mesh，再按距离或
地形策略保留容量内的有效任务。被修剪的 mesh 归还缓冲与快照后由 mesher 的 `retryLater` 取消
原构建 token 并重新请求该 section 的重建，下一帧再走正常调度。worker 提交期间允许短暂超出容量。
`runNext` 每次只捕获一个有效 mesh，捕获前先在同一轮把队首连续的 obsolete mesh 释放掉，避免它们
占用当轮唯一的捕获名额。important 队列不参与修剪。

订阅地形策略后，`ChunkJobQueue` 按原生优先级和入队序号维护 AVL 树。每个子树记录队首连续同组的范围。
工作线程在队列锁内借用根节点，在锁外按 `TerrainOrder` 评分。没有线程借用时，插入、删除和旋转直接修改树。
有线程正在评分时，写入只复制涉及的路径，其他子树可以复用
同一 `rankKey()` 的评分。提交领取时再次核对任务归属和新到任务形成的分组边界。阻塞收集器需要重排时，
按当前登记表建立独立索引。两边在同一把锁内移除已经领取的任务。只订阅领取通知时，工作线程直接取队首，
收集器沿登记表向前取任务。未订阅地形策略的构建器沿用原生优先队列。

显式取消会同时登记到所属队列及正在等待的收集器。每次重排领取还会沿原生顺序轮查一个任务的有效性，
让未收到取消事件的低排名任务也能释放过期快照。普通延迟捕获由工作线程向优先队列提交，
渲染线程批量接收新增网格，按原生距离和近期的排序依据维护索引。容量以内每次更新按接收顺序轮查一个
网格，新到网格排在轮查队尾。收到已登记网格的取消通知时，当次更新检查整个普通队列并释放失效项。
混合队列只重排跨过容量线的连续同组网格，先移除全部淘汰项，
再按裁减顺序执行重试回调。实际取出时仍核对网格是否有效。

退出顺序：`VintageRenderSectionManager.destroy()` 先 `markDestroyed` 停止新的捕获，再走基类
`destroy`（关闭 `ChunkBuilder`、取消并 join 构建线程），随后 `runImportant` 处理仍排在 important
队列的 mesh（此时提交会失败并释放资源），再 `releaseOrphans` 释放剩余 important / normal /
inFlight mesh 并关闭三个池，manager 持有的捕获 context 最后 `destroy`。
`VintageChunkBuildContext.destroy()` 必须先 `cleanup()` 再 `super.destroy()`，否则
`WorldSlice.releaseContext` 不会把快照引用还给 section cache。取消但从未启动的构建任务由
`ChunkJobTyped.execute` 调用 `ChunkBuilderTask.releaseUnstartedContext()` 归还 `ChunkRenderContext`；
`ChunkBuilder.shutdown()` 在销毁 local context 前驱动这条取消路径，并给结果消费者投递取消结果。
shader 覆盖层捕获的材质先映射到 vanilla 层，再交给 finish；Fluidlogged 仍使用实际捕获层的材质。

## glsm/ 子项目（GL 状态跟踪与渲染后端抽象）

核心原则：所有 GL 调用不直接调用 OpenGL，而是路由到 `BackendManager.RENDER_BACKEND`
（ServiceLoader 加载的后端）。

- **顶层 `com.gtnewhorizons.angelica.glsm`**（约 25 类）：`GLStateManager`（9000+ 行状态
  缓存管理器，静态初始化时查询 GL 能力，必须在 GL context 创建后加载）、`LegacyQueries`
  （core profile 已删除的 legacy `glGet*` pname 的描述符表与类型转换，答案来自跟踪状态）、
  `RenderSystem`（GL 调用抽象 + 渲染线程断言）、`DisplayListManager`/
  `DisplayListIDAllocator`、`CommandBufferBuilder`、`TransformOptimizer`（矩阵变换累积/坍缩优化）、
  `QuadConverter`、`CompatShaderTransformer`/`GlslTransformUtils`/`CompatUniformManager`/
  `CompatProgramUniformState(s)`（旧 GLSL/uniform 兼容，`actinium_renamed_` 前缀重命名）、
  `Feature`/`GLFeatureSet`、`FeedbackManager`、`GpuCommandDiagnostics`、`Vendor`、`GLDebug`、
  `ITessellatorData`。

`GLContextState` 按上下文保存 UBO/SSBO 索引绑定。`GLSMBuffers` 记录 base/range 绑定的槽位，
索引查询优先读取缓存，超出跟踪范围或禁用缓存时查询驱动。`invalidateDeletedBuffer` 统一清理
删除缓冲的命名绑定、索引槽与 VAO 记录；`GlUniformBlock`、`RenderSystem` 和 ASM 重定向均接入该路径。
splash 迁移时清空旧上下文的索引绑定，普通状态重放保留缓存。

SSBO 缓存同时保存 generic 绑定和 indexed range 的 offset、size；base 绑定以 size 为零表示整个缓冲。OpenGL cube compute 提交使用这些状态与已持有的 program 恢复绑定，禁用缓存时读取实际驱动状态。

`numeric/` 提供软件顶点与像素转换接口。调用方借用已有数组和 `ByteBuffer`，计算实现保持其 position、limit 和 byte order。软件顶点输出使用原 36B 格式，实例化顶点变换继续由 GPU 执行。数值实现初始化独立于 GL context。

`streaming/GpuCubeInstances` 为可选共享 cube 数据提供后端接口。动态输入为 80B/part 与 8B/cube 引用，静态描述为 64B/cube。OpenGL compute 输出原 96B CUBE 记录并设置 vertex-input barrier；SDL 顶点阶段直接读取 part 与描述 storage。资源属于 provider，绘制沿所属材质与 pass 的 framebuffer、viewport、深度和混合状态执行。OpenGL compute 临时 program 和 storage 绑定在返回前恢复，SDL storage 绑定在绘制结束恢复。

`performance.enableGpuCubeData` 默认关闭，能力不足时使用原绘制路径。Iris `SHARED_CUBE` 变体要求 GLSL 430，并检查各阶段原包的 storage 绑定；冲突时继续使用既有变体。静态描述按几何与 atlas 区域身份注册，仅真实模板退休或区域释放触发帧末失效；稳定帧保留描述与 GPU 数据。帧末在正常 streaming 维护入口推进 provider 生命周期。

- **`backend/`**：渲染后端抽象，包括 `RenderBackend`、`BackendManager`、`DebugMessageHandler`。
- **`compat/`**：`FogHelper`（雾色状态捕获）；`compat/lwjgl/`：`AngelicaCylinder/Disk/
  PartialDisk/Sphere`（替代 LWJGL2 GLU quadric 形状）。
- **`debug/`**：`GLSMDebug` 和 `GLSMPerfDebug` 向 debugger 提交诊断事件；
  `GLSMPerfDebugHooks` 的 stats provider 允许 celeritas-common 注册调度器和遮挡剔除统计，
  主模组注册 fastLit/shadow 统计。`GpuCheckpointTracker` 管理 GPU fence 环形检查点。
- **`dsa/`**：`DSAAccess` 接口 + `DSACore/DSAARB/DSAEXT/DSAUnsupported` —— Direct State
  Access 分层实现。
- **`ffp/`**（固定管线模拟）：`ShaderManager`、`Program`/`ProgramUniformState`、
  `VertexKey`/`FragmentKey`、`Vertex/Fragment/GeometryShaderGenerator`、`ShaderCache`、
  `Uniforms` —— 由固定管线状态生成 shader。
- **`hooks/`**：`GLSMHooks`（静态事件总线集合：纹理绑定/删除、program 切换、blend、fog、
  lightmap 等）、`DeferredAlpha/Blend/DepthColorHandler`（延迟状态应用）、`GLSMConfig`/
  `GLSMInitConfig`、`GpuCommandRecorder/Phase/Type`、`GpuCheckpointType`；`hooks/events/`
  各状态变更事件类。
- **`loading/`**：`TransformerNarrower`（coremod transformer 收窄规则）、
  `EcosystemNarrowRules`、`DependencyVerifier`。
- **`recording/`**（显示列表录制）：`CommandRecorder`、`ImmediateModeRecorder`、
  `CommandBuffer`、`CommandBufferExecutor/Processor`、`CompiledDisplayList`、
  `DisplayListVBO`/`DisplayListVBOBuilder`、`GLCommand`、`AccumulatedDraw`；
  `recording/commands/` —— `DisplayListCommand` 接口及 `MultMatrixCmd`/`TexImage2DCmd`/
  `TexSubImage2DCmd` 等具体命令。
- **`redirect/`**：`GLSMRedirector`（GL 调用重定向）、`RedirectorDebugOptions`。
- **`shadow/`**：`InternalShadowRenderingState` —— shadow pass 矩阵与渲染开关状态。
- **`stacks/`**：全部状态栈（Alpha/Blend/Boolean/Color4/ColorMask/Depth/Fog/Integer/Light/
  LightModel/Line/Material/MatrixMode/Point/Polygon/Scissor/Stencil/TextureBinding/
  TextureUnitBoolean/ViewPort/Vec3f/Vec4f），接口 `IStateStack`；`CowDepths`/`CowDispatch`/
  `CowStateStack` 提供写时复制槽位与分派，`RetainedState` 记录一次 push 内命中的栈 id
  以便 pop 之后重放，`StackIdAllocator` 按 context 分配栈 id。

颜色修改在入口取得一次 context，比较、COW、generation 和 dirty 更新复用同一实例。布尔状态修改使用注册的 `cow.owner` 取得 attrib depth 并登记修改。延迟 overlay 由保存的 `StateSet.BATCH` 恢复 depth/cull，结束前释放自身的 depth-mask 强制状态。
- **`states/`**：与 stacks 一一对应的状态值对象（`ISettableState`），另有
  `TextureUnitArray`、`GenerationTrackedState`、`TexEnvState`、`TexGenState`、
  `VertexAttribState`、`ClipPlaneState`、`PixelStoreState`（pack/unpack 两族像素存储参数）、
  `ScissorState`。
- **`streaming/`**（流式 VBO）：`StreamingBuffer` 接口、`OrphanStreamingBuffer`、
  `PersistentStreamingBuffer`、`GlFence`、`StreamingUploader`、`TessellatorStreamingDrawer`。
- **`texture/`**：`TextureInfo`/`TextureInfoCache` —— 跨 GL context 共享的服务端纹理状态缓存。
- **`com.gtnewhorizons.angelica.compat/`**：`ModStatus`；`compat/mojang/`：1.12 下补齐
  mojang 新 API（`Camera`、`ChunkPos`、`ChunkOcclusionData(Builder)`、`Constants` 等）；
  `compat/iris/` 与 `client/rendering/` 为空目录。
- **`com.gtnewhorizons.angelica.rendering/`**：`AngelicaRenderQueue`、`RenderingState`
  （全局渲染状态单例）。
- **`com.mitchej123.glsm/`**（Angelica 遗留 API）：`GLStateManagerService`/
  `RenderSystemService` + `*ServiceProvider` + `impl/PassThrough*`（直通实现）。
- **`net.minecraftforge.eventbus.api/`**：精简版 `EventBus` + `MutableEvent` —— 不依赖完整
  FML eventbus 的小型总线，供 `GLSMHooks` 使用。

LWJGL 后端（并入本子项目）：

- **`src/lwjglCommon`（`com.mitchej123.lwjgl`）**：LWJGL2 风格 API 抽象 —— `LWJGLService`
  接口（GL 版本/扩展查询、buffer 操作、指针大小）、`LWJGLServiceProvider`、`MemoryStack`
  抽象、`GL11`~`GL44`/`GLExtension` 常量转发类、`DebugExtension`、`DebugMessageHandler`。
- **`src/lwjgl3`**：LWJGL3 实现 —— `com.mitchej123.lwjgl.lwjgl3.LWJGL3Service`、
  `LWJGL3MemoryStack`、`LWJGL3DebugSupport`；`com.gtnewhorizons.angelica.lwjgl3.
  Lwjgl3GLRenderBackend` —— glsm `RenderBackend` 的唯一实现，经
  `META-INF/services/...glsm.backend.RenderBackend` 注册，由 `BackendManager` ServiceLoader 加载。

## GTNHLib/ 子项目（渲染原语库，`com.gtnewhorizon.gtnhlib`）

依赖链最底层，不依赖任何子项目。

- 顶层：`GTNHLib`（MODID 常量）、`ClientProxy`（mc 单例）。
- **`asm/`**：`ClassConstantPoolParser` —— ASM ClassReader 派生的常量池解析器（coremod 用）。
- **`blockpos/`**：`BlockPos` —— 可变 int 三元组（避免分配）。
- **`bytebuf/`**：LWJGL MemoryStack 生态移植 —— `MemoryStack`、`MemoryUtilities`、
  `APIUtil`、`Checks`、`MemoryManage`、`MultiReleaseMemCopy`、`MultiReleaseTextDecoding`、
  `Pointer`、`StackWalkUtil`。
- **`client/opengl/`**：`GLCaps`（能力探测）、`FBOFunctions`、`UniversalVAO`
  （GL3.0/APPLE/ARB 三路回退的 VAO 封装）。
- **`client/renderer/`**：`TessellatorManager`（tessellator 栈与捕获管理）、
  `DirectTessellator`（直接模式）、`CallbackTessellator` + `DirectDrawCallback`、
  `ITessellatorInstance`、`RuntimeOptionsBridge`（direct memory 开关桥）。
- **`client/renderer/cel/`**（Celeritas 移植的渲染模型 API）：`api/util`（`ColorABGR`/
  `ColorARGB`/`ColorU8`/`NormI8`/`ColorMixer`）、`model/line`、`model/primitive`、
  `model/quad`（`ModelQuad`/`ModelQuadView`/`ModelQuadViewMutable`）+ `properties`
  （`ModelQuadFacing/Flags/Orientation/Winding`）、`model/tri`、`polyfill/Maps`、`util`
  （`MathUtil`、`ModelQuadUtil`）。
- **`client/renderer/postprocessing/`**：`PostProcessingManager`/`PostProcessingHelper`/
  `PostProcessingBridge`（bridge 注入点）、`CustomFramebuffer`、`SharedDepthFramebuffer`
  （共享深度缓冲）、`DepthTextureProvider`、`I3DGeometryRenderer`；`shaders/` 子包：
  `PostProcessingRenderer` 基类 + `BloomShader`/`BloomTonemapShader`/`UniversiumShader`。
- **`client/renderer/shader/`**：`ShaderProgram`、`AutoShaderUpdater`、`IShaderReloadRunnable`。
- **`client/renderer/stacks/`**：`IStateStack`、`Vector3dStack`。
- **`client/renderer/textures/`**：`TextureAtlas`（静态图集）、`TextureLoader`、
  `AnimatedTexture`、`SpriteAnimationMetadata`。
- **`client/renderer/vao/`**：`VAOManager`（可变/不可变缓冲分类创建）、`IVertexArrayObject`、
  `BaseVAO`、`IndexedVAO`、`IndexBuffer`、`VaoFunctions`、`VertexArrayUnsupported`、
  `VertexBufferFactory`/`VertexBufferType`。
- **`client/renderer/vbo/`**：`VertexBuffer`（glBufferData 可变 / glBufferStorage 不可变
  双模式）、`VBOManager`、`IVertexBuffer`、`IModelCustomExt`。
- **`client/renderer/vertex/`**：`VertexFormat`/`VertexFormatElement`、`DefaultVertexFormat`、
  `VertexFlags`、`VertexOptimizer`；`writers/` 子包：`IVertexAttributeWriter` +
  Position/Color/Texture/Normal/Light 五种属性写入器。
- **`compat/`**：`Mods`（模组存在性检查）。
- **`core/`**：`GTNHLibCore`（isObf 判断）。
- **`util/`**：`ObjectPooler`（对象池）；`util/font/`：`IFontParameters`（`actinium$` 前缀
  的字体字形参数 mixin 注入接口）。
- `client/model/`：空目录。

## Mixin 配置清单

`src/main/resources/` 下的 early/conditional 配置与 1 个门控声明：

| 配置 | 阶段 | 用途 |
| --- | --- | --- |
| `mixins.actinium.vintage.json` | early（MixinEarly） | 原版注入全量：`mixin/vintage` 下 60+ 类 |
| `mixins.actinium.iris.json` | early（MixinEarly） | `mixin/core/terrain.BufferBuilderMixin` + `mixin/core/vertex.MixinVertexFormat` + `mixin/features/iris` 全部（含 startup） |
| `mixins.actinium.hbm.early.json` | early（MixinEarly） | `MixinTileEntityRendererDispatcherLightmap` —— 原版 TE dispatcher 的世界 lightmap 同步（必须 early：目标类会被核心 mod 的 ASM 变压器在 late 窗口前拉起，late 配置会以 `MixinTargetAlreadyLoadedException` 中止启动；注入体按 `isHbmInstalled()` 门控） |
| `mixins.actinium.gibbed.json` | late/conditional（gibbed） | `BasicGibMixin` |
| `mixins.actinium.ichunutil.json` | late/conditional（ichunutil） | `mixin/mod/ichunutil` 3 类 |
| `mixins.actinium.lumenized.json` | late/conditional（class:gregtech.client.utils.BloomEffectUtil） | `mixin/mod/lumenized` 6 类，负责场景与附件选择、GL 状态恢复和空组处理 |
| `mixins.actinium.revoui.json` | late/conditional（neofontrender_ui_enhancements） | `mixin/mod/revoui` 3 类 |
| `mixins.actinium.betterfoliage.json` | late/conditional（betterfoliage） | `MixinChunkBuilderMeshingTaskBetterFoliage` |
| `mixins.actinium.ccl.json` | late/conditional（codechickenlib） | `MixinGlStateTracker` |
| `mixins.actinium.hbm.json` | late/conditional（hbm） | `MixinRenderUtil`、`MixinItemRenderWeaponBase`（Sedna 武器手部深度：跳过 Iris 手部 pass 内的深度清理，改用 `HandRenderer.DEPTH` 投影压缩） |
| `mixins.actinium.littletiles.json` | late/conditional（littletiles） | `MixinChunkBuilderMeshingTaskLittleTiles`、`MixinTileEntityRenderManager`（TE 顶点缓存注入 section 网格 + 缓存构建完成触发 section 重建） |
| `mixins.actinium.voxelmap.json` | late/conditional（voxelmap） | `mixin/mod/voxelmap` 3 类（GLUtils/GLShim/renderMap，小地图 CPU 路径与 HudCaching alpha 保护） |

门控映射在 `mixins.actinium.conditions.properties`（mixin loader 不认 json 自定义字段），
由 `MixinLate` 读取，对应 mod id 存在才加载。`META-INF/actinium_at.cfg` 访问转换器将
GlStateManager/EntityRenderer/TextureMap 等私有成员公开。

空目录占位（规划预留，无代码无配置）：`compat/rfp2`、`mixin/mod/stellarcore`、
`mixin/dediag`、`mixin/vintage/diagnostics`。

## 跨模块边界与桥接机制

子项目对根项目零引用，交互全部通过静态注册点/接口完成：

- **ShaderProvider 机制**（核心）：celeritas-common 定义 `api.shader.ShaderProvider` +
  静态 `ShaderProviderHolder`；shader 侧 `IrisCeleritasShaderProvider` 实现之，启动时
  `ShaderProviderHolder.setProvider(...)` 注册（根项目 `Shaders.java` 可置 null 卸载）；
  celeritas 通过它查询光影是否启用、是否 shadow pass。
- **WorldRendererCompatBridge**（shader 侧）：静态 Provider 注册点，根项目 `Actinium.java`
  注册 `ActiniumWorldRenderer::instanceNullable`，供 iris 阴影 pass 获取宿主世界渲染器。
- **ShaderModBridge**（celeritas 侧）：用 MethodHandle 探测 `net.irisshaders.iris.api.v0.
  IrisApi` 与 `me.cortex.nvidium.Nvidium`，避免编译期依赖 shader。
- **其它 Bridge/Provider**：`IrisDebugOptions.Bridge`（根项目实现）、`ViewportProvider`、
  `RenderDebugHooks`、`DiffuseProvider`/`LightPipelineProvider`（celeritas 内部）、
  `IrisItemLightProvider`（iris API）、`PostProcessingBridge`、`RuntimeOptionsBridge`、
  `GLSMPerfDebugHooks`。

新增桥的登记与约定见 `docs/bridges.md`。

## 模块所有权

多人协作下，每个子项目有明确的默认 owner 与变更流程：

| 模块 | 职责边界 | 变更流程 |
| --- | --- | --- |
| 根项目 `src/main` | 生命周期、配置、兼容层、mixin 注册 | 兼容改动经 `docs/compat/*.md` 留痕；mixin 遵循「Mixin 组织约定」 |
| `shader/` | 光影管线（Iris 移植）：解析、GLSL 变换、render targets、uniform、pipeline | 上游同步走 `docs/upstream-maintenance.md`；对根项目零引用（架构测试强制） |
| `celeritas-common/` | 区块构建、上传、裁剪、绘制 | 渲染算法改动需 dev 回归 + 兼容矩阵更新 |
| `glsm/` | GL 状态跟踪、重定向、FFP 模拟 | 状态语义改动影响面大，需 DE/光影双场景回归；第三方包边界见 upstream-maintenance.md |
| `GTNHLib/` | 渲染原语库（tessellator/VBO/VAO/后处理） | API 改动需同步全部调用方；新增原语须先评估与现有实现的重叠 |

通用规则：改接口需 cross-review；新增桥遵循 `docs/bridges.md` 约定；PR 原则上只动一个
子项目 + 必要桥接。

Mixin 组织约定：

- **mixin 类只做注入**，业务逻辑放在 mixin 包之外的实现类（`compat/`、功能包或工具类）。
- **注入接口与注入类分离**：访问器/调用器按 `core.terrain.AccessorEntityRenderer` 模式
  组织；跨类暴露的注入能力，接口放对应 `mixinterface/` 子包，实现留在 mixin 类。
- **mixin 包隔离规则**：mixin 包内的辅助类（含内部类/静态嵌套类）不得被 mixin 目标类或
  其调用方直接引用——会触发 `IllegalClassLoadError`（该检查**仅在非 dev 环境强制**，
  dev 验证无法覆盖；2026-08-12 生产崩溃实例：`MixinGlStateTracker$Saved`）。
  辅助实现一律放 mixin 包外。

## 资源包功能

CEM 模型由现有 `ModelPartRenderer` 入口分派，带 CEM 定义的子部件使用其自定义绘制和纹理。动画参数在生物模型姿态准备入口记录，装备附魔光和烟花混合分别复用已有装备与粒子提交入口。独立发光在读取基础纹理 ID 前执行待处理的纹理绑定，部件局部纹理绘制在切换前保存实际绑定。

`ResourcePackReload` 使用资源管理器收到的实际包列表，在 Minecraft 重载监听器运行前解析规则。方块图集拼接及模型烘焙完成后统一发布规则；更新图集前停止区块任务，发布后重新启动区块构建。各渲染入口只读取已发布结果；同步加载字体时可读取本次准备数据。

HD 字体先选择 PNG，再读取相邻属性，图像度量和小数字宽随资源快照发布。`FontRenderer` 重载时接收取整后的兼容字宽，文本布局和普通、批处理绘制保留小数精度。Unicode provider 同步本次完整读取的字宽表。资源包字体的批处理命令按入队顺序提交并携带各自的混合状态，普通绘制及批处理提交后恢复调用方混合状态。

每个字体批处理器独立持有普通字体 provider，保存所属 `FontRenderer` 的原始纹理对象与字宽数组引用。Cleanroom 启动字体使用独立纹理绑定方法，绘制和度量跳过客户端 HD 字体覆盖，最终绑定必须保留原始 `ResourceLocation` 对象身份。

DragonCore 保留自身文本解析、度量和裁剪逻辑，字体批处理只收集原生解析器生成的几何数据。几何数据按原调用顺序提交，只合并相邻且纹理、纹理启用状态、颜色一致的四边形；纹理查询、装饰线和嵌套调用前提交当前批次。GUI 实体预览通过 `GuiGlStateBoundary` 标记作用域，使 Iris 盔甲和附魔光效钩子保留 GUI pass 状态。版本绑定及验证记录见 `docs/compat/dragoncore.md`。

连接纹理、叠加面和发光先处理实际烘焙四边形，再按目标层提交。旧玻璃板在处理各朝向前比对整个烘焙模型，使用同一份网格替换各朝向和通用面。地形快速路径和 Forge 模型路径都使用同样的规则；延迟区块构建捕获普通面和跨层追加面。配置与验证场景见 `docs/compat/resource-pack-features.md`。

Better Glass 的阶段与混合设置随地形快照发布。基础阶段覆盖按方块匹配，overlay 规则单独生成追加面。网格输出携带显式材质，Forge 缓冲及延迟构建使用同一材质信息。`backface` 在 cutout 阶段之后绘制，合并 cutout 时也加入实际执行的阶段列表。双面 pass 同时关闭 OpenGL 剔除和 CPU/GPU 面组剔除。

`overlay` 的命名材质参与区块构建、上传和可见列表，在透明分层合成及晚绘制天气之后、Iris 最终合成之前提交。该入口设置世界雾效，terrain shader 负责 framebuffer 与 program，外层保存并恢复读写 framebuffer、program、viewport、纹理及雾效状态。pass 在 shader 设置后应用资源包混合与 polygon offset，关闭深度写入，结束时恢复混合、深度与剔除。关闭 lightmap 时绑定 pass 自有的白纹理，区块 renderer 销毁时释放。

CTM 模型 JSON 在 Forge 原生模型加载返回时附加按 tint index 匹配的规则。模型包装器委托原有模型操作，并在每个变体上重新解析纹理变量。烘焙面携带所属模型的覆盖规则，地形处理据此选择纹理、图层和亮度，物品预览使用无世界连接上下文的贴图区域。规则与缓存随资源重载重新创建。

纹理旁的全局 CTM 元数据随地形快照发布物品规则，在物品状态覆盖完成后和最终绘制入口包装模型。模型内的覆盖规则优先，已处理的物品四边形带有标记，防止委托模型重复裁切 UV。视角变换返回替代模型时继续应用全局规则。含光照数据的四边形由 Forge 的物品光照分段绘制，模型和四边形缓存均使用弱引用，并随规则快照重新创建。

自定义容器 GUI 随资源重载发布规则。客户端方块与实体交互记录当前世界及目标，背包使用玩家位置，马匹界面直接读取窗口绑定的实体。纹理绑定入口按容器类型、名称、位置及专用属性选择首条匹配规则，替换该规则明确映射的原版 GUI 纹理。世界卸载时清除交互引用，独立开关通过资源重载生效。

自然纹理规则随地形快照发布，按方块坐标和面方向选择 UV 变换，缓存随图集重新创建。加载背景使用独立重载快照，登录与重生数据包在主线程记录目标维度。背景沿用调用方的 framebuffer、program 和 viewport，在当前纹理单元绑定资源并绘制四边形，绘制结束恢复纹理、颜色与启用状态。世界加载进度条只替换背景批次，文字与进度条继续由原入口提交。

主菜单全景在资源快照发布时按权重选择。`PanoramaRenderer` 使用自有的两个 256×256 framebuffer 和 program，以一次实例化调用按采样顺序绘制六面立方体。六个纹理单元的绑定在调用后恢复。自定义全景按 `blur2/3` 在两个目标间模糊，随后恢复客户端 framebuffer 与显示视口并提交全屏图像，菜单入口继续绘制配置的两层渐变。全景阶段关闭深度与剔除、保留目标 alpha，并为采样启用颜色混合，提交最终图像后恢复菜单使用的深度、剔除和混合状态。

CEM 模型随资源快照发布后在渲染线程构造，实体查询、方块实体查询和特殊物品绘制入口处理启动阶段尚未安装的快照。每次重载创建新的模型与渲染器，替换实体和方块实体注册表，同时更新仍引用原渲染器的派生类型缓存。卸载时恢复原注册项，释放模型显示列表，并恢复头颅渲染器的静态引用。

模型绘制入口在原版旋转角设置后读取本次实体参数，按配置顺序计算动画，并组合位移、旋转和各轴缩放。几何沿用实体批处理、独立发光和当前 framebuffer、program 与 viewport。局部纹理作用域保存并恢复纹理单元、纹理绑定、批处理材质与发光选择，矩阵在子部件绘制失败时也恢复。含 CEM 的方块实体使用逐部件绘制，避开整模型静态缓存。模型结构通过静态字段映射与访问转换器绑定。

## 天气渲染

`MixinEntityRendererWeather` 在 1.12.2 `renderRainSnow` 入口调用 `WeatherRenderer`。实例化路径按纹理提交原版雨雪和模组降水列。模组将实现 `WeatherColumnProvider` 的 Forge `IRenderHandler` 注册到维度，由 provider 决定是否保留原版雨雪。自定义列按 provider、revision、维度和相机方块坐标缓存。客户端切换世界时释放天气缓冲和 VAO。

原版雨雪重建在单遍 column 遍历中生成两类实例，CPU compact 一次形成连续 rain/snow 范围，再执行一次 GPU upload。绘制按各自纹理和范围保持原顺序；自定义 provider 继续使用其独立列与更新规则。

天气沿用调用方的 framebuffer、viewport 与深度写入规则。无光影时使用 GLSM 固定管线天气变体。有光影时在 Iris `RAIN_SNOW` 阶段绑定当前 pass 的天气变体。绘制结束后恢复 pass、纹理、混合及顶点输入。关闭天气实例化、后端不支持实例化或光影缺少天气变体时，由原有入口处理降水和 Forge handler。

## 兼容层总览

客户端动态光源由根项目的 `render/dynamiclights` 提供。主视图在提交地形构建前按客户端世界 tick 采样光源；每个 `ChunkRenderContext` 在创建时保存一份只读光源快照，工作线程和延迟构建都使用这份快照。模型、粒子、实体、第一人称手持物品和 TESR 只提高方块光分量。光源和区块重建队列随客户端世界释放。设置、上游来源及实测场景见[动态光源](compat/celeritas-dynamic-lights.md)。

- Distant Horizons：API event、framebuffer、depth texture、LOD shader 和条件 Mixin。
- Fluidlogged API：world slice 中的 fluid state 快照与渲染。
- Gibbed：模型渲染快速路径及条件 Mixin。
- ModernUI 和若干 HUD/地图模组：GUI scale 或编译期兼容接口。
- Celeritas 系 addon：直接适配 Actinium 主实现（选项 API 位于 `dhj.embeddedt.embeddium.api`，
  renderer 绑定面由 `VintageBlockRendererBindingContractTest` 锁定：`renderModel` 只把 dispatcher
  已选的模型交给现有 `renderBlock`，不新增渲染主体，也不移动 addon 绑定的字段、方法与调用点）。
  - **类路径重构（2026）**：`celeritas-common` 的 `org.embeddedt.embeddium.{api,impl}.*` 已整体
    迁至 `dhj.embeddedt.embeddium.*`，打包时 joml 的 relocate 目标同步为
    `dhj.embeddedt.embeddium.impl.shadow.joml`，以免与同一 classpath 上上游
    Embeddium/Celeritas jar 内的同名类冲突。仍按上游 `org.embeddedt.embeddium.*` 二进制名
    绑定的 addon（如 HBM-CE 的 `MixinRenderSectionManager`、celeritasleafculling 的
    `VintageBlockRendererMixin`）必须随 Actinium 迁移，否则 `@Redirect` / `@Shadow` 匹配不到
    目标。
  - 例外：探测标记类保持 `org.taumc.celeritas.core.CeleritasLoadingPlugin` 不变 —— LoliASM
    用精确类名 `Class.forName` 探测，改名即失效，见 [compat/censoredasm.md](compat/censoredasm.md)。

兼容代码应由模组存在性检查保护。引用外部类的 Mixin 必须放在 late/conditional 配置中，
避免未安装对应模组时触发类加载。

## 测试结构

`src/test` 按功能分包：

- `com.dhj.actinium` 自身逻辑：`api/render/terrain`（BlockQuadTransformerHolder 注册分发）、
  `architecture`（包依赖方向约束，如 DependencyDirectionTest）、`compat/*`（各兼容层逻辑）、
  `config`（运行时选项系统属性覆盖）、`debug`（启动 debug 配置、core profile、GL 版本、
  flight 记录含 crash 子进程）、`gui`（窗口模式）、`loading/fml/transformers`（Mac
  transformer 注入逻辑）、`mixin`/`mixins`（MixinConfigurationTest 配置覆盖校验、
  MixinLate 门控逻辑）、`render`（EndPortal、流式绘制、投影纹理坐标、光照缓存等）。
- 嵌入第三方源码的测试命名空间：`com.gtnewhorizons.angelica.*`（glsm：shader/uniform
  兼容、ffp 生成器、GPU 诊断、streaming）、`dhj.embeddedt.embeddium.*`（选项/区块渲染）、
  `net.coderbot.iris.*` 与
  `net.irisshaders.iris.*`（shaderpack 解析、pipeline transform、uniforms、阴影）。
- `net/minecraft/client/renderer/culling/ClippingHelperImpl.java` 为测试用 stub。

普通单元测试适合覆盖属性解析、GLSL 变换、ID 映射、fallback 和打包要求。
OpenGL 状态恢复、画面正确性、驱动差异和性能仍需运行客户端验证，记录到兼容矩阵
（`docs/compatibility-matrix.md`）。

有限时长 benchmark 在采样 start/end 各读取一次当前线程 `ThreadMXBean` 累计分配字节，以首尾差和采样帧数计算 bytes/frame。逐帧仅记录时间间隔；JMX 计数器不参与逐帧采集。

## 文档索引

- `docs/collection-audit.md`：枚举、集合与 Optional 替换及保留依据。
- `docs/accelerated-rendering-research.md`：上游 mesh 缓存、compute、物品、字体和 GUI 与 0.1.1 的路径对照。
- `docs/rendering-baseline-cleanup.md`：未提交批处理实验清理与构建验证记录。
- `docs/rendering-optimization-plan.md`：渲染优化实现范围、后端设计与集中验收。
- `docs/rendering-production-test-plan.md`：真实客户端调用链、场景与计量规则。
- `docs/rendering-optimization-validation.md`：整包产物、构建/native 结果及实机配对记录。
- `docs/bridges.md`：跨模块桥的登记与新增约定。
- `docs/compatibility-matrix.md`：光影包/模组兼容现状。
- `docs/roadmap.md`：当前路线图。
- `docs/upstream-maintenance.md`：第三方上游同步流程。
- `docs/project-structure-plan.md`：项目结构重构计划与最终结构。
- `docs/compat/*.md`：单模组兼容研究记录（如 `draconic-evolution.md`）。
- `docs/archive/`：历史方案归档（仅追溯决策）。

实体 atlas 为每张已驻留纹理保存有效 slot 对应的变更标记，混合实体切换纹理时直接复用。删除计数、纹理变更与 PBR holder 更新使查询重新验证，重新验证失败的 slot 不进入快速路径。普通生物名字牌先检查强制显示与准星指向条件，再调用父类的队伍和可见性判断，外层 Forge 名字事件仍在原入口执行。阴影 stream 按记录数维护容量，只有扩容时调整 ByteBuffer position 以复制已写数据，上传使用明确的记录数确定范围。
