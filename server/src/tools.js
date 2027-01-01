const express = require("express"), multer = require("multer"), path = require("path"), fs = require("fs"), crypto = require("crypto");
const { spawn } = require("child_process");

module.exports = (app, pool, authenticate) => {
  // ---- AI tools: one job at a time, results kept for 6 hours ----
  const root = process.env.TOOLS_DIR || "/var/lib/kinetic-tools";
  const python = process.env.TOOLS_PYTHON || "/opt/kinetic/tools-venv/bin/python";
  const script = path.join(__dirname, "..", "tools", "worker.py");
  const jobsDir = path.join(root, "jobs");
  const tools = ["anime-upscale", "real-upscale", "slowmo", "depth", "remove-bg"];
  const jobs = new Map(), queue = [];
  let busy = false;
  fs.mkdirSync(jobsDir, { recursive: true });
  const upload = multer({ dest: jobsDir, limits: { fileSize: 100 * 1024 * 1024, files: 1 } });

  function removeFiles(job) {
    fs.rm(job.input, { force: true }, () => {});
    fs.rm(job.output, { force: true }, () => {});
  }

  function finish(job, err, stderr) {
    if (job.cancelled) {
      job.status = "cancelled";
      removeFiles(job);
    } else if (err) {
      job.status = "failed";
      job.error = String(stderr || "").trim().split("\n").pop() || "Processing failed.";
      console.error(stderr || err);
      fs.rm(job.input, { force: true }, () => {});
      setTimeout(() => { fs.rm(job.output, { force: true }, () => {}); jobs.delete(job.id); }, 6 * 3600 * 1000).unref();
    } else {
      job.status = "done";
      fs.rm(job.input, { force: true }, () => {});
      setTimeout(() => { fs.rm(job.output, { force: true }, () => {}); jobs.delete(job.id); }, 6 * 3600 * 1000).unref();
    }
    busy = false;
    pump();
  }

  function pump() {
    if (busy || !queue.length) return;
    const job = queue.shift();
    if (job.cancelled) return pump();
    busy = true;
    job.status = "working";
    // Detached process group lets cancellation terminate nice + Python + any
    // descendants together instead of leaving the actual inference alive.
    const child = spawn("nice", ["-n", "19", python, script, job.tool, job.input, job.output, job.option], {
      detached: true,
      stdio: ["ignore", "ignore", "pipe"],
      env: { ...process.env, TOOLS_DIR: root, HF_HOME: path.join(root, "hf") },
    });
    job.child = child;
    let stderr = "";
    child.stderr.setEncoding("utf8");
    child.stderr.on("data", chunk => { if (stderr.length < 65536) stderr += chunk; });
    child.on("error", err => { job.spawnError = err; });
    child.on("close", (code, signal) => {
      job.child = null;
      const err = job.spawnError || (code === 0 ? null : new Error(signal ? `Worker stopped: ${signal}` : `Worker exited: ${code}`));
      finish(job, err, stderr);
    });
    // Safety timeout also kills the complete process group.
    job.timeout = setTimeout(() => cancelRunning(job), 6 * 3600 * 1000);
    job.timeout.unref();
  }

  function cancelRunning(job) {
    if (!job || job.status !== "working" || !job.child || job.cancelled) return;
    job.cancelled = true;
    job.status = "cancelling";
    const pid = job.child.pid;
    if (pid) {
      try { process.kill(-pid, "SIGTERM"); } catch (_) {
        try { job.child.kill("SIGTERM"); } catch (_) {}
      }
      // Force-kill anything that ignores SIGTERM.
      job.killTimer = setTimeout(() => {
        try { process.kill(-pid, "SIGKILL"); } catch (_) {
          try { job.child && job.child.kill("SIGKILL"); } catch (_) {}
        }
      }, 5000);
      job.killTimer.unref();
    }
  }

  app.post("/v1/tools/:tool", authenticate, (req, res, next) => upload.single("file")(req, res, (error) => {
    if (error) return res.status(400).json({ error: "Files must be 100 MB or smaller." });
    if (!req.file) return res.status(400).json({ error: "Choose a photo or video." });
    const reject = (code, message) => { fs.rm(req.file.path, { force: true }, () => {}); res.status(code).json({ error: message }); };
    const video = req.file.mimetype.startsWith("video/");
    if (!tools.includes(req.params.tool)) return reject(404, "Unknown tool.");
    if (!video && !req.file.mimetype.startsWith("image/")) return reject(400, "Only photos and videos are supported.");
    if (!video && req.params.tool === "slowmo") return reject(400, "Slow motion needs a video.");
    if ([...jobs.values()].some((j) => j.user === req.user.id && (j.status === "queued" || j.status === "working" || j.status === "cancelling"))) return reject(429, "You already have a job running.");
    const id = crypto.randomUUID(), ext = video ? "mp4" : "png";
    const job = { id, user: req.user.id, tool: req.params.tool, input: req.file.path, output: path.join(jobsDir, id + "." + ext), ext, option: ["2x", "4x", "green", "black", "white", "normal", "inverted"].includes(req.body.option) ? req.body.option : "", status: "queued", cancelled: false };
    jobs.set(id, job); queue.push(job); pump();
    res.status(202).json({ id, ext });
  }));

  const own = (req, res) => { const j = jobs.get(req.params.id); if (!j || j.user !== req.user.id) { res.status(404).json({ error: "That job has expired." }); return null; } return j; };

  // Client calls this when the user presses Stop waiting or leaves the tool.
  app.delete("/v1/tools/jobs/:id", authenticate, (req, res) => {
    const job = own(req, res);
    if (!job) return;
    if (job.status === "queued") {
      job.cancelled = true;
      job.status = "cancelled";
      const index = queue.indexOf(job);
      if (index !== -1) queue.splice(index, 1);
      removeFiles(job);
      jobs.delete(job.id);
      return res.json({ status: "cancelled" });
    }
    if (job.status === "working" || job.status === "cancelling") {
      cancelRunning(job);
      return res.json({ status: "cancelling" });
    }
    if (job.status === "done" || job.status === "failed" || job.status === "cancelled") {
      return res.json({ status: job.status });
    }
    return res.json({ status: job.status });
  });

  app.get("/v1/tools/jobs/:id", authenticate, (req, res) => { const j = own(req, res); if (j) res.json({ status: j.status, error: j.error }); });
  app.get("/v1/tools/jobs/:id/result", authenticate, (req, res) => { const j = own(req, res); if (j && j.status === "done") res.sendFile(j.output); else if (j) res.status(409).json({ error: "Not ready yet." }); });
};
