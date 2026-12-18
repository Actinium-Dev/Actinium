# Actinium 世界渲染扩展开发计划

首版目标是让 Anime4K-SR 在 OpenGL 下通过[世界渲染扩展 API](world-rendering-extension-api.md) 完成空间和时序超分。开发顺序是先解决颜色与深度错位，再接入时序重建，最后验证光影和模组兼容性。

## 一、空间超分

**先让 addon 拿到一张完整的低分辨率世界画面。** 以 `1920 × 1057` 的窗口为例，如果 addon 请求 `960 × 528`，Actinium 就按这个尺寸创建世界颜色与深度纹理。addon 可以直接读取整张画面，省去从主纹理左下角截取区域的步骤。

| 实现任务 | 主要改动 | 完成标准 |
| --- | --- | --- |
| 提供方注册与帧调度 | 注册、能力检查、尺寸请求、切换和注销 | 每个外层世界帧只查询一次。关闭、原生尺寸处理和降分辨率处理可独立选择 |
| 独立世界目标 | 创建、清屏、调整和释放 framebuffer，恢复原生深度与 GL 状态 | 颜色和深度对齐，主模板内容保留，窗口调整和停用后资源正常释放 |
| Iris 接入 | 统一 `RenderTargets`、viewport、uniform、image、SSBO、compute 和 `FinalPassRenderer` 的尺寸来源 | 光影包有无 `final` 都能输出完整画面，保留自定义缓冲尺寸和阴影分辨率 |
| 无光影接入 | 让地形、实体、TESR 和精细半透明分层使用同一世界目标 | 在 `RenderWorldLastEvent` 前完成重建，原版手部、轮廓和 HUD 保持原生尺寸 |

注册调度和世界目标可以并行开发。两项完成后，Iris 和无光影路径分别接入同一个输出回调。由 Anime4K-SR 作者关闭旧回调，验证每帧只执行一次放大。

## 二、时序超分

**把相机和投影相关的工作移到 Actinium，保留 Anime4K-SR 自己的时序算法。** 这部分可以在帧调度完成后开始编写数据与历史管理逻辑，待空间画面对齐后再启用投影抖动。

1. **相机与历史。** 记录当前帧和上一成功帧的投影、模型视图、双精度相机位置和渲染原点。尺寸变化、光影重载、视角切换、瞬移和绘制中断时通知 addon 重置历史。
2. **投影抖动。** addon 提供以输入像素为单位的偏移，Actinium 在世界、天空、云层和手部重建投影时分别应用一次。阴影和视锥裁剪使用稳定投影。激活前检查光影包自身的 TAA 设置。
3. **手部追踪。** 记录主手、副手和裸臂的实际变换、深度压缩参数及可见性。覆盖双持、挥手、切换物品和 Forge 取消手部绘制。

联调时由作者停用 `JitterMixin` 和 `HandTemporalMixin` 中已由 Actinium 提供的逻辑，继续使用自己的 Halton 序列、光流和历史纹理。对照相同镜头轨迹，检查静止细节、快速转身、挥手和切换视角时的闪烁与拖影。

## 三、新增和修改的文件

