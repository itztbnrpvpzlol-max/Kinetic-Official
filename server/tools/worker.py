"""usage: worker.py TOOL INPUT OUTPUT  (.png output = photo, .mp4 output = video)"""
import glob, os, subprocess, sys, tempfile
from PIL import Image, ImageOps

tool, src, out = sys.argv[1:4]
option = sys.argv[4] if len(sys.argv) > 4 else ""
# pymatting (used by rembg) needs a writable numba cache; site-packages is read-only under systemd.
os.environ.setdefault("NUMBA_CACHE_DIR", os.path.join(os.environ.get("TOOLS_DIR", "/var/lib/kinetic-tools"), "numba"))
video = out.endswith(".mp4")
MODELS = os.path.join(os.environ.get("TOOLS_DIR", "/var/lib/kinetic-tools"), "models")
LIMIT = ["-t", "60"]                      # CPU server: first 60 seconds only
FIT = "scale='min(1280,iw)':-2"

def ffmpeg(*a):
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", *a], check=True)

def processor():
    if tool == "remove-bg":
        from rembg import new_session, remove
        session = new_session("isnet-general-use")
        def cut(im):
            rgba = remove(im, session=session)
            if not video:
                return rgba
            color = {"black": (0, 0, 0, 255), "white": (255, 255, 255, 255)}.get(option, (0, 255, 0, 255))
            green = Image.new("RGBA", rgba.size, color)  # MP4 has no transparency
            return Image.alpha_composite(green, rgba).convert("RGB")
        return cut
    if tool == "depth":
        from transformers import pipeline
        depth = pipeline("depth-estimation", model="depth-anything/Depth-Anything-V2-Small-hf")
        def map_depth(im):
            d = depth(im)["depth"].convert("RGB")
            return ImageOps.invert(d) if option == "inverted" else d
        return map_depth
    import numpy as np, torch
    from spandrel import ModelLoader
    name = "realesr-animevideov3.pth" if tool == "anime-upscale" else "realesr-general-x4v3.pth"
    model = ModelLoader().load_from_file(os.path.join(MODELS, name)).eval()
    def upscale(im):
        im = im.copy(); im.thumbnail((960, 960))
        x = torch.from_numpy(np.array(im)).permute(2, 0, 1)[None].float() / 255
        with torch.inference_mode():
            y = model(x)[0].clamp(0, 1).permute(1, 2, 0).numpy()
        big = Image.fromarray((y * 255).round().astype("uint8"))
        k = 4 if option == "4x" else 2
        return big.resize((im.width * k // 2 * 2, im.height * k // 2 * 2), Image.LANCZOS)
    return upscale

if tool == "slowmo":
    k = 2 if option == "2x" else 4
    ffmpeg(*LIMIT, "-i", src, "-vf", FIT + f",minterpolate=fps={30 * k}:mi_mode=mci:mc_mode=aobmc:vsbmc=1,setpts={k}*PTS,fps=30",
           "-an", "-c:v", "libx264", "-pix_fmt", "yuv420p", out)
elif not video:
    processor()(Image.open(src).convert("RGB")).save(out)
else:
    with tempfile.TemporaryDirectory(dir=os.path.dirname(out)) as d:
        ffmpeg(*LIMIT, "-i", src, "-vf", "fps=30," + FIT, f"{d}/%05d.png")
        run = processor()
        for f in sorted(glob.glob(f"{d}/*.png")):
            run(Image.open(f).convert("RGB")).save(f)
        ffmpeg("-framerate", "30", "-i", f"{d}/%05d.png", *LIMIT, "-i", src, "-map", "0:v", "-map", "1:a?",
               "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-shortest", out)
