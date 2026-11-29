//! OpenPad wire protocol.
//!
//! Everything is UDP, little-endian, fixed layout. Every packet starts with a
//! 4-byte header: `b"OP"`, protocol version, packet kind.
//!
//! The input packet ([`State`]) always carries the *complete* controller
//! state, so a dropped or reordered packet never leaves a button stuck:
//! the next packet simply overwrites it. A 16-bit sequence number lets the
//! server discard packets that arrive late.
//!
//! See `docs/PROTOCOL.md` for the byte-level specification.

pub const MAGIC: [u8; 2] = *b"OP";
pub const VERSION: u8 = 1;
/// Default UDP port the server listens on.
pub const DEFAULT_PORT: u16 = 26760;
/// XInput supports at most four controllers.
pub const MAX_PLAYERS: usize = 4;
pub const MAX_NAME: usize = 32;
/// Largest packet we ever send or accept.
pub const MAX_PACKET: usize = 1024;
/// Audio is 48 kHz, 16-bit, stereo, sent in 5 ms chunks (240 frames = 960 bytes).
pub const AUDIO_RATE: u32 = 48_000;
pub const AUDIO_CHUNK_BYTES: usize = 960;

/// Button bits. These deliberately match the XInput `wButtons` layout.
pub mod buttons {
    pub const DPAD_UP: u16 = 0x0001;
    pub const DPAD_DOWN: u16 = 0x0002;
    pub const DPAD_LEFT: u16 = 0x0004;
    pub const DPAD_RIGHT: u16 = 0x0008;
    pub const START: u16 = 0x0010;
    pub const BACK: u16 = 0x0020;
    pub const L3: u16 = 0x0040;
    pub const R3: u16 = 0x0080;
    pub const LB: u16 = 0x0100;
    pub const RB: u16 = 0x0200;
    pub const GUIDE: u16 = 0x0400;
    pub const A: u16 = 0x1000;
    pub const B: u16 = 0x2000;
    pub const X: u16 = 0x4000;
    pub const Y: u16 = 0x8000;
}

#[repr(u8)]
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    Hello = 1,
    Welcome = 2,
    State = 3,
    Rumble = 4,
    Ping = 5,
    Pong = 6,
    Bye = 7,
    Discover = 8,
    Announce = 9,
    AudioReq = 10,
    Audio = 11,
}

impl Kind {
    fn from_u8(v: u8) -> Option<Kind> {
        Some(match v {
            1 => Kind::Hello,
            2 => Kind::Welcome,
            3 => Kind::State,
            4 => Kind::Rumble,
            5 => Kind::Ping,
            6 => Kind::Pong,
            7 => Kind::Bye,
            8 => Kind::Discover,
            9 => Kind::Announce,
            10 => Kind::AudioReq,
            11 => Kind::Audio,
            _ => return None,
        })
    }
}

#[repr(u8)]
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum JoinStatus {
    Ok = 0,
    BadPin = 1,
    Full = 2,
    BadVersion = 3,
    DriverError = 4,
}

impl JoinStatus {
    fn from_u8(v: u8) -> JoinStatus {
        match v {
            0 => JoinStatus::Ok,
            1 => JoinStatus::BadPin,
            2 => JoinStatus::Full,
            3 => JoinStatus::BadVersion,
            _ => JoinStatus::DriverError,
        }
    }
}

/// Which virtual pad the phone wants.
#[repr(u8)]
#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub enum PadKind {
    #[default]
    Xbox360 = 0,
    DualShock4 = 1,
}

