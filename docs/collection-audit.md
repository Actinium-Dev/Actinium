# 集合与 Optional 审计

本轮依据实际读写调用使用 fastutil 8.5.18 表示集合。批处理、Iris 与区块调度的数值集合接口直接使用 fastutil，并同步更新调用方。`Class<?>` key 使用 Reference 集合。缺席值、null、排序、LRU、对象身份、并发和弱引用按实际读写规则处理。

## primitive 容器与遍历

primitive key/value 数据使用对应 fastutil map、set 和 list。读取可能合法为 `0`、`false` 或 `null` 的值时，保留 `containsKey` 或显式缺席标记；只在业务域排除该值时才用 sentinel。`ShaderProperties.getSubScreenColumnCount` 直接返回 `Object2IntMap`，调用方用 `containsKey` 区分合法的零列数和缺席项。

访问顺序缓存使用 `Object2ObjectLinkedOpenHashMap` 显式维护顺序：读取时移至末尾，更新时写到末尾，淘汰时从最旧项开始。`ShaderPack.dimensionProgramSets` 的 pinned 项仍跳过淘汰，未改变缓存容量与淘汰时机。

fastutil 7.0.0 和 7.1.0 的 `Object2ObjectMaps` 等工具类没有 `fastIterator` 静态方法。生产代码的 entry 遍历统一使用 GTNHLib 的 `FastutilIterators.fastIterator`，按对应 `FastEntrySet` 选择快速或普通迭代器，仅依赖两个主版本共有的接口。primitive key/value 读取使用 `getIntKey`、`getLongKey`、`getIntValue` 等 primitive accessor。fast entry 会在后续 `next()` 或 `remove()` 后复用，循环不保存 entry；需要排序的统计项先复制到独立记录再排序。`GLSMTextureLifetime` 的删除循环在 `remove()` 前保存纹理 id，再清理关联表。

共享工具的同一编译产物分别在 fastutil 7.0.0、7.1.0 和 8.5.18 的独立 JVM 验证全部重载，检查快速 entry 复用、删除、普通 singleton 和空 map 的行为。模组其余功能继续使用项目共用的 8.5.18，Forge 加载路径沿用已有的类升级设施。`ReadOnlyIntMapsTest` 直接调用 8 的静态 helper，验证这些公开遍历入口同样禁止修改只读视图。

图算法中的索引表使用 primitive list/map。`SimpleFeedbackArcSetProvider` 的洗牌仍按原 Fisher-Yates 次序消耗随机数；`TgfExporter` 缺少顶点编号时仍输出原来的 `null` 文本。两者保留原许可证头。

`ChunkRebuildLists` 及其生产、消费路径统一使用 fastutil FIFO。Iris 的 buffer 索引、翻转状态、mipmap 集合和相关内部接口使用 primitive 集合，保持原不可变性与快照规则。

NBT 与方块状态条件入口接受 `Set<Integer>`，内部复制为只读 `IntSet`；已有 `IntSet` 输入使用 primitive 复制。`BlockEntry` 的构造器和解析 record 保留调用方集合的引用规则，正常解析路径实际提供只读 primitive set；元数据应用时优先使用 primitive 迭代。

`FileNode` 与 `OptionAnnotatedSource` 的行号索引使用只读 `Int2ObjectMap` 有序快照，公开接口与调用方直接使用原始类型 key。

`Material.parameters` 与 `Status.diagnostics` 分别直接使用不可变 `Object2FloatMap` 与 `Object2LongMap`，保留快照隔离、entry 写保护及 Float 的 NaN 和正负零比较规则。

## 保留原集合语义的位置

