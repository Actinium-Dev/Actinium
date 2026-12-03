# DragonCore 字体、GUI 预览与盔甲光效兼容性说明

兼容状态：已验证。用户于 2026-12-02 确认字体与 GUI 预览兼容龙核，2026-12-03 确认盔甲附魔光效共存修复后整合包正常启动。
最后更新：2026-12-03。

## 源码与验证范围

本次核对 Actinium 当前的字体兼容、顺序几何批处理与 GUI 实体预览实现，并对照本地
`D:/code project/ElementExtension/tmp/decompiled/DragonCore/` 中的龙核反编译源码。
该目录的 `mcmod.info` 声明版本为 `1.12.2-2.6.2.8`，Minecraft 版本为 `1.12.2`。

历史问题来自元素之诗整合包（Cleanroom 0.6.13）：以 Actinium 替换 OptiFine 后，服务器经
FontConfig 配置的自定义字体渲染异常。2026-12-02 的验证记录为用户确认正常启动且兼容龙核；
源码核对版本按上述元数据记录。

## 原生解析与文本度量

龙核的 `eos.moe.dragoncore.bt` 继承 `FontRenderer`，在
`func_78255_a(String, boolean)`（`renderStringAtPos`）中解析文本。它从 `tfa.h` 的字符表
读取自定义字形，处理 `§` 后接图标字符、直接映射字符、`§#RRGGBB` 颜色、普通格式码、
阴影和粗体。自定义图片通过 `gw.ALLATORIxDEMO(String)` 选择纹理，再调用
`io.ALLATORIxDEMO(FFFFFFFF)` 绘制；普通字符继续调用 `renderChar`，由 `doDraw` 处理推进及装饰线。
字符串宽度与裁剪也由 `bt` 的原生方法计算。

原先 Actinium 的通用 `BatchingFontRenderer` 直接解析并绘制字符串，绕过龙核覆写的
`renderStringAtPos`，导致自定义字形与格式处理失效。当前 `FontBatcherCompat` 在确认
`Mods.DRAGONCORE` 存在、实例继承 `FontRenderer` 后，遍历实例类及其父类，识别
`eos.moe.dragoncore.` 包内的渲染器。命中时，`MixinFontRenderer` 保留原生绘制调用链。
`HdFontLayout` 同样保留原生字宽、字符串度量及裁剪逻辑，使布局与龙核的字符推进规则一致。
该识别也覆盖龙核渲染器在其他包中的子类。

## 按绘制顺序批处理

`MixinDragonCoreFontRenderer` 包装 `bt.renderStringAtPos` 的原始调用，通过
`DragonCoreFontBatching` 建立线程局部会话。龙核继续执行完整文本解析，Actinium 收集解析过程中
产生的几何数据。批处理仅对运行时类名恰为 `eos.moe.dragoncore.bt` 的实例启用；未知子类继续
使用原生绘制。全局批处理禁用设置、NeoFontRender 或 Emojicord 在位时，也保留原生绘制。

普通字符由 `MixinDragonCoreGlyphCapture` 在 vanilla `renderDefaultChar` 与
`renderUnicodeChar` 中收集四顶点 `GL_TRIANGLE_STRIP`，再按相同图形转换为四边形。
龙核自定义字形与图标从 `io.ALLATORIxDEMO(FFFFFFFF)` 调用处收集位置和纹理坐标。
`OrderedFontGeometryImpl` 使用有界、复用的 `POSITION_TEX` 缓冲区，只合并连续且纹理、
纹理启用状态及 RGBA 颜色一致的几何数据，按生成顺序提交，保持文字、图标与阴影的先后关系。

以下边界会先提交待绘制几何数据：

- 纹理或颜色状态变化、缓冲区容量不足，以及解析器进入、返回或嵌套调用。
- 调用龙核纹理查询方法，或执行需要加载、切换纹理的 vanilla 纹理绑定。
- 绘制下划线、删除线，或执行当前状态下无法收集的字形、图标操作。

已加载且当前已绑定的 vanilla 字体 `SimpleTexture`，满足受控纹理绑定条件时可以保留连续批次。
外部调用期间暂停收集，返回后恢复；解析方法通过 `finally` 提交剩余数据并结束当前会话作用域。
捕获到不完整图元或非法顶点序列时记录错误并抛出异常。

