//! Fake phone for testing without a device:
//! `openpad-testclient [addr] [name] [client_id]` joins, sweeps the left stick in a
//! circle, holds A for a while, then leaves. Prints round trip and rumble.
use openpad_protocol::*;
use std::net::UdpSocket;
use std::time::{Duration, Instant};

fn main() {
    let mut a = std::env::args().skip(1);
    let addr = a.next().unwrap_or_else(|| format!("127.0.0.1:{DEFAULT_PORT}"));
    let name = a.next().unwrap_or_else(|| "TestPhone".into());
    let client_id: u32 = a.next().and_then(|s| s.parse().ok()).unwrap_or(1);
    let sock = UdpSocket::bind("0.0.0.0:0").unwrap();
    sock.connect(&addr).unwrap();
    sock.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
    sock.send(&Packet::Hello { client_id, pin: 0, name, pad: PadKind::Xbox360 }.encode()).unwrap();
    let mut buf = [0u8; MAX_PACKET];
    let session = loop {
        let n = sock.recv(&mut buf).expect("no reply from server");
        let Ok(p @ Packet::Welcome { .. }) = Packet::decode(&buf[..n]) else { continue };
        break p;
    };
    let session = match session {
        Packet::Welcome { status: JoinStatus::Ok, slot, session, server_name } => {
            println!("joined {server_name} as slot {slot}");
            session
        }
        other => return println!("join failed: {other:?}"),
    };
    sock.set_read_timeout(Some(Duration::from_millis(1))).unwrap();
    let t0 = Instant::now();
    let (mut seq, mut last_ping) = (0u16, Instant::now());
    while t0.elapsed() < Duration::from_secs(8) {
        let t = t0.elapsed().as_secs_f32();
        let state = State {
            buttons: if t > 1.0 { buttons::A | buttons::RB } else { 0 },
            lt: 128,
            lx: (t * 3.0).cos().mul_add(30000.0, 0.0) as i16,
            ly: (t * 3.0).sin().mul_add(30000.0, 0.0) as i16,
            ..State::default()
        };
        seq = seq.wrapping_add(1);
        sock.send(&Packet::State { session, seq, state }.encode()).unwrap();
        if last_ping.elapsed() > Duration::from_secs(1) {
            last_ping = Instant::now();
            let ts = t0.elapsed().as_millis() as u32;
            sock.send(&Packet::Ping { session, timestamp: ts, rtt_ms: 0 }.encode()).unwrap();
        }
        while let Ok(n) = sock.recv(&mut buf) {
            match Packet::decode(&buf[..n]) {
                Ok(Packet::Pong { timestamp }) => println!("rtt {} ms", t0.elapsed().as_millis() as u32 - timestamp),
                Ok(Packet::Rumble { large, small }) => println!("rumble {large} {small}"),
                _ => {}
            }
        }
        std::thread::sleep(Duration::from_millis(8));
    }
    sock.send(&Packet::Bye { session }.encode()).unwrap();
}
