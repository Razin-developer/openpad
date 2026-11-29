//! Virtual pad backends: ViGEm (Windows) or a no-op "dry run" for testing.
use openpad_protocol::State;

pub trait Pad: Send {
    fn update(&mut self, s: &State);
}

/// Creates pads. `on_rumble(large, small)` is called from a driver thread.
pub trait Backend: Send + Sync {
    fn create(&self, on_rumble: Box<dyn Fn(u8, u8) + Send>) -> Result<Box<dyn Pad>, String>;
}

pub struct DryRun;
struct NullPad;
impl Pad for NullPad {
    fn update(&mut self, _: &State) {}
}
impl Backend for DryRun {
    fn create(&self, _: Box<dyn Fn(u8, u8) + Send>) -> Result<Box<dyn Pad>, String> {
        Ok(Box::new(NullPad))
    }
}

#[cfg(windows)]
pub mod vigem {
    use super::*;
    use vigem_client::{Client, TargetId, XButtons, XGamepad, Xbox360Wired};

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
    impl Backend for ViGEm {
        fn create(&self, on_rumble: Box<dyn Fn(u8, u8) + Send>) -> Result<Box<dyn Pad>, String> {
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
