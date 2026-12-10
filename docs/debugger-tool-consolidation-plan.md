# 调试工具精简与渲染现场抓取计划

日期：2026-12-08。状态：诊断功能代码完成，自动化验证通过，待实机验证。2026-12-10 起诊断产物改为独立的 `actinium-debugger-<version>.jar` 附属包，原 DEBUG 合并 Jar 只保留为构建验证中间产物。

本计划接续 [JGDT 调试重构方案](jgdt-debugger-refactor-plan.md)，工具取舍与交互以本文为准。

## 目标与工作流程

调试只围绕两个目的组织：修复渲染问题、优化性能。必须先复现问题，再手动采集证据；修改后用相同场景验证。

- 渲染问题：定位出错对象、渲染阶段、GL 状态、资源和调用位置。
- 性能问题：定位 CPU/GPU 耗时、任务等待、内存分配、GC 和线程阻塞。

工具保留依据是它提供的必要证据或独立工作流程。相同数据的额外文本报表不再作为独立工具。

## 保留范围

| 功能 | 用途 | 产物归属 |
|---|---|---|
| 性能 HUD 与轻量统计 | 日常观察 FPS、1% low 等指标 | 普通 Jar |
| RenderDoc | 手动抓取出错帧，检查绘制与资源 | debugger 附属 Jar |
| 渲染现场抓取 | 关联游戏对象、GL 状态、状态变化和 Java 调用栈 | debugger 附属 Jar |
| 驱动与图形 API 诊断 | 记录驱动消息、错误及调用位置 | debugger 附属 Jar |
| 崩溃现场记录 | 保存复现崩溃时最后执行的操作和完成情况 | debugger 附属 Jar |
| Tracy | 分析 CPU/GPU 时间线、任务排队和上传 | debugger 附属 Jar |
| JFR | 分析 JVM 热点、对象分配、GC 和线程等待 | debugger 附属 Jar |
| JVM 内存与 GC 指标 | 为性能分析提供堆、非堆、DirectBuffer 等曲线 | debugger 附属 Jar |
| 基准测试 | 在固定场景比较修改前后的性能 | debugger 附属 Jar |

性能 HUD 使用公共模块中的实现、统计和设置，必须在普通 Jar 中独立工作。禁止依赖 debugger、JGDT 或 DEBUG 开关。

debugger 附属 Jar 包含完整 JGDT Java 模块与所需 native。安装后 DEBUG 页自动出现，诊断手动启用。视频设置控制诊断，控制设置只绑定抓取与导出热键。

JVM 指标并入性能分析设置，JFR 合并为开始、停止和导出的一套入口。当前 JVM 指标范围必须准确标明；堆、非堆和 DirectBuffer 数值不得标注为进程全部内存或显存。

## 删除与裁剪范围

| 对象 | 处理 |
|---|---|
| 自动掉帧检测 | 删除尖峰、持续低帧、相对下降判定 |
| 自动掉帧采集 | 删除历史证据缓存、环境基线、前后窗口、冷却及自动触发配置 |
| 掉帧报告 | 删除自动 ZIP、HTML、候选原因分析与专用导出队列 |
| 掉帧专用会话日志 | 删除独立会话文件和快照装配；诊断事件继续进入游戏日志 |
| CPU/GPU 文本性能报表 | 删除独立周期汇总与开关，保留被 Tracy、HUD 或其他保留功能使用的底层计时 |
| 独立 JFR profiler 开关 | 合并到 JFR 录制入口 |
| ITT、NVTX、Signpost | 移出常用页面；本轮不新增高级页面，完整 JGDT 包继续保留 |
| 通用 GL/像素日志 | 逐项核实用途，删除已由抓帧覆盖且无额外证据的输出；必要状态和像素抓取并入渲染现场 |
| 分散的实体、材质、PBR 诊断入口 | 将必要信息并入统一现场抓取，按对象和事件筛选 |

主要删除对象包括 `LowFrameMonitor`、`LowFrameAnalysis`、`LowFrameReports`、`MinecraftLowFrameDiagnostics`、掉帧报告模板及专用数据类型。移除 `LowFramePresentationsImpl` 前，必须保留崩溃记录使用的呈现关联。

删除配置时清理页面、三语翻译、装配和只服务于已删功能的测试。旧配置迁移必须支持已有用户配置正常加载。保留真正发生的每条诊断事件，禁止设置日志条数上限或合并重复发生的错误。

## 渲染现场抓取

### 信息与现有来源

