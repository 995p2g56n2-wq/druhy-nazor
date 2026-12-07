/**
 * Zvědavé oko: aplikace na vlastní adrese bez Claude (…workers.dev/zvedave-oko/) a rozpoznání
 * fotky přes Claude (/oko). Nic společného s dopisy, jen sdílí stejný server a klíč k Claude
 * (ANTHROPIC_API_KEY), aby se nemusel zakládat druhý.
 *
 * Aplikace pošle fotku (JPEG v base64) a jedno ze dvou svých zadání. Jiná zadání server
 * odmítne, aby tudy nešlo volat Claude na cokoli. Nic se tu neukládá.
 */
import Anthropic from "@anthropic-ai/sdk";
import { STRANKA, MANIFEST, IKONY } from "./oko-stranka";
import { prekroceno, type Omezovac, type LimitEnv } from "./limit";

export interface OkoEnv extends LimitEnv {
  ANTHROPIC_API_KEY: string;
  LIMIT_OKO?: Omezovac;
}

const CESTA = "/oko";
/** Klíč aplikace (není tajný, je vidět ve stránce; jen odradí náhodné návštěvníky). */
const KLIC = "zvedave-oko-v1";
const POVOLENE_ADRESY = ["https://postarano-dopisy.fg95f6rkp6.workers.dev", "https://995p2g56n2-wq.github.io"];
const STRANKY = "/zvedave-oko";
/** Začátky obou zadání z aplikace (výběr věcí na fotce, povídání o vybrané věci). */
const ZACATKY_ZADANI = ["Podívej se na fotku a vypiš", "Jsi průvodce zábavné vzdělávací aplikace."];
/** Obě zadání z aplikace mají kolem 2 000 znaků, delší text sem aplikace nikdy nepošle. */
const MAX_ZADANI = 4_000;
const MAX_FOTKA = 3_000_000; // znaků base64, asi 2,2 MB
/** Od 6. 12. 2026 levný model Haiku (asi 2 haléře za fotku místo 80). */
const MODEL = "claude-haiku-5-5";

function hlavicky(origin: string | null): Record<string, string> {
  const h: Record<string, string> = { "content-type": "application/json; charset=utf-8", vary: "Origin" };
  if (origin && POVOLENE_ADRESY.includes(origin)) {
    h["access-control-allow-origin"] = origin;
    h["access-control-allow-methods"] = "POST, OPTIONS";
    h["access-control-allow-headers"] = "content-type, x-oko";
    h["access-control-max-age"] = "86400";
  }
  return h;
}

function odpoved(origin: string | null, data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), { status, headers: hlavicky(origin) });
}

/** Vytáhne JSON z odpovědi modelu (i když je obalený ```json … ```). */
function vytahniJson(text: string): unknown {
  const t = text.trim().replace(/^```(?:json)?\s*/i, "").replace(/\s*```$/, "");
  try {
    return JSON.parse(t);
  } catch {
    const a = t.indexOf("{"), b = t.lastIndexOf("}");
    if (a >= 0 && b > a) {
      try {
        return JSON.parse(t.slice(a, b + 1));
      } catch {
        /* níž */
      }
    }
    throw new Error("neni-json");
  }
}

