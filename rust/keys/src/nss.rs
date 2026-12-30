//! Opens the key store of Firefox and its relatives (`key4.db`) and what was locked with it.
use crate::sqlite::Db;
use aes_gcm::{Aes256Gcm, KeyInit, aead::{Aead, Payload}};
use base64::{Engine, engine::general_purpose::{STANDARD, URL_SAFE_NO_PAD}};
use cbc::cipher::{BlockCipher, BlockDecryptMut, KeyIvInit, block_padding::{NoPadding, Pkcs7}};
use hmac::{Hmac, Mac};
use sha1::{Digest, Sha1};

const PBES2: &[u8] = &[0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x05, 0x0d];
const PBKDF2: &[u8] = &[0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x05, 0x0c];
const HMAC_SHA256: &[u8] = &[0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x02, 0x09];
/// How it was done before 2019.
const PBE_SHA1_3DES: &[u8] = &[0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x0c, 0x05, 0x01, 0x03];
const DES3_CBC: &[u8] = &[0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x03, 0x07];
const AES_CBC: &[(&[u8], usize)] = &[(&[0x60, 0x86, 0x48, 0x01, 0x65, 0x03, 0x04, 0x01, 0x2a], 32), (&[0x60, 0x86, 0x48, 0x01, 0x65, 0x03, 0x04, 0x01, 0x16], 24), (&[0x60, 0x86, 0x48, 0x01, 0x65, 0x03, 0x04, 0x01, 0x02], 16)];
/// Asking for more rounds than this is a broken file, not a careful one.
const MOST_ROUNDS: u32 = 10_000_000;

/// One thing after another, as DER writes them.
struct Der<'a>(&'a [u8]);
impl<'a> Der<'a> {
    fn next(&mut self, tag: u8) -> Option<&'a [u8]> {
        let (&t, rest) = self.0.split_first()?;
        let (&n, mut rest) = rest.split_first()?;
        let mut len = n as usize;
        if n & 0x80 != 0 {
            let many = (n & 0x7f) as usize;
            if many == 0 || many > 4 || rest.len() < many { return None; }
            len = rest[..many].iter().fold(0, |a, b| a << 8 | *b as usize);
            rest = &rest[many..];
        }
        if t != tag || rest.len() < len { return None; }
        let (v, rest) = rest.split_at(len);
        self.0 = rest;
        Some(v)
    }
    fn seq(&mut self) -> Option<Der<'a>> { self.next(0x30).map(Der) }
    fn oid(&mut self) -> Option<&'a [u8]> { self.next(0x06) }
    fn bytes(&mut self) -> Option<&'a [u8]> { self.next(0x04) }
    fn int(&mut self) -> Option<u32> { let v = self.next(0x02)?; if v.is_empty() || v.len() > 5 { return None; } u32::try_from(v.iter().fold(0u64, |a, b| a << 8 | *b as u64)).ok() }
}

fn plain<C: BlockCipher + cbc::cipher::BlockDecrypt>(key: &[u8], iv: &[u8], data: &[u8], padded: bool) -> Option<Vec<u8>> where cbc::Decryptor<C>: KeyIvInit + BlockDecryptMut {
    let d = cbc::Decryptor::<C>::new_from_slices(key, iv).ok()?;
    if padded { d.decrypt_padded_vec_mut::<Pkcs7>(data).ok() } else { d.decrypt_padded_vec_mut::<NoPadding>(data).ok() }
}
fn sha1(parts: &[&[u8]]) -> [u8; 20] { let mut h = Sha1::new(); for p in parts { h.update(p); } h.finalize().into() }
fn hmac1(key: &[u8], parts: &[&[u8]]) -> [u8; 20] { let mut h = <Hmac<Sha1> as Mac>::new_from_slice(key).expect("any length will do"); for p in parts { h.update(p); } h.finalize().into_bytes().into() }