游戏渲染语义作为现场数据与 GL 状态、调用栈共同导出。

| 信息 | 现有入口 |
|---|---|
| 实体 ID、类型、renderer、阶段 | `RenderStateDiagnostics` |
| 方块位置、渲染层、原始及光影材质 ID | `ShaderDiagnostics` |
| PBR 资源路径、类型、尺寸、加载结果 | `PbrDiagnostics` |
| shader 选择、program 切换、sampler 分配 | `RenderStateDiagnostics` |
| GLSM 缓存、实际绑定、绘制参数 | `GlDiagnostics`、`RenderStateDiagnostics` |
| 必要的颜色与深度探针 | `RenderPixelDiagnostics` |

### 手动采集

在视频设置选择对象和证据类型，游戏内热键抓下一帧或手动开始、停止连续记录。

- 对象：全部、实体 ID/类型、方块实体位置、地形 section、光影 pass。
- 证据：状态快照、状态变化、Java 调用栈、资源信息；像素读取按需要启用。
- 连续记录逐步写入文件。关闭、异常或退出世界时结束会话并记录终态。
- 资源加载证据必须在资源加载或重载期间启用；单帧抓取引用已有资源身份。

采集关闭时跳过对象信息提取、调用栈生成和额外驱动查询。筛选在昂贵采集前执行。写入失败必须记录错误、结束失败会话并反馈状态，禁止继续显示采集成功。

### 上下文与关联

在世界 pass、实体 renderer、方块实体 renderer、fullscreen pass 等入口建立渲染上下文：

`sessionId → frameId → viewId → operationId → event`

每个操作保存父操作、线程、图形上下文身份、阶段和对象信息。嵌套操作必须在 `finally` 中恢复父上下文，覆盖阴影、门户、重放、异常退出。

异步任务必须在提交时复制关联信息，在执行时显式绑定；禁止仅凭执行线程的当前帧推定任务来源。向 debugger 传递 ID、名称、位置和状态副本，禁止长期持有世界、实体及纹理对象。

### 状态与调用栈

按所选范围记录 program、framebuffer、纹理、深度、混合等相关状态的修改前后值。关键入口和出口可读取 GLSM 缓存与驱动实际值，记录差异。

调用栈区分 renderer 入口与状态修改位置：入口栈说明调度来源，修改栈必须在修改发生时抓取。相同栈可复用 `stackId`，每次事件独立保留。

必须区分经 GLSM 观察到的状态修改和检查点发现的状态差异。绕过 GLSM 的调用可能只在后续检查点暴露，记录检测位置与实际证据，禁止把检查点调用栈标成修改来源。

驱动消息关联可确定的上下文。异步驱动回调的线程栈必须标明为回调栈，禁止当作原始绘制调用栈。渲染标记和对象标签复用同一组帧、阶段和操作标识，便于与 RenderDoc 对照。

状态检查只采用明确规则，例如缓存与实际绑定差异、framebuffer 不完整、约定必须恢复的状态未恢复。普通状态变化按事件记录；检查规则必须说明适用阶段与状态归属。

GL 查询或像素读取必须恢复临时 framebuffer、纹理单元及 pixel-pack 等状态，关闭后释放临时资源。对当前后端和图形上下文显示实际可用能力。

### 地形与资源生命周期

地形记录按以下关系关联：

`block/material → build task → section/mesh generation → draw batch`

指定方块的材质、UV 和顶点诊断必须覆盖该 section 的构建过程。绘制批次记录实际关联的网格，禁止将整批 draw 的状态直接归给某个单独方块。

GL 对象编号必须结合上下文与资源代次使用。删除、重新分配、光影重载和世界切换必须更新身份，避免复用编号关联到旧资源。

### 模块与输出

- 根项目读取 Minecraft 对象，负责界面、热键和装配。
- shader 提供材质、光影 pass 与资源选择信息。
- glsm 提供公共接口、状态观察与后端查询入口。
- debugger 负责诊断会话、关联、筛选、记录与导出。
- JGDT 继续负责外部工具绑定和 profiler 分发。

导出采用英文结构化字段，包含环境、上下文、事件、资源和调用栈表，明确文件格式版本。手动抓取按需生成目录或归档；删除自动掉帧 HTML 报告。仅输出必要状态和数据，不添加大段说明文字。

## 实施顺序

所有批次串行执行，不使用子代理。每批形成独立可审阅变更，按既有提交与实测要求分批提交。

