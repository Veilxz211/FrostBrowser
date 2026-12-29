package app.frost.browser.ui

import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import app.frost.browser.R
import kotlin.math.abs

/**
 * See-through pages. The engine always paints a page on a solid ground, so the ground is taken out
 * again here: whatever has the page's own background colour lets the wallpaper through, words and
 * pictures stay as they are, and what lies in between (the soft edges of letters) is parted cleanly.
 */
object ClearPage {
    /** Android 13 is the first that can do this. */
    val supported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    private const val PARTING = """
        uniform shader page;
        uniform float3 ground;
        uniform float keep;
        uniform float reach;
        float bare(float2 at) { half4 p = page.eval(at); return 1.0 - smoothstep(0.03, 0.12, distance(float3(p.rgb), ground * p.a)); }
        float around(float2 at, float n) { float r = reach * n; return bare(at + float2(r, 0.0)) + bare(at - float2(r, 0.0)) + bare(at + float2(0.0, r)) + bare(at - float2(0.0, r)); }
        float open(float2 at, float2 d) { return bare(at + d) * bare(at + d * 0.5); }
        half4 main(float2 at) {
            half4 q = page.eval(at);
            float3 p = float3(q.rgb), g = ground * q.a;
            // the least ink on this ground that gives such a colour: the soft edge of a letter is part ink, part ground
            float3 ink = max((p - g) / max(q.a - g, 0.004), (g - p) / max(g, 0.004));
            float gone = (1.0 - keep) * (1.0 - clamp(max(ink.r, max(ink.g, ink.b)), 0.0, 1.0));
            if (gone > 0.004) {
                // ink next to bare ground is the edge of a letter; further in it is a button or a picture, which stay whole
                if (bare(at) < 1.0) gone *= max(max(bare(at + float2(1.6, 0.0)), bare(at - float2(1.6, 0.0))), max(bare(at + float2(0.0, 1.6)), bare(at - float2(0.0, 1.6))));
                // white words on a coloured button have the ground's colour as well, but little ground about them
                if (gone > 0.004) {
                    float near = around(at, 2.0) + around(at, 4.0);
                    if (near < 6.0) {
                        float share = smoothstep(7.0, 9.6, near + around(at, 1.0) + around(at, 3.0) + around(at, 5.0) + around(at, 6.0));
                        // right by the edge of something: a whole side of it is bare
                        if (share < 1.0) {
                            float r = reach, d = r * 0.7;
                            float e = open(at, float2(r, 0.0)), w = open(at, float2(-r, 0.0)), n = open(at, float2(0.0, -r)), s = open(at, float2(0.0, r));
                            float ne = open(at, float2(d, -d)), nw = open(at, float2(-d, -d)), se = open(at, float2(d, d)), sw = open(at, float2(-d, d));
                            float side = max(max(max(nw * n * ne, ne * e * se), max(se * s * sw, sw * w * nw)), max(max(n * ne * e, e * se * s), max(s * sw * w, w * nw * n)));
                            share = max(share, side);
                        }
                        gone *= share;
                    }
                }
            }
            return half4(half3(clamp(p - g * gone, 0.0, 1.0 - gone)), q.a * (1.0 - gone));
        }"""

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private class Parting {
        val shader = RuntimeShader(PARTING)
        var ground = Color.Unspecified
        var glass = -1f
        var effect: androidx.compose.ui.graphics.RenderEffect? = null
    }

    /** Remembers the last effect: it is only built anew when the colour or the amount has changed. */
    class Lens {
        private var parting: Any? = null

        /** [glass] 0 = solid, 1 = nothing of the ground is left; [reach] is the step (px) in which it looks for more ground around a spot. */
        fun of(ground: Color?, glass: Float, reach: Float): androidx.compose.ui.graphics.RenderEffect? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || ground == null || glass < 0.005f) return null
            val l = parting as? Parting ?: Parting().also { parting = it }
            if (l.ground != ground || l.glass != glass || l.effect == null) {
                l.ground = ground; l.glass = glass
                l.shader.setFloatUniform("ground", ground.red, ground.green, ground.blue)
                l.shader.setFloatUniform("keep", 1f - glass)
                l.shader.setFloatUniform("reach", reach)
                l.effect = RenderEffect.createRuntimeShaderEffect(l.shader, "page").asComposeRenderEffect()
            }
            return l.effect
        }
    }

    /**
     * The colour most of the page is painted on, or null when there is none to speak of (a photo, a map).
     * [was] is kept while a fair part of the page still has it, so that it does not flip to and fro.
     */
    fun groundOf(bmp: Bitmap, was: Color?): Color? {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        if (px.isEmpty()) return was
        fun share(c: Int) = px.count { abs((it shr 16 and 255) - (c shr 16 and 255)) + abs((it shr 8 and 255) - (c shr 8 and 255)) + abs((it and 255) - (c and 255)) < 18 } / px.size.toFloat()
        if (was != null && share(Color(was.red, was.green, was.blue).let { android.graphics.Color.rgb((it.red * 255 + .5f).toInt(), (it.green * 255 + .5f).toInt(), (it.blue * 255 + .5f).toInt()) }) > 0.3f) return was
        val top = px.asIterable().groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(6).maxByOrNull { share(it.key) } ?: return null
        return if (share(top.key) > 0.22f) Color(top.key or (0xFF shl 24)) else null
    }

    /** Lets the phone's wallpaper show wherever the window paints nothing, softened by [blur] pixels. */
    fun window(window: Window, on: Boolean, blur: Int) {
        val lp = window.attributes
        val shows = lp.flags and WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER != 0
        if (on != shows) {
            if (on) {
                window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                window.setBackgroundDrawableResource(R.color.window)
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val radius = if (on) blur else 0
        if (window.attributes.blurBehindRadius == radius) return
        if (radius > 0) window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND) else window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.attributes = window.attributes.apply { blurBehindRadius = radius }
    }
}
