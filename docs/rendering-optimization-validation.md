# 渲染优化实施与验证记录

更新于 2026-12-01。当前实例安装包为 `Actinium-beta-0.1.1-render-cleanup.jar`，SHA-256 以 `c69e3029` 开头，完整 `check build`、GL 64 项与 Vulkan 30 项原生检查通过。重复操作清理与新 GL 调用栈见本页末尾和 [热点复核](rendering-hotspot-audit.md)。`b59b7b3b` 的四组合正式 FPS 对照与更早产物的结果分别保留在原章节。此前模型提交范围候选 `8d687093` 相对 `d6c0a083` 的八轮结果为 OpenGL +4.30%、SDL Vulkan -3.66%。

首轮增量起点为已优化的 beta-0.1.1：TEMPLATE/CUBE、retained mesh、实体 atlas、字体 VBO、物品缓存与 streaming/ring 已经生效。原项目的整套优化对原版比较包含这些几何复用与批处理收益；完整帧对照测量在既有优化上继续删除的 CPU 工作、复制和分配。原项目历史 FPS 示例对应其版本、设备和场景，各轮统计分别对应其参考与候选产物。

## 前轮已验收的改动

| 实现位置 | 行为变化 | 已有验证依据 |
| --- | --- | --- |
| `GLSMMatrices` | `translate(0, 0, 0)` 与 `scale(1, 1, 1)` 直接返回，省去恒等操作的矩阵更新及后续 generation 变化 | `GLSMMatricesIdentityGLTest` 检查恒等操作、正常变换和矩阵状态 |
| 掉落物与快速物品缓存 | 同次调用采样六方向与 null 共七组 quads，格式检查、展平和冷 glint 复用采样；提前完成无需 quads 的资格判断，tint 直接写入展平结果 | 掉落物、glint、tint、快速物品缓存及拒绝路径的组件回归 |
| `BufferBuilder` / `SharedVertexLayout.PackedVertices` | 即时调用借用可复用的 packed storage，`reset` 结束借用期限；`getRawBuffer` 的自有数组语义保持，跨调用保留的数据复制后保存 | `PackedVerticesTest` 检查重用、格式切换、扩容、自有数组与借用数组交互、保留数据和失败后重试；JFR 复测对应分配栈 |
| GLSM `EventBus.post` | 对局部 immutable listener snapshot 按索引派发，删除每次派发的 iterator 分配 | 三项行为测试检查注册顺序与重复 listener、派发期间新增 listener 的可见时机、异常传播及停止后续回调 |
| 自动会话与采样 | 启动后进入最近本地世界，world/player 就绪后暖机、截图、有限时长采样、生成逐帧 CSV 并正常退出 | 时间线、采样容器和自动入口测试；真实 LunaLauncher 客户端会话已生成截图、CSV 与退出记录 |

自动会话设置位于 `SodiumGameOptions.debug`，GUI 修改后提示重启。默认 `autoEnterRecentWorld=false`、`benchmarkDurationSeconds=0`，暖机默认 30 秒。采样通过复用的 primitive 缓冲保存相邻 `RenderTickEvent.END` 的纳秒间隔，结束后集中写入 CSV。截图在采样开始前完成。长期诊断沿现有 GUI 设置启用。

前轮集中实现如下，统一检查由 `bulk-build.log` 记录：

| 领域与实现位置 | 已完成的实现范围 |
| --- | --- |
| `ModelPartBatcher`、`EntityMaterials`、`DrawState`、`GLSMTextures` | 当次提交共用一个 `GLContextState`，按实际有效状态读取材质、纹理、光照和裁剪条件 |
| `InstancedTemplateRenderer`、`InstanceRing`、`PersistentStreamingBuffer` | TEMPLATE/CUBE gather 直接写已有 mapped 范围，再执行 commit；持久能力、staging/orphan 选择与 fence 回收沿原路径 |
| `VertexTransform`、`SegmentedBufferBuilder` | 常用 batch 格式融合变换与 native 输出，连续相同 packed normal 复用变换结果，分段批次共用该实现 |
| `TessellatorStreamingDrawer` | 16 种默认 canonical 格式直接 pack，custom 与 `LIGHTF` 使用原 generic writer |
| `FastVertexLayout` | 格式构建时预选 `VertexWriter[]`，绘制时读取格式拥有的 writer 数组 |
| `ShadowBlockSampling`、`MixinRenderEntityShadowBatch`、`TesrLightCache` | 复用 below 坐标和已有光照 int，读取 provider 亮度表；本帧相同位置共用 shadow 方块状态与光照，沿现有帧和世界生命周期清理 |
| `WeatherRenderer` | 原版 rain/snow 重建单遍生成，一次 CPU compact 后一次 GPU upload；保留材质分区和原 draw 顺序 |
| 地形提交 | 每层共用一份矩阵，在需要矩阵与后续准备之前判断 pending |
| `FontProvider`、MC/Unicode provider、字体 renderer | MC LUT 或 Unicode width byte 各读取一次生成 glyph metrics；API default 继续支持自定义 provider |
| GUI | 同一帧共用 scale 计算结果 |
| SDL GPU | 同次 clear 共用 transfer，同次 VBO rebind 复用 native handle，融合 unpack 与 swizzle 转换 |
| `GLSMVertexInput` | 同值 VAO 绑定跳过重复 native 调用，保留 bypass、display list 与默认 VAO 规则，审查和 native 回归已通过 |

以上实现已通过统一检查，完整客户端使用整包候选。`GLSMBuffers` 继续沿原绑定实现，其 pack/unpack 临时 native bind 与 logical cache 的访问规则保留。模板实例列数据继续供 retained、分组与重放使用；CUBE/TEMPLATE 新布局、共享 pose、compute、MDI、SDL 原生实例提交扩展和扩展外部 API 仍属于后续设计。`ShaderRegressionDebug` 沿用基线实现。

## 产物与运行环境

实验资料根目录为 `D:/gradle/actinium-implementation-20261129`。研究基线 commit 为 `8c2a80f17948d5e1c673c5b0b5e59a756f26051e`。参考 Jar 从该基线加入同样的自动会话与采样入口，用于与生产优化候选配对。

| 产物 | 路径 | SHA-256 |
| --- | --- | --- |
| 原始基线 Jar | `baseline-instance-snapshot/Actinium-beta-0.1.1-8c2a80f1.jar` | `cb42dbe57d1715932b60ae6c76a79c2c40c03a9e99e3b2de27ed87ea2ef13c95` |
| 早期参考 Jar，基线加采样入口 | `reference-gl-profile-1920/actinium.jar` | `083e38f5421b42e65d5aec117dce3d712495df7f5d768968544ae085ffea747a` |
| v3 共通优化候选，中间测量 | `candidate-v3-final.jar` | `cca79cd664f86f53d8aa54d7a8e541028d045080905f6a3da64247309417d48c` |
| 修正相机的参考 Jar | `reference-fixed-camera.jar` | `e0ed30dd7b68aa8017ede5417becaaaa578933fc263705f9651338bb5b9f75b5` |
| v4 阴影中间包，集中新增实现之前 | `candidate-v4-shadow-sampling.jar` | `d5953d44bfbe2dc482f2201ca34ca651ccf97ca65d5619a173b6a4b65257e370` |
| 前轮已验收整包候选 | `candidate-bulk-final.jar` | `0170b58d3ed60cb43b42ddf6bb0bd70b41f5cffc3f2969cfb543a655609ea4ea` |
| Typed 候选，双后端 ABBA 已完成 | `candidate-unboxed-final.jar` | `a9a6b7c961f1458c3b92daf9d00b0a252aacfb049638d740563e393b3e97b6b3` |

实机为 RTX 4060 Laptop，NVIDIA 驱动 566.26；GL 会话实际创建 OpenGL 4.5。固定显示尺寸为 1920×1051，render distance 12，关闭 shaderpack。场景从 `baseline-instance-snapshot/world` 恢复，约 583 个爬行者；实体创建数、可见数和最终实例数分别记录。采样日志中的相机为 `(-1141.493, 14.118, 1570.933)`，yaw `90.60233°`，pitch `44.84999°`。

完整游戏使用 `D:/LunaLauncherData/instances/outlands测试`，存档目录为 `minecraft/saves/新的世界`。启动命令如下：

```powershell
& 'D:/LunaLauncher/lunalauncher-cli.exe' --dir 'D:/LunaLauncherData' --cli launch 'outlands测试' --wait
```

每次运行保存 manifest、实际 Jar、配置、启动器输出、`latest.log`、截图和 `frames.csv`。参考与候选从同一存档快照启动，诊断会话与各版本无 JFR 配对分别归档。整包候选已与修正相机的参考 Jar 完成 GL 和 SDL Vulkan 配对。

前轮 `final-installation.json` 记录 `0170b58d` 候选已安装到 `D:/LunaLauncherData/instances/outlands测试/minecraft/mods/Actinium-beta-0.1.1-render-candidate.jar`，SHA-256 与上表一致。该轮结束时原配置、`options.txt`、`instance.cfg` 及存档 31 个文件的 hash 均已恢复，计时器对照后已恢复用户原 debug 设置。

候选日志保存在实例的 `minecraft/logs/actinium-benchmarks/final-candidate-gl.log` 与 `final-candidate-vulkan.log`。上述 ABBA 结束时的 `latest.log` 对应参考包 `bulk-vk-a2`；后续诊断按各自归档目录识别。

## 构建与组件回归

| 版本与检查 | 结果 | 记录 |
| --- | --- | --- |
| v2 的完整构建及 OpenGL native 组件回归 | 构建成功；GL 457 项，失败、错误和跳过均为 0 | `candidate-v2-build.log`；`build/test-results/glIntegrationTest` |
| v2 的 SDL GPU native 组件回归 | 9 项，失败、错误和跳过均为 0 | `sdl-gpu/build/test-results/gpuTest` |
| v3 的 `build --no-daemon`，含 `check` | 构建成功；根项目 JUnit 1786 项，失败与错误为 0，跳过 4 项 | `candidate-v3-build.log`；`build/test-results/test` |
| 整包构建与 `check` | `BUILD SUCCESSFUL`，9 分 1 秒 | `bulk-build.log` |
| 整包根项目 JUnit | 1811 项，失败与错误为 0，跳过 4 项 | `bulk-build-summary.json` |
| 整包 GL native | 466 项全部通过 | `bulk-build-summary.json` |
| 整包 SDL CPU | 307 项全部通过 | `bulk-build-summary.json` |
| 整包 SDL GPU native | 14 项全部通过 | `bulk-build-summary.json` |
| 整包 GTNHLib | 22 项全部通过 | `bulk-build-summary.json` |

v2/v3 的测试计数对应各自中间版本和当时生成的 XML。v3 加入 `EventBus` 三项行为测试，并移除了下述 ModelRenderer 试验。整包检查结果已保存到 `bulk-build-summary.json`，对应上表整包 Jar hash；专业审查均已通过。真实客户端记录另按运行目录的 Jar hash 识别。

## 真实客户端诊断

已完成的 GL 诊断使用 30 秒暖机。两次 JFR 会话各采样约 45 秒，保留现有粗粒度计时器。

| 会话目录 | Jar | 采样帧数 / 秒数 | 平均 / median / p95 / p99 帧间隔，ms |
| --- | --- | --- | --- |
| `reference-gl-timed-profile` | 参考 Jar | 8174 / 45.0004 | 5.5053 / 4.9615 / 9.2266 / 10.5214 |
| `candidate-v2-gl-timed-profile` | v2，含随后移除的 ModelRenderer 试验 | 8194 / 45.0011 | 5.4920 / 4.9586 / 9.2295 / 10.3482 |

参考 JFR 对齐窗口约 39.776 秒，`BufferBuilder.actinium$packVertices` 的 `int[]` 有 661 个分配样本，抽样权重合计约 1.37 GB，折合约 190 kB/对齐帧。v2 的对应热分配样本消失，借用 packed storage 已进入 v3 共通优化候选。两次帧间隔接近，帧时间测量继续采用无 JFR 的独立进程配对。

ModelRenderer 的 callback 业务外移试验在真实 JFR 中仍出现 `CallbackInfo` 分配，v2 的 `model-audit.txt` 记录 428 个样本。该试验未获得预期收益，相关生产改动已逐文件移除，v3 继续使用原 ModelRenderer 调用路径。

`diagnostic-gl-entity-batching-off` 使用参考 Jar，单独关闭已有 `performance.enable_entity_batching`，暖机 30 秒、采样 30.0062 秒，得到 3917 帧，平均帧间隔 7.6605 ms、median 7.0370 ms。该会话用于确认已有实体批处理路径的作用，采样未启用 JFR。

实体阴影沿原版 `Render.func_76975_c` 进入现有 draw 包装与 `queueEntityEffect`。参考稳态 JFR 中该方法及其调用占 752/3125 个 execution samples，约 24.06%，包含其子调用。分配栈还指向候选阴影格中的 `BlockPos.down`，抽样权重约 531 MB/39.776 秒。

前轮此热点的实现由每个 `Render` 的 below `MutableBlockPos` 与 `ShadowBlockSampling` 复用光照 int，再通过 `TesrLightCache` 共用本帧相同位置的状态和光照查询，保留原阴影循环及四顶点提交。用户已授权直接使用 provider 亮度表；修改 `World.getLightBrightness` 返回值的模组作为实际测试适配点。

早期 JFR 的 CPU 栈仍包括模型动画与递归、原版阴影的世界查询、GLSM 状态处理、实例提交和 Forge 回调；`CallbackInfo`、方块坐标与名称格式处理还出现分配样本。execution sample 比例描述采样窗口内包含子调用的栈分布，allocation weight 描述抽样权重估计。当前集中实现针对其中的重复状态、采样、打包与复制，整包 CPU 残余和分配变化由后续同条件记录确定。

