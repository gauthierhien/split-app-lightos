import { env, exports } from "cloudflare:workers";
import { runDurableObjectAlarm, runInDurableObject } from "cloudflare:test";
import { describe, expect, it } from "vitest";
import { EXPIRY_DAYS, MAX_BLOB_BYTES, PER_MINUTE } from "../src/limits";

const TOKEN = "t".repeat(43);
const OTHER = "o".repeat(43);
/** A fresh list id per test: storage is shared by the tests of a file. */
const newId = () => crypto.randomUUID();

const b64 = (text: string) => btoa(text);

function call(method: string, id: string, init: { token?: string; body?: unknown; headers?: Record<string, string> } = {}) {
  const headers: Record<string, string> = { ...(init.headers ?? {}) };
  if (init.token !== "") headers.authorization = `Bearer ${init.token ?? TOKEN}`;
  return exports.default.fetch(`https://relay.test/v1/lists/${id}`, {
    method,
    headers,
    body: init.body === undefined ? undefined : JSON.stringify(init.body),
  });
}

const create = (id: string, blob = b64("v1"), token = TOKEN) =>
  call("PUT", id, { token, body: { blob }, headers: { "if-none-match": "*" } });

describe("relay", () => {
  it("creates, reads and updates a list", async () => {
    const id = newId();
    expect((await call("GET", id)).status).toBe(404);

    const created = await create(id);
    expect(created.status).toBe(201);
    expect(await created.json()).toEqual({ rev: 1 });

    const read = await call("GET", id);
    expect(read.status).toBe(200);
    expect(await read.json()).toEqual({ rev: 1, blob: b64("v1") });

    const updated = await call("PUT", id, { body: { blob: b64("v2") }, headers: { "if-match": "1" } });
    expect(updated.status).toBe(200);
    expect(await updated.json()).toEqual({ rev: 2 });
    expect(await (await call("GET", id)).json()).toEqual({ rev: 2, blob: b64("v2") });
  });

  it("answers a stale rev with 409 and the current list", async () => {
    const id = newId();
    await create(id);
    // Two phones both read rev 1, then both write.
    const first = await call("PUT", id, { body: { blob: b64("from A") }, headers: { "if-match": "1" } });
    expect(first.status).toBe(200);
    const second = await call("PUT", id, { body: { blob: b64("from B") }, headers: { "if-match": "1" } });
    expect(second.status).toBe(409);
    expect(await second.json()).toEqual({ rev: 2, blob: b64("from A") });
    // B merges and retries with the rev it just got.
    const retry = await call("PUT", id, { body: { blob: b64("merged") }, headers: { "if-match": '"2"' } });
    expect(retry.status).toBe(200);
    expect(await retry.json()).toEqual({ rev: 3 });
  });

  it("refuses to create a list that exists", async () => {
    const id = newId();
    await create(id);
    const again = await create(id, b64("other"));
    expect(again.status).toBe(409);
    expect(await again.json()).toEqual({ rev: 1, blob: b64("v1") });
  });

  it("needs the token of the list for everything", async () => {
    const id = newId();
    await create(id);
    expect((await call("GET", id, { token: "" })).status).toBe(401);
    expect((await call("GET", id, { token: "short" })).status).toBe(401);
    expect((await call("GET", id, { token: OTHER })).status).toBe(403);
    expect((await call("PUT", id, { token: OTHER, body: { blob: b64("x") }, headers: { "if-match": "1" } })).status).toBe(403);
    expect((await create(id, b64("x"), OTHER)).status).toBe(403);
    expect((await call("DELETE", id, { token: OTHER })).status).toBe(403);
    expect(await (await call("GET", id)).json()).toEqual({ rev: 1, blob: b64("v1") });
  });

  it("stores only a hash of the token, and the blob as given", async () => {
    const id = newId();
    await create(id, b64("ciphertext"));
    const stub = env.LISTS.get(env.LISTS.idFromName(id));
    const stored = await runInDurableObject(stub, (_, state) =>
      state.storage.sql.exec("SELECT token_hash, blob FROM list").toArray()[0],
    );
    expect(stored.token_hash).toMatch(/^[0-9a-f]{64}$/);
    expect(stored.token_hash).not.toContain(TOKEN);
    expect(new TextDecoder().decode(stored.blob as ArrayBuffer)).toBe("ciphertext");
  });

  it("deletes a list and answers 410 for it afterwards", async () => {
    const id = newId();
    await create(id);
    expect((await call("DELETE", id)).status).toBe(204);
    // The other phone learns that sharing was stopped, and can't bring the list back.
    expect((await call("GET", id)).status).toBe(410);
    expect((await create(id, b64("again"))).status).toBe(410);
    expect((await call("PUT", id, { body: { blob: b64("v2") }, headers: { "if-match": "1" } })).status).toBe(410);
    // Its own STOP still works, and nothing else can use the id.
    expect((await call("DELETE", id)).status).toBe(204);
    expect((await call("GET", id, { token: OTHER })).status).toBe(403);
    expect((await create(id, b64("new"), OTHER)).status).toBe(403);
  });

  it("keeps no content for a deleted list, and forgets it after 180 days", async () => {
    const id = newId();
    await create(id, b64("secret"));
    await call("DELETE", id);
    const stub = env.LISTS.get(env.LISTS.idFromName(id));
    const rows = await runInDurableObject(stub, (_, state) => state.storage.sql.exec("SELECT * FROM list").toArray());
    expect(rows).toHaveLength(0);
    const alarm = await runInDurableObject(stub, (_, state) => state.storage.getAlarm());
    expect(alarm).toBeGreaterThan(Date.now() + (EXPIRY_DAYS - 1) * 86_400_000);

    expect(await runDurableObjectAlarm(stub)).toBe(true);
    expect((await call("GET", id)).status).toBe(410);
    await runInDurableObject(stub, (_, state) => {
      state.storage.sql.exec("UPDATE gone SET deleted_at = ?", Date.now() - (EXPIRY_DAYS + 1) * 86_400_000);
    });
    expect(await runDurableObjectAlarm(stub)).toBe(true);
    expect((await call("GET", id)).status).toBe(404);
  });

  it("answers 404, not 410, for a list that expired", async () => {
    const id = newId();
    expect((await call("DELETE", id)).status).toBe(404);
    expect((await call("GET", id)).status).toBe(404);
    expect((await create(id)).status).toBe(201);
  });

  it("checks preconditions, sizes and bodies", async () => {
    const id = newId();
    expect((await call("PUT", id, { body: { blob: b64("x") } })).status).toBe(428);
    expect((await call("PUT", id, { body: { blob: b64("x") }, headers: { "if-match": "1" } })).status).toBe(404);
    expect((await call("PUT", id, { body: { nope: 1 }, headers: { "if-none-match": "*" } })).status).toBe(400);
    expect((await call("PUT", id, { body: { blob: "not base64!" }, headers: { "if-none-match": "*" } })).status).toBe(400);
    expect((await create(id, ""))).toHaveProperty("status", 400);
    const big = btoa("x".repeat(MAX_BLOB_BYTES + 1));
    expect((await create(id, big)).status).toBe(413);
    const max = btoa("x".repeat(MAX_BLOB_BYTES));
    expect((await create(id, max)).status).toBe(201);
  });

  it("rejects other paths and methods", async () => {
    expect((await exports.default.fetch("https://relay.test/v1/lists/short", { headers: { authorization: `Bearer ${TOKEN}` } })).status).toBe(404);
    expect((await exports.default.fetch("https://relay.test/other")).status).toBe(404);
    expect((await call("POST", newId())).status).toBe(405);
    expect((await exports.default.fetch("https://relay.test/")).status).toBe(200);
  });

  it("limits the requests per list", async () => {
    const id = newId();
    await create(id);
    const statuses: number[] = [];
    for (let i = 0; i < PER_MINUTE + 5; i++) statuses.push((await call("GET", id)).status);
    expect(statuses.filter((s) => s === 429).length).toBeGreaterThan(0);
    const limited = await call("GET", id);
    expect(limited.status).toBe(429);
    expect(Number(limited.headers.get("retry-after"))).toBeGreaterThan(0);
    // Another list is not affected.
    const other = newId();
    expect((await create(other)).status).toBe(201);
  });

  it("forgets a list nobody wrote to for 180 days", async () => {
    const id = newId();
    await create(id);
    const stub = env.LISTS.get(env.LISTS.idFromName(id));
    const alarm = await runInDurableObject(stub, (_, state) => state.storage.getAlarm());
    expect(alarm).toBeGreaterThan(Date.now() + (EXPIRY_DAYS - 1) * 86_400_000);

    // Pretend the last write was 181 days ago, then let the alarm fire.
    await runInDurableObject(stub, (_, state) => {
      state.storage.sql.exec("UPDATE list SET updated_at = ?", Date.now() - (EXPIRY_DAYS + 1) * 86_400_000);
    });
    expect(await runDurableObjectAlarm(stub)).toBe(true);
    expect((await call("GET", id)).status).toBe(404);
  });

  it("keeps a list that was written to since the alarm was set", async () => {
    const id = newId();
    await create(id);
    const stub = env.LISTS.get(env.LISTS.idFromName(id));
    expect(await runDurableObjectAlarm(stub)).toBe(true);
    expect((await call("GET", id)).status).toBe(200);
    const alarm = await runInDurableObject(stub, (_, state) => state.storage.getAlarm());
    expect(alarm).not.toBeNull();
  });
});
