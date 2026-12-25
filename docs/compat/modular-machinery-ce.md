# Modular Machinery CE 兼容说明

MMCE 的 GeckoLib 模型在机器成型后由 `MachineControllerRenderer` 将顶点放入队列。MMCE 在原版
`RenderGlobal.renderEntities` 的 `TileEntityRendererDispatcher.drawBatch` 调用之后提交这批顶点。Actinium
替换了这段方块实体渲染流程，MMCE 的回调没有执行，导致成型模型缺失。[Issue #326](https://github.com/Actinium-Dev/Actinium/issues/326)

Actinium 在主视图的 Forge pass 0 中，在关闭光照贴图前调用 `ControllerModelRenderManager.draw()`。
启用光影时，批次由 Iris 的方块实体阶段处理。CurseForge 版启用原生泛光时，由 MMCE 的泛光回调执行
`checkControllerState()`。GreedyCraft2-T 版和 CurseForge 版的非原生泛光路径在主批次绘制后清理。

MMCE 的 `TRANSPARENT` 和 `BLOOM_TRANSPARENT` 两组依赖调用方提供 alpha 测试与混合状态。基因构造器的
玻璃罩贴图 alpha 为 `24/255`，继承 `GL_GREATER 0.1` 时会被裁剪。主视图无论是否开启光影都为这两组启用混合，
仅在开启光影时向 Iris 声明为半透明。独立泛光回调保留原有状态。主批次用 `GL_GREATER 0` 保留非零 alpha 的片元，并使用标准 alpha 混合。组绘制结束后恢复 alpha 测试与混合状态。

## 开启光影时的发光部件和阴影

MMCE 的 `MachineControllerRenderer.renderWithBuffer` 通过 OptiFine 的光影状态选择绘制方式。
启用 Iris 光影包并安装 Lumenized 时，原判断仍会把发光部件留给独立的泛光回调。
在 BSL v10.0 下，机器本体可见，工作中的晶体和线圈却很暗。兼容层只在这个调用点让
MMCE 选择 `renderAll()`，由光影包处理主画面中的发光几何。实际泛光强度由光影包决定。
关光影时沿用原有选择。原生泛光回调仍负责清理控制器，不能再让主批次提前清理一次。

Iris 绘制阴影时也会访问控制器。MMCE 的队列仅在主画面提交，阴影阶段写入的模型会与
主画面再次写入的模型一起绘制。兼容层在阴影阶段跳过这一处入队，保留其他方块实体的
阴影绘制。此改动没有为 MMCE 增加独立的模型投影批次。

## 验证

- 2026-12-18，开发客户端使用 BSL v10.0 验证了 MMCE 工作中机器的发光部件和透明部件，
  并复查关闭光影后的显示。另在 Cleanroom 0.6.13-alpha、MMCE 2.3.3 和 Lumenized 1.0.3
  的隔离客户端中，以正午雨天的单台近景和 24 台同屏比较两种提交方式。

- 2026-11-22，用户在 GreedyCraft2-T 中使用 Cleanroom 0.6.13-alpha、MMCE 2.3.2、GeckoLib 3.0.31 和
  Complementary Shaders v4.7.2，确认成型基因构造器的机器本体与半透明玻璃罩恢复显示。
- 使用 Mixin 0.8.7 转换两份 MMCE 2.3.2 的目标类。CurseForge 版在 `draw()` 命中一次绘制注入，
  GreedyCraft2-T 版在 `drawBuffers()` 命中一次，两份包的构造器均命中一次注册注入。
