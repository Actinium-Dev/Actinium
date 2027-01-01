# 区块渲染扩展

`TerrainRenderApi` 为每个区块渲染器创建一个可选的 `TerrainPipeline`。扩展可以排序候选、等待输入、核对上传与绘制身份，并观察任务实际占用资源的时间。Actinium 负责遍历、调度、执行、生成命令和释放资源。

## 注册与线程

客户端在创建渲染器前调用 `TerrainRenderApi.register`，保存返回的 `TerrainScope`。同一时刻只允许一个工厂。工厂按 `WorldClient` 和 `TerrainAccess` 创建实例，返回 `null` 的渲染器沿用原生路径。关闭注册只影响后续创建的渲染器。视距变化、资源重载等操作可能在同一世界重新创建渲染器，必须用 `RenderSectionManager.terrainPipeline()` 查询当前实例。

客户端资源重载开始时，Actinium 等待各个已接入的渲染器结束构建并关闭各自的管线，包括其他相机使用的渲染器。监听器请求的重复重建延至重载结束。重载期间首次接入的相机会关闭刚创建的管线，等资源发布后重新创建管线并获取就绪列快照。已经解绑的世界跳过恢复。重载失败时仍逐个恢复存活的绑定，恢复异常附加到原异常。每次恢复都重新调用当时注册的工厂。

下面的扩展统计每个渲染器向后端提交的区段命令数。GPU 仍可能裁掉其中的图元。

```java
import com.dhj.actinium.api.render.terrain.TerrainRenderApi;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainRange;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainView;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;

final class DrawCount implements TerrainPipeline {
    private long submittedCommands;

    static TerrainScope install() {
        return TerrainRenderApi.register((world, access) -> new DrawCount());
    }

    @Override
    public void submitted(TerrainView view, RenderSection section, TerrainRenderPass pass,
                          TerrainRange range, int firstCommand, int commandCount) {
        if (view.primary()) submittedCommands += commandCount;
    }

    long submittedCommands() {
        return submittedCommands;
    }
}
```

扩展默认在渲染线程运行。`TerrainAccess` 的全部方法限该线程使用。下表列出跨线程调用。

| 调用 | 执行线程与限制 |
| --- | --- |
| `order(VISIBLE, false)` 与 `rank` | 渲染线程取得排序快照，可见性搜索线程读取。 |
| `order(CLAIM, blocking)`、`rank`、`claimed` | 实际领取任务的工作线程或主线程。并发竞争可能导致重复评分，先前开始的只读评分可能与其他线程上的领取和完成重叠。 |
| `TerrainWork.valid()` | 渲染线程和工作线程都可调用，必须只读且无阻塞。 |
| `enter(BUILD / SORT / FINISH)`、`deferBlocks` | 执行该任务的线程，主线程也能执行构建和排序。只有离线程建网才需要延迟方块掩码。 |
| `TerrainJob.delivered` | 任务完成或取消所在的线程。与输出绑定的返回值在实际删除输出的线程关闭。 |

`TerrainScope` 可以为 `null`。返回非空作用域时，Actinium 在对应操作正常返回或抛出异常后关闭它。线程局部状态应保存进入前的值，按相反顺序恢复。禁止从排序、校验、发布和绘制回调重入调度、切换视图或修改渲染资源。

## 列和区段的生命周期

世界列登记与渲染器注册各自独立。需要提供列输入时，在客户端世界线程调用 `ChunkTrackerHolder.get(world).track(source, radius)`。同一世界只能有一个 `TerrainColumns.Source`。开始登记会撤销先前就绪的列，登记期间只接受带代次的更新。多个渲染器各自消费同一个世界的事件。

