# Actinium 世界渲染扩展开发计划

本文安排 Actinium 侧的实现、测试和 addon 联调。接口与资源语义见[架构提案](world-rendering-extension-api.md)。计划基于 `0fdda569b`，下列实现和验证均待执行。每项完成后在对应 PR 记录提交、测试报告和实测环境。

首版交付目标：在 OpenGL 单视图下，Anime4K-SR 可以通过公开接口运行空间和时序重建。开启光影时手持物品参与重建；无光影时保留原版手部顺序。两条路径均须在 `RenderWorldLastEvent` 前恢复原生颜色与深度。无提供方时保持现有绘制和资源分配行为。

## 依赖与分工

```mermaid
flowchart TD
    base[基线与测试场景] --> api[提供方与帧调度]
    base --> gl[OpenGL 目标与回写]
    api --> vanilla[无光影世界绘制]
    gl --> vanilla
    api --> iris[Iris 世界绘制]
    gl --> iris
    vanilla --> spatial[空间模式联调]
    iris --> spatial
    api --> history[时序数据与历史]
    history --> jitter[投影与手部接入]
    spatial --> jitter
    jitter --> temporal[时序模式联调]
    temporal --> release[发布验收]
```

- 根项目负责帧调度、公开接口和 Forge 事件顺序。GLSM 方向负责目标及状态验证。两项可以并行，先固定测试使用的尺寸、目标身份和资源访问规则。
- 无光影和 Iris 接入均依赖帧调度及目标回写。两条路径可并行开发，公共进入和退出调用点由根项目统一维护。Iris 侧只实现目标查询和光影资源切换，避免双方同时修改 `EntityRendererIrisMixin`。
- 时序数据建模与单元测试只依赖帧调度，可与两条绘制路径并行。实际注入抖动依赖两条路径通过空间验收，便于区分尺寸错误和重投影错误。
- addon 作者可以同时准备已有版本的对照画面、迁移分支与测试预设。旧版兼容判断依赖作者提供修改版源码；主线接口设计与独立测试可以先行。

## 建议的实现 PR

每个 PR 必须交付可单独验证的行为。只有对应路径具备完整输入、输出和失败处理后，才能在协商结果中公开该能力。实验类型放在实现包内，待接入验证后再确定公开签名。

### 基线与测试场景

1. 固定原生窗口、奇数窗口、相机轨迹和世界存档。准备前景方块、背景天空、水、染色玻璃、移动实体、发光 TESR、粒子、手持物品和扫描波。保存无光影、带 `final`、缺少 `final` 三种原生对照画面。
2. 向 Anime4K-SR 作者索取 `temporal-hand-detail` 对应提交、修改版 Actinium 的分支或补丁、空间与时序配置。确认 `IRenderResolutionApi`、回调参数顺序、颜色和深度实际存储尺寸、异常处理以及已有发布用户。正式 API 采用直接调用，旧签名是否保留须以实际发布记录为依据。
3. 在 `src/glIntegrationTest` 复用现有图形测试环境，用带前后景深度差和不对称角标的场景检测裁切、上下翻转和颜色深度错位。测试读取实际像素及附件，不检查源码字符串。

验收：同一场景能复现和识别半尺寸视口配全尺寸深度的错位；使用同尺寸附件时四角、中心及遮挡边缘对应正确。对照组与预期结果写入 PR。

### 提供方与帧调度

- 在根项目 `api/render/world`、`api/render/upscaling` 和 `render/` 实现注册、显式激活、能力报告、帧计划和会话关闭。按渲染线程和最外层视图确定本帧唯一提供方。处理回调内注销、冲突、切换失败和失效原因合并。
- 接入 [`RenderWorldRecursionGuard`](../src/main/java/com/dhj/actinium/render/RenderWorldRecursionGuard.java) 和 [`GuiWorldFrames`](../src/main/java/com/dhj/actinium/render/fps/GuiWorldFrames.java)。区分跳过绘制、主动旁路、等尺寸处理和降分辨率处理。选项变化时使 GUI 背景缓存失效。
- 在 `shader/` 声明目标查询接口。根项目按[桥接规范](bridges.md)注册，验证未注册、默认目标、视图切换、嵌套退出和异常退出行为。更新桥接登记。

验收：JUnit 用记录调用顺序的测试提供方覆盖重复 ID、必需能力缺失、无效尺寸、原生尺寸重建、缓存复用、阴影、嵌套、红蓝立体、回调异常和停用。检查每个会话只关闭一次，失败帧不提交历史，未启用时无额外目标请求。

### OpenGL 目标与回写

