# Actinium 兼容性矩阵

最后更新于 2026-12-30。

状态定义：`已验证` 表示在记录的版本和场景中通过；`部分` 表示能运行但存在已知缺口；
`无法启用` 表示光影包不能成功开启；`未验证` 不代表不兼容。更新记录时必须填写 Actinium commit、
光影/模组版本和测试环境。

本轮验证环境：Actinium `30c7ffb`、Java 25.0.3、Cleanroom 0.5.12-alpha、Distant Horizons 3.1.2-b、
Windows 10、NVIDIA GeForce RTX 5070 Laptop GPU（驱动 610.74）。

> 2026-12-27，Actinium 基于 `1bfb6f61`（分支 `fix/minatexel-texture-clip-distance`），Minecraft 1.12.2、
> Outlands 0.13.2（LWJGL3 后端）、Windows 10、Azul Zulu Java 25.0.5.1、Intel Arc A310（驱动 32.0.101.9261，
> OpenGL 4.6.0）。修复 Minatexel 1.3 天空自定义云显示缺失纹理与 Intel 下 `gbuffers_water` 链接报错（
> GTNewHorizons/Angelica#2463）。
>
> - 根因与触发机制：`shaders.properties` 声明 `customTexture.cloudTex = minecraft:textures/environment/clouds.png`
>   并设置 `clouds = off`，原版云关闭后 `TextureManager` 未预载该纹理。`CustomTextureManager` 处理 `ResourceData`
>   只查 `getTexture`，返回 `null` 时使用 `MISSING_TEXTURE`。另 `gbuffers_water` 定义 `FACE_GS` 带几何着色器，
>   `CommonTransformer.injectClipDistances` 原生注入未排除 `hasGeometry`/`hasTesselation`，顶点阶段写入
>   `gl_ClipDistance` 而几何阶段未声明，Intel 驱动报类型不匹配与 `Out of resource error.`。
> - 修复：`ResourceData` 在 `getTexture` 为 `null` 时通过 `loadTexture` 加载 `SimpleTexture`；原生裁剪注入条件增加
>   `!hasGeometry && !hasTesselation`，带 GS/Tess 程序使用模拟裁剪分支。
> - 用户实机确认（2026-12-27）：主世界两次加载 Minatexel 1.3 成功，夜晚（时间 13000）自定义云纹理正常，
>   `gbuffers_water` 编译链接正常，日志无 `gl_ClipDistance` 相关报错。详见 [Minatexel 兼容记录](compat/minatexel.md)。
> - 自动化验证：`IrisInstancingGLTest`（33 项）与 `CustomTextureManagerGLTest`（2 项）在 Intel 核显上全部通过；
>   纯英文路径下 `check` 排除基线同样失败的 2 个 `GlFlight*` 测试类后，其余 3,612 项单元测试（5 项跳过）及
>   `testLegacyGson`、发行包与模块边界校验全部通过。

> 2026-12-27，Actinium `ea22fbcf`，神秘进阶 2.1.13、Photon v1.3b、Minecraft 1.12.2、
> Cleanroom 0.6.13-alpha、Java 25.0.3、Windows 11、RTX 5090、驱动 616.92。
> 发行包在 1280 × 720 的 WGL Pbuffer 中复验，视距 12 区块。
>
> - GregTech 辉光和游戏在同一视图各绘制一次半透明地形。重复运行延迟光照时，Photon 的
>   `deferred4` 用原有材质重新计算场景色，覆盖了刚画好的星域玻璃。现在每个外层视图只执行一次光照过渡，
>   保留两次地形绘制。递归视图不占用外层的过渡机会。神秘进阶退出绘制时暂停程序匹配，保留外层绑定。
> - 单独修正颜色后，玻璃在墙前显示，背对天空时只剩边框。玻璃已写入世界深度，但 `depthtex1` 仍为 1。
>   Photon 的 `composite1` 将这部分当作透明层背后的天空并按远平面距离添加雾。现在仅在神秘进阶成功绘制后、
>   首个半透明批次之前，额外复制一次世界深度到 `depthtex1`。保留光照前的首次复制和手部绘制前的 `depthtex2`。
> - 五帧各记录到两次地形绘制、一次延迟光照。33 个可见点的玻璃颜色都传到合成入口。逐帧比对整个深度缓冲，
>   279,342 个变化像素均已同步，`depthtex2` 没有变化。三种玻璃在墙前和天空前均可见，前景方块正常遮挡。
>   递归和顺序门户仅做了自动化用例，未在游戏里实测门户或额外复制的帧时间开销。

