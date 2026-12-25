//! Reduces the ring's events to small series with wall-clock times (Unix seconds).
//!
//! Series in five-minute steps, `[time, …]`: `hr` (median, high), `hrv` (rmssd ms), `temp` (°C),
//! `spo2` (%), `ratio` (the ring's optical ratio, for rings that send no percentage), and `sleep`
//! (pulse, breaths/min, spread of the breath, motion, share of the time the ring calls asleep).
//! `met`: `[time, MET]` for each minute above rest. `beds`: `[start, end]`.
//! `stages`: `[start, "DLRA…"]` with one letter per 30 s, from the ring itself.
//! `pulse`: `[time, rise, width, area, late, bpm]` for each recording of raw signal.

use std::collections::BTreeMap;

use rusqlite::{Connection, OpenFlags};
use serde_json::{json, Value};

use crate::pulse;
use crate::ring_time::{ClockSource, RingClock};

const SLOT: i64 = 300;
const STAGE_S: i64 = 30;

#[derive(Default)]
struct Slots(BTreeMap<i64, Vec<f64>>);

impl Slots {
    fn add(&mut self, unix: f64, v: f64) {
        self.0.entry((unix as i64).div_euclid(SLOT) * SLOT).or_default().push(v);
    }
    fn at(v: &mut [f64], q: f64) -> f64 {
        v.sort_by(f64::total_cmp);
        v[((v.len() - 1) as f64 * q).round() as usize]
    }
    fn medians(self, least: usize, digits: i32) -> Vec<Value> {
        self.0.into_iter().filter(|(_, v)| v.len() >= least).map(|(t, mut v)| json!([t, round(Self::at(&mut v, 0.5), digits)])).collect()
    }
}

fn round(v: f64, digits: i32) -> f64 {
    let k = 10f64.powi(digits);
    (v * k).round() / k
}

fn numbers<'a>(v: &'a Value, key: &str) -> impl Iterator<Item = f64> + 'a {
    v[key].as_array().into_iter().flatten().filter_map(Value::as_f64)
}

/// Joins spans that overlap or are close, and drops the short ones.
pub(crate) fn join(mut spans: Vec<(i64, i64)>, gap: i64, least: i64) -> Vec<(i64, i64)> {
    spans.retain(|s| s.1 > s.0);
    spans.sort_unstable();
    let mut out: Vec<(i64, i64)> = Vec::new();
    for s in spans {
        match out.last_mut() {
            Some(l) if s.0 - l.1 <= gap => l.1 = l.1.max(s.1),
            _ => out.push(s),
        }
    }
    out.retain(|s| s.1 - s.0 >= least);
    out
}

