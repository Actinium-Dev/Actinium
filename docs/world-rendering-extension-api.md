# Actinium 世界渲染扩展与超分架构提案

状态：设计提案。本文以 Minecraft 1.12.2、Cleanroom Loader 和 Actinium `0fdda569b` 为基线。下文的 Java 签名、扩展能力和验收条件供实现与评审使用，当前发布物尚未提供这些接口。

Actinium 负责在正确的渲染阶段交付尺寸一致的世界颜色、深度和相机数据，并在 Forge 继续绘制前恢复原生目标。第三方 addon 选择渲染尺寸、生成抖动序列、执行重建、维护算法历史和分发所需的 SDK。算法可以在原生尺寸下运行，也可以把低分辨率输入放大到窗口像素尺寸。

首个验收对象是 Anime4K-SR 的空间和时序两种模式。FSR 1 可作为只读颜色的参考实现。FSR 2、FSR 3.1 超分、DLSS Super Resolution、DLAA 和 XeSS 用于检验扩展设计。各算法的支持状态以对应 addon、后端和硬件的实测为准。任务依赖、交付物和验收场景见[开发计划](world-rendering-extension-plan.md)。

## 现有管线与尺寸错位

[`DeferredWorldRenderingPipeline`](../shader/src/main/java/net/coderbot/iris/pipeline/DeferredWorldRenderingPipeline.java) 在构造和 `prepareRenderTargets()` 时从 Minecraft 主 framebuffer 取得尺寸、深度纹理和附件版本。[`RenderTargets`](../shader/src/main/java/net/coderbot/iris/rendertarget/RenderTargets.java) 把该深度挂到 G-buffer，[`IrisSamplers`](../shader/src/main/java/net/coderbot/iris/samplers/IrisSamplers.java) 将它作为 `depthtex0` 供光影包读取。`depthtex1` 和 `depthtex2` 各自分配存储。[`FinalPassRenderer`](../shader/src/main/java/net/coderbot/iris/postprocess/FinalPassRenderer.java) 将最终颜色写入主颜色纹理。

例如输出为 `1920 × 1057`，addon 请求 `960 × 528`。如果只缩小视口、颜色目标和两张深度快照，世界深度就只写入原生深度纹理的左下角。相同的归一化 UV 在颜色和深度中指向不同的场景位置。只改采样器还会让光影包读到与几何写入不同的附件。

启用重建时，Actinium 必须在清屏前选定独立的世界 framebuffer。上例中，最终输入颜色和 `depthtex0/1/2` 均为 `960 × 528`，主 framebuffer 保持 `1920 × 1057`。光影包固定尺寸、相对缩放、阴影贴图和 DH 独立深度各自遵循对应规则。禁止用全局修改 `displayWidth`、`displayHeight`、GUI 比例或反复重建主 framebuffer 的方式切换尺寸。

## 模块和资源所有权

| 位置 | 负责的行为与资源 |
| --- | --- |
| 根项目 `com.dhj.actinium.api.render.world` | 版本查询、逐帧信息、阶段与只读资源描述。公开签名使用 JDK 和 Actinium API 类型，避免暴露构建时重定位的 JOML 或 LWJGL 类型。 |
| 根项目 `api.render.upscaling` | 注册输出提供方、协商需求、选择输入尺寸、请求抖动、调用重建并通知历史失效。 |
| 根项目 `api.render.interop` | 按后端分别提供回调期间有效的原生资源访问。OpenGL 端提供纹理和 FBO 编号。 |
| 根项目 `render/` | 拥有世界目标、输出绑定、帧状态和已提交的相机快照。连接 Minecraft、Forge、Iris、分层半透明和 GUI 缓存。Mixin 只连接调用点。 |
| `shader/` | 通过本模块定义的世界目标查询接口取得本次绘制目标，管理光影包的颜色附件、深度快照、image、SSBO 和各 pass。 |
| `glsm/` 与后端 | 跟踪状态、执行资源复制与同步、报告当前上下文的实际能力。`celeritas-common/` 使用本次视图的矩阵与视口。 |
| addon | 拥有算法程序、内部纹理、历史、计时查询、质量预设和厂商库。必须释放自身资源，禁止销毁或重新分配借用的附件。 |

遵循[跨模块桥约定](bridges.md)：查询接口由调用方模块定义，根项目在 `Actinium.onConstruct` 注册实现。未进入重建视图时查询返回原有目标。子项目禁止导入根项目类型。新增 Mixin 必须由 `MixinConfigurationTest` 覆盖，第三方类引用放入按安装情况加载的配置。

