import type { VercelRequest, VercelResponse } from "@vercel/node";
import { neon } from "@neondatabase/serverless";
import bcrypt from "bcryptjs";
import { createHash, createHmac, randomBytes, randomInt, randomUUID } from "node:crypto";
import { SignJWT, jwtVerify } from "jose";
import { Resend } from "resend";

const json = (res: VercelResponse, status: number, body: unknown) =>
  res.status(status).setHeader("Cache-Control", "no-store").json(body);
const sha = (value: string) => createHash("sha256").update(value).digest("hex");
const required = (name: string) => {
  const value = process.env[name];
  if (!value) throw new Error(`Server configuration missing: ${name}`);
  return value;
};
const db = () => neon(required("DATABASE_URL"));
const secret = () => new TextEncoder().encode(required("JWT_SECRET"));
const normalEmail = (value: unknown) => typeof value === "string" ? value.trim().toLowerCase() : "";
const validEmail = (value: string) => /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value);
const codeHash = (code: string) => createHmac("sha256", required("JWT_SECRET")).update(code).digest("hex");
const randomToken = (bytes = 32) => randomBytes(bytes).toString("base64url");

// Profile columns added after the initial deployment. The ALTERs are idempotent
// and run once per cold start so existing Neon databases self-migrate without
// any manual step.
let profileColumnsReady: Promise<void> | null = null;
function ensureProfileColumns(): Promise<void> {
  if (!profileColumnsReady) {
    profileColumnsReady = (async () => {
      const sql = db();
      await sql`ALTER TABLE artify_users ADD COLUMN IF NOT EXISTS bio text`;
      await sql`ALTER TABLE artify_users ADD COLUMN IF NOT EXISTS picture_url text`;
      await sql`ALTER TABLE artify_users ADD COLUMN IF NOT EXISTS google_id text`;
      // Databases created before Google login carry a login constraint that
      // only knows password + Discord, so a Google-only user is rejected at
      // INSERT ("violates check constraint artify_user_has_login"). Rebuild
      // it once per process when the definition predates google_id.
      const constraintRows = await sql`
        SELECT pg_get_constraintdef(oid) AS def
        FROM pg_constraint
        WHERE conname = 'artify_user_has_login' AND conrelid = 'artify_users'::regclass
      `;
      const constraintDef = String((constraintRows[0] as { def?: string } | undefined)?.def ?? "");
      if (constraintDef && !constraintDef.includes("google_id")) {
        await sql`ALTER TABLE artify_users DROP CONSTRAINT artify_user_has_login`;
        await sql`ALTER TABLE artify_users ADD CONSTRAINT artify_user_has_login CHECK (password_hash IS NOT NULL OR discord_id IS NOT NULL OR google_id IS NOT NULL)`;
      }
    })();
    profileColumnsReady.catch(() => { profileColumnsReady = null; });
  }
  return profileColumnsReady;
}

// Ban columns + audit trail for the anti-abuse layer. Memoized like
// ensureProfileColumns so the DDL runs once per cold start.
let securityTablesReady: Promise<void> | null = null;
function ensureSecurityColumns(): Promise<void> {
  if (!securityTablesReady) {
    securityTablesReady = (async () => {
      const sql = db();
      await sql`ALTER TABLE artify_users ADD COLUMN IF NOT EXISTS banned_at timestamptz`;
      await sql`ALTER TABLE artify_users ADD COLUMN IF NOT EXISTS ban_reason text`;
      await sql`ALTER TABLE artify_users ADD COLUMN IF NOT EXISTS sessions_revoked_at timestamptz`;
      await sql`CREATE TABLE IF NOT EXISTS artify_devices (
        session_id text PRIMARY KEY,
        user_email text,
        device text,
        os_version text,
        app_version text,
        country text,
        region text,
        city text,
        last_seen timestamptz NOT NULL DEFAULT now()
      )`;
      await sql`CREATE INDEX IF NOT EXISTS artify_devices_email_idx ON artify_devices (user_email, last_seen DESC)`;
      await sql`CREATE TABLE IF NOT EXISTS artify_audit_log (
        id bigserial PRIMARY KEY,
        created_at timestamptz NOT NULL DEFAULT now(),
        ip text,
        user_id text,
        action text NOT NULL,
        details text
      )`;
      await sql`CREATE INDEX IF NOT EXISTS artify_audit_log_created_idx ON artify_audit_log (created_at DESC)`;
      await sql`CREATE TABLE IF NOT EXISTS artify_admin_config (
        key text PRIMARY KEY,
        value jsonb NOT NULL,
        updated_at timestamptz NOT NULL DEFAULT now(),
        updated_by text
      )`;
      await sql`CREATE TABLE IF NOT EXISTS artify_heartbeats (
        session_id text PRIMARY KEY,
        playing boolean NOT NULL DEFAULT false,
        version text,
        ip text,
        seen_at timestamptz NOT NULL DEFAULT now()
      )`;
      await sql`CREATE INDEX IF NOT EXISTS artify_heartbeats_seen_idx ON artify_heartbeats (seen_at DESC)`;
    })();
    securityTablesReady.catch(() => { securityTablesReady = null; });
  }
  return securityTablesReady;
}

// Fire-and-forget security event log; logging must never break a request.
async function audit(ip: string | null, userId: string | null, action: string, details: string | null) {
  try {
    await db()`INSERT INTO artify_audit_log (ip, user_id, action, details) VALUES (${ip}, ${userId}, ${action}, ${details})`;
  } catch { /* ignore */ }
}

// Known attack-tool user agents are refused outright. Browsers, the Artify
// app and normal scripts never match these.
const BLOCKED_AGENTS = /sqlmap|nikto|nmap|masscan|zgrab|nuclei|ffuf|wfuzz|dirbuster|gobuster|hydra|acunetix|nessus|openvas|wpscan|arachni|whatweb|w3af/i;

// Failed sign-ins (wrong password, invalid/expired OAuth codes) feed a
// per-IP counter; the 10th failure within 15 minutes locks that IP out of
// sign-in endpoints until the window passes.
async function registerAuthFailure(ip: string) {
  const stillAllowed = await rateLimit(`fail:${ip}`, 9, 15);
  if (!stillAllowed) await audit(ip, null, "signin-lockout", ">=10 failures in 15m");
}

async function failLockActive(ip: string) {
  const rows = await db()`SELECT 1 FROM artify_rate_limits WHERE rate_key = ${`fail:${ip}`} AND window_started_at > now() - interval '15 minutes' AND attempts >= 10 LIMIT 1`;
  return rows.length > 0;
}

function suspensionMessage(reason: string | null) {
  return reason ? `Your account has been suspended. Reason: ${reason}` : "Your account has been suspended.";
}

// Admin principal: either the ADMIN_TOKEN secret (external tools) or a
// signed-in user whose email is on the ADMIN_EMAILS allowlist (the in-app
// panel — no secrets ever live in the app binary).
function adminEmails(): string[] {
  return (process.env.ADMIN_EMAILS ?? "")
    .split(",")
    .map((value) => value.trim().toLowerCase())
    .filter(Boolean);
}

// ---- Admin-panel access control (per-email permissions) ----
// The ADMIN_TOKEN and ADMIN_EMAILS are "owners" (everything). Additional
// staff are stored in artify_admin_users with a role preset and/or an
// explicit permission list; every admin route then requires one permission.
type AdminPermission = "stats" | "users" | "themes" | "texts" | "updates" | "access";
const ALL_ADMIN_PERMISSIONS: AdminPermission[] = ["stats", "users", "themes", "texts", "updates", "access"];
const ADMIN_ROLES: Record<string, AdminPermission[]> = {
  owner: ["stats", "users", "themes", "texts", "updates", "access"],
  admin: ["stats", "users", "themes", "texts", "updates"],
  moderator: ["stats", "users"],
  viewer: ["stats"],
};

let adminUsersTableReady = false;
async function ensureAdminUsersTable() {
  if (adminUsersTableReady) return;
  await db()`CREATE TABLE IF NOT EXISTS artify_admin_users (
    email TEXT PRIMARY KEY,
    role TEXT NOT NULL DEFAULT 'moderator',
    perms TEXT,
    created_by TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
  )`;
  adminUsersTableReady = true;
}

function permsForRole(role: string): AdminPermission[] {
  return ADMIN_ROLES[role] ?? ADMIN_ROLES.moderator;
}

function parsePerms(raw: unknown): AdminPermission[] | null {
  if (typeof raw !== "string" || !raw.trim()) return null;
  try {
    const list = JSON.parse(raw);
    if (!Array.isArray(list)) return null;
    return list.filter((p) => ALL_ADMIN_PERMISSIONS.includes(p));
  } catch {
    return null;
  }
}

/** Throws FORBIDDEN unless the caller holds the permission. */
async function requirePermission(
  req: VercelRequest,
  needed: AdminPermission,
): Promise<{ kind: "token" | "user"; email: string | null; isOwner: boolean }> {
  const header = req.headers.authorization ?? "";
  const token = header.startsWith("Bearer ") ? header.slice(7) : "";
  const expected = process.env.ADMIN_TOKEN ?? "";
  if (expected && token.length === expected.length && token === expected)
    return { kind: "token", email: null, isOwner: true };
  if (token) {
    try {
      const { payload } = await jwtVerify(token, secret(), { issuer: "artify-auth", audience: "artify-app" });
      const email = typeof payload.email === "string" ? payload.email : null;
      if (!email) throw new Error("FORBIDDEN");
      const normalized = email.trim().toLowerCase();
      // Built-in owners from the environment always keep full access.
      if (adminEmails().includes(normalized))
        return { kind: "user", email, isOwner: true };
      await ensureAdminUsersTable();
      const rows = (await db()`SELECT role, perms FROM artify_admin_users WHERE email = ${normalized} LIMIT 1`) as unknown as Array<{ role: string; perms: string | null }>;
      const row = rows[0];
      if (!row) throw new Error("FORBIDDEN");
      const effective = parsePerms(row.perms) ?? permsForRole(row.role);
      if (effective.includes(needed))
        return { kind: "user", email, isOwner: row.role === "owner" };
    } catch (err) {
      if (err instanceof Error && err.message === "FORBIDDEN") throw err;
      throw new Error("FORBIDDEN");
    }
  }
  throw new Error("FORBIDDEN");
}

// Keep requireAdmin available for ownership-only checks (access management).
async function requireAdmin(req: VercelRequest): Promise<{ kind: "token" | "user"; email: string | null }> {
  const result = await requirePermission(req, "access");
  return { kind: result.kind, email: result.email };
}

async function adminAccessList(req: VercelRequest, res: VercelResponse) {
  const principal = await requirePermission(req, "access");
  await ensureAdminUsersTable();
  const rows = (await db()`SELECT email, role, perms, created_by, created_at FROM artify_admin_users ORDER BY created_at ASC`) as unknown as Array<{ email: string; role: string; perms: string | null; created_by: string | null; created_at: string }>;
  return json(res, 200, {
    admins: rows.map((row) => ({
      email: row.email,
      role: row.role,
      perms: parsePerms(row.perms),
      created_by: row.created_by,
      created_at: row.created_at,
    })),
    permissions: ALL_ADMIN_PERMISSIONS,
    roles: Object.keys(ADMIN_ROLES),
    caller: { kind: principal.kind, email: principal.email, isOwner: principal.isOwner },
  });
}

