# 参与 Chroma 开发

欢迎提交能复现的问题和聚焦于单个改动的拉取请求。中文或英文均可。先按 [构建说明](docs/BUILD.md) 安装独立的开发版，运行 `./tests/run.sh`。

## 反馈设备问题

请附上手机型号、Android 和系统版本、应用版本、焦段、画幅、保存格式、是否启用实时滤镜与虚化、复现步骤和实际表现。镜头选择异常时，请附上 **设置 → 镜头实况** 中的镜头 ID、实际焦距、请求尺寸和已保存尺寸。分享前请去除地理位置、序列号、个人路径和私密影像。

1. 用同一机位、同一画幅测试原色和滤镜，分别检查取景及成片。
2. 在 JPEG 下重新打开应用，切换滤镜，确认只保存 JPG。再选 JPEG + RAW，确认支持的镜头会另存 DNG。
3. 分别检查竖屏、左右横屏和方形取景。白框不得裁掉画面，字标应位于成片下方。
4. 打开自动主体追焦，测试主体进入、移动、离场以及轻点、手动对焦和手柄半按接管。请区分白框位置、合焦质量和快门延迟。
5. 性能报告请写明环境亮度、使用时间、镜头、温控状态和对照设置。设备不支持的功能请注明，避免把模拟器结果当成实机表现。

## 代码入口

Java 源码在 [src/dev/local/fieldcamera](src/dev/local/fieldcamera) 中。

| 模块 | 入口 |
| --- | --- |
| 拍摄界面与方向 | CameraActivity、CameraDesk、CameraStage、ProPanel |
| 镜头路由和 Camera2 会话 | CameraCatalog、LensOptics、CameraEngine、PortraitMode |
| 实时预览与滤镜库 | LivePreview、LookStrip、LookActivity、Cube、XmpPreset |
| 主体识别和追焦 | AutoTracker、SubjectDetector、SubjectFollower、TrackingOverlay |
| 后台保存、RAW 和水印 | SaveQueue、PhotoStore、RawDeveloper、PrintFrame、[native](native) |

请在提交说明中列出验证过的设备、测试命令和仍待验证的部分。请勿提交私钥、访问令牌、真实用户日志或未获授权的照片和预设。修改第三方依赖时同步更新校验值与授权记录。
