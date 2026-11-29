mod pad;
mod server;

use openpad_protocol::{DEFAULT_PORT, MAX_PLAYERS};
use std::net::UdpSocket;

const HELP: &str = "openpad-server [--port N] [--pin 1234] [--name NAME] [--players 1-4] [--stats] [--no-qr] [--qr-invert] [--dry-run]";

fn main() {
    let mut a = std::env::args().skip(1);
    let mut cfg = server::Config {
        name: std::env::var("COMPUTERNAME").unwrap_or_else(|_| "OpenPad PC".into()),
        pin: 0,
        max_players: MAX_PLAYERS,
        port: DEFAULT_PORT,
    };
    let (mut stats, mut qr, mut invert, mut dry) = (false, true, false, false);
    while let Some(k) = a.next() {
        match k.as_str() {
            "--stats" => stats = true,
            "--no-qr" => qr = false,
            "--qr-invert" => invert = true,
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

    let backend: Box<dyn pad::Backend> = if dry {
        Box::new(pad::DryRun)
    } else {
        #[cfg(windows)]
        match pad::vigem::ViGEm::connect() {
            Ok(v) => Box::new(v),
            Err(e) => {
                eprintln!("Cannot reach the ViGEmBus driver ({e}).\nInstall it from https://github.com/nefarius/ViGEmBus/releases and reboot, or use --dry-run.");
                std::process::exit(1);
            }
        }
        #[cfg(not(windows))]
        {
            eprintln!("Only Windows (ViGEmBus) is supported; use --dry-run.");
            std::process::exit(1)
        }
    };

    let sock = UdpSocket::bind(("0.0.0.0", cfg.port)).unwrap_or_else(|e| {
        eprintln!("Cannot bind UDP port {}: {e}", cfg.port);
        std::process::exit(1)
    });
    let ip = local_ip_address::local_ip().map(|i| i.to_string()).unwrap_or_else(|_| "<your-pc-ip>".into());
    let pin = if cfg.pin != 0 { format!("?pin={}", cfg.pin) } else { String::new() };
    let url = format!("openpad://{ip}:{}{pin}", cfg.port);
    println!("OpenPad server '{}' on UDP {ip}:{} (up to {} players{})", cfg.name, cfg.port, cfg.max_players,
        if cfg.pin != 0 { ", PIN required" } else { "" });
    if qr {
        use qrcode::render::unicode::Dense1x2 as D;
        let (dark, light) = if invert { (D::Light, D::Dark) } else { (D::Dark, D::Light) };
        if let Ok(c) = qrcode::QrCode::new(url.as_bytes()) {
            println!("{}", c.render::<D>().dark_color(dark).light_color(light).quiet_zone(true).build());
        }
    }
    println!("Open the OpenPad app and scan the QR code, or let it auto-discover this PC.\n");

    let srv = server::Server::new(sock, backend, cfg);
    srv.spawn_reaper();
    if stats {
        srv.spawn_stats();
    }
    srv.run();
}
