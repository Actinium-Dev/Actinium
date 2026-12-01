# 模型 GPU 提交与静态几何复用计划

2026-12-01 的四组合归因显示逐实体 renderer 调用约占 4 ms/帧，后续优先级以 [混合实体场景热点优化计划](rendering-hotspot-plan.md) 为准。本页保留已完成实现、未验证增量与历史选择依据。

更新于 2026-11-30。模型 GPU 提交、共享静态几何、局部 pose、阴影、物品、文字、GUI 与外部 API 的主体实现已完成；软件顶点 workload 选择正在完成生产接线与最终复验。最新增量的完整 check/build、分发包检查和混合场景游戏验证尚待完成。初始调研源码基于分支 `perf/rendering-submission`、HEAD `8c2a80f17948d5e1c673c5b0b5e59a756f26051e`；本页实施状态对应当前工作树候选。参考包为 `eedf5900f497666c06dc7f78eea6605bc0c9405b6064a5173f533d72e6570728`，候选先与该包比较，再单列 0.1.1 的累计变化。

用户报告的混合实体场景为 1,274 个实体，Java 25 标量约 150 FPS、向量约 160 FPS。详细源码对照和离线测量见 [调研记录](F:/clone/Actinium/docs/accelerated-rendering-research.md:63)，旧包、旧场景与已完成试验继续见 [验证记录](F:/clone/Actinium/docs/rendering-optimization-validation.md)。上游分别固定截图发布提交 `36b96ec9c9df64795d773e1b76efecd94f9e404e` 和当前研究提交 `7608c0b6fd2c09bece81ed32f97366f93a64c5db`。实现依据 1.12.2 的数据与渲染规则独立编写。

## 源码依据与目标工作量

只读解析最后保存的世界，玩家 64 格内有 570 只爬行者、376 个村民、330 只羊驼。按三类主模型各绘制一次计算，合计 7,656 个部件、9,774 个 cube、234,576 个顶点。羊驼头含 4 个 cube，村民躯干含 2 个、手臂含 3 个。321 只羊驼是幼体，头、躯干和腿有三组外层变换。数量描述保存范围，实际每帧另记录可见与已提交数量。

| 已核实的生产位置 | 实施前的工作 | 当前实施状态 |
| --- | --- | --- |
| `ModelPartRendererImpl.renderPose`、`ModelPartPose.apply` | CPU 复制父 pose，计算部件旋转、平移，递归 child | GPU local scope、层级合成和 part scatter 已接入；自定义边界按需计算 CPU 矩阵 |
| `ModelPartBatcher.templateFor/capture` | 缓存整部件顶点、cube 与 scale | 冷构建注册共享几何与 descriptor，热调用复用引用 |
| `RetainedTesrGroups.storeModel`、`PackedInstanceRecords.addCubes` | 按每 cube 合成矩阵行、写属性和 UV | compact 为 80B/part、8B/cube；普通单 cube 保留直接 packed 路径 |
| `GpuCubeInputs.prepare` | 列数据打包后经 native 暂存复制 | writer 在 provider 预留范围写入，compact 只批量复制一次 |
| `GlGpuCubeInstancesImpl.prepare` | 逐 run compute 展开为 96B/cube | 已增加 shared vertex storage，prepare/draw 按合法段及容量分片；兼容 compute 独立保留 |
| `drawInstancesCpu`、`rebakeInner`、`SegmentedBufferBuilder` | CPU 写 36B 软件结果 | GPU 同格式输出、借用 draw、retained GPU copy 已接入；workload 生产接线及复验正在完成 |
| `EntityShadowRendererImpl.sample` | CPU 采样并计算投影矩形、UV、alpha | receiver 采样复用，GPU 投影已接入 |
| `InstancedTemplateRenderer.meshFor` | 按模板身份创建 VBO/扩展属性 | 完整内容共享和引用 retirement 已完成，相邻相同 mesh 合并 draw |
| `MixinTextureManager`、`modelTarget` | 原皮肤绑定后再选择 atlas | GL FFP 已加载普通实体纹理使用逻辑 pending，消费/观察边界应用；SDL 保留原路径 |

源码入口见 [部件渲染](F:/clone/Actinium/src/main/java/com/dhj/actinium/render/model/ModelPartRendererImpl.java:74)、[实例收集](F:/clone/Actinium/src/main/java/com/gtnewhorizons/angelica/rendering/tesr/RetainedTesrGroups.java:675)、[GPU 输入](F:/clone/Actinium/src/main/java/com/gtnewhorizons/angelica/rendering/tesr/GpuCubeInputs.java:17) 与 [模板绘制](F:/clone/Actinium/src/main/java/com/gtnewhorizons/angelica/rendering/tesr/InstancedTemplateRenderer.java:357)。

