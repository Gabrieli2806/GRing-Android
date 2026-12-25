use super::*;
use crate::pulse::{shape, unpack};

/// A ring made of canned answers. It also keeps every frame it was sent.
struct FakeRing {
    tx: broadcast::Sender<Vec<u8>>,
    sent: Arc<Mutex<Vec<Vec<u8>>>>,
}

const SERIAL: &str = "TESTSERIAL000001";
const KEY: &str = "000102030405060708090a0b0c0d0e0f";

impl FrameWriter for FakeRing {
    fn write(&self, d: Vec<u8>) {
        self.sent.lock().unwrap().push(d.clone());
        let answer = match d.as_slice() {
            [0x18, 0x03, 0x08, ..] => Some([vec![0x19, 0x11, 0x00], SERIAL.as_bytes().to_vec()].concat()),
            [0x24, ..] => Some(vec![0x25, 0x01, 0x01]), // it already has a key
            [0x2f, _, 0x2b, ..] => Some([vec![0x2f, 0x10, 0x2c], vec![7; 15]].concat()),
            [0x2f, _, 0x2d, ..] => Some(vec![0x2f, 0x02, 0x2e, 0x00]),
            _ => None,
        };
        if let Some(a) = answer {
            let _ = self.tx.send(a);
        }
    }
}

fn ring() -> (Arc<RingSession>, Arc<Mutex<Vec<Vec<u8>>>>) {
    struct Late(Mutex<Option<FakeRing>>);
    struct Shared(Arc<Late>);
    impl FrameWriter for Shared {
        fn write(&self, d: Vec<u8>) {
            if let Some(r) = self.0 .0.lock().unwrap().as_ref() {
                r.write(d)
            }
        }
    }
    let late = Arc::new(Late(Mutex::new(None)));
    let s = RingSession::new(Box::new(Shared(late.clone())));
    let sent = Arc::new(Mutex::new(Vec::new()));
    *late.0.lock().unwrap() = Some(FakeRing { tx: s.tx.clone(), sent: sent.clone() });
    (s, sent)
}

#[test]
fn keys_must_be_32_hex_characters() {
    assert!(parse_key(&format!(" {KEY}\n")).is_ok());
    assert!(matches!(parse_key("00"), Err(RingError::BadKey)));
    assert!(matches!(parse_key(&"zz".repeat(16)), Err(RingError::BadKey)));
}

#[tokio::test]
async fn reset_never_reaches_a_ring_that_was_not_confirmed() {
    let (s, sent) = ring();
    for other in ["SOMEOTHERRING", "", "0001"] {
        let r = s.factory_reset(KEY.into(), other.into()).await;
        assert!(matches!(r, Err(RingError::WrongRing { ref serial }) if serial == SERIAL), "{r:?}");
    }
    assert!(sent.lock().unwrap().iter().all(|f| f[0] != 0x1a), "a reset was sent");
    // And the same ring does get it once it is confirmed.
    s.factory_reset(KEY.into(), SERIAL.into()).await.unwrap();
    assert_eq!(sent.lock().unwrap().iter().filter(|f| f[0] == 0x1a).count(), 1);
}

#[tokio::test]
async fn a_ring_with_a_key_refuses_a_new_one() {
    let (s, _) = ring();
    assert!(matches!(s.install_key(KEY.into()).await, Err(RingError::KeyRejected { .. })));
}

#[tokio::test]
async fn stop_ends_a_wait() {
    let (s, _) = ring();
    let run = s.clone();
    let t = tokio::spawn(async move { run.check_key(KEY.into()).await });
    tokio::time::sleep(Duration::from_millis(50)).await;
    s.stop();
    let r = tokio::time::timeout(Duration::from_secs(1), t).await.expect("stopped in time").unwrap();
    assert!(r.is_err());
}

/// A ring that also has oxygen: `modes` are the ones it takes, `reads` whether it then measures.
struct Air { tx: Mutex<Option<broadcast::Sender<Vec<u8>>>>, sent: Mutex<Vec<Vec<u8>>>, mode: Mutex<u8>, modes: Vec<u8>, reads: bool }

