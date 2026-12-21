# Forge 1.12.2 的实体批处理与 LWJGL 2 内存访问

2026-12-21，Minecraft 1.12.2、Forge 14.23.5.2864、Java 8u502、LWJGL 2.9.4、
Actinium 本地构建 `alpha-0.0.3` 在 Windows 11 上加载世界后，渲染原版猪时抛出
`NoClassDefFoundError: org/lwjgl/system/MemoryUtil`。

启用实体批处理后，`RetainedTesrGroups` 将模型部件写入 `PackedInstanceRecords`。
`reserve()` 首次分配缓冲区时引用了 LWJGL 3 的 `MemoryUtil`，LWJGL 2 缺少该类。
崩溃清理期间，`WorldEvent.Unload` 触发 `delete()` 再次访问同一个类，
因此日志先打印清理异常，随后才输出实体渲染的原始异常。

项目代码统一通过 GTNHLib 的 `MemoryUtilities` 执行原生内存操作。
显式分配的缓冲区必须交给同一分配器释放，对齐分配使用 `nmemAlignedAlloc` 和 `nmemAlignedFree` 配对。
SDL、Shaderc 等库返回的借用内存仍遵循各自 API 的生命周期。

## 其他 LWJGL 3 依赖

| 位置 | 依赖及触发条件 |
| --- | --- |
| `src/lwjgl3`、`sdl-gpu` | 各自的渲染后端使用 LWJGL 3 的 OpenGL、SDL、JNI 和原生结构体绑定。 |
| `GlfwWindowBackend`、`SdlWindowBackend` 及文件拖放处理 | 查询窗口和显示器、处理拖放时分别调用 GLFW 或 SDL。原版 LWJGL 2 后端通过 `Display` 控制垂直同步和查询刷新率。 |
| `ShaderCacheIO.libraryId`、`SpirvCompiler`、`SpirvShaderTranslator` | Shaderc 和 SPIRV-Cross 路径使用 `SharedLibrary`、`MemoryStack` 等 LWJGL 3 类型。 |
| `GLStateManager.setupDebugMessageCallback(PrintStream)` | 第三方调用 `GLUtil` 的重定向入口返回 `Callback`。Actinium 自身的调试输出由 `GLDebug` 调用后端。 |
| GTNHLib 的 `PointerBuffer` 重载 | `MemoryUtilities.memAllocPointer` 调用 `PointerBuffer.create`，部分位置操作的返回类型为 `CustomBuffer`。原版 LWJGL 2 缺少这些签名。实体记录使用 `ByteBuffer`。 |

普通包和调试包中仍引用 `org.lwjgl.system.MemoryUtil` 的类均来自随包分发的第三方绑定
`org.lwjgl.util.shaderc` 和 `org.lwjgl.util.spvc`。项目自身的 Java 类已移除对该类型的直接引用。

原版 Forge 还存在两处窗口兼容差异。`ActiniumWindowModeController` 探测 `Display.isBorderless()`
失败后会记录警告并使用独占全屏。另一个启动报告中，`GLStateManager.bindDrawableContext()`
执行 `instanceof DrawableGL` 时，原版 LWJGL 2 的包级访问限制触发了 `IllegalAccessError`。
内存迁移保留了现有上下文绑定逻辑。

## 验证

`verifyDistributedForgeLoading` 对普通包和调试包分别运行 `ForgePackedInstanceProbe`。
测试使用 Java 8 和 LWJGL 2.9.4，写入实体记录直到缓冲区扩容，复制并核对首尾实体 ID，再释放内存。
原始 JAR 可复现缺类异常，迁移后的两个分发包均通过。

实机复测时启用实体批处理，重启客户端后进入有原版猪的世界，确认模型正常显示，再退出到主菜单，检查世界卸载日志。
