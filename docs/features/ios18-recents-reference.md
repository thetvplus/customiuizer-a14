# iOS 18 任务堆叠参考与 A14 接入边界

固定研究样本为 iPhone 16 Pro / iOS 18.6.2 / 22G100，与既有岛体研究同构建；研究对象是最近任务的 Deck 卡片堆叠。来源为六文件核心包的汇编、索引和仅作辅助的 C 重建；原件私有留存，不进入源码或 APK。

## 当前判断

实现为米客的 **Launcher 进程 Hook**，复用原生任务卡片、快照、回收与窗口控制，不修改或重签桌面 APK。

已实现默认关闭的 `system_recents_ios18_deck`，支持完整原生合同下的横向最近任务与横竖屏几何；按 Legacy / WindowElement 能力选择窗口路径，不再限定桌面版本号。分屏、组合任务、辅助触摸、减弱动态及未满足运行合同的场景保留原生。原 `system_recents_card_style` 只用于隐藏应用名，不能借用为堆叠模式。

沿手势指示条左右快速切换应用由原生 app-to-app 链路控制，不属于 DECK 转场。原生 DOWN 分类及全屏 / 半屏快速切换共用一个接管边界，重建任务栈仍使用同一边界；接入快速切换时归还旧矩阵、窗口票据和几何端点，明确进入最近任务后再恢复 DECK。共享的窗口起点查询不创建用户意图，已有点击转场继续保留原生坐标换算。手势指示条本身只改变显示，不接管任务缩放或输入。

## 已恢复的原生结构

| 责任 | 原生实现 |
| --- | --- |
| 稳态布局、深度、缩放、吸附与可见性 | `SBDeckSwitcherModifier` |
| 滚动、容器、内容及 modifier 协调 | `SBFluidSwitcherViewController` / `SBDeckSwitcherViewController` |
| 连续 Home 手势及 stackedProgress | `SBHomeGestureSwitcherModifier` |
| 松手进入 Deck、Deck 进入应用 | `SBHomeGestureToSwitcherSwitcherModifier` / `SBDeckToFullScreenSwitcherModifier` |
| 上滑关闭、删除后模拟及相邻项插值 | `SBFluidSwitcherItemContainer` / `SBSwipeToKillSwitcherModifier` |
| 减弱动态的独立分页路径 | `SBReduceMotionDeckSwitcherModifier` |

选定主链的函数汇编与关键伪代码已保存。布局使用指数深度，而非固定间距：既有映射采用 pageScale=.75，四项已核验常量包括 depthPadding=.13、指数系数 9、平移常量 −18 和深度缩放系数 .12；每卡深度由任务索引、数量与滚动进度共同计算，变换 scale 为 `1+.12×depth`。渲染 scale 乘 pageScale，而另一容器几何消费者使用 `pageScale+.12×depth`，两者不能混用。

当前进度/内容偏移、RTL、首卡露出边距、居中补偿及可见范围均有独立计算。松手落点按候选目标距离和方向筛选，不能直接替换成固定 gap 的四舍五入。原生减速率 .993 不能直接当 Android friction。

`SBFFluidBehaviorSettings` 基础 response=.531 / damping=.845，criticallyDamped 为 .336 / 1；稳态 layout、进入应用、手势跟踪和关闭透明度使用不同配置。gestureInitiatedAppToSwitcher 继承 .531 并覆盖 damping=.94；stackedTracking 使用独立 trackingResponse=.14 / trackingDamping=1.2。Home 手势设备还有 layout tracking 覆盖。response 不是动画总时长，Android 求解器换算仍是工程映射。

关闭手势同时检查当前轴向偏移与预测终点；其中 62 点是当前偏移门槛，不是速度阈值或完整关闭距离。相邻项通过临时删除后的布局状态参与回填。Ghidra 对 CGPoint/CGRect 返回寄存器及认证跳转有失真，关键结论以 ARM64 和实际常量交叉复核。

## A14 已核对的入口与限制

MiuiHome 样本版本为 `RELEASE-4.39.30.8604-08262248`。现有 Catalog 中 fuxi CN、fuxi TW、duchamp CN 为同内容 APK，可复用静态研究；另已核对 POCO 的 `RELEASE-4.39.14.8255-09101541` APK，具有不同的点击 / 窗口分支，不能套用同名入口。这不代表任何新效果已通过实机。

| 入口 | 必须处理的实际合同 |
| --- | --- |
| `TaskStackViewLayoutStyleHorizontal` | current 负责卡片变换与滚动，stable 保留给桌面测量和布局 |
| `TaskStackViewsAlgorithmHorizontal.getTaskViewTransform` | 原固定间距与半屏预载需要换成一致的 Deck 几何和可见性 |
| `TaskStackView.computeVisibleTaskTransforms` / `bindVisibleTaskViews` | 可见标记决定还池，保留当前/目标双位置及删除邻卡 |
| `TaskViewTransform.applyToTaskView` | 当前更新链主要应用 LTRB，未直接消费 scale/alpha，且调用方关闭 z 更新 |
| `TaskStackView.isTouchPointInView` | 原命中只看 LTRB+translation，没有 scale/pivot；必须与最终可见区域一致 |
| `TaskStackViewTouchHandler.findViewAtPoint` | 任务遍历次序需与视觉遮挡一致，防止点中后方卡片 |
| `TaskStackViewHorizontalScroller` | 原固定 gap 吸附需要重新映射到 Deck 候选落点 |
| `VerticalSwipe` / 删除插值 | 保留锁定、任务身份和业务删除；只调整视觉与回填几何 |
| 原生窗口衔接 | 新版含 `TaskViewsElement`；上述 POCO 样本不含此类，使用 `getRecentsWindowAnimatorNew` → `getTaskViewStartRectF` → `RectFSpringAnim` → `ClipAnimationHelper`，必须同步原生 Surface 起止矩形 |
| `TaskView.resetViewProperties` / detach | 恢复自持属性和命中状态，避免还池后污染 |

