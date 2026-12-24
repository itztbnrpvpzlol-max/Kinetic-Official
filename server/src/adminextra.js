const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

module.exports = (app, pool, authenticate, requirePermission, audit) => {
  const guard = (permission, handler) => async (req, res, next) => {
    try {
      if (!(await requirePermission(req, res, permission))) return;
      await handler(req, res);
    } catch (error) { next(error); }
  };

  app.get("/v1/admin/overview", authenticate, guard("users.read", async (req, res) => {
    const totals = await pool.query(`SELECT
      (SELECT COUNT(*) FROM users)::int AS users,
      (SELECT COUNT(*) FROM users WHERE created_at > NOW() - INTERVAL '7 days')::int AS "newUsers",
      (SELECT COUNT(*) FROM users WHERE banned_at IS NOT NULL)::int AS banned,
      (SELECT COUNT(*) FROM users WHERE suspended_until > NOW())::int AS suspended,
      (SELECT COUNT(*) FROM posts)::int AS posts,
      (SELECT COUNT(*) FROM posts WHERE blocked_at IS NOT NULL)::int AS "blockedPosts",
      (SELECT COUNT(*) FROM post_comments)::int AS comments,
      (SELECT COUNT(*) FROM cloud_projects)::int AS projects`);
    const signups = await pool.query(`SELECT to_char(d, 'Dy') AS day,
      (SELECT COUNT(*) FROM users u WHERE u.created_at >= d AND u.created_at < d + INTERVAL '1 day')::int AS count
      FROM generate_series(date_trunc('day', NOW()) - INTERVAL '6 days', date_trunc('day', NOW()), INTERVAL '1 day') AS d ORDER BY d`);
    res.json({ totals: totals.rows[0], signups: signups.rows });
  }));

  app.get("/v1/admin/audit", authenticate, guard("users.read", async (req, res) => {
    const result = await pool.query(`SELECT a.id, a.action, a.created_at AS "createdAt", actor.username AS actor, target.username AS target
      FROM admin_audit a LEFT JOIN users actor ON actor.id=a.actor_id LEFT JOIN users target ON target.id=a.target_user_id
      ORDER BY a.id DESC LIMIT 100`);
    res.json({ entries: result.rows });
  }));

  app.post("/v1/admin/posts/:id/unblock", authenticate, guard("posts.moderate", async (req, res) => {
    if (!UUID.test(req.params.id)) return res.status(400).json({ error: "Invalid post ID." });
    await pool.query("UPDATE posts SET blocked_at=NULL WHERE id=$1", [req.params.id]);
    await audit(req, null, "post.unblock", { postId: req.params.id });
    res.json({ blocked: false });
  }));

  app.delete("/v1/admin/users/:id/roles/:roleId", authenticate, guard("roles.manage", async (req, res) => {
    if (!UUID.test(req.params.id) || !UUID.test(req.params.roleId)) return res.status(400).json({ error: "Invalid ID." });
    if (req.params.id === req.user.id) return res.status(400).json({ error: "You can't remove your own role." });
    await pool.query("DELETE FROM user_roles WHERE user_id=$1 AND role_id=$2", [req.params.id, req.params.roleId]);
    await audit(req, req.params.id, "role.remove", { roleId: req.params.roleId });
    res.json({ removed: true });
  }));
};
