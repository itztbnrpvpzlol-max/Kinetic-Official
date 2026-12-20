require("dotenv").config();

const crypto = require("node:crypto");
const express = require("express");
const helmet = require("helmet");
const rateLimit = require("express-rate-limit");
const bcrypt = require("bcryptjs");
const { Pool } = require("pg");
const multer = require("multer");
const fs = require("node:fs");
const path = require("node:path");

const app = express();
const port = Number(process.env.PORT || 8080);
const pepper = process.env.SESSION_PEPPER;
const pool = new Pool({
  connectionString: process.env.DATABASE_URL,
  ssl: process.env.DATABASE_SSL === "true" ? { rejectUnauthorized: true } : undefined,
  max: 15,
  idleTimeoutMillis: 30000,
  connectionTimeoutMillis: 5000
});

if (!pepper || pepper.length < 32) {
  throw new Error("SESSION_PEPPER must be configured with at least 32 characters.");
}

app.disable("x-powered-by");
// Trust only the local reverse proxy (Caddy), not arbitrary forwarded headers.
app.set("trust proxy", "loopback");
app.use(helmet());
app.use(express.json({ limit: "16kb" }));
const uploadRoot = process.env.UPLOAD_DIR || "/opt/kinetic/uploads";
fs.mkdirSync(uploadRoot, { recursive: true });
app.use("/uploads", express.static(uploadRoot, { maxAge: "30d", immutable: true }));
const imageUpload = multer({ storage: multer.diskStorage({ destination: (_req, _file, cb) => cb(null, uploadRoot), filename: (req, file, cb) => cb(null, req.user.id + "-" + req.uploadKind + "-" + crypto.randomUUID() + path.extname(file.originalname).toLowerCase()) }), limits: { fileSize: 8 * 1024 * 1024, files: 1 }, fileFilter: (_req, file, cb) => { const ok = ["image/jpeg", "image/png", "image/webp"].includes(file.mimetype); cb(ok ? null : new Error("Only JPG, PNG and WebP images are supported."), ok); } });

const authLimiter = rateLimit({
  windowMs: 15 * 60 * 1000,
  limit: 12,
  standardHeaders: "draft-7",
  legacyHeaders: false,
  message: { error: "Too many account attempts. Please wait and try again." }
});

function cleanText(value) {
  return typeof value === "string" ? value.trim() : "";
}
function hashToken(token) {
  return crypto.createHmac("sha256", pepper).update(token).digest("hex");
}
function createSessionToken() {
  return crypto.randomBytes(32).toString("base64url");
}
function publicUser(row) {
  return { id: row.id, email: row.email, username: row.username,
    displayName: row.display_name || "", statusMessage: row.status_message || "",
    aboutMe: row.about_me || "", avatarUrl: row.avatar_url || null, bannerUrl: row.banner_url || null };
}

async function issueSession(user, res) {
  const accessToken = createSessionToken();
  const expiresAt = new Date(Date.now() + 30 * 24 * 60 * 60 * 1000);
  await pool.query(
    "INSERT INTO user_sessions (user_id, token_hash, expires_at) VALUES ($1, $2, $3)",
    [user.id, hashToken(accessToken), expiresAt]
  );
  res.json({ accessToken, expiresAt: expiresAt.toISOString(), user: publicUser(user) });
}

async function authenticate(req, res, next) {
  try {
    const header = req.get("authorization") || "";
    const match = header.match(/^Bearer ([A-Za-z0-9_-]{30,})$/);
    if (!match) return res.status(401).json({ error: "Please sign in to continue." });
    const result = await pool.query(
      "SELECT u.id, u.email, u.username FROM user_sessions s JOIN users u ON u.id = s.user_id WHERE s.token_hash = $1 AND s.revoked_at IS NULL AND s.expires_at > NOW() LIMIT 1",
      [hashToken(match[1])]
    );
    if (result.rowCount !== 1) return res.status(401).json({ error: "Your session has expired. Please sign in again." });
    req.user = result.rows[0];
    req.sessionTokenHash = hashToken(match[1]);
    next();
  } catch (error) {
    next(error);
  }
}

app.get("/health", async (_req, res) => {
  try {
    await pool.query("SELECT 1");
    res.json({ status: "ok", service: "kinetic-api" });
  } catch {
    res.status(503).json({ status: "unavailable" });
  }
});

app.post("/v1/auth/register", authLimiter, async (req, res, next) => {
  const email = cleanText(req.body?.email).toLowerCase();
  const username = cleanText(req.body?.username);
  const password = typeof req.body?.password === "string" ? req.body.password : "";
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 254) {
    return res.status(400).json({ error: "Enter a valid email address." });
  }
  if (!/^[A-Za-z0-9_]{3,24}$/.test(username)) {
    return res.status(400).json({ error: "Username must be 3–24 characters using letters, numbers or underscores." });
  }
  if (password.length < 10 || password.length > 72) {
    return res.status(400).json({ error: "Password must be between 10 and 72 characters." });
  }
  try {
    const passwordHash = await bcrypt.hash(password, 12);
    const result = await pool.query(
      "INSERT INTO users (email, username, password_hash) VALUES ($1, $2, $3) RETURNING id, email, username",
      [email, username, passwordHash]
    );
    await issueSession(result.rows[0], res);
  } catch (error) {
    if (error.code === "23505") return res.status(409).json({ error: "That email address or username is already registered." });
    next(error);
  }
});

