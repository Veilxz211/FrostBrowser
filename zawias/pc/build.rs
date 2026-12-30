fn main() {
    println!("cargo:rerun-if-changed=zawias.ico");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("windows") {
        let mut r = winresource::WindowsResource::new();
        r.set_icon_with_id("zawias.ico", "1").set("ProductName", "Zawias").set("FileDescription", "Zawias").set_language(0x0415);
        r.compile().expect("zasoby Windows");
    }
}
