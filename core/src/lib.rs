//! GRing's core: talks to the ring over a link that Kotlin provides, keeps its events in SQLite,
//! and reduces them to the signals the app draws.
//!
//! The session wrapper follows the design of `oura-core` in open_health (MIT, Thomas Marchand).

mod oxygen;
mod pulse;
mod ring_time;
mod signals;

use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use oura_link::transport::Transport;
use oura_link::OuraClient;
use oura_protocol::protocol::{self, feature, feature_mode};
use oura_store::storage::Store;
use tokio::sync::{broadcast, watch};

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum RingError {
    #[error("the key must be 32 hexadecimal characters")]
    BadKey,
    #[error("the ring did not accept the key: {detail}")]
    KeyRejected { detail: String },
    #[error("the ring has no key: it is new or was reset")]
    NoKey,
    #[error("the ring that answered is {serial}")]
    WrongRing { serial: String },
    #[error("{detail}")]
    Link { detail: String },
    #[error("{detail}")]
    Storage { detail: String },
    #[error("stopped")]
    Stopped,
}

fn link_error(e: oura_link::error::Error) -> RingError {
    match e {
        oura_link::error::Error::Auth(d) if d.contains("factory-reset") => RingError::NoKey,
        // The library says "Auth" also when the ring said nothing. Silence is a bad link, not a verdict on the key.
        oura_link::error::Error::Auth(d) if d.starts_with("no nonce response") || d.starts_with("no authenticate response") => RingError::Link { detail: "no answer to the key".into() },
        oura_link::error::Error::Auth(detail) => RingError::KeyRejected { detail },
        other => RingError::Link { detail: other.to_string() },
    }
}

fn storage_error(e: impl std::fmt::Display) -> RingError {
    RingError::Storage { detail: e.to_string() }
}

/// Sends one frame to the ring. The answers come back through [`RingSession::push_frame`].
#[uniffi::export(callback_interface)]
pub trait FrameWriter: Send + Sync {
    fn write(&self, data: Vec<u8>);
}

#[uniffi::export(callback_interface)]
pub trait SyncListener: Send + Sync {
    /// `bytes_left` is the ring's own count of what is still to come; 0 when it is unknown or done.
    fn on_progress(&self, stage: String, bytes_left: u64, events: u32);
}

#[uniffi::export(callback_interface)]
pub trait BeatListener: Send + Sync {
    /// `ibi_ms` is the time since the beat before.
    fn on_beat(&self, bpm: u16, ibi_ms: u16);
}

#[uniffi::export(callback_interface)]
pub trait MotionListener: Send + Sync {
    /// The accelerometer's raw counts.
    fn on_motion(&self, x: i16, y: i16, z: i16);
}

#[uniffi::export(callback_interface)]
pub trait OxygenListener: Send + Sync {
    /// Every few seconds. `percent` is empty until the ring gives a new reading.
    fn on_oxygen(&self, seconds: u32, percent: Option<u8>);
}

/// What came of asking for oxygen by hand.
#[derive(Debug, uniffi::Record)]
pub struct OxygenResult {
    /// The middle one of the new readings. Never a value the ring had from before.
    pub percent: Option<u8>,
    /// The ring did not take the request in any mode.
    pub refused: bool,
    /// The ring confirmed that it is measuring by itself (or not) as before.
    pub restored: bool,
    /// The ring's own status numbers, to understand a failure. Nothing personal.
    pub code: String,
}

#[derive(uniffi::Record)]
pub struct RingInfo {
    pub serial: String,
    pub firmware: String,
}

#[derive(uniffi::Record)]
pub struct SyncReport {
    pub serial: String,
    pub firmware: String,
    pub battery: Option<u8>,
    pub new_events: u32,
}

/// A measurement the ring can run by itself. `on` is empty when the ring did not answer.
#[derive(uniffi::Record)]
pub struct Measurement {
    pub id: u8,
    pub on: Option<bool>,
}

struct Link {
    tx: broadcast::Sender<Vec<u8>>,
    writer: Arc<dyn FrameWriter>,
}

#[async_trait::async_trait]
impl Transport for Link {
    async fn write(&self, data: &[u8]) -> oura_link::Result<()> {
        self.writer.write(data.to_vec());
        Ok(())
    }
    fn subscribe(&self) -> broadcast::Receiver<Vec<u8>> {
        self.tx.subscribe()
    }
}

type Client = OuraClient<Link>;

/// One connection to a ring.
#[derive(uniffi::Object)]
pub struct RingSession {
    stop: watch::Sender<bool>,
    tx: broadcast::Sender<Vec<u8>>,
    writer: Arc<dyn FrameWriter>,
}

