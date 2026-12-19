# ReplayMod 兼容性说明

兼容状态：**已验证（视频渲染）**
最后更新：2026-12-19

## ReplayMod 1.12.2-2.6.27 的渲染注入冲突

在 Cleanroom 0.6.13-alpha、Java 25.0.3 和 ReplayMod 1.12.2-2.6.27-dirty 上，
客户端加载 `ParticleManager` 时，两个模组的 `@Redirect` 争用普通粒子和 lit 粒子的绘制调用。
随后加载 `ModelRenderer` 时，Actinium 的方法覆盖又移除了 ReplayMod 的 Blender 导出器需要的
`callList` 注入点。即使只录制普通回放，Mixin 仍会在类加载时检查这些调用点。

- 粒子绘制使用 `@WrapOperation`。全景和 Blender 捕获期间逐个调用 ReplayMod 的绘制回调，
  保留朝向、导出顺序和自绘粒子的缓冲边界。普通游戏、录制和常规视频继续使用现有剔除和批处理。
- 模型部件的 `render` 与 `renderWithRotation` 使用 `@WrapMethod`。Blender 导出时进入保留了
  原版显示列表调用的方法体，其余情况继续使用 Actinium 的模型渲染器。
- 回放相机下的即时物品附魔效果沿用 ReplayMod 的时钟。视频捕获在每个视角内统一物品与护甲的帧时间，
  结束或异常退出时恢复外层状态。
- 回跳或旋转到新的立方体面后，区块可见性搜索会在本帧调度之后才发现待构建的区块。
  捕获视角先等搜索完成，再按已有队列上限分批构建和上传。上传改变可见性时重新搜索，
  避免把下一帧才能补齐的地形写进视频。普通帧仍使用异步调度。
- 相关适配由 `mixins.actinium.replaymod.json` 注册，仅在 ReplayMod 及对应导出类存在时加载。
  未安装 ReplayMod 的客户端无需额外依赖。

### 回归检查

使用 `./gradlew check build` 检查可选依赖、粒子分派、嵌套捕获和异常恢复。
用 `./gradlew :glIntegrationTest --tests '*ParticleBatchRunGLTest' --tests '*ShadowPassUploadSchedulingGLTest'`
检查真实 GL 缓冲、绘制顺序、首帧区块和超出一批的可见区块。
实机复查时，在有实体、粒子和附魔物品的世界录制回放，暂停预览后导出普通视频，再向前回跳并导出
360° 视频。检查第一帧、切面和末帧的地形与实体，并核对退出回放后普通渲染恢复。

### 2026-12-19 离屏验证

在上述 1.12.2 客户端关闭光影，使用 GLFW Null 和 WGL Pbuffer 运行，采用包含本修复的本地整合版。
旧包可复现两处注入失败。修复后录制了 9.425 秒单人回放，重开、暂停和回跳均完成。
FFmpeg 导出 960×540 普通视频和 1280×640 全景视频各 24 帧。逐帧解码并抽查画面，
确认本场景的全景首帧和后续视角不再缺失大片地形。未验证 Blender 文件导出、长录像或本版光影。

## 1.12.2-2.6.13 视频渲染验证环境（2026-09-25）

- Minecraft 1.12.2 / Cleanroom 0.6.13-alpha
- ReplayMod 1.12.2-2.6.13
- 光影包：BSL_v10.1p1.zip
- Java 25.0.3、Windows 11、NVIDIA GeForce RTX 5070 Laptop GPU（驱动 617.14）
- 用户整合包实例：`1.12.2-Cleanroom`

用户实测确认：在以上实例启用 BSL 光影并使用 ReplayMod 导出视频后，崩溃不再复现。

## 症状与根因

ReplayMod 的视频导出触发 `Rendering video` 崩溃。最初表现为
`GbufferPrograms in weird state`，区块实体阶段开始时 G-buffer 仍处于 outline 阶段；修复该状态泄漏后，
测试继续暴露了 ReplayMod 的 PBO 帧读取与 GLSM API 之间缺少 `long` 重载。

