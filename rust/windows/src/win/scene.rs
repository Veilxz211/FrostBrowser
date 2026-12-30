//! The layers of the window, put together by Windows itself: a colour, the pages, the blur, and the
//! interface on top. Moving a page this way costs nothing, so it keeps up with the hand.
use frost::{FrostRect, PageLayer, egui::Color32};
use std::collections::HashMap;
use windows::{
    Foundation::{IPropertyValue, PropertyValue},
    Graphics::{IGeometrySource2D, IGeometrySource2D_Impl},
    Graphics::Effects::{IGraphicsEffect, IGraphicsEffect_Impl, IGraphicsEffectSource, IGraphicsEffectSource_Impl},
    System::DispatcherQueueController,
    UI::{Color, Composition::{Desktop::DesktopWindowTarget, *}},
    Win32::{
        Foundation::{E_FAIL, E_INVALIDARG, E_NOTIMPL, HWND},
        Graphics::{Direct2D::{CLSID_D2D1GaussianBlur, Common::{D2D1_BORDER_MODE_HARD, D2D1_FIGURE_BEGIN_FILLED, D2D1_FIGURE_END_CLOSED}, D2D1_FACTORY_TYPE_SINGLE_THREADED, D2D1CreateFactory, ID2D1Factory, ID2D1Geometry}, Dxgi::IDXGISwapChain2},
        System::WinRT::{
            Composition::{ICompositorDesktopInterop, ICompositorInterop}, CreateDispatcherQueueController, DQTAT_COM_STA, DQTYPE_THREAD_CURRENT, DispatcherQueueOptions,
            Graphics::Direct2D::{GRAPHICS_EFFECT_PROPERTY_MAPPING, GRAPHICS_EFFECT_PROPERTY_MAPPING_DIRECT, IGraphicsEffectD2D1Interop, IGraphicsEffectD2D1Interop_Impl, IGeometrySource2DInterop, IGeometrySource2DInterop_Impl},
        },
    },
    core::{GUID, HSTRING, Interface, PCWSTR, Ref, Result, implement, h},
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

/// Something with round corners.
struct Round { geo: CompositionRoundedRectangleGeometry, clip: CompositionGeometricClip }
impl Round {
    fn new(c: &Compositor) -> Result<Self> { let geo = c.CreateRoundedRectangleGeometry()?; let clip = c.CreateGeometricClipWithGeometry(&geo)?; Ok(Round { geo, clip }) }
    fn set(&self, w: f32, h: f32, r: f32) -> Result<()> { self.geo.SetSize(Vector2::new(w, h))?; self.geo.SetCornerRadius(Vector2::new(r, r)) }
}

/// A shape for the compositor, made by Direct2D.
#[implement(IGeometrySource2D, IGeometrySource2DInterop)]
struct Shape(ID2D1Geometry);
impl IGeometrySource2D_Impl for Shape_Impl {}
impl IGeometrySource2DInterop_Impl for Shape_Impl {
    fn GetGeometry(&self) -> Result<ID2D1Geometry> { Ok(self.0.clone()) }
    fn TryGetGeometryUsingFactory(&self, _: Ref<ID2D1Factory>) -> Result<ID2D1Geometry> { Err(E_NOTIMPL.into()) }
}
thread_local! { static SHAPES: Option<ID2D1Factory> = unsafe { D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, None) }.ok(); }
/// A rectangle without its corners: a square of `n` is missing in each.
fn cross(c: &Compositor, w: f32, h: f32, n: f32) -> Result<CompositionClip> {
    let shape = SHAPES.with(|f| f.clone()).ok_or(E_FAIL)?;
    let at = |x, y| Vector2::new(x, y);
    let path = unsafe {
        let path = shape.CreatePathGeometry()?;
        let sink = path.Open()?;
        sink.BeginFigure(at(n, 0.0), D2D1_FIGURE_BEGIN_FILLED);
        sink.AddLines(&[at(w - n, 0.0), at(w - n, n), at(w, n), at(w, h - n), at(w - n, h - n), at(w - n, h), at(n, h), at(n, h - n), at(0.0, h - n), at(0.0, n), at(n, n)]);
        sink.EndFigure(D2D1_FIGURE_END_CLOSED);
        sink.Close()?;
        path
    };
    let source: IGeometrySource2D = Shape(path.cast()?).into();
    c.CreateGeometricClipWithGeometry(&c.CreatePathGeometryWithPath(&CompositionPath::Create(&source)?)?)?.cast()
}

