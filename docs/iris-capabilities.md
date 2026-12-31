# Iris 1.12.5 光影兼容性

2026 年 12 月 30 日，Actinium `feat/iris-1.12.5` 在 Minecraft 1.12.2 上补齐了基线缺少的 20 个内置 uniform，分开选择地形、阴影和闪电程序，并将场景颜色纹理扩展到 `colortex31`。用 56 个光影包逐文件对照正式版，四类解析结果全部一致。游戏画面与帧时间仍待实测。

2026 年 12 月 29 日，对照 Actinium `44661ae04`（与 `0900f5d33` 文件内容相同）和 [Iris 1.12.5 Fabric，Minecraft 26.4.1](https://modrinth.com/mod/iris/version/nBF8yX1c)。发布包按 [Modrinth 元数据](https://api.modrinth.com/v2/version/nBF8yX1c) 校验 SHA-512，再用 `javap` 核对接口。上游 [26.4](https://github.com/IrisShaders/Iris/tree/1f750a2be1b1605d0c17eee9e01f8950069ce77a) 与 [26.3-new](https://github.com/IrisShaders/Iris/tree/a396565ebed5bf46c8156c64a720a7b0e5526dc6) 各有独立改动，正式版已包含后者的粒子 ID、实时调节状态和 DH 云层标记。

## 光影包接口

[功能标志](../shader/src/main/java/net/coderbot/iris/features/FeatureFlags.java)覆盖正式版的 [13 项声明](https://github.com/IrisShaders/Iris/blob/1f750a2be1b1605d0c17eee9e01f8950069ce77a/common/src/main/java/net/irisshaders/iris/features/FeatureFlags.java#L10-L24)，可用性取决于所选后端和设备。六组程序为 `setup`、`begin`、`shadowcomp`、`prepare`、`deferred`、`composite`。

| 范围 | 当前行为 |
|---|---|
| [地形与闪电](../shader/src/main/java/net/coderbot/iris/shaderpack/loading/ProgramId.java) | 分别选择 `gbuffers_terrain_solid`、`gbuffers_terrain_cutout`、`shadow_solid`、`shadow_cutout`。缺少专用文件时使用通用地形或阴影程序。闪电使用 `gbuffers_lightning` 和 `shadow_lightning`，缺省时回到各自的实体程序。 |
| [颜色与深度](../shader/src/main/java/net/coderbot/iris/rendertarget/RenderTargets.java) | 按需创建 0 至 31 号颜色纹理，只清除已分配的颜色附件。单次绘制的输出数受设备限制。根据已链接的采样器和跨帧依赖决定是否复制世界与阴影深度。 |
| 着色器输入 | 地形和全屏程序支持 GLSL Core Profile 的 `vaPosition`、`vaUV0` 与矩阵。保留传统输入及仅提供片元文件的光影包。实体绘制提供叠加纹理，物品和盔甲支持 `mc_hasGlint()`、`mc_sampleGlint()` 和可调的 `glintAlpha`。 |
| [输出色域](../shader/src/main/java/net/coderbot/iris/postprocess/ColorSpaceConverter.java) | `currentColorSpace` 对应 sRGB、DCI-P3、Display P3、Rec. 2020 和 Adobe RGB。光影包声明 `supportsColorCorrection=true` 时自行校色，其他包由管线转换到所选色域。 |
| [条件编译](../shader/src/main/java/net/coderbot/iris/gl/shader/StandardMacros.java) | 提供 `MAX_COLOR_BUFFERS=32`。启用 `IS_IRIS` 时提供 `IRIS_VERSION=11205`、`IRIS_INLINE_GLINT` 和 `IRIS_REQUIRES_SEPARATE_ENTITY_DRAWS`。透明排序、连接纹理、Monocle 和 Vulkan 宏随实际设置与后端变化。 |
| [配置与选项](../shader/src/main/java/net/coderbot/iris/shaderpack/ShaderProperties.java) | `skipAllRendering` 跳过主场景的不透明和镂空区块组以及可见实体。选项支持 `voxelDistance`、`shadowcolor2` 到 `shadowcolor7` 的 mipmap 与过滤常量。`bufferObject.N` 按 64 位解析，分配前检查设备上限。 |
| 曲面细分 | 地形、水面、阴影、实体、DH 和全屏绘制可使用 `.tcs`、`.tes`。OpenGL 提交补丁图元，SDL GPU 在支持 SPIR-V、DXIL 或 DXBC 的设备上通过计算着色器生成图元。 |

| 新增输入 | uniform |
|---|---|
| [玩家和选中方块](../shader/src/main/java/net/coderbot/iris/uniforms/IrisExclusiveUniforms.java) | `isElytraFlying`、`currentPlayerArmor`、`maxPlayerArmor`、`playerLookVector`、`playerBodyVector`、`currentSelectedBlockId`、`currentSelectedBlockPos` |
| 世界和区块 | `seaLevel`、`logicalHeightLimit`、`chunkFadeTimeInv` |
| [双手光源](../shader/src/main/java/net/coderbot/iris/uniforms/IdMapUniforms.java) | `heldBlockLightColor`、`heldBlockLightColor2` |
| [本地日期与时间](../shader/src/main/java/net/coderbot/iris/uniforms/SystemTimeUniforms.java) | `currentDate`、`currentTime`、`currentYearTime` |
| 资源与实时选项 | `textureReloadCount`、`isChangingRealtimeSetting` |
| [末地闪光](../shader/src/main/java/net/coderbot/iris/uniforms/EndFlash.java) | `endFlashIntensity`、`previousEndFlashIntensity`、`endFlashPosition`。1.12.2 客户端按世界时钟重建闪光，`endFlashShadows` 使用同一方向。 |

`currentPlayerAir` 按剩余空气与最大空气之比计算，剩余 150/300 时为 0.5，耗尽时为 0。`isRightHanded` 读取主手设置，阴影地形的 `mc_chunkFade` 为 `-1`。末地没有天空光，`hasCeiling` 与 `hasSkylight` 分开判断。

## 移植群系

[VanillaBiomeList](../shader/src/main/java/net/coderbot/iris/uniforms/VanillaBiomeList.java) 在当前 Forge 注册表中匹配新版群系。以 `BIOME_MEADOW` 为例，优先采用 `minecraft:meadow` 的注册 ID，其次查找其他命名空间的 `meadow`。多个模组注册同名路径时取最小 ID，全部匹配失败才写入 `-1`。新版群系名称模式下，同名群系的 `biome` 值与宏一致。旧版模式保留各自的实际 ID。

存档或服务器重映射后，宏值发生变化时重新加载光影包。[群系分类](../shader/src/main/java/net/coderbot/iris/uniforms/BiomeUniforms.java)优先采用模组登记的 `BiomeDictionary` 类型，再按类、名称和属性推断。注册表测试中，`cavesnotcliffs:meadow` 匹配到 45，缺少的 `BIOME_BASALT_DELTAS` 为 `-1`。`nb:crimson_forest` 经历 40 → 41 → 40 时，宏和 uniform 同步变化。记录见 `build/iris-upgrade/biome-research/remap-fixed.log`。

## 版本与后端差异

- [Iris API v0.4 适配](../shader/src/main/java/net/coderbot/iris/apiimpl/IrisApiV0Impl.java)提供光影设置界面、文字顶点写入、太阳轨迹角度、阴影回调、多后端和深度方向查询。1.12.2 的主场景和阴影程序绑定使用 `RenderLayer`，依赖新版 `RenderPipeline` 的模组需要调整调用。OpenGL 和 SDL GPU 都向光影包提供正向深度。
- [DH 云层](../shader/src/main/java/net/coderbot/iris/compat/dh/IrisGenericRenderProgram.java)绘制期间将 `renderStage` 切换到 `MC_RENDER_STAGE_CLOUDS`。2026 年 12 月 27 日[开发分支新增的 DH 输入](https://github.com/IrisShaders/Iris/blob/1f750a2be1b1605d0c17eee9e01f8950069ce77a/common/src/main/java/net/irisshaders/iris/compat/dh/IrisDhRenderDefinition.java#L36-L86)包括 `dhBlockId`、`dhModelUv`、`dhIsBlockModel`、`dhRenderPass`、`dhWaterAverageColor`、`DISTANT_HORIZONS_EXTENDED_DATA` 和 `DH_RENDER_PASS_*`。这些输入晚于 1.12.5 正式版，本分支尚未提供。
- [Voxy 源码预处理](../shader/src/main/java/net/coderbot/iris/shaderpack/ShaderPack.java)按维度读取 `voxy.json` 和相关着色器，注入实时选项并转换布尔表达式。实际远景绘制需要独立的 Voxy 客户端实现。
- SDL GPU 支持顶点阶段的图像与 SSBO 写入、全屏后处理的写后读及原子返回值。四顶点全屏绘制需要保存结果时，占用一个可写 SSBO 和绑定点 16。顶点与片元访问重叠的存储区域时，先保存四个顶点的位置和插值数据，再计算片元。各阶段的独立写入保留原有绘制顺序。
- [全屏采样](../shader/src/main/java/net/coderbot/iris/pipeline/transform/FragmentGradients.java)按同一三角形内相邻像素的坐标差选择 mip 层，支持 `texture`、`textureOffset` 和偏置。仅供颜色输出使用的锐化等运算留在原片元程序。需要在计算阶段使用投影采样或含副作用的坐标时，光影包需指定 `textureGrad` 或 `textureLod`。
- SDL GPU 的全屏存储重放要求原四顶点三角形带。几何或细分阶段改变覆盖范围、片元结果依赖 `gl_SampleID`、显式屏幕导数或 `early_fragment_tests` 时，变换会报告错误。一般场景中的任意片元存储写入仍受光栅覆盖限制。[同像素非负水深的 `imageAtomicMin`](../glsm/src/main/java/com/gtnewhorizons/angelica/glsm/shader/FragmentDepthMinimum.java) 可对二维 R32F 目标使用最小值混合。

## 解析对照与性能

`build/iris-upgrade/compare125/final32.log` 记录了 56 个 ZIP 中 12,665 份源码、924,710 行的逐文件比对。Iris 1.12.5 正式 JAR 和 Actinium 在四项检查中均为 `diffFiles=0`。选项统计包括布尔与字符串选项、宏引用和诊断。

正式版与 Actinium 使用同一份 [PackParserBenchmark](../src/jmh/java/com/dhj/actinium/shader/benchmark/PackParserBenchmark.java)，仅替换解析器的包名。每次操作处理整批源码，解压和分行在计时前完成。JMH 1.37、JDK 25.0.4.1，JVM 参数为 `-XX:ActiveProcessorCount=6 -Xms1536m -Xmx2g`。单线程，两次独立 JVM 运行，每次预热 4 轮、测量 6 轮，每轮 1 秒。表中时间采用 JMH 的均值和误差，分配量取 `gc.alloc.rate.norm` 并四舍五入到字节。

| 解析项目 | 对照记录数 | Iris 1.12.5 毫秒/批 | Actinium 毫秒/批 | Iris 字节/批 | Actinium 字节/批 |
|---|---:|---:|---:|---:|---:|
| 常量指令 | 10,205 | 83.713 ± 2.784 | 10.735 ± 1.365 | 104,257,417 | 10,607,179 |
| `#include` | 17,357 | 33.915 ± 1.458 | 26.782 ± 1.905 | 91,033,066 | 8,918,513 |
| 选项 | 66,964 | 56.592 ± 2.307 | 57.307 ± 9.562 | 123,623,991 | 67,619,217 |
| `DRAWBUFFERS` 与 `RENDERTARGETS` | 2,218 | 73.938 ± 3.503 | 8.945 ± 0.656 | 23,915,774 | 1,108,319 |

常量、引用和绘制目标指令的平均解析耗时降低，选项耗时接近，四项分配量均降低。本次测试的本地原始日志位于 `build/iris-upgrade/compare125/` 下的 `jmh-official/output.log` 和 `jmh-final-actinium/output.log`。将相同 ZIP 放入 `run/client/shaderpacks/` 后，可用以下命令复测 Actinium。

```bash
./gradlew numericBenchmark --no-daemon -Pjmhargs='PackParserBenchmark.* -f 2 -t 1 -wi 4 -i 6 -w 1s -r 1s -prof gc'
```

## 渲染开销与日志

[RenderTargetsAllocationGLTest](../src/glIntegrationTest/java/net/coderbot/iris/rendertarget/RenderTargetsAllocationGLTest.java) 在 RTX 5070 Laptop 上对照了旧版 Actinium 预分配 16 组颜色纹理的策略和当前按需分配策略。用例采样两个目标并写入第三个目标。1280 × 720 下，RGBA8 主、副纹理合计由 32 张降至 6 张，基础层像素数据由 112.5 MiB 降至 21.09 MiB，减少 81.25%。每帧清除次数从 8 降至 4。缩放到 640 × 360 时复用全部 6 张纹理，切换光影包时全部释放。

内联附魔绘制的 Java 分配记录见 `build/iris-upgrade/glint/glint-allocation.log`。在 JDK 25 默认逃逸分析下，每项预热和测量各 40 万次。盾牌回调从每次 24 字节降到 0，两条盔甲回调从每次 48 字节降到 0。物品和鞘翅在两次测量中均为 0。该用例只测回调分配，绘制和驱动开销另计。

以下摘录来自 `build/iris-upgrade/04-allocation.log`、`build/iris-upgrade/resume/perf.log` 和 SDL GPU 的 `NativeOpaqueArrayTest`。最后一行记录 6 个独立动态采样器下标引起的函数调用展开数。Vulkan 和 Direct3D 12 生成的调用数一致。

```text
[IrisRenderTargets] driver=NVIDIA GeForce RTX 5070 Laptop GPU/PCIe/SSE2 strategy=eager16 world=1280x720 format=RGBA8 maxDrawBuffers=8 textures=32 level0Texels=29491200 level0Bytes=117964800 fullClearPasses=8 frameClearPasses=8
[IrisRenderTargets] driver=NVIDIA GeForce RTX 5070 Laptop GPU/PCIe/SSE2 strategy=onDemand world=1280x720 format=RGBA8 maxDrawBuffers=8 textures=6 level0Texels=5529600 level0Bytes=22118400 fullClearPasses=4 frameClearPasses=4
[IrisRenderTargets] strategy=onDemand reusedOnResize=6 releasedOnSwitch=6
[IrisCompositePasses] stage=begin slots=100 active=0 skipped=100
[IrisLinkedUniforms] program=11 avoidedActiveUniformQueries=5
[IrisOpaqueArrays] function=shade indexedParameters=6 callsBefore=16777216 callsAfter=1
```

## 离屏验证与游戏内复查

在 OpenGL 4.6、LWJGL 3、RTX 5070 Laptop、驱动 621.47、JDK 25.0.4.1 下，`build/iris-upgrade/pack-pipelines/final27.json` 记录了升级期间的离屏管线构造结果。56 个 ZIP 中 54 个通过全部场景。一个包在解析时失败，其余包的 158 个维度实例中 157 个构造成功。日志共记录 13,520 个程序。另以地形顶点拉取模式检查了 6 个包的主世界，全部通过，见同目录的 `pulling27.json`。

| 未通过的版本 | 原因与处理 |
|---|---|
| `BSL_Edit_Pasquale.zip` | `world-1/gbuffers_skytextured.fsh:17` 使用相对路径，目标文件只存在于光影包根目录。Iris 和 Actinium 都按当前文件目录解析，包作者应改用 `#include "/lib/color/lightColor.glsl"`。 |
| `Eclipse-Shader-Unstable.zip` | 下界顶点程序调用 `lib/sky_gradient.glsl:234`，将 LOD 作为 `texture2D` 的 bias 参数，驱动报告 `C5248`。`8.1` 和 `2026-10-10` 版本已改用 `textureLod`，各自 5 个维度实例全部通过。 |

`9339cb433` 通过 Gradle `check` 和 22 项选定的 GL 集成测试，记录见 `build/iris-upgrade/34-check.log`。后续存储绑定、作用域和采样改动使用定向测试。记录位于 `build/iris-upgrade/probe-final35/`，包括 48 项存储写入、36 项 SDL 变换、3 项全屏回读和 8 项采样测试。

`162f5783e` 修复了 Complementary Reimagined r5.9.3 的 `final` 程序在计算阶段重复处理画面锐化的问题。`8db109b19` 和 `9a55ac060` 进一步区分了局部变量的读写。采样坐标可用作数组下标，也可由颜色函数和存储操作共同读取。通过 `out` 或 `inout` 改写坐标时仍需显式梯度或 LOD。

`9a55ac060` 通过 11 项采样测试。Complementary 的计算程序保留 12 次玩家包围盒写入，片元程序写入次数为 0。该包和 Eclipse 8.1 的 7 个 SPIR-V 模块通过 `spirv-val`，记录见 `build/iris-upgrade/probe-packs38/compiled.log` 和同目录的 `validation.log`。

安装[调试器附属包](debugger-usage.md)，在视频设置的 DEBUG 页启用 `JFR 录制` 或连接 `Tracy 时间线`，重新加载光影包后查看 `logs/latest.log`。

- `[IrisRenderTargets]`、`[IrisShadowTargets]` 记录实际分配的附件、纹理数和清除次数。`[IrisCompositePasses]` 记录各阶段跳过的空程序槽数。
- 在分析器中按 `iris.depthtex1`、`iris.depthtex2` 和 `iris.shadowtex1` 查找深度复制计数。`.copied` 与 `.skipped` 分别记录执行和跳过的次数。
- `[IrisAttributeTransforms]` 记录变换请求、提交和复用次数，`[IrisLinkedUniforms]` 记录省去的查询次数。`[IrisLightning]` 记录闪电程序的源码选择。
- SDL GPU 的 `[IrisGeometry]`、`[IrisOpaqueArrays]`、`[IrisFragmentResults]` 需要在渲染现场抓取中选中状态快照并开始连续记录。重新加载光影包后复现场景，分别检查缓冲复制命令数、生成的函数调用数和片元输出缓冲大小。

游戏内复查时固定分辨率、渲染距离和光影预设。用 Photon v1.3b 对照不透明方块与树叶的阴影，用 Complementary Reimagined r5.9.3 观察雷暴闪电和附魔盔甲，用 Eclipse 8.1 在生存模式启用 `DROWNING_EFFECT` 后潜水。安装群系移植模组时进入其注册的群系，切换存档后复查宏与 `biome` 的匹配。实测后将画面结果与帧时间记入[兼容性矩阵](compatibility-matrix.md#光影包)。
