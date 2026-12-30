//! The little of SQLite that is needed to read somebody else's file. On Windows it is part of the system.
use std::{ffi::{CStr, CString, c_char, c_int, c_void}, path::Path, ptr};

#[cfg_attr(windows, link(name = "winsqlite3", kind = "raw-dylib"))]
#[cfg_attr(not(windows), link(name = "sqlite3"))]
unsafe extern "C" {
    fn sqlite3_open_v2(name: *const c_char, db: *mut *mut c_void, flags: c_int, vfs: *const c_char) -> c_int;
    fn sqlite3_close(db: *mut c_void) -> c_int;
    fn sqlite3_errmsg(db: *mut c_void) -> *const c_char;
    fn sqlite3_prepare_v2(db: *mut c_void, sql: *const c_char, len: c_int, st: *mut *mut c_void, tail: *mut *const c_char) -> c_int;
    fn sqlite3_step(st: *mut c_void) -> c_int;
    fn sqlite3_finalize(st: *mut c_void) -> c_int;
    fn sqlite3_column_int64(st: *mut c_void, i: c_int) -> i64;
    fn sqlite3_column_blob(st: *mut c_void, i: c_int) -> *const u8;
    fn sqlite3_column_bytes(st: *mut c_void, i: c_int) -> c_int;
}
const ROW: c_int = 100;
const DONE: c_int = 101;

pub struct Db(*mut c_void);
pub struct Row(*mut c_void);

impl Db {
    pub fn open(path: &Path) -> Result<Db, String> {
        let name = path.to_str().and_then(|p| CString::new(p).ok()).ok_or("a path that can't be written down")?;
        let mut db = ptr::null_mut();
        // read and write, create: what is still in the journal has to be taken in first
        let r = unsafe { sqlite3_open_v2(name.as_ptr(), &mut db, 2 | 4, ptr::null()) };
        let db = Db(db);
        if r == 0 { Ok(db) } else { Err(db.said()) }
    }
    fn said(&self) -> String { if self.0.is_null() { "no memory".into() } else { unsafe { CStr::from_ptr(sqlite3_errmsg(self.0)) }.to_string_lossy().into_owned() } }
    /// Runs one statement and gives its rows one by one.
    pub fn rows(&self, sql: &str, mut each: impl FnMut(&Row)) -> Result<(), String> {
        let sql = CString::new(sql).map_err(|e| e.to_string())?;
        let mut st = ptr::null_mut();
        if unsafe { sqlite3_prepare_v2(self.0, sql.as_ptr(), -1, &mut st, ptr::null_mut()) } != 0 { return Err(self.said()); }
        let row = Row(st);
        loop {
            match unsafe { sqlite3_step(st) } { ROW => each(&row), DONE => break Ok(()), _ => break Err(self.said()) }
        }
    }
}
impl Drop for Db { fn drop(&mut self) { unsafe { sqlite3_close(self.0); } } }
impl Row {
    pub fn int(&self, i: i32) -> i64 { unsafe { sqlite3_column_int64(self.0, i) } }
    pub fn blob(&self, i: i32) -> Vec<u8> {
        // the pointer first, then the length: that is the order SQLite asks for
        let p = unsafe { sqlite3_column_blob(self.0, i) };
        let n = unsafe { sqlite3_column_bytes(self.0, i) };
        if p.is_null() || n <= 0 { vec![] } else { unsafe { std::slice::from_raw_parts(p, n as usize) }.to_vec() }
    }
    pub fn text(&self, i: i32) -> String { String::from_utf8_lossy(&self.blob(i)).into_owned() }
}
impl Drop for Row { fn drop(&mut self) { unsafe { sqlite3_finalize(self.0); } } }