async function adminAccessSet(req: VercelRequest, res: VercelResponse) {
  const principal = await requirePermission(req, "access");
  if (!principal.isOwner)
    return json(res, 403, { error: "Only the owner (admin token / owner email) can change admin access." });
  await ensureAdminUsersTable();
  const body = typeof req.body === "string" ? JSON.parse(req.body || "{}") : ((req.body ?? {}) as Record<string, unknown>);
  const email = String(body.email ?? "").trim().toLowerCase();
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) return json(res, 400, { error: "A valid email is required." });
  const role = String(body.role ?? "moderator").trim().toLowerCase();
  if (role !== "custom" && !(role in ADMIN_ROLES))
    return json(res, 400, { error: "Unknown role. Use: custom, " + Object.keys(ADMIN_ROLES).join(", ") });
  const permsInput = Array.isArray(body.perms) ? (body.perms as string[]).filter((p) => ALL_ADMIN_PERMISSIONS.includes(p as AdminPermission)) : null;
  if (role === "owner" && !adminEmails().includes(email))
    return json(res, 400, { error: "Grant the built-in owner role via the ADMIN_EMAILS environment variable instead." });
  const effectiveRole = role === "owner" ? "admin" : role;
  const permsJson = permsInput ? JSON.stringify(permsInput) : null;
  await db()`
    INSERT INTO artify_admin_users (email, role, perms, created_by)
    VALUES (${email}, ${effectiveRole}, ${permsJson}, ${principal.email ?? "admin-token"})
    ON CONFLICT (email) DO UPDATE SET role = EXCLUDED.role, perms = EXCLUDED.perms, created_by = EXCLUDED.created_by
  `;
  await audit(ipOf(req), null, "admin-access-set", email + ":" + effectiveRole);
  return json(res, 200, { email, role: effectiveRole, perms: permsInput });
}

async function adminAccessRemove(req: VercelRequest, res: VercelResponse) {
  const principal = await requirePermission(req, "access");
  if (!principal.isOwner)
    return json(res, 403, { error: "Only the owner (admin token / owner email) can change admin access." });
  await ensureAdminUsersTable();
  const body = typeof req.body === "string" ? JSON.parse(req.body || "{}") : ((req.body ?? {}) as Record<string, unknown>);
  const email = String(body.email ?? "").trim().toLowerCase();
  if (!email) return json(res, 400, { error: "email is required." });
  await db()`DELETE FROM artify_admin_users WHERE email = ${email}`;
  await audit(ipOf(req), null, "admin-access-remove", email);
  return json(res, 200, { removed: email });
}

/** A signed-in staff member's own effective permissions (for hiding UI). */
async function adminAccessMe(req: VercelRequest, res: VercelResponse) {
  // Any single permission counts — staff learn their exact grants here.
  let allowed = false;
  for (const p of ALL_ADMIN_PERMISSIONS) {
    try { await requirePermission(req, p); allowed = true; break; } catch { /* try next */ }
  }
  if (!allowed) return json(res, 403, { error: "No admin access." });
  const principal = await requirePermission(req, "access").catch(() => ({ kind: "user", email: null, isOwner: false }));
  const header = req.headers.authorization ?? "";
  const token = header.startsWith("Bearer ") ? header.slice(7) : "";
  let perms: AdminPermission[] = ALL_ADMIN_PERMISSIONS;
  let role = "owner";
  let email: string | null = null;
  if (principal.kind === "token") {
    perms = ALL_ADMIN_PERMISSIONS;
    role = "owner";
  } else {
    try {
      const { payload } = await jwtVerify(token, secret(), { issuer: "artify-auth", audience: "artify-app" });
      email = typeof payload.email === "string" ? payload.email : null;
      const normalized = (email ?? "").trim().toLowerCase();
      if (adminEmails().includes(normalized)) {
        perms = ALL_ADMIN_PERMISSIONS;
        role = "owner";
      } else {
        await ensureAdminUsersTable();
        const rows = (await db()`SELECT role, perms FROM artify_admin_users WHERE email = ${normalized} LIMIT 1`) as unknown as Array<{ role: string; perms: string | null }>;
        const row = rows[0];
        role = row?.role ?? "viewer";
        perms = row ? (parsePerms(row.perms) ?? permsForRole(row.role)) : [];
      }
    } catch { /* fall through */ }
  }
  return json(res, 200, { email, role, perms, isOwner: principal.isOwner });
}

type UserRow = {
  id: string;
  email: string;
  display_name: string | null;
  bio: string | null;
  picture_url: string | null;
  password_hash: string | null;
  discord_id: string | null;
  google_id: string | null;
  banned_at: string | Date | null;
  ban_reason: string | null;
  sessions_revoked_at: string | Date | null;
  created_at: string | Date;
};

// One consistent public profile shape for every response. Never exposes
// password_hash or discord_id values, only whether they exist.
function shapeUser(row: UserRow) {
  return {
    id: row.id,
    email: row.email,
    display_name: row.display_name,
    bio: row.bio,
    picture_url: row.picture_url,
    providers: {
      email: row.password_hash != null,
      discord: row.discord_id != null,
      google: row.google_id != null,
    },
    member_since: row.created_at,
  };
}

function ipOf(req: VercelRequest) {
  const forwarded = req.headers["x-forwarded-for"];
  const ip = (Array.isArray(forwarded) ? forwarded[0] : forwarded?.split(",")[0])?.trim();
  if (ip) return ip;
  const real = req.headers["x-real-ip"];
  return (Array.isArray(real) ? real[0] : real)?.trim() || "unknown";
}

async function rateLimit(key: string, max: number, windowMinutes: number) {
  const sql = db();
  const rows = await sql`
    INSERT INTO artify_rate_limits (rate_key, window_started_at, attempts)
    VALUES (${key}, now(), 1)
    ON CONFLICT (rate_key) DO UPDATE SET
      attempts = CASE
        WHEN artify_rate_limits.window_started_at < now() - (${windowMinutes} * interval '1 minute') THEN 1
        ELSE artify_rate_limits.attempts + 1
      END,
      window_started_at = CASE
        WHEN artify_rate_limits.window_started_at < now() - (${windowMinutes} * interval '1 minute') THEN now()
        ELSE artify_rate_limits.window_started_at
      END
    RETURNING attempts
  `;
  return Number(rows[0]?.attempts ?? max + 1) <= max;
}

async function issueSession(user: { id: string; email: string; display_name?: string | null }) {
  return new SignJWT({ email: user.email, name: user.display_name ?? null })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(user.id)
    .setIssuer("artify-auth")
    .setAudience("artify-app")
    .setIssuedAt()
    .setExpirationTime("30d")
    .sign(secret());
}

async function authenticatedUser(req: VercelRequest): Promise<UserRow> {
  const header = req.headers.authorization ?? "";
  const token = header.startsWith("Bearer ") ? header.slice(7) : "";
  if (!token) throw new Error("UNAUTHORIZED");
  const { payload } = await jwtVerify(token, secret(), {
    issuer: "artify-auth",
    audience: "artify-app",
  });
  if (!payload.sub) throw new Error("UNAUTHORIZED");
  const rows = await db()`SELECT id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, banned_at, ban_reason, sessions_revoked_at, created_at FROM artify_users WHERE id = ${payload.sub} LIMIT 1`;
  if (!rows[0]) throw new Error("UNAUTHORIZED");
  const user = rows[0] as UserRow;
  if (user.banned_at) throw new Error("BANNED:" + (user.ban_reason ?? ""));
  // Remote logout: an admin revocation newer than the token's issue time
  // invalidates every session issued before it.
  if (user.sessions_revoked_at) {
    const revokedMs = new Date(user.sessions_revoked_at).getTime();
    const issuedMs = typeof payload.iat === "number" ? payload.iat * 1000 : 0;
    if (issuedMs < revokedMs) throw new Error("UNAUTHORIZED");
  }
  return user;
}

async function sendVerification(email: string, code: string) {
  const resend = new Resend(required("RESEND_API_KEY"));
  const from = required("EMAIL_FROM");
  const result = await resend.emails.send({
    from,
    to: email,
    subject: "Your Aaravune verification code",
    html: `<div style="font-family:Arial,sans-serif;max-width:480px;margin:auto;color:#171717"><h2>Verify your Aaravune account</h2><p>Enter this code in Aaravune to finish creating your account:</p><div style="font-size:32px;font-weight:700;letter-spacing:8px;padding:18px 0">${code}</div><p>This code expires in 10 minutes and can only be used once.</p><p>If you did not request this, you can ignore this email.</p></div>`,
  });
  if (result.error) {
    // Surface Resend's own reason (test-mode restrictions, unverified domain,
    // invalid sender …) instead of a blind 500 the app can only show as
    // "Something went wrong".
    throw new Error("RESEND_SEND_FAILED: " + (result.error.message ?? "unknown Resend error"));
  }
}

async function adminBan(req: VercelRequest, res: VercelResponse) {
  await requirePermission(req, "users");
  await ensureSecurityColumns();
  const body = (req.body ?? {}) as { email?: unknown; user_id?: unknown; reason?: unknown };
  const email = normalEmail(body.email);
  const userId = typeof body.user_id === "string" ? body.user_id.trim() : "";
  if (!validEmail(email) && !userId)
    return json(res, 400, { error: "Provide an email or user_id to ban." });
  const reason = (typeof body.reason === "string" ? body.reason.trim() : "").slice(0, 300) || "No reason given";
  const rows = userId
    ? await db()`UPDATE artify_users SET banned_at = now(), ban_reason = ${reason} WHERE id = ${userId} RETURNING id, email, display_name`
    : await db()`UPDATE artify_users SET banned_at = now(), ban_reason = ${reason} WHERE email = ${email} RETURNING id, email, display_name`;
  if (!rows.length) return json(res, 404, { error: "No such user." });
  await audit(ipOf(req), (rows[0] as { id: string }).id, "ban", reason);
  return json(res, 200, { message: "Account banned.", user: rows[0] });
}

async function adminUnban(req: VercelRequest, res: VercelResponse) {
  await requirePermission(req, "users");
  await ensureSecurityColumns();
  const body = (req.body ?? {}) as { email?: unknown; user_id?: unknown };
  const email = normalEmail(body.email);
  const userId = typeof body.user_id === "string" ? body.user_id.trim() : "";
  if (!validEmail(email) && !userId)
    return json(res, 400, { error: "Provide an email or user_id to unban." });
  const rows = userId
    ? await db()`UPDATE artify_users SET banned_at = null, ban_reason = null WHERE id = ${userId} RETURNING id, email, display_name`
    : await db()`UPDATE artify_users SET banned_at = null, ban_reason = null WHERE email = ${email} RETURNING id, email, display_name`;
  if (!rows.length) return json(res, 404, { error: "No such user." });
  await audit(ipOf(req), (rows[0] as { id: string }).id, "unban", null);
  return json(res, 200, { message: "Account unbanned.", user: rows[0] });
}

async function adminUser(req: VercelRequest, res: VercelResponse) {
  await requirePermission(req, "users");
  await ensureSecurityColumns();
  const email = normalEmail(req.query.email);
  const userId = typeof req.query.user_id === "string" ? req.query.user_id.trim() : "";
  if (!validEmail(email) && !userId)
    return json(res, 400, { error: "Provide ?email= or ?user_id=." });
  const rows = userId
    ? await db()`SELECT id, email, display_name, banned_at, ban_reason, discord_id, google_id, password_hash IS NOT NULL AS has_password, created_at FROM artify_users WHERE id = ${userId} LIMIT 1`
    : await db()`SELECT id, email, display_name, banned_at, ban_reason, discord_id, google_id, password_hash IS NOT NULL AS has_password, created_at FROM artify_users WHERE email = ${email} LIMIT 1`;
  if (!rows.length) return json(res, 404, { error: "No such user." });
  return json(res, 200, { user: rows[0] });
}

