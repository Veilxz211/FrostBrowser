#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
//! Frost on Windows: pages by the browser engine that is part of the system, everything else drawn by Frost.
#[cfg_attr(not(windows), allow(dead_code))]
mod guard;
#[cfg_attr(not(windows), allow(dead_code))]
mod icon;
#[cfg_attr(not(windows), allow(dead_code))]
mod scriptlets;
#[cfg(windows)]
mod win;

#[cfg(windows)]
fn main() { win::main(); }
#[cfg(not(windows))]
fn main() { println!("Frost for Windows runs on Windows"); }
