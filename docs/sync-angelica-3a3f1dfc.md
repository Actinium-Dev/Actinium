# Angelica 上游增量台账（fbfcafc7 → 3a3f1dfc）

## 2026-12-10 第四批，vertex pulling 已完成实测

第三批已由 PR #411 合并到 `9d3e046a9`。第四批在 `feat/angelica-vertex-pulling` 上移植 #2387 的地形 vertex pulling 和 #2388 的 AMD 编译修复。`bde3b5c33` 已提交顶点布局、GLSL 生成器和 buffer texture 接口。

内置地形 shader 已接入四边形解码。区块按图元写入几何数据，透明排序和 draw command 继续使用顶点编号。SSBO 顶点着色器在版本声明后写入 #2388 所需的三条扩展指令。

内置地形改动通过 `gradlew check glIntegrationTest --tests '*PulledTerrainGLTest' --no-daemon --max-workers=1`。两项 OpenGL 像素读回测试均已运行，SSBO 和 buffer texture 使用同一条 `baseVertex = 4` 的绘制命令，都读到了第二个四边形的预期颜色。

Iris 的主视图和阴影地形程序按实际 pass 的布局生成顶点读取代码，程序二进制缓存使用生成后的源码。方块 ID 保留现有编码，`at_midBlock` 逐顶点保存；顶点数据读取完成后再计算属性别名和光影包的全局变量。`PulledIrisTerrainGLTest` 分别通过 SSBO 和 buffer texture 验证了方块 ID、纹理中点、`at_midBlock` 与自定义采样器分配。

`5e17ac162` 加入设备容量限制。SSBO 按最大块字节数分配，buffer texture 按 R32UI 的最大 texel 数换算；两种路径的可用容量均低于 32 MiB 时使用原属性格式。

区域顶点缓冲已支持分页，透明绘制按 section 顺序切换页，重新排序只更新共享索引。单页区域继续使用原有 GPU 裁剪批次，多页区域由 CPU 组装命令。阴影体素化随顶点范围切换缓冲。

`check` 及六组 OpenGL 回归测试通过。跨页透明用三层颜色读回验证了 A、B、A 的绘制顺序及排序更新后的顶点读取。新增的阴影体素化测试核对了同一区域两页间切换时的缓冲编号和顶点范围。

游戏入口已启用 vertex pulling。内置地形随紧凑顶点格式选项启用，Iris 按光影包所需属性构造四边形布局，并用同一布局预编译程序。SDL GPU 和设备容量不足时使用原属性格式。紧凑顶点格式的说明同步更新了英、中、俄三个语言文件。

`gradlew.bat check build glIntegrationTest --tests '*PulledTerrainGLTest' --tests '*PulledIrisTerrainGLTest' --no-daemon --max-workers=1 -Pversion=beta-0.1.1-angelica-sync4` 通过，五项 OpenGL 测试全部运行。主包和调试插件已部署至 `crl_t` 实例的 `versions/1.12.2-Forge/mods`，SHA-256 与构建产物一致：

- `Actinium-beta-0.1.1-angelica-sync4.jar`：`49fc765cde57c92cd553bd0e11bf5cec727efbd0af3e72caddab252cc151f153`
- `actinium-debugger-beta-0.1.1-angelica-sync4.jar`：`1316f0175700281bfee2dd6888805056c92ea026794b6e9f4b071a6479c001e0`

旧包备份于 `actinium-backups/angelica-sync4-20261210-213057/`。实测先用 OpenGL 开启紧凑顶点格式，检查无光影时的地形、玻璃与水面；启用常用光影包后检查地形和阴影，再热切换光影包并移动、修改区块。若有 SDL GPU 环境，可复查其原顶点格式和阴影体素化。

用户已确认第四批实测完成。

第四批已由 PR #413 合入 `461ac061b`。后续提交见[新一轮台账](sync-angelica-99cdd4c6.md)。

## 2026-12-09 同步进度

第一批完成 #2382 的 SDL `precise gl_Position` 声明，以及 #2387 的阴影实体引用释放、地形 `gl_MultiTexCoord3` 适配。位置精度声明插入首个函数定义前，覆盖辅助函数的位置计算。阴影绘制保存调试计数后立即清空实体列表，释放对旧世界的引用。地形变换在处理顶点输入前识别旧坐标引用，与普通属性路径共用类型转换，并保留 vec2、vec3、vec4 扩展规则。

