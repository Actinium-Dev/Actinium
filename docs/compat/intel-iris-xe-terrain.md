# Intel Iris Xe 地形间接绘制

Windows 上的 Intel Iris Xe Graphics 使用驱动 `32.0.101.7092` 时，Actinium beta-0.1.0 的
`CPU_ONLY + INDIRECT` 地形可能出现缺块。渲染区域的缓存批次失效后，备用池把旧间接命令缓冲交给新批次。
新批次在同一个 GL 对象上用 `glBufferData` 重新分配存储并上传命令，后续
`glMultiDrawElementsIndirect` 返回 `GL_INVALID_OPERATION`（1282）。

启动时，Actinium 根据 LWJGL3 OpenGL 后端报告的型号和驱动版本决定是否复用旧缓冲。命中上述组合时，
失效批次直接释放命令缓冲，下一个批次创建新缓冲。也可以在 `config/actinium-options.json` 中将
`advanced.reuse_indirect_terrain_buffers` 设为 `false`，然后重启客户端。

## 对照验证

复现环境为 Minecraft 1.12.2、Cleanroom 0.6.13-alpha、Actinium beta-0.1.0（`ce77eed9`）、
Windows、Intel Iris Xe Graphics、驱动 `32.0.101.7092`。关闭光影与 F3，视距设为 12 区块。
观察位置为 `-19.487, 85.74314, 279.994`，偏航角为 `52.6°`，俯仰角为 `44.4°`。
在同一存档与视角，使用诊断探针比较旧缓冲复用开启、关闭、再次开启。关闭时 7,192 次间接绘制均正常，
地形恢复。两次开启时分别有 4,172 / 4,228 和 10,471 / 10,819 次绘制返回 1282。

2026-12-01，用户在基于 `140749f9` 的补丁构建中复测 `terrain-world`，反馈未发现地形缺失。
实测使用 Outlands `2026.11.11`、Java `25.0.3`、Windows、OpenGL `4.5.0 - Build 32.0.101.7092`，
以及 `CPU_ONLY + INDIRECT`，关闭光影，保留默认的缓冲复用选项。启动日志确认驱动规则命中，进入世界后
未记录 `GL_INVALID_OPERATION`。启动阶段记录了一次 `GL_INVALID_ENUM`（1280）。

`./gradlew check build --no-daemon` 通过，2,080 项测试通过，5 项跳过。
