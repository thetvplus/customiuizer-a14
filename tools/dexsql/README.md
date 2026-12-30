# DexSQL 开发查询入口

用于开发期 APK / DEX 取证，不参与 Gradle、APK runtime 或默认 CI。
安装、MCP 操作、证据边界及实测结果见 [DexSQL 指引](../../docs/rom-intelligence/DEXSQL.md)。
已提取的 ROM 先用[离线知识库](../../docs/rom-intelligence/DEXSQL.md#离线-rom-知识库)定位组件、复用缓存；本目录继续维护复杂查询，避免在统一入口重写匹配条件。

每个 `.sql` 文件包含一条或多条只读语句。多条语句按语句边界分别传给 CLI 的多个 `--sql` 参数或 MCP 的 `query.sql` 数组。DEX 描述符内部也含分号。

| 文件 | 输入 | 用途 |
| --- | --- | --- |
| `definition_sources.sql` | 宿主、插件 / split、必要 boot framework | 统一记录 DEX 定义来源；跨目标比较使用完整描述符和样本哈希，不比较局部索引。 |
| `share_menu_contract.sql` | framework.jar / services.jar / miui-services.jar / miui-framework.jar / SecurityCoreAdd.apk | 核对分享和打开方式的查询重载、分身包查询与选择框。沿原始 Intent 定位两套点击处理，分别对照 framework-ext-res.apk 和安全组件的资源表、进程与用户映射。文件分类结合 `MediaFile` 和框架的 `res/*.mime.types` 核查。 |
| `display_power_contract.sql` | services.jar / framework.jar / MiuiSystemUI.apk，另查 framework-res.apk | 屏幕旋转的两处资源读取、缓存复位与方向参数。用 `archive --operation query_resources --name bool/config_allowAllRotations` 核对不同屏宽的默认值。解码确认亮度限制顺序、熄屏复位消息、唤醒原因、动画清理入口及电池温度和电压的广播条件。 |
| `key_power_contract.sql` | services.jar / miui-services.jar / framework.jar / miui-framework.jar / MiuiSystemUI.apk | 电源键、音量键与手电筒。核对双击来源、相机键共用调用、显式开关灯和抬起唤醒。按 DEX 文件和方法索引解码重复按键的构造、输入法事件分派与语音键提前返回。 |
| `dock_suggestion_contract.sql` | 手机管家与 miui-framework.jar 分开查询 | 侧边栏推荐。通过内部类注解、字段和构造方法识别编辑页的加载任务，再核对反射调用方及系统列表返回类型。 |
| `keyguard_swipe_contract.sql` | MiuiSystemUI.apk | 锁屏快捷手势。核对滑动方向、松手和取消入口、回弹参数、速度跟踪器回收及动画结束时的状态复位。 |
| `keyguard_shortcuts_contract.sql` | MiuiSystemUI.apk / framework.jar | 锁屏底部按钮。区分原生点击绑定和图标刷新，核对长按监听器与手电筒状态来源。 |
| `lockscreen_album_art_contract.sql` | MiuiSystemUI.apk | 锁屏专辑图。核对背景视图、模糊监听器、默认主题入口和休眠唤醒回调。解码回调，检查交互状态写入与快速解锁、联动动画分支的先后顺序。 |
| `app_clear_data_contract.sql` | MIUISecurityCenter.apk / MIUISecurityCenterGlobal.apk | 应用详情和存储占用的管理空间分支。核对应用信息刷新、菜单和选择回调、系统应用与设备管理检查及原生确认框。 |
| `adb_install_guard_contract.sql` | 手机管家 / framework.jar / miui-services.jar | 核对 ADB 安装确认页对 `guard` 的直接调用、缺失时的异常、原生页面销毁及取消结果回传。 |
| `app_open_by_default_contract.sql` | 手机管家 / Settings / framework.jar | 从应用详情追踪到链接设置和应用启动入口。核对应用信息、域名验证服务和启动组件查询使用的用户。另查详情标题控件及设置页的 Intent 过滤器。 |
| `fixture_install_contract.sql` | MIUISecurityCenter.apk / MIUISecurityCenterGlobal.apk | 核对 ADB 安装确认页对 `content://guard` 的调用及异常处理。结合 GuardProvider 清单和当前用户安装状态判断设备验证前提。 |
| `app_restriction_contract.sql` | SecurityCenter / PowerKeeper | 核对「全限制」的页面初始化、应用信息副本、防火墙服务进程和 Wi-Fi 规则加载顺序。检查省电分组和图标方法的声明、静态标志与直接调用方。沿后台服务追踪电池优化白名单的增删、队列清理及强制休眠退出时的恢复条件。 |
| `audio_visualizer_contract.sql` | MiuiSystemUI.apk | 核对音频可视化的亮灭屏、Doze、锁屏、面板和媒体回调，以及 SystemUI 重建时的初始状态。 |
| `wallpaper_dark_mode_contract.sql` | services.jar / miui-services.jar / miui-framework.jar / Settings.apk | 壁纸插值和强制深色列表。核对设置进程身份、客户端时间戳、用户参数、应用实际开关值与服务端缓存。 |
| `drawer_blur_contract.sql` | MiuiSystemUI.apk / MIUISystemUIPlugin.apk | 通知栏和控制中心背景模糊。核对互切、复位和通知弹窗的目标窗口、插件 `asView` 返回值，并区分主题透明度、模糊半径与背景混色。 |
| `window_blur_contract.sql` | services.jar / miui-services.jar | 系统窗口级模糊。核对控制器创建和偏好补读顺序、开发者选项写入、各 ROM 的限制条件及锁内通知。 |
| `wallpaper_dimming_contract.sql` | WallpaperT.apk | 静态壁纸压暗。核对桌面和锁屏传给 `updateMaskLayerStatus` 的参数顺序、渲染器重绘与销毁入口，以及着色器的 `uDarkMode` 和 `uDarken`。 |
| `wallpaper_zoom_contract.sql` | MiuiHome / MiLauncherGlobal / framework.jar / WallpaperT.apk | 壁纸缩放。核对桌面反射入口、窗口令牌和缩放量、POCO 动画、系统能力标记与壁纸进程的解锁判断。 |
| `app_behavior_contract.sql` | services.jar / miui-services.jar / framework.jar / SystemUI / 控制中心插件 | 按应用旋转、窗口亮度和媒体音量记忆。解码主屏配置重算、手动亮度记录和焦点交接。对照音量面板与控制中心的调用参数、来源包名和系统服务的音量更新，结合 Manifest 核对共享 UID。 |
| `automation_contract.sql` | services / miui-services / framework / MITSMClient / NQNfcNci / Settings / SettingsProvider / framework-connectivity / service-connectivity / framework-wifi / service-wifi | 外链核对启动参数、来源令牌和默认浏览器，刷卡核对小米快捷入口、页面状态与 NFC 开关。VPN、定位和 Wi-Fi 核对前台切换、最近任务移除、设置行 ID 和网络回调顺序。沿 `VpnSettings.loadVpnProfiles`、`VpnProfileStore` 与 `LegacyVpnProfileStore` 核对前缀处理、读取失败返回值及 IKEv2 类型分支。对照 IKEv2 失败与正常退出时的会话清理。在 Wi-Fi APEX 中核对握手时的名称和地址、连接状态复制及脱敏条件。沿 `startScan` 和 `getScanResults` 核对系统定位开关、目标 SDK 和精确位置授权。沿 `IWifiManager` 代理和 `WifiThreadRunner` 对照 Wi-Fi 状态、当前连接、扫描请求和结果读取的同步等待。沿 `WifiInfo.getSSID`、`WifiSsid.toString` 和 `HexEncoding` 区分带引号的名称与未加引号的原始字节编码。 |
| `maintenance_contract.sql` | Updater、Settings、MiuiSettingsSearchLib、SystemUI、framework / services / miui-services | 「我的设备」触发更新的条件、版本提示与安装就绪状态、启动时的任务调度与服务校验、组件默认值恢复、设置入口及锁屏磁贴。配合同一 ROM 的 Manifest 核对服务声明与默认状态。 |
| `apk_hook_api_definitions.sql` | 最终 R8 模块 APK | 应为零行：检查 compileOnly Hook API 未被打包，Service SDK 不在禁止范围。 |
| `apk_settings_api_refs.sql` | 最终 R8 模块 APK | 检查 Manifest 入口的直接 Hook API 指令引用；结合 mapping、类加载回归及设备启动复核间接路径。 |
| `screenshot_candidates.sql` | MIUIScreenshot APK | 按 DexKit 区分大小写的子串、排除包、参数数量和第 2、5 个参数筛选唯一保存入口。另列直接压缩调用次数，用 decode 确认位图来源。 |
| `screenshot_callers.sql` | MIUIScreenshot APK | 查找含相同子串的方法的直接调用者，再结合候选方法的完整描述符核对。 |
| `guardprovider_candidates.sql` | GuardProvider APK | 同一 DEX、同一方法同时使用两个子串；零结果只约束输入样本。 |
| `background_services_contract.sql` | SecurityCenter / PowerKeeper / GuardProvider / MiuiDaemon / AnalyticsCore | 任务入口与 Job / Alarm / WakeLock 调用；需完整读取 Manifest、decode 分支 / 周期 / 用户开关，调用存在不证明执行或耗电。 |
| `notification_m03_contract.sql` | A14 SystemUI、Settings、Launcher、framework / services 及 miui-framework / miui-services | 核对通知启动、展开、Heads-up、频道和折叠的声明与调用。提醒任务须结合反射方法名和参数解码，菜单宽度须回查同一 APK 的资源表。详见 [M03 精校](../../docs/rom-intelligence/M03_NOTIFICATION_CONTRACT.md)。 |
| `island_input_audio_contract.sql` | SystemUI 与 boot framework.jar | 动态岛内部 Insets 监听、Token UID 与音轨会话接口声明；授予权限、AppOps、路由与隐藏 API 实际可用性仍须实机。 |
| `ios_volume_style_contract.sql` | A14 SystemUI + plugin | iOS 音量方法 / 字段、原生按键回调与展开委托调用；双参数包装不重复挂钩。 |
| `duo_statusbar_contract.sql` | A14 SystemUI、framework.jar 或 btservices APEX 的 framework-bluetooth.jar | Duo 网络、订阅、电池与可选蓝牙接口。蓝牙控制器也供锁屏信任列表使用，沿 `getDevices`、`isConnected` 和 `updateConnected` 区分缓存设备、已连接设备及状态发布。对照 `BluetoothDevice` 的地址与配对状态查询，解码蓝牙名称和配对列表的同步等待与超时。 |
| `volume_contract.sql` | SystemUI 宿主 + plugin APK | 查询按钮、计时器、超时 / 无障碍、窗口模糊及百分比 owner 声明；宿主亮度与插件音量分别确认来源。宽度资源 ID、默认材质和关闭时序须结合 Smali。 |
| `control_center_collapse_contract.sql` | A14 SystemUI | 自动收起与磁贴开关提示。核对点击序号、状态位、刷新和提示出口，解码 Handler 区分策略说明页与实际开关操作。 |
| `custom_tiles_contract.sql` | SystemUI / miui-framework.jar / TeleService.apk 或 MtkTeleService.apk | 自定义磁贴的工厂重载、NFC 代理方法、状态字段、监听释放与 5G 入口。另核对电话服务清单的导出状态。 |
| `global_toggles_contract.sql` | SystemUI / framework.jar / services.jar / miui-framework.jar / miui-services.jar | 对照原生磁贴核对定位拒绝、热点切换中、定时深色、亮度监听与当前用户缓存、旋转锁定角度。铃声沿外部模式检查无效写入，勿扰区分手动模式与通知视觉策略。Wi-Fi、蓝牙与 NFC 的服务应答见 `automation_contract.sql`，蓝牙独立打包时另查 btservices APEX 的 framework-bluetooth.jar。 |
| `mobile_data_contract.sql` | SystemUI / framework.jar / telephony-common.jar / miui-framework.jar / miui-telephony-common.jar / TeleService.apk 或 MtkTeleService.apk | 对比默认语音与默认数据订阅，沿电话服务核对用户开关的策略检查和异步请求。区分双卡设置键的逻辑卡槽后缀与订阅编号，另查国际版的无后缀写入。 |
| `control_center_resource_contract.sql` | A14 控制中心 plugin | 页眉、步数和磁贴的实现声明、资源字段与继承；使用 AAPT2 核对同一插件的资源表。 |
| `launcher_dock_contract.sql` | Launcher、必要时加入 SystemUI / framework | Dock 显隐、最近任务切换、编辑与拖拽、图标几何和原生材质。桌面与系统界面都有同名模糊视图，按 `file_id` 区分构造方法来源。结合完整 decode 核对原图标与 FloatingIconView2 的隐藏、取消、合并、换目标清理、坐标读取及焦点通知 IPC，不推进动画或强制显示图标。 |
| `launcher_compatibility_contract.sql` | MiuiHome / POCO | 兼容与修复。核对应用详情参数与返回值、弹簧刚度、统计任务入口和 OneTrack 常量的初始化及读取点。 |
| `launcher_unlock_contract.sql` | Launcher | HotSeats 解锁参与者、V12 原生准备 / 弹簧 / 重置与属性更新；背景交由同一原生控制器，不能把编辑 AnimationSet 当作解锁链。 |
| `launcher_recents_deck_contract.sql` | A14 Launcher | Deck 类继承、内容 alpha、触摸与回弹调用链。按 `setAnimParam` 重载区分属性、枚举和字符串三类弹簧参数，核对四轴名称及还原方法。用 Smali 确认调用顺序，按样本哈希比较，不跨 Dataset 连接局部索引。 |
| `navigation_gestures_contract.sql` | Launcher | 返回区域初始化 / setSize、侧滑停顿、快速切换和输入声明；核对无参初始化、字段重置及配置变化调用者。 |
| `home_indicator_contract.sql` | A14 SystemUI、MiuiHome / POCO | 普通 NavigationHandle、Quick Switch 独立窗口及横屏最近任务 FakeNavigationBarView 的绘制与可见性入口；结合 Smali 和实机明确每个 owner。 |
| `statusbar_layout_refresh.sql` | SystemUI | Insets / 开孔、布局重建、网络订阅和双卡图标。核对信号回调线程、图标状态副本与列表反转、主卡状态相同时的跳过路径和换卡时的订阅 ID，控制中心电量样式、指示条初始状态和电量回调，以及网速前后台 Handler、隐藏清空、采样周期和文字刷新。 |
| `statusbar_gestures_contract.sql` | SystemUI + 控制中心 plugin + framework / services | 状态栏触摸分发、插件挂载与销毁、external 标志、亮度控制器字段及读取、临时调整和提交的调用链。 |
| `toast_presentation_contract.sql` | SystemUI、framework.jar 和 miui-framework.jar | 核对普通 Toast 的窗口插入与回收、旋转重排和安全区。主题路径沿 `ToastPresenter.show` 核对插入后是否调用 `addBlur`，对照 framework-res.apk 与 SystemUI 的偏移资源。原生 StrongToast 文本模型需解码 text_bitmap 分支、展示门禁、队列和 finishToken。 |
| `island_activity_contract.sql` | 双区域 SystemUI 与 boot framework.jar | 原生主播放器、媒体 / 状态栏 / Keyguard 回调及通知接管字段；decode 复核独立锁屏门禁、bind 提交、Heads-up 内容释放与列表可见性的边界。 |
| `island_launcher_return.sql` | 实际 HyperOS 1 Launcher APK | 音乐窗口回桌面的 WindowElement / RectFParams、任务身份及原生图标复位链；仅限选中且正在播放的任务，不改最近任务、分屏或通用弹簧。 |
| `island_music_gestures.sql` | 双区域 SystemUI、plugin 与 boot framework.jar | 已实现音乐手势的 TransportControls / 音量能力、既有音量面板声明和选中会话回调；2026-10-23 静态取证及哈希见[音乐手势](../../docs/features/island/MUSIC_GESTURES.md#cn--tw-静态取证2026-10-23)，不据静态结果宣称设备通过。 |
| `statusbar_height_contract.sql` | 双区域 services.jar 与 framework.jar | InsetsSource、WindowState、DecorInsets 缓存及应用 Insets 消费链；区分挖孔安全区、旧 API 与应用缓存，不据此扩大全局 Hook。 |
| `audio_focus_contract.sql` | 两份适用 ROM 的 services.jar | 声音页焦点 / 首次音量按键的精确声明、状态字段和定义来源；结合 decode 核对语义。 |
| `audio_focus_calls.sql` | 与上述相同的 Dataset | 焦点失去 / 恢复 / 释放与原生栈操作的直接调用；核对放弃焦点和 Binder 死亡路径。 |
| `safe_volume_contract.sql` | 两份适用 ROM 的 SystemUI 宿主 + framework.jar + services.jar | 高音量警告工作线程、owner / 原生门禁、确认接口及服务端重新限幅声明；decode 核对消息 14 与独立 CSD 消息 17，不混入音量插件加载器。 |
| `safe_volume_calls.sql` | 与上述相同的 Dataset | 原生确认、重新限幅、警告分发与待处理音量命令回放的直接调用；消息合并、权限、失败回退和按键是否消耗仍须结合 Smali 与实机。 |
| `audio_haptics_contract.sql` | 两份适用 ROM 的 services.jar + framework.jar | 按应用振动的 uid / deviceId / opPkg 签名、原生缩放调用及 Effect / Segment 实现；核对时长、重复与预制效果，不因旧目标缺失直接退役。 |
| `bootstrap_contract.sql` | SystemUI 宿主及插件 APK | 查询既有初始化 / 插件创建的声明与来源；boot framework 缺失仍是 UNKNOWN。 |
| `api102_bridge_calls.sql` | 最终 R8 模块 APK | 统一统计 setId / getId / replaceHook 的 invoke；结合 mapping 核对原生安装策略及禁止替换，替代旧 setId 单项查询。 |
| `api102_hook_ids.sql` | 最终 R8 模块 APK | 找到三个固定 ID 的指令使用位置；需结合 mapping 和设备回读。 |

修改生产匹配条件或 API 102 入口时同步审查对应查询。查询结果是 ARTIFACT 证据，
不能直接生成生产 Hook、推断实际 ClassLoader 或标记设备功能验收。
SQL 保留 `file_id` 连接键与确定排序；不要将字符串子串搜索改成精确相等。
R8 类合并 / 内联时同时查成员映射；输出类名不能单独证明原安装器归属。

ROM 定位依次运行来源查询、对应功能查询及直接调用者查询，再 decode 唯一候选；
目标差异交给已有 ROM contracts / `rom_target_diff.py`，不另建匹配引擎。
构建产物复核运行来源、两个 `apk_*` 边界查询及 `api102_*` 查询，保存同产物 mapping 的哈希。
这些查询共用官方 CLI 的一次多 SQL 调用或 MCP 数据集，只在相关开发 / 适配任务运行。
