//! Reads the scriptlets of uBlock Origin out of its source, which is fetched at run time like the
//! filter lists, and turns them into resources the engine understands.
use adblock::resources::{MimeType, PermissionMask, Resource, ResourceType};
use std::collections::{HashMap, HashSet};

pub const HOME: &str = "gorhill/uBlock/master/src/js/resources/";

pub fn gather(get: &dyn Fn(&str) -> Option<Vec<u8>>) -> Vec<Resource> {
    let (mut left, mut seen, mut code) = (vec!["scriptlets.js".to_string()], HashSet::new(), String::new());
    while let Some(f) = left.pop() {
        if !seen.insert(f.clone()) || seen.len() > 120 { continue; }
        let Some(b) = get(&f) else { continue };
        let t = String::from_utf8_lossy(&b).into_owned();
        // import './x.js';   } from './x.js';
        for l in t.lines().take_while(|l| !l.starts_with("function ") && !l.starts_with("export function ")) {
            let l = l.trim();
            if (l.starts_with("import ") || l.starts_with("} from ")) && let Some(x) = l.split("'./").nth(1).and_then(|x| x.split('\'').next()) && !x.contains('/') && x.ends_with(".js") { left.push(x.into()); }
        }
        code.push_str(&t);
        code.push('\n');
    }
    read(&code)
}

struct Entry { func: String, name: String, aliases: Vec<String>, needs: Vec<String>, trusted: bool }

fn read(code: &str) -> Vec<Resource> {
    let mut functions: HashMap<&str, &str> = HashMap::new();
    let mut entries: Vec<Entry> = vec![];
    let mut at = 0;
    while at < code.len() {
        let end = code[at..].find('\n').map_or(code.len(), |n| at + n + 1);
        let line = &code[at..end];
        let start = line.strip_prefix("export ").map_or(at, |_| at + 7);
        if let Some(name) = code[start..end].strip_prefix("function ") {
            // everything at the top level closes at the start of a line
            let name = name.split('(').next().unwrap_or("").trim();
            if let Some(n) = code[at..].find("\n}\n") { functions.insert(name, &code[start..at + n + 2]); at += n + 3; continue; }
        } else if let Some(n) = (line.starts_with("registerScriptlet(") || line.starts_with("builtinScriptlets.push({")).then(|| code[at..].find("\n});").or_else(|| code[at..].find("});"))).flatten() {
            entries.extend(entry(&code[at..at + n]));
            at += n + 3;
            continue;
        }
        at = end;
    }
    let names: HashMap<String, String> = entries.iter().map(|e| (e.func.clone(), e.name.clone())).collect();
    entries.iter().filter_map(|e| {
        let body = functions.get(e.func.as_str())?;
        let part = e.name.ends_with(".fn");
        Some(Resource {
            name: e.name.clone(), aliases: e.aliases.clone(),
            kind: ResourceType::Mime(if part { MimeType::FnJavascript } else { MimeType::ApplicationJavascript }),
            content: base64(body.as_bytes()),
            dependencies: e.needs.iter().map(|n| names.get(n).unwrap_or(n).clone()).collect(),
            permission: if e.trusted { PermissionMask::from_bits(1) } else { PermissionMask::default() },
        })
    }).collect()
}

fn entry(t: &str) -> Option<Entry> {
    let field = |key: &str| t.lines().find_map(|l| l.trim().strip_prefix(key)).map(|v| v.trim().trim_end_matches(',').trim());
    let bare = |s: &str| s.trim().trim_matches(['\'', '"']).to_string();
    let list = |key: &str| -> Vec<String> {
        let Some(i) = t.find(key) else { return vec![] };
        let t = &t[i + key.len()..];
        let (Some(a), Some(b)) = (t.find('['), t.find(']')) else { return vec![] };
        if a > b { return vec![]; }
        t[a + 1..b].lines().flat_map(|l| l.split("//").next().unwrap_or("").split(',')).map(bare).filter(|s| !s.is_empty()).collect()
    };
    let func = match t.strip_prefix("registerScriptlet(") { Some(r) => r.split(',').next()?.trim().to_string(), None => field("fn:")?.to_string() };
    Some(Entry { func, name: bare(field("name:")?), aliases: list("aliases:"), needs: list("dependencies:"), trusted: field("requiresTrust:") == Some("true") })
}

pub fn base64(b: &[u8]) -> String {
    const T: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut s = String::with_capacity(b.len().div_ceil(3) * 4);
    for c in b.chunks(3) {
        let n = (c[0] as u32) << 16 | (*c.get(1).unwrap_or(&0) as u32) << 8 | *c.get(2).unwrap_or(&0) as u32;
        for i in 0..4 { s.push(if i <= c.len() { T[(n >> (18 - 6 * i) & 63) as usize] as char } else { '=' }); }
    }
    s
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn both_ways_of_writing_them() {
        let r = read("import { x } from './y.js';\n\nexport function helpFn() {\n    if (1) {\n    }\n}\nregisterScriptlet(helpFn, {\n    name: 'help.fn',\n});\n\nfunction doIt(\n    a = ''\n) {\n    helpFn(a);\n}\nregisterScriptlet(doIt, {\n    name: 'do-it.js',\n    aliases: [\n        'do.js',\n    ],\n    dependencies: [\n        helpFn,\n    ],\n    requiresTrust: true,\n});\nbuiltinScriptlets.push({\n    name: 'old.js',\n    fn: old,\n    dependencies: [\n        'help.fn',\n    ],\n});\nfunction old() {\n}\n");
        assert_eq!(r.len(), 3);
        assert_eq!(r[1].dependencies, ["help.fn"]);
        assert_eq!(r[1].aliases, ["do.js"]);
        assert!(serde_json::to_string(&r[1]).unwrap().contains("\"permission\":1"));
        assert_eq!(r[2].dependencies, ["help.fn"]);
        assert_eq!(r[2].content, base64(b"function old() {\n}"));
    }
    #[test]
    fn letters() { assert_eq!((base64(b"hej!"), base64(b"abc"), base64(b"a")), ("aGVqIQ==".into(), "YWJj".into(), "YQ==".into())); }
}