目前主体的逐顶点位置、法线变换和最终 UV 已由实例顶点 shader 执行。软件 SIMD 只在软件顶点入口执行。模型动画回调、事件、纹理选择和世界方块查询继续通过 Java 游戏接口执行，GPU 处理其输出的连续数值数据。

离线 JMH 已测出，全 cube 写入与多 cube 按整部件写入分别为约 0.203 和 0.181 ms，后者动态字节减少 24.4%。该测量包含生产记录写入与复制，省略姿态生成、实时分桶、图集、上传和绘制。OpenGL 旧单 cube 场景的实验性 GPU cube 功能开启后为 311.75 → 275.50 FPS。新方案分别验收姿态、提交、复制、上传和 GPU 工作的变化。

## 原模组机制的取舍

| 上游具体机制 | 本轮实现与取舍 | 当前状态 |
| --- | --- | --- |
| 整部件 mesh 与共享 pose | TEMPLATE 与 shared cube 按 part 复用几何和 pose | 已实现 |
| part normal/inverse 派生矩阵 | 独立与融合成本比较已完成，约 4000 暖循环后额外 storage 仍增加 GPU 耗时 | 已放弃派生 storage，保留顶点计算 |
| SERVER 常驻源几何 | TEMPLATE 驻留 VBO、CUBE unit mesh、GPU 软件静态源复用既有生命周期 | 已实现 |
| 按几何内容复用 mesh | 冷构建比较完整几何及扩展属性，复用 VBO 和相邻桶 | 已实现 |
| sparse/dense 分流 | 根据完整 batch 的 vertices、commands、动态源和 tile 占用选择；24 顶点保持 native | workload 生产接线及最终复验中 |
| prepare 与 draw 分离 | 合法段先 prepare，再沿原顺序 draw，容量不足顺序分片 | 已实现 |
| 普通顶点及 mesh 的 compute 变换 | canonical 36B 输出、原程序和连续绘制子范围均接入 | provider 已实现，规模选择另行验收 |
| 静态透明面裁减 | 标准静态 cutout 的预算变体随纹理、source 和资源事件失效 | 已实现，默认关闭 |
| 物品 tint layer | 稳定模型首次采样后复用连续 tint run，当前 stack 颜色回调继续执行 | 已实现 |
| 文字布局、GUI 图元 | 稳定字形数据复用，随机字形逐次选择；GUI 只合相邻内容 | 已实现；文字缓存默认关闭，GUI 为直接优化 |

截图版保持 CPU 模型树遍历，当前上游 `renderFast` 也在 CPU 合成 pose。GPU 层级姿态是本项目新增实现。本轮保留模板各自的 VAO/VBO 与相邻 draw 合并，跨独立 mesh 的 MDI 留待共用几何 arena 后另测。上游默认阈值 64、截图版阈值 128 均作为调研信息，Actinium 按各后端实际成本选择。[上游模型](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/features/modelparts/mixins/ModelPartMixin.java) · [上游准备与绘制](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/buffers/accelerated/AcceleratedBufferSource.java)

## 提交数据与后端实施

### 静态几何和共享姿态

复用 `PartTemplate`、`TemplateBuffer`、`RetainedTesrGroups.ModelTarget`、`TexRun` 和 `InstanceRing`。源几何记录局部位置、UV、法线、primitive 和现有扩展属性。每次部件提交携带 pose 或局部姿态引用、颜色、light、overlay、IDs 与材质引用。部件原始 UV 与 atlas 区域分离，atlas 更新只更新区域引用及相关缓存。

同内容去重在 capture、API replace/invalidate 或资源重载时计算。key 覆盖 primitive、完整顶点内容、scale 的实际烘焙结果与扩展属性布局/内容。相同位置但 UV、normal、mirror 或 tangent 不同的 mesh 分别保存。哈希命中后做内容比较，热路径仅用已注册引用。调用方可变的 `TemplateBuffer.work` 与共享不可变几何分开持有。释放一个模板只减少其引用，实际资源在最后引用释放及既有提交完成后删除。

原版 renderer 已复用同一个模型对象，当前按部件身份缓存也已覆盖同类实体的重复绘制。内容共享的增量来自相同几何的不同部件、独立主/layer 模型和不同模组所有者，验收其实际少建的 mesh、VBO 与 draw 桶。多 cube 共用姿态的动态数据减少另行计量。

