const express = require("express"), multer = require("multer"), path = require("path"), fs = require("fs"), crypto = require("crypto");
const { execFile } = require("child_process");

module.exports = (app, pool, authenticate) => {
  // ---- Effect templates: anyone signed in can read, only staff can post ----
  const isStaff = async (id) => (await pool.query("SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id WHERE ur.user_id=$1 LIMIT 1", [id])).rowCount > 0;
  app.get("/v1/templates", authenticate, async (req, res, next) => {
    try {
      const templates = (await pool.query("SELECT id, title, effects, category, thumb, featured FROM effect_templates ORDER BY id DESC LIMIT 100")).rows;
      const categories = (await pool.query("SELECT name FROM template_categories ORDER BY name")).rows.map((r) => r.name);
      res.json({ templates, categories });
    } catch (e) { next(e); }
  });
  const body = express.json({ type: "application/vnd.kinetic+json", limit: "600kb" });
  app.post("/v1/templates/categories", authenticate, body, async (req, res, next) => {
    try {
      if (!(await isStaff(req.user.id))) return res.status(403).json({ error: "Only admins can add categories." });
      const name = String(req.body.name || "").trim().slice(0, 24);
      if (!name) return res.status(400).json({ error: "Enter a category name." });
      await pool.query("INSERT INTO template_categories(name) VALUES($1) ON CONFLICT DO NOTHING", [name]);
      res.status(201).json({ ok: true });
    } catch (e) { next(e); }
  });
  app.post("/v1/templates", authenticate, body, async (req, res, next) => {
    try {
      if (!(await isStaff(req.user.id))) return res.status(403).json({ error: "Only admins can post templates." });
      const title = String(req.body.title || "").trim().slice(0, 60), effects = req.body.effects, thumb = String(req.body.thumb || "");
      if (!title || !Array.isArray(effects) || !effects.length) return res.status(400).json({ error: "A title and at least one effect are required." });
      if (!/^[A-Za-z0-9+/=]{100,400000}$/.test(thumb)) return res.status(400).json({ error: "Choose a thumbnail." });
      await pool.query("INSERT INTO effect_templates(title, effects, category, thumb, featured) VALUES($1, $2::jsonb, $3, $4, $5)",
        [title, JSON.stringify(effects), String(req.body.category || "").slice(0, 24), thumb, req.body.featured === true]);
      res.status(201).json({ ok: true });
    } catch (e) { next(e); }
  });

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

  function pump() {
    if (busy || !queue.length) return;
    const job = queue.shift();
    busy = true; job.status = "working";
    execFile("nice", ["-n", "19", python, script, job.tool, job.input, job.output, job.option], { timeout: 6 * 3600 * 1000, env: { ...process.env, TOOLS_DIR: root, HF_HOME: path.join(root, "hf") } }, (err, _out, stderr) => {
      job.status = err ? "failed" : "done";
      if (err) { job.error = String(stderr).trim().split("\n").pop() || "Processing failed."; console.error(stderr); }
      fs.rm(job.input, { force: true }, () => {});
      setTimeout(() => { fs.rm(job.output, { force: true }, () => {}); jobs.delete(job.id); }, 6 * 3600 * 1000).unref();
      busy = false; pump();
    });
  }
  app.post("/v1/tools/:tool", authenticate, (req, res, next) => upload.single("file")(req, res, (error) => {
    if (error) return res.status(400).json({ error: "Files must be 100 MB or smaller." });
    if (!req.file) return res.status(400).json({ error: "Choose a photo or video." });
    const reject = (code, message) => { fs.rm(req.file.path, { force: true }, () => {}); res.status(code).json({ error: message }); };
    const video = req.file.mimetype.startsWith("video/");
    if (!tools.includes(req.params.tool)) return reject(404, "Unknown tool.");
    if (!video && !req.file.mimetype.startsWith("image/")) return reject(400, "Only photos and videos are supported.");
    if (!video && req.params.tool === "slowmo") return reject(400, "Slow motion needs a video.");
    if ([...jobs.values()].some((j) => j.user === req.user.id && (j.status === "queued" || j.status === "working"))) return reject(429, "You already have a job running.");
    const id = crypto.randomUUID(), ext = video ? "mp4" : "png";
    const job = { id, user: req.user.id, tool: req.params.tool, input: req.file.path, output: path.join(jobsDir, id + "." + ext), ext, option: ["2x", "4x", "green", "black", "white", "normal", "inverted"].includes(req.body.option) ? req.body.option : "", status: "queued" };
    jobs.set(id, job); queue.push(job); pump();
    res.status(202).json({ id, ext });
  }));
  const own = (req, res) => { const j = jobs.get(req.params.id); if (!j || j.user !== req.user.id) { res.status(404).json({ error: "That job has expired." }); return null; } return j; };
  app.get("/v1/tools/jobs/:id", authenticate, (req, res) => { const j = own(req, res); if (j) res.json({ status: j.status, error: j.error }); });
  app.get("/v1/tools/jobs/:id/result", authenticate, (req, res) => { const j = own(req, res); if (j && j.status === "done") res.sendFile(j.output); else if (j) res.status(409).json({ error: "Not ready yet." }); });
};
