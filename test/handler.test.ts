import assert from "node:assert/strict";
import { makeHandler } from "../supabase/functions/tv/handler.ts";
const D: any[] = [], C: any[] = []; let n = 0;
const store: any = {
  bySecret: async (h: string) => D.find((d) => d.h === h) ?? null,
  register: async (h: string, code: string, code_expires: string) => { D.push({ id: "d" + ++n, h, code, code_expires, paired: false, last_seen: new Date().toISOString() }); return true; },
  pair: async (c: string) => { const d = D.find((x) => x.code === c); if (!d) return false; d.paired = true; d.code = null; return true; },
  current: async () => D.find((d) => d.paired) ?? null, seen: async () => {},
  add: async (device: string, action: string, args: any) => { const id = "c" + ++n; C.push({ id, device, action, args, at: new Date().toISOString() }); return id; },
  claim: async (d: string, s: string) => { const c = C.find((x) => x.device === d && !x.sent && x.at > s); if (c) c.sent = true; return c ?? null; },
  finish: async (id: string, d: string, r: any) => { const c = C.find((x) => x.id === id && x.device === d); if (c) c.r = r; },
  result: async (id: string) => C.find((c) => c.id === id)?.r ?? null,
  remove: async (id: string) => { C.splice(C.findIndex((c) => c.id === id), 1); },
};
const K = "k".repeat(40), S = "a".repeat(64);
const h = makeHandler(store, K, { poll: 300, wait: 2500, step: 20 });
const post = (p: string, b: any, s = S) => h(new Request("https://x.co/functions/v1/tv/" + p, { method: "POST", headers: { authorization: "Bearer " + s }, body: JSON.stringify(b) }));
const rpc = async (method: string, params = {}) => (await (await post("mcp/" + K, { jsonrpc: "2.0", id: 1, method, params })).json()).result;
const call = (name: string, a = {}) => rpc("tools/call", { name, arguments: a });
assert.equal((await post("mcp/errada", {})).status, 404);
assert.equal((await post("poll", {}, "x")).status, 401);
assert.equal((await rpc("initialize", { protocolVersion: "2025-06-18" })).protocolVersion, "2025-06-18");
assert.equal((await rpc("tools/list")).tools.length, 11);
assert.equal((await call("tv_abrir_app", { nome: "Netflix" })).isError, true);
assert.equal((await (await post("poll", {})).json()).paired, false);
const { code } = await (await post("register", {})).json();
assert.equal((await (await post("register", {})).json()).code, code);
assert.equal((await call("tv_parear", { codigo: "ERRADO22" })).isError, true);
assert.equal((await call("tv_parear", { codigo: code.toLowerCase() })).isError, false);
assert.equal((await (await post("poll", {})).json()).command, null);
const p = call("tv_ver_tela");
const { command } = await (await post("poll", {})).json();
assert.equal(command.action, "screen");
await post("result", { id: command.id, ok: true, text: "oi", image: "AAAA" });
const r = await p; assert.equal(r.content[0].text, "oi"); assert.equal(r.content[1].type, "image"); assert.equal(C.length, 0);
assert.match((await call("tv_midia", { acao: "pausar" })).content[0].text, /não respondeu/);
assert.equal((await (await post("poll", {})).json()).command, null);
console.log("servidor: todos os testes passaram");
