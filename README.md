# BunService

[简体中文](README.md) | [English](README_EN.md)

BunService 是一款面向 Android 的本地 MCP（Model Context Protocol）服务与二进制分析工具箱。它使用 Kotlin 和 Jetpack Compose 构建，可在 Android 设备上提供 APK、DEX、Smali、ELF/SO 分析、编辑、反编译、签名及模拟执行能力。

## 功能亮点

- 在 Android 设备上运行 MCP 服务
- APK 浏览、解析、搜索、解包、回编与签名
- DEX、Smali/Baksmali 与 JADX 反编译工作流
- ELF/SO 信息、反汇编、字符串、交叉引用与控制流分析
- 基于 Unidbg 的 ARM64 模拟执行与调试辅助
- 文件工作区、批处理、日志、鉴权及隧道配置
- 使用 Material 3 与 Jetpack Compose 构建的原生界面

## 技术栈

- Kotlin / Java 17
- Jetpack Compose / Material 3
- Ktor Server / Kotlinx Serialization
- OkHttp
- Unidbg、JADX、Smali、APKEditor、ARSCLib、DexKit、Apksig
- Gradle Kotlin DSL

## 构建要求

- Android SDK 36
- JDK 17
- Android Studio、AndroidIDE 或兼容 Gradle 环境
- 最低 Android 9（API 28）
- 当前原生目标：`arm64-v8a`

## 构建

```bash
git clone https://github.com/liaoyh9422-creator/BunService.git
cd BunService
./gradlew assembleDebug
```

生成的 APK 通常位于：

```text
app/build/outputs/apk/debug/
```

## 安全提示

本项目包含文件修改、APK/DEX 处理、网络服务和二进制分析能力。请仅分析你拥有或获准分析的目标，并在启用公网访问时配置鉴权。

## 项目状态

项目处于早期开发阶段，API、工具参数和界面可能发生变化。

## 贡献

<<<<<<< HEAD
欢迎提交 Issue 和 Pull Request。提交代码前请确保项目能够正常构建，并避免提交密钥、令牌、签名文件、构建产物或本地配置。
=======
欢迎提交 Issue 和 Pull Request。提交代码前请确保项目能够正常构建，并避免提交密钥、令牌、签名文件、构建产物或本地配置。
>>>>>>> 3974978 (feat: initial BunService source release)
