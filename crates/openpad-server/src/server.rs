use crate::pad::{Backend, Pad};
use openpad_protocol::*;
use std::net::{SocketAddr, UdpSocket};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

#[derive(Clone)]
pub struct Config {
    pub name: String,
    pub pin: u32,
    pub max_players: usize,
    pub port: u16,
}

struct Shared {
    addr: Mutex<SocketAddr>,
    rumble: Mutex<(u8, u8)>,
}

struct Player {
    shared: Arc<Shared>,
    client_id: u32,
    session: u32,
    name: String,
    pad: Box<dyn Pad>,
    kind: PadKind,
    audio: bool,
    last_seen: Instant,
    seq: Option<u16>,
    last: State,
    zeroed: bool,
    rtt_ms: u16,
}

/// Read-only view of a connected player, for the GUI and stats.
pub struct PlayerInfo {
    pub slot: usize,
    pub name: String,
    pub rtt_ms: u16,
    pub kind: PadKind,
    pub audio: bool,
    pub ip: String,
}

pub struct Server {
    sock: UdpSocket,
    backend: Box<dyn Backend>,
    cfg: Config,
    slots: Mutex<Vec<Option<Player>>>,
}

const IDLE_ZERO: Duration = Duration::from_millis(1000);
const IDLE_DROP: Duration = Duration::from_secs(8);

fn rand32() -> u32 {
    use std::hash::{BuildHasher, Hasher};
    let mut h = std::collections::hash_map::RandomState::new().build_hasher();
    h.write_u128(std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_nanos());
    (h.finish() as u32).max(1)
}

impl Server {
    pub fn config(&self) -> &Config { &self.cfg }

    pub fn players(&self) -> Vec<PlayerInfo> {
        let slots = self.slots.lock().unwrap();
        slots.iter().enumerate().filter_map(|(i, p)| p.as_ref().map(|p| PlayerInfo {
            slot: i, name: p.name.clone(), rtt_ms: p.rtt_ms, kind: p.kind, audio: p.audio,
            ip: p.shared.addr.lock().unwrap().ip().to_string(),
        })).collect()
    }

    pub fn kick(&self, slot: usize) {
        if let Some(p) = self.slots.lock().unwrap().get_mut(slot) {
            if let Some(p) = p.as_ref() { println!("- {} was removed", p.name); }
            *p = None;
        }
    }

    /// Addresses of phones that asked for audio.
    pub fn audio_targets(&self) -> Vec<SocketAddr> {
        self.slots.lock().unwrap().iter().flatten().filter(|p| p.audio).map(|p| *p.shared.addr.lock().unwrap()).collect()
    }

    pub fn send_audio(&self, targets: &[SocketAddr], seq: u16, data: &[u8]) {
        let bytes = Packet::Audio { seq, data: data.to_vec() }.encode();
        for t in targets { let _ = self.sock.send_to(&bytes, *t); }
    }

    pub fn new(sock: UdpSocket, backend: Box<dyn Backend>, cfg: Config) -> Arc<Server> {
        let slots = (0..cfg.max_players).map(|_| None).collect();
        Arc::new(Server { sock, backend, cfg, slots: Mutex::new(slots) })
    }

    fn send(&self, p: &Packet, to: SocketAddr) {
        let _ = self.sock.send_to(&p.encode(), to);
    }

    /// Housekeeping: zero stuck inputs, drop dead players, repeat rumble.
    pub fn spawn_reaper(self: &Arc<Self>) {
        let s = self.clone();
        std::thread::spawn(move || loop {
            std::thread::sleep(Duration::from_millis(250));
            let mut slots = s.slots.lock().unwrap();
            for slot in slots.iter_mut() {
                let Some(p) = slot else { continue };
                let idle = p.last_seen.elapsed();
                if idle > IDLE_DROP {
                    println!("- {} left (timeout)", p.name);
                    *slot = None;
                } else if idle > IDLE_ZERO && !p.zeroed {
                    p.zeroed = true;
                    p.last = State::default();
                    p.pad.update(&p.last);
                } else {
                    let r = *p.shared.rumble.lock().unwrap();
                    if r != (0, 0) {
                        s.send(&Packet::Rumble { large: r.0, small: r.1 }, *p.shared.addr.lock().unwrap());
                    }
                }
            }
        });
    }

    /// Optional status line per player every 2 s.
    pub fn spawn_stats(self: &Arc<Self>) {
        let s = self.clone();
        std::thread::spawn(move || loop {
            std::thread::sleep(Duration::from_secs(2));
            for (i, p) in s.slots.lock().unwrap().iter().enumerate() {
                if let Some(p) = p {
                    println!("  P{} {:<16} rtt {} ms", i + 1, p.name, p.rtt_ms);
                }
            }
        });
    }

