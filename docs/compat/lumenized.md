# Lumenized / GTCEu Bloom 兼容性说明

Lumenized 和 GTCEu 共用 Bloom 兼容代码。Lumenized 1.0.3 的控制器发光面已完成离屏复验。下文 GTCEu 帧缓冲修复已通过独立 OpenGL 测试，原整合包的画面待实测。
最后更新：2026-12-28

## 模组信息

- Lumenized 1.0.3（作者 Kasumi_Nova，GTCEu 发光功能的独立提取版）：动态光源 +
  发光纹理 Bloom 泛光。
- GregTech CEu 2.8.10-beta：内置同源 Bloom 后处理。
- 关键点：两个模组包含**同包同名**的 bloom 实现类（`gregtech.client.utils.BloomEffectUtil`
  / `RenderUtil` / `DepthTextureUtil`、`gregtech.client.shader.Shaders`、
  `gregtech.client.shader.postprocessing.BloomEffect`），一套 Mixin 即可同时覆盖。
  二者不会共存（类冲突），门控为类探测：`mixins.actinium.lumenized.json=class:gregtech.client.utils.BloomEffectUtil`，
  任一模组提供该 bloom 类即加载兼容层，与 mod id 无关。
- 挂载点差异：Lumenized 用 Mixin 在 `renderWorldPass` 第 4 处 `renderBlockLayer`
  （TRANSLUCENT）之后追加调用；GTCEu 用 ASM（`GregTechTransformer`）把该调用点直接替换为
  `BloomEffectUtil.renderBloomBlockLayer`。方法体结构也有差异：Lumenized 将全部流程内联在
  `renderBloomBlockLayer`；GTCEu 2.8 拆成 `renderBloomBlockLayer` 包装 +
  `renderBloomInternal` 实现（framebuffer 调用在后者）。

## 光影下的 CTM 发光面

AE2 UEL `v0.56.8-novaeng_ver` 的通电 ME 控制器由外壳和灯带两个同位置的模型面组成。
原包的 CTM 元数据将灯带放在 `BLOOM` 层。普通控制器每面有 83 个像素只由灯带覆盖，
柱体侧面有 79 个。缺少灯带时会透出背景。ModernityAdjunct `f3-1.3` 的通电灯带
保留了相同的透明区域，但动画元数据没有指定独立图层，两个面都随 `CUTOUT` 绘制。

Lumenized 1.0.3 只通过 OptiFine 判断是否需要提前绘制发光面。在 Iris 管线中，
晚于半透明阶段提交的 `BLOOM` 地形仍会绑定地形裁切程序的 G-buffer，此时延迟光照已经结束。
启用光影包时，区块构建仍按原始 Forge 图层向模型取面，`BLOOM` 的顶点使用 `CUTOUT`
材质，随外壳一次写入颜色和深度。后续泛光回调不会再次绘制整个裁切批次。
关闭光影时保留独立泛光目标和共享深度测试。动态泛光回调不变。

在斜面上，外壳按原始纹素裁切，独立发光面却混合了相邻纹素的覆盖率。即使每个位置都有
对应的模型面，两层混合后仍会露出一部分背景。默认图层为 `CUTOUT` 的方块在独立
`BLOOM` 层绘制二值遮罩时，使用和外壳一致的零级采样和裁切阈值。
区块快速绘制与 Forge 缓冲区回退都按实际贴图判断。普通泛光灯具继续使用原有的覆盖率过滤。

只改变绘制阶段仍会看到斜纹。需要同时修复 [CTM 读取多套 UV 的方式](chisel-ctm.md)。
关光影时也要单独检查这一项。

复验时分别开启和关闭 ModernityAdjunct，在控制器下接创造能源元件，纵向连接三个控制器。
对照两端与中段的灯带、前景遮挡和后方色块。分别检查 BSL、Photon 和关闭光影的画面，
再切回原始设置，确认重建区块后灯带仍完整。

## 关闭光影后世界花屏

报告环境为 GTCEu 2.8.10-beta、`emissiveTexturesBloom=true`、FAST 透明模式，使用
PR #473 的 `a889a90f` 本地构建。关闭光影后可见蓝黑条带、缺失地形和菜单残影。
同步驱动日志中第一次 `GL_INVALID_FRAMEBUFFER_OPERATION`（`0x506`）出现在
`renderBloomInternal` 的全屏合成，随后清屏也报错。两次操作的 Bloom 帧缓冲都不完整。
只关闭 GregTech 泛光后画面恢复。首个错误发生在 Vulkan 呈现回调之前。

