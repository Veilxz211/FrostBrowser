//! Stan zapisywany na dysku i liczenie czasu gier. Bez Windows, żeby dało się to testować wszędzie.
use serde::{Deserialize, Serialize};

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Game {
    pub id: String,
    pub name: String,
    pub seconds: i64,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Session {
    pub id: String,
    pub started: i64,
    pub ended: i64,
    pub games: Vec<Game>,
}

impl Session {
    pub fn seconds(&self) -> i64 {
        self.games.iter().map(|g| g.seconds).sum()
    }
}

#[derive(Serialize, Deserialize, Clone, Debug, Default, PartialEq)]
#[serde(default)]
pub struct State {
    pub device: String,
    pub token: String,
    pub phone_name: String,
    pub phone_ip: String,
    pub launcher: String,
    /// Telefon choć raz się do nas dostał, więc zapora go wpuszcza.
    pub heard: bool,
    pub current: Option<Session>,
    pub current_sent: bool,
    pub queue: Vec<Session>,
    pub cancelled: Vec<String>,
}

#[derive(Debug, PartialEq)]
pub enum Change {
    None,
    Started,
    Progress,
    Ended(Session),
    Dropped,
}

/// Przerwa bez gry, po której sesja się kończy. Zmiana gry albo restart mieści się w środku.
pub const BREAK: i64 = 180;
/// Krótsze sesje to otwarcie gry przez pomyłkę.
pub const SHORTEST: i64 = 60;

impl State {
    pub fn pending(&self) -> bool {
        !self.queue.is_empty() || !self.cancelled.is_empty() || (self.current.is_some() && !self.current_sent)
    }

    /// Jedno zerknięcie na Steama. `since` to sekundy od poprzedniego zerknięcia.
    pub fn tick(&mut self, now: i64, since: i64, game: Option<(&str, &str)>, new_id: impl FnOnce() -> String) -> Change {
        let slept = !(0..=60).contains(&since); // komputer spał albo ktoś przestawił zegar
        if let Some(s) = &self.current {
            if now - s.ended > BREAK || (slept && now < s.started) {
                return self.finish();
            }
        }
        let Some((id, name)) = game else { return Change::None };
        let started = self.current.is_none();
        let s = self.current.get_or_insert_with(|| Session { id: new_id(), started: now, ended: now, games: vec![] });
        if started {
            self.current_sent = false;
        }
        let known = s.games.iter().any(|g| g.id == id);
        if !known {
            s.games.push(Game { id: id.into(), name: name.into(), seconds: 0 });
        }
        let g = s.games.iter_mut().find(|g| g.id == id).unwrap();
        if !name.is_empty() {
            g.name = name.into();
        }
        if !started && !slept {
            g.seconds += since;
        }
        s.ended = now;
        if started { Change::Started } else { Change::Progress }
    }

    /// Kończy sesję w chwili, gdy ostatnio było widać grę.
    pub fn finish(&mut self) -> Change {
        let Some(mut s) = self.current.take() else { return Change::None };
        let sent = std::mem::take(&mut self.current_sent);
        if s.seconds() < SHORTEST {
            if sent {
                self.cancelled.push(s.id);
            }
            return Change::Dropped;
        }
        s.games.sort_by_key(|g| -g.seconds);
        self.queue.push(s.clone());
        Change::Ended(s)
    }
}

pub fn duration(seconds: i64) -> String {
    let m = seconds / 60;
    match (m / 60, m % 60) {
        (0, 0) => "mniej niż minuta".into(),
        (0, m) => format!("{m} min"),
        (h, 0) => format!("{h} h"),
        (h, m) => format!("{h} h {m} min"),
    }
}

/// Wartość klucza z plików Steama (VDF): `"name"  "Hollow Knight"`.
pub fn vdf_values(text: &str, key: &str) -> Vec<String> {
    text.lines()
        .filter_map(|l| {
            let mut p = quoted(l.trim());
            (p.next()?.eq_ignore_ascii_case(key)).then(|| p.next()).flatten()
        })
        .collect()
}

fn quoted(line: &str) -> impl Iterator<Item = String> + '_ {
    let mut c = line.chars();
    std::iter::from_fn(move || {
        c.by_ref().find(|&x| x == '"')?;
        let mut out = String::new();
        loop {
            match c.next()? {
                '"' => return Some(out),
                '\\' => out.push(c.next()?),
                x => out.push(x),
            }
        }
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run(s: &mut State, from: i64, to: i64, game: Option<(&str, &str)>) -> Vec<Change> {
        (from..to).step_by(5).map(|t| s.tick(t, 5, game, || "s".into())).filter(|c| !matches!(c, Change::None | Change::Progress)).collect()
    }

    #[test]
    fn session_with_two_games() {
        let mut s = State::default();
        assert_eq!(run(&mut s, 0, 605, Some(("1", "Jaskinia"))), [Change::Started]);
        assert!(s.pending());
        s.current_sent = true;
        assert!(run(&mut s, 605, 705, None).is_empty(), "krótka przerwa nie kończy sesji");
        run(&mut s, 705, 2005, Some(("2", "Latarnia")));
        let end = run(&mut s, 2005, 2300, None);
        let Change::Ended(x) = &end[0] else { panic!("{end:?}") };
        assert_eq!((x.started, x.ended), (0, 2000));
        assert_eq!(x.games.iter().map(|g| (g.name.as_str(), g.seconds)).collect::<Vec<_>>(), [("Latarnia", 1300), ("Jaskinia", 600)]);
        assert_eq!(s.queue.len(), 1);
        assert!(s.current.is_none());
    }

    #[test]
    fn mistake_is_dropped_and_cancelled() {
        let mut s = State::default();
        run(&mut s, 0, 30, Some(("1", "X")));
        s.current_sent = true;
        assert_eq!(run(&mut s, 30, 300, None), [Change::Dropped]);
        assert_eq!(s.cancelled, ["s"]);
        assert!(s.queue.is_empty());
    }

    #[test]
    fn sleep_is_not_play() {
        let mut s = State::default();
        run(&mut s, 0, 605, Some(("1", "X")));
        // komputer spał godzinę z włączoną grą
        assert!(matches!(s.tick(4200, 3600, Some(("1", "X")), || "t".into()), Change::Ended(x) if x.ended == 600 && x.seconds() == 600));
        // krótkie uśpienie: gra dalej, ale bez doliczania
        let mut s = State::default();
        run(&mut s, 0, 605, Some(("1", "X")));
        assert_eq!(s.tick(720, 120, Some(("1", "X")), || "t".into()), Change::Progress);
        assert_eq!(s.current.unwrap().seconds(), 600);
    }

    #[test]
    fn restart_after_power_loss() {
        let mut s = State::default();
        run(&mut s, 0, 605, Some(("1", "X")));
        let mut again: State = serde_json::from_str(&serde_json::to_string(&s).unwrap()).unwrap();
        assert!(matches!(again.tick(9000, 0, None, || "t".into()), Change::Ended(x) if x.ended == 600));
    }

    #[test]
    fn steam_files() {
        let acf = "\"AppState\"\n{\n\t\"appid\"\t\t\"367520\"\n\t\"name\"\t\t\"Zażółć \\\"gęślą\\\"\"\n}";
        assert_eq!(vdf_values(acf, "name"), ["Zażółć \"gęślą\""]);
        assert_eq!(vdf_values("\t\t\"path\"\t\t\"D:\\\\Gry\\\\Steam\"\n\"path\"", "path"), ["D:\\Gry\\Steam"]);
    }

    #[test]
    fn words() {
        assert_eq!([duration(30), duration(60), duration(3600), duration(5000)], ["mniej niż minuta", "1 min", "1 h", "1 h 23 min"]);
    }
}