只在 TaskView 上后置缩放会漏卡、点错对象或与真实应用 Surface 脱节。Deck 使用独立开关，默认关闭，支持手机横向最近任务的横竖屏。桌面为普通任务和单任务小窗分配相同的卡片槽位。Deck 按本次布局传入的任务栈排列卡片，小窗的启动方式仍由桌面决定。分屏、组合任务、画中画及未知窗口模式沿用原生布局。任务索引只在桌面更新布局时重建。

同一原生方法的前后置处理使用一次拦截；成功后更新与异常时清理分别准入，本地跳过不进入后置处理。窗口对齐直接使用卡片已绑定的标题 View，标题 getter 仅在卡片绑定时调用；回收和重新绑定仍由卡片 owner 处理。窗口票据、旋转代次和嵌套调用范围用于拒绝迟到或串属结果，不能用“少状态”替代这些边界。

## 卡片变换与所有权

独立 animationMatrix 持有 Deck 展示变换，不改用于原生删除资格的根 scale / .8 门槛。绘制、逆变换命中、可见池、遮挡顺序、邻卡回填和 Surface 端点必须共用同一几何；Android 普通命中与 getMatrix 不会自动包含该矩阵。滚动及吸附仍由原生物理驱动，不把 Apple .993 直接当 Android friction。

卡片层级以真实任务列表为准，包含尚未提交删除的目标，避免临时 ignore 后与邻卡重复排名；stable / 旧插值帧不重新决定前后顺序。接管布局不再创建原生 Z 动画；活跃堆叠在现有 pre-draw 内校正导航抬高、延迟清零、每次拖动的 +10 与关闭动画的负 Z，复用有界卡片列表且不请求循环帧、不做逐帧反射。原生缩放继续用于删除判定；拖动展示由下文的独立矩阵补偿，删除 / 取消业务仍归宿主；还池、离开堆叠、旋转和 detach 释放观察器与自持属性，较新的外部写入保留。

## 卡片阴影与提交删除

重新从 22G100 的 SpringBoard Mach-O 解码，UUID `E6FDFFB9-B614-38E1-A511-2714161B5CB9` 与核心库一致。以下是 iPhone 默认值和实际写入分支，原机运行时的原型设置覆写及 Core Animation 的像素衰减曲线待实测。

