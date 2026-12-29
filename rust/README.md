# Frost in Rust

One Frost for the phone and the PC. Tabs, history, search, settings, every animation and everything
that is drawn come from the same code; each system only adds a thin layer.

| Folder | What it is |
| --- | --- |
| `frost` | The browser itself: state and interface, with no idea what system it runs on. The platform tells it things (`Event`) and gets orders (`Cmd`) and layers to show (`Frame`). |
| `windows` | Windows 10/11: the window, Direct3D 11, blur by the system's compositor, pages by WebView2, ad blocking with the `adblock` crate. |
| `phone` | Android: OpenGL ES, blur of its own, pages by Gecko. Gecko's interface exists in Java only, so `phone/app` keeps a small Kotlin side that owns the window and passes messages. |
| `shots` | Draws the interface without a screen, for looking at it and for checks. |

## Building

```sh
cargo test -p frost                              # anywhere
cargo run --release -p shots pictures            # anywhere: PNGs of every screen
cargo build --release -p frost-windows           # Windows: target/release/frost.exe
ANDROID_NDK_HOME=… ../gradlew -p .. :phone:assembleRelease   # Android, after `rustup target add aarch64-linux-android`
```

`frost.exe` runs from anywhere. Named `Frost-Setup.exe`, or started with `--install`, it copies itself to
`%LOCALAPPDATA%\Programs\Frost`, makes shortcuts and shows up among installed apps. It isn't signed,
so Windows warns about it the first time.

`windows/drive/drive.py` uses the real program with a real mouse and takes pictures; GitHub Actions runs it on every push.

Filter lists and uBlock Origin's scriptlets are downloaded when Frost runs; they are not part of this repository.