/// Complete controller state. Sticks are -32768..=32767, +Y is up.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct State {
    pub buttons: u16,
    pub lt: u8,
    pub rt: u8,
    pub lx: i16,
    pub ly: i16,
    pub rx: i16,
    pub ry: i16,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Packet {
    /// phone -> server. `client_id` is a random id persisted on the phone so
    /// a reconnect gets the same slot back. `pin` is 0 when none is used.
    Hello { client_id: u32, pin: u32, name: String, pad: PadKind },
    /// server -> phone.
    Welcome { status: JoinStatus, slot: u8, session: u32, server_name: String },
    /// phone -> server.
    State { session: u32, seq: u16, state: State },
    /// server -> phone. Both motors 0 means "stop".
    Rumble { large: u8, small: u8 },
    /// phone -> server. `rtt_ms` is the phone's last measured round trip.
    Ping { session: u32, timestamp: u32, rtt_ms: u16 },
    /// server -> phone, echoes the timestamp.
    Pong { timestamp: u32 },
    Bye { session: u32 },
    /// phone -> broadcast.
    /// phone -> server: start or stop streaming PC audio to this phone.
    AudioReq { session: u32, enable: bool },
    /// server -> phone: `AUDIO_CHUNK_BYTES` of 48 kHz s16le stereo.
    Audio { seq: u16, data: Vec<u8> },
    Discover,
    /// server -> phone, reply to Discover.
    Announce { port: u16, players: u8, max_players: u8, pin_required: bool, server_name: String },
}

#[derive(Debug, PartialEq, Eq)]
pub enum DecodeError {
    TooShort,
    BadMagic,
    UnknownKind,
    BadVersion(u8),
    BadString,
}

struct Reader<'a> {
    b: &'a [u8],
    i: usize,
}

impl<'a> Reader<'a> {
    fn take(&mut self, n: usize) -> Result<&'a [u8], DecodeError> {
        if self.i + n > self.b.len() {
            return Err(DecodeError::TooShort);
        }
        let s = &self.b[self.i..self.i + n];
        self.i += n;
        Ok(s)
    }
    fn u8(&mut self) -> Result<u8, DecodeError> {
        Ok(self.take(1)?[0])
    }
    fn u16(&mut self) -> Result<u16, DecodeError> {
        let s = self.take(2)?;
        Ok(u16::from_le_bytes([s[0], s[1]]))
    }
    fn i16(&mut self) -> Result<i16, DecodeError> {
        Ok(self.u16()? as i16)
    }
    fn u32(&mut self) -> Result<u32, DecodeError> {
        let s = self.take(4)?;
        Ok(u32::from_le_bytes([s[0], s[1], s[2], s[3]]))
    }
    fn string(&mut self) -> Result<String, DecodeError> {
        let n = self.u8()? as usize;
        let s = self.take(n.min(MAX_NAME))?;
        // If the declared length exceeded MAX_NAME the rest is junk; reject.
        if n > MAX_NAME {
            return Err(DecodeError::BadString);
        }
        String::from_utf8(s.to_vec()).map_err(|_| DecodeError::BadString)
    }
}

fn put_string(out: &mut Vec<u8>, s: &str) {
    let mut end = s.len().min(MAX_NAME);
    while !s.is_char_boundary(end) {
        end -= 1;
    }
    out.push(end as u8);
    out.extend_from_slice(&s.as_bytes()[..end]);
}

impl Packet {
    pub fn kind(&self) -> Kind {
        match self {
            Packet::Hello { .. } => Kind::Hello,
            Packet::Welcome { .. } => Kind::Welcome,
            Packet::State { .. } => Kind::State,
            Packet::Rumble { .. } => Kind::Rumble,
            Packet::Ping { .. } => Kind::Ping,
            Packet::Pong { .. } => Kind::Pong,
            Packet::Bye { .. } => Kind::Bye,
            Packet::Discover => Kind::Discover,
            Packet::Announce { .. } => Kind::Announce,
            Packet::AudioReq { .. } => Kind::AudioReq,
            Packet::Audio { .. } => Kind::Audio,
        }
    }