1. 删除自动掉帧抓取与报告，清理配置、装配和专用日志。保留共享计时、JFR、崩溃呈现记录及公共 HUD。
2. 删除 CPU/GPU 文本性能报表，合并 JFR 与 JVM 指标入口，移除常用页面中的额外 profiler 接入。
3. 实现手动诊断会话、嵌套上下文、对象筛选和结构化事件输出。
4. 接入状态变化、入口及修改位置调用栈、驱动事件、实体/材质/PBR 信息、地形网格关联。
5. 将必要专用诊断迁入现场抓取，删除用途重复的旧输出，完善三语界面和使用文档。

第三批依赖第一、二批完成。第四批依赖第三批的数据与生命周期实现。第五批在替代能力完成后删除旧实现。JGDT 发布依赖切换单独验证和提交。

### 关联与资源实现顺序

第四批按以下顺序完成，各项的验证及提交记录见下文。接入时核实字段含义、覆盖范围与关闭路径。

| 顺序 | 工作 | 完成条件 |
|---|---|---|
| 1 | 完成世界、实体、方块实体入口，以及 GL 状态、驱动消息与资源身份记录 | 指定实体的入口、出口与状态修改可关联；缓存值与驱动值分别记录；纹理绑定类型准确；资源重建与上下文销毁更新身份 |
| 2 | 接入光影 pass、材质选择及 PBR 资源事件 | 阴影、fullscreen 和 composite 操作可关联父视图；材质与资源事件进入同一会话；标记可与 RenderDoc 对照 |
| 3 | 接入地形构建、上传与绘制关联 | 提交时复制上下文，执行时绑定；section、网格代次与实际 draw batch 对应；取消或过期任务保留准确终态 |
| 4 | 完成资源生命周期覆盖及按需像素读取 | 核实程序链接、纹理与 buffer 存储更新、资源重载和世界切换；像素读取恢复修改过的 GL 状态并释放临时资源 |

资源记录必须明确身份的适用范围。跨上下文共享对象需要明确共享关系，按上下文分配的身份必须标注作用域。缓存状态字段必须标明来源与可用性，禁止用全局缓存开关替代单项状态有效性。

第五批逐项对照旧诊断提供的证据与新会话中的对应事件。替代事件覆盖原用途并通过验证后，删除重复输出、设置、三语文本和仅服务旧实现的测试；必要的底层查询、像素读取与资源跟踪继续复用。

### 地形与资源验证记录

地形关联已连接任务提交、worker 执行、延迟构建、上传结果、网格代次和实际绘制批次。CPU 批次保存 section 对应的命令范围，GPU 裁剪路径补充输出命令读取。当前验证结果：

- 任务跨帧执行和上传保留提交时的会话、帧与 section，通过父操作编号关联；取消、失败、延迟处理及旧会话隔离测试通过。
- 网格重建更新代次，透明排序仅更新索引代次并保留构建来源；buffer 地址调整保留网格身份，移除后重建分配新代次。
- 排序与紧凑命令、统一和逐 section 裁剪路径的成员范围已与实际 CPU 命令比对；按成员筛选保留整个批次的状态归属，清空批次同步清除成员。
- GPU 读取采用 native 字节序，导出字段已与实际间接命令逐项比对；读取恢复原 buffer 绑定，CPU/GPU 绘制深度结果一致。
- 延迟构建跨帧捕获、后续执行和过期丢弃测试通过；调度器记录队列裁剪、退出和失败终态。
- 完整 `check build` 和三组 OpenGL 集成测试通过，日志为 `build/debugger-terrain-check.log`。

SDL 阴影体素化已记录合并前的 section 范围来源、网格代次与后端接受的 compute 提交。空 section、动画偏移与共享批次筛选的定向验证通过。GPU 证据读取失败会记录失败终态并结束采集，实际绘制继续执行。资源与像素证据及旧诊断迁移已完成，验证见执行记录。

旧输出的数据已逐项迁入新事件或手动导出；PBR 图集图片导出随像素功能迁移，旧开关已删除。每次提交只暂存已验证的对应批次文件。

最后更新使用文档，运行完整双产物构建与隔离检查，将 DEBUG Jar 部署到 `E:/Minecraft/Minecraft_Mod_Pack/crl_t/.minecraft/versions/1.12.2-Forge`，交用户一次性实测。部署前核对实例中的 Actinium 文件及构建产物，避免同时加载两个版本。

## 执行记录