#[uniffi::export(async_runtime = "tokio")]
impl RingSession {
    #[uniffi::constructor]
    pub fn new(writer: Box<dyn FrameWriter>) -> Arc<Self> {
        let (tx, _) = broadcast::channel(8192);
        let (stop, _) = watch::channel(false);
        Arc::new(Self { stop, tx, writer: Arc::from(writer) })
    }

    pub fn push_frame(&self, data: Vec<u8>) {
        let _ = self.tx.send(data);
    }

    /// Ends whatever is running, also when it is waiting for the ring.
    pub fn stop(&self) {
        self.stop.send_replace(true);
    }

    /// Who is there. The ring answers this without a key.
    pub async fn identify(&self) -> Result<RingInfo, RingError> {
        self.until_stopped(async {
            let c = self.client();
            Ok(RingInfo {
                serial: c.serial().await.map_err(link_error)?,
                firmware: c.firmware().await.map(|i| i.firmware_version).unwrap_or_default(),
            })
        })
        .await
    }

    /// Checks that the ring accepts a key. Changes nothing on it.
    pub async fn check_key(&self, key_hex: String) -> Result<RingInfo, RingError> {
        self.until_stopped(async {
            let c = self.client();
            let serial = c.serial().await.map_err(link_error)?;
            c.authenticate(&parse_key(&key_hex)?).await.map_err(link_error)?;
            Ok(RingInfo { serial, firmware: c.firmware().await.map(|i| i.firmware_version).unwrap_or_default() })
        })
        .await
    }

    /// Installs a key on a ring that has none (new, or reset) and checks it. The caller must have
    /// saved the key already: the ring never gives it back.
    pub async fn install_key(&self, key_hex: String) -> Result<RingInfo, RingError> {
        self.until_stopped(async {
            let key = parse_key(&key_hex)?;
            let c = self.client();
            let serial = c.serial().await.map_err(link_error)?;
            c.set_auth_key(&key).await.map_err(link_error)?;
            c.authenticate(&key).await.map_err(link_error)?;
            Ok(RingInfo { serial, firmware: c.firmware().await.map(|i| i.firmware_version).unwrap_or_default() })
        })
        .await
    }

    /// Erases the ring: its key, its Bluetooth bonds and the data not yet synced. Nothing is sent
    /// unless the ring that answers is `confirm_serial` and accepts the key.
    pub async fn factory_reset(&self, key_hex: String, confirm_serial: String) -> Result<(), RingError> {
        self.until_stopped(async {
            let key = parse_key(&key_hex)?;
            let c = self.client();
            let serial = c.serial().await.map_err(link_error)?;
            if serial.is_empty() || !serial.eq_ignore_ascii_case(confirm_serial.trim()) {
                return Err(RingError::WrongRing { serial });
            }
            c.authenticate(&key).await.map_err(link_error)?;
            // The ring drops the link before it answers, so silence is what success looks like.
            let _ = oura_link::transport::transact(c.transport(), &[0x1a, 0x00], Duration::from_secs(3)).await;
            Ok(())
        })
        .await
    }

    /// Downloads what is new into the database. The position is saved after every batch, so a sync
    /// that breaks goes on from there the next time.
    pub async fn sync(&self, db_path: String, key_hex: String, listener: Box<dyn SyncListener>) -> Result<SyncReport, RingError> {
        self.until_stopped(self.sync_inner(db_path, key_hex, listener)).await
    }

    /// Reads which measurements are on, after applying `turn_on` and `turn_off`.
    pub async fn measurements(&self, key_hex: String, turn_on: Vec<u8>, turn_off: Vec<u8>) -> Result<Vec<Measurement>, RingError> {
        self.until_stopped(async {
            let c = self.client();
            c.authenticate(&parse_key(&key_hex)?).await.map_err(link_error)?;
            let mut changes: Vec<(u8, u8)> = turn_on.iter().map(|&f| (f, feature_mode::AUTOMATIC)).collect();
            changes.extend(turn_off.iter().map(|&f| (f, feature_mode::OFF)));
            let known = |f: u8| protocol::CAPTURE_FEATURES.iter().any(|c| c.0 == f);
            if changes.iter().any(|c| !known(c.0)) {
                return Err(RingError::Link { detail: "unknown measurement".into() });
            }
            // Exercise pulse depends on step motion, so that one goes first. One that the ring refuses
            // does not stop the others; the answer shows what is really on.
            changes.sort_by_key(|c| (c.0 != feature::REAL_STEPS, c.0));
            for (f, mode) in changes {
                let _ = c.set_feature_mode(f, mode).await;
            }
            Ok(c.capture_features().await.into_iter().map(|f| Measurement { id: f.id, on: f.mode.map(|m| m != feature_mode::OFF) }).collect())
        })
        .await
    }