| 位置 | 保留原因 |
|---|---|
| `OptionsScreenUiState.focusedOptionIdsByTab` | getter 直接返回可变 `HashMap`。调用方可以插入 null 值，再通过 `Map.putIfAbsent` 观察 HashMap 对映射 null 的更新规则。 |
| `ProfileSet.orderedProfiles` | 构造器保留传入的 `LinkedHashMap` 实例，后续 `forEach` 会观察该实例的新增、删除与插入顺序。 |
| `SearchIndex` 的公开 `Map` / `List<Map>` getter | 公开集合允许写入 null，内部 `Object2ObjectOpenHashMap` 支持 null key/value。`SearchSession` 将 `idfWeights` 中的 null 当作缺席项处理，文档 term count 也通过 null 判断缺席。`idfWeights` 的 Double mapped-null 语义阻止改成 primitive value map。 |
| `ShaderProperties.bufferBlendOverrides` 与具体容器 getter | 调用方使用原有 `ArrayList`、`HashSet` 具体签名，保持二进制类型与转换行为。 |
| `OptionMenuContainer` 的对象 Map 接口 | 保存菜单对象引用；数值选项接口直接使用 primitive Map，布尔值域为非 null。 |
| `MapDigraph` 调用方提供的 `VertexMapFactory` / `EdgeMapFactory` 结果 | 图实例保留 factory 返回的 Map 对象并直接读写，替换会丢失调用方选定的比较与存储规则。默认 factory 属于内部创建项，可使用与其插入或比较规则相同的 fastutil map。 |
| `MapDigraph` 默认带 comparator 的 vertex `TreeMap` | `nullsFirst` / `nullsLast` comparator 允许 null 顶点，fastutil AVL map 拒绝 null key。默认无 comparator 的 vertex map 使用 linked fastutil 保留插入顺序。 |
| `PropertiesTokenizer` 解析结果和 `TabFrame.Builder.functions` | NBT 的 null 表示存在性通配；解析结果和 builder callback 直接暴露可写 Map。保留 JDK 对 mapped-null 执行 `putIfAbsent` 等更新的规则。 |
| `Digraphs.scc` 返回的 component `HashSet` | component 迭代决定子图顶点顺序，进而影响反馈边算法的平局选择。只用于成员判断的其它临时 set 使用 fastutil。 |
| `BlockEntry.metas`、`PropertiesTokenizer.ParsedBlockIdentifier.metas` | 保留调用方传入集合的原引用与后续修改可见性。正常解析结果已经是只读 `IntSet`；条件匹配入口接收普通 `Set<Integer>` 时复制为 primitive set。 |
| `APIUtil.apiClassTokens` 的外部 `target` | 调用方提供并持有 Map 实例，必须保留其存储与比较规则。primitive target 的缺席键按 `Map.get(Object)` 返回 null，即使该 map 配置了非空 `defaultReturnValue()`；已存在且等于该默认值的别名继续拼接。默认创建路径使用 `Int2ObjectMap`。 |
| `MixinRenderGlobal.damagedBlocks`、`TileEntityRenderContext`、`ShadowFastTesrProbe` 的 dispatcher renderer 表 | 直接读写 Minecraft 提供的 Map，保留字段绑定与原实例；自行创建的空上下文使用 primitive Map。 |
| `ReadOnlyIntMapsTest`、`BlockMetadataApiTest`、`NbtConditionalIdMapTest` 的 JDK 输入 | 验证 JDK 修改入口、集合借用与复制、null 拒绝。 |
| `ConcurrentHashMap` 计数器、一次性标记和并发缓存 | 调用方依赖线程安全的并发更新、`compute` 或原子值。具体位置为 `AODebug`、`GLDebug`、`ShaderRegressionDebug`、`IrisGlDebug`、`DeferredWorldRenderingPipeline.mvBuiltinsMemo`、`VanillaVertexBufferRenderer`、`PipelineStore`、`VertexAttribs`、`DynamicLightHandlers`、`GlowReplayExclusions`、`UnsupportedOptionRow`。 |
| `WeakHashMap` 生命周期表 | key 不再被其它对象引用时会自动回收；普通 fastutil map 不具备弱引用回收。 |
| `IdentityHashMap` 实例表与集合 | 需按引用身份比较对象；对应内部实现改为 fastutil reference map/set，保留 identity 比较。 |
| `MixinEarly.getASMTransformerClass` transformer 名称列表 | 创建列表时 `FastutilUpgraderTransformer` 尚未注册，保留 `ArrayList`，避免提前加载 Forge fastutil 7 类。 |
| ExtraUtils2 的 `@Shadow ArrayList` 与 `@Redirect HashMap` | Mixin 字段和调用接收者要求精确 JVM 描述符。 |

