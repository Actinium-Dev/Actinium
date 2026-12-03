# AcceleratedRendering 与 0.1.1 渲染路径复核

核对日期：2026-11-29。Actinium 基线为 `beta-0.1.1`，提交 `140749f91e83cb116ac5033e9d4997cb67cb75a5`。上游固定为 `7608c0b6fd2c09bece81ed32f97366f93a64c5db`，Minecraft 1.21.1、1.0.16 alpha。本文记录源码机制和下一次实测项目；实现清理记录见 [rendering-baseline-cleanup.md](rendering-baseline-cleanup.md)。

## 实体与模型部件

上游在 `ModelPartMixin` 中缓存部件 mesh。首次调用采集 cube、polygon 和 vertex，后续调用写入缓存 mesh 的引用。默认 `SERVER` mesh 把源几何保存在 GPU；`CLIENT` mesh 在每次使用时复制源顶点，并写逐顶点属性。每次部件出现仍记录矩阵、颜色、light 和 overlay。[ModelPartMixin](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/features/modelparts/mixins/ModelPartMixin.java)、[ClientMesh](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/meshes/ClientMesh.java)、[ServerMesh](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/meshes/ServerMesh.java)。

上游按 `LayerKey(layerIndex, RenderType)` 复用 builder，一次部件变换写一条共享 transform 记录。SERVER 路径根据同一 mesh 的引用数选择 sparse 或 dense，默认阈值为 64。sparse 仍在 CPU 准备逐顶点引用；dense 用 mesh 元数据交给 compute 展开，随后执行顶点变换。不同 RenderType 和 layer 分别设置状态并绘制。[AcceleratedBufferBuilder](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/buffers/accelerated/builders/AcceleratedBufferBuilder.java)、[MeshUploadingProgramDispatcher](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/programs/dispatchers/meshes/MeshUploadingProgramDispatcher.java)。

Actinium 0.1.1 已有三类几何复用：

- [ModelRendererIrisMixin](../src/main/java/com/dhj/actinium/mixin/features/iris/ModelRendererIrisMixin.java) 的 display list 在热调用时重放已编译几何。
- [ModelPartBatcher](../src/main/java/com/gtnewhorizons/angelica/rendering/tesr/ModelPartBatcher.java) 按部件与 scale 查模板，命中后跳过源几何捕获，继续记录 pose、材质和实例数据。
- [RetainedTesrGroups](../src/main/java/com/gtnewhorizons/angelica/rendering/tesr/RetainedTesrGroups.java) 保留模板和组，按 texture、layer、透明度、shader、lightmap 等状态组织绘制；[InstancedTemplateRenderer](../src/main/java/com/gtnewhorizons/angelica/rendering/tesr/InstancedTemplateRenderer.java) 使用模板/CUBE 实例化，实体 atlas 在条件满足时合并纹理。

因此，下一次优化应比较缓存命中后的部件提交成本、实际覆盖率、分组数量和 GPU 工作量。上游把逐顶点生成移到 GPU 所节省的工作，在 Actinium 已有缓存与实例化路径中已有部分消除。

0.1.0 与 0.1.1 的 `ModelRendererIrisMixin` 相同。0.1.1 还包含已提交的 FastTESR 阴影、分段提交和状态恢复修复，当前基线包含这些实现。相关生产边界见 [architecture.md](architecture.md) 和 [The Betweenlands 兼容记录](compat/thebetweenlands.md)。

## 裁剪