- 在根项目实现世界目标的分配、清屏、替换、停用和释放。复用 [`FramebufferIrisMixin`](../src/main/java/com/dhj/actinium/mixin/features/iris/FramebufferIrisMixin.java) 创建的可采样深度，校验附件格式、采样数、FBO 完整性和存储代次。首次激活前验证深度缩放及异常时的颜色恢复路径。
- 在 `api/render/interop` 提供只在回调期有效的 OpenGL 视图。通过 GLSM 保存和恢复状态，验证普通 FBO 绘制、compute 暂存后复制、深度 blit 和模板保留。复用 [`WorldFrameCache`](../src/main/java/com/dhj/actinium/render/fps/WorldFrameCache.java) 中读写 FBO 与裁剪状态的处理方式。
- 模拟回调写到一半抛异常、输入失效、尺寸调整和同版本不同目标切换。验证资源释放、错误日志、主目标恢复和禁用故障提供方的行为。在线框模式执行全屏输出，确认画面完整且事件前恢复多边形模式。

验收：在普通深度及 `DEPTH24_STENCIL8` 两种格式下比较真实深度像素，检查主模板预置图案保持不变。输入颜色与输出存储独立。成功、异常和停用后对比驱动状态及 GLSM 缓存，持续切换尺寸时存活纹理与 FBO 数量回到对应基线。

### 无光影世界绘制

- 在 [`EntityRendererIrisMixin`](../src/main/java/com/dhj/actinium/mixin/features/iris/EntityRendererIrisMixin.java) 的外层绘制范围内连接帧调度，清屏前设置世界目标。把公共输出调用安排在 `dispatchRenderLast` 前。业务逻辑放在 `render/`，统一处理提前返回与异常退出。
- 校正原版世界视口及目标重新绑定，保留实体轮廓自己的 FBO。切换 `TranslucencyLayers`、`TranslucentPeel` 和资源包覆盖绘制使用的目标。在 `composite()` 和 `drawPackOverlay()` 完成后交付场景。

验收：通过测试提供方实际放大画面，分别验证普通与精细半透明模式。事件监听器看到原生尺寸与有效深度；原版手部、轮廓、`ShaderGroup`、HUD 和 GUI 各绘制一次，关闭提供方后恢复原路径。

### Iris 世界绘制

- 更新 [`DeferredWorldRenderingPipeline`](../shader/src/main/java/net/coderbot/iris/pipeline/DeferredWorldRenderingPipeline.java)、[`RenderTargets`](../shader/src/main/java/net/coderbot/iris/rendertarget/RenderTargets.java) 和 `MinecraftFramebufferHelper`，确保构造、重载、逐帧调整和中途恢复绑定使用当前视图。检查切换目标后保留 DH 及两张快照的附件归属。
- 按架构提案的源码清单更新视口、uniform、image、SSBO、compute、阴影返回及中心深度。验证全屏自定义尺寸、缓冲翻转、首次全清和 `final` 缺失时的颜色传递。
- 在清屏前识别延迟重载与管线切换，验证重载帧走原生路径，下一帧重新协商。在 `finalizeLevelRendering()` 结束后交付场景，沿用公共输出调用。两条绘制路径就绪后联调 Anime4K-SR 空间模式，由作者关闭旧回调和旧降分辨率注入。

验收：选择各阶段共有、无遮挡的不透明几何，在相同 UV 比较颜色和三张深度的轮廓。另用手持物品和半透明几何检查快照时机：`depthtex2` 保留手部前深度，`depthtex1` 保留半透明阶段前深度，`depthtex0` 反映后续实际的深度写入。分别覆盖 `960 × 528`、`960 × 529` 输入到 `1920 × 1057` 输出。原生尺寸处理仍收到回调；退出重建、切换光影、窗口和维度后首帧无旧附件残留。

### 时序数据与历史

- 对照 [`MatrixUniforms`](../shader/src/main/java/net/coderbot/iris/uniforms/MatrixUniforms.java)、`CameraUniforms` 和 `CapturedRenderingState`，记录相机及渲染原点、投影、视图、深度范围和插值时间。单独维护上一成功重建帧，避开阴影矩阵及 uniform 更新顺序的影响。
- 实现候选帧号、成功提交、失败丢弃和历史重置通知。为 `TemporalSession` 规定抖动单位、有效范围和非有限值处理。记录实际施加值，按输入像素转换，保留无抖动投影。

验收：JUnit 使用静止世界点、相机平移与旋转、大坐标原点切换，比较直接投影和历史重投影的位置。交错插入缓存帧、嵌套视图、阴影、失败和重载，检查上一成功帧、失效原因及相位序列。

### 投影与手部接入

- 在世界投影首次建立和天空、云层、手部重建投影的位置统一应用偏移。校验 `ActiveRenderInfo`、Celeritas、Iris、实体和 TESR 实际矩阵，恢复阴影、轮廓、事件及 GUI 应使用的投影。固定相机并遍历全部抖动相位，确认主视图和 DH 的视锥边缘投影物持续参与阴影绘制。
- 在 [`HandRenderer`](../shader/src/main/java/net/coderbot/iris/pipeline/HandRenderer.java) 与物品实际绘制位置采集手部变换。覆盖双持、空手、快速切换、相机摆动、第三人称及 Forge 取消手部绘制。光影包 TAA 冲突时必须在启用前给出原因。
- 作者将 `JitterMixin` 和 `HandTemporalMixin` 的偏移改为一次请求，使用宿主矩阵、原始深度与失效通知。保留算法历史、光流和高倍率细节校正。验证同帧只有一次空间链、一次时序累积和一次输出。

