import { DurableObject } from "cloudflare:workers";

/** Omezovač počtu dotazů od Cloudflare (binding „ratelimits“). */
export interface Omezovac {
  limit(o: { key: string }): Promise<{ success: boolean }>;
}

/**
 * Přesné počítadlo dotazů pro jednu internetovou adresu (Durable Object, funguje i v bezplatném tarifu).
 * Omezovač „ratelimits“ od Cloudflare je jen přibližný a v ostrém provozu 7. 12. 2026 nepustil ani
 * po 60 dotazech za minutu žádné odmítnutí, proto tohle počítadlo.
 * Počty jsou jen v paměti: když Cloudflare objekt uspí, začne se počítat znovu (nic se neukládá).
 */
export class Pocitadlo extends DurableObject {
  private okna = new Map<string, { od: number; pocet: number }>();

  /** Započítá jeden dotaz. Vrací true, když je ještě v limitu. */
  async pridat(druh: string, limit: number, oknoMs: number): Promise<boolean> {
    const ted = Date.now();
    let o = this.okna.get(druh);
    if (!o || ted - o.od >= oknoMs) {
      o = { od: ted, pocet: 0 };
      this.okna.set(druh, o);
    }
    if (o.pocet >= limit) return false;
    o.pocet++;
    return true;
  }

  /**
   * Denní strop pro celý server (jeden společný objekt). Počet se ukládá, takže platí i po uspání.
   * Vrací true, když je dnešní dotaz ještě pod stropem.
   */
  async pridatDen(druh: string, strop: number): Promise<boolean> {
    const klic = `den|${druh}|${new Date().toISOString().slice(0, 10)}`;
    const pocet = ((await this.ctx.storage.get<number>(klic)) ?? 0) + 1;
    if (pocet > strop) return false;
    await this.ctx.storage.put(klic, pocet);
    // Úklid: včerejší a starší počty smazat (jsou malé, ale ať se nehromadí)
    if (pocet === 1) {
      const stare = await this.ctx.storage.list<number>({ prefix: `den|${druh}|` });
      for (const k of stare.keys()) if (k !== klic) await this.ctx.storage.delete(k);
    }
    return true;
  }
}

/**
 * Za kým se počítá limit: IPv4 adresa celá, IPv6 jen první 4 bloky (síť /64). Jeden telefon nebo
 * počítač dostane od operátora celou síť /64 a adresu v ní může libovolně měnit.
 */
export function sit(ip: string): string {
  if (!ip.includes(":")) return ip;
  const [hlava, ocas] = ip.toLowerCase().split("::");
  const prvni = hlava ? hlava.split(":") : [];
  const posledni = ocas !== undefined && ocas !== "" ? ocas.split(":") : [];
  const bloky = ocas === undefined ? prvni : [...prvni, ...Array(Math.max(0, 8 - prvni.length - posledni.length)).fill("0"), ...posledni];
  return bloky.slice(0, 4).map((b) => (b.replace(/^0+(?=.)/, "") || "0")).join(":") + "::/64";
}

export interface LimitEnv {
  POCITADLA?: DurableObjectNamespace<Pocitadlo>;
}

/**
 * Ochrana kreditu u Anthropic: z jedné internetové adresy jen pár dotazů za minutu.
 * Senior čte jeden dopis za čas, takže si ničeho nevšimne; kdo by chtěl kredit vyčerpat, narazí.
 * Když počítadlo není nastavené, selže nebo neodpoví do 2 s, dotaz projde (aplikace se nesmí rozbít).
 */
export async function prekroceno(
  env: LimitEnv,
  omezovac: Omezovac | undefined,
  druh: string,
  limitZaMinutu: number,
  req: Request,
): Promise<boolean> {
  const ip = sit(req.headers.get("cf-connecting-ip") ?? "nezname");
  try {
    if (omezovac && !(await omezovac.limit({ key: ip })).success) return true;
  } catch { /* přibližný omezovač nevadí, když selže */ }
  if (!env.POCITADLA) return false;
  try {
    const stub = env.POCITADLA.get(env.POCITADLA.idFromName(ip));
    const vLimitu = await Promise.race([
      stub.pridat(druh, limitZaMinutu, 60_000),
      new Promise<boolean>((r) => setTimeout(() => r(true), 2_000)),
    ]);
    return !vLimitu;
  } catch {
    return false;
  }
}

/** Denní strop pro celý server na čtení dopisů. Běžné používání je pár dopisů denně na telefon. */
export const DENNI_STROP_DOPIS = 2000;
/** Denní limit dopisů pro jednu síť (IPv4 adresa / IPv6 síť /64), ať jeden útočník nevyčerpá celý strop. */
export const DENNI_LIMIT_SITE_DOPIS = 100;

/**
 * Celkový denní strop pro jednu službu (např. /dopis), ochrana kreditu, kdyby limit na adresu nestačil.
 * Když počítadlo není nastavené, selže nebo neodpoví do 2 s, dotaz projde (aplikace se nesmí rozbít).
 */
export async function nadDennimStropem(env: LimitEnv, druh: string, strop: number, req?: Request): Promise<boolean> {
  if (!env.POCITADLA) return false;
  try {
    // S dotazem = limit pro jeho síť (stejné počítadlo jako minutový limit), bez dotazu = celý server
    const kdo = req ? sit(req.headers.get("cf-connecting-ip") ?? "nezname") : "cely-server";
    const stub = env.POCITADLA.get(env.POCITADLA.idFromName(kdo));
    const pod = await Promise.race([
      stub.pridatDen(druh, strop),
      new Promise<boolean>((r) => setTimeout(() => r(true), 2_000)),
    ]);
    return !pod;
  } catch {
    return false;
  }
}