## 配对与后续场景状态

整包对照使用修正相机的参考 Jar 与 `candidate-bulk-final.jar`，GL 和真实 SDL Vulkan 各执行参考、候选、候选、参考；每次暖机 30 秒，采样约 30 秒，均关闭 JFR。八个 manifest 的 `comparison_eligible=true`，viewport 与 pose 一致，约 579 至 580 个实体实际进入渲染，主体截图确认正常。

| 顺序与会话 | Jar | 帧数 / 秒数 | FPS |
| --- | --- | --- | --- |
| `bulk-gl-a1` | 参考 | 4727 / 30.0040052 | 157.5456 |
| `bulk-gl-b1` | 整包候选 | 7064 / 30.0025823 | 235.4464 |
| `bulk-gl-b2` | 整包候选 | 6667 / 30.0006531 | 222.2285 |
| `bulk-gl-a2` | 参考 | 5342 / 30.0045467 | 178.0397 |
| `bulk-vk-a1` | 参考 | 5232 / 30.0091395 | 174.3469 |
| `bulk-vk-b1` | 整包候选 | 6631 / 30.0029922 | 221.0113 |
| `bulk-vk-b2` | 整包候选 | 6379 / 30.0024765 | 212.6158 |
| `bulk-vk-a2` | 参考 | 5526 / 30.0035462 | 184.1782 |

各后端分别合并两次参考和两次候选的原始帧序列，`bulk-series-summary.json` 记录：

| 组别 | 帧数 / 总秒数 | 平均 / median / p95 / p99 帧间隔，ms | 总帧数 / 总时长换算 FPS |
| --- | --- | --- | --- |
| GL 参考 | 10069 / 60.0085519 | 5.9597 / 5.2305 / 9.1425 / 12.4134 | 167.7928 |
| GL 整包候选 | 13731 / 60.0032354 | 4.3699 / 4.0065 / 7.5903 / 8.5649 | 228.8377 |
| SDL Vulkan 参考 | 10758 / 60.0126857 | 5.5784 / 5.0447 / 9.4915 / 10.5468 | 179.2621 |
| SDL Vulkan 整包候选 | 13010 / 60.0054687 | 4.6123 / 4.1594 / 8.5880 / 9.6863 | 216.8136 |

本次固定场景 GL 整包对照的平均帧间隔减少 26.6761%，FPS 增加 36.3811%；SDL Vulkan 平均帧间隔减少 17.3197%，FPS 增加 20.9478%。

v3 的无 JFR GL 中间测量按参考、候选、候选、参考执行，各暖机 30 秒、采样约 30 秒，使用 `frame-summary.json` 与完整 `frames.csv`：

| 会话目录 | Jar | 帧数 / 秒数 | 平均 / median / p95 / p99 帧间隔，ms | 平均帧间隔换算 FPS |
| --- | --- | --- | --- | --- |
| `gl-a1` | 参考 | 5672 / 30.0054 | 5.2901 / 4.8609 / 8.4241 / 9.4923 | 189.0329 |
| `gl-b1` | v3 | 5877 / 30.0028 | 5.1051 / 4.6394 / 8.2333 / 9.6837 | 195.8819 |
| `gl-b2` | v3 | 5745 / 30.0025 | 5.2224 / 4.6776 / 8.9074 / 10.1014 | 191.4841 |
| `gl-a2` | 参考 | 5821 / 30.0035 | 5.1544 / 4.7441 / 8.2226 / 9.0933 | 194.0106 |

两次参考的平均帧间隔范围为 5.1544 至 5.2901 ms，换算为 189.0329 至 194.0106 FPS，相差 4.9777 FPS。两次 v3 为 5.1051 至 5.2224 ms，换算为 191.4841 至 195.8819 FPS；两组运行范围重叠。该批记录保留为 v3 共通优化的中间测量。

首次 SDL Vulkan 会话 `vk-a1` 记录 5073 帧 / 30.0033 秒，169.0816 FPS；鼠标起始 grab 将相机改为 yaw `85.65233°`、pitch `40.04999°`，结束时又变为 yaw `89.40233°`、pitch `41.399994°`。该目录 manifest 已设 `comparison_eligible=false`，从配对统计中排除。

修正相机的有限采样入口在每个 `RenderTickEvent.START` 检查 world/player 就绪且 `inGameHasFocus=true` 时，通过公开 `setIngameNotInFocus()` 释放鼠标。`inGameHasFocus=false` 配合采样期间 `pauseOnLostFocus=false` 继续正常世界渲染，参考和整包候选都使用相同修正并从同一保存视角重测。该修正属于有限采样入口，普通自动进世界的时长零路径继续按原行为执行。

当前已有正常客户端密集爬行者场景的自动进世界、截图、逐帧采样和正常退出记录。物品动态 tint/glint、自定义模型、普通/Fast/嵌套 TESR、Iris shadow、透明与 layer、资源重载、稀疏和多 cube 场景继续按测试方案补充。专用 renderer observer、语义/像素 oracle、跨后端规范化和 AcceleratedRendering 双版本对照仍待实施。

## Typed 调用改造与 residual JFR

`residual-bulk-gl-profile` 使用前轮 `0170b58d` 产物，暖机 30 秒、客户端采样 45 秒，附加约 40 秒 JFR。manifest 标记 `performance_comparison=false`，用于定位残余工作；诊断完成后 `restoration.json` 记录设置及存档 31 个文件已恢复。

`hotspots.json` 的 Client thread 共 3007 个 CPU samples，包括 2793 个 execution samples 和 214 个 native method samples。原版阴影 `Render.func_76975_c` 含子调用占 476 个，约 15.8%；`ActiniumWorldRenderer.getMinimumBuildHeight` 含子调用占 154 个，约 5.1%。layer 的 `WrapOperation` 包装已确认发生 varargs `Object[]` 与 `Float.valueOf` 装箱分配，是本轮 typed 改造的热点依据。

Client 首条 allocation 事件（`2026-11-29T14:01:35.289162Z`）的异常大权重已单列，原始事件保留。新旧 JFR 对照排除首条 allocation 事件，并将分类样本限定到记录窗口；总分配量采用同一线程 `ThreadAllocationStatistics` 在窗口首末的累计差，完整帧收益由独立无 JFR 配对记录。

前轮候选 b1 的现有计时器记录如下，单位为 ms：

| 后端 | renderer | entities | render call |
| --- | --- | --- | --- |
| GL | 3.244 | 2.840 | 2.331 |
| SDL Vulkan | 3.698 | 3.088 | 2.479 |

GL 的 GPU 计时为 0.368 ms。实体循环与 render call 的差额包含最终 flush，按各计时边界解释。

本轮生产改造已完成以下范围：

| 范围 | Typed 数据流 |
| --- | --- |
| 实体与掉落物 | `EntityRenderCalls`、`TesrBrackets` 合并主模型、layer、颜色、nameplate、RenderManager 模型/effects/bounds/multipass 入口与掉落物 scope |
| 方块实体与物品 | 普通/fast TESR、Beacon、chest、ender chest、sign、skull 使用 typed 调用；armor glint 和手持物品使用 `ItemRenderCalls` |
| 粒子与 shadow | 逐粒子业务放在 `ParticleRunSplitter`；shadow 逐实体与 tile 使用 typed 入口，阴影、火焰和 TESR 光照缓存直接调用 `World` |
| 作用域 | 删除重复实体和 dispatcher Mixin；新热路径保留 primitive 参数，直接执行原调用，glow entry 自身实现 `Runnable`；每 pass 外围 `WrapMethod` 保留 |
| 世界范围与 phase | min/max height 在 `initRenderer` 缓存并随世界或 reload 刷新；未改变的 `EntityPhase` 共用不变实例 |

产物为 `build/libs/Actinium-beta-0.1.1-render-unboxed.jar`，归档为 `candidate-unboxed-final.jar`。`unboxed-build-final.log` 记录 `BUILD SUCCESSFUL`，10 分 38 秒；`unboxed-build-summary.json` 记录根项目 1814 项、失败与错误为 0、跳过 4 项，GL native 469、SDL CPU 307、SDL GPU native 14、GTNHLib 22 项全部通过。

本轮八次实机对照已由 `evaluate_unboxed.py` 完成，目录为 `unboxed-{gl,vk}-{a1,b1,b2,a2}`，参考为前轮 `0170b58d`，候选为 `a9a6b7c9`，同配置并使用实际 GL/SDL Vulkan 后端，八个 manifest 均标记可比较。`unboxed-series-summary.json` 保存全部原始轮次及合并统计。

| 目录前缀 | a1 参考 FPS | b1 候选 FPS | b2 候选 FPS | a2 参考 FPS |
| --- | --- | --- | --- | --- |
| `unboxed-gl-` | 241.2278 | 228.6892 | 224.2662 | 211.1920 |
| `unboxed-vk-` | 204.9576 | 206.3790 | 206.9943 | 195.2414 |

| 组别 | 帧数 / 总秒数 | 平均 / median / p95 / p99 帧间隔，ms | FPS |
| --- | --- | --- | --- |
| GL 参考 | 13573 / 60.0018308 | 4.4207 / 4.0538 / 7.6647 / 8.8030 | 226.2098 |
| GL typed 候选 | 13591 / 60.0103224 | 4.4154 / 4.0165 / 7.6872 / 8.7742 | 226.4777 |
| SDL Vulkan 参考 | 12008 / 60.0100770 | 4.9975 / 4.4941 / 8.7007 / 9.9683 | 200.0997 |
| SDL Vulkan typed 候选 | 12402 / 60.0038788 | 4.8382 / 4.3543 / 8.7358 / 9.7512 | 206.6866 |

本次 GL FPS 变化为 +0.1184%，基本持平，两次参考本身相差约 30 FPS。SDL Vulkan FPS 变化为 +3.2918%，平均帧间隔减少 3.1869%。以上是 `0170b58d → a9a6b7c9` 在本序列中的增量结果，前述 bulk 序列保留各自参考与候选的统计。

`unboxed-installation.json` 记录 `a9a6b7c9` 已安装到实例 `mods/Actinium-beta-0.1.1-render-unboxed.jar`，八轮结束时用户设置与存档 31 个文件已从 `unboxed-validation-user-snapshot` 恢复。本轮候选日志保存在 `unboxed-{gl,vk}-b1/latest.log` 及实例 `logs/actinium-benchmarks/unboxed-candidate-{gl,vulkan}.log`。

独立的 `residual-unboxed-gl-profile` 已完成 45 秒客户端采样和约 40 秒 JFR，manifest 标记 `performance_comparison=false`。`unboxed-profile-comparison.json` 按客户端线程 `ThreadAllocationStatistics` 首末累计差记录：旧 `0170b58d` 窗口 38.008283 秒、增量 5,346,274,072 B，速率约 140.7 MB/s；新 `a9a6b7c9` 窗口 37.995776 秒、增量 3,935,685,608 B，速率约 103.6 MB/s，下降 26.3603%。这里记录诊断窗口内的线程总分配速率。

排除首条异常 allocation 事件并限定到计数窗口后，`actinium$runLayer` 中 `Float` 或 `Object[]` 样本从 389 个变为 0，相关装箱与 varargs 调用已从源码移除；`steady-hotspots.json` 保留过滤后的分类样本权重。新诊断共有 3040 个 CPU samples，其中 `ModelRenderer` 含子调用 506 个（约 16.6%）、`renderShadow` 含子调用 461 个（约 15.2%）、`GLStateManager.ctx` 117 个。模型、阴影和上下文读取仍出现在主要渲染 CPU 栈中。两份完整独立 record 的 GC 暂停合计分别为 20.4966 ms 和 24.3868 ms。

诊断结束后 `residual-unboxed-gl-profile/restoration.json` 再次确认设置及存档 31 个文件已恢复，游戏与 Gradle 均已退出，已安装 Jar 仍为 `a9a6b7c9`。当前实例 `latest.log` 属于新候选的 GL JFR 诊断，无 JFR 对照日志按上述 `unboxed-*` 目录与候选归档日志识别。

## 直接 pose、动画复用与接收面阴影

2026-11-30 本轮以下生产源码已通过构建、native 与完整客户端验证：

| 实现范围 | 当前数据流 |
| --- | --- |
| 部件 pose | 薄 `ModelRendererIrisMixin` Overwrite 委托 `ModelPartRendererImpl`；复用 pose 栈，以显式 `Matrix4fc` 交给 `ModelPartBatcher`，标准 child 直接递归，自定义 child 执行真实虚调用；拒绝仅绘制当前 part，再继续 children |
| 原版动画 | `ModelAnimationReuseTransformer` 只改已分析原版目标的 render 内 typed 动画调用；renderer 初算保留，主模型 scope 对同 model、entity 与六个 float 只消费一次，嵌套 scope 复用预分配状态 |
| 接收面采样 | `EntityShadowRendererImpl` 保持 1.12.2 的插值、采样高度/范围、接收面、亮度和 alpha；`TesrLightCache` 按帧复用 `ShadowReceiver` 的条件、light 与 bounds |
| 阴影实例 | 每 receiver 写 56B origin/span、UV、颜色、light、IDs、overlay，GPU 展开四角、UV 并应用 run 的 model-view；`RetainedTesrGroups` 经既有 `LayerDrawHook` 保留 layer 顺序与现有 ring/fence |
| 后端资格 | GL 与 SDL 沿各自 native 实例路径，基础 shader 为 GLSL 330；实例/FFP 能力、状态或当前 Iris SHADOW variant 不适用时执行四顶点路径 |

新增测试均已通过，覆盖范围如下：