## 公开接口与协商

以下按类型列出拟公开的关键签名。注册对象描述算法需求，激活后创建的会话持有 GPU 资源。客户端在渲染线程调用 `WorldRenderingApi.register(id, provider)`，取得 `Registration`；`id` 使用 `namespace:path`。`Registration.close()` 只注销对应注册，重复关闭无副作用。

```java
public interface WorldRenderProvider {
    Requirements requirements();
    UpscalingSession open(NegotiatedCapabilities capabilities);
}

public interface UpscalingSession {
    FramePlan plan(WorldRenderContext context);
    void upscale(WorldRenderFrame frame);
    void close(CloseReason reason);
}

public enum CloseReason { DEACTIVATED, RECONFIGURED, FAILED, DEVICE_LOST }

public interface TemporalSession extends UpscalingSession {
    void invalidateHistory(Set<HistoryResetReason> reasons);
    ProjectionJitter jitter(FrameTiming timing, RenderSize input);
}

public record RenderSize(int width, int height) {}
public record ProjectionJitter(float x, float y) {}
```

`WorldRenderingApi` 提供 `majorVersion()`、`minorVersion()`、`register`、`activate(id)`、`deactivate()` 和按 ID 查询的可用性报告。注册只登记，不自动启用。拒绝重复 ID；同一时间只允许一个输出提供方。回调内提出的变更延后至帧边界执行。显式切换时先协商并调用新提供方的 `open()`，成功后才替换并关闭旧会话。失败时报告原因，释放新申请的资源并保留原会话。注销当前提供方必须先停用并关闭其会话。

同一主版本保留已有方法描述符和公开 record 构造器；通过可选子接口、带确定默认行为的方法或新的资源键扩展。能力键使用稳定名称，禁止持久化枚举序号。跨主版本必须在加载依赖该版本的实现类前检查兼容性。用已编译的旧 addon 对新版 remap Jar 做二进制回归。

### 资源需求与能力判定

`Requirements` 分别声明必需和可选的资源、后端访问方式、处理阶段和输入格式限制。Actinium 在激活、上下文变化、光影重载及渲染路径变化时，求出设备、后端、当前管线和选定阶段共同支持的能力。`NegotiatedCapabilities` 固定本会话可用的资源及约定。只有协商成功才调用 `open`。

| 需求 | 交付条件 |
| --- | --- |
| `COLOR`、`OUTPUT` | 提供安全可读的场景颜色和独立可写的原生目标，已知实际存储格式和采样数。 |
| `DEPTH` | 提供同尺寸、可采样的当前场景深度及编码。颜色算法可省略深度输入，Actinium 仍须维护世界遮挡。 |
| `PRE_HAND_DEPTH` | Iris `depthtex2`，本帧不透明手部绘制之前的深度快照。 |
| `PRE_TRANSLUCENT_DEPTH` | Iris `depthtex1`，本帧半透明阶段之前的深度快照，可能包含手部。 |
| `CAMERA_MATRICES`、`HAND_MATRICES` | 提供实际绘制时的相机数据和手部采集能力。手部可见性是逐帧状态。 |
| `PROJECTION_JITTER` | 管线可以统一控制相关投影，提供方实现 `TemporalSession`，且已排除其他抖动来源。 |
| `OPENGL` | 当前上下文允许使用协商的纹理、FBO 及读写方式。Compute、image 格式和同步能力分别检查。 |

必需能力缺失时返回缺少的键、阶段、格式或设备限制，拒绝启用该配置。可选能力通过协商结果显式查询。交付前还须确认本帧已生成必需输入；缺失时按重建失败处理，禁止使用上一帧快照、纹理编号 `0`、单位矩阵或空速度图冒充有效数据。算法需要从时序模式切到空间模式时，由 addon 明确选择另一组需求并重新协商。

### 帧计划与输入输出

`WorldRenderContext` 提供输出像素尺寸、`partialTicks`、当前视图和光影身份。`plan` 返回 `FramePlan.bypass()` 或 `FramePlan.process(RenderSize)`。前者沿用原生路径，后者即使输入等于输出也执行回调，供原生抗锯齿或锐化使用。尺寸以整数像素为准，每轴必须在 `1` 到输出对应尺寸之间，且满足设备、格式与算法限制。取整策略归提供方；禁止在后续 pass 重新按比例推算。窗口无有效像素时暂停处理。

