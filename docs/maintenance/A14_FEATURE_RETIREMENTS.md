# A14 功能退役与偏好清理

本页记录已批准的功能退役。2026-10-11 批次的目标证据来自 Xiaomi 13 / fuxi、HyperOS `V816.0.7.0.UMCTWXM`、Android 14 / SDK 34。完整审计及 ROM 原件保留在仓库外。

## 退役范围

下表键省略存储前缀 `pref_key_`。节点、专用翻译、语义条目及相关安装路径同步退出当前目录。

| 功能 | 键 | 原因 |
| --- | --- | --- |
| 浮动通知不自动隐藏 | `system_betterpopups_nohide` | 必需旧类和方法无定义，无备用路径 |
| 浮动通知自动隐藏延迟 | `system_betterpopups_delay` | 必需旧字段不存在，无替代安装路径 |
| 简约折叠视图 | `system_minimalnotifview` | 唯一 Hook 的旧 StatusBar 类不存在 |
| 桌面去除启动动画 | `launcher_nozoomanim` | 两个目标方法不存在 |
| 通知中心快捷应用 | `system_shortcut_app`、`system_shortcut_app_user` | 独立替换分支的目标方法不存在 |
| 录屏隐藏状态栏 | `system_hidestatusbar_whenscreenrecord` | 入口已隐藏，没有生产读取或 Feature |
| 磁贴动态颜色 | `system_cc_tile_enabled_color_usemonet` | 入口已隐藏，没有生产读取 |
| 锁屏图标左移 | `system_statusbar_icons_atleft_onkeyguard` | 入口已隐藏，没有生产读取 |
| 内存统计 | `various_memorystats` | 入口已隐藏，没有点击处理 |
| 使用统计 | `various_appusagestats` | 入口已隐藏，没有点击处理 |
| 通知记录 | `various_aospnotiflog` | 入口已隐藏，没有点击处理 |
| iOS 媒体卡片 | `system_media_ios_card` | 2026-11-28 停用通知栏媒体卡片的 iOS 呈现，退役 Feature ID 269 |

磁贴背景色和图标颜色直接依赖可见的 `system_cc_tile_enabled_color` 开关。截图隐藏状态栏、普通图标排列、运行中的服务、电池优化及 AOSP 通知入口保留。通知中心日历 / 时钟替换、其他浮动通知和通知频道设置保留；其他 Feature ID 的数值不重新编号。

## 局部裁剪与 ROM 条件

- “修复动画”只移除旧 RectFSpringAnim 字段分支，保留 `SpringAnimator.getSpringForce(FFF)` 和功能入口。
- 锁屏音乐封面移除失效的 `clearCurrentMediaNotification` 辅助 Hook，保留主更新路径和有效清理契约。
- 网速隐藏低速、阈值、隐藏 B/s 在原生样式下禁用编辑，保留存储值；详细样式 2 / 3 恢复编辑。切换样式涉及 Hook 的安装 / 退出时仍需重启 SystemUI；已安装详细 Hook 的格式子值通过观察者更新。
- 国际版隐藏远程检测拦截入口并禁止安装该 Feature；国内版保留原查询和实现。2026-10-11 Global GuardProvider APK SHA-256 为 `1b767096d88e61b51e1f5db928eb963071ba851f47da0f20965ce262e31edeb6`，生产 DexKit 查询未命中。零命中仅约束该样本，不作为国内版验收证据。

## 升级与备份

`CurrentPreferenceContract.CONTRACT_REVISION = 2`，使已完成 revision 1 的用户再次执行一次性清理。上述键及快捷应用派生键进入弃用集合，旧备份恢复时过滤，旧值不能重新进入当前偏好目录。有效设置的值保持原样。

StrongToast 旧隐藏开关仍先迁移为现代 mode=2，再执行弃用判定。旧位置键保持弃用，不恢复 Bottom 入口。备份仅支持 CUI2，已移除上游 Java 序列化解码器。当前框架边界统一遵循 [兼容矩阵](../../COMPATIBILITY.md) 的 API 102 基线。

iOS 媒体卡片旧键复用后续退役键的精确清理路径。已完成 revision 2 的用户也会清理两种键名，备份导入和导出都会过滤此键。

## 通知安全收口

M03 已移除全局通知频道保护绕过和失效 system_server 安装身份，保留旧偏好与备份兼容；具体保护分支和来源见 [M03 通知合同](../rom-intelligence/M03_NOTIFICATION_CONTRACT.md)。这不是全部 ROM 通知能力失效的结论。

## 验证边界

验证应覆盖退役键的设置 JSON、搜索、生成目录、备份恢复与 revision 1 升级，磁贴颜色依赖，日历 / 时钟保留和网速样式切换。Fast / Full、Python 工具测试与 diff 检查属于源码和构建证据；最终 APK 的目标设备操作与日志另行记录，不能由本页推断全部功能已通过实机验收。