| 测试 | 验证内容 |
| --- | --- |
| `ModelPartPoseTest`、`ModelPartRendererGLTest` | 两种入口的矩阵顺序、父子/兄弟 pose、hidden/空部件、custom 虚调用、逐 part 拒绝与调用方矩阵恢复 |
| `ModelAnimationReuseTransformerTest` | 实际原版模型的 MCP/SRG 调用点，变换后执行、匹配一次消费、嵌套/异常和未纳入目标的模型 |
| `EntityShadowProjectionTest`、`ShadowInstanceQueueTest` | 原版接收面/投影/alpha/顺序、仅 hook 的 layer 排程及下一 segment 失效 |
| `EntityShadowInstancesGLTest` | 实例与 CPU 展开参考的像素对照、纹理/混合/深度、连续矩阵 run 和 Iris 属性 |
| `NativeShadowInstancingTest` | SDL 设备上生产生成 shader 与 CPU 展开的像素对照，first instance 与 instance-buffer byte offset |

前轮 `ShadowBlockSampling` 等 CPU 阴影实现已由当前 receiver/实例入口替换。


产物为 `build/libs/Actinium-beta-0.1.1-render-pose-shadow.jar`，SHA-256 为 `438985ce2234fbc41e679334332878029e9fc235ddfe0b3b71e5b1d108f28bb0`。本轮参考为上一版 `render-unboxed` 的 `a9a6b7c961f1458c3b92daf9d00b0a252aacfb049638d740563e393b3e97b6b3`。本轮比较记录该版本之间的增量。

`pose-shadow-build-final.log` 记录完整 `build` 成功，耗时 4 分 2 秒，包含生产 JAR 与 Forge 加载检查。根项目 1821 项测试的失败与错误为 0，跳过 4 项；GL native 476、SDL CPU 307、SDL GPU native 15、GTNHLib 22 项全部通过。原生结果来自 `pose-shadow-build-retry.log`；最终加载修复仅增加 transformer 的目标包名前置过滤，渲染源码保持该次原生验证的内容。

验证中修正了两处问题：FFP 关闭时先短路再查询后端实例能力，避免纯 CPU 分组访问 GL context；Forge transformer 在访问模型资格表前按字符串包名前缀过滤，避免加载资格表及 JVMDG 辅助类时递归变换引发 `ClassCircularityError`。最终生产加载检查已通过。

实机目录为 `D:/gradle/actinium-implementation-20261129/pose-shadow-{gl,vk}-{a1,b1,b2,a2}`。各轮使用同一存档快照、1920×1051 视口及相机位置，暖机 30 秒后采样约 30 秒，按参考、候选、候选、参考执行。八个 manifest 的 `comparison_eligible` 与 `backend_verified` 均为 true，采样期间约 580 个实体实际渲染，参考和候选截图中的主体、地面阴影均正常。FPS 按总帧数除以总耗时合并。

| 后端 | a1 参考 FPS | b1 候选 FPS | b2 候选 FPS | a2 参考 FPS |
| --- | --- | --- | --- | --- |
| GL | 223.9667 | 261.9216 | 266.1530 | 207.9144 |
| SDL Vulkan | 214.3496 | 253.9785 | 244.3849 | 200.4999 |

| 后端 | 参考 → 候选 FPS | FPS 变化 | 平均帧间隔，ms | p99 帧间隔，ms |
| --- | --- | --- | --- | --- |
| GL | 215.9408 → 264.0373 | +22.2730% | 4.630899 → 3.787344 | 9.088812 → 7.666984 |
| SDL Vulkan | 207.4250 → 249.1815 | +20.1309% | 4.821019 → 4.013140 | 9.796860 → 8.518440 |

GL 平均帧间隔下降 18.2158%，SDL Vulkan 下降 16.7574%。`pose-shadow-series-summary.json` 保留各轮帧数、耗时、hash 和合并统计。计时器按窗口样本数加权，GL 实体调用段为 2.461969 → 1.924252 ms，实体循环为 3.038584 → 2.456557 ms；SDL Vulkan 分别为 2.552508 → 2.019918 ms、3.244590 → 2.627197 ms。GL GPU 段为 0.371043 → 0.363108 ms，收益主要来自 CPU 数据准备。分段记录保存在 `pose-shadow-timing-comparison.json`。

独立诊断 `residual-pose-shadow-gl-profile` 已完成 45 秒客户端采样和约 40 秒 JFR，标记 `performance_comparison=false`。参考 `residual-unboxed-gl-profile` 的客户端累计分配窗口为 37.995776 秒、增量 3,935,685,608 B，速率 103,582,187.8727 B/s；新窗口为 39.994269 秒、增量 4,127,512,696 B，速率 103,202,603.7531 B/s，变化 -0.3665%，每秒总分配速率基本持平。两段诊断的整段帧率分别为 205.4042 与 258.9387 FPS；无 JFR 的八轮结果按上表独立统计。

JFR 中新客户端 CPU 样本为 3188 个，`ModelPartRendererImpl.renderPose` 含子调用 534 个，`ShadowInstanceStream.quad` 36 个、`ShadowInstanceStream.draw` 11 个、`EntityShadowInstancesRenderer.draw` 4 个，确认实际游戏执行了新入口。`CallbackInfo` 分配样本从 298 个降至 2 个，新样本来自 `ForgeHooksClient.renderLitItem` 与 RenderGlobal outline 外围，新模型和阴影入口未再采样到该分配。这些计数表示采样事件。分配分析排除首条异常 allocation 事件，并限制在累计计数窗口内；数据保存在 `pose-shadow-profile-comparison.json`。

`pose-shadow-final-verification.json` 确认八轮暖机至采样结束无 ERROR/FATAL，实例唯一活动 JAR 与上述 hash 一致，原 `actinium-options.json`、`options.txt`、`instance.cfg` 和存档 31 个文件均与用户快照逐字节一致。独立 JFR 结束后再次完成恢复，游戏、CLI 和 Gradle 均已退出。当前实例 `latest.log` 为本轮候选 GL JFR 诊断；无 JFR 对照日志保存在上述八轮目录及实例 `logs/actinium-benchmarks/pose-shadow-candidate-{gl,vulkan}.log`。

## 热路径中间实验与 metadata 数组改造

中间包 `5edc762cb744b2ad2c882ae3da9a91c35688c9b71b7abd80f34eaed57c3d95b7` 包含六项功能 override 启动解析、bbox 可见性短路、实体 metadata Map 替换、格式码去 regex 和模型 header 缓存。参考为已验收的 `438985ce`，`hotpath-{gl,vk}-{a1,b1,b2,a2}` 的原始记录与 `hotpath-series-summary.json` 保存八轮结果：

| 后端 | 参考 → 中间包 FPS | FPS 变化 | p99 帧间隔，ms |
| --- | --- | --- | --- |
| GL | 296.1197 → 313.1642 | +5.7559% | 7.290399 → 7.472061 |
| SDL Vulkan | 293.5693 → 274.2171 | -6.5920% | 7.813704 → 10.157613 |

该包记录为未验收实验，Vulkan 帧率与尾部帧间隔回归后继续修改。以上结果对应本序列 `438985ce → 5edc762c`。

独立 `residual-hotpath-vk-profile` 使用 `5edc762c`，manifest 标记 `performance_comparison=false`。Client thread 共 3128 个 CPU samples，`Int2ObjectOpenHashMap.get` self 为 316 个，`EntityDataManager.get` self 为 106 个；残余 14 个包含 `HashMap.TreeNode` 的 CPU 样本均来自 `RenderManager`。metadata Map 替换已实际执行，新的查找成本用于确定数组实现的目标。

`noheader-vk-{a1,b1,b2,a2}` 另行比较 header 开启与关闭，`noheader-series-summary.json` 记录：

| 状态 | a1 / b1 FPS | a2 / b2 FPS | 合并 FPS |
| --- | --- | --- | --- |
| header 开启，`5edc762c` | 288.0745 | 246.2945 | 267.1852 |
| header 关闭，`89384498` | 260.2000 | 291.9828 | 276.0919 |

关闭组本次合并 FPS 增加 3.3335%，两组独立运行均有明显波动。最终候选已选择移除模型 header 缓存，保留 MV/UV 缓存同时比较 `GLContextState` 身份与 generation 的修正。

Metadata 实现改为 protocol ID 单索引的 `Object[]`，四个 `long` 记录已占用 ID；原 Map 字段、锁、dirty、同步通知和序列化流程保持原调用规则。六项 override 启动解析后，在未提供 override 时继续读取 GUI 动态值；可见实体通过 bbox 判断后直接返回，格式码扫描保留原有效码规则。

数组中间包 `553f45350ba7a4bf0efed07679fd89419782c63cc129a653ac435992a90cd576` 已与 `438985ce` 完成 `indexed-{gl,vk}-{a1,b1,b2,a2}` 八轮，`indexed-series-summary.json` 记录：

| 后端 | a1 参考 / a2 参考 FPS | b1 候选 / b2 候选 FPS | 参考 → 候选合并 FPS | FPS 变化 |
| --- | --- | --- | --- | --- |
| GL | 307.0125 / 285.7685 | 314.8968 / 300.7307 | 296.3903 → 307.8138 | +3.8542% |
| SDL Vulkan | 284.6378 / 257.5559 | 280.8032 / 253.7432 | 271.0972 → 267.2733 | -1.4105% |

两次参考与候选运行均有波动，本序列两后端结果分化。该中间包数据保留为后续 CPU 改造的参考。

线程认领实验已完全移除。Arthas 在 `438985ce` 与 `553f4535` 会话均确认 Client thread ID 38 就是当前 owner，splash 完成标记为 true，worker 为 false，原有线程归属正常。`438985ce` 累计 counter 折合每帧约三个模型 instanced draw 和一个阴影 draw，`instancedDraws` 包含该阴影，总数约四。

最新三个 CPU 域已完成源码改造与最终构建，并完成首组 GL FPS / allocation 对照：

| 实现 | 当前行为 |
| --- | --- |
| `LivingRenderEvents` | 首次取得四类 living 事件的 ListenerList 后，每次按真实 bus ID 检查当前监听器；空监听跳过构造，有监听创建原事件并交实际 bus，保留动态监听与取消 |
| `EntityLighting` | 在线程内渲染 scope 复用 MutablePos、World 与 Chunk 定位；packed 与 float 分别缓存，float 按需查询真实天空衰减亮度，scope 结束清引用 |
| `EntityNames` | 仅缓存注册类型名到翻译 key，每次读取当前注册名、语言和自定义名称虚方法 |

`AutoEnterWorldBenchmark` 仅在采样 start/end 读取当前线程 JMX 累计分配字节，以首尾差除采样帧数报告 bytes/frame，逐帧仅记录时间。最终 `build` 与所选 GL 集成测试通过，根项目 1857 项测试中 4 项跳过，其余通过；SDL CPU 307 项、GTNHLib 22 项及本次 GL 8 项均无失败。


最终候选 `d89e58a878331df13b598e9628dabc241d9fc34c82cd0525dc2520160c94464d` 的首组 OpenGL 4.5 对照为 `entitycpu-gl-a1/b1`。外部控制包只关闭这三个 CPU 优化，与候选严格仅四个 JAR entry 不同；两侧的 benchmark 与首尾分配计数器字节相同。

| 指标 | 控制包 | 候选 | 变化 |
| --- | --- | --- | --- |
| FPS | 261.9087 | 284.5242 | +8.6349% |
| 平均帧间隔，ms | 3.818124 | 3.514639 | -7.9485% |
| 渲染线程 bytes/frame | 315259.30 | 58940.38 | -81.3042% |

本组完成两轮，原定八轮。第三轮在游戏启动前遇到启动器微软 token 刷新 HTTP 400，测试已结束，31 个世界文件、三个设置文件及原安装 JAR 均恢复。该组保留为初步结果，SDL Vulkan 和完整 ABBA 尚待完成。原始数据见 `D:/gradle/actinium-implementation-20261129/entitycpu-partial-summary.json`，恢复检查见 `entitycpu-installation.json`。

候选 GL 采样窗口内的阶段计时按各记录的调用数加权：整帧约 3.4778 ms，game renderer 约 2.6025 ms，实体遍历和绘制约 2.1933 ms，其中实体渲染调用约 1.8647 ms。这些阶段存在嵌套，实体阶段包含在 game renderer 内；后续优化应继续测量实体前端数据准备、部件实例收集与提交。


客户端世界查询与遍历改造已完成源码审查。新增六项真实 World/Chunk 对照测试验证玩家索引、原区块边界、成员变化、队伍与排除顺序、重入异常和逻辑服务端路由，并用实际实体包围盒读取计数检查普通生物遍历被省去；另有四项区块集合缓存行为测试。此组统一构建和实机数据另记。

实体循环计时的进一步核实：`EntityGatherer` 在起点之前执行，`entities-loop-total` 在 finally 的 `ModelPartBatcher.flush()` 之后结束，因此总循环与 renderer 调用的约 0.329 ms 差值同时包含筛选和最终提交。原 `scheduled-tasks` 区间延伸至 `runTick` 之后的 GL 检查，包含客户端 tick；其约 0.279 ms/frame 与 runTick 的约 3.928 ms/tick（每秒 20 次）存在重叠。后续报告按这些实际边界解释。


客户端世界候选 `b11210df387b7565a32c921c8c60978c633ff997194a3bca9e2782f1aa564fe9` 已完成最终 `build` 和两后端八轮实机对照。根项目 1867 项测试中 4 项跳过，其余通过；SDL CPU 307 项与 GTNHLib 22 项均无失败。此组使用上一候选 `d89e58a8` 为参考，按每后端候选、参考、参考、候选的 BAAB 顺序，各轮预热 30 秒、采样 30 秒。固定存档、1920×1051、视角和临时离线玩家名；原始数据位于 `clientworld-verified-{gl,vk}-{b1,a1,a2,b2}`，汇总为 `clientworld-verified-series-summary.json`。

