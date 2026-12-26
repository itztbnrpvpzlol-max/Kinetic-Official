"""usage: worker.py TOOL INPUT OUTPUT  (.png output = photo, .mp4 output = video)"""
import glob, os, subprocess, sys, tempfile
from PIL import Image

tool, src, out = sys.argv[1:4]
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
            green = Image.new("RGBA", rgba.size, (0, 255, 0, 255))  # MP4 has no transparency
            return Image.alpha_composite(green, rgba).convert("RGB")
        return cut
    if tool == "depth":
        from transformers import pipeline
        depth = pipeline("depth-estimation", model="depth-anything/Depth-Anything-V2-Small-hf")
        return lambda im: depth(im)["depth"].convert("RGB")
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
        return big.resize((im.width * 2 // 2 * 2, im.height * 2 // 2 * 2), Image.LANCZOS)
    return upscale

if tool == "slowmo":
    ffmpeg(*LIMIT, "-i", src, "-vf", FIT + ",minterpolate=fps=120:mi_mode=mci:mc_mode=aobmc:vsbmc=1,setpts=4*PTS,fps=30",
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
