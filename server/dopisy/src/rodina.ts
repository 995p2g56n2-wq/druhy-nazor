/**
 * Postaráno: Od rodiny. Fotky, krátká videa, hlasové a psané vzkazy od rodiny pro seniora.
 *
 * Každý senior má svou schránku (Durable Object s malou databází SQLite). Schránku založí aplikace
 * v telefonu seniora a zapíše do ní lidi z rodiny. Každý člověk z rodiny dostane v SMS vlastní odkaz
 * na jednoduchou stránku, kde vyfotí nebo vybere fotku, nahraje hlas nebo napíše vzkaz.
 * Aplikace seniora se každých 15 minut zeptá, jestli je něco nového, a stáhne to.
 *
 * Co se ukládá: fotka / zvuk / text, jméno toho, kdo to poslal, čas, jestli to senior viděl
 * a jestli poslal srdíčko. Všechno se samo maže po 30 dnech, ve schránce je nejvýš 40 věcí.
 */
import { DurableObject } from "cloudflare:workers";
import { IKONA_180, IKONA_192, IKONA_512 } from "./ikony";

export interface RodinaEnv {
  POSTARANO_KLIC: string;
  SCHRANKY: DurableObjectNamespace<RodinnaSchranka>;
}

const DEN = 24 * 3600 * 1000;
const UCHOVAT = 30 * DEN;
const MAX_POLOZEK = 40;
const MAX_ZA_DEN = 40;
const MAX_SOUBOR = 1_500_000;
/** Video: v prohlížeči se zmenší (asi 1 Mb/s), originál smí mít nejvýš 20 MB. */
const MAX_VIDEO = 20_000_000;
/** Celá schránka nejvýš 300 MB, pak se mažou nejstarší věci. */
const MAX_SCHRANKA = 300_000_000;
/** SQLite v Durable Objectu unese v jednom řádku nejvýš 2 MB, větší soubory se ukládají po kusech. */
const KUS = 1_900_000;
const MAX_TEXT = 300;
const ID = /^[A-Za-z0-9_-]{16,64}$/;

const POVOLENE: Record<string, string[]> = {
  foto: ["image/jpeg", "image/png", "image/webp"],
  video: ["video/webm", "video/mp4", "video/quicktime", "video/3gpp"],
  hlas: ["audio/webm", "audio/ogg", "audio/mp4", "audio/mpeg", "audio/aac", "audio/x-m4a"],
};

type Clen = { klic: string; jmeno: string };
export type Polozka = {
  id: string; seq: number; od: string; druh: string; popis: string; mime: string;
  cas: number; videno: number; srdce: number;
};

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
  });
}

