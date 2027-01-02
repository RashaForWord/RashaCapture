// Supabase Edge Function: reads the screenshots of one captured Shein cart with Claude,
// computes the DJF price by the fixed business rules, stores <job>/result.json and returns it.
// Secrets needed (Supabase > Edge Functions > Secrets): ANTHROPIC_API_KEY
// SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY are provided automatically.
const MODEL = "claude-sonnet-5-5";
const RATE = 178;          // DJF per USD
const REVIEW_OFFERS = 0.25; // review when offers are more than 25% of the retail total

const PROMPT = `These are consecutive scrolling screenshots (in order) of ONE shared Shein cart, in Arabic, shipped to Djibouti.
Consecutive shots overlap: the last item(s) of one shot appear again at the top of the next. List every item ONCE.
Never list products from the recommendation grid "ربما يعجبك هذا أيضا" (below the green card) and never list items under "غير متوفر في هذا الموقع" as available.
Return ONLY a JSON object, no other text. Never put a double quote character inside any text value (use a single quote instead):
{
 "ship_to": "<country shown under the header, e.g. Djibouti>",
 "complete": <true if a green "الأمان والخصوصية" (Security & Privacy) card or the "ربما يعجبك هذا أيضا" section is visible at the end, else false>,
 "items": [ {"name": "<product title as shown, trimmed>", "variant": "<size / color / option text shown under the title, or null>", "qty": <quantity, 1 if not shown>,
             "sku": "<product code/SKU only if it is printed in the cart row, else null>",
             "shot": "<file name of the shot where this row is fully visible, exactly as in the 'Shot ...' label>",
             "y0": <top edge of the whole item row in that shot, fraction 0-1 of image height>, "y1": <bottom edge of the row, fraction 0-1>,
             "now": <current price number in USD, the big number after offers>, "was": <struck-through old price or null>,
             "available": <false only for items under "غير متوفر في هذا الموقع">,
             "coupon": <true only if this item's price is shown as a coupon price (for example "بعد الكوبون" or a coupon-price tag beside the price). The small label "مؤهل للكوبون" (eligible for a coupon) does NOT count>,
             "readable": <false if the price is hidden or cut off>} ],
 "bar": {"count": <integer N from the black bottom button "الدفع(N)", or null if not visible>,
         "total": <the big price shown in the bottom bar next to that button, or null>,
         "was": <the struck-through price under/next to it, or null if none>},
 "notes": "<anything odd: tooltip covering a price, unreadable area>"
}
Prices are USD with two decimals. Do not invent items or prices.`;

const b64 = (buf: ArrayBuffer) => {
  let s = ""; const u = new Uint8Array(buf);
  for (let i = 0; i < u.length; i += 0x8000) s += String.fromCharCode(...u.subarray(i, i + 0x8000));
  return btoa(s);
};

