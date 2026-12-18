# Actinium 世界渲染扩展与超分架构提案

**Actinium 负责绘制世界，addon 负责重建画面。** 首版面向 OpenGL 下的 Anime4K-SR，目标是让空间超分和时序超分共用一套接口，兼容开启和关闭光影的两条渲染路径。

## 一、为什么需要世界渲染接口

以 `1920 × 1057` 的窗口和 `960 × 528` 的世界画面为例。当前 Iris 从 Minecraft 主 framebuffer 取得 `depthtex0`。如果只缩小视口和颜色目标，世界深度就只写入原生深度纹理的左下角。光影包用相同的 UV 采样颜色和深度时，读到的是两个不同位置。

Actinium 应当管理一套独立的世界 framebuffer，让场景颜色、深度、视口和光影使用的基础渲染尺寸保持一致。超分完成后再切回原生分辨率，供 Forge、HUD 和 GUI 继续绘制。

时序超分还需要在世界开始绘制前调整投影，在世界绘制完成后读取本帧实际使用的矩阵。Actinium 提供这两个时机后，Anime4K-SR 就可以用公开接口替代自行修改投影和捕获手部矩阵的 Mixin。

## 二、Actinium 和 addon 各自负责什么

| 功能 | Actinium | 超分 addon |
| --- | --- | --- |
| 渲染分辨率 | 按实际像素尺寸配置世界目标、视口和光影资源 | 根据质量预设或帧耗时决定输入尺寸 |
| 颜色与深度 | 提供同尺寸的场景颜色、原始深度和原生输出目标 | 读取输入，重建并写入完整输出颜色 |
| 投影抖动 | 把偏移统一应用到世界、云层和手部投影 | 生成采样序列，决定偏移和强度 |
| 时序重建 | 提供前后帧矩阵、相机位置和历史失效通知 | 执行重投影、光流估计和历史混合 |
| 资源管理 | 管理世界附件，恢复主场景深度和渲染状态 | 管理算法程序、中间纹理和历史纹理 |

## 三、首版最终架构

```mermaid
flowchart TD
    addon[Anime4K-SR] -->|注册提供方| api[WorldRenderingApi]
    api -->|激活或停用| frame[WorldRenderFrames]
    hooks[Minecraft / Forge 渲染入口] -->|开始和结束世界绘制| frame
    frame -->|分配与切换| target[WorldFramebuffer]
    frame -->|记录矩阵与抖动| history[WorldFrameHistory]
    iris[Iris 光影管线] -->|查询当前目标与投影| bridge[WorldViewBridge]
    bridge --> view[WorldViewImpl]
    view -->|读取当前视图| frame
    iris -->|final 输出| target
    vanilla[无光影世界绘制] -->|半透明合成后输出| target
    target -->|场景颜色与深度| input[WorldRenderFrame]
    history -->|相机与手部数据| input
    frame -->|调用 plan 和 upscale| session[Anime4K-SR 会话]
    input -->|提供本帧数据| session
    session -->|原生尺寸颜色| main[Minecraft 主 framebuffer]
    target -->|恢复场景深度| main
    main --> overlay[RenderWorldLastEvent、原版手部阶段、后处理与界面]
```

`WorldRenderFrames` 在根项目中协调一次外层世界绘制。Iris 通过 `shader/` 自己定义的 `WorldViewBridge` 查询当前视图，根项目在 `Actinium.onConstruct` 注册实现。无光影路径直接使用同一世界目标。两条路径都由根项目调用 addon，避免 Iris 依赖具体算法或根项目实现类。

## 四、新增的公开接口

公开类型放在 `com.dhj.actinium.api.render` 下。下表列出拟新增的 Java 文件，每个类型对应一个同名文件。