    pub fn encode(&self) -> Vec<u8> {
        let mut o = Vec::with_capacity(32);
        o.extend_from_slice(&MAGIC);
        o.push(VERSION);
        o.push(self.kind() as u8);
        match self {
            Packet::Hello { client_id, pin, name, pad } => {
                o.extend_from_slice(&client_id.to_le_bytes());
                o.extend_from_slice(&pin.to_le_bytes());
                put_string(&mut o, name);
                o.push(*pad as u8);
            }
            Packet::Welcome { status, slot, session, server_name } => {
                o.push(*status as u8);
                o.push(*slot);
                o.extend_from_slice(&session.to_le_bytes());
                put_string(&mut o, server_name);
            }
            Packet::State { session, seq, state } => {
                o.extend_from_slice(&session.to_le_bytes());
                o.extend_from_slice(&seq.to_le_bytes());
                o.extend_from_slice(&state.buttons.to_le_bytes());
                o.push(state.lt);
                o.push(state.rt);
                o.extend_from_slice(&state.lx.to_le_bytes());
                o.extend_from_slice(&state.ly.to_le_bytes());
                o.extend_from_slice(&state.rx.to_le_bytes());
                o.extend_from_slice(&state.ry.to_le_bytes());
            }
            Packet::Rumble { large, small } => {
                o.push(*large);
                o.push(*small);
            }
            Packet::Ping { session, timestamp, rtt_ms } => {
                o.extend_from_slice(&session.to_le_bytes());
                o.extend_from_slice(&timestamp.to_le_bytes());
                o.extend_from_slice(&rtt_ms.to_le_bytes());
            }
            Packet::Pong { timestamp } => o.extend_from_slice(&timestamp.to_le_bytes()),
            Packet::Bye { session } => o.extend_from_slice(&session.to_le_bytes()),
            Packet::AudioReq { session, enable } => {
                o.extend_from_slice(&session.to_le_bytes());
                o.push(*enable as u8);
            }
            Packet::Audio { seq, data } => {
                o.extend_from_slice(&seq.to_le_bytes());
                o.extend_from_slice(data);
            }
            Packet::Discover => {}
            Packet::Announce { port, players, max_players, pin_required, server_name } => {
                o.extend_from_slice(&port.to_le_bytes());
                o.push(*players);
                o.push(*max_players);
                o.push(*pin_required as u8);
                put_string(&mut o, server_name);
            }
        }
        o
    }

    pub fn decode(buf: &[u8]) -> Result<Packet, DecodeError> {
        let mut r = Reader { b: buf, i: 0 };
        if r.take(2)? != MAGIC {
            return Err(DecodeError::BadMagic);
        }
        let ver = r.u8()?;
        let kind = Kind::from_u8(r.u8()?).ok_or(DecodeError::UnknownKind)?;
        // Hello must be decodable across versions so the server can answer
        // BadVersion; everything else requires an exact match.
        if ver != VERSION && kind != Kind::Hello {
            return Err(DecodeError::BadVersion(ver));
        }
        Ok(match kind {
            Kind::Hello => Packet::Hello {
                client_id: r.u32()?,
                pin: r.u32()?,
                name: r.string()?,
                // Optional trailing byte; older clients omit it.
                pad: if r.i < r.b.len() && r.u8()? == 1 { PadKind::DualShock4 } else { PadKind::Xbox360 },
            },
            Kind::Welcome => Packet::Welcome {
                status: JoinStatus::from_u8(r.u8()?),
                slot: r.u8()?,
                session: r.u32()?,
                server_name: r.string()?,
            },
            Kind::State => Packet::State {
                session: r.u32()?,
                seq: r.u16()?,
                state: State {
                    buttons: r.u16()?,
                    lt: r.u8()?,
                    rt: r.u8()?,
                    lx: r.i16()?,
                    ly: r.i16()?,
                    rx: r.i16()?,
                    ry: r.i16()?,
                },
            },
            Kind::Rumble => Packet::Rumble { large: r.u8()?, small: r.u8()? },
            Kind::Ping => Packet::Ping { session: r.u32()?, timestamp: r.u32()?, rtt_ms: r.u16()? },
            Kind::Pong => Packet::Pong { timestamp: r.u32()? },
            Kind::Bye => Packet::Bye { session: r.u32()? },
            Kind::AudioReq => Packet::AudioReq { session: r.u32()?, enable: r.u8()? != 0 },
            Kind::Audio => Packet::Audio { seq: r.u16()?, data: r.b[r.i..].to_vec() },
            Kind::Discover => Packet::Discover,
            Kind::Announce => Packet::Announce {
                port: r.u16()?,
                players: r.u8()?,
                max_players: r.u8()?,
                pin_required: r.u8()? != 0,
                server_name: r.string()?,
            },
        })
    }
}

