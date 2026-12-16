# Thermal Foundation

## 异常流体液位导致区块构建崩溃

[issue #155](https://github.com/Actinium-Dev/Actinium/issues/155) 的崩溃报告记录了
Thermal Foundation 2.6.7.1 的 `thermalfoundation:fluid_petrotheum[level=7]`，
位置为主世界 `(315, 66, 2031)`。该流体设置 `quantaPerBlock=6`，
Forge `BlockFluidClassic.getQuantaValue` 对此状态返回 `-1`。

`BlockFluidBase.getFluidHeightAverage` 忽略负高度。当一个液面角点的四个采样值全部为负时，
有效采样数为零，除法得到 `NaN`，随后 `getExtendedState` 写入 `LEVEL_CORNERS` 时抛出异常。
报告者提到删减模组后出现问题，异常液位的来源仍待原存档确认。

Actinium 在 `ChunkBuilderMeshingTask.renderBlockLayer` 中检查 `BlockFluidClassic`
的流体量。负流体量的方块直接跳过本次地形绘制，阻止快速渲染与原版 dispatcher
进入异常液面计算。检查使用 primitive `boolean` 返回值，正常路径不分配回调对象。
CTM 邻块纹理查询也在调用 `getExtendedState` 前执行相同检查，异常流体不参与连接与覆盖纹理匹配。
Forge 流体方法保持原样，服务器和存档状态保持原值。每种流体首次触发时输出带液位和坐标的警告。

2026-12-16，独立调用 Cleanroom 0.6.13-alpha 的 Forge 流体实现，使用六级流体、
`level=7` 与同层石头邻块复现了原始异常。逻辑测试检查液体与气体的异常液位会被拒绝、
正常液位仍能通过 Forge 计算四角高度、实体邻块不会被拒绝，以及输入状态保持原值。
原始 Forge 调用继续抛出相同异常，作为调用前检查的对照。
修改后的 `./gradlew check build --no-daemon` 已通过。原存档、有光影及无光影的实机显示待验证。