`replace(x, z, expected, generation, flags)` 按对象引用核对旧代次。首次登记传入 `expected = null`，每次重新加载都使用新的代次对象。`flags` 表示完整状态，使用 `FLAG_HAS_BLOCK_DATA` 和 `FLAG_HAS_LIGHT_DATA`，两者齐全时可传 `FLAG_ALL`。传入 `generation = null, flags = 0` 撤销登记。旧代次延迟到达时返回 `false`。同坐标连续更换代次时，各订阅者先收到旧代卸载，再收到新代加载。

中心列必须具备两类输入。半径范围内的邻列缺少输入时，`source.supplies` 可以确认该中心是否有可用的替代输入。此查询必须只读。邻列可用性改变时调用 `inputChanged(x, z)`。`source.reconcile()` 应补登记缺失列、替换变化的代次并撤销已卸载的列。关闭登记会依次撤销就绪列，此后原生事件与世界核对流程恢复。

`source.retainReadyCenter()` 在登记时读取，默认返回 `false`。返回 `true` 时，已经就绪且代次未变的中心列只要保有 `FLAG_ALL`，邻列撤销登记、丢失输入或 `supplies` 返回值变化均不会引发该中心的卸载和重新加载事件。初次就绪、中心重获自身输入以及新代次的就绪仍要求全部邻列输入可用。中心失去任一自身输入、代次替换和关闭登记时仍按顺序发布卸载事件。扩展可以在邻列变化后保留现有网格，新的建网任务仍需校验实际输入。

`sectionAdded(section, empty)` 在区段和区域槽位建立后调用。`empty` 表示初始化时已发布空区段。`deferEmpty` 返回 `true` 时，初始空段也必须经过普通请求与快照流程。`dirty` 区分世界更新与仅刷新显示的请求。`sectionRemoved` 发生在旧槽位和取消令牌释放之前，客户端可以在这里撤销等待、断开关联。`RenderSection.setTerrainData` 保存的对象仅属于当前区段，移除回调结束后清空。坐标相同的新区段有独立身份。

`needsRebuild(section, important)` 在渲染线程收到单段世界更新通知且该区段存在时调用，默认返回 `true`。返回 `false` 会跳过本次缓存失效、`dirty` 回调、构建取消与排队。`important` 是原通知携带的标志。扩展只有在确认通知重复时才应返回 `false`，无法确认来源或输入状态时必须接受通知。未登记策略或区段缺席时，原有缓存失效继续执行。`TerrainAccess.rebuild`、延迟构建重试、全量重建及仅刷新显示的请求直接进入各自的重建流程。

`TerrainAccess.section` 使用带符号的区段坐标。`minSection()` 至 `maxSectionExclusive()` 是当前高度窗口的左闭右开区间。`invalidate` 只使指定输入的缓存失效，`rebuild` 还请求重新建网。`offer` 将已有建网需求放入调度候选，保持原有可见性。对已替换的区段引用执行这些区段操作没有效果。

## 选择与等待

`order(stage, blocking)` 返回本次选择使用的排序快照。返回 `null` 时保留原顺序。`rank(section, type, work, priority, sequence)` 的较小值优先。接纳请求前的候选还没有 `work`。`blocking` 表示本次选择服务于需要等待完成的提交或捕获，普通工作线程从共享队列领取时为 `false`。

| 阶段 | 可排序范围 |
| --- | --- |
| `VISIBLE` | 可见性搜索按类型收集的候选，在截取初次建网的前 N 项前评分。返回值必须能放入有符号 `int`，同分按 lattice 索引排序。 |
| `SUBMIT` | 已入选的区段和显式提供的需求。普通重建与初次建网共享预算，重要任务和排序保留原来的调度组。 |
| `CLAIM` | 工作线程按原生优先级和入队序号确定队首，主线程等待时按本次收集器的登记顺序确定队首。双方仅对队首同组的连续任务排序。重要建网、重要排序、延迟编码、普通建网和普通排序各自成组，保留其他作业和不同负优先级的位置。 |
| `DEFERRED` | 已交给主线程的捕获任务。普通队列裁减也使用该阶段的顺序。阻塞队列中连续的重要重建和普通立即更新分别排序。 |
| `UPLOAD` | 已完成且身份有效的输出，在传输到 GPU 前排序。 |

