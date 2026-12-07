# Tracy 连接崩溃

2026-12-07，Tracy 0.15.0 查看器连接启用 GPU 时间线的 DEBUG 实例后崩溃。
官方命令行采集器复现相同问题，异常码为 `0xc0000005`，故障偏移为 `0x22ee0`。

JGDT 按需采集会丢弃连接前的 GPU 区间。Actinium 当时仍保留这些区间的查询，
查询结果在连接后返回时发送 GPU 时间戳，接收端访问了不存在的区间。
断线重连时，上一连接的待完成查询也会产生同样的问题。

JGDT 的本地修复增加 `Tracy.connectionId()`：未连接时返回零，每次连接返回不同的编号。
Actinium 只为已连接的采集创建 GPU 区间，结束和结果回传必须匹配创建时的连接编号。
重连后清空该上下文的 Tracy 查询编号；旧结果完成时禁止释放新连接正在使用的同号查询。

## 本地依赖

Tracy 固定使用 `net.morphismmc.jgdt:jgdt-tracy:0.15.0-0.1.0-local-session.1`，
其余 JGDT 模块继续使用已固定的 JitPack 版本。Tracy 主 Jar 和六个平台 native 均校验 SHA-256。
本地仓库默认位于 Gradle 用户目录下的 `jgdt-local-repository`，可用 `jgdtLocalRepository` 覆盖。

先在本地 JGDT 修复分支构建：
源码提交为 `129bb70`，分支为 `fix/tracy-connection-identity`。

```powershell
./gradlew.bat :modules:tracy:check :modules:tracy:publishToMavenLocal '-Pjgdt.allTargets=true' '-Dmaven.repo.local=D:/gradle/jgdt-local-repository' --no-daemon --no-parallel --max-workers=1
```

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
