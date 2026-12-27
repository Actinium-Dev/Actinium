# Minatexel 光影包兼容性说明

兼容状态：**部分（开启、天空自定义云纹理、水体程序链接与主世界夜景）**

最后更新：2026-12-27

## 光影包信息

- Minatexel 1.3（CurseForge 项目 `Minatexel Shaders`，项目 ID `567561`，作者 egshels，文件 `Minatexel.zip`，文件 ID `10181676`）。
- `shaders/shaders.properties` 声明 `customTexture.cloudTex = minecraft:textures/environment/clouds.png` 并设置 `clouds = off`，由 `shaders/program/clouds.fsh` 采样 `cloudTex` 绘制自定义云。
- `shaders/gbuffers_water.vsh` 与 `shaders/gbuffers_water.gsh` 定义 `FACE_GS`，`gbuffers_water` 程序包含几何着色器阶段。
- 上游问题对应 [GTNewHorizons/Angelica#2463](https://github.com/GTNewHorizons/Angelica/issues/2463)，上游修复为 [GTNewHorizons/Angelica#2464](https://github.com/GTNewHorizons/Angelica/pull/2464)。

## 天空出现缺失纹理棋盘格

- 触发条件：开启光影后主世界天空中的自定义云显示为紫黑缺失纹理。Minatexel 关闭原版云（`clouds = off`），原版 `TextureManager` 因此不会通过 `bindTexture` 预先加载 `textures/environment/clouds.png`。
- 根因：`CustomTextureManager` 处理 `ResourceData`（带命名空间的 `customTexture` 资源）时只调用 `TextureManager.getTexture(location)` 查询已加载纹理。该纹理尚未加载时 `getTexture` 返回 `null`，`TextureWrapper` 回退到 `TextureUtil.MISSING_TEXTURE`，`cloudTex` 采样器便取到紫黑棋盘格。
- 修复：`ResourceData` 分支先剥离 PBR 后缀得到主纹理路径 `textureLocation`，当 `getTexture(textureLocation)` 返回 `null` 时，创建 `new SimpleTexture(textureLocation)` 并调用 `loadTexture` 加载到 `TextureManager`，后续两个 `TextureWrapper` 分支统一使用该 `textureLocation`。

## Intel GPU 下 gbuffers_water 链接报错

- 报错文本：`Type mismatch: Type of gl_ClipDistance different between shaders. Out of resource error.`
- 触发条件：在支持原生 `gl_ClipDistance` 的 Intel 驱动上，包含几何着色器（或曲面细分阶段）的 `gbuffers_water` 程序链接时触发。
- 根因：`CommonTransformer.injectClipDistances` 的原生裁剪注入只判断了 `parameters.type == ShaderType.VERTEX`，未排除 `parameters.hasGeometry` 与 `parameters.hasTesselation`。开启原生裁剪时，顶点着色器被注入 `gl_ClipDistance` 写入，后续几何或细分阶段缺少对应输出声明，Intel 驱动链接器报告阶段间 `gl_ClipDistance` 类型不匹配。
- 修复：原生裁剪注入条件改为 `parameters.type == ShaderType.VERTEX && !parameters.hasGeometry && !parameters.hasTesselation`。带几何或曲面细分阶段的程序改用已有的模拟裁剪分支（`actinium_ClipPlane` 加片元阶段裁剪）。

## 验证记录

- 实测环境：Minecraft 1.12.2、Outlands 0.13.2（LWJGL3 后端）、Azul Zulu Java 25.0.5.1、Windows 10、Intel Arc A310（驱动 32.0.101.9261，OpenGL 4.6.0）。测试包 `Actinium-beta-0.2.2-1bfb6f61.jar`（基于 `1bfb6f61` 应用本修复）。
- 用户实机确认（2026-12-27）：在 `minecraft:overworld` 两次加载 Minatexel 1.3 成功，进入单人世界并将时间调至 13000 检查夜景与天空，自定义云纹理显示正常，`gbuffers_water` 正常编译链接，完整日志无 `ShaderCompileException`、`Type mismatch` 或 `Out of resource` 报错。
- 自动化验证：
  - `:glIntegrationTest --tests net.coderbot.iris.pipeline.IrisInstancingGLTest --tests net.coderbot.iris.pipeline.CustomTextureManagerGLTest`：35 项全部通过（33 + 2，0 失败，0 跳过）。在未修复代码上，Intel 核显原生裁剪环境可复现上述 `gl_ClipDistance` 类型不匹配异常，纹理测试可复现 `getTexture` 返回 `null`。
  - `check`：在纯英文路径下运行，排除 `GlFlightPresentationTest` 与 `GlFlightRecordingTest` 两个类后 `:test` 共 3612 项通过（5 项跳过），`:testLegacyGson`、`verifyDistributedJar`、`verifyDistributedForgeLoading`、`verifyModuleBoundaries` 等校验通过。`GlFlight*` 两类各 3 项以及 `verifyJgdtArtifacts` 在测试结束删除临时 `gl-flight-*.bin` 时报 `AccessDeniedException`，未修改的 `1bfb6f61` 基线在同一台机器上同样复现这 6 项失败。
  - 补充说明：仓库路径包含中文时，部分测试类启动子 JVM 会因中文 classpath 解析失败报 `ClassNotFoundException`，在纯英文路径下全部通过。