`observesRequests()` 默认关闭。启用时，`requestQueued(section,type)` 在渲染线程接收已经进入可提交队列的真实选中需求，包括搜索完成后发布的前 N 个候选、显式提供和普通重建队列；它不读取或改变排序。搜索刷新可再次报告同一需求，观察者按区段身份与需求版本去重。

`TerrainWork.queued(phase)` 在执行器或延迟捕获队列即将发布已接受的任务时调用，`claimed(phase)` 在实际取出且通过有效性检查时调用，包括主线程对已提交任务的定向领取。二者分别在提交或领取线程执行，不属于 `rank`，默认无操作。回调不得抛异常或修改调度。一个 admission 可依次经过 BUILD、CAPTURE、FINISH，每阶段具有自己的队列时间，SORT 也独立记录。

`rank` 必须无副作用。`claimed` 只在实际取出且仍有效的任务上调用。任务失效时，Actinium 归还未启动的快照，完成原收集器的计数。扩展不得自行执行、取消、释放队列成员或补发完成计数。

`CLAIM` 和 `DEFERRED` 只需要领取通知时，返回 `reorders()` 为 `false` 的 `TerrainOrder`。此时工作线程按优先级和入队序号取队首，等待中的收集器按登记顺序取任务，延迟捕获保留各自的原生顺序。三条路径都跳过 `rank`，选中有效任务后仍调用当前快照的 `claimed`。

`CLAIM` 和普通 `DEFERRED` 可以通过 `rankKey()` 返回不可变排序依据的引用。同一引用必须让同一阶段内的同一排队任务得到相同分值。视点、路线或评分规则发生影响分值的变化时，应换用新引用。工作线程、阻塞收集器和普通延迟捕获分别缓存，缓存只复用评分。默认返回 `null`，每次选择都重新评估当前可排序的候选。普通捕获在裁减和领取间可复用同一评分，使用当前次序快照发出领取通知。

`captureDeadlineNanos()` 可为普通延迟方块捕获提供本帧截止时间，使用 `System.nanoTime()` 的绝对时间域。Actinium 在渲染器本轮首次 terrain setup 冻结普通捕获队列时读取一次截止时间，后续同帧视图继续使用该批次的状态。返回 `0` 时按原有区段数量推进。非零截止时间启用按时间调度，在完整区段之间比较剩余时间与下一段的预测消耗。预测值根据实际捕获用时、待绘方块数和候选图层数更新。默认即使截止时间已经过去，每帧仍会推进至少一个有效普通任务，首次捕获在优先级和最早到达的待处理区段之间交替选择。

多个渲染器可以通过 `allowCaptureProgress(overdue)` 和 `captureProgress(overdue)` 共用首次捕获的进度分配。第一项候选仍在冻结队列内时调用前者，返回 `false` 保留原候选到下一帧。`overdue` 表示截止时间已到，或预测消耗超过剩余时间。已获准且仍有效的候选在实际捕获前调用后者一次，扩展可在这里记录本帧使用的分配。两个回调均在渲染线程执行，默认允许并忽略通知。重要和同步捕获不受这两个回调限制。

非零截止时间期间，本渲染器保留超出帧时间的有效捕获及其原快照。等待捕获的普通任务占用现有构建调度预算，进入编码阶段后由执行器计入其预算。返回 `0` 时普通批次恢复原数量上限，先处理已接收的有效尾部。尾部耗尽后，恢复原普通队列准入与裁减。池化资源的保留与释放继续独立执行。

立即视图在当前可见性搜索完成后确认已经提交的可见任务。原任务尚未交付时等待其原执行器结果，若已交给普通捕获队列则定向捕获，再等待同一 admission 的编码结果并上传。不可见的普通捕获仍按原调度处理，立即视图无需重建已经拥有有效输入的区段。

