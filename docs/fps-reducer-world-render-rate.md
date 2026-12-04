# FPS 减速器：分别控制世界和 GUI 的绘制频率

Actinium 可以让背包、聊天和暂停菜单按正常显示帧率绘制，同时降低背景世界的绘制频率。建议在世界后处理完成、HUD 开始前保存一张 GPU 颜色纹理。未到下一次世界绘制时间时，用该纹理恢复背景，再照常绘制本帧的 HUD 和界面。两种频率可以由同一个渲染线程调度。以下是源码研究与实现建议，示例帧率是验证目标。

## 当前行为

- [`MixinMinecraft.actinium$paceFrame`](../src/main/java/com/dhj/actinium/mixin/vintage/core/MixinMinecraft.java) 在 `updateDisplay()` 后把用户上限和减速器上限合并交给 `FramePacer.endFrame`。等待发生在主循环，因而影响下一次 GUI 和世界绘制。`world == null && currentScreen != null` 才使用无世界菜单策略；游戏内背包、箱子和暂停菜单均有世界。
- [`ReducerStateMachine.evaluate` 和 `stateCap`](../src/main/java/com/dhj/actinium/render/fps/ReducerStateMachine.java) 根据强制、最小化、失焦和空闲状态选择限值。[`MixinGuiScreenFpsReducerInput`](../src/main/java/com/dhj/actinium/mixin/vintage/fpsreducer/MixinGuiScreenFpsReducerInput.java) 在界面收到鼠标或键盘事件时重置空闲计时。如果希望操作背包时背景持续降帧，必须独立按游戏内界面是否打开来判定。
- Cleanroom 1.12.2 的 `Minecraft.runGameLoop` 先处理客户端 tick，再调用 `EntityRenderer.updateCameraAndRender`，之后绘制 Toast、触发 render tick 结束事件并呈现。`updateCameraAndRender` 在有世界时依次绘制世界、实体轮廓、启用的 `ShaderGroup`、物品激活动画和 HUD，随后调用 `ForgeHooksClient.drawScreen`。`skipRenderWorld` 同时包围界面绘制，不能用作世界限帧开关。可对照项目反编译源码的 `Minecraft.java:983` 和 `EntityRenderer.java:895`（包分别为 `net.minecraft.client`、`net.minecraft.client.renderer`），以及项目在这些调用处已有的 [Iris 注入](../src/main/java/com/dhj/actinium/mixin/features/iris/EntityRendererIrisMixin.java)。

## 实现建议

1. **分别决定显示上限和世界绘制时机。** 建议在窗口可见且有焦点、已进入世界且打开 `GuiScreen` 时启用界面背景限帧。显示仍遵守用户上限和 VSync；世界到达单调时钟截止时间后绘制一次，慢帧后不补绘。无世界菜单沿用菜单上限，失焦及最小化沿用整帧节能策略。最小化目前还会[通知后端暂停呈现](../src/main/java/com/dhj/actinium/render/fps/FpsReducer.java)。若扩展到普通游戏 HUD，转动视角和第一人称手持物也会以世界帧率更新，应作为单独的使用场景。
2. **缓存处理完的世界画面。** 每次实际绘制世界时，在实体轮廓、原版 `ShaderGroup` 和 Iris 最终合成完成后、物品激活动画和 HUD 开始前，将主 framebuffer 的颜色复制到独立纹理。此处应选在有世界分支内，且不依赖 HUD 可见性。仅绘制 GUI 的帧先把缓存覆盖回主 framebuffer，再走原有 GUI 状态恢复和绘制流程。直接复用上一帧含 GUI 的画面会让半透明菜单背景和文字反复叠加。实现时明确目标 framebuffer、viewport、纹理单元、program、混合及深度状态；普通 GUI 使用自身的投影和深度初始化，读取世界深度的模组叠加层另行验证。
3. **保持事件和光影时间一致。** 客户端 tick、输入处理、Forge render tick、HUD、`drawScreen`、Toast 和呈现继续按原有位置执行。世界渲染事件随实际世界绘制触发。[`EntityRendererIrisMixin`](../src/main/java/com/dhj/actinium/mixin/features/iris/EntityRendererIrisMixin.java) 在开始世界绘制时推进 `SystemTimeUniforms.COUNTER/TIMER`，并在最终合成前绘制半透明手持物。仅重用背景的帧应跳过这整组操作。该 Mixin 也记录了 Somnia 替换 `renderWorld` 调用的情况，设计注入时要核对实际调用位置。
4. **在画面变化时及时更新。** 进入限帧状态、关闭 GUI 回到游戏、切换世界或维度、窗口尺寸变化、主 framebuffer 重建和光影重载后，必须在显示新场景前绘制实际世界帧。退出模式时释放缓存或明确其复用周期。高频 GUI 帧仍需恢复全屏颜色和呈现；实际世界帧耗时超过显示帧预算时，同一渲染线程上的 GUI 仍会延迟。

## 实机验证

以用户显示上限 120 FPS、世界上限 15 FPS 为例，在能稳定达到目标显示帧率的场景下，分别计数 `updateDisplay` 和实际世界绘制次数。持续移动背包物品并让背景实体行走，检查拖拽图标和提示框按显示频率刷新、世界约每 67 ms 更新一次、半透明背景亮度保持稳定。F3 显示的是主循环帧率，单看该数字无法验证世界限帧。

分别验证无光影、带时序效果的光影包、实体轮廓、原版屏幕后处理、模组 HUD 和 SDL-GPU 后端；比较世界实际绘制帧与仅重用背景帧的耗时。关闭背包、切回窗口、调整尺寸或重载光影后首帧应显示当前世界。另测主菜单和最小化，检查原有整帧限速与呈现策略。
