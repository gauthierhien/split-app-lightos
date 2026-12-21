/**
 * Relay for the Split LightOS tool (spec section 7.2), copied from Shopping List.
 *
 * It keeps one opaque blob per shared list: the list encrypted on the phone with AES-256-GCM.
 * The relay never sees the key, the list, or anything about its content. Each list lives in
 * its own Durable Object (SQLite storage, Workers Free plan).
 *
 *   GET    /v1/lists/{listId}              -> 200 {rev, blob} | 404
 *   PUT    /v1/lists/{listId}  {blob}      -> 201 {rev} (If-None-Match: *) | 200 {rev} (If-Match: rev)
 *                                          -> 409 {rev, blob} when the rev is stale, so the phone
 *                                             can merge without another request
 *   DELETE /v1/lists/{listId}              -> 204 | 404
 *
 * A deleted list leaves a mark with no content (the hash of its token and the date) for 180
 * days: GET and PUT on it answer 410, even a PUT that would create it again. Stopping a share
 * on one phone ends it on the other one too, and a code that leaked stops working.
 * 404 means the list expired or never existed, and a phone may create it again.
 *
 * Every request carries `Authorization: Bearer <token>`, a token the phones derive from the
 * shared key (HMAC). The relay stores only its SHA-256 hash, set by the request that creates
 * the list. blob is base64 (standard alphabet), at most 64 KiB once decoded.
 */
import { DurableObject } from "cloudflare:workers";
import { EXPIRY_DAYS, MAX_BLOB_BYTES, PER_DAY, PER_MINUTE } from "./limits";

const DAY_MS = 86_400_000;
const LIST_PATH = /^\/v1\/lists\/([A-Za-z0-9_-]{22,64})$/;
const TOKEN = /^[A-Za-z0-9_-]{32,128}$/;
const BASE64 = /^[A-Za-z0-9+/]*={0,2}$/;

function json(status: number, body: unknown, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", "cache-control": "no-store", ...headers },
  });
}

const error = (status: number, message: string, headers: Record<string, string> = {}) =>
  json(status, { error: message }, headers);

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    if (url.pathname === "/" && request.method === "GET") {
      return new Response("Split relay. Expenses are end-to-end encrypted.\n", {
        headers: { "content-type": "text/plain" },
      });
    }
    const match = LIST_PATH.exec(url.pathname);
    if (!match) return error(404, "not found");
    if (!["GET", "PUT", "DELETE"].includes(request.method)) {
      return error(405, "method not allowed", { allow: "GET, PUT, DELETE" });
    }
    const auth = request.headers.get("authorization") ?? "";
    const token = auth.startsWith("Bearer ") ? auth.slice(7).trim() : "";
    if (!TOKEN.test(token)) return error(401, "missing token");
    const stub = env.LISTS.get(env.LISTS.idFromName(match[1]));
    return stub.fetch(request);
  },
} satisfies ExportedHandler<Env>;

