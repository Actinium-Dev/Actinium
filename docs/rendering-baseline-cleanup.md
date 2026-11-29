# 0.1.1 批处理实验清理记录

日期：2026-11-29。基线为已提交的 `beta-0.1.1`，提交 `140749f91e83cb116ac5033e9d4997cb67cb75a5`。用户要求逐项清理未提交的批处理性能实验，保留集合修正和独立兼容修复。

## 实现范围

实体与 TESR 恢复基线的模板、CUBE、atlas、retained group 和实例上传/绘制流程；移除 source/writer、revision 扫描、额外模型路由和新批处理生命周期。原有 `performance.enableEntityBatching` 配置与已提交的 FastTESR 阴影修复继续生效。

OpenGL 移除共同批处理执行器、额外状态快照、host/stream 检查、FFP BATCH/font-mask 变体和 Iris 新 pass provider。`BatchStateGuard` 恢复基线的 flush、drawFlush、suspend/resume 和状态变化处理。

SDL-GPU/Vulkan 移除新增 native batch pipeline、preparation queue、worker 录制、completion gate、资源等待和专属 compute shader。后端沿用 0.1.1 的 frame、compute、资源上传和管线提交。

物品恢复显示列表与原模板缓存流程，字体恢复原字符解析和 VBO 绘制。移除新增物品 source cache、字体 layout/width cache、GUI collector、Gecko producer、字体 owner adapters、共同 API/core 子项目及其专属配置、测试和旧实验报告。

提交前复核又清除 `VertexFormat(boolean, VertexFormatElement...)` 及其专属测试。该入口只服务已取消的 private stream 布局，当前生产路径使用原 varargs 构造器并登记默认格式。

保留以下独立修改：

- fastutil 集合、枚举数组复用、primitive iterator，以及对应的集合行为修正。
- Pulsar 动态 RGB/顶点处理、Celeritas Extra 动态 LOD 缓存判定、Unicode 字形资源重载及读取检查。
- OpenGL program/FBO/PBO 恢复、TexEnv 录制与值保存、drawable 初始 viewport/scissor。
- SDL 多颜色附件部分清除、窗口归属校验与关闭清理。
- ShadowFastTESR 测试夹具复用及其状态重置。

上一轮按文件和 hunk 完成清理，保留了清理前已存在的 HEAD 文件，并对 GTNHLib、Celeritas 与集合审计文档的 454 个保护文件核对 SHA-256。提交前重新审查当前源码和暂存区，确认取消的实验文件与接线已经清除，再按当前输入运行完整检查。运行生成的 `config/actinium-options.json` 排除提交。

集合复核同时修正 `APIUtil.apiClassTokens` 的缺席键语义：外部 `Int2ObjectMap` 设置非空 `defaultReturnValue()` 时，缺席键继续按 `Map.get(Object)` 返回 null；已有且等于默认值的别名继续拼接。行为测试先复现 `missing|TOKEN`，再验证修复后的 token 名称和原别名保留。

## 构建修复

原始 JAR 改写入 `build/intermediates/unmapped`，最终分发路径由 `downgradeJar` 独占，manifest 在配置阶段提供版本。Maven 的 `apiElements/runtimeElements` 指向最终 JAR。

SDL 编译依赖提取时排除 LWJGLX 文件，避免其旧 OpenGL 类型覆盖所需绑定。字节码降级分析同时使用 compile/runtime classpath，以解析独立兼容代码引用的 compile-only 类型。LWJGLX 的 `PointerWrapper` 继承 `org.lwjgl3.system.Pointer`，该类型由启动器的运行时重定位提供；构建从官方 LWJGL Java 绑定生成重定位元数据，仅供降级分析使用。

CPU 配置测试使用 D 盘 Gradle 用户目录中的 checkout 隔离目录，避免 F 盘 ReFS 原子文件替换触发 `AccessDeniedException`。架构测试用 ASM 检查根项目与六个内嵌模块的真实类型引用和归属。

## 验证结果

最终 `check build` 成功，字节码降级分析中的缺失类型错误已消除。结果及产物校验值见 [验证数据](compat/rendering-baseline-cleanup-validation.json)。

| 检查 | 用例数 | 失败 | 跳过 |
| --- | ---: | ---: | ---: |
| 根项目 CPU 测试 | 1763 | 0 | 4 |
| GTNHLib CPU 测试 | 22 | 0 | 0 |
| SDL-GPU CPU 测试 | 304 | 0 | 0 |
| OpenGL 原生回归 | 451 | 0 | 0 |
| Vulkan 设备、上传和绘制回读 | 9 | 0 | 0 |

提交前完整执行 OpenGL 451 项与 Vulkan 9 项回归。补齐 `VertexFormat` 清理和 `APIUtil` 语义修复后，再运行 `check build`，复测 FFP、模型捕获、retained group、显示列表缓存和 Vulkan 绘制。OpenGL 结果由全套结果与这些定点复测合并，四项 CPU 跳过用例的完整名称保存在验证数据中。

Vulkan 实际设备为 NVIDIA GeForce RTX 4060 Laptop GPU，驱动 566.26，SDL 3.4.14；测试日志记录 `driver=vulkan`。分发 JAR 的加载、shader 依赖和归档结构检查通过，归档中没有重复条目、取消的批处理类和仅供分析的 LWJGL 元数据。

完整检查命令：

```text
./gradlew -Pversion=beta-0.1.1-baseline-cleanup check build glIntegrationTest :sdl-gpu:gpuTest -PsdlGpuTestDriver=vulkan --no-build-cache --no-daemon
```

最终构建、格式与模型定点复测、Vulkan 验证命令：

```text
./gradlew -Pversion=beta-0.1.1-baseline-cleanup check build glIntegrationTest --tests "*Ffp*" --tests "*ModelPartCaptureGLTest" --tests "*RetainedTesrGroupsGLTest" --tests "*FastLitItemDisplayListCacheGLTest" :sdl-gpu:gpuTest -PsdlGpuTestDriver=vulkan --no-build-cache --no-daemon
```

产物：`build/libs/Actinium-beta-0.1.1-baseline-cleanup.jar`，18,306,762 字节。

SHA-256：`708c0d952510e19818ba711dfdd8123f48b3d914a3af51f0f855d9dfc79b2e8a`。

## 实机验收与重新调研

当前交付完成源码清理、构建和原生回归。游戏帧率验收使用该清理包与 `beta-0.1.1` 在同一设备、存档、实体分布、相机和配置下交替测量，分别记录 OpenGL 与 Vulkan 帧时间。

[上游研究](accelerated-rendering-research.md) 已重新对照实体、TESR、物品、字体和 GUI 路径。下一步按实际 render thread 样本、分配、缓存命中、draw/dispatch 和 GPU 时间确定改动目标。

## 本地提交

- `3127b976`：构建产物、依赖 classpath 与测试目录修复。
- `b888131c`：集合语义、独立兼容与状态修复，以及对应行为测试。

后续渲染实验应使用独立提交，按提交撤销时保留以上修改。
