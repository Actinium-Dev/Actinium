# SDL GPU 光影包兼容问题与修复方案

2026-12-04，Actinium `fix/sdl-gpu-shader-compat`，代码基线 `f7ab93910`。生产实例为 crl_t、Minecraft 1.12.2、SDL GPU Vulkan、RTX 5070 Laptop。以下为拟实施的改动和验收条件。Angelica 对照使用 GTNewHorizons 官方 `master` 的 `3a3f1dfc`。Eclipse 准心圆盘与 Avaritia 星空物品黑底已经实机验收。[上游同步记录](sync-angelica-3a3f1dfc.md) · [Eclipse 验证](eclipse-volumetric-cloud-far-plane.md) · [Avaritia 验证](compat/avaritia.md)

优先修复深度 mipmap 的原生崩溃。sampler 别名和 compute 链接各有完整失败输入，可以并行处理。随后验证纹理格式、体素生成、顶点输入和 compute 读写。群系宏可独立移植。几何着色器（GS）涉及图元执行与拓扑展开，单独实施。MRT 告警最后处理。

## 通用补丁的触发条件与验收

先固定原包的 GLSL 版本、profile、扩展、宏及宿主提供的接口，在对应的 OpenGL 环境编译、链接或执行最小复现。再比较 Actinium 变换后的源码、SPIR-V 和实际绘制或调度绑定，找到第一次偏离预期的环节。只在转换后出现的类型或作用域错误应修正生成器。合法 GL 操作在 SDL 上缺少实现时，应补后端语义。群系常量等宿主接口由提供接口的模块补齐。[Khronos OpenGL 与各版本 GLSL 规范](https://registry.khronos.org/OpenGL/)

原包在其声明的语言版本下编译失败时，先尝试提取可重复识别的语法或类型规则，在第一个能够识别该结构的前端阶段改写，再按原 profile 检验。原包能编译、但在某条执行路径读取或输出未定义值时，可以为该结构选定结果，同时保留所有已有明确定义的行为。现有片元颜色初始化就是一个例子：它按 SPIR-V 片元入口、输出存储类别和 `Location` 找到颜色输出，在入口按类型写零，随后 shader 写入的值仍然生效。零值是 Actinium 的兼容约定。源程序在生成 SPIR-V 前就失败的情形，需要在生成模块前修补。若同一结构有多种解释且无法限定适用范围，保留原始诊断，并指出阶段、声明或绑定状态。[片元输出初始化实现](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/shader/FragmentOutputInitializer.java)

生产规则按符号绑定、类型、控制流、资源描述或实际 GL 状态触发。Iris／OptiFine 约定的内建名称可以参与识别，同时核对阶段、存储类别和声明类型。包名、版本、ZIP 路径、源码哈希、包私有变量名、程序编号和画面特征只用于定位和实机回归。

每条规则用三种输入验收：独立于原包的最小复现，改私有名称或布局后语义相同的变体，以及外观相近但不应触发的对照。编译修复检查生成代码、链接接口与实际绑定。影响渲染或计算结果的修复增加 GPU 读回，在规范定义结果时与 OpenGL 对照，在规范允许多种结果时检查已声明的兼容约定及原有有效路径。最后用下列原包场景复测。

## iterationT 的阴影深度 mipmap 崩溃

11:19 的 `debug-4.log.gz` 记录 2048² 纹理扩至 12 级后触发 SDL 用途断言；`hs_err_pid13152.log` 的调用栈经过 `ShadowRenderer.generateMipmaps`。iterationT 3.2.0 在主世界和末地为 `shadowtex0` 请求 mipmap；默认可变半影做九次采样，当前分辨率读 LOD 2。`shadowtex1` 另作深度比较采样。SDL 3.4.14 的原生生成接口要求纹理同时具有 sampler 和颜色目标用途；深度格式只允许深度目标及采样用途。[显式生成入口](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/SDLGPURenderBackend.java) · [批量上传后的生成入口](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/resource/TextureOps.java) · [SDL 3.4.14 源码，搜索 SDL_GenerateMipmapsForGPUTexture](https://github.com/libsdl-org/SDL/blob/release-3.4.14/src/gpu/SDL_gpu.c)

显式调用和上传后的延迟生成共用一条实现，按 GL 目标、内部格式、基础级、最大级和分配尺寸计算需要更新的层级。为可采样的深度目标实现逐级缩小，将结果写到对应深度 mip。若 SDL 限制同一纹理在该 pass 中同时采样与附加，可用临时纹理隔离前一级读和下一级写。普通 sampler、比较 sampler、FBO 再次附加和读回都应访问该 GL 纹理当前对应级的内容。对于深度／模板组合格式，还应按实际选取的分量验证模板读取和附件内容。显式生成时更新派生级。关闭自动生成后，仅改写基础级应保留上一次生成的派生级，直到再次请求生成或显式写入对应级。[Khronos glGenerateMipmap 参考](https://registry.khronos.org/OpenGL-Refpages/gl4/html/glGenerateMipmap.xhtml) · [现有深度读取 pass](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/pipeline/DepthStencilReadback.java)

离屏样例设置非零基础级和受限最大级，用已知常量深度验证所有生成级的普通采样、比较采样和 FBO 读回，并验证范围外预填的值。再修改基础级，分别在重新生成前后读回。非均匀深度按选定的缩小滤核检查，GL 允许实现选择滤核。原包回归用 2048² 阴影图，连续两帧移动遮挡物，比较 LOD 0、LOD 2 和半影宽度，再验证下界关闭 mipmap、光影重载及缩放。[OpenGL 4.6 核心规范](https://registry.khronos.org/OpenGL/specs/gl/glspec46.core.pdf)

## SEUS 天空和 Chocapic V6 天气的 sampler 别名

SEUS PTGI HRR 2.1 Reforged v5.9 的 `gbuffers_skytextured.fsh` 与 Chocapic13 V6 Extreme、Low 的 `gbuffers_weather.fsh` 均用全局 `sampler2D texture` 采样，再把颜色存进局部 `vec4 tex`。常规转换把 sampler 改名为 `gtexture`；SDL 专用的 `SamplerAliasDeduplicator.applyGroup` 随后按名称查找 `tex`，把局部颜色当作已有的全局 sampler，删掉声明并将采样输入改成局部变量。Angelica `3a3f1dfc` 的该类与 Actinium 内容一致。[别名处理](../shader/src/main/java/net/coderbot/iris/pipeline/transform/SamplerAliasDeduplicator.java) · [已有测试](../src/test/java/net/coderbot/iris/pipeline/transform/SamplerAliasDeduplicatorTest.java)

按全局 uniform 声明、sampler 类型和引用作用域决定合并。当前名称被局部变量或形参遮蔽时，保留可绑定的原别名，或在所有参与阶段一致选用无冲突的已有别名，仅改引用该 uniform 的节点。覆盖两个真全局别名、同名局部变量、函数形参和跨阶段绑定。离线对照中，三份失败输出均报 `tex: undeclared identifier`；恢复 `gtexture` 声明和采样输入后，三份均能编译成 SPIR-V。实施后应让三个原包直接走完整变换、链接，然后以 SEUS 日月天空、Chocapic 雨雪的纹理采样验收。

## iterationRP 的计算程序链接和 RG16

`deferred.csh` 引入的 `SkyImage_CS.glsl` 只声明一个可写 image `img_skyBox2D`，没有显式 `layout(binding=8)`。实例 SPIR-V 中默认 UBO 在 binding 0，七个 sampler 占 1–7，shaderc 将 image 自动排在 8。SDL 重排后它已位于 set 1 binding 0，链接器仍拿重排前的 8 检查 GL image unit 上限。按实际资源分类离线重排后通过 `spirv-val --target-env vulkan1.0`。整个包配置中可用的 image 总数与本次单程序资源数分别统计。[SPIR-V 重排和校验](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/shader/ShaderManager.java) · [Iris 逐程序绑定](../shader/src/main/java/net/coderbot/iris/gl/program/ProgramImages.java)

1. 区分 GLSL 声明的初始 GL image unit、运行时按名设置的 unit，以及 SDL 描述符编号。保留显式 GLSL 绑定，未显式声明的 image 初始 unit 为 0。链接时检查每类实际资源的数量，绑定时检查最终 GL unit。SDL 3.4.14 的 compute 限额分别为 16 个 sampler、8 个只读 storage texture、8 个可写 storage texture，本例落在限额内。覆盖自动编号、显式非零 unit、运行时改绑和真正超量的输入。
2. 链接成功后核对天空历史。记录 sampler 和 image 指向的存储、mip 与层范围，结合实际访问坐标、采样滤波范围、dispatch 边界和 memory barrier 判断数据依赖。跨 pass 的写后读按 GL 可见性要求安排同步。同一 dispatch 有序的原地读写应保留其可见性；只有能证明所有相关读取都应观察调度前内容时，才用快照模拟。跨 invocation 无序读写同一纹素且缺少同步时，先用最小样例确认竞争；若能限定一类未定义的输入，再为该类定义可验收的确定结果。保留合法原地更新、不同 mip／层和两个独立纹理作对照。最后读回两帧天空混合值，确认该包实际触发哪种情况。[SDL compute pass 的并行访问约束](https://wiki.libsdl.org/SDL3/SDL_BeginGPUComputePass)
3. `0x822c` 属于该包的 `img_rtwWarp1D`，外部输入为 `RG/UNSIGNED_SHORT`，shader 声明 `rg16`。按内部格式将 `GL_RG16` 映射为 `R16G16_UNORM`，按实际外部类型和 pixel store 参数转换上传与读回，并查询所需采样、存储用途的设备支持。用两个不同通道的相邻 16 位归一化值分别做上传、image 写入和采样读回。资源命名和 GL unit 可变。此项与本例的链接失败独立验收。[纹理格式映射](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/resource/ResourceManager.java)

## Photon 的大气散射纹理和画面偏色

13:20:45 的截图对应 Photon v1.3b，天空有粉紫和青色弧带，地面也偏粉。该包 `shaders.properties:347` 将 `image/atmosphere/scattering.dat` 绑定到 deferred 阶段的 `depthtex0`，声明为 32×64×32 的 `RGB16F` 三维纹理。原文件 393216 字节，每纹素三个半精度浮点数。实例日志在加载该包时报告 `0x881b` 未映射。本地 SDL 纹理映射和上传必须同时处理这个格式。[原始纹理加载](../shader/src/main/java/net/coderbot/iris/pipeline/CustomTextureManager.java) · [SDL 格式映射](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/resource/ResourceManager.java) · [上传转换](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/resource/PixelOps.java)

建议用 `R16G16B16A16_FLOAT` 承载 GL 的 `RGB16F`。由内部格式、外部格式和类型决定通道转换；按 pixel store 的对齐、行长、图像高度和偏移定位源数据。RGB 半浮点输入可直接保留三个分量的位值。GL 侧保留三通道格式，采样缺省 alpha 为 1；清除、附件写入和子区域更新后也要满足该语义。按请求的外部格式、类型和 pack 状态读回。离屏输入覆盖带填充的行、非零切片偏移及局部更新。原始查找表从零开始的坐标 `(16,32,16)` 对应 RGB `(0.00511932373046875, 0.003284454345703125, 0.0008387565612792969)`。先验证每层读回，再固定世界时间和视角比较天空合成前后的颜色。

当前后端对未映射格式分配 `R8G8B8A8_UNORM`，上传路径保留 RGB 半浮点字节，导致 SDL 按每纹素 4 字节读取原本的 6 字节数据。原表位置 `(16,32,17)` 的 RGB 约为 `(0.00637, 0.00439, 0.00138)`；按当前格式和跨度解码得到 `(0.612, 0.102, 0.604)`。生成的天空程序确实通过 `sampler3D customtex0` 读取这张表。单变量对照可先在光影包测试副本中只把该表展开成 RGBA16F，比较 deferred 天空输出 `colortex4`。随后单独验证也请求 `RGB16F` 的雾散射 `colortex7` 和云历史 `colortex12`，用大于 1 的值检查高动态范围写入、采样和下一帧读取。

## Photon 的独立体素化错误

原包 `program/shadow.vsh` 把 `at_midBlock` 声明为 `vec3`，用 `position.xyz + at_midBlock / 64` 计算体素位置。生成 `shadow_voxelization.csh` 时，`RwImageStoreExtractor` 固定把该属性解码为 `vec4`。完整失败源码在离线编译器中复现 `vec3 + vec4` 错误；将生成声明和解码改为 `vec3` 后通过。[体素属性表](../shader/src/main/java/net/coderbot/iris/pipeline/transform/RwImageStoreExtractor.java)

生成器按当前绘制布局取得属性的偏移、步幅、存储类型、分量数及归一化方式，再按原 VS 输入类型生成解码表达式。以同一顶点的 VS 输入为对照，检查三分量消费、显式读取第四分量，以及同一属性处于不同偏移和步幅的布局。本例 48 字节布局在第四字节携带光照，可验证四分量输入的读值；三分量输入应产生合法的 `vec3` 表达式。最后检查有色光源附近的 `voxel_img` 内容与间接光。本次对照的 Angelica 仍有相同的属性表和纹理格式缺项。

## MakeUp 和 Sildur 的顶点输入

MakeUp 9.5g 的 `blockEntityId` 是顶点整型输入，包用它识别末地传送门。现有 `EntityPatcher` 处理 uniform，遗漏这种声明。`gbuffers_block` 和 `gbuffers_entities` 的 CUBE 变体让 `blockEntityId` 与 `iris_Vertex` 同占位置 0，实例确认程序 952 因类型不符跳过绘制。TEMPLATE_ATLAS 变体还报告中点纹理坐标无空槽。Sildur v2.02 Extreme 的 `gbuffers_textured`、`gbuffers_water`、`shadow` 则因显式输入已在位置 15，预处理器从 16 继续分配而报警；本轮相应程序都成功链接。[实体属性变换](../shader/src/main/java/net/coderbot/iris/pipeline/transform/EntityPatcher.java) · [预处理位置分配](../glsm/src/main/java/com/gtnewhorizons/angelica/glsm/shader/GlslVulkanPreprocess.java) · [链接位置分配](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/shader/ShaderManager.java)

对宿主内建 `blockEntityId`，按声明的阶段、类型和存储类别绑定。顶点整型输入从该绘制已有的 `iris_entityInfo.y` 取值，覆盖普通与实例绘制；同名局部变量按其作用域保留。位置分配遵循显式 location 和 API 名称绑定的优先级，考虑活跃矩阵和数组占据的连续槽，在设备支持的区间内找空位。预处理与链接使用一致的分配规则，确实超额时报告程序、活跃输入与所需位置。用稀疏显式槽位和所有槽位已占满的两个输入分别验证。原包回归覆盖 MakeUp 末地传送门和实体的普通、CUBE、TEMPLATE_ATLAS 路径，以及 Sildur 的纹理、水面和阴影。

## Eclipse LPV 与水波计算被跳过

本次日志中的程序 68 对应 LPV 的 `prepare`，70 和 72 对应 `prepare1`、`prepare2`，后两者交替读写 `waveSim` 与 `waveSim2`。Iris 以 `GL_READ_WRITE` 绑定，SDL 将用途提升为 `0x23`，其中只有 compute 写入用途。反射到只读 image 的绑定点要求 `COMPUTE_STORAGE_READ`，三个计算程序都在 dispatch 前退出。[Iris 绑定](../shader/src/main/java/net/coderbot/iris/gl/image/ImageBinding.java) · [计算绑定](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/compute/ComputeBinder.java)

在开始或复用 compute pass 前，按 shader 实际访问与 GL 绑定允许的访问模式检查用法，汇总每个底层纹理需要的 SDL 用途。调用 `ensureTextureUsage` 时保留已有数据，取得新的 native handle 后再构造绑定。跨 pass 交替读写需要两种用途，并在相依的 dispatch 之间正确结束 pass、处理可见性。同一 dispatch 内的访问按前述 mip、层和访问顺序规则判断。验收先用两张任意命名的纹理做两次交替读写，读回第二次传播的已知值，再确认实例的三个 dispatch 都提交，水波传播和 LPV 光源变化均可观察。[纹理提升及复制](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/resource/ResourceManager.java)

## Solas、Eclipse 和 SEUS 的群系与降水判断

Solas V3.7b 的 `shaders.properties:169–180` 有六条自定义 uniform 求值失败。普通沼泽已定义，但同一条 `in(biome, BIOME_SWAMP, BIOME_MANGROVE_SWAMP)` 还引用了缺少的红树林沼泽常量，导致普通沼泽也失去判断。雪地表达式跨四行，补齐第一个报错的 `JAGGED_PEAKS` 后还会遇到后续名称。Eclipse 的 `isDarkForests` 缺 `BIOME_DARK_FOREST`，SEUS 的 `biomeMaySnow` 缺 `PPT_SNOW`。[宏生成](../shader/src/main/java/net/coderbot/iris/gl/shader/StandardMacros.java) · [1.12.2 群系列表](../shader/src/main/java/net/coderbot/iris/uniforms/VanillaBiomeList.java)

1. 从 Angelica `76bf19c8` 中移植 `PPT_NONE=0`、`PPT_RAIN=1`、`PPT_SNOW=2` 三项定义。Actinium 的 `BiomeUniforms.getBiomePrecipitation` 已返回相同值。[运行时降水判定](../shader/src/main/java/net/coderbot/iris/uniforms/BiomeUniforms.java)
2. 按宿主支持的现代原版群系名称目录扩展现有别名表，按 1.12.2 实际注册对象取 ID。例如 `DARK_FOREST → ROOFED_FOREST`、`MUSHROOM_FIELDS → MUSHROOM_ISLAND`、`SPARSE_JUNGLE → JUNGLE_EDGE`、`SNOWY_PLAINS → ICE_PLAINS`、`ICE_SPIKES → MUTATED_ICE_FLATS`。对目录内且 1.12.2 缺少对应对象的群系，沿用独立负值的约定，避开有效群系 ID 和空世界的值。目录外的拼写错误保留原有诊断。用一条未被这些包引用的合法名称和一条拼错的名称验证识别范围。
3. 将三个包的实际表达式交给 properties 预处理和自定义 uniform 求值器。普通沼泽和蘑菇岛应分别命中对应判断，平原应不命中；开启雪地条件后检查 SEUS 的 `biomeMaySnow`，并给 `smooth` 留出过渡时间。Eclipse 屋顶森林及 Solas 丛林、雪地分别复核。此项修复不依赖 SDL，OpenGL 也应复测。

## Geometry shader 的等价实现

SDL 图形管线只安装 VS 和 FS。当前链接器接受带 GS 的程序并记录忽略警告，Angelica 对照版本有相同行为。先按链接后的接口及运行时拓扑识别可直接连接的中转阶段。只有输出图元、顶点顺序和位置、插值、`flat` 值的来源及其他可观察行为一致，且没有存储副作用时，才可消除该 GS。用形似中转但修改一个 `flat` 值的程序作反例，检查共享索引时不同图元仍能得到各自的值。[程序链接](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/shader/ShaderManager.java)

其余程序按声明的输入拓扑组装顶点，为每个图元执行原 GS 逻辑。按每次 `EmitVertex` 时的输出值和 `EndPrimitive` 的边界生成顶点与绘制拓扑，保留图元间的条带分隔、绕序、provoking vertex 和存储副作用。在消费结果的绘制或 dispatch 前完成必要的同步。现有重放代码可提供顶点输入，拓扑展开还需取得索引、实例与图元边界。无法实现某项必需能力时，在链接或建管线阶段报告缺少的能力和程序阶段。[重放入口](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/compute/VertexWriteReplayer.java)

| 回归样本 | 需要验证的通用能力 | 实机对照 |
| --- | --- | --- |
| Eclipse 地形 | 默认变体从第 0 个输入顶点取 `flat` 值。启用草的变体可展开至 12、18 或 24 个顶点，覆盖可变输出数及条带边界。 | 同一地块比较光照、材质 ID、法线和草叶数量。 |
| Eclipse 信标 | 图元内比较三个顶点，再按条件执行 image 写入。检查存储位置、执行次数和后续 pass 的可见性。 | 比较染色信标位置、透明度和周围的光照。 |
| iterationT 地形 | 自动档根据三条边的 UV 和视空间边长生成逐图元 `flat` 值，覆盖共享顶点且相邻图元结果不同的情形。 | 换两种分辨率的资源包，斜视同一地形比较纹理采样。 |
| iterationT 天空 | 按每个三角形的 U 跨度生成 `flat` 值。同一次绘制放入跨越阈值与未跨越阈值的两个三角形，验证各自的片元结果。 | 比较日、月、自定义天空盒及应丢弃的片元。 |

## Photon 的 MRT 告警

实体、蜘蛛眼、手部和地形程序共六条告警。当前配置的 `gbuffers_all_solid.fsh` 声明第二个输出，但预处理保留的是 `RENDERTARGETS: 1`，包未写第二个输出。FBO 内的 location 0 对应包的 `colortex1`。片元输出初始化补写了零，导致诊断报告单附件丢弃 location 1。此配置的附件映射符合包声明。[附件映射](../shader/src/main/java/net/coderbot/iris/rendertarget/RenderTargets.java) · [输出初始化](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/shader/FragmentOutputInitializer.java) · [管线诊断](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/pipeline/PipelineCache.java)

按绘制时的 GL draw-buffer 路由核对片元输出 location、FBO 颜色附件和 SDL 目标槽。GL 路由为 `GL_NONE` 的输出允许丢弃，即使原 shader 显式写了该位置也属正常。仅当 GL 需要写到有效附件、而 SDL 漏绑或错绑时报告路由错误。若诊断需要区分声明与写入，在补零前记录原模块中可能写入的位置，并保留后端插入写入的来源。离屏用例覆盖显式写入被禁用的槽、带空槽的非连续路由和多附件不同颜色读回。原包默认配置验证单附件；启用 `NORMAL_MAPPING` 或 `SPECULAR_MAPPING` 并请求 `RENDERTARGETS: 1,2` 后，验证 location 1 实际写入 `colortex2`。[OpenGL glDrawBuffers 参考](https://registry.khronos.org/OpenGL-Refpages/gl4/html/glDrawBuffers.xhtml)

## 本次实例证据

- 12 月 4 日 13:18–13:23 的 `logs/latest.log`：1115–1117 行为 Eclipse 三次跳过计算，1609–1612 行为 iterationRP 链接失败，2886–2935 行为 MakeUp 属性冲突和跳过绘制，3191、4060–4064、4143 行分别为 Photon 的格式、体素编译、颜色输出诊断，5016–5027 行为 SEUS 天空编译错误，5173–5382 行为 Solas 六个群系表达式，6733 行起为 Sildur 顶点位置告警。
- `shaderc_failures` 目录的 `001_shader1764_kind0x1.glsl` 为 SEUS 天空，`001_shader788_kind0x1.glsl`、`002_shader880_kind0x1.glsl` 为 Chocapic V6 天气，`000_shader1308_kind0x2.glsl` 为 Photon 体素计算。Photon 画面对照为 `screenshots/2026-12-04_13.20.45.png`。
- iterationT 的故障发生在当天较早一轮。其证据为 `logs/debug-4.log.gz` 中 11:19 的 SDL 断言，以及 `hs_err_pid13152.log` 第 37 行起的原生调用栈。
