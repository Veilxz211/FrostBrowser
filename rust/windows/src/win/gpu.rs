//! Draws what egui makes with Direct3D 11 onto a see-through surface.
use frost::egui::{self, ClippedPrimitive, TextureFilter, TextureId, epaint::{ImageData, ImageDelta, Primitive}};
use std::{collections::HashMap, mem::size_of};
use windows::{
    Win32::{
        Foundation::{HANDLE, HMODULE, RECT},
        Graphics::{
            Direct3D::{D3D_DRIVER_TYPE, D3D_DRIVER_TYPE_HARDWARE, D3D_DRIVER_TYPE_WARP, D3D_PRIMITIVE_TOPOLOGY_TRIANGLELIST, Fxc::D3DCompile, ID3DBlob},
            Direct3D11::*,
            Dxgi::{Common::*, *},
        },
    },
    core::{Interface, PCSTR, Result, s},
};

const SHADER: &str = r"
cbuffer C : register(b0) { float2 size; float2 pad; };
struct V { float4 p : SV_Position; float2 uv : TEXCOORD0; float4 c : COLOR0; };
V vs(float2 p : POSITION, float2 uv : TEXCOORD0, float4 c : COLOR0) {
  V o; o.p = float4(p.x * 2 / size.x - 1, 1 - p.y * 2 / size.y, 0, 1); o.uv = uv; o.c = c; return o;
}
Texture2D t : register(t0); SamplerState s : register(s0);
float4 ps(V i) : SV_Target {
  // a pinch of noise, too small to see, keeps wide soft colours from showing steps
  float n = frac(52.9829189 * frac(dot(i.p.xy, float2(0.06711056, 0.00583715)))) - 0.5;
  float4 c = i.c * t.Sample(s, i.uv);
  return c.a > 0 && c.a < 1 ? float4(clamp(c.rgb + n / 255, 0, 1), c.a) : c;
}
";

struct Tex { tex: ID3D11Texture2D, view: ID3D11ShaderResourceView, near: bool }

pub struct Gpu {
    dev: ID3D11Device,
    ctx: ID3D11DeviceContext,
    pub swap: IDXGISwapChain2,
    pub ready: HANDLE,
    target: Option<ID3D11RenderTargetView>,
    vs: ID3D11VertexShader, ps: ID3D11PixelShader, layout: ID3D11InputLayout,
    blend: ID3D11BlendState, smooth: ID3D11SamplerState, near: ID3D11SamplerState, raster: ID3D11RasterizerState,
    constants: ID3D11Buffer,
    vertices: Option<(ID3D11Buffer, usize)>, indices: Option<(ID3D11Buffer, usize)>,
    tex: HashMap<TextureId, Tex>,
    size: (u32, u32),
}

fn device(kind: D3D_DRIVER_TYPE) -> Result<(ID3D11Device, ID3D11DeviceContext)> {
    let (mut d, mut c) = (None, None);
    unsafe { D3D11CreateDevice(None::<&IDXGIAdapter>, kind, HMODULE::default(), D3D11_CREATE_DEVICE_BGRA_SUPPORT, None, D3D11_SDK_VERSION, Some(&mut d), None, Some(&mut c))?; }
    Ok((d.unwrap(), c.unwrap()))
}
fn compile(entry: PCSTR, model: PCSTR) -> Result<Vec<u8>> {
    let mut code: Option<ID3DBlob> = None;
    unsafe {
        D3DCompile(SHADER.as_ptr() as _, SHADER.len(), PCSTR::null(), None, None, entry, model, 0, 0, &mut code, None)?;
        let b = code.unwrap();
        Ok(std::slice::from_raw_parts(b.GetBufferPointer() as *const u8, b.GetBufferSize()).to_vec())
    }
}

