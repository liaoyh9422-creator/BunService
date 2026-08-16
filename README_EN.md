# BunService

[简体中文](README.md) | [English](README_EN.md)

BunService is a local MCP (Model Context Protocol) service and binary-analysis toolkit for Android. Built with Kotlin and Jetpack Compose, it provides on-device workflows for APK, DEX, Smali, and ELF/SO inspection, editing, decompilation, signing, and emulation.

## Highlights

- Run an MCP server directly on an Android device
- Browse, parse, search, extract, rebuild, and sign APK files
- DEX, Smali/Baksmali, and JADX decompilation workflows
- ELF/SO metadata, disassembly, strings, cross-references, and control-flow analysis
- ARM64 emulation and debugging helpers powered by Unidbg
- File workspaces, batch operations, logs, authentication, and tunnel settings
- Native Material 3 interface built with Jetpack Compose

## Technology

- Kotlin / Java 17
- Jetpack Compose / Material 3
- Ktor Server / Kotlinx Serialization
- OkHttp
- Unidbg, JADX, Smali, APKEditor, ARSCLib, DexKit, and Apksig
- Gradle Kotlin DSL

## Requirements

- Android SDK 36
- JDK 17
- Android Studio, AndroidIDE, or a compatible Gradle environment
- Minimum Android 9 (API 28)
- Current native target: `arm64-v8a`

## Build

```bash
git clone https://github.com/liaoyh9422-creator/BunService.git
cd BunService
./gradlew assembleDebug
```

The generated APK is normally available under:

```text
app/build/outputs/apk/debug/
```

## Security notice

This project includes file mutation, APK/DEX processing, network-server, and binary-analysis features. Only inspect targets you own or are authorized to analyze, and enable authentication before exposing the service publicly.

## Project status

BunService is in early development. APIs, tool parameters, and the user interface may change.

## Contributing

<<<<<<< HEAD
Issues and pull requests are welcome. Before submitting code, verify that the project builds and do not commit secrets, tokens, signing files, build outputs, or local configuration.
=======
Issues and pull requests are welcome. Before submitting code, verify that the project builds and do not commit secrets, tokens, signing files, build outputs, or local configuration.
>>>>>>> 3974978 (feat: initial BunService source release)
