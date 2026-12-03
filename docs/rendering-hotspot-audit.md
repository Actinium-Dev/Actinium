# 热点调用链复核

更新于 2026-12-01。重复操作清理版本 `c69e3029` 已完成构建、检查和实例安装，新调用栈见本页末尾。下面保留调研起点 `b59b7b3b` 的 JFR 与字节码证据，以及 [原验证记录](rendering-optimization-validation.md) 中未覆盖的 GPU 输入。

## 正常路径的实际热点

GL 标量诊断窗口为 02:18:51～02:19:19，共 1882 个客户端 Java execution samples。下面的比例均为 Java CPU 样本比例，完整帧时间见验证记录。

| 位置 | 已确认的执行情况 | 对应处理 |
| --- | --- | --- |
| `EntityDataManager.getEntry`、`EntityDataMapImpl.get(int)` | 合计 255 个叶样本，13.55%；`getEntry` 和 Map 内部 getter 均已内联，`EntityDataEntries.get` 保留独立 JIT 编译调用 | 将注入入口直接连接 primitive 存储接口，去掉这处实际调用边界，保留唯一 Map 存储 |
| `ModelPartBatcher.modelTarget` | 41 个叶样本全部位于首次或失效后的 `layerFor`/`bindModelTarget`，其中 38 个在前者调用点，3 个在后者调用点 | 缩短目标首次绑定，绑定时确定记录方式；复用已存在的命中路径 |
| `RetainedTesrGroups.storeModel` | 37 个叶样本中，25 个位于 `material.shader()` 调用点，9 个位于 `addPackedCubes` 调用点；多 cube 策略条件为 1 个 | 将普通 FFP packed 输入直接分派到记录写入，避免每部件重新经过通用提交分支 |
| `PackedInstanceRecords.addCubes` | 47 个叶样本，已内联；每 cube 重新缩放六个静态 bounds | `PartTemplate` 已按 scale 缓存，可在捕获时保存缩放结果；每帧继续完成与当前 pose 的组合 |
| `ModelPartPose.apply` | inclusive 为 55 个样本，2.92%，包含 JOML 旋转子调用；零平移已有门控 | 优先保留现有零操作跳过；角度转换与两次非零平移作为后续数值简化项 |

metadata 的 83 个 `getEntry` 叶样本全部位于 BCI 18，即新增 `invokestatic EntityDataEntries.get` 调用点。172 个 primitive-get 叶样本中的 Map getter 为 `Inlined`，其所属独立编译方法为 `EntityDataEntries.get`。当前证据指向这处具体调用边界和数组读取，owner/world 条件的独立代价尚未分离。

现有录制没有 `CompilerInlining` 事件。后续核对必须取得该调用点的编译层级与拒绝内联原因，比较新的直接 primitive 接口调用是否消除独立方法边界。源码 helper 的数量与异常表长度分别记录，优化目标使用实际执行结果确定。

## 清理前的重复检查与状态处理

1. `GLStateManager.changeColor` 在一次改色调用内直接解析 `ctx()` 约 11～14 次，颜色不变时也有 5 次。每次查询都重新执行线程身份选择。入口应取得一次 `GLContextState`，比较、COW、字段写入、generation 和 dirty 更新复用该实例。issue #164 的颜色 clamp、reset sentinel 和 HUD alpha 规则继续执行。
2. `BooleanStateStack.setEnabled` 已持有 `cow.owner`，attrib depth、`beforeModify`、修改登记和底层 setter 仍再次查询当前 context。修改登记应使用所属 context，减少同次状态修改中的重复身份判断。
3. `queueScopedPart` 首个有效部件先执行 `checkModelSubmission`，进入 `resolveModelSubmission` 后再检查一次。模板缓存命中期间没有外部回调，可以共用一次结果；冷捕获会执行 builder 或 `ModelBox.render`，需要在回调完成后按其实际状态解析。
4. `localPoseBatch` 已检查 stream、shader、glint、Peel 和 replay 资格，`queueLocalPart` 仍逐部件复核同类状态。目标绑定与现有失效通知应持有该选择，逐部件只处理 pose 来源、几何和本部件条件。自定义 child 调用造成的状态变化继续触发现有重新解析。
5. `DeferredEntityOverlay.replay` 在 `popStateTo` 前先调用固定的 `depthMask(true)` 和 cull enable。`StateSet.BATCH` 已保存这两个状态，快照恢复时会再写一次。可以删除固定恢复，保留 `forceDepthMaskOff` 结束与快照恢复。当前混合场景没有该清理方法的独立叶样本，此项按 overlay 的实际调用量验收。

