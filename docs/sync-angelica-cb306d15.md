# Angelica 同步计划（第四批，至 `cb306d15`）

2026-12-19 以 Actinium `main` 的 `e888d0e59` 为最终开发基线。Angelica 自上次盘点以来新增 4 个提交。本批安排两项渲染修复、上次遗漏的 SDL GPU 资源访问接口，以及结构渲染涉及的四组 API。共 7 个独立 PR。[上游增量](https://github.com/GTNewHorizons/Angelica/compare/a4f01495...cb306d15) · [前三批计划](sync-angelica-a4f01495.md)

前三批仅剩自由相机进入不透明方块时的遮挡裁剪修复待合并，构建已通过。该修复控制从实心方块内开始的区段遮挡搜索，与本批的第三人称视野刷新相互独立。[Actinium #455](https://github.com/Actinium-Dev/Actinium/pull/455)

## 开发顺序与依赖

按表中顺序推进。每项从当时最新的 `main` 建分支，单独验证并发 PR。各项均可独立合并。第 4 至 7 项拆自同一上游提交，每项都用独立的调用示例验收，合并后再用同一个移动结构联测。

| 顺序 | 工作项 | 上游依据 | 进度 |
| --- | --- | --- | --- |
| 1 | 第三人称镜头距离及视场角变化时刷新可见区段 | [#2421](https://github.com/GTNewHorizons/Angelica/pull/2421) | [Actinium #489](https://github.com/Actinium-Dev/Actinium/pull/489)，CI 通过，待实机验证 |
| 2 | 修复 Apple M1 上 SDL GPU 云层和地形拉伸 | [`ac4ecf85`](https://github.com/GTNewHorizons/Angelica/commit/ac4ecf85) | [Actinium #490](https://github.com/Actinium-Dev/Actinium/pull/490)，CI 通过，待实机验证 |
| 3 | 公开 SDL GPU 后端的资源管理器 | [#2410](https://github.com/GTNewHorizons/Angelica/pull/2410) | [Actinium #491](https://github.com/Actinium-Dev/Actinium/pull/491)，CI 通过，待实机验证 |
| 4 | 在世界绘制阶段调用第三方渲染器 | [#2377 · WorldDrawStage](https://github.com/GTNewHorizons/Angelica/blob/b94baa23/src/main/java/com/gtnewhorizons/angelica/api/world/WorldDrawStage.java) | [Actinium #492](https://github.com/Actinium-Dev/Actinium/pull/492)，CI 通过，待实机验证 |
| 5 | 允许第三方几何体参与阴影绘制 | [#2377 · ShadowCasters](https://github.com/GTNewHorizons/Angelica/blob/b94baa23/src/main/java/com/gtnewhorizons/angelica/api/shadows/ShadowCasters.java) | [Actinium #493](https://github.com/Actinium-Dev/Actinium/pull/493)，CI 通过，待实机验证 |
| 6 | 统一粒子缩放并开放光影包粒子程序 | [#2377 · ParticleRendering](https://github.com/GTNewHorizons/Angelica/blob/b94baa23/src/main/java/com/gtnewhorizons/angelica/api/particles/ParticleRendering.java) | [Actinium #494](https://github.com/Actinium-Dev/Actinium/pull/494)，CI 通过，待实机验证 |
| 7 | 为区块外的结构提供地形材质、烘焙与光照接口 | [#2377 · TerrainRendering 与 TerrainLighter](https://github.com/GTNewHorizons/Angelica/tree/b94baa23/src/main/java/com/gtnewhorizons/angelica/api/terrain) | [Actinium #495](https://github.com/Actinium-Dev/Actinium/pull/495)，CI 通过，待实机验证 |

## 当前批次状态

七项功能均已从最新 `main` 独立开发、构建、推送并创建 PR。自动化构建与专项测试已通过，实机测试包位于 `D:/Downloads/Actinium-4-tests`，各项结果仍等待用户逐项确认。

## 渲染修复与 SDL GPU

### 1. 第三人称视野刷新

主视图的 CPU 和 GPU 方块面裁剪已使用逆 model-view 矩阵求得的实际相机位置。必须直接使用现有 viewport，重复叠加第三人称偏移会让裁剪位置偏离镜头。[相机坐标说明](compat/third-person-shadows.md)

[`ActiniumWorldRenderer.captureCameraState`](../src/main/java/com/dhj/actinium/render/terrain/ActiniumWorldRenderer.java#L438) 记录实体眼睛位置、旋转和雾距。玩家静止时，缩放或镜头碰墙仍会改变可见范围。主视图应在有效 FOV、视角模式或第三人称镜头距离变化时触发地形可见性更新。距离变化与上一次触发更新的值比较，过滤旋转引起的浮点误差，并保留连续小步缩放的累计变化。

**验收** 固定玩家位置和朝向，分别改变 FOV、逐步拉远镜头、在镜头后放置并移除障碍物。检查视野边缘新出现的区段能及时显示。切换 F5 前后视角、CPU 和 GPU 面裁剪，分别在关闭和开启光影时检查近处方块面。自动化测试覆盖小步缩放累积、固定距离旋转和切换世界后首次更新。

### 2. Apple M1 的顶点位置精度

[`ClipZRemap`](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/shader/ClipZRemap.java#L10) 当前分别将 Z 和 W 乘以 0.5 后相加。上游在 Apple M1 上发现该写法配合 `precise gl_Position` 会拉伸云层和地形。改为 `(gl_Position.z + gl_Position.w) * 0.5`，增加默认开启、重启生效的精确顶点位置选项，补齐中文、英文和俄文。

预热和运行时转换必须使用同一个启动配置。更新两类缓存键，使旧公式生成的着色器失效，并区分开关状态。[原有共面贴图修复](https://github.com/Actinium-Dev/Actinium/pull/408)

**验收** 离屏渲染云层单元，检查亮像素位于投影边界内且内部有足够覆盖。开关各运行两次，检查首次编译和缓存命中时的结果。Apple M1 上使用 SDL GPU 的 Metal 后端检查云层和远处地形，同时用共面矿石贴图检查默认设置下的闪烁。分别记录 Metal 实机和其他后端的验证结果。

### 3. SDL GPU 资源访问

在 [`SDLGPURenderBackend`](../sdl-gpu/src/main/java/com/gtnewhorizons/angelica/sdlgpu/SDLGPURenderBackend.java#L184) 增加 `getResourceManager()`，返回当前后端持有的实例。调用方借用该实例，资源管理器的创建与释放由后端负责。

**验收** 用外部调用示例获取资源管理器，通过 `getTextureMeta(glId)` 查询后端刚创建的纹理，核对尺寸和格式。通过后端删除纹理后再次查询，确认该 ID 的记录已清除。

## 第三方结构渲染 API

上游为移动结构和结构预览提供区块外绘制能力。Actinium 可以复用已有地形光照、方块实体绘制、阴影和粒子管线。对照 NovaEngineering-Core-Circulate233 与 VintageFix 后，四组公开接口均需在 Actinium 实现。第 4、5 项分别由世界和阴影管线分发回调，第 6、7 项由调用方按需使用。[Angelica #2377](https://github.com/GTNewHorizons/Angelica/pull/2377)

### 4. WorldDrawStage

提供绘制器注册、注销及 Forge pass 选择。在渲染线程中，每个已选择的 pass 绘制完方块实体后、光影包执行 composite 前调用绘制器。复用 [`BlockEntityPassOrder`](../src/main/java/com/dhj/actinium/render/terrain/BlockEntityPassOrder.java) 的顺序判断。即使没有半透明方块实体，只要有绘制器订阅 pass 1，也必须调度一次。

**验收** 分别注册只画 pass 0、只画 pass 1 和两个 pass 都画的绘制器。切换方块实体相对半透明地形的绘制顺序，在有、无方块实体的场景中核对每帧调用顺序和次数。回调中注销自己，检查下一帧停止调用。

### 5. ShadowCasters

在 [`ShadowRenderer`](../shader/src/main/java/net/coderbot/iris/pipeline/ShadowRenderer.java) 中为第三方投影对象提供注册和注销接口。深度复制前调用 `SOLID`，半透明地形阴影绘制后调用 `TRANSLUCENT`。后者沿用 `shadow_water` 的程序选择和回退规则。提供当前阴影阶段、普通方块实体及发光方块实体投影设置的查询接口。

**验收** 用不透明方块和彩色玻璃分别投影，检查每次阴影绘制中两个阶段的调用次数、位置和透光颜色。分别测试有无 `shadow_water`、关闭阴影、注销投影对象和切换光影包。检查回调结束后后续物体使用的程序与裁剪状态。

### 6. ParticleRendering

允许多个模组注册和移除粒子缩放来源，各来源的倍率相乘。普通绘制和 [`ParticleInstancer`](../src/main/java/com/gtnewhorizons/angelica/rendering/particles/ParticleInstancer.java) 使用同一计算结果。允许外部绘制代码进入光影包的粒子阶段，嵌套调用时按相反顺序退出并恢复原程序。

**验收** 同时注册 2 倍和 0.5 倍的来源，依次移除并检查粒子尺寸。开关实例化后对比同一粒子的大小。覆盖零倍率、负值、非有限值、嵌套绘制及异常退出，检查后续地形和实体的渲染状态。

### 7. TerrainRendering 与 TerrainLighter

在渲染线程为区块外模型提供地形程序切换、渲染层覆盖、方块及逐面材质 ID、扩展顶点属性、动画纹理使用记录和地形重载计数。复用 [`LightDataCache`](../src/main/java/com/dhj/actinium/render/terrain/compile/light/LightDataCache.java) 与现有平滑和逐面光照算法。每次烘焙传入 `IBlockAccess`，按方块局部坐标计算顶点光照，完成或异常退出时释放世界引用并恢复绘制状态。

**验收** 在区块内和结构预览中绘制同一组不透明方块、玻璃、流体及动画纹理。开关 AO 和光影，对比材质、亮度、方向着色及动画。移动到远坐标并跨区块边界，检查顶点光照连续性。重载资源、切换维度后检查重载计数及重新烘焙结果。

## 验证与记录

每项运行 `./gradlew check --no-daemon`，按涉及的后端补跑 `./gradlew glIntegrationTest --no-daemon` 或 `./gradlew :sdl-gpu:gpuTest --no-daemon`。实机确认后，在对应兼容文档记录触发条件、修复机制、测试环境和结果，并在上表回填 PR。发布前运行 `./gradlew build --no-daemon`。

四组 API 合并后，用同一个带玻璃和粒子的移动结构进行联测。移动相机并切换光影包，核对模型与投影对齐、半透明部分每帧只绘制一次、粒子缩放一致。移除结构后检查后续地形、实体和粒子的绘制状态。

## 已核对的其他差异

- 1.12.2 通过 [`LayerArmorBase.renderEnchantedGlint` 的入口和返回点](../src/main/java/com/dhj/actinium/mixin/features/iris/LayerArmorBaseIrisMixin.java#L61) 切换附魔光效，已覆盖上游修复涉及的行为。[Angelica #2420](https://github.com/GTNewHorizons/Angelica/pull/2420)
- 字体格式查询、RGB 颜色和渐变生成接口随[此前的字体工作](sync-angelica-8e099e95.md#剩余工作的三批顺序)交由外部模组处理。[Angelica #2409](https://github.com/GTNewHorizons/Angelica/pull/2409)