async function hash(s: string): Promise<string> {
  const d = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s));
  return [...new Uint8Array(d)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function b64url(b: Uint8Array): string {
  return btoa(String.fromCharCode(...b)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function nahodne(): string {
  const b = crypto.getRandomValues(new Uint8Array(12));
  return btoa(String.fromCharCode(...b)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export class RodinnaSchranka extends DurableObject<RodinaEnv> {
  private sql: SqlStorage;

  constructor(ctx: DurableObjectState, env: RodinaEnv) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.sql.exec(`CREATE TABLE IF NOT EXISTS meta (k TEXT PRIMARY KEY, v TEXT)`);
    this.sql.exec(`CREATE TABLE IF NOT EXISTS clen (klic TEXT PRIMARY KEY, jmeno TEXT)`);
    this.sql.exec(`CREATE TABLE IF NOT EXISTS polozka (
      seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT UNIQUE, od TEXT, druh TEXT, popis TEXT,
      mime TEXT, data BLOB, cas INTEGER, videno INTEGER DEFAULT 0, srdce INTEGER DEFAULT 0)`);
    this.sql.exec(`CREATE TABLE IF NOT EXISTS kus (id TEXT, n INTEGER, data BLOB, PRIMARY KEY (id, n))`);
    // Upozornění na telefon rodiny (Web Push): adresa, kam prohlížeč upozornění doručí, a čí je
    this.sql.exec(`CREATE TABLE IF NOT EXISTS push (endpoint TEXT PRIMARY KEY, klic TEXT, cas INTEGER)`);
    // Starší schránky (0.41) sloupec velikost ještě nemají
    try { this.sql.exec(`ALTER TABLE polozka ADD COLUMN velikost INTEGER DEFAULT 0`); } catch { /* už je */ }
  }

  private meta(k: string): string | null {
    const r = this.sql.exec<{ v: string }>(`SELECT v FROM meta WHERE k = ?`, k).toArray();
    return r.length ? r[0].v : null;
  }

  private setMeta(k: string, v: string) {
    this.sql.exec(`INSERT INTO meta (k, v) VALUES (?, ?) ON CONFLICT(k) DO UPDATE SET v = excluded.v`, k, v);
  }

  private uklid() {
    this.sql.exec(`DELETE FROM polozka WHERE cas < ?`, Date.now() - UCHOVAT);
    this.sql.exec(`DELETE FROM polozka WHERE seq NOT IN (SELECT seq FROM polozka ORDER BY seq DESC LIMIT ?)`, MAX_POLOZEK);
    // Moc velká schránka: mazat od nejstarších
    for (;;) {
      const celkem = this.sql.exec<{ s: number | null }>(`SELECT SUM(velikost) AS s FROM polozka`).one().s ?? 0;
      if (celkem <= MAX_SCHRANKA) break;
      this.sql.exec(`DELETE FROM polozka WHERE seq = (SELECT MIN(seq) FROM polozka)`);
    }
    this.sql.exec(`DELETE FROM kus WHERE id NOT IN (SELECT id FROM polozka)`);
  }

  /** Aplikace seniora: ověřit klíč ke čtení. Při prvním použití se klíč uloží. */
  async overSeniora(klicHash: string, zalozit: boolean): Promise<boolean> {
    const ulozeny = this.meta("cteni");
    if (ulozeny === null) {
      if (!zalozit) return false;
      this.setMeta("cteni", klicHash);
      this.setMeta("telefon", String(Date.now()));
      return true;
    }
    const ok = ulozeny === klicHash;
    if (ok) this.setMeta("telefon", String(Date.now()));
    return ok;
  }

  /** Kdy se telefon seniora naposledy ozval (0 = nikdy). Po přeinstalaci si založí novou schránku a tahle zůstane opuštěná. */
  async telefonNaposledy(): Promise<number> {
    return Number(this.meta("telefon") ?? "0") || 0;
  }

  /** Zapsat rodinu (přepíše celý seznam) a oslovení seniora („Babička“). */
  async nastavit(senior: string, clenove: Clen[]): Promise<void> {
    this.setMeta("senior", senior.slice(0, 40));
    this.sql.exec(`DELETE FROM clen`);
    for (const c of clenove.slice(0, 10)) {
      this.sql.exec(`INSERT OR REPLACE INTO clen (klic, jmeno) VALUES (?, ?)`, c.klic, c.jmeno.slice(0, 40));
    }
  }

  async clen(klic: string): Promise<{ jmeno: string; senior: string } | null> {
    const r = this.sql.exec<{ jmeno: string }>(`SELECT jmeno FROM clen WHERE klic = ?`, klic).toArray();
    if (!r.length) return null;
    return { jmeno: r[0].jmeno, senior: this.meta("senior") ?? "" };
  }

  async pridat(od: string, druh: string, popis: string, mime: string, data: ArrayBuffer | null): Promise<string> {
    this.uklid();
    const zaDen = this.sql.exec<{ n: number }>(`SELECT COUNT(*) AS n FROM polozka WHERE cas > ?`, Date.now() - DEN).one().n;
    if (zaDen >= MAX_ZA_DEN) return "";
    const id = nahodne();
    const velikost = data?.byteLength ?? 0;
    const poKusech = velikost > KUS;
    this.sql.exec(`INSERT INTO polozka (id, od, druh, popis, mime, data, cas, velikost) VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
      id, od, druh, popis, mime, poKusech ? null : data, Date.now(), velikost);
    if (poKusech && data) {
      for (let n = 0; n * KUS < velikost; n++) {
        this.sql.exec(`INSERT INTO kus (id, n, data) VALUES (?, ?, ?)`, id, n, data.slice(n * KUS, (n + 1) * KUS));
      }
    }
    this.uklid();
    return id;
  }

  /** Seznam bez souborů. po = poslední seq, kterou už aplikace má. */
  async seznam(po: number): Promise<Polozka[]> {
    this.uklid();
    return this.sql.exec<Polozka>(
      `SELECT id, seq, od, druh, popis, mime, cas, videno, srdce FROM polozka WHERE seq > ? ORDER BY seq`, po).toArray();
  }

  async posledni(): Promise<Polozka[]> {
    this.uklid();
    return this.sql.exec<Polozka>(
      `SELECT id, seq, od, druh, popis, mime, cas, videno, srdce FROM polozka ORDER BY seq DESC LIMIT 15`).toArray();
  }

  async soubor(id: string): Promise<{ mime: string; data: ArrayBuffer } | null> {
    const r = this.sql.exec<{ mime: string; data: ArrayBuffer | null }>(`SELECT mime, data FROM polozka WHERE id = ?`, id).toArray();
    if (!r.length) return null;
    if (r[0].data) return { mime: r[0].mime, data: r[0].data };
    const kusy = this.sql.exec<{ data: ArrayBuffer }>(`SELECT data FROM kus WHERE id = ? ORDER BY n`, id).toArray();
    if (!kusy.length) return null;
    const vse = new Uint8Array(kusy.reduce((a, k) => a + k.data.byteLength, 0));
    let o = 0;
    for (const k of kusy) { vse.set(new Uint8Array(k.data), o); o += k.data.byteLength; }
    return { mime: r[0].mime, data: vse.buffer };
  }

  async videno(id: string, srdce: boolean): Promise<void> {
    this.sql.exec(`UPDATE polozka SET videno = CASE WHEN videno = 0 THEN ? ELSE videno END WHERE id = ?`, Date.now(), id);
    if (!srdce) return;
    const uz = this.sql.exec<{ srdce: number }>(`SELECT srdce FROM polozka WHERE id = ?`, id).toArray();
    this.sql.exec(`UPDATE polozka SET srdce = ? WHERE id = ?`, Date.now(), id);
    // Srdíčko poprvé: cinknout rodině (Staňa 9. 12.: ať mi na ikonce visí červené číslo)
    if (uz.length && !uz[0].srdce) this.ctx.waitUntil(this.rozeslat().catch(() => {}));
  }

  // ---------- Upozornění (Web Push bez obsahu: telefon si pak sám stáhne /stav) ----------

  /** Klíče VAPID: každá schránka má svůj pár, vznikne při prvním zapnutí upozornění. */
  private async vapid(): Promise<{ pub: string; priv: CryptoKey }> {
    let pub = this.meta("vapid_pub");
    let jwk = this.meta("vapid_priv");
    if (!pub || !jwk) {
      const k = (await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, ["sign", "verify"])) as CryptoKeyPair;
      pub = b64url(new Uint8Array((await crypto.subtle.exportKey("raw", k.publicKey)) as ArrayBuffer));
      jwk = JSON.stringify(await crypto.subtle.exportKey("jwk", k.privateKey));
      this.setMeta("vapid_pub", pub); this.setMeta("vapid_priv", jwk);
    }
    const priv = await crypto.subtle.importKey("jwk", JSON.parse(jwk), { name: "ECDSA", namedCurve: "P-256" }, false, ["sign"]);
    return { pub, priv };
  }

  async vapidVerejny(): Promise<string> {
    return (await this.vapid()).pub;
  }

  async prihlasit(klic: string, endpoint: string): Promise<boolean> {
    let u: URL;
    try { u = new URL(endpoint); } catch { return false; }
    if (u.protocol !== "https:" || endpoint.length > 1000 || !pushSluzba(u.hostname)) return false;
    this.sql.exec(`INSERT OR REPLACE INTO push (endpoint, klic, cas) VALUES (?, ?, ?)`, endpoint, klic, Date.now());
    this.sql.exec(`DELETE FROM push WHERE endpoint NOT IN (SELECT endpoint FROM push ORDER BY cas DESC LIMIT 20)`);
    return true;
  }

  /** Člověk z rodiny otevřel stránku: od teď se srdíčka počítají znovu od nuly (číslo na ikonce). */
  async otevreno(klic: string): Promise<void> {
    this.setMeta("otevreno_" + klic, String(Date.now()));
  }

  async noveSrdce(klic: string): Promise<number> {
    const od = Number(this.meta("otevreno_" + klic) ?? "0") || 0;
    return this.sql.exec<{ n: number }>(`SELECT COUNT(*) AS n FROM polozka WHERE srdce > ?`, od).one().n;
  }

  private async rozeslat(): Promise<void> {
    const adresy = this.sql.exec<{ endpoint: string }>(`SELECT endpoint FROM push`).toArray();
    if (!adresy.length) return;
    const { pub, priv } = await this.vapid();
    for (const { endpoint } of adresy) {
      try {
        // Dřív uložená adresa mimo push služby: nic neposílat a smazat
        if (!pushSluzba(new URL(endpoint).hostname)) { this.sql.exec(`DELETE FROM push WHERE endpoint = ?`, endpoint); continue; }
        const aud = new URL(endpoint).origin;
        const hlava = b64url(new TextEncoder().encode(JSON.stringify({ typ: "JWT", alg: "ES256" })));
        const telo = b64url(new TextEncoder().encode(JSON.stringify({
          aud, exp: Math.floor(Date.now() / 1000) + 12 * 3600, sub: "mailto:info@bsgcapital.cz" })));
        const podpis = new Uint8Array(await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, priv,
          new TextEncoder().encode(hlava + "." + telo)));
        const r = await fetch(endpoint, { method: "POST", headers: {
          authorization: `vapid t=${hlava}.${telo}.${b64url(podpis)}, k=${pub}`, ttl: "86400", urgency: "normal", "content-length": "0" } });
        if (r.status === 404 || r.status === 410) this.sql.exec(`DELETE FROM push WHERE endpoint = ?`, endpoint);
      } catch { /* další */ }
    }
  }
}

function schranka(env: RodinaEnv, s: string) {
  return env.SCHRANKY.get(env.SCHRANKY.idFromName(s));
}

/** Vrátí odpověď, nebo null, když adresa k Od rodiny nepatří. */
export async function rodina(req: Request, env: RodinaEnv): Promise<Response | null> {
  const url = new URL(req.url);
  const cesta = url.pathname;

  // ---------- Aplikace seniora ----------
  if (cesta.startsWith("/rodina/")) {
    if (req.headers.get("x-postarano") !== env.POSTARANO_KLIC) return json({ ok: false, chyba: "klic" }, 403);
    const s = req.headers.get("x-schranka") ?? "";
    const k = req.headers.get("x-cteni") ?? "";
    if (!ID.test(s) || k.length < 16) return json({ ok: false, chyba: "schranka" }, 400);
    const box = schranka(env, s);
    const zalozit = cesta === "/rodina/nastavit";
    if (!(await box.overSeniora(await hash(k), zalozit))) return json({ ok: false, chyba: "cteni" }, 403);

    if (zalozit && req.method === "POST") {
      const v = (await req.json().catch(() => ({}))) as { senior?: unknown; clenove?: unknown };
      const clenove: Clen[] = Array.isArray(v.clenove)
        ? v.clenove.filter((c): c is Clen => typeof c?.klic === "string" && ID.test(c.klic) && typeof c?.jmeno === "string")
        : [];
      await box.nastavit(typeof v.senior === "string" ? v.senior : "", clenove);
      return json({ ok: true });
    }
    if (cesta === "/rodina/nove" && req.method === "GET") {
      const po = Number(url.searchParams.get("po") ?? "0") || 0;
      return json({ ok: true, polozky: await box.seznam(po) });
    }
    if (cesta === "/rodina/soubor" && req.method === "GET") {
      const f = await box.soubor(url.searchParams.get("id") ?? "");
      if (!f) return json({ ok: false, chyba: "neni" }, 404);
      return new Response(f.data, { headers: { "content-type": f.mime, "cache-control": "no-store" } });
    }
    if (cesta === "/rodina/videno" && req.method === "POST") {
      const v = (await req.json().catch(() => ({}))) as { id?: unknown; srdce?: unknown };
      if (typeof v.id === "string") await box.videno(v.id, v.srdce === true);
      return json({ ok: true });
    }
    return json({ ok: false, chyba: "neznama-adresa" }, 404);
  }

  // ---------- Ikonka „Jsme tu“ pro plochu telefonu ----------
  const ik = /^\/ikona\/jsme-tu(?:-(180|192|512))?\.(png|svg)$/.exec(cesta);
  if (ik && req.method === "GET") {
    const hlavicky = { "cache-control": "public, max-age=604800" };
    // Bez velikosti (dřív SVG) vrací 192 px, ať staré odkazy dál fungují.
    const b64 = ik[1] === "512" ? IKONA_512 : ik[1] === "180" ? IKONA_180 : IKONA_192;
    if (b64) {
      return new Response(Uint8Array.from(atob(b64), (c) => c.charCodeAt(0)), { headers: { ...hlavicky, "content-type": "image/png" } });
    }
  }

  // ---------- Stránka pro rodinu: /r/<schránka>/<klíč člověka z rodiny> ----------
  const m = /^\/r\/([A-Za-z0-9_-]{16,64})\/([A-Za-z0-9_-]{16,64})(\/[a-z]+)?$/.exec(cesta);
  if (!m) return null;
  const [, s, klic, akce] = m;
  const box = schranka(env, s);
  const kdo = await box.clen(klic);
  if (!kdo) {
    return new Response(STRANKA_NEPLATNA, { status: 404, headers: { "content-type": "text/html; charset=utf-8" } });
  }

  if (!akce && req.method === "GET") {
    // Jména se neskloňují automaticky (Stanik → Staníku by často vyšlo špatně). Známá oslovení z aplikace
    // mají 2. pád napevno, jinak věta bez jména.
    const gen = GENITIV[kdo.senior];
    const nadpis = gen ? "Na telefon " + gen : "Od rodiny";
    // Úvodní věta musí jasně říct, že se to posílá tomu druhému (Staňa: „sám sobě nic posílat nebudu“).
    const [komu, zajmeno] = DATIV[kdo.senior] ?? ["vašemu blízkému", "mu"];
    const uvod = `Co pošlete ${komu}, ukáže se ${zajmeno} na telefonu přes celou obrazovku a přečte se nahlas. ` +
      `Odpovědět vám může srdíčkem, nebo vám zavolá.`;
    // Co se děje a co má příjemce odkazu udělat (Staňa 5. 12.: ať to pochopí i ten, komu odkaz jen přišel).
    const kdoJe = Object.hasOwn(DATIV, kdo.senior) ? kdo.senior : "Váš blízký";
    const muz = zajmeno === "mu";
    const coSeDeje = `<p><b>${esc(kdoJe)} si do telefonu ${muz ? "dal" : "dala"} ochranu před podvody „Nebojím se“.</b> ` +
      `Nejvíc pomůže, když jste v tom spolu. Co teď:</p><ol>` +
      `<li class="krok-ulozit">Uložte si tuhle stránku na plochu. Návod je hned níž.</li>` +
      `<li>Když ${zajmeno} přijde něco podezřelého, dostanete SMS. Odpovězte <b>ANO</b> (v pořádku), nebo <b>NE</b> (podvod) a číslo, které v SMS je.</li>` +
      `<li>Tady ${zajmeno} můžete posílat fotky, videa a vzkazy.</li></ol>` +
      `<button class="sec maly" id="uvodSchovat">Rozumím, schovat</button>`;
    // Srdíčko od seniora musí být na stránce hned vidět (Staňa 6. 12.: „kam ta srdíčka mají dojít?“)
    const srdceText = `${kdoJe} vám ${muz ? "poslal" : "poslala"} srdíčko`;
    const html = STRANKA.replaceAll("{{SRDCE_JSON}}", JSON.stringify(srdceText).replace(/</g, "\\u003c")).replaceAll("{{NADPIS}}", esc(nadpis)).replaceAll("{{CO_SE_DEJE}}", coSeDeje).replaceAll("{{UVOD}}", esc(uvod)).replaceAll("{{ZAKLAD}}", `/r/${s}/${klic}`).replaceAll("{{IKONA}}", esc(nazevIkony(kdo.senior))).replaceAll("{{KDO_JE}}", esc(Object.hasOwn(DATIV, kdo.senior) ? kdo.senior.toLowerCase() : "váš blízký")).replaceAll("{{GEN_TEL}}", esc(gen ?? "vašeho blízkého"));
    return new Response(html, {
      headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store", "referrer-policy": "no-referrer" },
    });
  }
  if (akce === "/manifest" && req.method === "GET") {
    // Aby Android po „Přidat na plochu“ ukázal název Jsme tu a svoji ikonku.
    return new Response(JSON.stringify({
      name: nazevIkony(kdo.senior), short_name: nazevIkony(kdo.senior), lang: "cs",
      start_url: `/r/${s}/${klic}`, scope: `/r/${s}/${klic}`, display: "standalone",
      background_color: "#EEF2FA", theme_color: "#0136AE",
      icons: [
        { src: "/ikona/jsme-tu-192.png?v=4", sizes: "192x192", type: "image/png", purpose: "any maskable" },
        { src: "/ikona/jsme-tu-512.png?v=4", sizes: "512x512", type: "image/png", purpose: "any maskable" },
      ],
    }), { headers: { "content-type": "application/manifest+json", "cache-control": "no-store" } });
  }
  if (akce === "/sw" && req.method === "GET") {
    const zaklad = `/r/${s}/${klic}`;
    const [, zajm] = DATIV[kdo.senior] ?? ["", "mu"];
    const kdoJe = Object.hasOwn(DATIV, kdo.senior) ? kdo.senior : "Váš blízký";
    const text = `${kdoJe} vám ${zajm === "mu" ? "poslal" : "poslala"} srdíčko ❤️`;
    return new Response(SW.replaceAll("{{ZAKLAD}}", JSON.stringify(zaklad)).replaceAll("{{TEXT}}", JSON.stringify(text))
      .replaceAll("{{NAZEV}}", JSON.stringify(nazevIkony(kdo.senior))), {
      headers: { "content-type": "text/javascript; charset=utf-8", "cache-control": "no-store", "service-worker-allowed": zaklad },
    });
  }
  if (akce === "/push" && req.method === "GET") return json({ ok: true, klic: await box.vapidVerejny() });
  if (akce === "/push" && req.method === "POST") {
    const v = (await req.json().catch(() => ({}))) as { endpoint?: unknown };
    const ok = typeof v.endpoint === "string" && (await box.prihlasit(klic, v.endpoint));
    return json({ ok }, ok ? 200 : 400);
  }
  if (akce === "/stav" && req.method === "GET") {
    if (url.searchParams.get("otevreno") === "1") await box.otevreno(klic);
    const p = await box.posledni();
    return json({ ok: true, telefon: await box.telefonNaposledy(), nove: await box.noveSrdce(klic),
      polozky: p.map(({ id, od, druh, popis, cas, videno, srdce }) => ({ id, od, druh, popis, cas, videno, srdce })) });
  }
  if (akce === "/poslat" && req.method === "POST") {
    const delka = Number(req.headers.get("content-length") ?? "0");
    if (delka > MAX_VIDEO + 20_000) return json({ ok: false, chyba: "velke" }, 413);
    let form: FormData;
    try { form = await req.formData(); } catch { return json({ ok: false, chyba: "spatny-dotaz" }, 400); }
    const druh = String(form.get("druh") ?? "");
    const popis = String(form.get("popis") ?? "").trim().slice(0, MAX_TEXT);
    let mime = "text/plain";
    let data: ArrayBuffer | null = null;
    if (druh === "foto" || druh === "hlas" || druh === "video") {
      const f = form.get("soubor");
      if (!f || typeof f === "string") return json({ ok: false, chyba: "chybi-soubor" }, 400);
      mime = (f.type || "").split(";")[0].toLowerCase();
      if (!POVOLENE[druh].includes(mime)) return json({ ok: false, chyba: "typ" }, 415);
      if (f.size > (druh === "video" ? MAX_VIDEO : MAX_SOUBOR)) return json({ ok: false, chyba: "velke" }, 413);
      data = await f.arrayBuffer();
    } else if (druh === "text") {
      if (!popis) return json({ ok: false, chyba: "prazdne" }, 400);
    } else return json({ ok: false, chyba: "druh" }, 400);
    const id = await box.pridat(kdo.jmeno, druh, popis, mime, data);
    if (!id) return json({ ok: false, chyba: "moc" }, 429);
    return json({ ok: true, id });
  }
  return json({ ok: false, chyba: "neznama-adresa" }, 404);
}

/** Oslovení, která nabízí aplikace (Prefs.CALLS), ve 2. pádě: „na telefon mamky“. */
const GENITIV: Record<string, string> = {
  "Mamka": "mamky", "Taťka": "taťky", "Babička": "babičky", "Děda": "dědy", "Váš blízký": "vašeho blízkého",
};

/** Tatáž oslovení ve 3. pádě a zájmeno: „Co pošlete mamce, ukáže se jí…“. */
const DATIV: Record<string, [string, string]> = {
  "Mamka": ["mamce", "jí"], "Taťka": ["taťkovi", "mu"], "Babička": ["babičce", "jí"], "Děda": ["dědovi", "mu"],
  "Váš blízký": ["vašemu blízkému", "mu"],
};

/** Název pod ikonou na ploše: ať je vidět, čí stránka to je (Staňa 8. 12.: dvě ikony „Jsme tu“ se pletly). */
function nazevIkony(senior: string): string {
  return Object.hasOwn(DATIV, senior) && senior !== "Váš blízký" ? "Jsme tu " + senior.toLowerCase() : "Jsme tu";
}

function esc(s: string): string {
  return s.replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]!);
}

/** Service worker stránky Jsme tu: upozornění na srdíčko a červené číslo na ikonce. */
const SW = `const ZAKLAD = {{ZAKLAD}}, TEXT = {{TEXT}}, NAZEV = {{NAZEV}};
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (e) => e.waitUntil(self.clients.claim()));
self.addEventListener("push", (e) => e.waitUntil((async () => {
  let n = 1;
  try { const j = await (await fetch(ZAKLAD + "/stav", { cache: "no-store" })).json(); n = j.nove || 1; } catch (x) {}
  try { if (navigator.setAppBadge) await navigator.setAppBadge(n); } catch (x) {}
  await self.registration.showNotification(NAZEV, { body: TEXT, icon: "/ikona/jsme-tu-192.png?v=4", tag: "jsmetu-srdce" });
})()));
self.addEventListener("notificationclick", (e) => {
  e.notification.close();
  e.waitUntil((async () => {
    const okna = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    for (const o of okna) if (o.url.includes(ZAKLAD)) return o.focus();
    return self.clients.openWindow(ZAKLAD);
  })());
});
`;

const STYL = `
:root{--bg:#EEF2FA;--card:#fff;--ink:#12223D;--muted:#55637E;--accent:#0A4BC8;--ok:#1D7A3A;--bad:#B3261E;--line:#CBD6EA}
@media (prefers-color-scheme:dark){:root{--bg:#0f1716;--card:#1a2422;--ink:#e6efed;--muted:#9fb5b0;--accent:#3fb39e;--ok:#5cc77b;--bad:#f2867d;--line:#2c3b38}}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);font:18px/1.45 system-ui,-apple-system,Segoe UI,Roboto,sans-serif}
main{max-width:560px;margin:0 auto;padding:20px 16px 48px}h1{font-size:28px;margin:8px 0 4px}p{margin:6px 0}
.muted{color:var(--muted);font-size:16px}.card{background:var(--card);border-radius:18px;padding:16px;margin:14px 0;border:1px solid var(--line)}
button,.btn{display:block;width:100%;border:0;border-radius:14px;padding:16px;font:700 20px system-ui,sans-serif;background:var(--accent);color:#fff;cursor:pointer;text-align:center;margin-top:10px}
button.sec{background:transparent;color:var(--accent);border:2px solid var(--accent)}button.rec{background:var(--bad)}
button:disabled{opacity:.5}textarea,input[type=text]{width:100%;font:18px system-ui,sans-serif;padding:12px;border-radius:12px;border:1px solid var(--line);background:var(--bg);color:var(--ink)}
video.nahled{width:100%;max-height:360px;background:#000}img.nahled{max-width:100%;border-radius:12px;margin-top:10px}audio{width:100%;margin-top:10px}
.stav{font-weight:700;margin-top:10px}.ok{color:var(--ok)}.chyba{color:var(--bad)}
li{margin:8px 0;list-style:none}ul{padding:0;margin:0}ol{padding-left:22px;margin:6px 0}ol li{list-style:decimal;margin:4px 0}
summary{cursor:pointer;font-size:19px}
.srdce{border:2px solid var(--bad);background:color-mix(in srgb,var(--bad) 8%,var(--card))}.srdce b{font-size:22px}.srdce p{margin:4px 0}
li .srd{color:var(--bad);font-weight:700}#ticho p b{font-size:inherit}
[hidden]{display:none!important}.meric{display:flex;align-items:center;gap:12px;margin-top:12px;padding:12px;border-radius:14px;background:var(--bg);border:2px solid var(--bad)}
.meric canvas{flex:1 1 0;min-width:0;height:56px;display:block}.meric b{flex:none;white-space:nowrap;font-variant-numeric:tabular-nums;font-size:20px;color:var(--bad)}
.tecka{flex:none;width:16px;height:16px;border-radius:50%;background:var(--bad);animation:blik 1s infinite}
@keyframes blik{50%{opacity:.2}}button.rec.bezi{animation:pulz 1.2s infinite}
@keyframes pulz{50%{box-shadow:0 0 0 8px color-mix(in srgb,var(--bad) 30%,transparent)}}details[open] summary{margin-bottom:8px}button.maly{font-size:17px;padding:10px;margin-top:12px}
button.odkaz{background:transparent;color:var(--accent);font:600 17px system-ui,sans-serif;padding:6px 0;margin:0 0 4px;text-align:left;width:auto;text-decoration:underline}input[type=file]{display:none}`;

const STRANKA_NEPLATNA = `<!doctype html><html lang="cs"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="apple-mobile-web-app-title" content="Jsme tu"><meta name="application-name" content="Jsme tu"><meta name="theme-color" content="#0136AE">
<link rel="icon" type="image/png" href="/ikona/jsme-tu-192.png?v=4"><link rel="apple-touch-icon" href="/ikona/jsme-tu-180.png?v=4">
<title>Jsme tu</title><style>${STYL}</style></head><body><main><h1>Odkaz už neplatí</h1>
<p>Tento odkaz nefunguje. Na telefonu seniora otevřete „Nebojím se“, Pro rodinu, a v části Od rodiny ťukněte na Poslat odkaz znovu.</p></main></body></html>`;

const STRANKA = `<!doctype html><html lang="cs"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex"><meta name="apple-mobile-web-app-title" content="{{IKONA}}"><meta name="application-name" content="{{IKONA}}"><meta name="theme-color" content="#0136AE">
<link rel="icon" type="image/png" href="/ikona/jsme-tu-192.png?v=4"><link rel="apple-touch-icon" href="/ikona/jsme-tu-180.png?v=4">
<link rel="manifest" href="{{ZAKLAD}}/manifest"><title>Jsme tu</title><style>${STYL}</style></head><body><main>
<h1>{{NADPIS}}</h1>
<div class="card srdce" id="ticho" hidden><b>⚠️ Telefon {{GEN_TEL}} se už <span id="tichoDny"></span> nepřipojil.</b>
<p>Co sem pošlete, tam teď nedojde. Nejspíš byla „Nebojím se“ na tom telefonu znovu nainstalovaná a tenhle odkaz už neplatí.</p>
<p>Na tom telefonu otevřete <b>Pro rodinu</b>, sjeďte k části <b>Od rodiny</b> a ťukněte na <b>Poslat odkaz znovu v SMS</b>. Pak otevřete nový odkaz z SMS.</p></div>
<div class="card srdce" id="srdce" hidden></div>
<div class="card" id="zvonek" hidden><b>🔔 Chcete vědět, když vám {{KDO_JE}} pošle srdíčko?</b>
<p class="muted">Na ikonce na ploše se pak ukáže červené číslo a telefon vám to krátce oznámí.</p>
<button id="zvonekZapnout">Zapnout upozornění</button><p class="stav" id="zvonekStav"></p></div>
<div class="card" id="uvodBox">{{CO_SE_DEJE}}</div>
<button class="odkaz" id="uvodZpet" hidden>ⓘ Jak to funguje</button>

<details class="card" id="ulozit" open>
  <summary><b>📌 Nejdřív si tuhle stránku uložte na plochu</b></summary>
  <p class="muted">Ať ji příště nemusíte hledat v SMS. Stačí jednou, zabere to chvilku.</p>
  <div class="navod" data-pro="android">
  <p><b>Android (Chrome):</b></p>
  <ol>
    <li>Vpravo nahoře ťukněte na tři tečky <b>⋮</b>.</li>
    <li>Ťukněte na <b>Přidat na plochu</b> (někde <b>Přidat na úvodní obrazovku</b>).</li>
    <li>Ťukněte na <b>Přidat</b>. Na ploše vám přibude ikona „Jsme tu“.</li>
  </ol>
  </div>
  <div class="navod" data-pro="ios-chrome">
  <p><b>iPhone (Chrome):</b></p>
  <ol>
    <li>Nahoře v řádku s adresou, <b>úplně vpravo</b>, ťukněte na tlačítko <b>Sdílet</b> (čtvereček se šipkou nahoru).</li>
    <li>Dole se otevře nabídka. Vpravo dole ťukněte na ikonku <b>Zobrazit další</b>.</li>
    <li>Najděte <b>Přidat na plochu</b> a ťukněte na to.</li>
    <li>Vpravo nahoře ťukněte na <b>Přidat</b>.</li>
  </ol>
  </div>
  <div class="navod" data-pro="ios-safari">
  <p><b>iPhone (Safari):</b></p>
  <ol>
    <li>Ťukněte na tlačítko <b>Sdílet</b> (čtvereček se šipkou nahoru). Bývá dole uprostřed. Když ho nevidíte, ťukněte nejdřív dole na tři tečky <b>⋯</b>.</li>
    <li>Sjeďte níž a ťukněte na <b>Přidat na plochu</b>.</li>
    <li>Vpravo nahoře ťukněte na <b>Přidat</b>.</li>
  </ol>
  </div>
  <div class="navod" data-pro="ios-jiny">
  <p><b>iPhone (jiný prohlížeč):</b></p>
  <ol>
    <li>Najděte tlačítko <b>Sdílet</b> (čtvereček se šipkou nahoru). Bývá nahoře vedle adresy nebo dole, někdy schované pod <b>⋯</b> nebo <b>☰</b>.</li>
    <li>Sjeďte níž a ťukněte na <b>Přidat na plochu</b>.</li>
    <li>Vpravo nahoře ťukněte na <b>Přidat</b>.</li>
  </ol>
  </div>
  <button class="sec" id="jineNavody" hidden>Mám jiný telefon nebo prohlížeč</button>
  <p class="muted">Když to nejde, uložte si SMS s odkazem nebo si stránku dejte do záložek. Odkaz je jen váš, neposílejte ho dál.</p>
</details>

<p>{{UVOD}}</p>

<div class="card">
  <h2>📷 Fotka</h2>
  <label class="btn" for="foto">Vyfotit nebo vybrat fotku</label>
  <input type="file" id="foto" accept="image/*">
  <img id="nahled" class="nahled" alt="" hidden>
  <p class="muted">Můžete připsat pár slov, přečtou se nahlas:</p>
  <input type="text" id="fotoPopis" maxlength="300" placeholder="Třeba: Tady je Anička na výletě">
  <button id="fotoPoslat" disabled>Poslat fotku</button>
  <p id="fotoStav" class="stav"></p>
</div>

<div class="card">
  <h2>🎬 Video</h2>
  <p class="muted">Krátké video, nejvýš 1 minuta. Delší video se pošle jen jeho první minuta.</p>
  <label class="btn" for="video">Natočit nebo vybrat video</label>
  <input type="file" id="video" accept="video/*">
  <video id="videoNahled" class="nahled" controls playsinline hidden></video>
  <input type="text" id="videoPopis" maxlength="300" placeholder="Můžete připsat pár slov">
  <button id="videoPoslat" disabled>Poslat video</button>
  <p id="videoStav" class="stav"></p>
</div>

<div class="card">
  <h2>🎤 Hlasový vzkaz</h2>
  <p class="muted">Nejvýš 1 minuta.</p>
  <button id="nahrat" class="rec">● Začít nahrávat</button>
  <div class="meric" id="meric" hidden><span class="tecka"></span><canvas id="vlny" height="56"></canvas><b id="cas">0:00</b></div>
  <audio id="poslech" controls hidden></audio>
  <button id="hlasPoslat" disabled>Poslat vzkaz</button>
  <p id="hlasStav" class="stav"></p>
</div>

<div class="card">
  <h2>✍️ Napsat vzkaz</h2>
  <textarea id="text" rows="3" maxlength="300" placeholder="Třeba: Ahoj, v neděli přijedeme na oběd."></textarea>
  <button id="textPoslat">Poslat vzkaz</button>
  <p id="textStav" class="stav"></p>
</div>

<div class="card">
  <h2>Co už odešlo</h2>
  <ul id="seznam"><li class="muted">Načítám…</li></ul>
  <button class="sec" id="obnovit">Obnovit</button>
</div>
<p class="muted">Fotky a vzkazy se samy smažou po 30 dnech. Odkaz je jen pro vás, nikomu ho neposílejte.</p>
</main>
<script>
const zaklad = location.pathname.replace(/\\/$/, "");
const $ = (id) => document.getElementById(id);
function stav(el, text, ok) { el.textContent = text; el.className = "stav " + (ok ? "ok" : "chyba"); }
async function poslat(fd, el, tlacitko, zprava) {
  tlacitko.disabled = true; stav(el, zprava || "Posílám…", true);
  try {
    const r = await fetch(zaklad + "/poslat", { method: "POST", body: fd });
    const j = await r.json().catch(() => ({}));
    if (r.ok && j.ok) { stav(el, "✓ Odesláno. Na telefonu se to ukáže do 15 minut.", true); nacist(); return true; }
    const proc = { velke: "Soubor je moc velký.", typ: "Tento druh souboru neumím poslat.", moc: "Dnes už odešlo moc věcí, zkuste to zítra." }[j.chyba];
    stav(el, proc || "Nepodařilo se odeslat, zkuste to znovu.", false);
  } catch (e) { stav(el, "Není připojení k internetu, zkuste to znovu.", false); }
  tlacitko.disabled = false; return false;
}

// Návod k uložení: na začátku otevřený. Když je stránka už spuštěná z plochy, jen zavřený nadpis.
// Spuštěná z plochy: krok a návod „uložte na plochu“ vůbec neukazovat (Staňa 7. 12.: už to na ploše mám).
const zPlochy = !!(window.navigator.standalone || (window.matchMedia && matchMedia("(display-mode: standalone)").matches));
if (zPlochy) { $("ulozit").hidden = true; document.querySelectorAll(".krok-ulozit").forEach((li) => { li.hidden = true; }); }
// Úvodní kartu jde schovat; zůstane jen malý odkaz „Jak to funguje“, kterým se zase ukáže.
const KLIC_UVOD = "jsmetu-uvod-schovano";
function uvodSchovany(ano) {
  $("uvodBox").hidden = ano; $("uvodZpet").hidden = !ano;
  if (!zPlochy) $("ulozit").hidden = ano;
  try { ano ? localStorage.setItem(KLIC_UVOD, "1") : localStorage.removeItem(KLIC_UVOD); } catch (e) {}
}
$("uvodSchovat").onclick = () => uvodSchovany(true);
$("uvodZpet").onclick = () => { uvodSchovany(false); window.scrollTo(0, 0); };
try { if (localStorage.getItem(KLIC_UVOD) === "1") uvodSchovany(true); } catch (e) {}
// Ukázat jen návod pro telefon a prohlížeč, ve kterém je stránka otevřená
(function () {
  const ua = navigator.userAgent;
  const ios = /iPhone|iPad|iPod/.test(ua) || (/Macintosh/.test(ua) && navigator.maxTouchPoints > 1);
  let pro = "";
  if (ios) pro = /CriOS/.test(ua) ? "ios-chrome" : /FxiOS|EdgiOS|OPiOS|YaBrowser|GSA/.test(ua) ? "ios-jiny" : "ios-safari";
  else if (/Android/.test(ua)) pro = "android";
  if (!pro) return;
  const navody = document.querySelectorAll(".navod");
  navody.forEach((n) => { n.hidden = n.dataset.pro !== pro; });
  $("jineNavody").hidden = false;
  $("jineNavody").addEventListener("click", () => { navody.forEach((n) => { n.hidden = false; }); $("jineNavody").hidden = true; });
})();

// Fotka: zmenšit v telefonu, ať se posílá rychle
let fotka = null;
$("foto").addEventListener("change", async () => {
  const f = $("foto").files[0]; if (!f) return;
  stav($("fotoStav"), "Připravuji fotku…", true);
  try {
    const bmp = await createImageBitmap(f, { imageOrientation: "from-image" });
    const k = Math.min(1, 1600 / Math.max(bmp.width, bmp.height));
    const c = document.createElement("canvas");
    c.width = Math.round(bmp.width * k); c.height = Math.round(bmp.height * k);
    c.getContext("2d").drawImage(bmp, 0, 0, c.width, c.height);
    fotka = await new Promise((ok) => c.toBlob(ok, "image/jpeg", 0.82));
    $("nahled").src = URL.createObjectURL(fotka); $("nahled").hidden = false;
    $("fotoPoslat").disabled = false; stav($("fotoStav"), "", true);
  } catch (e) { stav($("fotoStav"), "Fotku se nepodařilo načíst.", false); }
});
$("fotoPoslat").addEventListener("click", async () => {
  if (!fotka) return;
  const fd = new FormData(); fd.append("druh", "foto"); fd.append("popis", $("fotoPopis").value); fd.append("soubor", fotka, "fotka.jpg");
  if (await poslat(fd, $("fotoStav"), $("fotoPoslat"))) { fotka = null; $("nahled").hidden = true; $("fotoPopis").value = ""; $("foto").value = ""; }
});

// Video: velké nebo dlouhé video se v telefonu zmenší (asi 1 Mb/s, nejvýš 1280 bodů), ať se vejde a posílá rychle
const VIDEO_MAX = 20000000, VIDEO_RYCHLE = 6000000, VIDEO_DELKA = 60;
const VIDEO_TYPY = ["video/webm", "video/mp4", "video/quicktime", "video/3gpp"];
let video = null, videoDelka = 0;
function delkaVidea(url) {
  return new Promise((ok) => {
    const v = document.createElement("video"); v.preload = "metadata"; v.muted = true;
    v.onloadedmetadata = () => ok(isFinite(v.duration) ? v.duration : 0);
    v.onerror = () => ok(-1); v.src = url;
  });
}
function umiZmensit() {
  return !!(window.MediaRecorder && HTMLCanvasElement.prototype.captureStream && (window.AudioContext || window.webkitAudioContext));
}
async function zmensit(soubor, el) {
  const url = URL.createObjectURL(soubor);
  const v = document.createElement("video"); v.playsInline = true; v.src = url;
  await new Promise((ok, chyba) => { v.onloadedmetadata = ok; v.onerror = chyba; });
  // 960 bodů stačí na telefon a telefon rodiny to zvládne plynule (1280 se na iPhonu sekalo)
  const k = Math.min(1, 960 / Math.max(v.videoWidth || 960, v.videoHeight || 540));
  const c = document.createElement("canvas");
  c.width = Math.round((v.videoWidth || 1280) * k / 2) * 2; c.height = Math.round((v.videoHeight || 720) * k / 2) * 2;
  const g = c.getContext("2d");
  const proud = c.captureStream(30);
  const Ctx = window.AudioContext || window.webkitAudioContext;
  const ctx = new Ctx();
  try {
    const zdroj = ctx.createMediaElementSource(v), cil = ctx.createMediaStreamDestination();
    zdroj.connect(cil); // do reproduktoru ne, zmenšuje se potichu
    cil.stream.getAudioTracks().forEach((t) => proud.addTrack(t));
  } catch (e) { }
  const typ = ["video/webm;codecs=vp8,opus", "video/webm", "video/mp4;codecs=avc1,mp4a", "video/mp4"].find((t) => MediaRecorder.isTypeSupported(t)) || "";
  const r = new MediaRecorder(proud, Object.assign({ videoBitsPerSecond: 1500000, audioBitsPerSecond: 64000 }, typ ? { mimeType: typ } : {}));
  const casti = [];
  r.ondataavailable = (e) => { if (e.data.size) casti.push(e.data); };
  const hotovo = new Promise((ok) => { r.onstop = ok; });
  const konec = Math.min(v.duration || VIDEO_DELKA, VIDEO_DELKA);
  let bezi = true;
  const kresli = () => {
    if (!bezi) return;
    g.drawImage(v, 0, 0, c.width, c.height);
    stav(el, "Zmenšuji video… " + Math.min(100, Math.round(100 * v.currentTime / konec)) + " %", true);
    if (v.currentTime >= konec || v.ended) { bezi = false; v.pause(); r.state === "recording" && r.stop(); return; }
    // Kreslit každý opravdový snímek videa (plynulé), jinak aspoň podle obrazovky
    if (v.requestVideoFrameCallback) v.requestVideoFrameCallback(kresli); else requestAnimationFrame(kresli);
  };
  v.onended = () => { if (bezi) { bezi = false; r.state === "recording" && r.stop(); } };
  await ctx.resume().catch(() => {});
  r.start(1000);
  await v.play();
  kresli();
  await hotovo;
  ctx.close().catch(() => {}); URL.revokeObjectURL(url);
  return new Blob(casti, { type: (r.mimeType || typ || "video/webm").split(";")[0] });
}
$("video").addEventListener("change", async () => {
  const f = $("video").files[0]; if (!f) return;
  video = f; $("videoPoslat").disabled = true;
  const url = URL.createObjectURL(f);
  videoDelka = await delkaVidea(url);
  $("videoNahled").src = url; $("videoNahled").hidden = false;
  const typOk = VIDEO_TYPY.includes((f.type || "").split(";")[0].toLowerCase());
  // Video z iPhonu (.mov) bývá v HEVC/HDR, které starší Android přehrává trhaně: vždycky převést
  const zIphonu = (f.type || "").toLowerCase().startsWith("video/quicktime");
  const potrebaZmensit = f.size > VIDEO_RYCHLE || videoDelka > VIDEO_DELKA + 2 || !typOk || (zIphonu && umiZmensit());
  if (potrebaZmensit && !umiZmensit() && (f.size > VIDEO_MAX || !typOk)) {
    video = null; stav($("videoStav"), "Video je moc velké a tento prohlížeč ho neumí zmenšit. Zkuste kratší video nebo prohlížeč Chrome.", false); return;
  }
  $("videoPoslat").disabled = false;
  stav($("videoStav"), potrebaZmensit && umiZmensit() ? "Po ťuknutí na Poslat se video nejdřív zmenší, chvilku to potrvá. Nechte stránku otevřenou." : "", true);
});
$("videoPoslat").addEventListener("click", async () => {
  if (!video) return;
  const b = $("videoPoslat"); b.disabled = true;
  let soubor = video, jmeno = video.name || "video";
  const typOk = VIDEO_TYPY.includes((video.type || "").split(";")[0].toLowerCase());
  const zIphonu = (video.type || "").toLowerCase().startsWith("video/quicktime");
  if ((video.size > VIDEO_RYCHLE || videoDelka > VIDEO_DELKA + 2 || !typOk || zIphonu) && umiZmensit()) {
    try {
      $("videoNahled").pause();
      soubor = await zmensit(video, $("videoStav"));
      jmeno = "video." + (soubor.type.includes("mp4") ? "mp4" : "webm");
    } catch (e) {
      if (video.size > VIDEO_MAX || !typOk) { stav($("videoStav"), "Video se nepodařilo zmenšit. Zkuste kratší video.", false); b.disabled = false; return; }
      soubor = video;
    }
  }
  if (soubor.size > VIDEO_MAX) { stav($("videoStav"), "Video je i po zmenšení moc velké. Zkuste kratší.", false); b.disabled = false; return; }
  const fd = new FormData(); fd.append("druh", "video"); fd.append("popis", $("videoPopis").value); fd.append("soubor", soubor, jmeno);
  if (await poslat(fd, $("videoStav"), b, "Posílám video… může to trvat i minutu.")) { video = null; $("videoNahled").pause(); $("videoNahled").hidden = true; $("videoPopis").value = ""; $("video").value = ""; }
});

// Hlas: při nahrávání je vidět vlnění podle hlasu a čas, ať je jasné, že to slyší
let rec = null, kusy = [], zvuk = null, casovac = null, ac = null, kresleni = 0;
function meric(proud) {
  const cv = $("vlny"), g = cv.getContext("2d");
  cv.width = cv.clientWidth * (window.devicePixelRatio || 1); cv.height = 56 * (window.devicePixelRatio || 1);
  let an = null, data = null;
  try {
    an = ac.createAnalyser(); an.fftSize = 1024; an.smoothingTimeConstant = 0.6;
    ac.createMediaStreamSource(proud).connect(an); data = new Uint8Array(an.fftSize);
  } catch (e) { an = null; }
  const pruhu = 28, hist = new Array(pruhu).fill(0), start = Date.now();
  let ticho = Date.now(), krok = 0;
  const barva = getComputedStyle(document.documentElement).getPropertyValue("--bad").trim() || "#B3261E";
  function snimek() {
    const t = Math.floor((Date.now() - start) / 1000);
    $("cas").textContent = Math.floor(t / 60) + ":" + String(t % 60).padStart(2, "0") + " / 1:00";
    if (an) {
      an.getByteTimeDomainData(data);
      let sum = 0; for (let i = 0; i < data.length; i++) { const v = (data[i] - 128) / 128; sum += v * v; }
      const hl = Math.min(1, Math.sqrt(sum / data.length) * 6);
      if (++krok % 3 === 0) { hist.shift(); hist.push(hl); }
      if (hl > 0.08) ticho = Date.now();
      if (Date.now() - ticho > 4000) stav($("hlasStav"), "Neslyším vás. Mluvte blíž k telefonu.", false);
      else stav($("hlasStav"), "Nahrávám… slyším vás, mluvte.", true);
    } else {
      // Když prohlížeč nedovolí měřit hlas, aspoň ať se to hýbe
      if (++krok % 3 === 0) { hist.shift(); hist.push(0.25 + 0.2 * Math.sin(krok / 6)); }
    }
    const w = cv.width, h = cv.height, sir = w / pruhu;
    g.clearRect(0, 0, w, h); g.fillStyle = barva;
    hist.forEach((v, i) => { const vy = Math.max(h * 0.08, v * h); g.fillRect(i * sir + sir * 0.2, (h - vy) / 2, sir * 0.6, vy); });
    kresleni = requestAnimationFrame(snimek);
  }
  snimek();
}
function zastavitMeric() {
  cancelAnimationFrame(kresleni); $("meric").hidden = true; $("nahrat").classList.remove("bezi");
  if (ac) { ac.close().catch(() => {}); ac = null; }
}
$("nahrat").addEventListener("click", async () => {
  if (rec && rec.state === "recording") { rec.stop(); return; }
  // AudioContext vytvořit hned po ťuknutí, jinak ho iPhone nechá zamčený
  try { const AC = window.AudioContext || window.webkitAudioContext; ac = AC ? new AC() : null; if (ac && ac.state === "suspended") ac.resume(); } catch (e) { ac = null; }
  try {
    const proud = await navigator.mediaDevices.getUserMedia({ audio: true });
    const typ = ["audio/webm;codecs=opus", "audio/mp4", "audio/webm", "audio/ogg;codecs=opus"].find((t) => window.MediaRecorder && MediaRecorder.isTypeSupported(t)) || "";
    rec = new MediaRecorder(proud, typ ? { mimeType: typ } : undefined);
    kusy = [];
    rec.ondataavailable = (e) => { if (e.data.size) kusy.push(e.data); };
    rec.onstop = () => {
      clearTimeout(casovac); zastavitMeric(); proud.getTracks().forEach((t) => t.stop());
      zvuk = new Blob(kusy, { type: (rec.mimeType || "audio/webm").split(";")[0] });
      $("poslech").src = URL.createObjectURL(zvuk); $("poslech").hidden = false;
      $("hlasPoslat").disabled = false; $("nahrat").textContent = "● Nahrát znovu";
      stav($("hlasStav"), "Nahráno. Můžete si to pustit, pak ťukněte na Poslat vzkaz.", true);
    };
    rec.start(); $("nahrat").textContent = "■ Zastavit nahrávání"; $("nahrat").classList.add("bezi");
    $("poslech").hidden = true; $("hlasPoslat").disabled = true;
    $("meric").hidden = false; stav($("hlasStav"), "Nahrávám… mluvte.", true);
    if (ac) meric(proud); else { ac = null; meric(proud); }
    casovac = setTimeout(() => rec.state === "recording" && rec.stop(), 60000);
  } catch (e) { zastavitMeric(); stav($("hlasStav"), "Mikrofon nejde zapnout. Povolte ho v prohlížeči.", false); }
});
$("hlasPoslat").addEventListener("click", async () => {
  if (!zvuk) return;
  const fd = new FormData(); fd.append("druh", "hlas"); fd.append("soubor", zvuk, "vzkaz");
  if (await poslat(fd, $("hlasStav"), $("hlasPoslat"))) { zvuk = null; $("poslech").hidden = true; $("nahrat").textContent = "● Začít nahrávat"; }
});

// Text
$("textPoslat").addEventListener("click", async () => {
  const t = $("text").value.trim(); if (!t) return;
  const fd = new FormData(); fd.append("druh", "text"); fd.append("popis", t);
  if (await poslat(fd, $("textStav"), $("textPoslat"))) $("text").value = "";
  $("textPoslat").disabled = false;
});

// Co už odešlo + srdíčka od seniora nahoře
const srdceText = {{SRDCE_JSON}};
const CO = { foto: "📷 Fotka", video: "🎬 Video", hlas: "🎤 Hlasový vzkaz", text: "✍️ Vzkaz" };
function kdy(ms) { const d = new Date(ms); return d.toLocaleDateString("cs-CZ") + " " + d.toLocaleTimeString("cs-CZ", { hour: "2-digit", minute: "2-digit" }); }
async function nacist() {
  try {
    // Stránka je vidět: srdíčka považovat za přečtená a smazat červené číslo na ikonce
    const j = await (await fetch(zaklad + "/stav" + (document.hidden ? "" : "?otevreno=1"), { cache: "no-store" })).json();
    if (!document.hidden && navigator.clearAppBadge) navigator.clearAppBadge().catch(() => {});
    const ul = $("seznam"); ul.innerHTML = "";
    // Srdíčka za posledních 7 dní ukázat hned pod nadpisem
    const tyden = Date.now() - 7 * 864e5;
    const srdce = j.polozky.filter((p) => p.srdce && p.srdce > tyden);
    const box = $("srdce"); box.innerHTML = "";
    if (srdce.length) {
      const h = document.createElement("b"); h.textContent = "❤️ " + srdceText; box.appendChild(h);
      for (const p of srdce) {
        const r = document.createElement("p");
        r.textContent = "na " + (CO[p.druh] || p.druh) + (p.popis ? " „" + p.popis.slice(0, 40) + "“" : "") + " · " + kdy(p.srdce);
        box.appendChild(r);
      }
    }
    box.hidden = !srdce.length;
    // Telefon seniora se dlouho neozval (víc než 2 dny): nejspíš přeinstalace, tahle schránka je opuštěná
    const ticho = j.telefon ? Date.now() - j.telefon : 0;
    if (ticho > 2 * 864e5) { const d = Math.floor(ticho / 864e5); $("tichoDny").textContent = d + (d < 5 ? " dny" : " dní"); }
    $("ticho").hidden = !(ticho > 2 * 864e5);
    if (!j.polozky.length) { ul.innerHTML = '<li class="muted">Zatím nic.</li>'; return; }
    for (const p of j.polozky) {
      const li = document.createElement("li");
      li.textContent = (CO[p.druh] || p.druh) + " · " + p.od + " · " + kdy(p.cas) + " · " + (p.videno ? "viděno ✓" : "zatím neviděno");
      if (p.srdce) { const sp = document.createElement("span"); sp.className = "srd"; sp.textContent = " · ❤️ srdíčko"; li.appendChild(sp); }
      ul.appendChild(li);
    }
  } catch (e) { }
}
$("obnovit").addEventListener("click", nacist);

// Upozornění na srdíčko (Web Push). iPhone je umí jen u stránky otevřené z plochy.
function klicZ(b64) {
  const t = atob(b64.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((b64.length + 3) % 4));
  return Uint8Array.from(t, (c) => c.charCodeAt(0));
}
async function prihlasit() {
  const reg = await navigator.serviceWorker.ready;
  let sub = await reg.pushManager.getSubscription();
  if (!sub) {
    const k = await (await fetch(zaklad + "/push", { cache: "no-store" })).json();
    sub = await reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: klicZ(k.klic) });
  }
  const r = await fetch(zaklad + "/push", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ endpoint: sub.endpoint }) });
  return r.ok;
}
if ("serviceWorker" in navigator && "PushManager" in window && "Notification" in window) {
  navigator.serviceWorker.register(zaklad + "/sw", { scope: zaklad }).then(() => {
    if (Notification.permission === "granted") prihlasit().catch(() => {});
    else if (Notification.permission === "default") $("zvonek").hidden = false;
  }).catch(() => {});
  $("zvonekZapnout").addEventListener("click", async () => {
    $("zvonekZapnout").disabled = true;
    try {
      const p = await Notification.requestPermission();
      if (p !== "granted") { stav($("zvonekStav"), "Upozornění nejsou povolená. Zapnout je jde v Nastavení telefonu.", false); return; }
      if (await prihlasit()) { stav($("zvonekStav"), "✓ Upozornění zapnutá.", true); setTimeout(() => { $("zvonek").hidden = true; }, 4000); }
      else stav($("zvonekStav"), "Nepodařilo se, zkuste to znovu.", false);
    } catch (e) { stav($("zvonekStav"), "Nepodařilo se, zkuste to znovu.", false); }
    $("zvonekZapnout").disabled = false;
  });
}
nacist();
// Když je stránka otevřená, každou minutu se podívat, jestli nepřišlo srdíčko
setInterval(() => { if (!document.hidden) nacist(); }, 60000);
document.addEventListener("visibilitychange", () => { if (!document.hidden) nacist(); });
</script></body></html>`;

/** Upozornění se posílají jen skutečným push službám prohlížečů (Chrome, Firefox, Safari, Edge), nikam jinam. */
export function pushSluzba(host: string): boolean {
  const h = host.toLowerCase();
  return h === "fcm.googleapis.com" || h === "updates.push.services.mozilla.com" || h === "web.push.apple.com" ||
    h.endsWith(".push.apple.com") || h.endsWith(".notify.windows.com");
}
