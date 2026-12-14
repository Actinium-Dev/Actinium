# FoamFix 实体元数据兼容性

在 Minecraft 1.12.2、Cleanroom 0.6.13-alpha 下，启用 `config/foamfix.cfg` 中 `experimental` 分组的 `fasterEntityDataManager` 后，FoamFix 先将 `EntityDataManager` 构造器中的 `Maps.newHashMap()` 替换为 `EntityDataManagerPatch.newArrayBackedMap()`。Actinium 找不到原版分配指令，抛出 `Unexpected entity entry map allocations: 0`，导致客户端启动失败。

FoamFix 的数组存储只实现了 `Map`，Actinium 的直读分支需要将其转换为 `Int2ObjectMap`。`EntityDataEntriesTransformer` 检测到 FoamFix 的工厂调用写入实例字段时，保留原有存储和带锁读取逻辑。关闭该选项时，Actinium 仍可优化原版存储。

2026-12-14，`preservesFoamFixStorageAndLockedReads` 在原版类字节码上模拟 FoamFix 的替换，修复前复现相同异常，修复后验证转换器原样返回输入字节码。`./gradlew check --no-daemon` 通过。原整合包仍待实测，需开启该选项并确认客户端能启动、进入世界和加载实体。
