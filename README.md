<div align="center">

# Galaxy WatchTweaks

**Galaxy Watch 7 星环/蜂窝桌面重构 · 悬浮侧边栏 · 腕势冲突智能仲裁 · 按键重映射 · 流光启幕唤醒 · 云腕音乐适配**

![Device](https://img.shields.io/badge/Device-Galaxy%20Watch%207%20(SM--L300)-1428A0?style=flat-square)
![OS](https://img.shields.io/badge/Wear%20OS-Android%2016%20%2F%20SDK%2036-3DDC84?style=flat-square)
![Root](https://img.shields.io/badge/Support-KernelSU%20%2B%20LSPosed%201.11-5B6BFF?style=flat-square)
![Version](https://img.shields.io/badge/Watch-v2.9.8-5B6BFF?style=flat-square)
![Phone](https://img.shields.io/badge/Phone-v2.5.0-22D3EE?style=flat-square)
![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)

**作者：酷安 @雪糕 OVo**

<br>

<img src="docs/posters/GalaxyWatchTweaks-Poster-Phone.png" width="380" alt="Galaxy WatchTweaks Phone Poster"/>
&nbsp;&nbsp;
<img src="docs/posters/GalaxyWatchTweaks-Poster-Watch.png" width="460" alt="Galaxy WatchTweaks Watch Poster"/>

</div>

---

## 实机功能截图一览

| 设置首页双入口 | 悬浮弧形侧边栏 | 手势冲突决策弹窗 | 桌面布局与图标设置 | 模块状态总览 | 按键与系统引擎 |
| :---: | :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/watch_settings_both.png" width="130"/> | <img src="docs/screenshots/wt_watch_sidebar.png" width="130"/> | <img src="docs/screenshots/wt_watch_conflict.png" width="130"/> | <img src="docs/screenshots/wt_watch_launcher_cfg.png" width="130"/> | <img src="docs/screenshots/wt_watch_home.png" width="130"/> | <img src="docs/screenshots/wt_watch_launcher.png" width="130"/> |

| 手机端桌面管理与在线状态 |
| :---: |
| <img src="docs/screenshots/wt_phone_home.png" width="220"/> |

> 说明：公开仓库与海报均严格剔除第三方图标包资源（`orbit_isles` / 星屿），设置首页截图中个人三星账号名已脱敏为「三星账号」。

---

## 模块核心功能详解

1. **星环 / 蜂窝桌面重构**
   - 一键接管上滑抽屉（纯净无横栏），可调聚合星环与蜂窝间距；支持长按拖拽换位、隐藏/自动补位、Dock 快捷栏与多主题图标适配。
2. **悬浮弧形侧边栏（`AppDockActivity`）**
   - 无遮罩纯净豆荚贴边呼出，支持固定常用应用与任意系统活动入口，自动匹配主应用/主题图标，并可联动通用手势控制。
3. **腕势 & 通用手势冲突智能仲裁**
   - 区分全局、表盘、息屏等场景，支持「优先系统手势」以及「冲突时弹窗询问并同步推送手机端决策」（`以后都系统` / `以后都自定义`），选定即刻生效。
4. **物理按键重映射与系统引擎**
   - 自由定制上下侧键单击 / 双击 / 长按动作（如直达侧边栏、手电筒、应用活动或自定义动作）。
5. **流光启幕唤醒动画**
   - 支持按实际唤醒按键方向起光的流光亮屏特效，内置实时预览页与速度调节。
6. **设置首页原生注入 & 手机端远程管理**
   - 手表设置首页直达 `Galaxy WatchTweaks`（与 `Galaxy WatchBetter` 并排）；手机端蓝牙直连实时显示手表在线态与 LSPosed 激活态，支持配置同步、远程测试与冲突决策闭环。

---

## 第三方音乐扩展 · 云腕音乐适配（已获得原作者同意）

本项目针对第三方音乐播放器扩展了系统手势与实时窗控制，当前重点适配 **云腕音乐（`com.cloudwrist.music`）**：

- **手势与实时窗扩展**：在 WatchTweaks 内勾选 `com.cloudwrist.music` 即可通过手表系统手势/实时窗操控播放。
- **表圈滑动调音修改版（已获得原作者同意）**：单独提供修正表圈滑动音量方向的签名修改版，**无需 Root 直装即可使用**。
  - 雪糕云盘直链：`https://pan.xuegaogame.cn/d/雪糕/CloudWristMusic/CloudWristMusic-bezel-fixed-signed.apk`
  - GitHub Release 附件：[CloudWristMusic-bezel-fixed-signed.apk](../../releases/tag/v2.9.8)

---

## 测试环境

| 项目 | 配置 |
| :--- | :--- |
| **手表端** | Galaxy Watch 7 40mm 港版 (`SM-L300`) · Android 16 / SDK 36 (`armeabi-v7a`) · KernelSU + LSPosed 1.11.0 |
| **手机端** | Xiaomi 15 (`24129PN74C`) · Android 15/16 |
| **模块版本** | Watch `v2.9.8` (`vc37`) · Phone `v2.5.0` (`vc11`) |

---

## 下载与安装

- **GitHub Releases**：[前往 Releases 下载](../../releases)
- **雪糕云盘直链**：
  - 手表端 APK（纯净公开版）：`https://pan.xuegaogame.cn/d/雪糕/GalaxyWatchTweaks/GalaxyWatchTweaks-v2.9.8-public-release.apk`
  - 手机端 APK：`https://pan.xuegaogame.cn/d/雪糕/GalaxyWatchTweaks/GalaxyWatchTweaksPhone-v2.5.0-release.apk`
  - 云腕音乐修改版 APK（已获原作者同意）：`https://pan.xuegaogame.cn/d/雪糕/CloudWristMusic/CloudWristMusic-bezel-fixed-signed.apk`
- 安装步骤：
  1. 分别安装手表端与手机端 APK；
  2. 在 LSPosed 管理器中启用模块并勾选系统框架、SystemUI、桌面、设置及目标应用作用域；
  3. 重启手表生效。

---

## 反馈与免责声明

- **没有日志不要来反馈！** 提交 Issue 请务必附带：机型、系统版本、LSPosed / Root 版本、复现步骤与完整 `logcat` / LSPosed 日志。
- 本项目仅限学习交流，**请在下载后 24 小时内删除**；请勿二次打包售卖。
- 如果觉得好用，**请顺手点个 Star ★** 支持一下！
- 基于 [MIT License](LICENSE) 开源 · Copyright © 2026 **酷安 @雪糕 OVo**