/** Samotná aplikace: stránka, manifest a ikonky na plochu. */
function stranka(req: Request, cesta: string): Response {
  if (req.method !== "GET" && req.method !== "HEAD") return new Response(null, { status: 405 });
  if (cesta === "") return Response.redirect(new URL(STRANKY + "/", req.url).toString(), 301);
  const cache = { "cache-control": "public, max-age=300" };
  if (cesta === "/" || cesta === "/index.html")
    return new Response(STRANKA, { headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-cache" } });
  if (cesta === "/manifest.webmanifest")
    return new Response(MANIFEST, { headers: { "content-type": "application/manifest+json", ...cache } });
  const ikona = IKONY[cesta.slice(1)];
  if (ikona) {
    const bajty = Uint8Array.from(atob(ikona), (c) => c.charCodeAt(0));
    return new Response(bajty, { headers: { "content-type": "image/png", ...cache } });
  }
  return new Response("Nenalezeno", { status: 404 });
}

/** Vrátí odpověď pro adresu /oko, jinak null (pak to obslouží zbytek serveru). */
export async function oko(req: Request, env: OkoEnv): Promise<Response | null> {
  const url = new URL(req.url);
  if (url.pathname === STRANKY || url.pathname.startsWith(STRANKY + "/")) return stranka(req, url.pathname.slice(STRANKY.length));
  if (url.pathname !== CESTA) return null;
  const origin = req.headers.get("origin");

  if (req.method === "OPTIONS") return new Response(null, { status: 204, headers: hlavicky(origin) });
  if (req.method !== "POST") return odpoved(origin, { ok: false, chyba: "neznama-adresa" }, 404);
  if (req.headers.get("x-oko") !== KLIC) return odpoved(origin, { ok: false, chyba: "klic" }, 403);
  if (!origin || !POVOLENE_ADRESY.includes(origin)) return odpoved(origin, { ok: false, chyba: "adresa" }, 403);
  if (await prekroceno(env, env.LIMIT_OKO, "oko", 20, req)) return odpoved(origin, { ok: false, chyba: "pretizeno" }, 429);
  if (!env.ANTHROPIC_API_KEY) return odpoved(origin, { ok: false, chyba: "nenastaveno" }, 503);

  let vstup: { zadani?: unknown; fotka?: unknown };
  try {
    vstup = await req.json();
  } catch {
    return odpoved(origin, { ok: false, chyba: "spatny-dotaz" }, 400);
  }
  const zadani = typeof vstup.zadani === "string" ? vstup.zadani : "";
  const fotka = typeof vstup.fotka === "string" ? vstup.fotka : "";
  if (!zadani || zadani.length > MAX_ZADANI || !ZACATKY_ZADANI.some((z) => zadani.startsWith(z)))
    return odpoved(origin, { ok: false, chyba: "spatne-zadani" }, 400);
  if (!fotka || fotka.length > MAX_FOTKA || !/^[A-Za-z0-9+/=]+$/.test(fotka))
    return odpoved(origin, { ok: false, chyba: "spatna-fotka" }, 400);

  const client = new Anthropic({ apiKey: env.ANTHROPIC_API_KEY, maxRetries: 1, timeout: 60_000 });
  try {
    const r = await client.messages.create({
      model: MODEL,
      max_tokens: 6000,
      output_config: { effort: "low" },
      messages: [
        {
          role: "user",
          content: [
            { type: "image", source: { type: "base64", media_type: "image/jpeg", data: fotka } },
            { type: "text", text: zadani + "\n\nOdpověz jen samotným JSON, bez dalšího textu." },
          ],
        },
      ],
    });
    if (r.stop_reason === "refusal") return odpoved(origin, { ok: false, chyba: "odmitnuto" }, 422);
    if (r.stop_reason === "max_tokens") return odpoved(origin, { ok: false, chyba: "prilis-dlouhe" }, 502);
    const text = r.content.find((b) => b.type === "text");
    if (!text || text.type !== "text") return odpoved(origin, { ok: false, chyba: "prazdna-odpoved" }, 502);
    return odpoved(origin, { ok: true, vysledek: vytahniJson(text.text) });
  } catch (e) {
    if (e instanceof Anthropic.RateLimitError) return odpoved(origin, { ok: false, chyba: "pretizeno" }, 429);
    if (e instanceof Anthropic.AuthenticationError) return odpoved(origin, { ok: false, chyba: "spatny-klic" }, 503);
    if (e instanceof Anthropic.BadRequestError) {
      const kredit = /credit|billing|spend/i.test(e.message);
      console.log("Zvědavé oko, Claude odmítl dotaz:", e.message);
      return odpoved(origin, { ok: false, chyba: kredit ? "kredit" : "spatny-dotaz-claude" }, kredit ? 402 : 502);
    }
    if (e instanceof Anthropic.APIConnectionError) return odpoved(origin, { ok: false, chyba: "spojeni" }, 504);
    if (e instanceof Anthropic.APIError) {
      console.log("Zvědavé oko, chyba Claude:", e.status, e.message);
      return odpoved(origin, { ok: false, chyba: "claude" }, 502);
    }
    if (e instanceof Error && e.message === "neni-json") return odpoved(origin, { ok: false, chyba: "neni-json" }, 502);
    console.log("Zvědavé oko, chyba:", e);
    return odpoved(origin, { ok: false, chyba: "server" }, 500);
  }
}