FFP 普通 stream 使用一份最终记录。retained 快照、glint、peel、shadow replay 确实需要的数据由现有范围保存或引用同份输入。收集时选择一次表示形式，后端消费该范围。已采用 packed 路径的单 cube 部件继续直接写当前格式。

GPU 紧凑输入有两种对应现有消费者的写入时点。普通 stream 在收集时写 group 自有的最终紧凑记录，flush 时按连续范围批量复制一次到上传区。确实需要保留列数据的范围，在 flush 时取得后端地址后直接由列数据写入上传区，省去当前 GpuCubeInputs 的中间 native 缓冲。两种方式分别计量格式写入和复制，普通收集期间的 GL/SDL 调用继续正常执行，预留地址的写入期限限定在 flush 内。

`ModelSubmission` 已在同次模型调用内共享 color、overlay、light、IDs 和纹理解析。当前 storage 格式将绘制属性保存在最终 80B/part 记录中，所有 cube 引用这份 part 输入；真实属性改变时由已有失效通知建立后续记录。普通 packed 路径继续使用连续完整记录。

输入表示已按 ModelTarget 实际接受的路径选择。目标绑定时确定当前程序的 GPU 数据资格，适用 group 使用 compact 或所需列数据，其他 group 继续使用原 packed 表示。

共享 cube 注册从 `GpuCubeInputs.prepare` 的逐 part 查表移到模板/atlas 区域首次结合时，引用随现有 retirement 和 atlas 生命周期更新。预留范围使用已有 reserve/address/commit 规则，在取得裸地址后连续写入或批量复制，commit 前完成写入。reference 保存本输入范围的相对 part 索引，SDL 预留取得的目标 part 基址作为该 draw 的准备元数据由 shader 相加，省掉 `SdlGpuCubeInstancesImpl.prepare` 的第二遍 CPU 索引修正。该基址随既有 per-draw 资源/参数准备，不进入逐 cube CPU 遍历。

`GpuCubeInstances.prepare` 已增加 `GpuCubeInputWriter` 入口。GL/SDL provider 预留组合输入并提供本次写入地址，根项目在该范围内写 part 与 reference；提交返回与 redraw 对接的 token。`InstanceUploadBuffer` 继续负责原生资源和完成回收。

共享注册已按实际几何与 atlas 区域引用退役，其余范围继续复用。旧索引在依赖它的提交结束后回收，资源 reload 等整批事件才整体重建。普通 TEMPLATE retirement 只释放对应资源引用。

当前上传接口一次只有一个未完成 reservation。part 与 reference 使用同次组合预留的不同区段，或按独立上传 owner 依次完成写入及 commit，再进入下一次预留。地址只在本次写入期限内使用，CPU 分组与重放保存偏移和范围。容量扩展、SDL cycle 和 GL orphan 后同步更新 epoch，已录制范围在其对应提交完成前保持可用。

GPU 准备发生在已有 flush 的合法段内。该段的源范围、材质顺序和所需输出先确定，再批量 prepare 和 draw。遇到即时绘制、嵌套 renderer、目标变更或读回等现有边界时结束对应段。TEMPLATE/CUBE/glint 的既有重放引用本段已准备范围，寿命由 epoch 和 fence 管理。

普通不透明范围可以按共享 mesh 分桶。半透明、glint、overlay 与 stencil/depth 顺序敏感范围维持连续顺序，几何共用只改变资源引用。

纹理绑定延迟已通过外层 typed entity texture 调用与 `ModelTextureBindings` 接入，原虚调用执行一次。GL FFP 的可延迟实体范围接受已经加载的精确 `SimpleTexture`；逻辑 pending 材质与 GLSM 物理绑定分开，资源缺失、特殊纹理和 SDL 继续原资源路径。

图集绘制直接使用 atlas 页。即时 draw、纹理写入/复制、绑定观察和实际外部回调前按原顺序消费 pending 绑定，texture loading 继续正常资源入口。材质解析读取逻辑当前资源，GLSM 物理状态随实际后端调用更新；collector/即时调用交错验证已经接入原生测试。

### OpenGL

普通单 cube 保留当前直接实例绘制。多 cube 同时评估现有 TEMPLATE 与共享静态描述，选择依据为已知几何规模、同 mesh 使用数、兼容段数量和该后端测得的输入/绘制成本。在缓存未准备时按现有路径绘制，准备后的后续提交使用选定路径。