```java
public interface WorldRenderFrame {
    FrameTiming timing();
    WorldRenderTarget source();
    WorldRenderTarget output();
    ProjectionJitter appliedJitter();
    boolean historyValid();
    <T> Optional<T> find(ResourceKey<T> key);
}

public interface WorldRenderTarget {
    RenderSize size();
    TextureInfo color();
    long generation();
}

public interface OpenGlFrame {
    int sourceTexture();
    int outputFramebuffer();
    int outputTexture();
}
```

`size()` 为有效区域，`TextureInfo` 分别描述存储宽高、有效矩形、内部格式、采样数、纹理原点、传递函数、动态范围、预曝光及 Tone Mapping 状态。每张纹理单独描述。光影包可在 `composite` 或 `final` 中任意处理颜色，无法确定的语义标记为 `UNKNOWN`。浮点格式只说明存储方式。要求线性 HDR 的提供方必须在已知符合条件的阶段激活。

`find` 用类型化键查询当前阶段的深度视图、相机、手部和后端访问对象。深度视图包含 `TextureInfo`、深度范围、正向或反向 Z、是否线性化及对应后端的只读访问。`OpenGlFrame` 中三个编号分别对应输入颜色、输出 FBO 和输出颜色纹理。首版输入为完整单采样 `GL_TEXTURE_2D`，有效区域从左下角 `(0, 0)` 开始，存储尺寸等于渲染尺寸。输出按实际附件描述，提供方必须覆盖全部有效像素，仅写颜色。

上下文、帧、矩阵视图和原生编号只在对应回调期间有效。需要跨帧的数据必须自行复制。输出与输入禁止引用同一存储；需要读写同一中间结果的算法自行分配临时目标。`generation()` 在上下文、对象或底层存储替换时改变，GL 名称复用也必须区分。

### 接入示例

以下示例展示 addon 已有 `provider`、`chain` 和类型化资源键时的调用方式。注册句柄由 addon 保存到卸载时。`chain.run` 表示 addon 自有的空间算法，负责完整写入目标颜色。

```java
Registration registration = WorldRenderingApi.register("anime4ksr:spatial", provider);
WorldRenderingApi.activate("anime4ksr:spatial");
```

```java
@Override
public FramePlan plan(WorldRenderContext context) {
    RenderSize output = context.outputSize();
    return FramePlan.process(new RenderSize(
        Math.ceilDiv(output.width(), 2), Math.ceilDiv(output.height(), 2)));
}

@Override
public void upscale(WorldRenderFrame frame) {
    OpenGlFrame gl = frame.find(OPENGL).orElseThrow();
    chain.run(gl.sourceTexture(), frame.source().size(),
        gl.outputTexture(), frame.output().size());
}
```

示例采用向上取整，`1057` 行对应 `529` 行；前文的 `528` 行展示另一种合法取整。两种情况下 Actinium 都必须按请求的实际尺寸创建颜色与深度附件。

## 一帧的执行顺序

[`EntityRendererIrisMixin`](../src/main/java/com/dhj/actinium/mixin/features/iris/EntityRendererIrisMixin.java) 的 `actinium$guardRenderWorldPassRecursion` 已经包围 `renderWorldPass`，`actinium$finalizeIrisWorld` 位于 `ForgeHooksClient.dispatchRenderLast` 调用前。两个位置分别负责进入世界绘制和结束重建。必须把无光影分支也接入同一个输出位置，避免重复调用或提前返回。

```text
GuiWorldFrames.restoreIfReusable() 命中 → 恢复原生背景 → HUD / GUI
实际外层世界视图
  → 确认管线与会话 → 查询帧计划 → 选定世界目标 → 处理历史失效 → 取得抖动
  → 世界视口和清屏，建立相机，记录矩阵
  ├─ Iris：不透明世界 → depthtex2 → 不透明手部 → depthtex1 → deferred
  │        → 半透明世界与天气 → 资源包覆盖绘制 → 半透明手部
  │        → 中心深度 → composite → final 或颜色复制
  └─ 无光影：世界各层 → 精细半透明合成（启用时）→ 资源包覆盖绘制
  → 结束世界目标重定向 → upscale → 同步主场景深度 → 恢复原生视口与相机
  → RenderWorldLastEvent → 原版手部阶段 → 实体轮廓合成 → 原版 ShaderGroup
  → GuiWorldFrames.finishWorldPass() → 物品激活动画、HUD、GUI
```

当前 `actinium$beginIrisWorld` 在首次清屏后才调用 `Iris.tryLoadShaderpackWhenPossible()` 和 `preparePipeline()`。清屏前必须检查待重载标志、维度和管线身份。若本帧仍需延迟加载或切换管线，本帧按原生路径完成初始化并使历史失效，下一帧再按实际管线协商。帧计划确定后收到的新重载请求排到下一帧边界处理。

