# Mekanism CE Unofficial 兼容说明

兼容状态：部分（MakeUp UltraFast 9.1f 下的 dev 实测通过；其他光影包待验证）

最后更新：2026-12-31

## 验证范围

- Mekanism-CE-Unofficial 10.0.5.021（CurseForge `840735:8862568`）
- Minecraft 1.12.2、Cleanroom 0.6.12-alpha、Java 25.0.3、Windows 10 dev 环境
- MakeUp UltraFast 9.1f
- 场景：放置大型化学清洗机；手持物品模型正常，放置后的机器贴图发白

## 根因

大型化学清洗机的方块实体 renderer 开启 `ModelLargeChemicalWasher` 的 glow pass。该 pass 在基础模型之后绘制 `ChemicalWasher_ON/OFF.png` 和 LED 贴图，并请求 `SRC_ALPHA / ONE_MINUS_SRC_ALPHA` 混合。手持物品路径用同一个模型，但传入 `isEnableGlow = false`，所以不会绘制这层 overlay。

Iris 在 shaderpack pass 内锁定 blend state。GLSM 会把锁定期间的 vanilla blend 修改延后；Mekanism 的 overlay 因此可能沿用 shaderpack 当前的混合状态。日志中可见当前 blend 被禁用，而 Mekanism 保存的 vanilla 请求仍是启用 alpha blend，这会让透明 overlay 覆盖基础贴图并使模型发白。

## 修复

条件 Mixin 只在 Mekanism 的 `MekanismRenderer` 类存在时加载。在 `enableGlow` 与 `disableGlow` 之间，兼容层检查 shaderpack 是否正在使用锁定 blend，以及保存的 vanilla blend 是否请求 alpha 混合；符合时应用该请求，并在 glow pass 结束后恢复 shaderpack 的 blend 状态和锁。

兼容层读取 blend state 的延后请求，不关闭 overlay、LED 或光影，也不改变无光影时的渲染路径。

## 验证记录

- 2026-09-28：用户在 MakeUp UltraFast 9.1f + Mekanism-CE-Unofficial 10.0.5.021 dev 环境确认大型化学清洗机贴图恢复正常。
- 诊断日志记录 13,529 个 shaderpack glow pass 应用了保存的 alpha blend 请求；506 个无光影 pass 未触发兼容覆盖。每个已覆盖 pass 都记录了 shaderpack blend 状态恢复。
- 最终源码清理后，`./gradlew check --no-daemon` 通过。
- 其他用户报告过问题的光影包仍待实测；手持物品的最终回归也待补。

## 大型燃气发电机发光时崩溃

[#600](https://github.com/Actinium-Dev/Actinium/issues/600) 报告在贪婪整合包 2 中使用
Mekanism CEU 10.0.5.222 和 Complementary Unbound r5.10.1 + Euphoria Patches 1.11.5 时，
大型燃气发电机绘制发光层会触发空指针异常。用户确认 Actinium 0.2.2 正常。

0.2.3 中，GLSM 在写入各颜色附件的混合状态前会提交待绘制的模型。提交过程中切换光影 pass
会清空旧 pass 的混合状态表。此时 `BlendModeStorage.applyBufferOverrides()` 正在遍历该表，
fastutil 迭代器读取下一项时抛出 `this.wrapped is null`。即使只有一个附件，旧设置也可能覆盖新 pass 的混合状态。

Iris 现在先提交批次，再检查当前 pass 和临时混合作用域。重新应用各附件设置期间暂停批次提交。
退出发光阶段时，即使提交失败，也会释放仍属于当前作用域的临时状态并保留原异常。

使用 0.2.3 的 `BlendModeStorage` 和 fastutil 8.5.18，在 OpenGL 集成测试中复现了报告中的调用栈。
修复后，16 项混合状态单元测试、28 项定向 OpenGL 测试及 Gradle `check`、`build` 均通过。
原整合包中发电机运行、停机和重新启动时的发光贴图仍待实测。

## 激光粒子

GreedyCraft 2 的崩溃截图显示，`ParticleLaser.drawComponent` 在 `BufferBuilder.begin` 抛出
`Already building!`。`ParticleInstancer` 给未注册描述器的粒子传入独立采集缓冲，而
Mekanism 的 `ParticleLaser` 在该缓冲上开始绘制，却通过共享 `Tessellator` 结束绘制。
绘制下一个激光组件时，采集缓冲仍处于打开状态。

Actinium 在 Mekanism 与 `ParticleLaser` 类都存在时注册条件 Mixin。激光绕过实例化采集，
先结束外层粒子批次，再使用空闲的共享缓冲绘制，结束后恢复外层批次原有的绘制模式和顶点格式。
带外层 `draw` / `begin` 的 Mekanism 构建在这段调用内跳过这两个操作，激光组件自身的绘制保留。

2026-11-20：`gradlew build --no-daemon` 与 13 项定向粒子 GL 测试通过，其中两个用例覆盖了带有和不带外层
`draw` / `begin` 的激光绘制流程。GreedyCraft 2 内的实际激光场景待复测。