GTCEu 从同一个 `Framebuffer` 直接读取尺寸、颜色纹理和 FBO 编号。只改变绑定行为会让这些字段
与实际绘制目标不同。`MixinBloomEffectUtilClear` 在模组第一次查询时就选用
`TranslucencyLayers.worldFramebuffer()`，与半透明管线共用场景目标。原生路径使用 Minecraft
主目标。与 #473 合并后，这个入口通过 `WorldRenderFrames.target()` 选择当前独立世界目标或原生目标。

旧路径在分配时挂接深度和模板，清屏后只更新深度。如果模板仍引用旧图像，部分驱动会拒绝该组合。
报告中的 V100 在两幅同尺寸图像上复现了 `GL_FRAMEBUFFER_UNSUPPORTED`（`0x8CDD`），
原整合包的日志只记录了不完整状态，具体附件编号未知。

`BloomPass` 在场景绑定后查询实际绘制目标的深度和模板，在第一次清颜色前更新 Bloom 的两个槽。
相同类型、编号和纹理层级的深度与模板共用组合附件；只有深度时先移除旧模板；场景缺少深度时清空两个槽。
纹理和 renderbuffer 均可借用。若驱动拒绝附件组合，记录警告、解除借用并复查纯颜色目标。
纯颜色模式保留泛光，但可能丢失前景遮挡。若颜色目标仍不完整，立即报告 FBO 编号和状态码。
退出时解除借用，分别恢复读写绑定。嵌套视图使用独立的临时 Bloom 目标，避免清除或重建外层图像。

## 兼容层机制

- `MixinDepthTextureUtil`：强制 `isUseDefaultFBO()=false`、`shouldRenderDepthTexture()=false`，
  禁用私有 depth-texture 通道（该通道在 Actinium 渲染栈下会渲染到错误的 framebuffer，
  深度纹理为空导致泛光穿墙），改为共享主 framebuffer 深度。
- `MixinRenderUtilDepth`：外部直接调用 `RenderUtil.hookDepthBuffer` 时，将普通深度
  renderbuffer 绑定到 `GL_DEPTH_ATTACHMENT`。
- `MixinBloomEffectUtilClear`：跳过模组分配期间使用旧编号的两个挂接调用，合并相邻的清屏与绑定。
  进入地形泛光层时开启深度测试、关闭深度写入，只清颜色。
- `MixinShadersDepthTest`：`Shaders.renderFullImageInFBO` 每次合成前显式开启深度测试，
  避免泛光隔着前景几何透出。
- `MixinBloomEffectUtilStateGuard`：在 `renderBloomBlockLayer` 入口/出口用
  `compat/lumenized/BloomStateGuard` 对 GLSM 跟踪状态做快照/恢复（读写 framebuffer 绑定、视口、清屏色、
  活动纹理单元、全部纹理单元的绑定与 `TEXTURE_2D` 使能、混合、深度、剔除状态和调用方的着色程序）。
  首次恢复时会把实际发生漂移的字段记录到日志（单次 INFO），用于定位泄漏源。

## 空泛光与目标复用

`BloomPass` 的状态属于本次 `renderBloomBlockLayer` 调用，嵌套视图独立记账，异常退出也恢复状态。
两种入口均保留原本的半透明绘制、配置同步和两阶段 ticket 生命周期。

- 地形：按 `getBloomLayer()` 查询当前视图的渲染阶段。只有全部映射 pass 在
  `SortedRenderLists` 中都不存在，且没有其他绘制、清色或颜色复制，才判空。
  `renderBlockLayer` 的返回值不表示有无几何。视图未发布、光影、门户或未知映射保守执行原流程。
- 合成：只有透明黑在当前混合状态下不改变 RGB 和 Alpha 时才跳过首次复制。
  半透明阶段若重新绑定泛光绘制目标或执行纹理写入，就撤销判空。空 LOG 和 Unity 省去模糊和合成，
  用原图像四边形只写 Alpha，保留深度遮挡。主 UNREAL 可能读取额外纹理单元，继续执行原算法。
- 票据：直接观察原 `shouldRenderBloomEffect` 的返回值，不预跑谓词。有效性检查和谓词
  都在干净的泛光目标上执行。任一接受或出现额外写入时运行完整组处理。全拒绝且无写入时
  跳过两次全屏绘制与组滤镜，下一组可复用同一空目标；有过写入则先清颜色。
- 兼容：两种模组各有两处清屏、三处目标绑定、五处图像绘制，每种算法分别用于地形和动态组。
  关键注入检查调用数量，避免目标结构改变后只应用一部分优化。

## 已修复问题

- **进世界画面纯色（历史）**：Unreal Bloom 主流程与 GLSM/Celeritas 渲染栈冲突。
  通过共享场景深度、只清颜色和合成前开启深度测试，恢复世界显示和泛光。