impl Gpu {
    pub fn new(w: u32, h: u32) -> Result<Self> {
        let (dev, ctx) = device(D3D_DRIVER_TYPE_HARDWARE).or_else(|_| device(D3D_DRIVER_TYPE_WARP))?;
        unsafe {
            let factory: IDXGIFactory2 = dev.cast::<IDXGIDevice>()?.GetAdapter()?.GetParent()?;
            let size = (w.max(1), h.max(1));
            let swap: IDXGISwapChain2 = factory.CreateSwapChainForComposition(&dev, &DXGI_SWAP_CHAIN_DESC1 {
                Width: size.0, Height: size.1, Format: DXGI_FORMAT_B8G8R8A8_UNORM, SampleDesc: DXGI_SAMPLE_DESC { Count: 1, Quality: 0 },
                BufferUsage: DXGI_USAGE_RENDER_TARGET_OUTPUT, BufferCount: 2, Scaling: DXGI_SCALING_STRETCH, SwapEffect: DXGI_SWAP_EFFECT_FLIP_SEQUENTIAL,
                AlphaMode: DXGI_ALPHA_MODE_PREMULTIPLIED, Flags: DXGI_SWAP_CHAIN_FLAG_FRAME_LATENCY_WAITABLE_OBJECT.0 as u32, ..Default::default()
            }, None::<&IDXGIOutput>)?.cast()?;
            // one frame in the air at most, so what is under the finger stays there
            swap.SetMaximumFrameLatency(1)?;
            let ready = swap.GetFrameLatencyWaitableObject();

            let (vcode, pcode) = (compile(s!("vs"), s!("vs_4_0"))?, compile(s!("ps"), s!("ps_4_0"))?);
            let (mut vs, mut ps, mut layout, mut blend, mut smooth, mut near, mut raster, mut constants) = (None, None, None, None, None, None, None, None);
            dev.CreateVertexShader(&vcode, None, Some(&mut vs))?;
            dev.CreatePixelShader(&pcode, None, Some(&mut ps))?;
            let el = |name, format, at| D3D11_INPUT_ELEMENT_DESC { SemanticName: name, SemanticIndex: 0, Format: format, InputSlot: 0, AlignedByteOffset: at, InputSlotClass: D3D11_INPUT_PER_VERTEX_DATA, InstanceDataStepRate: 0 };
            dev.CreateInputLayout(&[el(s!("POSITION"), DXGI_FORMAT_R32G32_FLOAT, 0), el(s!("TEXCOORD"), DXGI_FORMAT_R32G32_FLOAT, 8), el(s!("COLOR"), DXGI_FORMAT_R8G8B8A8_UNORM, 16)], &vcode, Some(&mut layout))?;
            let mut b = D3D11_BLEND_DESC::default();
            b.RenderTarget[0] = D3D11_RENDER_TARGET_BLEND_DESC {
                BlendEnable: true.into(), SrcBlend: D3D11_BLEND_ONE, DestBlend: D3D11_BLEND_INV_SRC_ALPHA, BlendOp: D3D11_BLEND_OP_ADD,
                SrcBlendAlpha: D3D11_BLEND_ONE, DestBlendAlpha: D3D11_BLEND_INV_SRC_ALPHA, BlendOpAlpha: D3D11_BLEND_OP_ADD, RenderTargetWriteMask: D3D11_COLOR_WRITE_ENABLE_ALL.0 as u8,
            };
            dev.CreateBlendState(&b, Some(&mut blend))?;
            let mut sd = D3D11_SAMPLER_DESC { Filter: D3D11_FILTER_MIN_MAG_MIP_LINEAR, AddressU: D3D11_TEXTURE_ADDRESS_CLAMP, AddressV: D3D11_TEXTURE_ADDRESS_CLAMP, AddressW: D3D11_TEXTURE_ADDRESS_CLAMP, ComparisonFunc: D3D11_COMPARISON_NEVER, MaxLOD: f32::MAX, ..Default::default() };
            dev.CreateSamplerState(&sd, Some(&mut smooth))?;
            sd.Filter = D3D11_FILTER_MIN_MAG_MIP_POINT;
            dev.CreateSamplerState(&sd, Some(&mut near))?;
            dev.CreateRasterizerState(&D3D11_RASTERIZER_DESC { FillMode: D3D11_FILL_SOLID, CullMode: D3D11_CULL_NONE, ScissorEnable: true.into(), DepthClipEnable: true.into(), ..Default::default() }, Some(&mut raster))?;
            dev.CreateBuffer(&D3D11_BUFFER_DESC { ByteWidth: 16, Usage: D3D11_USAGE_DEFAULT, BindFlags: D3D11_BIND_CONSTANT_BUFFER.0 as u32, ..Default::default() }, None, Some(&mut constants))?;
            Ok(Gpu {
                dev, ctx, swap, ready, target: None, vs: vs.unwrap(), ps: ps.unwrap(), layout: layout.unwrap(), blend: blend.unwrap(), smooth: smooth.unwrap(), near: near.unwrap(), raster: raster.unwrap(), constants: constants.unwrap(),
                vertices: None, indices: None, tex: HashMap::new(), size,
            })
        }
    }

