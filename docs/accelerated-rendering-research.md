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

上游默认 `CULLED` collector 在源 mesh 首次采集时依据纹理 alpha 删除不可见 polygon，这减少后续每次使用的源几何量。方向裁剪另外在运行时执行，buffer prepare 先准备 mesh、变换顶点，再运行 polygon/culling dispatcher。其收益取决于减少的面数及后续 GPU 工作，测量时应分别记录构建耗时、dispatch 耗时和绘制耗时。[CulledMeshCollector](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/meshes/collectors/CulledMeshCollector.java)、[AcceleratedBufferSource](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/buffers/accelerated/AcceleratedBufferSource.java)。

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
