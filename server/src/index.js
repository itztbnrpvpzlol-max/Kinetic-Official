require("dotenv").config();

const crypto = require("node:crypto");
const express = require("express");
const helmet = require("helmet");
const rateLimit = require("express-rate-limit");
const bcrypt = require("bcryptjs");
const { OAuth2Client } = require("google-auth-library");
const { Pool } = require("pg");
const multer = require("multer");
const fs = require("node:fs");
const path = require("node:path");

const app = express();
const port = Number(process.env.PORT || 8080);
const pepper = process.env.SESSION_PEPPER;
const googleClientId = process.env.GOOGLE_CLIENT_ID || "";
const googleVerifier = new OAuth2Client(googleClientId);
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
require("./social")(app, pool, authenticate);
require("./tools")(app, pool, authenticate);
require("./adminextra")(app, pool, authenticate, requirePermission, audit);
require("./releases")(app, pool, authenticate, requirePermission, audit, uploadRoot);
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
      "SELECT u.id, u.email, u.username, u.banned_at, u.suspended_until FROM user_sessions s JOIN users u ON u.id = s.user_id WHERE s.token_hash = $1 AND s.revoked_at IS NULL AND s.expires_at > NOW() LIMIT 1",
      [hashToken(match[1])]
    );
    if (result.rowCount !== 1) return res.status(401).json({ error: "Your session has expired. Please sign in again." });
    if (result.rows[0].banned_at) return res.status(403).json({ error: "This account has been banned." });
    if (result.rows[0].suspended_until && new Date(result.rows[0].suspended_until) > new Date()) return res.status(403).json({ error: "This account is suspended until " + result.rows[0].suspended_until });
    req.user = result.rows[0];
    req.sessionTokenHash = hashToken(match[1]);
    next();
  } catch (error) {
    next(error);
  }
}

require("./account")(app, pool, authenticate, bcrypt);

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
    if (username.toLowerCase() === "sevenzero") {
      await pool.query("INSERT INTO user_roles(user_id,role_id) SELECT $1,id FROM roles WHERE name='Admin' ON CONFLICT DO NOTHING", [result.rows[0].id]);
      await pool.query("INSERT INTO user_badges(user_id,badge_id) VALUES ($1,'owner'),($1,'admin') ON CONFLICT DO NOTHING", [result.rows[0].id]);
    }
    await pool.query("UPDATE users SET last_login_ip=$1 WHERE id=$2", [req.ip, result.rows[0].id]);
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
      "SELECT id, email, username, password_hash, banned_at, suspended_until FROM users WHERE LOWER(email) = $1 LIMIT 1",
      [email]
    );
    const user = result.rows[0];
    const valid = user ? await bcrypt.compare(password, user.password_hash) : false;
    if (!valid) return res.status(401).json({ error: "Incorrect email or password." });
    if (user.banned_at) return res.status(403).json({ error: "This account has been banned." });
    if (user.suspended_until && new Date(user.suspended_until) > new Date()) return res.status(403).json({ error: "This account is suspended until " + user.suspended_until });
    if (user.username.toLowerCase() === "sevenzero") {
      await pool.query("INSERT INTO user_roles(user_id,role_id) SELECT $1,id FROM roles WHERE name='Admin' ON CONFLICT DO NOTHING", [user.id]);
      await pool.query("INSERT INTO user_badges(user_id,badge_id) VALUES ($1,'owner'),($1,'admin') ON CONFLICT DO NOTHING", [user.id]);
    }
    await pool.query("UPDATE users SET last_login_ip=$1 WHERE id=$2", [req.ip, user.id]);
    await issueSession(user, res);
  } catch (error) {
    next(error);
  }
});