| 后端 | 参考 → 候选 FPS | FPS 变化 | 参考 → 候选 p99，ms | 渲染线程 bytes/frame |
| --- | --- | --- | --- | --- |
| OpenGL 4.5 | 303.5483 → 329.0593 | +8.4043% | 7.9846 → 5.7468 | 51940.09 → 45640.44 |
| SDL Vulkan | 289.9634 → 304.6548 | +5.0666% | 8.0216 → 6.2654 | 57085.57 → 49699.28 |

按采样窗口内各阶段调用数加权，客户端 `runTick` 从 GL 的 4.0065 ms/tick 降至 1.9348 ms/tick，Vulkan 从 4.0057 ms/tick 降至 2.1184 ms/tick；`runTick` 按每秒 20 次执行。两后端 p99 帧间隔分别减少 28.0265% 和 21.8930%，渲染线程每帧分配分别减少 12.1287% 和 12.9390%。这些百分比仅对应本组参考与候选。

八份 manifest 均通过实际后端、玩家名、起止相机和窗口尺寸检查；GL 与 Vulkan 候选截图均确认实体和脚下阴影正常显示。八轮正常结束后，31 个世界文件及三个设置文件按备份恢复，临时 JVM 导出参数一并恢复；实例安装 JAR 与构建产物 SHA-256 均为 `b11210df`。恢复记录为 `clientworld-verified-installation.json`。

生产验证中同时修正了两项 Mixin 约束。`refreshVisibleChunks` 按默认 remap 映射为 `func_184154_a`，实际原始类 `bsb/a` 与开发类结构一致。`MixinWorldClient` 的显式构造器将正文行号与字段初始化分离，避免 Sponge 将原 tracker 初始化误判为正文。实际导出的 `WorldClient` 构造器在 offset 36、43、50 分别写入 tracker、查询状态和可见范围状态，见 `clientworld-verified-gl-b1/WorldClient.javap.txt`。此前失败包的启动日志独立保存在 `clientworld-gl-b1` 与 `clientworld-fixed-gl-b1`。

## 通用实例流候选与停止测试（2026-11-30）

候选 `d6c0a083dd044a6576650c94c4a925e1343ec02c65ff89f2ecfa97815c12e025` 为 `Actinium-beta-0.1.1-render-generic-streams.jar`，参考为 `b11210df`。改动包括显式投影阴影参数提交、FFP 原生 stream 最终实例格式记录、SDL transfer arena 直接实例写入，以及地形异步任务和动态光源空队列去重，均按渲染条件选择路径。

`generic-streams-build-verified.log` 记录完整 `build glIntegrationTest :sdl-gpu:gpuTest -PsdlGpuTestDriver=vulkan` 成功，耗时 7 分 10 秒。根项目 1871 项测试中 4 项跳过，其余通过；GL 原生 481、SDL CPU 307、Vulkan 原生 19、GTNHLib 22 项全部通过。首次构建中一个测试直接读取旧列数据，随后改为验证最终实例记录中的坐标和 IDs，再完成全套验证。

实机采用两后端各四轮 BAAB、30 秒预热和 30 秒采样，目录为 `generic-streams-{gl,vk}-{b1,a1,a2,b2}`。合并统计如下：

| 后端 | 参考 FPS | 候选 FPS | FPS 变化 | 渲染线程 bytes/frame |
| --- | ---: | ---: | ---: | ---: |
| OpenGL | 286.4972 | 285.2797 | -0.4250% | 49556.19 → 49017.14 |
| SDL Vulkan | 241.6753 | 246.6669 | +2.0654% | 56432.15 → 59362.82 |

候选 GL 两轮分别为 313.0116 和 257.5479 FPS；参考 Vulkan 两轮分别为 258.7733 和 224.5772 FPS。原始轮次、相机、后端、帧时间和分配计数保存在 `generic-streams-series-summary.json` 及各轮 manifest。上述合并结果保留两轮波动，当前状态为功能验证完成、性能目标未完成。

用户要求停止测试后，延长预热和单分支控制包实验均未启动，后台控制包生成与数据分析任务已停止。实例恢复 `Actinium-beta-0.1.1-render-client-world.jar`（`b11210df`），设置与存档 31 个文件核对一致；恢复记录为 `generic-streams-testing-stopped.json`。当前继续核对完整实体前端的重复工作。

## 模型提交范围源码与编译（2026-11-30）

`ModelPartBatcher` 与 `RetainedTesrGroups` 已接入通用提交目标范围。主模型和实际 layer 使用复用栈，普通纹理与 atlas 目标分别在首次有效部件绑定；后续部件绕过材质解析、atlas 查询、layer/group 查询、组初始化及重复能力选择，继续保留各部件 pose、run、Peel、glint 和 shadow command 的原有处理。

GLSM 有效状态通过 context 一次性订阅通知；shader 和其它逻辑状态使用轻量 `ModelDrawInputs`，仅通知已注册的模型目标。嵌套、资格、批次、资源与状态恢复会解除目标，入队期间发生失效时在当前记录完成后清引用。未启用批处理的主模型/layer 跳过范围管理。

`model-scopes-compile.log` 记录 `compileJava :sdl-gpu:compileJava --offline --max-workers=1 --no-daemon` 成功，耗时 57 秒。静态审查覆盖目标选择、嵌套、入队时失效、恢复及逻辑状态启动路径。按用户要求，本轮未运行测试或游戏，实例 JAR 继续使用 `b11210df`。本节记录源码及编译完成状态。

## 模型提交范围构建与实机结果（2026-11-30）

用户授权测试后，首次完整构建在纯 CPU 测试中触发 LWJGL native abort。`RetainedTesrGroups.startSegment` 的逻辑状态通知调用 `GLStateManager.ctx()`，导致无 GL context 时初始化后端并查询 `MAX_TEXTURE_UNITS`。已将该类新增通知统一改为轻量 `ModelDrawInputs.invalidateCurrent()`，直接通知已订阅的模型提交范围。

`ModelSubmissionScopesGLTest` 新增两项真实 OpenGL 行为测试，通过实际 `partDraw` 和 mesh 提交检查范围复用、modelview、嵌套及像素颜色；同时检查同值状态保持订阅，以及颜色、光照、纹理和 shader phase 实际变化后的重新绑定。

完整命令为 `./gradlew --offline build glIntegrationTest :sdl-gpu:gpuTest --max-workers=1 --no-daemon -Pversion=beta-0.1.1-render-model-scopes -PsdlGpuTestDriver=vulkan`。最终构建成功，耗时 8 分 53 秒。根项目 1871 项中 4 项跳过，其余通过；OpenGL 原生 483、SDL CPU 307、Vulkan 原生 19、GTNHLib 22 项全部通过。日志为 `D:/gradle/actinium-implementation-20261129/model-scopes-build-verified.log`。

候选为 `Actinium-beta-0.1.1-render-model-scopes.jar`，SHA-256 为 `8d687093f4aee697191280b6697251e280ea8a7067e92f85c01bd2c6a969c02d`。本轮参考为紧邻前一实现 `d6c0a083dd044a6576650c94c4a925e1343ec02c65ff89f2ecfa97815c12e025`，以下变化量衡量模型提交范围这一组增量。

LunaLauncher CLI 启动 `outlands测试`，由 mod 自动进入同一存档并正常退出。两后端各按 BAAB 顺序执行四轮，每轮预热 90 秒、采样 30 秒；同一存档快照、离线身份、1920×1051 窗口和固定相机。采样约渲染 575 个实体，使用已有计时器及首尾分配计数。八轮 manifest 的后端、身份、相机和比较条件均已核对。

| 后端 | 参考 FPS | 候选 FPS | FPS 变化 | P99 帧时间 | 渲染线程 bytes/frame |
| --- | ---: | ---: | ---: | ---: | ---: |
| OpenGL | 328.10 | 342.22 | +4.30% | 5.499 → 5.548 ms | 38042 → 37316 |
| SDL Vulkan | 299.28 | 288.34 | -3.66% | 6.312 → 7.509 ms | 40666 → 41732 |

OpenGL 候选两轮分别为 352.34 和 332.10 FPS，参考为 328.27 和 327.93 FPS。加权实体渲染调用耗时为 1.748 → 1.617 ms，减少 7.50%；包含最终 flush 的实体循环为 2.021 → 1.886 ms。该场景观察到小幅收益。

Vulkan 候选两轮分别为 317.27 和 259.40 FPS，参考为 296.28 和 302.28 FPS。最后一轮按帧序四等分后的 FPS 为 315.7、272.8、227.5、238.6；该轮实体渲染调用为 2.035 ms，客户端 tick 为 2.662 ms，均高于首轮候选的 1.746 ms 和 2.170 ms。合并实体渲染调用为 1.907 → 1.878 ms，包含 flush 的实体循环为 2.241 → 2.248 ms。最后一轮保留在统计中，Vulkan 性能验证未通过；下降原因留待进一步定位。

两后端候选截图中的实体主体和地面阴影正常。八轮预热至采样结束期间均无 ERROR、FATAL、`GL_INVALID_*` 或 `VK_ERROR_*` 日志。原始数据为 `D:/gradle/actinium-implementation-20261129/model-scopes-{gl,vk}-{b1,a1,a2,b2}/`，合并结果为 `model-scopes-series-summary.json`，恢复与逐轮核对为 `model-scopes-final-audit.json`。

测试结束后已恢复原设置、存档 31 个文件和原安装包 `Actinium-beta-0.1.1-render-client-world.jar`（`b11210df`），逐文件内容与测试前快照一致。候选 JAR 保留在 `F:/clone/Actinium/build/libs/Actinium-beta-0.1.1-render-model-scopes.jar`，当前状态为功能验证通过、整体性能目标未完成。

## 可选数值计算与共享 cube 试验（2026-11-30）

本节记录初轮实现和修正后已完成的验证，整体性能筛选正在进行。实验资料位于 [本轮目录](D:/gradle/actinium-vector-gpu-20261130)。初轮包 [candidate-initial.jar](D:/gradle/actinium-vector-gpu-20261130/candidate-initial.jar) 的 SHA-256 为 `536c1e6881b23fa989fec9fb34b58d65d30759d491552e6c912d6238383265c4`；修正包 [candidate-repaired.jar](D:/gradle/actinium-vector-gpu-20261130/candidate-repaired.jar) 为 `f2876e8505148345bc1991c52b26cf94577846a6f5397c9f74cfe7c1f989ae2e`。

两次均执行完整 `build`、OpenGL 集成测试和 Vulkan 原生测试；修正包同时完成 `jmhClasses`。测试数量如下，全部 failure、error 为零，主工程各有 4 项 skip，其余均无 skip。

| 产物 | 主工程 | OpenGL 原生 | SDL CPU | Vulkan 原生 | Java 25 数值 | Java 26 数值 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `536c1e68` | 1883 | 494 | 307 | 21 | 6 | 6 |
| `f2876e85` | 1884 | 512 | 309 | 22 | 7 | 7 |

修正包完整命令为 `./gradlew --offline build glIntegrationTest :sdl-gpu:gpuTest jmhClasses --max-workers=1 --no-daemon -Pversion=beta-0.1.1-render-vector-gpu -PsdlGpuTestDriver=vulkan`，耗时 8 分 10 秒。原始结果见 [初轮汇总](D:/gradle/actinium-vector-gpu-20261130/build-final-summary.json)、[修正包汇总](D:/gradle/actinium-vector-gpu-20261130/build-repaired-summary.json) 和 [修正包构建日志](D:/gradle/actinium-vector-gpu-20261130/build-repaired-validation.log)。

最终分发 JAR 的独立进程验证覆盖 Java 25、26 各自有无 `--add-modules=jdk.incubator.vector` 的四种组合：默认选择标量，`bits=0`；解析 Vector 模块后选择向量实现，本设备为 `bits=256`。实际游戏也已核对 [Java 25 默认标量](D:/gradle/actinium-vector-gpu-20261130/smoke-gl-initial/manifest.json)、[Java 26 Vector](D:/gradle/actinium-vector-gpu-20261130/smoke-gl26-vector-initial/manifest.json) 和 [Vulkan Java 26 Vector](D:/gradle/actinium-vector-gpu-20261130/smoke-vk26-guardians-repaired/manifest.json)。这三轮各预热 3 秒、采样 5 秒，用于运行分支及画面检查。

Vulkan 守卫者场景首次启动在 `InstancedTemplateRenderer.drawTemplates` 触发 FFP vertex shader 编译错误：UV2/3 的 location 5/6 与实例矩阵行重叠。`VertexKey` 原先将这两个已启用的实例 attribute 当作独立纹理坐标；修正后仅普通布局读取独立 UV2/3 数组，实例布局使用实际 UV 来源或当前坐标 uniform，同时修正各布局的 unit 0 别名。新增真实编译、link 和 transform feedback 回读测试通过。失败日志保存在 [首次守卫者启动](D:/gradle/actinium-vector-gpu-20261130/smoke-vk26-guardians-initial-retry/latest.log)。

修正后的 [Vulkan 守卫者日志](D:/gradle/actinium-vector-gpu-20261130/smoke-vk26-guardians-repaired/latest.log) 确认 128 个守卫者同步完成，且实际启用 `driver=vulkan mode=shared-vertex`。降采样检查的 [场景截图](D:/gradle/actinium-vector-gpu-20261130/smoke-vk26-guardians-repaired/scene-preview.png) 中实体主体、眼部与尾部完整显示；OpenGL 初轮截图也确认主体和地面阴影正常。

首轮像素 JMH 使用 257×257 像素，包含输入遍历、转换及目标写入。以下为 Java 25、无行填充的数据：

| 操作 | 标量，µs/op | Vector，µs/op | Vector，B/op |
| --- | ---: | ---: | ---: |
| 红蓝交换 | 54.704 | 10.708 | 144.15 |
| RGB10_A2 打包 | 401.513 | 926.310 | 6316189.27 |
| 行复制 | 6.775 | 11.706 | 144.16 |