- **第一人称手部模型与所持物品全黑**：默认 Unreal 管线（`BloomEffect.renderUnreal`，
  `bloomStyle=2`、`nMips=5`）在合成时对 0..4 号纹理单元逐个 `enableTexture2D()`，结束只
  解绑纹理，2 到 4 号单元仍启用。GLSM 固定管线按 `MODULATE` 混合这些单元的黑色采样，
  导致手部与物品的 RGB 被乘零。`BloomStateGuard` 现在恢复全部纹理单元。GTCEu 与 Lumenized
  内嵌同一份 `BloomEffect`，症状与修复相同。
- **GTCEu 共存启动崩溃（EntityRenderer invalid classes）**：GregTechTransformer ASM
  替换 translucent 调用点导致 Actinium 侧 ordinal=3 调试标记注入 0 命中，已放宽为
  `require=0`（commit `2e61e73b`）。
- **Derivative 水体厚度丢失**：Lumenized 的 `BloomEffectUtil.renderBloomBlockLayer` 再次调用
  `RenderGlobal.renderBlockLayer`，使 `beginTranslucents()` 第二次执行并把水面深度写入
  `depthtex1`。Derivative 比较 `depthtex0` 与 `depthtex1` 时得到接近零的水体厚度。
  `RenderTargets` 现在每个 level render pass 只复制一次半透明前深度，在下一 pass 或深度纹理
  重建后重新复制。

## 验证记录

- `BloomDepthAttachmentGLTest` 用真实 GL 对象覆盖同尺寸附件更换、旧附件失效、组合纹理与
  renderbuffer、仅深度、无深度、独立模板、多重采样和纯颜色回退。用例回读颜色、深度和模板，
  并核对退出后的附件与读写绑定。
- `BloomPassGLTest`、`BloomAlphaGLTest` 和 `BloomStateGuardIntegrationTest` 覆盖嵌套视图改变尺寸、
  着色程序恢复、空组与有效组切换、纹理复制、半透明回调、颜色掩码和纹理单元。
- 分别对 GTCEu 和 Lumenized 变换 `BloomEffectUtil`、`DepthTextureUtil`、`RenderUtil` 和 `Shaders`。
  两种实现各命中 1 次主目标查询、2 次分配期深度挂接、2 次清屏、3 次绑定和 5 次全屏合成。
  正式 JAR 在 CleanMix 0.7.2 和 0.7.4 下的四组检查均通过，地形与票据回调顺序保持一致。
- 隔离测试将 #473 `a889a90f` 的 `WorldFramebuffer` 和附件实现与当前 `BloomPass` 一起运行。
  输入依次为 1920×1057、1097×604、1920×1057，最后将原生窗口调整到 1277×719。
  每次都先把原生深度和模板挂到泛光目标，再检查首次清屏后两个槽都引用独立世界深度，
  深度像素保持原值。退出后两个槽均已解除，读写绑定恢复，呈现后的颜色正确，GL 错误为零。
- `RenderTargetsTranslucentDepthGLTest` 使用真实 `RenderTargets`、深度纹理与 framebuffer，
  覆盖 `DEPTH24`、`DEPTH24_STENCIL8` 两种格式，验证重复复制、纹理重建和下一 pass 更新。
  用户已在 NovaEngineering-World (1) 的 Derivative + Lumenized 环境确认水体厚度恢复，
  并在 Cleanroom 实例确认 FAST 树叶填隙、FANCY 树叶镂空。

原整合包待实测：关闭光影，使用 FAST 和 `emissiveTexturesBloom=true`，对比原生
1920×1057、缩放 1097×604 及窗口调整前后。与 #473 和 Anime4K-SR 组合时，再检查独立
FSR 3.1 8× 帧生成与 Vulkan 呈现。切换光影和资源包后，检查发光方块进出视野、前景和水面遮挡、
空组与 UNREAL 组切换、手部与物品，并确认日志没有 `0x506`。

## 历史验证

- 2026-09-08：手部/所持物品全黑与泛光效果在 GTCEu 与 Lumenized 两条路径下实机验证均正常。
- 2026-08-28：GTCEu 2.8.10-beta（curse 557242:5519022）+ CubicChunks 共存启动不再崩溃
  （实机确认）；随后发现手部/所持物品全黑。首版 `BloomStateGuard`（仅 0/1 号单元）实机验证
  无效。日志和实测定位到 `renderUnreal` 在 2 到 4 号单元留下的 `TEXTURE_2D` 使能。
- 2026-07-20（兼容层实现前手动验证）：默认配置进世界纯色、Esc 可见世界；
  禁用 Lumenized 或 `bloomStyle=0` + `hookDepthTexture=false` 画面正常。
