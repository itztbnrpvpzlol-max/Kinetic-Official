use effectcraft_raster::Image;
use effectcraft_track::roto::refine::{MatteParams, matte_alpha};
use effectcraft_track::roto::{FrameSeg, SegOpts, Stroke, StrokeKind, rgb_of, segment, warp_prior};
use serde_json::Value as Json;

fn num(j: &Json, key: &str, fallback: f64) -> f64 {
    j.get(key).and_then(Json::as_f64).filter(|v| v.is_finite()).unwrap_or(fallback)
}

fn strokes_of(j: &Json) -> Vec<Stroke> {
    let Some(list) = j.get("strokes").and_then(Json::as_array) else { return Vec::new() };
    list.iter()
        .filter_map(|s| {
            let kind = StrokeKind::from_name(s.get("kind")?.as_str()?)?;
            let points: Vec<[f64; 2]> = s
                .get("points")?
                .as_array()?
                .iter()
                .filter_map(|p| Some([p.get(0)?.as_f64()?, p.get(1)?.as_f64()?]))
                .collect();
            Some(Stroke { kind, frame: 0, radius: num(s, "radius", 8.0).max(0.5), points, object: 0 })
        })
        .collect()
}

pub fn run(cur: &[u8], width: u32, height: u32, options: &str, prev: Option<&[u8]>, prev_seg: Option<&[u8]>) -> Option<Vec<u8>> {
    let pixels = (width as usize).checked_mul(height as usize)?;
    let bytes = pixels.checked_mul(4)?;
    if pixels == 0 || cur.len() < bytes {
        return None;
    }
    let j: Json = serde_json::from_str(options).ok()?;
    let image = Image::from_rgba8(width, height, &cur[..bytes]);
    let opts = SegOpts {
        scale: 1.0,
        search_radius: num(&j, "searchRadius", 15.0).max(0.0),
        motion_threshold: num(&j, "motionThreshold", 10.0),
        motion_damping: num(&j, "motionDamping", 20.0),
        best: j.get("best").and_then(Json::as_bool).unwrap_or(false),
    };
    let strokes = strokes_of(&j);
    let refs: Vec<&Stroke> = strokes.iter().collect();
    let refine_radius = num(&j, "refineRadius", 0.0).max(0.0);
    let prior = match (prev, prev_seg.and_then(FrameSeg::from_bytes)) {
        (Some(p), Some(s)) if p.len() >= bytes && s.w == width as usize && s.h == height as usize => {
            Some(warp_prior(&Image::from_rgba8(width, height, &p[..bytes]), &s, &image, &opts))
        }
        _ => None,
    };
    if prior.is_none() && !strokes.iter().any(|s| s.kind == StrokeKind::Fg) {
        return None;
    }
    let seg = segment(&image, &refs, prior.as_ref(), &opts, refine_radius);
    let params = MatteParams {
        rb_feather: num(&j, "feather", 0.0).max(0.0),
        rb_contrast: num(&j, "contrast", 0.0),
        rb_shift: num(&j, "shiftEdge", 0.0),
        rb_chatter: 0.0,
        smooth: 1.0,
        feather: 0.0,
        contrast: 0.0,
        shift: 0.0,
        chatter: 0.0,
        motion_blur: false,
        mb_samples: 11,
        shutter_angle: 180.0,
        higher_quality: opts.best,
        decontaminate: false,
        decontamination: 100.0,
        extend_where_smoothed: false,
        increase_radius: 0.0,
    };
    let alpha = matte_alpha(&rgb_of(&image), &seg, None, None, &params, refine_radius, 1.0);
    let packed = seg.to_bytes();
    let mut out = Vec::with_capacity(4 + packed.len() + alpha.len());
    out.extend_from_slice(&(packed.len() as u32).to_le_bytes());
    out.extend_from_slice(&packed);
    out.extend(alpha.iter().map(|a| (a.clamp(0.0, 1.0) * 255.0).round() as u8));
    Some(out)
}