pub fn build(db: &str, days: u32, now: i64) -> rusqlite::Result<Value> {
    let conn = Connection::open_with_flags(db, OpenFlags::SQLITE_OPEN_READ_ONLY | OpenFlags::SQLITE_OPEN_URI)?;
    let relation = oura_store::storage::clock_events_relation(&conn);
    // The clock needs the whole history, but only the time marks' contents.
    let marks: Vec<(i64, u8, String, i64)> = conn
        .prepare(&format!(
            "SELECT ring_timestamp, tag, CASE WHEN tag IN (66, 133) THEN COALESCE(decoded_json, '') ELSE '' END, captured_unix \
             FROM {relation} WHERE decoded_json IS NOT NULL OR (tag = 65 AND LENGTH(body) >= 14) ORDER BY captured_unix, id"
        ))?
        .query_map([], |r| Ok((r.get(0)?, r.get::<_, i64>(1)? as u8, r.get(2)?, r.get(3)?)))?
        .collect::<Result<_, _>>()?;
    let battery: Option<(i64, i64)> = conn
        .query_row("SELECT captured_unix, value FROM readings WHERE kind = 'battery_percent' ORDER BY captured_unix DESC LIMIT 1", [], |r| Ok((r.get(0)?, r.get::<_, f64>(1)? as i64)))
        .ok();
    if marks.is_empty() {
        return Ok(json!({ "events": 0, "battery": battery }));
    }
    let clock = RingClock::from_events(&marks);
    let from = now - days as i64 * 86_400;
    let when = |ds: i64, captured: i64| -> Option<f64> {
        let r = clock.resolve(ds, captured);
        // Without a trustworthy time an event has no place on the calendar, so it is left out.
        (r.source != ClockSource::Undated && r.unix >= from as f64 && r.unix <= (now + 3600) as f64).then_some(r.unix)
    };

    let (mut hr, mut hrv, mut temp, mut spo2, mut ratio) = (Slots::default(), Slots::default(), Slots::default(), Slots::default(), Slots::default());
    let mut sleep: BTreeMap<i64, Vec<[f64; 5]>> = BTreeMap::new();
    let mut met: BTreeMap<i64, f64> = BTreeMap::new();
    let mut beds: BTreeMap<i64, i64> = BTreeMap::new();
    let mut asleep: Vec<(i64, i64)> = Vec::new();
    let mut stages: Vec<(i64, i64, String)> = Vec::new(); // (tag, end, letters)
    let mut page: BTreeMap<i64, i64> = BTreeMap::new();
    let mut undated = 0u32;
    let mut bursts: Vec<(f64, f64, Option<i32>, Vec<f64>)> = Vec::new(); // (start, last, level, samples)

    let mut st = conn.prepare(
        "SELECT ring_timestamp, tag, decoded_json, captured_unix, CASE WHEN tag = 129 THEN body END FROM events \
         WHERE captured_unix >= ?1 AND decoded_json IS NOT NULL AND tag IN (75, 78, 80, 90, 93, 106, 111, 117, 118, 128, 129, 139) ORDER BY captured_unix, id",
    )?;
    let mut rows = st.query([from])?;
    while let Some(r) = rows.next()? {
        let (ds, tag, captured): (i64, i64, i64) = (r.get(0)?, r.get(1)?, r.get(3)?);
        let Some(at) = when(ds, captured) else {
            undated += 1;
            continue;
        };
        if tag == 129 {
            let body: Vec<u8> = r.get(4)?;
            if bursts.last().map_or(true, |b| !(0.0..2.0).contains(&(at - b.1))) {
                bursts.push((at, at, None, Vec::new()));
            }
            let b = bursts.last_mut().expect("just pushed");
            b.1 = at;
            pulse::unpack(&body, &mut b.2, &mut b.3);
            continue;
        }
        let Ok(v) = serde_json::from_str::<Value>(r.get_ref(2)?.as_str().unwrap_or("")) else { continue };
        match tag {
            // Beats that the ring's own quality check accepted.
            0x80 => numbers(&v, "hr_bpm").filter(|b| (30.0..=220.0).contains(b)).for_each(|b| hr.add(at, b)),
            // Five-minute averages; the event's time is that of the last one.
            0x5d => {
                let n = v["hr_bpm"].as_array().map_or(0, Vec::len);
                for (i, (h, ms)) in numbers(&v, "hr_bpm").zip(numbers(&v, "rmssd_ms")).enumerate() {
                    let t = at - (n - 1 - i) as f64 * 300.0;
                    if (30.0..=220.0).contains(&h) {
                        // Weighs like the beats it stands for, so it passes the minimum below.
                        (0..3).for_each(|_| hr.add(t, h));
                    }
                    if ms > 0.0 {
                        hrv.add(t, ms);
                    }
                }
            }
            0x75 => numbers(&v, "temps_c").filter(|c| (20.0..=43.0).contains(c)).for_each(|c| temp.add(at, c)),
            0x6f => numbers(&v, "spo2_percent").filter(|p| (70.0..=100.0).contains(p)).for_each(|p| spo2.add(at, p)),
            0x8b => numbers(&v, "r").filter(|r| (0.2..=2.0).contains(r)).for_each(|r| ratio.add(at, r)),
            0x6a => {
                let f = |k: &str| v[k].as_f64().unwrap_or(0.0);
                let is_asleep = f("sleep_state") == 1.0;
                sleep.entry((at as i64).div_euclid(SLOT) * SLOT).or_default().push([f("average_hr"), f("breath"), f("breath_v"), f("motion_count"), is_asleep as i32 as f64]);
                if is_asleep {
                    asleep.push((at as i64 - 60, at as i64));
                }
            }
            0x50 => numbers(&v, "met").enumerate().filter(|(_, m)| *m >= 1.3).for_each(|(i, m)| {
                met.insert(((at as i64) / 60 + i as i64) * 60, m);
            }),
            0x76 => {
                if let (Some(a), Some(b)) = (v["bedtime_start_ds"].as_i64(), v["bedtime_end_ds"].as_i64()) {
                    if let (Some(a), Some(b)) = (when(a, captured), when(b, captured)) {
                        let end = beds.entry(a as i64).or_insert(b as i64);
                        *end = (*end).max(b as i64);
                    }
                }
            }
            0x4b | 0x4e | 0x5a => {
                let letters: String = v["phases"].as_array().into_iter().flatten().filter_map(Value::as_str)
                    .map(|p| match p { "deep" => 'D', "light" => 'L', "rem" => 'R', _ => 'A' }).collect();
                let n = v["header"].as_i64().unwrap_or(0);
                // Pages count up from zero and are written together when the night has been analysed.
                match stages.iter_mut().rev().find(|s| s.0 == tag) {
                    Some(s) if page.get(&tag) == Some(&(n - 1)) && at as i64 - s.1 < 600 => {
                        s.1 = at as i64;
                        s.2.push_str(&letters);
                    }
                    _ => stages.push((tag, at as i64, letters)),
                }
                page.insert(tag, n);
            }
            _ => {}
        }
    }

    // A staged night ends when the ring wrote it. Keep only what has the length of a sleep.
    let mut nights: Vec<(i64, i64, String)> = stages
        .into_iter()
        .map(|(_, end, s)| (end - s.len() as i64 * STAGE_S, end, s))
        .filter(|(a, b, s)| (3600..=16 * 3600).contains(&(b - a)) && s.bytes().filter(|c| *c != b'A').count() * 4 > s.len())
        .collect();
    nights.sort();
    nights.dedup_by(|b, a| b.0 < a.1);

    let mut spans: Vec<(i64, i64)> = beds.into_iter().filter(|(a, b)| (0..=18 * 3600).contains(&(b - a))).collect();
    spans.extend(join(asleep, 1800, 1200));
    spans.extend(nights.iter().map(|n| (n.0, n.1)));
    let beds = join(spans, 2700, 3600);

    let mean = |rows: &[[f64; 5]], k: usize| rows.iter().map(|r| r[k]).sum::<f64>() / rows.len() as f64;
    let hr: Vec<Value> = hr.0.into_iter().filter(|(_, v)| v.len() >= 3).map(|(t, mut v)| json!([t, Slots::at(&mut v, 0.5), Slots::at(&mut v, 0.95)])).collect();
    let pulse: Vec<Value> = bursts
        .into_iter()
        .filter_map(|(t, _, _, x)| pulse::shape(&x).map(|s| json!([t as i64, round(s.rise_ms, 1), round(s.width_ms, 1), round(s.area, 4), round(s.late, 4), round(s.bpm, 1)])))
        .collect();
    Ok(json!({
        "events": marks.len(),
        "undated": undated,
        "battery": battery,
        "hr": hr,
        "hrv": hrv.medians(1, 0),
        "temp": temp.medians(1, 2),
        "spo2": spo2.medians(5, 0),
        "ratio": ratio.medians(5, 4),
        "sleep": sleep.iter().map(|(t, r)| json!([t, round(mean(r, 0), 1), round(mean(r, 1), 1), round(mean(r, 2), 2), round(mean(r, 3), 1), round(mean(r, 4), 2)])).collect::<Vec<_>>(),
        "met": met.iter().map(|(t, m)| json!([t, m])).collect::<Vec<_>>(),
        "beds": beds,
        "stages": nights.iter().map(|n| json!([n.0, n.2])).collect::<Vec<_>>(),
        "pulse": pulse,
    }))
}