async function adminStats(req: VercelRequest, res: VercelResponse) {
  await ensureSecurityColumns();
  await requirePermission(req, "stats");
  const sql = db();
  const [totals] = await sql`SELECT
      COUNT(*)::int AS total_users,
      COUNT(*) FILTER (WHERE banned_at IS NOT NULL)::int AS banned,
      COUNT(*) FILTER (WHERE discord_id IS NOT NULL)::int AS via_discord,
      COUNT(*) FILTER (WHERE google_id IS NOT NULL)::int AS via_google,
      COUNT(*) FILTER (WHERE password_hash IS NOT NULL)::int AS via_email,
      COUNT(*) FILTER (WHERE created_at > now() - interval '24 hours')::int AS created_24h,
      COUNT(*) FILTER (WHERE created_at > now() - interval '7 days')::int AS created_7d
    FROM artify_users`;
  const [hb] = await sql`SELECT
      COUNT(*) FILTER (WHERE seen_at > now() - interval '15 minutes')::int AS active_15m,
      COUNT(*) FILTER (WHERE seen_at > now() - interval '5 minutes')::int AS active_5m,
      COUNT(*) FILTER (WHERE playing AND seen_at > now() - interval '5 minutes')::int AS playing_5m
    FROM artify_heartbeats`;
  const [auditRow] = await sql`SELECT
      COUNT(*) FILTER (WHERE action = 'signin-lockout' AND created_at > now() - interval '24 hours')::int AS lockouts_24h,
      COUNT(*) FILTER (WHERE action = 'blocked-agent' AND created_at > now() - interval '24 hours')::int AS blocked_agents_24h,
      COUNT(*) FILTER (WHERE action = 'signup' AND created_at > now() - interval '24 hours')::int AS signups_24h
    FROM artify_audit_log`;
  return json(res, 200, { users: totals, sessions: hb, security: auditRow });
}

async function adminUsers(req: VercelRequest, res: VercelResponse) {
  await ensureSecurityColumns();
  await requirePermission(req, "users");
  const query = typeof req.query.query === "string" ? req.query.query.trim() : "";
  const limitRaw = Number(req.query.limit ?? 50);
  const limit = Number.isFinite(limitRaw) ? Math.min(Math.max(Math.trunc(limitRaw), 1), 100) : 50;
  const pattern = `%${query}%`;
  const rows = query
    ? await db()`SELECT id, email, display_name, bio, picture_url, banned_at, ban_reason, discord_id, google_id, password_hash IS NOT NULL AS has_password, created_at FROM artify_users WHERE email ILIKE ${pattern} OR display_name ILIKE ${pattern} ORDER BY created_at DESC LIMIT ${limit}`
    : await db()`SELECT id, email, display_name, bio, picture_url, banned_at, ban_reason, discord_id, google_id, password_hash IS NOT NULL AS has_password, created_at FROM artify_users ORDER BY created_at DESC LIMIT ${limit}`;
  return json(res, 200, { users: rows });
}

async function adminConfigGet(req: VercelRequest, res: VercelResponse) {
  await ensureSecurityColumns();
  // Reading config powers several tabs; any admin permission unlocks it.
  let allowed = false;
  for (const p of ALL_ADMIN_PERMISSIONS) {
    try { await requirePermission(req, p); allowed = true; break; } catch { /* try next */ }
  }
  if (!allowed) return json(res, 403, { error: "Admin access required." });
  const rows = await db()`SELECT key, value, updated_at, updated_by FROM artify_admin_config ORDER BY key`;
  return json(res, 200, { config: rows });
}

const CONFIG_KEYS = new Set(["theme_overrides", "announcement", "update_override", "user_themes", "text_overrides", "custom_texts"]);

async function adminConfigSet(req: VercelRequest, res: VercelResponse) {
  await ensureSecurityColumns();
  const body = (req.body ?? {}) as { key?: unknown; value?: unknown };
  const key = typeof body.key === "string" ? body.key.trim() : "";
  // Config keys map to tab permissions: themes, texts or updates.
  const needed: AdminPermission =
    key === "theme_overrides" || key === "user_themes" ? "themes"
    : key === "update_override" ? "updates"
    : "texts";
  const principal = await requirePermission(req, needed);
  if (!CONFIG_KEYS.has(key))
    return json(res, 400, { error: "Unknown config key. Allowed: " + [...CONFIG_KEYS].join(", ") });
  const value = body.value;
  if (typeof value !== "object" || value === null || Array.isArray(value))
    return json(res, 400, { error: "Config value must be a JSON object." });
  await db()`
    INSERT INTO artify_admin_config (key, value, updated_at, updated_by)
    VALUES (${key}, ${JSON.stringify(value)}, now(), ${principal.email ?? "admin-token"})
    ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now(), updated_by = EXCLUDED.updated_by
  `;
  await audit(ipOf(req), null, "config-set", key);
  return json(res, 200, { message: "Config published. Every app picks it up on the next launch/config refresh." });
}

const ALL_CONFIG_KEYS = ["theme_overrides", "announcement", "update_override", "user_themes", "text_overrides", "custom_texts"];

// Self-service: the signed-in user sees the devices their account is used on
// (device model, OS, app version, coarse city/state/country, last seen).
async function myDevices(req: VercelRequest, res: VercelResponse) {
  await ensureSecurityColumns();
  const user = await authenticatedUser(req);
  const rows = await db()`SELECT session_id, device, os_version, app_version, country, region, city, last_seen FROM artify_devices WHERE user_email = ${user.email} ORDER BY last_seen DESC LIMIT 12`;
  return json(res, 200, { devices: rows });
}

// Self-service "sign out everywhere": bumps sessions_revoked_at so every
// phone holding this account's token signs out on its next check. The
// current device clears locally at once; the response is the new token
// session boundary.
async function revokeOwnSessions(req: VercelRequest, res: VercelResponse) {
  await ensureSecurityColumns();
  const user = await authenticatedUser(req);
  await db()`UPDATE artify_users SET sessions_revoked_at = now() WHERE id = ${user.id}`;
  await audit(ipOf(req), user.id, "sessions-revoked", "self-service");
  return json(res, 200, { message: "Signed out everywhere." });
}

// Authenticated variant: the app fetches this when signed in so a per-user
// theme (user_themes[email]) can override the global one for that account.
async function configForMe(req: VercelRequest, res: VercelResponse) {
  await ensureSecurityColumns();
  const user = await authenticatedUser(req);
  const rows = await db()`SELECT key, value FROM artify_admin_config WHERE key = ANY(${ALL_CONFIG_KEYS})`;
  const config: Record<string, unknown> = {};
  for (const row of rows as unknown as Array<{ key: string; value: Record<string, unknown> }>) {
    if (row.key === "user_themes") {
      // Case-insensitive match: admins publish by the email shown in the
      // users list, which may differ in casing from the signed-in email.
      const email = String(user.email ?? "").toLowerCase();
      const direct = row.value[email];
      const fallback = Object.entries(row.value).find(([k]) => k.toLowerCase() === email)?.[1];
      const personal = direct ?? fallback;
      if (personal && typeof personal === "object") config.user_theme = personal;
    } else {
      config[row.key] = row.value;
    }
  }
  return json(res, 200, config);
}

// Admin: every known device for an account, with coarse location (country +
// region/city from Vercel geo headers) and last-seen time. Never exact coords.
async function adminDevices(req: VercelRequest, res: VercelResponse) {
  await requirePermission(req, "users");
  await ensureSecurityColumns();
  const email = normalEmail(req.query.email);
  if (!validEmail(email)) return json(res, 400, { error: "Provide ?email=." });
  const rows = await db()`SELECT session_id, device, os_version, app_version, country, region, city, last_seen FROM artify_devices WHERE user_email = ${email} ORDER BY last_seen DESC LIMIT 12`;
  return json(res, 200, { devices: rows });
}

// Admin: sign an account out of every phone immediately. Existing session
// tokens fail on the very next authenticated call.
async function adminRevokeSessions(req: VercelRequest, res: VercelResponse) {
  await requirePermission(req, "users");
  await ensureSecurityColumns();
  const body = (req.body ?? {}) as { email?: unknown; user_id?: unknown };
  const email = normalEmail(body.email);
  const userId = typeof body.user_id === "string" ? body.user_id.trim() : "";
  if (!validEmail(email) && !userId)
    return json(res, 400, { error: "Provide an email or user_id." });
  const rows = userId
    ? await db()`UPDATE artify_users SET sessions_revoked_at = now() WHERE id = ${userId} RETURNING id, email`
    : await db()`UPDATE artify_users SET sessions_revoked_at = now() WHERE email = ${email} RETURNING id, email`;
  if (!rows.length) return json(res, 404, { error: "No such user." });
  await audit(ipOf(req), (rows[0] as { id: string }).id, "sessions-revoked", null);
  return json(res, 200, { message: "All sessions signed out. The app signs out on its next check." });
}

// ---- Daily YouTube Music tracker -------------------------------------------
// The GitHub Actions music-tracker workflow scrapes YouTube's music section
// once a day (chart of the most popular music videos per region, enriched
// with yt-dlp) and POSTs the batch here. The app then reads the catalog and
// streams every tracked song through its normal YouTube Music pipeline.

let trackedSongsTableReady = false;
async function ensureTrackedSongsTable() {
  if (trackedSongsTableReady) return;
  await db()`CREATE TABLE IF NOT EXISTS tracked_songs (
    video_id TEXT PRIMARY KEY,
    title TEXT NOT NULL,
    artist TEXT,
    album TEXT,
    duration_ms INTEGER,
    thumbnail_url TEXT,
    source TEXT NOT NULL DEFAULT 'yt_music_chart',
    chart_rank INTEGER,
    region TEXT,
    published_at TIMESTAMPTZ,
    first_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT now()
  )`;
  trackedSongsTableReady = true;
}

async function trackerIngest(req: VercelRequest, res: VercelResponse) {
  await requirePermission(req, "updates");
  await ensureTrackedSongsTable();
  const body = typeof req.body === "string" ? JSON.parse(req.body || "{}") : (req.body ?? {});
  const tracks = Array.isArray(body.tracks) ? body.tracks : [];
  if (tracks.length === 0) return json(res, 400, { error: "tracks[] is empty." });
  if (tracks.length > 500) return json(res, 413, { error: "tracks[] too large (max 500)." });
  const sql = db();
  let saved = 0;
  for (const t of tracks as Array<Record<string, unknown>>) {
    const videoId = typeof t.videoId === "string" ? t.videoId.trim() : "";
    const title = typeof t.title === "string" ? t.title.trim() : "";
    if (!/^[A-Za-z0-9_-]{6,20}$/.test(videoId) || !title) continue;
    const artist = typeof t.artist === "string" ? t.artist.trim() : null;
    const album = typeof t.album === "string" ? t.album.trim() : null;
    const durationMs = Number.isFinite(t.durationMs) ? Math.round(Number(t.durationMs)) : null;
    const thumbnailUrl = typeof t.thumbnailUrl === "string" && t.thumbnailUrl.startsWith("https://") ? t.thumbnailUrl : null;
    const source = typeof t.source === "string" ? t.source.slice(0, 40) : "yt_music_chart";
    const chartRank = Number.isFinite(t.chartRank) ? Math.round(Number(t.chartRank)) : null;
    const region = typeof t.region === "string" ? t.region.slice(0, 8) : null;
    const publishedAt = typeof t.publishedAt === "string" && t.publishedAt ? t.publishedAt : null;
    await sql`INSERT INTO tracked_songs (video_id, title, artist, album, duration_ms, thumbnail_url, source, chart_rank, region, published_at)
      VALUES (${videoId}, ${title}, ${artist}, ${album}, ${durationMs}, ${thumbnailUrl}, ${source}, ${chartRank}, ${region}, ${publishedAt})
      ON CONFLICT (video_id) DO UPDATE SET
        title = EXCLUDED.title,
        artist = COALESCE(EXCLUDED.artist, tracked_songs.artist),
        album = COALESCE(EXCLUDED.album, tracked_songs.album),
        duration_ms = COALESCE(EXCLUDED.duration_ms, tracked_songs.duration_ms),
        thumbnail_url = COALESCE(EXCLUDED.thumbnail_url, tracked_songs.thumbnail_url),
        chart_rank = EXCLUDED.chart_rank,
        region = COALESCE(EXCLUDED.region, tracked_songs.region),
        last_seen_at = now()`;
    saved++;
  }
  await db()`INSERT INTO artify_admin_config (key, value) VALUES ('tracker_last_run', ${JSON.stringify({ at: new Date().toISOString(), saved })})
    ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value`;
  return json(res, 200, { ok: true, saved });
}

