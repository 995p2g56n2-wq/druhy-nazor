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
  const ip = req.headers.get("cf-connecting-ip") ?? "nezname";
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
