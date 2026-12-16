# Thermal Foundation

## 异常流体液位导致区块构建崩溃

[issue #155](https://github.com/Actinium-Dev/Actinium/issues/155) 的崩溃报告记录了
Thermal Foundation 2.6.7.1 的 `thermalfoundation:fluid_petrotheum[level=7]`，
位置为主世界 `(315, 66, 2031)`。该流体设置 `quantaPerBlock=6`，
Forge `BlockFluidClassic.getQuantaValue` 对此状态返回 `-1`。

`BlockFluidBase.getFluidHeightAverage` 忽略负高度。当一个液面角点的四个采样值全部为负时，
有效采样数为零，除法得到 `NaN`，随后 `getExtendedState` 写入 `LEVEL_CORNERS` 时抛出异常。
报告者提到删减模组后出现问题，异常液位的来源仍待原存档确认。

Actinium 在 `getFluidHeightForRender` 返回时，仅对 `ActiniumBlockAccess` 中本格
`BlockFluidClassic` 的负流体量、负高度使用零渲染高度。实体邻块的负采样值保持原值，
服务器和存档状态保持原值。每种流体首次触发时输出带液位和坐标的警告。

2026-12-16，独立调用 Cleanroom 0.6.13-alpha 的 Forge 流体实现，使用六级流体、
`level=7` 与同层石头邻块复现了原始异常。变换测试通过实际 Forge 调用检查液体与气体的
四角高度、正常液位、实体邻块采样及输入状态，并保留普通世界的原始异常作为对照。
`./gradlew check build --no-daemon` 已通过。原存档、有光影及无光影的实机显示待验证。
