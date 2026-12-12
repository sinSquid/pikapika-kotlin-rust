# pikapika-kotlin-rust
pikapika-kotlin-rust

[Android 复刻实施方案](docs/Android复刻实施方案.md)定义页面行为、Pika 分类与配色、Jasmine 复用边界以及各阶段验收。

[Android 复刻路线图](docs/Android复刻路线图.md)记录当前进度、实施顺序、真机验收和整包交付条件。

[Android 首版功能清单](docs/首版功能清单.md)包含功能范围、原版源码依据、API 实测结果和真机验收场景。

[首版 API 移植清单](docs/首版API移植清单.md)列出请求、响应、实测范围及每项功能的本地职责。

[整包交付与验收](docs/Android整包交付与验收.md)列出第 5–10 步的实现、模拟器结果及发布前人工项。

## 构建 Android 应用

需要 JDK 17、Android SDK 36、NDK 28.2.13676358 和 Rust 工具链（见 `rust-toolchain.toml`）。设置 `ANDROID_HOME` 或在本机 `local.properties` 设置 `sdk.dir`，然后在项目根目录运行 `./gradlew :app:assembleDebug`。Gradle 会编译并打包 ARM64 Rust 核心。产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

安装到 ARM64 设备后打开「Pikapika」。登录后可从分类或搜索进入漫画详情，选择章节后可以逐页阅读、切章、选择画质，从详情或「历史」续读。应用使用 Android Keystore 加密保存会话 token，密码只用于登录。可按章批量下载，断网时从登录页或「书架」进入离线书架。

## Rust API

在 `core/` 运行 `cargo test --locked`。开发机联调入口为 `cargo run --locked --example verify`，从标准输入依次读取两行账号和密码，请通过关闭回显的终端或私有凭据提供器输入。默认只读。显式传入 `-- --toggle-favourite` 会写入账号收藏，验证程序选取未收藏作品，核对添加、取消后的详情和列表，并检查原状态是否恢复。