`beforeUpdate(shadow)` 适合处理输入变化和调用 `offer`。`admit` 在创建快照前执行。返回值决定这一次请求如何继续。

| 返回值 | 行为 |
| --- | --- |
| `null` | 正常处理，使用原生工作状态。 |
| `TerrainWork` 实例 | 将该状态绑定到本次请求，直到 `finished`。 |
| `TerrainWork.WAIT` | 保留请求并停止参与候选排序。输入就绪后在渲染线程调用 `access.wake(section)`，下次更新重新参与调度。等待登记期间同步到达的唤醒也会保留。 |
| `TerrainWork.DEFER` | 暂停到下一次主视图调度更新。同一次立即更新中的重复搜索会跳过该区段。 |
| `TerrainWork.SKIP` | 撤销当前请求。 |

三个决策常量都不会收到任务回调。`wake` 必须使用原区段引用，输入来源负责记录哪个条件解除后应当唤醒它。

## 建网、排序与释放

主线程进入延迟捕获时只调用一次 `enterCapture(blocks, layers, important)`。参数分别给出实际移交的方块数、候选渲染层数和本次移交的重要标志。默认实现调用 `enter(Phase.CAPTURE)`，返回的作用域覆盖整段捕获，正常返回或抛出异常都会关闭。

一次建网先进入 `SNAPSHOT`，随后执行 `BUILD`。主线程捕获使用 `CAPTURE`，编码使用 `FINISH`，两者继续使用同一份 `TerrainWork`。单独更新透明索引时只进入 `SORT`。在工作线程合并延迟掩码时，区段内的位号为 `(y << 8) | (z << 4) | x`，每个坐标取低四位。`deferBlocks` 应按位添加并返回是否需要捕获。Actinium 保留原生要求延迟的所有位置。

`job(work, phase)` 在执行器发布任务前调用。建网交给主线程捕获时，`BUILD` 与 `FINISH` 是两个独立的执行器任务。每个非空 `TerrainJob` 会收到一次 `delivered(output)`。取消、失败或交给捕获时，`output` 为 `null`，返回的作用域随即关闭。有输出时，作用域在 `ChunkTaskOutput.delete()` 释放原生内存后关闭。直接产生的空区段没有执行器任务，仍参与上传与发布。

每次接纳的请求最终在渲染线程调用一次 `finished(outcome, failure)`。`PUBLISHED` 表示整组发布成功，`CANCELLED` 表示仍属当前代次的工作被取消，`STALE` 表示身份过期或结果被拒绝，`SHUTDOWN` 表示渲染器结束，`FAILED` 附带异常。`recover` 返回 `true` 时，扩展负责安排已记录的非致命故障的恢复。渲染器关闭前会等待工作线程、释放捕获和剩余输出，再调用 `TerrainPipeline.close()`。

## 上传事务

区段实例、区域槽位和提交序号共同标识一次请求。同一帧的多次提交有独立序号。排序另行绑定原始几何代次。几何替换会同时废弃旧索引和旧排序请求。

1. `prepareUpload` 核对单个输出，可以在这里解析主线程专属的元数据。返回 `false` 的输出被移出本次上传组。
2. Actinium 为保留的结果分配新范围并传输数据，检查各 pass 的几何、索引、偏移和所属区域。迁移缓冲区时同步更新原记录的物理地址。
3. `validateUpload` 在原记录仍然生效时进行最后一次只读检查。任一结果否决、过期或丢失所有权，整组放弃替换并以 `STALE` 终结。其他仍有效且未否决的区段会保留原更新需求，在后续更新中重新参与调度。已分配的 GPU 范围交给 fence 延迟回收。
4. 所有记录和区段元数据安装后，依次调用 `published`。调用方可用 `access.range(section, pass)` 查询新范围。发布回调抛错或区段被卸载时，先恢复仍属于原区段的旧记录和元数据，再向已进入 `published` 的工作逆序调用 `withdrawn`，包括抛错的工作。回调期间新增的重建请求会保留。嵌套相机产生的新输出在外层事务结束后的下一次上传中处理。
5. 提交成功后，原范围等待 GPU fence。`finished(PUBLISHED, null)` 与原生输出的实际删除各有独立时机。

