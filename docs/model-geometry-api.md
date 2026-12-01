# 模型几何注册与批量提交

通过 `com.gtnewhorizons.angelica.api.tesr.ModelGeometryApi.provider()` 获取 `ModelGeometryProvider`。调用必须位于渲染线程；提交复用当前实体或 TESR 渲染范围、材质队列与已选后端。外部调用方只持有 `ModelGeometry` 和 API 接口。

`isAvailable()` 检查当前范围与程序是否接受共享矩阵绘制，可在收集姿态前调用。具体材质资格由提交入口继续判断。程序的非顶点阶段要求独立 model-view、缺少模板变体或当前没有实例绘制能力时返回 `false`。`trySubmit`、`submitBatch` 和局部树提交返回 `false` 时均未加入该次几何，调用方执行原绘制一次。

## 几何与实例格式

`register(packed, vertexCount, drawMode)` 复制有效顶点范围，调用后可以复用输入数组。支持 `POINTS`、`LINES`、`TRIANGLES`、`QUADS` 独立图元列表，顶点数必须包含完整且非空的图元。

每顶点为 8 个 `int`，位置与 UV 使用 `Float.floatToRawIntBits` 编码：

| 索引 | 内容 |
| --- | --- |
| 0、1、2 | 局部坐标 X、Y、Z |
| 3、4 | 原纹理 U、V |
| 5 | ABGR 顶点颜色 |
| 6 | 低三字节依次为 signed-byte X、Y、Z normal |
| 7 | packed light |

实例矩阵为 16 个 column-major `float`，包含完整、有限的 affine model-view。颜色与 overlay 为 ABGR，实例 light 的低、高 16 位分别保存 block、sky light。实例属性沿当前渲染器的乘色、光照与 overlay 规则处理。

`packedEntityInfo` 的低三个 16 位字段依次为 entity、block-entity、item ID，`65535` 表示 `-1`。纹理参数为 `ResourceLocation`，`null` 表示不采样纹理。材质可以使用公开的 `TesrMaterial`，也可使用 `CURRENT_STATE` 请求解析当前状态。

```java
ModelGeometryProvider provider = ModelGeometryApi.provider();
ModelGeometry geometry = provider.register(vertices, vertexCount, ModelGeometryProvider.QUADS);

boolean queued = provider.trySubmit(geometry, modelView, 0,
    color, light, overlay, packedEntityInfo, texture, material);
```

`submitBatch` 对所有实例共用 geometry、texture、material。矩阵从 `matrixOffset` 开始，每实例前进 `matrixStride` 个 float，stride 至少为 16；其余属性数组从 `instanceOffset` 开始。数组范围在入队前完整检查，整个批次统一接受或拒绝。提交返回后可以修改全部借用数组。

静态源保留原 UV，图集区域由内部实例输入决定。当前程序或采样条件不适用图集时使用普通纹理。外部调用方继续提交原纹理和原 UV。

## 局部树

`openPoses()` 返回 `ModelPoseScope`。`root` 复制完整外层矩阵；`node` 保存局部参数并返回本 scope 的节点编号。parent 为 `-1` 时使用指定 root，其他 parent 必须已存在且属于同一 root。

普通节点依次应用 offset、pivot、Z/Y/X 旋转；`single=true` 时应用 pivot、Y/X/Z 旋转。pivot 已转换到几何使用的单位，角度为 radians，并沿用 1.12.2 的 float degree 转换。

```java
try (ModelPoseScope poses = provider.openPoses()) {
    int root = poses.root(modelView, 0);
    int parent = poses.node(-1, root, 0, 0, 0, pivotX, pivotY, pivotZ,
        angleX, angleY, angleZ, false);
    int child = poses.node(parent, root, 0, 0, 0, childX, childY, childZ,
        childAngleX, childAngleY, childAngleZ, false);
    boolean queued = poses.trySubmit(geometry, child, color, light, overlay,
        packedEntityInfo, texture, material);
}
```

注册的任意 mesh 使用按需求出的 CPU 层级矩阵，再由正常模板或软件 GPU 路径消费；相同节点的祖先矩阵复用已有缓存。原版 cuboid 模型入口另有内部 GPU 层级求值。所有公开调用保持相同的矩阵与属性规范。

嵌套 scope 必须逆序关闭，内层存活期间外层暂停使用。关闭后已提交的几何继续有效，旧 scope 引用后续使用会抛出异常。内部复用节点和矩阵存储，每个节点不创建独立对象。

## 更新与释放

`replace` 先验证并复制完整新源，再切换 handle；已排队的实例保留旧源。`invalidate` 保留不可变源并退休其渲染缓存，下次提交重建。`release` 终止 handle 生命周期，后续操作抛出异常。资源退休遵循当前帧的提交与完成顺序。

外部模组必须在自身几何改变时调用 `replace` 或 `invalidate`，不再使用时调用 `release`。禁止修改 provider 持有的源或依赖内部 VBO、storage binding、SDL handle 与 relocated JOML 类型。
