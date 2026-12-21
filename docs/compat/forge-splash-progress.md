# Forge SplashProgress 启动兼容性

最后更新于 2026-12-21。VAO 状态崩溃对应 issue #216，修复提交为 `7a5b9361`。

## 现象与报告环境

Forge splash 在绘制内存条时崩溃，异常为 `VertexAttribState.current` 为 null，调用链为：

`SplashProgress$2.drawMemoryBar` → `BatchingFontRenderer.drawString` → `flushBatch` →
`GLStateManager.glBindVertexArray` → `VertexAttribState.onBindVertexArray` →
`recomputeClientSideCount`。

issue 报告环境为 Enigmatica 2 Expert Unofficial 1.3.9.2 / Prism Launcher、Minecraft 1.12.2、
Cleanroom 0.6.13-alpha、CleanMix 0.7.2、MixinBooter 11.8、Java 25.0.1、Windows 11；报告中的
Actinium 版本是 `alpha-0.0.12`。移除 Actinium 后该实例可进入主菜单。

## 根因与修复

`GLStateManager.reset()` 会清空顶点属性跟踪，并把 `VertexAttribState.current` 设为 null。启动期间，
游戏线程可在 splash 线程绑定 VAO 的同时执行 reset。旧版 `onBindVertexArray` 把 `current` 设为 map 中的
属性数组后，再通过共享字段 `current[i]` 重算计数；若 reset 恰在两步之间清空该字段，重算就会抛出 NPE。

修复将 VAO map 的初始化、绑定、删除和 reset 操作串行化。reset 会为传入的当前绑定 VAO 创建新的空属性数组，
因此后续状态更新仍有有效目标；绑定时的计数重算直接使用本次绑定取得的数组快照。无参 `reset()` 保留，供原有
调用方使用。

## 验证记录

- 回归用例 `VertexAttribStateTest.resetKeepsCurrentVaoReadyForAttributeUpdates` 在旧实现上于 reset 后更新属性时抛出 NPE；修复后通过。
- `./gradlew check --no-daemon` 通过。
- 用户确认修复后 dev 客户端可正常启动；issue 报告中的 E2Eu 整合包完整复测情况未单独报告。

## 字体纹理对象不匹配

2026-12-02，元素之诗整合包在 Cleanroom 0.6.13-alpha 下初始化游戏时崩溃。报告使用
`Actinium-beta-0.1.1-4d31c065`，异常由启动线程绘制内存条文字触发：

`SplashProgress$2.drawMemoryBar` → `BatchingFontRenderer.drawString` → `flushBatchContents` →
`bindFontTexture` → `SplashFontRenderer.bindTexture`。第 1034 行抛出 `IllegalArgumentException`，
客户端随后在 `SplashProgress.pause` 检查到启动线程失败，抛出 `IllegalStateException: Splash thread`。

`SplashFontRenderer` 使用独立字体纹理，构造时传入的 `TextureManager` 为 `null`。
它的 `bindTexture` 使用对象身份比较参数与自身 `locationFontTexture`，只有同一对象才能通过检查。
路径相等的另一个 `ResourceLocation` 仍会触发异常。

旧 `FontProviderMC` 由所有渲染器共享。客户端与启动线程在构造、绘制或字符度量时，都会改写
provider 的纹理和字宽数组。启动线程已设置自身字体后，客户端的普通字符度量即可覆盖这些字段，
使后续绘制命令记录另一实例的纹理对象。HD 字体映射还会在 provider 选纹理和最终绑定时替换资源，
同样违反启动字体的对象身份要求。

修复后，每个 `BatchingFontRenderer` 独立持有 `FontProviderMC`，保留所属渲染器的原始纹理对象及
字宽数组引用。资源重载对原数组的更新继续可见。启动字体跳过 HD 纹理、字宽、排版和混合覆盖，
提交时把命令的原始纹理对象交给所属渲染器绑定；普通客户端字体继续使用资源包配置。