上游默认 `CULLED` collector 在源 mesh 首次采集时依据纹理 alpha 删除不可见 polygon，这减少后续每次使用的源几何量。buffer prepare 先准备 mesh、变换顶点，再调用环境指定的 polygon/culling dispatcher。默认 `BASEVERTEX` 使用空 culling selector，其 dispatcher 返回 0；选择 `INDIRECT` 后才选择 pass-through 或符合条件的方向裁剪程序。测量时分别记录冷构建、真实 GPU dispatch 和绘制耗时。[CulledMeshCollector](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/meshes/collectors/CulledMeshCollector.java)、[AcceleratedBufferSource](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/buffers/accelerated/AcceleratedBufferSource.java)、[BaseVertexDrawMethod](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/buffers/accelerated/draw/basevertex/BaseVertexDrawMethod.java#L14-L16)、[EmptyCullingProgramSelector](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/programs/culling/EmptyCullingProgramSelector.java#L10-L26)。

## 物品

上游有整模型缓存和逐 quad 缓存。`SimpleBakedModelMixin` 首次按七个方向获取 quads、按 tint layer 建 mesh，命中后跳过模型查询与顶点解码，仍逐 layer 求颜色并提交 mesh。逐 quad 路径仍逐方向调用 `getQuads`，顶点内容缓存使用数组内容 hash 和比较。[SimpleBakedModelMixin](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/features/items/mixins/models/SimpleBakedModelMixin.java)、[BakedQuadMixin](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/features/items/mixins/models/BakedQuadMixin.java)、[IntArrayHashStrategy](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/utils/IntArrayHashStrategy.java)。

Actinium 0.1.1 的 [FastLitItemDisplayListCache](../src/main/java/com/dhj/actinium/render/FastLitItemDisplayListCache.java) 在缓存查询前仍检查格式、生成 tint 数组并计算数组 hash；命中后标记 sprite 活跃并重放显示列表。[DroppedItemInstancer](../src/main/java/com/gtnewhorizons/angelica/rendering/items/DroppedItemInstancer.java) 的正常成功路径先经 `checkModel/hasItemQuads` 查询七组 quads，随后 `mesh/gather` 再查询七组并展平、计算 tint 后查模板缓存。该重复查询是已指名的后续测量项目，本次清理保留 0.1.1 的处理顺序。

物品实测应分开记录模型 override、`getQuads`、格式检查、tint、数组分配/hash、模板命中和提交时间。动态模型、Celeritas Extra LOD 与 Pulsar RGB 使用各自已有兼容判定，测量时必须记录实际进入的缓存路径。

## 字体与 GUI

上游缓存文字宽度和格式化文本 mesh。缓存命中后仍遍历样式组、obfuscated glyph 和装饰，更新变换、颜色、light 并提交 mesh。阴影与 outline 有各自的缓存和绘制；GUI 字符串返回终点坐标时仍通过 estimator 遍历字符求 advance。[FontMixin](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/features/text/mixins/FontMixin.java)、[ComponentMesh](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/features/text/cache/ComponentMesh.java)、[FontAdvanceEstimator](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/features/items/gui/FontAdvanceEstimator.java)。

上游 GUI collector 按深度层和调用类别收集 fill、blit、gradient、文字、物品、decorator、highlight 与 tooltip。flush 时图元继续生成顶点，物品继续进入 ItemRenderer，flat/block item 等类别之间还有各自的提交边界。复核图层顺序和实际 draw 数是这类改动的必要验收项。[GuiGraphicsMixin](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/features/items/mixins/gui/GuiGraphicsMixin.java)、[GuiBatchingController](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/features/items/gui/GuiBatchingController.java)。

Actinium 0.1.1 的 [BatchingFontRenderer](../src/main/java/com/gtnewhorizons/angelica/client/font/BatchingFontRenderer.java) 每次 draw 解析格式和字形、生成阴影/粗体/装饰顶点，合并相邻同纹理命令后上传 VBO。GUI 物品沿用 FastLit 显示列表，fill/blit/物品/文字分别沿原有入口绘制。后续应分别测量文字解析、宽度计算、顶点生成、上传和 draw，记录每次出现的字符串与格式组合及资源重载行为。

## 本次移除的额外工作

本轮未提交实验在已有渲染器外增加了共同 source/writer、状态快照、host/stream 检查、候选 shader/pass 检查和另一套资源生命周期。Vulkan 路径还增加 preparation queue、worker 录制、completion gate 和资源等待；模型、物品、文字、GUI 又分别接入新的 producer。清理已逐项移除这些调用，并恢复 0.1.1 对应的模板、实例化、显示列表和字体 VBO 提交流程。

| 实验增加的工作 | 后续研究应计量的成本 |
| --- | --- |
| 每部件 source/revision/状态采集与队列提交 | 每帧调用次数、分配字节、render thread CPU 时间 |
| host/stream 状态门控和额外 flush | 无新增请求时的检查次数、flush 次数和批次拆分 |
| Vulkan preparation/completion/resource gate | worker CPU、等待时间、command buffer 提交数 |
| 缓存命中前再次采样模型与 tint | `getQuads`、tint、数组分配/hash 时间 |
| GPU 展开、变换及裁剪阶段 | 各 dispatch 与 draw 的 GPU 时间、输出字节量 |

本次交付是清理与重新调研。下一次实现前，必须在实际游戏中确定占用最高的路径和可消除的重复工作，再给出对应改动及测量判据。OpenGL 按所用功能的最低版本或扩展判断可用性；Vulkan 按设备能力实现原生资源与提交。跨后端接口描述输入与结果，后端各自组织数据和命令。纯优化直接并入已有实现；增加显存或改变执行行为的功能保留配置。

## 实机比较

用户截图展示了上游在 1294 个实体下从 95 FPS 到 389 FPS 的效果。仓库中的该图片于 2025-07-24 的 1.0.0 README 提交加入，当前研究版本为 1.0.16 alpha。[截图加入提交](https://github.com/Argon4W/AcceleratedRendering/commit/36b96ec9c9df64795d773e1b76efecd94f9e404e)。Actinium 的下一次比较固定 0.1.1 与清理包，使用同一设备、存档、相机、实体种类/数量、分辨率、渲染距离、光影包和配置，分别记录 OpenGL 与 Vulkan。

每轮保存 Jar SHA-256、暖机与采样区间、帧时间序列、render thread 样本、GPU 时间、分配/GC、可见实体数、缓存命中与 fallback、draw/dispatch 数。先复核用户报告的约 40 FPS 差异，再按实体、TESR、物品、文字与 GUI 分别确定下一项实现。原生回归测试验证像素与状态，游戏内帧时间作为性能验收记录。

当前重新规划以清理后的提交 `8c2a80f17948d5e1c673c5b0b5e59a756f26051e` 为比较基线，详见 [渲染优化规划](F:/clone/Actinium/docs/rendering-optimization-plan.md) 与 [真实游戏调用链测试方案](F:/clone/Actinium/docs/rendering-production-test-plan.md)。

## 混合实体与 Java 25 数值路径复核（2026-11-30）

人工观测为 1,274 个实体，标量约 150 FPS、向量约 160 FPS，对应约 6.67 和 6.25 ms/帧。该实例选用 OpenGL，光影关闭，实体 batching、cube instancing 和实体图集开启，实验性 GPU cube 关闭。当前启动配置为 Zulu 25 加 Vector 模块，安装包 SHA-256 前缀为 `eedf5900`。最近四次人工启动日志没有逐阶段计时，最新一次的集成服务端两次报告 tick 积压。客户端各阶段对这 0.42 ms 的贡献尚待同场景分段测量。

只读解析主世界 region，以最后保存的玩家位置为中心，64 格内的三类主要实体如下。数量描述存档空间范围，每帧实际绘制数取决于相机和可见性。模型部件数按 Outlands 1.12.2 的 `render` 调用与 child 递归计算。

| 实体 | 64 格内数量 | 每个主模型的部件 / cube | 当前场景的差异 |
| --- | ---: | ---: | --- |
| 爬行者 | 570 | 6 / 6 | 充能数为 0 |
| 村民 | 376 | 6 / 9 | 117 个幼体，6 种职业，躯干 2 个 cube、手臂 3 个，鼻子单独随头部渲染 |
| 羊驼 | 330 | 6 / 9 | 321 个幼体，4 种毛色，均无箱子和地毯，头部 4 个 cube |

三类实体均启用 AI。幼年羊驼的头、躯干和腿分别执行缩放与平移，三组绘制之前还执行一次没有绘制的 push、translate、pop。普通模型部件通过显式 pose 路径提交，模型自己执行的外层矩阵操作仍经过 GLSM。当前 `MODELVIEW` 变化已排除在模型材质缓存失效条件之外。动画角度重复计算也已由 `PreparedModelAnimation` 对这三类主模型处理。[存档统计](D:/gradle/actinium-vector-gpu-20261130/audit25-164554/scene.json) · [GLSM 矩阵处理](../glsm/src/main/java/com/gtnewhorizons/angelica/glsm/GLSMMatrices.java)

混合种类还暴露出纹理绑定的时机问题。原版选择每个实体的皮肤并调用 `TextureManager.bindTexture`，Actinium 在方法返回后才记录该资源；真实绑定变化可在此之前调用后端。随后 `modelTarget` 才选择图集页。因此图集合并最终 draw，收集时仍可能切换原皮肤。按存档记录顺序，仅统计同一 section 内相邻主模型，10 个 section 里的 11 种皮肤发生 480 次变化。这个数字描述离线顺序；下次应同时数收集阶段真实 backend bind 和最终 atlas draw。若前者占显著帧时间，普通不透明批次可以先记录逻辑纹理，在发生即时绘制、纹理读写或调用方观察绑定等边界时再兑现；半透明和自定义绘制保留既有顺序。[纹理跟踪时机](../src/main/java/com/dhj/actinium/mixin/features/tesr/MixinTextureManager.java) · [真实绑定](../glsm/src/main/java/com/gtnewhorizons/angelica/glsm/GLSMTextures.java) · [图集目标选择](../src/main/java/com/gtnewhorizons/angelica/rendering/tesr/ModelPartBatcher.java)

上游截图所在提交的 `ModelPartMixin` 在一次部件编译中遍历全部 cube，缓存局部空间 mesh。命中后写 pose、normal 和 mesh 使用信息，GPU 变换顶点。当前上游仍按部件复用，默认 SERVER mesh 常驻 GPU；prepare 阶段汇集 builder 并执行 mesh 与顶点的 compute，绘制沿 layer 和 RenderType 组织。模型遍历、动画、部件姿态合成仍由 CPU 执行。[截图版本的模型入口](https://github.com/Argon4W/AcceleratedRendering/blob/36b96ec9c9df64795d773e1b76efecd94f9e404e/src/main/java/com/github/argon4w/acceleratedrendering/features/modelparts/mixins/ModelPartMixin.java#L83-L139) · [当前上游 prepare 和 draw](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/buffers/accelerated/AcceleratedBufferSource.java#L127-L215)

Actinium 的 `templateFor` 已缓存整部件几何。命中普通 cube 实例化时，`storeModel` 优先选择 CUBE，CPU 给每个 cube 生成三行矩阵、实例属性和图集 UV，再将组内连续数据复制到上传 ring。GPU 用共享单位 cube 绘制。软件顶点、模板实例和 cube 实例是三个不同入口。之前 572 个实体的人工记录中，16:26:34 到 16:26:44 的累计 `parts` 和 `cubes` 同增 4,126,020，`fallback` 持续为 0。当前混合场景的运行日志没有输出这组计数。[提交分支](../src/main/java/com/gtnewhorizons/angelica/rendering/tesr/RetainedTesrGroups.java) · [CPU 实例写入](../src/main/java/com/gtnewhorizons/angelica/rendering/tesr/PackedInstanceRecords.java)

截图发布时的 1.0.0 保留原版模型树遍历，仅在 `compile` 拦截几何。该版按 builder 内同一 mesh 引用次数区分 sparse 与 dense，阈值为 128。当前 1.0.16 增加 `renderFast` 递归和按顶点内容复用 mesh，dense 默认阈值为 64。截图展示的提升早于这几项变化。[1.0.0 提交分类](https://github.com/Argon4W/AcceleratedRendering/blob/36b96ec9c9df64795d773e1b76efecd94f9e404e/src/main/java/com/github/argon4w/acceleratedrendering/core/programs/dispatchers/MeshUploadingProgramDispatcher.java#L79-L99) · [当前模型入口](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/features/modelparts/mixins/ModelPartMixin.java#L201-L249)

### 软件顶点实测

Zulu 25.0.5.0.3、项目 JOML 1.10.5，使用现有 JMH 的 `productionTransformAndWrite`，输出完整 36 B 记录。每格 2 个独立 JVM、3 次预热、4 次计量，各 350 ms。普通属性结果如下。

| 每批顶点 | 标量 ns/批 | Vector ns/批 |
| ---: | ---: | ---: |
| 4 | 38.1 | 38.4 |
| 24 | 121.6 | 95.1 |
| 97 | 415.9 | 313.2 |
| 1,024 | 4,659.9 | 3,746.3 |

含 UV 矩阵、逐顶点染色和交替法线的批次波动较大。首轮 1,024 顶点为 15.76 / 18.29 µs；复核在均解析向量模块的 JVM 中对照原 native writer 与生产向量入口，每格 3 个独立 JVM，5 次预热、5 次计量，各 700 ms。24 顶点为 414 / 385 ns，1,024 顶点为 16.95 / 14.72 µs。后者两种测试的快慢顺序发生变化，分派阈值仍需按真实属性组合验证。[标量原始结果](D:/gradle/actinium-vector-gpu-20261130/audit25-164554/vertex-false.json) · [向量原始结果](D:/gradle/actinium-vector-gpu-20261130/audit25-164554/vertex-true.json) · [复核结果](D:/gradle/actinium-vector-gpu-20261130/audit25-164554/transformed-crosscheck.json)

顶点内核以 128 位向量计算同一顶点的 XYZ，可变 UV 用 64 位向量，第四个位置 lane 写到色值位置后即被覆盖。颜色、光照和法线仍按标量处理。运行时报告的 256 位取自像素内核。SDL 像素转换在需要处理上传格式时执行，当前实体模型的 OpenGL 绘制不经过该入口。[顶点内核](../glsm/src/vector25/java/com/gtnewhorizons/angelica/glsm/numeric/VectorVertexKernelImpl.java) · [像素内核](../glsm/src/vector25/java/com/gtnewhorizons/angelica/glsm/numeric/VectorPixelKernelImpl.java)

### 部件实例写入的量级

用存档的种类比例构造一轮 7,656 个主模型部件，合计 9,774 个 cube。离线 JMH 调用当前 `PackedInstanceRecords` 的生产写入与复制方法，对照两种布局。两边均预置姿态、预热缓冲；整部件方案预置模板分桶顺序，计入按索引逐条复制模板记录。测试省略场景遍历、姿态生成、实时分桶、图集映射、上传提交和 GPU 绘制。

| 写入方式 | 每轮动态记录 | 每轮均值，µs |
| --- | ---: | ---: |
| 全部按 cube 写入 | 938,304 B | 203.3 ± 17.8 |
| 单 cube 沿用原格式，多 cube 部件写一条模板记录 | 709,008 B | 181.1 ± 12.8 |

多 cube 模板减少约 24.4% 的动态记录，CPU 写入与复制的均值只相差约 0.022 ms。GPU 上传带宽、增加的绘制次数和图集处理需另计。OpenGL 优先比较现有 CUBE 与静态部件模板的端到端成本；Vulkan 可将同一部件的姿态直接写一次到 transfer/storage，让顶点阶段读取静态描述。现有可选 GPU cube 路径仍经历列收集、重写与上传，OpenGL 还为每个 run 展开回 96 B 记录。[混合写入测试与原始数据](D:/gradle/actinium-vector-gpu-20261130/audit25-164554/mixed-packing.json)

下一次同场景采样应覆盖 `EntityGatherer`、renderer 与模型 pose、模型和空 layer 的 scope、脚下阴影投影、分组与最终 flush，分别记录每帧的软件顶点数、已提交部件数、cube 数、模板数、draw 数和 GPU 时间。当前 `entities-loop-total` 从 gather 之后开始，结束时已包含 flush；`TesrLightCache` 已按帧复用阴影接收方块，仍逐实体计算矩形和 UV。按保存位置估算，三类实体中有 363 只距玩家不足 16 格，具备原版距离条件下生成脚下阴影的可能。客户端、集成服务端和 GPU 的时间分开记录。[实体计时边界](../src/main/java/com/dhj/actinium/mixin/vintage/core/terrain/MixinRenderGlobal.java) · [脚下阴影](../src/main/java/com/dhj/actinium/render/tesr/EntityShadowRendererImpl.java)
