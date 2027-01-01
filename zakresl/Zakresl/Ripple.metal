#include <metal_stdlib>
#include <SwiftUI/SwiftUI_Metal.h>
using namespace metal;

// A single wave of light running across the screenshot from `origin`.
[[ stitchable ]] half4 ripple(float2 position, SwiftUI::Layer layer, float2 origin, float time, float speed, float width, float strength) {
    float2 delta = position - origin;
    float dist = length(delta);
    float2 dir = dist > 0.001 ? delta / dist : float2(0);
    float x = (dist - time * speed) / width;
    float envelope = exp(-x * x) * exp(-time * 1.6);
    float2 from = position - dir * sin(x * 2.2) * envelope * strength;
    half4 color = layer.sample(from);
    half3 tint = mix(half3(0.35, 0.6, 1.0), half3(1.0, 0.5, 0.75), half(saturate(dist / 900.0)));
    color.rgb += tint * half(envelope * 0.28) * color.a;
    return color;
}
