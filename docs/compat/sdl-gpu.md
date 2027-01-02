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

## 地形淡入

修复前，SDL GPU 的 Vulkan 驱动下同时开启雾效和区块淡入时，部分地表在淡入结束后仍显示为纯雾色。异常位置沿 X、Z 轴每隔 128 格重复。每个 `8×4×8` 区域中，受影响的是局部坐标 `x=7、z=6 或 7` 的全部区块段，以及 `x=7、z=5、y=2 或 3` 的两个区块段。

SDL 3.4.14 的 Vulkan 驱动为每个顶点 uniform 绑定提供 4096 字节。两个矩阵、雾形状和区域偏移占用前 160 字节。`std140` 下的 `float[256]` 步长为 16 字节，编号 246 的进度从偏移 4096 开始。实测编号 246 至 255 读到零，片元着色器因此将地形 RGB 替换为雾色。改用 `vec4[64]` 后，整个顶点 uniform 块占 1184 字节。

2026-12-19，Windows 11、Java 25、SDL 3.4.14、Vulkan、RTX 4060 Laptop GPU。在 `47ec68b1` 上给所有区块段上传完成进度，离屏读回有 10 段显示为雾色。修复后，普通和紧凑顶点格式均正确显示全部 256 段，逐段设置不同进度时颜色也与预期一致。游戏内复测时关闭光影包、保留雾效，将区块淡入时长设为 500 毫秒，重载后从高处检查山地与河面，再将时长设为 0 毫秒对照。

## macOS Metal 呈现