`NativeFontGeometryImpl` 仅在渲染主线程、GLSM 缓存与上下文有效、流式绘制及固定管线模拟可用、
纹理单元与程序状态符合要求时收集几何数据。显示列表录制、即时模式绘制中或其他不符合条件的
状态继续执行原生 GL 调用。提交经 `BufferBuilderStreamingDrawer.drawRaw` 完成，并在 `finally`
中恢复提交前的纹理绑定、纹理启用状态、颜色与活动纹理单元。

## GUI 实体预览

`MixinDragonCoreEntityPreview` 包装
`eos.moe.dragoncore.xn.drawEntityOnScreen(IIIDDLnet/minecraft/entity/EntityLivingBase;)V`。
进入时调用 `GuiGlStateBoundary.beginEntitySurface()`，在 `finally` 中结束 GUI 实体预览作用域，
支持嵌套调用和异常退出。

预览作用域内，Iris 盔甲层注入跳过世界渲染使用的物品 ID 设置、重置与附魔光效条件切换，
盔甲附魔光效批处理也跳过该路径，使实体预览保持所在 GUI pass 的状态。
这里的 `EntitySurfaceState.restore()` 负责结束作用域标记，预览内部的 GL 状态设置与恢复继续
由龙核原始绘制方法执行。

## 世界盔甲附魔光效

龙核 `mixins.dragoncore.json:MixinLayerArmorBase` 用 `@Redirect` 改写 `LayerArmorBase.renderArmorLayer`
中对 `renderEnchantedGlint` 的调用点（handler `mixin_renderArmorLayer_renderEnchantedGlint`，优先级 1000）。
Actinium 的 `MixinLayerArmorBaseGlint` 必须在同一调用点使用 MixinExtras `@WrapOperation`，通过 `Operation`
回调执行原始调用，才能与龙核的 `@Redirect` 共存；禁止改用原生 `@Redirect`，否则两者优先级相同会触发注入
冲突，Actinium 注入被跳过后 `defaultRequire=1` 判定失败，抛出 `InjectionError`，连锁导致 `LayerArmorBase`、
`LayerBipedArmor`、`RenderSkeleton$1` 加载失败，游戏在 `RenderManager` 初始化阶段崩溃。

`ArmorGlintBatching` 的 `captureBase`、`renderGlint`、`drawGlintLayer` 接收 `Runnable` 回调执行原始
`model.render` 与 `renderEnchantedGlint` 调用；禁止直接调用 `LayerArmorBase.renderEnchantedGlint(...)`，
否则会绕过龙核对该调用点的改写。pack 装备光效（`ItemPackRendering.drawEquipmentGlint`）与世界光效开关
（`shouldRenderGlint`）保留。该注入绑定 vanilla `LayerArmorBase`，与上述龙核专用 Mixin 的混淆类名绑定
相互独立。

2026-12-03 用户确认元素之诗整合包（DragonCore 2.0.1、Armourer's Workshop 0.49.1）正常启动，盔甲附魔
光效渲染正常；`./gradlew check` 通过。

## 版本绑定与维护

原生文本识别依赖模组存在性、继承关系与包名前缀；顺序批处理和 GUI 预览注入绑定具体混淆类名、
方法签名与调用点。当前绑定包括：

- 字体解析器：`eos.moe.dragoncore.bt` 的 `func_78255_a(String, boolean)` /
  `renderStringAtPos(String, boolean)`。
- 普通字形调用：`bt.func_181559_a(CZ)F` / `bt.renderChar(CZ)F`，要求至少匹配两处调用点。
- 纹理查询：`gw.ALLATORIxDEMO(Ljava/lang/String;)V`，要求至少匹配两处调用点。
- 自定义字形与图标绘制：`io.ALLATORIxDEMO(FFFFFFFF)V`，要求至少匹配两处调用点。
- GUI 实体预览：`xn.drawEntityOnScreen(IIIDDLnet/minecraft/entity/EntityLivingBase;)V`。

`mixins.actinium.dragoncore.json` 将两个龙核专用 Mixin 列为客户端注入，设置 `required: true`
及 `defaultRequire: 1`；字体调用点另有显式匹配数量要求。龙核升级时必须重新核对上述类名、
方法描述符、调用次数、原生解析及 GL 绘制顺序，并验证启动、混合文本、图标与 GUI 实体预览；
注入绑定变化会导致 Mixin 应用失败。包名前缀识别与具体版本绑定需要分别维护。
