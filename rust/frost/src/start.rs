//! The start screen, shown when no tab is open, and what a page that did not load leaves behind.
use crate::{app::{Cmd, Form, Frost, PageError, PageLayer, greeting}, draw::{self, icon}, i18n::tr, math::ramp, store::Link, theme::{a, mix}};
use egui::{Align2, Rect, Sense, Ui, Vec2, pos2, vec2};

impl Frost {
    pub(crate) fn start_screen(&mut self, ui: &mut Ui) {
        let mut s = self.start_in;
        s.go(if self.selected.is_none() { 1.0 } else { 0.0 });
        if self.selected.is_some() { s.set(0.0); }
        let desktop = self.form == Form::Desktop;
        if desktop { s.tune(1.0, 500.0); }
        self.run(&mut s);
        self.start_in = s;
        if self.selected.is_some() { return; }
        let k = s.x.clamp(0.0, 1.0);
        let p = self.p;
        let painter = ui.painter().clone();
        // the colours drift on a phone only; a window that is always open shouldn't keep moving
        let still = desktop || self.store.prefs.reduce_motion;
        draw::aurora(&painter, self.screen, &[p.accent, p.accent2, mix(p.accent, egui::Color32::from_rgb(0x7C, 0x4D, 0xFF), 0.7)], if still { 0.0 } else { self.time }, if p.dark { 0.26 } else { 0.22 } * k * self.store.prefs.aurora / 60.0);
        if !still && self.store.prefs.aurora > 0.0 { ui.ctx().request_repaint_after_secs(1.0 / 30.0); }

        // on a phone the whole window, also while the last page is still on its way out
        let area = if desktop { self.area } else { Rect::from_min_max(self.area.min, self.screen.max) };
        let mut tiles: Vec<Link> = self.store.favorites.iter().take(16).cloned().collect();
        for l in self.store.frequent(8) { if tiles.len() < 16 { tiles.push(l); } }
        let c = area.center().x;
        let cols = ((area.width() - 48.0) / 104.0).floor().clamp(4.0, 8.0) as usize;
        let rows = tiles.len().div_ceil(cols).max(1);
        let field = desktop && self.store.prefs.start_search;
        let (head, lift) = if field { (164.0, 80.0) } else { (84.0, 0.0) };
        let shown = !desktop || self.store.prefs.start_tiles;
        let far_pages = if desktop { self.far_pages(3) } else { vec![] };
        let grid_h = if shown { rows as f32 * 108.0 } else { 0.0 } + lift + if far_pages.is_empty() { 0.0 } else { 104.0 };
        let top = (area.center().y - (grid_h + 90.0) / 2.0 - 30.0).max(area.top() + 40.0);
        let far = if desktop { 0.0 } else { 1.0 };
        let rise = |i: usize| if desktop { k } else { ramp(k, 0.10 + 0.035 * i as f32, 0.52 + 0.035 * i as f32) };
        if self.store.prefs.greeting { draw::label(&painter, pos2(c, top + 24.0 + 18.0 * far * (1.0 - rise(0))), Align2::CENTER_CENTER, greeting(), draw::bold(if desktop { 34.0 } else { 38.0 }), a(p.content, rise(0)), area.width() - 40.0); }
        if field {
            let b = Rect::from_center_size(pos2(c, top + 98.0), vec2((area.width() - 48.0).min(580.0), 52.0));
            let q = ui.interact(b, ui.scope_id().with("start search"), Sense::click());
            let v = ui.ctx().animate_bool_with_time(q.id, q.hovered(), 0.12);
            let e = rise(1);
            let rad = self.store.prefs.round.clamp(8.0, 28.0);
            draw::shadow(&painter, b, rad, 34.0 + 6.0 * v, if p.dark { 0.32 } else { 0.11 } * e);
            draw::shadow(&painter, b, rad, 7.0, if p.dark { 0.20 } else { 0.05 } * e);
            draw::panel(&painter, b, rad, a(mix(p.pop, p.raised, 0.35 * v), 0.94 * e), a(p.outline, (1.0 + 0.5 * v) * e));
            draw::glyph(&painter, pos2(b.left() + 27.0, b.center().y), icon::MAGNIFYING_GLASS, 18.0, a(p.secondary, e));
            draw::label(&painter, pos2(b.left() + 48.0, b.center().y), Align2::LEFT_CENTER, tr("Szukaj lub wpisz adres", "Search or type an address"), draw::text(15.0), a(p.secondary, e), b.width() - 150.0);
            crate::dock::keys(&painter, pos2(b.right() - 18.0, b.center().y), "Ctrl L", p, e);
            if q.clicked() { self.search.open(true, false, ""); self.search.from = Some(b); }
        }
        if !far_pages.is_empty() { self.far_row(ui, &far_pages, pos2(c, top + head + if !shown { 0.0 } else if tiles.is_empty() { 30.0 } else { rows as f32 * 108.0 + 8.0 }), (area.width() - 48.0).min(780.0), k); }
        if !shown { return; }
        if tiles.is_empty() {
            draw::label(&painter, pos2(c, top + head - 10.0), Align2::CENTER_CENTER, tr("Polub stronę, a znajdziesz ją tutaj", "Pages you like will wait for you here"), draw::text(15.0), a(p.secondary, rise(2)), area.width() - 40.0);
            return;
        }
        let in_row = tiles.len().min(cols);
        let left = c - in_row as f32 * 104.0 / 2.0;
        let mut go = None;
        for (i, l) in tiles.iter().enumerate() {
            let e = rise(i + 2);
            let cell = Rect::from_min_size(pos2(left + (i % cols) as f32 * 104.0, top + head + (i / cols) as f32 * 108.0 + 26.0 * far * (1.0 - e)), vec2(104.0, 104.0));
            let r = ui.interact(cell.shrink(4.0), ui.scope_id().with(("tile", i)), Sense::click());
            let hov = ui.ctx().animate_bool_with_time(r.id, r.hovered(), 0.12);
            let size = if desktop { 58.0 } else { 62.0 } * if desktop { 1.0 } else { (0.7 + 0.3 * crate::math::pop_ease(e)) * (1.0 + 0.06 * hov) } * if r.is_pointer_button_down_on() { 0.94 } else { 1.0 };
            let tile = Rect::from_center_size(cell.center_top() + vec2(0.0, 40.0), Vec2::splat(size));
            let host = crate::urls::host(&l.url);
            draw::shadow(&painter, tile, size * 0.30, 22.0 + 8.0 * hov, if p.dark { 0.26 } else { 0.09 } * e);
            draw::shadow(&painter, tile, size * 0.30, 6.0, if p.dark { 0.16 } else { 0.04 } * e);
            draw::panel(&painter, tile, size * 0.30, a(mix(p.pop, p.raised, 0.55 * hov), e), a(p.outline, (1.0 + 0.5 * hov) * e));
            let tex = self.icon(&ui.ctx().clone(), &host);
            draw::favicon(&painter, Rect::from_center_size(tile.center(), Vec2::splat(size * 0.52)), tex.as_ref(), &host, e);
            draw::label(&painter, pos2(cell.center().x, tile.center().y + size / 2.0 + 16.0), Align2::CENTER_CENTER, &nice(&host), draw::text(12.5), a(mix(p.content, p.secondary, 0.35 * (1.0 - hov)), e), 92.0);
            if r.clicked() { go = Some(l.url.clone()); }
        }
        if let Some(u) = go { self.cmds.push(Cmd::Tick(0.5)); self.open(&u, false, false); }
    }

