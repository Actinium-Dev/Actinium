# LagGoggles（TickCentral）兼容性说明

兼容状态：部分，方法体搬迁由正常与搬迁布局的字节码测试覆盖，模组组合实机验证待确认。
最后更新：2026-11-29

## 验证范围

- 版本：LagGoggles 5.9（CurseForge 283525，tag `1.12.2-5.9-140`）+ TickCentral 3.2（独立分发的 coremod，
  `RenderManagerTransformer` 由 LagGoggles jar 提供）
- 相关功能：实体渲染的 `entityId` uniform 与 entities gbuffer phase（`RenderManagerIrisMixin`）
- 相关 issue：#166
- 复现日志：issue #166 中 LagGoggles 组的 `latest.log` / `debug.log`

## 症状：共存时启动崩溃（issue #166）

### 现象

只安装 Actinium 时启动正常；装上 LagGoggles（连带 TickCentral）后**启动阶段必崩**，日志顺序固定：

1. `InjectionError: Critical injection failure: Redirector actinium$renderEntityWithIrisId(...) in
   mixins.actinium.iris.json:features.iris.RenderManagerIrisMixin from mod actinium failed injection check,
   (0/1) succeeded. Scanned 0 target(s).`
2. `MixinTransformerError` → `ClassNotFoundException` / `NoClassDefFoundError:
   net/minecraft/client/renderer/entity/RenderManager`
3. `LoaderException: contenttweaker Failed to load new mod instance`（ContentTweaker 的
   `ResourceLoader.setup` 反射读取 RenderManager 字段时踩到第 2 步）

没有崩溃报告，JVM 直接被结束。第 3 步只是下游症状，不是 ContentTweaker 缺陷。

### 机制

1. `mixins.actinium.iris.json` 的 `injectors.defaultRequire = 1`。修复前的
   `RenderManagerIrisMixin` 在 `RenderManager.renderEntity(Lnet/minecraft/entity/Entity;DDDFFZ)V`
   **方法体内**下了两个 `@Redirect`，锚点为 `Render.doRender` 与 `Render.doRenderShadowAndFire`
   两个调用点。
2. LagGoggles 作为 coremod 注册 `com.github.terminatornl.laggoggles.tickcentral.RenderManagerTransformer`
   （日志 `Loaded coremods (and transformers)` 段可见），其 `transform()` 对
   `net.minecraft.client.renderer.entity.RenderManager` 做**方法体搬迁**：
   按 `desc.endsWith(";DDDFFZ)V")` 找到渲染方法，用 `CopyMethodAppearance` 复制出同签名的新方法，
   新方法体是转发到 `RenderManagerAdapter.redirectRenderEntity` 的一行调用；
   随后把**原方法改名为 `laggoggles_trueRender`**（`Main.MODID_LOWER + "_trueRender"`）并把复制出的
   转发方法挂回原名；`Initializer.renameTargetInstruction` 再把 adapter 内部的调用改写成
   `laggoggles_trueRender`。
3. 于是变换后的类里：`renderEntity` 只剩转发桩，`Render.doRender` 调用点被搬进
   `laggoggles_trueRender`。TickCentral 的变换先于 Mixin 应用（由失败结果反推：若 Mixin 先应用，
   注入会落在原方法体上并随方法体一起被改名，不会失败）。
4. Mixin 仍然**找得到**目标方法（否则报的是 `could not find any targets matching ...`），
   但在名为 `renderEntity` 的方法里再也找不到那个调用点，`require = 1` 校验失败 →
   `InjectionError`。日志里的 `Scanned 0 target(s)` 是 Mixin 0.8.7 的报数缺陷：
   `InjectionInfo.targetCount` 字段在源码里从未被赋值，恒为 0，**不代表"没有匹配到方法"**
   （该语义由 `TargetSelectors.validate` 的另一条报错承担）。
5. `InjectionError` 让 Mixin 放弃整个 `RenderManager` 类的变换（`MixinTransformerError`），
   类加载失败，依赖它的 ContentTweaker 构造随即抛 `NoClassDefFoundError`，启动崩溃。

## 当前实现

实体绘制使用保留原始数值参数的 `@Redirect`，同时选择 `renderEntity` 与
`laggoggles_trueRender`。原方法体和 LagGoggles 搬迁后的方法体均包含真实绘制调用，
每个注入点必须在其中一个方法中命中一次。

`RenderManagerIrisMixin` 分别重定向 `Render.doRender`、`doRenderShadowAndFire`、
`RenderManager.renderDebugBoundingBox` 和 `Render.renderMultipass`。
`EntityRenderCalls` 在每个实际绘制范围内维护实体 id 与 gbuffer phase，并在异常时恢复。
主模型调用同时处理批次资格，掉落物调用保留 item id 与实例化范围。
这些调用直接传递 `double`、`float` 与 `boolean`，避免 `Operation.call(Object...)` 的数组和装箱。

BetterPortals 在入口取消渲染时，后续绘制调用不会执行，也不会进入实体 phase。
原有 LagGoggles 方法体搬迁兼容继续生效，注入顺序冲突按实际模组组合处理。

## 验证

`RenderManagerIrisAnchorTest` 读取真实 dev `RenderManager` 字节码并模拟 TickCentral
的方法体搬迁，分别检查正常和搬迁布局中的四个真实绘制调用，以及处理函数的原始参数和返回类型。
统一构建与客户端性能验证见 [渲染优化验证记录](F:/clone/Actinium/docs/rendering-optimization-validation.md)。

LagGoggles 5.9 与 TickCentral 3.2 的实机组合继续按以下场景确认：启动进入世界、光影实体 id、
名称牌、火焰材质、实体阴影与 debug 包围盒。

Curvy Pipes 在原 issue 中的原生崩溃另行记录，其日志未产生 Java 异常，与上述方法体搬迁无关。