#2387 的 SDL 写入顺序、缓冲区重分配与 DSA 局部更新已由 PR #398（`b45e4107a`）合入。地形体素化预处理已由 PR #401（`6cd8d14e7`）实现，本批补充宏和条件编译的 GPU 回归覆盖；输出仍为 GLSL 460。

自动验证通过：

- `:sdl-gpu:test --tests com.gtnewhorizons.angelica.sdlgpu.shader.ClipZRemapTest`：四种 shader 结构经过生产转译链与 shaderc 编译，位置矩阵乘法具有 SPIR-V `NoContraction`，无关输出仍允许收缩。
- `:test --tests net.coderbot.iris.pipeline.transform.TerrainMidTexCoordTest --tests net.coderbot.iris.pipeline.transform.AttributeTransformerInstancedTest`：旧坐标引用与三种显式向量声明经过完整地形变换、AST 类型检查与 shaderc 编译。
- `glIntegrationTest --tests com.dhj.actinium.render.terrain.voxelization.ChunkVoxelizationInputsGLTest`：六组 GPU 场景覆盖三种顶点布局及宏、条件编译输入，原 vertex shader 与提取 compute 的实际 image 写入一致。
- `./gradlew check build --no-daemon --max-workers=1`：完整检查与构建通过。

测试包 `Actinium-beta-0.1.1-3f3596695-angelica-sync1-debug.jar` 已部署到用户指定的 `crl_t` 实例，SHA-256 为 `44f9725bdb9c1b890cec862b441366bc7fc3d59dbf3b2a90da0bb0f535ef6e3e`。交付后用户明确批准本批 PR 合并并继续下一批；具体光影包、显卡与逐场景实测结果待用户补充。

PR #408 首次 CI 在依赖解析阶段失败：CodeChickenLib 3.3.8 的 POM 对应普通 JAR 缺失。按用户要求统一使用已有的 CurseForge Maven 依赖 `curse.maven:codechicken-lib-cre-1328922:6898525`，删除重复的 `codechicken:CodeChickenLib` 声明。

后续按以下顺序推进：

1. #2387 主视图与阴影视图独立批次缓存键：第二批已合并，见下方测量记录。
2. #2383 满格流体面剔除：第三批已实现、构建并部署，用户已完成测试并要求发 PR。
3. #2387 与 #2388 vertex pulling 和 AMD 编译修复：作为独立大型移植。

#2381 方块材质别名 API 等待实际调用方需求。#2378 世界内菜单模糊由其他模组提供，#2380 的 GTNH NEI、GregTech NEI、ServerUtilities 文字适配由用户明确排除。#2389 保留为同类 CI 故障发生时的处理参考。

## 2026-12-09 第二批，用户批准合并

第一批已由 PR #408 合并到 `886cef15e`，包括 CurseForge Maven 依赖修正，远端构建通过。第二批从该提交开始处理 #2387 的主视图与阴影视图批次缓存分离。

`SectionRenderDataStorage` 已有两个缓存槽，但宿主 `VintageRenderSectionManager.ChunkRenderer` 继承的键始终选择视图 0。主视图和阴影视图交替访问同一区域、使用不同 section 列表时，后一视图会使前一批次失效并重新上传。宿主现在根据 `ShaderProviderHolder.isShadowPass()` 选择视图 0 或 1，继续使用现有列表、相机与面剔除有效性判断。

`ShadowBatchCacheGLTest` 通过实际宿主渲染器，在真实 GL 上下文中固定相机和两组不同列表，交替执行 60 帧。修改前 120 次请求重建 120 次；修改后重建 2 次、命中 118 次。该夹具的 section 没有 mesh，计量覆盖批次重建与 indirect buffer 上传，游戏帧率和实际命令缓冲内存占用由实机验证。三项宿主测试同时覆盖单侧列表更新、整体缓存失效、缓冲区释放以及移除光影 provider 后复用主视图；已有 `BatchBufferRecyclingGLTest` 六项测试也通过。

用户验证场景：启用光影并使用 CPU 地形剔除，先静止观察，再转动视角、移动并修改方块，检查主地形与阴影同步更新；切换光影和维度后检查地形显示。使用 GPU compute 剔除时再检查阴影与主地形显示。

