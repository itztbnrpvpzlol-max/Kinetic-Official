const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const FIELDS = `p.id, p.post_type AS type, p.body, p.media_url AS "mediaUrl", p.project_id AS "projectId",
  p.created_at AS "createdAt", u.id AS "userId", u.username, u.display_name AS "displayName", u.avatar_url AS "avatarUrl",
  (SELECT COUNT(*) FROM post_likes x WHERE x.post_id=p.id)::int AS likes,
  (SELECT COUNT(*) FROM post_comments x WHERE x.post_id=p.id)::int AS comments,
  (SELECT COUNT(*) FROM post_reposts x WHERE x.post_id=p.id)::int AS reposts,
  (SELECT COUNT(*) FROM post_views x WHERE x.post_id=p.id)::int AS views,
  EXISTS(SELECT 1 FROM post_likes x WHERE x.post_id=p.id AND x.user_id=$1::uuid) AS liked,
  EXISTS(SELECT 1 FROM post_reposts x WHERE x.post_id=p.id AND x.user_id=$1::uuid) AS reposted,
  EXISTS(SELECT 1 FROM post_bookmarks x WHERE x.post_id=p.id AND x.user_id=$1::uuid) AS saved,
  (SELECT x.option_id::text FROM poll_votes x WHERE x.post_id=p.id AND x.user_id=$1::uuid) AS voted,
  COALESCE((SELECT json_agg(json_build_object('id',o.id,'label',o.label,'votes',(SELECT COUNT(*) FROM poll_votes v WHERE v.option_id=o.id)) ORDER BY o.id) FROM poll_options o WHERE o.post_id=p.id),'[]'::json) AS "pollOptions"`;

const VISIBLE = "p.blocked_at IS NULL AND p.visibility='public'";