struct AirWriter(Arc<Air>);
impl FrameWriter for AirWriter {
    fn write(&self, d: Vec<u8>) {
        let a = &self.0;
        a.sent.lock().unwrap().push(d.clone());
        let mut mode = a.mode.lock().unwrap();
        let answer = match d.as_slice() {
            [0x2f, _, 0x2b, ..] => [vec![0x2f, 0x10, 0x2c], vec![7; 15]].concat(),
            [0x2f, _, 0x2d, ..] => vec![0x2f, 0x02, 0x2e, 0x00],
            [0x2f, _, 0x20, f] => vec![0x2f, 0x06, 0x21, *f, *mode, 0, 0, 0],
            [0x2f, _, 0x22, f, m] => {
                let ok = *m < 2 || a.modes.contains(m);
                if ok { *mode = *m }
                vec![0x2f, 0x03, 0x23, *f, if ok { 0 } else { 2 }]
            }
            [0x2f, _, 0x26, f, _] => vec![0x2f, 0x03, 0x27, *f, 0],
            // 95 % from last night, or 98 % from right now.
            [0x2f, _, 0x24, f] => {
                let (age, p) = if a.reads && *mode > 1 { (1, 98) } else { (900u16, 95) };
                [vec![0x2f, 0x0e, 0x25, *f, 0, 0, 0], age.to_le_bytes().to_vec(), vec![0, 0, 0, p, 60, 0, 0]].concat()
            }
            _ => return,
        };
        if let Some(tx) = a.tx.lock().unwrap().as_ref() { let _ = tx.send(answer); }
    }
}

struct Quiet;
impl OxygenListener for Quiet { fn on_oxygen(&self, _: u32, _: Option<u8>) {} }

fn air(was: u8, modes: &[u8], reads: bool) -> (Arc<RingSession>, Arc<Air>) {
    let a = Arc::new(Air { tx: Mutex::new(None), sent: Mutex::default(), mode: Mutex::new(was), modes: modes.to_vec(), reads });
    let s = RingSession::new(Box::new(AirWriter(a.clone())));
    *a.tx.lock().unwrap() = Some(s.tx.clone());
    (s, a)
}

#[tokio::test(start_paused = true)]
async fn oxygen_is_only_a_new_reading_and_the_ring_goes_back() {
    for (was, modes, reads, percent, refused) in [(1, &[2u8, 3][..], true, Some(98), false), (0, &[3], true, Some(98), false), (1, &[2, 3], false, None, false), (1, &[], true, None, true)] {
        let (s, a) = air(was, modes, reads);
        let r = s.measure_oxygen(KEY.into(), 90, Box::new(Quiet)).await.unwrap();
        assert_eq!((r.percent, r.refused, r.restored), (percent, refused, true), "{r:?}");
        assert_eq!(*a.mode.lock().unwrap(), was, "{r:?}");
    }
}

#[tokio::test(start_paused = true)]
async fn stopping_oxygen_puts_the_ring_back() {
    let (s, a) = air(1, &[2, 3], false);
    let run = s.clone();
    let t = tokio::spawn(async move { run.measure_oxygen(KEY.into(), 90, Box::new(Quiet)).await });
    tokio::time::sleep(Duration::from_secs(10)).await;
    assert_eq!(*a.mode.lock().unwrap(), 2);
    s.stop();
    assert!(matches!(t.await.unwrap(), Err(RingError::Stopped)));
    assert_eq!(*a.mode.lock().unwrap(), 1);
}

#[tokio::test(start_paused = true)]
async fn silence_is_not_a_rejected_key() {
    /// Answers nothing, or only the nonce, or says that the key is wrong.
    struct Mute(Mutex<Option<broadcast::Sender<Vec<u8>>>>, u8);
    struct W(Arc<Mute>);
    impl FrameWriter for W {
        fn write(&self, d: Vec<u8>) {
            let answer = match d.as_slice() {
                [0x18, ..] => [vec![0x19, 0x11, 0x00], SERIAL.as_bytes().to_vec()].concat(),
                [0x2f, _, 0x2b, ..] if self.0 .1 > 0 => [vec![0x2f, 0x10, 0x2c], vec![7; 15]].concat(),
                [0x2f, _, 0x2d, ..] if self.0 .1 > 1 => vec![0x2f, 0x02, 0x2e, 0x01],
                _ => return,
            };
            if let Some(tx) = self.0 .0.lock().unwrap().as_ref() { let _ = tx.send(answer); }
        }
    }
    for level in 0..3 {
        let m = Arc::new(Mute(Mutex::new(None), level));
        let s = RingSession::new(Box::new(W(m.clone())));
        *m.0.lock().unwrap() = Some(s.tx.clone());
        let r = s.check_key(KEY.into()).await;
        if level < 2 { assert!(matches!(r, Err(RingError::Link { .. })), "{level}"); } else { assert!(matches!(r, Err(RingError::KeyRejected { .. })), "{level}"); }
    }
}