- 原工作区已提交，计划提交为 `7cb0a9a35`。JitPack 切换记录与已验证依赖恢复分别为 `1c1d64660`、`e10ed4d31`。
- 第一批已完成代码修改：删除自动掉帧检测、报告与专用日志，清理相关配置和三语选项；崩溃呈现记录直接接收呈现事件，JFR 保留手动录制与导出。
- 第一批完整 `check build --no-daemon --no-parallel --max-workers=1` 通过。Java 21/25 的普通与 DEBUG 产物加载、JGDT 打包、Tracy 两次连接及 GPU 数据导出验证通过；JFR、旧配置加载、崩溃呈现关联及公共 HUD 测试通过。验证日志为 `build/debugger-remove-low-frame-check.log`，实机验证待用户执行。
- 第一批已提交为 `d2bf1fc11`。
- 第二批入口调整已提交为 `e36444c77`：JFR 录制统一启用游戏事件，Tracy 与 JVM 指标使用同组入口；清理 ITT、NVTX、Signpost 的配置与装配，JGDT 完整打包保留。完整 `check build`、Java 21/25 双产物与 Tracy 实际抓取验证通过，日志为 `build/debugger-profiler-options-check.log`。
- 第二批计时调整已完成：CPU/GPU 文本报表和独立开关已删除；CPU 关联事件、辅助计数、缓存、调度器及实体/地形工作量发送到 JGDT，GPU 异常逐次记录。完整 `check build`、实际 OpenGL 查询测试、Java 21/25 双产物和 Tracy 连接与重连验证通过，日志为 `build/debugger-timing-consolidation-check.log`。实机游戏场景待用户验证。
- 第二批计时调整已提交为 `73040a804`。
- 第三批已实现会话状态、嵌套视图与操作、对象筛选、异步任务上下文、图形上下文身份、调用栈表与 JSONL 输出。DEBUG 页提供手动启用和筛选设置，控制设置提供下一帧与连续记录热键；中英俄文本已补齐。
- 第三批完整 `check build --no-daemon --no-parallel --max-workers=1` 通过。现场采集逻辑测试 19 项通过，配置保存恢复、Java 21/25 双产物、Forge 加载、JGDT 打包与 Tracy 连接验证通过。日志为 `build/debugger-scene-session-check.log`，实机验证待用户执行。
- 第三批已提交为 `242fb9480`。
- 第四批对象与 GL 证据已接入：世界、实体和方块实体操作入口、入口与出口状态快照、部分 GLSM 状态变化、驱动消息、资源身份与存储代次。缓存字段标明来源，纹理目标独立记录，未知 capability 与混合因子跳过差异判定。
- 上述改动完整 `check build` 通过，日志为 `build/debugger-scene-state-check.log`；实际 OpenGL 集成测试通过，日志为 `build/debugger-scene-state-gl-test.log`。集成测试验证绕过 GLSM 的状态差异、非 2D 纹理、未知缓存状态和读取后的绑定保持。
- 第四批对象与 GL 证据已提交为 `bb624bc54`。
- 光影 pass、材质/PBR 已接入手动会话，旧材质与 PBR 文本日志和重复计数已删除。阴影、composite、shadow composite、final 与纯 compute pass 保留嵌套操作；程序事件记录资源身份与输出附件；支持的 GL 后端发送与 JSONL 一致的操作 marker。
- 上述光影改动完整 `check build` 及实际 OpenGL 集成测试通过，日志为 `build/debugger-scene-shader-check.log`。会话逻辑测试 18 项、材质/PBR 测试 5 项通过；集成测试覆盖 pass 筛选、程序关联、marker 及异常恢复。
- 第四批光影与材质/PBR 证据已提交为 `3d229b436`。
- 地形构建、上传与常规绘制关联已通过完整 `check build`，日志为 `build/debugger-terrain-check.log`。地形采集测试 6 项、会话测试 19 项、延迟调度测试 21 项通过；实际 OpenGL 测试 17 项通过，无跳过。Java 21/25 双产物、JGDT 打包与 Tracy 抓取验证通过。
- 地形构建、上传与绘制关联已提交为 `ae3ff0f91`。
- 体素化采集与 GPU 读取失败处理通过完整 `check build`，日志为 `build/debugger-voxel-capture-check.log`。会话测试 20 项通过，体素化 OpenGL 测试 6 项通过；后者验证输入范围、空 section、动画偏移和状态恢复。SDL 后端的实际 compute 执行待游戏实测。
- 第四批继续完成其余资源生命周期覆盖和像素证据。PBR 图集图片导出及相关旧设置随像素证据迁移。
- 体素化采集与 GPU 读取失败处理已提交为 `3af981987`。
- JGDT 全部模块已切换到官方 Maven 发布依赖，八个模块固定为 `0.1.0`，Tracy 固定为 `0.15.0-0.1.0`，15 个产物均固定 SHA-256。完整 `check build`、Java 21/25 双产物隔离及 Tracy 连接、重连与 GPU 导出验证通过，日志为 `build/debugger-morphism-release-check.log`。
- 第五批待第四批对应替代能力完成后实施。
- program 链接、二进制加载与 buffer 分配已接入资源事件，完整 `check build`、SDL 绑定查询和两组实际 OpenGL 测试通过。覆盖后端绑定与缓存不一致、DSA、存储大小、sub-data、链接失败与采集失败；Java 21/25 双产物与 Tracy 连接验证通过。日志为 `build/debugger-resource-allocation-check.log`。纹理分配和像素证据继续实施。
- 双产物 CI 上传已拆成普通和 DEBUG 两个步骤，保留直接下载 Jar；提交为 `94988c48a`，YAML 与本次构建文件匹配验证通过。
- 纹理分配已移到实际提交入口，覆盖 mip 层、立方体面、复制、压缩和不可变存储；proxy 查询不生成分配事件，sub-image 保留代次。完整 `check build`、纹理与资源 OpenGL 集成测试、Java 21/25 双产物及 Tracy 验证通过，日志为 `build/debugger-texture-allocation-check.log`。测试中修复了 DSA 回退使用立方体面绑定及非 2D 分配误用 2D 对象编号的问题。