    /// Streams the pulse for up to `seconds`, then puts the ring back to measuring by itself.
    pub async fn live_pulse(&self, key_hex: String, seconds: u32, listener: Box<dyn BeatListener>) -> Result<(), RingError> {
        let c = self.client();
        let done = self
            .until_stopped(async {
                c.authenticate(&parse_key(&key_hex)?).await.map_err(link_error)?;
                c.live_heart_rate(Duration::from_secs(seconds as u64), false, |s| listener.on_beat(s.bpm, s.ibi_ms)).await.map_err(link_error)
            })
            .await;
        if matches!(done, Err(RingError::Stopped)) {
            let _ = c.transport().write(&protocol::req_set_feature_mode(feature::DAYTIME_HR, feature_mode::AUTOMATIC)).await;
            let _ = c.transport().write(&protocol::req_set_feature_subscription(feature::DAYTIME_HR, protocol::subscription_mode::OFF)).await;
        }
        // Also when stopped: a lost link stops it too, and only the caller knows which one it was.
        done
    }

    /// Streams the accelerometer for up to `seconds`. It is always told to stop, and by itself it
    /// ends after the same time in whole minutes.
    pub async fn live_motion(&self, key_hex: String, seconds: u32, listener: Box<dyn MotionListener>) -> Result<(), RingError> {
        let c = self.client();
        let done = self
            .until_stopped(async {
                c.authenticate(&parse_key(&key_hex)?).await.map_err(link_error)?;
                c.stream_accelerometer(Duration::from_secs(seconds as u64), |s| listener.on_motion(s.x, s.y, s.z)).await.map_err(link_error)
            })
            .await;
        if done.is_err() {
            let _ = c.transport().write(&protocol::req_realtime_off()).await;
        }
        done
    }

    /// Experimental: asks for an oxygen reading now, then puts the ring back as it was.
    pub async fn measure_oxygen(&self, key_hex: String, seconds: u32, listener: Box<dyn OxygenListener>) -> Result<OxygenResult, RingError> {
        let c = self.client();
        let before = Mutex::new(None);
        let done = self
            .until_stopped(async {
                c.authenticate(&parse_key(&key_hex)?).await.map_err(link_error)?;
                oxygen::measure(&c, Duration::from_secs(seconds as u64), &before, listener.as_ref()).await
            })
            .await;
        let before = before.into_inner().unwrap();
        match done {
            Ok(mut r) => {
                r.restored = match before {
                    Some(mode) => oxygen::restore(&c, mode).await,
                    None => true,
                };
                Ok(r)
            }
            Err(e) => {
                // Stopped, or the link went: ask without waiting for an answer.
                if let Some(mode) = before {
                    let _ = c.transport().write(&protocol::req_set_feature_mode(feature::SPO2, mode)).await;
                    let _ = c.transport().write(&protocol::req_set_feature_subscription(feature::SPO2, protocol::subscription_mode::OFF)).await;
                }
                Err(e)
            }
        }
    }
}

impl RingSession {
    fn client(&self) -> Client {
        OuraClient::new(Link { tx: self.tx.clone(), writer: self.writer.clone() })
    }

    async fn until_stopped<T>(&self, work: impl std::future::Future<Output = Result<T, RingError>>) -> Result<T, RingError> {
        let mut stop = self.stop.subscribe();
        if *stop.borrow() {
            return Err(RingError::Stopped);
        }
        tokio::select! {
            biased;
            _ = stop.changed() => Err(RingError::Stopped),
            r = work => r,
        }
    }