    pub fn resize(&mut self, w: u32, h: u32) -> Result<()> {
        if self.size == (w, h) || w == 0 || h == 0 { return Ok(()); }
        self.size = (w, h);
        unsafe {
            self.ctx.OMSetRenderTargets(None, None);
            self.target = None;
            self.swap.ResizeBuffers(2, w, h, DXGI_FORMAT_B8G8R8A8_UNORM, DXGI_SWAP_CHAIN_FLAG_FRAME_LATENCY_WAITABLE_OBJECT)
        }
    }

    pub fn upload(&mut self, id: TextureId, d: &ImageDelta) -> Result<()> {
        let ImageData::Color(img) = &d.image;
        let [w, h] = img.resolution();
        let px = img.pixels();
        let row = (w * 4) as u32;
        unsafe {
            if let (Some([x, y]), Some(t)) = (d.pos, self.tex.get(&id)) {
                let b = D3D11_BOX { left: x as u32, top: y as u32, front: 0, right: (x + w) as u32, bottom: (y + h) as u32, back: 1 };
                self.ctx.UpdateSubresource(&t.tex, 0, Some(&b), px.as_ptr() as _, row, 0);
                return Ok(());
            }
            let (mut tex, mut view) = (None, None);
            // shown much smaller than they are, these need smaller versions of themselves
            let soft = d.options.mipmap_mode.is_some();
            let desc = D3D11_TEXTURE2D_DESC { Width: w as u32, Height: h as u32, MipLevels: if soft { 0 } else { 1 }, ArraySize: 1, Format: DXGI_FORMAT_R8G8B8A8_UNORM, SampleDesc: DXGI_SAMPLE_DESC { Count: 1, Quality: 0 }, Usage: D3D11_USAGE_DEFAULT, BindFlags: (D3D11_BIND_SHADER_RESOURCE.0 | if soft { D3D11_BIND_RENDER_TARGET.0 } else { 0 }) as u32, MiscFlags: if soft { D3D11_RESOURCE_MISC_GENERATE_MIPS.0 as u32 } else { 0 }, ..Default::default() };
            let first = D3D11_SUBRESOURCE_DATA { pSysMem: px.as_ptr() as _, SysMemPitch: row, SysMemSlicePitch: 0 };
            self.dev.CreateTexture2D(&desc, (!soft).then_some(&first as *const _), Some(&mut tex))?;
            let tex: ID3D11Texture2D = tex.unwrap();
            self.dev.CreateShaderResourceView(&tex, None, Some(&mut view))?;
            if soft && let Some(v) = &view { self.ctx.UpdateSubresource(&tex, 0, None, px.as_ptr() as _, row, 0); self.ctx.GenerateMips(v); }
            self.tex.insert(id, Tex { tex, view: view.unwrap(), near: d.options.magnification == TextureFilter::Nearest });
        }
        Ok(())
    }
    pub fn free(&mut self, id: &TextureId) { self.tex.remove(id); }

    fn buffer(&self, bytes: usize, bind: D3D11_BIND_FLAG) -> Result<(ID3D11Buffer, usize)> {
        let size = bytes.next_power_of_two().max(1 << 16);
        let mut b = None;
        unsafe { self.dev.CreateBuffer(&D3D11_BUFFER_DESC { ByteWidth: size as u32, Usage: D3D11_USAGE_DYNAMIC, BindFlags: bind.0 as u32, CPUAccessFlags: D3D11_CPU_ACCESS_WRITE.0 as u32, ..Default::default() }, None, Some(&mut b))?; }
        Ok((b.unwrap(), size))
    }