GLSM 的颜色和布尔状态重复查询适用于两个后端。overlay 的两次恢复、GPU source 稳定时多恢复未修改的 SSBO 槽位，属于明确的重复状态处理；它们的执行量分别按 API 调用、overlay entry 和 prepare 次数计量。

## GPU 路径的额外整理和传输

当前 GPU 输入统计中的 `691200B` 只覆盖 compact cube 的 part/reference 数据。额外的局部姿态上传由 `GpuModelPoseTransforms.uploadedBytes()` 单独累计，尚未接入原 pass 输出。

- root 为 64B；node 为 64B；depth order 每 node 为 4B。完整 source generation 的额外输入为 `64 × rootCount + 68 × nodeCount`。追加更新只上传新增尾部。
- GPU 每 node 输出 64B 矩阵；scatter 每个 local part 改写 48B 仿射 rows。这些 GPU 写入与 CPU 上传分别计量。
- local part 仍按 80B 保存和搬运，其中 48B rows 会由 GPU 覆盖。其有效动态属性和 pose 索引可独立组织为 32B 输入，后端分别决定直接读取矩阵或安排 scatter。
- `CompactCubeRecords` 向 reservation 复制每 part 的 80B，并生成每 cube 8B reference。SDL reservation 来自 transfer arena。`gpuCubeInputBytes == gpuCubeCopiedBytes` 对应这次 cube 输入上传，两项计数描述同一批数据；原记录中将整个 691200B 都描述成另一份 CPU retained 复制的表述已修正。

深度整理存在实际重复：`ModelPoseBatchImpl.appendNode` 已维护 parents、depths 和 depthSizes，`prepareOrder` 生成分组顺序；`ModelPoseDispatches.prepare` 又读取该顺序重建 nodeDepths，追加路径还从 native nodes 重新读取 parent、计算 depth 和组织 compact order。应由本地 builder 提供已维护的深度或新增范围顺序，外部 `ModelPoseSource` 继续使用通用整理入口。两个后端保留各自上传与命令组织。

SDL 每个 run 的 pose apply 都会 flush upload arena，并为 scatter 单独打开 compute pass。当前每 pass 两次 prepare。应先准备相邻合法 run 的上传范围，再统一提交并按数据依赖调度计算。GL 继续沿自己的 buffer range 和 barrier 组织。

稳定 source 的 GL/SDL apply 仍保存恢复五个 SSBO 槽位，而该分支只修改槽位 3、4。应只恢复实际修改的槽位。该工作量为每 pass 两次 prepare，优先级排在输入体积和重复深度整理之后。

## 保留的真实边界

客户端线程和世界判断负责服务端与 worker 的同步路径。Map 范围判断负责按需扩容数组及任意查询 ID。外部数值 API 的 root/parent 检查只在外部入口执行，标准 `addNode(ModelRenderer)` 已直接追加节点。

`EntityLighting.beginRenderer` 对同实体已有 scope 返回 `-1`，没有复制第二份光照状态。普通 renderer 选择只在主循环开启一次 scope。`TesrBrackets` 的主模型与 layer 范围保存各自材质；`BatchStateGuard` 的暂停计数阻止 flush 递归，display-list 暂停避免录入内部绘制。这些边界保留原行为。