module.exports = (app, pool, authenticate) => {
  const optional = (req, res, next) => (req.get("authorization") ? authenticate(req, res, next) : next());
  const viewer = (req) => (req.user ? req.user.id : null);
  const wrap = (handler) => async (req, res, next) => {
    try { await handler(req, res); } catch (error) { next(error); }
  };
  const checked = (req, res, next) => (UUID.test(req.params.id) ? next() : res.status(400).json({ error: "Invalid post ID." }));

  app.get("/v1/social/feed", optional, wrap(async (req, res) => {
    const result = await pool.query(
      `WITH activity AS (
         SELECT DISTINCT ON (post_id) post_id, at, by FROM (
           SELECT id AS post_id, created_at AS at, NULL::uuid AS by FROM posts
           UNION ALL
           SELECT post_id, created_at, user_id FROM post_reposts
         ) a ORDER BY post_id, at DESC
       )
       SELECT ${FIELDS}, (SELECT r.username FROM users r WHERE r.id=activity.by) AS "repostedBy"
       FROM activity JOIN posts p ON p.id=activity.post_id JOIN users u ON u.id=p.user_id
       WHERE ${VISIBLE} ORDER BY activity.at DESC LIMIT 50`,
      [viewer(req)]);
    res.json({ posts: result.rows });
  }));

  app.get("/v1/social/users/:username/posts", optional, wrap(async (req, res) => {
    const result = await pool.query(
      `SELECT ${FIELDS} FROM posts p JOIN users u ON u.id=p.user_id
       WHERE LOWER(u.username)=LOWER($2) AND ${VISIBLE} ORDER BY p.created_at DESC LIMIT 100`,
      [viewer(req), req.params.username]);
    res.json({ posts: result.rows });
  }));

  app.get("/v1/social/users/:username/reposts", optional, wrap(async (req, res) => {
    const result = await pool.query(
      `SELECT ${FIELDS}, me.username AS "repostedBy" FROM users me
       JOIN post_reposts rp ON rp.user_id=me.id JOIN posts p ON p.id=rp.post_id JOIN users u ON u.id=p.user_id
       WHERE LOWER(me.username)=LOWER($2) AND ${VISIBLE} ORDER BY rp.created_at DESC LIMIT 100`,
      [viewer(req), req.params.username]);
    res.json({ posts: result.rows });
  }));

  app.get("/v1/social/saved", authenticate, wrap(async (req, res) => {
    const result = await pool.query(
      `SELECT ${FIELDS} FROM post_bookmarks b JOIN posts p ON p.id=b.post_id JOIN users u ON u.id=p.user_id
       WHERE b.user_id=$1::uuid AND ${VISIBLE} ORDER BY b.created_at DESC LIMIT 100`,
      [req.user.id]);
    res.json({ posts: result.rows });
  }));

  app.post("/v1/social/posts/:id/save", authenticate, checked, wrap(async (req, res) => {
    await pool.query("INSERT INTO post_bookmarks(post_id,user_id) SELECT id,$2 FROM posts WHERE id=$1 AND blocked_at IS NULL ON CONFLICT DO NOTHING", [req.params.id, req.user.id]);
    res.json({ saved: true });
  }));

  app.delete("/v1/social/posts/:id/save", authenticate, checked, wrap(async (req, res) => {
    await pool.query("DELETE FROM post_bookmarks WHERE post_id=$1 AND user_id=$2", [req.params.id, req.user.id]);
    res.json({ saved: false });
  }));

  app.post("/v1/social/posts/:id/view", authenticate, checked, wrap(async (req, res) => {
    await pool.query("INSERT INTO post_views(post_id,user_id) SELECT id,$2 FROM posts WHERE id=$1 AND blocked_at IS NULL ON CONFLICT DO NOTHING", [req.params.id, req.user.id]);
    res.json({ viewed: true });
  }));

  app.delete("/v1/social/posts/:id/repost", authenticate, checked, wrap(async (req, res) => {
    await pool.query("DELETE FROM post_reposts WHERE post_id=$1 AND user_id=$2", [req.params.id, req.user.id]);
    res.json({ reposted: false });
  }));

  app.delete("/v1/social/posts/:id", authenticate, checked, wrap(async (req, res) => {
    const result = await pool.query("DELETE FROM posts WHERE id=$1 AND user_id=$2", [req.params.id, req.user.id]);
    if (!result.rowCount) return res.status(404).json({ error: "Post not found." });
    res.json({ deleted: true });
  }));

  app.get("/v1/social/search", wrap(async (req, res) => {
    const term = String(req.query.q || "").trim().slice(0, 40).replace(/[\\%_]/g, "\\$&");
    if (!term) return res.json({ users: [] });
    const result = await pool.query(
      "SELECT id,username,display_name,avatar_url FROM users WHERE banned_at IS NULL AND (username ILIKE $1 OR display_name ILIKE $1) ORDER BY LENGTH(username), username LIMIT 30",
      [`%${term}%`]);
    res.json({ users: result.rows });
  }));

  app.get("/v1/social/notifications", authenticate, wrap(async (req, res) => {
    const result = await pool.query(
      `SELECT n.kind, n.at AS "createdAt", u.username, u.display_name AS "displayName", u.avatar_url AS "avatarUrl", n.preview FROM (
         SELECT 'like' AS kind, x.created_at AS at, x.user_id AS actor, p.body AS preview FROM post_likes x JOIN posts p ON p.id=x.post_id WHERE p.user_id=$1
         UNION ALL SELECT 'repost', x.created_at, x.user_id, p.body FROM post_reposts x JOIN posts p ON p.id=x.post_id WHERE p.user_id=$1
         UNION ALL SELECT 'comment', x.created_at, x.user_id, x.body FROM post_comments x JOIN posts p ON p.id=x.post_id WHERE p.user_id=$1
         UNION ALL SELECT 'follow', f.created_at, f.follower_id, '' FROM follows f WHERE f.followed_id=$1
       ) n JOIN users u ON u.id=n.actor WHERE n.actor<>$1 ORDER BY n.at DESC LIMIT 60`,
      [req.user.id]);
    res.json({ items: result.rows });
  }));
};