    /// Draws one picture and shows it. An error means that the graphics card is gone.
    pub fn draw(&mut self, prims: &[ClippedPrimitive], scale: f32, wait: bool) -> Result<()> {
        unsafe {
            if self.target.is_none() {
                let back: ID3D11Texture2D = self.swap.GetBuffer(0)?;
                self.dev.CreateRenderTargetView(&back, None, Some(&mut self.target))?;
            }
            let (mut v, mut i) = (0, 0);
            for p in prims { if let Primitive::Mesh(m) = &p.primitive { v += m.vertices.len(); i += m.indices.len(); } }
            let (vb, ib) = (v * size_of::<egui::epaint::Vertex>(), i * 4);
            if self.vertices.as_ref().is_none_or(|b| b.1 < vb) { self.vertices = Some(self.buffer(vb, D3D11_BIND_VERTEX_BUFFER)?); }
            if self.indices.as_ref().is_none_or(|b| b.1 < ib) { self.indices = Some(self.buffer(ib, D3D11_BIND_INDEX_BUFFER)?); }
            let (vbuf, ibuf) = (&self.vertices.as_ref().unwrap().0, &self.indices.as_ref().unwrap().0);
            let c = &self.ctx;
            let (mut mv, mut mi) = (D3D11_MAPPED_SUBRESOURCE::default(), D3D11_MAPPED_SUBRESOURCE::default());
            c.Map(vbuf, 0, D3D11_MAP_WRITE_DISCARD, 0, Some(&mut mv))?;
            c.Map(ibuf, 0, D3D11_MAP_WRITE_DISCARD, 0, Some(&mut mi))?;
            let (mut pv, mut pi) = (mv.pData as *mut egui::epaint::Vertex, mi.pData as *mut u32);
            for p in prims { if let Primitive::Mesh(m) = &p.primitive {
                std::ptr::copy_nonoverlapping(m.vertices.as_ptr(), pv, m.vertices.len());
                std::ptr::copy_nonoverlapping(m.indices.as_ptr(), pi, m.indices.len());
                pv = pv.add(m.vertices.len());
                pi = pi.add(m.indices.len());
            } }
            c.Unmap(vbuf, 0);
            c.Unmap(ibuf, 0);

            let (w, h) = (self.size.0 as f32, self.size.1 as f32);
            let k = [w / scale, h / scale, 0.0, 0.0f32];
            c.UpdateSubresource(&self.constants, 0, None, k.as_ptr() as _, 0, 0);
            c.OMSetRenderTargets(Some(&[self.target.clone()]), None);
            c.ClearRenderTargetView(self.target.as_ref().unwrap(), &[0.0; 4]);
            c.RSSetViewports(Some(&[D3D11_VIEWPORT { Width: w, Height: h, MaxDepth: 1.0, ..Default::default() }]));
            c.RSSetState(&self.raster);
            c.OMSetBlendState(&self.blend, None, u32::MAX);
            c.IASetInputLayout(&self.layout);
            c.IASetPrimitiveTopology(D3D_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
            let (stride, zero) = (size_of::<egui::epaint::Vertex>() as u32, 0u32);
            c.IASetVertexBuffers(0, 1, Some(&Some(vbuf.clone())), Some(&stride), Some(&zero));
            c.IASetIndexBuffer(ibuf, DXGI_FORMAT_R32_UINT, 0);
            c.VSSetShader(&self.vs, None);
            c.PSSetShader(&self.ps, None);
            c.VSSetConstantBuffers(0, Some(&[Some(self.constants.clone())]));
            let (mut v0, mut i0) = (0, 0);
            for p in prims {
                let Primitive::Mesh(m) = &p.primitive else { continue };
                let r = p.clip_rect;
                let r = RECT { left: (r.left() * scale).round().clamp(0.0, w) as i32, top: (r.top() * scale).round().clamp(0.0, h) as i32, right: (r.right() * scale).round().clamp(0.0, w) as i32, bottom: (r.bottom() * scale).round().clamp(0.0, h) as i32 };
                if r.right > r.left && r.bottom > r.top && let Some(t) = self.tex.get(&m.texture_id) {
                    c.RSSetScissorRects(Some(&[r]));
                    c.PSSetShaderResources(0, Some(&[Some(t.view.clone())]));
                    c.PSSetSamplers(0, Some(&[Some(if t.near { self.near.clone() } else { self.smooth.clone() })]));
                    c.DrawIndexed(m.indices.len() as u32, i0, v0);
                }
                v0 += m.vertices.len() as i32;
                i0 += m.indices.len() as u32;
            }
            self.swap.Present(wait as u32, DXGI_PRESENT(0)).ok()
        }
    }
}
