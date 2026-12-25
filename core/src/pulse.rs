//! The shape of the pulse, from the ring's short recordings of raw light signal.
//!
//! GRing's own method, for its experimental pattern watch. It measures how the average beat looks;
//! it does not turn that into a pressure.

/// About what a Ring 5 uses. The recordings carry no rate of their own.
const RATE: f64 = 140.0;
const POINTS: usize = 100;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Shape {
    /// From the foot of the beat to its top.
    pub rise_ms: f64,
    /// How long the beat stays above half of its height.
    pub width_ms: f64,
    /// Mean height of the beat, from 0 to 1.
    pub area: f64,
    /// Mean height 200 to 350 ms after the top, where the reflected wave shows.
    pub late: f64,
    pub bpm: f64,
}

/// Undoes the ring's compression: each byte is a step, and 0x80 announces a 3-byte absolute value.
/// `last` carries the level from one event to the next; it is empty until the first absolute value.
pub fn unpack(body: &[u8], last: &mut Option<i32>, out: &mut Vec<f64>) {
    let mut i = 0;
    while i < body.len() {
        if body[i] == 0x80 && i + 3 < body.len() {
            let v = i32::from_le_bytes([0, body[i + 1], body[i + 2], body[i + 3]]) >> 8;
            *last = Some(v);
            i += 4;
        } else {
            *last = last.map(|l| l + i32::from(body[i] as i8));
            i += 1;
        }
        if let Some(v) = *last {
            out.push(v as f64);
        }
    }
}

fn smooth(x: &[f64], half: usize) -> Vec<f64> {
    let mut sum = vec![0.0; x.len() + 1];
    for (i, v) in x.iter().enumerate() {
        sum[i + 1] = sum[i] + v;
    }
    (0..x.len()).map(|i| { let (a, b) = (i.saturating_sub(half), (i + half + 1).min(x.len())); (sum[b] - sum[a]) / (b - a) as f64 }).collect()
}

fn quantile(x: &[f64], q: f64) -> f64 {
    let mut s = x.to_vec();
    s.sort_by(f64::total_cmp);
    s[((s.len() - 1) as f64 * q) as usize]
}

/// The average beat of a recording, or nothing when too few beats look alike.
pub fn shape(raw: &[f64]) -> Option<Shape> {
    if raw.len() < (6.0 * RATE) as usize {
        return None;
    }
    let base = smooth(raw, (RATE * 0.75) as usize);
    let flat: Vec<f64> = raw.iter().zip(&base).map(|(a, b)| a - b).collect();
    let mut x = smooth(&flat, 3);
    let mut slope: Vec<f64> = x.windows(2).map(|w| w[1] - w[0]).collect();
    // A beat rises faster than it falls. When it is the other way round the signal is upside down.
    if quantile(&slope, 0.98) < -quantile(&slope, 0.02) {
        x.iter_mut().for_each(|v| *v = -*v);
        slope.iter_mut().for_each(|v| *v = -*v);
    }
    let limit = quantile(&slope, 0.99) * 0.5;
    if limit <= 0.0 {
        return None;
    }
    let gap = (0.4 * RATE) as usize;
    let mut feet: Vec<usize> = Vec::new();
    let mut last_up: Option<usize> = None;
    let mut i = 0;
    while i < slope.len() {
        if slope[i] > limit && last_up.map_or(true, |u| i - u >= gap) {
            // The foot is where the climb starts, not the lowest point: between beats the signal is almost flat.
            let from = i.saturating_sub((0.3 * RATE) as usize);
            let foot = (from..i).rev().find(|&j| slope[j] < limit * 0.15).map_or(from, |j| j + 1);
            feet.push(foot);
            last_up = Some(i);
        }
        i += 1;
    }
    let mut beats: Vec<(usize, Vec<f64>)> = Vec::new();
    for w in feet.windows(2) {
        let n = w[1] - w[0];
        let secs = n as f64 / RATE;
        if !(0.4..=2.0).contains(&secs) {
            continue;
        }
        // The line between both feet is the floor of the beat.
        let (a, b) = (x[w[0]], x[w[1]]);
        let beat: Vec<f64> = (0..POINTS).map(|k| {
            let p = k as f64 / POINTS as f64 * n as f64;
            let j = w[0] + p as usize;
            let v = x[j] + (x[j + 1] - x[j]) * p.fract();
            v - (a + (b - a) * p / n as f64)
        }).collect();
        let top = beat.iter().cloned().fold(0.0, f64::max);
        if top > 0.0 {
            beats.push((n, beat.iter().map(|v| v / top).collect()));
        }
    }
    if beats.len() < 5 {
        return None;
    }
    let middle: Vec<f64> = (0..POINTS).map(|k| quantile(&beats.iter().map(|b| b.1[k]).collect::<Vec<_>>(), 0.5)).collect();
    let alike: Vec<_> = beats.iter().filter(|b| b.1.iter().zip(&middle).map(|(p, q)| (p - q).abs()).sum::<f64>() / (POINTS as f64) < 0.12).collect();
    if alike.len() < 5 || alike.len() * 10 < beats.len() * 6 {
        return None;
    }
    let period = alike.iter().map(|b| b.0 as f64).sum::<f64>() / alike.len() as f64 / RATE * 1000.0;
    let mean: Vec<f64> = (0..POINTS).map(|k| alike.iter().map(|b| b.1[k]).sum::<f64>() / alike.len() as f64).collect();
    let step = period / POINTS as f64;
    let top = (0..POINTS).max_by(|&a, &b| mean[a].total_cmp(&mean[b]))?;
    let late: Vec<f64> = (0..POINTS).filter(|&k| { let ms = (k as f64 - top as f64) * step; (200.0..=350.0).contains(&ms) }).map(|k| mean[k]).collect();
    if late.is_empty() {
        return None;
    }
    let high = mean[top];
    Some(Shape {
        rise_ms: top as f64 * step,
        width_ms: mean.iter().filter(|v| **v > high / 2.0).count() as f64 * step,
        area: mean.iter().sum::<f64>() / POINTS as f64 / high,
        late: late.iter().sum::<f64>() / late.len() as f64 / high,
        bpm: 60_000.0 / period,
    })
}