`RenderWorldRecursionGuard` 只允许外层单视图进入重建。阴影、嵌套世界和离屏预览保存各自的目标及矩阵，返回时恢复调用方，禁止重复查询尺寸、递增帧号或调用输出。红蓝立体模式有两次眼睛绘制，首版拒绝在该模式激活。替代渲染器若跳过上述入口，必须由独立适配验证成对的进入和退出时机。

### 阶段和权限

首版仅开放帧计划和独占的最终颜色输出。下表定义后续观察与图像处理扩展的阶段。按管线公布可用阶段，禁止通过同名回调伪造缺失的 Iris pass。

| 阶段 | 有效数据 | 允许的操作 |
| --- | --- | --- |
| `BEFORE_WORLD` | 输出描述、会话能力和帧时间 | 决定尺寸与抖动，禁止读取尚未生成的图像。 |
| `AFTER_OPAQUE` | 不透明几何完成后的场景深度，Iris 手部绘制前快照 | 只读观察。 |
| `BEFORE_TRANSLUCENTS` | Iris 不透明手部之后的 `depthtex1` 或无光影当前深度 | 只读观察；Bloom 重入沿用首次快照。 |
| `AFTER_TRANSLUCENTS` | 半透明场景和晚绘制内容 | 只读观察。在无光影路径等待分层合成完成。 |
| `BEFORE_COMPOSITE`、`AFTER_COMPOSITE` | Iris 各阶段实际读取的一侧颜色附件，保留 pack 的翻转关系 | 仅开放能确认语义的输入；处理结果写独立目标，必须声明后续读者。 |
| `AFTER_FINAL` | 最终场景颜色和原始世界深度，无光影时为完成合成的场景 | 唯一输出会话写原生颜色。 |
| `BEFORE_HUD` | 原生后处理后的颜色 | 只读观察，世界深度可能已被清除。 |

同阶段的观察者按注册顺序执行，只能读取声明过的资源。将来允许多个图像处理器时，必须在激活前确定输入、独立输出及执行顺序，拒绝资源依赖环和多个写入方争用同一附件。观察者与处理器都无权替换主 framebuffer 的附件。

### 光影和无光影的手部差异

光影模式下，[`MixinRenderGlobal`](../src/main/java/com/dhj/actinium/mixin/vintage/core/terrain/MixinRenderGlobal.java) 在半透明地形前调用 `beginHand()`、`renderSolid()`、`beginTranslucents()`。半透明手部在 `finalizeLevelRendering()` 前绘制。普通手持物品随场景一起重建。原版 `renderHand()` 仍保留 Forge 事件和覆盖效果，禁止为超分再次发布 `RenderHandEvent` 或重画模型。

无光影时，原版手部在 `RenderWorldLastEvent` 之后绘制，使用原生分辨率，不参与本次重建。`RenderHandEvent` 的第三方绘制遵循事件实际触发时的目标。HUD、原版屏幕效果和 GUI 均使用原生尺寸。

## 渲染目标的建立、切换和回写

`Minecraft.getFramebuffer()` 保留原生主目标语义。引入作用于当前渲染线程和视图的世界目标查询，明确区分世界、阴影、嵌套视图、实体轮廓与原生输出。只在世界几何和世界后处理范围内将主目标重绑导向当前世界目标。`bindFramebuffer(false)` 在目标尺寸变化时也必须校正视口。保留原版 `ShaderGroup` 持有的主目标引用。

