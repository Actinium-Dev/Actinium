# Outlands 开发环境与 Cleanroom 分发兼容

开发环境使用 `top.outlands.unimined:1.4.48` 和 Outlands `2026.11.03-2`，构建模板参照 `D:/Code/MDK-Unimined/stacks/unimined`。工具链使用 Java 25，分发字节码保持 Java 21。Gradle 缓存使用 `D:/gradle`。

## 加载与打包

开发运行通过 `outlands.dev.extrapath` 装载 `devShadowJar`，使 Actinium 的类由模组类加载器加载。早期 Mixin 继续由 `MixinEarly` 注册，条件 Mixin 继续由 `MixinLate` 按模组检查注册。分发 jar 保留 `FMLCorePlugin`、`FMLCorePluginContainsFMLMod`、`FMLAT`、`ContainedDeps` 和 `NonModDeps`，供旧 Cleanroom 加载；`ModType: FML` 让 Forge、Cleanroom 和 Outlands 都识别同一 coremod。

必须保留旧式模组元数据与 manifest 声明。Actinium 同时使用 LWJGL2 兼容入口和 LWJGL3 API；Outlands 的顶层 `jar` 元数据会将其标记为只使用 LWJGL3 的模组，在 `outlands.lwjgl2.filter=skip` 时跳过必需的调用转换。GLSL transformation、ANTLR、JCPP 及 shaderc/SPIRV-Cross Java 类直接嵌入主 jar，使 Forge Splash 阶段也能解析字体 shader；平台 native 继续使用 `ContainedDeps`。Outlands 的 SDL 窗口不提供 exclusive fullscreen，Actinium 将该模式映射到 borderless，并以 `options.txt` 的 `fullscreen` 状态清理残留的全屏配置。

Access transformer 源文件为 `src/main/resources/actinium_at.cfg`，构建后位于 `META-INF/actinium_at.cfg`。GLFW 编译依赖显式声明为 `compileOnly`，供旧 Cleanroom 窗口路径编译。

## 裂隙罐图标与双精度矩阵

Thaumic Augmentation 2.1.14 在 JEI 中显示装有裂隙的罐子时，会调用 Thaumcraft 6.1.BETA26 的 `CoreGLE.extrusion_angle_join`。Outlands 先把 `GL11.glMultMatrix(DoubleBuffer)` 改名为 `glMultMatrixd`。如果 GLSM 漏掉这个入口，LWJGL 在 OpenGL 核心上下文中调用不可用的固定管线函数，JVM 会在 `nglMultMatrixd` 处终止。

GLSM 按完整签名将 `glMultMatrixd(DoubleBuffer)` 和 `glLoadMatrixd(DoubleBuffer)` 转发给已有的矩阵栈实现，保留原来的裂隙绘制。仅匹配缓冲区重载，因为 `GLStateManager` 没有对应的 `double[]` 方法。

录制显示列表时，JOML 从缓冲区当前位置读取矩阵，读取后位置不变。对 `DoubleBuffer` 和 `FloatBuffer` 都应保留这个位置和调用方的标记。若在录制后调用 `rewind()`，`GL_COMPILE_AND_EXECUTE` 会立即加载第一份矩阵，回放却使用原偏移处的矩阵。

用 Outlands 0.13.2 和 0.14.1 的兼容变换器分别处理 Thaumcraft 的原始类，再运行 Actinium 的重定向。修复前，`CoreGLE` 有 3 处、`matrix` 有 8 处调用仍指向 `GL11.glMultMatrixd`。修复后，11 处都调用 `GLStateManager.glMultMatrix(DoubleBuffer)`。完整客户端可在创造物品栏中将 JEI 的裂隙罐图标滚入、滚出可见区域，检查裂隙动画和后续物品绘制。

## 启动配置

Outlands 的 `ForgeEarlyConfig` 使用 `openglVersionMajor` 等 lower camel case 字段，旧 Cleanroom 使用 `OPENGL_VERSION_MAJOR` 等字段。两代没有共同的字段访问接口；`ForgeEarlyConfigCompat` 隔离这组名称差异，使分发类不直接链接任一代字段名。

Outlands 将早期配置保存在 `forge.cfg` 的 `early` 区段；旧 Cleanroom 使用 `forge_early.cfg`。创建 OpenGL core context 后恢复配置，避免临时请求影响随后移除 Actinium 的启动。

## 验证

2026-11-11：`./gradlew check build --no-daemon --offline` 通过，根项目 1233 项测试无失败（4 项跳过），GTNHLib 8 项测试通过。分发 jar 保留数组形式的 `mcmod.info`、旧式 manifest 与 `META-INF/actinium_at.cfg`。Forge、Cleanroom 和 Outlands 的完整客户端场景仍由用户验收。

已用缓存中的 Cleanroom 0.6.12-alpha MCP jar 替换 Outlands 编译 classpath，重新编译根项目全部源码通过。真实 Cleanroom 0.6.13-alpha universal 配置测试使用同一份 Outlands 编译字节码，验证保存临时 core 请求、恢复 compatibility 设置并重新读取 `forge_early.cfg`，四项属性一致。

开发任务配置检查确认入口为 `top.outlands.foundation.boot.Foundation`，`Actinium-dev.jar` 位于 `outlands.dev.extrapath`，应用类加载器 classpath 中没有该 jar。

客户端验收场景：Outlands 开发启动与分发安装、旧 Cleanroom 分发安装、无光影与光影切换、退出后移除 Actinium 再次启动。客户端由用户运行。

SDL-GPU 开发依赖已推进到本地 Outlands `2026.11.11-2`，由 `feat/non-gl-render-backend-lifecycle` 分支 `a7420256`、`1948c780` 提供。该版本需先在 Outlands 仓库执行 `:outlands:publishOutlandsPublicationToMavenLocal -PcalverDate=2026.11.11 -PcalverSuffix=2 --no-daemon`；Actinium 的 Maven Local 仓库只匹配 `top.outlands:outlands`。
