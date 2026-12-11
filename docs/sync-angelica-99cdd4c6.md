# Angelica 上游增量台账（3a3f1dfc → 99cdd4c6）

2026-12-11 核对 Angelica 官方 `master`，较[前次台账](sync-angelica-3a3f1dfc.md)新增四个提交。Actinium 以第四批合并提交 `461ac061b` 为基线。

| 上游提交 | 同步安排 |
| --- | --- |
| [`d1bf18de`，#2402](https://github.com/GTNewHorizons/Angelica/pull/2402) | 第五批。已移植 macOS Metal 呈现卡死修复，待 Metal 实测。 |
| [`3372b338`，#2403](https://github.com/GTNewHorizons/Angelica/pull/2403) | 先对照 Celeritas 2.6.3 与内置 `celeritas-common`，核对绘制、Iris 四边形编码和 mipmap 的行为差异。 |
| [`99cdd4c6`，#2405](https://github.com/GTNewHorizons/Angelica/pull/2405) | 在 #2403 后评估自动选择地形多重绘制，核对现有硬件预设和手动选择的优先级。 |
| [`3465fffb`，#2395](https://github.com/GTNewHorizons/Angelica/pull/2395) | 对照现有视频设置扩展接口，核对第三方选项注册能力。 |

第五批分支为 `fix/angelica-sdl-metal-present`，技术说明和实测步骤见 [SDL GPU 兼容记录](compat/sdl-gpu.md#macos-metal-呈现)。`check build` 通过，耗时 6 分 45 秒，分发包和调试探针的 Forge 加载测试通过。Windows 上指定 Vulkan 执行 `:sdl-gpu:gpuTest`，`NativeBufferUploadTest` 和 `NativeComputeImagesTest` 共 30 项通过，耗时 1 分 39 秒。

测试包已部署到 `crl_t` 实例的 `versions/1.12.2-Forge/mods`，调试插件沿用禁用状态。源文件与部署文件 SHA-256 一致：

- `Actinium-beta-0.1.1-angelica-sync5.jar`：`0dba5121754c58ac152a7aa099d6f4456b7a9635e2e6a9ed7a4f4e44633c3ef9`
- `actinium-debugger-beta-0.1.1-angelica-sync5.jar.disabled`：`3a126b05152a3a811192281b6de2d1b7909275264241ba901c76ba21af118ec3`

第四批测试包备份到同一实例的 `actinium-backups/angelica-sync5-20261211-094931/`。
