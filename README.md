<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="artwork/marks/Chroma-Light.svg">
    <img alt="Chroma" width="235" src="artwork/marks/Chroma-Ink.svg">
  </picture>
</p>
<p align="center"><strong>一台可以带上自己预设的 Android 相机</strong></p>
<p align="center">
  <a href="https://github.com/hyleepp/chroma-camera/releases/download/v0.56/Chroma-0.56.apk">下载 0.56 测试版 APK</a> ·
  <a href="https://github.com/hyleepp/chroma-camera/releases/tag/v0.56">版本说明与校验</a> ·
  <a href="docs/BUILD.md">从源码构建</a> ·
  <a href="https://github.com/hyleepp/chroma-camera/issues">反馈问题</a>
</p>

![Chroma 的竖屏与横屏方形取景、镜头刻度和白框成片](docs/chroma.jpg)

*界面截图来自 0.56 模拟器，使用内置样片演示构图和白框。图中焦段和像素来自模拟器。*

Chroma 面向喜欢自己调色的摄影者。你可以把常用的 CUBE 或 XMP 带到取景器里，直接拍一张调好色的 JPEG，也可以同时留下 DNG。取景框外的焦段按钮用毫米标记，曝光和对焦参数用刻度尺调整。

**Android 11+ · Camera2 · 中文界面 · 首个公开测试版**
主要围绕小米 17 Ultra 徕卡版及摄影手柄开发。其他 Android 机型可以试用，镜头、可用像素、手柄事件和人像扩展以设备实际开放的能力为准。

## 拍第一张照片

1. 安装上方 APK，允许使用相机。点顶部的 **JPEG** 可以切换保存格式。下次打开仍沿用你的选择，换滤镜也不会自动打开 RAW。
2. 长按 **滤镜** 进入滤镜库，导入自己的 `.cube` 或 `.xmp`。先用风景、人像、静物试色，再点 **用于拍摄**。也可以从文件管理器分享文件到 Chroma。
3. 轻点画面选焦。打开 **设置 → 对焦 → 自动主体追焦**，可以用白框跟随人物或宠物。启用追焦或人脸优先后，双击可指定目标。
4. 点左上角彩色 C 旁的相框按钮开启白框水印。白边向外扩展，照片内容保持原来的尺寸。原画面是 1:1 时，带有底部留白的文件会稍高一些。

照片保存在 `DCIM/Chroma/`。左下角的画册支持滑动浏览和缩放。

## 调色和保存

| 拍摄方式 | JPEG 从哪里来 | DNG |
| --- | --- | --- |
| 原色或 CUBE | 使用相机返回的 JPEG，按需裁切、应用色表或加白框 | 选择 JPEG + RAW 且设备支持时另存 |
| XMP · JPEG | 使用从预设编译的 33³ 色表处理相机 JPEG | 不保存 |
| XMP · JPEG + RAW | 在后台用 LibRaw 显影，使用 65³ 色表生成 JPEG | 保留原件 |
| 系统人像虚化 | 由厂商扩展输出 JPEG，再按需处理 | 虚化期间只保存 JPEG |

Chroma 实现了部分 XMP 全局调整、点曲线和内嵌 RGBTable。滤镜库的 **调整 → 诊断** 会列出已识别和未应用的项目。不同显影引擎的色彩和亮度可能不同。RAW 显影失败时，应用会尝试保留 DNG 并用相机 JPEG 完成调色，实际结果以 **设置 → 镜头实况** 为准。

## 控制与兼容性

- **机身环和手柄**　可设置机身环功能、旋转方向和手柄拨轮。展开专业参数时，机身环临时控制当前参数。手柄快门若唤起系统相机，可在系统中关闭摄影手柄快捷启动。
- **取景**　支持构图线、直方图、原幅、4:3、3:2、16:9 和 1:1。60 fps 是优先目标，实际帧率受镜头、光线、输出组合和温控影响。
- **对焦**　自动主体追焦默认关闭。模型在本机对缩小的取景画面做分析，只在镜头支持连续区域对焦时启用。白框表示所选目标，合焦情况仍受镜头和现场光线影响。
- **隐私**　应用清单未申请联网权限。预设和模型在本地处理，照片写入系统媒体库。系统相册同步、云端文件提供方以及主动分享的行为由各自应用管理。

## 开发

Chroma 使用 Java、Camera2、OpenGL ES 和 C++。项目通过 Android SDK 和 NDK 直接构建。准备好 [工具链](docs/BUILD.md) 后运行以下命令。

```sh
./build.sh
./tests/run.sh
adb install -r build/debug/Chroma-debug.apk
```

开发版使用独立的 `dev.local.fieldcamera.debug` 包名，可以与发布版并存。两者都能把照片写到同一个相册目录。

- [构建、签名与核对发布包](docs/BUILD.md)
- [源码导览和贡献指南](CONTRIBUTING.md)
- [第三方代码、字体、模型和照片](THIRD_PARTY.md)

Chroma 的原创代码按 [Apache License 2.0](LICENSE) 提供。第三方材料沿用各自许可。本项目独立开发，与小米、徕卡或 Adobe 无官方隶属关系。

## English

Chroma is an Android 11+ camera with a Chinese interface. Import CUBE or supported XMP presets, preview color in the viewfinder, and shoot JPEG or JPEG + DNG. The optional on-device subject tracker follows people and pets on cameras with continuous AF regions. Camera features vary by device. [Download the public beta](https://github.com/hyleepp/chroma-camera/releases/tag/v0.56) or [build from source](docs/BUILD.md).
