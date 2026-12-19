# Angelica 光影兼容与界面改进计划（第二批）

2026-12-16 以 Actinium `a821d8eea`（Minecraft 1.12.2）为基线，核对 Angelica 截至 `a4f01495` 的改动。[上游提交范围](https://github.com/GTNewHorizons/Angelica/compare/3854e73b...a4f01495)

对照 NovaEngineering-Core-Circulate233 和 VintageFix 的客户端源码后，第二批保留以下六项待开发工作。六项可以独立合并。每项开始时从最新 `main` 建分支，完成验证后单独发 PR。

## 第二批工作与验收

### 1. 按显卡可用显存检查光影包缓冲区

`RenderSystem.getVRAM()` 固定返回 4 GiB，`ShaderStorageBufferHolder` 据此检查单个缓冲区的申请大小。OpenGL 后端在 AMD 上通过 `GL_ATI_meminfo` 查询可用内存块，在 NVIDIA 上通过 `GL_NVX_gpu_memory_info` 查询当前可用显存。将 KiB 换算为字节后再比较。缺少查询扩展时沿用 4 GiB 默认值。[Angelica f53e3de4](https://github.com/GTNewHorizons/Angelica/commit/f53e3de4)

**验证** 在两类显卡上分别核对驱动查询值和分配前的判定。用模拟值验证申请大小等于、超过可用量及缺少扩展的情况，避免实际耗尽显存。

2026-12-17，基于 `5ec97e43d` 接入 LWJGL 2 和 LWJGL 3 的可用显存查询。加载光影包时逐个检查缓冲区，按实际分辨率计算相对尺寸。Windows、Java 25、RTX 5070 Laptop 上，OpenGL 测试中后端与 NVX 驱动查询均返回 6,433,951,744 字节。AMD 查询和缺少扩展的情况使用模拟数据验证，AMD 实机待测。

### 2. 支持光影包 SSBO 绑定点 0 至 12

`ShaderProperties` 目前拒绝大于 8 的索引，SDL GPU 后端报告 8 个绑定点。将光影包声明范围扩展为 `bufferObject.0` 至 `bufferObject.12`，按设备实际支持的数量检查索引。同步核对 SDL GPU 的绑定表、Vulkan 着色器转换和内部纹理缓冲区占用的槽位。[Angelica dfac2bf4](https://github.com/GTNewHorizons/Angelica/commit/dfac2bf4)

**验证** 在支持至少 13 个绑定点的环境中，分别向 0、8、12 写入不同数据并读回，确认内部缓冲区与光影包可同时使用。索引 13 应在解析时被拒绝。设备仅支持 8 个绑定点时，索引 7 可用，索引 8 应在分配前被拒绝。

**验证记录** 在 RTX 5070 Laptop 上用 SDL GPU（Vulkan）从 16、17 读取数据，向 0、8、12 写入后分别读回 23、41、64。片元着色器使用 9 个存储块时按阶段上限拒绝链接。OpenGL 体素化和索引绑定测试共 19 项通过。

### 3. 滚动显示过长的光影包名称

`ShaderPackEntry` 当前截断长名称并追加省略号，`HeaderEntry` 直接居中绘制标题。列表和设置页标题共用按可用宽度裁剪的滚动显示，计算宽度时考虑鼠标悬停加粗、两侧按钮和 GUI 缩放。[Angelica 7e63aa68](https://github.com/GTNewHorizons/Angelica/commit/7e63aa68)

**验证** 使用仅版本号不同的两个长名称，确认能读到末尾。切换 GUI 缩放并缩小窗口，检查文字始终位于按钮之间，短名称保持居中静止。

**验证记录** 滚动位置测试覆盖短标题居中、两侧按钮占位、加粗后溢出及往返显示首尾。6 项 OpenGL 裁剪测试通过。不同 GUI 缩放下的列表与设置页显示效果待实机确认。

### 4. 在 SDL GPU 后端支持文件拖放

`ShaderPackScreen` 通过渲染后端接收拖放事件。OpenGL 后端已委托给窗口后端，`SDLGPURenderBackend` 仍使用默认空实现。复用现有窗口后端的监听和事件队列，将文件交给当前页面的导入逻辑。[Angelica 48b8d875](https://github.com/GTNewHorizons/Angelica/commit/48b8d875)

**验证** 在 SDL GPU 下向列表拖入光影包 ZIP 和解压目录，向设置页拖入配置文件。关闭并重新打开界面，确认每次拖放只触发一次导入，关闭期间的事件不会在下次打开时执行。用 OpenGL 重复上述操作。

**验证记录** 在 RTX 5070 Laptop 的 Vulkan 窗口中通过渲染后端重复开启监听，验证路径按顺序消费一次、关闭后清除待处理事件、重新打开后只接收新事件。SDL OpenGL 窗口、归档文件复制、嵌套目录导入与重名保护测试通过。游戏内页面切换和选项导入待实测。

### 5. 允许光影包为实体脚下的阴影着色

在原版实体脚下的圆形阴影绘制期间设置 `minecraft:entity_shadow` 标识，覆盖普通绘制和批量绘制。绘制结束后恢复原有实体和物品标识，避免后续模型也被着色。[Angelica 109971ca](https://github.com/GTNewHorizons/Angelica/commit/109971ca)

**验证** 使用将该标识映射为醒目颜色的测试光影包，在普通绘制和批量绘制下观察相邻实体。仅脚下的圆形阴影应变色，实体模型、手持物品和后续绘制的对象应显示原色。

**验证记录** 实体阴影投影测试覆盖 `minecraft:entity_shadow` 映射，模拟更新 uniform 失败后，实体和物品 ID 均恢复至绘制前的值。8 项 OpenGL 阴影实例测试通过。普通与批量绘制的实际着色待实机确认。

### 6. 为实体和方块实体选择独立的投影程序

在阴影贴图绘制阶段，为实体选择 `shadow_entities`，为方块实体选择 `shadow_block`。光影包缺少某个专用程序时，该类对象使用 `shadow`。检查程序发现、异步编译、绘制阶段切换和阴影重放。地形与半透明地形分别沿用 `shadow` 和 `shadow_water`。[Angelica a60cd131](https://github.com/GTNewHorizons/Angelica/commit/a60cd131)

**验证** 在同一场景放置生物、箱子和水面，让两个专用程序分别隐藏对应投影。依次测试同时提供、只提供其中一个和两者都缺失的光影包，开关阴影重放并重载光影，核对投影和程序回退结果。

**验证记录** 临时光影包测试覆盖 `shadow_entities` 和 `shadow_block` 的四种组合及 `shadow_water` 缺失时的回退。程序选择测试覆盖地形、实体、方块实体和信标光束。22 项 OpenGL 测试覆盖模型提交、FastTESR、阴影批次与重放。不同光影包重载后的投影效果待实机确认。

## 第三批

| 功能 | 改动范围与依赖 | 上游提交 |
| --- | --- | --- |
| 光影参数实时调整 | 已支持 `shaders/realtime.properties` 声明的 `float`、`int`、`bool`。拖动滑块时预览，松开后保存。改变预处理分支或程序选择时重载。 | [0c7c681f](https://github.com/GTNewHorizons/Angelica/commit/0c7c681f) |
| 截图保存与恢复光影配置 | F2 默认将当前光影包已生效的非默认设置写入 PNG。将原图或 TXT 设置文件拖入当前光影包的设置页，点击应用即可恢复。 | [afc7a249](https://github.com/GTNewHorizons/Angelica/commit/afc7a249) |
| 光影设置命令 | 客户端命令 `/actinium shaders` 支持 Tab 补全。实时选项立即生效，其他选项通过重载光影包生效。 | [a1bc8fc1](https://github.com/GTNewHorizons/Angelica/commit/a1bc8fc1) |

### 光影设置命令

在聊天栏输入 `/actinium shaders` 后接以下子命令。光影包名和文件路径可以包含空格。

| 子命令 | 操作 |
| --- | --- |
| `pack <名称或 off>` | 切换光影包或关闭光影。 |
| `get <选项>`、`set <选项> <值>` | 查询或修改当前光影包的选项。 |
| `reset [选项]` | 恢复指定选项的默认值。省略选项时重置全部设置。 |
| `profile <预设名>` | 应用光影包预设。 |
| `import <文件>` | 从 PNG 原图或 TXT 文件恢复当前光影包的设置并立即应用。相对路径从游戏目录算起，例如 `screenshots/示例.png`。 |
| `screenshots on\|off` | 开关截图中的光影设置写入。 |
| `debug on\|off` | 开关光影调试模式并重载。 |
| `cache on\|off` | 开关已编译光影缓存。关闭时清除已有缓存。 |
| `reload` | 重新加载光影。 |

光影包列表右上角的 `写入截图` 开关与 `screenshots on|off` 共用同一项配置。所有选项均为默认值时，F2 截图会跳过写入。恢复设置时先启用对应光影包，再将 PNG 原图或 TXT 文件拖入列表或设置页并点击应用。经缩放或有损压缩的图片可能丢失设置。

## 第一批进度

截至上述基线，阴影投射对象筛选、光影包界面导航、目录识别和 `glintAlpha` 已合并。[#454](https://github.com/Actinium-Dev/Actinium/pull/454) · [#456](https://github.com/Actinium-Dev/Actinium/pull/456) · [#457](https://github.com/Actinium-Dev/Actinium/pull/457) · [#458](https://github.com/Actinium-Dev/Actinium/pull/458)

自由相机进入不透明方块时的遮挡裁剪修复已提交 PR，待合并。[#455](https://github.com/Actinium-Dev/Actinium/pull/455)