#[tokio::test(start_paused = true)]
async fn a_pulse_cut_short_is_not_a_success() {
    struct Beats;
    impl BeatListener for Beats { fn on_beat(&self, _: u16, _: u16) {} }
    let (s, a) = air(1, &[3], false);
    let run = s.clone();
    let t = tokio::spawn(async move { run.live_pulse(KEY.into(), 120, Box::new(Beats)).await });
    tokio::time::sleep(Duration::from_secs(5)).await;
    s.stop();
    assert!(matches!(t.await.unwrap(), Err(RingError::Stopped)));
    // And the ring was told to go back to measuring by itself.
    assert!(a.sent.lock().unwrap().iter().any(|f| f[..] == [0x2f, 0x03, 0x22, 0x02, 0x01]));
}

#[tokio::test(start_paused = true)]
async fn motion_arrives_and_is_told_to_stop() {
    struct Keep(Arc<Mutex<Vec<(i16, i16, i16)>>>);
    impl MotionListener for Keep { fn on_motion(&self, x: i16, y: i16, z: i16) { self.0.lock().unwrap().push((x, y, z)) } }
    let (s, a) = air(1, &[], false);
    let got = Arc::new(Mutex::new(Vec::new()));
    let (run, keep) = (s.clone(), Keep(got.clone()));
    let t = tokio::spawn(async move { run.live_motion(KEY.into(), 300, Box::new(keep)).await });
    tokio::time::sleep(Duration::from_secs(5)).await;
    s.push_frame(vec![0x33, 14, 50, 1, 1, 0, 0xff, 0xff, 0, 1, 2, 0, 3, 0, 4, 0]);
    tokio::time::sleep(Duration::from_secs(1)).await;
    assert_eq!(*got.lock().unwrap(), vec![(1, -1, 256), (2, 3, 4)]);
    let start = [0x06, 0x07, 0x20, 0, 0, 0, 5, 0, 0];
    assert!(a.sent.lock().unwrap().iter().any(|f| f[..] == start));
    s.stop();
    assert!(matches!(t.await.unwrap(), Err(RingError::Stopped)));
    assert_eq!(a.sent.lock().unwrap().last().unwrap()[..], [0x06, 0x04, 0, 0, 0, 0]);
}

#[test]
fn raw_signal_starts_at_the_first_absolute_value() {
    let (mut last, mut out) = (None, Vec::new());
    unpack(&[5, 5, 0x80, 0x10, 0x00, 0x00, 1, 0xff], &mut last, &mut out);
    unpack(&[2, 0x80, 0xff, 0xff, 0xff], &mut last, &mut out);
    assert_eq!(out, vec![16.0, 17.0, 16.0, 18.0, -1.0]);
}

/// Beats at `bpm` whose top comes after `rise` seconds and whose echo has height `echo`.
fn beats(bpm: f64, rise: f64, echo: f64, flip: bool) -> Vec<f64> {
    let g = |t: f64, at: f64, w: f64| (-((t - at) / w).powi(2)).exp();
    (0..1500).map(|i| {
        let t = i as f64 / 140.0;
        let p = t % (60.0 / bpm);
        let v = g(p, rise + 0.08, rise * 0.62) + echo * g(p, rise + 0.36, 0.11) + 0.3 * (t * 0.9).sin();
        1000.0 * if flip { -v } else { v }
    }).collect()
}

