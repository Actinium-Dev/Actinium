# 基于 JGDT 的渲染调试重构方案

日期：2026-12-05。Actinium 基线：`main / 7ac216200`。JGDT 基线：`7dc1ae6299bad003e394f0be0a9518ab5052fdeb`。状态：供审阅的重构设计。

## 目标与验收

范围为 Actinium 的渲染诊断：CPU 性能区间、GPU 计时、图形抓帧、状态和像素探针、崩溃前渲染事件。通过 JGDT 向现成分析工具输出数据，项目负责 Minecraft 阶段语义、采样策略、配置、资源生命周期与证据关联。

验收场景：全部诊断关闭的首次启动不加载原生分析工具、不读取 GPU 结果、不采集调用栈；开启 CPU 分析后能按帧查看世界、区块构建、上传、阴影、合成与呈现；开启单帧抓取后生成带阶段和对象名称的 RenderDoc 捕获；GPU 计时按实际后端能力显示；崩溃记录可独立启用并在强制终止子进程后解码。

## 当前实现与重构原因

- IrisGlDebug 集中保存多套窗口统计、阶段状态、GL 检查与 framebuffer 像素读取。必须将性能统计移入专门实现，将状态与像素探针按请求调用。
- MinecraftGlDebugMixin 直接拥有 TimerQueryManager、多个时间戳和采样状态。必须将计时业务移至 mixin 包外，Mixin 只保留注入调用。
- GLSMPerfDebug 使用静态数组和日志文本聚合，部分阶段每 256 次采样。必须保留高频调用的采样策略，并让多线程统计按线程保存后合并。
- GLSMDebug 通过反射读取根项目配置与世界字段。必须由根项目按现有桥约定提供布尔配置和世界状态，移除这些反射访问。
- CaptureGate.refresh 向 gateValue 固定传入 tracyConnected=false，工具探测依赖环境变量和 Linux maps。必须由已初始化的 JGDT 能力更新本帧标记状态。
- TimerQueryManager 在队列积累三个区间后直接获取 GL_QUERY_RESULT。必须改成检查可用性后读取，并将结果关联到产生该 query 的 frameId 与阶段。
- SDLGPURenderBackend 的 queryCounter 仅输出不支持日志，queryResult 对结果返回 0。必须将 GPU timestamp 能力显式报告为不可用。
- debug/flight 已有映射文件记录、命令事件、checkpoint 和强制终止子进程测试。必须保留这一组实际诊断能力。

## JGDT 模块选择

首批接入 `jgdt-profiler`、`jgdt-tracy`、`jgdt-itt`、`jgdt-jfr` 与 `jgdt-renderdoc`。Tracy 负责交互时间线与高频详细区间；ITT 负责 VTune task/frame 和独立 typed counter；JFR 负责与 JVM GC、JIT、分配记录共同分析；RenderDoc 负责图形捕获。NVTX 和 macOS signpost 按目标工具启用。PIX 和 Aftermath 在原生设备、命令缓冲与外部 runtime 接入条件明确后单独设计。

截至核实日期，上游 CHANGELOG 为 Unreleased，公开 Maven repository URL 尚未确定，Central 所检查的 POM 返回 404。开发验证固定上述源码提交，按上游命令发布到 Maven Local；CI 与发布先建立可复现的依赖构建和固定产物来源，再写入正式依赖解析配置。Tracy 源码版本为 `0.15.0-0.1.0`，其他首批模块为 `0.1.0`；发布坐标需同时记录源码 SHA 与产物校验值，避免不同源码覆盖同一版本。