// ---- "New on Artify" catalog (from the daily yt-dlp ingest) ----------------
// The daily ingest workflow (artify-daily-ingest.yml) commits
// website/public/catalog/new-songs.json to this repo. Vercel's *.vercel.app
// domain is SSO-protected by default, so the app cannot fetch the file from
// there — instead the catalog is read from public GitHub raw and served
// through the API below (tracker/songs), which the app already calls.
const NEW_SONGS_RAW_URL =
  "https://raw.githubusercontent.com/aaravgyt782013-netizen/Artify-1/main/website/public/catalog/new-songs.json";

let catalogCache: { at: number; items: Array<Record<string, unknown>> } | null = null;

async function catalogItems(): Promise<Array<Record<string, unknown>>> {
  if (catalogCache && Date.now() - catalogCache.at < 10 * 60 * 1000) return catalogCache.items;
  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 6000);
    const response = await fetch(NEW_SONGS_RAW_URL, {
      signal: controller.signal,
      headers: { "User-Agent": "artify-auth-api", Accept: "application/json" },
    });
    clearTimeout(timer);
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    const payload: unknown = await response.json();
    const items = (payload as { items?: unknown }).items;
    const list = Array.isArray(items) ? (items as Array<Record<string, unknown>>) : [];
    catalogCache = { at: Date.now(), items: list };
    return list;
  } catch {
    return catalogCache?.items ?? [];
  }
}

async function trackerSongs(req: VercelRequest, res: VercelResponse) {
  await ensureTrackedSongsTable();
  const limitRaw = Number(req.query.limit ?? 150);
  const limit = Math.min(Math.max(Number.isFinite(limitRaw) ? limitRaw : 150, 1), 300);
  const after = typeof req.query.after === "string" ? req.query.after : null;
  const sql = db();
  const rows = (after
    ? await sql`SELECT video_id, title, artist, album, duration_ms, thumbnail_url, source, chart_rank, region, first_seen_at
        FROM tracked_songs WHERE first_seen_at > ${after}::timestamptz ORDER BY first_seen_at DESC, chart_rank ASC LIMIT ${limit}`
    : await sql`SELECT video_id, title, artist, album, duration_ms, thumbnail_url, source, chart_rank, region, first_seen_at
        FROM tracked_songs ORDER BY first_seen_at DESC, chart_rank ASC LIMIT ${limit}`) as unknown as Array<Record<string, unknown>>;
  const mapRow = (r: Record<string, unknown>) => ({
    videoId: r.video_id,
    title: r.title,
    artist: r.artist ?? "",
    album: r.album ?? null,
    durationMs: r.duration_ms ?? null,
    thumbnailUrl: r.thumbnail_url ?? null,
    source: r.source,
    chartRank: r.chart_rank ?? null,
    region: r.region ?? null,
    firstSeenAt: r.first_seen_at,
  });
  const tracks = rows.map(mapRow);
  if (tracks.length < limit) {
    const seenIds = new Set(tracks.map((t) => String(t.videoId)));
    const items = await catalogItems();
    for (const item of items) {
      if (tracks.length >= limit) break;
      const videoId = typeof item.id === "string" ? item.id.trim() : "";
      const title = typeof item.title === "string" ? item.title.trim() : "";
      if (!videoId || !title || seenIds.has(videoId)) continue;
      seenIds.add(videoId);
      tracks.push({
        videoId,
        title,
        artist: typeof item.artist === "string" ? item.artist : "",
        album: null,
        durationMs:
          typeof item.duration_seconds === "number" && item.duration_seconds > 0
            ? Math.round(item.duration_seconds * 1000)
            : null,
        thumbnailUrl: typeof item.artwork === "string" && item.artwork.startsWith("https://") ? item.artwork : null,
        source: "yt_catalog",
        chartRank: null,
        region: null,
        firstSeenAt: typeof item.added_at === "string" ? item.added_at : null,
      });
    }
  }
  return json(res, 200, { tracks });
}

// Artist roster from the daily yt-dlp ingest (catalog/artists.json): every
// artist the tracker recorded, with avatar + song count. A new upload by a
// new artist adds a new entry here automatically.
async function trackerArtists(req: VercelRequest, res: VercelResponse) {
  const items = await catalogItems();
  const slugToMeta = new Map<string, { avatar: unknown; song_count: number; last_added: unknown }>();
  for (const item of items) {
    const source = typeof item.source === "string" ? item.source : "";
    const artist = typeof item.artist === "string" ? item.artist : "";
    if (!artist) continue;
    const slug = `${artist.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "").slice(0, 48) || "artist"}`;
    const meta = slugToMeta.get(slug);
    if (meta) {
      meta.song_count += 1;
    } else {
      slugToMeta.set(slug, { avatar: item.artwork ?? null, song_count: 1, last_added: item.added_at ?? null });
    }
    void source;
  }
  // The authoritative roster (with real channel avatars + full counts) lives
  // in catalog/artists.json; fetch it the same way catalogItems fetches
  // new-songs.json.
  let roster: Array<Record<string, unknown>> = [];
  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 6000);
    const response = await fetch(
      NEW_SONGS_RAW_URL.replace("new-songs.json", "artists.json"),
      { signal: controller.signal, headers: { "User-Agent": "artify-auth-api", Accept: "application/json" } },
    );
    clearTimeout(timer);
    if (response.ok) {
      const payload: unknown = await response.json();
      const artists = (payload as { artists?: unknown }).artists;
      if (Array.isArray(artists)) roster = artists as Array<Record<string, unknown>>;
    }
  } catch {
    // fall through to the songs-derived approximation
  }
  const artists =
    roster.length > 0
      ? roster
      : Array.from(slugToMeta.entries()).map(([slug, meta]) => ({
          slug,
          name: slug,
          avatar: meta.avatar,
          song_count: meta.song_count,
          last_added: meta.last_added,
        }));
  return json(res, 200, { artists });
}

// ---- Admin APK hosting ------------------------------------------------------
// The admin panel uploads the release APK directly (no external file host).
// A 35-40 MB APK cannot arrive as one request: buffering it whole OOMs the
// Render free instance (proxy answers 502) and a single ~50 MB base64 row
// exceeds what the database driver accepts. So the upload is CHUNKED:
//   1. POST auth/admin/apk/init     -> creates an upload session
//   2. POST auth/admin/apk/chunk    -> one 256 KB piece per request (with retries)
//   3. POST auth/admin/apk/finalize -> reassembles, hashes, keeps 2 newest
//   4. GET  auth/admin/apk/{id}     -> streams the assembled APK for install
// Chunks are stored as base64 TEXT rows - small, unambiguous, and assembled
// server-side so no request ever carries more than a quarter-megabyte.

let apkBlobsTableReady = false;
async function ensureApkBlobsTable() {
  if (apkBlobsTableReady) return;
  const sql = db();
  await sql`CREATE TABLE IF NOT EXISTS artify_apk_uploads (
    id TEXT PRIMARY KEY,
    filename TEXT NOT NULL,
    size_bytes BIGINT NOT NULL,
    chunk_size INTEGER NOT NULL,
    chunk_count INTEGER NOT NULL,
    complete BOOLEAN NOT NULL DEFAULT false,
    sha256 TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
  )`;
  await sql`CREATE TABLE IF NOT EXISTS artify_apk_chunks (
    upload_id TEXT NOT NULL,
    idx INTEGER NOT NULL,
    data_base64 TEXT NOT NULL,
    PRIMARY KEY (upload_id, idx)
  )`;
  apkBlobsTableReady = true;
}

const APK_MAX_BYTES = 90 * 1024 * 1024;
// 64 KB per request: small enough that no proxy, load balancer, or captive
// portal in the wild can reject the body as "payload too large".
const APK_UPLOAD_CHUNK_BYTES = 512 * 1024;

function apkFilenameFrom(headerValue: unknown): string {
  return (
    String(headerValue ?? "update.apk")
      .replace(/[^\w.\- ]/g, "_")
      .trim()
      .slice(0, 120) || "update.apk"
  );
}

function apkDownloadUrl(req: VercelRequest, id: string): string {
  const host = String(req.headers.host ?? "artify-auth-api.onrender.com");
  return `https://${host}/api/auth/admin/apk/${id}`;
}

async function adminApkUploadInit(req: VercelRequest, res: VercelResponse) {
  await requirePermission(req, "updates");
  await ensureApkBlobsTable();
  const body = typeof req.body === "string" ? JSON.parse(req.body || "{}") : ((req.body ?? {}) as Record<string, unknown>);
  const size = Math.round(Number(body.size ?? 0));
  if (!Number.isFinite(size) || size <= 0) return json(res, 400, { error: "size is required." });
  if (size > APK_MAX_BYTES) return json(res, 413, { error: "APK too large (max 90 MB)." });
  const filename = apkFilenameFrom(body.filename);
  const chunkSize = APK_UPLOAD_CHUNK_BYTES;
  const chunkCount = Math.ceil(size / chunkSize);
  const id = randomUUID();
  const sql = db();
  // Drop abandoned sessions (never finalized) older than a day.
  await sql`DELETE FROM artify_apk_chunks WHERE upload_id IN (SELECT id FROM artify_apk_uploads WHERE complete = false AND created_at < now() - interval '1 day')`;
  await sql`DELETE FROM artify_apk_uploads WHERE complete = false AND created_at < now() - interval '1 day'`;
  await sql`INSERT INTO artify_apk_uploads (id, filename, size_bytes, chunk_size, chunk_count)
    VALUES (${id}, ${filename}, ${size}, ${chunkSize}, ${chunkCount})`;
  return json(res, 200, { id, chunkSize, chunkCount });
}

async function adminApkUploadChunk(req: VercelRequest, res: VercelResponse) {
  await requirePermission(req, "updates");
  await ensureApkBlobsTable();
  const id = String(req.query.id ?? "");
  const index = Math.round(Number(req.query.index ?? -1));
  if (!/^[0-9a-fA-F-]{10,40}$/.test(id)) return json(res, 400, { error: "Bad upload id." });
  const sql = db();
  const sessions = (await sql`SELECT size_bytes, chunk_size, chunk_count, complete FROM artify_apk_uploads WHERE id = ${id} LIMIT 1`) as unknown as Array<{ size_bytes: number; chunk_size: number; chunk_count: number; complete: boolean }>;
  const session = sessions[0];
  if (!session) return json(res, 404, { error: "Upload session not found (expired). Start again." });
  if (session.complete) return json(res, 409, { error: "Upload already finalized." });
  // Tolerant index bound: accept any chunk size the client chose (older app
  // builds sent 64 KB, current ones 512 KB) — finalize assembles whatever
  // arrived, in order.
  const maxIndex = Math.ceil(session.size_bytes / (64 * 1024)) + 8;
  if (!Number.isInteger(index) || index < 0 || index > maxIndex)
    return json(res, 400, { error: `index out of range (max ${maxIndex}).` });
  const raw = req.body as unknown;
  let data: Buffer | null = null;
  if (Buffer.isBuffer(raw)) data = raw;
  else if (typeof raw === "string" && raw.length > 0) data = Buffer.from(raw, "base64");
  if (!data || data.length === 0) return json(res, 400, { error: "Empty chunk. Send application/octet-stream." });
  if (data.length > 768 * 1024 + 128 * 1024)
    return json(res, 413, { error: "Chunk too large (max 768 KB)." });
  await sql`INSERT INTO artify_apk_chunks (upload_id, idx, data_base64)
    VALUES (${id}, ${index}, ${data.toString("base64")})
    ON CONFLICT (upload_id, idx) DO UPDATE SET data_base64 = EXCLUDED.data_base64`;
  return json(res, 200, { ok: true, index, received: true });
}