#[test]
fn pulse_shape_sees_the_rate_the_rise_and_the_echo() {
    let a = shape(&beats(56.0, 0.14, 0.2, false)).expect("a clean signal");
    assert!((a.bpm - 56.0).abs() < 2.0, "{a:?}");
    let slow = shape(&beats(56.0, 0.20, 0.2, false)).unwrap();
    assert!((120.0..260.0).contains(&a.rise_ms) && slow.rise_ms > a.rise_ms + 25.0, "{a:?} {slow:?}");
    let b = shape(&beats(56.0, 0.14, 0.5, false)).unwrap();
    assert!(b.late > a.late + 0.08, "{a:?} {b:?}");
    let c = shape(&beats(56.0, 0.14, 0.2, true)).unwrap();
    assert!((c.rise_ms - a.rise_ms).abs() < 25.0, "upside down must not matter: {a:?} {c:?}");
    assert!(shape(&vec![5.0; 1500]).is_none());
    // Noise is not a pulse.
    let mut n = 7u32;
    let noise: Vec<f64> = (0..1500).map(|_| { n = n.wrapping_mul(1664525).wrapping_add(1013904223); (n >> 16) as f64 }).collect();
    assert!(shape(&noise).is_none());
}

#[test]
fn close_spans_join_and_short_ones_go() {
    assert_eq!(signals::join(vec![(0, 5000), (6000, 9000), (50_000, 50_100)], 2700, 3600), vec![(0, 9000)]);
}

#[test]
fn signals_come_out_with_wall_clock_times() {
    let path = std::env::temp_dir().join(format!("gring-signals-{}.db", std::process::id()));
    let _ = std::fs::remove_file(&path);
    let db = path.to_str().unwrap().to_string();
    let t0 = 1_798_000_000i64; // the ring's counter is 100000 at this moment
    drop(Store::open(&db).unwrap());
    {
        let c = rusqlite::Connection::open(&db).unwrap();
        let put = |tag: u8, ds: i64, body: Vec<u8>| {
            let j = oura_protocol::events::decode_event_body(tag, &body).map(|v| v.to_string());
            c.execute("INSERT INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix) VALUES ('S', ?1, ?2, ?3, ?4, ?5, ?6)",
                rusqlite::params![tag, oura_protocol::events::event_name(tag), ds, body, j, t0 + 40_000]).unwrap();
        };
        let mut mark = (t0 as u32).to_le_bytes().to_vec();
        mark.extend([0, 0, 0, 0, 0]);
        put(0x42, 100_000, mark);
        // An eight-hour bed starting an hour later.
        let (a, b) = (100_000u32 + 36_000, 100_000u32 + 36_000 + 8 * 36_000);
        put(0x76, b as i64 + 10, [a.to_le_bytes(), b.to_le_bytes()].concat());
        put(0x5d, b as i64, vec![50, 60, 52, 64]);
        put(0x50, 110_000, vec![0, 10, 35, 40]);
        put(0x75, 200_000, 3465i16.to_le_bytes().to_vec());
    }
    let v = signals::build(&db, 30, t0 + 41_000).unwrap();
    assert_eq!(v["beds"], serde_json::json!([[t0 + 3600, t0 + 3600 + 8 * 3600]]), "{v}");
    assert_eq!(v["hrv"].as_array().unwrap().len(), 2, "{v}");
    assert_eq!(v["hrv"][1][1], 64.0);
    assert_eq!(v["met"].as_array().unwrap().len(), 2, "rest is left out: {v}");
    assert_eq!(v["temp"][0][1], 34.65);
    let _ = std::fs::remove_file(&path);
}

