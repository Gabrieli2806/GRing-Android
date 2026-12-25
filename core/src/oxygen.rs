//! Oxygen on request. Experimental: nothing says that a ring measures it while the person is awake.

use std::sync::Mutex;
use std::time::Duration;

use oura_link::transport::Transport;
use oura_protocol::protocol::{self, feature, feature_mode, subscription_mode};
use tokio::time::{timeout_at, Instant};

use crate::{link_error, Client, OxygenListener, OxygenResult, RingError};

const ASK_EVERY: Duration = Duration::from_secs(3);
/// How long to go on once readings come.
const SETTLE: Duration = Duration::from_secs(24);

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Reading {
    pub result: u8,
    pub status: u8,
    pub state: u8,
    /// Time since the ring took it.
    pub age: u16,
    pub percent: Option<u8>,
}

/// The answer to "latest" (`25`) and the notice of a subscription (`28`) carry the same data, but
/// only the answer has a result byte.
pub fn parse(frame: &[u8]) -> Option<Reading> {
    if frame.len() < 4 || frame[0] != 0x2f || frame[3] != feature::SPO2 {
        return None;
    }
    let (result, rest) = match frame[2] {
        0x25 => (*frame.get(4)?, &frame[5..]),
        0x28 => (0, &frame[4..]),
        _ => return None,
    };
    let percent = rest.get(7).copied().filter(|p| result == 0 && (70..=100).contains(p));
    Some(Reading { result, status: *rest.first()?, state: *rest.get(1)?, age: u16::from_le_bytes([*rest.get(2)?, *rest.get(3)?]), percent })
}

/// Whether `now` is a reading that did not exist when `then` was taken. When in doubt it is old.
pub fn is_new(then: &Reading, now: &Reading) -> bool {
    now.percent.is_some() && (now.percent != then.percent || now.age < then.age)
}

async fn latest(c: &Client) -> Result<Option<Reading>, RingError> {
    let frames = oura_link::transport::transact_until(c.transport(), &protocol::req_feature_latest(feature::SPO2), ASK_EVERY, |f| f.get(2) == Some(&0x25) && parse(f).is_some()).await.map_err(link_error)?;
    Ok(frames.iter().filter(|f| f.get(2) == Some(&0x25)).find_map(|f| parse(f)))
}

/// `before` gets the mode to go back to, just before the first change.
pub async fn measure(c: &Client, limit: Duration, before: &Mutex<Option<u8>>, listener: &dyn OxygenListener) -> Result<OxygenResult, RingError> {
    let none = |refused, code: String| OxygenResult { percent: None, refused, restored: true, code };
    // Without knowing how it was, it could not be put back.
    let Ok(was) = c.feature_status(feature::SPO2).await else { return Ok(none(true, "-".into())) };
    let Some(old) = latest(c).await? else { return Ok(none(true, format!("{}", was.mode))) };
    *before.lock().unwrap() = Some(if was.mode == feature_mode::OFF { feature_mode::OFF } else { feature_mode::AUTOMATIC });

    let mut rx = c.transport().subscribe();
    for f in [protocol::req_stream_subscribe(0x02), protocol::req_set_notification(0xbf)] {
        c.transport().write(&f).await.map_err(link_error)?;
    }
    let start = Instant::now();
    let (mut found, mut code, mut taken): (Vec<u8>, String, bool) = (Vec::new(), String::new(), false);
    for mode in [feature_mode::REQUESTED, feature_mode::CONNECTED_LIVE] {
        if c.set_feature_mode(feature::SPO2, mode).await.is_err() {
            code += &format!("{mode}x ");
            continue;
        }
        taken = true;
        let _ = c.set_feature_subscription(feature::SPO2, subscription_mode::LATEST).await;
        let mut end = Instant::now() + limit / 2;
        let mut ask = Instant::now();
        let mut last = old;
        while Instant::now() < end {
            if Instant::now() >= ask {
                c.transport().write(&protocol::req_feature_latest(feature::SPO2)).await.map_err(link_error)?;
                ask = Instant::now() + ASK_EVERY;
                listener.on_oxygen(start.elapsed().as_secs() as u32, found.last().copied());
            }
            match timeout_at(ask.min(end), rx.recv()).await {
                Ok(Ok(frame)) => {
                    let Some(r) = parse(&frame) else { continue };
                    last = r;
                    if !found.is_empty() || is_new(&old, &r) {
                        if let Some(p) = r.percent {
                            if found.is_empty() {
                                end = Instant::now() + SETTLE;
                            }
                            found.push(p);
                            listener.on_oxygen(start.elapsed().as_secs() as u32, Some(p));
                        }
                    }
                }
                Ok(Err(tokio::sync::broadcast::error::RecvError::Closed)) => break,
                _ => {}
            }
        }
        code += &format!("{mode}:{}.{}.{} ", last.result, last.status, last.state);
        if !found.is_empty() {
            break;
        }
    }
    found.sort_unstable();
    Ok(OxygenResult { percent: found.get(found.len() / 2).copied(), refused: !taken, restored: true, code: code.trim_end().into() })
}

/// True when the ring says that it is back in `mode`.
pub async fn restore(c: &Client, mode: u8) -> bool {
    let _ = c.set_feature_subscription(feature::SPO2, subscription_mode::OFF).await;
    for _ in 0..3 {
        if c.set_feature_mode(feature::SPO2, mode).await.is_ok() {
            return true;
        }
    }
    false
}
