# SDL-GPU 同步与宿主适配

## 来源与运行条件

同步源为本地 `D:/Code/Angelica` 的 `master`，完整 SHA 为 `8e099e952921a53ea5db88414e1071135f716ed4`，核对时工作树干净，`origin/master` 指向相同提交。导入使用此提交的完整 `sdl-gpu/src/main`，包括初次引入后对纹理释放、FBO 附件、采样器、buffer mapping 和线程呈现的修复。

开发环境使用 Outlands 本地 `2026.11.11-2`，由 `D:/Code/Outlands` 的 `feat/non-gl-render-backend-lifecycle` 分支提供。`a7420256` 添加能力覆盖与共享 drawable 来源入口，`1948c780` 添加窗口事件和无 GL 生命周期。Outlands 的改动限于 lwjgl3ify 对应的通用窗口能力，Angelica 的 device、pipeline、resource、shader 与 presenter 实现在 Actinium 内。

LWJGL Java 绑定和 shaderc、SPIRV-Cross native 版本统一为 `3.4.3`。普通启动默认 OpenGL。视频设置的高级页面提供 SDL GPU、驱动、排队帧数与独立呈现线程选项，修改后重启。旧 CRL 保留 OpenGL 路径；缺少 Outlands 窗口事件接口时不会创建 SDL backend。

## 与上游的适配差异

- Outlands 使用 Foundation 的客户端主线程管理窗口。Presenter 在窗口线程直接执行，并能单次认领工作线程已排队的任务，避免等待自身消息队列；Angelica 的 RFB 使用独立窗口线程。
- lwjgl3ify 的 `DisplayEvents`、能力覆盖与共享 drawable 行为由 Outlands 的对应公开接口提供。Actinium 只保留 backend 专用的 Display/shared drawable 派发。
- SDL backend 在宿主依赖检查成功后通过 factory 注册；分发 ServiceLoader 清单只保留 OpenGL provider，避免旧 CRL 提前解析 SDL 宿主类。
- Celeritas 顶点格式由本地 `ExtendedChunkVertexType` 定义。CHUNK compute 从实际 format 读取 stride 和每项 attribute offset；所需 image 写入在 shadow terrain 绘制前由 compute 执行，程序及借用的 SSBO base/range 状态在退出时恢复。
- Iris 提前同步 sampler alias 合并、整数 sampler 转 storage image、局部初始化、vertex replay、composite prepass 与 shadow voxelization。原有光影兼容修补和磁盘缓存保留；shared uniform block 预热优化后续处理。
- Actinium 的后端接口包含上游 SDL 未实现的 DSA、压缩纹理和 64 位 indexed range 查询，本次补齐实际上传、回读和状态恢复。SDL 缺少原生 signed BC4/BC5 格式时明确报错。
- 长期诊断使用 `GLSMDebug.isEnabled()`，原生 Tracy 采集继续关闭。

审查还修复了上游继承的两类等待错误：SDL fence 等待失败不再报告已完成；上传提交等待和传输线程退出收到中断后继续等待完成，再恢复中断标记。真实 GLSL 编译补获并修复了保留名称矩阵 uniform、零参调用识别和 integer sampler 的 `textureSize` 转换问题。

## MoltenVK 分发

`moltenvk/` 不并入 Actinium 主 jar，`distJar` 生成带 `FMLCorePlugin` 清单的 `actinium-moltenvk-<lwjgl>.jar`。构建从 `org.lwjgl:lwjgl-vulkan` 的 `natives-macos` 与 `natives-macos-arm64` 分类器提取 dylib，分别落到 `macos/x64/org/lwjgl/vulkan/` 与 `macos/arm64/org/lwjgl/vulkan/`；任一架构缺失会让构建失败。Core plugin 只登记 1.12.2 core mod，不注入 transformer。

## 验证场景

自动化验证覆盖 SDL device 上传/回读、生产 shader 编译与离屏像素、scissor、压缩块原始回读和解码、上下文失败回滚、terrain 范围、indexed SSBO 状态恢复与 shader image 写入变换。2026-11-11 执行 `./gradlew check glIntegrationTest :sdl-gpu:gpuTest build --no-daemon --offline` 全部通过：根项目 1268 项测试无失败（4 项跳过），SDL 逻辑测试 292 项、GTNHLib 8 项通过；原生 GL 回归 272 项、真实 SDL GPU 测试 4 项通过。

根项目全部源码替换为 CRL 0.6.12-alpha 编译 classpath 后再次编译通过。真实 CRL 0.6.13-alpha 配置测试确认 Outlands 宿主检查关闭、core 请求及恢复保存成功。完整客户端场景由用户验收。