公开接口按[架构提案中的类型清单](world-rendering-extension-api.md#四新增的公开接口)放在 `src/main/java/com/dhj/actinium/api/render/` 下。以下列出 Actinium 内部的实现文件。根项目路径相对于 `src/main/java/com/dhj/actinium/`，Iris 路径相对于 `shader/src/main/java/net/coderbot/iris/`。

### 新增实现

| 模块 | 文件 | 职责 |
| --- | --- | --- |
| 根项目 | `render/world/WorldRenderFrames.java` | 管理当前会话，进入和退出外层世界绘制，在 Forge 事件前调用一次 `upscale` |
| 根项目 | `render/world/WorldFramebuffer.java` | 管理世界附件，按最近邻回写主目标深度，保留模板；回调结束时恢复 FBO、视口、程序、纹理单元、混合与深度状态 |
| 根项目 | `render/world/WorldFrameHistory.java` | 维护候选帧和已提交帧，保存相机、手部及抖动数据，触发历史重置 |
| 根项目 | `render/world/WorldViewImpl.java` | 向 Iris 提供本次视图的 framebuffer、附件代次和投影信息 |
| Iris | `rendertarget/WorldView.java`、`rendertarget/WorldViewBridge.java` | 定义查询接口和注册入口，未启用超分时使用原生目标 |

### 修改现有文件

| 模块 | 文件 | 改动 |
| --- | --- | --- |
| 根项目 | `Actinium.java` | 在 `onConstruct` 注册 `WorldViewImpl`，同步在 [docs/bridges.md](bridges.md) 登记 |
| 根项目 | `mixin/vintage/core/MixinMinecraft.java` | 在 `shutdownMinecraftApplet` 销毁 GL 上下文前关闭会话并释放世界目标 |
| 根项目 | `mixin/features/iris/EntityRendererIrisMixin.java`、`FramebufferIrisMixin.java` | 首次清屏前选定世界目标，处理重新绑定和投影抖动。将 `actinium$finalizeIrisWorld` 的两条外层路径汇合，在 `dispatchRenderLast` 前完成重建并恢复原生目标 |
| 根项目 | `mixin/features/iris/ActiveRenderInfoIrisMixin.java`、`ItemRendererIrisMixin.java` | 从实际绘制位置采集相机、物品和裸臂矩阵 |
| 根项目 | `mixin/features/iris/RenderGlobalIrisMixin.java`、`render/iris/EntityOutlinePass.java` | 轮廓使用独立视口，采集结束后恢复世界目标 |
| 根项目 | `render/translucency/TranslucencyLayers.java`、[TranslucentPeel.java](../src/main/java/com/gtnewhorizons/angelica/rendering/tesr/TranslucentPeel.java) | 无光影时按世界尺寸采集、合成颜色和深度 |
| 根项目 | `render/fps/GuiWorldFrames.java` | 切换算法时清除旧背景，复用背景时跳过重建 |
| Iris | `pipeline/DeferredWorldRenderingPipeline.java`、`rendertarget/RenderTargets.java` | 统一创建与调整尺寸的逻辑；切换 framebuffer 时比较目标身份和附件代次，保留两张深度快照和 DH 独立附件 |
| Iris | `gl/framebuffer/MinecraftFramebufferHelper.java`、`uniforms/ViewportUniforms.java` | 区分世界目标和原生目标，统一视口与光影尺寸参数 |
| Iris | `postprocess/CompositeRenderer.java`、`FinalPassRenderer.java`、`CenterDepthSampler.java` | 按世界尺寸调度计算，采样中心深度后恢复世界目标，将 `final` 或复制结果写到世界颜色纹理 |
| Iris | `pipeline/HandRenderer.java`、`ShadowRenderer.java` | 手部应用与世界一致的抖动，阴影裁剪使用稳定投影，退出阴影时恢复世界视口 |
| Iris | `shadows/ShadowCompositeRenderer.java`、`compat/dh/DHCompatInternal.java` | 区分屏幕相对尺寸、阴影分辨率和 DH 自有深度尺寸 |

## 四、首版验收

| 场景 | 验收重点 |
| --- | --- |
| 奇数窗口、切换倍率、原生尺寸重建 | 分别测试 `960 × 528` 和 `960 × 529`。对比各阶段共有的不透明几何，另用手部和玻璃验证 `depthtex1`、`depthtex2` 的快照时机 |
| MakeUp、BSL、Complementary、Bliss、DH | 水面、天空、阴影边缘和远近地形对齐，光影重载及维度切换后无旧画面残留 |
| GregTech Bloom、Scannable、Draconic Evolution、GTNHLib 后处理 | 发光层、扫描波、深度遮挡和模板效果正常 |
| FPS Reducer、StellarCore、Gnetum、嵌套视图 | HUD 清晰，复用背景和嵌套绘制期间不推进时序历史 |
| 回调异常、切换提供方、退出游戏 | 记录失败原因，恢复可用的原生目标，释放会话和 GPU 资源。设备丢失后禁止继续使用旧句柄 |
| 无 addon、关闭超分 | 对照原生基线检查显存、复制次数和帧耗时，确认没有额外的世界目标和全屏复制 |

新增 `WorldRenderFramesTest.java` 和 `WorldFrameHistoryTest.java`，验证会话切换、回调次数和历史提交。新增 `WorldViewBridgeTest.java`，验证未注册时使用原生目标，注册后查询当前视图。

扩展 [RenderTargetsTranslucentDepthGLTest.java](../src/glIntegrationTest/java/net/coderbot/iris/rendertarget/RenderTargetsTranslucentDepthGLTest.java) 与 [TranslucencyCompositeGLTest.java](../src/glIntegrationTest/java/com/dhj/actinium/render/translucency/TranslucencyCompositeGLTest.java)，验证附件切换、深度回写和 GL 状态恢复。

每个实现 PR 执行 `./gradlew check --no-daemon`，涉及 GL 的改动另跑 `./gradlew glIntegrationTest --no-daemon`。发布前执行 `./gradlew build --no-daemon`，由用户和 addon 作者实测分发 Jar，将版本、设备、预设和结果写入[兼容矩阵](compatibility-matrix.md)。

运动矢量、厂商 SDK、跨后端资源共享和帧生成留待首版验收后再评估。