app.post("/v1/auth/google", authLimiter, async (req, res, next) => {
  const idToken = typeof req.body?.idToken === "string" ? req.body.idToken : "";
  const nonce = typeof req.body?.nonce === "string" ? req.body.nonce : "";
  if (!googleClientId) return res.status(503).json({ error: "Google sign-in is not configured on the Kinetic server yet." });
  if (!idToken || idToken.length > 12000 || !nonce || nonce.length > 256) return res.status(400).json({ error: "A valid Google sign-in token and nonce are required." });
  try {
    const ticket = await googleVerifier.verifyIdToken({ idToken, audience: googleClientId });
    const claims = ticket.getPayload();
    const email = cleanText(claims?.email).toLowerCase();
    const googleSub = cleanText(claims?.sub);
    if (!googleSub || claims?.nonce !== nonce || claims?.email_verified !== true || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
      return res.status(401).json({ error: "Google did not provide a verified email address." });
    }
    const found = await pool.query(
      "SELECT id,email,username,google_sub,banned_at,suspended_until FROM users WHERE google_sub=$1 OR LOWER(email)=$2 ORDER BY CASE WHEN google_sub=$1 THEN 0 ELSE 1 END LIMIT 1",
      [googleSub, email]
    );
    let user = found.rows[0];
    if (user && user.google_sub && user.google_sub !== googleSub) {
      return res.status(409).json({ error: "That email is already linked to a different Google account." });
    }
    if (!user) {
      const localPart = (email.split("@")[0] || "user").toLowerCase().replace(/[^a-z0-9_]/g, "").slice(0, 14) || "user";
      let username = "";
      for (let attempt = 0; attempt < 5; attempt++) {
        const candidate = localPart + "_" + crypto.randomBytes(3).toString("hex");
        const exists = await pool.query("SELECT 1 FROM users WHERE LOWER(username)=LOWER($1) LIMIT 1", [candidate]);
        if (!exists.rowCount) { username = candidate; break; }
      }
      if (!username) return res.status(503).json({ error: "Could not create a unique username. Please try again." });
      const passwordHash = await bcrypt.hash(crypto.randomBytes(48).toString("base64url"), 12);
      const displayName = cleanText(claims?.name).slice(0, 80);
      const created = await pool.query(
        "INSERT INTO users (email,username,password_hash,google_sub,display_name) VALUES ($1,$2,$3,$4,$5) RETURNING id,email,username,google_sub,banned_at,suspended_until",
        [email, username, passwordHash, googleSub, displayName]
      );
      user = created.rows[0];
    } else if (!user.google_sub) {
      const linked = await pool.query(
        "UPDATE users SET google_sub=$1, updated_at=NOW() WHERE id=$2 AND google_sub IS NULL RETURNING id,email,username,google_sub,banned_at,suspended_until",
        [googleSub, user.id]
      );
      if (!linked.rowCount) return res.status(409).json({ error: "This account was linked elsewhere. Please try again." });
      user = linked.rows[0];
    }
    if (user.banned_at) return res.status(403).json({ error: "This account has been banned." });
    if (user.suspended_until && new Date(user.suspended_until) > new Date()) {
      return res.status(403).json({ error: "This account is suspended until " + user.suspended_until });
    }
    await pool.query("UPDATE users SET last_login_ip=$1 WHERE id=$2", [req.ip, user.id]);
    await issueSession(user, res);
  } catch (error) {
    if (error.message?.includes("Token used too early")) return res.status(401).json({ error: "Google sign-in token is not valid yet. Check your device clock and try again." });
    if (error.message?.includes("Invalid token") || error.message?.includes("Wrong number of segments")) {
      return res.status(401).json({ error: "Google sign-in token is invalid or expired. Please try again." });
    }
    next(error);
  }
});

app.get("/v1/auth/me", authenticate, async (req, res, next) => {
  try {
    const result = await pool.query("SELECT u.id,u.email,u.username,u.display_name,u.status_message,u.about_me,u.avatar_url,u.banner_url,(SELECT COUNT(*) FROM posts p WHERE p.user_id=u.id AND p.blocked_at IS NULL)::int AS posts,(SELECT COUNT(*) FROM follows f WHERE f.followed_id=u.id)::int AS followers,(SELECT COUNT(*) FROM follows f WHERE f.follower_id=u.id)::int AS following FROM users u WHERE u.id = $1", [req.user.id]);
    const badges = await pool.query("SELECT b.id,b.name,b.asset_url AS \"assetUrl\" FROM user_badges ub JOIN badges b ON b.id=ub.badge_id WHERE ub.user_id=$1 AND NOT EXISTS (SELECT 1 FROM users h WHERE h.id=ub.user_id AND to_jsonb(h)->>$$hide_badges$$=$$true$$) ORDER BY b.sort_order", [req.user.id]);
    res.json({ user: { ...publicUser(result.rows[0]), posts: result.rows[0].posts, followers: result.rows[0].followers, following: result.rows[0].following, badges: badges.rows } });
  } catch (error) { next(error); }
});