1. 在 `TranslucencyLayers.beginFrame()` 及原版首次 `viewport`、`clear` 前确定世界目标。首版要求单采样、可采样深度、可复制的颜色及匹配的深度和模板格式。世界颜色沿用主颜色附件的可写格式。完整检查 FBO、纹理大小、显存分配结果和设备限制后再启用新目标。首帧和后续帧均按场景清屏规则清理独立深度，禁止依赖主目标清屏或 Iris 的颜色清理。
2. 绑定目标时比较上下文、目标身份、附件编号、存储代次、尺寸和格式。`RenderTargets.resizeIfNeeded()` 目前以深度版本判断重挂；两个 framebuffer 可能使用相同版本。切换目标时必须重挂所有引用场景深度的 FBO，排除两张快照的目标和 DH 外部管理的附件。深度模板格式变化时一并处理旧模板绑定。
3. `depthtex0` 始终引用实际写入几何深度的纹理。`depthtex2` 保存不透明手部之前的深度，`depthtex1` 保存半透明阶段前的深度，可能包含手部。只有完成复制后才能读取快照。保留 `onLevelRenderStart()` 及首次半透明复制保护。关闭超分后必须重新指向原生主深度和主颜色。
4. `final` 的 `colorHolder` 指向世界颜色；无 `final` 时把正确翻转侧的 `colortex0` 写入世界颜色。源与目标范围不等时必须显式按有效矩形缩放并验证格式，禁止用 `copyTexSubImage2D` 做缩放。保留光影包的交换、mipmap 和历史缓冲规则。回调读取独立世界颜色，允许 addon 先写私有浮点纹理，再按输出格式复制或绘制。
5. 超分完成后，Actinium 绑定世界 FBO 为读目标、原生主 FBO 为写目标，关闭裁剪，按各自完整像素范围使用 `GL_NEAREST` 和 `GL_DEPTH_BUFFER_BIT` 执行深度 blit。仅当格式和采样数满足复制要求时启用。保留主模板内容，禁止把模板位随深度直接覆盖。依赖跨阶段共享模板写入的模组必须先验证其模板传递规则，否则在进入绘制前拒绝该组合。
6. `RenderWorldLastEvent` 前结束重定向，恢复主 FBO、原生视口、世界视图和无抖动投影。深度采用当前光栅采样位置，边缘可能与时序重建颜色相差亚像素，必须检查扫描波和跨帧遮挡。尺寸变化时先建立新资源并切换依赖，再释放已解除引用且 GPU 使用结束的旧资源。停用、世界卸载和上下文销毁时按依赖顺序释放。

### 源码接入清单

| 现有位置 | 必须处理的行为 |
| --- | --- |
| `EntityRendererIrisMixin`、`FramebufferIrisMixin`、`MinecraftFramebufferHelper` | 在首次清屏前绑定世界目标，区分中途恢复世界和最终恢复主目标。把原版按显示尺寸重设的世界 viewport 改为本次视图尺寸，保留独立 FBO 的视口。 |
| `DeferredWorldRenderingPipeline`、`RenderTargets`、`ClearPassCreator` | 构造和逐帧准备使用同一尺寸来源。目标变化时更新 clear pass、各合成 pass、相对尺寸 image、SSBO 和 setup compute；仅附件身份变化时也检查绑定。 |
| `ViewportUniforms`、`CompositeRenderer`、`FinalPassRenderer` | `viewWidth`、`viewHeight`、`aspectRatio`、屏幕相对 dispatch 和最终视口来自世界尺寸。保留 pack 的 viewport、工作组、固定和相对尺寸指定。 |
| `CenterDepthSampler`、`ShadowRenderer`、`ShadowCompositeRenderer` | 中心深度读取世界深度，保留 `1 × 1` 采样目标。区分阴影尺寸和屏幕相对 dispatch，离开阴影时恢复调用方视口。 |
| `DHCompatInternal`、DH 事件与地形程序 | DH 自管 LOD 目标；按真实 LOD 尺寸、版本和投影重连。DH 深度单独描述，禁止混作 `depthtex0`。无法协调视口、比例或抖动时拒绝受影响的能力。 |
| [`TranslucencyLayers`](../src/main/java/com/dhj/actinium/render/translucency/TranslucencyLayers.java)、`TranslucentPeel`、`ActiniumWorldRenderer` | 无光影时地形、实体、TESR、粒子和天气共享世界视图。分层重定向优先于世界重绑，深度采集和 `composite()` 写回同一世界目标；完成 `drawPackOverlay()` 后才重建。 |
| `RenderGlobalIrisMixin`、`EntityOutlinePass` | 轮廓采集使用自己的原生目标和匹配的视口、投影，结束后恢复世界 pass。按原有顺序在手部后合成轮廓并执行原版后处理。 |
| [`GuiWorldFrames`](../src/main/java/com/dhj/actinium/render/fps/GuiWorldFrames.java)、`GuiWorldFrameTransformer` | 在原版后处理后保存原生背景。提供方、设置或资源代次变化时丢弃缓存，复用帧直接绘制 HUD，不执行重建。 |

## 时序数据与历史

`FrameTiming` 包含候选帧号、距上一成功重建帧的单调时间差（秒）和 `partialTicks`。首帧时间差为零。一次 `plan` 成功选择处理后，先通知已知失效原因，再按候选帧号请求一次 `jitter`。只有输出颜色和深度回写均成功才提交帧号、前帧矩阵及抖动相位。addon 必须按候选帧号索引序列，禁止在 `renderWorld` 入口自行递增。

