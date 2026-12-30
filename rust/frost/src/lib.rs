//! Everything the two Frosts share: tabs, history, search and the whole interface.
//!
//! The interface is drawn with egui into one see-through layer. Pages lie under it and are shown by the
//! platform (WebView2 on Windows, GeckoView on Android): every [`Frost::frame`] says where each page goes,
//! what has to be blurred, and what the platform should do.

pub mod app;
pub mod draw;
pub mod i18n;
pub mod link;
mod linked;
pub mod math;
pub mod safe;
mod pins;
mod tools;
pub mod store;
pub mod theme;
pub mod urls;

mod bar;
mod dock;
mod menu;
mod overview;
mod panels;
mod popups;
mod search;
mod start;

pub use app::{Cmd, Config, Event, Form, Frame, Frost, FrostRect, PageLayer, TabId};
pub use egui;
