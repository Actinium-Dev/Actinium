# 基于 JGDT 的渲染调试重构方案

本文归档原重构与验证记录，正文中的 JitPack、自动掉帧、GL DEBUG 和独立诊断开关属于当时实现。当前依赖使用 MorphismMC Maven 发布版本；工具取舍与渲染现场抓取见 [调试工具精简计划](debugger-tool-consolidation-plan.md)，操作入口见 [渲染选项](options.md#性能分析与手动抓帧)。

创建日期：2026-12-05。更新日期：2026-12-07。Actinium 基线：`main / 7ac216200`。JGDT 上游基线：`7dc1ae6299bad003e394f0be0a9518ab5052fdeb`。JitPack fork：`521d0c3971ab2913daca478ffd0ef9e4c51ed58b`。状态：方案内代码已完成，自动化验证通过，待集中实机验收。

## 实现进度

已实现独立 debugger 子项目、普通与 DEBUG 双产物及 dev 任务、DEBUG 页自动开放和默认关闭门控。
GLSMDebug 诊断与 flight 文件实现已迁入 debugger；异步呈现关联原始帧和提交会话，
关闭记录后仍等待旧呈现请求完成，GPU checkpoint 在所属上下文有效时清理。
中文与俄文资源按 UTF-8 无 BOM 保存，三语选项键已补齐。已迁移的 debugger 日志持续记录。
纹理单元与末地传送门诊断已改为 DEBUG 页的实时开关，需要同时开启 GL DEBUG；
生产诊断使用 GUI 有效值，Mixin 和 Gibbed 重复事件逐次输出。三项旧 JVM 参数覆盖已移除。
GL 标记和驱动回调统一读取已保存的 LWJGL 调试上下文开关，需要重启生效。
CaptureGate 的 JVM 参数、环境变量和 Linux maps 启发式探测已移除；普通产物的启动配置始终关闭。
SDL 标记初始化使用 LWJGL 调试与 GL DEBUG 的有效值。
SDL 的 FFPTrace 已移除 512 种状态上限和重复状态去重；管线、顶点格式、资源绑定、
帧外调用与设备能力警告逐次输出。模型准备信息通过 GLSMDebug 开关控制，每次准备均记录。
SDL 驱动消息先逐条输出，再保存到有界回调历史；历史容量只控制回查数据。

Iris 的 GL 状态诊断已通过 glsm 的 `RenderStateDiagnostics` 接口迁入 debugger，
覆盖错误检查、sampler、材质、实体、阴影、管线选择和 fullscreen 状态日志。
shader 提取主 framebuffer、顶点属性名称、历史纹理和 DH 状态；DEBUG 入口注入查询实现与实时开关。
状态查询显式使用 GLSM，临时切换纹理单元后通过 finally 恢复。重复错误、阴影与材质事件持续输出，
计数键保留各字段及 sampler 名称列表的边界。9 项行为测试覆盖关闭门控、重复事件、
输入数组修改、错误消费与阶段关联、异常恢复、uniform 缺失和历史纹理读写方向。
实测需开启 GL DEBUG，检查连续帧的阴影和实体日志、地形与合成状态，以及关闭后日志停止。
framebuffer 像素探针已通过 `RenderPixelDiagnostics` 迁入 debugger，shader 只复制纹理编号、
尺寸和 DH 状态。每次同步采样使用独立 `PixelReadSession`，查询纹理信息后缓存到本次会话，
结束时删除临时 framebuffer，恢复读写 framebuffer、read buffer、纹理绑定与全部 pixel-pack 参数。
临时 framebuffer 关闭 draw outputs，颜色和深度采样分别使用对应附件及读取格式；
附件不完整时持续记录警告并输出 unavailable。读取异常逐次记录，清理异常保留到原始异常，
并继续尝试其余恢复步骤。当前 framebuffer 的采样点包含 viewport 偏移，默认 framebuffer
保留原 read buffer；纹理 14 在恰好 15 个 target 时正常采样。
17 项像素行为测试覆盖门控、嵌套阶段、连续采样、计时回绕、元数据快照和缓存、读写绑定分离、
颜色与深度交替、状态恢复及失败路径。真实 OpenGL 集成测试验证已知颜色和深度值、
临时资源释放、多 draw buffer、GLSM 与驱动状态，以及 framebuffer 输出诊断。
白屏和输出探针按每个标签一秒一次采样，每次执行都记录结果；其余探针保留各自的显式阶段条件。
实测需覆盖光影重载、窗口缩放、云层诊断、DH 深度和退出世界后的再次进入。

2026-12-06 已运行串行 `check build --no-daemon --no-parallel --max-workers=1`。
根项目测试、普通版专属类型引用检查、Java 21/25 变体入口验证及两种 Jar 的
Forge/LaunchClassLoader 加载验证通过。GPU 查询池的 12 项逻辑测试通过，覆盖未就绪结果、原始帧与视图、
上下文销毁和线程转移、采样开关、容量耗尽及计数器回绕。CPU 采样的 16 项逻辑测试通过，
当时覆盖嵌套、关闭后结束、跨线程和乱序结束、采样统计、退役线程、独立快照、排队时间、多个指标所有者、
子区间帧号继承与详情隔离，以及外部时间戳录入和非法时间区间。JGDT 接入后已替换通用累计统计相关测试。
新增任务测试覆盖跨线程编号关联、嵌套任务恢复和关闭后保留终态。
GL 诊断的 16 项测试覆盖配置门控、绘制早退与异常结束、采样、fence 来源、辅助汇总和独立基线。
PBR 与 shader 诊断的 7 项测试覆盖重复日志、多线程计数、字段分组、材质与阶段数据、
日志级别和原始异常保留，以及关闭后跳过游戏对象读取。
Iris 阶段的 10 项行为测试覆盖递归恢复、开关切换、错误结束顺序、任务队列边界、异常清理、
原始帧号与线程归属、实体和地形的各项统计，以及连续 200 个日志窗口。
SDL 四种池化上传任务的帧号保留及复用测试通过。
任务编号与上传关联完成后的构建耗时 4 分 51 秒，普通版为 19,839,326 字节，DEBUG 版为 20,065,212 字节，
差值 225,886 字节；尚未包含 JGDT。变体验证同时覆盖新细分诊断的默认关闭、
普通版能力门控和 GL 总开关依赖。实测需检查应用设置后的即时日志变化，以及重启后的选择恢复。
实机验证需检查 OpenGL 的 GPU 单独开启、F3 开关、光影重载与退出世界，及 SDL GPU 的不可用状态。
SDL 日志验证需在 DEBUG 页手动开启诊断，检查相同绘制状态持续记录、超过 512 种状态后继续输出，
关闭诊断后详细追踪停止；资源绑定或帧外调用警告应在相同问题再次发生时继续输出。
GL 计时实测需在 DEBUG 页开启 CPU 性能诊断，检查 FFP、流式绘制与 fence 统计持续输出，
异步遮挡搜索包含工作线程、提交帧号和排队耗时；关闭再开启后辅助统计从新窗口开始。
PBR 与回归诊断实测需检查资源重载、动画材质、受伤实体、手持物品和地形材质 ID；
诊断开启后重复事件持续记录，关闭后对应日志停止。

GPU timestamp 已改为 debugger 中的统一查询池，主帧、帧输出、光影合成、阴影和地形通过
`GpuTimings` 提交区间。仅在起止查询均就绪后读取结果，保留原始帧、视图、阶段、地形通道名称、
线程和上下文代次。查询池耗尽记录 OVERFLOW，上下文销毁记录 CANCELLED；已结束区间允许
上下文转移后继续读取。GPU 开关独立于 CPU 计时和 F3，SDL GPU 显式显示 timestamp 不可用。
主循环使用 finally 完成帧记录和查询轮询，相关 GPU 区间也在异常路径完成配对。

统一 CPU 采样使用 JGDT scope，每线程保留游戏关联所需的嵌套状态，
区间保存原始帧号，关闭采样后仍结束已开启区间。主帧、tick、世界、阴影、合成、
帧输出、呈现、限帧等待及区块构建、排序、上传已接入。区块执行区间携带排队耗时；
入队时未采集的排队耗时显式标为缺失。上传累计顶点与索引字节、同区域批次内去重后的 section 数。
队列长度与忙碌 worker 按 builder 分别保存并汇总，销毁时移除。日志持续输出有数据的窗口，
工作量快照供多个消费者独立读取。通用区间统计与线程输出由 JGDT 后端负责。

区块任务通过 `TaskTrace` 保存独立编号、提交帧号与时间，执行区间及嵌套子区间保留该编号。
构建结果携带提交身份进入主线程队列，记录取消、执行失败、过期、被新结果替换、section 已销毁、
世界退出和异常中止等结果。关闭诊断后已有任务继续记录终态，新提交停止分配编号；再次开启后
编号继续递增。排队时未开启诊断的任务保留缺失标记。
上传起止事件关联共享批次 CPU token，每个构建或排序结果分别记录顶点和索引字节数，
空网格清除记录零字节。staging batch 完成后记录上传提交成功，批次异常时记录失败与未知字节数；
GPU 完成时间由 GPU 计时或 fence 证据提供。所有任务转换事件逐条输出，不限制日志条数。
7 项执行器行为测试覆盖跨线程交接、取消、异常、消费结果失败和开关切换；6 项真实 OpenGL
测试覆盖共享批次、排序索引、失败批次、零字节清除、结果筛选、世界退出与收集结果时的异常清理。
实测需开启 CPU 性能诊断，移动视角触发区块构建与透明排序，检查相同任务编号的执行和上传记录，
并覆盖诊断开关切换、资源重载与退出世界。

Tracy 空实现及其调用已替换为统一 CPU 采样，覆盖云网格、TESR、实体重放、纹理回收及 SDL
管线创建、状态提交、上传和等待。高频状态提交、uniform 与实体重放每 256 次采样一次；
云构建、云排序和 SDL 上传在入队时保存帧号与可选时间戳，执行区间保存排队耗时，
嵌套子区间继承任务帧号。TESR 重建的对象说明保存在区间 detail，采样点名称保持固定。
SDL 帧窗口指标按 FrameState 保存，传输统计按 TransferThread 保存，销毁时移除对应值。
传输线程的计数使用原子操作，统计发布与退出清理互斥，纹理上传失败和等待中断持续记录日志。
SDL 设备并行帧数保存单份，关闭采样时清除呈现间隔基线。异步云任务失败时记录原始提交帧号和异常。

GLSMPerfDebug 的采样与汇总实现已迁入 debugger，FFP、流式绘制、客户端数组上传与 fence
计时使用统一 CPU collector。外部起止时间单独标为 measured，保留执行线程与父区间帧号；
细粒度阶段继续采样，阴影与 fence 阶段逐次采集。绘制来源由调用方显式提供，
来源计数和 fence 回收量按线程保存并汇总，统计使用独立基线；日志持续输出有数据的窗口。
遮挡搜索在执行线程记录区间，保留提交帧和排队耗时。绘制早退和异常路径均结束已开启区间。

PBR 与 shader 回归诊断的计数和日志格式化已移入 debugger。shader 保留游戏对象、
材质映射和阶段读取，通过 glsm 接口传递数值快照。两组诊断由 DEBUG 初始化安装，
使用实时 GUI 开关；关闭时跳过游戏对象读取。重复事件逐次输出，资源失败保留原始异常。
shader 计数按独立字段组合分组，避免阶段名与对象名中的分隔符导致不同状态共享计数。

IrisGlDebug 的旧性能窗口统计已迁入 debugger。世界 pass 使用每线程嵌套状态，
RenderGlobal 的连续区间保留真实起止时间；实体和地形的累计时间单独汇总，
携带线程、阶段、pass、帧范围、样本数、总量与最大值。主循环细分阶段由 debugger
保存，在主帧 finally 内清理异常中断的记录。任务队列首次检查后保留开始时间，
在 tick 之前结束；渲染准备在可选世界渲染分支之前结束。原有主帧、tick、世界渲染、
帧输出和呈现区间继续复用，中心深度采样与世界最终合成补充独立区间。
实测需覆盖 CPU 开关切换、空队列与多任务队列、暂停、跳过世界渲染、光影重载、
递归视图和大量实体/地形绘制，核对阶段及工作量持续输出。

自动基准测试已从公共产物移至 DEBUG 产物。debugger 中的 `BenchmarkSession` 负责预热、
截图完成后的采样起点、帧间隔和 CSV 导出，根项目 `src/debug` 负责世界、截图和场景操作。
采样包含达到期限的最后一帧，完成后帧数与耗时固定；采样期间世界退出会报告错误，
重复导出生成独立文件。8 项会话测试和 4 项世界选择及退出判断测试通过。
实测需检查自动进入、预热截图、有限采样、CSV 和正常退出流程。

世界渲染清单的地形并集、实体与方块实体去重统计及异步 TSV 写入已移入 debugger。
根项目保留 Minecraft 身份读取、主视图筛选和区块构建/绘制回调，经 glsm 接口传递字符串、
位置及位图。位图复制保存，已提交快照与后续采集分离；退出等待待写快照并刷新最终变化。
清单定向测试覆盖重建去重、旧方块保留、输入位图修改、主视图候选独立统计、
UTF-8 元数据、异步期间继续采集、地形单独变化、退出等待，以及文件与执行器错误。
全量构建中的 10 项清单测试通过，包括通过注册工厂创建的独立渲染器历史。
实测需开启世界渲染清单，检查实体/方块替换、地形重载、阴影和传送门筛选及退出后的最终 TSV。

`JgdtRenderProfilerImpl` 已替换 `LocalRenderProfilerImpl`，zone、frame mark、线程命名、plot 和工具分发委托 JGDT。
Tracy、ITT、JFR、NVTX 与 Signpost 分别由 GUI 手动选择；JVM 指标采集独立开启。
Actinium 保留帧、任务、排队、上传与工作量证据。
本地 CPU 区间时间戳与 `CpuTiming` 仅在 CPU 日志或 low 帧监测开启时采集；
仅使用 JGDT 输出时保留 scope、frame mark 和 plot。每个区间在开始时固定本地采集选择，
开关切换后按该选择结束。回归测试覆盖嵌套、槽位复用、开关切换及后端关闭异常。
2026-12-07 串行 `check build --no-daemon --no-parallel --max-workers=1` 通过，
耗时 4 分 38 秒，日志为 `build/jgdt-local-timing-final.log`。

low 帧监测已实现异常前后窗口、GAMEPLAY 状态筛选、1% low 与 0.1% low、冷却与合并，
异步导出 ZIP、JSON、HTML、JFR 与完整日志快照。报告只包含英文数据、状态、必要标题与错误。
日志无条数或重复消息限制，历史和待写报告使用显式预算。JFR 通过单写入线程启停、导出和关闭。
RenderDoc 使用 JGDT 在设备创建前初始化，帧边界触发单次抓帧；native 路径和 Vulkan layer 重启生效。
诊断功能统一在视频设置的 DEBUG 页启用；控制设置只绑定 RenderDoc 单帧抓取与 JFR 快照导出按键。
热键默认未绑定，三语名称及状态提示完整。
热键只在玩家控制世界时响应，按键重复事件在同一 tick 合并，菜单中的事件消费后丢弃。
Tracy GPU 复用 OpenGL 查询池的同一组起止 timestamp，按真实 context 代次维护上下文和独立 query ID。

2026-12-07 的串行 `check build` 通过。最终 Jar 验证覆盖 Java 21 的 Tracy JNI、Java 25 的 Tracy FFM，
以及 LaunchClassLoader 中的 JFR 事件写入和读取。JGDT 与 JFR 包通过 transformer exclusion 保留
Multi-Release 加载，`jdk.jfr` 使用父加载器。实机需验证外部工具连接、掉帧报告、光影重载与退出清理。
真实 OpenGL 测试通过，覆盖驱动 timestamp、查询就绪、关闭采集后读取结果、原始帧号和 GL 错误检查；
区块上传关联的 OpenGL 集成测试同时通过。实机需补充热键重新绑定及重启恢复、菜单与世界切换、
RenderDoc 输出 RDC 和 JFR 快照导出。

包含热键和全部九个 JGDT 模块的 `check build --no-daemon --no-parallel --max-workers=1`
于 2026-12-07 通过。构建时版本标识为 `beta-0.1.1-50bf0bc5f`，
完整打包随后提交为 `94f51bab9`。普通 Jar 为 19,840,400 字节，DEBUG Jar 为 21,879,605 字节，
增量 2,039,205 字节（约 1.94 MiB）。
体积明细由 `build/reports/debugger/distribution-sizes.json` 生成；
DEBUG 内 JGDT Java 条目压缩后为 192,593 字节，native 条目为 1,459,660 字节。
28 个原生库及各自 SHA-256 资源均保留；九个模块的代表类型在 Java 21/25 验证进程中
从最终 DEBUG Jar 加载，验证 classpath 只提供最终产物和宿主依赖。

配置验收补充通过：`DebugVariantProbe` 在普通/DEBUG 两种最终 Jar、Java 21/25 上逐项选择
JGDT 输出、low 帧监测及 JFR 录制，验证 CPU 采集门控；通过实际配置保存和重新加载，
验证工具选择、RenderDoc/Vulkan 选项和库路径保留。首次配置全部关闭，
普通版保留用户选择且采集保持关闭。补充验证后的完整 `check` 通过。

2026-12-07 实机日志记录了打开视频设置时的 `OptionIdentifier` 类型冲突。
`DebugOptionPage.create()` 中 low 帧监测、RenderDoc 的组 ID 分别与各自布尔开关重复，
组注册为 `void` 后，开关注册为 `boolean` 时抛出异常。两个组已使用独立的 `_group` ID。
`DebugVariantProbe` 通过最终 Jar 构造完整页面并重复打开，检查组与选项 ID 唯一性；
该检查在修复前复现了日志中的异常，修复后通过。页面检查使用 Java 25 的 Minecraft 开发类，
产物与配置检查仍覆盖 Java 21/25。串行 `check build --no-daemon --no-parallel --max-workers=1`
通过，日志为 `build/debug-page-fix.log`；视频设置与 DEBUG 页等待实机复测。

2026-12-07 的 DEBUG 页截图显示相对阈值名称为翻译键。三语资源中的字面 `%`
触发 `TextComponentTranslation` 格式解析异常，现已统一转义为 `%%`。
`DebugOptionTranslationTest` 使用实际语言资源和 Minecraft 文本组件解析器，
覆盖中文、英文、俄文的名称渲染与百分号格式化；修复前均复现解析异常。
修复后三项回归通过，串行 `check build` 通过，耗时 4 分 49 秒，
日志为 `build/debug-translation-fix.log`，产物版本为 `beta-0.1.1-a2be94049`。

2026-12-07 16:00 的实机日志记录了开启崩溃记录时的启动异常。Java 8 降级将
`ProcessHandle.current().pid()` 改写为依赖 `WMIC.exe` 的实现，该系统缺少此程序。
文件头与录制生命周期统一通过 `ProcessIdentity` 取得进程号；该类独立编译为 Java 21，
在 DEBUG 降级完成后加入最终产物，并跳过 LaunchClassLoader 的 transformer。
最终 Jar 检查新增录制启动、一帧写入、正常关闭和解码，核对文件头及开始、结束事件的进程号。
修复前，该检查在本机复现了相同的 `WMIC.exe` 缺失异常。
修复后的最终 Jar 在 Java 21/25 下均通过录制启动、关闭及解码检查。
串行 `check build` 通过，耗时 5 分 10 秒，日志为 `build/flight-pid-fix.log`；
产物版本为 `beta-0.1.1-6d4fcdc0b`，实例内开启崩溃记录待实机复测。

交付代码提交为 `677fdc622`。本次完整构建在该提交前执行，产物版本标识仍为
`beta-0.1.1-e633c7a56`，已包含本地 CPU 计时优化与视频设置页面修复。
普通 Jar 为 19,840,403 字节，DEBUG Jar 为 21,879,938 字节，增量为 2,039,535 字节。
普通/DEBUG 变体、Forge/LaunchClassLoader、Java 21 JNI、Java 25 FFM 和 JFR 读写验证通过。

代码与自动化验证完成后，集中实机验收以下场景：

- DEBUG 页启用 RenderDoc 后重启，在世界内使用热键生成 RDC，并由 RenderDoc 打开；检查阶段与资源名称。
- JFR 快照导出、Tracy CPU/GPU 时间线，以及实际掉帧时的 ZIP、HTML、JSON 和关联日志。
- 普通/DEBUG 切换、全部诊断关闭时的性能对比、光影及世界重载、SDL 呈现和退出清理。

## 目标与验收

范围为 Actinium 的渲染诊断：CPU 性能区间、GPU 计时、图形抓帧、状态和像素探针、崩溃前渲染事件，以及异常帧和 low 帧下降时的自动取证。通过 JGDT 向现成分析工具输出数据，项目负责 Minecraft 阶段语义、采样策略、配置、资源生命周期与证据关联。

诊断实现集中到独立 Gradle 子项目 `debugger`。构建生成普通游玩 Jar 和包含完整游玩功能的 DEBUG Jar，二者使用同一 mod id，安装时选择其中一个。DEBUG Jar 自动开放视频设置中的 DEBUG 页；CPU/GPU profiling、自动卡顿监测、抓帧、探针和崩溃记录均由用户手动启用。产物身份只决定功能是否可用，首次启动的诊断开关全部关闭，后续启动只应用用户显式保存的选择。

普通 Jar 不包含 debugger 实现、JGDT、诊断 native、诊断专用 Mixin/provider 与报告资源；保留调用点所需的小接口和关闭状态门控。即使读取到 DEBUG Jar 保存的诊断配置，普通 Jar 的诊断有效值也始终关闭，视频设置不注册 DEBUG 页。

验收场景：两种 Jar 均能独立加载完整模组；普通版加载带有已启用诊断项的旧配置后仍保持诊断关闭；DEBUG 版首次启动自动显示 DEBUG 页且无采样、native 装载和录制任务。开启 CPU 分析后能按帧查看世界、区块构建、上传、阴影、合成与呈现；开启卡顿监测后能导出异常前后的数据和原因分析；开启单帧抓取后生成带阶段和对象名称的 RenderDoc 捕获；GPU 计时按实际后端能力显示；崩溃记录可独立启用并在强制终止子进程后解码。

## 当前实现与重构原因

- IrisGlDebug 的性能统计、GL 状态诊断与 framebuffer 像素探针已移入 debugger。
- MinecraftGlDebugMixin 只保留注入调用，时间戳和阶段状态已移至 debugger，根项目负责 Minecraft 装配。
- GLSMPerfDebug 已委托 debugger 的统一 CPU collector，高频阶段每 256 次采样，辅助统计按线程保存后合并。
- GLSMDebug 通过 `GlDiagnostics` 委托 DEBUG 实现；根项目注入布尔配置与世界状态，反射读取已移除。
- GL 标记由 DEBUG 页的 LWJGL 调试上下文开关控制；JGDT 接入后，在用户开启对应工具功能的前提下，根据实际初始化结果提供工具能力状态。
- 原 TimerQueryManager 已由 debugger 的统一 GPU query 池替代；起止 query 均就绪后读取结果，并保留原始 frameId 与阶段。
- SDLGPURenderBackend 的 queryCounter 仅输出不支持日志，queryResult 对结果返回 0。必须将 GPU timestamp 能力显式报告为不可用。
- debug/flight 的映射文件记录、命令事件和 checkpoint 实现已迁至 debugger，保留强制终止子进程后的解码测试。

## JGDT 模块选择

首批接入 `jgdt-profiler`、`jgdt-tracy`、`jgdt-itt`、`jgdt-jfr` 与 `jgdt-renderdoc`。Tracy 负责交互时间线与高频详细区间；ITT 负责 VTune task/frame 和独立 typed counter；JFR 负责与 JVM GC、JIT、分配记录共同分析；RenderDoc 负责图形捕获。NVTX 和 macOS signpost 按目标工具启用。PIX 和 Aftermath 在原生设备、命令缓冲与外部 runtime 接入条件明确后单独设计。

全部模块使用官方 Maven 仓库 `https://repo.morphismmc.net/releases`。
八个模块使用 `net.morphismmc.jgdt:jgdt-<module>:0.1.0`。
Tracy 主 Jar 和六个平台 native 使用 `0.15.0-0.1.0`，
构建方式和连接生命周期要求见 [Tracy 连接修复](compat/tracy.md)。
`debugger/build.gradle` 固定全部 9 个 Java 模块与 6 个 Tracy native classifiers；`debugger/jgdt-checksums.sha256` 保存 15 个产物的 SHA-256，构建通过 `verifyJgdtDependencies` 校验。
DEBUG Jar 内置 profiler、tracy、itt、jfr、renderdoc、nvtx、signpost、pix、aftermath 及各模块发布的 native，
使用者无需另装 JGDT。PIX 与 Aftermath 随包分发，功能接入仍按设备接口和外部 runtime 条件单独设计。

2026-12-07 官方仓库发布九个模块及 Tracy 六平台 native，Tracy 包含连接编号接口。
构建直接解析上述固定版本，并核对完整产物集合与 SHA-256。

## 模块与接口

`debugger/` 子项目负责诊断配置应用、Minecraft 事件关联、GPU query 生命周期、探针执行、崩溃记录与解码、异常帧触发和诊断包导出。通用 CPU 区间、标记、帧标记、线程命名与多后端分发必须复用 JGDT；RenderDoc 控制必须调用 JGDT 现有接口。业务计数与 low 帧检测只保存明确消费方需要的数据，禁止建立另一套完整 profiler。该子项目依赖 glsm 的公开接口，禁止引用根项目实现、Minecraft GUI 或根项目配置对象。JGDT Java/native 依赖仅由 debugger 的独立配置声明和导出。

在 glsm 定义 RenderProfiler、GpuProfiler、FrameCapture、CrashRecorder 等调用所需接口，以及有限的数据类型和关闭状态门面。JgdtRenderProfilerImpl 等实现放在 debugger。glsm、celeritas-common、shader 只通过底层接口提交事件，禁止引用 debugger 实现或 JGDT 句柄。保留 `celeritas-common -> glsm -> GTNHLib` 依赖方向；debugger 通过宿主提供的接口取得 shader 语义和资源访问能力，避免反向引用和模块循环。

根项目 `src/debug/` 保存 DEBUG 专属装配入口、视频设置页、Minecraft 生命周期适配和诊断专用 Mixin。构建为两种变体分别生成同签名入口：普通入口返回不可用并执行空操作，DEBUG 入口直接调用专属装配实现。每种产物只包含自己的入口，禁止通过反射查找 debugger 类，禁止让公共 main 类的字段、方法签名或静态初始化引用可缺席的实现。根项目负责注入配置、世界状态和 shader 访问桥；debugger 负责诊断业务。

```mermaid
flowchart TD
    Root["根项目公共代码"] --> API["glsm：诊断接口与关闭门控"]
    Shader["shader：阶段语义与资源访问接口"] --> API
    Terrain["celeritas-common：构建与上传"] --> API
    DebugRoot["根项目 src/debug：装配与 DEBUG 页"] --> Root
    DebugRoot --> Impl["debugger：诊断实现与导出"]
    Impl --> API
    Impl --> JGDT["JGDT：Tracy / ITT / JFR / RenderDoc"]
    DebugRoot -. "运行时注册实现" .-> API
```

图中实线表示编译依赖，虚线表示运行时注册。接口回调进入已注册实现，glsm 的编译依赖中始终没有 debugger。未注册时直接返回关闭状态，禁止创建事件、线程、文件或 GPU query。

CPU 调用点通过 beginCpu(ProfilePoint) 与 endCpu(token) 成对结束，关闭模式返回 0。JGDT 接入时必须以实际 `ProfileScope` 管理后端区间，复用其开始时的后端快照与结束语义；宿主 token 只负责查找 scope 并关联帧号、任务编号，禁止重复维护后端 token 集合或通用调用树。区间必须在同一线程结束，finally 保证异常路径结束。仅在 low 帧检测或具体工作量统计确实需要时保留本地时间戳。

mark(ProfilePoint) 委托 JGDT 输出离散事件；add(Counter,long) 累计业务次数或字节；set(Gauge,long) 表达队列长度和资源占用。计数与瞬时值分别命名，通过 JGDT 的 plot 或对应后端指标接口输出。日志、HUD 与 low 帧检测按实际需求读取业务指标，禁止为未来消费方维护通用区间统计，禁止一个读取方清零其他读取方的计数。

debugger 中的 OpenGlGpuProfilerImpl 拥有 context 对应的 query 池与未完成区间，复用现有 RenderBackend 的 queryCounter、可用性检查和 64 位结果读取接口。FrameCaptureImpl 管理抓帧请求和结果，根项目提供窗口及生命周期事件。shader 保留光影阶段语义和 framebuffer、sampler 等资源访问接口，debugger 的探针实现通过这些接口采集数据。像素读取由显式诊断请求触发并限制采样量；finally 恢复 framebuffer、program、viewport、纹理单元与绑定、读写 buffer、像素打包状态，并保持 GLSM 缓存与驱动一致。当前 debug/flight 的通用文件格式、记录和解码迁至 debugger，glsm 保留 GPU 命令事件入口，shader 提供语义标签。

指标输出依据实际能力分发：Tracy/JFR 使用可用的 plot；ITT 显式使用缓存的 typed counter，内置 ITT provider 的 plot 是空方法；NVTX 仅显示其支持的区间和标记。JFR 的事件输出与录制分别管理，GUI 的开始、停止和导出通过隔离的 `jdk.jfr.Recording` 实现完成，并纳入版本化类加载验证。

GpuCommandRecorder 继续作为 GLSM 的命令事件入口，安装稳定的委托实现，内部在安全帧边界切换 session，替换目前仅在启动时传入 recorder 或 null 的方式。关闭旧 session 前等待持有它的异步呈现请求完成；关闭后重新启用必须创建新 session。崩溃记录保留负序号写入、完整 payload、release fence 后提交正序号及 cleanClose 标志，GPU 命令、checkpoint 和生命周期事件独立于性能抽样率。

禁止为每个 draw 创建通用事件对象，禁止将 framebuffer/program 快照扩展为完整图形资源录制。

## 线程与帧

复用 MixinMinecraft 的 runGameLoop、updateDisplay 与关闭入口，由一个编号源分配主循环 frameId。SDL 命令缓冲提交另带 submissionId；主循环之外的加载界面呈现标记独立编号与 loading 类型，禁止进入 updateDisplay 就额外分配主循环编号。GlFlightRecordingSession 改为接收编号，移除自己的 nextFrame。区分显示帧、实际世界绘制、GUI 背景复用、呈现调用和限帧等待。Tracy 主 frame mark 每个显示帧调用一次；阴影与 portal 递归作为嵌套视图区间，禁止重复创建主帧。

SDL Presenter.PendingTask 必须携带提交时的 frameId、submissionId 和诊断上下文，在执行线程进入和退出时绑定、恢复线程状态。分别记录排队等待、实际 present、完成与跳过；updateDisplay 返回只记录调用完成。关闭 VSync 时请求槽位不足而跳过呈现也产生有明确编号的结果。

区块任务分别记录排队时间、工作线程执行和主线程上传，通过任务编号关联。CPU zone 必须在同一线程开闭，禁止将入队线程的 scope 在工作线程结束。线程命名在工作线程启动时执行。

固定 ProfilePoint/Counter/Gauge 在初始化时注册。高频 FFP、uniform、client-array 和流式绘制使用采样及可复用的线程内存储；禁止在调用点构造字符串、lambda 或对象。JGDT 的对象式 scope 只用于主帧、pass 和任务等粗粒度区间；高频详细模式优先采用上游经核实可用的 Tracy raw API。禁止声称所有后端的 scope 都不分配对象。区块坐标、program、framebuffer、pack 名称作为受控元数据，禁止组成无限增长的 zone 名。

## 初始化与清理

早期入口先读取构建变体能力，只有 DEBUG 变体才读取并应用用户保存的诊断选择。注册 DEBUG 页和关闭状态接口时禁止初始化 JGDT provider、探测 native、启动 JFR 或创建记录文件。抓帧准备放在 MixinEarly.injectData 中 SdlGpuBootstrap.initialize 之前，只有用户已启用相应功能时，才完成工具初始化或崩溃记录文件创建。SdlGpuBootstrap.initialize 的注册流程会进入 isDeviceReady 并在窗口主线程创建真实设备，因此该入口须先于它运行，并验证其他宿主的最早设备创建入口。OpenGL 上在首次上下文创建前完成 RenderDoc 选择；Vulkan 上必须在宿主创建 instance/device 前启用所需 layer。用户启用抓帧后，优先沿用外部工具已注入的实例。

DEBUG 装配入口在 Actinium.onConstruct 完成 GUI 和世界状态的注入。在 OpenGlHelper 初始化后记录 GL context 生命周期，按已启用的诊断项建立 query 所属关系和标签输出。运行时采样开关在渲染线程安全时点应用，已打开区间按开始时的输出集合结束。首次引用 Profiler 前由 DEBUG bootstrap 将 JGDT 内部的 `jgdt.profiler.backends` 配置为 `none`，关闭隐式 ServiceLoader 探测，再按 GUI 设置显式构造、检查和 registerBackend。该配置由程序设置，不添加 JVM 启动参数。GUI 可通过 registerBackend/unregisterBackend 启停选定输出，禁止用 CSV + reloadAutoBackends 选择后端，否则筛选前会构造全部 provider，且清除手动注册项。native 路径与主动注入设置需要重启；已初始化的 native 类状态按进程保留。禁止直接在后台线程创建、读取或释放 GL 对象。

正常退出先停止新采样和抓帧，结束区间并停止 JVM 监测任务，释放 GPU query 和上下文资源，再关闭文件及应用持有的 domain、counter、录制等资源。Profiler SPI 提供注册与注销，native 库由进程持有，不能将 unregister 视作卸载。shader 重载只释放与 pipeline 相关的数据；图形设备重建时重新查询能力。

## GPU 计时与抓帧

OpenGL 的 begin/end 使用 timestamp query，帧末只轮询 GL_QUERY_RESULT_AVAILABLE，结果尚未就绪则留至后续帧。query 按 context 分配、回收和销毁，pending 数据有明确预算及计数。禁止以等待三帧代替完成检查，禁止为 profiling 调用 glFinish。

每个结果携带 frameId、viewId、stageId 与 context 代次。GPU query 原生名称与 Tracy 的 16 位 query ID 分开保存，结果 emitGpuTime 后才复用相应 ID。timestamp 单位与 CPU/GPU 时间校准按实际设备记录。同一份 query 时间戳输出到本地统计和 Tracy，禁止为两个输出重复发同一组 timestamp。TracyGpuContext 按真实图形 context 创建并跨帧、shader 重载和开关复用；上游 GPU context ID 有 255 个的进程内上限，禁止逐帧创建。

SDL GPU 当前显示 GPU timestamp 不可用，仍提供 CPU 区间和原生阶段标签。RenderDoc 的 Vulkan 捕获按 SDL 实际驱动与原生 device/window 句柄能力验证；无法取得时使用 RenderDoc 外部启动和触发的操作路径，并给出明确的能力原因。

单帧抓取在 GUI 入队，在完整帧开始时调用 RenderDoc 的下一帧触发入口，优先沿用工具自身的呈现帧界定。手动 begin/end 捕获仅用于已核实的设备和窗口句柄。保存路径、标题、触发结果、完成状态和最终捕获文件由 FrameCapture 负责。资源标记统一延用 GLDebug 的阶段组和对象命名；按工具能力补充注解。标记开关在帧开始时确定，pop 必须匹配实际执行的 push，禁止在结束时重新读取配置后漏掉 pop。

## 配置与运行行为

DEBUG 页的可见性由构建变体能力决定，禁止使用可持久化的 debug 总开关决定页面是否注册。普通版不注册该页，DEBUG 版自动注册且始终可访问。诊断项的有效值必须同时满足 DEBUG 产物、用户选择和运行能力；页面开放本身不启用任何诊断。

所有长期诊断设置写入 SodiumGameOptions.debug 并由游戏内 GUI 修改。CPU profiling、GPU profiling、自动卡顿监测、GL 状态探针、像素探针、崩溃记录分别启用；默认值全部关闭。明确保存的设置可在后续 DEBUG 启动中恢复。RenderDoc 主动装载、Vulkan layer 和 native 路径等启动设置标记 REQUIRES_GAME_RESTART。

配置读取、早期 bootstrap、运行期 bridge、GLSMDebug.isEnabled() 和诊断专用 Mixin 必须使用同一产物能力与有效配置规则。普通版读取旧配置时保留序列化数据，所有诊断调用返回关闭状态；禁止由遗留系统属性、环境变量或外部工具连接状态打开内置诊断。配置迁移必须逐项核对使用者：enableIris、enableCeleritas、ignoreFramebufferErrors 等渲染功能或兼容设置迁至适当的普通设置页与配置分组，保留旧配置读取迁移规则。autoEnterRecentWorld、基准测试、额外检查、日志和类导出等开发操作由 DEBUG 能力控制，避免普通版应用旧诊断行为。

运行时显示 requested、available、active 和 reason 的实际状态。用户选择不可用能力时输出带模块、OS、JDK、渲染后端和原因的日志。配置错误与资源初始化错误必须报告；关闭功能是显式状态，不用异常捕获伪装成功。禁止新增长期 JVM debug 参数。

诊断日志必须持续输出，禁止设置总条数、单类消息条数、单标签次数或去重停写上限。性能汇总必须输出当前统计窗口内全部已记录条目，禁止按固定 Top N 截断。诊断开关控制日志启停；采样周期与帧历史窗口只控制采集数据，禁止用它们截断已经产生的日志或导出的诊断日志。

诊断报告、JSON、日志与导出文件必须使用英文，只保留必要标题、字段、数值、状态与错误信息。候选原因使用简短分类并关联原始证据，禁止加入说明段落、操作提示与重复解释。用户提供的名称、路径和原始日志必须保留原文与 UTF-8 编码。

GPU PCF SSBO 统计单独控制 shader 变换与 pipeline 重建。普通 CPU profiling 开关只改变采样和输出；保留既有 PCF 统计能力并单独验收。

## 异常帧捕获与诊断包

用户手动开启自动卡顿监测后，debugger 保存有容量上限的帧时间、阶段耗时、任务队列、呈现结果和环境变化历史；根据用户选择启用 JFR 与 GPU 计时。单帧超时和持续 low 帧下降分别触发捕获，保留异常前窗口及异常后窗口，随后异步分析并生成诊断包。阈值、窗口、内存与磁盘预算、重复触发合并和冷却时间由 GUI 配置；预热、加载界面、暂停和后台状态分开记录，避免混入正常游玩统计。

报告必须记录 low 帧的计算方式、样本数和统计窗口。默认将窗口内最慢 1% 帧的平均耗时换算为 1% low FPS，0.1% low 使用同样规则；样本不足时显示数据不足。触发同时考虑绝对帧时间和相对稳定窗口的变化，分别标记孤立尖峰与持续下降。监测启动后才存在历史窗口，重启或重新启用时重建基线。

关联 CPU 阶段、区块构建与上传、GC、线程阻塞、JFR 样本、GPU 时间戳及实际呈现结果，给出候选原因、对应证据、时间范围和数据缺失项。例如上传阶段增长且上传字节同步增加时报告上传压力；存在同时间段的 GC 停顿事件时报告停顿贡献。阶段耗时与采样栈用于定位候选调用，报告必须区分测得的耗时与推断的原因。异步呈现使用 frameId/submissionId 关联，GPU 结果延迟到达时在预算内等待后续帧轮询，禁止为了补齐报告阻塞渲染线程。

诊断包由 debugger 导出为 ZIP，包含可离线打开的 report.html、summary.json、帧与阶段原始数据、environment.json 和本次诊断日志；开启 JFR 时附带 recording.jfr，其他未启用的数据源在清单中注明。环境记录包含模组版本、JDK、渲染后端、GPU、光影包、关键画质设置和诊断开关。压缩、分析和文件写入在后台完成，数据移交使用有界快照，队列溢出和采样丢失必须计数并写入报告。RenderDoc 抓帧和像素读取仍由各自的显式请求触发。

## 双产物构建与发布

Actinium 主模组一次构建输出以下两个可独立安装的完整 Jar；现有 moltenvk 辅助发布包继续按其独立用途分发。

| 产物 | 内容与行为 |
| --- | --- |
| `actinium-<version>.jar` | 普通游玩功能、必要诊断接口和关闭门控；无 DEBUG 页、debugger 实现和 JGDT 资源。 |
| `actinium-<version>-debug.jar` | 完整游玩功能加 debugger、DEBUG 页、全部九个 JGDT 库模块和支持平台的 native；诊断功能手动启用。 |

debugger 的子项目 Jar 是内部构建产物，用户安装 DEBUG 主 Jar 即包含诊断实现与桥接库。外部分析工具界面和其要求的 runtime 按各工具安装要求提供，GUI 显示实际可用能力；完整打包范围包括模组侧实现和可分发依赖。

settings.gradle 注册 debugger，但必须从普通版 embeddedLibraryProjects、runtimeClasspath 和 shadowBundle 中隔离。根项目 debug source set 才依赖 debugger，并可访问公共 main 输出；debugger 自身始终不依赖根项目。两种变体的生成入口、资源、Mixin 配置、服务描述、中间归档和最终输出使用独立路径，禁止通过修改共享输出目录或覆盖同名 class 切换变体。

公共编译结果先通过 mergeEmbeddedLibraryClasses → jar 汇总，debugJar 加入 DEBUG 专属入口和 debugger 业务类，remapDebugJar 对完整内容执行一次映射。普通版 remapJar 从映射结果中移除 debugger 和 DEBUG source set 的全部输出，并移除对应 refmap 条目，再加入普通入口。普通入口只引用 Java 和模组公共 API，不包含需要 Minecraft 映射的成员。两种变体随后分别执行 Shadow relocation、降级和 distributionJar 打包。必须通过最终归档检查证明普通版专属类与引用隔离，禁止依靠手写类名前缀过滤；过滤集合必须来自实际编译输出。JGDT 作为独立依赖归档在 DEBUG 业务字节码降级完成后加入，禁止加入公共 Shadow 配置。

Unimined 1.4.48 在 remap 工作线程中调用 apply 并等待同一线程池的任务，因此 remap 至少使用两个内部线程。Gradle 任务仍可通过 --no-parallel --max-workers=1 串行调度。连续 remap 两份完整模组在当前 8 GB 堆配置下发生内存溢出，共用映射结果避免重复创建整套类关系。

JGDT 的 Java、native 和版本化目录由独立依赖配置收集，只与最终 debugDistributionJar 合并。debugger 中直接使用 jdk.jfr 的实现同样隔离到独立版本化输出，保留对应 class 版本与目录，普通 base 类通过接口访问。两种变体均保留项目已有 Java 25 MR 资源；DEBUG 变体额外合并 JGDT JFR 11/FFM 25 与 debugger 的版本化实现。必须合并同名服务描述、保留 native 路径和 Multi-Release manifest，并让重复 service 资源进入转换器；普通版只保留自身需要的服务注册。

devShadowJar 与普通运行任务使用普通变体；新增 DEBUG dev 归档与运行任务，使用相同的 DEBUG 入口、依赖、Mixin/provider 选择和资源布局。默认开发 classpath 必须隔离 debugger，禁止依靠 IDE 恰好同时包含子项目使普通版缺失引用通过。诊断专用 Mixin 从公共配置移至 DEBUG 专属配置，加入 MixinConfigurationTest；公共 Mixin 仅通过保留接口提交必要事件。两种变体的 manifest、refmap 和早期/late Mixin 注册分别验证。

必须在构建配置中固定依赖版本、来源和校验信息。禁止移动含 JNI 注册符号的 JGDT 包，禁止对服务提供者使用不受控的 minimize。原生分类器按支持的 OS/arch 发布，禁止让构建主机决定所有用户得到的唯一 native。

build 同时生成两种完整产物。apiElements、runtimeElements 与 Maven 默认主归档指向普通 distributionJar；DEBUG 产物以 debug classifier 显式附加，发布元数据不得把 debugger/JGDT 作为普通运行依赖。必须保留第三方许可证和 native 校验资源。

归档校验检查两种产物的入口、Mixin、service、MR 目录和 native 内容，并检查普通版字节码对缺席实现的引用。用最终产物在 Java 21 和 Java 25 子进程调用真实入口，验证普通版关闭路径、DEBUG 首次启动关闭路径以及手动启用后的 JNI/JFR 与可用时的 FFM。类加载验证必须覆盖实际 Forge/LaunchClassLoader 路径。native access 如宿主已有策略则沿用并报告实际状态。

包体大小以双产物实际构建结果为准。构建报告记录普通版、DEBUG 版的压缩后字节数及差值，按 debugger、JGDT Java、各平台 native 和报告资源列出增量。固定提交、平台矩阵和构建参数后再给发布体积；此前的大小估算只作为容量规划参考。

## 主要文件变化

| 实现位置 | 计划修改 |
| --- | --- |
| `debugger/build.gradle`、`debugger/src/` | 新增独立子项目，承载 CPU/GPU 诊断、JGDT/RenderDoc、探针、崩溃记录与解码、异常帧捕获、JFR 录制和离线报告；导出独立依赖与版本化资源。 |
| `glsm/.../profiling/` 与 `debug/` | 定义 RenderProfiler 等接口和统一关闭门控，将采样、query 生命周期及日志汇总实现迁至 debugger，移除 GLSMDebug 的根项目反射读取。 |
| `shader/.../debug/IrisGlDebug.java` 与 `debug/flight/` | 保留阶段语义、资源访问桥和事件调用，将计时、探针执行、通用崩溃格式、记录与解码迁至 debugger。 |
| `src/debug/` 与变体生成入口 | 提供 DEBUG bootstrap、页面构造、Minecraft/窗口适配和能力报告，注入诊断配置；普通变体生成关闭入口。 |
| `MixinEarly`、`MixinMinecraft`、`MinecraftGlDebugMixin`、`MixinOpenGlHelper` 及 Mixin 配置 | 公共入口调用底层接口，诊断专用 Mixin 移至 DEBUG source set 和专属配置；业务实现位于 mixin 包外。 |
| `sdl-gpu/.../frame/Presenter.java` 与 `FrameManager.java` | 传递 frameId/submissionId，记录排队、实际呈现、完成和跳过；报告 timestamp 能力。 |
| `SodiumGameOptions`、`ActiniumGameOptionPages`、语言资源 | 按产物注册 DEBUG 页，默认关闭诊断项，保留用户显式选择，迁移普通功能选项，显示生效时机和不可用原因。 |
| `settings.gradle`、`build.gradle`、依赖脚本与归档校验 | 注册 debugger，隔离双产物及 dev 变体，固定 JGDT 来源，完成 DEBUG 降级后合并、发布元数据和生产类加载验证。 |

本地依据：[GLSMPerfDebug](../glsm/src/main/java/com/gtnewhorizons/angelica/glsm/debug/GLSMPerfDebug.java#L102)、[Mixin 计时](../src/debug/java/com/dhj/actinium/mixin/features/iris/MinecraftGlDebugMixin.java)、[OpenGlGpuProfilerImpl](../debugger/src/main/java/com/gtnewhorizons/angelica/debugger/gpu/OpenGlGpuProfilerImpl.java)、[SDL query](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/SDLGPURenderBackend.java#L4378)、[异步呈现](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/frame/Presenter.java#L67)、[早期入口](../src/main/java/com/dhj/actinium/mixins/MixinEarly.java#L88)、[当前 recorder 安装](../src/main/java/com/dhj/actinium/mixin/vintage/core/startup/MixinOpenGlHelper.java#L33)。

## 执行依赖与验收

1. 子项目与双产物：注册 debugger，定义底层接口和变体入口；固定上游版本与 native 矩阵，完成独立任务链、MR-JAR、ServiceLoader、普通版依赖隔离和生产类加载验证。后续接入依赖此项。
2. profiling 接入：使用真实 JGDT 完成 CPU 区间、标记、帧与指标输出，替换本地通用区间实现；保留宿主帧号、任务关联及必要的业务指标。依赖 1 和可取得的固定版本 JGDT 产物。
3. 启动和配置：实现 DEBUG 页自动开放、诊断默认关闭、用户保存选择恢复、普通版有效值门控与功能配置迁移，补充早期抓帧设置。依赖 1，可与 2 并行。
4. CPU 采样迁移：迁移主循环、区块构建上传、FFP、流式绘制、Iris pass，并移除对应旧计时。依赖 2 和 3。
5. GPU 与 RenderDoc：完成异步 query、资源标签、抓帧请求和生命周期。依赖 4，统一处理 CPU/GPU 共用的 Mixin 与帧入口。
6. 状态探针与崩溃记录：将 IrisGlDebug 的探针和底层 crash 记录实现迁至 debugger，保留解码、稳定事件编号与既有文件读取能力。依赖 4，可与 5 的 query 和抓帧实现并行；共用帧入口由同一负责人集成。
7. 自动卡顿取证：在 debugger 实现有界历史、异常触发、JFR 录制、原因分析和 ZIP/HTML 导出。依赖 4 的事件与编号；GPU 证据集成依赖 5。
8. 回归与文档：全部迁移完成后运行 check；正式分发前运行 build，记录两个产物及增量体积，交由用户在目标硬件运行游戏。依赖 4、5、6、7。

自动化检查直接验证区间嵌套、异常结束、开关切换、多线程指标、SDL 呈现排队与跳过的帧归属、recorder 开关与旧任务退出顺序、query 未完成时不读取、context 销毁、单帧抓取状态和文件解码。对卡顿监测使用可控时钟与合成事件验证 low 帧计算、样本不足、前后窗口、重复触发合并、容量限制、数据缺失报告与导出文件可读性。配置行为覆盖普通版读取已启用诊断的旧配置、DEBUG 首次启动及显式保存后重启。使用正常接口和可控依赖，禁止源码 contain 和反射测试。

用户实测覆盖两种完整产物及普通/DEBUG 配置切换，渲染场景包括 OpenGL/SDL GPU，光影关闭及 BSL、Complementary、MakeUp，资源重载、维度切换、Distant Horizons、递归视图、大量区块构建、GUI 背景复用与限帧/垂直同步。以普通版和 DEBUG 版全部诊断关闭的同场景结果为基准，对比帧时间分布与分配率，分别记录 CPU、GPU、卡顿监测、抓帧和像素读取的影响；核对报告中的异常窗口与实际卡顿时间。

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

核验基线中的 Actinium 先运行 Java 8 `downgradeJar`，再由 `distributionJar` 加入 `META-INF/versions/25`。双产物方案沿用这一顺序，JGDT MR 类只在 DEBUG 业务字节码降级完成后合并至 debugDistributionJar，并保留原版本目录与 class 版本；加入 JFR 时须同时补入 `META-INF/versions/11`。现有构建入口见 [downgradeJar](../build.gradle#L391) 与 [distributionJar](../build.gradle#L423)，验证覆盖两种最终分发 Jar 和实际 Forge 类加载路径。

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