验收：对照作者现有时序版本录制固定轨迹，在静止细节、快速转身、挥手和切换视角时检查重复抖动、拖影、边缘闪烁和错误历史。缺少有效手部数据时检查算法显式拒绝相关历史。由作者确认两种模式均可通过公开 API 工作。

## 发布验收

每次实现 PR 在 Java 25、`GRADLE_USER_HOME=D:/gradle` 下执行 `./gradlew check --no-daemon`，包括依赖方向、Mixin 配置和 remap Jar 检查。下列真实 GL 测试需要显示驱动，须单独执行；按 PR 增加新测试类并运行受影响的现有用例。

```bash
./gradlew glIntegrationTest --no-daemon \
  --tests '*RenderTargetsTranslucentDepthGLTest' \
  --tests '*TranslucencyCompositeGLTest' \
  --tests '*IrisTranslucencyScopeGLTest'
```

发布前执行 `./gradlew build --no-daemon`。用编译过的 addon 对实际分发 Jar 验证类加载、二进制签名和注册。首次发布保存测试用的 addon 编译产物及源码版本，后续兼容版本直接运行旧产物。开发环境与生产包均交用户实测，记录 GPU、驱动、OpenGL 版本、模组组合、光影包版本和预设、窗口与输入尺寸、渲染距离及 DH 设置。

| 场景 | 必须检查的结果 |
| --- | --- |
| 原生、无提供方、等尺寸重建、空间、时序 | 原生路径无额外目标和复制；等尺寸与缩放路径各执行一次输出；比较 CPU、GPU、显存、帧间隔和分配量。 |
| MakeUp、BSL、Complementary、Bliss、无 `final` 测试包 | 对照水面、玻璃、天空、阴影、云、手部及奇数尺寸边缘。光影包自身 TAA 分别开启和关闭，记录冲突处理。 |
| DH 开关、LOD 边界、世界和维度切换 | 近远景对齐，LOD 深度归属正确。无法协调时激活前报告具体缺失能力。 |
| GregTech Bloom、[Scannable](compat/scannable.md)、[Draconic Evolution](compat/draconic-evolution.md)、GTNHLib 后处理 | 首次半透明快照保留，扫描波和覆盖效果深度正确，发光层、模板、混合与事件次数正常。 |
| FPS Reducer、[StellarCore](compat/stellarcore.md)、[Gnetum](compat/gnetum.md)、嵌套视图 | HUD 清晰，背景缓存复用期间不推进历史，退出缓存后首帧重置；嵌套返回恢复外层状态。 |
| 切换窗口、最小化恢复、光影重载、回调异常、关闭客户端 | 无未清理资源或失效编号复用，原生视口和深度可用，失败提供方有可定位的日志。 |

开启 DEBUG 时通过游戏内选项采集资源代次、绘制阶段和 GPU 时间。性能比较使用同一存档、镜头轨迹、预热条件和采样时长，分开统计世界帧及显示帧。验收后更新 [兼容矩阵](compatibility-matrix.md)、架构说明和公开接入文档。回归时先停用提供方并重建原生绑定，再按对应 PR 排查；禁止将未验证组合标为支持。

## 后续独立工作

| 工作 | 前置条件 | 开放能力前的证明 |
| --- | --- | --- |
| FSR 1 参考 addon | 空间模式通过 | 独立 addon 仅凭公开接口完成 EASU 和 RCAS，验证颜色编码、锐化及原生回写。 |
| 运动矢量 | 时序数据通过 | 先验证静态几何，再验证实体、骨骼、TESR、手部、粒子和动画。可视化速度方向，检查实例复用及遮挡切换，分别公布覆盖范围。 |
| 响应遮罩、透明合成遮罩、曝光与 HDR | 资源阶段和颜色语义明确 | 对照有无各输入时的水面、火焰、附魔和发光效果，记录精度及额外 pass 成本。 |
| FSR 2 / 3.1 时序超分 | 速度、抖动与所选后端可用 | addon 在声明支持的硬件上验证重建、历史重置和同步成本。 |
| Vulkan 互操作、DLSS SR / DLAA、XeSS | 可与运动矢量并行做互操作原型；算法联调依赖完整时序输入 | 先验证共享图像往返、双向同步、设备匹配和销毁，再按 SDK 验证原生与降分辨率重建。SDL GPU 与 OpenGL 分开验收。 |
| 帧生成 | 另行评审交换链与 UI 分离设计 | 验证显示节奏、输入延迟、独立 HUD 和暂停行为；生成帧不得修改世界帧历史。 |