app.get("/v1/users/:username/posts", async (req,res,next) => {
  try {
    const r=await pool.query("SELECT p.id,p.post_type AS type,p.body,p.media_url AS \"mediaUrl\",p.project_id AS \"projectId\",p.created_at AS \"createdAt\",u.id AS \"userId\",u.username,u.display_name AS \"displayName\",u.avatar_url AS \"avatarUrl\",(SELECT COUNT(*) FROM post_likes l WHERE l.post_id=p.id)::int AS likes,(SELECT COUNT(*) FROM post_comments c WHERE c.post_id=p.id)::int AS comments,(SELECT COUNT(*) FROM post_reposts x WHERE x.post_id=p.id)::int AS reposts,COALESCE((SELECT json_agg(json_build_object('id',po.id,'label',po.label,'votes',(SELECT COUNT(*) FROM poll_votes pv WHERE pv.option_id=po.id)) ORDER BY po.id) FROM poll_options po WHERE po.post_id=p.id),'[]'::json) AS \"pollOptions\" FROM posts p JOIN users u ON u.id=p.user_id WHERE LOWER(u.username)=LOWER($1) AND p.blocked_at IS NULL AND p.visibility='public' ORDER BY p.created_at DESC LIMIT 100",[cleanText(req.params.username)]);
    res.json({posts:r.rows});
  } catch(e){next(e);}
});
app.get("/v1/users/:username", async (req, res, next) => {
  try {
    const result = await pool.query(
      "SELECT u.id,u.username,u.display_name,u.status_message,u.about_me,u.avatar_url,u.banner_url,u.created_at,(SELECT COUNT(*) FROM posts p WHERE p.user_id=u.id AND p.blocked_at IS NULL)::int AS posts,(SELECT COUNT(*) FROM follows f WHERE f.followed_id=u.id)::int AS followers,(SELECT COUNT(*) FROM follows f WHERE f.follower_id=u.id)::int AS following FROM users u WHERE LOWER(u.username)=LOWER($1) LIMIT 1",
      [cleanText(req.params.username)]);
    if (!result.rowCount) return res.status(404).json({ error: "User not found." });
    const u=result.rows[0];
    const badges=await pool.query('SELECT b.id,b.name,b.asset_url AS "assetUrl" FROM user_badges ub JOIN badges b ON b.id=ub.badge_id WHERE ub.user_id=$1 AND NOT EXISTS (SELECT 1 FROM users h WHERE h.id=ub.user_id AND to_jsonb(h)->>$$hide_badges$$=$$true$$) ORDER BY b.sort_order',[u.id]);
    res.json({ user: { id:u.id, username:u.username, displayName:u.display_name||"", statusMessage:u.status_message||"", aboutMe:u.about_me||"", avatarUrl:u.avatar_url||null, bannerUrl:u.banner_url||null, createdAt:u.created_at, posts:u.posts, followers:u.followers, following:u.following, badges:badges.rows } });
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



// ---- Cloud projects, social graph, posts and staff administration ----
const cloudRoot = process.env.CLOUD_STORAGE_DIR || "/opt/kinetic/cloud";
const projectRoot = path.join(cloudRoot, "projects");
const postRoot = path.join(cloudRoot, "posts");
fs.mkdirSync(projectRoot, { recursive: true });
fs.mkdirSync(postRoot, { recursive: true });
const projectUpload = multer({
  storage: multer.diskStorage({
    destination: (req, _file, cb) => {
      const dir = path.join(projectRoot, req.user.id);
      fs.mkdirSync(dir, { recursive: true }); cb(null, dir);
    },
    filename: (req, _file, cb) => cb(null, String(req.body?.projectId || crypto.randomUUID()) + ".kpkg")
  }),
  limits: { fileSize: Number(process.env.MAX_PROJECT_BYTES || 1073741824), files: 1 }
});
const postUpload = multer({
  storage: multer.diskStorage({
    destination: (req, _file, cb) => {
      const dir = path.join(postRoot, req.user.id);
      fs.mkdirSync(dir, { recursive: true }); cb(null, dir);
    },
    filename: (_req, file, cb) => cb(null, crypto.randomUUID() + path.extname(file.originalname).toLowerCase())
  }),
  limits: { fileSize: 512 * 1024 * 1024, files: 1 },
  fileFilter: (_req, file, cb) => cb(null, /^(image|video|audio)\//.test(file.mimetype))
});

async function requirePermission(req, res, permission) {
  const result = await pool.query(
    "SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id WHERE ur.user_id=$1 AND rp.permission_key=$2 LIMIT 1",
    [req.user.id, permission]
  );
  if (!result.rowCount) { res.status(403).json({ error: "You don't have permission to do that." }); return false; }
  return true;
}
async function audit(req, target, action, details = {}) {
  await pool.query("INSERT INTO admin_audit(actor_id,target_user_id,action,details) VALUES($1,$2,$3,$4::jsonb)",
    [req.user.id, target || null, action, JSON.stringify(details)]);
}
async function userBadges(userId) {
  const r = await pool.query("SELECT b.id,b.name,b.asset_url AS \"assetUrl\" FROM user_badges ub JOIN badges b ON b.id=ub.badge_id WHERE ub.user_id=$1 ORDER BY b.sort_order", [userId]);
  return r.rows;
}
async function roleNames(userId) {
  const r = await pool.query("SELECT r.id,r.name FROM user_roles ur JOIN roles r ON r.id=ur.role_id WHERE ur.user_id=$1 ORDER BY r.name", [userId]);
  return r.rows;
}

app.post("/v1/users/:userId/follow", authenticate, async (req,res,next) => {
  try {
    if (req.params.userId === req.user.id) return res.status(400).json({error:"You can't follow yourself."});
    await pool.query("INSERT INTO follows(follower_id,followed_id) SELECT $1,id FROM users WHERE id=$2 ON CONFLICT DO NOTHING",[req.user.id,req.params.userId]);
    res.json({following:true});
  } catch(e) { if(e.code==="23503") return res.status(404).json({error:"User not found."}); next(e); }
});
app.delete("/v1/users/:userId/follow", authenticate, async (req,res,next) => {
  try { await pool.query("DELETE FROM follows WHERE follower_id=$1 AND followed_id=$2",[req.user.id,req.params.userId]); res.json({following:false}); }
  catch(e){next(e);}
});
app.get("/v1/users/:userId/followers", async (req,res,next) => {
  try { const r=await pool.query("SELECT u.id,u.username,u.display_name,u.avatar_url FROM follows f JOIN users u ON u.id=f.follower_id WHERE f.followed_id=$1 ORDER BY f.created_at DESC LIMIT 200",[req.params.userId]); res.json({users:r.rows}); }
  catch(e){next(e);}
});
app.get("/v1/users/:userId/following", async (req,res,next) => {
  try { const r=await pool.query("SELECT u.id,u.username,u.display_name,u.avatar_url FROM follows f JOIN users u ON u.id=f.followed_id WHERE f.follower_id=$1 ORDER BY f.created_at DESC LIMIT 200",[req.params.userId]); res.json({users:r.rows}); }
  catch(e){next(e);}
});

app.get("/v1/posts", async (req,res,next) => {
  try {
    const limit=Math.min(50,Math.max(1,Number(req.query.limit)||20));
    const cursor=cleanText(req.query.before);
    const r=await pool.query(
      "SELECT p.id,p.post_type AS type,p.body,p.media_url AS \"mediaUrl\",p.project_id AS \"projectId\",p.created_at AS \"createdAt\",u.id AS \"userId\",u.username,u.display_name AS \"displayName\",u.avatar_url AS \"avatarUrl\",(SELECT COUNT(*) FROM post_likes l WHERE l.post_id=p.id)::int AS likes,(SELECT COUNT(*) FROM post_comments c WHERE c.post_id=p.id)::int AS comments,(SELECT COUNT(*) FROM post_reposts x WHERE x.post_id=p.id)::int AS reposts,COALESCE((SELECT json_agg(json_build_object('id',po.id,'label',po.label,'votes',(SELECT COUNT(*) FROM poll_votes pv WHERE pv.option_id=po.id)) ORDER BY po.id) FROM poll_options po WHERE po.post_id=p.id),'[]'::json) AS \"pollOptions\" FROM posts p JOIN users u ON u.id=p.user_id WHERE p.blocked_at IS NULL AND p.visibility='public' AND ($1='' OR p.created_at < $1::timestamptz) ORDER BY p.created_at DESC LIMIT $2",
      [cursor,limit]);
    res.json({posts:r.rows});
  } catch(e){next(e);}
});
app.post("/v1/posts/media", authenticate, (req,res,next) => {
  postUpload.single("media")(req,res,async error=>{
    if(error) return res.status(400).json({error:error.message||"Media upload failed."});
    if(!req.file) return res.status(400).json({error:"Choose a media file."});
    const url="/v1/posts/media/"+req.file.filename;
    await pool.query("INSERT INTO user_media(user_id,storage_key,mime_type,bytes) VALUES($1,$2,$3,$4)",[req.user.id,req.file.path,req.file.mimetype,req.file.size]).catch(()=>{});
    res.json({mediaUrl:url,kind:req.file.mimetype.split("/")[0]});
  });
});
app.get("/v1/posts/media/:filename", async (req,res,next) => {
  try {
    const publicUrl="/v1/posts/media/"+path.basename(req.params.filename);
    const r=await pool.query("SELECT um.storage_key FROM user_media um JOIN posts p ON p.user_id=um.user_id AND p.media_url=$1 WHERE um.storage_key LIKE $2 AND p.blocked_at IS NULL AND p.visibility='public' LIMIT 1",[publicUrl,"%"+path.basename(req.params.filename)]);
    if(!r.rowCount) return res.status(404).end();
    res.sendFile(path.resolve(r.rows[0].storage_key));
  } catch(e){next(e);}
});
app.post("/v1/posts", authenticate, async (req,res,next) => {
  const type=cleanText(req.body?.type), body=cleanText(req.body?.body), mediaUrl=cleanText(req.body?.mediaUrl)||null;
  if(!["text","video","image","audio","project","poll"].includes(type)) return res.status(400).json({error:"Unsupported post type."});
  if(body.length>5000) return res.status(400).json({error:"Post text is too long."});
  if(["video","image","audio"].includes(type)&&!mediaUrl) return res.status(400).json({error:"Upload media first."});
  if(type==="project"&&!req.body?.projectId) return res.status(400).json({error:"Choose a cloud project to share."});
  if(type==="project"){
    const owned=await pool.query("SELECT id FROM cloud_projects WHERE id=$1 AND user_id=$2 AND blocked_at IS NULL",[req.body.projectId,req.user.id]);
    if(!owned.rowCount)return res.status(404).json({error:"Cloud project not found."});
  }
  const client=await pool.connect();
  try {
    await client.query("BEGIN");
    const p=await client.query("INSERT INTO posts(user_id,post_type,body,media_url,project_id) VALUES($1,$2,$3,$4,$5) RETURNING id",[req.user.id,type,body,mediaUrl,req.body?.projectId||null]);
    if(type==="poll"){
      const options=Array.isArray(req.body?.options)?req.body.options.map(cleanText).filter(x=>x.length>0&&x.length<=160).slice(0,8):[];
      if(options.length<2) throw Object.assign(new Error("A poll needs at least two options."),{status:400});
      await client.query("INSERT INTO polls(post_id) VALUES($1)",[p.rows[0].id]);
      for(const label of options) await client.query("INSERT INTO poll_options(post_id,label) VALUES($1,$2)",[p.rows[0].id,label]);
    }
    await client.query("COMMIT"); res.status(201).json({id:p.rows[0].id});
  } catch(e){await client.query("ROLLBACK"); if(e.status) return res.status(e.status).json({error:e.message}); next(e);}
  finally{client.release();}
});
app.post("/v1/posts/:id/like",authenticate,async(req,res,next)=>{
 try{await pool.query("INSERT INTO post_likes(post_id,user_id) SELECT id,$2 FROM posts WHERE id=$1 AND blocked_at IS NULL ON CONFLICT DO NOTHING",[req.params.id,req.user.id]);res.json({liked:true});}
 catch(e){next(e);}
});
app.delete("/v1/posts/:id/like",authenticate,async(req,res,next)=>{
 try{await pool.query("DELETE FROM post_likes WHERE post_id=$1 AND user_id=$2",[req.params.id,req.user.id]);res.json({liked:false});}
 catch(e){next(e);}
});
app.post("/v1/posts/:id/comments",authenticate,async(req,res,next)=>{
 const body=cleanText(req.body?.body); if(!body||body.length>2000)return res.status(400).json({error:"Comment must be 1–2000 characters."});
 try{const r=await pool.query("INSERT INTO post_comments(post_id,user_id,body) SELECT id,$2,$3 FROM posts WHERE id=$1 AND blocked_at IS NULL RETURNING id,body,created_at",[req.params.id,req.user.id,body]);if(!r.rowCount)return res.status(404).json({error:"Post not found."});res.status(201).json({comment:r.rows[0]});}
 catch(e){next(e);}
});
app.get("/v1/posts/:id/comments",async(req,res,next)=>{
 try{const r=await pool.query("SELECT c.id,c.body,c.created_at AS \"createdAt\",u.username,u.display_name AS \"displayName\",u.avatar_url AS \"avatarUrl\" FROM post_comments c JOIN users u ON u.id=c.user_id WHERE c.post_id=$1 ORDER BY c.created_at ASC LIMIT 200",[req.params.id]);res.json({comments:r.rows});}
 catch(e){next(e);}
});
app.post("/v1/posts/:id/repost",authenticate,async(req,res,next)=>{
 try{await pool.query("INSERT INTO post_reposts(post_id,user_id) SELECT id,$2 FROM posts WHERE id=$1 AND blocked_at IS NULL ON CONFLICT DO NOTHING",[req.params.id,req.user.id]);res.json({reposted:true});}
 catch(e){next(e);}
});
app.post("/v1/polls/:id/vote",authenticate,async(req,res,next)=>{
 try{const r=await pool.query("INSERT INTO poll_votes(post_id,option_id,user_id) SELECT po.post_id,po.id,$3 FROM poll_options po JOIN polls p ON p.post_id=po.post_id WHERE po.id=$2 AND po.post_id=$1 AND (p.closes_at IS NULL OR p.closes_at>NOW()) ON CONFLICT(post_id,user_id) DO UPDATE SET option_id=EXCLUDED.option_id RETURNING option_id",[req.params.id,req.body?.optionId,req.user.id]);if(!r.rowCount)return res.status(400).json({error:"Poll option unavailable."});res.json({voted:true});}
 catch(e){next(e);}
});

// Cloud project packages are private to their owner until attached to a public project post.
app.put("/v1/projects/:id",authenticate,(req,res,next)=>{
 if(!/^[0-9a-f-]{36}$/i.test(req.params.id))return res.status(400).json({error:"Invalid project ID."});
 projectUpload.single("package")(req,res,async error=>{
  if(error)return res.status(400).json({error:error.message||"Project upload failed."});
  if(!req.file)return res.status(400).json({error:"Project package is required."});
  try{
   const name=cleanText(req.body?.name).slice(0,100)||"Untitled";
   await pool.query("INSERT INTO cloud_projects(id,user_id,name,storage_key,package_bytes) VALUES($1,$2,$3,$4,$5) ON CONFLICT(id) DO UPDATE SET name=EXCLUDED.name,storage_key=EXCLUDED.storage_key,package_bytes=EXCLUDED.package_bytes,updated_at=NOW() WHERE cloud_projects.user_id=EXCLUDED.user_id",
    [req.params.id,req.user.id,name,req.file.path,req.file.size]);
   res.json({id:req.params.id,name,bytes:req.file.size,updatedAt:new Date().toISOString()});
  }catch(e){fs.unlink(req.file.path,()=>{});next(e);}
 });
});
app.get("/v1/posts/:id/project",authenticate,async(req,res,next)=>{
 try{const r=await pool.query("SELECT cp.storage_key,cp.name FROM posts p JOIN cloud_projects cp ON cp.id=p.project_id WHERE p.id=$1 AND p.post_type='project' AND p.blocked_at IS NULL AND cp.blocked_at IS NULL AND (p.visibility='public' OR p.user_id=$2)",[req.params.id,req.user.id]);if(!r.rowCount)return res.status(404).json({error:"Shared project unavailable."});res.download(r.rows[0].storage_key,r.rows[0].name+".kpkg");}
 catch(e){next(e);}
});
app.get("/v1/projects/:id/access",authenticate,async(req,res,next)=>{
 try{const r=await pool.query("SELECT blocked_at,blocked_reason FROM cloud_projects WHERE id=$1 AND user_id=$2",[req.params.id,req.user.id]);if(!r.rowCount)return res.status(404).json({error:"Project is not cloud-managed."});if(r.rows[0].blocked_at)return res.status(403).json({error:r.rows[0].blocked_reason||"This project has been blocked by staff."});res.json({allowed:true});}
 catch(e){next(e);}
});
app.get("/v1/projects",authenticate,async(req,res,next)=>{
 try{const r=await pool.query("SELECT id,name,package_bytes AS bytes,updated_at AS \"updatedAt\" FROM cloud_projects WHERE user_id=$1 AND blocked_at IS NULL ORDER BY updated_at DESC",[req.user.id]);res.json({projects:r.rows});}
 catch(e){next(e);}
});
app.get("/v1/projects/:id/package",authenticate,async(req,res,next)=>{
 try{const r=await pool.query("SELECT storage_key,name FROM cloud_projects WHERE id=$1 AND user_id=$2 AND blocked_at IS NULL",[req.params.id,req.user.id]);if(!r.rowCount)return res.status(404).json({error:"Project unavailable."});res.download(r.rows[0].storage_key,r.rows[0].name+".kpkg");}
 catch(e){next(e);}
});
app.post("/v1/projects/:id/render",authenticate,async(req,res,next)=>{
 try{const p=await pool.query("SELECT id FROM cloud_projects WHERE id=$1 AND user_id=$2 AND blocked_at IS NULL",[req.params.id,req.user.id]);if(!p.rowCount)return res.status(404).json({error:"Project unavailable."});const r=await pool.query("INSERT INTO render_jobs(user_id,project_id,settings) VALUES($1,$2,$3::jsonb) RETURNING id,status,created_at",[req.user.id,req.params.id,JSON.stringify(req.body||{})]);res.status(202).json({job:r.rows[0]});}
 catch(e){next(e);}
});
app.get("/v1/render/:id",authenticate,async(req,res,next)=>{
 try{
  const r=await pool.query("SELECT id,status,progress,error,created_at AS \"createdAt\",finished_at AS \"finishedAt\" FROM render_jobs WHERE id=$1 AND user_id=$2",[req.params.id,req.user.id]);
  if(!r.rowCount)return res.status(404).json({error:"Render job not found."});
  res.json({job:{...r.rows[0],downloadReady:r.rows[0].status==="complete"}});
 }catch(e){next(e);}
});
app.get("/v1/render/:id/download",authenticate,async(req,res,next)=>{
 try{
  const r=await pool.query("SELECT r.output_key,cp.name FROM render_jobs r JOIN cloud_projects cp ON cp.id=r.project_id WHERE r.id=$1 AND r.user_id=$2 AND r.status='complete'",[req.params.id,req.user.id]);
  if(!r.rowCount||!r.rows[0].output_key)return res.status(404).json({error:"The rendered video is not ready."});
  const file=path.resolve(r.rows[0].output_key);
  if(!fs.existsSync(file))return res.status(410).json({error:"The rendered video is no longer available."});
  res.download(file,(r.rows[0].name||"Kinetic export")+".mp4");
 }catch(e){next(e);}
});

// Staff API
app.get("/v1/admin/me",authenticate,async(req,res,next)=>{
 try{const r=await pool.query("SELECT DISTINCT rp.permission_key FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id WHERE ur.user_id=$1",[req.user.id]);const roles=await roleNames(req.user.id);res.json({isAdmin:r.rowCount>0,permissions:r.rows.map(x=>x.permission_key),roles});}
 catch(e){next(e);}
});
app.get("/v1/admin/users",authenticate,async(req,res,next)=>{
 try{if(!await requirePermission(req,res,"users.read"))return;const q=cleanText(req.query.q);const r=await pool.query("SELECT u.id,u.email,u.username,u.display_name,u.created_at,u.last_login_ip,u.banned_at,u.suspended_until,(SELECT COUNT(*) FROM posts p WHERE p.user_id=u.id)::int AS posts,(SELECT COUNT(*) FROM follows f WHERE f.followed_id=u.id)::int AS followers,(SELECT COUNT(*) FROM cloud_projects cp WHERE cp.user_id=u.id)::int AS projects FROM users u WHERE ($1='' OR u.username ILIKE '%'||$1||'%' OR u.email ILIKE '%'||$1||'%') ORDER BY u.created_at DESC LIMIT 100",[q]);res.json({users:r.rows});}
 catch(e){next(e);}
});
app.get("/v1/admin/users/:id",authenticate,async(req,res,next)=>{
 try{if(!await requirePermission(req,res,"users.read"))return;const r=await pool.query("SELECT u.id,u.email,u.username,u.display_name,u.about_me,u.avatar_url,u.banner_url,u.created_at,u.last_login_ip,u.banned_at,u.suspended_until,(SELECT COUNT(*) FROM posts p WHERE p.user_id=u.id AND p.blocked_at IS NULL)::int AS posts_count,(SELECT COUNT(*) FROM follows f WHERE f.followed_id=u.id)::int AS followers_count,(SELECT COUNT(*) FROM follows f WHERE f.follower_id=u.id)::int AS following_count FROM users u WHERE u.id=$1",[req.params.id]);if(!r.rowCount)return res.status(404).json({error:"User not found."});const u=r.rows[0];const [roles,badges,projects,posts]=await Promise.all([roleNames(u.id),userBadges(u.id),pool.query("SELECT id,name,package_bytes,updated_at,blocked_at,blocked_reason FROM cloud_projects WHERE user_id=$1 ORDER BY updated_at DESC",[u.id]),pool.query("SELECT id,post_type,body,created_at,blocked_at FROM posts WHERE user_id=$1 ORDER BY created_at DESC LIMIT 100",[u.id])]);res.json({user:u,roles,badges,projects:projects.rows,posts:posts.rows});}
 catch(e){next(e);}
});
app.post("/v1/admin/users/:id/ban",authenticate,async(req,res,next)=>{
 try{if(!await requirePermission(req,res,"users.ban"))return;await pool.query("UPDATE users SET banned_at=NOW() WHERE id=$1",[req.params.id]);await pool.query("UPDATE user_sessions SET revoked_at=NOW() WHERE user_id=$1 AND revoked_at IS NULL",[req.params.id]);await audit(req,req.params.id,"user.ban");res.json({success:true});}
 catch(e){next(e);}
});
app.post("/v1/admin/users/:id/unban",authenticate,async(req,res,next)=>{
 try{if(!await requirePermission(req,res,"users.ban"))return;await pool.query("UPDATE users SET banned_at=NULL,suspended_until=NULL WHERE id=$1",[req.params.id]);await audit(req,req.params.id,"user.unban");res.json({success:true});}
 catch(e){next(e);}
});
app.post("/v1/admin/users/:id/suspend",authenticate,async(req,res,next)=>{
 const hours=Math.min(24*365,Math.max(1,Number(req.body?.hours)||24));
 try{if(!await requirePermission(req,res,"users.suspend"))return;await pool.query("UPDATE users SET suspended_until=NOW()+($2::text || ' hours')::interval WHERE id=$1",[req.params.id,hours]);await pool.query("UPDATE user_sessions SET revoked_at=NOW() WHERE user_id=$1 AND revoked_at IS NULL",[req.params.id]);await audit(req,req.params.id,"user.suspend",{hours});res.json({success:true});}
 catch(e){next(e);}
});
app.post("/v1/admin/users/:id/signout",authenticate,async(req,res,next)=>{
 try{if(!await requirePermission(req,res,"users.signout"))return;await pool.query("UPDATE user_sessions SET revoked_at=NOW() WHERE user_id=$1 AND revoked_at IS NULL",[req.params.id]);await audit(req,req.params.id,"user.signout");res.json({success:true});}
 catch(e){next(e);}
});
app.post("/v1/admin/users/:id/password",authenticate,async(req,res,next)=>{
 const password=typeof req.body?.password==="string"?req.body.password:"";if(password.length<10||password.length>72)return res.status(400).json({error:"Password must be 10–72 characters."});
 try{if(!await requirePermission(req,res,"users.password"))return;const hash=await bcrypt.hash(password,12);await pool.query("UPDATE users SET password_hash=$1 WHERE id=$2",[hash,req.params.id]);await pool.query("UPDATE user_sessions SET revoked_at=NOW() WHERE user_id=$1 AND revoked_at IS NULL",[req.params.id]);await audit(req,req.params.id,"user.password_reset");res.json({success:true});}
 catch(e){next(e);}
});
app.post("/v1/admin/users/:id/badges/:badgeId",authenticate,async(req,res,next)=>{
 try{if(!await requirePermission(req,res,"badges.manage"))return;await pool.query("INSERT INTO user_badges(user_id,badge_id,granted_by) VALUES($1,$2,$3) ON CONFLICT DO NOTHING",[req.params.id,req.params.badgeId,req.user.id]);await audit(req,req.params.id,"badge.grant",{badgeId:req.params.badgeId});res.json({badges:await userBadges(req.params.id)});}
 catch(e){next(e);}
});
app.delete("/v1/admin/users/:id/badges/:badgeId",authenticate,async(req,res,next)=>{
 try{if(!await requirePermission(req,res,"badges.manage"))return;await pool.query("DELETE FROM user_badges WHERE user_id=$1 AND badge_id=$2",[req.params.id,req.params.badgeId]);await audit(req,req.params.id,"badge.remove",{badgeId:req.params.badgeId});res.json({badges:await userBadges(req.params.id)});}
 catch(e){next(e);}
});
app.get("/v1/admin/roles",authenticate,async(req,res,next)=>{
 try{if(!await requirePermission(req,res,"roles.manage"))return;const r=await pool.query("SELECT r.id,r.name,r.description,COALESCE(array_agg(rp.permission_key) FILTER(WHERE rp.permission_key IS NOT NULL),'{}') AS permissions FROM roles r LEFT JOIN role_permissions rp ON rp.role_id=r.id GROUP BY r.id ORDER BY r.name");const p=await pool.query("SELECT key,description FROM permissions ORDER BY key");res.json({roles:r.rows,permissions:p.rows});}
 catch(e){next(e);}
});
app.post("/v1/admin/roles",authenticate,async(req,res,next)=>{
 const name=cleanText(req.body?.name);const description=cleanText(req.body?.description);const permissions=Array.isArray(req.body?.permissions)?req.body.permissions:[];
 if(!/^[A-Za-z0-9 _-]{2,32}$/.test(name))return res.status(400).json({error:"Role name must be 2–32 characters."});
 try{if(!await requirePermission(req,res,"roles.manage"))return;const c=await pool.connect();try{await c.query("BEGIN");const r=await c.query("INSERT INTO roles(name,description) VALUES($1,$2) RETURNING id,name",[name,description]);for(const key of permissions)await c.query("INSERT INTO role_permissions(role_id,permission_key) SELECT $1,key FROM permissions WHERE key=$2 ON CONFLICT DO NOTHING",[r.rows[0].id,key]);await c.query("COMMIT");res.status(201).json({role:r.rows[0]});}catch(e){await c.query("ROLLBACK");throw e;}finally{c.release();}}
 catch(e){next(e);}
});
app.post("/v1/admin/users/:id/roles/:roleId",authenticate,async(req,res,next)=>{
 try{if(!await requirePermission(req,res,"roles.manage"))return;await pool.query("INSERT INTO user_roles(user_id,role_id,granted_by) VALUES($1,$2,$3) ON CONFLICT DO NOTHING",[req.params.id,req.params.roleId,req.user.id]);await audit(req,req.params.id,"role.grant",{roleId:req.params.roleId});res.json({roles:await roleNames(req.params.id)});}
 catch(e){next(e);}
});
app.post("/v1/admin/projects/:id/block",authenticate,async(req,res,next)=>{
 const reason=cleanText(req.body?.reason).slice(0,500)||"Blocked by moderation";
 try{if(!await requirePermission(req,res,"projects.block"))return;const r=await pool.query("UPDATE cloud_projects SET blocked_at=NOW(),blocked_reason=$2 WHERE id=$1 RETURNING user_id",[req.params.id,reason]);if(!r.rowCount)return res.status(404).json({error:"Project not found."});await audit(req,r.rows[0].user_id,"project.block",{projectId:req.params.id,reason});res.json({blocked:true});}
 catch(e){next(e);}
});
app.post("/v1/admin/projects/:id/unblock",authenticate,async(req,res,next)=>{
 try{if(!await requirePermission(req,res,"projects.block"))return;const r=await pool.query("UPDATE cloud_projects SET blocked_at=NULL,blocked_reason=NULL WHERE id=$1 RETURNING user_id",[req.params.id]);if(!r.rowCount)return res.status(404).json({error:"Project not found."});await audit(req,r.rows[0].user_id,"project.unblock",{projectId:req.params.id});res.json({blocked:false});}
 catch(e){next(e);}
});
app.get("/v1/admin/posts",authenticate,async(req,res,next)=>{
 try{if(!await requirePermission(req,res,"posts.moderate"))return;const r=await pool.query("SELECT p.*,u.username FROM posts p JOIN users u ON u.id=p.user_id ORDER BY p.created_at DESC LIMIT 100");res.json({posts:r.rows});}
 catch(e){next(e);}
});
app.post("/v1/admin/posts/:id/block",authenticate,async(req,res,next)=>{
 try{if(!await requirePermission(req,res,"posts.moderate"))return;await pool.query("UPDATE posts SET blocked_at=NOW() WHERE id=$1",[req.params.id]);await audit(req,null,"post.block",{postId:req.params.id});res.json({blocked:true});}
 catch(e){next(e);}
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