    /// What was looked at last on the phone, to go on with it here.
    fn far_row(&mut self, ui: &mut Ui, all: &[crate::linked::Far], at: egui::Pos2, width: f32, e: f32) {
        let p = self.p;
        let painter = ui.painter().clone();
        draw::label(&painter, at + vec2(0.0, 10.0), Align2::CENTER_CENTER, tr("Na telefonie", "On the phone"), draw::semi(13.0), a(p.secondary, e), width);
        let w = ((width - 12.0 * (all.len() - 1) as f32) / all.len() as f32).min(252.0);
        let left = at.x - (w * all.len() as f32 + 12.0 * (all.len() - 1) as f32) / 2.0;
        for (i, t) in all.iter().enumerate() {
            let b = Rect::from_min_size(pos2(left + i as f32 * (w + 12.0), at.y + 28.0), vec2(w, 60.0));
            let q = ui.interact(b, ui.scope_id().with(("far", i)), Sense::click());
            let v = ui.ctx().animate_bool_with_time(q.id, q.hovered(), 0.12);
            draw::shadow(&painter, b, 16.0, 20.0, if p.dark { 0.26 } else { 0.08 } * e);
            draw::panel(&painter, b, 16.0, a(mix(p.pop, p.raised, 0.4 * v), 0.94 * e), a(p.outline, (1.0 + 0.5 * v) * e));
            let host = crate::urls::host(&t.url);
            let tex = self.icon(&ui.ctx().clone(), &host);
            draw::favicon(&painter, Rect::from_center_size(pos2(b.left() + 28.0, b.center().y), Vec2::splat(24.0)), tex.as_ref(), &host, e);
            draw::label(&painter, pos2(b.left() + 50.0, b.center().y - 9.0), Align2::LEFT_CENTER, if t.title.is_empty() { &host } else { &t.title }, draw::semi(14.0), a(p.content, e), w - 64.0);
            draw::label(&painter, pos2(b.left() + 50.0, b.center().y + 10.0), Align2::LEFT_CENTER, &format!("{host} · {}", crate::linked::ago(t.at)), draw::text(12.0), a(p.secondary, e), w - 64.0);
            if q.clicked() { self.open(&t.url, false, false); }
        }
    }