app.post("/v1/auth/login", authLimiter, async (req, res, next) => {
  const email = cleanText(req.body?.email).toLowerCase();
  const password = typeof req.body?.password === "string" ? req.body.password : "";
  if (!email || !password) return res.status(400).json({ error: "Enter your email and password." });
  try {
    const result = await pool.query(
      "SELECT id, email, username, password_hash FROM users WHERE LOWER(email) = $1 LIMIT 1",
      [email]
    );
    const user = result.rows[0];
    const valid = user ? await bcrypt.compare(password, user.password_hash) : false;
    if (!valid) return res.status(401).json({ error: "Incorrect email or password." });
    await issueSession(user, res);
  } catch (error) {
    next(error);
  }
});

app.get("/v1/auth/me", authenticate, async (req, res, next) => {
  try {
    const result = await pool.query("SELECT id, email, username, display_name, status_message, about_me, avatar_url, banner_url FROM users WHERE id = $1", [req.user.id]);
    res.json({ user: publicUser(result.rows[0]) });
  } catch (error) { next(error); }
});

app.get("/v1/users/:username", async (req, res, next) => {
  try {
    const result = await pool.query("SELECT id, username, display_name, status_message, about_me, avatar_url, banner_url, created_at FROM users WHERE LOWER(username) = LOWER($1) LIMIT 1", [cleanText(req.params.username)]);
    if (!result.rowCount) return res.status(404).json({ error: "User not found." });
    const u = result.rows[0];
    res.json({ user: { id:u.id, username:u.username, displayName:u.display_name || "", statusMessage:u.status_message || "", aboutMe:u.about_me || "", avatarUrl:u.avatar_url || null, bannerUrl:u.banner_url || null, createdAt:u.created_at } });
  } catch (error) { next(error); }
});

app.patch("/v1/users/me", authenticate, async (req, res, next) => {
  const displayName = cleanText(req.body?.displayName);
  const statusMessage = cleanText(req.body?.statusMessage);
  const aboutMe = cleanText(req.body?.aboutMe);
  if (displayName.length > 40) return res.status(400).json({ error: "Display name must be 40 characters or fewer." });
  if (statusMessage.length > 100) return res.status(400).json({ error: "Status message must be 100 characters or fewer." });
  if (aboutMe.length > 500) return res.status(400).json({ error: "About Me must be 500 characters or fewer." });
  try {
    const result = await pool.query("UPDATE users SET display_name=$1, status_message=$2, about_me=$3, updated_at=NOW() WHERE id=$4 RETURNING id,email,username,display_name,status_message,about_me,avatar_url,banner_url", [displayName,statusMessage,aboutMe,req.user.id]);
    res.json({ user: publicUser(result.rows[0]) });
  } catch (error) { next(error); }
});

app.post("/v1/users/me/:kind", authenticate, (req, res, next) => {
 if (!["avatar", "banner"].includes(req.params.kind)) return res.status(404).json({ error: "Unknown image type." });
 req.uploadKind = req.params.kind;
 imageUpload.single("image")(req, res, async error => {
  if (error) return res.status(400).json({ error: error.message || "Image upload failed." });
  if (!req.file) return res.status(400).json({ error: "Choose an image to upload." });
  try {
   const imageUrl = "https://api.onixnodes.com/uploads/" + req.file.filename;
   const column = req.uploadKind === "avatar" ? "avatar_url" : "banner_url";
   await pool.query("UPDATE users SET " + column + "=$1, updated_at=NOW() WHERE id=$2", [imageUrl, req.user.id]);
   res.json({ imageUrl });
  } catch (e) { fs.unlink(req.file.path, () => {}); next(e); }
 });
});
app.post("/v1/auth/logout", authenticate, async (req, res, next) => {
  try {
    await pool.query(
      "UPDATE user_sessions SET revoked_at = NOW() WHERE token_hash = $1 AND revoked_at IS NULL",
      [req.sessionTokenHash]
    );
    res.json({ success: true });
  } catch (error) {
    next(error);
  }
});

app.use((error, _req, res, _next) => {
  console.error("Kinetic API error:", error);
  res.status(500).json({ error: "Something went wrong on the server. Please try again." });
});

const server = app.listen(port, "127.0.0.1", () => {
  console.log("Kinetic API listening on 127.0.0.1:" + port);
});

async function shutdown() {
  server.close(async () => {
    await pool.end();
    process.exit(0);
  });
}
process.on("SIGTERM", shutdown);
process.on("SIGINT", shutdown);