`TerrainRange.geometryId` 标识渲染器内的几何代次。`indexId` 正值表示常驻索引代次，负值表示副视图临时索引，零表示共享索引。`baseVertex` 和 `vertexCount` 用顶点计数，`firstIndex` 与 `indexCount` 以 32 位索引元素计数。迁移会改变缓冲区名称和偏移，必须在使用时重新查询。扩展只能借用输出、区段和范围，禁止保存原生指针或释放 Actinium 的资源。

## 视图与实际绘制

一次相机设置对应一个 `TerrainView`。`primary` 标识外层玩家视角，`shadow` 标识阴影列表，`portal` 标识宿主提供的门户视角。`viewReady` 表示本次设置已完成。`visible` 也可能在设置期间读取上一轮搜索结果时调用，必须直接使用传入的视图。

每个搜索结果保留 pass 集合、区段引用和几何代次。扩展必须按对象引用区分 pass。阴影绘制遇到多个层共享同一个 pass 时沿用首次出现的层，配置相同的独立 pass 各自保留绘制范围。

`visible` 在搜索结果的基础上过滤区段。扩展改变可见性或绘制资格时必须更新 `viewEpoch()`。同一渲染器、视图、搜索结果和 epoch 共享派生列表。列表失效后，先前准备的计算剔除范围不能用于新一次提交。

同一搜索结果和 epoch 下，`canReuseVisibility(previous, current)` 返回 `true` 时，新视图复用上一次的区段选择。仅当两次调用 `visible` 对全部区段的结果相同才可开启。默认每个视图重新筛选。新的视图仍独立准备命令、排序、检查实际绘制范围和发送提交回调。

重新筛选得到相同的区段、标志及几何代次时，Actinium 可复用同一搜索内的区域列表。即使个别区段变化，只要入选区域的实例、顺序与各区域的 pass 版本仍然一致，就可以复用只读 pass 集合。所有可见性回调结束后才核对这些版本。每次视图发布仍有独立的绘制身份，列表复用不延长已准备 GPU 范围的有效期。

`enterView(view, pass, camera)` 包绕计算剔除准备或单个 pass 的绘制。准备全部 pass 时 `pass` 为 `null`。副视图的 `sortForView` 返回 `true` 时，只为最终列表中可重新排序的几何生成临时索引。准备和绘制按同一列表与相机复用这些范围。离开作用域时恢复主视图索引，发生异常时同样恢复。

嵌套世界渲染退出时恢复外层相机、`ActiveRenderInfo` 的位置、旋转及缓冲区、`RenderingState` 的矩阵和相机参数、Iris 的投影和帧内插值，以及区段高度窗口、可见性和列表。若区段已经被替换，旧列表无法向该槽位提交绘制。启用[时序超分](world-rendering-extension.md)时，`WorldFrameHistory` 在递归视图外保存主视图的投影抖动，`TranslucencyLayers` 在递归视图退出时恢复绘制目标和视口。扩展仍须恢复自行修改的图形状态。

Actinium 在绘制前检查命令范围、当前区域、几何页、索引绑定和计算剔除槽位。`allowDraw` 可否决任何一个成员，整个共享批次随之跳过。若主视图的非排序 pass 已在 `visible` 中检查全部绘制条件，扩展可让 `acceptsVisibleGeometry(view, pass)` 返回 `true`，跳过该批次的逐成员回调。扩展须在任何条件变化时更新 `viewEpoch()`。默认值为 `false`，阴影、门户、副视图和排序 pass 始终逐成员检查。