    async fn sync_inner(&self, db_path: String, key_hex: String, listener: Box<dyn SyncListener>) -> Result<SyncReport, RingError> {
        let key = parse_key(&key_hex)?;
        let c = self.client();
        listener.on_progress("auth".into(), 0, 0);
        c.authenticate(&key).await.map_err(link_error)?;
        listener.on_progress("setup".into(), 0, 0);
        c.setup_app_stream().await.map_err(link_error)?;
        // The time mark is what lets every event of this boot be placed on the calendar.
        if c.sync_time_app().await.is_err() {
            let _ = c.sync_time().await;
        }
        // Asks the ring to finish analysing a night that has ended. A refusal is not a failure.
        let _ = c.check_sleep_analysis(false).await;
        let serial = c.serial().await.map_err(link_error)?;
        let info = c.firmware().await.ok();
        let battery = c.battery().await.ok();

        let store = Mutex::new(Store::open(&db_path).map_err(storage_error)?);
        let cursor = {
            let s = store.lock().unwrap();
            s.upsert_device(&serial, None, info.as_ref()).map_err(storage_error)?;
            if let Some(b) = &battery {
                s.insert_battery(&serial, b).map_err(storage_error)?;
            }
            s.cursor(&serial).map_err(storage_error)?
        };
        let inserted = AtomicU32::new(0);
        listener.on_progress("sync".into(), 0, 0);
        let first = drain(&c, cursor, &serial, &store, &inserted, listener.as_ref()).await;
        let stale = match &first {
            // Ring 5 answers 0xff to a position it no longer has.
            Err(RingError::Link { detail }) => cursor > 0 && detail.contains("result code 0xff"),
            Err(_) => false,
            Ok(o) => cursor > 0 && o.events_synced == 0 && !still_there(&c, cursor).await?,
        };
        let outcome = if stale {
            // The ring restarted its counter: read everything again. Repeated events are ignored.
            store.lock().unwrap().set_cursor(&serial, 0).map_err(storage_error)?;
            drain(&c, 0, &serial, &store, &inserted, listener.as_ref()).await?
        } else {
            first?
        };
        if outcome.events_synced > 0 && outcome.next_cursor > 0 {
            // A second time mark, from the phone, for firmware that writes none.
            let _ = store.lock().unwrap().insert_phone_anchor(&serial, outcome.next_cursor - 1, now() as u32);
        }
        Ok(SyncReport {
            serial,
            firmware: info.map(|i| i.firmware_version).unwrap_or_default(),
            battery: battery.map(|b| b.percent),
            new_events: inserted.into_inner(),
        })
    }
}

/// Saves each batch together with the position after it. When saving fails the ring is not told
/// that the batch arrived, so nothing is lost.
async fn drain(c: &Client, cursor: u32, serial: &str, store: &Mutex<Store>, inserted: &AtomicU32, listener: &dyn SyncListener) -> Result<oura_link::client::SyncOutcome, RingError> {
    let batch = Mutex::new(Vec::new());
    let failed: Mutex<Option<RingError>> = Mutex::new(None);
    let outcome = c
        .drain_events(
            cursor,
            |e| {
                batch.lock().unwrap().push(e.clone());
                true
            },
            |p| {
                let mut events = batch.lock().unwrap();
                match store.lock().unwrap().commit_batch(serial, &events, p.next_cursor) {
                    Ok(n) => {
                        inserted.fetch_add(n, Ordering::Relaxed);
                        events.clear();
                        listener.on_progress("sync".into(), p.bytes_left as u64, p.events_synced);
                        true
                    }
                    Err(e) => {
                        *failed.lock().unwrap() = Some(storage_error(e));
                        false
                    }
                }
            },
        )
        .await;
    if let Some(e) = failed.lock().unwrap().take() {
        return Err(e);
    }
    outcome.map_err(link_error)
}

/// Whether the ring still has the event just before the saved position.
async fn still_there(c: &Client, cursor: u32) -> Result<bool, RingError> {
    let o = c.drain_events(cursor - 1, |_| true, |_| true).await.map_err(link_error)?;
    Ok(o.events_synced > 0 && o.next_cursor >= cursor)
}

fn now() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0)
}

fn parse_key(hex: &str) -> Result<[u8; 16], RingError> {
    let hex = hex.trim();
    if hex.len() != 32 || !hex.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Err(RingError::BadKey);
    }
    let mut key = [0u8; 16];
    for (i, k) in key.iter_mut().enumerate() {
        *k = u8::from_str_radix(&hex[i * 2..i * 2 + 2], 16).map_err(|_| RingError::BadKey)?;
    }
    Ok(key)
}

/// The signals of the last `days` days as JSON. See `signals.rs` for the fields.
#[uniffi::export]
pub fn signals_json(db_path: String, days: u32) -> Result<String, RingError> {
    signals::build(&db_path, days, now() as i64).map(|v| v.to_string()).map_err(storage_error)
}

/// Writes everything the ring has sent to one SQLite file. The key is not in it.
#[uniffi::export]
pub fn export_database(db_path: String, out_path: String) -> Result<(), RingError> {
    Store::open_read_only(db_path).and_then(|s| s.export_to(out_path)).map_err(storage_error)
}

#[cfg(test)]
mod tests;