TEMPLATE 直接使用局部空间 mesh，每部件一条记录。将 atlas 变换作为实例/材质数据应用，避免因同 mesh 的不同皮肤生成重复顶点。现有 TEMPLATE 的 Iris tangent、mid-UV 与 unit 0 别名同时按实际 atlas 变换处理。

OpenGL 已增加 `GlSharedCubeInstancesImpl`，与 FFP/Iris 的 `SHARED_CUBE`、program 资格和 storage 绑定分配接通。满足 vertex SSBO 能力时直接读取描述，省去该路径的 96B/cube 中间结果；兼容 compute 按独立能力选择。

需要 compute 的段将源、pose、引用一次准备，按兼容布局集中 dispatch。program 和 SSBO 归准备阶段持有一次，完成后恢复所属 pass。按后继读取选择 vertex-input 或 storage barrier，生成 indirect 命令时才加 command barrier。输出按实际最大 SSBO block、dispatch 和当前 arena 容积切片，沿用已提交 fence 保护，记录每次复制与 barrier。

本轮模板继续持有独立 VAO/VBO，共享内容仅合并相邻实际 mesh 的 draw。跨 mesh MDI 要求同一几何 arena、VAO/格式、program、纹理/sampler、primitive 和顺序兼容，当前实现保留这些边界。

### SDL GPU / Vulkan

复用现有 `SdlInstanceUploadBufferImpl`、`ResourceManager`、`FrameState` transfer arena 与 `PipelineApplier`。flush 时，普通紧凑记录批量复制到 transfer，列数据消费者直接在 transfer 中构造紧凑记录。静态描述写 graphics-storage，顶点 shader 按相对引用与本段 part 基址加载部件 pose 和局部几何。直接绘制继续使用 SDL instance-rate 输入与已有 pipeline 缓存。