/// Something locked with the primary password, which is empty when nobody has set one.
fn unlock(der: &[u8], salt: &[u8], word: &str, padded: bool) -> Option<Vec<u8>> {
    let mut all = Der(der).seq()?;
    let mut how = all.seq()?;
    let kind = how.oid()?;
    let mut with = how.seq()?;
    let data = all.bytes()?;
    // the length of the salt tells how the word is hashed; newer libraries take a longer one as soon as a word is set
    let start = match salt.len() {
        32 => sha2::Sha256::new().chain_update(salt).chain_update(word).finalize().to_vec(),
        48 => sha2::Sha384::new().chain_update(salt).chain_update(word).finalize().to_vec(),
        64 => sha2::Sha512::new().chain_update(salt).chain_update(word).finalize().to_vec(),
        _ => sha1(&[salt, word.as_bytes()]).to_vec(),
    };
    if kind == PBES2 {
        let mut key = with.seq()?;
        if key.oid()? != PBKDF2 { return None; }
        let mut k = key.seq()?;
        let (salt, rounds, len) = (k.bytes()?, k.int()?, k.int()?);
        if rounds == 0 || rounds > MOST_ROUNDS || len != 32 || k.seq()?.oid()? != HMAC_SHA256 { return None; }
        let mut cipher = with.seq()?;
        if !AES_CBC.contains(&(cipher.oid()?, 32)) { return None; }
        let iv = cipher.bytes()?;
        // the store counts the head of the field in: 04 0e and then fourteen bytes
        let iv = if iv.len() == 14 { [&[0x04, 0x0e], iv].concat() } else { iv.to_vec() };
        let mut key = [0; 32];
        pbkdf2::pbkdf2_hmac::<sha2::Sha256>(&start, salt, rounds, &mut key);
        plain::<aes::Aes256>(&key, &iv, data, padded)
    } else if kind == PBE_SHA1_3DES {
        let salt = with.bytes()?;
        let mut long = salt.to_vec();
        long.resize(salt.len().max(20), 0);
        let c = sha1(&[&start, salt]);
        let one = hmac1(&c, &[&long, salt]);
        let two = hmac1(&c, &[&hmac1(&c, &[&long]), salt]);
        let k = [one, two].concat();
        plain::<des::TdesEde3>(&k[..24], &k[32..], data, padded)
    } else { None }
}

#[derive(Debug, PartialEq)]
pub enum Refused { Word, Broken(String) }

struct Key { id: Vec<u8>, label: String, bytes: Vec<u8> }
pub struct Keys(Vec<Key>);
impl Keys {
    pub fn open(db: &Db, word: &str) -> Result<Keys, Refused> {
        let broken = |s: String| Refused::Broken(s);
        let mut check = None;
        db.rows("SELECT item1, item2 FROM metaData WHERE id = 'password'", |r| check = Some((r.blob(0), r.blob(1)))).map_err(broken)?;
        let Some((salt, check)) = check else { return Err(broken("no password entry".into())) };
        if unlock(&check, &salt, word, true).is_none_or(|v| v != b"password-check") { return Err(Refused::Word); }
        let mut all = vec![];
        db.rows("SELECT a11, a102, a3 FROM nssPrivate", |r| {
            let locked = r.blob(0);
            // keys of three passes are written without any padding by some versions
            let Some(mut k) = unlock(&locked, &salt, word, true).or_else(|| unlock(&locked, &salt, word, false)) else { return };
            if k.len() > 24 && k.len() < 32 { k.truncate(24); }
            all.push(Key { id: r.blob(1), label: r.text(2), bytes: k });
        }).map_err(broken)?;
        Ok(Keys(all))
    }
    /// A field of `logins.json`.
    pub fn field(&self, text: &str) -> Option<String> {
        let der = STANDARD.decode(text.trim()).ok()?;
        let mut all = Der(&der).seq()?;
        let id = all.bytes()?;
        let mut how = all.seq()?;
        let (kind, iv) = (how.oid()?, how.bytes()?);
        let data = all.bytes()?;
        let len = if kind == DES3_CBC { 24 } else { AES_CBC.iter().find(|a| a.0 == kind)?.1 };
        let mut fits: Vec<&Key> = self.0.iter().filter(|k| k.bytes.len() == len).collect();
        fits.sort_by_key(|k| k.id != id);
        fits.iter().find_map(|k| {
            let v = match (kind == DES3_CBC, len) {
                (true, _) => plain::<des::TdesEde3>(&k.bytes, iv, data, true),
                (_, 32) => plain::<aes::Aes256>(&k.bytes, iv, data, true),
                (_, 24) => plain::<aes::Aes192>(&k.bytes, iv, data, true),
                _ => plain::<aes::Aes128>(&k.bytes, iv, data, true),
            };
            String::from_utf8(v?).ok()
        })
    }
    /// The fields of a row of `logins.db`: five parts with dots between them, locked with a key of its own.
    pub fn row(&self, text: &str) -> Option<Vec<u8>> {
        let p: Vec<&str> = text.split('.').collect();
        let &[head, "", iv, data, tag] = p.as_slice() else { return None };
        let (iv, data, tag) = (URL_SAFE_NO_PAD.decode(iv).ok()?, URL_SAFE_NO_PAD.decode(data).ok()?, URL_SAFE_NO_PAD.decode(tag).ok()?);
        if iv.len() != 12 || tag.len() != 16 { return None; }
        let all = [data, tag].concat();
        let mut fits: Vec<&Key> = self.0.iter().filter(|k| k.bytes.len() == 32).collect();
        fits.sort_by_key(|k| !k.label.starts_with("as-logins-key"));
        fits.iter().find_map(|k| Aes256Gcm::new_from_slice(&k.bytes).ok()?.decrypt(iv.as_slice().into(), Payload { msg: &all, aad: head.as_bytes() }).ok())
    }
}