`Object2ObjectOpenHashMap` 与 `HashMap` 对 mapped-null 执行 `putIfAbsent` 的行为不同。使用该操作且依赖具体更新规则的代码保留 `HashMap`；只进行已经核实的 get、put、containsKey 或业务明确区分缺席的调用可使用 fastutil object map。

## 不可变视图与 Optional

`ReadOnlyIntMaps` 封装 primitive entries，拒绝通过 `entry.setValue` 写入。`ReadOnlyIntSets` 同时封闭普通迭代器与 `intIterator()` 的 `remove`。对象 Map 的只读 entry view、键/值视图及 primitive 入口分别检查，禁止仅限制 Map 的直接修改方法。

快照与 live view 保留原有差别：快照复制数据并保留迭代顺序，live view 继续读取 delegate 的后续变化。JDK `Map.of`/`List.of`、既有不可变对象集合和有特殊复制要求的容器保持相应语义。

`ImmutableOptionValues` 的布尔值保存为独立 primitive map 并封装为不可变对象；内部 map 与 entry 不对外暴露，`mutableCopy` 再次复制。行为测试覆盖源数据修改、copy 的 entry 写入、批量替换和清空后的相互隔离。`DeferredWorldRenderingPipeline.cachedPasses` 的 backing 使用 fastutil，调用时保留 JDK `Map.computeIfAbsent` 的 `Function` 重载，使返回 null 的 shadow resolver 保持不缓存。

模型属性、掉落物显示列表和 shader 变换的访问顺序缓存显式移动命中项。动态容量仍在新增 key 时读取，每次新增最多淘汰一项；资源释放在移除原目标之前执行，释放失败保留目标，释放回调改变顺序时仍删除原目标。shader 磁盘 marker 的 map 和快照使用 linked fastutil，保留写入顺序与原同步范围。

`ItemPropCache` 和 `FastLitItemDisplayListCache` 在清理资源期间保留原 `LinkedHashMap` 的结构修改检测。释放回调改变访问顺序后，下次读取迭代项时抛出 `ConcurrentModificationException`，保留缓存及回调已发生的修改，避免 fastutil 迭代器再次访问已释放项。测试覆盖可重入读取、释放异常、空/单/多项清理和最后一项的回调；显示列表测试使用真实 managed list 的删除链。

透明声明包含未声明、不透明、半透明三个状态。`PassOverride` 和 display list 回放使用 `ByteArrayList` 保存共享的三态 token；`GbufferPrograms` 负责编码、恢复及原录制事件，旧 Boolean 入口保持行为。初始 null 不会被拆箱，嵌套退出恢复进入前的状态。只包含 true/false 的其它栈继续使用 `BooleanArrayList`。

私有可空状态改用内部 nullable 入口，公开 Optional 方法保持原签名并在边界适配。`CeleritasTerrainPipeline.PassInfo.sources` 的公开 `EnumMap` 继续保存 `Optional`，调用方可观察并修改该值类型。

primitive Optional 保留无法安全表示缺席的场景：uniform location 的 `0` 有效而 `-1` 无效，可在内部使用明确的 `-1` 查询入口；阴影距离中的 `-1` 自身有意义，仍需独立表示缺席。`System.nanoTime()` 可返回任意 long，指标中的 `0` 也是合法值，对应公开 `OptionalLong`/`OptionalDouble` 保留。