> 2026-12-27，Actinium `e275b97e`（含 `a480dc21`），[PR #591](https://github.com/Actinium-Dev/Actinium/pull/591)
> 的星域玻璃复验。Windows 11、Java 25.0.4.1、RTX 5090、OpenGL 4.6、驱动 616.92。
> 原版绘制入口被取消的原因和首次验证见下条。
>
> - Photon v1.3b 的 `gbuffers_block` 将输出 0 写入 `colortex1`，后续光照程序按打包的材质读取。
>   神秘进阶输出的是颜色。启用光影时，第 0 遍只标记主视图的队列，延迟光照完成后、半透明几何绘制前，
>   单独写入按当前翻转状态选择的 `colortex0`，沿用世界深度。关闭光影时仍在第 0 遍直接绘制。
>   独立 OpenGL 测试读回了可见和被遮挡的像素，确认材质数据未变，并验证了创建帧缓冲失败时的状态恢复。
> - 神秘进阶 [`c878f8c`](https://github.com/TheCodex6824/ThaumicAugmentation/commit/c878f8c8bf046593343a62e474ca52fb7bf53496)
>   将 `ShaderType` 移到 `api.util`。注入只接收 `CallbackInfo`，现在按方法名匹配并要求恰好命中一次。
>   Java 25 下，Sponge Mixin 0.8.7 和 CleanMix 0.7.2 均在该提交的队列源码夹具上复现旧注入失败。
>   修订包在两种环境下对 2.1.13、2.1.14 发行包和该夹具各命中一次。完整上游开发版启动待验。

> 2026-12-27，Actinium `ea31109d`（基于 `30c06d0b`），Minecraft 1.12.2、Cleanroom 0.6.13-alpha、
> Java 25.0.3、Windows 11、RTX 5090，OpenGL 4.6，驱动 616.92。验证范围为
> [#557](https://github.com/Actinium-Dev/Actinium/issues/557) 中的神秘进阶星域玻璃。
>
> - 神秘进阶在原版 `RenderGlobal.renderEntities` 尾部派发着色器任务。Actinium 完成替代的方块实体绘制后
>   会取消原方法，导致玻璃反复入队，画面只剩边框。现在由主视图的 `WorldDrawStage` 在第 0 遍调用神秘进阶
>   的绘制方法。阴影和嵌套视图不向共享队列追加任务。中断或卸载世界时清理未完成的任务。
> - 使用神秘进阶 2.1.13，关闭光影包，发行包在 1280 × 720 的 WGL Pbuffer 中离屏验证，视距 12 区块。
>   将三种玻璃分别单独放置并拼成 2 × 2，移除后再放置、再移除。1,300 个绘制帧中，每帧 15 块玻璃
>   均各绘制一次，三个效果的画面均有变化，移除后 15 个位置都恢复背景。另有 1,478 次方尖碑回调
>   在第 1 遍入队，均在下一帧第 0 遍完成。12 次绘制前后抽查的程序、矩阵、纹理单元、帧缓冲和视口一致。
> - 神秘进阶 2.1.13 配合 BSL v10.0 时，458 个有玻璃回调的帧中，457 帧画齐 15 块。
>   换用报告中的 2.1.14 并关闭光影包时，1,041 帧中有 1,040 帧画齐。
>   两轮从首次放置到第一张截图之间各有 1 帧分别画了 10 块和 6 块。数量与测试布局的区段分布吻合，
>   未记录区段发布时间，原因待查。两轮首张截图和重新放置后均能看到全部玻璃，移除后背景恢复。
>   方尖碑分别有 504 次和 1,594 次回调，均在下一帧第 0 遍完成。
> - 独立 OpenGL 回归覆盖绘制失败后恢复非零着色程序、矩阵栈、纹理单元和深度写入。
>   开发客户端手测和传送门内的实际画面待验。

> 2026-12-21，Actinium `d11e7e767`（含 `9cb6027a2`，基于 `6871d4c`），Minecraft 1.12.2、
> Cleanroom 0.6.13-alpha、Windows 11、Java 25.0.3、RTX 5090、OpenGL 4.6，驱动 616.92。
> 普通实体的阴影循环中断后，清空实体列表仍会留下待提交的模型。现在仅在循环完成后提交，
> 失败时暂停刷新，先丢弃排队的模型再恢复相机与矩阵。清理错误附在首个异常上。
> 另修复游戏循环在异常时跳过出栈的问题，只弹出本帧新增的模型视图矩阵。
>
> - 提交者已确认新版开发客户端手测通过。启用实体批处理，在 BSL v10.0 与 Complementary Unbound r5.5.5
>   开启实体阴影，检查中断恢复和关闭后重新启用光影。
> - 阴影修订 `9cb6027a2` 的发行包在 260 个模组的隔离客户端中离屏验证，使用 1280 × 720 的 WGL Pbuffer。
>   BSL v10.0 开启普通实体及方块实体阴影。Unbound r5.5.5 使用整合包的 Euphoria 补丁版，
>   通过 `ENTITY_SHADOWS_DEFINE=1` 开启实体阴影。两包各中断普通实体阴影、方块实体阴影和最终全屏合成一次。
> - 普通实体均在已有模型排队的第 2 个实体处中断。阴影阶段退出时，相机、阴影开关、矩阵及栈深均与进入前一致。
>   六次中断都保留原异常，清理期间没有提交模型，两条队列在下一批开始前均为空。
>   恢复页第 1、12、60 帧的主目标与显示输出一致，均可返回标题并重新进入世界。
>   含每次关闭与重开光影在内，21 个稳定画面的视口均为
>   1280 × 720，主目标和显示输出无像素差异。37 个检查点的 GL 回调有效，未报告驱动错误。
> - 连续中断暴露出游戏循环跳过出栈的问题，六次世界中止时的模型视图深度从 2 增至 7。
>   `d11e7e767` 在真实 GL 上连续六次验证外层矩阵、栈深和模式还原，另测重复清理。此增量仅改变
>   游戏循环入口与恢复类。整包重跑两次均因系统内存保护在进世界之前停止，未计入上述六次。
> - `d11e7e767` 构建与回归共 3,592 项通过，含 81 项 OpenGL，5 项跳过。独立 GL 用例另验下一帧旧位置黑色、
>   新位置绿色，以及提交和恢复连续失败时的异常对象。上述中断为受控注入，未确定 Ender IO 披风层首错的原因。

> 2026-12-20，Actinium `37890ad7`，基于 `6871d4c`，Windows、JDK 25、RTX 5090、OpenGL。
> 实体与方块实体调度中断时，原内层 finally 仍会提交不透明批次。现在调度成功才提交，失败时暂停回调，
> 丢弃未提交数据，结束自己取得的 Forge 批次，再还原 GL 状态。主实体、普通方块实体与阴影方块实体
> 分别验证中断期间绘制计数不变、队列为空和下一帧新旧位置的像素。另验 Forge 丢弃四个顶点后下一批可正常上传。
>
> 在合成主体的视口刷新中持续抛出同一对象，原自动关闭会触发异常自抑制。异常退出时先暂停刷新，
> 保留原异常，正常退出仍在投影弹栈前刷新。验证回调次数、两个矩阵栈、VAO、深度、程序选择与主目标像素。
> 标准构建及定向测试共 3,585 项通过，其中 74 项 OpenGL，另有 5 项跳过。

> 2026-12-20，Actinium `0506d05d`（基于 `6871d4c`），Windows、Java 25、NVIDIA GeForce RTX 5090、OpenGL。
> 世界绘制异常可能跳过图层退出回调，眼睛、附魔和透明度声明残留在管线和共享栈里。由外层视图中止该帧，
> 丢弃未提交的批次并恢复填充模式。弹出投影矩阵也可能触发失败的刷新，退出时保留正常刷新顺序，
> 失败后仍释放已取得的矩阵栈，恢复纹理和主目标时暂停批次回调。
>
> 11 个 OpenGL 测试类共 71 项通过。检查连续中断、天空和地形程序选择、两个矩阵栈、主帧缓冲与视口、
> 写入掩码、线框退出和下一次绘制。测试共 3,582 项通过、5 项跳过。独立加载发行包时分别加入和移除
> LoliASM 5.32 的恢复接口及缓冲区 Mixin，10 个区块缓冲区都能自行结束，普通缓冲区只在启用恢复时被重置。
> 在独立模型中，旧式 MCPatcher 砂岩规则仅指定 `metadata=0` 时仍按贴图连接，显式 `connect=block` 仍按方块连接。
>
> 同步主线前，开发客户端手测过光影切换、异常恢复、机器玻璃、发光与资源重载。
> 以下为此前基于 `7294439` 的组合版在 Cleanroom 1.12.2 离屏客户端的记录。
>
> - 关闭光影、BSL v10.0 与 Complementary Unbound r5.5.5 连续切换七段，稳定帧的主目标与最终画面逐像素一致。
>   玩家阴影绘制中断后，恢复界面回到主目标。LoliASM 5.32 重置普通缓冲区时，区块构建线程仍自行结束其缓冲区。
>   EnderIO 5.3.72 披风层最初的类型异常原因仍待确认。
> - MMCE 2.3.3 主批次在关闭光影时也为玻璃启用混合。Lumenized 1.0.3 泛光结束后分别恢复读写目标。
>   Mekanism CE 10.0.5.222 的发光覆盖保留光影包各颜色附件的混合状态。独立 GL 测试另查嵌套和阶段切换。
> - MekanismEnergistics 0.1.5 与 AE2 UEL 0.56.8-novaeng_ver 开启 Forge 光照管线时，仅将八个纯别名指向带 UVL 标记的父模型。
>   开关光影分别检查初载、资源重载和四条按同名方块贴图匹配的 MCPatcher 规则。部件亮度与砂岩接缝仍待目测。
> - DragonCore 2.6.2.9 复用混淆类名时，字体和实体预览分别按实际结构选择注入。旧版目标与联网下发的字体资源待验。

> 2026-12-20，Actinium `beta-0.2.1`（基于 `ce34dbc25`）将视频设置迁移到 TOML。
> 原先早期调试入口优先读取 JSON5，视频设置界面读写 JSON，两个入口可能使用不同的启动选项。
> 现在两个入口共用文件选择规则，首次迁移时从 JSON5 导入明确设置的七项启动调试参数。
> Windows、Java 25 下使用开发实例的旧配置副本迁移并重新保存，137 项的值逐项一致。
> 普通版和调试版通过 Forge 1.12.2 加载检查，用户已完成客户端实测。

> 2026-12-16，非旁观者使用启用 `noClip` 的自由相机进入不透明方块时，原来的地形遮挡裁剪只检查旁观者，
> 导致周围区块消失。现在按渲染实体的穿墙状态和视口所在方块决定是否启用裁剪。Windows、Java 25 下，
> 在 Actinium `2a12ce2cf` 上用模拟方块和相机复现了错误的裁剪判断，修复后同组断言和 Gradle 检查通过。
> 自由相机模组的游戏内画面待验证。

> 2026-12-16：阴影渲染独立遍历实体和方块实体，原先会提交在两个 Forge 绘制阶段均隐藏的对象，
> 并将超出渲染距离的方块实体计入提交数。现在只要任一阶段允许绘制就保留投影，方块实体在提交后计数。
> Windows 开发环境基于 `98809beea` 加本次改动，使用 OpenGL 和 `BSL_v10.1.8.zip` 实测 19,547 轮阴影渲染，
> 采样期间所有候选对象均允许绘制。单元测试覆盖仅允许阶段 0、仅允许阶段 1 和两个阶段均隐藏的情况。

> 2026-12-03 追加：OpenGL + `Revelation-dev.zip` 开启实体阴影重放时，朝日出方向观察会在天空中看到
> 缩小的世界实体，手持普通物品也可触发。`MixinShadowRendererEntities` 原先在安装阴影矩阵前调用
> `ModelPartBatcher.begin`，使 `EntityShadowReplay.beginPass` 保存了主视图逆矩阵。实体模型随后按
> 阴影矩阵记录，主视图重放时无法正确还原世界位置。修复将批处理开始移至
> `setupEntityShadowState` 之后，并在 `teardownEntityShadowState` 前提交，提交抛出异常时也会恢复
> 原矩阵和相机状态。验证包基于 Actinium `8fdbabb55`，同时包含本修复与无尽贪婪修复 `2720116a3`，
> 产物为 `Actinium-beta-0.1.1-8fdbabb55-shadow-entities-test.jar`。用户在 Windows `crl_t` 生产实例、
> OpenGL、`Revelation-dev.zip`、`enable_entity_shadow_replay=true` 下确认问题修复。独立修复与综合
> 测试包均通过 `./gradlew check build --no-daemon --no-parallel --max-workers=1`。

> 2026-12-03：应用使用默认 `colortex0` 雾色的光影包时，清屏分组键在哈希探测中对空颜色调用
> `equals`，导致管线创建失败。修复后，按颜色、宽和高比较并计算哈希，绘制时仍读取当帧雾色。
> 在 Windows、Java 25 和 fastutil 7.1.0 下，用 `fe97f37c` 的分组键复现了异常。
> 修复后的同一用例连续运行 256 次，每次都将 16 个同尺寸缓冲分成雾色、白色和透明黑色三组。
> [客户端日志](https://mclo.gs/3R9ud8K)

> 2026-11-22 追加：LibrarianLib Continuous（CurseForge `1058274:6617935`）的方块发光回调在
> Actinium 快速区块构建后仍尝试回写原版 `BufferBuilder`。快速路径将顶点写入区块网格缓冲区，
> 因此 Random PSIdeas（`302313:3215550`）发光板可触发 `GlowingHandler.relightQuads` 越界。
> 修复后，快速路径按 LibrarianLib 的方块处理器逐 quad 写入发光 lightmap，并跳过对原版缓冲区
> 的回写；走原版渲染路径的方块继续使用 LibrarianLib 的回调。Actinium `0b21f7be` 加本修复的
> 构建在 Windows 11、Java 25、Cleanroom 0.6.13-alpha、关闭光影的整合包中进入世界，
> CleanMix 日志确认兼容 Mixin 已应用，客户端日志未再出现该越界；开光影的视觉效果待验证。

> 2026-11-18 追加：BSL_v10.1p1 下，关闭世界附魔光效后丢出附魔书会让后续实体全部进入
> `GLINT` 发光程序，已修复并由用户实机确认。`MixinRenderItemDroppedInstancing` 在 `HEAD` 取消
> `renderEffect`，而 `RenderItemIrisMixin` 在同一阶段已设置 `SpecialCondition.GLINT`，方法不再执行
> `RETURN` 清理。修复后 `DroppedItemInstancer.beginGlintScope` 与 `endGlintScope` 只在
> `shouldRenderEffect()` 允许时改变光效状态，取消路径不进入 `GLINT`；手持和背包光效保持原行为。
> `RenderItemIrisMixinTest` 先复现状态残留再验证修复，`DroppedItemInstancingGLTest` 与
> `./gradlew check build --no-daemon` 均通过。修复 commit `8c3553a7`。

> 2026-11-15 追加：性能指示器（issue #247，Actinium `06228a414f26`）加入独立双列拖放设置界面、
> FPS / 1% Low / 内存 / CPU / GPU / 显存六类指标和 100–2000ms 刷新间隔。HUD 在
> `RenderTickEvent.END` 绘制，避开 StellarCore/Gnetum 的 HUD 缓存；OSHI 采样使用独立守护线程，
> 不受支持的字段显示 `N/A` 并记录日志。`./gradlew check build --no-daemon` 通过。
> crl_t 生产实例验证环境为 Windows 11、Java 25.0.4.1、RTX 5070 Laptop（驱动 621.24）和
> SDL GPU/Vulkan；用户在该环境发现 1% Low 文案显示 `Format error`，已定位为 `.lang` 中 `%` 未转义，
> 三份语言文件改为 `%%` 并加入真实 `Locale.formatMessage` 回归测试。六类硬件数据、拖放与刷新频率、
> 光影及 StellarCore/Gnetum HUD 缓存组合仍待完整实机回归。

> 2026-11-07 追加：Derivative Main d24.4.14 的普通草与部分单格花不摆动、双格高草上下段分离已修复。
> ID 映射只在显式声明 `11202` 时使用旧版分支，其他包统一使用现代条目；修复条件块续行丢失
> `short_grass` 的问题并保持规则声明顺序。双格植物上半格按实际状态的品种生成 `0x8 | variant`，
> 不再使用朝向元数据。空锅与水锅水位分别映射，无 `water_cauldron` 时裸 `cauldron` 保留通配。
> 原版缺失的现代名称可解析到唯一同 registry path 的模组方块，多个同名提供者时不建立映射。
> `./gradlew build --no-daemon` 通过，用户在 crl_t 生产环境确认普通草、单格花、双格高草及
> Farmer's Future Delight 1.5.1 蓝色矢车菊正常摆动，详见
> [docs/compat/derivative.md](compat/derivative.md)。

> 2026-11-04 追加：Farmers-Future-Delight 的含水方块在光影下按承载方块材质渲染（水面没有波浪/反射/
> 折射，包侧的水下雾与水体合成不生效）已做兼容——模组自有方块在含水时 `getMaterial` 返回
> `Material.WATER`，水面 quads 由 `WaterloggedPlantBakedModel` 只在 TRANSLUCENT 层输出；模组在
> OptiFine 下靠替换 `ShadersVertexBuilder.pushEntity` 的方块状态让水面带上水的 `mc_Entity`，
> 并靠替换 `RenderChunk.canRenderInLayer` 让携带注入属性的原版方块进入 TRANSLUCENT 层，这两处
> 在 Actinium 的区块管线里都不存在。修复新增 `compat/farmersfuturedelight`（`Mods` 门控、
> 不引用模组类）：mesher 层判定补上含水方块的 TRANSLUCENT 层，`VintageBlockRenderer` 与
> `VintageChunkBuildContext.beginVanillaBlockRender` 在该层按水写出（水的 block id、fluid
> renderType、fluid 材质，光照仍取承载方块）。`./gradlew check` 通过，2026-11-05 用户在
> Cleanroom 0.6.13-alpha + Java 25.0.4.1 的整合包实例复测确认（Actinium `ef89ffd9`、
> Farmers-Future-Delight 1.5.1、Complementary Unbound r5.9.3 与 MakeUp-UltraFast 9.4c、
> RTX 5070 Laptop / 驱动 621.01、Windows 11），详见
> [docs/compat/farmersfuturedelight.md](compat/farmersfuturedelight.md)。

> 2026-10-17 追加：AE2 Unofficial Extended Life 0.56.6 的已供电 ME 控制器彩色光效随距离变淡、
> 最终"像没通电"（issue #191）已修复并由用户实机确认——控制器是 `BlockRenderLayer.CUTOUT`，
> vanilla 只给 `CUTOUT_MIPPED` 开 mip 采样（`EntityRenderer` 在 CUTOUT 层前后
> `setBlurMipmap(false, false)`），而 Actinium 把两个 cutout 层并进同一个 mipmapped 通道，且
> 着色器从未消费 `Material` 的 `useMip` 位，于是 1px 细线在 mip LOD 上升后被 alpha test 蚀掉。
> 修复为 `CUTOUT` 材质 `mipped = false` + 着色器 `textureLod(..., 0.0)`，不增加 draw pass；
> `./gradlew check` 通过，详见 [docs/compat/ae2.md](compat/ae2.md)。

> 2026-10-19 追加：Forge SplashProgress 绘制内存条时的启动崩溃（issue #216）已修复。客户端 reset 与 splash
> 线程绑定 VAO 可并发执行；旧实现清空 `VertexAttribState.current`，`onBindVertexArray` 随后在重算 client-side
> attribute 数量时读取到 null。修复将 VAO map 的生命周期操作串行化，并在 reset 后为当前绑定 VAO 建立空状态数组；
> 计数从本次绑定的数组快照计算。旧实现上的回归用例复现 NPE，修复后 `./gradlew check --no-daemon` 通过；用户
> 确认 dev 客户端可正常启动。提交 `7a5b9361`，报告环境与验证细节见
> [docs/compat/forge-splash-progress.md](compat/forge-splash-progress.md)。

> 2026-10-19 追加：方块选择框在某些观察方向出现斜线（[issue #21](https://github.com/Q-Engineering-Source/Actinium/issues/21)）
> 已修复，用户确认实机验证完成。原版 `RenderGlobal.drawBoundingBox` 用 `GL_LINE_STRIP` 串起包围框，
> 并用透明端点隐藏连接段；Actinium shader 的平滑颜色插值使两条斜向连接段仍有可见透明度，
> 随观察方向及深度遮挡显露。修复由 `BoundingBoxOutline` 生成 12 条独立的 `GL_LINES` 边，
> 经现有 `MixinRenderGlobal` 接入独立包围框绘制入口，保留传入的边界、颜色和透明度。
> 验证产物为 `Actinium-alpha-0.0.13-b99034f8.jar`（基于 `b99034f8` 的
> `fix/block-selection-outline` 工作区）；用户未逐项记录光影包、模组、Java/Cleanroom 版本和硬件环境。
> `./gradlew check build --no-daemon` 通过：791 项测试，0 失败、4 跳过；新增 4 项直接使用
> `BufferBuilder` 验证原版斜向连接段、完整及非完整方块的 12 条独立边、颜色和透明度。
> 测试用 `ClippingHelperImpl` 同步恢复原版继承关系和构造入口，保证可直接加载 `RenderGlobal`。

> 2026-11-02 追加：Complementary Unbound r5.9.3 + Cleanroom 0.6.13-alpha 下，手持 `minecraft:piston`
> 开启光影后首帧崩溃（[issue #251](https://github.com/Q-Engineering-Source/Actinium/issues/251)）已修复，
> 用户实机确认。崩溃发生在 `beginLevelRendering` 的帧监听器：`IdMapUniforms.HeldItemSupplier` 每帧调用
> `IrisItemLightProvider.getLightEmission`，旧默认实现用 `ItemBlock.getMetadata` 的返回值反推方块状态；
> 活塞的物品 `ItemPiston` 恒返回 `7`，`BlockPistonBase.getStateFromMeta(7)` 中的 `getFacing` 返回 null，
> `withProperty(FACING, null)` 抛 `IllegalArgumentException`，粘性活塞同样受影响。`Item.getMetadata` 的语义
> 是放置到世界时写入的 metadata，不能当作状态索引。修复改为读取 `block.getDefaultState().getLightValue()`，
> 与 Iris 对 block item 的处理一致；火把 14、萤石 15、红石火把 7、未点亮的红石灯与熔炉 0 等手持发光值
> 保持不变。新增回归测试复现旧实现的原异常文本，覆盖活塞与粘性活塞返回 0、火把发光大于 0、非方块物品
> 返回 0；`./gradlew check --no-daemon` 通过，用户确认手持活塞与粘性活塞不再崩溃、火把动态光照仍在。
> 修复 commit `1e3b7270`。

> 2026-10-18 追加：Actinium 0.0.12 alpha + Cleanroom 0.6.13-alpha 下，Complementary Reimagined r5.9.3
> 与 Derivative Main d24.4.14 手持火把完全没有动态光照。根因是 `ItemIrisMixin` 只把
> `IrisItemLightProvider` 接口加到 `Item`，而 provider 默认恒返回 0；`IdMapUniforms` 因此每帧向
> `heldBlockLightValue` / `heldBlockLightValue2` 提供 0。修复后 provider 默认实现按 `ItemBlock` 的栈元数据
> 还原方块状态并读取其发光值；非方块物品保留 0，特殊物品可覆盖 provider。用户在 dev 环境确认手持动态光照
> 已恢复；Gradle `compileJava` 与 IDEA 构建通过，JUnit/check 未运行。实现见
> [IrisItemLightProvider](../shader/src/main/java/net/irisshaders/iris/api/v0/item/IrisItemLightProvider.java)。

> 2026-10-07 追加：GVCLib 9.10 + GVCReversion2 alpha.10.2 第一人称持枪（issue #198）的模型/贴图
> 错误与光影下亮度突变已修复并由用户实机确认——枪体/手臂模型不写逐顶点亮度，GLSM 的 lightmap
> 属性默认值取全局残留值（实体、全亮 flash、GUI 240/240）所致；修复为逐帧钉住玩家亮度，并将
> 枪械绘制路由进 Iris 手部 pass 单次执行，详见 [docs/compat/gvclib.md](compat/gvclib.md) 与下方
> [模组与环境](#模组与环境) 的 GVCLib 行。
> 
> 2026-10-10 追加：第一人称手持染色玻璃被水面和云层遮挡的问题已修复。用户反馈该问题不限于 BSL；根因是
> `HandRenderer` 依据光影包可选的 `layer.*` 覆盖表分类手持透明方块，未声明覆盖的包会让染色玻璃留在较早的
> `HAND_SOLID` pass。现在改用 Minecraft 方块自身的 `getRenderLayer()`，因此不依赖光影包元数据。
> Cleanroom 0.6.12-alpha + BSL 10.1.8，用户实机确认手持蓝色染色玻璃时水面和云层不再遮挡；此次记录未逐包列出
> 其他光影包版本。`./gradlew compileJava --no-daemon` 通过，自动化 `check` 未运行。修复 commit `9a6d8c17`。

> 2026-10-09 追加：Derivative Main d24.4.14 开启景深（DoF）后创建光影管线失败（`composite3.vsh`
> 编译报 `assignment to non-lvalue`）并回退原版渲染的修复——该包在 composite3
> （`program/Post/Temporal.vert`）中自声明 `flat out/in float centerDepthSmooth` varying 并在
> vertex 阶段自行计算（colortex5 跨帧反馈），而 `CompositeDepthTransformer` 把该名字的**所有**声明
> 无差别重定向到引擎供值纹理，赋值目标被改写成 `texture2D(...).r = ...` 这一非左值赋值；DoF 关闭时
> 相关代码被预处理移除，故表现为"首次加载正常、打开 DoF 后必现"。修复为仅当该 stage 声明的是
> `uniform`（引擎供值的 OptiFine 约定路径）时才重定向，包自有 varying/局部变量保持原样，替换串同时
> 对齐 GTNH 上游改用 `texture()`。离线回归测试修复前复现输出与生产日志逐字一致，`./gradlew check`
> 通过，用户实机确认（commit `b40e8427`），详见 [docs/compat/derivative.md](compat/derivative.md)。

> 2026-10-02 追加：ScalingGUIs 1.12.2-1.0.3.1 与 RSO 页 GUI Scale 滑块的冲突已做兼容——检测到该
> mod 时，Actinium 将滑块替换为复用其 "GUI Scales" 文本的无背景按钮，并直接打开其配置 GUI；未加载时
> 维持原滑块。实机验证待用户确认，详见 [docs/compat/scalingguis.md](compat/scalingguis.md)。

> 2026-09-30 追加：Immersive Engineering 0.12-98 Garden Cloche 在 shader 下玻璃不透明（issue #197）已修复；
> 用户确认 Solas Shader V3.7b 下玻璃恢复半透明。根因是 `ProgramId.BlockTrans` 默认强制关闭 blend，
> 锁住 GLSM 后延迟了方块实体自身的标准 alpha blend 请求；移除该默认值后，shader pack 显式 blend directive
> 仍优先。ITT 3.2 与 Photon v1.3b 仍受其 1.12.2 block shader fallback 限制，见
> [docs/compat/immersiveengineering.md](compat/immersiveengineering.md)。验证基于分支
> `fix/ie-cloche-transparency`（`c318ed54`）。

> 2026-09-29 追加：LittleTiles 1.5.87 在 shader 下与普通整块光照不一致（issue #193）已由用户在
> Photon v1.3b dev 环境确认修复；验证场景含相邻原版橡木木板、ArchitectureCraft shape 与 LittleTiles
> 方块。根因、quad 光照拆分及缓存期间保留 shader block context 的细节见
> [docs/compat/littletiles.md](compat/littletiles.md)；ArchitectureCraft 1.12-3.108 的同类路径见
> [docs/compat/architecturecraft.md](compat/architecturecraft.md)。原 issue 也报告 Solas 与其他 shader
> pack，跨包回归尚未完成，因此两项只记录本次已测场景。

> 2026-09-24 追加：Better Biome Blend Continued 1.2.0 + RLFoliage 2.5.3（issue #162）区块构建线程
> 崩溃已修复——BBB 在 `BiomeColorHelper#getGrassColorAtPos` 等入口按 chunk 预计算混合颜色，并遍历该
> chunk 的 3×3 chunk 邻域读取 biome；构建 origin 邻居 chunk 时这一遍历会伸到快照（origin chunk ±1）
> 之外，而 `WorldSlice#getBiome(BlockPos)` 把相对 chunk 索引直接当数组下标，chunk 618 相对基准
> 619 的 z 偏移 −1 遂变成 `sections[-4]`（`Index -4 out of bounds for length 64`）。修复为把 biome
> 查询抽成 `BiomeLookup`：越界坐标夹到快照边缘（最近处的 biome 优于固定 PLAINS 兜底），未持有快照或
> 缺失数据返回 PLAINS，坐标以 long 做差避免极端坐标回绕。回归测试与红-绿验证通过，实机验证待用户
> 确认，详见 [docs/compat/betterbiomeblend.md](compat/betterbiomeblend.md)。

> 2026-09-25 追加：ReplayMod 1.12.2-2.6.13 使用 BSL_v10.1p1 导出视频时崩溃已修复并由用户实机确认——
> ReplayMod 在视频捕获时取消 `RenderGlobal.drawSelectionBox`，旧 outline HEAD/RETURN 注入因此漏掉清理；
> PBO 捕获调用的 `glReadPixels(..., long)` 也缺 GLSM 路由。修复细节及 Cleanroom 实测环境见下方
> [ReplayMod 行](#模组与环境)和 [docs/compat/replaymod.md](compat/replaymod.md)。

> 2026-09-23 追加：GalaxySpace + AsmodeusCore 1.0.4 夜晚自定义天空显示错误（issue #164）的修复——
> 见下方 [模组与环境](#模组与环境) 的 GalaxySpace 行与
> [docs/compat/galaxyspace.md](compat/galaxyspace.md)。根因在 glsm 的颜色缓存语义：GS 的
> `SkyProviderBase#render` 用 `glColor3f(skyColor - playerY/400)` 画天球，夜晚该值为负，而
> GL 规范要求 `glColor*` 在 API 边界把分量钳到 [0,1]（原版即得黑色），`changeColor` 却把负值
> 原样缓存，FFP 的 `sanitizeUniformColor` 遂把合法夜色误判为 `clearCurrentColor` 的 dirty
> sentinel 而上传不透明白色，夜空整体发白、银河贴图呈灰块。修复为 `changeColor` 入口统一
> `Color4.clamp01`（sentinel 直写缓存不经过该路径，既有契约测试不变），
> `./gradlew check` 通过，用户实机确认夜晚天空恢复正常、白天与 JourneyMap/GUI 无回归。

> 2026-09-23 追加：LagGoggles 5.9 + TickCentral 3.2（issue #166）共存启动崩溃已修复——其
> `RenderManagerTransformer` 把 `RenderManager.renderEntity` 的方法体搬进 `laggoggles_trueRender`、
> 只在原方法留下转发桩，`RenderManagerIrisMixin` 原有 `@Redirect` 的调用点因此消失，`require = 1`
> 校验失败让 `RenderManager` 类变换整体失败（下游表现为 ContentTweaker `NoClassDefFoundError` 与
> 启动崩溃）；修复为把实体上下文 hook 的锚点从调用点移到方法入口（`@WrapMethod` 包裹
> `renderEntity` / `renderMultipass`），并删除同样依赖调用点的透传 `@Redirect`。字节码锚点契约测试
> （复刻 TickCentral 搬迁变换）与 `./gradlew check` 通过，实机验证待用户确认，详见
> [docs/compat/laggoggles.md](compat/laggoggles.md)。

> 2026-09-22 追加：Xaero's Minimap 26.5.1 / World Map 1.46.0 / XaeroLib 1.7.3（issue #175）地图地形
> 渲染成 64×64 纯色方块的修复——见下方 [模组与环境](#模组与环境) 的 Xaero 行与
> [docs/compat/xaero.md](compat/xaero.md)。Xaero 用 `POSITION_TEX_TEX_TEX`（每个顶点 4 组 UV，分别
> 对应 legacy texture unit 0..3）配合 unit 0/2/3 的固定管线 `GL_COMBINE` 绘制地形，而 Actinium 的
> BufferBuilder 顶点格式映射把 UV `index`≥2 解析为 `-1`（只有 unit 0/1 有属性槽），unit 2/3 的属性槽
> 既不 enable 也不下发指针，FFP 顶点着色器遂退回逐次绘制常量 `u_CurrentTexCoord2/3`（Xaero 从不设置，
> 即 (0,0,0,1)），每张 64×64 区块贴图只采到一个纹素。修复为 UV 元素统一走
> `Usage.uvAttributeLocation`（0→2、1→3、2→5、3→6），与顶点着色器声明的槽位同表；无槽单位改为
> 一次性告警而非静默丢弃。dev 实机确认小地图与世界地图地形恢复细节（用户截图对比）。

> 2026-09-22 追加：同一 issue 下世界地图图标按钮的白底也已修复——Xaero 的
> `RadarRenderer#postRender`（仅「实体雷达」启用时注册，世界地图复用小地图的元素渲染器）关闭 alpha test
> 且不恢复；而 vanilla `FontRenderer.drawString` 第一行的 `enableAlpha()`
> （`FontRenderer.java:235`，全类唯一的 alpha/blend 调用，且无任何 `disableAlpha`）从不恢复，原版因此
> 总能把该泄漏顺手盖回去。Actinium 的 `BatchingFontRenderer` 忠实恢复 alpha test，抹掉了这个副作用，
> 泄漏遂第一次生效，令 `GuiTexturedButton`（覆写 `drawButton`，不像 vanilla `GuiButton` 那样自己
> `enableBlend()`）在 `alphaTest=false` + `blend=false` 下把图集透明像素写成不透明白底。修复为让批量
> 字体渲染收尾保持 alpha test 启用、对齐 vanilla 的净效果。用户实机确认，详见
> [docs/compat/xaero.md](compat/xaero.md) 的「根因」小节。

> 2026-09-19 追加：CensoredASM / Chibi 5.33（issue #159）共存启动崩溃已修复——其
> on-demand animated textures 在 `TextureMap.updateAnimations` 与 `BufferBuilder.tex` 上
> 与 Actinium 双重 overwrite（同优先级注入冲突导致 `TextureMap` 类变换失败），其
> `squashBakedQuads` 又会改写 `MixinBakedQuad` 所 `@Shadow` 的 `BakedQuad` 字段。修复为提供
> `org.taumc.celeritas.core.CeleritasLoadingPlugin` 探测标记类，让 LoliASM 走它自带的
> Celeritas 让位路径（两组特性一起关闭）；dev 实机验证通过，详见
> [docs/compat/censoredasm.md](compat/censoredasm.md)。

> 2026-09-18 追加：Distant Horizons 3.3.0-1.12.2（`maven.modrinth:uCdwusMi:Sa0ttGJr`，Actinium
> `6e66a3c7`）实机回归通过——六包光影 + DH LOD、无光影 LOD/雾色/天空盒、进出世界/维度切换
> （用户实机确认，详见 [docs/compat/dh.md](compat/dh.md)）。

> 2026-08-31 追加：Photon v1.3b 水面不生效（水面保持原版贴图、仅余微弱反光）的修复——
> 根因不在水面渲染路径，而在 block.properties 的版本条件求值：Photon 把全部 modern 方块映射
> 放在 `#if MC_VERSION >= 11300` 段内，`#else`（1.12 段）为空；`IdMap#hasLegacySection` 此前
> 只要见到 MC_VERSION 条件的 `#else` 分支就判定包内含 legacy 段，于是以真实 MC_VERSION=11202
> 交给 jcpp 求值，modern 映射段被整体剔除，方块 ID 映射表为空（`block-meta-map present=false`、
> 全部方块 `shaderBlockId=-1`），`mc_Entity` 全部失效，水面因此不被识别为 `MATERIAL_WATER`。
> 修复后 `#else` 分支必须含实际映射行才判 legacy 段（空 fallback 的包如 Photon 继续走
> MC_VERSION=260101 的 modern 伪装路径 + legacy 名展平）；Complementary 的 `#elif >= 10800`
> 实质段路径不受影响。验证：dev 运行，`block-meta-map present=true`、水面采样
> `blockId=10001`（water 与 flowing_water 双映射），水面效果正常（用户实机确认）。

> 2026-08-24 追加：改 mipmap 后地形方块概率性消失（无光影与光影下均出现）的修复——见下方
> [mipmap 与地形渲染](#mipmap-与地形渲染)。根因有两点：(1) terrain shader 用三参数 `texture()`
> 按片元偏导选 mip 层，mip 级别改变后 UV 接缝处偏导取到未定义层返回 alpha≈0，被 cutout 的
> alpha 测试裁掉；(2) 地形材质 `mipped` 位硬编码为 true，mipmap 关闭时仍请求 mip 采样。修复后
> 采样改为由 GL 过滤状态决定 mip 层，材质位随实时 mipmap 级别生成，并与 atlas 过滤状态一致。
> 验证：RSO 界面反复切换 mipmap 0↔4 共 10 次，无方块消失（commit `64b9c32`、`f94dfa6`、
> `43aefae`，dev 运行）。

> 2026-08-16 追加：VoxelMap 1.9.25（分支 `fix/voxelmap-minimap-black`）小地图黑屏修复验证——见下方
> [模组与环境](#模组与环境) 的 VoxelMap 行与 [docs/compat/voxelmap.md](compat/voxelmap.md)。

> 2026-08-18 追加：Depths Update（issue #68）扩展世界高度（默认 -64..320，可配 -256..512）下
> Y 范围 0-255 之外方块不渲染的修复——见下方 [模组与环境](#模组与环境) 的 Depths Update 行。
> 根因是渲染器硬编码 0-255 的 section 范围，且 Depths 自带的 celeritas 兼容 mixin 指向
> 重构前的 `org.taumc.celeritas.impl.*` 类路径而不生效（该类路径已随 2026-09-14 兼容桥移除
> 彻底删除）；修复改为从 Depths 公开 API
> （`DepthsUpdateAPI.getHeightInfo`）推导 section 范围，并按其 storage 布局映射读取（commit
> `6d8fc24`，dev 实测 Y<0 与 Y>255 区域正常渲染）。

> 2026-08-18 追加：EnderIO CEu 5.4.2 流体罐在光影开启时罐内液体不渲染的修复（#58）——见下方
> [模组与环境](#模组与环境) 的 EnderIO 行。根因是 Iris celeritas 地形接口对所有 terrain pass
> 无条件强制 `glDepthMask(true)`，translucent 层里的罐体玻璃窗因此写出深度，遮挡了其后绘制的
> TESR 液体；修复后 translucent terrain pass 在主 pass 不再写深度（与 vanilla 语义一致），
> 阴影图 pass 与不透明 pass 保持写深度。

> 2026-09-14 追加：Celeritas 兼容桥（`celeritas` mod id 与 `org.taumc.celeritas` API 镜像）已
> 整体移除，Celeritas 系 addon 改为直接适配 Actinium 主实现（renderer 绑定面由
> `VintageBlockRendererBindingContractTest` 锁定）。已知回归：外部已发布的 **celeritas-extra**
> 在 mcmod.info 硬依赖 `celeritas` mod id，将拒绝加载，需其作者发布 Actinium 适配版；
> celeritas-dynamic-lights / celeritasleafculling 的已发布版本失去选项页与 renderer 增强，
> 但其 vanilla 注入的核心逻辑仍生效，二者本地源码的 Actinium 适配方案已立项。

> 2026-09-02 追加：上述修复曾被 #85（`da83c59`）回潮——该提交把 translucent terrain pass
> 翻转为写深度，依据的"vanilla 半透明阶段保持写深度"前提不实：vanilla 1.12.2 将整个
> translucent 阶段（半透明地形 + pass-1 方块实体重绘）包在 `depthMask(false)` 内
> （`EntityRenderer` 约 1539/1564 行），储罐玻璃先写深度便遮挡了其后渲染的流体 TESR，
> 有无光影均不显示。修复为 translucent pass 恢复不写深度
> （`VintageRenderPassConfigurationBuilder`），水 pass 保持写深度；光影路径由
> Iris celeritas 接口对 translucent 语义 pass 统一不写深度兜底。无光影/光影双路径、
> 水与玻璃叠层、mipmap 切换均回归通过。

> 2026-08-18 追加：Snow! Real Magic! 0.7.4（issue #35）带雪栅栏不渲染的修复——见下方
> [模组与环境](#模组与环境) 的 Snow! Real Magic! 行。根因是 SRM 把被雪覆盖的方块替换为携带
> `SnowTile` 的 `snow_layer`，并只在 `BlockRendererDispatcher.renderBlock` 内重绘被覆盖方块，
> 而 Actinium 的快速区块渲染路径直接走 baked model、从不调用该入口；修复让 SRM 的
> `snow_layer` 块退回 vanilla dispatcher 路径（`6aee395`，dev 运行验证通过）。

> 2026-08-20 追加：TC4 Research Port: Reborn（issue #74）旧版 Tessellator 的 GUI 卡死修复——见下方
> [模组与环境](#模组与环境) 的 TC4 Research Port: Reborn 行与
> [docs/compat/oldresearch.md](compat/oldresearch.md)。dev 人工回归确认研究笔记 GUI 不再卡死，
> 优化后约 500+ FPS，与背包界面同量级；研究树视觉回归仍待补充。

> 2026-08-29 追加：HBM's Nuclear Tech - Community Edition 2.5.0.5 的机器黑色剪影、
> lightmap 和深度状态异常修复——见下方 [模组与环境](#模组与环境) 的 HBM 行。
> dev 实际场景回归覆盖 FENSU 与其他 HBM 机器，模型不再显示为黑色剪影。

> 2026-09-02 追加：BetterPortals Refitted 0.4.1 末地传送门无看穿效果（洞口只见星野贴图）+
> 视觉位置低约一格 + 修复后星野被拉成竖直条纹的修复——见下方 [模组与环境](#模组与环境) 的
> BetterPortals Refitted 行与 [docs/compat/betterportals.md](compat/betterportals.md)。
> 三层根因叠加：compat shader 预处理器条件求值 bug 致 `render_portal` 的 `sampler` 失活；
> `TileEntityEndPortalRendererIrisMixin` 无条件劫持使 BPR 合成 TE 的星野叠加失去原版
> blend 钩子语义；glsm texgen 顶点着色器的逐分量写入模式被 NVIDIA 驱动 DCE 掉
> `u_TexGenEyePlaneS`。

> 2026-09-07 追加：Gnetum 1.4.3 HUD 分帧缓存与 Actinium 共存时半透明 HUD 元素（聊天背景、
> 字幕、BossBar 等）透明度错误并随缓存 pass 轮转隔帧闪烁的修复——见下方 [模组与环境](#模组与环境)
> 的 Gnetum 行与 [docs/compat/gnetum.md](compat/gnetum.md)。根因与 StellarCore HudCaching
> 同族：glsm 重定向架空了 Gnetum 挂在 vanilla `GlStateManager.blendFunc` /
> `OpenGlHelper.glBlendFunc` 上的预乘 alpha 覆盖钩子，缓存 FBO 写入直 alpha 而 blit 按预乘
> 合成；修复为 `GnetumHudCachingCompatTransformer` 把 `Gnetum.rendering` 窗口镜像到
> `GLSMConfig.hudCacheOverride`（commit `5d820b0e`，生产实机回归已确认）。

> 2026-09-07 再追加：Gnetum 与 Revo UI 共存时打开/关闭 GUI 背景渐变随缓存 pass 轮转
> 闪烁——Gnetum 把 uie 的 `RenderGameOverlayEvent.Post` 监听器收入分帧缓存，Actinium 的
> 渐变 defer/replay 管线因此被降为 1/3 帧率；修复为缓存捕捉窗口内
> （`hudCacheOverride`）渐变直接画入缓存 FBO 而非 defer（commit `edf7c6f2`，复刻无
> Actinium 时的已知良好路径），build 全绿、生产实机回归待确认。注：Gnetum 的 modid
> 解析依赖 legacy Forge `ASMEventHandler.toString()` 前缀，在 Cleanroom 下整体失效
> （全部落入 `gnetum_unknown` 桶），按 modid 排除的方案不可行。

> 2026-09-21 追加：HBM's Nuclear Tech - Community Edition 2.5.0.5 第一人称手持 Sedna 系武器
> （SPAS-12、M2、Uzi 等）时画面深度崩坏——见下方 [模组与环境](#模组与环境) 的 HBM 行与
> [docs/compat/hbm.md](compat/hbm.md)。根因为 HBM 只认 OptiFine 的光影探测
> （`net.optifine.shaders.Shaders`，Actinium 不提供故恒为 false），于是在 Iris 的手部 pass
> 内走"无光影"分支清空主 framebuffer 深度，破坏 `depthtex0`;修复为把该探测接到 Actinium
> 自己的光影状态，并用 `HandRenderer.DEPTH`（0.125）的投影压缩替代 OptiFine 的
> `applyHandDepth`。Complementary Reimagined r5.5.1 + Distant Horizons 实测确认。

> 2026-09-21 追加：NTM-Space 0.9.2 的 Stardar（系统地图）GUI 一打开即崩溃的修复
> （issue #170，`Unsupported HBM RenderUtil attribute bits: 0x4`）——见下方
> [模组与环境](#模组与环境) 的 HBM 行与 [docs/compat/hbm.md](compat/hbm.md)。
> `HbmRenderStateCompat.toGlMask` 将未映射的 HBM attribute 位按 HBM 原有语义忽略；
> 星图实机确认待补充。

> 2026-09-22 追加：MMCE 使用的方块隐藏（Component Model Hider 1.0，modid
> `component_model_hider`）在 Actinium 下整体失效的修复——见下方
> [模组与环境](#模组与环境) 的 Component Model Hider 行与
> [docs/compat/component-model-hider.md](compat/component-model-hider.md)。该模组把隐藏实现挂在
> `RenderChunk.rebuildChunk` 上（`@Redirect` 掉 `BlockRendererDispatcher.renderBlock` 并在其前后
> 置位 `MultiblockWorldSavedData.isBuildingChunk`），而 Actinium 的区块网格由
> `ChunkBuilderMeshingTask` 生成、从不调用该方法，于是 `isBuildingChunk` 永不置位、
> `isModelDisabled` 恒为 false：隐藏方块照旧入网格，其邻面 redirect 与 CCL 钩子也全部空转。
> 另外 1.12.2 的 `Block.doesSideBlockRendering` 并不存在（该模组的 `BlockVisitor` 在 1.12.2
> 静默跳过），邻面规则只由 `BlockModelRenderer` 系列 redirect 承担，而 Actinium 快速路径自己
> 调用 `shouldSideBeRendered`、不经过它——因此修复分两半：网格构建期置位 `isBuildingChunk`，
> 隐藏位置跳过模型渲染，并由 `VintageBlockRenderer` 补上"邻格隐藏则该面仍绘制"的规则；
> 隐藏方块仍照原版语义参与 section 可见性（原版 `VisGraph.setOpaqueCube` 本就在 redirect 之外）。
> TESR 那一半本就幸存（其 `getRenderer` 注入不经门控）。实机验证待做。

> 2026-11-21 ?????issue #323?????????????????? TESR ?????
> Iris ???????? `BEACON_BEAM` ????????????????????????
> ?????????????????????? `renderBeacon` ?????? `finally` ?
> ????????????????????????????? GreedyCraft II ?
> ?8????????? `ComplementaryShaders_v4.7.2` ????????????

## 光影包

2026-12-30，Actinium `9a55ac060`。在 RTX 5070 Laptop、驱动 621.47、JDK 25.0.4.1 上，Complementary Reimagined r5.9.3 和 Eclipse 8.1 的选定程序通过离屏变换与 SPIR-V 验证。[Iris 1.12.5 兼容记录](iris-capabilities.md)列出光影包接口、移植群系匹配、56 个包的解析对照和性能数据。游戏内画面和帧时间待实测。

2026-12-21，BSL v10.0 与 Xaero’s World Map 1.47.0 的[周期性地图更新停顿](compat/xaero.md#bsl-下的周期性地图更新停顿)
已在开发客户端手测通过。以 Actinium `7294439` 加本次逻辑在 Cleanroom 0.6.13-alpha、Java 25、RTX 5090 上
进行 4K 离屏对照，三次地图更新整帧从约 4.5 秒降至 22～30 毫秒，平均提交帧率下降 2.4%。

2026-12-23，在 `b2f5962c0` 上修订[限帧时的等待统计](compat/xaero.md#限帧时的等待统计)。
交换前按世界和光影状态决定是否记录标记，交换后将标记等待计入 GPU 时间，再开始下一帧的 CPU 计时。
普通双缓冲窗口下的限帧表现待复测。

解压后的光影包必须在根目录直接包含 `shaders/`。原先列表递归查找子目录，会列出加载器无法打开的
`Pack/Wrapper/shaders/`。现在选择列表、拖放导入和预编译列表都按加载路径检查目录，ZIP 仍支持嵌套目录。
2026-12-16，在 Windows、Java 25、Actinium `2a12ce2cf` 加本次修改的环境中，临时目录和 ZIP 测试覆盖了
直属目录、嵌套目录、同名普通文件、光影包存放目录和嵌套 ZIP。游戏内导入待验证。

| 光影包                                | 版本            | 状态   | 已验证范围                                                          | 已知缺口      | Actinium 基线 |
|------------------------------------|---------------|------|----------------------------------------------------------------|-----------|-------------|
| MakeUp Ultra Fast                  | 9.1f          | 已验证  | 世界加载、维度切换、地形、实体、方块实体、水、天空、天气、阴影、手部、GUI、重载、Distant Horizons LOD | -         | `f261611`   |
| BSL                                | 10.0          | 已验证  | 世界加载、地形、实体、方块实体、水、天空、天气、阴影、手部、GUI、重载、Distant Horizons LOD      | -         | `f261611`   |
| Complementary Reimagined / Unbound | r5.5.1 / r5.9.3 | 已验证  | 开启、世界渲染、Distant Horizons LOD、地形、实体、方块实体、水、天空、天气、阴影、手部、GUI、重载；r5.9.3 手持动态光照（2026-10-18） | -         | `fix/held-light-source` |
| Bliss                              | 2.1.2         | 已验证  | 开启、世界渲染、Distant Horizons LOD、地形、实体、方块实体、水、天空、天气、阴影、手部、GUI、重载   | -         | `28d976d`   |
| iterationT                         | 3.2.0         | 部分    | 开启、世界渲染、Distant Horizons LOD、地形、实体、方块实体、水、天空、天气、阴影、手部、GUI、重载   | Immersive Engineering Garden Cloche 玻璃泛白；该包 block shader 将输出 alpha 固定为 1 | `fix/ie-cloche-transparency` (`c318ed54` 基线) |
| iterationRP                        | 0.7.7 / 0.8.7 | 已验证  | 开启、世界渲染、Distant Horizons LOD、地形、实体、方块实体、水、天空、天气、阴影、手部、GUI、重载   | -         | `28d976d`   |
| Photon                             | v1.3b         | 部分    | 开启、世界渲染、地形、水（2026-08-31 水面修复后）、GUI、LittleTiles/ArchitectureCraft 相邻方块光照（issue #193，2026-09-29） | IE Garden Cloche 玻璃发黑：1.12.2 配置禁用专用 `gbuffers_block_translucent` 程序并回退 solid block shader；阴影/实体/维度切换/重载等场景待补充验证；选项菜单部分元素缺失（GTAO 等 profile 项告警，与水面无关） | `fix/ie-cloche-transparency` (`c318ed54` 基线) |
| Solas Shader                      | V3.7b         | 部分    | Immersive Engineering 0.12-98 Garden Cloche（泥土 + 种子）玻璃半透明，issue #197，用户确认（2026-09-30） | 其他渲染路径未验证 | `fix/ie-cloche-transparency` (`c318ed54` 基线) |
| Derivative Main                  | d24.4.14      | 部分    | 开启、景深（DoF）开关与重复 Apply、维度切换、重载；手持动态光照；普通草、单格花、双格高草与 Farmer's Future Delight 1.5.1 蓝色矢车菊摆动（2026-11-07 用户实机确认）。原版 ZIP 在 SDL GPU/Vulkan 下开启「初始化片元颜色输出」后天空绿线消失（2026-11-27 用户实机确认），见 [Derivative 兼容记录](compat/derivative.md) | 地形/实体/水/天空等完整场景清单与 Distant Horizons 组合未验证 | `fix/derivative-plant-materials`、`fix/sdl-fragment-output-init`（基于 `ce77eed97`） |
| SEUS PTGI HRR                      | Test 2.1      | 无法启用 | -                                                              | 光影包不能成功开启 | `f261611`   |
| Minatexel | 1.3 | 部分 | 开启、主世界渲染、天空自定义云纹理（`cloudTex`）、`gbuffers_water` 编译链接（2026-12-27 用户实机确认，见 [Minatexel 兼容记录](compat/minatexel.md)） | 地形、实体、方块实体、维度切换、Distant Horizons 等完整场景清单未逐项验证 | `fix/minatexel-texture-clip-distance`（基于 `1bfb6f61`） |

### Rethinking Voxels r0.1-beta9 的功能声明

该包的 `shaders.properties` 要求 `CUSTOM_IMAGES`、`SSBO` 和 `COMPUTE_SHADERS`，GLSL 同时用 `SSBO` 作为包含保护宏。
属性预处理曾把功能列表中的 `SSBO` 展开成 `1`。早期版本在遇到未知功能时重入重载，关闭仍在读取的 ZIP，随后读取 `block.properties` 时抛出 `ClosedFileSystemException`。

修复后，`iris.features.required` 和 `iris.features.optional` 中直接写出的功能名不会被同名宏替换，宏别名、`#if` 分支和多行声明后的 `__LINE__` 仍按原规则处理。
Windows、Java 25，基线 `30c06d0b`。原版 ZIP 的条目完整性和属性解析已通过校验，解析结果包含三项必需功能、六个自定义图像和一个 SSBO。回归测试覆盖同名宏、宏别名、条件分支、重复声明和续行行号。游戏内画面待复测。

### 光影包 SSBO 清零

光影包首次分配 SSBO 或在窗口缩放后重建相对尺寸的 SSBO 时，
`ShaderStorageBuffer.allocate()` 使用 `GL_BYTE` 向 `GL_R8` 写入零值。在 NVIDIA 621.47 上，
驱动转换后每个字节读回 `0x01`。改用与目标格式匹配的 `GL_UNSIGNED_BYTE` 后，每个字节均为零。

2026-12-17，Windows、Java 25、RTX 5070 Laptop、OpenGL 4.6，基于 `d3aedbce1` 加本次修复。
`ShaderStorageBufferGLTest` 在修复前读回 `0x01010101`，修复后通过。使用 `465-Relative-SSBO.zip`
在 5 个分辨率下逐字节核对固定和相对尺寸的缓冲区，结果均为零。用户已在游戏内确认修复。

### 开启光影后实体纹理错乱

Windows 上的 Intel 显卡使用非 DSA 绑定路径。实体底图首次上传时，PBR 采样器回调会切换活动纹理单元，后续分配存储和上传像素可能写入高光贴图。关闭光影后，游戏仍会复用已加载的底图。修复后，回调会恢复原纹理单元，管线在底图恢复后刷新所有关联的动态 uniform。

每次 PBR 加载独立收集法线和高光贴图。同一纹理 ID 递归加载时临时使用默认贴图。全量销毁渲染管线时先清空缓存，再释放附属纹理和图集动画引用。

2026-12-15，OpenGL 集成测试通过，已读回并核对底图和高光贴图的像素。Intel Arc A310 上使用 Complementary Reimagined 和 CHUN 启动游戏、观察原版生物并切换光影的场景待实测。

### 光影包设置导航

切回光影包列表时，界面原先会丢失子菜单位置，按 Esc 也会跳过应用设置和返回父界面的逻辑。
现在同一个光影包保留子菜单位置，切换光影包时清除导航记录。Esc 优先关闭搜索，在设置页逐级返回，
在列表页执行与完成按钮相同的操作。选项说明按客户端刻计时，显示延迟不再随帧率变化。

2026-12-16，Windows、Java 25、Actinium `2a12ce2cf` 加本次修改。模拟界面测试复现了原先的导航记录丢失，
修复后通过了菜单切换、Esc 返回、换包和悬停计时检查。游戏内交互待验证。

### 光影参数实时调整

光影包可以在 `shaders/realtime.properties` 中用 `GAIN=float`、`MODE=int` 或 `TINT=bool` 声明带候选值列表的 `#define` 选项。
Actinium 将这些参数作为 uniform 传给着色器和自定义表达式。进入世界后拖动滑块可预览画面，松开后保存，拖动中按 Esc 撤销本次预览。

整数选项改变 `#if` 或 `#elif` 的比较结果、预设切换改变程序启用状态，或参数参与首次 `setup` 计算时，提交修改会重载光影。
渲染属性和 ID 映射直接引用的参数、`const` 选项及不支持的预处理表达式沿用普通选项的应用流程。

2026-12-17，Windows、Java 25。OpenGL 集成测试在同一程序上读回三种类型的修改值，验证了延迟绑定、自定义表达式、首次计算的输入和配置保存。游戏内拖动与 SDL GPU 画面待实测。

### 光影设置命令与截图恢复

`/actinium shaders set` 与设置界面共用实时修改和重载逻辑。F2 截图只记录已生效的非默认选项。
导入时先恢复当前包的默认值，再应用文件中与当前包匹配的选项，因此截图中省略的选项也能恢复到截图时的默认值。

2026-12-18，基于 `7294439d1` 加本次改动，在 Windows 10、Java 25.0.3、OpenGL 4.6、RTX 5070 Laptop GPU 上实测
`Actinium-Realtime-Test.zip`（SHA-256 前缀 `677fc6094c02`）。`GAIN=1.5` 实时生效，按 F2 截图后将 `MODE` 改为 `0` 触发重载。
通过 `/actinium shaders import` 导入原图后，`MODE` 恢复默认值，`GAIN` 保留为 `1.5`。

### 阴影地形可见列表重建

`ShadowRenderer` 原先每帧都要求 Celeritas 重新搜索投影区块，即使相机静止、区块未变也会重复搜索。
现在以最近一次实际提交搜索时的光照角度为基准，累计角度变化超过阈值时重建列表，阴影仍逐帧绘制。
相机、区块或最大阴影距离变化仍可触发搜索。体素化光影包每帧重建列表。

视频设置的 Iris 页面默认使用 0.030°，设为 0° 时每帧重建。有效阈值为基础角度乘以
光源高度角正弦平方与地平线阈值下限中的较大值。下限默认为 50%，设为 100% 可关闭调整。

2026-12-13，开发客户端在主世界使用 `MakeUp-UltraFast-9.5g.zip` 和异步遮挡剔除实测。
地平线下限为 50%，采样时有效角度为基础角度的一半。排除每档首尾采样和有其他更新触发搜索的时段后，
基础角度为 0°、0.030°、0.050°、0.100° 时，每秒搜索提交次数的中位数分别为 120、19、11、6。
0° 时每次阴影渲染都提交搜索，默认角度下 83.7% 的阴影渲染复用了地形可见列表。

### 远景玻璃、建筑立面与发光窗

2026-12-21，`fix/distant-glass-sampling`（`a8753cc2f`），提交者确认开发客户端手测通过。
此前基于 `7294439` 的组合版在 Cleanroom 1.12.2、RTX 5090 上使用内置现代 OpenGL 原生最近邻采样，
关闭外部光影及 RGSS，Mipmap 4，各向异性 1。多层热力玻璃移动时整列闪动减轻，局部仍可见点状断线。
建筑快转的分区观察见[地形采样记录](compat/cutout-glass.md)。
2026-12-23 的 OpenGL 回归用例另行检查 BLOOM 共享深度、后方染色玻璃和原版熔岩、水面的选级。

### 地形各向异性过滤

在画质设置中选择各向异性过滤倍数。默认值为 1 倍（关闭），上限取硬件支持值与 16 倍中的较小值。
启用 mipmap 的地形绘制阶段临时设置方块图集的过滤倍数，绘制结束后恢复原值。光影包可在
`shaders.properties` 中声明 `breaksAnisotropy=true`，让地形绘制使用 1 倍过滤。

内置地形着色器可同时使用 RGSS 和各向异性过滤。斜视时采样范围可能跨过多个图集单元，
因此着色器依据边界掩码限制采样梯度，在贴图边缘逐渐切换到固定偏移的 RGSS 采样。
用户已确认开发客户端实测通过。`TerrainSamplingGLTest` 覆盖启用和关闭各向异性过滤时的普通与镂空地形着色器编译。

### Mipmap 生成算法

画质设置提供 Minecraft 1.12.2、Celeritas（默认）和 Minecraft 26.2 三种算法，应用更改时重新加载资源。
Outlands 在预取阶段生成的 Mipmap 会被当作已有层级，跳过后续按纹理类型和动画帧透明度选择的算法。
选择 Minecraft 26.2 时，预取阶段只解码图片，随后按纹理类型生成缺失的层级，保留资源包自带的层级。

2026-12-13，开发客户端使用 Outlands `2026.12.11-2`，关闭光影，Mipmap 级别设为 4。
实测切换三种算法后均完成资源重载。

2026-12-23，修正 `c6d2b3b` 中[半透明方块的多级纹理生成](compat/translucent-block-mipmaps.md)范围。
CELERITAS 补齐缺失层时保留窗格细边，半透明树叶和自定义图标沿用原混合方式。
提交者确认 `c6d2b3b` 所在分支开发客户端手测通过，未记录具体画质设置。关闭光影及 BSL v10.0、
Mipmap 4 的建筑画面记录来自基于 `7294439` 的组合版本（Cleanroom 0.6.13-alpha、Java 25、RTX 5090、
4K、视距 12）。本次修订按四级纹理像素核对。

### 雨天云层与降水

MakeUp Ultra Fast 9.4c 的雨雪与体积云都写入 `colortex1`。Minecraft 1.12.2 原本在半透明地形之前绘制雨雪，随后光影包的 `deferred` 根据 `depthtex0` 识别天空，在合成体积云时也会覆盖此前写入的雨色。

启用光影包时，主视图在晚期云层之后、最终合成之前绘制雨雪，继续遵循光影包的 `rain.depth` 与天气开关。实例化和原版绘制共用这一阶段。2026 年 11 月 24 日，用户在 Forge 1.12.2 实例中确认雨滴遮挡修复通过。BSL 与 Complementary 的画面回归待单独记录。

2026 年 11 月 25 日，Forge 1.12.2 实例在 SDL GPU（Vulkan）下完成 `BSL_v10.1p1.zip` 的主世界加载，日志未出现顶点属性槽位耗尽或着色器链接失败。此前实例化输入 `iris_InstEntity` 和 `iris_CubeTangent` 缺少显式绑定，SDL 会尝试为它们另行分配槽位。现于链接前将它们分别绑定到 `mc_Entity` 和 `at_tangent` 使用的位置，程序二进制缓存键也记录同一组绑定。

### 附魔光效强度

光影包将附魔颜色乘以 `glintAlpha` 时，缺少该 uniform 的赋值会使光效消失。Minecraft 1.12.2 使用固定强度，
现在每个着色器程序首次更新时上传 `1.0`。

2026-12-16，在 Windows、Java 25、OpenGL 环境中使用临时 GLSL 330 片元着色器验证。
Actinium `2a12ce2cf` 更新 uniform 后读回 `0.0`。修复后分别链接两个程序，两次更新后均读回 `1.0`。
用户在 Actinium `babd6c78d` 的主世界中完成了 `00_BSL_GlintTest` 测试。该测试包基于 BSL 10.1.8，
在最终合成时用 `glintAlpha` 在纯红色和场景原色之间插值。

### 天空前的染色玻璃

Derivative Main d24.4.14 和 Revelation dev 在合成时用 `depthtex0` 判断像素是否属于天空。
半透明地形关闭深度写入时，天空前的染色玻璃仍保留深度值 `1.0`，合成阶段跳过玻璃的颜色。
当 `gbuffers_water` 声明 `blend.gbuffers_water=off` 时，原版染色玻璃和染色玻璃板复用现有的半透明深度写入批次。
材质 ID 仍按实际方块编码，`depthtex1` 记录绘制半透明地形之前的深度。
Ender IO 储罐外壳使用普通半透明地形批次，储罐内部的液体由 Forge pass 1 绘制。

`build` 和 `RenderTargetsTranslucentDepthGLTest` 已通过。OpenGL 回归测试验证两种玻璃均写入
`depthtex0`，以及 `depthtex1` 保留天空深度。Outlands Relauncher 实例中的光影视觉回归与 Ender IO 储罐场景待实机确认。

### 区块构建的兼容缓冲

2026-12-23，基于 Actinium `5ba13c0`、Minecraft 1.12.2。区块构建线程按需创建的原版兼容层
从每层 512 KiB 调整为 64 KiB。小网格按当前容量扩容，增量的取整单位上限沿用原版的 2 MiB。
普通 `BufferBuilder` 保持原扩容方式。两种缓冲都由原版复制数据并重建视图，扩容后更新原生地址。

此前基于 `7294439` 的组合包在 Windows、Cleanroom 0.6.13-alpha、Java 25、RTX 5090、视距 12
下复核了两段共 89,600 字节的顶点写入。兼容层扩至 128 KiB，同初始容量的普通缓冲扩至 2,112 KiB，
逐项读回均正确。关闭光影和 BSL v10.0 的整包回归覆盖单台及 24 台机器的构建、显示和产出。
`ChunkBufferGrowthTest` 在独立进程加载生产 Mixin，检查两段写入、跨多个增量的大块写入及扩容后的位置属性。

LittleTiles 1.5.87 的图层缓存原先通过 CreativeCore 1.10.71 直接替换缓冲，绕过原版扩容后的地址更新。
在空图层追加 800 个四边形后复用同一图层，隔离测试中首个顶点的 X 坐标写入了旧缓冲。
现在从缓存起点按有效字节数调用 Forge `putBulkData`，每个面只追加一份缓存中的光影数据。
同一测试逐字节检查 89,600 字节的内容、800 份光影数据、下一次绘制的首个顶点以及旧缓冲未被改写。
带 LittleTiles 的完整客户端和光影画面待复验。

## 模组与环境

`performance.deferred_block_ids` 是 C09 引入的本地判据，默认空列表表示所有方块保持构建线程路径；
列出 `namespace:block` 后，这些方块的原版几何改由渲染线程捕获、再由构建线程编码成正式网格，
用于只能访问渲染线程状态的自定义方块渲染器。自动化覆盖调度状态机、资源池、取消释放、容量限制、
淘汰重试与调度/收尾（见 `docs/architecture.md`）。用户通过清空列表对照确认了 `minecraft:stone` 的
强制捕获卡顿来源，随后验证了分周期捕获和背压版本并同意合并。普通队列保留最近的有限任务，
被淘汰的任务释放后重新登记重建。BF/RLF 未安装，其 Mixin 运行时行为未验证；本表不把其他模组
或光影包标记为通过。

| 组件               | 状态   | 接入方式                               | 备注               |
|------------------|------|------------------------------------|------------------|
| Cleanroom Loader | 必需   | Forge/Cleanroom 启动与 MixinBootstrap | `0.6.13-alpha` 搭配 Actinium Debugger 和 ModularUI `3.3.0` 时，ModernConfig 的默认目录解析会在反混淆注册前加载 Forge `Loader`，造成 `MissingModsException.createGui()` 的 `VerifyError`。启动配置现从 `Launch.minecraftHome` 定位实例目录。分发包探针确认异常类可通过校验，并能从指定实例读取 JSON5；完整客户端回归待确认。 |
| Avaritiaddons | 自动化回归 | 连接纹理的粒子贴图查询 | 1.12.2-1.9 的无限箱模型可返回空贴图，保留原版破坏粒子的纹理坐标。见[模型与复验步骤](compat/resource-pack-features.md#缺少粒子贴图的方块模型)。 |
| 交错客户端顶点数组 | 已验证（OpenGL） | GLSM 流式 VBO | MMCE 2.3.3 的位置、UV、颜色与法线指向同一份顶点数据。逐属性上传会重复复制，现对步长、范围和对齐兼容的视图共享一次上传。关闭光影，同屏 24 台机器的 6 次绘制保持 392,544 个顶点，非空上传从 24 次降至 6 次。BSL 10.0 重载后模型继续提交。 |
| Modular Machinery CE | 已验证（基因构造器） | 条件 Mixin（成型模型批次与透明组状态） | GreedyCraft2-T 使用 MMCE 2.3.2、GeckoLib 3.0.31 与 Complementary Shaders v4.7.2，实机确认机器本体和玻璃罩恢复显示。见 [兼容说明](compat/modular-machinery-ce.md) |
| Modular Machinery CE 光影发光部件 | 已验证（天气发电机） | 条件 Mixin（主画面发光几何与阴影阶段入队） | MMCE 2.3.3、Lumenized 1.0.3 与 BSL v10.0 下，工作中的晶体和线圈随主批次绘制，阴影阶段不再重复入队。见 [兼容说明](compat/modular-machinery-ce.md) |
| Forge SplashProgress | 已验证（dev 与整合包启动） | GLSM 串行化 reset / VAO bind；字体 provider 按实例隔离，启动字体保留原始纹理和字宽 | issue #216 的 VAO 状态崩溃由 `7a5b9361` 修复；2026-12-02 修复 Cleanroom 0.6.13-alpha 下启动字体纹理对象不匹配引发的 `IllegalArgumentException`，用户确认元素之诗整合包正常启动且兼容龙核，详见 [兼容说明](compat/forge-splash-progress.md) |
| Immersive Engineering | 部分（Solas V3.7b 场景已验证） | 无 Mixin（Iris `BlockTrans` 默认 blend 状态修正） | 0.12-98：Garden Cloche 玻璃不透明（issue #197）已由用户在 Solas V3.7b 下确认修复；ITT 3.2 与 Photon v1.3b 因各自 1.12.2 shader fallback 仍呈现泛白/发黑，详见 [docs/compat/immersiveengineering.md](compat/immersiveengineering.md) |
| AE2 Unofficial Extended Life | 已验证 | 无 Mixin（`CUTOUT` 材质改为非 mipped + 地形着色器消费 `useMip` 位） | 0.56.6（CurseForge 570458:5411078，issue #191）：已供电 ME 控制器的彩色光效随距离变淡/消失已修复并经用户实机确认（`Render Pass 合并` 开/关、mipmap 等级 0 与 4 均通过），详见 [docs/compat/ae2.md](compat/ae2.md) |
| LittleTiles      | 部分（Photon v1.3b 实测通过） | 条件 Mixin（shader quad context + 独立 AO 顶点通道） | 1.5.87 + CreativeCore 1.10.71（issue #193）：放置的微型方块在光影下比相邻原版方块暗；已修复并经用户确认，Solas 与其他 shader pack 待回归，详见 [docs/compat/littletiles.md](compat/littletiles.md) |
| ArchitectureCraft | 部分（Photon v1.3b 实测通过） | 条件 Mixin（`RenderTargetWorld#setLight` 的 AO / 方向着色拆分） | 1.12-3.108：用户发现放置 shape 有同类偏暗现象；与原版木板、LittleTiles 同场验证，其他 shader pack 待回归，详见 [docs/compat/architecturecraft.md](compat/architecturecraft.md) |
| ReplayMod        | 已验证（视频渲染） | 模型、粒子与附魔时钟兼容，捕获视角区块构建，outline 作用域与 PBO 读取 | 1.12.2-2.6.27-dirty 的粒子与模型注入冲突，以及 2.6.13 搭配 BSL_v10.1p1 时的 G-buffer 和 PBO 导出崩溃，见 [验证记录](compat/replaymod.md) |
| GVCLib / GVCReversion2 | 已验证（第一人称持枪） | 条件 Mixin（持枪渲染单次路由进 Iris 手部 pass + 逐帧钉住玩家 lightmap 坐标 + `Tessellator2.draw` 的 client texture unit 守护） | GVCLib 9.10 + GVCR2 alpha.10.2（issue #198）：持枪模型/贴图错误与光影下亮度随环境残留值突变已修复并实机确认（开火、实体进出视野、切枪、GUI 开关、无光影路径均回归正常），详见 [docs/compat/gvclib.md](compat/gvclib.md) |
| Celeritas        | 内嵌   | Gradle 子项目、最终 Jar 合并               | Actinium 的区块渲染器  |
| GLSM             | 内嵌   | Gradle 子项目、service provider        | 管理 GL 状态和固定管线兼容  |
| GTNHLib          | 内嵌   | Gradle 子项目、bridge API              | 提供底层渲染与内存工具      |
| Distant Horizons | 部分   | DH 公开 API + Iris LOD override programs（不注入 DH）   | 版本变化敏感，必须按指定版本验证；`IIrisAccessor` 注册与延迟透明 LOD 开关均由 DH 持有（上游 `b15b57cf` 起），搭配更早版本的 DH 会缺失光影 LOD 集成；3.3.0-1.12.2 实机回归通过（2026-09-18，见 [docs/compat/dh.md](compat/dh.md)） |
| GTCEu / Lumenized 深度附件 | 独立 GL 测试通过，整合包待实测 | 按视图选择场景目标，第一次清颜色前更新深度和模板 | 组合附件必须来自同一图像。驱动拒绝附件时记录警告并复查纯颜色目标，退出时解除借用并恢复读写绑定。覆盖同尺寸换图、重建、嵌套视图和不完整附件。见 [Bloom 兼容说明](compat/lumenized.md) |
| Lumenized | 已验证（启动、手部与物品） | 条件 Mixin，探测 `gregtech.client.utils.BloomEffectUtil` | 1.0.3 的 Unreal 管线退出后，`BloomStateGuard` 恢复全部纹理单元。空地形和空 ticket 组按实际写入决定是否跳过后处理，实机画面对比待验证。见 [兼容说明](compat/lumenized.md) |
| StellarCore      | 已验证  | 无（不再需要配置规避） | HUD 缓存相关 GUI/HUD 症状实为 Draconic Evolution 引起（2026-08-12 实测归因修正）；DE 兼容桥修复后 HUD 正常，`HudCaching`/`HUDFramebuffer` 可恢复开启，详见 [docs/compat/stellarcore.md](compat/stellarcore.md) |
| Draconic Evolution | 已验证 | 条件 Mixin（CCL GlStateTracker 兼容桥） | DE 2.3.28.354 在场时云异常/草方块侧面偏绿/主菜单消失；根因为 DE 每帧 HUD 经 CCL GlStateTracker 基于冻结的原版 GlStateManager 字段重置 GL 状态，已由 `mixins.actinium.ccl.json` 兼容桥修复（dev 回归通过，生产整合包全量回归待做），详见 [docs/compat/draconic-evolution.md](compat/draconic-evolution.md) |
| Thermal Dynamics / CodeChickenLib | 已验证（自定义方块渲染） | 通用区块分发初始化（无新增 Mixin） | `f0579750` 后 CCL 自定义 render type 收到未初始化的 buffer，`CCRenderState.fmt` 为 `null` 并导致管道渲染异常；两条 dispatcher 路径已恢复 `beginVanillaBlockRender` 与 `finally` 清理。2026-10-30 用户实机确认能量管道、透明流体管道与 servo 在有、无光影时均正常，详见 [docs/compat/ccl.md](compat/ccl.md) |
| ScalingGUIs | 待实机验证 | `Mods.SCALINGGUIS` 门控 + RSO 外部按钮 | 1.12.2-1.0.3.1：RSO 页的 GUI Scale 滑块替换为打开其配置 GUI 的无背景按钮；未加载时保留原滑块，详见 [docs/compat/scalingguis.md](compat/scalingguis.md) |
| Fluidlogged API  | 代码支持 | compile-only API、条件调用              | 尚缺当前运行时验证记录      |
| Gibbed           | 代码支持 | late Mixin、模型批处理路径                 | 尚缺当前运行时验证记录      |
| Chunk Animator   | 部分 | 条件桥（ChunkAnimationProvider）+ 动画 section 单独绘制 | 1.12.2-1.2.1（236484:3850023）dev 与整合包实测通过（coremod 加载、兼容层启用、进世界无异常、动画可见）；2026-11-02 修复装入后区块与水面随机消失（indirect 命令缓冲上传被缓存跳过），详见 [docs/compat/chunkanimator.md](compat/chunkanimator.md) |
| VoxelMap         | 部分 | 条件 Mixin（CPU 纹理路径 + 线性过滤 + scissor 重路由 + HudCaching alpha 保护） | 1.9.25 小地图黑屏/黑块已修复（dev 验证圆内正常显示地图内容、HUD 不被缓存隐藏，见 [docs/compat/voxelmap.md](compat/voxelmap.md)）；已知缺口：与 StellarCore `HudCaching` 组合时小地图圆周仍可能残留黑块（VoxelMap 全屏清 alpha + DST_ALPHA 混合与 HUD 缓存 FBO 的第三方冲突，`HudCaching=false` 即消失，非本模组缺陷）；验证 VoxelMap 需停用 JourneyMap（二者频道冲突） |
| ModernUI         | 代码支持 | GUI scale hook                     | 尚缺当前运行时验证记录      |
| Mekanism-CE-Unofficial | 部分 | 条件 Mixin（Mekanism glow pass 的 deferred alpha blend 与 Iris blend lock 桥接） | 10.0.5.021（CurseForge `840735:8862568`）：MakeUp UltraFast 9.1f 下大型化学清洗机贴图已恢复，详见 [docs/compat/mekanism.md](compat/mekanism.md)；其他光影包及手持模型回归待验证 |
| HBM's Nuclear Tech - Community Edition | 已验证 | 条件 Mixin（RenderUtil 状态栈 + Sedna 武器手部深度 + 切块模型收集）+ early Mixin（TileEntityRendererDispatcher 世界 lightmap 同步，注入体按 `isHbmInstalled()` 门控） | 2.5.0.5（CurseForge 1312314:8330665）：FENSU 与其他 HBM 机器的 WaveFront raw VAO 模型在实际场景中正常显示；修复前的 stale lightmap、黑色剪影和 depth 恢复异常不再复现；第一人称手持 Sedna 系武器在光影下清空世界深度导致的深度崩坏已修复（2026-09-21，Complementary Reimagined r5.5.1 + Distant Horizons 实测确认，详见 [docs/compat/hbm.md](compat/hbm.md)）；Java 25.0.3、Cleanroom 0.6.12-alpha dev 回归通过；裁决剑、高频剑、超硬钢剑切块效果不显示已修复，模型批处理路径的已渲染状态现可被 HBM 识别（2026-10-19，用户 dev 实机验收通过）；2.6.1.0 + NTM-Space 0.9.2：issue #170 的 Stardar GUI 未映射 attribute 位崩溃已修复，星图实机确认待补充（详见 [docs/compat/hbm.md](compat/hbm.md)） |
| Depths Update    | 已验证 | 兼容门控（`compat/depthsupdate`：公开 API 推导 section 范围 + storage 索引映射） | 1.0.0-a10：扩展世界高度（默认 -64..320）下 Y<0 与 Y>255 的方块不再缺失（渲染器原先硬编码 0-255）；dev 实测正常；无 Depths 时回退 vanilla 行为 |
| EnderIO CEu / EnderCore CEu | 已验证 | 无（核心渲染语义修复，非模组接入） | 5.4.2 + EnderCore 0.5.81：光影开启时流体罐内液体被罐体玻璃窗深度遮挡的问题已修复（`cb4feaa5`，translucent terrain pass 不再写深度）；MakeUp Ultra Fast 9.4c + Cleanroom 0.5.17-alpha 实测通过；2026-09-02 修复 #85（`da83c59`）引入的回潮——translucent pass 被错误翻转为写深度导致有无光影流体均被玻璃遮挡，已恢复 vanilla 深度语义，双路径实测通过 |
| Snow! Real Magic! | 已验证 | 兼容门控（SRM 的 snow_layer 块退回 vanilla dispatcher 路径） | 0.7.4：带雪栅栏不渲染已修复（SRM 把被覆盖方块替换为带 SnowTile 的雪层、仅在 `BlockRendererDispatcher.renderBlock` 内重绘，快速区块路径已绕过）；`6aee395`，dev 运行验证通过（MakeUp Ultra Fast 下无光影 + 光影各验一次） |
| TC4 Research Port: Reborn | 部分 | 条件 Mixin（Old Research Tessellator 转发到 streaming drawer） | 1.0.1-release（1632015:8642028）：已修复 splash 结束后 repack capacity 为 0 导致的 GUI Client thread 无限循环；dev 人工回归确认研究笔记 GUI 不再卡死，优化后约 500+ FPS，与背包界面同量级；研究树视觉回归待补，详见 [docs/compat/oldresearch.md](compat/oldresearch.md) |
| Modern Splash    | 部分 | 无侵入（替换类与 mixin 注入天然兼容）+ splash 字体 color=0 修复 | 1.5.3（629058:8487408）dev 运行通过（coremod 加载、mixin 注入保留、字体颜色按配置生效）；光影场景回归待做，详见 [docs/compat/modern-splash.md](compat/modern-splash.md) |
| Reese's Sodium Options（内嵌） | 代码支持 | 内嵌移植 UI（`me.flashyreese.mods.reeses_sodium_options`，MIT）+ embeddium 选项数据层（`dhj.embeddedt.embeddium.api.options.*` 自研扩展） | RSO 界面作为视频设置入口（`MixinGuiOptions` 拦截按钮 101，`enabled=false` 回退原版 `GuiVideoSettings`）；`net.caffeinemc` 设置界面与配置模型已整体删除；编译与 349 项单元测试通过，**运行期视觉对比待人工验证**，详见 [docs/rso-port.md](rso-port.md) |
| Extra Utilities 2 | 已验证 | `ModdedBlockRenderCompat` 在完整 block-render 生命周期内按 block 实例串行化 | `extrautils2@1.0`：Java 25 dev 客户端启动 10 个 chunk-builder worker，进入已有世界并触发区块重载后未复现 Issue #36 的 CME；代码提交 `44f4295`，详见 [docs/compat/extrautils2.md](compat/extrautils2.md) |
| Extra Utilities 2（GL 状态快照） | 部分 | `MixinGLStateAttributes` 通过 GLSM 以布尔值读取颜色写入掩码，读取清屏颜色和当前颜色时复用浮点缓冲区。两种缓冲区均预留 16 个元素。 | 1.9.9 在渲染扁平传输节点时保存 GL 状态，原先的 4 元素缓冲区触发 LWJGL 2 的长度检查。LWJGL 2.9.4 离屏测试已复现原异常并验证修复后的三组 RGBA 数据。节点渲染和 Slightly-Larger Chest 界面待实机验证。 |
| AgriCraft | 部分 | `ModdedBlockRenderCompat` 使用共享 renderer 锁保护 crop 缓存 | 与 XU2 相同的异步第三方缓存访问模式已加入兼容层；dev 运行验证待补，详见 [docs/compat/extrautils2.md](compat/extrautils2.md) |
| Kirino Engine（Cleanroom 内建） | 部分（Headless） | early 配置 + `IMixinConfigPlugin` 门控，钉死 `isEnableRenderDelegate()` 为 false（`MixinKirinoConfigHub`） | Kirino Graphics 模式会整体替换 `EntityRenderer#renderWorld`，使 Actinium 全部渲染注入点失效；共存的唯一路径是 Kirino Headless 模式：本兼容层强制其渲染委托关闭、保留 ECS/分析运行时，Actinium 独掌渲染管线。Cleanroom 0.6.7-alpha（kirino epoch-1.a5）dev 运行通过（early 配置注册、headless installer、兼容层日志、渲染循环正常），详见 [docs/compat/kirino.md](compat/kirino.md) |
| Scannable | 已验证 | 条件 Mixin（接管 `ProxyOptiFine` 探针，扫描波走其 overlay 路径） | 1.6.3.26（266784:3146549）：使用扫描器后无光影透视 / 光影全白拖影的根因是其 INJECT 路径换装主 FBO 深度 attachment（Actinium 下 `Framebuffer.depthBuffer` 为 0，"恢复"即卸下深度）；已引导其走 OptiFine 式 overlay 渲染路径，详见 [docs/compat/scannable.md](compat/scannable.md)；dev 运行验证通过（无光影透视与光影全白均消失、扫描波区域正确；相邻结果合并为聚类大框为 Scannable 固有设计） |
| BetterPortals Refitted | 已验证 | `EndPortalRenderPolicy` 按调用来源分流（真实 TE 走替代渲染器；合成 TE 无光影走 glsm FFP/texgen、光影走替代渲染器并复刻 CONSTANT_ALPHA 淡出钩子）+ 管线按维度缓存消除看穿双 pass 的重载风暴 | 0.4.1：末地传送门看穿失效/星野条纹/光影卡顿地形消失/光影星野旁路均已修复（四层根因见 [docs/compat/betterportals.md](compat/betterportals.md)）；无光影与光影（BSL）场景看穿+星野+淡出+换维度均实机确认正常 |
| Chocolate Quest Repoured | 已验证 | 无侵入（glsm compat shader 转换器修复：6 个 parse-breaking 旧式采样函数 pre-parse 改名 + 语法错误 Fail Fast 兜底） | 2.8.0B：共存启动 preinit 崩溃（`Failed to compile shader: 0`）已修复，根因为 glsl-transformation-lib 文法将 textureCube 等词法化为关键字 token 且 ANTLR 静默恢复产出畸形 GLSL（issue #123，见 [docs/compat/chocolate-quest-repoured.md](compat/chocolate-quest-repoured.md)）；dev 实机验证通过（CQR 2.8.0B + geckolib 3.0.31 + ReachFix 1.1.3 共存启动到标题界面，SphereRenderer 着色器编译正常；进世界时 CQR 在 Server thread 重载纹理集亦通过（调试命名注入无 GL 上下文时跳过，见同文档次生问题一节） |
| Gnetum | 部分 | launchwrapper transformer（`GnetumHudCachingCompatTransformer` 镜像 `Gnetum.rendering` 窗口到 `GLSMConfig.hudCacheOverride`，复用 StellarCore HudCaching 的 GLSM 覆盖路径）+ revoui 渐变重定向在缓存窗口内改道（直接画入缓存 FBO） | 1.4.3（CurseForge 1220460 / Modrinth）：①HUD 分帧缓存致半透明 HUD 元素随 pass 轮转闪烁已修复并实机确认（根因同 StellarCore 模式 A：预乘覆盖钩子被 glsm 重定向架空），commit `5d820b0e`；②与 Revo UI 共存时 GUI 背景渐变随 pass 轮转闪烁已修复（缓存使渐变 defer 管线降为 1/3 帧率；修复为缓存窗口内直接画入缓存 FBO，commit `edf7c6f2`），build 全绿、生产实机回归待确认；已知缺口：手部缓存（`gnetum:minecraft_hand`，默认关）未适配、危险混合检测在 Actinium 下不生效、Gnetum 的 modid 解析在 Cleanroom 下整体失效（上游缺陷，见文档），详见 [docs/compat/gnetum.md](compat/gnetum.md) |
| CubicChunks | 部分 | 注入共存（天空距离兜底改为 `ModifyExpressionValue` 链式组合，无模组类引用） | 0.0.1301（292243:3546640）：共存启动 `EntityRenderer` invalid classes 崩溃已修复——其 vertviewdist `MixinEntityRenderer` 的 @Redirect 与 `EntityRendererIrisMixin` 竞争同一批 `GameSettings.renderDistanceChunks` 读取，冲突跳过叠加 `defaultRequire=1` 校验失败使类变换整体失败；改为 MEV + `require=0` 后两种应用顺序均不崩溃（Actinium 先应用时与 CC 值链式生效，CC 先应用时天空距离兜底让位于其垂直视距）；进世界渲染回归未验证（未 runClient） |
| GregTech CEu | 部分 | 半透明层调试标记允许 `require=0`，与 Lumenized 共用 Bloom 条件 Mixin | 2.8.10-beta（557242:5519022）替换了原版半透明调用点。共存启动、手部和物品已实测。`renderBloomInternal` 的目标查询、清屏、绑定和合成注入已验证。关闭光影后出现的 `0x506` 修复待在报告整合包中复测，见 [兼容说明](compat/lumenized.md)。其余区块 ASM 改写待审计。 |
| Obscure Tooltips | 已验证 | 条件 Mixin（`mixins.actinium.obscuretooltips.json`：tooltip 盔甲预览的实体渲染包裹进 GUI entity surface，Iris 盔甲 item ID/glint 钩子在该 surface 内跳过） | 3.10.2（CurseForge 715660:8522661）：tooltip 内渲染盔甲架实体时 Iris 盔甲钩子把世界渲染 GBuffer/item ID 状态带进 GUI pass，可产生全屏黑罩（PR #142）；修复仅在该 surface 激活期间跳过盔甲钩子，世界盔甲渲染不变；dev 实机回归通过（光影下悬停盔甲 tooltip 无黑罩，世界盔甲渲染正常） |
| CensoredASM / Chibi（LoliASM） | 已验证（dev） | 无侵入（提供 `org.taumc.celeritas.core.CeleritasLoadingPlugin` 探测标记类，触发 LoliASM 自带的 Celeritas 让位路径） | 5.33（CurseForge 460609:8225778，issue #159）：共存启动崩溃已修复——其 on-demand animated textures 与 Actinium 在 `TextureMap.updateAnimations` / `BufferBuilder.tex` 上双重 overwrite，`squashBakedQuads` 亦与 `MixinBakedQuad` 的 `@Shadow` 字段冲突；LoliASM 本就会在探测到 Celeritas 系时关闭两者，Actinium 移除 Celeritas 桥后该探测失效。dev 实机验证：LoliASM 两条让位日志出现、无 Mixin 失败、进世界正常；生产整合包回归待用户确认，详见 [docs/compat/censoredasm.md](compat/censoredasm.md) |
| WhimCraft | 已验证（手持绘制分派） | 条件 Mixin 与手持实例化 | 0.1.7 将 `IItemDrawable` 从 `common.api` 移至 `api`。两条路径都需识别。直接调用原版方法会绕过 WhimCraft 的重定向，现用 `@WrapOperation` 保留原调用链，仅在实例化成功入队时跳过原调用。自动化测试覆盖两种接口、普通物品入队和失败时只绘制一次。开发客户端手持物品与展示框手测通过。 |
| NeverEnoughAnimation | 已验证 | 顶点 alpha 覆写扩展点（`ItemVertexAlphaOverrides`：外部缩放激活时，快速物品路径跳过 raw append 与 display list 缓存，改走 `renderQuads`） | 1.0.7（CurseForge 1062347:7289408，issue #145）：GUI 开/关淡入的顶点 alpha 被 display list 缓存烘焙成永久透明（raw append 分支则整条丢弃该缩放），导致箱子／背包 GUI 物品不可见；dev 实机回归通过（物品随 GUI 淡入并最终完全可见，背包与世界物品无回归）。附带归因记录：NEA 的 dev-only `drawScreenDebug` 会在 `BackgroundDrawnEvent` 留下标准物品光照，使 `GuiChest` 面板变暗，属上游调试代码缺陷，详见 [docs/compat/neverenoughanimation.md](compat/neverenoughanimation.md) |
| Xaero's Minimap / World Map / XaeroLib | 部分 | 无 Mixin（glsm UV 属性槽映射、字体 alpha test 状态及 PBO 偏移回读修复） | 26.5.1 / 1.46.0 / 1.7.3（issue #175）：两张地图地形的 64×64 纯色方块与世界地图图标按钮白底已修复并实机确认。26.6.0 / 1.47.0 / 1.7.3（issue #237，无光影）：世界地图缩小到 0.5x 附近后原生崩溃已修复并由用户实机确认；分支纹理回读使用 PBO 偏移 `0L`，`glGetTexImage(long)` 原先错误解绑 pack PBO，使偏移变成空 CPU 指针，现保留调用者绑定；客户端内存重载行为不变。其余已知缺口及验证记录见 [docs/compat/xaero.md](compat/xaero.md) |
| Component Model Hider | 代码支持（实机待验） | 兼容门控（`compat/componentmodelhider`：网格构建期置位模组的 `isBuildingChunk`，隐藏位置跳过模型渲染，快速路径自行补上"邻格隐藏则仍绘制该面"规则） | 1.0（CurseForge 940949:4885858，modid `component_model_hider`）：其隐藏机制挂在 `RenderChunk.rebuildChunk` 上，Actinium 的 mesher 从不走该路径，导致 `isBuildingChunk` 永不置位、隐藏方块照旧渲染且仍剔除邻面；详见 [docs/compat/component-model-hider.md](compat/component-model-hider.md) |
| LagGoggles（TickCentral） | 部分 | 无侵入（实体上下文 hook 的锚点由 `renderEntity` 内调用点改为方法入口，`@WrapMethod`） | 5.9（CurseForge 283525）+ TickCentral 3.2（issue #166）：共存启动必崩——`com.github.terminatornl.laggoggles.tickcentral.RenderManagerTransformer` 把 `RenderManager.renderEntity` 方法体搬进 `laggoggles_trueRender`、原方法只剩转发桩，Actinium 原有 `@Redirect` 在方法内找不到 `Render.doRender` 调用点，`require = 1` 失败使 `RenderManager` 类变换整体失败（下游 ContentTweaker `NoClassDefFoundError`）；修复后入口方法在两种布局下都命中，`RenderManagerIrisAnchorTest` 复刻该搬迁变换锁定锚点（含变异校验），`./gradlew check` 通过，**实机验证待用户确认**，详见 [docs/compat/laggoggles.md](compat/laggoggles.md) |
| DragonCore 字体、GUI 预览与盔甲光效 | 已验证（整合包兼容） | `Mods.DRAGONCORE` 门控；保留原生文本解析和度量，条件 Mixin 按原绘制顺序批处理字形并标记 GUI 实体预览；世界盔甲光效注入用 `@WrapOperation` 与龙核 `@Redirect` 共存 | 源码核对版本 `1.12.2-2.6.2.8`；原生文本识别覆盖龙核渲染器及其子类，几何批处理绑定 `bt`、`gw`、`io`，实体预览绑定 `xn`。2026-12-02 用户确认字体与 GUI 预览兼容龙核；2026-12-03 修复 `MixinLayerArmorBaseGlint` 原生 `@Redirect` 与龙核 `MixinLayerArmorBase` 的注入冲突（`RenderSkeleton$1` 加载失败），用户确认整合包正常启动且盔甲光效正常，详见 [兼容说明](compat/dragoncore.md) |
| Mobends / DragonCore | 已验证 | 无侵入（glsm 纹理绑定回调 + 根项目回写 vanilla `GlStateManager.TEXTURES[].textureName` 镜像） | 1.0 / 2.0.1（元素之诗整合包，无光影）：所有玩家皮肤纯白已修复——Mobends `ModelPart` 皮肤覆盖层反射读 vanilla 纹理镜像做恢复绑定，而 GLSMRedirector 使 vanilla `bindTexture` 方法体从不执行、镜像恒 0，恢复时 `bindTexture(0)` 解绑 unit0 导致后续 display list 回放无纹理；修复在每次 GL_TEXTURE_2D 绑定后（含缓存命中）同步镜像，详见 [docs/compat/mobends.md](compat/mobends.md) |
| The Twilight Forest | 已验证（旧着色器链接） | GLSL 兼容变换与法线缩放 uniform | 3.11.1021 使用核心上下文已移除的 `gl_NormalScale`。分离预处理指令后，仅在宏中出现的引用会漏过语法树变换。现同时处理正文和宏替换体中的完整标识符，按需声明 uniform 并更新磁盘缓存键。真实驱动已编译、链接仅用宏引用的程序并读回缩放值，旧缓存回归和开发客户端萤火虫手测通过。 |
| GalaxySpace（AsmodeusCore 天空） | 已验证 | 无（glsm 核心颜色语义修复，非模组接入） | `dev_1.12.2` 分支 + AsmodeusCore 1.0.4（issue #164）：夜晚 Overworld 自定义 skybox 发白、银河贴图呈灰块已修复——`SkyProviderBase#render` 以 `glColor3f(skyColor - playerY/400)` 画天球，夜晚为负值，GLSM `changeColor` 未按 GL 规范钳到 [0,1]，FFP `sanitizeUniformColor` 把负色误判为 dirty sentinel 洗成白色；修复为入口 `Color4.clamp01`，`./gradlew check` 通过，用户实机确认夜晚天空恢复正常、白天与 JourneyMap 网格/GUI 字体颜色无回归，详见 [docs/compat/galaxyspace.md](compat/galaxyspace.md) |
| Goslingcord（Emojicord fork） | 已验证 | 无侵入（检测到 `emojicord` 时字体批处理器整体让位，`Mods.EMOJICORD` 门控） | 2.1.1（CurseForge 1207865:7269343，issue #204）：emoji 选择面板文字全部乱码已修复——Goslingcord 用 ASM 把 emoji 替换织入 vanilla `FontRenderer` 本体的 `renderStringAtPos`/`renderChar`/`getCharWidth`（`\u0000` 占位符 + 每字符绑定 emoji 纹理），而 `MixinFontRenderer` 在 `drawString`/`renderString` HEAD 改走 `BatchingFontRenderer` 绕过这些方法，占位符被当普通字符从字体图集随机取格；渲染器类名不变故无法按类名让位，改为按模组存在性整体让位（同 NeoFontRender）；实机确认面板/聊天 emoji 与文字正常，开/关光影无回归，详见 [docs/compat/goslingcord.md](compat/goslingcord.md) |
| FindMe | 已验证 | 无侵入（延迟粒子批处理捕获并回放深度测试开关，刷新后恢复入口状态） | 1.1.0-8 + HEI 4.35.0（issue #202）：无光影时箱子定位粒子几乎不可见的问题已修复；原因为 FindMe 临时关闭深度测试的绘制被延迟到其重新开启深度测试后执行，而批处理遗漏了该状态。用户实机验证通过，详见 [docs/compat/findme.md](compat/findme.md) |
| Farmers-Future-Delight | 已验证 | 兼容门控（`compat/farmersfuturedelight`：mesher 补含水方块的 translucent 层，含水渲染按水身份与 fluid 材质写出） | 含水方块的水面在光影下按承载方块材质渲染（没有波浪/反射/折射，包侧水下雾与水体合成不生效）：模组的水面 quads 只在 TRANSLUCENT 层输出，而它让原版方块进入该层、让水面带上水的 `mc_Entity` 各靠一处 OptiFine 侧 ASM，Actinium 的区块管线都不经过；识别依据为 `waterlogged` 属性、`Material.WATER` 与水面模型类名，不引用模组类。1.5.1 已由用户实机确认（Actinium `ef89ffd9`、Complementary Unbound r5.9.3 与 MakeUp-UltraFast 9.4c，2026-11-05）；stored-fluid 路径与非水流体见 [docs/compat/farmersfuturedelight.md](compat/farmersfuturedelight.md) |
| Journey Into The Light | 已验证 | 无模组注入（延迟管线未启用 `gbuffers_entities_translucent` 且未开启 `separateEntityDraws` 时，将主视图 Forge pass 1 实体前置到 `deferred` 之前绘制） | 1.0.5：Boss 战利品水晶 `EntityBossCrystal` 仅在 Forge pass 1 绘制，Photon v1.2a 默认关闭 `USE_SEPARATE_ENTITY_DRAWS` 并禁用 `gbuffers_entities_translucent`，实体回退至写 G-Buffer 的 `gbuffers_entities` 导致 pass 1 绘制晚于 `deferred` 阶段而不显示；2026-12-06 用户在 Photon v1.2a 与 ComplementaryUnbound r5.10 下实机确认修复通过，详见 [docs/compat/journey-into-the-light.md](compat/journey-into-the-light.md) |

## OpenGL 厂商字符串识别

`Vendor` 先检查 AMD。按子串查找 `ati` 会误中 `Corporation` 和 `Imagination`，使部分 NVIDIA 和 Intel 驱动走错厂商分支。现在只对 ATI 别名要求完整单词，仍识别 `ATI Technologies Inc.`。11 个单元用例通过，另在菜单、重载和进世界时复核了 7 个字符串。实机显卡为 NVIDIA，其他厂商仅验证字符串分类。

## Windows Intel OpenGL 低帧

在 Windows 上使用 Intel Arc A310（驱动 `32.0.101.9261`、OpenGL 4.6 Core）时，关闭光影、视距 2、使用 `Individual` 和 CPU 剔除仍持续低帧。
Tracy 记录的 `TERRAIN_SOLID` GPU 耗时中位数为 62.8 ms。单独调整纹理采样和垂直距离裁剪后仍可复现。

GLSM 在选择 DSA 实现前读取 `GL_VENDOR`，对 Windows Intel 桌面 OpenGL 使用 `DSAUnsupported` 的绑定式操作。
测试者在基于 `8a2f97211` 的测试包中确认启动日志出现 `Detected Intel drivers on Windows, disabling DSA.`，原场景低帧消失。
实测覆盖上述 Arc A310 无光影场景。[问题与性能记录](https://github.com/Actinium-Dev/Actinium/issues/428) · [Angelica #1718](https://github.com/GTNewHorizons/Angelica/pull/1718)

## 第三人称相机与阴影

2026-11-26，修复相机眼高重复计算、主视图世界坐标重建参考点不一致，以及 viewport 和阴影视锥裁剪的重复平移。自动化数值与可见性回归覆盖第一人称、第三人称和不同相机朝向。游戏画面与性能尚未实测，验证场景见[第三人称阴影说明](compat/third-person-shadows.md)。

## 桌面 OpenGL 核心上下文的旧光栅状态

桌面核心上下文已移除点平滑、线点画、多边形点画和索引逻辑操作。把这些开关发给驱动会产生 `GL_INVALID_ENUM`，绕过缓存时直接查询驱动又会丢失模拟值。GLSM 在两种缓存设置下都记录并查询这四个开关和已移除的提示。原生状态和非法提示模式仍交给驱动。OpenGL 3.3 Core 回归覆盖启用、禁用、查询、属性栈恢复和错误报告，开发客户端手测通过。兼容上下文和 GLES 未做实机回归。

## Outlands 首次创建 OpenGL 上下文

Outlands 在 `Display.create()` 返回前调用 `ContextGL.makeCurrent()`。此时 GLSM 正在为
drawable 分配状态栈编号。默认灯光读取模型视图矩阵会触发主上下文初始化，重置外层的编号计数。
日志记录了 `stack id count changed across contexts: 422 -> -1`，随后版本探测从 4.6 降至 4.5。

`LightState(int)` 直接使用眼空间中的默认位置和方向，显式设置灯光时仍应用模型视图矩阵。
2026-12-12，`check` 和 29 项 GL 集成测试通过。`FirstDrawableBindingIntegrationTest`
覆盖先绑定 drawable、再绑定主窗口的顺序。Outlands 客户端自动探测下的实际 GL 版本待实机确认。

## 客户端窗口尺寸

拖动窗口边缘或切换全屏后，画面偶尔仍按旧尺寸绘制。Cleanroom 的 LWJGLXX 和 Outlands
会在处理窗口消息时发布新尺寸，并在下一轮无尺寸事件时清除 `Display.wasResized()` 标志。
当帧调度在 Minecraft 检查尺寸后处理了变化，下一帧的事件处理可能先清掉标志。
Cleanroom 的像素尺寸回调还可以独立更新 framebuffer 尺寸。

Actinium 在原有尺寸检查结束后比较 `Display` 与客户端的宽高。宽高均为正数且发生变化时，
调用 `Minecraft.resize()` 更新界面、主 framebuffer 和原版 shader group。
全屏切换使用同一尺寸比较。

2026-11-22，用户确认完成实机测试。实例日志记录 Cleanroom `0.6.13-alpha` 和经 Forge 实例
启动的 Outlands `2026.11.21` 加载 `alpha-0.0.14-faa233d50-window-resize`，两者使用
OpenGL 后端。事件回放覆盖连续两轮消息处理、仅像素尺寸变化、全屏切换、零尺寸及重复检查。
完整构建和 Forge 分发包加载检查通过。

## 单缓冲上下文的默认帧缓冲恢复

单缓冲绘制面没有 `GL_BACK`。若其他模组在初始化前已绑定非零帧缓冲，直接查询还可能将颜色附件误记为默认缓冲，恢复时触发 `GL_INVALID_OPERATION`。GLSM 从后端分别读取绘制和读取绑定，临时绑定帧缓冲 0 采样，然后分别恢复原绑定并同步缓存。真实 GL 测试覆盖两端均为默认、仅预绑读取端和两端绑定不同帧缓冲，核对了驱动与缓存状态。开发客户端光影开关与重载手测通过。

## 验证记录模板

```text
日期：
Actinium commit：
Java / Cleanroom：
GPU / 驱动 / OS：
光影包与预设：
模组列表：
场景：世界加载、维度切换、地形、实体、方块实体、水、天空、天气、阴影、手部、GUI、重载
结果：
日志与截图：
```