- **参数。** `SBAppSwitcherSettings.setDefaultValues`（`0x1d8c31f28–0x1d8c32034`）给 iPhone 卡片写入半径 30 pt、透明度 0.18、偏移 (0, 0)。独立的卡片触摸高亮参数为 50 pt、0.22、(0, 25 pt)（`0x1d8c32094–0x1d8c320c8`）。`SBAppSwitcherPageShadowView` 由 `SBAppSwitcherDomain.rootSettings` 取得这些设置，style 1 分支读取两组值（`0x1d86bb958–0x1d86bb9f0`）。`_updateShadowParameters` 按高亮类型取值后直接提交 CALayer 半径和透明度（`0x1d86bbc1c–0x1d86bbcbc`）。DECK modifier 返回的 opacity 1 由页面作为阴影视图的 alpha 消费。modifier 的 offset 0 乘在横向偏移上，纵向直接取设置值。动画属性表的实际字符串包含 `shadowOpacity`、`shadowOffset`、`shadowRadius`。 [CALayer.shadowRadius](https://developer.apple.com/documentation/quartzcore/calayer/shadowradius)
- **合成。** `SBDeckSwitcherModifier.shadowStyleForLayoutRole:inAppLayout:` 返回 style 1（`0x1d8d0fcb8`），`shouldAccessoryDrawShadowForAppLayout:` 返回 false（`0x1d8d0fd3c`）。控制器将投影交给单卡，组合附件的路径更新分支另有门控（`0x1d86152e0`、`0x1d8615508`、`0x1d8615b44`）。`_updateShadowViews` 只创建 diffuse layer，沿用连续圆角和 bounds 或显式路径。`_orderSubviews` 先提起阴影视图，再提起同卡内容，内容因此盖住内部投影（`0x1d86125c4–0x1d86125e4`）。卡片可见性检查（`0x1d8d0f4c8`）还会用 `switcherCardShadowRadius / deckSwitcherPageScale × scaleForIndex` 扩展变换后的卡框。
- **跟手与暗色。** `SBHomeGestureSwitcherModifier._updateForGestureDidChangeWithEvent:` 在手指移动期间更新 `_inMultitasking`（`0x1d8821ab8`、`0x1d88266f4`）；该标志成立时，阴影 alpha getter 已返回 1（`0x1d8823ee8`）。这一分支支持阴影在松手前进入目标状态，具体呈现曲线仍待原机核对。暗色 Corona 只在 style 2 下进入，style 1 明确清空 layer filters（`0x1d86bbd84–0x1d86bbe28`）。核对的 style 1 创建和参数路径没有写入 `shadowColor`，CALayer 默认黑色再按独立 opacity 合成。DECK 的第 0 项 dimming 与 wallpaper overlay 为 0，其余项另行消费随深度变化的外观系数。黑色应用的最终边缘对比仍取决于相邻卡片与背景。 [CALayer.shadowColor](https://developer.apple.com/documentation/quartzcore/calayer/shadowcolor)

A14 由原 TaskView RenderNode 按缩略图轮廓投影。两类 Launcher 的缩略图均填满 TaskView，并在绘制时按布局 Header 高度平移 Canvas。投影继承同一 Header 与缩略图原生圆角，截图绘制和裁切由 Launcher 控制。Legacy 的 `NavStubView.updateTaskView` 与 WindowElement 的 `TaskViewsElement.updateTaskView` 都在原生姿态更新中写入 `mFullscreenProgress`。DECK 在同帧 PreDraw 将可见缩略图 alpha × (1−mFullscreenProgress) 提交给 Outline。跟手时已露出的后卡可投影，运行任务的截图受 `setRunningTaskHidden` 控制并在交接回来时使用同一公式。回滑与取消沿原生进度收回。独立的松手门限、220 ms 计时和补帧已移除。缩略图隐藏或窗口全屏时清空投影，回收时归还仍由 Deck 持有的 Outline。

fuxi 8604 的 TaskStackView 构造关闭了子项裁切。Android 14 HWUI 会把 Z 差小于 0.1 px 的连续投影安排在相邻内容之前。原倒数排名从第三、第四张起低于这个阈值，接收阴影的卡片可以盖住重叠侧的投影，暴露在背景上的底缘仍可见。已绑定卡片的相邻 Z 间距为 0.125 px。xaga 硬件重叠样本支持使用 7 dp 投影基准，并将投影轮廓左移 1 dp、上移 2 dp，以抵消 HWUI 光源在底缘的偏重。距左缘 2 px 的明暗差在浅色样本从 19 增至 24、暗色样本从 5 增至 7，底缘同距离分别维持 3 和 1。继续沿用单一原生投影和颜色。完整 Launcher 的观感仍待装包验证。 [Android 14 HWUI 排序与投影](https://android.googlesource.com/platform/frameworks/base/+/android-14.0.0_r1/libs/hwui/pipeline/skia/ReorderBarrierDrawables.cpp)

HWUI 由卡片 Z 和窗口光源产生 ambient / spot 投影，7 dp 是投影高度。Core Animation 的 30 pt 是轮廓模糊半径。当前 A14 继续使用已在 xaga 测过的投影几何。居中圆角弥散阴影的浅深接收面衰减和重叠帧 GPU 成本仍需独立对照。

22G100 的 `scaleForIndex:`（`0x1d8b8ee98`）不为被拖卡附加缩小，`opacityForLayoutRole:inAppLayout:atIndex:`（`0x1d8b8f4e8`）仅在配置允许且释放目标指向删除后清零，不支持 MOVE 全程淡出。`handleSwipeToKillEvent:` 区分 translation、progress、isDragging 和 decelerationTargetProgress；越过位移门槛不能替代释放后的业务提交。邻卡 frame / scale / shadow 由临时删除状态与 progress 插值，不能从一个常量恢复全部链路。

A14 在 `VerticalSwipe.calculate` 消费本次原生原始位移，在 `TaskStackViewTouchHandler$1.onMoveUpdate` 消费方向判定后的位移；这两个已核对版本的覆写不调用基类。独立展示矩阵抵消原生根缩放及其对位移的倍率，按实际手指位移呈现，拖动卡保持不透明；不改根 scale 或 .8 删除门槛。HOLD 不推进第二个时钟，反向沿当前输入接续；UP/CANCEL 沿原生 snap 的位置比例归还矩阵补偿。提交前替换原生视觉 animator，沿用其时长、插值器、进度 / 完成 listener；移出距离按包含展示矩阵的可见底缘计算。Z 与阴影继续同一 RenderNode，回收或其他 owner 接管 Matrix 时释放自持属性。

原生向上分支会传入负零目标，必须用 Float 数值比较准入。锁定、删除判定、方向仲裁、相邻回填、取消 spring、Surface 和 finish 仍归 HyperOS；邻卡在未松手阶段的完整 iOS 模拟删除布局、标题跟踪和释放速度到 UIKit 求解器的映射仍未迁移，不能称完整 SwipeToKill 等价。整批清理、接口不兼容的实现和不支持场景保留原生。

Outline 在首次绑定及既有 PreDraw 同步缩略图的 mCornerRadius:Int 和内容 alpha。Header 深度透明度与根 alpha 分别交接；迟到的原生写入继续由既有 PreDraw 校正。snapChild 在原生 spring 构造前归还自持 alpha，较新的宿主值和外来 Matrix 优先。不能把开关开启后回退的原生界面当作 Deck 通过。

`VerticalSwipe.calculate(F)V` 与 `$1.onMoveUpdate(View, float, float): void` 在同一次原生 `SwipeHelperForRecents.onTouchEvent` 内同步调用，中间先写 alpha / scale 再写 translation。原始位移现仅在该 helper 的触摸范围内消费；重复 calculate 取当前值，异常、未消费、其他 helper 与重入均清除，不把旧值借给下一次 MOVE。PreDraw 仅更新唯一活动卡片；原生临时 Z 仍由既有无分配列表校正。

## Deck 多 ROM 静态合同（2026-11-05）

通过[专用查询](../../tools/dexsql/launcher_recents_deck_contract.sql)实际复核定义、继承、完整描述符、直接调用与字段读写，并 decode 触摸、匿名覆写、Transform、Thumbnail、spring 及 Surface 相关类。输入定义位于 Launcher APK 的 `classes2.dex`；这证明静态归属，运行时继续使用现有 PackageReady ClassLoader，不由 DEX 路径推断动态加载器。

| 样本 | APK SHA-256 | 决策 |
| --- | --- | --- |
| fuxi CN / fuxi TW / duchamp CN，4.39.30.8604 | `a6546d51d9220039ed7ac143de249e9014202cfafeafd715237eb49f8f5a3f7b` | 同内容，使用 WINDOW_ELEMENT 完整 ABI；各 ROM 的实机范围分别待验 |
| 4.39.14.8255，既有 LEGACY 样本 | `3287c0f9b26a0faa75177949e85667b623e491329b35ea4e46cc3657ba8f54cf` | 使用 LEGACY 完整 ABI；没有 WindowElement，保留旧 Quickstep / Nav spring 交接 |
| munch ID 自带 POCO 4.39.14.7603 | `1b1eb43b4279ab6b6e7ec1712c74b7e7e45c5e00cee4df497aa6bf4b55ab81f6` | 补齐完整成员差异、触摸 / 卡池 / 窗口调用链核对与旧属性式弹簧适配；能力准入，实机矩阵待验 |
| dada HyperOS 3 | 未作为本轮 A14 输入 | REFERENCE_ONLY，不提供 A14 ABI 或资源合同 |

上述三个 A14 样本的 `mCornerRadius:I` / `setCornerRadius(I)V`、`setChildrenViewAlpha(F)V`、`calculate(F)V`、`onMoveUpdate(View;FF)V`、`prepareSnapBackAnimation(View;Object)V`、`snapChild(View;F)V` 和 `getViewTranslationAnimator(View;F)ObjectAnimator` 已核对。`$1` 直接继承 SwipeHelper，两个覆写均不调用 super；原生 snap 的完成 Runnable 再调用 `onChildSnappedBack(View;F)V`。冷安装精确校验本轮所用参数、返回值、继承与字段类型，完整表失败即保留原生，不添加模糊反射回退。原始来源、SQL 输出及 Smali 私有留存，不将原始样本或设备界面入库。

同构建 Deck 的 `topMostLayoutElements` 返回任务列表，`shouldBringCardToFrontDuringInsertionOrRemoval` 返回 false；SwipeToKill 未覆盖该排序，controller 按组应用顺序。因此不保留 A14 在拖动 / 删除间由正 Z 跨到负 Z 的层级切换。横向 fling 在当前手势方向的 q 格点中选择最靠近原生预测位置的卡位，避免对预测位置再次向手势方向进位。原生 PhysicalScroller 根据落点和手指速度求阻力并驱动后续运动。普通低速吸附、边界与退化任务数保留原生。

## 标题层次与窗口动效

使用条件：在已适配的 HyperOS 1 桌面中，将“设置 → 桌面 → 最近任务排列方式”设为“横向”，修改后重启桌面；这与桌面图标布局及系统导航方式分别独立。全面屏手势为建议条件，三键模式不据此直接禁用。纵向最近任务、不满足完整接口合同的桌面及未准入场景保持原生，不能把回退当作 Deck 成功。

回收以真实展示矩形相交和有界尾部判断，不用固定滚动截止提前回收仍可见的大卡片。

标准16 Pro 的 header 与卡片缩放分离：无Home键且参考高度小于926点的分支使用26点图标、Subhead、8点图标/快照与图标/文字间距，标题基线距快照16点。Subhead默认15点来自 [Apple Typography](https://developer.apple.com/design/human-interface-guidelines/typography.md)。Android按dp/sp映射，保留原生app图标、字体与fontScale；测实际drawable框，避免将原生padding算成图形大小。图标和文字分别提供默认自动及50%–125%原生尺寸选择。

原生每组顺序为header underlay、卡片内容、overlay，组之间再按前后序排列。整体header透明度H与title透明度T是独立的深度函数；邻卡可以只露图标而让文字先消失。Android保留逐卡原生层次与对象，完全淡出改INVISIBLE而非GONE，恢复时归还可见性和alpha，不给所有header加全局高Z。

窗口spring的冷初始化复用原生setAnimParam：打开应用和按钮进入为response .336 / damping 1，Nav手势松手进入为 .531 / .94；只改位置和尺寸四轴，原生转换系统时长并继续持有初速、Surface与finish。可单独关闭此项，圆角和alpha保持原生。关闭、取消、未开始和重复切换分别释放有限ticket及自有listener。水平滚动仍使用原生物理，完整iOS滚动求解器未迁移。

## 旧版弹簧与能力准入补齐（2026-11-06）

7603 的 `setAnimParam(FloatPropertyCompat;FF)V` 接受原生 `RECT_CENTERX / RECT_CENTERY / RECT_WIDTH / RECT_RATIO` 静态 final 属性；8255 使用 RectAnimType，8604 使用 SpringBundle。旧属性式与枚举式复用同一参数适配器，原生 setter 继续执行系统倍率和 stiffness 转换，四轴在 `initAllAnimations()` 消费，不接管初速度、半径、透明度或 Surface。

旧版没有 `getLastAminType()`，按钮进入改由真实 `setAnimParamByType(CLOSE_TO_RECENTS)` 在既有调用范围内确认 spring；已知 Nav 实例与打开返回值仍按原生对象归属标记。没有全局场景缓存或逐帧检测。恢复以阻尼 / 刚度对为单位，原生改动其中任一值后整对归还给原生；失败时逐项回滚。缺少可选动效 ABI 不阻断 Deck 本体。

7603 与 8255 的 MOVE、snap 准备、VerticalSwipe、Transform、卡池及 listener 主链逐段一致；窗口创建、reset、配置和原生 start / finish 差异另行核对。此证据支持同族能力适配，不代表未测版本已经通过设备行为或视觉验收。POCO 仅增加主进程的独立 Deck Feature，保留通用进程路由。

## 尚未达到的完整还原范围

静态主链资料与接入评估已经形成；同构建 iPhone 逐帧录制、UIKit 动画器和 UIScrollView 内部求解器、像素级材质、全部方向/辅助功能/场景分支，以及 Android 实现和帧时间仍待验。生成的公式样本不能称为原生运动采样，配置的高刷新请求也不能证明设备帧率。

后续设备验收分别核对慢拖、快甩、反向接续、取消、连续删除、标题层次和真实应用窗口转场；Host几何/参数回归不能代替这些运行结果。当前决定与未决项见[待实机验收](../maintenance/A14_REFINEMENT_ROADMAP.md#待实机验收)。

## 新版 HyperOS 1 桌面窗口接口

已准入 4.39.30 APK 的 `WindowElement` Smali：`mAnim` 唯一写入在构造方法，`animTo`、reset、运行中重定向及 start 均读取同一字段，因此当前前置 mark 不会绑定被原生替换的旧 Spring。窗口更新及 closing provider 改为完整参数和返回类型解析。此为 DEX_STATIC 身份与时序证据；对应版本真实播放器、duration ratio、速度继承及取消的运行时验收仍须分别记录，不用测试 Spring 代替。

4.39.30 的 `WindowElement.animTo(Object)V` 在 `animResetReady(RectFParams)V` 中先 reset，再调用 `RectFSpringAnim.setAnimParamByType(AnimType)V`，最后 `startInMainThread()`；运行中走 `runningAnimUpdate` / `updateAllAnimValues`。原生四轴是 `mCenterXBundle / mCenterYBundle / mWidthBundle / mRatioBundle`，由私有 `setAnimParam(String,FF)V` 消费 `centerX / centerY / Width / Ratio`，经原生 duration response 转换写入 SpringBundle。新 `DeckMotion / DeckModernSpringParameters` 只在准入的卡片 / ticket / 原生 AnimType 下使用这条消费者，普通打开 / 按钮进入映射 .336/1，`performAppToRecents(Z)V` 同步手势范围映射 .531/.94；不访问 Legacy 字段。原生初速、radius / alpha、Surface、目标框、取消和 finish 不变。

每次原生重新配置前归还自持参数，成功后再覆盖四轴；end / cancel / 超时 / 旋转释放时仅恢复仍等于本次写入的参数对，后续原生写入优先。失败逐轴回滚，可选动效冷解析失败仅保留原生时序；必需窗口合同失败则 Deck 整批不接管。该变化是 iOS 配置到 Android 原生求解器的映射，并非 UIKit 求解器或全链路等价。WindowElement 的当前显示旋转为 0、90、270° 时共用交接；不要求默认 homeRotation 元数据与其相等。180°、quick switch 或分屏仍保留原生运动，原生坐标转换与参数身份保留。

Legacy 与 WindowElement 使用两类窗口 profile；类存在只选择解析器，必需布局、触摸、卡池、窗口和生命周期成员仍在冷安装前完整解析。后者已移除旧 Quickstep closing 入口，改由 WindowElement 持有 RectFSpringAnim；不能只放开版本门禁或把旧字段当作参数别名。

新版从 WindowAnimParamsProvider 提前建立有限交接，复用当前几何提供起止矩形；WindowElement 接受原生参数副本时仅匹配 owned 卡片并调整对应端圆角，从实际 mAnim 链接原有 end/cancel。新 Nav 路线不再读取已不参与的旧 mAppToRecentsAnim2。Surface、参数、初速度和 finish 仍由原生窗口动画持有，参数由 DeckMotion 选择对应 profile 适配器。原生参数副本和窗口场景回归已通过；4.39.30 已定向验证后排打开、第二 / 第三卡删除与末端回填，未覆盖的手势与场景仍待验。

旧 Nav / Quickstep 收回时，原生 endRadius 已除以放大后的 endpoint 宽度，Surface 最终只显示未放大的本地半径；thumbnail 的原生圆角则随根 Deck A 放大。现将 frozen rect 与 A 一起保存，在同次原生 closing 的 reset 参数中补偿一次，与动效开关独立；限定 owner、ticket、目标 spring 和端点尺寸，零半径 / 其他流程保持。现代 WindowElement 使用屏幕半径，closing 取冻结 A 且最终 native scale=1，opening 取当前 A×P。继续使用原生 drawRoundRect、Surface 和中途 radius 更新，未新增自绘轮廓或逐帧半径覆盖。


## 目标端点、回填与打开遮挡

Nav 可在当前滚动位置尚未变化时，用目标 q 查询窗口矩形。预测位置、尺寸缩放与无标题内容框使用同一 q，冻结结果也区分 q。点击路径使用 `TaskStackView.getTaskViewWithoutHeaderRectF(Task)`。7603 / 8255 / 8604 的这个重载仅由 `TaskViewUtils.getTaskViewStartRectF` 调用。匹配当前点击任务和卡片所有权时，在原生结果中写入显示矩阵和根属性共同确定的实显内容框，先换算到 Recents 容器局部坐标，再由原调用执行方向转换。入场仍使用索引与目标 q 查询。旧端点保留真实入场侧，回填中新可见卡沿原生进度插值位置与展示缩放，取消沿同一进度反向接续。

新版普通打开的应用 leash 位于整个 Launcher 之上，TaskView 的 Z 不能让前卡遮住它。本地 iOS 18.6.2 的 `SBDeckToFullScreenSwitcherModifier.transitionWillBegin` 先提交选中卡的滚动对齐，再提交转场布局选项。A14 用现有 Deck 几何求各前卡重新定位后的端点，从实际姿态按原生窗口进度前往该端点，并以应用窗口的边缘限制遮挡量。在 Surface 提交前计算同帧姿态。仅全屏零原点、正向轴对齐矩阵和原生内容框一致时，限制选中应用 Surface 的独占 windowCrop 到前卡左边界；完全遮挡复制原参数仅将 alpha 置零。圆角边界采用保守矩形近似，未恢复像素级原生遮挡。其他目标、坐标不符、旋转 / 分屏均保留原生输出，不修改 layer、leash、矩阵或 finish。交接、取消与回收按所有权释放邻卡变换，不增加预览窗口、快照或第二套动画时钟。

## 横屏与卡片大小（2026-11-06）

本地 22G100 的 `containerViewBounds`（0x1d85a82a0）直接读取当前 view.bounds；Deck 水平深度公式本身未按方向另换参数，不能用固定竖屏窗口替代当前容器。原生标题透明度默认分支的竖屏 C=.023 / D=40，横屏 C=.0074 / D=75，常量表与取值分支已核对。原生 resting margin 还包含图标度量及方向分支，尚未等价迁移，不把任意 dp 当完整原生边距。

A14 保留 DeviceConfig / RotationHelper 的原生方向策略，以视觉 viewport、mVisualRotationSystemInsets 和卡片宽高计算横屏安全区；手机可以在竖向 Window 内旋转任务容器。卡片几何、命中与窗口共用展示矩阵，原生 root scale 和删除资格不变。当前原件依据见[方向合同](#a14-横屏原件重新分析2026-11-08)，不要求 Display / Configuration 与视觉方向相等。180°、平板、RTL、分屏及不满足接口合同的路径保留既有回退。

容器旋转、视觉方向和窗口尺寸可能分批到达。首次方向变化或尺寸不符时，清空旧端点与插值、结束旧窗口动画的接管、归还卡片和滚动边界。当前布局恢复有效前不重复清理。Transform 的 `copyFrom` 不得把旧代际重新标成当前；旧矩形也必须整份拒绝，不能只丢掉 Deck 缩放后交回原生应用。无 owner 引用的失效标记沿缓存复制传播，新几何计算或原生 reset 才解除。WindowElement 的参数保留弱归属收据，每次邻卡 / Surface 修正必须匹配原 owner、票据及几何代际。原生 spring、Surface 与 finish 仍继续执行。连续方向交错、迟到复制和旧窗口收据有 Host 回归，实机快速旋转及首合成帧仍待验。

`RecentsContainer.updateRotation(I)V` 在原生容器布局前撤销旧几何，覆盖宽高和 landscape 布尔值均不变的 90° → 270°。只有本次 `performAppToRecents` 内尚未采集端点、未绑定弹簧的新手势可以等待当前布局就绪。异常、布局未就绪或新的点击取代手势时，旧回调不能接管新窗口。手机原生固定旋转可能保持竖向 Activity / Window，再交换容器测量宽高并旋转呈现横屏。`setInOverviewState` 已沿 reloadStackView / setTasks 请求布局，模块只刷新准入，不重复请求布局。没有新增方向监听、手势分类器或动画时钟。

卡片与窗口内容框统一使用原生完整 TaskView frame 的中心。原生 TaskViewsElement 在窗口更新时重写 pivot，其他入场和滑动路径也会改变 pivot；旧展示矩阵取用临时 pivot 后缓存，可能与窗口按 frame 中心计算的落点不同。现在自持矩阵固定使用 frame 中心，滑动期间仅在自持矩阵补偿原生 pivot / scale 的组合，保留原生根属性和删除资格。实际屏幕内容框、逆变换命中和窗口模型有同一中心的行为回归，包含 pivot 迟到改变及非均匀原生缩放。原生截图、Surface 提交和 finish 继续由原对象持有。

上滑过程另有独立的原生姿态消费者：8604 的 `TaskViewsElement.updateTaskView(TaskView,Int,RectF,Int,Int,Float,Float,Boolean,Float,Float,Runnable,Float,Float,Boolean,Int,Float,Int,Rect)V`。原生以屏幕窗口宽度求根 scale、线性页间距、Header 中心与 `300×mPer³` 位移，直接叠上 Deck 矩阵会二次缩放。WindowElement Profile 现冷解析该精确实例方法，在同一次原生调用前将窗口姿态映射到自持矩阵之前的坐标；收拢程度直接由当前原生窗口宽度与已准备端点求出，不再消费分段的手势进度。仅转换姿态矩形，保留原生即时 / Spring 选择，释放由原生卡片 Spring 从当前姿态和速度接续，完成 Runnable 不变。强制即时分支会取消原生弹簧并直接写入终点，已由跨 Legacy / WindowElement 的真实 Hook 回归复现；不增加逐卡计数器、Runnable 包装或补偿时钟。新绑定卡片先采用其 Deck frame 缩放，避免补位首帧从默认全尺寸开始。原生 alpha、fullscreenProgress、任务索引、窗口 spring、Surface 和 finish 保持。

`alignTaskViewWhenAppToRecent` 沿同一窗口几何跟随原生 closing / end 回调，不再整段跳过邻卡对齐。端点取自本次已准备的布局，Header / gap / count 随布局更新；每卡一个复用 RectF，owner 两个工作 RectF，不逐帧创建几何模型或额外时钟。原生准备早于首次布局时，在既有姿态回调内同步矩阵尺寸后再做逆换算；该时序已有先失败后通过的回归。Legacy 的同类上滑消费者在下述横屏响应续修中补齐；未测样本仍需独立验收。

后排标题 / 图标的深度透明度在现有 PreDraw 内随有界卡片列表校正，涵盖首次布局之后绕过 TaskView setter 的原生 Header 动画 / reset 写入；不再只校正绑定后的第一次绘制。相同 alpha 不重复写入，不请求额外帧，不增加监听器或业务时钟；回收、旋转、退出仍释放原生属性所有权。此项有首次绘制后多次迟到写入的 Host 回归，实际上滑呼出的最终观感待实机验收。

设置入口为“系统 → 最近任务 → iOS 任务卡片”；“iOS DECK 堆叠任务”使用原键，“卡片比例”控制整体大小。默认自动按 .75 页比例与可用高度求上限，自定义 55–85%，最大显示高度限制为可用高度的 90%；这组范围为 Android 安全映射。新设置关闭 / 自动时不会改变原生业务尺寸或截图宽高比。16:9、19.5:9、20:9、多密度及边界大小有 Host 几何回归，实机覆盖与未覆盖场景分别记录在路线图。

Legacy 同步接入已核对的 NavStubView.updateTaskView(TaskView,Int,RectF,Int,Int,Float,Float,Boolean,Float,Float,Runnable)V，读取同一原生 mPer 并排除 quick switch；7603 / 8255 的横向根姿态与上述 WindowElement 消费者一致。横竖屏现共用同一 iOS 场景表，取消此前仅横屏使用原生节奏的分支。原生圆角更新、截图及完成回调仍在原方法内执行；Host 只验证映射和所有权，不代表设备性能通过。

两类宿主的桌面手势在窗口模式 1 使用 `referenceIndex=-1`，代表首个真实任务右侧的虚拟页。Deck 用首卡端点和原生页间距计算该参考框，与应用入口共用卡片位置、缩放及邻卡收拢计算。应用入口继续用真实运行任务作参考，缺少任务时保留宿主处理。

## 原生交接连续性（2026-11-09）

松手的 `changeTaskStackViewScrollAndTaskViewTranslation` 按线性页坐标重置 q 和根 translation，异步布局尚未应用 Deck 新 frame 时会改变实际屏幕位置。现先保存可见内容框，原生方法仍执行一次，随后在同一边界提交新的 Deck frame，并换算根 scale / translation，使屏幕框保持连续。运行中的原生 DynamicAnimation 同步换算已有位置与速度，包含缩放对位移速度的耦合；不取消释放弹簧、不修改目标或开启补偿时钟。相关实例方法、四轴和缓存字段已从 7603 / 8255 / 8604 原件核对。

前卡让位按选中卡的居中位置求端点，限制离屏位移，并随原生窗口进度逐步展开，避免线性插值过远端点时前卡抢跑。

Legacy 后卡打开补齐与 WindowElement 相同的卡片 / Surface 所有权：原生 start 前一次性取消尚在收敛的卡片 springs，再读取 `getStartRect()`。该边界晚于 `setupAnimAndBreakLast`，包含快速打断时原生对 start 的再次改写；创建阶段只保存本次请求的弱引用与票据 / 代际，启动时消费一次。`skipViewChanges`、迟到和失主请求不接管卡片。两种原生启动入口不会重复准备，未改变原生 clip mode 或完成回调。

8255 的窗口帧先提交 Surface、后投递 UI 对齐，不能从手势线程读取当前 View 来补遮挡。现于 Main 准备一次纯几何数据，以同一原生 Rect / progress、同一位移公式计算前卡完整边界，并按与新版相同的相交、viewport、轴对齐和 buffer 矩阵条件裁切。数据弱附着于本次原生新建的 TransformParams，回收 / 换代即失活；工作区随该原生请求存在，不建立额外调度器。10 / 11 参数 Surface 合同分别适配，能力不符保留原生输出。实际设备覆盖和待验边界只记在[路线图](../maintenance/A14_REFINEMENT_ROADMAP.md#待实机验收)。

## 动效统一管理（2026-11-07）

卡片外形与运动策略分开：截图、圆角来源和裁切沿用 HyperOS 1；窗口入退场、手势松手与点击恢复的几何四轴由同一个 DeckMotion 管理已确认的 iOS 场景。横竖屏没有独立参数或另一套动画时钟，新旧 Launcher 只分别实现 DeckSpringTuning 的原生字段 / SpringBundle 存储与转换，场景表位于 DeckSpringScene。

同一管理入口负责有限调用范围、实际 spring 身份、ticket、原生场景类型、重定向前归还和结束 / 取消释放。旧版手势进入嵌套 closing 时沿用 GESTURE，不能被内层按钮 TOGGLE 覆盖；closing provider 在同步调用中换 ticket 时只继承同一个 live owner 的手势来源，参数写入仍核验新 ticket。明确标记的 OPEN 优先于外层宽范围的手势，其他 owner 或无关原生场景不继承。

22G100 的 `SBFluidSwitcherAnimationSettings.setDefaultValues` 在 `0x1d86d4228–0x1d86d4260` 给 stacked tracking 写入 response .14、damping 1.2。在 `0x1d86d6024–0x1d86d6060` 先为 gesture-initiated 配置调用基础 defaults，再覆盖 damping .94，并设置 retarget impulse 和帧率配置。手势结束使用独立的 lift-off translation / velocity，邻卡跟手还有 fly-in 与 rubberband 分支（`0x1d8823b50`、`0x1d8823c18`）。横向滚动的 `scrollViewWillEndDragging` 把 velocity 和预测 offset 交给 resting-offset 消费者。当前保留 A14 的 .336/1、.531/.94 场景映射和 Launcher 原生取速、吸附及弹簧交接。UIKit 求解器、邻卡 rubberband、首次合成帧和原机逐帧观感仍有独立验收边界。

A14 的旧入场把随窗口宽度持续缩短的原生页间距，再向按同一宽度缩放过的 DECK 终点混合，邻卡可见边缘出现额外的二次收拢。两类 Launcher 现在用同一个窗口宽度样本，在全宽原生页距和真实 DECK 内容边界之间对相对边缘插值一次。主卡继续跟随窗口位置和宽度，邻卡在端点外随窗口移动，保留原生越界回弹。跟手入口仍按其 ABI 编码页位移与竖向 bend，收回对齐直接消费同一个姿态。松手时原生 scroller 与 Spring 的目标、速度换基和完成回调沿用既有所有者。

## 核心包首轮精校（2026-11-07）

来源固定为 iPhone17,1 / d93ap / iOS 18.6.2 / 22G100。核心包的 verification 记录逐字节汇编核对通过且 runtime_verified=false；这证明选定函数的静态原件一致性，不证明动态 receiver、全部调用关系或原机轨迹。C 重建包含 ABI 与间接控制流未知，采用实际 ASM 分支作决定。

| 证据与消费者 | 对照结论与 A14 决定 |
| --- | --- |
| depthForIndex 0x1d860e550、_scaleForTransformForIndex 0x1d860e698、scaleForIndex 0x1d860e64c、leadingOffsetForIndex 0x1d860e44c | 四个数据常量 .13 / 9 / -18 / .12 已核验。渲染是 pageScale × (1 + .12 × depth)，leadingOffset 最后也乘渲染比例；现有 IosDeckGeometry 保持此链。固定映射输入的数值样本单独回归，不把 .75 和零起始原点称为本轮恢复的场景默认值 |
| _scaleInSwitcherViewForIndex 0x1d8d117dc、_scaleTransformedFrameForIndex 0x1d8d116f4 | 容器几何使用 pageScale + .12 × depth；不能据此替换卡片渲染矩阵或窗口端点比例。当前可见池 / 命中继续按 A14 实际呈现几何处理，未宣称与 UIKit 容器模型完全等价 |
| _restingScrollProgressForProgress 0x1d8d10e08 | ASM 可确认按目标候选距离及方向筛选；C 丢失间接控制流，不作为完整算法。A14 仍只迁移方向候选到原生 q 格点，desiredXOriginForQuantizedTopPage 的完整值与求解器仍未知 |
| DeckToFullScreen._layoutSettings 0x1d8db498c、HomeGestureToSwitcher._layoutSettings 0x1d8dc06f0 | 可确认 toggleAppSwitcherSettings / launchAppFromSwitcherSettings 与 gestureInitiatedAppToSwitcherSettings 是不同消费者；不能由 SBFFluidBehaviorSettings 基础默认值推定每个配置对象的最终赋值。保留现有 A14 参数映射并更正证据等级，不猜新参数 |
| DeckToFullScreen.handleTransitionEvent 0x1d8db465c | 原生以 transitionID 匹配事件。A14 同次点击的 start-rect 读取改为复用已建立票据、冻结端点和 listener；实际新点击仍可替换票据。前卡打开没有前置遮挡项，直接跳过遮挡扫描；后排仍沿同帧矩阵校正。邻卡更新改为现有列表索引遍历，不新增状态或时钟 |
| SwipeToKill 的模拟删除、frame / scale / opacity 消费者 | 原生会在临时删除状态中插值邻卡；A14 未松手阶段的完整邻卡模拟及私有 spring 求解器仍未迁移，不能把现有原生回填 / 取消合同视为完整等价 |

本轮优先消除重复交接和无效逐帧工作，卡片继续使用 HyperOS 原生圆角，横竖屏共用 Deck 动效入口。代码层的调用 / 遍历减少不换算为实机帧率、延迟或功耗收益。

## A14 横屏原件重新分析（2026-11-08）

本轮不复用 ROM 索引，逐一从四份 A14 Launcher APK 及各自 overlay 提取选定类的 Java / Smali。三份 MIUI 为逐字节相同的 8604，POCO 为 7603；overlay 未定义额外横屏几何策略。DeviceConfig、RotationHelper、Launcher、RecentsContainer 的链路确认：普通手机原生固定旋转与视觉横屏可以同时成立。此前全局强制 isKeepRecentsViewPortrait=false 的策略已撤销，历史实机结果不能替代本次策略的验收。

[DexSQL 查询](../../tools/dexsql/launcher_recents_deck_contract.sql)复核了五份 A14 桌面样本。首次从应用进入时，`NavStubView.performAppToRecents(Z)` 先更新方向，再由 `TaskStackView.initLayoutAlgorithm` 准备 `mLayoutAlgorithm`，用它计算滚动位置和 `getTaskViewWithoutHeaderRectF(IF)`。已有布局可复用。只有后续测量才同时初始化 `mStableLayoutAlgorithm`，它的 `getTaskViewBounds` 不生成卡片变换。Deck 只接管当前算法，拖动与直接回桌面保留原生窗口动画。

WindowElement 更新同时传递 Window 原始矩形与已旋转 Surface 矩形。邻卡展开将原始 Window 矩形逆映射到任务栈局部空间，保留实际卡片中心，再消除展示缩放对位移的二次缩小；收回时原生布局参考框已是局部坐标，只转换移动窗口。Surface 遮挡按同一局部卡片矩形一次投影到应用方向，复用每 owner 的 Matrix，不逐卡追溯祖先矩阵。旧版最终对齐传递同一个局部 RectF 的情形不做第二次转换；原生四分之一转交换端点宽高时，圆角仍按同一 owner / ticket / spring 的缩放交接。

窗口交给缩略图时，桌面可能连续测量任务栈。`TaskStackLayoutAlgorithm.update` 已对非空栈调用 `calculateMinScrollP`，空栈直接清零。测量后仅在接管条件或几何代际变化时补算。卡片保留原生自动中心，标题、图标和角标的布局变化由任务栈现有的绘制前回调一次处理。

TaskView.mFullscreenProgress 的原生写入与截图绘制也已从两类原件核对，全屏为 1，任务堆叠为 0。横屏持续 HOLD、反向、松手、点击恢复的真实帧时间与功耗仍待设备验收。
