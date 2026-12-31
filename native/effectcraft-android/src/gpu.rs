use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::OnceLock;
use std::sync::atomic::{AtomicBool, Ordering};

use effectcraft_effects::{Buf, EffectCtx, EffectSpec};
use effectcraft_gpu::Gpu;
use effectcraft_render::{Accelerator, FxStep};

static DEVICE: OnceLock<Option<Gpu>> = OnceLock::new();
static BROKEN: AtomicBool = AtomicBool::new(false);

fn device() -> Option<&'static Gpu> {
    if BROKEN.load(Ordering::Relaxed) {
        return None;
    }
    DEVICE.get_or_init(|| catch_unwind(Gpu::headless).ok().flatten()).as_ref()
}

pub fn supports(spec: &EffectSpec) -> bool {
    spec.gpu && device().is_some_and(|g| g.supports_effect(spec.id))
}

pub fn run(spec: &'static EffectSpec, ctx: EffectCtx<'_>, buf: &Buf) -> Option<Buf> {
    let gpu = device()?;
    let chain = [FxStep { spec, ctx }];
    match catch_unwind(AssertUnwindSafe(|| gpu.effects(&chain, buf, None))) {
        Ok(out) => out,
        Err(_) => {
            BROKEN.store(true, Ordering::Relaxed);
            None
        }
    }
}