| 事件 | 历史处理 |
| --- | --- |
| 新会话、第一次绘制、主动旁路后恢复 | `INITIAL_FRAME` 或 `PROVIDER_CHANGED`、`RESUMED`，当前帧只建立新历史。 |
| 输入尺寸、输出尺寸、附件存储、光影发生变化 | 分别报告 `RENDER_SIZE_CHANGED`、`OUTPUT_SIZE_CHANGED`、`TARGET_RECREATED`、`SHADER_RELOADED`。首版逐次重置；动态尺寸连续复用需另行协商。 |
| 世界、维度、观察实体、视角切换或视点跳变 | 报告 `WORLD_CHANGED`、`DIMENSION_CHANGED`、`CAMERA_CHANGED`、`CAMERA_CUT`。使用双精度世界位置区分真实移动与渲染原点平移。 |
| GUI 背景缓存命中、阴影或嵌套视图 | 停止推进。复用背景后下一次实际重建报告 `RESUMED`；同一世界帧内的阴影与嵌套绘制不打断历史。 |
| 绘制中断、回调异常、设备重建 | 丢弃未提交帧，报告 `FRAME_INTERRUPTED` 或 `DEVICE_CHANGED`。上下文更换必须重新协商并创建会话。 |

合并同一时点的全部失效原因。若相机建立后才发现切换，必须在 `upscale` 前补发通知，保留本帧已施加的偏移。`historyValid()` 仅表示宿主允许使用上一帧；算法自行判断私有缓冲是否有效。历史失效时前帧矩阵标记为缺失。光影包自己的 `gbufferPrevious*` 仍按原来的绘制时序更新，禁止通过读取 uniform 的次数推进 addon 历史。

### 坐标、投影和手部

`CameraMatrices` 描述当前与上一成功帧的无抖动投影 `P`、实际投影、模型视图 `V`、双精度渲染原点 `O` 与相机位置、近远裁剪面和深度范围。矩阵按列主序存储，左乘列向量，向调用方提供复制到指定数组的方法。世界点 `X` 的无抖动裁剪坐标为 `P · V · (X − O, 1)`。必须保证 `V` 与 `O` 配对，避免重复扣除相机平移。

使用 OpenGL 左下角原点，偏移单位为输入像素，向右和向上为正。对 `W × H` 的输入，把 `(2jx/W, 2jy/H) × clip.w` 加到裁剪坐标 `xy`，保留 `z`、`w`。读取当前样本时使用 `uv + (jx/W, jy/H)`。其他后端在交付前转换坐标或明确报告约定。重投影静态几何时，使用无抖动矩阵和双精度原点差：

```text
clipPrevious = Pprev · Vprev · Translate(Ocur − Oprev) · inverse(Pcur · Vcur) · clipCurrent
```

在实际世界投影建立后、`ActiveRenderInfo` 和 Iris 捕获之前应用抖动。天空、云层和手部重新建立投影时从无抖动版本施加同一像素偏移，禁止重复累加。阴影绘制、GUI 和原生覆盖效果使用各自的投影。`ShadowRenderer.createShadowFrustum()` 还会读取主视图或 DH 投影，必须为视锥裁剪提供覆盖整个抖动范围的无抖动投影，避免边缘投影物逐帧进出阴影列表。

若光影包在 GLSL 内另加抖动或执行 TAA，必须先禁用冲突选项或由光影包声明协作方式；未知配置须经明确确认才能启用宿主抖动。抖动必须为有限值，提供方在协商时声明每轴最大绝对偏移，超出范围的帧请求在绘制前拒绝。未请求抖动时返回零偏移。

[`HandRenderer`](../shader/src/main/java/net/coderbot/iris/pipeline/HandRenderer.java) 当前按 `0.125` 压缩投影 Z，手部还包含相机受伤和行走摆动。按主手、副手、裸臂和实际绘制阶段记录当前及前帧的投影、模型视图、压缩参数和有效性。采集位置要覆盖 `rotateArm` 后的手持变换与裸臂实际绘制变换。缺席、首次出现、事件取消或无法追踪的替换绘制须标记缺失。深度范围会与世界几何重叠，禁止把固定区间当作精确手部遮罩。

## OpenGL 回调与失败处理

在渲染线程退出世界目标重定向后，Actinium 绑定输出 FBO，设置原生 viewport、单一颜色写入附件、完整颜色掩码、program 和 VAO 为 `0`、活动纹理单元为 `0`。全屏绘制使用 `GL_FILL`，关闭剔除、裁剪、混合、深度测试、深度写入及模板测试。addon 绑定自己的程序、采样器、VAO 和中间目标，必须按协商的颜色编码设置 sRGB 写入。禁止更换宿主附件、修改输入采样参数或自行提交呈现。

