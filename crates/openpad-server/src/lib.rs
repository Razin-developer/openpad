pub mod audio;
pub mod pad;
pub mod server;

/// `openpad://ip:port[?pin=n]`, what the QR code and the phone use.
pub fn connect_url(ip: &str, port: u16, pin: u32) -> String {
    format!("openpad://{ip}:{port}{}", if pin != 0 { format!("?pin={pin}") } else { String::new() })
}

pub fn local_ip() -> String {
    local_ip_address::local_ip().map(|i| i.to_string()).unwrap_or_else(|_| "<your-pc-ip>".into())
}

/// Creates the ViGEm backend, or the no-op one for `--dry-run`/non-Windows.
pub fn make_backend(dry: bool) -> Result<Box<dyn pad::Backend>, String> {
    if dry {
        return Ok(Box::new(pad::DryRun));
    }
    #[cfg(windows)]
    {
        pad::vigem::ViGEm::connect()
            .map(|v| Box::new(v) as Box<dyn pad::Backend>)
            .map_err(|e| format!("Cannot reach the ViGEmBus driver ({e}). Install it from https://github.com/nefarius/ViGEmBus/releases and reboot."))
    }
    #[cfg(not(windows))]
    Err("Only Windows (ViGEmBus) is supported; use --dry-run.".into())
}