`./gradlew check build --no-daemon --max-workers=1` 通过（4 分 5 秒）。第二批测试包 `Actinium-beta-0.1.1-886cef15e-angelica-sync2-debug.jar` 已部署到同一 `crl_t` 实例，SHA-256 为 `3f4188b192e3e0997af4f9d2db83686adeb2064dcecb8670d8986691e770fb0a`。第一批包备份到实例的 `actinium-backups/angelica-sync2-20261209-085229/`。本批同时按用户要求清理第三方声明中的同步记录与 OptiFine 核对说明。交付后用户明确批准 PR 合并并继续下一批，具体实测环境与逐场景结果待补充。

## 2026-12-09 第三批，已完成实机验证

第二批已由 PR #409 合并到 `1441e641a`，远端构建通过。第三批从该提交移植 #2383
（`811ce644a29b9ad27f4bc4932d8e3b9153befed4`）的满格流体表面剔除。
算法来源为 Angelica 的 `rendering/celeritas/HiddenFluidTops.java`。

原版 `BlockLiquid` 和 Forge `BlockFluidBase` 的 `shouldSideBeRendered` 保留原有面判断，
再对构建快照中的流体表面执行同高度 5×5 四邻接搜索。不透明盖板下的满格流体，
两格内没有相连开口时省略表面；浅流体、透明盖板与相连开口保留表面。原版流动水和静态水
按材质相连，Forge 流体按方块身份匹配，满格等级使用 `getMaxRenderHeightMeta()`，
气体沿 `-densityDir` 检查下表面。两格搜索沿用上游局部启发式，范围外的开口不参与判断。

Fluidlogged 状态读取复用 `ActiniumBlockAccess` 的旁存快照。`WorldSlice` 已有两格邻域，
`notifyBlockUpdate` 与 `markBlockRangeForRenderUpdate` 在开关开启时扩大 X/Z 重建范围，
覆盖相邻 section 中受开孔影响的流体。GUI 性能页新增默认开启的「遮挡流体面剔除」，
应用设置会重建地形。

`HiddenFluidTopsTest` 的数组快照夹具每轮检查 256 个流体格，预热 400 轮、采样 1000 轮。
一次本地运行结果如下，时间仅包括搜索与夹具读取：

| 场景 | 隐藏表面数 | 状态读取次数 | 每轮搜索耗时 |
| --- | ---: | ---: | ---: |
| 连续有盖满格水 | 256 | 12800 | 96.4 μs |
| 中央盖板开孔 | 231 | 12200 | 92.0 μs |
| 露天满格水 | 0 | 512 | 3.1 μs |
| 浅水 | 0 | 0 | 1.9 μs |

真实 Forge `ModelFluid` baked model 探针测得，每格有盖液体与气体的表面均由 2 个 quad
减为 0。枚举一个 section 内的 4096 个方块更新位置，按区间涉及的 section 数计数，
原来 X/Y/Z 各扩一格时平均涉及 1.423828 个 section；X/Z 扩两格、Y 扩一格后为
1.757813 个，增加 23.46%。该计数假设邻接 section 都存在，每次独立调度，实际会受到
区块加载情况和重建请求合并影响。完整区块构建耗时与游戏帧率待实机测量。

自动化覆盖水与熔岩、搜索窗口各位置的开口、浅流体、透明盖板、隔墙、流动与静态水、
Forge 液体、气体与有限流体。隔离 JVM 使用实际 Mixin 变换后的原版与 Forge 类，验证
开关、表面方向、普通世界查询和含水栅栏的旁存读取，并检查两个区块刷新入口均已应用注入。
用户已反馈测试完成并要求发 PR；具体光影包、流体模组及逐场景结果尚未提供。
自动化探针覆盖 Fluidlogged 旁存读取，完整 coremod 转换链的逐项实测结果待补充。

`./gradlew check build --no-daemon --max-workers=1 -Pversion=beta-0.1.1-1441e641a-angelica-sync3`
通过，用时 4 分 6 秒。测试包 `Actinium-beta-0.1.1-1441e641a-angelica-sync3-debug.jar`
已部署到指定 `crl_t` 实例，源文件与部署文件 SHA-256 一致：
`53c77b1d237f05e5d8a417353847e256bdb5da354ea74e27cea1bb684af220ed`。
第二批包已备份到实例的 `actinium-backups/angelica-sync3-20261209-153751/`。
本批改动提交在 `perf/angelica-fluid-culling`，并通过 PR 提交审阅。

