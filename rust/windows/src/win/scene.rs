//! The layers of the window, put together by Windows itself: a colour, the pages, the blur, and the
//! interface on top. Moving a page this way costs nothing, so it keeps up with the hand.
use frost::{FrostRect, PageLayer, egui::Color32};
use std::collections::HashMap;
use windows::{
    Foundation::{IPropertyValue, PropertyValue},
    Graphics::Effects::{IGraphicsEffect, IGraphicsEffect_Impl, IGraphicsEffectSource, IGraphicsEffectSource_Impl},
    System::DispatcherQueueController,
    UI::{Color, Composition::{Desktop::DesktopWindowTarget, *}},
    Win32::{
        Foundation::{E_INVALIDARG, HWND},
        Graphics::{Direct2D::{CLSID_D2D1GaussianBlur, Common::D2D1_BORDER_MODE_HARD}, Dxgi::IDXGISwapChain2},
        System::WinRT::{
            Composition::{ICompositorDesktopInterop, ICompositorInterop}, CreateDispatcherQueueController, DQTAT_COM_STA, DQTYPE_THREAD_CURRENT, DispatcherQueueOptions,
            Graphics::Direct2D::{GRAPHICS_EFFECT_PROPERTY_MAPPING, GRAPHICS_EFFECT_PROPERTY_MAPPING_DIRECT, IGraphicsEffectD2D1Interop, IGraphicsEffectD2D1Interop_Impl},
        },
    },
    core::{GUID, HSTRING, Interface, PCWSTR, Result, implement, h},
};
use windows_numerics::{Vector2, Vector3};

/// A Gaussian blur described to the compositor.
#[implement(IGraphicsEffect, IGraphicsEffectSource, IGraphicsEffectD2D1Interop)]
struct Blur { amount: f32, source: IGraphicsEffectSource }
impl IGraphicsEffectSource_Impl for Blur_Impl {}
impl IGraphicsEffect_Impl for Blur_Impl {
    fn Name(&self) -> Result<HSTRING> { Ok(h!("Blur").clone()) }
    fn SetName(&self, _: &HSTRING) -> Result<()> { Ok(()) }
}
impl IGraphicsEffectD2D1Interop_Impl for Blur_Impl {
    fn GetEffectId(&self) -> Result<GUID> { Ok(CLSID_D2D1GaussianBlur) }
    fn GetNamedPropertyMapping(&self, name: &PCWSTR, index: *mut u32, mapping: *mut GRAPHICS_EFFECT_PROPERTY_MAPPING) -> Result<()> {
        let i = match unsafe { name.to_string() }.unwrap_or_default().as_str() { "BlurAmount" => 0, "Optimization" => 1, "BorderMode" => 2, _ => return Err(E_INVALIDARG.into()) };
        unsafe { *index = i; *mapping = GRAPHICS_EFFECT_PROPERTY_MAPPING_DIRECT; }
        Ok(())
    }
    fn GetPropertyCount(&self) -> Result<u32> { Ok(3) }
    fn GetProperty(&self, index: u32) -> Result<IPropertyValue> {
        match index {
            0 => PropertyValue::CreateSingle(self.amount),
            1 => PropertyValue::CreateUInt32(1),
            2 => PropertyValue::CreateUInt32(D2D1_BORDER_MODE_HARD.0 as u32),
            _ => return Err(E_INVALIDARG.into()),
        }?.cast()
    }
    fn GetSource(&self, _: u32) -> Result<IGraphicsEffectSource> { Ok(self.source.clone()) }
    fn GetSourceCount(&self) -> Result<u32> { Ok(1) }
}

/// Something with round corners. Windows smooths the corners of a rectangle; those of any other shape, which
/// is all that older versions know, are made of steps.
enum Round { Smooth(RectangleClip), Steps(CompositionRoundedRectangleGeometry, CompositionGeometricClip) }
impl Round {
    fn new(c: &Compositor) -> Result<Self> {
        if way() != 4 && let Ok(r) = c.CreateRectangleClip() { return Ok(Round::Smooth(r)); }
        let geo = c.CreateRoundedRectangleGeometry()?;
        let clip = c.CreateGeometricClipWithGeometry(&geo)?;
        Ok(Round::Steps(geo, clip))
    }
    fn clip(&self) -> Result<CompositionClip> { match self { Round::Smooth(r) => r.cast(), Round::Steps(_, c) => c.cast() } }
    fn set(&self, w: f32, h: f32, r: f32) -> Result<()> {
        let r = Vector2::new(r, r);
        match self {
            Round::Smooth(c) => { c.SetRight(w)?; c.SetBottom(h)?; c.SetTopLeftRadius(r)?; c.SetTopRightRadius(r)?; c.SetBottomLeftRadius(r)?; c.SetBottomRightRadius(r) }
            Round::Steps(geo, _) => { geo.SetSize(Vector2::new(w, h))?; geo.SetCornerRadius(r) }
        }
    }
}
fn way() -> u32 { std::env::var("FROST_CLIP").ok().and_then(|v| v.parse().ok()).unwrap_or(0) }

