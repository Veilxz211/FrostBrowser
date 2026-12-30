# Frost on a computer and on a phone

The two talk straight to each other in the home network. There is no server and no account, and nothing is
sent anywhere else. The computer's end is `rust/frost/src/link.rs` (it also has a phone's end, for the Rust phone
app and for tests), the Android app's end is `app/src/main/java/app/frost/browser/sync/Link.kt`.

## Finding each other

The phone listens on port 47815, TCP and UDP, only while Frost is on its screen. (If the TCP port is taken it uses
another and says which.) The computer always asks and calls, so Windows has no reason to show a firewall question.

Questions are JSON in one UDP packet, sent to the last known address, to everybody (broadcast) and now and then to
every address of the /24 network, because some routers swallow broadcasts.

| question | answered when | answer |
| --- | --- | --- |
| `{"frost":1,"ask":"pair"}` | the user has just pressed "Connect" on the phone | `{"frost":1,"id","name","port"}` |
| `{"frost":1,"ask":"hello","n","tag"}` | the tag fits the shared key | `{"frost":1,"n","port","tag"}` |

`tag` is the first 16 bytes of `HMAC(K, "find" ‖ n)`, in the answer of `HMAC(K, "here" ‖ n ‖ port)`, in hex; `n` and the
port go in as text. To anybody else the phone doesn't answer.

## The first meeting

Everything over TCP is a frame: four bytes of length (big endian) and that many bytes, at most 4 MB.

1. computer: `{"k":"pair","commit":SHA256(pkA ‖ nA),"id","name"}`
2. phone: `{"pk":pkB,"n":nB,"id","name"}`
3. computer: `{"pk":pkA,"n":nA}`; the phone checks it against the commitment

The keys are new P-256 points (65 bytes, uncompressed), the `n`s 16 random bytes, all in hex.

- `T = SHA256` over the parts `"frost link 1", pkA, pkB, nA, nB, idA, nameA, idB, nameB`, each with its length (4 bytes) in front
- `K = HMAC(T, Z ‖ "key")`, `Z` being the x coordinate of the shared point
- the digits both show: the first four bytes of `HMAC(T, "code")` as a number, modulo 1 000 000

Somebody in the middle would have two different `T`s, and because of the commitment can't look for keys that give the
same digits: one try, one chance in a million, and the user would have to say yes to it. After that both send, sealed as
below, `{"k":"yes"}` or `{"k":"no"}`. Both `yes`: `K` is kept, the computer hangs up and calls anew.

## Every later call

1. computer: `{"k":"hello","n":nA}`
2. phone: `{"n":nB}`

From here on frames are sealed with AES-256-GCM. The computer's key is `HMAC(K, "pc" ‖ nA ‖ nB)`, the phone's
`HMAC(K, "phone" ‖ nA ‖ nB)`; the nonce is four zero bytes and the number of the frame (8 bytes, from 0) in that direction.
A frame that doesn't open ends the call. Both start with `{"k":"ping"}`, which is what proves who they are, and repeat it
after 18 quiet seconds; after 50 without a word the other one is gone.

## What is said

| `k` | from | what |
| --- | --- | --- |
| `me` | both | `have`: the newest visit (seconds) of the other one's that arrived here |
| `tabs` | both | `tabs`: open tabs `{url,title,at}`; never private ones |
| `visits` | both | `list`: `{url,title,at,times}`, oldest first, only newer than the other's `have` |
| `favs` | phone | `rev`, `list`: its favourites |
| `favs_set` | computer | `rev`, `list`: what both should have; the phone takes it only if nothing changed there since `rev` |
| `favs_ok` | phone | `rev`: taken |
| `open` | both | `id`, `url`, `title`: a page sent over (http and https only) |
| `text` | both | `id`, `text`: for the clipboard |
| `ack` | both | `id`: an `open` or a `text` arrived |
| `forget` | both | the two are parted; the key is thrown away |

An `open` or a `text` is kept until its `ack`, so it can be sent while the other one is away; the receiver remembers the
last ids, so nothing comes twice. Favourites are merged by the computer, which remembers what both had when they last
agreed: something missing on one side since then was removed there on purpose.
