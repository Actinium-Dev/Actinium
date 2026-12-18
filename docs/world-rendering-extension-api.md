# Actinium 世界渲染扩展与超分架构提案

**Actinium 提供渲染数据和执行时机，独立 addon 实现超分算法。** 首版以 Anime4K-SR 为目标，同时支持空间超分和时序超分。后续接入 FSR、DLSS 或 XeSS 时，Actinium 按需补充通用渲染能力，厂商 SDK、原生库和算法设置由各自的 addon 维护。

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
| 资源管理 | 管理世界附件，恢复主场景深度和渲染状态 | 管理算法程序、中间纹理、历史纹理和 SDK |

## 三、接口如何组织

建议把公开 API 分成三部分，让算法根据自身需求选择输入。

- `api.render.world`：提供世界帧、相机、手部、渲染阶段和纹理信息。
- `api.render.upscaling`：注册算法、声明所需能力、决定渲染尺寸并执行重建。
- `api.render.interop`：提供当前后端的资源访问方式。OpenGL 下可以取得纹理和 FBO 编号，其他后端使用各自的资源类型。

空间超分只需要决定尺寸和处理最终画面。时序算法在此基础上增加投影抖动与历史失效回调。主要接口可以写成：

```java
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

`plan` 可以选择跳过处理，也可以指定输入尺寸。即使输入和输出一样大，算法仍可运行，为 DLAA 等原生分辨率抗锯齿保留接入方式。

`WorldRenderFrame` 提供输入颜色、输出目标、实际渲染尺寸和纹理存储尺寸。算法还可以按需申请场景深度、手部绘制前深度、半透明阶段前深度、相机与手部矩阵。资源描述包含格式和颜色空间，供算法判断能否直接写入目标。原生句柄只在回调期间有效。

同一帧只允许一个算法写入最终颜色。激活前，Actinium 根据硬件、后端和光影管线检查必需能力，缺少时向用户说明原因。可选资源按需分配，关闭超分时沿用原生渲染路径。

## 四、一帧如何绘制

```text
 addon 指定渲染尺寸和抖动偏移
              ↓
 Actinium 绑定世界 framebuffer，建立相机投影
              ↓
 世界绘制 → 光影合成 → final
              ↓
 addon 读取场景颜色和深度，写入原生尺寸的颜色目标
              ↓
 Actinium 恢复主场景深度、原生视口和渲染状态
              ↓
 RenderWorldLastEvent → 原版手部阶段 → 原版后处理 → HUD / GUI
```

超分回调安排在 `RenderWorldLastEvent` 之前。此时世界深度仍然有效，恢复到主 framebuffer 后，扫描波等依赖深度的效果可以继续判断遮挡。无光影时，在半透明分层合成和资源包覆盖绘制完成后调用同一接口。

**手持物品跟随现有渲染顺序。** 开启光影时，不透明手部在半透明地形前绘制，半透明手部在最终合成前绘制，两者都随世界超分。关闭光影时，原版手部在世界事件之后绘制，保持原生分辨率。

时序历史只随成功重建的世界帧推进。阴影、嵌套视图和 GUI 背景复用不会额外消耗抖动相位。切换世界、相机、分辨率或光影包时，Actinium 通知算法重置历史。启用算法抖动前还要处理光影包自身的 TAA，避免两套偏移叠加。

## 五、如何扩展到 FSR、DLSS 和 XeSS

| 目标 | 需要的能力 | 开发安排 |
| --- | --- | --- |
| Anime4K 空间超分、FSR 1、NIS | 颜色、渲染尺寸、输出目标 | 首版提供通用接口，可用独立 FSR 1 addon 验证 |
| Anime4K 时序超分 | 原始深度、相机与手部矩阵、投影抖动、历史重置 | 首版与 Anime4K-SR 联调 |
| FSR 2、FSR 3.1 超分 | 运动矢量、时序输入、适配的计算后端，按需提供响应遮罩和曝光 | 扩展场景数据与计算能力 |
| DLSS SR、DLAA、XeSS | 完整时序输入、兼容硬件及 SDK 支持的图形后端 | 验证原生 GPU 资源互操作 |
| 帧生成 | 独立 UI 图层、连续世界帧、呈现调度和延迟控制 | 单独设计呈现接口 |

后续最值得由 Actinium 投入的是两项能力。

**运动矢量。** 相机矩阵和深度可以重建静态地形的屏幕运动。移动实体、骨骼、机器动画、粒子和手部还需要前后帧的模型变换。Actinium 已经参与这些对象的绘制和批处理，可以在渲染时记录变换，供超分、TAA、运动模糊和时序降噪共用。

**GPU 资源互操作。** Vulkan 版 DLSS 需要原生设备、图像和命令缓冲。OpenGL 路径可以研究与 Vulkan 共享显存及信号量；SDL GPU 路径需要验证底层设备和图像访问。两条路径都要测量同步成本，再决定支持哪些硬件组合。

具体实现顺序、联调场景和发布条件见[世界渲染扩展开发计划](world-rendering-extension-plan.md)。
