// Render deployment server for the Aaravune auth API.
//
// Wraps the existing Vercel-style handler (api/[...route].ts) in a plain
// Node HTTP server. The handler routes on req.url minus the leading /api
// and only touches req.method/body/query/headers + a chainable
// res.status()/setHeader()/json()/end() surface — reproduced here.
// Run with: npx tsx render-server.mjs  (tsx resolves the .ts import)
import http from "node:http";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { pathToFileURL } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const mod = await import(pathToFileURL(path.join(here, "api", "[...route].ts")).href);
const handler = mod.default;

const PORT = Number(process.env.PORT || 8080);

async function readBody(req) {
  const ct = String(req.headers["content-type"] || "").toLowerCase();
  if (ct.includes("application/octet-stream")) {
    // Raw binary body (admin APK upload) - pass the Buffer through untouched;
    // converting to a utf8 string would corrupt the bytes.
    const chunks = [];
    for await (const c of req) chunks.push(c);
    if (!chunks.length) return undefined;
    return Buffer.concat(chunks);
  }
  const chunks = [];
  for await (const c of req) chunks.push(c);
  if (!chunks.length) return undefined;
  const raw = Buffer.concat(chunks).toString("utf8");
  if (ct.includes("application/json")) {
    try { return JSON.parse(raw); } catch { return {}; }
  }
  if (ct.includes("application/x-www-form-urlencoded")) {
    return Object.fromEntries(new URLSearchParams(raw));
  }
  return raw;
}

const server = http.createServer(async (req, res) => {
  const setHeader = res.setHeader.bind(res);
  try {
    // VercelResponse-compatible chainable surface
    res.setHeader = (k, v) => { setHeader(k, v); return res; };
    res.status = (code) => { res.statusCode = code; return res; };
    res.json = (body) => {
      setHeader("Content-Type", "application/json; charset=utf-8");
      res.end(JSON.stringify(body));
      return res;
    };
    const u = new URL(req.url ?? "/", "http://localhost");
    req.query = Object.fromEntries(u.searchParams);
    req.body = await readBody(req);
    await handler(req, res);
    if (!res.writableEnded) res.end();
  } catch (err) {
    console.error("render-server error:", err);
    if (!res.writableEnded) {
      res.statusCode = 500;
      setHeader("Content-Type", "application/json; charset=utf-8");
      res.end(JSON.stringify({ error: "Sign-in hit an unexpected server error. Try again." }));
    }
  }
});

server.listen(PORT, "0.0.0.0", () => {
  console.log(`aaravune auth API listening on port ${PORT}`);
});
