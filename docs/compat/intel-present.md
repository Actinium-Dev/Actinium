# Intel 核显上的呈现阻塞（`glfwSwapBuffers` 占满帧时间）

## 症状

采样火焰图里 `Minecraft.runGameLoop` → `Minecraft.updateDisplay` → `Display.update` → `glfwSwapBuffers` 占 50% 以上的采样时间，`JNI` 帧沉在 `Display.swapBuffers` 内部。表现是帧时间被呈现调用吃掉，用户看到的是卡顿与输入延迟，帧率数字可能仍然接近刷新率。

## 机理

这个调用栈本身是 vsync 开启时的正常路径。驱动在 `SwapBuffers` 里阻塞到下一个 vblank，CPU 在阻塞期间无法提交下一帧。Intel 驱动在窗口模式下还会经过 DWM 合成，阻塞时长同时受合成队列与 GPU 完成时间影响，因此同一配置下每次 swap 的阻塞时间并不固定。

Intel 驱动还有第二个等待点：帧首对默认帧缓冲的第一次 `glClear` 会等待上一帧的呈现完成。只统计 swap 会低估驱动的节流程度，所以 Actinium 把这次 clear 单独计时并计入同一份呈现样本。

这套机制不能让 vsync 下的帧率超过刷新率。它做的是把驱动内部的隐式等待变成可测量、可预测的等待，并在驱动没有真正节流时由软件接管节奏。

## Actinium 的判定与处理

每个 `Display.update` 被包装为一次呈现样本（gate），记录阻塞时长与返回时刻。帧首第一次 `glClear` 同样计入样本，两者取较长者。帧节奏器 `FramePacer` 在每帧末尾读取样本并进入三种状态之一：

- **hardware paced**：连续样本超过 `cadence/32` 且相邻样本间隔稳定在刷新周期上。判定驱动在节流，软件不再叠加任何睡眠，只做输入事件处理。
- **probing**：vsync 开启但尚未确认驱动节流。每帧把提交时刻提前 `1/8` 个周期，最多提前两个周期，用来寻找 vblank 边界。找到后转入 hardware paced。
- **paced by wall clock**：探测耗尽说明驱动没有阻塞，此时由 `PacerSleeper` 的自适应 park 加 spin 补齐节奏，精度在几十微秒量级。

`FramePacer` 在首帧以 `INFO` 级别记录配置。后续只有同步模式、刷新率、传入的帧率上限或实际采用的上限发生变化时才写入新记录。配置保持不变时，探测、锁定和失锁都不会重复输出日志。

在 144 Hz 显示器上将上限设为 50 FPS 时，`vsync` 模式把每帧的时长对齐到三个刷新周期，实际采用 48 FPS 的上限。`mailbox` 模式保留 50 FPS 的上限。两种配置分别显示为

```
Frame pacing: vsync 144Hz, cap 50 -> 48
Frame pacing: mailbox 144Hz, cap 50
```

窗口系统未报告刷新率时，`vsync` 和 `mailbox` 的日志显示 `refresh rate unknown`。如果此时使用 `vsync` 且没有帧率上限，`FramePacer` 还会发出一次 `WARN` 提示，建议设置 Max Framerate。

原版帧率限制器 `Display.sync` 被置空。lwjglx 的实现是一毫秒 sleep 加 yield 循环，与驱动的 vblank 等待叠加后只会放大抖动。

## 用户侧排查

1. 在 `logs/latest.log` 中查找最近一条 `Frame pacing:` 记录，核对同步模式和帧率上限。`cap` 已计入 `FpsReducer` 的限制，箭头右侧是对齐刷新周期后的上限。
2. 出现 `refresh rate unknown` 时，设置 Max Framerate，给软件计时器指定帧率上限。
3. 开启垂直同步后仍有卡顿时，检查 Intel 显卡控制中心是否覆盖了应用的垂直同步设置。在同一场景分别开启和关闭垂直同步，对比帧时间与 `glfwSwapBuffers` 的采样占比。

## 验证

- `PacerCoreTest`、`PacerSleeperTest` 覆盖锁定、探测、探测耗尽后的时钟节流、睡眠精度与统计窗口。
- `FramePacerLogTest` 验证驱动状态切换时日志去重、修改帧率上限后重新记录，以及 `vsync` 和 `mailbox` 两种模式下的限帧日志。
- `BackendPolicyTest` 覆盖 vsync 模式解析。
- Intel 核显的实机验证待补。在 60 Hz 显示器上分别开启和关闭垂直同步，记录 `Frame pacing:` 日志与 `swapBuffers` 采样占比。保持配置不变时检查日志是否重复，再修改帧率上限，确认新配置只记录一次。