原始数据为 [标量像素结果](D:/gradle/actinium-vector-gpu-20261130/pixel-25-scalar.json) 和 [Vector 像素结果](D:/gradle/actinium-vector-gpu-20261130/pixel-25-vector.json)。RGB10_A2 的 Vector 整数除法产生大量临时对象，已改为逐值等价的精确乘移；行复制恢复 `memCopy`。`NumericBuffer` 改为由缓冲区所有者缓存完整 capacity 视图，仅存储对象更换时重建；SDL 的 `ContextState` 持有惰性增长的转换工作区，在同步复制到 transfer 后复用目标存储，线程释放和 shutdown 时清理。

修正后的数值性能测试正在运行。顶点 JMH 已加入原 `VertexTransform` long/native writer 对照，默认标量路径按该对照验证；像素测试分别计量复用源和每次更换源 wrapper。原生上传基准分别调用 DSA 的 `TextureTransfers.upload` 和普通 inline batch 的 `ResourceManager.uploadToTexture`，计入转换、上传、提交及 fence 完成等待。上述修正的收益以完整结果追加记录。

OpenGL 首组完整客户端试验使用初轮包 `536c1e68`，Java 25 默认标量、原爬行者场景、1920×1051 和固定相机。按 A1（关闭）、B1（开启）、B2（开启）、A2（关闭）顺序执行，每轮预热 90 秒、采样 45 秒。

| GPU cube 数据 | 第一轮 FPS | 第二轮 FPS | 合并 FPS | 合并 P95，ms | 合并 P99，ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| 关闭，A1/A2 | 314.364 | 309.127 | 311.746 | 4.840 | 5.887 |
| 开启，B1/B2 | 280.292 | 270.703 | 275.497 | 5.495 | 6.715 |

开启后合并 FPS 下降 11.6275%。按采样窗口内调用数加权，包含最终 flush 的 `entities-loop-total` 为 1.990 → 2.228 ms，`entities-render-call` 为 1.698 → 1.732 ms。关闭组两轮 FPS 相差约 1.7%，开启组约 3.5%。这组以单 cube 部件为主的爬行者场景性能验收未通过，原始轮次、逐帧 CSV 和合并方法见 [GPU 开关对照结果](D:/gradle/actinium-vector-gpu-20261130/pilot-gl-gpu-report.json) 及对应 `pilot-gl-gpu-{a1,b1,b2,a2}` 目录。

启用该试验路径后，部件矩阵和属性先进入堆数组列，再重写为 80B/part 与 8B/cube 输入，并复制到上传 ring；单 cube 部件动态上传从 96B 变为 88B。OpenGL 另增加 compute 绑定、dispatch、barrier 与输入 ring 同步。后续筛选继续分别计量多 cube 场景及 Vulkan 后端。

上述完成轮次的 manifest 均记录 `restored=true`，设置与安装 JAR 按原字节恢复，原存档 hash 核对一致。测试使用独立副本，运行结束后移至各轮 `world-after`；原安装包保持 `b11210df`。本轮开始前 186 个已有工作树修改受 [source-before 清单](D:/gradle/actinium-vector-gpu-20261130/source-before.json) 与同名备份目录保护，本轮尚未提交或推送。

## 停止自动采样并安装人工验证包

用户要求重新布置压测环境后，已停止 GPU 对照控制进程并关闭执行中的测试客户端。`gpu-repaired-gl-guardians-b2` 标记为 `comparison_eligible=false`，其 manifest 确认 `restored=true`；设置按原字节恢复，测试副本移至实验目录，实例 saves 目录只保留原 `新的世界`。此前自动场景使用旧快照以及 128 个守卫者副本，其实体规模与用户当前场景不同；后续完整帧验收改用用户重新准备的存档。

最后修正包括：默认顶点入口恢复原 native writer；Vector 顶点尾部属性使用 native 写入；完整 capacity 视图省去重复包装并保留 mark；小端 CPU 的 RGBA/BGRA packed REV8 上传纳入复用工作区，覆盖实际 IntBuffer 包装入口。新增数值与真实纹理上传回读测试通过。

`build :sdl-gpu:gpuTest` 成功，耗时 3 分 51 秒。最终分发包在 Java 25、26 的有无 Vector 模块四种组合均通过。安装包 SHA-256 为 `eedf5900f497666c06dc7f78eea6605bc0c9405b6064a5173f533d72e6570728`，实例中仅保留一个 Actinium JAR，自动进图关闭，GPU cube 功能默认关闭，原调试设置保留。结果与备份路径见 [安装记录](D:/gradle/actinium-vector-gpu-20261130/manual-install-summary.json)。本包的最终完整帧性能等待用户新场景实测。

## 人工启动与自动测试的诊断配置差异

安装后人工启动恢复了原先全开的诊断选项，自动测试关闭了GL状态、像素回读、实体详细诊断和redirector诊断。人工日志在最后30组记录中，renderer CPU平均约6.008ms、GPU约1.063ms，并持续产生framebuffer-output-state与white-screen-probe；先前爬行者自动测试没有这两类记录，可见573、绘制572的实体计数相同。IrisGlDebug.logFramebufferOutputState会查询实际GL状态并回读像素，GlStateDiffProbe会采集多项驱动状态。

已备份人工启动日志与配置，将诊断布尔设置对齐自动测试，仅保留原CPU/GPU计时及启动诊断；auto_enter_recent_world继续关闭。JAR未改变，未启动游戏或写入存档。实际配置变更记录见 [诊断配置对齐](D:/gradle/actinium-vector-gpu-20261130/debug-alignment.json)。

## 模型 GPU 候选的数值基线与派生矩阵成本（2026-11-30）

本轮参考包为 `EEDF5900`，完整 SHA-256 为 `eedf5900f497666c06dc7f78eea6605bc0c9405b6064a5173f533d72e6570728`。`render-model-gpu` 候选主体实现已完成，verify10 的根工程 `:check`/`:build`、原生检查与分发 JAR 四组合已通过；后续 source workload 调整及 cube 模式选择的实现继续等待最终完整检查。参考包已完成两个后端的 4GiB 游戏基准，候选正式 FPS 对照待测。

旧 CPU 数值实现的生产入口 JMH 已完成，四份 JSON 各含 18 条结果，共 72 条。每份均实际运行 `legacyTransformAndWrite`、`transformAndWrite`、`productionTransformAndWrite`，每方法覆盖 24、216、1024 顶点及两种属性组合。三者分别测量原 long/native writer、直接调用当前数值 kernel、经 `VertexTransform.writeInstance(NumericBuffer, ...)` 的生产分派。后两项均包含当次 `NumericBuffer.bind`，矩阵与输入、输出存储在 trial 初始化时准备；测量边界截至 36B/vertex 输出，上传和绘制由整批 GL fixture 单独计量。

四轮均为 JMH 1.37、单线程、2 forks、3 次 500ms 预热、4 次 500ms 测量，模式为 `avgt`。Java 25 标量轮实际使用 Azul `25.0.5.0.3`；Java 25 Vector 轮使用 Zulu `25`；Java 26 两轮使用 Zulu `26`。Vector 轮的 JSON 均记录 `--add-modules=jdk.incubator.vector`，标量轮未解析该模块。`plain` 保留 pose 和光照输出，使用白色、恒定法线、无 UV 矩阵；`transformed` 加入颜色乘法、UV 矩阵与交替法线。下表为各 JSON 的平均耗时，单位 ns/op：

| 运行时 | 属性 | 顶点 | native | 直接 kernel | 生产入口 |
| --- | --- | ---: | ---: | ---: | ---: |
| Java 25 标量 | plain | 24 | 137.18 | 137.48 | 139.96 |
| Java 25 标量 | plain | 216 | 1164.58 | 832.10 | 1151.92 |
| Java 25 标量 | plain | 1024 | 4769.65 | 8539.47 | 4530.95 |
| Java 25 标量 | transformed | 24 | 403.65 | 383.73 | 406.75 |
| Java 25 标量 | transformed | 216 | 3572.65 | 3352.12 | 3530.50 |
| Java 25 标量 | transformed | 1024 | 16468.54 | 15062.04 | 17839.66 |
| Java 25 Vector | plain | 24 | 131.59 | 99.15 | 95.71 |
| Java 25 Vector | plain | 216 | 1192.55 | 842.94 | 834.18 |
| Java 25 Vector | plain | 1024 | 4587.76 | 3845.19 | 3925.09 |
| Java 25 Vector | transformed | 24 | 404.38 | 362.62 | 372.34 |
| Java 25 Vector | transformed | 216 | 3502.83 | 3243.49 | 3265.44 |
| Java 25 Vector | transformed | 1024 | 16293.02 | 15521.02 | 15149.70 |
| Java 26 标量 | plain | 24 | 128.34 | 129.59 | 128.48 |
| Java 26 标量 | plain | 216 | 1117.21 | 888.69 | 1104.03 |
| Java 26 标量 | plain | 1024 | 4346.10 | 8717.58 | 4315.58 |
| Java 26 标量 | transformed | 24 | 386.24 | 384.91 | 379.50 |
| Java 26 标量 | transformed | 216 | 3343.96 | 3445.39 | 3382.99 |
| Java 26 标量 | transformed | 1024 | 15741.43 | 16579.37 | 17655.84 |
| Java 26 Vector | plain | 24 | 136.20 | 99.16 | 98.37 |
| Java 26 Vector | plain | 216 | 1125.27 | 788.01 | 779.93 |
| Java 26 Vector | plain | 1024 | 4506.11 | 3608.37 | 3629.62 |
| Java 26 Vector | transformed | 24 | 387.50 | 365.29 | 372.47 |
| Java 26 Vector | transformed | 216 | 3451.01 | 3030.17 | 3071.39 |
| Java 26 Vector | transformed | 1024 | 16010.01 | 14517.41 | 14469.36 |

这 72 条结果的 `gc.alloc.rate.norm` 最大值约为 0.2503 B/op。原始 score、scoreError、分配量、实际 JVM、参数和输入 JSON 路径已汇总至 [baseline-summary.csv](D:/gradle/actinium-model-gpu-implementation-20261130/vertex-production/baseline-summary.csv)。旧 Vector class 单独保存在同目录 `baseline-vector.class`，SHA-256 为 `1b1ec56425b343a54dc669af8a35b3aaaa69721b7242ae819c84c7e150ceee07`。

两顶点 pair 实现的配对 JMH 已完成，`vertex-pairs/25-vector.json` 与 `26-vector.json` 各含 18 case，三种方法及输入组合与旧基线相同，两轮均使用 Zulu 和 `--add-modules=jdk.incubator.vector`。六组生产入口在 Java 25 上耗时变为旧 128-bit 实现的 1.811–2.151 倍，在 Java 26 上变为 1.844–2.073 倍。下表记录生产入口的平均耗时及 `gc.alloc.rate.norm`：

| 运行时 | 属性 | 顶点 | 旧 128-bit，ns/op | pair，ns/op | 耗时倍数 | 旧分配，B/op | pair 分配，B/op |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Java 25 | plain | 24 | 95.71 | 205.84 | 2.151 | 0.0013 | 0.0028 |
| Java 25 | plain | 216 | 834.18 | 1686.06 | 2.021 | 0.0116 | 0.0233 |
| Java 25 | plain | 1024 | 3925.09 | 7729.68 | 1.969 | 0.0544 | 0.1070 |
| Java 25 | transformed | 24 | 372.34 | 697.29 | 1.873 | 0.0052 | 0.0096 |
| Java 25 | transformed | 216 | 3265.44 | 5913.09 | 1.811 | 0.0453 | 0.0818 |
| Java 25 | transformed | 1024 | 15149.70 | 27797.52 | 1.835 | 0.2108 | 0.3850 |
| Java 26 | plain | 24 | 98.37 | 202.10 | 2.054 | 0.0014 | 0.0028 |
| Java 26 | plain | 216 | 779.93 | 1617.01 | 2.073 | 0.0109 | 0.0225 |
| Java 26 | plain | 1024 | 3629.62 | 7495.69 | 2.065 | 0.0505 | 0.1043 |
| Java 26 | transformed | 24 | 372.47 | 686.74 | 1.844 | 0.0052 | 0.0095 |
| Java 26 | transformed | 216 | 3071.39 | 6053.22 | 1.971 | 0.0428 | 0.0843 |
| Java 26 | transformed | 1024 | 14469.36 | 27957.92 | 1.932 | 0.2023 | 0.3895 |

本轮不采用 pair。实现已手工移出生产源码，原文件与决定记录保存在 [vector-candidate-sources](D:/gradle/actinium-model-gpu-implementation-20261130/vector-candidate-sources/)。之后的六轴 normal-cache 统一循环候选在 216/1024 顶点的 plain 生产入口增加约 37.0%–64.1% 耗时，也已移出候选。

当前 `TemplateBuffer` 在已有 UV 冷扫描中同时生成 `reuseCardinalNormals`，仅当六个精确 signed-byte 轴法线非相邻重复时选择缓存循环。`VertexTransform` 在 metadata=true 时通过兼容 default 重载选择独立六轴缓存循环，false 时直接调用原签名的 128-bit 循环；其他 normal 保留原算法。每次 pose 写入调用内首次遇到轴法线时使用 `PackedVertexMath.transformNormal` 计算 packed 结果，后续复用六个局部 int，heap 输出继续使用标量。

`vertex-normal-metadata` 保存 Java 25/26 各 18 case 的初测。该轮与 IDEA 的并行负载重叠：22:31:50 启动 PID 9748、8GiB ZGC/AlwaysPreTouch Gradle daemon，22:38:22–22:39:26 另做构建；idle 后 WorkingSet 仍约 5.36GiB，22:42 系统可用约 0.8GiB。22:44 已确认 idle 并停止 daemon。初测均值、CI 和分配保留在原 JSON，该组标记为受干扰资料。