/// Not a check: writes a database with invented readings, to try the app without a ring.
/// `GRING_DEMO=demo.db cargo test --lib -- --ignored demo`
#[test]
#[ignore]
fn demo_database() {
    let path = std::env::var("GRING_DEMO").expect("GRING_DEMO says where to write");
    let _ = std::fs::remove_file(&path);
    drop(Store::open(&path).unwrap());
    let c = rusqlite::Connection::open(&path).unwrap();
    c.execute_batch("BEGIN").unwrap();
    let now = now() as i64;
    let midnight = now - (now - 5 * 3600).rem_euclid(86_400); // midnight in New York, near enough
    let t0 = midnight - 45 * 86_400;
    let put = |tag: u8, unix: i64, body: &[u8], j: serde_json::Value| {
        c.execute("INSERT OR IGNORE INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix) VALUES ('DEMO', ?1, 'demo', ?2, ?3, ?4, ?5)",
            rusqlite::params![tag, (unix - t0) * 10 + 1000 + (tag as i64 % 10), body, j.to_string(), (unix + 7200).min(now)]).unwrap();
    };
    let mut mark = (t0 as u32).to_le_bytes().to_vec();
    mark.extend([0, 0, 0, 0, 0]);
    let j = oura_protocol::events::decode_event_body(0x42, &mark).unwrap();
    c.execute("INSERT INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix) VALUES ('DEMO', 66, 'demo', 1000, ?1, ?2, ?3)", rusqlite::params![mark, j.to_string(), t0]).unwrap();
    c.execute("INSERT INTO readings (serial, kind, value, captured_unix) VALUES ('DEMO', 'battery_percent', 83, ?1)", [now]).unwrap();
    let mut seed = 2806u32;
    let mut rnd = move |n: u32| { seed = seed.wrapping_mul(1664525).wrapping_add(1013904223); ((seed >> 16) % n) as i64 };
    for d in 0..45i64 {
        let day = t0 + (d + 1) * 86_400;
        let bed = day - 3600 + rnd(50) * 60;
        let wake = (day + 6 * 3600 + rnd(70) * 60).min(now - 600);
        let mut t = bed;
        while t < wake {
            let p = (t - bed) as f64 / 5400.0 * std::f64::consts::TAU;
            let part = (t - bed) as f64 / (wake - bed) as f64;
            let hr = 52.0 + 5.0 * part + 3.0 * p.sin() + rnd(3) as f64;
            let moving = rnd(40) == 0;
            put(0x6a, t, &[], serde_json::json!({"average_hr": hr, "breath": 14.0 + p.cos(), "breath_v": 1.0 + p.sin() + part, "motion_count": if moving { 12 } else { 0 }, "sleep_state": i32::from(!moving)}));
            if (t - bed) % 300 < 60 {
                put(0x80, t, &[], serde_json::json!({"hr_bpm": [hr, hr + 1.0, hr - 1.0, hr]}));
                put(0x5d, t, &[], serde_json::json!({"hr_bpm": [hr], "rmssd_ms": [48 + rnd(18) + (d % 5)]}));
                put(0x75, t, &[], serde_json::json!({"temps_c": [34.5 + rnd(8) as f64 / 20.0]}));
                put(0x8b, t, &[], serde_json::json!({"r": vec![0.5 + rnd(10) as f64 / 500.0; 6]}));
            }
            t += 60;
        }
        for k in 1..6 {
            let at = bed + k * 3600;
            if at >= wake { break; }
            for (i, part) in beats(52.0 + rnd(4) as f64, 0.14, 0.2 + rnd(5) as f64 / 100.0, false).chunks(60).enumerate() {
                let body: Vec<u8> = part.iter().flat_map(|v| { let b = (*v as i32).to_le_bytes(); [0x80, b[0], b[1], b[2]] }).collect();
                c.execute("INSERT OR IGNORE INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix) VALUES ('DEMO', 129, 'demo', ?1, ?2, '{}', ?3)", rusqlite::params![(at - t0) * 10 + 1000 + i as i64 * 4, body, at + 7200]).unwrap();
            }
        }
        let mut t = wake;
        while t < (day + 23 * 3600).min(now - 300) {
            let h = (t - day) / 3600;
            let walk = h == 17 && d % 2 == 0;
            put(0x80, t, &[], serde_json::json!({"hr_bpm": vec![if walk { 118 } else { 66 } + rnd(12); 4]}));
            put(0x50, t, &[], serde_json::json!({"met": (0..5).map(|_| if walk { 4.2 } else { 1.0 + rnd(16) as f64 / 10.0 }).collect::<Vec<_>>()}));
            t += 300;
        }
    }
    c.execute_batch("COMMIT").unwrap();
    println!("{}", signals::build(&path, 45, now).unwrap()["pulse"]);
}