层级 pose 或软件顶点预变换需要 compute 时，通过 `ComputeBinder` 在一段 draw 之前批量执行。源资源使用所需的 compute-storage-read，输出按实际后继增加 graphics-storage-read 或 vertex usage。SDL storage 遵循 std430 对齐，所需 usage 随资源创建确定。每段单独统计 copy/render/compute pass 重启和 pipeline 重绑。使用现有 SDL opaque 资源与命令，命令编码和提交遵守当前线程规则。[SDL buffer usage](https://wiki.libsdl.org/SDL3/SDL_GPUBufferUsageFlags)

相同 pipeline 和资源的异构 mesh 采用 SDL indirect draw_count 时，同时验证命令 first-index、base-vertex、first-instance 与真实输入对应。GL 的 compute 输出布局、program 切换和 barrier 组织由 GL 自己持有，SDL 直接 storage 布局由 SDL 自己持有。

## 扩大 GPU 数值计算范围

### 局部姿态和层级矩阵

局部姿态入口已先通过 ModelSubmission 判断 GPU 资格，再读取部件实际 offset、rotationPoint、angle、scale 与旋转顺序。标准 child 记录 parent 引用，非绘制父节点保留变换，外层 GLSM model-view 作为根输入。动画和外层模型回调继续执行，幼体头/身体/腿按真实入口记录各自根变换。

`ModelPartRenderer` 内部上下文已保存本次调用的 node 范围、parent index 和根引用，scope 与 primitive 数组复用。node index 属于一次真实调用，重复调用生成不同实例索引；材质、program 或即时边界结束当前段后，后续段按需取得当前父矩阵作为新根。

每个 part 的最终矩阵在准备阶段生成一次，供其 cube/顶点读取。compute 已按父到子的深度层执行，并在层间使用 storage 同步；root、node、order 支持增量上传及 GPU copy 扩容。浅树、深树和自定义边界通过实际 scope/provider 测试，最终游戏继续记录 CPU composition 和 GPU 准备成本。

当前接口的 `renderPose(Matrix4fc)` 供已有调用继续使用。新增局部参数入口复用同一队列。遇到 custom child、`postRender`、矩阵读操作或当前部件被拒绝，利用仍在 CPU 的根矩阵和局部参数链按需计算对应矩阵，然后执行真实虚调用。已接受的节点继续使用原记录。GPU 结果供批次使用，CPU 调用所需矩阵由本地输入计算取得。

严格保持 `renderWithRotation` 的 Y/X/Z 顺序、普通 Z/Y/X 顺序、offset 规则、mirror、负 scale、空父节点、hidden/showModel 和嵌套状态。颜色和 light 等离散数据保持逐位一致。矩阵计算验证现有 float 运算次序、JOML 与 GLSL 的三角函数差异，真实变换回读与轮廓/深度共同验收。当前 CUBE normal 列归一化规则随现有路径保留，法线语义改造另行验证。

normal/inverse 派生 storage 已完成独立 compute 和融合 scatter 成本比较。1274 part、每 part 9 cube 的融合测试预热 3997/4240 轮后，normal 与 normal+inverse 分别增加 1.33% 和 2.67% GPU 耗时，并额外保留 96B/part。该布局已放弃；`InstancedGlslHelpers.mat3FromRows` 保留顶点阶段三列归一化，Iris 仅在程序读取 inverse 时注入 `inverse(mat4)`。输入与原始数据见验证记录。[上游共享记录](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/core/buffers/accelerated/builders/AcceleratedBufferBuilder.java#L323-L336)

### 软件顶点 GPU 预变换

GPU 软件 provider 已接入 `SegmentedBufferBuilder.addTemplateInstance/addPackedVertices`、`RetainedTesrGroups.drawInstancesCpu/rebakeInner` 与 `TesrBatchRenderer`。缓存模板复用静态源，动态源保留 collector 和 provider 复制；96B command 的 pose、texture matrix 和属性一次编码。GPU 输出 canonical 36B 格式，普通 MeshBuffer 借用 draw，retained 驻留使用 GPU copy。

当前 GPU 输出资格限定为已验证的 36B canonical 布局，需要扩展属性或其他格式的范围由既有 CPU writer 处理。颜色 UNORM8、light、法线归一化及 byte 截断、IDs、overlay 和 primitive 保留原语义；输出坐标空间已按 CPU writer 校验，原 projection 与连续绘制子范围继续使用。

程序资格在 pass/program/格式选择时缓存。当前 `submitAttributeTransforms` 因非 vertex 阶段访问 model-view builtins 而拒绝实例化，该条件继续逐项分析。compute 预变换后，同一次 draw 的 non-vertex uniform 仍只有一份，因此保持该条件要求的原 draw/矩阵边界。只有确定等价的范围参加新路径。变体、binding 或输入格式不支持时，在开始写入该范围前选择原 scalar/SIMD writer。

已有 `drawInstancesCpu` 开头明确设置 identity model-view，随后用每实例矩阵写出最终顶点，保留 ID/overlay/primitive 的连续子范围再绘制。首个 GPU 软件实现直接复现这份输出，并在 draw 时保留 identity、原 projection 与相同子范围。对 retained rebake，则复现 anchor-relative 输出和原 draw 矩阵。非 vertex MV 条件继续限制跨 draw 合并，具体软件范围按这一坐标规则建立资格，禁止把最终顶点再乘一次原实例矩阵。normal 运算复现 `VertexTransform` 的方向变换、归一化和 byte 截断。

动态顶点与静态 mesh 已分别计量。GL 输出改为 GPU-only fenced ring 后，大动态批次同时减少 CPU batch 工作与 GPU 耗时，旧 arena 数据对应的全动态 native 选择已失效。`GlStreamingRing.createGpuOnly` 一次分配 GPU storage，并通过 fence/epoch 复用；容量不足时分配额外输出，旧 buffer 保留至帧末。输出无需 CPU map，输入 persistent mapping 仍按 GL 4.4/`ARB_buffer_storage` 单独判定。workload 入口按累计 vertices、commands、dynamicVertices 与各 command 向上取整后的 tile 数选择；24 顶点小批保持 native，生产接线与新增回归测试正在完成。SDL 保持独立 policy，完整 provider 和游戏成本另列。

retained group 只有原先需要 rebake 时才触发新准备。已经稳定的 GPU mesh 继续直接 draw。重复 glint/peel/shadow 使用既有上传重用规则。GPU 提供正常分配内的输出，临时输入与输出一起计入峰值和完成回收。

### 脚下阴影投影

复用 `TesrLightCache` 的本帧 receiver 缓存，CPU 继续判断方块 render type、full cube、bounds 和真实亮度。将原采样结果拆成每实体的插值中心、shadowSize/alpha 与每接收面的 bounds、坐标和 light。同实体多个接收面引用一次实体参数，GPU 计算矩形坐标、UV 与最终透明度。

现有 `ShadowInstanceWriter.quad` 继续接收已经投影的矩形。为上述原版采样入口增加内部的实体参数/receiver 提交接口与对应 shader 变体，复用相同 stream owner 和 frame 生命周期。`beginEntityShadow` 在原有资格通过后按有效 GPU 数据选项返回对应写入能力，普通调用仍可提交旧 quad 格式。

先在顶点阶段直接计算，复用 `LayerDrawHook` 与 shadow stream。低能力路径保留当前 56B SHADOW 输入。若一个接收面重复四次计算导致 GPU 增量过高，再与集中 compute 输出旧 SHADOW 记录比较。验收包含 alpha byte 截断、size 和幼体修正、0.015625 高度偏移、非整块 bounds、嵌套 model-view 与颜色/深度。现有原版实体采样范围继续决定接收面集合。

原 `alpha < 0` 的接收面保持没有可见片元及深度/stencil 副作用的结果，GPU 端按相同条件移除有效图元。记录上传接收面、有效接收面和实际片元工作的差异，避免以减少 CPU 分支换取大量无效 GPU 图元。

### Java 25/26 SIMD

默认未解析模块时使用原 native/scalar，显式解析 Vector 模块时选择 Java 25/26 的版本化实现。现有 PixelUploadWorkspace 的大块格式转换继续使用可复用 NumericBuffer，copyRows 继续 memCopy。

旧 native、直接 kernel 和生产分派的 Java 25/26 基线及 pair 配对 JMH 均已完成。256-bit 两顶点 pair 在生产入口各组变慢，已移出候选。六轴 normal 缓存的统一循环也因 plain 回退被放弃；当前由 `TemplateBuffer` 冷扫描生成 `reuseCardinalNormals`，生产入口选择原 128-bit 循环或独立缓存循环。metadata 分流的首轮 JMH 与 IDEA daemon/并行构建重叠，随后完成无 daemon 的 production-only 独占复测：transformed 各组均值下降，plain 多组均值回退；置信区间与 GC 分配列于验证记录。当前保留 metadata 独立循环候选，最终分发包与游戏验收待完成。GPU 已接受范围只执行 GPU 实现，CPU 内核服务其余软件范围。[Vector API](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.incubator.vector/jdk/incubator/vector/package-summary.html)

## 静态模型与其它渲染域

透明面裁减在注册时构建。静态像素信息从实际上传/资源入口取得，用已知 UV 足迹、wrap/filter/mipmap 条件判定整个面的有效采样 alpha。首次只支持可证明的标准静态 cutout 材质，动画、运行期写纹理和 pack 自定义 alpha 沿完整几何。texture uploadGeneration、采样参数及资源 reload 变化时重建有关变体。shaderpack 的 shadow 材质单独判断可见面，保留其需要的源几何。输出使用 face mask、精简索引或精简 mesh，CPU/GPU 帧内均省去被删除的面。

静态 mesh 内容共享与透明面裁减均已实现。`ModelFaceCulling` 按源模板和实际纹理建立变体，默认 32MiB CPU 预算，冷插入按 FIFO 回收，动态 scratch 增长计入下次冷回收；删除、最后 source 失效和 reload 释放 alpha/变体。冷扫描成本与少画顶点由统计接口报告。

物品以现有 `TesrMeshProvider/TesrMeshCache/TesrMeshSink`、掉落物 cache 和 FastLit 路径复用共同的静态模型结果。对明确稳定或显式更新的模型，按 tint 层保存几何，颜色回调按当前 stack 调用。FastLit 的命中资格放在其七方向采样和 flatten 之前。Pulsar、Celeritas Extra 的动态顶点/tint 路由继续通过已有兼容入口决定，命中无效时执行当前真实模型查询。

文字布局/mesh 注册在字体模块自身实现，使用资源代、Unicode/bidi、格式与实际布局输入确定 key，返回终点坐标保留当前语义。随机字形继续逐次选择，稳定片段复用。GUI 只合并原顺序中相邻且材质、scissor 和目标相同的内容，物品、文字、tooltip 及 custom callback 在原边界消费队列。用独立文字/GUI 场景验证该部分。粒子、天气、云和地形已有各自实例化或驻留几何，本轮对其做资源/状态回归，新增迁移从其实际 CPU 采样另立项目。

物品、文字与 GUI 的主体代码和行为测试已接入。字体使用构造时确定的 4MiB 预算、资源代失效和 LRU，稳定布局/字形复用，最终顶点按当次位置与颜色输出；GUI 固定 256 quad 暂存只合并相邻图元。掉落物/手持物、重复 HUD 文本和 GUI 的游戏性能分别待测。上游 `ComponentMesh` 也处理当次动态字形、样式和属性，1.12.2 实现保留原调用顺序。[上游物品](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/features/items/mixins/models/SimpleBakedModelMixin.java) · [上游文字](https://github.com/Argon4W/AcceleratedRendering/blob/7608c0b6fd2c09bece81ed32f97366f93a64c5db/src/main/java/com/github/argon4w/acceleratedrendering/features/text/cache/ComponentMesh.java)

## 能力、配置与接口

| 功能 | OpenGL 实际要求 | SDL GPU / Vulkan 实际要求 |
| --- | --- | --- |
| 已有 TEMPLATE/CUBE 与整部件直接绘制 | GLSL 330、instanced draw/arrays，CUBE 至少 16 attributes | 已有实例输入、格式及对应 pipeline |
| 顶点阶段共享描述 | GLSL 430 core；扩展实现需同时满足 SSBO、program-interface-query 及 shader 声明的版本依赖，检查 vertex storage 数量/大小 | graphics-storage-read、对应 shader 资源布局与实际 driver |
| 现有 GL cube compute | 4.3 core，或当前已实现的 4.2 + compute/SSBO/program-interface-query 扩展，另查 block、bindings、alignment 与 workgroup 上限 | 当前走直接 shared vertex |
| 已实现 pose/软件顶点 compute | 4.3 core，分别核查实际 SSBO、workgroup、block 与输出格式，较低能力使用 CPU 路径 | ComputeBinder、compute buffer usage 和实际可用输出格式 |
| 持久写入 | 4.4 或 ARB_buffer_storage 与 sync，未满足时沿现有 streaming | 已有 mapped transfer arena 与完成回收 |
| MDI | 4.3/相应扩展及其依赖，draw parameters 仅在 shader 使用时要求 | 现有 indirect command 格式与 draw_count |

功能要求由真正使用的入口、GLSL 和设备限制共同决定。SSBO 的 vertex-stage block 数量独立检查。基础实例化继续适用自身最低能力。扩展规格见 [ARB SSBO](https://registry.khronos.org/OpenGL/extensions/ARB/ARB_shader_storage_buffer_object.txt)。

同内容去重、复用已分配范围、去掉多余包装/查表/复制属于直接优化。新增驻留 mesh、storage、compute 输出和 GPU 姿态输入放在现有默认关闭的 `enableGpuCubeData` 设置内，GUI 名称扩展为 GPU 模型数据。该设置的通用模型能力依赖 entity batching，cube 专用选择另依赖 cube instancing。用户设置只表达请求，有效状态在后端/pass/material 初始化时选择；能力不足时显示具体原因并使用当前支持的路径。

透明面裁减与新增文本布局缓存分别有实际资源/行为影响，保留各自默认关闭的设置。所有新增资源报告 CPU 与 GPU 占用，使用明确容量和已有 TTL/回收时点。compute block 和每次预留范围遵循设备上限与当前 arena 容积，超出时顺序分片。预算及清理在资源创建/帧末执行，热路径复用已选引用与范围。

`ModelGeometryApi.provider()` 已提供注册、replace/invalidate/release、单次/批量提交、局部 pose scope 与可用性查询；旧 `ModelPartBatch.partDraw` 和 `TesrMeshCache` 继续有效。外部通过统一接口使用当前后端，glsm 接收基础类型与中立 buffer/range，root 负责模型、材质和 shaderpack 适配。

handle 指向同一内部静态注册条目。TESR 继续由 `TesrMeshProvider` 的 key/dirty/build 与 `TesrMeshSink` 材质桶驱动，ModelRenderer 自定义几何继续由 `ModelPartMeshBuilder` 提供。新增提交接口服务非 TileEntity 的预注册几何、批量实例及局部树输入，实际共用前述资源和 collector。局部树上下文由模型模块持有，TESR provider 的 TileEntity 参数规范继续用于其现有职责。

API 明确局部坐标、矩阵顺序、normal、UV、颜色空间、light/overlay/ID 编码和可借用数据的有效期。提交接受后由实现保有所需副本或稳定引用，拒绝在可见提交前返回，调用方执行原绘制一次。外部更新由显式方法和现有资源事件驱动。GL/Vulkan 句柄、storage binding 和 relocated JOML 不进入公开签名，现有 16 位 ID 存储范围继续明示。

## 实施依赖与验收

| 工作包 | 依赖 | 实施状态与剩余验收 |
| --- | --- | --- |
| 工作量观测 | 当前渲染链 | CPU composition、part/cube/template、字节、prepare/draw/copy 等统计已接；新场景实际计数待成功游戏后记录 |
| 静态 mesh 内容共享 | capture 与资源生命周期 | 已实现并通过行为测试，最终候选全量检查待重跑 |
| 紧凑提交与后端准备 | ModelTarget/TexRun | 已实现最终格式、writer 预留、分片和 replay 生命周期 |
| GL 多 cube、atlas 与共享读取 | FFP/Iris 资格 | 已实现多路径并保存暖成本数据；独立 VAO/VBO 模板维持原 draw 边界 |
| SDL 紧凑读取 | transfer arena | 已实现相对 reference 与单次组合提交；Vulkan 原生定向复验已通过 |
| GPU 软件顶点 | 格式/程序资格与输出 ring | provider、数学和 ring 已实现；workload 生产接线与最终复验进行中 |
| GPU 层级 pose | 两后端 prepare | 已实现 scope、层级 compute、增量 root/node/order 和按需 CPU 矩阵 |
| GPU 阴影投影 | receiver/SHADOW | 已实现共享实体参数和 receiver 输入、旧格式共存与 shader 变体 |
| normal/inverse 派生 storage | 已有准备 dispatch | 成本评估完成并放弃，保留顶点阶段计算 |
| SIMD 数值候选 | Java 25/26 模块及源 metadata | pair 和统一 normal-cache 已放弃；metadata 独立循环完成独占复测，plain 存在回退，候选保留并等待最终验收 |
| 源面裁减 | 纹理和 source 生命周期 | 已实现 32MiB 预算、失效和精简模板，默认关闭 |
| 逻辑纹理绑定 | GL FFP entity/material scope | 已实现已加载普通纹理 pending 与观察/绘制边界；SDL 原绑定 |
| 外部 geometry/批量/local API | 注册及当前 scope | 已实现统一 provider、生命周期、批量拒绝原子性和局部姿态提交 |
| 物品、文字与 GUI | 各自现有 owner | 主体及行为测试完成，独立游戏场景性能待测 |
| 模型整包验收 | 最新代码冻结 | verify07 的 check/build 任务与 JAR 探测已通过，verify09 定向复验已通过；最新 delta 的完整检查、分发探测和游戏对照待完成 |

主体代码和初步原生验证已完成，当前剩余工作为 software workload 接线的最后复验、最新 delta 的完整 check/build/分发包检查，以及用户混合场景的 GL/Vulkan 对照。metadata 数值候选已完成独占环境复测，plain 回退与置信区间继续列入最终验收依据。测试过程中出现的负收益路径已按原始数据移出候选，原始资料继续保留。

测试复用现有 `ModelPartRendererGLTest`、`ModelSubmissionScopesGLTest`、`RetainedTesrGroupsGLTest`、`SharedCubeShaderGLTest`、`IrisInstancingGLTest`、`NativeSharedCubeInstancingTest` 和 shadow 测试。新增输入通过真实 collector/provider 入口提交，GPU transform feedback/readback 对照原 CPU 数据，像素检查 color/depth/IDs、部件主体、透明层与阴影。覆盖单/多 cube、多 mesh/材质、幼体、深树、自定义 child、即时绘制、glint、peel、shadow replay、更新与资源释放。

原生正确性完成后，离线基准计入分组、源/pose 收集、复制、upload、prepare、draw 和完成回收，分别报告各阶段与总成本。Java 25/26 的标量/向量通过最终分发 JAR 的独立进程验证。GL 计时使用延迟 query，SDL fence wait 只报告等待，GPU 阶段由实际可用 profiler 验证。

完整游戏 ABBA 对照等待候选整包冻结。前两次 CLI 因低可用内存未启动；第三次已进入原世界的独立副本，8 GiB 堆进程 WorkingSet 约 8 GiB、系统可用内存约 0.6 GiB，并持续出现 server-behind，样本标为内存压力并排除于 AB 对照。后续启动统一临时设置 `MinMemory=2048`、`MaxMemory=4096`、`OverrideMemory=true`，结束恢复原设置并核对原世界 hash，实体按用户布置保留。每轮记录原场景与副本 hash、JAR、Java/module、相机、配置、尺寸、实际后端、渲染实体和模型属性。测试副本正常模拟后独立归档，旧爬行者快照继续作为历史记录。对照固定诊断状态，工作量诊断与主要帧率运行分别进行，输出 ABBA 原始帧时间、P95/P99、分配、资源与实际操作数。纯优化通过同条件包对照，可选功能通过 GUI 有效状态对照。

验证先证明删除的 CPU 工作与新增 GPU 工作，再核对完整帧平均值及尾部变化。多 cube GPU 数据缩减、软件 CPU 顶点数量下降、正常 GPU pose 部件的 CPU 最终矩阵次数减少、阴影 CPU 投影次数下降，都有对应计数。硬件、场景和程序适用范围记录在结果中。发生回归时定位具体范围和固定成本，修正选择或实现后完成对应验证。