[Angelica #2402](https://github.com/GTNewHorizons/Angelica/pull/2402) 修复旧 SDL 上的呈现卡死。SDL 3.4.18 之前，Metal 在释放 fence 的任一引用时都会清除其命令缓冲。命令提交清理与交换链获取可能仍在访问该 fence。Actinium 让呈现提交保留自己的引用，等交换链允许复用帧槽后，先提交一个空命令缓冲处理已完成的提交，再获取纹理并释放旧引用。获取失败或跳过呈现时，保留该引用供后续处理。设备的显式 fence 释放、空闲等待与交换链参数修改复用提交锁。

自动化验证覆盖版本判断、按交换链顺序释放、跳过呈现后再次获取及退出时释放。Windows Vulkan 另通过 30 项原生缓冲上传和计算图像测试。macOS 实测使用 SDL GPU 的 Metal 驱动与 SDL 3.4.6 至 3.4.17，在日志确认 `presentFenceWorkaround=true`。用 1 帧和多帧队列分别进入世界，切换垂直同步和全屏，最小化后恢复窗口，再退出游戏，检查每次恢复呈现以及退出是否卡住。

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

## 几何索引组装性能（2026-12-05）

用户在上述实例关闭 GLDEBUG 后再次运行两个光影包，启动日志确认 Vulkan 设备
`debug=false`。ITT3.2 的 17:19:24～17:20:08 区间共 437 帧，平均帧耗时
100.67 ms，CPU 索引组装耗时 19.62 ms/帧；Eclipse 的 17:18:55～17:19:17
区间共 194 帧，分别为 118.31 ms 和 21.59 ms。两个区间的 geometry draw 数量
分别约为 1221 和 1393 次/帧。视角与可见区块数量会变化，统计排除了光影加载和退出窗口。

`GeometryPrimitives.indexed` 原来为每次 draw 新建默认容量的哈希表和顶点数组，
逐索引去重。区块共享索引的顶点编号集中，大量 draw 重复支付哈希查找与扩容成本。
现在先读取本次索引并计算非 restart 索引的范围；范围长度不超过索引数量时使用
直接寻址数组记录首次出现的顶点编号，其余输入使用哈希表。顶点输出保持首次遇到的
顺序，restart 在加入 baseVertex 前判断，每段图元独立组装，未组成完整图元的顶点
继续保留，供顶点阶段执行。范围计算使用 long，避免 32 位索引跨度溢出。

本机临时基准以区块四边形的三角形索引为输入，每轮组装 1200 个 draw，预热后
交替测量旧实现、预分配哈希表和直接寻址实现。每个 draw 含 128 个四边形时，
旧实现与直接寻址实现的耗时中位数为 7.97 ms 和 3.22 ms；含 1024 个四边形时
为 76.77 ms 和 26.75 ms。这些结果对应 CPU 索引组装。

逻辑测试覆盖三种索引宽度、字节序、非零 buffer position、restart、稀疏无符号
索引、baseVertex 溢出以及不完整图元。临时差分测试遍历 11 种图元拓扑，
以固定随机种子比较新旧实现的 6600 组输入，顶点表和图元编号全部一致。
临时基准、差分对照源码与性能探针保留在本地，不纳入提交。

Vulkan `NativeBufferOrderTest` 40 项、`NativeGeometryDispatchTest` 7 项全部通过；
`build --no-daemon --no-parallel --max-workers=1`（含 `check`）通过。实测包基于
`486639fd7` 加本改动及临时计时，SHA-256 为
`83540A0329BAF46246BF7411D419DEBE2449DA97D0DD489A4D32E8D50D4AE767`，
用户确认显示恢复正常，帧率仍只有十几帧。17:46:05～17:46:35 的 ITT3.2
区间共 279 帧，平均帧耗时 109.65 ms，索引组装 5.60 ms/帧，geometry draw
约 1639 次/帧；17:46:42～17:46:57 的 Eclipse 区间共 196 帧，分别为
79.70 ms、4.45 ms 和 1117 次/帧。两轮视角及绘制数量不同，索引组装的
每次 draw 平均耗时分别从 16.07、15.50 微秒降至 3.41、3.99 微秒。
本轮 GPU fence 等待仍占 31.96、27.50 ms/帧，对应约 26、21 次同步回读。
ITT3.2 的 compute 绑定另占 16.03 ms/帧，继续跟踪这些开销。

## Compute 采样器类型解析（2026-12-05）

`ComputeBinder.bindComputeSamplers` 在每次 compute pass 绑定采样器时调用
`IntegerSampledImages.signedBindings`，遍历完整 SPIR-V 并分配五个按 ID 上界
长度创建的数组。即使程序没有整数采样器也会执行。本轮 ITT3.2 每帧约
1639 次几何 draw，每次分别执行顶点和几何 compute 阶段。

本机从实例缓存提取两份 50344、45424 字节的 compute 模块，预热后各做
1200 次类型解析，耗时中位数分别为 8.14、7.76 ms，两份结果均为零。
现在在程序链接并完成 SDL binding 重映射后计算掩码；每次绑定直接读取
该可执行程序的字段。重新链接重新计算，未使用整数采样器时直接记录零。

Vulkan `NativeComputeImagesTest` 21 项及 `NativeGeometryDispatchTest` 7 项通过。
新增测试对同一个程序依次链接有符号整数、无符号整数、浮点采样器，验证
类型掩码刷新及 GPU 输出值。串行完整 `build`（含 `check`）通过，耗时
3 分 12 秒。临时性能探针和缓存模块重放基准保留在本地工作区。

用户于 18:31～18:32 完成生产实例实测。ITT3.2 的 18:31:50～18:32:04
区间共 198 帧，平均帧耗时 73.02 ms，compute 绑定总耗时 4.29 ms/帧，
geometry draw 约 1217 次/帧；上一轮对应值为 109.65 ms、18.33 ms、
1639 次/帧。Eclipse 的 18:31:26～18:31:45 区间共 244 帧，分别为
79.45 ms、5.73 ms、1219 次/帧；上一轮为 79.70 ms、5.47 ms、1117 次/帧。
两轮绘制数量不同。光影加载后的日志没有 ERROR，实体与手持物品显示
等待用户确认。

本轮间接命令回读总耗时分别为 30.73、36.32 ms/帧，其中 fence 等待
24.74、29.69 ms/帧。完整回读栈中 9583 次来自
`GpuTerrainCuller.drawRegionRange`，42 次来自阴影统计。实例以同一测试包
将地形裁剪从 `COMPUTE` 切到 `CPU_ONLY`，用于下一轮单变量对照。

## 动态顶点上传与绘制耗时（2027-01-02）

`BufferBuilder` 每次写入持久映射缓冲后紧接着绘制，SDL GPU 为复制新数据频繁结束
Render Pass。现在独立顶点范围直接写入 `UploadArena`，在提交绘制命令前批量上传。
缓冲绕回时必须重新绑定 VBO，否则后续绘制可能读取旧数据。帧内自动提交前也必须
先提交顶点和常量属性上传，否则达到上传阈值时可能绘制出黑色像素。

共享同一 GL binding 的顶点属性共用一个 SDL 槽位，各自保留格式和相对偏移。
采样器无需调整纹理用途且没有活跃的采样视图时，跳过重复的纹理槽位遍历。

用户在 Windows、RTX 5070 Laptop GPU 上复测并确认帧率提升。游戏视距 12 区块，
DH 视距 64 区块，关闭光影和垂直同步。每份 Tracy 采样取连续 24 秒，按区间内
开始的 `frame` 数计算 FPS。表中耗时为对应 CPU 阶段的累计时间除以帧数。

| 采样与后端 | 采样区间 | 帧数 | FPS | 世界渲染（ms/帧） | BufferBuilder 上传与绘制（ms/帧） |
| --- | --- | ---: | ---: | ---: | ---: |
| `001` SDL GPU/Vulkan 优化前 | 24 至 48 秒 | 2493 | 103.9 | 7.442 | 0.846 |
| `003` SDL GPU/Vulkan 优化后 | 35 至 59 秒 | 2966 | 123.6 | 6.539 | 0.504 |
| `002` OpenGL | 92 至 116 秒 | 5968 | 248.7 | 2.305 | 0.025 |

SDL GPU 的平均帧率提高 19.0%。两个区间各有 24 个计数器采样点，
`SDL_COPY_PASSES` 均值从 8.29 降至 1.00，`SDL_PASS_END_COPY` 从 8.29 降至 1.04，
`SDL_PERSISTENT_DRAINS` 从 8.42 降至 0.13。包含 DH 的首个 SOLID 阶段仍耗时
4.726 ms/帧，OpenGL 为 1.554 ms/帧。

`check`、117 项 Vulkan 测试和 6 项 GL 集成测试通过。像素回读覆盖顶点缓冲绕回、
自动提交以及常量属性与顶点数组之间的切换。

## 逐次切换采样纹理（2027-01-02）

DH 3.5.0 绘制地形时会切换纹理单元 4 上的 `uQuadRecords`。这些纹理只有一层，
显式设置的 `GL_TEXTURE_MAX_LEVEL = 0` 会触发重复的采样视图查询。Vulkan 现在
对单级普通纹理跳过范围计算，保留深度模板纹理的视图检查。同一着色器阶段只需
重新绑定从首个变化槽位到最后一个变化槽位的连续范围。

离屏模拟连续切换记录纹理并读取模型表时，绘制线程每次调用的分配量由约 178 字节
降至 38 字节。`check` 和 276 项 Vulkan 测试通过，包括在同一 Render Pass 中更换
顶点与片元着色器共用的纹理后同时回读两个像素。

用户复测确认帧率变化不大。`004` 的第 74 至 98 秒共 2856 帧，平均 119.0 FPS，
首个 SOLID 阶段耗时 4.949 ms/帧。同期每帧 `BufferBuilder` 绘制次数为 10.19，
`003` 对照区间为 8.38。两次实测的绘制负载有差异。

## 连续缓冲上传与分批纹理更新（2027-01-02）

SDL GPU 为每次流式写入单独记录一条复制命令。现在同一缓冲的源范围和目标范围
都连续时合并上传。遇到对齐间隙、切换目标或提交命令缓冲时，先记录待处理的复制。
需要 `cycle` 的写入必须立即执行，让随后录制的绘制绑定正确的存储。仅切换索引
缓冲时复用已有的顶点缓冲绑定。

DH 3.5.0 分批上传 RGBA16 记录纹理时，源缓冲会保留后续批次的数据。
`ColorUpload` 原先要求剩余字节数恰好等于本批大小，否则会逐像素转换。
现在布局匹配时只复制本批数据，有行间或切片填充时按行复制。直接加载打包后的
Jar，交替测试两次 1024 × 32 的 RGBA16 上传准备，耗时中位数从
205.7 至 311.8 μs 降至 4.1 至 4.5 μs。

两份 Tracy 录制均取第 74 至 98 秒，使用 SDL GPU/Vulkan，开启 Vulkan 验证。

| 采样 | 帧数 | FPS | P99 帧耗时 | 世界渲染 | 包含 DH 的首个 SOLID | BufferBuilder 上传与绘制 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `004` | 2856 | 119.0 | 12.77 ms | 6.808 ms/帧 | 4.949 ms/帧 | 0.596 ms/帧 |
| `005` | 3257 | 135.7 | 10.84 ms | 5.856 ms/帧 | 4.415 ms/帧 | 0.485 ms/帧 |

每帧 `BufferBuilder` 绘制次数从 10.19 降至 9.36，单次上传均值从 23.16 μs
降至 18.77 μs。`SDL_BATCH_BREAK_SAMPLER` 的 24 个采样点均值从 276.25 降至
260.71。两次录制的绘制负载不同。对齐同一时间段的客户端线程 JFR 后，
`ColorUpload.convert` 的执行采样从 8 个降至 0 个。`005` 中
`GlDhTerrainShaderProgram.render` 的 287 个执行和原生采样里，257 个位于
`SDL_DrawGPUIndexedPrimitives`。

`check` 和 194 项 Vulkan 测试通过。调整连续纹理复制后复跑了其中 27 项纹理测试，
全部通过。GPU 回读覆盖缓冲环绕、对齐间隙及共用顶点缓冲时的索引切换。

## DH 3.5.0 地形记录纹理共享（2027-01-02）

DH 原生地形渲染器为每个 VBO 分配一张 RGBA16 记录纹理，连续绘制时频繁切换
采样器绑定。现在同一张 1024 × 1024 纹理可以存放多个 VBO 的记录。每个四边形
占四个 texel，起点按四个 texel 对齐。绘制时把起点作为 `baseVertex`，DH 着色器
仍用 `gl_VertexID` 的低两位选择顶点，其余位定位记录。绘制顺序和事件顺序保持不变。
释放 VBO 时归还对应区间，最后一个区间释放时删除整张纹理。

该路径要求桌面 OpenGL 3.2 及以上，或支持将 `baseVertex` 计入顶点编号的 SDL GPU
后端。Actinium 光影管线使用顶点属性格式，继续使用原有的顶点缓冲。

`006` 在第 81.85 秒结束世界渲染。两份 Tracy 均取第 60 至 80 秒，使用
SDL GPU/Vulkan 并开启验证层。按区间内开始的 `frame` 数计算 FPS。

| 采样 | 帧数 | FPS | P99 帧耗时 | 世界渲染 | 包含 DH 的首个 SOLID | SDL 提交 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `005` | 2670 | 133.50 | 10.61 ms | 5.966 ms/帧 | 4.489 ms/帧 | 0.238 ms/帧 |
| `006` | 3065 | 153.25 | 9.28 ms | 5.341 ms/帧 | 3.957 ms/帧 | 0.104 ms/帧 |

`006` 第 60.58 至 79.64 秒的 2924 帧内，DH 共绘制 645272 次，实际绑定
411042 次，跨页 402270 次，36.3% 的绘制复用了当前绑定。记录纹理占用
19 至 20 页，退出世界后页数与容量归零。两次录制的 `SDL_BATCH_BREAK_SAMPLER`
采样均值从 257.75 降至 195.65，`BufferBuilder` 每帧绘制次数从 9 降至 8。

`check`、13 项 OpenGL 集成测试和 140 项 Vulkan 测试通过。打包后的四个
Mixin 在 DH 3.5.0 上通过注入和字节码检查。OpenGL 与 Vulkan 离屏回读覆盖
16 位索引配合超过 65535 的基准顶点、跨行上传和同帧释放后复用。

## 通用纹理采样与顶点上传（2027-01-02）

SDL GPU 在采样器绑定不变时仍逐槽检查纹理视图，单级普通纹理也会进入同步查询。
现在只对多级纹理和深度模板纹理执行完整检查。流式顶点上传仍逐次通知缓冲写入，
仅在首次写入、回绕或重置后首次写入时因存储轮转使顶点绑定失效。
两个后端的 BufferBuilder 备用上传路径都省去一次重复绑定。LWJGL2 和 LWJGL3
仅在深度剥离或深度捕获需要重放时为普通绘制创建回调。

`007` 在第 61.47 秒结束世界渲染。两次录制均使用 SDL GPU/Vulkan 并开启验证层。
下表按区间内开始的 `frame` 数计算 FPS，另列各区间的后半段。

| 采样 | 区间（秒） | FPS | P99 帧耗时 | 世界渲染 | BufferBuilder 绘制和上传 |
| --- | --- | ---: | ---: | ---: | ---: |
| `006` | 60 至 80 | 153.25 | 9.278 ms | 5.341 ms/帧 | 0.411 ms/帧 |
| `007` | 40 至 60 | 148.50 | 9.469 ms | 5.440 ms/帧 | 0.423 ms/帧 |
| `006` | 70 至 80 | 153.30 | 9.966 ms | 5.355 ms/帧 | 0.409 ms/帧 |
| `007` | 50 至 60 | 154.40 | 8.838 ms | 5.238 ms/帧 | 0.411 ms/帧 |

两个 20 秒区间的区块上传计数分别增加 8 和 59，后半段帧率相近。
离屏测试中，复用单级纹理时 SDL GPU 的索引绘制每次 Java 分配从 32.4 字节
降至 0.7 字节。`check`、43 项 OpenGL 集成测试、8 项强制备用上传测试和
188 项 Vulkan 测试通过。

## 非索引间接绘制与顶点属性上传（2027-01-02）

SDL GPU 原先将非索引间接命令读回 CPU，再逐条绘制。Vulkan 设备支持
`multiDrawIndirect` 和 `drawIndirectFirstInstance` 时，可直接从间接缓冲读取命令。
连续的 16 字节命令一次提交，其他步长按偏移逐条提交并更新绘制编号。几何着色器、
顶点写入重放和逻辑运算沿用原路径。着色器同时使用 `gl_InstanceID` 和
`gl_BaseInstanceARB` 时，统一使用一个 SPIR-V `BaseInstance` 输入。

顶点数组提供属性或着色器忽略属性时，SDL GPU 延后上传该属性的默认值。
纹理缓冲参数复用暂存数组，仅标记读取参数的着色器阶段需要更新。
OpenGL 和 SDL GPU 共用的地形裁剪代码仅在手动采集期间记录区块绘制范围。

两次 Tracy 录制均使用 SDL GPU/Vulkan 并开启验证层。按区间内开始的
`frame` 数计算 FPS。两个 20 秒区间的区块上传计数分别增加 59 和 14，
后半段均增加 7。

| 采样 | 区间（秒） | FPS | P99 帧耗时 | 世界渲染 | BufferBuilder 绘制和上传 |
| --- | --- | ---: | ---: | ---: | ---: |
| `007` | 40 至 60 | 148.50 | 9.469 ms | 5.440 ms/帧 | 0.423 ms/帧 |
| `008` | 28 至 48 | 162.10 | 8.383 ms | 4.979 ms/帧 | 0.399 ms/帧 |
| `007` | 50 至 60 | 154.40 | 8.838 ms | 5.238 ms/帧 | 0.411 ms/帧 |
| `008` | 38 至 48 | 163.80 | 8.190 ms | 4.932 ms/帧 | 0.394 ms/帧 |

后半段每帧状态应用均为 287 次，uniform 上传从 305 次降至 292 次。
两次录制的 DH 记录纹理分别占用 19 和 18 页，每帧绑定分别为 141 和 112 次。
两个 20 秒区间的 JFR 均未采到非索引 MDI。离屏测试中，GPU 生成 128 条
紧密排列的命令后，开启验证层时每批 CPU 提交耗时中位数从 1295.60 μs
降至 46.55 μs。

`check`、46 项 OpenGL 集成测试和 245 项 Vulkan 测试通过。生产包开启
Vulkan 验证层后复测 25 项，覆盖间接绘制、缓冲写入顺序、纹理缓冲和顶点输入。

## 跨复制通道复用纹理上传缓冲（2027-01-02）

FCL 在 Android 16、Adreno 750、SDL 3.4.12 Vulkan 上运行 `3f91f1206` 时，
进入主世界的两秒内系统可用内存减少约 2.99 GiB。随后 KGSL 申请 64 MiB，
仅分配到 10,828 KiB。4096×4096 图集在此前约 31 秒已创建。
[SDL 的 Vulkan 分配器](https://github.com/libsdl-org/SDL/blob/release-3.4.12/src/gpu/vulkan/SDL_gpu_vulkan.c#L1930-L1949)
在需要为超过 2 MiB 的非专用资源分配新页时按 64 MiB 向上取整。
内核记录缺少资源类型，触发这次分配的具体资源仍待确认。

`ResourceManager` 原先在每次提交内联纹理上传批次时，将整个 4 MiB 传输段
放入延迟回收队列。单帧内频繁结束复制通道时，即使每次只写一个像素，
也会持续申请新段。现在同一上下文按 16 字节对齐向段内未使用的区域追加写入。
剩余空间不足时先记录待处理的复制命令，再交由 SDL 释放旧段。每批只计入
本批使用的字节，线程退出时释放最后一段。

桌面 Vulkan 离屏测试将 64 次单像素上传分别放在独立复制通道中。
传输段申请总容量从 256 MiB 降至 4 MiB，回读像素一致。`check` 和 120 项
Vulkan 定向测试通过。Vulkan 与 D3D12 均通过连续 6 帧、每帧 97 个非对齐
条带的像素回读和字节计数检查。Adreno 750 进入主世界时的内存峰值待真机复测。