Deno.serve(async (req) => {
  const cors = { "Access-Control-Allow-Origin": "*", "Content-Type": "application/json" };
  try {
    const body = await req.json();
    const { job } = body;
    const base = Deno.env.get("SUPABASE_URL")!;
    const svc = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
    const SH = { apikey: svc, Authorization: `Bearer ${svc}` };
    const J = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: cors });

    // ---- store the items of a booked cart (table order_items) ----
    if (body.action === "book") {
      if (!job || !/^[0-9A-Za-z_-]+$/.test(job)) return J({ error: "bad job" }, 400);
      const r = await fetch(`${base}/storage/v1/object/captures/${job}/result.json`, { headers: SH });
      if (!r.ok) return J({ error: "no result.json" }, 404);
      const res = await r.json();
      const customer = String(body.customer ?? "").slice(0, 120);
      const rows = (res.items ?? []).filter((i: any) => i.available !== false).map((i: any) => ({
        customer, job, sku: i.sku ?? null, name: i.name ?? null, variant: i.variant ?? null,
        price_usd: Number(i.now) || null, qty: Number(i.qty) || 1, shot: i.shot ?? null, y0: Number(i.y0) || null, y1: Number(i.y1) || null,
      }));
      await fetch(`${base}/rest/v1/order_items?job=eq.${job}`, { method: "DELETE", headers: SH });
      const ins = await fetch(`${base}/rest/v1/order_items`, { method: "POST", headers: { ...SH, "Content-Type": "application/json", Prefer: "return=minimal" }, body: JSON.stringify(rows) });
      return J({ stored: ins.ok ? rows.length : 0, status: ins.status, err: ins.ok ? null : (await ins.text()).slice(0, 200) });
    }
    // ---- search stored items (needs the PIN kept in the function secret SEARCH_PIN) ----
    if (body.action === "search") {
      const pin = Deno.env.get("SEARCH_PIN");
      if (!pin || body.pin !== pin) return J({ error: "bad pin" }, 401);
      const clean = (s: unknown) => encodeURIComponent(String(s ?? "").replace(/[,()*%\\]/g, " ").trim());
      let url = `${base}/rest/v1/order_items?select=*&order=id.desc&limit=200`;
      if (clean(body.customer)) url += `&customer=ilike.*${clean(body.customer)}*`;
      // every word must match the name, the variant (size / color / age) or the SKU
      const words = String(body.q ?? "").split(/\s+/).map((w) => clean(w)).filter((w) => w);
      if (words.length) url += `&and=(${words.map((w) => `or(name.ilike.*${w}*,variant.ilike.*${w}*,sku.ilike.*${w}*)`).join(",")})`;
      const day = /^\d{4}-\d{2}-\d{2}$/;
      if (day.test(String(body.from ?? ""))) url += `&created_at=gte.${encodeURIComponent(new Date(body.from + "T00:00:00+03:00").toISOString())}`;
      if (day.test(String(body.to ?? ""))) url += `&created_at=lt.${encodeURIComponent(new Date(new Date(body.to + "T00:00:00+03:00").getTime() + 86400000).toISOString())}`;
      if (Number(body.pmin) > 0) url += `&price_usd=gte.${Number(body.pmin)}`;
      if (Number(body.pmax) > 0) url += `&price_usd=lte.${Number(body.pmax)}`;
      const r = await fetch(url, { headers: SH });
      return J({ rows: r.ok ? await r.json() : [], status: r.status });
    }
    if (!job || !/^[0-9A-Za-z_-]+$/.test(job)) return new Response(JSON.stringify({ error: "bad job" }), { status: 400, headers: cors });
    const akey = Deno.env.get("ANTHROPIC_API_KEY");
    if (!akey) return new Response(JSON.stringify({ error: "ANTHROPIC_API_KEY not set" }), { status: 500, headers: cors });

    const H = { apikey: svc, Authorization: `Bearer ${svc}` };
    const ls = await fetch(`${base}/storage/v1/object/list/captures`, {
      method: "POST", headers: { ...H, "Content-Type": "application/json" },
      body: JSON.stringify({ prefix: job, limit: 100, sortBy: { column: "name", order: "asc" } }),
    });
    const names = ((await ls.json()) as { name: string }[]).map((f) => f.name).filter((n) => n.endsWith(".png")).sort();
    if (!names.length) return new Response(JSON.stringify({ error: "no images" }), { status: 404, headers: cors });

    const content: unknown[] = [];
    for (const n of names) {
      const r = await fetch(`${base}/storage/v1/object/captures/${job}/${n}`, { headers: H });
      content.push({ type: "text", text: `Shot ${n}` });
      content.push({ type: "image", source: { type: "base64", media_type: "image/png", data: b64(await r.arrayBuffer()) } });
    }
    content.push({ type: "text", text: PROMPT });

    const ai = await fetch("https://api.anthropic.com/v1/messages", {
      method: "POST",
      headers: { "x-api-key": akey, "anthropic-version": "2023-06-01", "content-type": "application/json" },
      body: JSON.stringify({ model: MODEL, max_tokens: 8000, messages: [{ role: "user", content }] }),
    });
    const aj = await ai.json();
    const text: string = (aj?.content ?? []).filter((b: any) => b.type === "text").map((b: any) => b.text).join("\n");
    const m = text.match(/\{[\s\S]*\}/);
    if (!m) return new Response(JSON.stringify({ error: "unreadable reply", stop: aj?.stop_reason ?? null, types: (aj?.content ?? []).map((b: any) => b.type), api: aj?.error ?? null, raw: JSON.stringify(aj).slice(0, 300) }), { status: 502, headers: cors });
    let cart: any;
    try { cart = JSON.parse(m[0]); }
    catch (_e) {
      // Repair: ask Claude to re-emit the same answer as strictly valid JSON (stray quotes inside names break parsing).
      const fix = await fetch("https://api.anthropic.com/v1/messages", {
        method: "POST",
        headers: { "content-type": "application/json", "x-api-key": Deno.env.get("ANTHROPIC_API_KEY")!, "anthropic-version": "2023-06-01" },
        body: JSON.stringify({ model: MODEL, max_tokens: 8000, messages: [
          { role: "user", content: "This JSON is invalid (likely an unescaped double quote or a stray character inside a string). Return the same data as strictly valid JSON only, replacing any double quote inside a text value with a single quote:\n\n" + m[0] }] }),
      });
      const fj = await fix.json();
      const ft: string = (fj?.content ?? []).filter((b: any) => b.type === "text").map((b: any) => b.text).join("\n");
      const fm = ft.match(/\{[\s\S]*\}/);
      if (!fm) return new Response(JSON.stringify({ error: "json repair failed" }), { status: 502, headers: cors });
      cart = JSON.parse(fm[0]);
    }

    // ---- business rules (computed in code, never by the model) ----
    const items = (cart.items ?? []).filter((i: any) => i.available !== false);
    for (const i of cart.items ?? []) { if (i.shot && !names.includes(String(i.shot))) { const m2 = names.find((n) => String(i.shot).includes(n)); i.shot = m2 ?? null; } }
    const sum = (f: (i: any) => number) => items.reduce((a: number, i: any) => a + f(i), 0);
    const itemsTotal = Math.round(sum((i) => Number(i.now) || 0) * 100) / 100;
    const itemsRetail = Math.round(sum((i) => Number(i.was) > Number(i.now) ? Number(i.was) : Number(i.now) || 0) * 100) / 100;
    // Shein's own bottom bar is the reference when it could be read; the item sum is only a cross-check.
    const barTotal = Number(cart.bar?.total) || 0;
    const barWas = Number(cart.bar?.was) || 0;
    const barCount = Number(cart.bar?.count) || 0;
    const useBar = barTotal > 0;
    const total = useBar ? barTotal : itemsTotal;
    const retail = useBar ? (barWas > barTotal ? barWas : barTotal) : itemsRetail;
    const count = useBar && barCount > 0 ? barCount : items.length;
    const offers = Math.round((retail - total) * 100) / 100;
    const pct = retail > 0 ? offers / retail : 0;
    const djf = Math.ceil((total * RATE) / 100) * 100;

    const review: string[] = [];
    if (pct > REVIEW_OFFERS) review.push(`offers ${(pct * 100).toFixed(1)}% > 25%`);
    if (items.some((i: any) => i.coupon)) review.push("coupon word next to a price");
    if (items.some((i: any) => i.readable === false)) review.push("unreadable price");
    if (cart.complete !== true) review.push("capture incomplete (no end card)");
    if (!String(cart.ship_to ?? "").toLowerCase().includes("djibouti")) review.push(`ship-to is '${cart.ship_to}'`);
    if (!items.length && !useBar) review.push("no items read");
    if (useBar && Math.abs(itemsTotal - barTotal) > barTotal * 0.02)
      review.push(`items sum ${itemsTotal} differs from Shein bar ${barTotal}`);

    const result = { job, shots: names.length, count, source: useBar ? "shein_bar" : "items", items_total_usd: itemsTotal, items_count: items.length, total_usd: total, retail_usd: retail, offers_usd: offers,
      offers_pct: Math.round(pct * 1000) / 10, djf, review: review.length > 0, reasons: review, notes: cart.notes ?? "", items };

    await fetch(`${base}/storage/v1/object/captures/${job}/result.json`, {
      method: "POST", headers: { ...H, "Content-Type": "application/json", "x-upsert": "true" }, body: JSON.stringify(result),
    });
    return new Response(JSON.stringify(result), { headers: cors });
  } catch (e) {
    return new Response(JSON.stringify({ error: String(e).slice(0, 200) }), { status: 500, headers: cors });
  }
});