可以继续减少调用方的 metadata 读取：光照缓存命中前仍先调用 `getEyeHeight`，会重复求年龄；默认名称的两个虚方法和动态光照的两个 flag 查询也会重复读相同参数。按已批准的激进兼容方向，优先评估在同一次实体光照 scope 内复用高度，以及按实际虚调用边界合并读取。动态回调改变该次计算输入时的行为变化必须明确记录。

`EntityDataMapImpl` 同时维护 occupied 位图和 null 哨兵。可以由现有位图区分缺失与 present-null，让数组保存真实 null，从热 getter 删除哨兵转换，同时保持完整 Map 集合语义。这是 metadata 热路径的小项。

## 原实施顺序

正常 GPU 数据关闭路径依次处理：metadata 的独立调用边界与调用方重复求值；GLSM 同次 API 的重复 context 查询；首次目标绑定与普通 packed 提交分派；静态 bounds 缩放复用。每项按对应栈和完整 renderer/帧时间验收。

可选 GPU 路径先补全 pose 上传和 CPU 整理统计，再统一 depth/order，减少 local part 输入及准备提交。GPU 批量缓存继续默认关闭。overlay 重复恢复、未改动 SSBO 恢复和 fence 重复 poll 按实际频次列在其后。

当前主要问题包括热路径中保留的具体调用边界、已确定状态的重复判断，以及 GPU 收集与输入布局的额外工作。后续验证须分别记录这些成本，避免将新增功能命中次数当作帧时间改善。

## 重复操作清理结果

清理包 `Actinium-beta-0.1.1-render-cleanup.jar` 的 SHA-256 为 `c69e30290f9d0c2b2e1651c7361533103351c680d82c9d39f96e4ab1038f1fcf`，已安装到 `outlands测试`。原 `b59b7b3b` 包保存在 `D:/gradle/actinium-hotpath-cleanup-20261201/final-install/`。本轮按文件修改，保留了集合修正与既有兼容实现。

已完成以下删除与复用：

- metadata 注入直接调用公开的 `EntityDataMap.get(int)`，移除两层静态转发；数组保存真实 null，由原 occupied 位图维护 presence，集合视图与迭代语义保持。
- `changeColor`、`clearCurrentColor` 在同次调用中复用 context 与颜色栈；布尔状态沿已有 owner 保存 COW、登记修改，并复用同次 cache 判定。
- 模板缓存命中的首部件共用一次资格检查，冷 builder 回调后按实际状态重新解析；local-pose 资格保存在目标 refresh，逐部件继续校验 pose 来源。已清空范围直接结束，`storeModel` 使用 group 构造时已有的 shaderEntry。
- overlay 删除快照恢复前固定设置 depth/cull 的操作，仍由 `StateSet.BATCH` 恢复入口值；颜色快照只读取一次。
- dispatch 删除第二份节点深度缓存。全量借用 source 顺序，本地增量借用原 depths，通用 source 从已有 depth order 筛选新增节点。
- 两后端稳定 source 只保存恢复实际修改的 SSBO 3、4，source 更新时删除一次槽 3 的重复绑定。程序、generic binding、范围绑定、buffer 内容和必要 barrier 保持正确。
- 桌面 GL 的 enable/disable 直接通过原本始终允许的能力门控，省去其无用的 clip 能力与 context 查询。GLES 继续使用原能力判定。

完整 `check build` 通过。主工程 2006 项、GTNHLib 22 项、SDL CPU 315 项、Java 25/26 Vector 各 10 项检查通过，主工程原有 4 项跳过；GL 64 项、Vulkan 30 项原生检查均通过。原生检查覆盖颜色 clamp/sentinel/COW、overlay 异常恢复、builder 回调变化、Peel/segment/外部 pose、全量/增量排序，以及两端真实 program/buffer 状态与像素或下载数据。SDL 稳定版本检查还使用恢复后的非零程序执行 compute，并下载数据核对结果。原始 XML 见 [测试归档](D:/gradle/actinium-hotpath-cleanup-20261201/test-results/)。