| 子包 | 类型 | 用途 |
| --- | --- | --- |
| `upscaling` | `WorldRenderingApi`、`Registration` | `register(id, provider)` 返回注册句柄，`activate(id)` 选择算法，`deactivate()` 停用，关闭句柄注销 |
| `upscaling` | `WorldRenderProvider`、`RenderCapability` | addon 声明必需输入，Actinium 检查通过后创建会话 |
| `upscaling` | `UpscalingSession`、`TemporalSession` | 空间算法实现前者；时序算法实现后者，额外提供抖动偏移并处理历史失效 |
| `upscaling` | `FramePlan`、`ProjectionJitter`、`HistoryResetReason`、`CloseReason` | 描述本帧是否处理、输入像素偏移、历史失效和会话结束原因 |
| `world` | `WorldRenderContext`、`RenderSize`、`FrameTiming` | 绘制前提供输出尺寸、候选帧号、帧间隔和 `partialTicks` |
| `world` | `WorldRenderFrame`、`WorldRenderTarget` | 绘制后提供输入与输出目标、有效区域、纹理存储尺寸和格式 |
| `world` | `CameraMatrices`、`HandMatrices` | 提供当前帧与上一成功帧的投影、视图、相机原点和手部变换 |
| `interop` | `OpenGlFrame` | 提供输入颜色、深度、输出颜色纹理及输出 FBO 的 OpenGL 编号 |

addon 实现提供方和对应的会话。Actinium 在渲染线程调用以下接口：

```java
public interface WorldRenderProvider {
    Set<RenderCapability> requirements();
    UpscalingSession open();
}

public interface UpscalingSession {
    FramePlan plan(WorldRenderContext context);
    void upscale(WorldRenderFrame frame);
    void close(CloseReason reason);
}

public interface TemporalSession extends UpscalingSession {
    ProjectionJitter jitter(FrameTiming timing, RenderSize input);
    void invalidateHistory(Set<HistoryResetReason> reasons);
}
```

`plan` 返回 `FramePlan.bypass()` 时直接绘制到主目标，返回 `FramePlan.process(input)` 时使用独立世界目标。后者允许输入和输出尺寸相同，便于在原生分辨率下处理画面。

| `WorldRenderFrame` 访问器 | 返回数据 |
| --- | --- |
| `source()`、`output()` | 输入和输出的有效区域、纹理存储宽高与格式 |
| `openGl()` | `sourceColorTexture()`、`sourceDepthTexture()`、`outputColorTexture()`、`outputFramebuffer()`。借用的 GL 编号仅在 `upscale` 内有效，addon 只写输出颜色 |
| `camera()`、`hands()` | 当前帧与上一成功帧的稳定投影、实际投影、模型视图、双精度相机原点、近远裁剪面和手部变换 |
| `appliedJitter()` | 实际施加的偏移，以输入像素为单位，向右、向上为正 |

空间模式只需颜色。时序模式申请与输入颜色同尺寸的原始 OpenGL 窗口深度，保留手部压缩深度。矩阵按 OpenGL 列主序提供，addon 使用稳定投影计算重投影，使用实际偏移采样本帧。

同一帧只允许一个算法写入最终颜色。激活前，Actinium 根据硬件、后端和光影管线检查必需能力，缺少时向用户说明原因。可选资源按需分配，关闭超分时沿用原生渲染路径。

## 五、一帧如何绘制

```text
 plan 指定输入尺寸 → 时序模式按需重置历史，再调用 jitter
              ↓
 Actinium 绑定世界 framebuffer，建立相机投影
              ↓
 世界绘制 → Iris 最终合成或无光影半透明合成
              ↓
 upscale 读取场景颜色及所需深度，写入原生尺寸的颜色目标
              ↓
 Actinium 恢复主场景深度、原生视口和渲染状态
              ↓
 RenderWorldLastEvent → 原版手部阶段 → 原版后处理 → HUD / GUI
```

超分回调安排在 `RenderWorldLastEvent` 之前。此时世界深度仍然有效，恢复到主 framebuffer 后，扫描波等依赖深度的效果可以继续判断遮挡。无光影时，在半透明分层合成和资源包覆盖绘制完成后调用同一接口。

**手持物品跟随现有渲染顺序。** 开启光影时，不透明手部在半透明地形前绘制，半透明手部在最终合成前绘制，两者都随世界超分。关闭光影时，原版手部在世界事件之后绘制，保持原生分辨率。

时序历史只随成功重建的世界帧推进。阴影、嵌套视图和 GUI 背景复用不会额外消耗抖动相位。切换世界、相机、分辨率或光影包，以及跳过或中断外层世界帧后，Actinium 在下次 `jitter` 前调用 `invalidateHistory`。首帧和重置后的第一帧只使用当前画面。光影包已启用投影抖动时，必须先关闭其中一方的抖动，避免偏移叠加。

首版新增实现、现有文件修改清单和验收场景见[世界渲染扩展开发计划](world-rendering-extension-plan.md)。