/** One shared list. A single row: rev, blob, hash of the token, last write. Or, once deleted, a mark. */
export class SharedList extends DurableObject<Env> {
  private sql: SqlStorage;
  private minute = { start: 0, count: 0 };

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.createTables();
  }

  /** Also after deleteAll(), which drops the tables of a live instance. */
  private createTables(): void {
    this.sql.exec(`CREATE TABLE IF NOT EXISTS list (
      id INTEGER PRIMARY KEY CHECK (id = 1),
      rev INTEGER NOT NULL,
      blob BLOB NOT NULL,
      token_hash TEXT NOT NULL,
      updated_at INTEGER NOT NULL
    )`);
    this.sql.exec(`CREATE TABLE IF NOT EXISTS gone (
      id INTEGER PRIMARY KEY CHECK (id = 1),
      token_hash TEXT NOT NULL,
      deleted_at INTEGER NOT NULL
    )`);
    this.sql.exec(`CREATE TABLE IF NOT EXISTS usage (
      id INTEGER PRIMARY KEY CHECK (id = 1),
      day INTEGER NOT NULL,
      count INTEGER NOT NULL
    )`);
  }

  async fetch(request: Request): Promise<Response> {
    const limited = this.rateLimit();
    if (limited) return limited;

    const token = (request.headers.get("authorization") ?? "").slice(7).trim();
    const hash = await sha256(token);
    const gone = this.gone();
    if (gone) {
      if (!(await sameHash(gone.token_hash, hash))) return error(403, "forbidden");
      return request.method === "DELETE" ? new Response(null, { status: 204 }) : error(410, "sharing was stopped");
    }
    const row = this.row();
    if (row && !(await sameHash(row.token_hash, hash))) return error(403, "forbidden");

    switch (request.method) {
      case "GET":
        return row ? json(200, { rev: row.rev, blob: toBase64(row.blob) }) : error(404, "no such list");
      case "DELETE":
        if (!row) return error(404, "no such list");
        await this.wipe();
        this.sql.exec("INSERT INTO gone (id, token_hash, deleted_at) VALUES (1, ?, ?)", row.token_hash, Date.now());
        await this.ctx.storage.setAlarm(Date.now() + EXPIRY_DAYS * DAY_MS);
        return new Response(null, { status: 204 });
      default:
        return this.put(request, row, hash);
    }
  }

  /** Lists nobody wrote to for 180 days disappear, and so do the marks of deleted lists. */
  async alarm(): Promise<void> {
    const gone = this.gone();
    if (gone) {
      if (Date.now() - gone.deleted_at >= EXPIRY_DAYS * DAY_MS) await this.wipe();
      else await this.ctx.storage.setAlarm(gone.deleted_at + EXPIRY_DAYS * DAY_MS);
      return;
    }
    const row = this.row();
    if (!row || Date.now() - row.updated_at >= EXPIRY_DAYS * DAY_MS) await this.wipe();
    else await this.ctx.storage.setAlarm(row.updated_at + EXPIRY_DAYS * DAY_MS);
  }

  private async put(request: Request, row: Row | null, hash: string): Promise<Response> {
    const ifMatch = request.headers.get("if-match");
    const ifNoneMatch = request.headers.get("if-none-match");
    if (ifMatch === null && ifNoneMatch !== "*") return error(428, "If-Match or If-None-Match: * required");

    const length = Number(request.headers.get("content-length") ?? "0");
    if (length > MAX_BLOB_BYTES * 2) return error(413, "too large");
    const text = await request.text();
    if (text.length > MAX_BLOB_BYTES * 2) return error(413, "too large");
    let blob: Uint8Array;
    try {
      const body = JSON.parse(text) as { blob?: unknown };
      if (typeof body.blob !== "string" || !BASE64.test(body.blob)) throw new Error();
      blob = fromBase64(body.blob);
    } catch {
      return error(400, "body must be {\"blob\": \"<base64>\"}");
    }
    if (blob.byteLength === 0) return error(400, "empty blob");
    if (blob.byteLength > MAX_BLOB_BYTES) return error(413, "too large");

    const stale = () => json(409, { rev: row!.rev, blob: toBase64(row!.blob) });
    if (ifNoneMatch === "*") {
      if (row) return stale();
    } else {
      if (!row) return error(404, "no such list");
      if (ifMatch !== String(row.rev) && ifMatch !== `"${row.rev}"`) return stale();
    }

    const rev = (row?.rev ?? 0) + 1;
    const now = Date.now();
    this.sql.exec(
      `INSERT INTO list (id, rev, blob, token_hash, updated_at) VALUES (1, ?, ?, ?, ?)
       ON CONFLICT(id) DO UPDATE SET rev = excluded.rev, blob = excluded.blob, updated_at = excluded.updated_at`,
      rev, blob, hash, now,
    );
    await this.ctx.storage.setAlarm(now + EXPIRY_DAYS * DAY_MS);
    return json(row ? 200 : 201, { rev });
  }

  private row(): Row | null {
    const rows = this.sql.exec("SELECT rev, blob, token_hash, updated_at FROM list WHERE id = 1").toArray();
    if (rows.length === 0) return null;
    const r = rows[0];
    return {
      rev: r.rev as number,
      blob: new Uint8Array(r.blob as ArrayBuffer),
      token_hash: r.token_hash as string,
      updated_at: r.updated_at as number,
    };
  }

  private gone(): { token_hash: string; deleted_at: number } | null {
    const rows = this.sql.exec("SELECT token_hash, deleted_at FROM gone WHERE id = 1").toArray();
    if (rows.length === 0) return null;
    return { token_hash: rows[0].token_hash as string, deleted_at: rows[0].deleted_at as number };
  }

  private async wipe(): Promise<void> {
    await this.ctx.storage.deleteAlarm();
    await this.ctx.storage.deleteAll();
    this.createTables();
  }

  /** At most PER_MINUTE requests a minute (in memory) and PER_DAY a day (stored) per list. */
  private rateLimit(): Response | null {
    const now = Date.now();
    if (now - this.minute.start >= 60_000) this.minute = { start: now, count: 0 };
    if (++this.minute.count > PER_MINUTE) {
      const retry = Math.ceil((this.minute.start + 60_000 - now) / 1000);
      return error(429, "too many requests", { "retry-after": String(retry) });
    }
    const day = Math.floor(now / DAY_MS);
    const rows = this.sql.exec("SELECT day, count FROM usage WHERE id = 1").toArray();
    const count = rows.length && rows[0].day === day ? (rows[0].count as number) + 1 : 1;
    this.sql.exec(
      "INSERT INTO usage (id, day, count) VALUES (1, ?, ?) ON CONFLICT(id) DO UPDATE SET day = excluded.day, count = excluded.count",
      day, count,
    );
    if (count > PER_DAY) {
      const retry = Math.ceil(((day + 1) * DAY_MS - now) / 1000);
      return error(429, "too many requests", { "retry-after": String(retry) });
    }
    return null;
  }
}

interface Row {
  rev: number;
  blob: Uint8Array;
  token_hash: string;
  updated_at: number;
}

async function sha256(text: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

async function sameHash(a: string, b: string): Promise<boolean> {
  const ea = new TextEncoder().encode(a);
  const eb = new TextEncoder().encode(b);
  return ea.byteLength === eb.byteLength && crypto.subtle.timingSafeEqual(ea, eb);
}

function toBase64(bytes: Uint8Array): string {
  let s = "";
  for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  return btoa(s);
}

function fromBase64(text: string): Uint8Array {
  const s = atob(text);
  const out = new Uint8Array(s.length);
  for (let i = 0; i < s.length; i++) out[i] = s.charCodeAt(i);
  return out;
}
