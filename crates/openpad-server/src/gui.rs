#![cfg_attr(windows, windows_subsystem = "windows")]
//! OpenPad server window: QR code, address, live player list.
use eframe::egui::{self, Color32, RichText, Vec2};
use openpad_protocol::{PadKind, DEFAULT_PORT, MAX_PLAYERS};
use openpad_server::{audio, connect_url, local_ip, make_backend, server};
use std::net::UdpSocket;
use std::sync::Arc;

const MINT: Color32 = Color32::from_rgb(0x3D, 0xF2, 0xC0);
const MUTED: Color32 = Color32::from_rgb(0x8A, 0x90, 0xA0);

struct App {
    srv: Option<Arc<server::Server>>,
    error: Option<String>,
    ip: String,
    url: String,
    qr: Vec<bool>,
    qr_w: usize,
}

impl App {
    fn new(pin: u32, dry: bool) -> App {
        let cfg = server::Config {
            name: std::env::var("COMPUTERNAME").unwrap_or_else(|_| "OpenPad PC".into()),
            pin,
            max_players: MAX_PLAYERS,
            port: DEFAULT_PORT,
        };
        let ip = local_ip();
        let url = connect_url(&ip, cfg.port, pin);
        let (mut qr, mut qr_w) = (vec![], 0);
        if let Ok(c) = qrcode::QrCode::new(url.as_bytes()) {
            qr_w = c.width();
            qr = c.to_colors().into_iter().map(|c| c == qrcode::Color::Dark).collect();
        }
        let started = make_backend(dry).and_then(|b| {
            let sock = UdpSocket::bind(("0.0.0.0", cfg.port))
                .map_err(|e| format!("Cannot bind UDP port {}: {e}. Is another OpenPad server running?", cfg.port))?;
            let srv = server::Server::new(sock, b, cfg);
            srv.spawn_reaper();
            audio::spawn(srv.clone());
            let s = srv.clone();
            std::thread::spawn(move || s.run());
            Ok(srv)
        });
        match started {
            Ok(srv) => App { srv: Some(srv), error: None, ip, url, qr, qr_w },
            Err(e) => App { srv: None, error: Some(e), ip, url, qr, qr_w },
        }
    }
}

impl eframe::App for App {
    fn update(&mut self, ctx: &egui::Context, _: &mut eframe::Frame) {
        ctx.request_repaint_after(std::time::Duration::from_millis(500));
        let frame = egui::Frame::none().fill(Color32::from_rgb(0x0B, 0x0C, 0x0F)).inner_margin(24.0);
        egui::CentralPanel::default().frame(frame).show(ctx, |ui| {
            ui.label(RichText::new("OPENPAD").size(30.0).strong().extra_letter_spacing(3.0));
            ui.label(RichText::new("Your phone, a real controller.").color(MUTED));
            ui.add_space(14.0);
            if let Some(e) = &self.error {
                ui.label(RichText::new(e).color(Color32::from_rgb(0xE5, 0x48, 0x4D)));
                return;
            }
            ui.horizontal_top(|ui| {
                let cell = 5.0;
                let n = self.qr_w + 8;
                let (rect, _) = ui.allocate_exact_size(Vec2::splat(n as f32 * cell), egui::Sense::hover());
                let p = ui.painter();
                p.rect_filled(rect, 8.0, Color32::WHITE);
                for (i, dark) in self.qr.iter().enumerate() {
                    if *dark {
                        let (x, y) = ((i % self.qr_w + 4) as f32, (i / self.qr_w + 4) as f32);
                        let r = egui::Rect::from_min_size(rect.min + Vec2::new(x, y) * cell, Vec2::splat(cell));
                        p.rect_filled(r, 0.0, Color32::BLACK);
                    }
                }
                ui.add_space(16.0);
                ui.vertical(|ui| {
                    ui.set_max_width(300.0);
                    ui.label(RichText::new("Scan with the OpenPad app").strong());
                    ui.label(RichText::new(format!("or type  {}", self.ip)).color(MUTED).monospace());
                    if ui.button("Copy link").clicked() {
                        ui.output_mut(|o| o.copied_text = self.url.clone());
                    }
                    ui.add_space(8.0);
                    ui.label(RichText::new("If a phone cannot connect, allow UDP 26760 in the Windows firewall (see README).").color(MUTED).small());
                });
            });
            ui.add_space(16.0);
            ui.label(RichText::new("PLAYERS").small().color(MUTED).extra_letter_spacing(2.0));
            let players = self.srv.as_ref().map(|s| s.players()).unwrap_or_default();
            if players.is_empty() {
                ui.label(RichText::new("Waiting for phones…").color(MUTED));
            }
            for p in players {
                ui.horizontal(|ui| {
                    ui.label(RichText::new(format!("P{}", p.slot + 1)).color(MINT).monospace().strong());
                    ui.label(RichText::new(&p.name).strong());
                    let kind = if p.kind == PadKind::DualShock4 { "DualShock 4" } else { "Xbox 360" };
                    let audio = if p.audio { "  ·  audio" } else { "" };
                    ui.label(RichText::new(format!("{}  ·  {} ms  ·  {kind}{audio}", p.ip, p.rtt_ms)).color(MUTED).small());
                    if ui.small_button("Remove").clicked() {
                        if let Some(s) = &self.srv {
                            s.kick(p.slot);
                        }
                    }
                });
            }
        });
    }
}

fn main() -> eframe::Result {
    let args: Vec<String> = std::env::args().collect();
    let pin = args.iter().position(|a| a == "--pin").and_then(|i| args.get(i + 1)).and_then(|v| v.parse().ok()).unwrap_or(0);
    let dry = args.iter().any(|a| a == "--dry-run");
    let viewport = egui::ViewportBuilder::default().with_inner_size([620.0, 520.0]).with_min_inner_size([520.0, 420.0]);
    eframe::run_native(
        "OpenPad Server",
        eframe::NativeOptions { viewport, ..Default::default() },
        Box::new(move |cc| {
            cc.egui_ctx.set_visuals(egui::Visuals::dark());
            Ok(Box::new(App::new(pin, dry)))
        }),
    )
}
