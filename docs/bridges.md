# 桥（Bridge）与宿主能力注入清单

最后更新：2026-12-06

## 目的

渲染栈（`glsm`/`GTNHLib`/`celeritas-common`/`shader`）不得反向引用宿主（根项目
`com.dhj.actinium`）。需要宿主能力（配置、运行时状态、原版字段访问）时，由底层模块
定义**桥接口 + 静态注册门面**，根项目在 `Actinium.onConstruct` 注册实现。本文档是
全部桥的登记表，新增桥必须遵循末尾的约定。

## 桥清单

### 跨模块桥（底层模块定义，根项目注册）

| 桥 | 位置（接口/门面） | 注入的能力 | 注册点 | 调用方 |
|----|------------------|-----------|--------|--------|
| `PostProcessingBridge` | GTNHLib `postprocessing` | 深度纹理 id、lightmap 颜色/纹理、night vision 亮度（经 mixin accessor 访问原版字段） | `Actinium.onConstruct` | shader |
| `RuntimeOptionsBridge` | GTNHLib `renderer` | 直接内存访问开关 | `Actinium.onConstruct` | GTNHLib 内部 |
| `IrisDebugOptions.Bridge` | shader `net.coderbot.iris.debug` | GL、纹理单元、传送门、PBR、云和性能等诊断开关，渲染功能选项与 `cycleAnimationsMode` | `Actinium.onConstruct` | shader |
| `WorldRendererCompatBridge` | shader `net.coderbot.iris.celeritas` | 阴影 pass 的地形渲染面（绘制/视口/图脏/统计） | `Actinium.onConstruct` | shader |
| `InstancingSupportProvider` | shader `net.coderbot.iris.pipeline` | cube instancing 开关（决定 CUBE 变体是否可用） | `Actinium.onConstruct` | shader |
| `EmbeddiumRuntimeOptions` | celeritas-common | chunk multi-draw 模式 | `Actinium.onConstruct` | celeritas |
| `GLSMPerfDebugHooks` | glsm `debug` | 补充统计 provider、GUI 开关与监听 | `Actinium.onConstruct` | glsm、debugger |
| `GlPerfDiagnostics` / `GLSMPerfDebug` | glsm `debug` | GL 计时、显式绘制来源、上传字节与 fence 汇总；实现委托统一 CPU 采样 | DEBUG `DebugEntrypoint.initialize` | 根项目、glsm、shader、celeritas-common |
| `GlDiagnostics` / `GLSMDebug` | glsm `debug` | GL 诊断、配置与世界状态供应函数 | DEBUG `DebugEntrypoint.initialize` | glsm |
| `PbrDiagnostics` / `PBRDebug` | glsm `debug` 接口、shader `debug` 状态读取 | PBR 资源加载、缺失、失败与 atlas 生命周期日志 | DEBUG `DebugEntrypoint.initialize` | shader |
| `ShaderDiagnostics` / `ShaderRegressionDebug` | glsm `debug` 接口、shader `debug` 状态读取 | 实体与物品颜色、渲染阶段、地形材质 ID 和 metadata 查询；debugger 负责计数和格式化 | DEBUG `DebugEntrypoint.initialize` | 根项目、shader |
| `RenderStageDiagnostics` / `IrisGlDebug` | glsm `debug` 接口、shader 阶段调用 | 世界阶段与 RenderGlobal 连续区间、实体与地形累计工作量；debugger 按线程保存嵌套状态并汇总 | DEBUG `DebugEntrypoint.initialize` | 根项目、shader、celeritas-common |
| `GlFlightEvents` / `GlFlightRecording` | glsm `net.coderbot.iris.debug.flight` | 帧、命令、checkpoint 与崩溃记录事件 | DEBUG `DebugEntrypoint.initialize` | 根项目、shader、glsm |
| `PresentationDiagnostics` / `Presentations` | glsm `profiling` | 异步呈现的 frameId、submissionId 和提交时的记录会话 | DEBUG `DebugEntrypoint.initialize` | sdl-gpu |
| `RenderProfiler` / `RenderProfiling` | glsm `profiling` | CPU 区间、父区间帧号继承、对象说明、区块和 SDL 工作量与独立累计快照 | DEBUG `DebugEntrypoint.initialize` | 根项目、shader、celeritas-common、sdl-gpu |
| `GpuProfiler` / `GpuTimings` | glsm `profiling` | 非阻塞 GPU 区间、视图与上下文生命周期 | DEBUG `DebugEntrypoint.initialize` | 根项目、shader、celeritas-common、glsm |
| `RenderInventoryFactory` / `RenderInventories` | glsm `debug` | 地形位置历史、世界实体统计与异步报告会话；只接收标识字符串和数值 | DEBUG `DebugEntrypoint.initialize` | 根项目世界与区块渲染回调 |
| `LowFrameMonitor` / `LowFrameReports` | debugger `low` | 帧状态、环境快照、CPU/GPU/任务及呈现关联、离线报告 | DEBUG `MinecraftLowFrameDiagnostics` | DEBUG 帧入口与诊断输出 |
| `RecordingExports` / `JvmRecording` | debugger `jfr` | JFR 启停、快照与异步导出，Java 21 实现通过 service 加载 | DEBUG `DebugEntrypoint` | DEBUG 页、热键、掉帧报告 |
| `FrameCapture` | debugger `capture` | JGDT RenderDoc 加载、单帧请求、结果与错误状态 | DEBUG 早期入口 | DEBUG 页、热键与主帧边界 |
| `GpuTimeline` | debugger `gpu` | 向 JGDT Tracy 输出既有 timestamp 查询结果 | DEBUG `DebugEntrypoint.initialize` | `OpenGlGpuProfilerImpl` |

### 服务提供（ServiceLoader 模式）

| 提供者 | 位置 | 提供内容 |
|--------|------|---------|
| `GLStateManagerServiceProvider` / `RenderSystemServiceProvider` | glsm | GLSM/RenderSystem 服务实例 |
| `LWJGLServiceProvider` | lwjglCommon | LWJGL 服务 |

### 模块内桥（不跨模块，登记备查）

| 桥 | 位置 | 职责 |
|----|------|------|
| `IrisGLSMBridge` | 根项目 `com.gtnewhorizons.angelica.iris` | Iris 延迟状态机 ↔ GLSM DeferredHandler 接线 |
| `PortalViewportProvider` / `OptionGUIConstructionBridge` | 根项目 compat | 各模组专用注入 |
| `DynamicLightSampler` | 根项目 `render/dynamiclights` | 供 TESR 在静态光照修正后采样当前光源快照。独立附属在场时使用调用方传入的最低方块光。 |

## 新增桥的约定

1. **接口定义放调用方模块**（谁需要能力，谁定义接口与静态门面）；注册门面与被调用方
   零依赖。
2. **注册实现放根项目 `Actinium.onConstruct`**（与现有注册集中在一处，便于审阅）。
3. **门面提供「未注册」的确定行为**：功能开关返回配置默认值（保证早期类加载时序
   无回归），调试开关返回 false（关闭）。
4. **不暴露被注入方的具体类型**：接口方法返回最小类型（如 `WorldRendererCompat`
   用 `markSectionGraphDirty()` 压平返回根项目类型的 `getRenderSectionManager()`）。
5. **新增桥必须有单元测试**：验证默认行为与注册后的转发（参照
   `CoreProfileContextAttributesTest` 的保存/恢复模式）。
