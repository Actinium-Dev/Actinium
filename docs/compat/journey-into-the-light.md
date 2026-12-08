# Journey Into The Light（光明之旅）兼容说明

## 验证范围

- Minecraft 1.12.2 / Cleanroom 0.6.13-alpha
- Journey Into The Light 1.0.5（源码仓库 `Greediest-Studio/Journey-Into-The-Light`）
- 光影包：Photon v1.2a（默认关闭 `USE_SEPARATE_ENTITY_DRAWS`）、ComplementaryUnbound r5.10 + EuphoriaPatches 1.11.2
- 场景：击杀 Boss 生成战利品水晶 `EntityBossCrystal`
- 分支：`fix/jitl-boss-crystal-shader`（基于 `6cd8d14e`）

## 根因与触发机制

光明之旅的战利品水晶 `net.journey.entity.util.EntityBossCrystal` 重写了 `shouldRenderInPass(int pass)`，仅在 `pass == 1` 返回 `true`。在 Minecraft 1.12.2 Forge 的 `EntityRenderer.renderWorldPass` 渲染顺序中，`renderEntities` pass 1 位于 `renderBlockLayer(TRANSLUCENT)` 之后，此时 Iris 的 `beginTranslucents()` 与全部 `deferred` 延迟着色阶段已经执行完成。

Photon v1.2a 默认关闭 `USE_SEPARATE_ENTITY_DRAWS`，通过 `shaders.properties` 禁用了 `gbuffers_entities_translucent`，使半透明实体回退到 `gbuffers_entities`（`shaders/program/gbuffers_all_solid.fsh`）。该着色器仅将几何属性写入延迟 G-Buffer（`colortex1` / `colortex2`），依靠 `deferred4`（`d4_deferred_shading.fsh`）将结果着色到 `colortex0`；后续 `composite` 仅混合 `colortex0` 与 `colortex13`。因此 `EntityBossCrystal` 在 pass 1 绘制时写入的是不再被着色的 G-Buffer，画面上不可见。ComplementaryUnbound r5.10 启用了前向着色的 `gbuffers_entities_translucent` 并直接输出至 `colortex0`，未受此问题影响。

## 实现方式

1. 在 `CompositeRenderer` 增加 `hasPasses()`，在 `WorldRenderingPipeline` 与 `DeferredWorldRenderingPipeline` 增加 `shouldRenderPassOneEntitiesBeforeDeferred()`。当管线存在有效的 `deferred` 阶段、光影包未启用 `gbuffers_entities_translucent` 且未开启 `separateEntityDraws` 时返回 `true`。
2. 在 `com.dhj.actinium.render.entity` 新增 `EntityPassOrder` 与 `EntityPassOrderImpl`，按外层视图 ID（`RenderWorldRecursionGuard.outerPassId()`）记录该帧 pass 1 实体是否已提前绘制，避免阴影视图、嵌套视图或下一帧误判。
3. 在 `MixinRenderGlobal.renderEntities` 中，当主视图满足前置条件且存在 pass 1 实体时，在 pass 0 实体循环提交完毕后，使用 `TileEntityGlStateGuard` 隔离 GL 状态并切换 `ForgeHooksClient.setRenderPass(1)` 提前绘制 pass 1 实体；进入后续 Forge pass 1 时跳过已提前绘制的实体循环，保留 pass 1 方块实体逻辑。同时为 `MixinRenderGlobal` 添加显式构造器，使字段初始化行号与构造器正文分离，确保 Sponge Mixin 完整合并字段初始化。

## 验证记录

- 自动化验证：
  - 新增 `EntityPassOrderTest` 与 `DeferredPassOneEntitySchedulingTest` 覆盖视图去重与延迟管线判定条件。
  - `.\gradlew.bat check --no-daemon`（含全部单元测试、模块边界检查、Forge 加载与分发 Jar 校验）通过。
- 实机验证（2026-12-06）：用户在 GreedyCraft2 整合包（Cleanroom 0.6.13-alpha、Journey Into The Light 1.0.5）中实机确认，Photon v1.2a 下 Boss 战利品水晶恢复正常渲染，ComplementaryUnbound r5.10 下无回归。
