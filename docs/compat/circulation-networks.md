# 环流网络的节点 HUD 与中枢渲染

在 Minecraft 1.12.2 的 OpenGL 核心上下文中，将节点放到基座上并让准星指向节点。
出现网络 HUD 后，`NodeHudRenderingHandler.onRenderWorldLast` 关闭
`LegacyWorldRenderStateGuard`。环流网络（`circulation_networks`，包内版本 1.2.0）
的 `restoreTextureCoordinates` 有两处四分量坐标调用，分别来自 GL13 和 ARB。
旧的重定向表仅覆盖了部分双分量入口，恢复坐标时可直接进入已移除的固定管线函数，
导致客户端在原生层退出。中枢渲染也使用同一个状态保护器。

Actinium 将 GL13 和 ARB 的四分量浮点入口转到 GLSM。当前坐标按调用指定的纹理单元保存，
不改变活动纹理单元。光照贴图保留完整坐标，Minecraft 亮度事件继续使用前两个分量。
两分量写入将后两个分量恢复为 0 和 1。图元外的显示列表编译与回放、退出状态和
固定管线的当前光照坐标使用同一组值。即时模式下的逐顶点 UV 沿用现有的双分量格式。

## 复验

- 用实际转换器读取环流网络发行包，确认两个调用都解析到
  `GLStateManager.glMultiTexCoord4f(IFFFF)V`。
- 检查四个纹理单元的保存与恢复、亮度同步、显示列表回放和相同亮度下的 R/Q 更新。
- 在隔离存档放置基座与不同节点，反复移入和移出准星。分别检查节点 HUD 和中枢渲染完成、
  后续帧正常，记录光影开关和 OpenGL 错误。

在[离屏整合包](../compatibility-matrix.md)中分别关闭光影和使用 BSL v10.0，
通过基座依次放置中继、端口和充能节点，确认实际射线命中、节点数据到达和 HUD 正常返回。
拆除节点后单独放置中枢。两次运行均观察到坐标恢复完成，取样画面没有 OpenGL 错误。
