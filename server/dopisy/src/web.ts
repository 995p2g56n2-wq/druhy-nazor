/**
 * Nebojím se: rychlé ověření odkazu ze zprávy (adresa /web).
 *
 * Aplikace pošle jen adresy webů z podezřelé zprávy (ne text zprávy, ne číslo odesílatele) a dostane:
 * - jak je web starý (podvodné weby bývají založené pár dní předem), podle veřejné databáze domén RDAP,
 * - kam vede zkrácený odkaz (bit.ly a podobné), aby aplikace mohla zkontrolovat skutečný cíl.
 *
 * Nic se tu neukládá kromě krátké mezipaměti Cloudflare (stáří domény na den), aby se databáze
 * domén neptala pořád dokola.
 */
import { prekroceno, type LimitEnv } from "./limit";

export interface WebEnv extends LimitEnv {
  POSTARANO_KLIC: string;
}

const CESTA = "/web";
const MAX_ADRES = 5;
/** Jak dlouho nejvýš čekat na jednu odpověď cizího serveru. Aplikace čeká celkem nejvýš 4 s. */
const CEKANI_MS = 1_800;

/** Zkracovače odkazů: jen u nich server odkaz otevře (jinak by se dal zneužít k otevírání čehokoli). */
const ZKRACOVACE = new Set([
  "bit.ly", "bitly.com", "tinyurl.com", "t.ly", "is.gd", "cutt.ly", "shorturl.at", "rb.gy", "goo.gl", "ow.ly", "buff.ly",
  "tiny.cc", "s.id", "t.co", "qrco.de", "surl.li", "u.to", "clck.ru", "shorturl.gg", "short.gy", "tny.sh", "temu.to",
]);

/** Koncovky, kde je doména o úroveň delší (neco.co.uk). Pro české a běžné stačí poslední dvě části. */
const DVOJITE = new Set(["co.uk", "org.uk", "com.br", "com.au", "co.jp", "com.pl", "com.tr", "com.ua", "co.in", "com.cn"]);

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), { status, headers: { "content-type": "application/json; charset=utf-8" } });
}

