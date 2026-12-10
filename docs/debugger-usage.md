# 调试工具使用

普通 Actinium Jar 和性能 HUD 可独立使用。将 `actinium-debugger-<version>.jar` 与主包一同安装后，视频设置显示 DEBUG 页；诊断需要手动启用。

执行 `./gradlew build` 后，主包 `Actinium-<version>.jar` 与附属包 `actinium-debugger-<version>.jar` 均生成在 `build/libs`。CI 构建上传这两份 Jar，GitHub Release 和 CurseForge/Modrinth 发布流程也包含 debugger 附属包。

## 手动渲染现场

1. 打开视频设置的 DEBUG 页，进入渲染现场抓取。
2. 启用采集，选择对象类型与筛选表达式，再选择所需证据。
3. 在控制设置中绑定下一帧抓取和连续记录按键，进入世界复现问题后触发。
4. 再次按连续记录键结束。退出世界也会结束当前会话。完成提示给出文件路径；失败提示保留错误原因。

筛选使用 `字段=值`，多个条件用分号分隔，全部条件必须匹配。例如实体 `id=123`、pass `name=composite3`、资源 `name=minecraft:textures/atlas/blocks_n.png`。资源名称以实际加载路径为准。

地形 pass 可选 `name=celeritas_translucent` 等层名。`name=vanilla_translucent` 包含 vanilla 单参数入口及第三方注入；该范围内的变化按实际调用记录。入口、出口快照分别保存缓存与驱动状态，alpha-test 标明来自 GLSM 固定管线模拟。

| 证据 | 内容 |
|---|---|
| 状态快照 | 操作入口与出口的缓存、后端状态及差异 |
| 状态变化 | GLSM 观察到的状态修改及修改位置 |
| 调用栈 | 入口、修改或检测位置，按事件标明来源 |
| 资源 | program、纹理、buffer 身份与存储代次，材质和 PBR 加载事件 |
| 像素 | 当前绘制 framebuffer、pass 颜色和深度目标、活跃 2D sampler，以及加载期间的 PBR 图集图片 |

像素读取会同步等待 GPU。需要图集图片时，先开始连续记录，再执行资源重载，最后手动停止。每个图集 mip 保存为 PNG，图片原点为左上角；JSONL 中的像素坐标沿用 OpenGL 左下角原点。

输出包含逐事件 JSONL，以及按需生成的同名 `.images` 目录。图片事件保存相对路径、纹理身份和 mip 层。日志事件不设条数上限，连续记录持续写入文件。SDL GPU 的同步像素读取记录为不可用。

## 外部工具

- RenderDoc：在视频设置启用并配置，在控制设置绑定手动抓帧键。
- Tracy：分析 CPU/GPU 时间线、任务和 JVM 指标，连接说明见 [Tracy 使用与验证](compat/tracy.md)。
- JFR：在视频设置开始和停止录制，通过绑定的导出按键保存。
- 崩溃记录：在复现前启用，保存最后提交的渲染操作及完成情况。

debugger 附属 Jar 已包含 JGDT Java 模块和对应 native，分析器客户端单独运行。