async function adminApkUploadFinalize(req: VercelRequest, res: VercelResponse) {
  await requirePermission(req, "updates");
  await ensureApkBlobsTable();
  const body = typeof req.body === "string" ? JSON.parse(req.body || "{}") : ((req.body ?? {}) as Record<string, unknown>);
  const id = String(body.id ?? "");
  if (!/^[0-9a-fA-F-]{10,40}$/.test(id)) return json(res, 400, { error: "Bad upload id." });
  const sql = db();
  const sessions = (await sql`SELECT filename, size_bytes, chunk_count, complete FROM artify_apk_uploads WHERE id = ${id} LIMIT 1`) as unknown as Array<{ filename: string; size_bytes: number; chunk_count: number; complete: boolean }>;
  const session = sessions[0];
  if (!session) return json(res, 404, { error: "Upload session not found." });
  if (session.complete) {
    const rowsFinal = (await sql`SELECT sha256 FROM artify_apk_uploads WHERE id = ${id}`) as unknown as Array<{ sha256: string }>;
    return json(res, 200, { url: apkDownloadUrl(req, id), sha256: rowsFinal[0]?.sha256 ?? "", size: session.size_bytes, filename: session.filename });
  }
  const counts = (await sql`SELECT COUNT(*)::int AS n FROM artify_apk_chunks WHERE upload_id = ${id}`) as unknown as Array<{ n: number }>;
  const storedChunks = counts[0].n;
  if (storedChunks === 0)
    return json(res, 400, { error: "Upload incomplete: no chunks received. Send the pieces first." });
  // Assemble whatever arrived, in index order (client chunk size may differ
  // from the session default — old builds sent 64 KB, new ones 512 KB).
  const hash = createHash("sha256");
  const PAGE = 8; // 8 chunks per query keeps memory flat regardless of chunk size.
  let assembled = 0;
  for (let start = 0; start < storedChunks; start += PAGE) {
    const end = start + PAGE - 1;
    const rows = (await sql`SELECT idx, data_base64 FROM artify_apk_chunks WHERE upload_id = ${id} ORDER BY idx LIMIT ${PAGE} OFFSET ${start}`) as unknown as Array<{ idx: number; data_base64: string }>;
    for (const row of rows) {
      hash.update(Buffer.from(row.data_base64, "base64"));
      assembled++;
    }
  }
  const sha256 = hash.digest("hex");
  await sql`UPDATE artify_apk_uploads SET complete = true, sha256 = ${sha256}, chunk_count = ${storedChunks} WHERE id = ${id}`;
  // Keep only the two newest completed uploads (each is a full APK).
  await sql`DELETE FROM artify_apk_chunks WHERE upload_id IN (SELECT id FROM artify_apk_uploads WHERE complete = true AND id NOT IN (SELECT id FROM artify_apk_uploads WHERE complete = true ORDER BY created_at DESC LIMIT 2))`;
  await sql`DELETE FROM artify_apk_uploads WHERE complete = true AND id NOT IN (SELECT id FROM artify_apk_uploads WHERE complete = true ORDER BY created_at DESC LIMIT 2)`;
  await audit(ipOf(req), null, "apk-upload", session.filename);
  return json(res, 200, { url: apkDownloadUrl(req, id), sha256, size: session.size_bytes, filename: session.filename });
}

async function serveApkBlob(req: VercelRequest, res: VercelResponse, id: string) {
  await ensureApkBlobsTable();
  if (!/^[0-9a-fA-F-]{10,40}$/.test(id)) return json(res, 400, { error: "Bad APK id." });
  const sql = db();
  const sessions = (await sql`SELECT filename, size_bytes, chunk_count, complete FROM artify_apk_uploads WHERE id = ${id} AND complete = true LIMIT 1`) as unknown as Array<{ filename: string; size_bytes: number; chunk_count: number }>;
  const session = sessions[0];
  if (!session) return json(res, 404, { error: "APK not found (expired or replaced by a newer upload)." });
  res.status(200);
  res.setHeader("Content-Type", "application/vnd.android.package-archive");
  res.setHeader("Content-Length", String(session.size_bytes));
  res.setHeader("Content-Disposition", `attachment; filename="${session.filename.replace(/"/g, "")}"`);
  res.setHeader("Cache-Control", "public, max-age=604800");
  // Stream chunk pages so memory stays flat even for 90 MB files.
  const PAGE = 16;
  for (let start = 0; start < session.chunk_count; start += PAGE) {
    const end = Math.min(session.chunk_count, start + PAGE) - 1;
    const rows = (await sql`SELECT data_base64 FROM artify_apk_chunks WHERE upload_id = ${id} AND idx BETWEEN ${start} AND ${end} ORDER BY idx`) as unknown as Array<{ data_base64: string }>;
    for (const row of rows) res.write(Buffer.from(row.data_base64, "base64"));
  }
  return res.end();
}

// ---- Account data sync (Spotify-like) --------------------------------------
// The app stores its playlists (including Liked Songs), display name and
// appearance settings as ONE JSON document per account. On login the app
// pulls it; on every local change it pushes (debounced). Uninstalling or
// switching phones no longer loses data: it lives with the account.

let userDataTableReady = false;
async function ensureUserDataTable() {
  if (userDataTableReady) return;
  await db()`CREATE TABLE IF NOT EXISTS artify_user_data (
    user_id TEXT PRIMARY KEY,
    data TEXT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
  )`;
  userDataTableReady = true;
}

const USER_DATA_MAX_BYTES = 4 * 1024 * 1024;

async function userDataGet(req: VercelRequest, res: VercelResponse) {
  await ensureUserDataTable();
  const user = await authenticatedUser(req);
  const rows = (await db()`SELECT data, updated_at FROM artify_user_data WHERE user_id = ${user.id} LIMIT 1`) as unknown as Array<{ data: string; updated_at: string }>;
  const row = rows[0];
  if (!row) return json(res, 200, { data: null, updatedAt: null });
  let parsed: unknown = null;
  try { parsed = JSON.parse(row.data); } catch { parsed = null; }
  return json(res, 200, { data: parsed, updatedAt: row.updated_at });
}

async function userDataPut(req: VercelRequest, res: VercelResponse) {
  await ensureUserDataTable();
  const user = await authenticatedUser(req);
  const body = typeof req.body === "string" ? JSON.parse(req.body || "{}") : ((req.body ?? {}) as Record<string, unknown>);
  const payload = body.data;
  if (typeof payload !== "object" || payload === null || Array.isArray(payload))
    return json(res, 400, { error: "data must be a JSON object." });
  const serialized = JSON.stringify(payload);
  if (serialized.length > USER_DATA_MAX_BYTES)
    return json(res, 413, { error: "Account data too large (max 4 MB)." });
  await db()`INSERT INTO artify_user_data (user_id, data, updated_at)
    VALUES (${user.id}, ${serialized}, now())
    ON CONFLICT (user_id) DO UPDATE SET data = EXCLUDED.data, updated_at = now()`;
  return json(res, 200, { ok: true, updatedAt: new Date().toISOString() });
}

// Public, read-only: the app fetches this on launch to apply admin-published
// configuration (theme colors, announcement, update override). Returns only
// the three published keys, never admin metadata.
async function publicAppConfig(req: VercelRequest, res: VercelResponse) {
  await ensureSecurityColumns();
  const rows = await db()`SELECT key, value FROM artify_admin_config WHERE key = ANY(${["theme_overrides", "announcement", "update_override"]})`;
  const config: Record<string, unknown> = {};
  for (const row of rows as unknown as Array<{ key: string; value: unknown }>) config[row.key] = row.value;
  return json(res, 200, config);
}

async function analyticsHeartbeat(req: VercelRequest, res: VercelResponse) {
  await ensureSecurityColumns();
  const body = (req.body ?? {}) as {
    session_id?: unknown;
    playing?: unknown;
    version?: unknown;
    user_email?: unknown;
    device?: unknown;
    os_version?: unknown;
  };
  const sessionId = typeof body.session_id === "string" ? body.session_id.trim() : "";
  if (sessionId.length < 8 || sessionId.length > 64)
    return json(res, 400, { error: "Invalid session id." });
  const playing = body.playing === true;
  const version = typeof body.version === "string" ? body.version.slice(0, 40) : null;
  const email = normalEmail(body.user_email);
  const userEmail = validEmail(email) ? email : null;
  const device = typeof body.device === "string" ? body.device.slice(0, 80) : null;
  const osVersion = typeof body.os_version === "string" ? body.os_version.slice(0, 30) : null;
  // Coarse location only: country + region/city codes from Vercel geo headers.
  const geo = (name: string, max: number) => {
    const value = req.headers[name];
    const raw = Array.isArray(value) ? value[0] : value;
    if (!raw) return null;
    try { return decodeURIComponent(String(raw)).slice(0, max); } catch { return String(raw).slice(0, max); }
  };
  const country = geo("x-vercel-ip-country", 8);
  const region = geo("x-vercel-ip-country-region", 16);
  const city = geo("x-vercel-ip-city", 60);
  await db()`
    INSERT INTO artify_heartbeats (session_id, playing, version, ip, seen_at)
    VALUES (${sessionId}, ${playing}, ${version}, ${ipOf(req)}, now())
    ON CONFLICT (session_id) DO UPDATE SET playing = EXCLUDED.playing, version = EXCLUDED.version, seen_at = now()
  `;
  await db()`
    INSERT INTO artify_devices (session_id, user_email, device, os_version, app_version, country, region, city, last_seen)
    VALUES (${sessionId}, ${userEmail}, ${device}, ${osVersion}, ${version}, ${country}, ${region}, ${city}, now())
    ON CONFLICT (session_id) DO UPDATE SET
      user_email = EXCLUDED.user_email, device = EXCLUDED.device, os_version = EXCLUDED.os_version,
      app_version = EXCLUDED.app_version, country = EXCLUDED.country, region = EXCLUDED.region,
      city = EXCLUDED.city, last_seen = now()
  `;
  return json(res, 200, { ok: true });
}

async function adminAudit(req: VercelRequest, res: VercelResponse) {
  await requirePermission(req, "users");
  await ensureSecurityColumns();
  const limitRaw = Number(req.query.limit ?? 50);
  const limit = Number.isFinite(limitRaw) ? Math.min(Math.max(Math.trunc(limitRaw), 1), 100) : 50;
  const rows = await db()`SELECT id, created_at, ip, user_id, action, details FROM artify_audit_log ORDER BY created_at DESC LIMIT ${limit}`;
  return json(res, 200, { events: rows });
}

async function emailRegister(req: VercelRequest, res: VercelResponse) {
  const email = normalEmail(req.body?.email);
  const password = req.body?.password;
  if (!validEmail(email) || typeof password !== "string" || password.length < 10 || password.length > 128)
    return json(res, 400, { error: "Enter a valid email and a password of at least 10 characters." });
  if (!(await rateLimit(`register:${sha(email)}:${ipOf(req)}`, 4, 30)))
    return json(res, 429, { error: "Too many attempts. Please try again later." });
  const sql = db();
  const existing = await sql`SELECT id FROM artify_users WHERE email = ${email} LIMIT 1`;
  if (existing.length) return json(res, 409, { error: "An Aaravune account already exists for this email. Please log in." });
  const passwordHash = await bcrypt.hash(password, 12);
  const code = String(randomInt(100000, 1000000));
  await sql`
    INSERT INTO artify_email_verifications (email, password_hash, code_hash, expires_at, attempts)
    VALUES (${email}, ${passwordHash}, ${codeHash(code)}, now() + interval '10 minutes', 0)
    ON CONFLICT (email) DO UPDATE SET
      password_hash = EXCLUDED.password_hash,
      code_hash = EXCLUDED.code_hash,
      expires_at = EXCLUDED.expires_at,
      attempts = 0,
      created_at = now()
  `;
  try {
    await sendVerification(email, code);
  } catch (error) {
    await sql`DELETE FROM artify_email_verifications WHERE email = ${email}`;
    // Translate delivery failures into specific, actionable messages the app
    // can show verbatim instead of the generic 500 text.
    const raw = error instanceof Error ? error.message : "";
    const prefix = "RESEND_SEND_FAILED: ";
    const detail = raw.startsWith(prefix) ? raw.slice(prefix.length) : raw;
    if (/Server configuration missing: (RESEND_API_KEY|EMAIL_FROM)/.test(raw))
      return json(res, 503, { error: raw + " — add it in Vercel → artify-auth-api → Settings → Environment Variables, then redeploy." });
    if (/only send testing emails|own email address|account owner|verify (a|your) domain|domain is not/i.test(detail))
      return json(res, 502, {
        error: "Verification email blocked by Resend: " + detail +
          " Until a sending domain is verified (resend.com → Domains), Resend can only deliver to the email that owns the Resend account.",
      });
    return json(res, 502, { error: "Could not send the verification email." + (detail ? " Reason: " + detail : "") });
  }
  return json(res, 200, { message: "Verification code sent. It expires in 10 minutes." });
}

