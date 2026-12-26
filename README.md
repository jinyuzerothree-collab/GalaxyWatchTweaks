<div align="center">

# Galaxy WatchTweaks

**Galaxy Watch 7 星环/蜂窝桌面重构 · 腕势冲突智能仲裁 · 按键重映射 · 流光启幕唤醒动画 · 双端联动模块**

![Device](https://img.shields.io/badge/Device-Galaxy%20Watch%207%20(SM--L300)-1428A0?style=flat-square)
![OS](https://img.shields.io/badge/Wear%20OS-Android%2016%20%2F%20SDK%2036-3DDC84?style=flat-square)
![Root](https://img.shields.io/badge/Support-KernelSU%20%2B%20LSPosed%201.11-5B6BFF?style=flat-square)
![Version](https://img.shields.io/badge/Watch-v2.9.8-5B6BFF?style=flat-square)
![Phone](https://img.shields.io/badge/Phone-v2.5.0-22D3EE?style=flat-square)
![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)

**作者：酷安 @雪糕 OVo**

<br>

<img src="docs/posters/GalaxyWatchTweaks-Poster-Phone.png" width="420" alt="Galaxy WatchTweaks Phone Poster"/>
&nbsp;&nbsp;
<img src="docs/posters/GalaxyWatchTweaks-Poster-Watch.png" width="420" alt="Galaxy WatchTweaks Watch Poster"/>

</div>

---

## 核心功能

1. **星环 / 蜂窝桌面重构**
   - 可调聚合星环与蜂窝网格间距，支持长按拖拽换位、隐藏/自动补位、上滑应用列表、快捷 Dock 栏与多主题图标适配。
2. **按键与系统引擎**
   - 自由重映射实体侧键单击 / 双击 / 长按动作，一键直达常用应用与系统快捷操作。
3. **腕势 & 通用手势冲突智能策略**
   - 区分全局、表盘、息屏等场景，支持「优先系统手势」及「冲突时推送手机端询问用户」。
4. **流光启幕唤醒动画**
   - 支持按唤醒按键方向起光的流光亮屏特效，内置实时预览与速度调节。
5. **侧边栏 & 第三方音乐手势扩展**
   - 快捷侧边栏支持应用与系统活动入口并自动匹配图标主题；扩展系统手势与实时窗对第三方音乐播放器（含云腕音乐等）的控制。
6. **设置首页原生注入 & 手机端远程管理**
   - 手表设置首页直达模块主页；手机端实时显示手表在线状态与 LSPosed 激活态，支持配置同步、远程测试与冲突决策弹窗响应。

> **说明**：公开发布版（源码与 APK）已严格剔除第三方图标包资源（`orbit_isles`），仅保留开源纯净内容。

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
- 安装步骤：
  1. 分别安装手表端与手机端 APK；
  2. 在 LSPosed 管理器中启用模块并勾选系统框架、SystemUI、桌面、设置及目标应用作用域；
  3. 重启手表生效。

---

## 目录结构

```
GalaxyWatchTweaks/
├── watch/              # 手表端 LSPosed 模块源码 (dev.watchtweaks，不含第三方图标包)
├── phone/              # 手机端联动 App 源码 (dev.watchtweaks.phone)
├── docs/posters/       # 手机版与手表版宣传海报
└── docs/screenshots/   # 实机脱敏截图
```

---

## 反馈与免责声明

- **没有日志不要来反馈！** 提交 Issue 请务必附带：机型、系统版本、LSPosed / Root 版本、复现步骤与完整 `logcat` / LSPosed 日志。
- 本项目仅限学习交流，**请在下载后 24 小时内删除**；请勿二次打包售卖。
- 如果觉得好用，**请顺手点个 Star ★** 支持一下！
- 基于 [MIT License](LICENSE) 开源 · Copyright © 2026 **酷安 @雪糕 OVo**