- 像素证据已并入手动会话，记录 draw framebuffer、颜色与深度、sampler、纹理别名及 PBR 图集 PNG；删除旧 PBR 和云诊断开关。整数纹理保持 32 位精度，读取后恢复 framebuffer、纹理单元与 pixel-pack 状态，文件写入失败结束会话。完整 `check build`、实际 OpenGL、Java 21/25 双产物和 Tracy 验证通过，日志为 `build/debugger-pixel-consolidation-check.log`。

- GL 状态诊断迁移提交为 `eeda98080`，shader 决策、sampler 分配、uniform 和材质 UV 进入手动会话，删除旧实体摘要与计数。随后将 vanilla translucent 扩展入口及 Celeritas 地形绘制纳入嵌套操作，删除独立 GL diff 探针。通用快照补充 cull、scissor 与 GLSM alpha 状态；真实 OpenGL 测试验证绕过缓存的差异、未知状态跳过比较及查询不产生 GL 错误。完整 `check build`、双产物与 Tracy 验证通过，日志为 `build/debugger-gl-state-consolidation-check.log`。

- draw 与字体诊断已提交为 `8e8c391b2`、`1f7697638`。顶点样本按实际格式解码，保留 buffer 读取位置；字体事件进入手动会话，删除独立日志、条数限制及重复开关。完整 `check build`、OpenGL 测试、Java 21/25 双产物及 Tracy 验证通过，日志为 `build/debugger-draw-font-consolidation-check.log`。
- 世界渲染清单已删除，实体与方块实体身份进入手动会话，实体重放补充操作关联；移除累计位置统计、TSV 后台输出、设置与三语文本。完整 `check build`、4 项 OpenGL 测试、Java 21/25 双产物与 Tracy 验证通过，日志为 `build/debugger-inventory-consolidation-check.log`。

- 实体诊断已迁入手动会话：批处理资格、提前提交、材质与特效拒绝、重放拒绝、物品即时绘制、模型输入与延迟纹理绑定逐次记录，删除独立开关和定时汇总。完整 `check build`、21 项 OpenGL 测试、Java 21/25 双产物及 Tracy 验证通过，日志为 `build/debugger-entity-consolidation-check.log`。测试覆盖同一操作关联、1,200 次重复事件、共享调用栈、范围筛选和实际绘制状态恢复。

- 环境诊断已提交为 `abaa59e7e`。启动文本汇总改为每次手动会话的环境快照，保存模组版本、设置与符合加载条件的 Mixin 配置；Gibbed 路径进入对象事件。完整 `check build`、Java 21/25 双产物、JGDT 打包及 Tracy 验证通过，日志为 `build/debugger-environment-check.log`。

- SDL 逐次绘制、管线差异、uniform 和模型输入已并入手动会话，删除独立 FFP 文本输出及帧末计数。提交为 `3959dbf56`。定向 OpenGL 测试通过，覆盖实例数、64 位间接偏移、uniform 快照、顶点属性与筛选，日志为 `build/debugger-sdl-capture-test.log`。

