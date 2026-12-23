# OpenGL ES 兼容性

## FCL 原生 GLES 启动

FCL 通过 `POJAV_RENDERER` 接管上下文时，Adreno 830 返回原生 GLES 3.2 上下文。Actinium 原先按桌面 OpenGL Core 校验该上下文，Forge 在创建窗口时终止启动。

Actinium 现在读取实际的 `GL_VERSION`，验证 GLES 3.2 或更新版本后初始化 GLES。Outlands 在启动画面切换线程时按已验证的上下文类型恢复 LWJGL 函数表。

用户确认 FCL、Outlands 2026.11.28-4 与 Adreno 830 的原实例使用测试包后恢复启动。Windows 上分别模拟 FCL 返回原生 GLES 和显式创建 GLES 上下文，NVIDIA 驱动下两种模式各通过 34 项集成测试。完整 Gradle 构建通过。

## 点大小查询

GLSM 在初始化时调用 `GLStateManager.maxPointSize()`，缓存驱动支持的点大小上限。旧实现先查询平滑点的 `GL_POINT_SIZE_RANGE`，再查询 `GL_ALIASED_POINT_SIZE_RANGE`。GLES 只支持后一个枚举，第一次查询会产生 `GL_INVALID_ENUM`。修复后，GLES 直接读取非平滑点范围的上限。桌面 GL 仍依次查询两种范围，并缓存两个上限中的较大值。[Angelica #2346](https://github.com/GTNewHorizons/Angelica/pull/2346)

2026-11-24 在 Windows、Java 25、RTX 4060 Laptop GPU（NVIDIA 566.26）上验证了基于 Actinium `842f8bdc` 的修复。

| 验证场景 | 实测结果 |
| --- | --- |
| Minecraft 1.12.2 `runClient`，桌面 OpenGL 4.5 | 平滑与非平滑点的上限均为 `2047.0`，GLSM 缓存值为 `2047.0`。 |
| 独立 GLES 3.2 上下文 | `maxPointSize()` 返回 `2047.0`，与驱动报告的非平滑点上限一致。查询后 `glGetError()` 返回 `GL_NO_ERROR`。 |
| 独立桌面 OpenGL 3.2 上下文 | `maxPointSize()` 返回 `2047.0`，与驱动报告的两种上限中的较大值一致。查询后 `glGetError()` 返回 `GL_NO_ERROR`。 |

上述桌面客户端完成点大小查询后，HBM 在预初始化阶段查找 `KeyBinding.HASH` 失败，启动中止。