所有 GL 调用必须经过 GLSM 可追踪的路径。宿主的 `try/finally` 必须覆盖输出回调、失败时的颜色复制和深度 blit。宿主与 addon 仅在原上下文仍然有效且当前绑定时执行 GL 恢复操作。设备丢失时直接结束逻辑作用域，按 `DEVICE_LOST` 关闭会话。

正常退出或可恢复异常发生时，宿主绑定原生主目标作为读写 FBO，恢复其 draw/read buffer 和 viewport，再恢复裁剪、程序、VAO、纹理单元、混合、颜色与深度掩码、深度、模板、剔除、多边形模式和 sRGB 状态。addon 必须在退出前恢复自己使用的逐单元纹理、sampler、image、SSBO 等绑定。`MinecraftFramebufferHelper.restoreMainFramebuffer(true)` 仅恢复部分状态，必须补齐差异并确保 GLSM 缓存与驱动一致。

Compute 写入方负责下一次访问所需的可见性。例如 `imageStore` 后由 sampler 读取使用 `GL_TEXTURE_FETCH_BARRIER_BIT`，由 image 读写使用 `GL_SHADER_IMAGE_ACCESS_BARRIER_BIT`，由 FBO 读取使用 `GL_FRAMEBUFFER_BARRIER_BIT`。同一结果有多个读者时合并对应位。跨队列或跨 API 另需所有权转移和信号量，禁止以逐帧 `glFinish` 或 CPU 读回代替同步。

| 失败位置 | 处理规则 |
| --- | --- |
| 注册、协商或帧计划无效 | 明确返回违规参数和提供方 ID。清屏前释放失败申请的资源，在原生目标绘制，停用失败配置。 |
| 世界已绘制，addon 抛出异常或输出失败 | 记录异常、帧号、后端、输入输出尺寸与资源代次，恢复状态。输入仍有效时由宿主完整覆盖主颜色，使用已验证的颜色缩放路径并恢复场景深度。禁止再次调用世界绘制或发布事件。丢弃历史并停用故障会话。 |
| 输入失效、深度恢复失败或设备丢失 | 中止本次输出，禁止继续使用失效句柄、缓存损坏画面或以错误深度派发事件。交给宿主渲染错误处理；有效上下文重建后重新协商。 |
| 会话结束 | 停止新回调。正常停用、重新协商或算法失败时等待 GPU 对旧资源的最后一次使用完成，在有效上下文内调用一次 `close(reason)`，再释放宿主目标。设备丢失时跳过等待，调用一次 `close(DEVICE_LOST)` 仅释放 CPU 和 SDK 侧可安全释放的资源，废弃旧上下文编号，禁止在新上下文删除同号对象。 |

未启用提供方时沿用原生路径，禁止额外分配目标、执行复制或读取矩阵。稳定尺寸下复用资源和帧视图，避免逐帧创建集合或同步查询驱动。通过现有 `RenderProfiling`、`GpuTimings` 和 GUI DEBUG 选项记录尺寸、帧号、重建、深度复制、等待、失效原因和资源重建次数。按世界帧与显示帧分别计量。

## Anime4K-SR 迁移

依据作者对 `1.0.0`、`temporal-hand-detail` 的说明，现有修改版使用 `IRenderResolutionApi` 和六参数或九参数回调。主线基线中未提供这些符号。收到对应 fork 和 addon 源码后再核对旧签名及发布范围。正式接入走公开类型，禁止依赖反射或内部 Iris 字段。

| 现有行为 | 新接口下的迁移方式 |
| --- | --- |
| `InternalResolution` 设比例并读回宽高 | `plan` 返回实际像素尺寸。关闭处理使用 `bypass()`，原生尺寸跑空间链使用等尺寸 `process`。 |
| `PostProcess` 从主颜色左下角截取有效区域 | 直接读取 `sourceTexture()`。高倍率细节校正若需要 `input_RASTER`，从独立世界颜色提供样本，保留所需的格式转换。 |
| `OutputTarget` 暂存 `RGBA16F`，再复制到 `targetTexture` | 保留私有暂存。按输出实际存储格式和编码选择复制或绘制到 `outputTexture()` 对应的颜色附件。 |
| `JitterMixin`、`HandTemporalMixin` 捕获和修改矩阵 | addon 生成 Halton 偏移，宿主应用并返回实际值、相机和手部信息。迁移时同时关闭旧注入，避免重复偏移。 |
| `TemporalAccumulator` 计算重投影、光流与历史拒绝 | 读取同尺寸原始深度和未抖动矩阵。addon 持有两张 `RGBA16F` 历史和 `R8UI` 计数纹理，接收失效通知。当前算法无需宿主生成运动矢量。 |
| `renderWorld` 返回时再执行的旧处理入口 | 激活正式会话时只运行 `AFTER_FINAL`，避免第二次重建和读取已被原版手部阶段清除的深度。 |