通过检查后，`beginDraw(view, pass, batch)` 返回的作用域包绕实际后端调用。Actinium 在提交前复核视图和物理分配。绘制抛错也会关闭作用域。后端正常返回且作用域结束后，Actinium 调用一次 `submitted(view, pass, batch)`。其默认实现按顺序调用逐成员重载。覆盖批次重载时，只有显式调用 `TerrainPipeline.super.submitted(view, pass, batch)` 才会继续收到逐成员通知。

`TerrainBatch` 在 `beginDraw` 到作用域关闭之间以及批次版 `submitted` 回调期间有效。使用 `memberCount()` 和 `member(i)` 按提交顺序读取。`Member.firstCommand()` 相对本批起点，`commandCount()` 是该成员占用的命令数。计算剔除路径的全局起点为 `batch.commandBase() + member.firstCommand()`，`computeSlot()` 是计算元数据槽位。CPU 生成的命令使用零起点和 `-1` 槽位。计算剔除保留的命令可能最终绘制零个元素。扩展需要像素覆盖率等信息时自行采集，观察期间必须保持绑定和绘制状态不变。

### 按成员观察提交

需要单独观察区段或读取实际命令时，从 `beginDraw` 返回 `TerrainDrawObserver`。返回 `null` 或普通 `TerrainScope` 时，Actinium 沿用原批次。扩展只管理自己的观察资源，禁止自行提交或重放命令。

1. Actinium 按批次顺序调用 `observe(index, member)`。返回 `true` 时，先提交该成员之前尚未提交的连续命令，再调用 `beginMember(index, member)`。成员索引从零开始，单个成员可以包含多条命令。
2. Actinium 用当前后端提交这个成员，随后关闭 `beginMember` 返回的作用域。绘制抛错时同样关闭。相邻的未选成员共用一个提交区间。若只需读取命令，所有成员均返回 `false`，整批只提交一次。逐条绘制模式和动画区段在区间内沿用原来的逐条绘制和模型偏移。
3. 全部区间提交成功且成员作用域均正常关闭后，Actinium 调用 `complete(commands)`，再关闭批次作用域。若未收到 `complete`，扩展必须丢弃本批的部分观察结果，释放已申请的资源。SDL GPU、OpenGL ES 及其他缺少原生观察能力的后端调用一次 `unsupported()` 并按原路径绘制，跳过成员回调和 `complete`。
4. 整批命令已提交时，Actinium 在批次作用域关闭后调用一次 `submitted`。若最后一个成员提交后关闭作用域或执行 `complete` 时抛错，仍报告该批提交，原异常继续向上传递。中途失败且还有未提交命令时跳过 `submitted`，已提交的区间不会重放。

`TerrainDrawCommands` 只在渲染线程执行 `complete` 期间有效。按 `kind()` 选择读取方式。

| 路径 | 读取方式 |
| --- | --- |
| `DIRECT`、`INDIVIDUAL`、`ANIMATED` | `directCommand(i)` 从实际提交数组读取第 `i` 条命令，返回独立的 `Command` 值。 |
| `INDIRECT`、`COMPUTE` | `copyIndirectTo(destinationBuffer, destinationOffset)` 将本批完整区间复制到扩展持有的 OpenGL 缓冲区。目标偏移按字节计算，至少预留 `commandCount() * TerrainDrawCommands.STRIDE` 字节。 |

复制时已计入 `commandBase()`。Actinium 在计算剔除后执行缓冲区更新屏障，并在复制结束时恢复读写缓冲区绑定。扩展必须等复制完成后再读取目标内容，可在复制后插入 fence 并延后读取。每条命令按本机字节序依次存放五个 32 位字段 `count`、`instanceCount`、`firstIndex`、`baseVertex`、`baseInstance`，仅 `baseVertex` 有符号。`firstIndex` 按索引元素计数。成员在副本中的起始字节为 `destinationOffset + member.firstCommand() * TerrainDrawCommands.STRIDE`。只有 `count` 和 `instanceCount` 同时非零的命令才包含绘制工作。像素覆盖情况需要另行测量。