发 PR 前补齐俄文选项名称和说明，英、中、俄三个语言文件的新键均完整且无重复。
再次执行上述 `check build` 通过，用时 4 分 27 秒，并更新实例中的同名 DEBUG 包。
更新后的 SHA-256 为 `17a612b8af727fa5308133871e3776ca7bdca46f09d423ebd5915669c00e8caa`，
原测试包备份于 `actinium-backups/angelica-sync3-ru-20261209-161156/`。

实测时先在有盖满格水池中央开孔，再在 section 边界两格范围内反复开孔、封孔，检查邻区
液面即时恢复与消失。另测浅水、透明盖板、流动水、Forge 气体和有限流体、Fluidlogged
含水方块，并分别切换光影与快速流体模型。

## 2026-12-04 初始源码对照

以下保留初次评估时的触发机制与验证建议，完成状态以本页上方的同步进度为准。

2026-12-04 核对 Angelica 官方 `master`。上次记录到 `fbfcafc7b579b9054ddaca1e9888ba244bf4549d`，本次截至 `3a3f1dfc79e25e446b9a1bb1a22a62fae5dcf5ed`，GitHub Compare 与本地 Git 均列出 9 个新增提交。Actinium 对照版本为 `origin/main` 的 `2e75b085243d0a4d9491e795ca780f308fbe9fec`。下文记录源码对照与建议验证场景。[前次台账](sync-angelica-fbfcafc7.md) · [上游比较](https://github.com/GTNewHorizons/Angelica/compare/fbfcafc7...3a3f1dfc)

| 上游提交 | 同步判断 | 对 Actinium 的影响 |
| --- | --- | --- |
| [`b3e9f02e`，#2382](https://github.com/GTNewHorizons/Angelica/pull/2382) | 优先同步 | SDL 转译顶点着色器时对 `gl_Position` 声明 `precise`，避免 Metal 对不同程序的位置计算采用不同的浮点收缩方式，导致等深重绘的共面覆盖层缺像素。 |
| [`a849d627`，#2378](https://github.com/GTNewHorizons/Angelica/pull/2378) | 可选界面功能 | 在世界绘制结束、HUD 绘制前对半分辨率画面做两次模糊。Actinium 的 `PanoramaRenderer` 已有模糊 shader。若加入世界内菜单，需要适配屏幕尺寸变化、聊天和光影选择页排除规则，并处理与独立 Blur 模组共存。 |
| [`e68bef87`，#2380](https://github.com/GTNewHorizons/Angelica/pull/2380) | 随深色模式功能评估 | 给 GTNH 版 NEI、GregTech NEI 和 ServerUtilities 增补文字着色目标与排除项。Actinium 旧台账中的 F06 尚缺 `DarkModeFontTransform`，移植时需按 1.12.2 实际界面重新选择目标。 |
| [`392a813f`，#2387](https://github.com/GTNewHorizons/Angelica/pull/2387) | 拆分移植 | SDL 写入顺序、Iris 兼容和地形 vertex pulling 的改动各有独立的触发条件，见下节。 |
| [`9d192792`，#2381](https://github.com/GTNewHorizons/Angelica/pull/2381) | 有调用方时适配 | 模组可注册方块别名，在下次加载光影包时继承目标方块的材质 ID 和渲染层。光影包显式配置的别名方块优先。 |
| [`811ce644`，#2383](https://github.com/GTNewHorizons/Angelica/pull/2383) | 先测量 | 对不透明方块覆盖的满格流体表面，在同高度半径两格内查找相连开口，再决定是否省略该面。气体按相反方向判断。收益取决于本地渲染器原本生成哪些面，以及额外邻域查询的成本。 |
| [`efdfc6c9`，#2388](https://github.com/GTNewHorizons/Angelica/pull/2388) | 随 vertex pulling 移植 | Angelica 只升级 Celeritas 至 `2.6.2-GTNH`。实际修复给 `PULLED_STORAGE` 声明 `GL_ARB_shader_image_load_store` 和 `GL_ARB_shading_language_420pack`，解决 Windows AMD 编译错误。[Celeritas 源码改动](https://github.com/GTNewHorizons/Celeritas/commit/0c333dc7de) |
| [`963b815e`，#2389](https://github.com/GTNewHorizons/Angelica/pull/2389) | 出现同类 CI 故障时采用 | 上游对测试进程设置 `GALLIUM_OVERRIDE_CPU_CAPS=avx`，在 Linux CI 记录 `lscpu`。本地构建工作流执行 `build`，根 `check` 只依赖 GL 集成测试的编译任务。显式选择 llvmpipe 的 Windows JMH 属于单独的基准环境。 |
| [`3a3f1dfc`，#2391](https://github.com/GTNewHorizons/Angelica/pull/2391) | 已覆盖 | 上游将自定义 uniform 裁剪推迟到各 pass 注册后，保留仅由 DH 等后期注册程序使用的 uniform。本地已经按此顺序初始化。[本地构造顺序](../shader/src/main/java/net/coderbot/iris/pipeline/DeferredWorldRenderingPipeline.java#L693) |

## #2387 可独立同步的修复

1. **SDL 同帧缓冲区写入顺序。** 本地 `SDLGPURenderBackend.bufferSubData` 可将写入交给上传 arena 或 transfer 线程，绘制和 compute 则记录在图形命令缓冲。同一 GPU buffer 先写 A、绘制、再写 B、再次绘制时，第一条命令可能读到 B。上游按底层 handle 跟踪 draw、dispatch 和复制已使用的存储，将后续有序写入排在使用者之后，并在切换上传路径或复制前处理映射脏区。前次 #2326 修的是 CPU 读回缓存，两者可独立触发。验收时将两次 draw 画在画面左右两侧，逐侧读回 A、B。另测 indirect 参数的局部覆盖、compute 读改写、persistent mapping 与 copy 交错。[本地写入](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/SDLGPURenderBackend.java#L3820) · [本地已有读回验证](sync-angelica-fbfcafc7.md) · [上游代码与 GPU 测试](https://github.com/GTNewHorizons/Angelica/pull/2387/files)
2. **缓冲区重分配与局部更新。** 本地按大小分配 UBO 时以 `putLong` 清零，末尾不足八字节也写八字节。`namedBufferSubData` 另走 GPU handle 写入，未复用绑定入口对 CPU 镜像的更新。上游补丁同时处理同一 GL 名称更换底层 store 后的重新绑定。可先验证 1、3、9 字节 UBO，比较 DSA 和绑定入口的局部写入结果，再在一个 pass 内重建已绑定 VBO 并绘制。[本地 UBO 分配](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/SDLGPURenderBackend.java#L3675) · [本地 DSA 更新](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/SDLGPURenderBackend.java#L4877)
3. **地形 shader 的旧纹理坐标。** 本地普通属性路径已经识别对 `gl_MultiTexCoord3` 的引用，并处理已声明为不同向量类型的 `mc_midTexCoord`。地形路径却在 Celeritas 变换之后用 `hasVariable` 检查内建标识符，遗漏只使用它的光影包。地形变换应在处理顶点输入前识别该别名，保留本地类型转换。验证仅使用旧名、同时声明新名两种 shader 的编译和实际 UV。[地形变换](../shader/src/main/java/net/coderbot/iris/pipeline/transform/ShaderTransformer.java#L440) · [普通属性变换](../shader/src/main/java/net/coderbot/iris/pipeline/transform/AttributeTransformer.java#L171)
4. **阴影实体引用。** 本地 `ShadowRenderer.renderEntities` 在下一次调用起点清理列表。切维度时，旧维度管线可留在缓存中，其中的实体列表会继续引用原世界。应在本次绘制结束时释放引用，先保存数量供调试使用。验收时检查最后一遍阴影结束后的列表及调试计数，再切换维度。[本地阴影列表](../shader/src/main/java/net/coderbot/iris/pipeline/ShadowRenderer.java#L500) · [维度管线缓存](../shader/src/main/java/net/coderbot/iris/pipeline/PipelineManager.java#L67)

**可另行验证的差异。** 上游在生成阴影体素化 compute shader 前对地形源码做预处理，并输出 GLSL 430。本地直接处理 AST 并输出 GLSL 460，可用依赖宏的 `imageStore` 光影包验证编译结果。上游还为主视图与阴影视图选择独立的地形批次缓存键，本地使用同一个视图键并核对 section 列表，适合测量两种视图交替时的缓存复用率。[本地体素化转换](../shader/src/main/java/net/coderbot/iris/pipeline/transform/RwImageStoreExtractor.java#L148) · [地形批次缓存](../celeritas-common/src/main/java/dhj/embeddedt/embeddium/impl/render/chunk/DefaultChunkRenderer.java#L104)

## Vertex pulling 与依赖

建议将 #2387 的地形 vertex pulling 和 #2388 合为一个独立移植项目。Actinium 内置 `celeritas-common`，主线以 region VBO 的顶点属性供数。上游让 shader 按顶点 ID 从 SSBO 或 buffer texture 读取压缩四边形数据，同时改动 CPU 编码、Iris 变换与缓存键、sampler 分配、设备上限探测和超限 region 的分页。GPU 裁剪与阴影体素化也要按页选择几何。验证应包含非零 base vertex、跨两页的透明地形及其阴影、光影热切换、sampler 耗尽，以及 Windows AMD 的 storage shader 编译。显存收益应在同一世界、渲染距离和光影配置下测量。[本地顶点格式](../celeritas-common/src/main/java/dhj/embeddedt/embeddium/impl/render/chunk/vertex/format/ChunkMeshFormats.java) · [Celeritas 分页改动](https://github.com/GTNewHorizons/Celeritas/commit/d043ac4f4c) · [AMD 编译修复](https://github.com/GTNewHorizons/Celeritas/commit/0c333dc7de)

Actinium 已使用 LWJGL 3.4.3，1.12.2 的窗口由 Outlands 提供。上游的 lwjgl3ify 版本升级与此处分开处理。字体方面，上游对已知不重叠的保留文字区间使用不同步映射，本地字体上传使用 `StreamingUploader`，需要按实际分配方式判断区间生命周期。[本地依赖](../build.gradle#L121) · [SDL 宿主说明](compat/sdl-gpu.md)

## 共面覆盖层与材质映射

**#2382 的实测对照。** 上游在 Apple M2 Pro、SDL GPU 的 Metal 后端、Complementary Reimagined 5.9.3 上复现矿石闪烁。使用同一光影包切换 OpenGL，或保留 SDL Metal 并关闭光影，画面都正常。本地 SDL 的 `ClipZRemap.collectEdits` 只在 `main` 末尾变换深度。移植时应在首个函数定义前加入位置精度声明，使辅助函数写位置也受约束。上游回归用两个程序绘制同一平面，先用 `LESS` 写深度，再用 `EQUAL` 覆盖，在四个距离读回像素检查底色残留。Actinium 可沿用这个判据，再用 1.12.2 的共面矿石覆盖层做 Metal 实测。[上游复现](https://github.com/GTNewHorizons/Angelica/issues/2345) · [本地深度转译](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/shader/ClipZRemap.java#L14)

**#2381 的适配范围。** 上游用例是让 GregTech 仿水方块使用水的光影材质。本地已能消费材质 ID 和渲染层，可以在 `ShaderPacks` 增加注册入口，在重载光影包建表时分别应用两项继承。材质以整个方块为单位复制，保留缺省值 `-1`。光影包只要显式映射了别名方块的一个 metadata，就保留该方块的整张显式材质表。渲染层仍可独立继承。上游只复制普通材质和渲染层，NBT 条件与 snowy 方块集合各自处理。验收时应检查仿水方块顶点的 `mc_Entity`、实际渲染层，以及更换光影包后两者是否更新。[上游 API 与用途](https://github.com/GTNewHorizons/Angelica/pull/2381) · [本地建表](../shader/src/main/java/net/coderbot/iris/block_rendering/BlockMaterialMapping.java#L47)

**#2383 的成本与边界。** 原版 1.12.2 的满格水在不透明盖板下仍可生成顶面。Forge 模型另有基于密度方向的表面判断，Fluidlogged 则从宿主旁存的 `FluidState` 取流体。移植时需分别适配这三个入口。构建快照已有两格邻域，区块更新仍需在选项开启时将 X/Z 重建范围从一格扩大到两格。用跨 section 的有盖水池验收，在相邻 section 距目标两格处开孔，检查对应液面是否随重建恢复。用浅水、透明盖板、向下的气体表面和含水宿主检查误剔除，再比较省下的 quad 数与区块构建耗时。[上游实现](https://github.com/GTNewHorizons/Angelica/pull/2383/files) · [本地快照](../src/main/java/com/dhj/actinium/world/WorldSlice.java#L212) · [Fluidlogged 绘制](../src/main/java/com/dhj/actinium/compat/fluidlogged/FluidloggedCompat.java#L25)