## 清理后的调用栈

新 GL 标量诊断使用同一混合场景副本、固定相机、90 秒暖机、30 秒采样，GPU 数据关闭，诊断、GPU timer 和 JFR 开启。分析窗口为 11:02:46～11:03:14，1962 个客户端 Java execution samples、117 个 native samples。实体主体、皮肤和阴影正常，每 pass 绘制 1273 个实体。原世界 hash 与设置均已恢复，保存后的副本附近为爬行者 568、村民 376、羊驼 330。

| 区间 | 诊断均值，ms/帧 | 包含关系 |
| --- | ---: | --- |
| CPU render | 4.906 | 包含实体循环与其余 render 工作 |
| 实体循环 | 4.287 | 包含逐实体 renderer 与最后批次提交 |
| 逐实体 renderer 调用 | 3.626 | 包含于实体循环 |
| GPU elapsed | 0.578 | 与 CPU 区间分别报告 |

各区间按日志中的实际 frame 数加权。该轮诊断的帧率约 160.60，另一次含 Arthas 的会话约 155.65，两轮均作为诊断数据归档，正式 FPS 对照仍使用其各自测试记录。

新 Java 叶样本中，`PackedInstanceRecords.addCubes` 为 75 个，3.82%；`modelTarget` 为 41 个，2.09%；`storeModel` 为 24 个，1.22%；`queueAndRecord` 为 35 个，1.78%。metadata 的 `getEntry` 为 75 个，3.82%，Map primitive getter 为 34 个，1.73%。Map getter 自身仍有独立 JIT 编译样本，当前注入调用已直接连接该 primitive 接口。原始栈及 frame type/BCI 见 [profile-analysis.txt](D:/gradle/actinium-hotpath-cleanup-20261201/profile-analysis.txt)，区间汇总见 [profile-metrics.json](D:/gradle/actinium-hotpath-cleanup-20261201/profile-metrics.json)。

新 JFR 还记录了 metadata 读锁栈。使用 [Arthas 技能](C:/Users/a1896/.codex/skills/arthas/SKILL.md) 在另一个诊断会话定点核对：EntityDataEntries 与 ClientRenderThread 为同一 LaunchClassLoader，客户端线程 ID 38 的三次观测均为 owner 相同、客户端世界、直读返回 true；3 秒的 false-return 过滤未命中。增强已按类 reset，服务端口已关闭。JFR 样本与该增强后的观察窗口分别保留，客户端、worker 和服务端同步边界继续按原规则执行。记录见本轮目录的 `arthas-*.json`。

## 剩余优化目标

1. **cube 静态输入准备。** `PackedInstanceRecords.addCubes → CubeParams.writeRows` 每个 cube 每帧仍执行六次 `min/span × scale`，同时重复读取同一部件 pose 的 12 个分量。现有 `PartTemplate` 已按 scale 捕获，适合保存缩放后的六个边界值。原始 cube 单位继续供 GPU descriptor 使用，验证需覆盖零/负 scale、镜像和膨胀 cube，并逐字节比较现有 packed 结果。
2. **光照查询输入复用。** 同一光照 scope 的缓存命中前仍调用 `getEyeHeight`，村民会继续读取年龄 metadata。固定该 scope 的眼高可以减少读取；当前测试要求回调内眼高变化立即生效，采用此方案时变化将从下一次 scope 生效。世界、位置、天空衰减与每次动态光照合并继续按原入口执行。
3. **装备遍历分配。** `DynamicLightRules.equipmentLuminance` 的两次 Iterable 遍历，在旧 B59 分配观测中约产生 1.70 MiB/s 的 iterator 权重。可改为六个标准槽的虚调用，直接复用库存；扩展 Iterable 增加非标准装备槽的模组需使用对应槽入口。stack/NBT、handler、水敏感和资源重载仍按每次实际采样计算，已有 `LightTracker` 已控制采样周期。