async function emailVerify(req: VercelRequest, res: VercelResponse) {
  const email = normalEmail(req.body?.email);
  const code = typeof req.body?.code === "string" ? req.body.code.trim() : "";
  if (!validEmail(email) || !/^\d{6}$/.test(code)) return json(res, 400, { error: "Enter your email and six-digit code." });
  if (!(await rateLimit(`verify:${sha(email)}:${ipOf(req)}`, 8, 15)))
    return json(res, 429, { error: "Too many verification attempts. Try again later." });
  await ensureProfileColumns();
  const sql = db();
  const rows = await sql`
    UPDATE artify_email_verifications
    SET attempts = attempts + 1
    WHERE email = ${email} AND expires_at > now() AND attempts < 8
    RETURNING password_hash, code_hash
  `;
  const pending = rows[0] as { password_hash: string; code_hash: string } | undefined;
  if (!pending || pending.code_hash !== codeHash(code))
    return json(res, 400, { error: "The code is invalid or expired. Request a new code." });
  const inserted = await sql`
    INSERT INTO artify_users (email, password_hash, email_verified, display_name)
    VALUES (${email}, ${pending.password_hash}, true, ${email.split("@")[0].slice(0, 80)})
    ON CONFLICT (email) DO NOTHING
    RETURNING id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, created_at
  `;
  if (inserted.length) await audit(ipOf(req), (inserted[0] as { id: string }).id, "signup", "email");
  await sql`DELETE FROM artify_email_verifications WHERE email = ${email}`;
  const user = inserted[0] as UserRow | undefined;
  if (!user) return json(res, 409, { error: "An account already exists. Please log in." });
  return json(res, 201, { token: await issueSession(user), user: shapeUser(user) });
}

async function emailLogin(req: VercelRequest, res: VercelResponse) {
  const email = normalEmail(req.body?.email);
  const password = req.body?.password;
  if (!validEmail(email) || typeof password !== "string")
    return json(res, 400, { error: "Enter your email and password." });
  if (!(await rateLimit(`login:${sha(email)}:${ipOf(req)}`, 8, 15)))
    return json(res, 429, { error: "Too many login attempts. Try again later." });
  await ensureProfileColumns();
  if (await failLockActive(ipOf(req)))
    return json(res, 429, { error: "Too many failed sign-in attempts. Try again in 15 minutes." });
  const rows = await db()`SELECT id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, banned_at, ban_reason, created_at FROM artify_users WHERE email = ${email} AND email_verified = true LIMIT 1`;
  const user = rows[0] as UserRow | undefined;
  if (!user?.password_hash || !(await bcrypt.compare(password, user.password_hash))) {
    await registerAuthFailure(ipOf(req));
    return json(res, 401, { error: "Incorrect email or password." });
  }
  if (user.banned_at) return json(res, 403, { error: suspensionMessage(user.ban_reason) });
  return json(res, 200, { token: await issueSession(user), user: shapeUser(user) });
}

async function googleStart(req: VercelRequest, res: VercelResponse) {
  if (!(await rateLimit(`google:${ipOf(req)}`, 12, 15)))
    return json(res, 429, { error: "Too many attempts. Try again later." });
  if (!process.env.GOOGLE_CLIENT_ID)
    return json(res, 503, {
      error: "Google sign-in is not configured yet. Add GOOGLE_CLIENT_ID, GOOGLE_CLIENT_SECRET and GOOGLE_REDIRECT_URI in Vercel \u2192 artify-auth-api \u2192 Settings \u2192 Environment Variables, then redeploy.",
    });
  const state = randomToken(32);
  await db()`INSERT INTO artify_oauth_states (state_hash, expires_at) VALUES (${sha(state)}, now() + interval '10 minutes')`;
  const params = new URLSearchParams({
    client_id: required("GOOGLE_CLIENT_ID"),
    redirect_uri: required("GOOGLE_REDIRECT_URI"),
    response_type: "code",
    scope: "openid email profile",
    state,
    prompt: "select_account",
  });
  return json(res, 200, { authorization_url: `https://accounts.google.com/o/oauth2/v2/auth?${params.toString()}` });
}

type GoogleClaims = {
  aud?: string;
  iss?: string;
  exp?: number | string;
  sub?: string;
  email?: string;
  email_verified?: boolean | string;
  name?: string;
  picture?: string;
};

/** Shared audience/issuer/expiry validation for any Google id_token payload. Responds + returns true on failure. */
function googleClaimsError(res: VercelResponse, claims: GoogleClaims): boolean {
  const issuerOk = claims.iss === "accounts.google.com" || claims.iss === "https://accounts.google.com";
  if (claims.aud !== required("GOOGLE_CLIENT_ID") || !issuerOk) {
    json(res, 401, { error: "Google identity token is not for this app." });
    return true;
  }
  if (!claims.exp || Number(claims.exp) < Date.now() / 1000) {
    json(res, 401, { error: "Google identity token expired." });
    return true;
  }
  return false;
}

/**
 * Finds or creates the Aaravune account for a verified Google identity
 * (shared by the browser callback flow and the native Credential Manager
 * flow). Matching email links to an existing account (e.g. one previously
 * created through Discord); every Google sign-in re-syncs name and picture.
 */
async function upsertGoogleUser(
  claims: GoogleClaims,
  ip: string,
): Promise<{ user?: UserRow; error?: { status: number; body: Record<string, unknown> } }> {
  const email = normalEmail(claims.email);
  // tokeninfo (native flow) reports email_verified as the STRING "true";
  // the decoded callback token carries a real boolean. Accept both.
  const emailVerified = claims.email_verified === true || claims.email_verified === "true";
  if (!claims.sub || !validEmail(email) || !emailVerified)
    return { error: { status: 403, body: { error: "Your Google account must have a verified email address." } } };

  const displayName = (claims.name ?? email.split("@")[0]).slice(0, 80);
  const pictureUrl = typeof claims.picture === "string" && claims.picture.startsWith("https://") ? claims.picture : null;

  const sql = db();
  let users: Array<Record<string, any>> = [];
  try {
    users = await sql`SELECT id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, banned_at, ban_reason, created_at FROM artify_users WHERE google_id = ${claims.sub} LIMIT 1`;
  } catch (dbError) {
    // Transient pool/DDL hiccup: one clean retry before giving up.
    await new Promise((resolve) => setTimeout(resolve, 400));
    users = await sql`SELECT id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, banned_at, ban_reason, created_at FROM artify_users WHERE google_id = ${claims.sub} LIMIT 1`;
  }
  if (users.length && (users[0] as UserRow).banned_at)
    return { error: { status: 403, body: { error: suspensionMessage((users[0] as UserRow).ban_reason) } } };
  if (users.length) {
    users = await sql`
      UPDATE artify_users SET display_name = ${displayName}, picture_url = ${pictureUrl}, updated_at = now()
      WHERE id = ${(users[0] as UserRow).id}
      RETURNING id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, created_at
    `;
  } else {
    const byEmail = await sql`SELECT id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, banned_at, ban_reason, created_at FROM artify_users WHERE email = ${email} LIMIT 1`;
    if (byEmail.length && (byEmail[0] as UserRow).banned_at)
      return { error: { status: 403, body: { error: suspensionMessage((byEmail[0] as UserRow).ban_reason) } } };
    if (byEmail.length) {
      if ((byEmail[0] as UserRow).google_id)
        return { error: { status: 409, body: { error: "This email is already linked to another Google account." } } };
      users = await sql`
        UPDATE artify_users SET google_id = ${claims.sub}, email_verified = true,
          display_name = ${displayName}, picture_url = ${pictureUrl}, updated_at = now()
        WHERE id = ${(byEmail[0] as UserRow).id}
        RETURNING id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, created_at
      `;
    } else {
      await audit(ip, null, "signup", "google");
      // ON CONFLICT: a double-tap or duplicate redirect can create the same
      // email twice milliseconds apart — link the winner instead of crashing.
      users = await sql`
        INSERT INTO artify_users (email, google_id, display_name, picture_url, email_verified)
        VALUES (${email}, ${claims.sub}, ${displayName}, ${pictureUrl}, true)
        ON CONFLICT (email) DO UPDATE SET
          google_id = EXCLUDED.google_id, display_name = EXCLUDED.display_name,
          picture_url = EXCLUDED.picture_url, email_verified = true, updated_at = now()
        WHERE artify_users.google_id IS NULL OR artify_users.google_id = EXCLUDED.google_id
        RETURNING id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, sessions_revoked_at, created_at
      `;
      if (!(users[0] as UserRow))
        return { error: { status: 409, body: { error: "This email already belongs to a different Google account on Aaravune. Sign in with the original Google account." } } };
    }
  }
  return { user: users[0] as UserRow };
}

/**
 * NATIVE Google sign-in (Android Credential Manager / Google ID SDK).
 * The app obtains an id_token on-device and posts it here — NO browser, NO
 * accounts.google.com web redirect, NO onrender.com callback, so browser
 * "Dangerous site" interstitials can never interrupt sign-in again.
 * Client-supplied tokens are verified server-side via Google's tokeninfo.
 */
async function googleNative(req: VercelRequest, res: VercelResponse) {
  if (!(await rateLimit(`google-native:${ipOf(req)}`, 12, 15)))
    return json(res, 429, { error: "Too many attempts. Try again later." });
  const idToken = typeof req.body?.id_token === "string" ? req.body.id_token.trim() : "";
  if (idToken.length < 40 || idToken.length > 4000 || idToken.split(".").length !== 3)
    return json(res, 400, { error: "Invalid Google identity token." });
  await ensureProfileColumns();
  const verifyRes = await fetch("https://oauth2.googleapis.com/tokeninfo?id_token=" + encodeURIComponent(idToken));
  if (!verifyRes.ok)
    return json(res, 401, { error: "Google could not verify this sign-in. Please try again." });
  let claims: GoogleClaims;
  try {
    claims = (await verifyRes.json()) as GoogleClaims;
  } catch {
    return json(res, 401, { error: "Google identity token could not be read. Please try again." });
  }
  if (googleClaimsError(res, claims)) return;
  const upsert = await upsertGoogleUser(claims, ipOf(req));
  if (upsert.error) return json(res, upsert.error.status, upsert.error.body);
  const nativeUser = upsert.user as UserRow;
  return json(res, 200, { token: await issueSession(nativeUser), user: shapeUser(nativeUser) });
}

