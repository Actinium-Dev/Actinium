# Tracy 连接崩溃

2026-12-07，Tracy 0.15.0 查看器连接启用 GPU 时间线的 DEBUG 实例后崩溃。
官方命令行采集器复现相同问题，异常码为 `0xc0000005`，故障偏移为 `0x22ee0`。

JGDT 按需采集会丢弃连接前的 GPU 区间。Actinium 当时仍保留这些区间的查询，
查询结果在连接后返回时发送 GPU 时间戳，接收端访问了不存在的区间。
断线重连时，上一连接的待完成查询也会产生同样的问题。

JGDT 提供 `Tracy.connectionId()`：未连接时返回零，每次连接返回不同的编号。
Actinium 只为已连接的采集创建 GPU 区间，结束和结果回传必须匹配创建时的连接编号。
重连后清空该上下文的 Tracy 查询编号；旧结果完成时禁止释放新连接正在使用的同号查询。

## 发布依赖

全部 JGDT 模块从 `https://repo.morphismmc.net/releases` 解析。Tracy 固定使用
`net.morphismmc.jgdt:jgdt-tracy:0.15.0-0.1.0`，其余八个模块固定为 `0.1.0`。
发布版包含连接编号接口；主 Jar 和六个平台 native 均校验 SHA-256。

在 Actinium 仓库运行完整验证。指定采集器时，验证同时使用同目录下的 `tracy-csvexport`：

```powershell
./gradlew.bat check build '-PtracyCaptureExecutable=D:/Downloads/windows-0.15.0/tracy-capture.exe' --no-daemon --no-parallel --max-workers=1
```

验证通过最终 DEBUG Jar 和生产 LaunchClassLoader 调用 GPU 时间线，分别运行 Java 21 JNI
和 Java 25 FFM。每个进程采集两次，覆盖连接前查询、重连前未结束区间、延迟结果、查询编号重用，
并使用官方导出器读取捕获文件中的有效 GPU 区间。

2026-12-07，本地六平台 JGDT 构建、绑定生成器测试和 Tracy 模块测试通过。
Actinium 的上述 `check build` 命令通过，耗时 5 分 46 秒；Java 21 和 Java 25
各完成两次采集，四份捕获文件均通过 GPU 导出检查。游戏内连接效果待用户实测。

同日切换官方 Maven 发布依赖后，完整 `check build` 通过，耗时 8 分 2 秒，
日志为 `build/debugger-morphism-release-check.log`。Java 21 JNI 和 Java 25 FFM
均通过最终 DEBUG Jar 的连接、断线重连与 GPU 导出验证，共生成四份有效捕获。
普通与 DEBUG 产物隔离、九模块资源与 native 完整性验证通过。

## CPU 消息编码开销

2026-12-08，`der.tracy.tmp` 中包含 3,402,198 条 CPU 区间消息和 54,633 条任务消息。
`JgdtCpuProfileOutputImpl` 原先为每条消息创建 Gson 对象树，再编码为字符串。
细粒度采样使对象分配和编码成本进入调用方的父区间，增加采集自身的 CPU 开销。

区间和任务消息改用实例内的线程局部 `StringBuilder` 直接编码，每次发送前生成独立字符串。
字段顺序、整数精度、null、字符串转义和关联标识保持原格式，采样周期与发送逻辑保持原值。
23 个编码测试覆盖控制字符、Unicode、long 边界、全部任务阶段和长短消息交替复用；
已有的 21 个渲染 profiler 测试通过。完整 `check` 和 `build` 通过，最终 DEBUG Jar 的
Java 21 JNI 与 Java 25 FFM Tracy 采集验证通过。

Java 25 微基准使用原捕获中的 1,024 条区间和 128 条任务，先逐字符验证编码结果，
再通过相同发送 backend 各运行五轮，每轮 200,000 条消息，结果取中位数：

| 消息 | Gson 耗时 | 直接编码耗时 | Gson 分配 | 直接编码分配 |
|---|---:|---:|---:|---:|
| CPU 区间 | 1,320.5 ns | 351.0 ns | 2,644.2 B | 290.6 B |
| CPU 任务 | 1,188.5 ns | 360.0 ns | 2,553.4 B | 273.5 B |

部署后的用户捕获 `der-2.tracy.tmp` 经 Tracy 0.15.0 官方导出器读取，
1,960,067 条区间消息和 53,755 条任务消息全部通过 JSON 解析及字段顺序检查，
101 个区间采样点的采样周期与前次一致。五个已出现的任务阶段各有 10,751 条记录。

旧捕获 40～150 秒与新捕获 70～135 秒的持续游戏段，平均帧间隔分别为
6.200 ms 和 5.669 ms，P99 分别为 10.615 ms 和 9.848 ms。两次捕获的实体绘制调用量
存在差异，帧时间记录的是各自场景的整体表现；编码自身的收益由上述微基准单独测量。
