# Avaritia 星空与无尽护甲光环

2026-12-03，用户在 crl_t 生产实例确认，开启 OpenGL 光影后，寰宇支配之剑的星空、无尽套装飞行时的背部光环以及带星空的物品栏图标均恢复正常。

验证使用 Minecraft 1.12.2、Avaritia `3.3.0.48-hotfix7` 和 `Derivative Main d24.4.14`。Actinium 测试包基于 `d08eb3e3c` 加本修复，文件为 `Actinium-beta-0.1.1-d08eb3e3c-avaritia-test.jar`，SHA-256 为 `C2E85C4BDF9ECE1225F072A4DDA4EE7E0283933F98673B7AEF67E5B85752FD77`。

`CosmicItemRender.renderSimple` 先绘制物品基础模型，再使用 `ShaderHelper.cosmicShader` 绘制重合遮罩。`ModelArmorInfinity.Overlay.render` 使用同一程序绘制护甲光环。光影管线在实体阶段的状态切换会重新绑定实体程序，使模组设置的星空程序在遮罩实际提交前被替换。诊断日志中的程序顺序为实体阶段 `76 → 3 → 76 → 0`，手持阶段 `86 → 3 → 0 → 86`。

该光影包的实体与手持程序声明 `DRAWBUFFERS:673`，Avaritia 星空程序只输出一种颜色。继续使用原 pass 的全部颜色目标，会影响光影包的材质附件。手持遮罩使用 `GL_EQUAL` 比较基础模型深度，光影包对子像素位置的调整也会使遮罩片元无法通过深度测试。

兼容 Mixin 在遮罩几何实际绘制时调用 `CosmicOverlay`，由 `DeferredWorldRenderingPipeline.drawColorOverlay` 绑定模组程序。覆盖绘制沿用所属 pass 的第一个颜色目标、深度缓冲与视口，开启透明混合并关闭深度写入。手持重合遮罩使用 `GL_LEQUAL` 和小幅 polygon offset，绘制结束恢复 framebuffer、program、混合、深度和多边形状态。阴影阶段跳过星空覆盖几何。

三个 Mixin 通过 `avaritia` 模组存在性检查在 late 阶段加载。普通物品栏渲染沿用 Avaritia 原入口。

`gradlew.bat check build --no-daemon --no-parallel --max-workers=1` 已通过，并核对分发包中的 Mixin 目标签名。用户实测覆盖剑身星空、无尽套装飞行光环和星空物品栏图标。

## SDL GPU 下星空物品格出现黑底

SDL GPU 后端分别给 shader 和 program 编号，导致顶点着色器和星空程序同时取得编号 `1`。Avaritia 通过 ARB 接口查询程序链接状态时，GLSM 将该编号识别为 shader 并返回失败。模组随后按普通纹理绘制遮罩，原本由星空程序按红色通道控制透明度的黑色像素覆盖了物品格。

`ShaderManager` 改为给两类对象统一编号。使用 Avaritia `3.3.0.48-hotfix7` 的 `cosmic.vert` 和 `cosmic.frag` 在 Vulkan 上回放，ARB 链接与验证查询均从 `0` 变为 `1`。2026-12-04，用户在 crl_t 实例使用 `b45e4107a-sdl-cosmic-cloud-test` 测试包确认，物品栏中的星空图标恢复正常，黑底消失。