async function googleCallback(req: VercelRequest, res: VercelResponse) {
  const oauthCode = typeof req.query.code === "string" ? req.query.code : "";
  const state = typeof req.query.state === "string" ? req.query.state : "";
  if (!oauthCode || !state) return json(res, 400, { error: "Missing Google authorization details." });
  if (req.query.error) {
    const reason = String(req.query.error_description ?? req.query.error ?? "authorization was cancelled");
    return json(res, 400, { error: "Google sign-in failed: " + reason });
  }
  await ensureProfileColumns();
  const sql = db();
  const states = await sql`DELETE FROM artify_oauth_states WHERE state_hash = ${sha(state)} AND expires_at > now() RETURNING state_hash`;
  if (!states.length) {
    await registerAuthFailure(ipOf(req));
    return json(res, 400, { error: "Google sign-in expired. Please try again." });
  }

  const tokenResponse = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      code: oauthCode,
      client_id: required("GOOGLE_CLIENT_ID"),
      client_secret: required("GOOGLE_CLIENT_SECRET"),
      redirect_uri: required("GOOGLE_REDIRECT_URI"),
      grant_type: "authorization_code",
    }),
  });
  if (!tokenResponse.ok) {
    const detail = await tokenResponse.text().catch(() => "");
    if (detail.includes("invalid_grant"))
      return json(res, 400, { error: "This Google sign-in link was already used or has expired. Go back to Aaravune and tap Continue with Google again." });
    throw new Error("UPSTREAM: Google rejected the token exchange (" + tokenResponse.status + "). " + detail.slice(0, 200));
  }
  let tokenData: { id_token?: string };
  try {
    tokenData = await tokenResponse.json() as { id_token?: string };
  } catch {
    throw new Error("UPSTREAM: Google returned an unreadable token response (" + tokenResponse.status + "). Please try again.");
  }
  if (!tokenData.id_token) throw new Error("UPSTREAM: Google did not return an identity token for this account.");
  // The id_token comes straight from Google's token endpoint over TLS, so the
  // recommended validation for this flow is audience/issuer/expiry.
  let claims: {
    aud?: string;
    iss?: string;
    exp?: number;
    sub?: string;
    email?: string;
    email_verified?: boolean;
    name?: string;
    picture?: string;
  };
  try {
    claims = JSON.parse(Buffer.from(tokenData.id_token.split(".")[1] ?? "", "base64url").toString("utf8")) as {
    aud?: string;
    iss?: string;
    exp?: number;
    sub?: string;
    email?: string;
    email_verified?: boolean;
    name?: string;
    picture?: string;
  };
  } catch {
    throw new Error("UPSTREAM: Google returned an identity token that could not be read. Please try signing in again.");
  }
  const issuerOk = claims.iss === "accounts.google.com" || claims.iss === "https://accounts.google.com";
  if (claims.aud !== required("GOOGLE_CLIENT_ID") || !issuerOk)
    return json(res, 401, { error: "Google identity token is not for this app." });
  if (!claims.exp || claims.exp < Date.now() / 1000)
    return json(res, 401, { error: "Google identity token expired." });
  const email = normalEmail(claims.email);
  if (!claims.sub || !validEmail(email) || claims.email_verified !== true)
    return json(res, 403, { error: "Your Google account must have a verified email address." });

  const displayName = (claims.name ?? email.split("@")[0]).slice(0, 80);
  const pictureUrl = typeof claims.picture === "string" && claims.picture.startsWith("https://") ? claims.picture : null;

  // Every Google sign-in re-syncs name and picture so the Account tab always
  // reflects the connected Google profile. A matching email links to an
  // existing account (e.g. one previously created through Discord).
  let users: Array<Record<string, any>> = [];
  try {
    users = await sql`SELECT id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, banned_at, ban_reason, created_at FROM artify_users WHERE google_id = ${claims.sub} LIMIT 1`;
  } catch (dbError) {
    // Transient pool/DDL hiccup: one clean retry before giving up.
    await new Promise((resolve) => setTimeout(resolve, 400));
    users = await sql`SELECT id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, banned_at, ban_reason, created_at FROM artify_users WHERE google_id = ${claims.sub} LIMIT 1`;
  }
  if (users.length && (users[0] as UserRow).banned_at)
    return json(res, 403, { error: suspensionMessage((users[0] as UserRow).ban_reason) });
  if (users.length) {
    users = await sql`
      UPDATE artify_users SET display_name = ${displayName}, picture_url = ${pictureUrl}, updated_at = now()
      WHERE id = ${(users[0] as UserRow).id}
      RETURNING id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, created_at
    `;
  } else {
    const byEmail = await sql`SELECT id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, banned_at, ban_reason, created_at FROM artify_users WHERE email = ${email} LIMIT 1`;
    if (byEmail.length && (byEmail[0] as UserRow).banned_at)
      return json(res, 403, { error: suspensionMessage((byEmail[0] as UserRow).ban_reason) });
    if (byEmail.length) {
      if ((byEmail[0] as UserRow).google_id)
        return json(res, 409, { error: "This email is already linked to another Google account." });
      users = await sql`
        UPDATE artify_users SET google_id = ${claims.sub}, email_verified = true,
          display_name = ${displayName}, picture_url = ${pictureUrl}, updated_at = now()
        WHERE id = ${(byEmail[0] as UserRow).id}
        RETURNING id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, created_at
      `;
    } else {
      await audit(ipOf(req), null, "signup", "google");
      // ON CONFLICT: a double-tap or duplicate redirect can create the same
      // email twice milliseconds apart — link the winner instead of crashing.
      users = await sql`
        INSERT INTO artify_users (email, google_id, display_name, picture_url, email_verified)
        VALUES (${email}, ${claims.sub}, ${displayName}, ${pictureUrl}, true)
        ON CONFLICT (email) DO UPDATE SET
          google_id = EXCLUDED.google_id, display_name = EXCLUDED.display_name,
          picture_url = EXCLUDED.picture_url, email_verified = true, updated_at = now()
        WHERE artify_users.google_id IS NULL OR artify_users.google_id = EXCLUDED.google_id
        RETURNING id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, sessions_revoked_at, created_at
      `;
      if (!(users[0] as UserRow))
        return json(res, 409, { error: "This email already belongs to a different Google account on Aaravune. Sign in with the original Google account." });
    }
  }
  const user = users[0] as UserRow;
  const oneTimeCode = randomToken(32);
  await sql`INSERT INTO artify_oauth_codes (code_hash, user_id, expires_at) VALUES (${sha(oneTimeCode)}, ${user.id}, now() + interval '3 minutes')`;
  const deepLink = new URL(required("APP_DEEP_LINK"));
  deepLink.searchParams.set("code", oneTimeCode);
  deepLink.searchParams.set("provider", "google");
  return res.status(302).setHeader("Cache-Control", "no-store").setHeader("Location", deepLink.toString()).end();
}

async function googleExchange(req: VercelRequest, res: VercelResponse) {
  const code = typeof req.body?.code === "string" ? req.body.code : "";
  if (code.length < 20 || code.length > 200) return json(res, 400, { error: "Invalid sign-in code." });
  await ensureProfileColumns();
  const sql = db();
  const rows = await sql`
    DELETE FROM artify_oauth_codes WHERE code_hash = ${sha(code)} AND expires_at > now()
    RETURNING user_id
  `;
  if (!rows.length) {
    await registerAuthFailure(ipOf(req));
    return json(res, 401, { error: "Google sign-in code expired or already used." });
  }
  const users = await sql`SELECT id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, banned_at, ban_reason, created_at FROM artify_users WHERE id = ${rows[0].user_id} LIMIT 1`;
  if (!users.length) return json(res, 401, { error: "Aaravune account not found." });
  const user = users[0] as UserRow;
  if (user.banned_at) return json(res, 403, { error: suspensionMessage(user.ban_reason) });
  return json(res, 200, { token: await issueSession(user), user: shapeUser(user) });
}

async function discordStart(req: VercelRequest, res: VercelResponse) {
  if (!(await rateLimit(`discord:${ipOf(req)}`, 12, 15)))
    return json(res, 429, { error: "Too many attempts. Try again later." });
  const state = randomToken(32);
  await db()`INSERT INTO artify_oauth_states (state_hash, expires_at) VALUES (${sha(state)}, now() + interval '10 minutes')`;
  const params = new URLSearchParams({
    client_id: required("DISCORD_CLIENT_ID"),
    redirect_uri: required("DISCORD_REDIRECT_URI"),
    response_type: "code",
    scope: "identify email",
    state,
    prompt: "consent",
  });
  return json(res, 200, { authorization_url: `https://discord.com/oauth2/authorize?${params.toString()}` });
}

async function discordCallback(req: VercelRequest, res: VercelResponse) {
  const oauthCode = typeof req.query.code === "string" ? req.query.code : "";
  const state = typeof req.query.state === "string" ? req.query.state : "";
  if (!oauthCode || !state) return json(res, 400, { error: "Missing Discord authorization details." });
  await ensureProfileColumns();
  const sql = db();
  const states = await sql`DELETE FROM artify_oauth_states WHERE state_hash = ${sha(state)} AND expires_at > now() RETURNING state_hash`;
  if (!states.length) {
    await registerAuthFailure(ipOf(req));
    return json(res, 400, { error: "Discord sign-in expired. Please try again." });
  }

  const tokenResponse = await fetch("https://discord.com/api/oauth2/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      client_id: required("DISCORD_CLIENT_ID"),
      client_secret: required("DISCORD_CLIENT_SECRET"),
      grant_type: "authorization_code",
      code: oauthCode,
      redirect_uri: required("DISCORD_REDIRECT_URI"),
    }),
  });
  if (!tokenResponse.ok) {
    const detail = await tokenResponse.text().catch(() => "");
    throw new Error("UPSTREAM: Discord rejected the token exchange (" + tokenResponse.status + "). " + detail.slice(0, 200));
  }
  const tokenData = await tokenResponse.json() as { access_token: string };
  // /users/@me for the authorized user includes bio and avatar alongside
  // identity and email, so name, bio and profile picture all come from Discord.
  const profileResponse = await fetch("https://discord.com/api/users/@me", {
    headers: { Authorization: `Bearer ${tokenData.access_token}` },
  });
  if (!profileResponse.ok) throw new Error("UPSTREAM: Could not retrieve the Discord account (" + profileResponse.status + ").");
  const profile = await profileResponse.json() as {
    id: string;
    username: string;
    global_name?: string | null;
    bio?: string | null;
    avatar?: string | null;
    email?: string | null;
    verified?: boolean;
  };
  const email = normalEmail(profile.email);
  if (!profile.verified || !validEmail(email))
    return json(res, 403, { error: "Your Discord account must have a verified email address." });

  const displayName = (profile.global_name || profile.username).slice(0, 80);
  const bio = typeof profile.bio === "string" ? profile.bio.slice(0, 500) : null;
  const pictureUrl = profile.avatar
    ? `https://cdn.discordapp.com/avatars/${profile.id}/${profile.avatar}.${profile.avatar.startsWith("a_") ? "gif" : "png"}?size=256`
    : null;

  // Every Discord sign-in re-syncs name, bio and picture from the provider so
  // the Account tab always reflects the connected Discord profile.
  let users = await sql`SELECT id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, banned_at, ban_reason, created_at FROM artify_users WHERE discord_id = ${profile.id} LIMIT 1`;
  if (users.length && (users[0] as UserRow).banned_at)
    return json(res, 403, { error: suspensionMessage((users[0] as UserRow).ban_reason) });
  if (users.length) {
    users = await sql`
      UPDATE artify_users SET display_name = ${displayName}, bio = ${bio}, picture_url = ${pictureUrl}, updated_at = now()
      WHERE id = ${(users[0] as UserRow).id}
      RETURNING id, email, display_name, bio, picture_url, password_hash, discord_id, created_at
    `;
  } else {
    const byEmail = await sql`SELECT id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, banned_at, ban_reason, created_at FROM artify_users WHERE email = ${email} LIMIT 1`;
    if (byEmail.length && (byEmail[0] as UserRow).banned_at)
      return json(res, 403, { error: suspensionMessage((byEmail[0] as UserRow).ban_reason) });
    if (byEmail.length) {
      if ((byEmail[0] as UserRow).discord_id)
        return json(res, 409, { error: "This email is already linked to another Discord account." });
      users = await sql`
        UPDATE artify_users SET discord_id = ${profile.id}, email_verified = true,
          display_name = ${displayName}, bio = ${bio}, picture_url = ${pictureUrl}, updated_at = now()
        WHERE id = ${(byEmail[0] as UserRow).id}
        RETURNING id, email, display_name, bio, picture_url, password_hash, discord_id, created_at
      `;
    } else {
      await audit(ipOf(req), null, "signup", "discord");
      users = await sql`
        INSERT INTO artify_users (email, discord_id, display_name, bio, picture_url, email_verified)
        VALUES (${email}, ${profile.id}, ${displayName}, ${bio}, ${pictureUrl}, true)
        RETURNING id, email, display_name, bio, picture_url, password_hash, discord_id, created_at
      `;
    }
  }
  const user = users[0] as UserRow;
  const oneTimeCode = randomToken(32);
  await sql`INSERT INTO artify_oauth_codes (code_hash, user_id, expires_at) VALUES (${sha(oneTimeCode)}, ${user.id}, now() + interval '3 minutes')`;
  const deepLink = new URL(required("APP_DEEP_LINK"));
  deepLink.searchParams.set("code", oneTimeCode);
  deepLink.searchParams.set("provider", "discord");
  return res.status(302).setHeader("Cache-Control", "no-store").setHeader("Location", deepLink.toString()).end();
}