    pub fn run(&self) {
        let mut buf = [0u8; MAX_PACKET];
        loop {
            let Ok((n, from)) = self.sock.recv_from(&mut buf) else { continue };
            let b = &buf[..n];
            // Hello is answered even for other protocol versions.
            if b.len() > 3 && b[..2] == MAGIC && b[2] != VERSION && b[3] == Kind::Hello as u8 {
                self.welcome(JoinStatus::BadVersion, 0, 0, from);
                continue;
            }
            match Packet::decode(b) {
                Ok(Packet::State { session, seq, state }) => self.on_state(session, seq, state, from),
                Ok(Packet::Hello { client_id, pin, name, pad }) => self.on_hello(client_id, pin, name, pad, from),
                Ok(Packet::AudioReq { session, enable }) => {
                    if let Some(p) = self.slots.lock().unwrap().iter_mut().flatten().find(|p| p.session == session) { p.audio = enable; }
                }
                Ok(Packet::Ping { session, timestamp, rtt_ms }) => {
                    if let Some(p) = self.slots.lock().unwrap().iter_mut().flatten().find(|p| p.session == session) {
                        p.last_seen = Instant::now();
                        p.rtt_ms = rtt_ms;
                        self.send(&Packet::Pong { timestamp }, from);
                    }
                }
                Ok(Packet::Bye { session }) => {
                    let mut slots = self.slots.lock().unwrap();
                    for slot in slots.iter_mut() {
                        if slot.as_ref().is_some_and(|p| p.session == session) {
                            println!("- {} left", slot.as_ref().unwrap().name);
                            *slot = None;
                        }
                    }
                }
                Ok(Packet::Discover) => {
                    let players = self.slots.lock().unwrap().iter().flatten().count() as u8;
                    self.send(
                        &Packet::Announce {
                            port: self.cfg.port,
                            players,
                            max_players: self.cfg.max_players as u8,
                            pin_required: self.cfg.pin != 0,
                            server_name: self.cfg.name.clone(),
                        },
                        from,
                    );
                }
                _ => {}
            }
        }
    }

    fn welcome(&self, status: JoinStatus, slot: u8, session: u32, to: SocketAddr) {
        self.send(&Packet::Welcome { status, slot, session, server_name: self.cfg.name.clone() }, to);
    }

    fn on_state(&self, session: u32, seq: u16, state: State, from: SocketAddr) {
        let mut slots = self.slots.lock().unwrap();
        let Some(p) = slots.iter_mut().flatten().find(|p| p.session == session) else { return };
        if p.seq.is_some_and(|s| !seq_newer(seq, s)) {
            return; // late or duplicate
        }
        p.seq = Some(seq);
        p.last_seen = Instant::now();
        p.zeroed = false;
        // Follow the phone if its address changed (e.g. Wi-Fi roam); the
        // random session token is what authenticates it.
        *p.shared.addr.lock().unwrap() = from;
        if p.last != state {
            p.last = state;
            p.pad.update(&state);
        }
    }

    fn on_hello(&self, client_id: u32, pin: u32, name: String, kind: PadKind, from: SocketAddr) {
        if self.cfg.pin != 0 && pin != self.cfg.pin {
            return self.welcome(JoinStatus::BadPin, 0, 0, from);
        }
        let mut slots = self.slots.lock().unwrap();
        // Same phone says hello again: keep its slot and session.
        // Same phone asks for a different pad type: replace its pad.
        if let Some(slot) = slots.iter_mut().find(|p| p.as_ref().is_some_and(|p| p.client_id == client_id && p.kind != kind)) { *slot = None; }
        let known = slots.iter_mut().enumerate().find(|(_, p)| p.as_ref().is_some_and(|p| p.client_id == client_id));
        if let Some((i, Some(p))) = known {
            *p.shared.addr.lock().unwrap() = from;
            p.last_seen = Instant::now();
            p.seq = None; // phone restarted its counter
            let s = p.session;
            drop(slots);
            return self.welcome(JoinStatus::Ok, i as u8, s, from);
        }
        let Some(i) = slots.iter().position(|s| s.is_none()) else {
            drop(slots);
            return self.welcome(JoinStatus::Full, 0, 0, from);
        };
        let shared = Arc::new(Shared { addr: Mutex::new(from), rumble: Mutex::new((0, 0)) });
        let (sh, sock) = (shared.clone(), self.sock.try_clone().expect("socket clone"));
        let rumble = Box::new(move |large, small| {
            // Skip the driver's initial all-zero notification (it would race the Welcome).
            if std::mem::replace(&mut *sh.rumble.lock().unwrap(), (large, small)) == (large, small) {
                return;
            }
            let _ =sock.send_to(&Packet::Rumble { large, small }.encode(), *sh.addr.lock().unwrap());
        });
        match self.backend.create(kind, rumble) {
            Ok(pad) => {
                let session = rand32();
                println!("+ {} joined as Player {} ({}, {:?})", name, i + 1, from.ip(), kind);
                slots[i] = Some(Player {
                    shared, client_id, session, name, pad, kind, audio: false, last_seen: Instant::now(),
                    seq: None, last: State::default(), zeroed: true, rtt_ms: 0,
                });
                drop(slots);
                self.welcome(JoinStatus::Ok, i as u8, session, from);
            }
            Err(e) => {
                drop(slots);
                eprintln!("! could not create virtual pad: {e}");
                self.welcome(JoinStatus::DriverError, 0, 0, from);
            }
        }
    }
}
