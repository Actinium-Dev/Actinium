# 混合实体场景热点优化计划

更新于 2026-12-01。客户端数据直读、渲染线程身份与 lighting、名称翻转、观察者和 renderer 复用已实施，`b59b7b3b` 的四组合数据保留在本页与 [实施记录](rendering-optimization-validation.md)。后续重复操作清理已完成，当前实例安装包为 `c69e3029`，完整 `check build`、64 项 GL 与 30 项 Vulkan 原生检查通过；新调用栈及剩余热点见 [清理复核](rendering-hotspot-audit.md)。此前 GPU 提交、共享几何和数值内核的实现记录保留在 [原计划](rendering-optimization-plan.md)。

## 测量依据

四组合使用同一个安装包，SHA-256 为 `eedf5900f497666c06dc7f78eea6605bc0c9405b6064a5173f533d72e6570728`，Java 25、GPU 批量缓存关闭、同一混合实体世界副本与相机。OpenGL 两轮实际创建的是 4.5 core context。标量、向量按日志中的实际内核判定。

互斥阶段的单位为 ms/帧：

| 阶段 | GL 标量 | GL 向量 | Vulkan 标量 | Vulkan 向量 |
| --- | ---: | ---: | ---: | ---: |
| 逐实体 renderer 调用 | 4.013 | 3.979 | 4.104 | 4.178 |
| 实体循环其余部分，含最终批次提交 | 0.687 | 0.630 | 0.754 | 0.763 |
| 其余世界渲染与 GUI | 0.679 | 0.560 | 0.828 | 0.775 |
| 客户端 tick 折算 | 0.513 | 0.461 | 0.558 | 0.519 |
| FML render callbacks | 0.244 | 0.229 | 0.082 | 0.081 |
| updateDisplay | 0.140 | 0.137 | 0.319 | 0.280 |
| 其余已计阶段 | 0.031 | 0.028 | 0.066 | 0.075 |
| 额外确认的 GL 帧末回收下限 | 0.040 | 0.030 | 0 | 0 |
| 剩余未归因 | 0.373 | 0.303 | 0.081 | 0.071 |
| 总帧时间 | 6.719 | 6.359 | 6.793 | 6.742 |
| 已确认覆盖率 | 94.45% | 95.23% | 98.81% | 98.94% |

逐实体调用占总帧时间约 60%～63%。`RetainedTesrGroups.drawLayer` 的完整调用区间平均约 0.13～0.22 ms/帧，已经包含在实体循环阶段内，其子调用 `drawCubes` 同样嵌套。优化顺序首先针对 renderer 内的数据读取和收集工作。

JFR 完整栈已确认以下调用：

- `RenderManager.renderEntityStatic → Entity.isBurning → getFlag → EntityDataManager.get/getEntry`。
- `EntityLightingImpl.packedLight → getEyeHeight → EntityAgeable.isChild/getGrowingAge → EntityDataManager.getEntry`。
- 名字、自定义名字、隐身、潜行及 layer 状态读取同样进入 `EntityDataManager`。
- `canRenderName/isInvisibleToPlayer → AbstractClientPlayer.isSpectator → NetHandlerPlayClient.getPlayerInfo` 重复查询玩家信息。
- `RenderManager.shouldRender`、multipass 判断和实际绘制分别解析 renderer。
- `RenderLivingBase.applyRotations → Entity.getName → EntityNames.getName` 为 Dinnerbone/Grumm 翻转判断逐帧查询名称，并经 `TextFormatting.getTextWithoutFormattingCodes` 去格式。该方法的 SRG 为 `func_77043_a(EntityLivingBase;FFF)V`。
- `EntityLighting.current` 与 `GLStateManager.ctx` 参与重复实例或 context 查询；`TessellatorManager` 的样本对应阴影入口的线程局部捕获状态查询。
- `ModelPartRendererImpl.renderPose`、`RetainedTesrGroups.storeModel` 和 `PackedInstanceRecords.addCubes` 参与每部件、每 cube 的收集与记录写入。

GL 标量的 `getFlag`、`HashMap.getNode`、fair read lock 判定、`ThreadLocalMap.getEntry` 叶样本占比分别为 6.39%、5.32%、5.07%、4.94%。Vulkan 标量的 `AbstractQueuedLongSynchronizer.signalNext` 叶样本占 17.42%，完整调用方是 `EntityDataManager` 的读锁释放。样本比例用于确定修改位置；每项收益按完整阶段的墙钟时间验收。

