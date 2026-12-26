<div align="center">

# Galaxy WatchTweaks

**Galaxy Watch 7 星环/蜂窝桌面 · 多套开源图标包 · 5 场景按键/手腕手势映射 · 流光启幕亮/灭屏双向调速 · 云腕音乐适配**

![Device](https://img.shields.io/badge/Device-Galaxy%20Watch%207%20(SM--L300)-1428A0?style=flat-square)
![OS](https://img.shields.io/badge/Wear%20OS-Android%2016%20%2F%20SDK%2036-3DDC84?style=flat-square)
![Root](https://img.shields.io/badge/Support-KernelSU%20%2B%20LSPosed%201.11-5B6BFF?style=flat-square)
![Version](https://img.shields.io/badge/Watch-v2.9.9-5B6BFF?style=flat-square)
![Phone](https://img.shields.io/badge/Phone-v2.5.1-22D3EE?style=flat-square)
![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)

**作者：酷安 @雪糕 OVo**

<br>

<img src="docs/posters/GalaxyWatchTweaks-Poster-Phone.png" width="380" alt="Galaxy WatchTweaks Phone Poster"/>
&nbsp;&nbsp;
<img src="docs/posters/GalaxyWatchTweaks-Poster-Watch.png" width="460" alt="Galaxy WatchTweaks Watch Poster"/>

</div>

---

## 实机功能截图一览

> 所有公开截图均采用 **开源/内置纯净图标主题**（严格不含第三方 `orbit_isles` / 星屿图标包），设置首页个人三星账号名已脱敏为「三星账号」。

| 星环桌面 · 莫奈圆标 | 星环桌面 · 澎湃 Watch 5 | 悬浮弧形侧边栏 | 设置首页双入口 | 手势冲突决策弹窗 | 按键与系统引擎 |
| :---: | :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/wt_watch_starring_monet.png" width="130"/> | <img src="docs/screenshots/wt_watch_starring_hyperos.png" width="130"/> | <img src="docs/screenshots/wt_watch_sidebar.png" width="130"/> | <img src="docs/screenshots/watch_settings_both.png" width="130"/> | <img src="docs/screenshots/wt_watch_conflict.png" width="130"/> | <img src="docs/screenshots/wt_watch_launcher.png" width="130"/> |

| 桌面布局与图标设置 | 模块状态总览 | 手机端桌面与流光手动调速 |
| :---: | :---: | :---: |
| <img src="docs/screenshots/wt_watch_launcher_cfg.png" width="130"/> | <img src="docs/screenshots/wt_watch_home.png" width="130"/> | <img src="docs/screenshots/wt_phone_home.png" width="200"/> |

---

## v2.9.9 / v2.5.1 核心更新

1. **流光启幕 v3.2 重大修复**：
   - **彻底修复灭屏无动画**：仅挂接 `PhoneWindowManager.screenTurningOff`（绝不阻塞 `screenTurningOn`）并通过有界（`≤920ms`）、唤醒即中断的单次代理让灭屏收敛流光完整播完并无缝黑幕熄屏。
   - **移除「自动调节」开关，改为常驻手动调速**：默认放慢至 `1100ms`（可选范围 `450~2200ms`，手表提供 `650/850/1100/1400/1750/2100ms` 六档，手机端提供 `500~2200ms` 滑块 + 4 档快捷），预览同步读取你的手动时长。
   - **优化光环半径与缓动曲线**：收紧 `maxR`、加宽光环并改用更舒缓的 `pow(1.42)` 曲线，不再一闪而过。

---

## 模块核心功能详解

1. **星环 / 蜂窝桌面重构 + 多套图标包自由适配**
   - 一键接管上滑抽屉（纯净无横栏），可调聚合星环与蜂窝间距、长按拖拽换位、隐藏/自动补位、Dock 快捷栏。
   - **内置多套图标包**：`澎湃手表 Watch 5`、`苹果 iOS / watchOS`、`谷歌莫奈 Monet`、`系统原生`；支持 **手机端一键导入任意自定义 ZIP 图标包** 与 **单应用逐项覆写**。
2. **5 场景全维度物理按键 & 手腕手势映射**
   - 覆盖 `全局 / 表盘 / 息屏 / 通知 / 应用` 5 大场景，自由绑定 **上/下侧键（单击 / 双击 / 三击 / 长按）** 与 **硬件手腕手势（双指捏合 / 握拳 / 敲击 / 摇腕 / 摆腕 / 掌覆）**。
   - 内置单击延迟防误触与连击窗口调节，改绑即刻热同步生效。
3. **腕势 & 通用手势冲突智能仲裁**
   - 支持「优先系统手势」或「冲突时弹窗询问并同步推送手机端」，一键记忆 `以后都系统` / `以后都自定义`。
4. **悬浮弧形侧边栏（`AppDockActivity`）**
   - 无遮罩纯净豆荚贴边呼出，支持固定常用应用与任意系统活动入口，自动匹配主题图标并联动通用手势控制。
5. **流光启幕 v3.2 亮 / 灭屏双向动画**
   - 随实体唤醒键方向起光（上键 `0.28f` / 下键 `0.72f`），手动调节 `450~2200ms`，亮屏绽放与灭屏收敛丝滑同步。
6. **设置首页原生双入口 & 手机端远程管理**
   - 手表设置首页直达 `Galaxy WatchTweaks`（与 `Galaxy WatchBetter` 并排）；手机端蓝牙直连实时显示在线态与 LSPosed 激活态，支持滑块调速、ZIP 图标包推送与冲突决策闭环。

---

## 第三方音乐扩展 · 云腕音乐适配（已获得原作者同意）

- **手势与实时窗扩展**：在 WatchTweaks 内勾选 `com.cloudwrist.music` 即可通过手表系统手势与实时窗操控播放。
- **表圈滑动调音修改版（已获得原作者同意）**：同步提供修正表圈滑动音量方向的签名修改版，**无需 Root 直装即可使用**。
  - 雪糕云盘直链：`https://pan.xuegaogame.cn/d/雪糕/CloudWristMusic/CloudWristMusic-bezel-fixed-signed.apk`
  - GitHub Release 附件：[CloudWristMusic-bezel-fixed-signed.apk](../../releases/tag/v2.9.9)

---

## 测试环境

| 项目 | 配置 |
| :--- | :--- |
| **手表端** | Galaxy Watch 7 40mm 港版 (`SM-L300`) · Android 16 / SDK 36 (`armeabi-v7a`) · KernelSU + LSPosed 1.11.0 |
| **手机端** | Xiaomi 15 (`24129PN74C`) · Android 15/16 |
| **模块版本** | Watch `v2.9.9` (`vc38`) · Phone `v2.5.1` (`vc12`) |

---

## 下载与安装

- **GitHub Releases**：[前往 Releases 下载](../../releases)
- **雪糕云盘直链**：
  - 手表端 APK（公开纯净版）：`https://pan.xuegaogame.cn/d/雪糕/GalaxyWatchTweaks/GalaxyWatchTweaks-v2.9.9-public-release.apk`
  - 手机端 APK：`https://pan.xuegaogame.cn/d/雪糕/GalaxyWatchTweaks/GalaxyWatchTweaksPhone-v2.5.1-release.apk`
  - 云腕音乐修改版 APK（已获原作者同意）：`https://pan.xuegaogame.cn/d/雪糕/CloudWristMusic/CloudWristMusic-bezel-fixed-signed.apk`

---

## 反馈与免责声明

- **没有日志不要来反馈！** 提交 Issue 请务必附带：机型、系统版本、LSPosed / Root 版本、复现步骤与完整 `logcat` / LSPosed 日志。
- 本项目仅限学习交流，**请在下载后 24 小时内删除**；请勿二次打包售卖。
- 如果觉得好用，**请顺手点个 Star ★** 支持一下！
- 基于 [MIT License](LICENSE) 开源 · Copyright © 2026 **酷安 @雪糕 OVo**