用户实机检查：Outlands 安装本地宿主产物后启用 SDL GPU，检查启动与加载画面、无光影世界、目标光影包、资源重载、维度切换、窗口缩放/全屏和退出。CRL 使用同一个 Actinium 分发 jar，验证默认 OpenGL 与原有光影路径。Vulkan、Direct3D 12 与 Metal 的实际支持取决于操作系统和驱动。

## CPU 间接命令副本与性能验证（2026-12-05）

SDL 几何着色器模拟通过 `drawGeometryIndirect` 在 CPU 上解析间接绘制命令。原有
`readBufferRangeCpuFirst` 只为顶点和索引缓冲提供 CPU 副本，CPU 上传的间接命令在读取时
仍需提交 GPU 命令并等待回读。现在 `GL_DRAW_INDIRECT_BUFFER` 完整上传时保留命令副本，
按读取范围直接复制到调用方。内容更新、GPU 复制、SSBO 绑定和持久映射使副本失效；
删除和存储重建释放副本。具有 compute-write usage 或持久映射的缓冲继续读取 GPU 数据。

基于 `20a3931ff` 的实现通过 `IndirectShadowTest`，覆盖无 GPU device 时的范围读取、
源数据修改后的副本独立性和删除后失效。Vulkan `NativeBufferOrderTest` 的 40 项测试全部
通过，包括跨绑定目标更新、普通及持久映射写入、GPU 复制、compute 写入，以及几何间接
绘制的实例属性、`baseInstance` 和命令步长。
`check build --no-daemon --no-parallel --max-workers=1` 通过。

2026-12-05 13:48 至 13:49，用户在 Windows `crl_t` 生产实例运行
`Eclipse-Shader-Unstable-2026-10-10.zip` 和 `iterationT 3.2.0.zip`。
实测包基于 `20a3931ff` 加本改动及临时计时，SHA-256 为
`896C5687C4A28209E72068E54755AE72E0CA64EFCAB2DA580DF0413EE50E71B9`。
本轮间接副本读取的命中和未命中次数均为零，GPU 回读仍在每个约一秒统计窗口两百余次，
ITT3.2 和 Eclipse 的低帧率继续定位。临时计时代码留在本地工作区。

## GPU 裁剪命令的几何绘制回读（2026-12-05）

14:04 至 14:05 的生产实例日志记录了完整回读调用栈。ITT3.2 的 7,396 次阻塞回读中，
7,364 次来自 `GpuTerrainCuller.drawRegionRange` 调用
`SDLGPURenderBackend.drawGeometryIndirect`；Eclipse 的对应次数为 3,681 和 3,663。
两者均经 `readGeometryBuffer` 直接下载带有 compute-write usage 的间接命令缓冲。
GPU 裁剪已集中生成命令，geometry shader 模拟仍逐 region 重新提交并等待 GPU。
ITT3.2 在 14:04:43 至 14:04:47 的每个约一秒统计窗口回读 238 至 285 次，
fence 等待 219 至 259 ms；Eclipse 在 14:05:01 至 14:05:04 回读 206 至 335 次，
fence 等待 294 至 329 ms。

`IndirectReadbackSnapshots` 在 geometry 绘制首次读取 GPU 生成的间接命令时下载整个
缓冲存储，后续 region 从同一快照读取各自范围。每次 compute pass 开始使用可写 SSBO
时按实际 native handle 使快照失效，覆盖延迟顶点写入保存的旧绑定。读取快照前先完成
待执行的顶点写入；CPU 上传、复制、映射写入、清除和 geometry shader 写入沿用
内容更新通知。删除与存储重建释放快照，native handle 或大小变化也会重新下载。
持久映射缓冲继续走已有同步读取路径。

3 项单元测试通过，覆盖跨 region 共用一次下载、内容更新后刷新、存储替换与删除，
以及失败读取不会留下有效快照。Vulkan `NativeBufferOrderTest` 的 42 项测试全部通过，
新增场景在保持 SSBO 绑定的情况下重新执行普通和批次 compute，并逐项验证 CPU 更新、
GPU 复制、映射写入、清除和存储重建后的几何间接绘制结果。
`NativeGeometryDispatchTest` 的 8 项 Vulkan 测试全部通过，其中新增测试验证保存 native
handle 后切换 GL 绑定的 compute 写入仍使正确缓冲的快照失效，其他缓冲继续复用快照。
生产场景的回读次数、帧时间和画面正确性由下一轮同场景实测确认。
临时计时和调用栈日志仅保留在工作区。