## 高级重建与后端扩展

以下能力在对应实现通过验收后按需开放。首版禁止为尚无使用者的资源分配显存或额外重放场景。

### 运动矢量、遮罩和曝光

运动矢量以当前像素指向上一成功帧中同一表面的位置，单位为输入像素，约定 `previousUV = currentUV + motion / renderSize`。使用未抖动位置，描述中标出尺寸、方向、坐标原点、有效区域和是否包含抖动。首选双通道浮点纹理。历史缺失、遮挡变化或无法跟踪时独立标记无效，零向量保留给静止表面。addon 按 SDK 要求换算符号和比例。

静态地形可由深度及相机矩阵重建。天空去掉相机平移，云层需考虑自身位移，DH 使用单独投影。动态实体、骨骼、TESR、粒子及手部还需稳定的实例标识和前后帧变换。身份复用、模型切换、首次可见和光影包顶点动画都可能使历史失效。必须区分仅相机运动和包含动态几何的速度能力，禁止以相机重投影满足完整速度请求。

透明材质、无深度粒子、附魔光效和 Bloom 可利用现有材质分类与半透明分层生成响应遮罩及透明合成遮罩。分别描述含义、覆盖率、写入阶段和归一化范围。与光影包协作时明确哪些像素经过后处理。曝光、线性深度、法线和材质同样需要显式的单位与编码，禁止按 `colortex` 序号猜测。每个候选输入都要验证与当前场景的空间和时间对齐。

### 算法与呈现路径

| 目标 | Actinium 需要验证的条件 | addon 工作 |
| --- | --- | --- |
| [FSR 1](https://github.com/GPUOpen-Effects/FidelityFX-FSR)、NIS、空间 Anime4K | 最终颜色、有效矩形、输出格式、可用的图形或计算路径 | 放大、锐化和中间资源。FSR 1 可参考[上游同步记录](sync-celeritas-7190f87d.md)。 |
| [FSR 2](https://github.com/GPUOpen-Effects/FidelityFX-FSR2)、[FSR 3.1](https://github.com/GPUOpen-LibrariesAndSDKs/FidelityFX-SDK) 超分 | 深度、运动矢量、抖动、帧时间、重置与颜色语义，按算法启用遮罩及曝光 | 选择 SDK 后端或独立移植计算程序，验证精度和同步。 |
| [DLSS SR、DLAA](https://github.com/NVIDIA/DLSS/blob/main/include/nvsdk_ngx_helpers_vk.h)、[XeSS](https://github.com/intel/xess) | 时序输入、兼容设备和 SDK 支持的图形 API，原生尺寸重建可用 | 初始化厂商 SDK，检查版本和驱动，处理输入格式、原生库许可与分发。 |
| 帧生成 | 独立呈现接口、无 UI 的连续世界帧、UI 图层、光流、呈现队列、延迟与帧节奏控制 | 对接算法和交换链。生成帧禁止推进游戏模拟、世界历史或抖动序列。 |

OpenGL 和 LWJGL 2 路径按当前上下文检查扩展。Vulkan 版 NGX 要求 Vulkan 资源。OpenGL 与 Vulkan 共享的原型必须验证同一物理设备、外部内存和信号量的句柄类型、纹理格式与 tiling、布局转换、双向等待和销毁顺序。可评估 `GL_EXT_memory_object`、`GL_EXT_semaphore` 及 Vulkan 对应外部资源扩展。普通 GL 名称无法直接传给 NGX。

SDL GPU 当前 [`Device`](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/device/Device.java) 和 [`ResourceManager`](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/resource/ResourceManager.java) 返回 SDL 句柄。底层驱动选择 Vulkan 后仍需验证原生设备、队列、图像与命令缓冲访问，以及资源重建时机。SDL 同设备实现应先验证深度缩放与同步，再开放对应能力。MoltenVK 是独立分发的 macOS 组件，按实际设备和扩展另行验证。后端互操作原型通过前，仅公布已实测的访问方式。
