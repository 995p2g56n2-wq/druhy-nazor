/** Omezovač počtu dotazů od Cloudflare (binding „ratelimits“). */
export interface Omezovac {
  limit(o: { key: string }): Promise<{ success: boolean }>;
}

/**
 * Ochrana kreditu u Anthropic: z jedné internetové adresy jen pár dotazů za minutu.
 * Senior čte jeden dopis za čas, takže si ničeho nevšimne; kdo by chtěl kredit vyčerpat, narazí.
 * Když omezovač není nastavený nebo selže, dotaz projde (aplikace se nesmí rozbít).
 */
export async function prekroceno(omezovac: Omezovac | undefined, req: Request): Promise<boolean> {
  if (!omezovac) return false;
  const ip = req.headers.get("cf-connecting-ip") ?? "nezname";
  try {
    return !(await omezovac.limit({ key: ip })).success;
  } catch {
    return false;
  }
}