/// The round corners of a page. Windows cuts round shapes into steps, so the page itself is cut to a cross
/// and each corner is shown again through a mask with a smooth edge.
struct Corners { four: [(SpriteVisual, CompositionVisualSurface, CompositionVisualSurface); 4], disc: SpriteVisual, n: f32 }
impl Corners {
    fn new(c: &Compositor, on: &ContainerVisual, page: &ContainerVisual) -> Result<Self> {
        let disc = c.CreateSpriteVisual()?;
        let one = || -> Result<_> {
            let (seen, mask) = (c.CreateVisualSurface()?, c.CreateVisualSurface()?);
            seen.SetSourceVisual(page)?;
            mask.SetSourceVisual(&disc)?;
            let brush = c.CreateMaskBrush()?;
            brush.SetSource(&c.CreateSurfaceBrushWithSurface(&seen)?)?;
            brush.SetMask(&c.CreateSurfaceBrushWithSurface(&mask)?)?;
            let v = c.CreateSpriteVisual()?;
            v.SetBrush(&brush)?;
            on.Children()?.InsertAtTop(&v)?;
            Ok((v, seen, mask))
        };
        Ok(Corners { four: [one()?, one()?, one()?, one()?], disc, n: -1.0 })
    }
    fn set(&mut self, c: &Compositor, w: f32, h: f32, n: f32) -> Result<()> {
        let show = n >= 1.0;
        if show && self.n != n {
            // a disc whose edge fades over one pixel
            let b = c.CreateRadialGradientBrush()?;
            b.SetMappingMode(CompositionMappingMode::Absolute)?;
            b.SetEllipseCenter(Vector2::new(n, n))?;
            b.SetEllipseRadius(Vector2::new(n + 1.0, n + 1.0))?;
            let stops = b.ColorStops()?;
            for (at, a) in [(0.0, 255), ((n - 0.5) / (n + 1.0), 255), ((n + 0.5) / (n + 1.0), 0), (1.0, 0)] { stops.Append(&c.CreateColorGradientStopWithOffsetAndColor(at, Color { A: a, R: 255, G: 255, B: 255 })?)?; }
            self.disc.SetBrush(&b)?;
            self.disc.SetSize(Vector2::new(2.0 * n, 2.0 * n))?;
        }
        self.n = n;
        let size = Vector2::new(n, n);
        for (i, (v, seen, mask)) in self.four.iter().enumerate() {
            v.SetIsVisible(show)?;
            if !show { continue; }
            let (right, low) = (i % 2 == 1, i > 1);
            let at = Vector2::new(if right { w - n } else { 0.0 }, if low { h - n } else { 0.0 });
            v.SetSize(size)?;
            v.SetOffset(Vector3::new(at.X, at.Y, 0.0))?;
            seen.SetSourceOffset(at)?;
            seen.SetSourceSize(size)?;
            mask.SetSourceOffset(Vector2::new(if right { n } else { 0.0 }, if low { n } else { 0.0 }))?;
            mask.SetSourceSize(size)?;
        }
        Ok(())
    }
}

/// A page and its own colour underneath, for when the page itself is see-through.
pub struct PageVisual { visual: ContainerVisual, cut: ContainerVisual, pub inner: ContainerVisual, ground: SpriteVisual, paint: CompositionColorBrush, corners: Option<Corners>, was: Option<(PageLayer, f32)> }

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
        let visual = self.c.CreateContainerVisual()?;
        let body = self.c.CreateContainerVisual()?;
        fill(&body.cast()?)?;
        let cut = self.c.CreateContainerVisual()?;
        fill(&cut.cast()?)?;
        cut.Children()?.InsertAtTop(&body)?;
        visual.Children()?.InsertAtTop(&cut)?;
        let (inner, ground) = (self.c.CreateContainerVisual()?, self.c.CreateSpriteVisual()?);
        let paint = self.c.CreateColorBrushWithColor(color(Color32::BLACK))?;
        ground.SetBrush(&paint)?;
        ground.SetIsVisible(false)?;
        fill(&ground.cast()?)?;
        fill(&inner.cast()?)?;
        body.Children()?.InsertAtTop(&ground)?;
        body.Children()?.InsertAtTop(&inner)?;
        let corners = Corners::new(&self.c, &visual, &body).inspect_err(|e| eprintln!("corners: {e}")).ok();
        Ok(PageVisual { visual, cut, inner, ground, paint, corners, was: None })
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
            // at its own size everything lies on whole pixels
            let (w, h) = if k == 1.0 { (w.round(), h.round()) } else { (w, h) };
            let v = &p.visual;
            v.SetSize(Vector2::new(w, area.1 * scale))?;
            let at = |x: f32| if k == 1.0 { (x * scale).round() } else { x * scale };
            v.SetOffset(Vector3::new(at(l.rect.left()), at(l.rect.top()), 0.0))?;
            v.SetScale(Vector3::new(k, k, 1.0))?;
            v.SetOpacity(l.alpha.clamp(0.0, 1.0))?;
            let n = (l.radius / k * scale).round();
            let n = if let Some(c) = &mut p.corners { if c.set(&self.c, w, h, n).is_ok() { n } else { 0.0 } } else { 0.0 };
            p.cut.SetClip(&cross(&self.c, w, h, n)?)?;
            p.ground.SetIsVisible(l.solid > 0.004)?;
            if l.solid > 0.004 { p.paint.SetColor(Color { A: (l.solid.min(1.0) * 255.0) as u8, ..color(l.ground) })?; }
        }
        while self.pool.len() < frosts.len() {
            let v = self.c.CreateSpriteVisual()?;
            let brush = self.blur.CreateBrush()?;
            brush.SetSourceParameter(h!("backdrop"), &self.c.CreateBackdropBrush()?)?;
            v.SetBrush(&brush)?;
            let round = Round::new(&self.c)?;
            v.SetClip(&round.clip)?;
            self.blurs.Children()?.InsertAtTop(&v)?;
            self.pool.push((v, round));
        }
        for (i, (v, round)) in self.pool.iter().enumerate() {
            let Some(f) = frosts.get(i).filter(|f| f.alpha > 0.004 && f.rect.width() > 1.0 && f.rect.height() > 1.0) else { v.SetIsVisible(false)?; continue };
            v.SetIsVisible(true)?;
            // a pixel smaller, so its corners, which are made of steps, stay under what is drawn over it
            let (w, h) = (f.rect.width() * scale - 2.0, f.rect.height() * scale - 2.0);
            v.SetSize(Vector2::new(w, h))?;
            v.SetOffset(Vector3::new(f.rect.left() * scale + 1.0, f.rect.top() * scale + 1.0, 0.0))?;
            v.SetOpacity(f.alpha.min(1.0))?;
            round.set(w, h, (f.radius * scale - 1.0).max(0.0))?;
        }
        let _ = &self.ui;
        Ok(())
    }
}
