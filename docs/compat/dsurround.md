# Dynamic Surroundings 天气渲染

开启 `Enable Weather Control` 后，客户端加载世界时会为尚未注册天气渲染器的维度创建 `RenderWeather`。
它在构造时加载 `StormRenderer`。Dynamic Surroundings 3.6.3 使用 `render(EntityRenderer, float)`，
4.0.1 增加了 `boolean dustOnly` 参数。只匹配两参方法时，4.0.1 会在创建 `WorldClient` 期间抛出
`InvalidInjectionException`，后续网络包访问尚未初始化的世界时会连续报错。

`MixinStormRenderer` 为两种签名分别声明 `@WrapMethod`，通过 `@Group` 要求恰好一个注入成功。
4.0.1 启用粒子天气时传入 `dustOnly=true`，让 `StormRenderer` 只绘制沙尘。两种入口都在
`finally` 中恢复调用前的粒子材质 ID。

## 验证

使用项目的 `MixinProbeRunner` 和两个版本的发布包进行无窗口验证。修复前，4.0.1 在匹配两参方法时
复现异常。修复后，3.6.3 和 4.0.1 各自匹配一个入口，雨、雪和沙尘的注入均成功。

实机复测时保持 `Enable Weather Control=true`，进入主世界。分别开启和关闭 4.0.1 的粒子天气，
检查雨雪和沙尘的显示，并确认日志中没有 `MixinStormRenderer` 注入失败。