- shader 编译与变换结果已进入资源事件，删除独立目录输出和 JVM 开关。重定向器改由 DEBUG 启动入口提供 GUI 保存值，逐次记录未映射调用。SDL 验证配置在设备创建前传入。提交为 `581718693`。完整 `check build`、OpenGL 测试、Java 21/25 双产物与 Tracy 验证通过，日志为 `build/debugger-capture-cleanup-check.log`。
- AO、地形材质、模型 quad 和 vanilla 缓冲输入已进入手动 terrain 资源事件，删除 AO 独立文本日志、计数上限和 JVM 覆盖；Celeritas GLDebug 复用 GLSM 公共实现。提交为 `174bc6a2f`。定向 `TerrainCaptureTest` 7 项通过，日志为 `build/debugger-ao-test.log`。
- 最终完整 `check build` 和三组 OpenGL 集成测试通过，日志为 `build/debugger-consolidation-final-check.log`。常规测试共 3,069 项，其中 5 项跳过，失败与错误均为 0；OpenGL 测试 18 项全部通过。地形测试补充顶点副本、材质、UV、光照和范围外提前过滤验证。Java 21/25 双产物加载、JGDT 完整打包、JFR 与 Tracy 抓取验证通过。
- 本轮修改的文本通过 UTF-8 无 BOM 检查，中文与俄文的 97 个诊断相关翻译键齐全。最终提交后重新构建双产物，部署 DEBUG Jar 并交用户执行下述实机验证。

## 验收

PR 创建前合并 `main` 的 fastutil、资源包和实体 pass 调度修复，解决冲突并将新增测试改用 fastutil 7.1 支持的 API。合并后完整 `check build` 通过，常规测试 3,079 项中 5 项跳过，其余通过；三组 OpenGL 集成测试 18 项全部通过。Java 21/25 双产物、JGDT、JFR 与 Tracy 验证通过，日志为 `build/debugger-pr-merge-check.log`。根项目、GTNHLib 和 SDL GPU 测试另在 fastutil 8.5.18 下通过，日志为 `build/debugger-pr-fastutil8-test.log`。

- 普通 Jar 可使用性能 HUD；DEBUG 专属实现、JGDT 和相关 native 保持产物隔离。
- Tracy CPU/GPU 区间、任务关联及断线重连继续有效；JFR 手动录制、停止和导出有效。
- 抓取一个指定实体，能关联 renderer、阶段、GL 状态和 Java 调用栈；范围外对象不执行昂贵采集。
- 嵌套视图、异常退出及异步任务保持正确上下文；相同 GL 编号在不同上下文或代次中可区分。
- 地形重建后的材质记录与实际提交网格对应；资源重载后引用正确代次。
- 连续事件完整保存；相同调用栈共享定义，每次事件保留独立时间与操作身份。
- 采集结束、写入失败、退出世界和上下文销毁时释放资源，错误状态有日志与界面反馈。
- 逻辑测试验证上下文恢复、筛选、身份关联、状态恢复和会话生命周期；禁止源码包含测试、反射测试及仅验证删除的测试。
- 代码批次运行 `check --no-daemon --no-parallel --max-workers=1`；交付前运行完整 `build`。Gradle 缓存使用 `D:/gradle`。
- 将最终 DEBUG Jar 交用户在实际实例复现验证，覆盖无光影、光影、目标模组、重载及重连；不代替用户运行 `runClient`。
- 文档与资源使用 UTF-8 无 BOM，诊断文件使用英文，中文与俄文界面完整。

## 实机验证场景

1. 使用普通 Jar 打开性能 HUD，确认指标显示；换成 DEBUG Jar 后从视频设置进入 DEBUG 页，手动启用所需工具。
2. 无光影与当前光影包各抓一帧指定实体，检查 renderer、阶段、状态与调用栈；包含实体批处理、附魔光效或重放时，检查事件的操作编号。
3. 连续采集一个 section 的资源证据，触发区块重建，检查材质、AO、UV、网格代次与绘制批次；随后重载光影或资源包，检查 shader 与 PBR 事件。
4. 开启 Tracy CPU/GPU 和 JVM 指标，连接、断开并重连 Tracy；手动录制和导出 JFR。需要 RenderDoc 时先启用并重启，再在世界内按绑定键抓帧。
5. 连续记录期间退出世界，检查会话终态及路径；分别使用中文与俄文打开 DEBUG 页和现场抓取页。
