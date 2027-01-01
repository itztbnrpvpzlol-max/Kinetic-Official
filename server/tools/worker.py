"""usage: worker.py TOOL INPUT OUTPUT [OPTION]

CPU-optimized Kinetic media worker. Keeps the existing models, scaling,
frame rate, input sizing, audio mapping, and output codec behaviour.
"""
import glob
import os
import subprocess
import sys
import tempfile

# Set these BEFORE importing NumPy / PyTorch. This VPS exposes four vCPUs;
# reserve one for the API, queue, FFmpeg and the operating system.
CPU_COUNT = os.cpu_count() or 1
try:
    AI_THREADS = max(1, min(int(os.environ.get("KINETIC_AI_THREADS", "3")), CPU_COUNT))
except ValueError:
    AI_THREADS = max(1, min(3, CPU_COUNT))

os.environ.setdefault("OMP_NUM_THREADS", str(AI_THREADS))
os.environ.setdefault("MKL_NUM_THREADS", str(AI_THREADS))
os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
os.environ.setdefault("NUMEXPR_NUM_THREADS", "1")
os.environ.setdefault("VECLIB_MAXIMUM_THREADS", "1")

from PIL import Image, ImageOps

tool, src, out = sys.argv[1:4]
option = sys.argv[4] if len(sys.argv) > 4 else ""

# pymatting (used by rembg) needs a writable numba cache under systemd.
os.environ.setdefault(
    "NUMBA_CACHE_DIR",
    os.path.join(os.environ.get("TOOLS_DIR", "/var/lib/kinetic-tools"), "numba"),
)
video = out.endswith(".mp4")
MODELS = os.path.join(os.environ.get("TOOLS_DIR", "/var/lib/kinetic-tools"), "models")
LIMIT = ["-t", "60"]  # Preserve the existing 60-second input cap.
FIT = "scale='min(1280,iw)':-2"


def ffmpeg(*args):
    subprocess.run(
        ["ffmpeg", "-y", "-loglevel", "error", *args],
        check=True,
    )


def configure_torch(torch):
    """Keep CPU inference inside the VPS allocation and enable oneDNN."""
    torch.set_num_threads(AI_THREADS)
    try:
        torch.set_num_interop_threads(1)
    except RuntimeError:
        # PyTorch only permits setting inter-op threads before parallel work.
        pass
    try:
        torch.backends.mkldnn.enabled = True
    except AttributeError:
        pass
    try:
        torch.set_flush_denormal(True)
    except (AttributeError, RuntimeError):
        pass


def processor():
    if tool == "remove-bg":
        from rembg import new_session, remove

        session = new_session("isnet-general-use")

        def cut(im):
            rgba = remove(im, session=session)
            if not video:
                return rgba
            color = {
                "black": (0, 0, 0, 255),
                "white": (255, 255, 255, 255),
            }.get(option, (0, 255, 0, 255))
            background = Image.new("RGBA", rgba.size, color)
            return Image.alpha_composite(background, rgba).convert("RGB")

        return cut

    if tool == "depth":
        from transformers import pipeline

        depth = pipeline(
            "depth-estimation",
            model="depth-anything/Depth-Anything-V2-Small-hf",
        )

        def map_depth(im):
            result = depth(im)["depth"].convert("RGB")
            return ImageOps.invert(result) if option == "inverted" else result

        return map_depth

    import numpy as np
    import torch
    from spandrel import ModelLoader

    configure_torch(torch)

    name = (
        "realesr-animevideov3.pth"
        if tool == "anime-upscale"
        else "realesr-general-x4v3.pth"
    )
    model_path = os.path.join(MODELS, name)
    model = ModelLoader().load_from_file(model_path).eval()

    # oneDNN can execute convolution-heavy SR models more efficiently in
    # channels-last layout on modern Intel CPUs. Fall back transparently if
    # a particular model wrapper does not support changing memory format.
    try:
        model = model.to(memory_format=torch.channels_last)
    except (AttributeError, RuntimeError, TypeError):
        pass

    scale = 4 if option == "4x" else 2

    def upscale(im):
        # Keep the original input-size/quality behaviour.
        im = im.copy()
        im.thumbnail((960, 960))

        array = np.asarray(im, dtype=np.uint8)
        x = torch.from_numpy(array).permute(2, 0, 1).unsqueeze(0)
        x = x.to(dtype=torch.float32).div_(255.0)
        try:
            x = x.contiguous(memory_format=torch.channels_last)
        except (AttributeError, RuntimeError):
            x = x.contiguous()

        with torch.inference_mode():
            y = model(x)[0].clamp_(0.0, 1.0)
            y = y.permute(1, 2, 0).contiguous()

        result = (y.numpy() * 255.0).round().astype(np.uint8)
        big = Image.fromarray(result)

        target_size = (
            im.width * scale,
            im.height * scale,
        )
        # The 4x model already returns the exact 4x dimensions. Avoid an
        # unnecessary full-resolution Lanczos resample/copy in that case.
        if big.size != target_size:
            big = big.resize(target_size, Image.Resampling.LANCZOS)
        return big

    return upscale


if tool == "slowmo":
    factor = 2 if option == "2x" else 4
    ffmpeg(
        *LIMIT,
        "-i",
        src,
        "-vf",
        FIT
        + f",minterpolate=fps={30 * factor}:mi_mode=mci:mc_mode=aobmc:vsbmc=1,"
        + f"setpts={factor}*PTS,fps=30",
        "-an",
        "-c:v",
        "libx264",
        "-pix_fmt",
        "yuv420p",
        out,
    )
elif not video:
    processor()(Image.open(src).convert("RGB")).save(out)
else:
    with tempfile.TemporaryDirectory(dir=os.path.dirname(out)) as frame_dir:
        ffmpeg(
            *LIMIT,
            "-i",
            src,
            "-vf",
            "fps=30," + FIT,
            f"{frame_dir}/%05d.png",
        )

        run = processor()
        for frame_path in sorted(glob.glob(f"{frame_dir}/*.png")):
            with Image.open(frame_path) as frame:
                processed = run(frame.convert("RGB"))
            processed.save(frame_path, format="PNG", compress_level=1)

        ffmpeg(
            "-framerate",
            "30",
            "-i",
            f"{frame_dir}/%05d.png",
            *LIMIT,
            "-i",
            src,
            "-map",
            "0:v",
            "-map",
            "1:a?",
            "-vf",
            "scale=trunc(iw/2)*2:trunc(ih/2)*2",
            "-c:v",
            "libx264",
            "-pix_fmt",
            "yuv420p",
            "-shortest",
            out,
        )
