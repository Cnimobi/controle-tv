import { createClient } from "npm:@supabase/supabase-js@2";
import { makeHandler, type Store } from "./handler.ts";

const db = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, { auth: { persistSession: false } });
// deno-lint-ignore no-explicit-any
async function q(p: PromiseLike<{ data: any; error: any }>) {
  const { data, error } = await p;
  if (error) throw new Error(error.message);
  return data;
}
const now = () => new Date().toISOString();
const dev = () => db.from("tv_devices");
const cmd = () => db.from("tv_commands");

const store: Store = {
  bySecret: (h) => q(dev().select("*").eq("secret_hash", h).maybeSingle()),
  async register(h, code, code_expires) {
    await q(dev().delete().eq("paired", false).lt("code_expires", now()).neq("secret_hash", h));
    const { count } = await dev().select("id", { count: "exact", head: true }).eq("paired", false);
    if ((count ?? 0) >= 20) return false;
    await q(dev().upsert({ secret_hash: h, code, code_expires, paired: false }, { onConflict: "secret_hash" }));
    return true;
  },
  async pair(code) {
    const d = await q(dev().update({ paired: true, code: null, code_expires: null, last_seen: now() })
      .eq("code", code).eq("paired", false).gt("code_expires", now()).select("id").maybeSingle());
    if (!d) return false;
    await q(dev().delete().eq("paired", true).neq("id", d.id));
    return true;
  },
  current: () => q(dev().select("*").eq("paired", true).limit(1).maybeSingle()),
  async seen(id) { await q(dev().update({ last_seen: now() }).eq("id", id)); },
  async add(device_id, action, args) {
    await q(cmd().delete().lt("created_at", new Date(Date.now() - 300000).toISOString()));
    return (await q(cmd().insert({ device_id, action, args }).select("id").single())).id;
  },
  async claim(d, since) {
    const c = await q(cmd().select("id").eq("device_id", d).eq("status", "pending").gt("created_at", since).order("created_at").limit(1).maybeSingle());
    return c && q(cmd().update({ status: "sent" }).eq("id", c.id).eq("status", "pending").select("id,action,args").maybeSingle());
  },
  async finish(id, d, result) { await q(cmd().update({ status: "done", result }).eq("id", id).eq("device_id", d)); },
  result: async (id) => (await q(cmd().select("result").eq("id", id).maybeSingle()))?.result ?? null,
  async remove(id) { await q(cmd().delete().eq("id", id)); },
};
Deno.serve(makeHandler(store, Deno.env.get("TV_MCP_KEY") ?? ""));
