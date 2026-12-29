package app.frost.phone

/** The Rust side: it keeps the tabs, decides everything and draws every picture. */
object Native {
    init { System.loadLibrary("frost_phone") }

    @JvmStatic external fun start(dir: String, version: String, polish: Boolean, clock: Int, fonts: Array<String>)
    @JvmStatic external fun surface(): Boolean
    @JvmStatic external fun page(id: Int, tex: Int, turn: FloatArray)
    @JvmStatic external fun frame(w: Int, h: Int, scale: Float, top: Float, bottom: Float, dark: Boolean): String?
    @JvmStatic external fun takes(x: Float, y: Float): Boolean
    @JvmStatic external fun touch(what: Int, x: Float, y: Float)
    @JvmStatic external fun event(json: String)
    @JvmStatic external fun icon(id: Int, url: String, w: Int, h: Int, rgba: ByteArray)
    @JvmStatic external fun write(what: Int, text: String, n: Int)
    @JvmStatic external fun paste(text: String)
    @JvmStatic external fun back(): Boolean
    @JvmStatic external fun open(url: String)
    @JvmStatic external fun save()
    @JvmStatic external fun prefs(): String
}