首次 `layerFor`/`groupFor` 仍位于新样本中，现有 8 项/4 项 recent cache 与本次 ModelTarget 已在复用。后续先核对首次绑定中的字段比较与 group 访问，再决定是否调整查询顺序。GPU local part 的 80B 输入、额外 pose 上传与按 run 提交继续作为独立结构候选，当前清理保持原数据格式和默认关闭配置。


## 四项热点处理与 metadata 锁核对

`ShaderRegressionDebug` 在类初始化时读取一次 `actinium.glDebug`，GUI bridge 仍逐次读取当前设置。`IrisDebugOptions` 已处理 bridge 尚未注册的情况，查询直接返回 bridge 结果。模型姿态将父矩阵复制和首个平移合为一次写入，保留 offset、pivot、旋转顺序、负 scale 与投影矩阵行为。五邻点采光复用中心区块，内部采样只定位一次 Chunk，在 x/z 均跨边界的测试中定位中心与两个相邻 Chunk。模型目标绑定时保存普通模板与 atlas 模板能力，多 cube 输入选择仍按当前 mesh/run 数与字节成本决定。

`EntityDataManager.getEntry` 的读锁覆盖 entries 查询，与 `setEntry` 插入、`setEntryValues` 批量更新所持写锁配对。注册和迭代期间的容器结构由该锁保护。`get` 在读锁释放后才读取 `DataEntry.value`，普通 `set` 的 value、dirty 和通知处理发生在查询之外；`DataEntry.value` 与 dirty 均为普通字段。客户端 `handleEntityMetadata` 与 `handleSpawnMob` 先执行 `PacketThreadUtil.checkThreadAndEnqueue`，在客户端主线程应用同步数据。

本轮在同一混合实体存档副本中使用 [Arthas 技能](C:/Users/a1896/.codex/skills/arthas/SKILL.md) 核对实际加载字节码。客户端线程的五次 `getEntry` trace 均依次调用 `canReadDirect`、`DataParameter.getId` 与 `Int2ObjectMap.get`。村民的三次条件观测均为客户端世界与已注册客户端线程，返回 true。按同一客户端线程过滤的 false-return 观察持续 8 秒，命中数为零。实际字节码保留原错误报告和其余调用方的锁路径。记录保存在 [诊断目录](D:/gradle/actinium-four-hotspots-20261201/)，`arthas-getentry-trace.json`、`arthas-gate-false.json`、`runtime-EntityDataManager.java` 分别记录实际子调用、条件观测和加载后源码。

全局移除锁会改变注册、批量更新及其他线程访问之间的同步。当前标准客户端渲染已在 `getEntry` 入口执行原始整数查询并返回，省去读锁和 boxed lookup。四项修改前的已有 JFR（`scoped-input-final-cpu-profile-gl/client.jfr`，20:08:50 至 20:09:32）中，客户端线程的 `getEntry` 376 个帧与 `get` 373 个帧均标记为 Inlined。若在 `get(DataParameter)` 另设直读入口，还需执行相同线程及 world 判定，并保留查找异常报告，其额外收益需要单独测量。

两类增强均已 reset，诊断服务端口关闭，实例配置、JAR 与原存档校验恢复。该会话与原生测试并行，且使用 Arthas 增强，归档中已标记为诊断会话。


四项处理后的 `check build` 通过。主工程 2002 项测试、4 项既有跳过，GTNHLib 22 项和 SDL CPU 315 项均无失败。主模型 GL 集成测试 6 项通过，覆盖颜色、深度、冷模板回调与自定义子部件。最终分发 JAR 的 SHA-256 为 `19570b7ebae7c851f2c773452f6d6e6bc9dad25f8bf720401b92c246608558d0`，构建记录见 [最终构建日志](D:/gradle/actinium-hotpath-cleanup-20261201/four-hotspots-release-check-build.log)。本轮未建立四项修改的独立帧率 A/B 结果。


