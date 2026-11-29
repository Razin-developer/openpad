use openpad_protocol::{DEFAULT_PORT, MAX_PLAYERS};
use openpad_server::{audio, connect_url, local_ip, make_backend, server};
use std::net::UdpSocket;

const HELP: &str = "openpad-server [--port N] [--pin 1234] [--name NAME] [--players 1-4] [--stats] [--no-qr] [--qr-invert] [--no-audio] [--dry-run]\n(For the window version run openpad-gui.exe.)";

fn main() {
    let mut a = std::env::args().skip(1);
    let mut cfg = server::Config {
        name: std::env::var("COMPUTERNAME").unwrap_or_else(|_| "OpenPad PC".into()),
        pin: 0,
        max_players: MAX_PLAYERS,
        port: DEFAULT_PORT,
    };
    let (mut stats, mut qr, mut invert, mut dry, mut aud) = (false, true, false, false, true);
    while let Some(k) = a.next() {
        match k.as_str() {
            "--stats" => stats = true,
            "--no-qr" => qr = false,
            "--qr-invert" => invert = true,
            "--no-audio" => aud = false,
            "--dry-run" => dry = true,
            "--port" | "--pin" | "--name" | "--players" => {
                let Some(v) = a.next() else { return println!("{k} needs a value\n{HELP}") };
                match k.as_str() {
                    "--port" => cfg.port = v.parse().expect("bad port"),
                    "--pin" => cfg.pin = v.parse().expect("pin must be a number"),
                    "--name" => cfg.name = v,
                    _ => cfg.max_players = v.parse::<usize>().expect("bad count").clamp(1, MAX_PLAYERS),
                }
            }
            _ => return println!("{HELP}"),
        }
    }
    let backend = make_backend(dry).unwrap_or_else(|e| {
        eprintln!("{e}");
        std::process::exit(1)
    });
    let sock = UdpSocket::bind(("0.0.0.0", cfg.port)).unwrap_or_else(|e| {
        eprintln!("Cannot bind UDP port {}: {e}", cfg.port);
        std::process::exit(1)
    });
    let ip = local_ip();
    println!(
        "OpenPad server {} on UDP {ip}:{} (up to {} players{})",
        cfg.name,
        cfg.port,
        cfg.max_players,
        if cfg.pin != 0 { ", PIN required" } else { "" }
    );
    if qr {
        use qrcode::render::unicode::Dense1x2 as D;
        let (dark, light) = if invert { (D::Light, D::Dark) } else { (D::Dark, D::Light) };
        if let Ok(c) = qrcode::QrCode::new(connect_url(&ip, cfg.port, cfg.pin).as_bytes()) {
            println!("{}", c.render::<D>().dark_color(dark).light_color(light).quiet_zone(true).build());
        }
    }
    println!("Open the OpenPad app and scan the QR code, or let it auto-discover this PC.\n");
    let srv = server::Server::new(sock, backend, cfg);
    srv.spawn_reaper();
    if stats {
        srv.spawn_stats();
    }
    if aud {
        audio::spawn(srv.clone());
    }
    srv.run();
}
