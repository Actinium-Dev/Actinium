# 世界渲染扩展开发指南

Actinium 在 Minecraft 1.12.2 的主世界视图中提供场景重建、运动矢量、界面分离和多帧呈现。
Addon 负责具体的超分与插帧算法、厂商 SDK、原生库及 OpenGL 和 Vulkan 间的共享图像。
注册入口位于 `com.dhj.actinium.api.render` 的 `upscaling`、`world`、`framegeneration` 和
`interop` 子包。地形附件快照位于 `terrain` 子包。[渲染管线概览](architecture.md#世界渲染扩展) 说明这些接口与 Iris、Forge 的关系。

## 注册与选择

超分和帧生成各有一份注册表，各自最多激活一个 provider。以下代码中的 `upscaler` 和
`generator` 分别由 addon 实现 `WorldRenderProvider` 和 `FrameGenerationProvider`。

```java
Registration reconstruction = WorldRenderingApi.register("example:reconstruct", upscaler);
Registration interpolation = FrameGenerationApi.register("example:interpolate", generator);
WorldRenderingApi.activate("example:reconstruct");
FrameGenerationApi.activate("example:interpolate");
```

ID 必须非空，同一注册表中禁止重复注册。注册和选择可以跨线程调用。渲染线程在下一次外层世界帧
读取选择，检查设备能力并打开会话。调用 `deactivate()` 停用对应算法，调用注册句柄的
`close()` 注销。关闭会话时按 `CloseReason` 释放 addon 资源。收到 `DEVICE_LOST` 后必须丢弃
原上下文的 GL 对象名，禁止在新上下文删除同名对象。

世界回调要求桌面 OpenGL 3.0 或更高版本。必须启用 framebuffer，并使用可采样的原生颜色和深度
附件。需要计算着色器时，在 `requirements()` 声明 `COMPUTE_SHADERS`。帧生成还需要双缓冲窗口。
SDL GPU 渲染后端、OpenGL ES、立体色差视图以及递归视图跳过这条路径。普通 SDL 窗口使用桌面
OpenGL 时可以启用扩展。能力检查失败会写入日志并取消对应选择，恢复支持后可重新激活。

| 组合 | 世界输入 | 投影偏移 | 世界处理 |
|---|---|---|---|
| 只启用帧生成 | 原生尺寸 | 无宿主抖动 | 采集深度和运动，复制场景颜色 |
| 空间超分与帧生成 | `plan()` 选择的尺寸 | 无宿主抖动 | 先准备帧生成输入，再执行空间超分 |
| 时序超分与帧生成 | `plan()` 选择的尺寸 | `TemporalSession.jitter()` | 两个算法共用同一组矩阵、深度和辅助纹理 |
| 等分辨率时序重建 | `FramePlan.process(context.output())` | 由时序会话选择 | 即使尺寸相同也执行重建 |
| 超分返回 `FramePlan.bypass()` | 原生尺寸 | 无宿主抖动 | 开启帧生成时仍采集输入，随后恢复时序超分时重置其历史 |

只启用超分时，同一世界流程在 `upscale()` 和深度回写后继续原版绘制，跳过 HUD 采集和中间帧。
停用两个 provider 后直接绘制到 Minecraft 主目标。

## 一张真实帧的调用顺序

1. `WorldRenderFrames.beginDisplayFrame()` 清理上一轮未完成的交换。主显示目标的外层
   `renderWorldPass` 进入 pass 2 后，`UpscalingSession.plan(context)` 选择世界尺寸。
2. 时序会话先收到 `invalidateHistory(reasons)`，再返回以输入像素为单位的 `jitter()`。
   Actinium 将偏移应用到投影矩阵，视锥裁剪使用稳定矩阵。天空、云层和 Iris 手部拥有独立投影。
3. 世界绘制期间记录相机、物体变换和必要的颜色与深度快照。处理场景时，外部
   `TemporalInputSource.provide()`、`FrameGenerationSession.prepare()`、`UpscalingSession.upscale()`
   按此顺序执行。只有启用对应功能时才调用。每个真实帧最多执行一次超分。
4. 将世界深度按最近邻回写主 framebuffer，恢复原生视口和稳定投影。Forge 世界叠加、原版手部、
   实体轮廓和原版后处理继续在原生尺寸执行。无光影手部在原版清深度后单独采集。
5. 在 `renderEndNanoTime` 的世界分支写入后复制无 HUD 画面。此时尚未绘制物品激活动画和 HUD。
   绘制完 GUI、Toast、调试内容和渲染 tick 末尾的覆盖层后，在 `framebufferRender` 前调用
   `generate()`。
6. Actinium 校验整批图像，按返回顺序呈现生成帧，最后呈现真实帧。Minecraft 的
   `updateDisplay()` 仍负责处理窗口事件和尺寸变更。只有真实帧交换成功后才推进帧编号、
   提交相机和模型历史，并调用 `FrameGenerationSession.displayed(timing)`。

`FrameTiming.frameIndex()` 从零开始，`deltaNanos()` 是当前候选帧与上一张成功真实帧开始时刻
之差，首帧为零。生成帧不推进 tick、相机矩阵、动效计时或世界帧编号。首帧、尺寸变化、相机或
视角变化、传送、切换世界、光影重载以及渲染中断会触发历史重置。生成器在重置帧仍收到
`prepare()` 和 `generate()`，可据此重建内部状态。Actinium 跳过该帧返回的插值图像。

## 光影地形 SOLID 回调

让已激活的超分会话实现 `SolidTerrainSession`。当 `plan()` 返回 `FramePlan.process(...)` 时，
渲染线程在主视图实际绘制光影包的 `SOLID` 地形时调用以下方法。阴影、嵌套视图、无光影、
跳过绘制和 `FramePlan.bypass()` 都跳过回调。示例中的 `targets` 由插件管理。

```java
@Override
public boolean beforeSolid(SolidTerrainPass pass) {
    return targets.prepareAndBind(pass);
}

@Override
public void afterSolid(SolidTerrainPass pass, boolean completed) {
    try {
        if (completed) {
            targets.writeBack(pass);
        }
    } finally {
        targets.releaseDrawResources();
    }
}
```

`pass.colors().get(i)` 对应 `GL_COLOR_ATTACHMENTi`。例如，`DRAWBUFFERS:02` 将 `colortex2` 绑定到
`GL_COLOR_ATTACHMENT1`，因此 `pass.colors().get(1).targetIndex() == 2`，
`pass.colors().get(1).attachment().texture()` 返回本次绘制使用的 `colortex2` 纹理 ID。
颜色列表只读，空列表表示只写深度。`pass.depth()` 始终有效。每个附件提供纹理 ID、内部格式和尺寸。
原 FBO 和纹理仅供本次绘制借用，禁止删除或重新配置。插件自行分配目标、准备初始内容、解析并回写
原附件，处理各阶段的失败和回退。

`beforeSolid` 返回 `false` 或抛出非致命异常时，Actinium 恢复状态后照常绘制，跳过 `afterSolid`。
插件须在返回 `false` 或抛错前清理准备阶段的资源。

返回 `true` 时，地形使用插件绑定的目标绘制。如果准备阶段临时改动了地形 program、采样器绑定等
绘制所需的状态，插件必须在 `beforeSolid` 返回 `true` 前恢复这些状态。
Actinium 在 `finally` 中将同一份快照传给 `afterSolid`，绘制抛错时 `completed` 为 `false`，清理后继续抛出绘制异常。
Actinium 记录回调异常，重抛致命错误。`afterSolid` 失败时，后续绘制直接使用原附件的现有内容。

Actinium 在 `beforeSolid` 拒绝参与或 `afterSolid` 退出时恢复 GLSM 属性栈及 FBO、program、VAO、VBO 绑定。
常规绘制状态必须通过 GLSM 或重定向到 GLSM 的调用修改。每次回调返回或抛错前，插件必须恢复
直接调用 OpenGL 修改的状态、GLSM 未跟踪的状态和临时修改的对象内容。

## 回调和纹理归属

| 回调 | 可读数据 | 可写目标与有效期 |
|---|---|---|
| `TemporalInputSource.provide` | 当前世界输入、相机和光影包声明 | 返回的纹理由数据源持有，必须保持到世界处理结束 |
| `SolidTerrainSession.beforeSolid` / `afterSolid` | 本次 SOLID 绘制的原 FBO、颜色和深度附件 | 仅本次绘制可借用，使用自有目标时须在 `afterSolid` 返回前将成功绘制的结果写回原附件 |
| `FrameGenerationSession.prepare` | 世界颜色、原始深度、运动、遮罩、当前和上一帧矩阵 | 必须在回调内复制后续需要的内容，禁止改写输入和输出 |
| `UpscalingSession.upscale` | `frame.source()` 描述的场景及 `frame.openGl()` 的输入纹理 | 必须写满 `outputColorTexture()` 或 `outputFramebuffer()`，返回前提交写入可见性屏障 |
| `FrameGenerationSession.generate` | 无 HUD 画面、完整画面、预乘 alpha 的 UI、可选原生手部、时间和重置原因 | 返回按时间升序排列的 `List<GeneratedFrame>`，允许空列表 |
| `FrameGenerationSession.displayed` | 已完成真实交换的时间信息 | 可以更新算法历史并回收本批次资源，仍须遵守 GPU 同步要求 |

世界颜色与深度的尺寸取自 `source().size()`，输出的有效区域和纹理分配尺寸分别取自
`output().size()` 和 `output().textureSize()`。输入深度保留 OpenGL 窗口深度，范围为
`[0, 1]`。算法需要线性深度时，必须使用对应的实际投影进行变换。常规 GL 状态通过 GLSM 修改，
插件必须自行恢复绕过 GLSM 的状态及其未跟踪的 image、SSBO 等绑定。世界处理的临时 pass 会恢复
读写 framebuffer、视口、program、纹理单元、顶点输入、混合和深度状态。

生成纹理必须是 addon 自有的原生尺寸、可作为颜色附件的非整数 `GL_TEXTURE_2D`，并已合成 UI。
在 OpenGL 4.5 或支持 `ARB_direct_state_access` 的驱动上，Actinium 直接查询纹理对象的目标和尺寸。
其他驱动上，addon 必须通过 GLSM 将外部输入、UI 和生成图像绑定为 `GL_TEXTURE_2D` 后再提交，
以便在采样前检查纹理目标。
禁止返回借用的完整画面、无 HUD 画面、UI 或手部附件。所有生成图像都必须保持到本帧
`displayed()`、下一次 `prepare()` 或 `close()` 中最先到达的回调。跨 API 同步完成后才能复用存储。

执行 `upscale()`、帧生成的 `prepare()` 或 `generate()` 时抛出异常，Actinium 会记录失败阶段并关闭对应会话。
超分失败时，Actinium 将已有场景放大到原生目标。帧生成失败时保留 Minecraft 的真实帧和窗口更新。
`beforeSolid` 或 `afterSolid` 抛出非致命异常时，Actinium 记录错误并继续使用当前会话。

## 运动矢量、曝光和遮罩

时序超分在 `requirements()` 中声明 `RenderCapability.MOTION_VECTORS` 和
`RenderCapability.TEMPORAL_MASKS`。帧生成自动请求这两类输入。可选的
`TemporalInputSource.register(source)` 同时只允许一个外部数据源，更换前必须关闭旧句柄。
数据源的尺寸、格式或回调错误会写入日志并停用该数据源。

| 输入 | 表示 | 采样规则 |
|---|---|---|
| `motionVectors` | 输入尺寸 `RG16F` | 上一帧稳定像素坐标减去当前帧稳定像素坐标，向右、向上为正 |
| `coverageMaskTexture` | 输入尺寸红通道 | 仅 `DYNAMIC_OBJECTS` 使用，正值选择该像素，即使运动为零 |
| `colorSpace` | `LINEAR`、`SRGB`、`UNKNOWN` | 描述送入算法的颜色转换特性，未声明时为 `UNKNOWN` |
| `exposureTexture` | 1 × 1 | 红通道为线性曝光乘数 |
| `reactiveMaskTexture` | 输入尺寸红通道 | `[0, 1]` 表示需降低历史权重的程度 |
| `transparencyMaskTexture` | 输入尺寸红通道 | `[0, 1]` 表示透明覆盖程度 |

可选纹理缺失时返回 `null`。外部数据源逐项补充或覆盖光影包声明，颜色空间为 `UNKNOWN` 时保留
光影包声明。完整运动图使用 `CAMERA_AND_DYNAMIC_OBJECTS`。只提供相机运动时使用 `CAMERA`，
Actinium 先复制输入再叠加可见动态几何。光影包和外部数据源同时提供局部运动时，先应用光影包
遮罩，再应用外部遮罩。外部局部运动只改写完整光影运动图中被选中的像素，原始图保持只读。

缺少相机运动时，Actinium 由当前深度和实际投影还原位置，用双精度计算前后帧渲染原点差，
再按两帧的稳定投影计算位移。深度为 1 的天空忽略相机平移。首帧、历史失效或重投影落在镜头后方
时输出零矢量。矩阵数组为 OpenGL 列主序。稳定矩阵不含抖动，实际矩阵包含宿主偏移与光影包声明的
附加偏移，禁止向运动矢量再次叠加两帧抖动差。

动态采集按实体或方块实体、模型部件和兼容的几何提交配对，使用实际的模型姿态与可见深度处理
普通模型、CEM、掉落物、可追踪的 TESR、阴影重放和第一人称物品。自定义渲染器直接提交的 GPU
几何以及顶点着色器驱动的水面和植被，可通过光影包或外部数据源提供精确矢量。无光影时，
粒子、雨雪和半透明物体使用实际绘制前后的颜色与深度差估计遮罩。精细半透明模式额外利用分层
合成得到的 alpha。有光影时使用半透明前深度估计变化，材质、发光和无深度写入的效果可由光影包
提供独立遮罩。

Iris 的手部参与世界重建。原版手部在超分后绘制，`PresentationFrame.nativeHand()` 在该路径提供
原生尺寸的 `RG16F` 位移、`R8` 覆盖和 `R32F` 手部深度。手部覆盖有效但缺少可配对几何的像素使用
零位移。水下和窒息覆盖效果在手部深度复制之后绘制，HUD 的深度清除不会修改这份快照。

## 光影包声明

普通光影包的执行顺序为 GBuffer、Deferred、Composite、Final、超分、原生叠加与界面。
要在色调映射前重建场景，光影包应在 `shaders/shaders.properties` 声明 `scene`，并在
Composite 结束前写好该场景和所需的辅助输入。Provider 通过
`acceptsShaderScene(internalFormat, colorSpace)` 明确接受。可以单独提供辅助纹理而省略
`scene`，此时 Actinium 仍在 Final 结束后处理世界颜色。

以下示例选用线性 HDR 场景和局部动态矢量。光影包必须另外在 GLSL 中指定目标格式并写入对应数据。

```properties
actinium.temporal.scene=colortex0
actinium.temporal.colorSpace=LINEAR
actinium.temporal.motion=colortex1
actinium.temporal.coverage=DYNAMIC_OBJECTS
actinium.temporal.motionMask=colortex5
actinium.temporal.exposure=colortex2
size.buffer.colortex2=1 1
actinium.temporal.reactiveMask=colortex3
actinium.temporal.transparencyMask=colortex4
actinium.temporal.jitter=packOffset
uniform.vec2.packOffset=vec2(0.25, -0.5)
```

`scene` 支持 `RGBA8`、`RGBA16F` 和 `RGBA32F`，`motion` 必须为 `RG16F`。
`coverage` 默认为 `CAMERA_AND_DYNAMIC_OBJECTS`。只有 `DYNAMIC_OBJECTS` 必须同时声明不同的
`motionMask`。颜色、运动和各类遮罩必须跟随世界尺寸，省略 `size.buffer` 或使用相对比例
`1.0 1.0`。曝光必须使用绝对尺寸 `1 1`。禁止使用需要整数采样器的附件。

`jitter` 必须指向光影包实际使用的 `vec2` 自定义 uniform 或变量。示例中的常量便于校验方向，
实际光影包应引用自身逐帧采样表达式，只报告在 Actinium 投影之外增加的输入像素偏移。
Actinium 检查 `TAA`、`TEMPORAL_AA` 和 `TEMPORAL_ANTIALIASING`，结果可通过
`WorldRenderContext.shaderPackTemporalAADetected()` 取得。光影包使用其他选项或硬编码 TAA 时，
作者应协调两套采样与历史滤波。允许叠加的时序 provider 必须显式返回
`toleratesShaderPackTemporalAA() == true`。

当 provider 接受场景时，Iris 的 final 光栅程序、计算程序和对应的 sampler、image 使用重建后
的场景。此时 `viewWidth`、`viewHeight` 和 `aspectRatio` 指向原生视口，输入尺寸可通过
`actiniumInputWidth` 和 `actiniumInputHeight` 读取。其他颜色附件及深度仍保留各自的输入尺寸，
使用整数像素坐标采样时必须换算坐标。帧历史继续使用光影包自己的原始缓冲区。拒绝重建场景时，
Final 保持世界输入尺寸，原 HDR 声明的颜色空间也不会套用于色调映射后的画面。

## UI、节奏与延迟

`hudlessTexture()` 含完整的世界后处理和原生手部。`completeTexture()` 含世界和全部界面。
自动提取时，主 framebuffer 的 alpha 在 HUD 绘制阶段临时记录覆盖率。GLSM 只在写入该目标时
调整混合和颜色掩码。结束时，Actinium 由两张画面和覆盖率提取 `RGBA8` 预乘 UI，随后恢复
原场景 alpha。普通半透明控件按源 alpha 叠加。反色准星、乘法暗角和加色效果使用实际颜色变化
计算重建原图所需的覆盖率。这类效果依赖背景，换到另一张插值画面后可能出现局部色差。

需要精确处理依赖目标 alpha 的模组界面时，可在渲染线程的 `FrameGenerationApi.acceptsUi()`
返回 `true` 后调用一次 `FrameGenerationApi.submitUi(texture)`。必须提供有完整 RGBA 通道、
原生尺寸且预乘 alpha 的独立二维纹理，保持到本帧呈现结束。合成时使用
`ui.rgb + scene.rgb * (1 - ui.a)`。

`FramePacer` 将限帧周期分配给当前批次，依据上一张实际交换结束时刻调整剩余间隔。驱动已按
垂直同步阻塞时避免重复等待。关闭限帧和垂直同步时，显示间隔取决于实际提交速度。生成器激活时，
若 CPU Render Ahead 设为正数，或设为 0 且光影自动启用预渲染队列，队列上限为一帧。
其余情况下队列保持关闭。交换后的队列等待时间单独计入 GPU 等待统计。
`GuiWorldFrames` 直接复用背景时跳过插帧，新的世界帧重新建立连续性。

## 可选的 Vulkan 呈现

默认路径将 addon 返回的二维 GL 纹理逐张复制到 OpenGL 后缓冲，最后由原版绘制真实帧。
Windows 上使用 Outlands 的 SDL OpenGL 窗口时，addon 可实现
`VulkanFrameGenerationSession`。此时独立的 Win32 子窗口承载 Vulkan surface 与交换链，
父窗口继续持有 OpenGL 上下文、焦点和输入。子窗口按 framebuffer 像素调整大小并独立处理窗口消息。
当同一批次的真实图像已由 Vulkan 呈现时，GLSM 跳过本次原生 GL 交换，保留消息处理与窗口尺寸检查。

Addon 负责选卡界面和配置。调用 `VulkanDevice.enumerate(instance)` 可按驱动顺序取得物理设备、
名称、UUID、厂商与设备 ID、设备类型、API 和驱动版本。使用 Vulkan 1.1 实例可查询设备 UUID。
驱动或实例未提供有效 UUID 时，`uuid()` 返回 `null`，该设备只能在当前实例中按句柄选择。
跨会话保存 UUID，创建新实例后在 `FrameGenerationProvider.open()` 中用保存的 `UUID savedId` 选择设备。

```java
VkPhysicalDevice physical = VulkanDevice.find(instance, savedId)
    .orElseThrow(() -> new IllegalStateException("Vulkan device unavailable: " + savedId))
    .physicalDevice();
```

目标设备缺失时 `find` 返回 `Optional.empty()`。Addon 必须在调用 `vkCreateDevice` 前检查所选设备的
队列、扩展和共享显存条件。切换显卡时，已启用的插件可依次调用 `FrameGenerationApi.deactivate()`
和 `FrameGenerationApi.activate(id)`，下一次世界帧会关闭旧会话并重新调用 `open()`。

- Addon 提供匹配宿主的 LWJGL Vulkan 绑定和共享图像使用的物理设备。实例必须启用
  `VK_KHR_surface` 与 `VK_KHR_win32_surface`，设备必须启用 `VK_KHR_swapchain`。
  `presentationQueue()` 和 `presentationQueueFamily()` 必须对应一个支持图形及该 surface 呈现的
  队列。Addon 必须与渲染线程串行访问该队列。
- Actinium 获得交换链图像后，对每张生成帧和最后的真实帧调用一次 `acquireImage(texture, size)`。
  Addon 必须返回原生尺寸、单采样、最优平铺的 `VK_FORMAT_R8G8B8A8_UNORM` 图像，支持
  `TRANSFER_SRC`，在呈现队列族以 `VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL` 提供。GL 底部为原点的
  图像可指定 `flipY=true`。显示颜色已经编码，禁止重复做 sRGB 转换。
- 每张 `VulkanImage` 使用不同的二值 `readySemaphore` 和 `releasedSemaphore`。Addon 必须在
  返回前提交共享副本的写入和就绪信号，必要时刷新生产该副本的 GL 上下文。Actinium 等待就绪，
  将图像复制到交换链并发出释放信号。禁止在本次提交成功前预排对释放信号的等待，否则提交失败时
  会永久阻塞。再次使用副本前必须等待上次成功提交的释放信号。失败提交涉及的对象在关闭会话时
  释放，禁止等待无法产生的信号。
- 支持 `VK_KHR_swapchain_maintenance1` 或 `VK_EXT_swapchain_maintenance1` 的设备，在创建设备时
  同时启用相应扩展和 `swapchainMaintenance1` 特性后才可返回
  `swapchainMaintenanceEnabled() == true`。该路径逐张等待呈现围栏。基础路径在重建或关闭时等待
  队列空闲。每张交换链图像有独立的呈现信号量。
- 窗口失效、最小化或跳过世界帧时，Actinium 隐藏子窗口并恢复原窗口显示。窗口尺寸与 surface
  尚未一致时跳过当前批次并重建历史。关闭时先释放交换链与 surface，再销毁子窗口，最后调用
  addon 的 `close()`。Addon 持有的设备与队列必须保持到该回调。

## 验证

在仓库根目录依次运行自动化检查和图形集成测试。图形测试要求可用的桌面驱动。

```bash
./gradlew check --no-daemon
./gradlew glIntegrationTest --no-daemon
./gradlew build --no-daemon
```

- `WorldRenderingMixinIntegrationTest` 在 1.12.2 的 Forge 类上应用真实 Mixin，验证世界开关、
  手部事件取消、HUD 分离、窗口交换与后续限帧的调用顺序。
- `WorldFrameDispatchGLTest` 使用实际 framebuffer 和测试 provider 验证两类算法的独立选择、
  首帧、原生手部、HDR 单次处理、失败恢复和历史提交。相机、动态模型、遮罩和 UI 的独立测试
  对纹理进行像素读回。
- `FinalPassInputsGLTest` 运行包含光栅与计算阶段的测试光影包，检查最终采样纹理、image、
  viewport、工作组和历史附件。多次半透明绘制的深度由 `RenderTargetsTranslucentDepthGLTest` 验证。
- `VulkanWindowGLTest` 和 `VulkanSwapchainGLTest` 使用隐藏的原生窗口与测试设备。2026 年 12 月 19 日，
  在启用 Khronos 核心与同步校验的环境下，RTX 4060 Laptop GPU 通过基础交换链和呈现围栏测试，
  AMD Radeon Graphics 通过基础测试，驱动缺少可选的交换链维护扩展。源图来自测试 VkImage，
  实际跨 API 共享由 addon 验证。

### 在游戏内导出一帧

在 Java 21 或更高版本的独立测试实例中，可以用测试模组检查输入图像。运行
`./gradlew worldRenderingClientProbeJar --no-daemon`，将
`build/verification/Actinium-world-rendering-probe.jar` 和普通版 Actinium 一起放入 `mods`。
测试模组使用帧生成注册表，必须先停用其他帧生成 provider。超分可以独立开启。

进入世界，移动视角或观察移动的生物，按一次左 Ctrl + 左 Alt + F7。快捷键也可以在背包、聊天和
JEI 界面中使用。采集这些界面前，将 `界面背景世界帧率上限` 暂时设为 `0`，避免复用背景时打断运动历史。
测试模组等待连续的真实帧，
跳过历史重置帧，在下一张有效帧的回调内读取纹理。真实帧完成交换后，测试模组写入
`screenshots/actinium-world/frame-*/frame.txt` 并注销本次请求。可在 `latest.log` 搜索
`Actinium/WorldProbe` 找到目录。只检查含 `frame.txt` 的目录，未完成交换的目录可能只有部分图像。

| 文件 | 检查方法 |
|---|---|
| `frame.txt` | 核对真实帧编号、间隔、输入与输出尺寸、投影抖动、颜色空间、运动覆盖范围和曝光可用性 |
| `motion.png`、`hand-motion.png` | 静止为中灰，红色和绿色分别表示向右和向上的位移。每个输入像素对应 8 级色差，超出通道范围时截断 |
| `reactive.png`、`transparency.png` | 越亮表示反应越强或透明覆盖越高。缺少对应输入时省略该文件 |
| `hudless.png`、`complete.png`、`ui.png` | 将 `ui.png` 以普通透明度叠加到无 HUD 图上，核对准星、文字和物品栏与完整画面是否一致。PNG 已将预乘颜色还原为直通 alpha |
| `hand-coverage.png`、`hand-depth.png` | 无光影时检查原生手部轮廓与窗口深度。Iris 手部在世界阶段绘制，省略三份独立手部图像 |

该工具只采集输入，返回空的生成帧列表。PNG 编码和同步读回会暂时阻塞渲染线程。
测帧间隔与输入延迟前请移除测试模组，启用要验证的插帧算法。截图可能包含聊天和界面内容。

### 游戏内回归

建议固定同一存档和视角，先记录无扩展的画面与帧间隔，再逐项启用测试 provider。下表为待实机核对的场景。

| 场景 | 操作 | 检查结果 |
|---|---|---|
| 无光影，12 区块 | 原生尺寸仅插帧，再切换低分辨率超分和等分辨率重建 | 相机平移时近景位移大于远景，天空平移为零，转动视角时天空跟随旋转 |
| 模型与手部 | 观察行走生物、摆动的手臂、掉落物和箱盖，主副手分别拿方块与玻璃，潜入水中 | 动作与模型一致，左右手各绘制一次，水下覆盖层不进入手部遮罩 |
| 半透明与粒子 | 切换普通和精细半透明，观察玻璃、雨雪、火焰和水面，启用 Lumenized 后重复 | 遮罩跟随可见变化，水面深度保持稳定，手部不留下相机拖影 |
| 光影包 | 先用普通 BSL 或 Complementary，再用声明时序输入的测试包，切换 TAA 和曝光 | 默认包在 Final 后处理，适配包接受 HDR 时以原生尺寸执行 Final，拒绝时颜色与深度完整 |
| UI 与生命周期 | 打开聊天、背包和 JEI，显示 Toast，切换 F1、F3、第三人称、维度、窗口大小，暂停后恢复 | 准星和文字稳定，跳帧与切换后首帧无插值，屏幕恢复后无旧图残留 |
| 帧节奏与窗口 | 每帧分别返回零、一张和多张图，切换垂直同步、帧率上限及 GUI 世界限帧 | 生成帧先于真实帧，事件每轮正常处理，窗口切换后输入与缩放正常 |

厂商算法的重建质量、输入延迟和显存开销需要配合对应 addon 测量。记录 GPU、驱动、光影预设、
输入及输出分辨率、每批图像数和真实帧与生成帧各自的间隔，才能比较各组合的实际效果。