/// A page and its own colour underneath, for when the page itself is see-through.
pub struct PageVisual { visual: ContainerVisual, pub inner: ContainerVisual, ground: SpriteVisual, paint: CompositionColorBrush, round: Round, was: Option<(PageLayer, f32)> }

pub struct Scene {
    c: Compositor,
    base: CompositionColorBrush,
    /// What is behind the window, blurred.
    behind: SpriteVisual,
    under: ContainerVisual,
    blurs: ContainerVisual,
    ui: SpriteVisual,
    blur: CompositionEffectFactory,
    amount: f32,
    pool: Vec<(SpriteVisual, Round)>,
    order: Vec<u32>,
    _root: ContainerVisual,
    _target: DesktopWindowTarget,
    _queue: DispatcherQueueController,
}

fn color(c: Color32) -> Color { Color { A: 255, R: c.r(), G: c.g(), B: c.b() } }
fn fill(v: &Visual) -> Result<()> { v.SetRelativeSizeAdjustment(Vector2::new(1.0, 1.0)) }

impl Scene {
    pub fn new(hwnd: HWND, swap: &IDXGISwapChain2, scale: f32) -> Result<Self> {
        unsafe {
            let queue = CreateDispatcherQueueController(DispatcherQueueOptions { dwSize: size_of::<DispatcherQueueOptions>() as u32, threadType: DQTYPE_THREAD_CURRENT, apartmentType: DQTAT_COM_STA })?;
            let c = Compositor::new()?;
            let target = c.cast::<ICompositorDesktopInterop>()?.CreateDesktopWindowTarget(hwnd, false)?;
            let root = c.CreateContainerVisual()?;
            fill(&root.cast()?)?;
            let base = c.CreateColorBrushWithColor(color(Color32::BLACK))?;
            let floor = c.CreateSpriteVisual()?;
            floor.SetBrush(&base)?;
            fill(&floor.cast()?)?;
            let (under, blurs) = (c.CreateContainerVisual()?, c.CreateContainerVisual()?);
            fill(&under.cast()?)?;
            fill(&blurs.cast()?)?;
            let surface = c.cast::<ICompositorInterop>()?.CreateCompositionSurfaceForSwapChain(swap)?;
            let brush = c.CreateSurfaceBrushWithSurface(&surface)?;
            brush.SetStretch(CompositionStretch::None)?;
            brush.SetHorizontalAlignmentRatio(0.0)?;
            brush.SetVerticalAlignmentRatio(0.0)?;
            let ui = c.CreateSpriteVisual()?;
            ui.SetBrush(&brush)?;
            fill(&ui.cast()?)?;
            let behind = c.CreateSpriteVisual()?;
            fill(&behind.cast()?)?;
            behind.SetIsVisible(false)?;
            let kids = root.Children()?;
            kids.InsertAtTop(&behind)?;
            kids.InsertAtTop(&floor)?;
            kids.InsertAtTop(&under)?;
            kids.InsertAtTop(&blurs)?;
            kids.InsertAtTop(&ui)?;
            target.SetRoot(&root)?;
            let blur = Self::factory(&c, 24.0 * scale)?;
            Ok(Scene { c, base, behind, under, blurs, ui, blur, amount: 24.0 * scale, pool: vec![], order: vec![], _root: root, _target: target, _queue: queue })
        }
    }
    fn factory(c: &Compositor, amount: f32) -> Result<CompositionEffectFactory> {
        let source: IGraphicsEffectSource = CompositionEffectSourceParameter::Create(h!("backdrop"))?.cast()?;
        let e: IGraphicsEffect = Blur { amount, source }.into();
        c.CreateEffectFactory(&e)
    }
    /// How soft everything behind something is, in pixels.
    pub fn soften(&mut self, amount: f32) -> Result<()> {
        if (self.amount - amount).abs() < 0.2 { return Ok(()); }
        self.amount = amount;
        self.blur = Self::factory(&self.c, amount)?;
        self.blurs.Children()?.RemoveAll()?;
        self.pool.clear();
        self.behind.SetBrush(None::<&CompositionBrush>)?;
        Ok(())
    }

