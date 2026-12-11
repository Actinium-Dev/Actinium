# Angelica 上游增量台账（3a3f1dfc → 99cdd4c6）

2026-12-11 核对 Angelica 官方 `master`，较[前次台账](sync-angelica-3a3f1dfc.md)新增四个提交。Actinium 以第四批合并提交 `461ac061b` 为基线。

| 上游提交 | 同步安排 |
| --- | --- |
| [`d1bf18de`，#2402](https://github.com/GTNewHorizons/Angelica/pull/2402) | 第五批，[Actinium #414](https://github.com/Actinium-Dev/Actinium/pull/414) 已合并（`a9356b4d6`），待 Metal 实测。 |
| [`3372b338`，#2403](https://github.com/GTNewHorizons/Angelica/pull/2403) | 第六批间接绘制缓冲释放修复已合并（`8b3f575f0`，Actinium #415），第七批区块淡入优化已合并（`835c4709d`，Actinium #416）。其余差异见下文。 |
| [`99cdd4c6`，#2405](https://github.com/GTNewHorizons/Angelica/pull/2405) | 第八批，自动选择地形多重绘制。新配置默认使用 `AUTO`，保留已有配置中的手动模式。 |
| [`3465fffb`，#2395](https://github.com/GTNewHorizons/Angelica/pull/2395) | 第九批，第三方布尔选项注册 API。选项按模组进入现有视频设置页签，共用的保存回调在一次应用中只执行一次。`check --no-daemon` 通过。 |

第五批分支为 `fix/angelica-sdl-metal-present`，技术说明和实测步骤见 [SDL GPU 兼容记录](compat/sdl-gpu.md#macos-metal-呈现)。`check build` 通过，耗时 6 分 45 秒，分发包和调试探针的 Forge 加载测试通过。Windows 上指定 Vulkan 执行 `:sdl-gpu:gpuTest`，`NativeBufferUploadTest` 和 `NativeComputeImagesTest` 共 30 项通过，耗时 1 分 39 秒。

测试包已部署到 `crl_t` 实例的 `versions/1.12.2-Forge/mods`，调试插件沿用禁用状态。源文件与部署文件 SHA-256 一致：

- `Actinium-beta-0.1.1-angelica-sync5.jar`：`0dba5121754c58ac152a7aa099d6f4456b7a9635e2e6a9ed7a4f4e44633c3ef9`
- `actinium-debugger-beta-0.1.1-angelica-sync5.jar.disabled`：`3a126b05152a3a811192281b6de2d1b7909275264241ba901c76ba21af118ec3`

第四批测试包备份到同一实例的 `actinium-backups/angelica-sync5-20261211-094931/`。

第六批分支为 `fix/angelica-celeritas-263`。对照 Celeritas `2.6.3-GTNH`（`f6fdc2a1a`）：

| Celeritas 提交 | Actinium 处理情况 |
| --- | --- |
| `550ab5058`、`dba8dae50` | 已适配。更换网格会标记缓存失效，读写缓存时回收旧批次；临时批次、缓存批次和未复用的命令缓冲统一经命令列表释放。36 项 OpenGL 测试通过，包括主视图与阴影缓存、多页地形、GPU 裁剪和命令缓冲解除映射。 |
| `42fdea60f`、`4e7d1b272`、`b68ccc600`、`4649953e0`、`b6186179b`、`33c5c6aa8` | 已有区域分页、SSBO 顶点读取、主视图与阴影缓存分离、命令缓冲复用、上传 fence 合并和原子内存计数。 |
| `572dd07ad`、`96e365dc1`、`f1a2ca8d8` | Actinium 的地形 renderer 已按实例选择绘制模式，使用现有的批次组装和执行入口。 |
| `7ad431053`、`8d94f3174` | Actinium 已检测间接绘制能力，并有显卡预设和手动模式。Mesa radeonsi 自动选择随第八批适配。 |
| `6596260bb` | `QuadRelativeIrisVertexType` 已将法线、切线和中心 UV 按光影包需求存入四边形头部，`at_midBlock` 继续逐顶点保存。 |
| `65ffb8570`、`dd9dd8244`、`90f702fb3` | 1.12.2 线性雾已在起雾距离前返回，游戏内未启用上游新版的双距离段；OpenGL 3.0/3.1 的 GLSL 1.30 改动低于 Actinium 的 OpenGL 3.3 core 最低要求。 |
| `fe2c633a2` | 第七批已适配。CPU 计算各 section 的淡入进度，连续绘制已完成淡入的区域时复用当前 program 的全 1 uniform 数组。CPU 与 GPU 剔除共用该绘制入口，自动化与实机验证通过。 |
| `bf0eff592`、`709cc86cd`、`1074e0d38` | 第九批已适配 RGSS 地形采样。通过图集边缘遮罩限制旋转网格采样范围，无法安全按精灵边界限制采样的图集单元使用原生采样；选项默认关闭，并在无 mipmap、SDL GPU 和 legacy GLSL 路径使用原生采样。 |
| [`6191532a1`](https://github.com/GTNewHorizons/Celeritas/commit/6191532a17275246858a56b44c793d7e88b08c1c) | 树叶 mipmap 覆盖率、透明像素填色和普通混合已移植。内置地形与 Iris 场景、阴影的默认 cutout 阈值改为 `0.5`。自动化验证通过，待实机回归。 |

`check build :celeritas-common:compileJmhJava` 通过，正式分发包和调试探针的 Forge 加载测试通过。`Actinium-beta-0.1.1-angelica-sync6.jar` 已部署到 `crl_t` 的 `versions/1.12.2-Forge/mods`，调试插件保持禁用，两份文件的 SHA-256 均与构建产物一致。第五批文件备份到该实例下的 `actinium-backups/angelica-sync6-20261211-101719/`。

实机回归（2026-12-11）：用户在 `crl_t` 实例使用间接多重绘制完成测试，确认画面无异常。客户端日志记录了无光影和 `Revelation-dev.zip` 下的 CPU 剔除、切换至 GPU 计算剔除以及退出并重新进入世界；未记录地形绘制相关 GL 错误，客户端正常退出。

第七批分支为 `perf/angelica-chunk-fade`。淡入时长成为 `TerrainRenderPass` 的属性。内置地形从雾色向原颜色插值，保留片元 alpha；Better Glass 覆盖层和 Iris 光影包继续沿用原有行为。每个 shader program 独立记录是否已上传全 1 数组，新加载区域的部分淡入进度会使该记录失效。

2026-12-11，`check build` 和 8 项 OpenGL 测试通过。新增测试使用实际地形 shader 验证淡入起点、中间状态、结束颜色与 alpha、已完成区域的 uniform 上传次数、新区域出现后的重新上传、program 之间的状态隔离，以及无雾、零时长和负时长下的 uniform 移除。GPU 地形剔除测试同时通过。

测试包已部署到 `crl_t` 实例的 `versions/1.12.2-Forge/mods`，调试插件保持禁用。部署文件与构建产物的 SHA-256 一致：

- `Actinium-beta-0.1.1-angelica-sync7.jar`：`e6219eb1411dcae5258930159e1178bf61f4a1d1fcfdd424eee3da23553c3f1e`
- `actinium-debugger-beta-0.1.1-angelica-sync7.jar.disabled`：`cc4c0bf5d18a28f7ff8cc92ede0f90be5a53ea3ab1452e666d370bb8b8bf47e9`

第六批文件备份到同一实例的 `actinium-backups/angelica-sync7-20261211-111615/`。

实机回归（2026-12-11）：用户确认第七批验证完成。测试结束时配置为 2000 ms 淡入、间接多重绘制与 GPU 计算剔除；客户端日志记录了在内置地形和 `Revelation-dev.zip` 之间切换，客户端正常退出。

第八批分支为 `feat/angelica-auto-multidraw`。支持间接绘制的 AMD Mesa OpenGL 驱动在 `AUTO` 模式下使用间接绘制，其他 OpenGL 驱动使用直接绘制。SDL GPU 始终使用间接绘制。Actinium 旧配置已经写入 `DIRECT`、`INDIRECT` 或 `INDIVIDUAL`，加载时保留这些值；新配置或缺少该字段时使用 `AUTO`。高级设置显示自动模式解析出的具体模式，并沿用同一结果判断 GPU 剔除是否可用。

2026-12-11，`check build` 和 11 项 OpenGL 测试通过。测试覆盖旧模式保存与重载、驱动识别、后端对间接绘制的要求、系统属性优先级，以及绘制器和 GPU 剔除是否使用同一个自动模式结果。

`Actinium-beta-0.1.1-angelica-sync8.jar` 已部署到 `crl_t` 的 `versions/1.12.2-Forge/mods`，调试插件保持禁用，两个文件的 SHA-256 均与构建产物一致。第七批文件备份至 `actinium-backups/angelica-sync8-20261211-122836/`。实机待验证：打开高级设置，将批量绘制模式从 `Indirect` 切到自动，检查 NVIDIA/OpenGL 显示「自动（Direct）」且 GPU 计算剔除不可选；切回 `Indirect` 后验证 GPU 计算剔除、地形画面及重启后的设置。

第八批文本修订保留原有说明与手动模式名称，中、英、俄各新增自动模式名称和显示实际模式的格式。修订包通过 `check build`，包内三份语言文件与源码一致，部署文件的 SHA-256 与构建产物一致。修订前的第八批文件备份至 `actinium-backups/angelica-sync8-text-20261211-130357/`。

第九批分支为 `feat/angelica-rgss`。新增可选 RGSS 纹理过滤，按图集精灵矩形生成 mipmap 对齐的边缘遮罩，shader 对相邻 mip 层执行受边界限制的旋转网格采样。纹理过滤关闭、未启用 mipmap、SDL GPU 或 legacy GLSL 时沿用原生采样。

2026-12-11，`check --no-daemon`、5 项 `AtlasEdgeMaskTest` 和 2 项地形采样 OpenGL 集成测试通过。测试包已部署到 `crl_t` 实例的 `versions/1.12.2-Forge/mods`，等待实机验证。

mipmap 批次分支为 `fix/angelica-mipmap-coverage`。二值 alpha 树叶用最暗可见颜色的四分之三为透明像素填色；降采样时透明像素按黑色计算，生成层的 alpha 按该帧第零级的覆盖率调整。任一动画帧含部分透明像素时，各帧使用普通填色与混合。普通混合在一对像素中只有一个可见时将其 alpha 减半。资源包显式 mip 层原样保留，可作为下一层的输入；Iris PBR 沿用独立生成器，光影包显式 alpha 测试指令优先。

2026-12-11，`check build --no-daemon` 通过，正式包和调试探针通过 Forge 加载检查。测试覆盖细条纹的 mip 覆盖率、显式 mip 层、动画帧、普通混合和 Iris 的 cutout 阈值。测试包已部署到 `crl_t` 的 `versions/1.12.2-Forge/mods`，调试插件保持禁用；原文件备份至 `actinium-backups/angelica-mipmap-20261211-203052/`。部署文件与构建产物的 SHA-256 一致：

- `Actinium-beta-0.1.1-angelica-mipmap.jar`：`7883ac7544f03d2fc995df8888d0763b55a9ff9b69cc3f5552d3dd148f476c8e`
- `actinium-debugger-beta-0.1.1-angelica-mipmap.jar.disabled`：`fefb2f78406ae066e0f66f78b77f81f76629e507f951e32096856acbfcb7024b`

实机待验证：启用精美树叶，在同一位置分别以 mipmap 0 和 4 查看树叶、草和铁栏杆，再移动视角观察远处轮廓。开启 Iris 后检查树叶与其阴影；如有带显式 mip 或 LabPBR 的资源包，执行 F3+T 并检查贴图、动画和材质。