    /// Lies over the page area when a page could not be shown.
    pub(crate) fn errors(&mut self, ui: &mut Ui, pages: &[PageLayer]) {
        let Some((id, e)) = self.current().and_then(|t| t.error.map(|e| (t.id, e))) else { return };
        if self.over.amount() > 0.5 { return; }
        let Some(l) = pages.iter().find(|l| l.id == id) else { return };
        let p = self.p;
        let painter = ui.painter().with_clip_rect(l.rect);
        painter.rect_filled(l.rect, draw::radius(l.radius), p.base);
        self.hits.push(l.rect);
        let c = pos2(l.rect.center().x, l.rect.center().y - 60.0);
        draw::blob(&painter, c, 260.0, p.accent2, if p.dark { 0.20 } else { 0.18 });
        let host = self.current().map(|t| t.host()).unwrap_or_default();
        let (g, title, why) = match e {
            PageError::Offline => (icon::WIFI_SLASH, tr("Brak internetu", "You are offline"), tr("Sprawdź połączenie. Strona wczyta się po odświeżeniu.", "Check the connection, then reload.").to_owned()),
            PageError::NotFound => (icon::COMPASS, tr("Nie ma takiej strony", "There is no such site"), format!("{} {host}", tr("Nie udało się znaleźć adresu", "Could not find the address"))),
            PageError::Refused => (icon::PLUGS, tr("Strona nie odpowiada", "The site does not answer"), format!("{host} {}", tr("odrzuca połączenia. Spróbuj za chwilę.", "refuses connections. Try again in a moment."))),
            PageError::TimedOut => (icon::HOURGLASS, tr("To trwa za długo", "This takes too long"), format!("{host} {}", tr("nie odpowiedziała na czas.", "did not answer in time."))),
            PageError::Unsafe => (icon::SHIELD_WARNING, tr("Połączenie nie jest bezpieczne", "The connection is not safe"), format!("{} {host}{}", tr("Certyfikat", "The certificate of"), tr(" jest nieprawidłowy. Ktoś może podsłuchiwać, więc Frost nie otworzył tej strony.", " is not valid. Someone may be listening in, so Frost did not open the page."))),
            PageError::Crashed => (icon::SMILEY_X_EYES, tr("Strona się wysypała", "The page crashed"), tr("Pozostałe karty działają dalej.", "Your other tabs are fine.").to_owned()),
            PageError::Other => (icon::CLOUD_SLASH, tr("Nie udało się wczytać strony", "The page did not load"), host),
        };
        draw::glyph(&painter, c, g, 58.0, p.ink);
        draw::label(&painter, c + vec2(0.0, 66.0), Align2::CENTER_CENTER, title, draw::bold(24.0), p.content, l.rect.width() - 40.0);
        let g = painter.layout(why, draw::text(15.0), p.secondary, (l.rect.width() - 60.0).min(420.0));
        let at = pos2(c.x - g.size().x / 2.0, c.y + 90.0);
        let low = at.y + g.size().y;
        painter.galley(at, g, p.secondary);
        let b = Rect::from_center_size(pos2(c.x, low + 40.0), vec2(168.0, 44.0));
        let r = ui.interact(b, ui.scope_id().with("retry"), Sense::click());
        draw::main_button(&painter, b, 14.0, p, r.hovered(), 1.0);
        draw::label(&painter, b.center(), Align2::CENTER_CENTER, tr("Spróbuj ponownie", "Try again"), draw::semi(15.0), egui::Color32::WHITE, 160.0);
        if r.clicked() { self.reload(false); }
    }
}

/// What people call a site: "pl.wikipedia.org" -> "Wikipedia", "docs.google.com" -> "Docs", "onet.pl" -> "Onet"
pub(crate) fn nice(host: &str) -> String {
    let mut parts: Vec<&str> = host.split('.').filter(|p| !p.is_empty()).collect();
    if parts.last().is_some_and(|p| p.bytes().all(|b| b.is_ascii_digit() || b == b':')) || parts.len() < 2 { return host.into(); }
    parts.pop();
    if parts.len() > 1 && matches!(parts[parts.len() - 1], "com" | "co" | "org" | "net" | "gov" | "edu" | "ac") { parts.pop(); }
    // the language of a site and the like say nothing about it
    while parts.len() > 1 && (parts[0].len() <= 2 || matches!(parts[0], "www" | "web" | "app" | "home")) { parts.remove(0); }
    let name = parts[0];
    for known in ["YouTube", "GitHub", "GitLab", "ChatGPT", "LinkedIn", "DeepL", "OpenAI", "PayPal", "TikTok", "WhatsApp", "SoundCloud", "HBO", "IMDb", "OLX", "TVN24", "BBC", "CNN", "IKEA", "StackOverflow"] { if known.eq_ignore_ascii_case(name) { return known.into(); } }
    let mut c = name.chars();
    c.next().map(|f| f.to_uppercase().collect::<String>() + c.as_str()).unwrap_or_default()
}

#[cfg(test)]
mod tests {
    #[test]
    fn names_of_sites() {
        for (host, name) in [("youtube.com", "YouTube"), ("pl.wikipedia.org", "Wikipedia"), ("docs.google.com", "Docs"), ("onet.pl", "Onet"), ("bbc.co.uk", "BBC"), ("allegro.com.pl", "Allegro"), ("192.168.1.1", "192.168.1.1"), ("localhost:8080", "localhost:8080"), ("x.com", "X"), ("", "")] { assert_eq!(super::nice(host), name, "{host}"); }
    }
}