    pub fn page(&self) -> Result<PageVisual> {
        let visual: ContainerVisual = if matches!(way(), 3 | 4) { self.c.CreateLayerVisual()?.cast()? } else { self.c.CreateContainerVisual()? };
        let round = Round::new(&self.c)?;
        visual.SetClip(&round.clip()?)?;
        // otherwise the round corners are made of steps
        if way() != 1 { visual.SetBorderMode(CompositionBorderMode::Soft)?; }
        let (inner, ground) = (self.c.CreateContainerVisual()?, self.c.CreateSpriteVisual()?);
        let paint = self.c.CreateColorBrushWithColor(color(Color32::BLACK))?;
        if way() != 2 { inner.SetBorderMode(CompositionBorderMode::Hard)?; }
        ground.SetBrush(&paint)?;
        ground.SetIsVisible(false)?;
        fill(&ground.cast()?)?;
        fill(&inner.cast()?)?;
        visual.Children()?.InsertAtTop(&ground)?;
        visual.Children()?.InsertAtTop(&inner)?;
        Ok(PageVisual { visual, inner, ground, paint, round, was: None })
    }
    pub fn drop_page(&mut self, id: u32, p: &PageVisual) { if self.order.contains(&id) { self.order.retain(|o| *o != id); let _ = self.under.Children().and_then(|k| k.Remove(&p.visual)); } }

    /// Puts everything where it is in this picture.
    pub fn arrange<'a>(&mut self, base: Color32, veil: f32, layers: &[PageLayer], area: (f32, f32), frosts: &[FrostRect], scale: f32, pages: &mut HashMap<u32, &'a mut PageVisual>) -> Result<()> {
        if veil < 1.0 && self.behind.Brush().is_err() {
            let brush = self.blur.CreateBrush()?;
            brush.SetSourceParameter(h!("backdrop"), &self.c.CreateHostBackdropBrush()?)?;
            self.behind.SetBrush(&brush)?;
        }
        self.behind.SetIsVisible(veil < 1.0)?;
        self.base.SetColor(Color { A: (veil * 255.0) as u8, ..color(base) })?;
        let shown: Vec<u32> = layers.iter().map(|l| l.id).filter(|id| pages.contains_key(id)).collect();
        if shown != self.order {
            let kids = self.under.Children()?;
            kids.RemoveAll()?;
            for id in &shown { kids.InsertAtTop(&pages[id].visual)?; }
            self.order = shown;
        }
        for l in layers {
            let Some(p) = pages.get_mut(&l.id) else { continue };
            if p.was == Some((*l, scale)) { continue; }
            p.was = Some((*l, scale));
            let k = l.rect.width() / area.0.max(1.0);
            let (w, h) = (area.0 * scale, (l.rect.height() / k).min(area.1 + 1.0) * scale);
            let v = &p.visual;
            v.SetSize(Vector2::new(w, area.1 * scale))?;
            let at = |x: f32| if k == 1.0 { (x * scale).round() } else { x * scale };
            v.SetOffset(Vector3::new(at(l.rect.left()), at(l.rect.top()), 0.0))?;
            v.SetScale(Vector3::new(k, k, 1.0))?;
            v.SetOpacity(l.alpha.clamp(0.0, 1.0))?;
            p.round.set(w, h, l.radius / k * scale)?;
            p.ground.SetIsVisible(l.solid > 0.004)?;
            if l.solid > 0.004 { p.paint.SetColor(Color { A: (l.solid.min(1.0) * 255.0) as u8, ..color(l.ground) })?; }
        }
        while self.pool.len() < frosts.len() {
            let v = self.c.CreateSpriteVisual()?;
            let brush = self.blur.CreateBrush()?;
            brush.SetSourceParameter(h!("backdrop"), &self.c.CreateBackdropBrush()?)?;
            v.SetBrush(&brush)?;
            let round = Round::new(&self.c)?;
            v.SetClip(&round.clip()?)?;
            v.SetBorderMode(CompositionBorderMode::Soft)?;
            self.blurs.Children()?.InsertAtTop(&v)?;
            self.pool.push((v, round));
        }
        for (i, (v, round)) in self.pool.iter().enumerate() {
            let Some(f) = frosts.get(i).filter(|f| f.alpha > 0.004 && f.rect.width() > 1.0 && f.rect.height() > 1.0) else { v.SetIsVisible(false)?; continue };
            v.SetIsVisible(true)?;
            let (w, h) = (f.rect.width() * scale, f.rect.height() * scale);
            v.SetSize(Vector2::new(w, h))?;
            v.SetOffset(Vector3::new(f.rect.left() * scale, f.rect.top() * scale, 0.0))?;
            v.SetOpacity(f.alpha.min(1.0))?;
            round.set(w, h, f.radius * scale)?;
        }
        let _ = &self.ui;
        Ok(())
    }
}