原始资料见 [互斥帧组成](D:/gradle/actinium-frame-attribution-20261130/frame-composition.csv)、[四组合核对](D:/gradle/actinium-frame-attribution-20261130/capture-audit.json)、[完整热点调用栈](D:/gradle/actinium-frame-attribution-20261130/hot-fullstack-summary.txt)。原 `scheduled-tasks` 起点在队列循环中被重置，实际包含 tick，表中按嵌套关系剔除了重复时间。

## 原模组提供的机制

本次重新逐行核对本地上游 `7608c0b6fd2c09bece81ed32f97366f93a64c5db`：

1. `ModelPartMixin.render` 从传入的 `VertexConsumer` 取得 accelerated consumer；热命中时查该部件的 mesh，再调用 `mesh.write`。几何采集、布局确定与 mesh 构建集中在冷路径。[模型入口](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/features/modelparts/mixins/ModelPartMixin.java#L116-L249)
2. `AcceleratedBufferSource.getBuffer` 按 layer 和 `RenderType` 复用 builder。builder 构造时确定布局、属性偏移和程序选择，后续提交直接使用该输入目标。[builder 选择](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/buffers/accelerated/AcceleratedBufferSource.java#L59-L124) · [builder 构造](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/buffers/accelerated/builders/AcceleratedBufferBuilder.java#L79-L127)
3. 每个部件的一次出现写共享 pose/normal 和 mesh 使用记录，prepare 阶段集中上传、变换，draw 阶段沿 layer 和材质处理。[共享变换](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/buffers/accelerated/builders/AcceleratedBufferBuilder.java#L323-L427) · [prepare/draw](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/buffers/accelerated/AcceleratedBufferSource.java#L127-L233)

上游 `renderFast` 仍在 CPU 遍历模型树并执行 `pushPose/translateAndRotate`。默认 BASEVERTEX 沿各 context 绘制。上游这些文件处理几何生成与提交，没有替代本场景中的实体数据锁、名字和观察者信息查询。

截图对应的 `36b96ec9c9df64795d773e1b76efecd94f9e404e` 在 `ModelPart.compile` 中截取普通几何生成：按传入 consumer 的 graph 复用该部件 mesh，首次调用才遍历 polygon/vertex；相同 pose/normal 复用 sharing 槽。该版本沿原模型树调用，通过几何缓存和集中 buffer 准备减少逐顶点工作。[截图版模型入口](https://github.com/Argon4W/AcceleratedRendering/blob/36b96ec9c9df64795d773e1b76efecd94f9e404e/src/main/java/com/github/argon4w/acceleratedrendering/features/modelparts/mixins/ModelPartMixin.java#L32-L128) · [截图版共享变换](https://github.com/Argon4W/AcceleratedRendering/blob/36b96ec9c9df64795d773e1b76efecd94f9e404e/src/main/java/com/github/argon4w/acceleratedrendering/core/buffers/accelerated/builders/AcceleratedBufferBuilder.java#L290-L315)

本项目继续采用其冷路径确定静态内容、热路径提交共享输入的思路，优先删除一次渲染内已经求过的数据与目标的重复解析。当前工作树已经包含共享 mesh、GPU local pose、紧凑记录和 prepare/draw 分离；这些实现进入单独的收益核对，后续停止重复设计。

## 实施与验收

### 1. 客户端实体同步数据读取

第一优先级是 `EntityDataManager.getEntry`。实施前的 [EntityDataEntriesTransformer](../src/main/java/com/dhj/actinium/loading/fml/transformers/EntityDataEntriesTransformer.java) 只替换构造时的 Map；[EntityDataMapImpl](../src/main/java/com/dhj/actinium/render/entity/EntityDataMapImpl.java) 已按整数 ID 使用数组，外层读锁和 `Map.get(Object)` 入口当时仍然保留。

已在客户端实体的数据读取入口按 primitive ID 取得现有 `DataEntry`，移除正常客户端读取的逐次 read lock 和 ID 装箱。`getFlag`、年龄、自定义名字、layer 参数和外部正常 `get` 调用共用该入口。原 Map 字段、集合视图与已完成的集合修正继续使用同一份数据，禁止增加第二份全实体快照或逐帧复制全部参数。

注册、`set`、incoming metadata、dirty 收集、序列化和 `notifyDataManagerChange` 必须保持一致。Outlands 的 `handleEntityMetadata` 先执行 `PacketThreadUtil.checkThreadAndEnqueue`，再通过 `setEntryValues` 更新，标准客户端更新与渲染在同一主线程串行执行。单值直读限定在该客户端主线程，采用客户端主线程写入的规则；服务端保留原同步。兼容取舍明确为：外部模组异步写客户端 metadata 时，其写锁将无法与这条直读路径互斥，批量更新期间的读取结果可能改变。按用户要求采用激进方向，实测出现该类兼容问题时再处理，禁止将保留写锁描述为已保证直读的并发互斥。测试必须覆盖标准主线程路径中的参数替换、晚注册、dirty 副本、回调内读取和嵌套渲染中的当次更新。

验收数据为客户端该链路的锁调用、装箱和分配变化，以及 renderer 阶段与整帧变化。读锁 acquire/release 的热点须从目标客户端路径消失，数据结果保持一致。

### 2. 翻转名称、观察者与 renderer 重复查询

这组与第一组共用前端数据读取结果，集中处理已经指名的 `HashMap` 调用方：

- `applyRotations` 在普通活体的姿态处理中调用 `getName()`，去除格式后比较 Dinnerbone/Grumm。默认实体名称按注册类型与当前语言复用翻译结果；语言与资源 reload 时更新。翻转判定使用无分配的格式码比较，保留原 `getName()` 虚方法、自定义名字当次结果和玩家 cape 条件。测试以原格式处理结果为对照，覆盖带格式码和动态返回名称。
- 名字事件的兼容约束：Outlands 的 `renderName` 已在 `Specials.Pre`、`canRenderName` 和距离判断之后才求 `getDisplayName`，保持此顺序。Pre 取消后直接返回，其他拒绝分支仍保留 Post。
- 观察者的玩家信息使用同一已解析对象，游戏模式从该对象的当前字段读取，减少每个被观察实体再次执行 `getPlayerInfo(UUID)`。连接切换、信息替换与游戏模式更新沿实际更新入口处理。
- 实施前实体循环在 `MixinRenderGlobal` 的 `shouldRender`、`renderStatic`、`isRenderMultipass` 三个入口分别查 renderer。现让三个操作使用本次实体访问已解析的 renderer，复用现有列表的平行引用存储，常规可见实体的这三次查表合为一次。玩家 skin、renderer 虚方法和动态注册沿正常选择入口执行；同次访问保持初选 renderer，下一次访问重新解析。同次访问内修改注册表的外部回调将从下一次访问起生效。
- `EntityNames` 已缓存 translation key；新增默认名称结果复用直接扩展该入口，避免增加每实体快照、每帧字符串构造和另一套名称解析。

禁止通过实体类型分支删除 layer、名字事件、动画或可见实体。测试同时覆盖普通名称、自定义名称、潜行、隐身、队伍规则、观察者模式和自定义 renderer。

验收实际 `getPlayerInfo`、renderer lookup、翻译、格式处理调用和事件次数，并比较本组修改前后的完整 renderer 时间。

### 3. 上下文与部件提交热路径

先核对已安装包和工作树的真实差异，再改剩余重复工作。

[GLStateManager.ctx](../glsm/src/main/java/com/gtnewhorizons/angelica/glsm/GLStateManager.java) 在 EEDF 包中已有 `MainThread/mainCtx` 分支，旧身份在类初始化时通过 `Thread.currentThread()` 固定。完整 JFR 栈包含 `ctx` 与线程局部查询。候选包的运行时核对确认仅加载一份 `GLStateManager` 和 `ClientRenderThread`，来自同一 LaunchClassLoader；客户端 context 查询的有界观测中，注册线程与当前线程一致。显式登记解决初始化顺序变化时的身份来源，其独立帧率收益尚未分离。

已通过正常客户端显示 context 创建与 GLSM 初始化入口注册真实线程，并更新现有 `mainCtx`。splash、辅助 drawable 和 worker 继续使用各自 context，保留原有切换、恢复与隔离。原生检查覆盖 context 身份迁移与 splash 保持，游戏日志确认 `isMainThread=true`；矩阵、颜色、纹理和 `updateDisplay()` 共用该身份。禁止再添加另一份含义相同的 context 缓存。

[EntityRenderCalls](../src/main/java/com/gtnewhorizons/angelica/rendering/tesr/EntityRenderCalls.java) 的 `renderStatic` 与 `renderEntity` 分别获取 `EntityLighting.current()`，底层亮度入口还会取当前实例。现由显式客户端渲染线程身份选择稳定 lighting 实例，该线程的 `current()` 直接返回引用，其他线程继续使用 ThreadLocal。保留原有亮度缓存和嵌套作用域；该入口可独立测试，取 lighting 不会提前初始化 GL 类。

部件提交已有 `ModelSubmission`、plain/atlas `ModelTarget`、group 和提交标志复用。`queueAndRecord(ModelTarget, ...)` 已直接使用这些结果，后续停止新增目标或 group 缓存。现有 pose 栈也已预分配，GPU local pose 继续按已有条件工作。

当前 `storeModel/addCubes` 的剩余工作集中在逐部件 `selectTemplateInput` 与逐 cube 写 pose、属性和 UV。工作树已有紧凑输入与 `MultiCubeInputPolicy`。先沿 `enableEntityRenderDiagnostics` 统计 template、packed cube、compact cube 的部件量与字节数，复用已有 CPU 矩阵、上传、复制、draw 和 prepare 计数。OpenGL 核对其真实 mesh/run 下的多 cube 路由；Vulkan 核对自身 compact 分支的实际命中。若策略判断继续占显著 CPU 时间，再复用相同 group/pass generation 下的决策，mesh/run 变化时更新。禁止把 GL 阈值直接用于 Vulkan。

### 4. 两后端的材质处理

共同前端输出已解析的材质、几何与动态参数，既有接口保持后端无关。后端继续按自身资源与命令规则执行。

OpenGL 已有 `ModelTextureBindings/DeferredTextureBinding` WIP。验收其是否减少了原皮肤切换与 atlas 绘制之间的真实 backend bind，分别统计逻辑选择和物理绑定。纹理查表与虚方法选择只做一次；即时绘制、纹理读写、查询和外部回调沿已有消费边界执行。

Vulkan 使用自身材质、transfer/storage 与 pipeline 组织，先核实已有 compact 路径的实际命中与输入字节。当前 JFR 尚未指名材质编码或 pass break 为热点，相关工作只计量，待完整帧归因确认后才进入修改列表。两后端分别比较动态上传、实际材质变化、pass break 和最终帧时间。

已有 GL 能力门控和 Vulkan storage 路径继续独立选择。上述 CPU 前端修改不增加 OpenGL 最低版本要求。

### 5. 复测后重新排序剩余帧时间

第一至四组完成后，以新的完整归因决定下一项。其余世界渲染、tick、FML 回调和 display 均保留在整帧预算中；具体方法须由新调用栈指名后进入实现。

`TessellatorManager` 的 ThreadLocal 已出现在阴影入口栈中，当前完整栈统计中的数量较少，暂不进行其状态容器重构。后续按新的调用次数和阶段耗时决定优先级。

当前 GL 帧末已确认 `BufferBuilderStreamingDrawer.endFrame → PersistentStreamingBuffer.endFrame → GlStreamingRing.reclaim → glClientWaitSync` 至少占 0.030～0.040 ms/帧。该项排在前端之后：仅在 poll 次数和压力记录证明有重复时，按实际范围需求与既有帧完成点减少无用查询，保留未完成范围的所有权。Vulkan 继续使用自身 frame fence 与回收规则。

## 暂停扩展的方向

本轮停止增加软件顶点 SIMD、GPU 软件顶点、GPU 层级姿态、normal/inverse 派生存储、阴影投影、静态透明面裁减、字体与 GUI 缓存等特性。现有代码和记录保留；各项按实际命中量与端到端收益决定是否纳入后续候选。normal/inverse 额外存储已测得负收益，维持现有顶点计算。

实体互相遮挡检测、实体类型特化、全局异步录制队列和新增通用状态快照不进入本轮。主要批次 draw 约占总帧的 2%～3%，MDI 或新增 compute 的开发优先级由后续 GPU 证据决定。

## 验证与交付条件

实施分组为：`客户端数据读取 → 翻转名/观察者/renderer 查询`，以及可独立审查的 `主渲染线程身份 → lighting 直接引用与现有部件路由核验 → 后端材质`。线程身份必须先于依赖 `isMainThread()` 的材质收益验证完成。先完成每组全部逻辑与离线验证，再集中执行游戏对照。当前工作树中未安装的 GPU WIP 单独归档和核对，禁止把其收益并入前端优化结论。

离线测试复用已有真实 `EntityDataManager` transformer 子 JVM 测试、名字与亮度测试，以及生产 `ModelPartRenderer → ModelPartBatcher → RetainedTesrGroups → backend` fixtures。新增测试验证更新语义、事件顺序、嵌套与数据输出。开销测试调用生产入口，计入查询、分组、复制、上传、准备、绘制和帧末维护；禁止用只测一个数学内核的结果代替本组总成本。

完整游戏复用已有自动进入存档的调试类与 LunaLauncher CLI。使用用户世界的独立副本，固定 Jar hash、配置、相机、暖机时间与采样时长；每轮记录实际存活、可见、已提交实体和部件数。原存档 hash 保持一致，实体主体与阴影分别检查。

正式性能对照关闭诊断与 JFR，诊断轮另行运行。Java 25 下 GL/Vulkan × 标量/向量四组合分别做相同配置的包对照，Java 26 验证默认标量与显式 Vector 模块的运行规则。普通用户启动继续无需额外模块参数。

每组交付必须同时列出被删除的实际操作、该阶段时间、总帧均值/P95/P99、分配率和实际提交数量。微基准改善且总帧未改善的项目继续保留为实验记录，不计为性能收益。纯 CPU 优化直接生效；增加显存或保留资源的功能继续使用默认关闭的独立配置。

归因继续按父子区间互斥计算，`drawCubes`、`drawLayer` 和 `entities-loop` 分别说明包含关系。JFR 的 CPU 样本、CPU 墙钟与 GPU elapsed 分开报告，帧末同步进入完整预算。每轮比较都使用实际后端和内核日志判定有效组合。

## 本轮验收结果

正式对照关闭全部诊断、JFR 与 GPU timer，使用同一混合实体场景副本与相机，预热 90 秒后采样 45 秒。GL 标量合并两轮全部逐帧样本，其余组合各一轮：

| 组合 | 同轮 EEDF FPS | 最终候选 FPS | 变化 |
| --- | ---: | ---: | ---: |
| GL 标量 | 136.00 | 142.32 | +4.65% |
| GL 向量 | 135.80 | 140.44 | +3.42% |
| Vulkan 标量 | 138.78 | 149.99 | +8.07% |
| Vulkan 向量 | 137.38 | 138.24 | +0.63%，接近持平 |

GL 标量两组配对分别为 +5.10%、+4.18%。这些结果对应已包含原有几何缓存和批处理的 EEDF 参考包，剩余优化带来小幅收益。

GPU 批量缓存开启后，GL 为 129.55 FPS、Vulkan 为 129.62 FPS，两端均低于对应关闭轮。Vulkan 的 GPU pose 7662 个部件、CPU matrices 0、compact 输入 691200B 已实际命中。691200B 只计 cube part/reference 的显式上传，pose roots、nodes 与 depth order 上传由另一组计数记录，尚未接入原 pass 输出。深度整理与 local part 布局的重复工作见 [调用链复核](rendering-hotspot-audit.md)。现有默认关闭配置继续生效，最终实例设置也已恢复关闭。

新 GL 诊断的 CPU render 约 5.5 ms、逐实体 renderer 调用约 4.016 ms、GPU elapsed 约 0.56 ms。原 metadata 读锁叶热点已消失；primitive 数据读取、姿态收集和实例写入继续占用 CPU。分配采样主要指向实体 tick 的 AABB、动态光照 iterator 和 BlockPos，独立观测及采样边界见验证记录。

GL/Vulkan 实体主体与阴影已检查。每轮原存档 hash 和原设置均核对恢复，最终仅替换实例 JAR；原包保存在 `D:/gradle/actinium-hotspots-20261201/final-install/`。后续修改继续由新调用栈和完整帧预算决定。