停止该 daemon 后完成 `vertex-clean-baseline` 与 `vertex-clean-metadata` 的 production-only 独占复测，Java 25/26 两侧各 6 case。该次 metadata 结果中，transformed 的六组均值下降 26.7%–49.3%；plain 的 Java 25 三组上升 3.4%–8.1%，Java 26 为 +8.9%/+9.2%/-2.9%。该轮作为 false 直接旧签名调整前的历史结果，原始均值、JMH 默认 99.9% CI 和 GC 分配保存在 [独占 metadata 结果](D:/gradle/actinium-model-gpu-implementation-20261130/vertex-clean-metadata/)。

false 直接旧签名调整后的最终分派 JMH 已保存至 `vertex-final-dispatch/25-vector.json` 与 `26-vector.json`，每份 6 case，并沿用独占 `vertex-clean-baseline` 的旧 kernel 对照。baseline 仅以保存的旧 `baseline-vector.class` 覆盖对应类，其他 classloader 与 JMH 代码相同；两侧均为 Zulu、显式 Vector 模块、2 forks、3×500ms 预热、4×500ms 测量。下表耗时单位 ns/op，方括号为 JSON `scoreConfidence`，采用 JMH 默认 99.9% 置信度，分配为 `gc.alloc.rate.norm`。

| 运行时 | 属性 | 顶点 | 旧 128-bit 均值 [99.9% CI] | 最终分派均值 [99.9% CI] | 耗时变化 | 分配：旧 → 最终分派，B/op |
| --- | --- | ---: | --- | --- | ---: | ---: |
| Java 25 | plain | 24 | 87.77 [85.62, 89.91] | 91.36 [75.62, 107.09] | +4.1% | 0.0012 → 0.0013 |
| Java 25 | plain | 216 | 757.26 [742.87, 771.65] | 810.75 [711.63, 909.87] | +7.1% | 0.0105 → 0.0112 |
| Java 25 | plain | 1024 | 3514.00 [3393.38, 3634.61] | 3817.15 [2939.35, 4694.95] | +8.6% | 0.0487 → 0.0529 |
| Java 25 | transformed | 24 | 349.02 [343.63, 354.41] | 246.64 [241.88, 251.41] | -29.3% | 0.0048 → 0.0034 |
| Java 25 | transformed | 216 | 3098.41 [2903.14, 3293.68] | 1907.54 [1869.91, 1945.17] | -38.4% | 0.0429 → 0.0264 |
| Java 25 | transformed | 1024 | 14452.68 [13730.41, 15174.94] | 8726.62 [8524.62, 8928.63] | -39.6% | 0.2013 → 0.1211 |
| Java 26 | plain | 24 | 95.74 [93.26, 98.22] | 98.20 [91.17, 105.23] | +2.6% | 0.0013 → 0.0014 |
| Java 26 | plain | 216 | 792.90 [654.77, 931.02] | 760.60 [729.45, 791.74] | -4.1% | 0.0110 → 0.0106 |
| Java 26 | plain | 1024 | 3827.76 [2932.55, 4722.98] | 4005.24 [2712.39, 5298.10] | +4.6% | 0.0533 → 0.0558 |
| Java 26 | transformed | 24 | 372.46 [337.03, 407.89] | 258.61 [189.41, 327.82] | -30.6% | 0.0052 → 0.0036 |
| Java 26 | transformed | 216 | 3739.23 [2749.04, 4729.43] | 1872.28 [1820.51, 1924.06] | -49.9% | 0.0521 → 0.0260 |
| Java 26 | transformed | 1024 | 19621.07 [13655.93, 25586.21] | 9515.59 [7578.46, 11452.73] | -51.5% | 0.2750 → 0.1326 |

最终分派中，transformed 的六组均值下降 29.3%–51.5%；plain 的 Java 25 三组均值上升 4.1%/7.1%/8.6%，Java 26 为 +2.6%/-4.1%/+4.6%。plain 区间较宽，原始 CI 按 JSON 保留。候选保留 metadata 独立循环，最终收益与回归继续通过完整构建及有效游戏对照验收。原始数据为 [独占旧 kernel 基线](D:/gradle/actinium-model-gpu-implementation-20261130/vertex-clean-baseline/) 与 [最终生产分派](D:/gradle/actinium-model-gpu-implementation-20261130/vertex-final-dispatch/)。

`PartDerivedCostGLTest` 的 verify02 成本记录已保存 48 组，输入为 1、128、1274、4096 个 part，每 part 1、8、32 个 cube，分别启用或关闭 inverse，并比较 `standalone` 与 `fused_scatter`。该轮采用固定 8 次预热、21 次采样，64×64 framebuffer，CPU 提交计时与异步 GPU query 均包含准备、barrier 和 draw。输入上传在计时区间外完成。`standalone` 原路径没有准备 dispatch，派生路径新增一次 dispatch；`fused_scatter` 两侧复用同一次 part scatter dispatch 与相同 barrier 数量，派生侧在其中多写 normal/inverse。

| 准备方式 | 组数 | 派生路径 GPU 耗时 / 原路径 | 较快 | 相同 | 较慢 |
| --- | ---: | --- | ---: | ---: | ---: |
| standalone | 24 | 1.0179–9.0000 | 0 | 0 | 24 |
| fused_scatter | 24 | 0.9091–1.1250 | 1 | 9 | 14 |

融合准备仅有 `1 part × 8 cubes、inverse=true` 一组从 11.264µs 变为 10.240µs，其差值为该记录中一个 1.024µs 计时单位。1274 part 的代表结果如下，单位 µs：

| 每 part cube 数 | inverse | standalone 原 → 派生 | fused_scatter 原 → 派生 |
| --- | --- | ---: | ---: |
| 1 | false | 7.168 → 17.408 | 17.408 → 17.408 |
| 1 | true | 7.168 → 17.408 | 17.408 → 18.432 |
| 8 | false | 65.536 → 76.800 | 103.424 → 104.448 |
| 8 | true | 91.136 → 107.520 | 102.400 → 104.448 |
| 32 | false | 366.592 → 389.120 | 387.072 → 388.096 |
| 32 | true | 368.640 → 391.168 | 386.048 → 388.096 |

该布局额外保留 96B/part GPU storage，1274 part 为 122304B；仅 normal 多写 48B/part，normal 与 inverse 一起多写 96B/part。顶点调用还需从派生 storage 读取 48B 或 96B。融合测试两侧共同读取额外 64B/part 矩阵输入，记录中的 `extraCpuUploadBytes=0` 指两侧差值。当前采用顶点阶段的 normal 计算，并在程序实际读取 inverse 时计算 inverse，保留 `InstancedGlslHelpers.mat3FromRows` 与 `AttributeTransformer` 的现有语义；本轮不引入这份额外派生 storage。

随后保存的 [verify07 暖融合成本](D:/gradle/actinium-model-gpu-implementation-20261130/verify07-results/TEST-com.gtnewhorizons.angelica.glsm.streaming.PartDerivedCostGLTest.txt) 使用同一 RTX 4060 Laptop GPU、OpenGL 4.6 NVIDIA 566.26、1274 part、每 part 9 cube、63 samples、至少 1000ms 预热。normal-only 实际预热 3997 轮，GPU 为 76.800 → 77.824µs（+1.33%）；normal+inverse 预热 4240 轮，为 76.800 → 78.848µs（+2.67%）。两侧共用相同准备 dispatch，上传在计时外，新增 storage 仍为 122304B。当前继续保留顶点 normal/按需 inverse，派生 storage 不进入候选。

新增 GPU 模型数据资源由默认关闭的 `enableGpuCubeData` 请求，在实际后端、pass 和材质资格确定后选择；cube 专用路径同时依赖 cube instancing。当前代码已经改变以下生产工作量，这些项目的整包帧时间等待新候选验收：

| 位置 | 当前工作量 |
| --- | --- |
| `TemplateMeshRegistry`、`InstancedTemplateRenderer` | 在冷注册时比较完整几何、primitive 与实际扩展属性，内容相同的 owner 共用 mesh/VBO；热 owner 仅按引用查询，相邻相同实际 mesh 合并 draw，保持原提交顺序。 |
| `TEMPLATE_ATLAS` | 每实例使用 88B 记录携带 atlas 变换，静态模板继续使用源 UV，省去为不同 atlas region 重建相同几何。 |
| `GpuCubeInputs`、`GpuCubePreparation` | compact 记录保存最终 80B/part，flush 直接复制到 provider 预留地址，8B/cube reference 在目标地址生成；descriptor 按模板与 region 缓存，准备与绘制按合法段和容量分片。 |
| OpenGL shared cube | `GlSharedCubeInstancesImpl` 按 OpenGL 4.3 与实际 vertex SSBO 资源选择，让顶点阶段读取 part 和静态 cube 描述，省去当前 shared 路径的 96B/cube compute 展开。兼容 compute 路径继续按自身能力选择。 |
| SDL shared cube | part 与 reference 一次预留、一次 commit 到 transfer arena；reference 保存相对 part 索引，顶点阶段加 draw 基址，删除原 CPU 二次索引修正。 |
| GPU local pose | local tree、root 与节点顺序进入 GPU 层级合成及 part scatter；root/node/order 变化按范围上传。动画角度赋值、模型树遍历、材质与回调继续在 CPU 执行。 |
| GPU 软件顶点 | `SegmentedBufferBuilder` 一次编码 96B command 的 pose、UV 和属性，提交时修正源引用；静态源注册及增量上传复用，GPU 写出现有 36B 格式，由普通 `MeshBuffer` 借用绘制或 GPU copy 后驻留。动态源保留 collector 与 provider 的复制，provider 继续复制 commands 并建立 tile。 |
| 软件 scratch | `TemplateBuffer.work()` 按通用 CPU writer 实际需要延迟创建，GPU 与 canonical native 路径直接使用不可变 source，统计读取实际已分配数组。 |
| 投影阴影 | `ProjectedShadowWriter` 按实体保存一份投影原点、fraction、size 和 alpha；CPU 提交采样后的 receiver 边界、高度与亮度，GPU 计算投影 UV 和 opacity。 |
| 稳定物品几何 | `DroppedItemInstancer.modelGeometry` 缓存稳定模型的七方向 quad 采样，`ItemModelGeometry` 保留原顺序的连续 tint run、格式与 sprite 信息；当前 stack 的 tint 颜色继续逐次解析。 |
| 外部几何 API | `ModelGeometryApi.provider()` 提供注册、替换、失效、释放、单实例、整批和局部 pose scope；注册时复制不可变源，后续提交复用 handle，由实际后端执行资源与绘制操作。 |
| 透明面与文字布局 | 默认关闭的 `enableModelFaceCulling` 使用有预算的静态 alpha/几何变体缓存；`enableTextLayoutCache` 在字体模块复用稳定布局与字形数据，随机字形逐次选择，位置、颜色和最终顶点输出继续按当次调用处理。 |
| GUI 相邻图元 | 实际提取作用域复用固定 256 quad 暂存，仅合并相邻同材质、scissor 与 target 的内容，在文字、scissor、SVG 和实际 callback 边界消费，保持调用顺序。 |

verify02 的 `SoftwareVertexBatchCostGLTest` 保存 64 行成本数据，覆盖 24、216、1024、8192 顶点、单 command 与多 command、静态与动态 source，分别记录 native、显式 scalar、当前生产分派和 GPU encoded 路径。该轮仅预热固定 16 次，采样 63 次，每 4 个 GPU batch 结束一个 frame；同轮正确性检查还暴露 packed normal 的单字节差异，数学精度修正已进入当前候选。`CubeSubmissionModesGLTest-verify02.txt` 为 2B 空白文件，该归档尚无模式比较结果。

verify06 的完整检查资料已归档至 [verify06-results/summary.json](D:/gradle/actinium-model-gpu-implementation-20261130/verify06-results/summary.json)。总数、failure 与 skip 如下，各组 error 均为零：

| 项目 | 测试总数 | failure | skip |
| --- | ---: | ---: | ---: |
| 主工程 | 1974 | 0 | 4 |
| OpenGL 原生 | 587 | 6 | 3 |
| SDL CPU | 311 | 0 | 0 |
| Vulkan 原生 | 29 | 1 | 0 |
| Java 25 Vector | 10 | 0 | 0 |
| Java 26 Vector | 10 | 0 | 0 |

verify06 的 OpenGL 失败涉及 GLSL 120 atlas alias、subnormal normal 精度、逻辑纹理绑定测试、软件段内模板数组类型和 PROJECTED_SHADOW 的 GLSL 版本选择；Vulkan 失败同样位于 subnormal normal 精度检查。verify07 已完成这些修改后的 check/build 任务与当时分发 JAR 探测，该轮原生命令仍因启动时的旧 tiny helper 使用 GLSL 保留字 `half` 而失败，历史结果保存在 verify07 归档。

tiny helper 改名与后续数学、ring 修改后的 verify09 定向结果已通过，归档见 [verify09-results/summary.json](D:/gradle/actinium-model-gpu-implementation-20261130/verify09-results/summary.json)：

| 项目 | 定向测试数 | failure | error | skip |
| --- | ---: | ---: | ---: | ---: |
| 主工程 | 12 | 0 | 0 | 0 |
| OpenGL 原生 | 19 | 0 | 0 | 0 |
| Vulkan 原生 | 30 | 0 | 0 | 0 |
| Java 25 Vector | 10 | 0 | 0 | 0 |
| Java 26 Vector | 10 | 0 | 0 | 0 |

verify09 覆盖当时的定向代码与原生数学/资源路径，后续 verify10 的完整根工程与分发检查记录如下。

