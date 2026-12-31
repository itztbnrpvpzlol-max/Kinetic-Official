use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::OnceLock;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};

use effectcraft_effects::{Buf, EffectCtx, EffectSpec};
use effectcraft_gpu::{Gpu, wgpu};
use effectcraft_render::{Accelerator, FxStep};

static DEVICE: OnceLock<Option<Gpu>> = OnceLock::new();
static BROKEN: AtomicBool = AtomicBool::new(false);
static ON_GPU: AtomicU64 = AtomicU64::new(0);
static ON_CPU: AtomicU64 = AtomicU64::new(0);

fn device() -> Option<&'static Gpu> {
    if BROKEN.load(Ordering::Relaxed) {
        return None;
    }
    DEVICE.get_or_init(|| catch_unwind(|| open(wgpu::Backends::VULKAN).ok()).ok().flatten()).as_ref()
}

pub fn supports(spec: &EffectSpec) -> bool {
    spec.gpu && device().is_some_and(|g| g.supports_effect(spec.id))
}

pub fn run(spec: &'static EffectSpec, ctx: EffectCtx<'_>, buf: &Buf) -> Option<Buf> {
    let gpu = device()?;
    let chain = [FxStep { spec, ctx }];
    match catch_unwind(AssertUnwindSafe(|| gpu.effects(&chain, buf, None))) {
        Ok(out) => {
            if out.is_some() {
                ON_GPU.fetch_add(1, Ordering::Relaxed);
            }
            out
        }
        Err(_) => {
            BROKEN.store(true, Ordering::Relaxed);
            None
        }
    }
}

pub fn count_cpu() {
    ON_CPU.fetch_add(1, Ordering::Relaxed);
}

fn open(backends: wgpu::Backends) -> Result<Gpu, String> {
    let mut desc = wgpu::InstanceDescriptor::new_without_display_handle();
    desc.backends = backends;
    let instance = wgpu::Instance::new(desc);
    let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions::default())).map_err(|e| e.to_string())?;
    let limits = adapter.limits();
    let wanted = wgpu::DeviceDescriptor { required_limits: limits, ..Default::default() };
    let (device, queue) = pollster::block_on(adapter.request_device(&wanted)).map_err(|e| e.to_string())?;
    Gpu::new(&adapter, device, queue)
}

fn probe(backends: wgpu::Backends) -> String {
    match catch_unwind(|| open(backends)) {
        Ok(Ok(gpu)) => format!("Ready: {}", gpu.name()),
        Ok(Err(why)) => format!("No: {why}"),
        Err(_) => "No: driver error".to_string(),
    }
}

pub fn report() -> String {
    let engine = match device() {
        Some(g) => g.name(),
        None => "Not available, using CPU".to_string(),
    };
    let vulkan = probe(wgpu::Backends::VULKAN);
    format!("{engine}\n{vulkan}\n{} on GPU, {} on CPU", ON_GPU.load(Ordering::Relaxed), ON_CPU.load(Ordering::Relaxed))
}
