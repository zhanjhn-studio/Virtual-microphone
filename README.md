# 虚拟麦克风 (Virtual Microphone)

把手机变成实时扩音器：对着麦克风说话，声音同步从当前声音设备（外放 / 耳机）播出，延迟约 35–50 ms。

## 简介

**虚拟麦克风**把手机变成实时扩音器：说话声从当前声音设备（外放 / 耳机）同步播出，延迟约 35–50 ms。

特点：
- 原生回环：AudioRecord → AudioTrack 底层直通，不经过浏览器，不压缩、不失真
- 降噪算法：90 Hz 高通 + 512 点 STFT 功率谱减法，配合 VAD 噪声跟踪与增益平滑，抑制环境底噪和「水声」，可一键关闭听原声
- 音效板：导入 mp3 / wav / m4a 等音频，随点随播，可与麦克风同时出声
- 0–300% 增益、实时电平表、媒体音量检测与一键调大
- 兼容 Android 7–14，覆盖安装保留数据

适用课堂扩音、会议发言、采访监听、耳机返听等场景。首次使用请授予麦克风权限，并保持应用在前台。

## 安装

下载 [`dist/voiceamp-1.2.apk`](dist/voiceamp-1.2.apk) 直接安装。同包名、同签名覆盖安装，权限与设置保留。

## 音效板

- 点「＋ 导入音频」，从系统文件选择器挑音频（支持多选），文件会复制到应用私有目录
- 列表里每项有 ▶ 播放 / ✕ 删除，可同时叠放多个音效
- 音效走独立 MediaPlayer 输出，与麦克风扩音混音，不占用降噪链路
- 「■ 全部停止」一键停掉所有音效

## 构建

依赖：JDK 17、Android SDK（`platforms;android-34`、`build-tools;34.0.0`）。

```bash
export ANDROID_HOME=/path/to/android-sdk
python3 build.py
```

产物：`voiceamp.apk`（debug 签名，可直接安装）。

清单以二进制 AXML 直接生成，不依赖 aapt2 —— 官方 build-tools 的 aapt2 只有 x86_64 版本，在 arm64 Linux 上无法运行。dex 由 `d8` 生成，签名由 `apksigner` 完成。

## 目录结构

```
src/com/dsh/voiceamp/MainActivity.java   # 全部逻辑：界面、音频回环、降噪
build.py                                 # javac → d8 → 二进制清单 → zip → 签名
dist/                                    # 已构建安装包
```

## 技术细节

- **回环链路**：`AudioRecord(MIC, 48 kHz, MONO, PCM16)` → 高通 → STFT 降噪 → 增益 → 限幅 → `AudioTrack(MODE_STREAM, USAGE_MEDIA)`；系统 AEC / NS / AGC 显式关闭，避免与扩音冲突
- **降噪**：512 点 FFT、Hann 窗 50% 重叠的 STFT；功率谱减法（过减因子 1.4，最小增益 −18 dB）；帧级噪声跟踪（VAD + 最小值统计）；频率 3 点、时间 50% 的增益平滑，抑制谱减常见的音乐噪声
- **保障**：实时电平表、媒体音量检测与一键调大、扬声器测试音；运行时钟屏常亮

## License

[MIT](LICENSE) © 2026 zhanjhn studio