verify10 已通过根工程 `:check`、`:build`、原生定向检查及分发 JAR 的 Java 25/26 × Vector 模块关闭/开启四组合，结果见 [verify10-results/summary.json](D:/gradle/actinium-model-gpu-implementation-20261130/verify10-results/summary.json)。本轮使用 qualified `:build`，SDL、glsm 与 GTNHLib 的常规 unit 未重跑，summary 中对应计数为 0；最终仍需执行 unqualified `check build`。

| 项目 | 测试总数 | failure | error | skip |
| --- | ---: | ---: | ---: | ---: |
| 主工程 | 1982 | 0 | 0 | 4 |
| OpenGL 原生 | 32 | 0 | 0 | 0 |
| Vulkan 原生 | 30 | 0 | 0 | 0 |
| Java 25 Vector | 10 | 0 | 0 | 0 |
| Java 26 Vector | 10 | 0 | 0 | 0 |

verify10 之后新增的 source workload 分流、cube 模式实际选择与 dynamic probe 尚待最终编译及原生复验。`VertexTransform` 的 metadata=false 直接旧签名分派已编译，并已完成前述独占 JMH；最新完整构建、最终 JAR 与正式游戏对照继续待完成。

当前 cube、software 与派生矩阵 fixture 使用按时间预热的 `warmupMillis`，默认 1000ms，并保留实际准备、上传和绘制边界。GL 软件输出已从每 frame 重建的 arena 改为 GPU-only fenced ring，通常每 frame 只推进输出范围、fence 和 epoch；容量不足才建立额外输出，旧 buffer 保留至其已提交读取完成。SDL 保留自身 grow/cycle 组织。

verify09 的新 ring 数据来自 RTX 4060 Laptop GPU、OpenGL 4.6 NVIDIA 566.26、Java 25.0.3、Vector 模块未解析，1000ms 预热、128 samples、每 frame 4 batch。8192 顶点 dynamic 的同轮 NATIVE 与 GPU_ENCODED 对照如下，单位 µs：

| command 数 | NATIVE CPU batch | GPU_ENCODED CPU batch | NATIVE GPU elapsed | GPU_ENCODED GPU elapsed |
| --- | ---: | ---: | ---: | ---: |
| 1 | 87.6 | 18.5 | 21.504 | 15.360 |
| 16 | 87.5 | 20.2 | 60.416 | 21.504 |

CPU 栏为 `cpuBatchWorkMedianNs`，包括 source/command 收集、复制、上传与普通 draw 提交，frame-end 另行计量；GPU query 包括 upload、compute、barrier 和 draw。CPU 与 GPU 数值分别报告。动态批次仍包含 262144B collector 复制和同量 provider 复制，输出为 294912B。旧 arena 下对所有 dynamic 批次保留 native 的选择已由新 ring 数据更新，大动态 GL batch 参与 compute 选择。

同轮 24 顶点 dynamic/单 command 的 CPU batch 为 native 1.1µs、GPU encoded 1.6µs，GPU elapsed 为 1.024µs、9.216µs。24 顶点小批继续使用 CPU/native 路径。原始数据见 [verify09 软件 batch 记录](D:/gradle/actinium-model-gpu-implementation-20261130/verify09-results/TEST-com.gtnewhorizons.angelica.rendering.tesr.SoftwareVertexBatchCostGLTest.txt)。

verify10 补测将 8192 顶点拆为 128/342 个 command，覆盖静态与动态 source。静态 342 command 的 tile 利用率为 37.4269%，GPU encoded 同时减少 CPU batch 与 GPU elapsed；dynamic 的 128/342 command 均减少 CPU batch，但增加 GPU elapsed。下表为同轮 NATIVE → GPU_ENCODED，单位 µs：

| source | command 数 | tile 利用率 | CPU batch | GPU elapsed |
| --- | ---: | ---: | ---: | ---: |
| static | 342 | 37.4269% | 126.1 → 20.7 | 26.624 → 12.288 |
| static | 128 | 100% | 129.1 → 11.0 | 24.576 → 11.264 |
| dynamic | 342 | 37.4269% | 103.0 → 36.8 | 22.528 → 32.768 |
| dynamic | 128 | 100% | 106.5 → 28.7 | 22.528 → 30.720 |

据此修改的 GL policy 按 source 区分：至少 8192 顶点的静态批次要求 tile 利用率达到 1/3；dynamic/mixed 批次要求至少 75% 且 command 数不超过 16，24 顶点小批继续使用 CPU/native。该次 policy 源码已冻结，编译及成本复验待完成。SDL 保留独立选择规则。原始数据见 [verify10 软件 batch 记录](D:/gradle/actinium-model-gpu-implementation-20261130/verify10-results/GL/TEST-com.gtnewhorizons.angelica.rendering.tesr.SoftwareVertexBatchCostGLTest.txt)。

verify10 的 [cube 模式记录](D:/gradle/actinium-model-gpu-implementation-20261130/verify10-results/GL/TEST-com.gtnewhorizons.angelica.rendering.tesr.CubeSubmissionModesGLTest.txt) 已保存 72 行成本数据，组合覆盖每 part 2/3/4 cube、1/16 种 mesh、每 frame 1/8 个 run、orphan/persistent storage 与 TEMPLATE/CUBE/SHARED 三种提交模式。实际生产模式选择正在按该数据完成，当前记录保留为选择依据，最新选择代码与测试尚待最终编译。

前两次 LunaLauncher CLI（`model-base-gl-a1`、`model-base-gl-a1r2`）停在低内存确认：实例要求 8192MiB，当时可用 2885MiB、2800MiB；两份 manifest 均为 `comparison_eligible=false`、`restored=true`。随后 `model-base-gl-a1r3` 已进入原世界的独立副本，但 8GiB 堆进程 WorkingSet 约 8GB、系统可用约 0.6GB，持续产生 server-behind，该轮作为内存压力样本排除 AB 对照。

参考包在临时 `MinMemory=2048`、`MaxMemory=4096`、`OverrideMemory=true` 下完成两个后端各一次基准，均为 Java 25、Vector 模块关闭、GPU 数据关闭、诊断/JFR 关闭、预热 90s 后采样 45s。两轮使用同一混合场景快照与相机，manifest 均为 `comparison_eligible=true`、`restored=true`，设置已恢复。

| 参考包运行 | 帧数 | 平均 FPS | P95 帧时间，ms | P99 帧时间，ms |
| --- | ---: | ---: | ---: | ---: |
| OpenGL，`model-base-gl-4g-a1` | 7184 | 159.6408 | 9.96389 | 11.24245 |
| Vulkan，`model-base-vk-4g-a1` | 6866 | 152.5690 | 10.47245 | 11.602585 |

参考包结果保存于 [OpenGL 4GiB 记录](D:/gradle/actinium-model-gpu-implementation-20261130/model-base-gl-4g-a1/) 与 [Vulkan 4GiB 记录](D:/gradle/actinium-model-gpu-implementation-20261130/model-base-vk-4g-a1/)。verify10 候选的 [GPU-on 诊断/JFR 运行](D:/gradle/actinium-model-gpu-implementation-20261130/model-candidate-gl-profile-gpu/) 使用 `diagnostics=true`、`jfr=true`、`comparison_eligible=false`，用途为检查实际计数与 CPU 热点。正式候选 FPS 对照等待最终 cube/source 选择编译与整包冻结；每轮结束恢复设置并核对原世界 hash，实体保持用户布置。

D 盘原始资料为 [本轮根目录](D:/gradle/actinium-model-gpu-implementation-20261130/)、[旧 CPU JMH](D:/gradle/actinium-model-gpu-implementation-20261130/vertex-production/)、[已放弃的 pair](D:/gradle/actinium-model-gpu-implementation-20261130/vertex-pairs/)、[已放弃的统一 normal-cache](D:/gradle/actinium-model-gpu-implementation-20261130/vertex-normal-cache/)、[受并行负载干扰的 metadata 初测](D:/gradle/actinium-model-gpu-implementation-20261130/vertex-normal-metadata/)、[独占基线](D:/gradle/actinium-model-gpu-implementation-20261130/vertex-clean-baseline/)、[独占 metadata](D:/gradle/actinium-model-gpu-implementation-20261130/vertex-clean-metadata/)、[verify02 normal/inverse 48组](D:/gradle/actinium-model-gpu-implementation-20261130/PartDerivedCostGLTest-verify02.txt)、[verify02 软件计时](D:/gradle/actinium-model-gpu-implementation-20261130/SoftwareVertexBatchCostGLTest-verify02.txt)、[verify06 归档](D:/gradle/actinium-model-gpu-implementation-20261130/verify06-results/)、[verify07 归档](D:/gradle/actinium-model-gpu-implementation-20261130/verify07-results/)、[最终生产分派](D:/gradle/actinium-model-gpu-implementation-20261130/vertex-final-dispatch/)、[verify09 归档](D:/gradle/actinium-model-gpu-implementation-20261130/verify09-results/)、[verify10 归档](D:/gradle/actinium-model-gpu-implementation-20261130/verify10-results/)、[首次 CLI 启动失败](D:/gradle/actinium-model-gpu-implementation-20261130/model-base-gl-a1/manifest.json) 与 [第二次 CLI 启动失败](D:/gradle/actinium-model-gpu-implementation-20261130/model-base-gl-a1r2/manifest.json)。测试 XML 随 Gradle 运行更新，历史结果使用上述归档与已保存文本。


## 2026-12-01 热点实施与实测

最终候选为 `Actinium-beta-0.1.1-render-hotspots.jar`，SHA-256 为 `b59b7b3b02a4f21effc00d817875f33aa1915c51e1b9536280c165db676d2b22`。正式包已经安装到 `D:/LunaLauncherData/instances/outlands测试/minecraft/mods/`，原 EEDF 包保存在 `D:/gradle/actinium-hotspots-20261201/final-install/`。安装记录见 [install.json](D:/gradle/actinium-hotspots-20261201/final-install/install.json)。

本轮比较使用三种独立产物：

| 产物 | 含义 | SHA-256 |
| --- | --- | --- |
| `fixed-installed.jar` | 本轮开始时实际安装的参考包 EEDF | `eedf5900f497666c06dc7f78eea6605bc0c9405b6064a5173f533d72e6570728` |
| `pre-hotspots.jar` | 本轮实施前的完整工作树快照，包含此前未提交的 GPU WIP | `8be31af973ee8cf5674471855c360475be16c266c50a76ad93d79809ad072448` |
| `candidate-v2.jar` | 本轮最终热点实现及此前工作树内容 | `b59b7b3b02a4f21effc00d817875f33aa1915c51e1b9536280c165db676d2b22` |

`pre-hotspots.jar` 用于区分本轮前端修改与已有 WIP 的影响，提交的 0.1.1 基线另有版本记录。此快照和当前源码共同修复了旧 WIP 缺失的 `RENDER_BACKEND` 静态 import。原集合修正及独立兼容修改均保留。

### 实际删除的操作与行为检查

| 链路 | 实际变化 | 验证 |
| --- | --- | --- |
| 客户端 `EntityDataManager.getEntry` | 主线程从唯一 Map 存储按整数 ID 直读，跳过读锁、装箱和 `Map.get(Object)` | 真实 MC manager 子 JVM 覆盖原服务端/worker 路径、晚注册、参数替换、dirty、序列化、回调与嵌套更新；新 JFR 出现 primitive get 调用栈，原读锁叶热点消失 |
| 默认名称与翻转 | EntityEntry 复用译文，语言替换和注入更新 generation；逐字符匹配格式化的 Dinnerbone/Grumm | 真实挂点与行为测试；保留 `getName` 虚调用、cape 条件和 Specials 事件顺序 |
| 观察者与创造模式 | 按连接、revision、UUID 复用同一 player-info 对象，游戏模式读取当前字段 | ADD/REMOVE、模式原地修改、连接切换、null UUID 和皮肤 UUID 差异测试 |
| 普通实体 renderer | shouldRender、主绘制、multipass 判断共用一次选择和一次 scope | 原 RenderManager 三阶段子 JVM 对照、嵌套和异常恢复、outline/multipass 顺序检查；普通访问复用字段与数组 |
| context 与 lighting | 显式登记客户端线程，主线程 lighting 直接取稳定实例 | context 迁移、splash 保持、worker 隔离与 lighting 嵌套检查；游戏记录中 main/current 均为 Client thread 38 |
| 提交与材质诊断 | 按 pass 计部件、字节与上传复制；单开实体诊断也更新纹理计数 | GL 延迟绑定和消费边界测试；GL/Vulkan 各自的真实路径日志 |

客户端 metadata 直读采用主线程更新规则，外部异步写锁与直读不互斥。同次实体访问保持初选 renderer，动态注册从下一次访问重新解析。这两项兼容取舍按已批准方案执行。

普通 renderer 选择 fixture 的热轮测得零分配；整局分配采用后面的独立 JFR 观测。上述实现合并进行整帧验收，单项帧率收益未分别测量。

### 离线检查

最终生产修正后，unqualified `check build --no-daemon` 通过；GL/Vulkan 原生检查在相同本轮实现下通过。Java 25/26 的最终分发 JAR 均验证默认标量和显式解析 Vector 模块两种行为。

| 检查 | 测试数 | 失败/错误 | 跳过 |
| --- | ---: | ---: | ---: |
| 主工程 | 2002 | 0 | 4 |
| GTNHLib | 22 | 0 | 0 |
| SDL CPU | 315 | 0 | 0 |
| Java 25 Vector | 10 | 0 | 0 |
| Java 26 Vector | 10 | 0 | 0 |
| OpenGL 定向原生 | 19 | 0 | 0 |
| Vulkan 原生 | 30 | 0 | 0 |

结果见 [test-summary.json](D:/gradle/actinium-hotspots-20261201/test-summary.json)，原始 XML 已归档至 [test-results](D:/gradle/actinium-hotspots-20261201/test-results/)。最终包的继承方法 Shadow 启动问题已修复并通过生产启动，失败启动不纳入性能对照。