Cleanroom 0.6.13-alpha 的启动字体只接受自身的 `locationFontTexture`，请求 Unicode 页等其他纹理时
抛出 `IllegalArgumentException`。批处理保留该检查；必须保留每条命令的纹理对象，禁止将其他纹理
替换为启动字体图集，否则 Unicode 页会从 ASCII 图集错误采样。测试直接调用 `bindFontTexture`，验证同路径
的另一纹理对象及 Unicode 页请求都触发原生身份校验异常。

### 2026-12-02 验证记录

- `FontProviderMCTest` 覆盖路径相等、对象不同的字体纹理，以及各实例字宽和原数组更新的隔离。
- `HdFontIntegrationTest` 在批处理开启、关闭两种模式下，覆盖启动字体原始纹理身份、字宽、空格和粗体，并保留普通 HD 字体回归。测试还直接执行批处理纹理绑定方法，确认非原始纹理对象触发启动字体的身份校验；临时恢复无条件替换纹理的旧实现时，两种模式均失败。
- `./gradlew check --no-daemon` 与 `./gradlew build --no-daemon` 通过。
- 用户替换构建产物后确认元素之诗整合包正常启动且兼容龙核。

## LWJGL 2 首次绑定共享上下文时崩溃

2026-12-21，Actinium `beta-0.2.1` 在 Minecraft 1.12.2、Forge 14.23.5.2864、Java 8u492、
LWJGL 2.9.4 下启动时，`SplashProgress.start()` 首次绑定共享上下文。GLSM 用只能容纳 4 个整数的
缓冲区查询 `GL_VIEWPORT`，LWJGL 2 的 `GL11.glGetInteger()` 要求至少保留 16 个元素，
因此抛出 `IllegalArgumentException`。

GLSM 采用 [Angelica 的初始化方式](https://github.com/GTNewHorizons/Angelica/blob/7b0aefdb2baf763e09f1fc99cb69c9af2646ddb0/glsm/src/main/java/com/gtnewhorizons/angelica/glsm/GLStateManager.java#L221-L240)，
创建共享上下文时用 `Display` 的宽高初始化视口和裁剪框，后续绑定时恢复该上下文各自保存的状态。

`./gradlew check --no-daemon` 和 29 项 GL 集成测试通过，覆盖首次绑定、上下文切换和属性栈恢复。
原 Forge 环境待实测，需确认加载画面正常显示并能进入主菜单。

## DrawableGL 访问异常

启用 Forge Splash 时，`SplashProgress.start()` 创建 `SharedDrawable`，并让主线程切换到共享上下文。
原版 LWJGL 2.9.4 的 `DrawableGL` 只有包级访问权限，LaunchWrapper 又将 `org.lwjgl.` 交给父类加载器。
因此 `GLStateManager.bindDrawableContext()` 执行 `instanceof DrawableGL` 时会触发 `IllegalAccessError`。
用户实测关闭 Splash 后可以启动。

LWJGL 2 采用 [Angelica 的处理方式](https://github.com/GTNewHorizons/Angelica/blob/9ccb2977edf8fbce9365bf4ff5097b88e5c29198/glsm/src/main/java/com/gtnewhorizons/angelica/glsm/GLStateManager.java#L540-L585)，
通过 `drawable == Display.getDrawable()` 识别主窗口，直接用 `Drawable` 对象标识上下文。
GLSM 在绑定和注销时都调用 `RenderBackend.contextIdentity()`。Outlands 的 LWJGL 3 和 SDL GPU 后端
继续使用 `getContext()` 返回的对象，使调试捕获与销毁回调使用相同的标识。

在 Java 8 和原版 LWJGL 2.9.4 下，独立 OpenGL 测试用旧包复现了相同的访问异常。
修复后的普通包和调试包都通过了双线程测试。主线程绑定共享上下文期间，Splash 线程绑定并释放主窗口。
暂停、恢复和结束加载后，测试核对了各线程当前的原生上下文与 GLSM 标识，并验证了两种上下文的注销。
原整合包仍需开启 Splash 重启，确认加载画面正常显示并进入主菜单。