### Selection box outline 阶段未清理

ReplayMod 的 `Mixin_SkipBlockOutlinesDuringRender` 在 `RenderGlobal.drawSelectionBox` 的 HEAD 注入中，
视频捕获 handler 存在时调用 `ci.cancel()` 跳过方法体。Actinium 原先分别在 HEAD 调用
`GbufferPrograms.beginOutline()`、在 RETURN 调用 `endOutline()`；取消方法体会提前返回，绕过 RETURN
注入，留下 `outline=true`。之后 Actinium 的 `MixinRenderGlobal.sodium$renderTileEntities` 调用
`beginBlockEntities()`，触发 G-buffer 的重入检查。崩溃后的
`Called beginLevelRendering but level rendering appears to still be in progress` 是首次异常打断渲染清理后的
连锁错误。

修复将 outline 生命周期改为包住完整 `drawSelectionBox` 调用的 MixinExtras `@WrapMethod`，清理放进
`finally`。专用 Mixin priority 为 1100，高于 ReplayMod 默认的 1000，使 wrapper 在 ReplayMod 取消注入之后
应用，从而让取消路径也经过 `finally`。

### PBO readback 缺失 long-offset 路由

ReplayMod 的 `PboOpenGlFrameCapturer.captureFrame` 先绑定 pixel-pack buffer，再以 `long` 偏移调用
`GL11.glReadPixels`。GLSMRedirector 将调用转到 `GLStateManager`，但当时 GLSM 只有 `ByteBuffer`、
`FloatBuffer` 和 `IntBuffer` 重载，导致 `NoSuchMethodError: GLStateManager.glReadPixels(..., long)`。

修复为 `GLStateManager`、`RenderBackend` 和 LWJGL 3 backend 增加 PBO offset 重载；该路径把 byte offset
直接传给 `GL11C.glReadPixels`，并保留调用方已经绑定的 pixel-pack buffer，不经过 NIO buffer 路径中的
PBO suspend/restore。

## 前置排查记录

初次启用 ReplayMod Quick Mode 时，实例中由 FML 注入 classpath 的独立 Guava 33.6.0 jar 导致
`Futures.addCallback(ListenableFuture, FutureCallback)` 缺失。该问题发生在 ReplayMod 的 Quick Mode 初始化，
与 Actinium 的渲染修复不同；用户解决该运行时依赖问题后，才复现并验证了上面的 shader video-render 路径。

## 改动文件

- `src/main/java/com/dhj/actinium/mixin/features/iris/RenderGlobalSelectionOutlineMixin.java`
- `src/main/java/com/dhj/actinium/render/iris/SelectionBoxOutlinePhase.java`
- `src/main/java/com/dhj/actinium/mixin/features/iris/RenderGlobalIrisMixin.java`
- `src/main/resources/mixins.actinium.iris.json`
- `glsm/src/main/java/com/gtnewhorizons/angelica/glsm/GLStateManager.java`
- `glsm/src/main/java/com/gtnewhorizons/angelica/glsm/backend/RenderBackend.java`
- `src/lwjgl3/java/com/gtnewhorizons/angelica/lwjgl3/Lwjgl3GLRenderBackend.java`

## 验证记录

- [x] `shadowRemapJar` 构建成功；产物中的 `GLStateManager.glReadPixels` 含 `(IIIIIIJ)V` 重载，
  refmap 将 `drawSelectionBox` 映射到 `func_72731_b`。
- [x] `./gradlew check --no-daemon` 通过。
- [x] 用户在上述 Cleanroom 实例中加载 `Actinium-alpha-0.0.10-504c2759-pbo-readpixels.jar`，
  启用 BSL_v10.1p1 并完成 ReplayMod 视频导出；用户确认修复。