## 最新包的客户端连续对照

OpenGL、Java 25 标量、GPU 模型数据关闭，计时调试、JFR 和 GPU timer 关闭。两次均使用同一压测存档副本来源，1920×1051、固定相机，预热 90 秒后采样 45 秒。对照包为上次正式测试的 `25324df2`，最新包为 `19570b7e`，两包差异包含 fastutil metadata 存储替换及四项热点处理。

| 指标 | 对照包 | 最新包 |
| --- | ---: | ---: |
| 平均 FPS | 165.22 | 180.99 |
| 平均帧时间，ms | 6.053 | 5.525 |
| P95，ms | 9.601 | 8.788 |
| P99，ms | 11.973 | 9.694 |

本轮平均帧时间减少 0.527 ms（8.71%），平均 FPS 增加 9.54%。最新包截图中爬行者、村民和羊驼的主体与材质可见，采样阶段未记录渲染错误。两轮存档源 hash、配置和固定相机一致，退出后原存档、实例 JAR 与配置均校验恢复。记录见 [对照包结果](D:/gradle/actinium-hotpath-cleanup-20261201/four-hotspots-ab-control-gl/frame-summary.json)、[最新包结果](D:/gradle/actinium-hotpath-cleanup-20261201/four-hotspots-ab-candidate-gl/frame-summary.json) 与 [截图](D:/gradle/actinium-hotpath-cleanup-20261201/four-hotspots-ab-candidate-gl/scene.png)。


## Atlas、名字牌与阴影记录处理

实体 atlas 在已有 Entry 中保存成功驻留时的纹理变更标记、删除计数与 PBR 状态。混合实体切换纹理时复用有效 slot，跳过 TextureInfo 查询与资格重算。资格检查失败时清除有效标记，避免过滤改变后的旧 slot 再次进入快速路径。atlas 的纹理管理器在构造时提供，原生测试使用独立 TextureManager 验证交替查询、过滤改变与尺寸重传。

RenderLiving 的默认名字牌判断先执行强制显示与准星指向条件，通过后再调用父类队伍和可见性判断。RenderLivingBase 外层 Specials.Pre/Post 仍由原方法执行。普通未指向实体省去自定义名字和父类资格查询，子类自行覆写 canRenderName 的行为仍由子类执行。

ShadowInstanceStream 按记录数保存三个缓冲的容量，仅在扩容时设置 ByteBuffer position 并复制有效数据。逐记录写入使用绝对偏移，上传按实际记录数确定范围。GPU 阴影投影改为 performance.enableGpuShadowProjection 独立选项，默认关闭，GUI 中可调整。后端顶点 storage 能力和当前 shader 变体继续决定能否实际启用。

最终 check build 通过。主工程 2003 项测试含 4 项既有跳过，GTNHLib 22 项、SDL CPU 315 项均无失败，12 项原生 GL 测试全部通过，其中阴影增长与复用用例执行像素对照。分发包 SHA-256 为 6196e88c6e1d1f2c48f7ce5363c74f8bcaa7cbfa41a18d849c536bfe133865c0。记录见 D:/gradle/actinium-four-hotspots-20261201/atlas-name-shadow-final.log 与 atlas-name-shadow-validation.json。

客户端对照首次启动被 LunaLauncher 数据目录锁阻止。脚本已恢复实例 JAR、配置和原存档，当前安装包 SHA-256 仍为 6c590b455febe70c6a48c5326850a9d1f7a007342f633a32a484ad021a47be98。GL 新旧包与 GL/Vulkan 阴影投影对照等待释放启动器锁后执行。
