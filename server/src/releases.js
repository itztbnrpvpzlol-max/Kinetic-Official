const fs = require("fs");
const path = require("path");
const crypto = require("crypto");
const multer = require("multer");

module.exports = (app, pool, authenticate, requirePermission, audit, uploadRoot) => {
  const dir = path.join(uploadRoot, "releases");
  fs.mkdirSync(dir, { recursive: true });
  let ready = null;
  const table = () => ready || (ready = pool.query(`CREATE TABLE IF NOT EXISTS app_releases (
    version_code BIGINT PRIMARY KEY, version_name TEXT NOT NULL, notes TEXT NOT NULL, file TEXT NOT NULL,
    sha256 TEXT NOT NULL, size BIGINT NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT NOW())`)
    .catch(error => { ready = null; throw error; }));
  const columns = `version_code::text AS "versionCode", version_name AS "versionName", notes, file, sha256, size::text AS size`;
  const shape = row => ({ versionCode: Number(row.versionCode), versionName: row.versionName, notes: row.notes,
    url: "/uploads/releases/" + row.file, sha256: row.sha256, size: Number(row.size) });
  const safe = handler => async (req, res, next) => {
    try { await handler(req, res, next); } catch (error) { next(error); }
  };
  const owner = safe(async (req, res, next) => {
    if (await requirePermission(req, res, "roles.manage")) next();
  });
  const upload = multer({
    storage: multer.diskStorage({
      destination: (_req, _file, cb) => cb(null, dir),
      filename: (_req, _file, cb) => cb(null, "kinetic-" + crypto.randomUUID() + ".apk")
    }),
    limits: { fileSize: 400 * 1024 * 1024, files: 1 }
  });
  const hash = file => new Promise((resolve, reject) => {
    const sum = crypto.createHash("sha256");
    fs.createReadStream(file).on("data", d => sum.update(d)).on("error", reject).on("end", () => resolve(sum.digest("hex")));
  });

  app.get("/v1/app/update", safe(async (_req, res) => {
    await table();
    const result = await pool.query(`SELECT ${columns} FROM app_releases ORDER BY version_code DESC LIMIT 1`);
    res.json({ release: result.rows.length ? shape(result.rows[0]) : null });
  }));

  app.get("/v1/admin/releases", authenticate, owner, safe(async (_req, res) => {
    await table();
    const result = await pool.query(`SELECT ${columns} FROM app_releases ORDER BY version_code DESC LIMIT 20`);
    res.json({ releases: result.rows.map(shape) });
  }));

  app.post("/v1/admin/releases", authenticate, owner, upload.single("apk"), safe(async (req, res) => {
    const file = req.file;
    let kept = false;
    try {
      const code = Number(req.body?.versionCode);
      const name = String(req.body?.versionName || "").trim().slice(0, 40);
      const notes = String(req.body?.notes || "").trim().slice(0, 4000);
      if (!file || !Number.isSafeInteger(code) || code < 1 || !name || !notes) {
        return res.status(400).json({ error: "An APK, its version and what's new are required." });
      }
      await table();
      const result = await pool.query(`INSERT INTO app_releases(version_code,version_name,notes,file,sha256,size)
        VALUES($1,$2,$3,$4,$5,$6) ON CONFLICT (version_code) DO NOTHING`,
        [code, name, notes, file.filename, await hash(file.path), file.size]);
      if (!result.rowCount) return res.status(409).json({ error: "That version is already published." });
      kept = true;
      await audit(req, null, "release.publish", { versionCode: code, versionName: name });
      res.status(201).json({ published: true });
    } finally {
      if (file && !kept) fs.unlink(file.path, () => {});
    }
  }));

  app.delete("/v1/admin/releases/:code", authenticate, owner, safe(async (req, res) => {
    const code = Number(req.params.code);
    if (!Number.isSafeInteger(code)) return res.status(400).json({ error: "Invalid version." });
    await table();
    const result = await pool.query("DELETE FROM app_releases WHERE version_code=$1 RETURNING file", [code]);
    if (result.rows.length) fs.unlink(path.join(dir, path.basename(result.rows[0].file)), () => {});
    await audit(req, null, "release.withdraw", { versionCode: code });
    res.json({ removed: true });
  }));
};