JitPack 可作为候选分发来源，接入前必须完成一次固定提交的成功构建及产物验证。2026-12-05 查询上述提交的 [JitPack 构建状态](https://jitpack.io/api/builds/com.github.MorphismMC/jgdt/7dc1ae6299bad003e394f0be0a9518ab5052fdeb)，结果为 `Error`、`jdk=17`、`No build artifacts found`。[构建日志](https://jitpack.io/com/github/MorphismMC/jgdt/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/build.log) 在 `:build-logic:conventions:compileKotlin` 阶段报告 formatter 依赖要求 JVM 21，实际使用 JVM 17；上游 MR 编译另要求 JDK 25。

JitPack 路线须在 JGDT 上游或 fork 增加 `jitpack.yml`，安装并选择 JDK 25，显式执行 `publishToMavenLocal -Pjgdt.allTargets=true`。发布完成后核实多模块坐标、POM 和 Tracy 各平台 `natives-*` classifier，固定成功构建的提交。默认 native 目标只取构建主机，因此必须显式构建全部目标平台；构建与坐标校验完成后，CI 和开发环境可统一使用 JitPack，替换 Maven Local 验证来源。

## 模块与接口

在 glsm 定义 RenderProfiler，小接口隐藏采样、区间配对、线程状态、后端输出、指标快照与错误报告。JgdtRenderProfilerImpl 实现它；根项目负责构造与配置。glsm、celeritas-common、shader 通过这个接口提交阶段和指标，禁止引用根项目实现或 JGDT 原生句柄。

```mermaid
flowchart TD
    Root["根项目：启动、GUI、帧与任务编号"] --> CPU["glsm：RenderProfiler"]
    Shader["shader：渲染 pass"] --> CPU
    Terrain["celeritas-common：构建与上传"] --> CPU
    CPU --> JGDT["JGDT：Tracy / ITT / JFR"]
    Root --> Capture["FrameCapture → JGDT RenderDoc"]
    Commands["glsm：GPU 命令与 checkpoint"] --> Crash["CrashRecorder → 映射文件"]
```

CPU 区间通过 beginCpu(ProfilePoint) 返回 long token，再由 endCpu(token) 成对结束。token 为实现分配的线程内记录编号；禁止把 System.nanoTime 或不同后端原生指针混为 token。关闭模式返回 0 并立即结束。区间必须在同一线程结束，finally 保证异常路径结束；GUI 设置变更只影响后续 begin，已打开的区间使用开始时记录的后端集合完成结束。

mark(ProfilePoint) 输出离散事件；add(Counter,long) 累计次数或字节；set(Gauge,long) 表达队列长度和资源占用。计数与瞬时值分别命名，周期快照统一提供给日志、HUD 与外部 profiler。禁止一个读取方清零其他读取方的计数。

GpuProfiler 独立拥有 context 对应的 query 池与未完成区间。OpenGlGpuProfilerImpl 复用现有 RenderBackend 的 queryCounter、可用性检查和 64 位结果读取接口，避免再建立一套原生绑定。FrameCapture 在根项目负责抓帧请求和窗口生命周期。IrisRenderProbes 在 shader 内负责 framebuffer、sampler、像素和光影语义。像素读取由显式诊断请求触发并限制采样量；finally 恢复 framebuffer、program、viewport、纹理单元与绑定、读写 buffer、像素打包状态，并保持 GLSM 缓存与驱动一致。CrashRecorder 在 glsm 内拥有当前 debug/flight 的通用记录与解码，shader 提供语义标签。

指标输出依据实际能力分发：Tracy/JFR 使用可用的 plot；ITT 显式使用缓存的 typed counter，内置 ITT provider 的 plot 是空方法；NVTX 仅显示其支持的区间和标记。JFR 的事件输出与录制分别管理，GUI 的开始、停止和导出通过隔离的 `jdk.jfr.Recording` 实现完成，并纳入版本化类加载验证。

GpuCommandRecorder 继续作为 GLSM 的命令事件入口，安装稳定的委托实现，内部在安全帧边界切换 session，替换目前仅在启动时传入 recorder 或 null 的方式。关闭旧 session 前等待持有它的异步呈现请求完成；关闭后重新启用必须创建新 session。崩溃记录保留负序号写入、完整 payload、release fence 后提交正序号及 cleanClose 标志，GPU 命令、checkpoint 和生命周期事件独立于性能抽样率。

禁止为每个 draw 创建通用事件对象，禁止将 framebuffer/program 快照扩展为完整图形资源录制。

## 线程与帧

复用 MixinMinecraft 的 runGameLoop、updateDisplay 与关闭入口，由一个编号源分配主循环 frameId。SDL 命令缓冲提交另带 submissionId；主循环之外的加载界面呈现标记独立编号与 loading 类型，禁止进入 updateDisplay 就额外分配主循环编号。GlFlightRecordingSession 改为接收编号，移除自己的 nextFrame。区分显示帧、实际世界绘制、GUI 背景复用、呈现调用和限帧等待。Tracy 主 frame mark 每个显示帧调用一次；阴影与 portal 递归作为嵌套视图区间，禁止重复创建主帧。

SDL Presenter.PendingTask 必须携带提交时的 frameId、submissionId 和诊断上下文，在执行线程进入和退出时绑定、恢复线程状态。分别记录排队等待、实际 present、完成与跳过；updateDisplay 返回只记录调用完成。关闭 VSync 时请求槽位不足而跳过呈现也产生有明确编号的结果。

区块任务分别记录排队时间、工作线程执行和主线程上传，通过任务编号关联。CPU zone 必须在同一线程开闭，禁止将入队线程的 scope 在工作线程结束。线程命名在工作线程启动时执行。

固定 ProfilePoint/Counter/Gauge 在初始化时注册。高频 FFP、uniform、client-array 和流式绘制使用采样及可复用的线程内存储；禁止在调用点构造字符串、lambda 或对象。JGDT 的对象式 scope 只用于主帧、pass 和任务等粗粒度区间；高频详细模式优先采用上游经核实可用的 Tracy raw API。禁止声称所有后端的 scope 都不分配对象。区块坐标、program、framebuffer、pack 名称作为受控元数据，禁止组成无限增长的 zone 名。

## 初始化与清理

早期配置读取 debug 中需要重启的设置。抓帧准备放在 MixinEarly.injectData 中 SdlGpuBootstrap.initialize 之前，并在这里实际完成已选工具的初始化和崩溃记录文件创建。SdlGpuBootstrap.initialize 的注册流程会进入 isDeviceReady 并在窗口主线程创建真实设备，因此该入口须先于它运行，并验证其他宿主的最早设备创建入口。OpenGL 上在首次上下文创建前完成 RenderDoc 选择；Vulkan 上必须在宿主创建 instance/device 前启用所需 layer。外部工具启动时优先沿用已注入实例。

在 OpenGlHelper 初始化后建立 GL context 能力、GPU query 所属关系与标签输出。在 Actinium.onConstruct 完成 GUI 和世界状态的注入。运行时采样开关在渲染线程安全时点应用，已打开区间按开始时的输出集合结束。首次引用 Profiler 前由 bootstrap 将 JGDT 内部的 `jgdt.profiler.backends` 配置为 `none`，关闭隐式 ServiceLoader 探测，再按 GUI 设置显式构造、检查和 registerBackend。该配置由程序设置，不添加 JVM 启动参数。GUI 可通过 registerBackend/unregisterBackend 启停选定输出，禁止用 CSV + reloadAutoBackends 选择后端，否则筛选前会构造全部 provider，且清除手动注册项。native 路径与主动注入设置需要重启；已初始化的 native 类状态按进程保留。禁止直接在后台线程创建、读取或释放 GL 对象。

正常退出先停止新采样和抓帧，结束区间并停止 JVM 监测任务，释放 GPU query 和上下文资源，再关闭文件及应用持有的 domain、counter、录制等资源。Profiler SPI 提供注册与注销，native 库由进程持有，不能将 unregister 视作卸载。shader 重载只释放与 pipeline 相关的数据；图形设备重建时重新查询能力。

## GPU 计时与抓帧

OpenGL 的 begin/end 使用 timestamp query，帧末只轮询 GL_QUERY_RESULT_AVAILABLE，结果尚未就绪则留至后续帧。query 按 context 分配、回收和销毁，pending 数据有明确预算及计数。禁止以等待三帧代替完成检查，禁止为 profiling 调用 glFinish。

每个结果携带 frameId、viewId、stageId 与 context 代次。GPU query 原生名称与 Tracy 的 16 位 query ID 分开保存，结果 emitGpuTime 后才复用相应 ID。timestamp 单位与 CPU/GPU 时间校准按实际设备记录。同一份 query 时间戳输出到本地统计和 Tracy，禁止为两个输出重复发同一组 timestamp。TracyGpuContext 按真实图形 context 创建并跨帧、shader 重载和开关复用；上游 GPU context ID 有 255 个的进程内上限，禁止逐帧创建。

SDL GPU 当前显示 GPU timestamp 不可用，仍提供 CPU 区间和原生阶段标签。RenderDoc 的 Vulkan 捕获按 SDL 实际驱动与原生 device/window 句柄能力验证；无法取得时使用 RenderDoc 外部启动和触发的操作路径，并给出明确的能力原因。

单帧抓取在 GUI 入队，在完整帧开始时调用 RenderDoc 的下一帧触发入口，优先沿用工具自身的呈现帧界定。手动 begin/end 捕获仅用于已核实的设备和窗口句柄。保存路径、标题、触发结果、完成状态和最终捕获文件由 FrameCapture 负责。资源标记统一延用 GLDebug 的阶段组和对象命名；按工具能力补充注解。标记开关在帧开始时确定，pop 必须匹配实际执行的 push，禁止在结束时重新读取配置后漏掉 pop。

## 配置与运行行为

所有长期设置写入 SodiumGameOptions.debug 并由游戏内 GUI 修改。CPU profiling、GPU profiling、GL 状态探针、像素探针、崩溃记录分别启用。RenderDoc 主动装载、Vulkan layer 和 native 路径等启动设置标记 REQUIRES_GAME_RESTART。

运行时显示 requested、available、active 和 reason 的实际状态。用户选择不可用能力时输出带模块、OS、JDK、渲染后端和原因的日志。配置错误与资源初始化错误必须报告；关闭功能是显式状态，不用异常捕获伪装成功。禁止新增长期 JVM debug 参数。

GPU PCF SSBO 统计单独控制 shader 变换与 pipeline 重建。普通 CPU profiling 开关只改变采样和输出；保留既有 PCF 统计能力并单独验收。

## 发布产物

JGDT 的 Java、native 和版本化目录由独立依赖配置收集，在 Actinium 业务字节码降级完成后与最终 distributionJar 合并，devShadowJar 使用相同资源布局。必须合并服务描述、保留 native 路径、JFR 11/FFM 25 实现和 Multi-Release manifest。

必须在构建配置中固定依赖版本、来源和校验信息。禁止移动含 JNI 注册符号的 JGDT 包，禁止对服务提供者使用不受控的 minimize。原生分类器按支持的 OS/arch 发布，禁止让构建主机决定所有用户得到的唯一 native。

用最终产物在 Java 21 和 Java 25 子进程调用真实入口，验证 JNI/JFR 与可用时的 FFM。类加载验证必须覆盖实际 Forge/LaunchClassLoader 路径。native access 如宿主已有策略则沿用并报告实际状态。

## 主要文件变化

| 实现位置 | 计划修改 |
| --- | --- |
| `glsm/.../profiling/` 与 `debug/` | 实现 RenderProfiler、GPU query 生命周期与统一配置门控，替换 GLSMPerfDebug 的字符串汇总，移除 GLSMDebug 的根项目反射读取。 |
| `shader/.../debug/IrisGlDebug.java` 与 `debug/flight/` | 将计时调用迁至 profiling，状态和像素读取归 IrisRenderProbes，通用崩溃格式、记录和解码迁至 glsm，保留 shader 阶段语义。 |
| `src/main/.../debug/` 与 `startup/` | 增加 JGDT bootstrap、FrameCapture 与运行能力报告，读取启动配置并管理运行期请求。 |
| `MixinEarly`、`MixinMinecraft`、`MinecraftGlDebugMixin`、`MixinOpenGlHelper` | 接入实际生命周期与稳定委托；Mixin 只保留注入调用，业务实现位于包外。 |
| `sdl-gpu/.../frame/Presenter.java` 与 `FrameManager.java` | 传递 frameId/submissionId，记录排队、实际呈现、完成和跳过；报告 timestamp 能力。 |
| `SodiumGameOptions`、`ActiniumGameOptionPages`、语言资源 | 注册和保存 GUI 设置，区分实时生效与需要重启的选项，显示不可用原因。 |
| `build.gradle`、`glsm/build.gradle`、依赖脚本 | 增加固定来源的 JGDT 配置，完成降级后合并与 dev/production 一致性验证。 |

本地依据：[GLSMPerfDebug](../glsm/src/main/java/com/gtnewhorizons/angelica/glsm/debug/GLSMPerfDebug.java#L102)、[Mixin 计时](../src/main/java/com/dhj/actinium/mixin/features/iris/MinecraftGlDebugMixin.java#L140)、[TimerQueryManager](../celeritas-common/src/main/java/dhj/embeddedt/embeddium/impl/gl/profiling/TimerQueryManager.java#L72)、[SDL query](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/SDLGPURenderBackend.java#L4378)、[异步呈现](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/frame/Presenter.java#L67)、[早期入口](../src/main/java/com/dhj/actinium/mixins/MixinEarly.java#L88)、[当前 recorder 安装](../src/main/java/com/dhj/actinium/mixin/vintage/core/startup/MixinOpenGlHelper.java#L33)。

## 执行依赖与验收

1. 依赖与产物验证：固定上游版本与 native 矩阵，完成 MR-JAR、ServiceLoader 和生产类加载验证。后续接入依赖此项。
2. profiling 模块：定义接口、采样与指标快照，打通 JGDT CPU 输出。依赖 1。
3. 启动和配置：补充早期抓帧设置、GUI 与能力状态。依赖 1，可与 2 并行。
4. CPU 采样迁移：迁移主循环、区块构建上传、FFP、流式绘制、Iris pass，并移除对应旧计时。依赖 2 和 3。
5. GPU 与 RenderDoc：完成异步 query、资源标签、抓帧请求和生命周期。依赖 4，统一处理 CPU/GPU 共用的 Mixin 与帧入口。
6. 状态探针与崩溃记录：拆开 IrisGlDebug 的实现，迁移底层 crash 记录并保留解码，稳定事件编号与既有文件读取能力。依赖 4，可与 5 的 query 和抓帧实现并行；共用帧入口由同一负责人集成。
7. 回归与文档：所有迁移完成后运行 check；正式分发前运行 build，交由用户在目标硬件运行游戏。依赖 4、5、6。

自动化检查直接验证区间嵌套、异常结束、开关切换、多线程指标、SDL 呈现排队与跳过的帧归属、recorder 开关与旧任务退出顺序、query 未完成时不读取、context 销毁、单帧抓取状态和文件解码。使用正常接口和可控依赖，禁止源码 contain 和反射测试。

用户实测覆盖 OpenGL/SDL GPU，光影关闭及 BSL、Complementary、MakeUp，资源重载、维度切换、Distant Horizons、递归视图、大量区块构建、GUI 背景复用与限帧/垂直同步。以同场景诊断关闭为基准，对比帧时间分布与分配率，分别记录 CPU、GPU、抓帧和像素读取的影响。

最终删除 GLSMPerfDebug 与 IrisGlDebug 中已迁移的计时和文本汇总代码，CPU 栈归因改用显式源标识与用户开启的抽样诊断，移除失效的探测和反射入口，更新 docs/architecture.md、docs/bridges.md、docs/options.md 与第三方说明。确认实机行为后提交。

## 上游源码核验

核实日期：2026-12-05。固定源码：`MorphismMC/jgdt` 的 `main` 提交 `7dc1ae6299bad003e394f0be0a9518ab5052fdeb`，提交时间 2026-11-29 16:34:47 UTC（北京时间 2026-11-30 00:34:47）。

**版本与发布**

GitHub API 本次返回 tags `[]`、releases `[]`、Actions artifacts `total_count=0`；[CHANGELOG](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/CHANGELOG.md#L5-L7) 标记 `Unreleased`。当前没有公开 Release 发布日期。查询入口：[main](https://api.github.com/repos/MorphismMC/jgdt/commits/main)、[tags](https://api.github.com/repos/MorphismMC/jgdt/tags)、[releases](https://api.github.com/repos/MorphismMC/jgdt/releases)、[artifacts](https://api.github.com/repos/MorphismMC/jgdt/actions/artifacts)。

group 为 `net.morphismmc.jgdt`；renderdoc、profiler、itt、nvtx、jfr、pix、signpost、aftermath 的 artifact 为 `jgdt-<模块名>`，源码版本均为 `0.1.0`；`jgdt-tracy` 为 `0.15.0-0.1.0`，绑定 Tracy v0.15.0。[模块表](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/README.md#L40-L52)；[profiler 版本](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/profiler/gradle.properties#L1)；[Tracy 版本](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/tracy/gradle.properties#L1)。

上游公开 Maven repository URL：源码未指定固定地址。发布插件从 `-Pjgdt.mavenUrl` 或 `JGDT_MAVEN_URL` 取得 URL，仅非空时创建 `remoteMaven`；Release workflow 使用 `secrets.JGDT_MAVEN_URL`。[URL 来源](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/build-logic/conventions/src/main/kotlin/net/morphismmc/jgdt/buildlogic/JgdtPublishPlugin.kt#L20-L22)；[remoteMaven](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/build-logic/conventions/src/main/kotlin/net/morphismmc/jgdt/buildlogic/JgdtPublishPlugin.kt#L54-L73)；[Release secret](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/.github/workflows/release.yml#L27-L32)。

本次 HTTP GET 检查 Maven Central `https://repo.maven.apache.org/maven2/`：`net/morphismmc/jgdt/`、`net/morphismmc/jgdt/jgdt-profiler/0.1.0/jgdt-profiler-0.1.0.pom`、`net/morphismmc/jgdt/jgdt-tracy/0.15.0-0.1.0/jgdt-tracy-0.15.0-0.1.0.pom` 均返回 404。该地址属于实测端点；上游发布配置未固定使用 Central。

当前公开可取得 GitHub 源码；README 提供 `./gradlew publishToMavenLocal -Pjgdt.allTargets=true`。构建要求 JDK 25，自动取得 Zig 0.17.1；该命令生成全部目标平台 native 产物。[构建说明](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/README.md#L185-L203)。

**Profiler 配置、线程与生命周期**

SPI 支持 zone push/pop、mark、frameMark、long/double plot、setThreadName。自动发现 Tracy、NVTX、ITT、PIX、signpost、JFR；RenderDoc 与 Aftermath 使用独立 API。[SPI](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/profiler/src/main/java/net/morphismmc/jgdt/profiler/ProfilerBackend.java#L6-L24)；[后端列表](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/profiler/src/main/java/net/morphismmc/jgdt/profiler/Profiler.java#L7-L15)。

backend 存放于 `CopyOnWriteArrayList`；静态初始化调用公开同步方法 `reloadAutoBackends()`。该方法每次清空集合并重读 `jgdt.profiler.backends`，支持默认 `auto`、`none`、空字符串和名称 CSV。另有公开的 `registerBackend(ProfilerBackend)`、两个 `unregisterBackend` 重载与 `getActiveBackends()`。GUI 可设置系统属性后 reload，或直接注册/注销实例。reload 会同时移除手动注册的 backend。[完整配置入口](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/profiler/src/main/java/net/morphismmc/jgdt/profiler/Profiler.java#L19-L114)。

`none`/空字符串在 ServiceLoader 之前返回；其他筛选值先实例化全部 provider，再按名称筛选和探测可用性。provider 字段初始化可能已经触发 native 调用，例如 `Itt.domain(...)`、`Pix.attach()`、`Signpost.defaultLog()`。因此 CSV 筛选包含 provider 构造阶段的副作用。[顺序](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/profiler/src/main/java/net/morphismmc/jgdt/profiler/Profiler.java#L29-L88)；[ITT](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/itt/src/main/java/net/morphismmc/jgdt/itt/IttProfilerBackend.java#L9-L20)；[PIX](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/pix/src/main/java/net/morphismmc/jgdt/pix/PixProfilerBackend.java#L9-L20)；[signpost](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/signpost/src/main/java/net/morphismmc/jgdt/signpost/SignpostProfilerBackend.java#L9-L20)。

已有 `ProfileScope` 保留开始时的 backend/token，close 按逆序结束。SPI 没有 close/unload，unregister/reload 只修改集合。JNI 类以静态 final `LOADED` 保存首次加载结果；FFM 类返回初始化后的 `FFM_ACTIVE`。修改库路径后 reload facade 仍沿用已初始化的 native 类状态。[scope](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/profiler/src/main/java/net/morphismmc/jgdt/profiler/ProfileScope.java#L10-L55)；[JNI 状态](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/build-logic/conventions/src/main/kotlin/net/morphismmc/jgdt/buildlogic/tasks/GenerateBindingsTask.kt#L181-L199)；[FFM 状态](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/build-logic/conventions/src/main/kotlin/net/morphismmc/jgdt/buildlogic/tasks/GenerateBindingsTask.kt#L322-L355)。

多 backend push 抛出 RuntimeException 时逆序回滚已开启 backend；scope close 尝试结束全部 backend 后重新抛出首个异常。自动发现与可用性探测捕获 Throwable 后不记录日志，宿主 GUI 需要显示实际活跃 backend 和各模块状态。[push 回滚](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/profiler/src/main/java/net/morphismmc/jgdt/profiler/Profiler.java#L121-L149)；[close](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/profiler/src/main/java/net/morphismmc/jgdt/profiler/ProfileScope.java#L29-L55)；[发现异常](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/profiler/src/main/java/net/morphismmc/jgdt/profiler/Profiler.java#L63-L88)。

`TracingExecutor` 实现 `Executor`，在 worker 的 `Runnable.run()` 内开启和结束 zone，记录任务执行区间。若需从提交到完成的区间，应单独记录提交时间或使用后端异步 API。[实现](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/profiler/src/main/java/net/morphismmc/jgdt/profiler/TracingExecutor.java#L10-L41)。

`JvmMetricsMonitor.start(intervalMs)` 创建单个 daemon 线程；非正间隔改为 100 ms。close 调用 shutdownNow，实例随即永久 closed。指标是 heap/nonheap/direct buffer MiB、存活线程数、累计 GC collection time；GC mark 记录采样间 count/time 增量，时间位置属于采样时刻。[采样](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/profiler/src/main/java/net/morphismmc/jgdt/profiler/JvmMetricsMonitor.java#L37-L105)；[关闭](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/profiler/src/main/java/net/morphismmc/jgdt/profiler/JvmMetricsMonitor.java#L108-L114)。

**CPU 分配与异步区间**

源码显式分配点：无 backend 时 `Profiler.zone()` 返回共享 NO_OP；有 backend 时创建 snapshot 数组和 `ProfileScope`，多 backend 另建 tokens 数组。Tracy provider 调用 `Tracy.zone(String,int)`；即使 source location 缓存命中，该路径每次仍创建 `SourceLocationKey`，活跃区间另建 `ZoneScope`，每个线程首次使用另建 `long[2]` scratch。JFR 开启 zone 事件后另建 event 和 scope。最终机器码是否消除分配取决于 JIT 与实际运行路径。[facade](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/profiler/src/main/java/net/morphismmc/jgdt/profiler/Profiler.java#L121-L149)；[scratch](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/tracy/src/main/java/net/morphismmc/jgdt/tracy/Tracy.java#L22-L29)；[查找与 scope](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/tracy/src/main/java/net/morphismmc/jgdt/tracy/Tracy.java#L72-L118)；[Tracy provider](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/tracy/src/main/java/net/morphismmc/jgdt/tracy/TracyProfilerBackend.java#L21-L29)；[JFR event](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/jfr/src/main/java11/net/morphismmc/jgdt/jfr/ActiveJfr.java#L57-L66)。

`Tracy.zoneBeginRaw(SourceLocation)` / `zoneEndRaw(long)` 直接交换 primitive token，JGDT Java 包装路径没有每次创建 scope、数组或查找 key。应预先缓存 `SourceLocation`，使用 try/finally 配对调用。native token 编码 zone ID 和 on-demand connection ID，继续调用 Tracy CPU zone begin/end。[Java raw](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/tracy/src/main/java/net/morphismmc/jgdt/tracy/Tracy.java#L121-L138)；[native raw](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/tracy/native/src/jgdt_tracy.cpp#L79-L107)。

JGDT 启用 `TRACY_ON_DEMAND`，未连接 Tracy 时 CPU zone active 为 false。source location 与 interned string 使用无界缓存，native 对象按进程生命周期保留；热路径名称必须稳定且保持低基数。[构建宏](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/native/build.zig#L43-L52)；[Tracy active 判定](https://github.com/wolfpld/tracy/blob/f2a4f2529e7e71844c9e434b877770a21ecf7587/public/client/TracyProfiler.cpp#L4660-L4688)；[缓存生命周期](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/tracy/src/main/java/net/morphismmc/jgdt/tracy/Tracy.java#L12-L24)。

接入要求（由实现推导）：聚合 CPU scope 应在同一线程按嵌套顺序结束。NVTX provider 使用 thread-local push/pop；ITT 使用当前线程 task begin/end；Tracy raw 在调用线程发送 ZoneBegin/ZoneEnd。raw token 保存 zone/connection 信息。[NVTX scope](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/nvtx/src/main/java/net/morphismmc/jgdt/nvtx/NvtxRange.java#L3-L33)；[ITT native](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/itt/native/src/jgdt_itt.c#L17-L28)；[Tracy ZoneEnd](https://github.com/wolfpld/tracy/blob/f2a4f2529e7e71844c9e434b877770a21ecf7587/public/client/TracyProfiler.cpp#L4802-L4818)。

NVTX 明确提供跨线程 `startRange(...)` / `endRange(long)`，与 thread-local scope 分开；统一 SPI 只有 push/pop。跨线程区间可使用 NVTX range ID，并管理 domain 存活期。[语义](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/nvtx/README.md#L27-L35)；[start/end](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/nvtx/src/main/java/net/morphismmc/jgdt/nvtx/Nvtx.java#L64-L86)。

**Shadow 与 MR-JAR**

原生模块基础类目标 Java 8，FFM 替换类放在 `META-INF/versions/25`；JFR 活跃实现放在 `META-INF/versions/11`，Java 8 基础 selector 固定返回 NoOp。上游 Jar manifest 写入 `Multi-Release: true`。[MR 打包](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/build-logic/conventions/src/main/kotlin/net/morphismmc/jgdt/buildlogic/JgdtJavaLibraryPlugin.kt#L55-L78)；[Java 8 目标](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/build-logic/conventions/src/main/kotlin/net/morphismmc/jgdt/buildlogic/JgdtJavaLibraryPlugin.kt#L114-L117)；[JFR 基础](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/jfr/src/main/java/net/morphismmc/jgdt/jfr/JfrRuntime.java#L3-L11)；[JFR Java 11](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/jfr/src/main/java11/net/morphismmc/jgdt/jfr/JfrRuntime.java#L5-L17)。

各 profiling 模块带同名 `META-INF/services/net.morphismmc.jgdt.profiler.ProfilerBackend`。ServiceLoader 使用 `ProfilerBackend.class.getClassLoader()`。打包要求（由资源结构推导）：Shadow 必须合并 provider 行并保留 provider 类，可使用 `mergeServiceFiles()`；重复 service 文件必须进入转换器。[classloader](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/profiler/src/main/java/net/morphismmc/jgdt/profiler/Profiler.java#L63-L80)；[Tracy service](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/tracy/src/main/resources/META-INF/services/net.morphismmc.jgdt.profiler.ProfilerBackend#L1)；[JFR service](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/jfr/src/main/resources/META-INF/services/net.morphismmc.jgdt.profiler.ProfilerBackend#L1)。

打包要求（由生成器与 loader 推导）：保留两个 MR 版本目录、`Multi-Release: true`、`META-INF/natives/<os>-<arch>/` 的库和 `.sha256`。JNI 导出名按原始 package/class/method 生成，Shadow 应保留 JGDT 原包名；native 符号绑定需要与字节码名称一致。[JNI 符号](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/build-logic/conventions/src/main/kotlin/net/morphismmc/jgdt/buildlogic/tasks/GenerateBindingsTask.kt#L649-L659)；[native 资源和校验](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/shared-native-loader/src/main/java/NativeLoader.java.template#L114-L139)；[固定路径](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/shared-native-loader/src/main/java/NativeLoader.java.template#L207-L209)。

Tracy 主 Jar 使用 `CLASSIFIER`，须同时取得目标系统 `natives-<os>-<arch>` Jar；其他 native 模块将已构建目标资源嵌入主 Jar。[Tracy 配置](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/tracy/build.gradle.kts#L12-L26)；[native 打包](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/build-logic/conventions/src/main/kotlin/net/morphismmc/jgdt/buildlogic/JgdtZigJniPlugin.kt#L233-L245)；[classifier 发布](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/build-logic/conventions/src/main/kotlin/net/morphismmc/jgdt/buildlogic/JgdtZigJniPlugin.kt#L268-L289)。

Actinium 先运行 Java 8 `downgradeJar`，再由 `distributionJar` 加入 `META-INF/versions/25`。JGDT MR 类必须在降级完成后合并，并保留原版本目录与 class 版本；加入 JFR 时须同时补入 `META-INF/versions/11`。构建入口见 [downgradeJar](../build.gradle#L391) 与 [distributionJar](../build.gradle#L423)，验证覆盖最终分发 Jar 和实际 Forge 类加载路径。

**RenderDoc 初始化**

`attach()` 加载 JGDT bridge 后只探测进程中已加载的 RenderDoc，Windows 使用 `GetModuleHandleW`，Linux 使用 `RTLD_NOLOAD`。`load()` 先 attach，成功立即返回已有实例，再检查属性、环境变量和系统路径；`load(Path)` 的 native 实现同样先 attach。已注入实例优先于指定路径。[Java API](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/renderdoc/src/main/java/net/morphismmc/jgdt/renderdoc/RenderDoc.java#L31-L94)；[native attach](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/renderdoc/native/src/jgdt_renderdoc.c#L417-L434)；[显式路径](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/renderdoc/native/src/jgdt_renderdoc.c#L464-L475)。

主动 load 必须在 graphics device 或 OpenGL/Vulkan context 创建前执行。外部 RenderDoc 启动时，宿主可通过 attach 取得 API。`enableVulkanImplicitLayer()` 只设置 native 进程环境 `ENABLE_VULKAN_RENDERDOC_CAPTURE=1`，须在 `vkCreateInstance` 前调用；返回 true 表示环境更新成功。[load 时序](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/renderdoc/src/main/java/net/morphismmc/jgdt/renderdoc/RenderDoc.java#L45-L52)；[Vulkan API](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/renderdoc/src/main/java/net/morphismmc/jgdt/renderdoc/RenderDoc.java#L97-L107)；[环境变量实现](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/renderdoc/native/src/jgdt_renderdoc.c#L479-L483)。

上游 LWJGL 2 README 与示例明确要求 OpenGL 3.2+ Core Profile。抓帧验收必须记录实际 OpenGL context 的版本与 profile，并覆盖旧模组固定功能调用经过 GLSM 后的渲染行为。[LWJGL 2 条件](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/renderdoc/README.md#L66-L67)。

**Tracy GPU 的宿主责任**

`createGpuContext(type,gpuTime,period,flags)` 发送初始时间与 context；`zoneBegin(location,short queryId)`、`zoneEnd(short queryId)`、`emitGpuTime(queryId,gpuTime)`、`calibrate(gpuTime,cpuDelta)`、`timeSync(gpuTime)` 发送 Tracy 事件。native 将 query ID 转为 uint16，再调用 `___tracy_emit_gpu_*`。[context](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/tracy/src/main/java/net/morphismmc/jgdt/tracy/Tracy.java#L346-L367)；[GPU API](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/tracy/src/main/java/net/morphismmc/jgdt/tracy/TracyGpuContext.java#L32-L59)；[native 实现](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/tracy/native/src/jgdt_tracy.cpp#L590-L651)。

接入要求（由上述接口推导）：宿主负责 timestamp query 创建与回收、begin/end 对应 GPU 命令提交、结果就绪检查、GPU tick 读取后调用 `emitGpuTime`、query ID 复用和时间单位/CPU-GPU 校准。JGDT 的结果入口是 `emitGpuTime` 等显式方法，由宿主驱动调用。context ID 只递增，成功分配 255 个后返回 unavailable，类中没有销毁或复用入口。[GPU 包装类](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/tracy/src/main/java/net/morphismmc/jgdt/tracy/TracyGpuContext.java#L8-L61)；[ID 分配](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/tracy/src/main/java/net/morphismmc/jgdt/tracy/Tracy.java#L350-L367)。

本地 OpenGL 路线可复用 RenderBackend 的 timestamp query 接口实现 Tracy GPU timeline；SDL GPU 路线须先实现宿主 timestamp 能力，当前显示不可用。实现位置见 [RenderBackend](../glsm/src/main/java/com/gtnewhorizons/angelica/glsm/backend/RenderBackend.java#L931) 与 [SDLGPURenderBackend](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/SDLGPURenderBackend.java#L4378)。

**各模块的实际支持范围**

平台和 SDK 对应上游[模块表](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/README.md#L40-L52)；以下 facade 支持逐项对应 adapter 实现。

| 模块 | 独立模块支持 | facade 映射 |
| --- | --- | --- |
| ITT | Windows/Linux/macOS；task/frame/domain、marker、typed counter、pause/resume/detach。 | zone、mark、frameMark（endFrame 后 beginFrame）、线程名；plot 方法为空。[provider](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/itt/src/main/java/net/morphismmc/jgdt/itt/IttProfilerBackend.java#L11-L55)；[typed counter](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/itt/native/src/jgdt_itt.c#L17-L87) |
| NVTX | Windows/Linux；thread-local range、跨线程 range ID、domain、注册字符串、category 和线程名。 | zone、mark、线程名；frameMark/plot 方法为空。[provider](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/nvtx/src/main/java/net/morphismmc/jgdt/nvtx/NvtxProfilerBackend.java#L16-L50)；[ranges](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/nvtx/src/main/java/net/morphismmc/jgdt/nvtx/Nvtx.java#L34-L86) |
| JFR | 纯 Java；Java 11+ MR 提供 Zone/Mark/Frame/PlotDouble/PlotLong，基础 Java 8 selector 返回 NoOp；外部 JFR 机制启动 recording。 | zone、mark、frameMark、long/double plot；线程名方法为空。[event 实现](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/jfr/src/main/java11/net/morphismmc/jgdt/jfr/ActiveJfr.java#L20-L110)；[provider](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/jfr/src/main/java/net/morphismmc/jgdt/jfr/JfrProfilerBackend.java#L19-L57) |
| PIX | Windows；CPU event/marker、float counter、timing/GPU capture、目标 HWND；runtime/capturer 动态加载。 | provider 使用 attach；zone、mark、plot，long/double 转 float；frameMark/线程名方法为空。[provider](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/pix/src/main/java/net/morphismmc/jgdt/pix/PixProfilerBackend.java#L11-L56)；[native](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/pix/native/src/jgdt_pix.c#L332-L517) |
| signpost | macOS；os_log、interval ID、event/frame/numeric plot，供 Instruments 使用。 | zone、mark、frameMark、plot；颜色参数未使用，线程名方法为空。[provider](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/signpost/src/main/java/net/morphismmc/jgdt/signpost/SignpostProfilerBackend.java#L11-L57)；[native](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/signpost/native/src/jgdt_signpost.c#L208-L319) |
| Aftermath | Windows/Linux；DX/Vulkan crash dump、shader debug blob、marker ring、JSON 解码；DX12 helper 限 Windows；需外部专有 runtime。 | 独立 API；watched APIs 为 DX/Vulkan。[flags](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/aftermath/src/main/java/net/morphismmc/jgdt/aftermath/AftermathFlags.java#L10-L12)；[API](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/aftermath/src/main/java/net/morphismmc/jgdt/aftermath/Aftermath.java#L102-L148)；[外部 runtime](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/aftermath/README.md#L71-L74) |

Aftermath 的 GPU crash 回调在 C 层处理；`recordMarker()` 记录 native ring 标签并返回 ID，宿主还需将 ID 交给 `vkCmdSetCheckpointNV` 或 DX12 `setEventMarkerId`。enable crash dump 必须在相关 device 创建前执行。[C 回调](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/aftermath/native/src/jgdt_aftermath.c#L881-L928)；[marker 语义](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/aftermath/src/main/java/net/morphismmc/jgdt/aftermath/Aftermath.java#L135-L148)；[初始化示例](https://github.com/MorphismMC/jgdt/blob/7dc1ae6299bad003e394f0be0a9518ab5052fdeb/modules/aftermath/README.md#L39-L52)。
