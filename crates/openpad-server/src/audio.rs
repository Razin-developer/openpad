//! Captures what the PC is playing (WASAPI loopback via cpal) and streams it
//! to phones that asked for it, as 48 kHz stereo s16 in 5 ms chunks.
use crate::server::Server;
use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::SampleFormat;
use openpad_protocol::{AUDIO_CHUNK_BYTES, AUDIO_RATE};
use std::sync::{Arc, Mutex};

pub fn spawn(srv: Arc<Server>) {
    std::thread::spawn(move || {
        // The stream is not Send, so it lives and dies on this thread.
        let Some(dev) = cpal::default_host().default_output_device() else { return eprintln!("audio: no output device") };
        let Ok(cfg) = dev.default_output_config() else { return eprintln!("audio: no output config") };
        let (ch, rate) = (cfg.channels() as usize, cfg.sample_rate().0 as f64);
        let acc = Mutex::new((Vec::<u8>::new(), 0u16, 0.0f64, 0f32, 0f32)); // bytes, seq, resample phase, last L, last R
        let srv2 = srv.clone();
        let feed = move |frames: &mut dyn Iterator<Item = (f32, f32)>| {
            let targets = srv2.audio_targets();
            if targets.is_empty() { return; }
            let mut a = acc.lock().unwrap();
            let step = rate / AUDIO_RATE as f64;
            for (l, r) in frames {
                // Linear resample to 48 kHz.
                let (pl, pr) = (a.3, a.4);
                a.2 += 1.0;
                while a.2 >= step {
                    a.2 -= step;
                    let t = a.2.min(1.0) as f32; // output instant lies a.2 input samples before the current one
                    let (ol, or) = (l + (pl - l) * t, r + (pr - r) * t);
                    a.0.extend_from_slice(&((ol.clamp(-1.0, 1.0) * 32767.0) as i16).to_le_bytes());
                    a.0.extend_from_slice(&((or.clamp(-1.0, 1.0) * 32767.0) as i16).to_le_bytes());
                    if a.0.len() >= AUDIO_CHUNK_BYTES {
                        let chunk: Vec<u8> = a.0.drain(..AUDIO_CHUNK_BYTES).collect();
                        a.1 = a.1.wrapping_add(1);
                        srv2.send_audio(&targets, a.1, &chunk);
                    }
                }
                a.3 = l; a.4 = r;
            }
        };
        let err = |e| eprintln!("audio: {e}");
        let stream = match cfg.sample_format() {
            SampleFormat::F32 => dev.build_input_stream(&cfg.config(), move |d: &[f32], _| {
                feed(&mut d.chunks(ch).map(|f| (f[0], *f.get(1).unwrap_or(&f[0]))))
            }, err, None),
            SampleFormat::I16 => dev.build_input_stream(&cfg.config(), move |d: &[i16], _| {
                feed(&mut d.chunks(ch).map(|f| (f[0] as f32 / 32768.0, *f.get(1).unwrap_or(&f[0]) as f32 / 32768.0)))
            }, err, None),
            other => return eprintln!("audio: unsupported sample format {other:?}"),
        };
        let s = match stream {
            Ok(s) => s,
            Err(e) => return eprintln!("audio: cannot capture ({e})"),
        };
        if let Err(e) = s.play() {
            return eprintln!("audio: cannot start capture ({e})");
        }
        loop {
            std::thread::park();
        }
    });
}
