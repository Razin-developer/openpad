//! Virtual pad backends: ViGEm (Windows) or a no-op "dry run" for testing.
use openpad_protocol::{PadKind, State};

pub trait Pad: Send {
    fn update(&mut self, s: &State);
}

/// Creates pads. `on_rumble(large, small)` is called from a driver thread.
pub trait Backend: Send + Sync {
    fn create(&self, kind: PadKind, on_rumble: Box<dyn Fn(u8, u8) + Send>) -> Result<Box<dyn Pad>, String>;
}

pub struct DryRun;
struct NullPad;
impl Pad for NullPad {
    fn update(&mut self, _: &State) {}
}
impl Backend for DryRun {
    fn create(&self, _: PadKind, _: Box<dyn Fn(u8, u8) + Send>) -> Result<Box<dyn Pad>, String> {
        Ok(Box::new(NullPad))
    }
}

#[cfg(windows)]
pub mod vigem {
    use super::*;
    use vigem_client::{Client, DS4Report, DualShock4Wired, TargetId, XButtons, XGamepad, Xbox360Wired};

    pub struct ViGEm(Client);
    impl ViGEm {
        pub fn connect() -> Result<Self, String> {
            Client::connect().map(ViGEm).map_err(|e| format!("{e:?}"))
        }
    }
    struct XPad(Xbox360Wired<Client>);
    impl Pad for XPad {
        fn update(&mut self, s: &State) {
            let g = XGamepad {
                buttons: XButtons(s.buttons),
                left_trigger: s.lt,
                right_trigger: s.rt,
                thumb_lx: s.lx,
                thumb_ly: s.ly,
                thumb_rx: s.rx,
                thumb_ry: s.ry,
            };
            let _ = self.0.update(&g);
        }
    }
    struct Ds4Pad(DualShock4Wired<Client>);
    impl Pad for Ds4Pad {
        fn update(&mut self, s: &State) {
            use openpad_protocol::buttons as b;
            let axis = |v: i16| ((v as i32 + 32768) >> 8) as u8;
            let has = |m: u16| s.buttons & m != 0;
            let (u, d, l, r) = (has(b::DPAD_UP), has(b::DPAD_DOWN), has(b::DPAD_LEFT), has(b::DPAD_RIGHT));
            // Hat switch: 0=N 1=NE 2=E 3=SE 4=S 5=SW 6=W 7=NW 8=released.
            let hat: u16 = match (u, d, l, r) {
                (true, _, false, false) => 0, (true, _, _, true) => 1, (false, false, _, true) => 2, (_, true, _, true) => 3,
                (_, true, false, false) => 4, (_, true, true, _) => 5, (false, false, true, _) => 6, (true, _, true, _) => 7, _ => 8,
            };
            let mut btn = hat;
            for (m, bit) in [(b::X, 0x10), (b::A, 0x20), (b::B, 0x40), (b::Y, 0x80), (b::LB, 0x100), (b::RB, 0x200),
                             (b::BACK, 0x1000), (b::START, 0x2000), (b::L3, 0x4000), (b::R3, 0x8000)] {
                if has(m) { btn |= bit; }
            }
            if s.lt > 200 { btn |= 0x400; }
            if s.rt > 200 { btn |= 0x800; }
            let rep = DS4Report {
                thumb_lx: axis(s.lx), thumb_ly: 255 - axis(s.ly), thumb_rx: axis(s.rx), thumb_ry: 255 - axis(s.ry),
                buttons: btn, special: has(b::GUIDE) as u8, trigger_l: s.lt, trigger_r: s.rt,
            };
            let _ = self.0.update(&rep);
        }
    }

    impl Backend for ViGEm {
        fn create(&self, kind: PadKind, on_rumble: Box<dyn Fn(u8, u8) + Send>) -> Result<Box<dyn Pad>, String> {
            if kind == PadKind::DualShock4 {
                let c = self.0.try_clone().map_err(|e| format!("{e:?}"))?;
                let mut t = DualShock4Wired::new(c, TargetId::DUALSHOCK4_WIRED);
                t.plugin().map_err(|e| format!("{e:?}"))?;
                t.wait_ready().map_err(|e| format!("{e:?}"))?;
                let _ = on_rumble; // vigem-client has no DS4 rumble notification yet
                return Ok(Box::new(Ds4Pad(t)));
            }
            let c = self.0.try_clone().map_err(|e| format!("{e:?}"))?;
            let mut t = Xbox360Wired::new(c, TargetId::XBOX360_WIRED);
            t.plugin().map_err(|e| format!("{e:?}"))?;
            t.wait_ready().map_err(|e| format!("{e:?}"))?;
            if let Ok(n) = t.request_notification() {
                // Thread ends by itself when the target is dropped.
                n.spawn_thread(move |_, d| on_rumble(d.large_motor, d.small_motor));
            }
            Ok(Box::new(XPad(t)))
        }
    }
}