async function discordExchange(req: VercelRequest, res: VercelResponse) {
  const code = typeof req.body?.code === "string" ? req.body.code : "";
  if (code.length < 20 || code.length > 200) return json(res, 400, { error: "Invalid sign-in code." });
  await ensureProfileColumns();
  const sql = db();
  const rows = await sql`
    DELETE FROM artify_oauth_codes WHERE code_hash = ${sha(code)} AND expires_at > now()
    RETURNING user_id
  `;
  if (!rows.length) {
    await registerAuthFailure(ipOf(req));
    return json(res, 401, { error: "Discord sign-in code expired or already used." });
  }
  const users = await sql`SELECT id, email, display_name, bio, picture_url, password_hash, discord_id, google_id, banned_at, ban_reason, created_at FROM artify_users WHERE id = ${rows[0].user_id} LIMIT 1`;
  if (!users.length) return json(res, 401, { error: "Aaravune account not found." });
  const user = users[0] as UserRow;
  if (user.banned_at) return json(res, 403, { error: suspensionMessage(user.ban_reason) });
  return json(res, 200, { token: await issueSession(user), user: shapeUser(user) });
}

async function changePassword(req: VercelRequest, res: VercelResponse) {
  await ensureProfileColumns();
  const user = await authenticatedUser(req);
  const current = req.body?.current_password;
  const next = req.body?.new_password;
  if (typeof current !== "string" || typeof next !== "string" || next.length < 10 || next.length > 128)
    return json(res, 400, { error: "Enter your current password and a new password of at least 10 characters." });
  const rows = await db()`SELECT password_hash FROM artify_users WHERE id = ${user.id} LIMIT 1`;
  const hash = (rows[0] as { password_hash: string | null } | undefined)?.password_hash;
  if (!hash)
    return json(res, 400, { error: "This account was created with Discord and has no password to change." });
  if (!(await bcrypt.compare(current, hash))) return json(res, 401, { error: "Current password is incorrect." });
  const newHash = await bcrypt.hash(next, 12);
  await db()`UPDATE artify_users SET password_hash = ${newHash}, updated_at = now() WHERE id = ${user.id}`;
  return json(res, 200, { message: "Password updated." });
}

async function updateProfile(req: VercelRequest, res: VercelResponse) {
  await ensureProfileColumns();
  const user = await authenticatedUser(req);
  if (!(await rateLimit(`profile:${user.id}`, 20, 15)))
    return json(res, 429, { error: "Too many profile updates. Try again later." });
  const sql = db();
  const body = (req.body ?? {}) as {
    display_name?: unknown;
    bio?: unknown;
    picture?: unknown;
  };

  // Merge semantics: fields that are present are replaced; absent fields keep
  // their current value. picture: null clears a custom picture.
  const displayName = typeof body.display_name === "string" ? body.display_name.trim().slice(0, 80) : user.display_name;
  if (typeof body.display_name === "string" && !displayName)
    return json(res, 400, { error: "Name cannot be empty." });
  const bio = typeof body.bio === "string" ? body.bio.trim().slice(0, 500) : user.bio;
  let picture = user.picture_url;
  if (body.picture === null) {
    picture = null;
  } else if (typeof body.picture === "string") {
    const value = body.picture;
    const okImage = /^data:image\/(png|jpeg|jpg|webp);base64,[A-Za-z0-9+/=\s]+$/.test(value);
    if (!okImage || value.length > 400_000)
      return json(res, 400, { error: "Picture must be a base64 PNG, JPEG or WebP image up to about 300KB." });
    picture = value;
  }

  const updated = await sql`
    UPDATE artify_users SET display_name = ${displayName}, bio = ${bio}, picture_url = ${picture}, updated_at = now()
    WHERE id = ${user.id}
    RETURNING id, email, display_name, bio, picture_url, password_hash, discord_id, created_at
  `;
  return json(res, 200, { user: shapeUser(updated[0] as UserRow) });
}

export default async function handler(req: VercelRequest, res: VercelResponse) {
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.setHeader("Referrer-Policy", "no-referrer");
  res.setHeader("Access-Control-Allow-Origin", "*");
  res.setHeader("Access-Control-Allow-Headers", "Authorization, Content-Type");
  res.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
  if (req.method === "OPTIONS") return res.status(204).end();

  const route = (req.url ?? "").split("?")[0].replace(/^\/api\/?/, "");
  try {
    // ---- Anti-abuse guard: runs before every route ----
    // Admin APK upload routes (init/chunk/finalize) carry large binary
    // bodies and are authenticated by the admin token, so they bypass the
    // generic 500 KB body cap and the per-IP rate limit below. Without the
    // bypass, a 512 KB chunk (a Buffer) stringifies to megabytes and every
    // chunk request died with 413 "Payload too large" — the app could never
    // publish an update.
    const apkAdminUpload = route.startsWith("auth/admin/apk/") && req.method === "POST";
    if (route !== "health") {
      await ensureSecurityColumns();
      const ip = ipOf(req);
      const userAgent = String(req.headers["user-agent"] ?? "");
      if (BLOCKED_AGENTS.test(userAgent)) {
        await audit(ip, null, "blocked-agent", userAgent.slice(0, 120));
        return json(res, 403, { error: "Automated attack tools are not allowed." });
      }
      if (!apkAdminUpload) {
        const bodySize = req.body ? JSON.stringify(req.body).length : 0;
        if (bodySize > 500_000) {
          await audit(ip, null, "oversized-payload", String(bodySize));
          return json(res, 413, { error: "Payload too large." });
        }
        if (!(await rateLimit(`ip:${ip}`, 120, 5))) {
          await audit(ip, null, "ip-rate-limited", route);
          return json(res, 429, { error: "Too many requests from this network. Slow down." });
        }
        if (await failLockActive(ip))
          return json(res, 429, { error: "Too many failed sign-in attempts. Try again in 15 minutes." });
      }
    }
    if (route === "health" && req.method === "GET") {
      await db()`SELECT 1`;
      return json(res, 200, { ok: true, service: "aaravune-auth-api" });
    }
    if (route === "auth/email/register" && req.method === "POST") return await emailRegister(req, res);
    if (route === "auth/email/verify" && req.method === "POST") return await emailVerify(req, res);
    if (route === "auth/email/login" && req.method === "POST") return await emailLogin(req, res);
    if (route === "auth/discord/start" && req.method === "GET") return await discordStart(req, res);
    if (route === "auth/discord/callback" && req.method === "GET") return await discordCallback(req, res);
    if (route === "auth/discord/exchange" && req.method === "POST") return await discordExchange(req, res);
    if (route === "auth/google/start" && req.method === "GET") return await googleStart(req, res);
    if (route === "auth/google/callback" && req.method === "GET") return await googleCallback(req, res);
    if (route === "auth/google/exchange" && req.method === "POST") return await googleExchange(req, res);
    if (route === "auth/google/native" && req.method === "POST") return await googleNative(req, res);
    if (route === "auth/password/change" && req.method === "POST") return await changePassword(req, res);
    if (route === "config/app" && req.method === "GET") return await publicAppConfig(req, res);
    if (route === "config/me" && req.method === "GET") return await configForMe(req, res);
    if (route === "auth/admin/devices" && req.method === "GET") return await adminDevices(req, res);
    if (route === "auth/admin/sessions/revoke" && req.method === "POST") return await adminRevokeSessions(req, res);
    if (route === "analytics/heartbeat" && req.method === "POST") return await analyticsHeartbeat(req, res);
    if (route === "auth/admin/stats" && req.method === "GET") return await adminStats(req, res);
    if (route === "auth/admin/users" && req.method === "GET") return await adminUsers(req, res);
    if (route === "auth/admin/config" && req.method === "GET") return await adminConfigGet(req, res);
    if (route === "auth/admin/config/set" && req.method === "POST") return await adminConfigSet(req, res);
    if (route === "auth/admin/ban" && req.method === "POST") return await adminBan(req, res);
    if (route === "auth/admin/unban" && req.method === "POST") return await adminUnban(req, res);
    if (route === "auth/admin/user" && req.method === "GET") return await adminUser(req, res);
    if (route === "auth/admin/audit" && req.method === "GET") return await adminAudit(req, res);
    if (route === "auth/admin/access" && req.method === "GET") return await adminAccessList(req, res);
    if (route === "auth/admin/access/set" && req.method === "POST") return await adminAccessSet(req, res);
    if (route === "auth/admin/access/remove" && req.method === "POST") return await adminAccessRemove(req, res);
    if (route === "auth/admin/access/me" && req.method === "GET") return await adminAccessMe(req, res);
    if (route === "auth/profile/update" && req.method === "POST") return await updateProfile(req, res);
    if (route === "auth/me/devices" && req.method === "GET") return await myDevices(req, res);
    if (route === "auth/sessions/revoke" && req.method === "POST") return await revokeOwnSessions(req, res);
    if (route === "tracker/ingest" && req.method === "POST") return await trackerIngest(req, res);
    if (route === "tracker/songs" && req.method === "GET") return await trackerSongs(req, res);
    if (route === "tracker/artists" && req.method === "GET") return await trackerArtists(req, res);
    if (route === "auth/admin/apk/init" && req.method === "POST") return await adminApkUploadInit(req, res);
    if (route === "auth/admin/apk/chunk" && req.method === "POST") return await adminApkUploadChunk(req, res);
    if (route === "auth/admin/apk/finalize" && req.method === "POST") return await adminApkUploadFinalize(req, res);
    if (route.startsWith("auth/admin/apk/") && req.method === "GET") return await serveApkBlob(req, res, route.slice("auth/admin/apk/".length));
    if (route === "user/data" && req.method === "GET") return await userDataGet(req, res);
    if (route === "user/data" && req.method === "POST") return await userDataPut(req, res);
    if (route === "auth/me" && req.method === "GET") {
      await ensureProfileColumns();
      const user = await authenticatedUser(req);
      return json(res, 200, { user: shapeUser(user) });
    }
    return json(res, 404, { error: "Endpoint not found." });
  } catch (error) {
    if (error instanceof Error && error.message === "UNAUTHORIZED")
      return json(res, 401, { error: "Please sign in again." });
    if (error instanceof Error && error.message === "FORBIDDEN")
      return json(res, 403, { error: "Admin token missing or wrong." });
    if (error instanceof Error && error.message.startsWith("BANNED:"))
      return json(res, 403, { error: suspensionMessage(error.message.slice(7) || null) });
    if (error instanceof Error && error.message.startsWith("UPSTREAM: ")) {
      console.error("Aaravune auth API upstream error:", error.message);
      return json(res, 502, { error: error.message.slice("UPSTREAM: ".length) || "The sign-in provider could not be reached. Please try again." });
    }
    const ref = Math.random().toString(36).slice(2, 8).toUpperCase();
    console.error("Aaravune auth API error [" + ref + "]:", error instanceof Error ? error.message : "unknown",
      error instanceof Error && error.stack ? error.stack.split("\n").slice(0, 4).join(" | ") : "");
    const reason = error instanceof Error ? error.message : String(error);
    console.error("Aaravune auth API error [" + ref + "]:", reason);
    return json(res, 500, {
      error: "Sign-in failed (ref " + ref + "). Reason: " + (reason || "unknown") + " — share this whole message with support.",
      ref,
    });
  }
}