### 正式游戏对照

所有正式轮使用 Java 25、2048/4096 MiB 堆、1920×1051、渲染距离 12、VSync 关闭、帧率上限 260，预热 90 秒后采样 45 秒。诊断、JFR 和 GPU timer 全部关闭。每次从同一混合实体快照创建独立世界副本，固定相机位置与朝向，结束后正常退出。实际后端与标量/向量内核均由日志核对；向量轮实际为 256 位。OpenGL 游戏 context 为 4.5 core。

以下为 GPU 批量缓存关闭时相对同轮 EEDF 的结果，帧时间单位为 ms。GL 标量合并两轮逐帧 CSV，其余模式各一轮。

| 组合 | EEDF FPS | 候选 FPS | FPS 变化 | EEDF mean/P95/P99 | 候选 mean/P95/P99 |
| --- | ---: | ---: | ---: | --- | --- |
| GL 标量，两轮合并 | 136.00 | 142.32 | +4.65% | 7.353/11.606/13.579 | 7.026/10.992/12.802 |
| GL 向量 | 135.80 | 140.44 | +3.42% | 7.364/11.626/13.365 | 7.121/11.140/12.250 |
| Vulkan 标量 | 138.78 | 149.99 | +8.07% | 7.205/11.486/13.722 | 6.667/10.716/12.267 |
| Vulkan 向量 | 137.38 | 138.24 | +0.63% | 7.279/11.565/12.980 | 7.234/11.413/13.082 |

GL 标量首组为 137.97→145.01 FPS，末组为 134.02→139.63 FPS，两组配对分别约 +5.10%、+4.18%。绝对帧率随轮次变化，表中使用两组全部样本。Vulkan 向量的 +0.63% 接近持平，保留该实测结果；本轮整帧收益较小。

实施前工作树 `pre-hotspots.jar` 的 GL 标量为 132.01 FPS，mean/P95/P99 为 7.575/11.815/14.009 ms。此结果用于观察本轮前端修改，四组合主表统一使用实际安装参考包 EEDF。历史 159.64/152.57 FPS 保留在其原测试日期和环境中。

全部正式轮的原始结果：

| 运行名 | FPS | mean | P95 | P99 |
| --- | ---: | ---: | ---: | ---: |
| `hs-gl-scalar-a1` | 132.008 | 7.575 | 11.815 | 14.009 |
| `hs-gl-scalar-b2` | 145.009 | 6.896 | 10.729 | 12.451 |
| `hs-gl-scalar-b3` | 139.628 | 7.162 | 11.238 | 13.127 |
| `hs-gl-scalar-gpu` | 129.552 | 7.719 | 11.589 | 13.377 |
| `hs-gl-scalar-reference` | 137.974 | 7.248 | 11.481 | 12.974 |
| `hs-gl-scalar-reference2` | 134.020 | 7.462 | 11.701 | 14.145 |
| `hs-gl-vector-b1` | 140.438 | 7.121 | 11.140 | 12.250 |
| `hs-gl-vector-reference` | 135.799 | 7.364 | 11.626 | 13.365 |
| `hs-vk-scalar-b1` | 149.989 | 6.667 | 10.716 | 12.267 |
| `hs-vk-scalar-gpu` | 129.619 | 7.715 | 11.769 | 13.391 |
| `hs-vk-scalar-reference` | 138.783 | 7.205 | 11.486 | 13.722 |
| `hs-vk-vector-b1` | 138.244 | 7.234 | 11.413 | 13.082 |
| `hs-vk-vector-reference` | 137.384 | 7.279 | 11.565 | 12.980 |

每轮的 manifest、配置、日志、逐帧 CSV、截图与保存后的副本位于 [本轮目录](D:/gradle/actinium-hotspots-20261201/)，汇总见 [game-results.json](D:/gradle/actinium-hotspots-20261201/game-results.json) 与 [GL 标量合并数据](D:/gradle/actinium-hotspots-20261201/gl-scalar-pooled.json)。

原世界每轮 hash 保持一致。源副本 64 格内为爬行者 570、村民 376、羊驼 330；正式轮结束后的爬行者为 564～568，村民和羊驼数量一致。保存后的附近数量与渲染可见数量分别记录；自然存活差异为数个实体。两诊断轮实际每 pass 绘制 1274 个实体。截图已检查 GL/Vulkan 的标量、向量及 GPU 开关代表场景，实体主体、皮肤与阴影正常。原存档没有生成或删除实体操作。

### GPU 开关与真实提交

GL 开启 GPU 批量缓存后为 129.55 FPS，对应关闭轮 145.01 FPS；Vulkan 开启后为 129.62 FPS，对应关闭轮 149.99 FPS。两端均记录到 `SHARED_CUBE localPoses=true`，已实际执行 GPU 路径。该混合场景中两端均出现负收益，配置默认关闭，最终实例也恢复关闭。

独立诊断轮只核对阶段、路径与计数，其 FPS 单独归档：

| 诊断 | GPU 数据 | template 部件/输入 B | packed cube 部件/输入 B | compact 部件/输入 B | GPU pose/CPU matrices | GPU prepare/draw/copied B |
| --- | --- | --- | --- | --- | --- | --- |
| `hs-gl-scalar-diagnostic` | 关闭 | 1082 / 82912 | 6580 / 631680 | 0 / 0 | 0 / 7662 | 0 / 0 / 0 |
| `hs-vk-gpu-diagnostic` | 开启 | 0 / 0 | 0 / 0 | 7662 / 691200 | 7662 / 0 | 2 / 2 / 691200 |

Vulkan 的 compact 输入与 GPU pose 均已生效，CPU pose matrices 降为零。691200B 为 cube part/reference 的上传字节，`gpuCubeCopiedBytes` 对应同一批显式上传；CPU 收集记录到 reservation 的复制为每 part 80B，reference 在 reservation 中生成。GL 关闭 GPU 数据时的两类 cube 输入合计 714592B。GPU 开启时还上传 root、node 和 depth order，分别为 64B/root、64B/node、4B/node，由 pose provider 的 `uploadedBytes()` 另计，当前 pass 输出尚未接入该值。完整 generation 的额外 pose 输入为 `64 × rootCount + 68 × nodeCount`，追加更新只上传新增尾部。后续按 [调用链复核](rendering-hotspot-audit.md) 补全统计。

GL 诊断每 pass 的延迟纹理选择为 1274 次、替换 1270 次、消费 4 次，GLSM 物理 bind 17 次。Vulkan GPU 诊断的 GLSM 物理 bind 为 505 次。此字段范围为 `textureCounterScope=glsm`，DSA raw bind 另行处理。GL 延迟皮肤绑定与 Vulkan 当前材质路径分别执行，以上数值用于核对各自行为。

### 新热点与分配观测

候选 GL 独立诊断的 CPU render 约 5.5 ms，逐实体 renderer 调用约 4.016 ms，包含该调用的实体循环约 4.76 ms；GPU elapsed 约 0.56 ms。CPU/GPU 区间重叠，分别报告。旧四组合的 94.45%～98.94% 完整帧覆盖率属于 EEDF 录制。

新 JFR 的 1882 个 Client thread Java execution samples 中，`EntityDataMapImpl.get(int)` 为 9.14%，`EntityDataManager.getEntry` 为 4.41%，`ThreadLocalMap.getEntry` 为 4.78%，`renderPose` 为 2.71%，`PackedInstanceRecords.addCubes` 为 2.50%，`modelTarget` 为 2.18%。这些为 Java CPU 叶样本比例。完整 primitive get 栈已确认直读生效；线程局部调用的实际调用方继续保留在 [完整栈记录](D:/gradle/actinium-hotspots-20261201/gl-hot-stacks.txt)。

运行时类核对确认只加载一份 GLSM 和 ClientRenderThread，来自同一 LaunchClassLoader；有界 context 观测中客户端注册线程与当前线程一致。显式身份修正保证生命周期入口正确，其独立帧率效果未拆开测量。

Client thread 的 `ObjectAllocationSample` 权重估算分别为候选诊断 13.67 MiB/s、旧 EEDF 诊断 14.68 MiB/s。候选首个约 4.05GB 样本包含 JFR 开始前累计量，已以该样本作为区间起点并剔除其权重，实际观测区间为 23.424912s；旧轮为 38.929241s。两轮的 diagnostics、MethodTrace 和 GPU timer 设置不同，分配表分别描述各会话。候选主要分配为实体 tick 中的 `AxisAlignedBB`、`DynamicLightRules.equipmentLuminance` 的 iterator、`BlockPos` 和 `byte[]`。采样公式、边界、累计计数与前十完整栈见 [分配分析](D:/gradle/actinium-hotspots-20261201/allocations/summary.md)。

本轮完成已列热点中的重复读取、锁、查表、字符串处理与线程局部访问删除。剩余预算继续以逐实体前端、姿态收集和实例写入为主。GPU pose 已替换其矩阵计算，但本场景增加了整帧代价；现有默认关闭状态继续生效。后续对 Vulkan 材质与上传准备的修改，须先沿具体调用栈分离成本，再决定实现。


## 2026-12-01 热路径重复操作清理

产物为 `Actinium-beta-0.1.1-render-cleanup.jar`，SHA-256 `c69e30290f9d0c2b2e1651c7361533103351c680d82c9d39f96e4ab1038f1fcf`，已经安装到 `outlands测试` 的 mods 目录。原 `b59b7b3b` 包保存在 `D:/gradle/actinium-hotpath-cleanup-20261201/final-install/`。每个原文件修改前保存在本轮 `before/`，工作树原有集合修正与兼容变更保留。详细调用链与剩余目标见 [热点复核](rendering-hotspot-audit.md)。

本轮移除了 metadata 静态转发和 null 哨兵、同次 GLSM API 的重复 context 查询、首部件重复资格检查、空 submission 的再次清理、逐部件重复 local-pose 资格、shader 结果重复读取、overlay 固定恢复，以及第二份节点深度整理。GPU 稳定 source 仅保存恢复实际修改的槽位，changed source 删除一次重复槽 3 绑定。冷 builder 回调后的状态解析、客户端/服务端同步选择、实际嵌套状态、程序和 buffer 恢复保留。

`cleanup-compile-01 compileJava` 通过，随后一次 unqualified `check build` 与定向 GL、完整 SDL gpuTest 一起通过，耗时 7 分 59 秒。检查结果：

| 检查 | 测试数 | failure/error | skip |
| --- | ---: | ---: | ---: |
| 主工程 | 2006 | 0 | 4 |
| GTNHLib | 22 | 0 | 0 |
| SDL CPU | 315 | 0 | 0 |
| Java 25 Vector | 10 | 0 | 0 |
| Java 26 Vector | 10 | 0 | 0 |
| OpenGL 定向原生 | 64 | 0 | 0 |
| Vulkan 原生 | 30 | 0 | 0 |

最终分发内核的 Java 25/26 × 默认标量/显式 Vector 模块探测通过。代码经过 metadata、状态/提交、pose 三组独立审查。结果和原始 XML 见 [test-summary.json](D:/gradle/actinium-hotpath-cleanup-20261201/test-summary.json) 及 [测试归档](D:/gradle/actinium-hotpath-cleanup-20261201/test-results/)。

实际 GL 生产启动使用原混合世界的副本，固定相机、1920×1051、渲染距离 12、2048/4096 MiB 堆，Java 25 默认标量、GPU 批量缓存关闭。`cleanup-gl-profile` 预热 90 秒，采样 30 秒，诊断/JFR/GPU timer 开启。截图中的实体主体、皮肤与阴影正常；每 pass 绘制 1273 个实体。保存后的副本 64 格内为爬行者 568、村民 376、羊驼 330，原世界 hash 保持不变。

11:02:46～11:03:14 的日志区间按 frame 数加权：CPU render 4.906 ms、实体循环 4.287 ms、逐实体 renderer 调用 3.626 ms，GPU elapsed 0.578 ms。renderer 包含于实体循环，实体循环包含于 CPU render；GPU 区间另行报告。该诊断轮平均 160.60 FPS、mean/P95/P99 为 6.227/9.548/11.668 ms。配置和进程观测用途与正式 FPS 对照分别记录。

新 JFR 包含 1962 个客户端 Java execution samples 和 117 个 native samples。`addCubes` 的 75 个叶样本占 3.82%，`modelTarget` 的 41 个占 2.09%，`storeModel` 的 24 个占 1.22%。metadata 已直接调用 primitive 接口；其 getter 自身仍有独立 JIT 编译样本。原始数据见 [profile-analysis.txt](D:/gradle/actinium-hotpath-cleanup-20261201/profile-analysis.txt)、[profile-metrics.json](D:/gradle/actinium-hotpath-cleanup-20261201/profile-metrics.json) 和 [诊断目录](D:/gradle/actinium-hotpath-cleanup-20261201/cleanup-gl-profile/)。

针对新样本中的 metadata 读锁栈，另开 `cleanup-gl-runtime-check` 进行限时 Arthas 观察。EntityDataEntries 与 ClientRenderThread 来自同一 LaunchClassLoader，三个客户端调用观察为直读 true、客户端 world、注册线程相同；3 秒 false-return 过滤零命中。类增强 reset 成功，stop 关闭服务后 HTTP 先于响应断开，随后核对两个端口均已关闭。该会话帧率约 155.65，仅保留为诊断记录。

两轮结束均恢复原设置和原 JAR，核对原世界 hash。最终安装只替换 JAR；GPU 批量缓存关闭、自动进入存档关闭、自动压测时长 0，原始设置字节一致，临时世界副本已移出 saves。安装与环境验证见 [install.json](D:/gradle/actinium-hotpath-cleanup-20261201/final-install/install.json)、[verification.json](D:/gradle/actinium-hotpath-cleanup-20261201/final-install/verification.json)。本轮没有新的四组合正式 FPS 表。
