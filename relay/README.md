# Split relay

A tiny Cloudflare Worker that lets two Light Phones share one Split group. It stores one
opaque blob per shared group: the expenses, encrypted on the phone with AES-256-GCM under a key that
only the two phones know (it travels in the QR code, never to the relay). The relay cannot read
the expenses, and keeps nothing else about them.

It runs on the Cloudflare Workers Free plan (no card): one Worker plus one SQLite-backed Durable
Object per shared group. The API keeps the paths and words of the Shopping List relay (`lists`): the tool code is a copy.

## API

Every request carries `Authorization: Bearer <token>`. The phones derive the token from the
shared key (HMAC-SHA256); the relay stores only its SHA-256 hash, set by the request that
creates the list. Without the token, nothing can be read, written or deleted.

| Request | Answer |
|---|---|
| `GET /v1/lists/{listId}` | `200 {"rev": 3, "blob": "<base64>"}`, `404` if there is no such list, `410` if it was deleted |
| `PUT /v1/lists/{listId}` with `If-None-Match: *` and `{"blob": "<base64>"}` | `201 {"rev": 1}` (creates the list), `409 {rev, blob}` if it exists |
| `PUT /v1/lists/{listId}` with `If-Match: <rev>` and `{"blob": "<base64>"}` | `200 {"rev": 4}`, or `409 {rev, blob}` with the current list when `rev` is stale, so the phone merges and retries without another request |
| `DELETE /v1/lists/{listId}` | `204` (also again on a deleted list), `404` if there is no such list |

Deleting a list (STOP on a phone) leaves a mark with no content, the hash of its token and the
date, for 180 days. `GET` and `PUT` on it answer `410`, even a `PUT` with `If-None-Match: *`: the
other phone learns that sharing was stopped and can't bring the list back, and a code that
leaked stops working. `404` means the list expired or never existed; a phone may create it again.

Other answers: `401` (no token), `403` (wrong token), `400` (bad body), `413` (blob over 64 KiB
once decoded), `428` (PUT without a precondition), `429` with `Retry-After` (over 60 requests a
minute or 2,000 a day for one list).

`listId` is 22 to 64 characters of `A-Z a-z 0-9 _ -` (the phones use 128 random bits).

A list nobody wrote to for 180 days is deleted (Durable Object alarm). Worker logs and
observability are off: no request and no content is logged.

## Develop

```bash
cd relay
npm install
npm run check   # types (wrangler types + tsc)
npm test        # vitest with @cloudflare/vitest-plugin (local workerd, no account needed)
npm run dev     # local relay on http://localhost:8787
```

## Deploy

Needs a free Cloudflare account, logged in once on this Mac by its owner (`npx wrangler login`).

```bash
cd relay
npm run deploy  # check + tests, then wrangler deploy
```

The relay answers on `https://split-relay.shoppinglist-relay.workers.dev` (same Cloudflare account
as the Shopping List relay, whose workers.dev subdomain is `shoppinglist-relay`). That address is built into the tool (`RELAY_URL` in `tool/`): changing the Worker's
name or the account's workers.dev subdomain breaks the phones already sharing a list.

## Cost

Workers Free: 100,000 requests a day for the account, Durable Objects with SQLite storage
included. The tool sends a few requests when it opens and after a change, nothing in the
background on a timer: about 20 to 30 requests per active user per day.