const HOST = /^(?=.{3,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,24}$/;

/** „www.akce.neco.cz“ → „neco.cz“ */
export function domena(host: string): string {
  const casti = host.toLowerCase().replace(/\.$/, "").split(".");
  const dve = casti.slice(-2).join(".");
  return DVOJITE.has(dve) && casti.length >= 3 ? casti.slice(-3).join(".") : dve;
}

async function sCasovacem(url: string, init: RequestInit = {}): Promise<Response> {
  return fetch(url, { ...init, signal: AbortSignal.timeout(CEKANI_MS) });
}

const UA = "NebojimSe-kontrola-odkazu/1.0";

let iana: { cas: number; mapa: Map<string, string> } | null = null;

/** Adresa databáze RDAP pro koncovku podle seznamu IANA (data.iana.org/rdap/dns.json), v paměti na den. */
async function rdapServer(koncovka: string): Promise<string | null> {
  if (koncovka === "cz") return "https://rdap.nic.cz/";
  try {
    if (!iana || Date.now() - iana.cas > 86_400_000) {
      const r = await sCasovacem("https://data.iana.org/rdap/dns.json", { headers: { "user-agent": UA }, cf: { cacheTtl: 86_400 } } as RequestInit);
      if (!r.ok) return null;
      const data = (await r.json()) as { services: [string[], string[]][] };
      const mapa = new Map<string, string>();
      for (const [koncovky, adresy] of data.services) {
        const https = adresy.find((a) => a.startsWith("https://"));
        if (!https) continue;
        for (const k of koncovky) mapa.set(k.toLowerCase(), https.endsWith("/") ? https : https + "/");
      }
      iana = { cas: Date.now(), mapa };
    }
    return iana.mapa.get(koncovka.toLowerCase()) ?? null;
  } catch {
    return null;
  }
}

/** Kolik dní je doména registrovaná, nebo null, když to nejde zjistit. */
async function stariDni(dom: string): Promise<number | null> {
  const klic = new Request(`https://mezipamet.nebojimse/web/${dom}`);
  const cache = (caches as unknown as { default: Cache }).default;
  try {
    const ulozeno = await cache.match(klic);
    if (ulozeno) {
      const d = (await ulozeno.json()) as { zalozeno: string | null };
      return d.zalozeno ? Math.floor((Date.now() - Date.parse(d.zalozeno)) / 86_400_000) : null;
    }
  } catch { /* mezipaměť nevadí */ }

  let zalozeno: string | null = null;
  try {
    // Správnou databázi pro koncovku (.cz → CZ.NIC, .com → Verisign…) určí veřejný seznam IANA
    const zaklad = await rdapServer(dom.split(".").pop() ?? "");
    const url = zaklad ? `${zaklad}domain/${dom}` : `https://rdap.org/domain/${dom}`;
    const r = await sCasovacem(url, { headers: { accept: "application/rdap+json", "user-agent": UA }, redirect: "follow" });
    if (!r.ok) console.log(`RDAP ${dom}: ${r.status}`);
    if (r.ok) {
      const data = (await r.json()) as { events?: { eventAction?: string; eventDate?: string }[] };
      const reg = data.events?.find((e) => e.eventAction === "registration")?.eventDate;
      if (reg && !Number.isNaN(Date.parse(reg))) zalozeno = reg;
    }
  } catch { /* nedostupné nebo pomalé: nevíme */ }

  if (zalozeno) {
    try {
      await cache.put(klic, new Response(JSON.stringify({ zalozeno }), { headers: { "cache-control": "max-age=86400" } }));
    } catch { /* nevadí */ }
  }
  return zalozeno ? Math.floor((Date.now() - Date.parse(zalozeno)) / 86_400_000) : null;
}

/** Kam vede zkrácený odkaz: projde nejvýš 5 přesměrování a vrátí cílový web, nebo null. */
async function cil(adresa: string): Promise<string | null> {
  let url = `https://${adresa}`;
  let posledni: string | null = null;
  for (let i = 0; i < 5; i++) {
    let r: Response;
    try {
      r = await sCasovacem(url, { method: "GET", redirect: "manual", headers: { "user-agent": UA } });
    } catch {
      return posledni;
    }
    const kam = r.headers.get("location");
    if (r.status < 300 || r.status >= 400 || !kam) return posledni;
    try {
      const dalsi = new URL(kam, url);
      posledni = dalsi.hostname.toLowerCase();
      // Dál jdeme jen přes další zkracovače, cílovou stránku samotnou neotevíráme
      if (!ZKRACOVACE.has(posledni.replace(/^www\./, ""))) return posledni;
      url = dalsi.toString();
    } catch {
      return posledni;
    }
  }
  return posledni;
}

type Vysledek = { adresa: string; cil: string | null; domena: string; dni: number | null };

/** Vrátí odpověď pro adresu /web, jinak null (pak to obslouží zbytek serveru). */
export async function web(req: Request, env: WebEnv): Promise<Response | null> {
  const url = new URL(req.url);
  if (url.pathname !== CESTA) return null;
  if (req.method !== "POST") return json({ ok: false, chyba: "neznama-adresa" }, 404);
  if (req.headers.get("x-postarano") !== env.POSTARANO_KLIC) return json({ ok: false, chyba: "klic" }, 403);
  // Jedna SMS = jeden dotaz; 30 za minutu z jedné adresy bohatě stačí
  if (await prekroceno(env, undefined, "web", 30, req)) return json({ ok: false, chyba: "pretizeno" }, 429);

  let vstup: { adresy?: unknown };
  try {
    vstup = await req.json();
  } catch {
    return json({ ok: false, chyba: "spatny-dotaz" }, 400);
  }
  const adresy = Array.isArray(vstup.adresy) ? vstup.adresy : [];
  const platne = adresy
    .filter((a): a is string => typeof a === "string" && a.length <= 300)
    // Malými písmeny jen adresa webu: cesta zkráceného odkazu rozlišuje velká a malá písmena (bit.ly/3wP1x)
    .map((a) => a.trim().replace(/^https?:\/\//i, ""))
    .map((a) => a.split("/")[0].toLowerCase() + a.slice(a.split("/")[0].length))
    .filter((a) => HOST.test(a.split("/")[0]))
    .slice(0, MAX_ADRES);
  if (platne.length === 0) return json({ ok: false, chyba: "spatny-dotaz" }, 400);

  const vysledky: Vysledek[] = await Promise.all(platne.map(async (a) => {
    const host = a.split("/")[0].replace(/^www\./, "");
    const cesta = a.slice(a.split("/")[0].length);
    const kam = ZKRACOVACE.has(host) && cesta.length > 1 ? await cil(host + cesta) : null;
    const dom = domena(kam ?? host);
    const dni = ZKRACOVACE.has(dom) ? null : await stariDni(dom);
    return { adresa: a, cil: kam, domena: dom, dni };
  }));
  return json({ ok: true, vysledky });
}
