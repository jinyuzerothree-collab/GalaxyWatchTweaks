<div align="center">

# Galaxy WatchTweaks

**Galaxy Watch 7 · 3 大桌面形态 · 完整图标包生态 · 7 场景按键/手腕手势 · 32 项内置系统动作 · 流光启幕 v3.2 亮/灭屏 · 云腕音乐适配**

![Device](https://img.shields.io/badge/Device-Galaxy%20Watch%207%20(SM--L300)-1428A0?style=flat-square)
![OS](https://img.shields.io/badge/Wear%20OS-Android%2016%20%2F%20SDK%2036-3DDC84?style=flat-square)
![Root](https://img.shields.io/badge/Support-KernelSU%20%2B%20LSPosed%201.11-5B6BFF?style=flat-square)
![Version](https://img.shields.io/badge/Watch-v2.9.10-5B6BFF?style=flat-square)
![Phone](https://img.shields.io/badge/Phone-v2.5.1-22D3EE?style=flat-square)
![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)

**作者：酷安 @雪糕 OVo**

<br>

<img src="docs/posters/GalaxyWatchTweaks-Poster-Phone.png" width="400" alt="Galaxy WatchTweaks Phone Poster"/>
&nbsp;&nbsp;
<img src="docs/posters/GalaxyWatchTweaks-Poster-Watch.png" width="400" alt="Galaxy WatchTweaks Watch Poster"/>

</div>

---

## 实机功能截图一览

> 所有公开截图均采用 **开源/内置纯净图标主题**（严格不含第三方 `orbit_isles` / 星屿图标包），设置首页个人三星账号名已脱敏为「三星账号」。

| 弧形蜂窝 · 苹果风 | 模块主控台 | 悬浮弧形侧边栏 | 设置首页双入口 | 手势冲突决策弹窗 | 按键与系统引擎 |
| :---: | :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/wt_watch_honeycomb_watchos.png" width="130"/> | <img src="docs/screenshots/wt_watch_home.png" width="130"/> | <img src="docs/screenshots/wt_watch_sidebar.png" width="130"/> | <img src="docs/screenshots/watch_settings_both.png" width="130"/> | <img src="docs/screenshots/wt_watch_conflict.png" width="130"/> | <img src="docs/screenshots/wt_watch_launcher.png" width="130"/> |

| 桌面布局与图标设置 | 手机端桌面与流光手动调速 |
| :---: | :---: |
| <img src="docs/screenshots/wt_watch_launcher_cfg.png" width="130"/> | <img src="docs/screenshots/wt_phone_home.png" width="200"/> |

---

## 完整功能清单

### 一、桌面重构与完整图标包生态
1. **3 大精简桌面形态**：星环聚合 / 弧形蜂窝 / 大弧度列表（一键接管上滑抽屉，纯净无顶底横栏）
2. **视觉与交互细节**：实时毛玻璃背景模糊、8 种桌面背景配色预设、有字/无字切换、星环底部上滑进应用列表
3. **桌面管理**：长按拖动换位、首排置顶应用、隐藏桌面应用、空缺自动补齐、移除时可选直接卸载
4. **5 档表圈滚动触觉震动**：关闭 / 跟随系统 / 轻柔 / 标准 / 强劲
5. **内置 4 套主题**：澎湃手表 Watch 5、苹果 iOS / watchOS、谷歌莫奈 Monet、系统原生（开源构建自动隐藏 `orbit_isles` / 星屿）
6. **自动适配 & 自定义导入**：未收录应用自动光感圆盘适配、逐应用自选图标混搭、手机端一键导入/提取第三方图标包及 ZIP 蓝牙直推

### 二、7 大场景物理按键 & 硬件手势引擎
7. **7 大精细场景**：全局通用 / 息屏时（AOD 专属，不继承全局，适合手势亮屏）/ 表盘主页 / 小组件页 / 通知页 / 控制中心 / 应用列表
8. **物理按键重映射**：上键（主页/电源）与下键（返回）× 单击 / 双击 / 三击 / 长按 + 单击延迟防误触 + 4 档连击判定窗口（`250~400ms`）
9. **5 大硬件级手腕 / 掌覆手势**：双指互捏 / 握拳敲击 / 摇动手腕 / 上下摆腕 / 掌覆表盘（直连 `SemGestureService`）
10. **32 项内置系统直达动作**：一键录音、立即截屏、手电筒、水锁/排水、睡眠/剧院/省电/飞行/勿扰/触屏锁定/耐力模式、亮度±、音量±、媒体播放/暂停/切歌、亮屏/灭屏切换、通知/控制中心/多任务/返回/主页等
11. **启动任意应用内隐藏 Activity**：`system_server` 原生身份代理，无需额外 Root 授权，支持试运行测试
12. **精准手势冲突智能仲裁**：息屏零冲突；来电 / 闹钟 / 计时器 / 相机 / 媒体场景优先系统，支持按场景逐项自定义或弹窗并同步推送手机端一键选择

### 三、鸿蒙豆荚侧边栏、流光启幕 v3.2 与音乐适配
13. **鸿蒙豆荚悬浮侧边栏**：无遮罩贴边豆荚，60fps 硬件平滑收回，支持固定常用应用与任意系统活动
14. **通用手势硬件模板操控豆荚**：捏合下一项 / 敲击打开 / 摆腕上一项 / 摇腕收回（可逐项自定义）+ 自定义收回实体键
15. **流光启幕 v3.2 亮 / 灭屏双向动画**：彻底修复灭屏无动画（仅挂 `screenTurningOff` 有界代理，绝不阻塞 `screenTurningOn`），随实体唤醒键方向起光（上键 `0.28f` / 下键 `0.72f`）
16. **常驻手动调速**：移除「自动调节」，默认放慢至 `1100ms`（手表 6 档 `650~2100ms`，手机 `500~2200ms` 滑块 + 4 档快捷），预览同步手动时长
17. **第三方音乐系统手势与实时窗扩展**：默认适配 **云腕音乐（`com.cloudwrist.music`）**
18. **附带「云腕音乐」表圈滑动调音修正版 APK**（免 Root 直装，**已获得原作者同意**）

### 四、原生注入与手机端直连管理
19. **手表设置首页原生注入直达入口**（与 `Galaxy WatchBetter` 并排）
20. **手机端蓝牙直连管理**：实时在线态与 LSPosed 激活自检、全量配置/按键手势导入同步、远程功能测试与冲突决策闭环
21. **内置开发者详情页**（酷安 `@雪糕 OVo`）

---

## 本次审查顺手修复（v2.9.9 / v2.5.1）
- 修复公开版 `IconChoicePickerScreen` 未隐藏空 `星屿` 切换页的问题（改为按资源动态显示）；
- 移除手机端 `PhoneLinkHub.BUILTIN_PACKS` 中写死的 `orbit`（星屿）选项，避免公版误选失效；
- 修正手机端关于页版本号写死 `v2.5.0` 的问题（改为 `v2.5.1`），并清理残留旧文案（`伴侣`、`五大真实`、`星屿`）。

---

## 测试环境

| 项目 | 配置 |
| :--- | :--- |
| **手表端** | Galaxy Watch 7 40mm 港版 (`SM-L300`) · Android 16 / SDK 36 (`armeabi-v7a`) · KernelSU + LSPosed 1.11.0 |
| **手机端** | Xiaomi 15 (`24129PN74C`) · Android 15/16 |
| **模块版本** | Watch `v2.9.10` (`vc39`) · Phone `v2.5.1` (`vc12`) |

### 近期修复（v2.9.10）
- 自定义桌面新增 **2 秒无操作自动归位**（自动清理残留按压态并平滑对齐至最近整行，消除图标诡异突出）；
- 流光启幕 v3.3 新增开机保护期（`sys.boot_completed=1` 且开机满 25 秒前严格旁路）及唤醒前强制清理熄屏黑底浮层，彻底杜绝开机无表盘或黑幕残留。

---

## 下载与安装

- **GitHub Releases**：[前往 Releases 下载](../../releases)
- **雪糕云盘（合集直达，含手表纯净版 + 手机版 + 云腕音乐修改版 APK 及海报）**：https://pan.xuegaogame.cn/雪糕/GalaxyWatchTweaks

---

## 反馈与免责声明

- **没有日志不要来反馈！** 提交 Issue 请务必附带：机型、系统版本、LSPosed / Root 版本、复现步骤与完整 `logcat` / LSPosed 日志。
- 本项目仅限学习交流，**请在下载后 24 小时内删除**；请勿二次打包售卖。
- 如果觉得好用，**请顺手点个 Star ★** 支持一下！
- 基于 [MIT License](LICENSE) 开源 · Copyright © 2026 **酷安 @雪糕 OVo**