/// True if sequence `a` is newer than `b` (wrapping 16-bit comparison).
pub fn seq_newer(a: u16, b: u16) -> bool {
    a != b && a.wrapping_sub(b) < 0x8000
}

#[cfg(test)]
mod tests {
    use super::*;

    fn roundtrip(p: Packet) {
        let bytes = p.encode();
        assert!(bytes.len() <= MAX_PACKET);
        assert_eq!(Packet::decode(&bytes).unwrap(), p);
    }

    #[test]
    fn roundtrips() {
        roundtrip(Packet::Hello { client_id: 7, pin: 1234, name: "Pixel 8".into(), pad: PadKind::DualShock4 });
        roundtrip(Packet::AudioReq { session: 3, enable: true });
        roundtrip(Packet::Audio { seq: 9, data: vec![1; AUDIO_CHUNK_BYTES] });
        roundtrip(Packet::Welcome {
            status: JoinStatus::Ok,
            slot: 2,
            session: 0xDEADBEEF,
            server_name: "LAPTOP".into(),
        });
        roundtrip(Packet::State {
            session: 9,
            seq: 65535,
            state: State { buttons: 0x8001, lt: 255, rt: 3, lx: -32768, ly: 32767, rx: 1, ry: -1 },
        });
        roundtrip(Packet::Rumble { large: 200, small: 10 });
        roundtrip(Packet::Ping { session: 1, timestamp: 99, rtt_ms: 4 });
        roundtrip(Packet::Pong { timestamp: 99 });
        roundtrip(Packet::Bye { session: 5 });
        roundtrip(Packet::Discover);
        roundtrip(Packet::Announce {
            port: 26760,
            players: 1,
            max_players: 4,
            pin_required: true,
            server_name: "Laptop é".into(),
        });
    }

    #[test]
    fn state_packet_is_22_bytes() {
        let p = Packet::State { session: 0, seq: 0, state: State::default() };
        assert_eq!(p.encode().len(), 22);
    }

    #[test]
    fn hello_without_pad_byte_is_xbox() {
        let mut b = Packet::Hello { client_id: 1, pin: 0, name: "x".into(), pad: PadKind::DualShock4 }.encode();
        b.pop();
        assert!(matches!(Packet::decode(&b), Ok(Packet::Hello { pad: PadKind::Xbox360, .. })));
    }

    #[test]
    fn rejects_garbage() {
        assert_eq!(Packet::decode(b""), Err(DecodeError::TooShort));
        assert_eq!(Packet::decode(b"XX\x01\x03"), Err(DecodeError::BadMagic));
        assert_eq!(Packet::decode(b"OP\x01\x63"), Err(DecodeError::UnknownKind));
        assert_eq!(Packet::decode(b"OP\x01\x03\x00"), Err(DecodeError::TooShort));
        assert_eq!(Packet::decode(b"OP\x09\x03"), Err(DecodeError::BadVersion(9)));
    }

    #[test]
    fn long_names_are_truncated_on_char_boundary() {
        let name = "é".repeat(40);
        let bytes = Packet::Hello { client_id: 1, pin: 0, name, pad: PadKind::Xbox360 }.encode();
        match Packet::decode(&bytes).unwrap() {
            Packet::Hello { name, .. } => assert!(name.len() <= MAX_NAME),
            _ => unreachable!(),
        }
    }

    #[test]
    fn sequence_wraps() {
        assert!(seq_newer(1, 0));
        assert!(seq_newer(0, 65535));
        assert!(!seq_newer(65535, 0));
        assert!(!seq_newer(5, 5));
    }
}
