"use strict";
// Account settings: username, email, password, badge visibility and sessions.
const rateLimit = require("express-rate-limit");

module.exports = (app, pool, authenticate, bcrypt) => {
  pool.query("ALTER TABLE users ADD COLUMN IF NOT EXISTS hide_badges BOOLEAN NOT NULL DEFAULT FALSE")
    .catch((error) => console.error("Run sql/006_account_settings.sql:", error.message));
  const limiter = rateLimit({ windowMs: 15 * 60 * 1000, limit: 30, standardHeaders: "draft-7", legacyHeaders: false });
  // These names are granted staff roles at sign-in, so nobody may rename to them.
  const reserved = new Set(["sevenzero", "admin", "owner", "kinetic"]);

  app.get("/v1/account", authenticate, async (req, res, next) => {
    try {
      const r = await pool.query("SELECT email,username,hide_badges,google_sub IS NOT NULL AS google FROM users WHERE id=$1", [req.user.id]);
      const u = r.rows[0];
      res.json({ account: { email: u.email, username: u.username, hideBadges: u.hide_badges, google: u.google } });
    } catch (error) { next(error); }
  });

  app.patch("/v1/account", limiter, authenticate, async (req, res, next) => {
    const body = req.body || {};
    const text = (value) => (typeof value === "string" ? value : "");
    try {
      const r = await pool.query("SELECT email,username,password_hash FROM users WHERE id=$1", [req.user.id]);
      const user = r.rows[0];
      const username = text(body.username).trim() || user.username;
      const email = text(body.email).trim().toLowerCase() || user.email;
      const newPassword = text(body.newPassword);
      if (username !== user.username) {
        if (!/^[A-Za-z0-9_]{3,24}$/.test(username)) return res.status(400).json({ error: "Username must be 3–24 characters using letters, numbers or underscores." });
        if (reserved.has(username.toLowerCase()) && username.toLowerCase() !== user.username.toLowerCase()) return res.status(409).json({ error: "That username is reserved." });
      }
      const emailChanged = email !== user.email.toLowerCase();
      if (emailChanged && (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 254)) return res.status(400).json({ error: "Enter a valid email address." });
      if (newPassword && (newPassword.length < 10 || newPassword.length > 72)) return res.status(400).json({ error: "Password must be between 10 and 72 characters." });
      if ((emailChanged || newPassword) && !(await bcrypt.compare(text(body.currentPassword), user.password_hash))) {
        return res.status(403).json({ error: "Your current password is incorrect." });
      }
      const hash = newPassword ? await bcrypt.hash(newPassword, 12) : user.password_hash;
      await pool.query(
        "UPDATE users SET username=$1,email=$2,password_hash=$3,hide_badges=COALESCE($4,hide_badges),updated_at=NOW() WHERE id=$5",
        [username, emailChanged ? email : user.email, hash, typeof body.hideBadges === "boolean" ? body.hideBadges : null, req.user.id]
      );
      if (newPassword) await signOutOthers(req);
      res.json({ success: true });
    } catch (error) {
      if (error.code === "23505") return res.status(409).json({ error: "That email address or username is already registered." });
      next(error);
    }
  });

  const signOutOthers = (req) => pool.query(
    "UPDATE user_sessions SET revoked_at=NOW() WHERE user_id=$1 AND token_hash<>$2 AND revoked_at IS NULL",
    [req.user.id, req.sessionTokenHash]
  );

  app.post("/v1/account/signout-others", limiter, authenticate, async (req, res, next) => {
    try { await signOutOthers(req); res.json({ success: true }); } catch (error) { next(error); }
  });
};
