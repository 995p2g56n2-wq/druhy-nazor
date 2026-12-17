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
// Knihovna Mediabunny (MPL-2.0, beze změny): převod videa v prohlížeči přes WebCodecs, snímek po snímku
// @ts-ignore: soubor se načte jako text (pravidlo v wrangler.jsonc)
import MEDIABUNNY from "../node_modules/mediabunny/dist/bundles/mediabunny.min.mjs";

export interface RodinaEnv {
  POSTARANO_KLIC: string;
  SCHRANKY: DurableObjectNamespace<RodinnaSchranka>;
}

const DEN = 24 * 3600 * 1000;
const UCHOVAT = 30 * DEN;
const MAX_POLOZEK = 40;
const MAX_ZA_DEN = 40;
const MAX_SOUBOR = 1_500_000;
/** Hlasový vzkaz jako WAV 16 kHz: minuta je asi 1,9 MB. */
const MAX_HLAS = 2_500_000;
/** Video: v prohlížeči se zmenší (asi 1 Mb/s), originál smí mít nejvýš 20 MB. */
const MAX_VIDEO = 20_000_000;
/** Celá schránka nejvýš 300 MB, pak se mažou nejstarší věci. */
const MAX_SCHRANKA = 300_000_000;
/** SQLite v Durable Objectu unese v jednom řádku nejvýš 2 MB, větší soubory se ukládají po kusech. */
const KUS = 1_900_000;
const MAX_TEXT = 300;
const ID = /^[A-Za-z0-9_-]{16,64}$/;
/** Nástěnka: nejvýš 300 vzkazů, 200 za den, jeden zašifrovaný vzkaz nejvýš 60 000 znaků (text nebo malý náhled fotky). */
const MAX_ZED = 300;
const MAX_ZED_ZA_DEN = 200;
const MAX_SIFRA = 60000;
const MAX_ZARIZENI = 30;
/** Veřejný klíč zařízení: bod na křivce P-256 (65 bajtů) v base64url. */
const VEREJNY = /^[A-Za-z0-9_-]{87}$/;
/** Zabalený klíč nástěnky: veřejný klíč (87) . iv (16) . zašifrovaný klíč (64) */
const ZABALENY = /^[A-Za-z0-9_-]{87}\.[A-Za-z0-9_-]{16}\.[A-Za-z0-9_-]{40,80}$/;
const SIFRA = /^[A-Za-z0-9_-]{16}\.[A-Za-z0-9_-]{20,60000}$/;
const OTISK = /^[0-9a-f]{32}$/;
/** Klíč nástěnky: 32 bajtů v base64url. */
const KLIC_ZED = /^[A-Za-z0-9_-]{43}$/;
/** Vzkazy seniora ve společném vlákně (žádný člověk z rodiny takový klíč mít nemůže). */
const SENIOR_ZED = "@senior";
const CESTA_RODINY = /^\/r\/([A-Za-z0-9_-]{16,64})\/([A-Za-z0-9_-]{16,64})$/;

export type ZedStav = {
  otisk: string | null;
  zpravy: { seq: number; id: string; od: string; druh: string; sifra: string; cas: number; moje: boolean }[];
  cekaji: { id: string; od: string; popis: string; verejny: string }[];
  muj: string | null;
  klic: string | null;
};

const POVOLENE: Record<string, string[]> = {
  foto: ["image/jpeg", "image/png", "image/webp"],
  video: ["video/webm", "video/mp4", "video/quicktime", "video/3gpp"],
  hlas: ["audio/wav", "audio/webm", "audio/ogg", "audio/mp4", "audio/mpeg", "audio/aac", "audio/x-m4a"],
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

/** Stejný otisk klíče nástěnky, jaký počítá stránka (SHA-256 z „jsmetu-otisk-v1:“ + klíč, prvních 16 bajtů). */
async function otiskKlice(k: string): Promise<string> {
  const raw = Uint8Array.from(atob(k.replace(/-/g, "+").replace(/_/g, "/") + "="), (c) => c.charCodeAt(0));
  const d = new Uint8Array([...new TextEncoder().encode("jsmetu-otisk-v1:"), ...raw]);
  const h = new Uint8Array(await crypto.subtle.digest("SHA-256", d));
  return [...h].slice(0, 16).map((x) => x.toString(16).padStart(2, "0")).join("");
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
    // Rodinná nástěnka „Mezi námi“: společné vlákno rodiny i seniora (klic = "@senior"). Text je zašifrovaný (sifra),
    // klíč nástěnky je od 12. 12. uložený i tady (meta zed_klic), ať se nový telefon otevře hned.
    // Řádky druh = zalozeno/zarizeni jsou nezašifrované záznamy o založení a nových zařízeních (neukazují se).
    this.sql.exec(`CREATE TABLE IF NOT EXISTS zed (
      seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT UNIQUE, klic TEXT, od TEXT, druh TEXT, sifra TEXT, cas INTEGER)`);
    // Zařízení (prohlížeč) člověka z rodiny: veřejná část jeho klíče a klíč nástěnky zabalený jen pro něj
    this.sql.exec(`CREATE TABLE IF NOT EXISTS zarizeni (
      id TEXT PRIMARY KEY, klic TEXT, od TEXT, popis TEXT, verejny TEXT, zabaleny TEXT, cas INTEGER)`);
    // Starší schránky (0.41) sloupec velikost ještě nemají
    try { this.sql.exec(`ALTER TABLE polozka ADD COLUMN velikost INTEGER DEFAULT 0`); } catch { /* už je */ }
    // Kdo z rodiny věc poslal (klíč): srdíčko a text „Jen seniorovi“ patří jen jemu (Staňa 16. 12.)
    try { this.sql.exec(`ALTER TABLE polozka ADD COLUMN klic TEXT DEFAULT ''`); } catch { /* už je */ }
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

  async clen(klic: string): Promise<{ jmeno: string; senior: string; host: boolean } | null> {
    const r = this.sql.exec<{ jmeno: string }>(`SELECT jmeno FROM clen WHERE klic = ?`, klic).toArray();
    if (r.length) return { jmeno: r[0].jmeno, senior: this.meta("senior") ?? "", host: false };
    // Pozvaný člověk z rodiny (bez aplikace u seniora, třeba manželka): pozval ho někdo z rodiny přes Jsme tu
    this.tabHoste();
    const h = this.sql.exec<{ jmeno: string }>(`SELECT jmeno FROM host WHERE klic = ?`, klic).toArray();
    if (h.length) return { jmeno: h[0].jmeno, senior: this.meta("senior") ?? "", host: true };
    return null;
  }

  // Pozvaní (tabulka host): aplikace seniora je nepřepisuje (nastavit maže jen clen)
  private tabHoste() {
    this.sql.exec(`CREATE TABLE IF NOT EXISTS host (klic TEXT PRIMARY KEY, jmeno TEXT, pozval TEXT, cas INTEGER)`);
  }
  async pozvat(klic: string, jmeno: string, pozval: string): Promise<boolean> {
    this.tabHoste();
    const n = this.sql.exec<{ n: number }>(`SELECT COUNT(*) AS n FROM host`).one().n;
    if (n >= 10) return false;
    this.sql.exec(`INSERT OR REPLACE INTO host (klic, jmeno, pozval, cas) VALUES (?, ?, ?, ?)`, klic, jmeno.slice(0, 40), pozval, Date.now());
    return true;
  }
  async hoste(): Promise<{ id: string; jmeno: string; pozval: string; cas: number }[]> {
    this.tabHoste();
    const r = this.sql.exec<{ klic: string; jmeno: string; pozval: string; cas: number }>(`SELECT klic, jmeno, pozval, cas FROM host ORDER BY cas`).toArray();
    return Promise.all(r.map(async (x) => ({ id: (await hash(x.klic)).slice(0, 16), jmeno: x.jmeno, pozval: x.pozval, cas: x.cas })));
  }
  async odebratHosta(id: string): Promise<void> {
    this.tabHoste();
    for (const x of this.sql.exec<{ klic: string }>(`SELECT klic FROM host`).toArray()) {
      if ((await hash(x.klic)).slice(0, 16) === id) {
        this.sql.exec(`DELETE FROM host WHERE klic = ?`, x.klic);
        this.sql.exec(`DELETE FROM zarizeni WHERE klic = ?`, x.klic);
        this.sql.exec(`DELETE FROM push WHERE klic = ?`, x.klic);
      }
    }
  }

  async pridat(od: string, druh: string, popis: string, mime: string, data: ArrayBuffer | null, klic = ""): Promise<string> {
    this.uklid();
    const zaDen = this.sql.exec<{ n: number }>(`SELECT COUNT(*) AS n FROM polozka WHERE cas > ?`, Date.now() - DEN).one().n;
    if (zaDen >= MAX_ZA_DEN) return "";
    const id = nahodne();
    const velikost = data?.byteLength ?? 0;
    const poKusech = velikost > KUS;
    this.sql.exec(`INSERT INTO polozka (id, od, druh, popis, mime, data, cas, velikost, klic) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
      id, od, druh, popis, mime, poKusech ? null : data, Date.now(), velikost, klic);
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

  /** Co odešlo pro člověka z rodiny: JEN jeho vlastní věci. Cizí soukromé vzkazy („Jen seniorovi“)
   *  nesmí vidět vůbec, ani že nějaké byly (Staňa 17. 12.: „ani já bych neměl vidět, že si něco psali“). */
  async posledni(klic: string): Promise<(Polozka & { moje: boolean })[]> {
    this.uklid();
    const jmeno = this.jmenoClena(klic);
    return this.sql.exec<Polozka & { klic: string }>(
      `SELECT id, seq, od, druh, popis, mime, cas, videno, srdce, klic FROM polozka
       WHERE klic = ? OR (COALESCE(klic, '') = '' AND od = ?) ORDER BY seq DESC LIMIT 15`, klic, jmeno).toArray()
      .map(({ klic: _k, ...p }) => ({ ...p, moje: true }));
  }

  /** Jméno člena nebo pozvaného podle klíče (pro věci uložené před 16. 12. bez klíče odesílatele). */
  private jmenoClena(klic: string): string {
    this.tabHoste();
    const r = this.sql.exec<{ jmeno: string }>(
      `SELECT jmeno FROM clen WHERE klic = ? UNION ALL SELECT jmeno FROM host WHERE klic = ?`, klic, klic).toArray();
    return r.length ? r[0].jmeno : "\u0000";
  }

  /** Klíče lidí, kterým věc patří: odesílatel, u starších věcí podle jména. */
  private klicOdesilatele(id: string): string[] {
    const r = this.sql.exec<{ od: string; klic: string }>(`SELECT od, klic FROM polozka WHERE id = ?`, id).toArray();
    if (!r.length) return [];
    if (r[0].klic) return [r[0].klic];
    this.tabHoste();
    return this.sql.exec<{ klic: string }>(
      `SELECT klic FROM clen WHERE jmeno = ? UNION SELECT klic FROM host WHERE jmeno = ?`, r[0].od, r[0].od).toArray().map((x) => x.klic);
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

  /** Senior vzkaz smazal (Staňa 13. 12.: třeba něco tajného). Zmizí i ze serveru a z Co odešlo u rodiny. */
  async smazat(id: string): Promise<void> {
    this.sql.exec(`DELETE FROM polozka WHERE id = ?`, id);
    this.sql.exec(`DELETE FROM kus WHERE id = ?`, id);
  }

  async videno(id: string, srdce: boolean): Promise<void> {
    this.sql.exec(`UPDATE polozka SET videno = CASE WHEN videno = 0 THEN ? ELSE videno END WHERE id = ?`, Date.now(), id);
    if (!srdce) return;
    const uz = this.sql.exec<{ srdce: number }>(`SELECT srdce FROM polozka WHERE id = ?`, id).toArray();
    this.sql.exec(`UPDATE polozka SET srdce = ? WHERE id = ?`, Date.now(), id);
    // Srdíčko poprvé: cinknout jen tomu, kdo věc poslal (Staňa 16. 12.: srdíčko pro Niku chodilo celé rodině)
    if (uz.length && !uz[0].srdce) {
      const komu = this.klicOdesilatele(id);
      if (komu.length) this.ctx.waitUntil(this.rozeslat("", komu).catch(() => {}));
    }
  }


  // ---------- Rodinná nástěnka „Mezi námi“ ----------

  private uklidZed() {
    this.sql.exec(`DELETE FROM zed WHERE cas < ?`, Date.now() - UCHOVAT);
    this.sql.exec(`DELETE FROM zed WHERE seq NOT IN (SELECT seq FROM zed ORDER BY seq DESC LIMIT ?)`, MAX_ZED);
    // Zařízení, které klíč nedostalo do 30 dnů, už nečeká
    this.sql.exec(`DELETE FROM zarizeni WHERE zabaleny IS NULL AND cas < ?`, Date.now() - UCHOVAT);
    this.sql.exec(`DELETE FROM zarizeni WHERE id NOT IN (SELECT id FROM zarizeni ORDER BY cas DESC LIMIT ?)`, MAX_ZARIZENI);
  }

  private zapis(klic: string, od: string, druh: string, sifra: string): string {
    const id = nahodne();
    this.sql.exec(`INSERT INTO zed (id, klic, od, druh, sifra, cas) VALUES (?, ?, ?, ?, ?, ?)`, id, klic, od, druh, sifra, Date.now());
    return id;
  }

  async zed(klic: string, po: number, zarizeni: string): Promise<ZedStav> {
    this.uklidZed();
    const zpravy = this.sql.exec<{ seq: number; id: string; klic: string; od: string; druh: string; sifra: string; cas: number }>(
      `SELECT seq, id, klic, od, druh, sifra, cas FROM zed WHERE seq > ? ORDER BY seq DESC LIMIT 100`, po).toArray().reverse();
    const cekaji = this.sql.exec<{ id: string; od: string; popis: string; verejny: string }>(
      `SELECT id, od, popis, verejny FROM zarizeni WHERE zabaleny IS NULL ORDER BY cas`).toArray();
    const muj = zarizeni ? this.sql.exec<{ zabaleny: string | null }>(
      `SELECT zabaleny FROM zarizeni WHERE id = ? AND klic = ?`, zarizeni, klic).toArray() : [];
    return {
      otisk: this.meta("zed_otisk"),
      // Klíč nástěnky uložený i na serveru (Staňa 12. 12.: nový telefon i pozvaný se má otevřít hned, bez čekání)
      klic: this.meta("zed_klic"),
      zpravy: zpravy.map(({ klic: k, ...z }) => ({ ...z, moje: k === klic })),
      cekaji,
      // null = zařízení server nezná (smazané nebo nástěnka založená znovu), "" = čeká na klíč
      muj: muj.length ? (muj[0].zabaleny ?? "") : null,
    };
  }

  /** Založit nástěnku (první zařízení vymyslí klíč a pošle jen jeho otisk). znovu = smazat starou i se všemi klíči. */
  async zedZalozit(klic: string, od: string, otisk: string, zarizeni: string, znovu: boolean, klicZed: string): Promise<boolean> {
    if (this.meta("zed_otisk") && !znovu) return false;
    if (znovu) { this.sql.exec(`DELETE FROM zed`); this.sql.exec(`DELETE FROM zarizeni WHERE id != ?`, zarizeni); }
    this.setMeta("zed_otisk", otisk);
    if (klicZed && (await otiskKlice(klicZed)) === otisk) this.setMeta("zed_klic", klicZed);
    // Zařízení, které nástěnku založilo, klíč má (zabaleny = "vlastni")
    this.sql.exec(`UPDATE zarizeni SET zabaleny = 'vlastni' WHERE id = ? AND klic = ?`, zarizeni, klic);
    this.zapis(klic, od, "zalozeno", "");
    return true;
  }

  /** Zařízení, které klíč už má, ho nahraje na server (nástěnky založené před 12. 12.). Jen když sedí otisk. */
  async zedUlozitKlic(klicZed: string): Promise<boolean> {
    if (this.meta("zed_klic")) return true;
    const o = this.meta("zed_otisk");
    if (!o || (await otiskKlice(klicZed)) !== o) return false;
    this.setMeta("zed_klic", klicZed);
    return true;
  }

  async zedZarizeni(klic: string, od: string, popis: string, verejny: string): Promise<string> {
    this.uklidZed();
    const id = nahodne();
    this.sql.exec(`INSERT INTO zarizeni (id, klic, od, popis, verejny, zabaleny, cas) VALUES (?, ?, ?, ?, ?, NULL, ?)`,
      id, klic, od, popis, verejny, Date.now());
    return id;
  }

  /** Někdo z rodiny, kdo klíč má, ho zabalil pro čekající zařízení (zabalený klíč přečte jen to zařízení). */
  async zedOdemknout(klic: string, od: string, id: string, zabaleny: string): Promise<boolean> {
    const r = this.sql.exec<{ od: string; popis: string; zabaleny: string | null }>(
      `SELECT od, popis, zabaleny FROM zarizeni WHERE id = ?`, id).toArray();
    if (!r.length || r[0].zabaleny !== null) return false;
    this.sql.exec(`UPDATE zarizeni SET zabaleny = ? WHERE id = ?`, zabaleny, id);
    this.zapis(klic, r[0].od, "zarizeni", JSON.stringify({ popis: r[0].popis, odemkl: od }));
    return true;
  }

  async zedPoslat(klic: string, od: string, sifra: string): Promise<string> {
    this.uklidZed();
    const zaDen = this.sql.exec<{ n: number }>(`SELECT COUNT(*) AS n FROM zed WHERE cas > ? AND druh = 'text'`, Date.now() - DEN).one().n;
    if (zaDen >= MAX_ZED_ZA_DEN) return "";
    const id = this.zapis(klic, od, "text", sifra);
    this.ctx.waitUntil(this.rozeslat(klic).catch(() => {}));
    return id;
  }

  /**
   * Aplikace seniora čte společné vlákno (Staňa 12. 12.: „kouzlo celého je, abychom tam byli všichni, i s dědou“).
   * Dostane klíč nástěnky a zašifrované textové vzkazy. Když nástěnka ještě nemá klíč na serveru, založí se tady.
   */
  async zedSenior(po: number): Promise<{ klic: string; zpravy: { seq: number; id: string; od: string; sifra: string; cas: number; moje: boolean }[] }> {
    this.uklidZed();
    let k = this.meta("zed_klic");
    if (!k) {
      k = b64url(crypto.getRandomValues(new Uint8Array(32)));
      // Stará nástěnka bez klíče na serveru: její vzkazy už nikdo nový nepřečte, začne se znovu
      this.sql.exec(`DELETE FROM zed`);
      this.setMeta("zed_otisk", await otiskKlice(k));
      this.setMeta("zed_klic", k);
      po = 0;
    }
    const zpravy = this.sql.exec<{ seq: number; id: string; klic: string; od: string; sifra: string; cas: number }>(
      `SELECT seq, id, klic, od, sifra, cas FROM zed WHERE seq > ? AND druh = 'text' ORDER BY seq DESC LIMIT 100`, po).toArray().reverse();
    return { klic: k, zpravy: zpravy.map(({ klic: kk, ...z }) => ({ ...z, moje: kk === SENIOR_ZED })) };
  }

  /** Senior napsal do společného vlákna (zašifrováno už v jeho telefonu). */
  async zedSeniorPoslat(sifra: string): Promise<string> {
    const jmeno = (this.meta("senior") ?? "").trim() || "Senior";
    return this.zedPoslat(SENIOR_ZED, jmeno, sifra);
  }

  /** Nové vzkazy na nástěnce od ostatních od chvíle, kdy tenhle člověk naposledy otevřel stránku. */
  // ---------- Rozcestí (jedna ikona Jsme tu): seznam odkazů na blízké, uložený pod tajným číslem ikony ----------
  // Stejná třída, jiná instance (jméno „rozcesti:<h>“). Díky tomu se nový blízký otevřený v Safari objeví
  // i v ikoně na ploše iPhonu, která má jinou paměť než Safari (Staňa 11. 12.: nechce nic kopírovat).
  private tabRozcesti() {
    this.sql.exec(`CREATE TABLE IF NOT EXISTS rozcesti (cesta TEXT PRIMARY KEY, cas INTEGER)`);
  }
  async rozcestiPridat(cesta: string): Promise<void> {
    this.tabRozcesti();
    this.sql.exec(`INSERT OR REPLACE INTO rozcesti (cesta, cas) VALUES (?, ?)`, cesta, Date.now());
    this.sql.exec(`DELETE FROM rozcesti WHERE cesta NOT IN (SELECT cesta FROM rozcesti ORDER BY cas DESC LIMIT 20)`);
  }
  async rozcestiOdebrat(cesta: string): Promise<void> {
    this.tabRozcesti();
    this.sql.exec(`DELETE FROM rozcesti WHERE cesta = ?`, cesta);
  }
  /** U člověka z rodiny si schránka blízkého pamatuje čísla ikon (h), pod kterými se jeho odkaz zapsal (nejvýš 5). */
  async rozcestiClena(klic: string, h?: string): Promise<string[]> {
    const k = "rozcesti_" + klic;
    let hs: string[] = [];
    try { hs = JSON.parse(this.meta(k) ?? "[]"); } catch { hs = []; }
    if (h && !hs.includes(h)) { hs = [...hs, h].slice(-5); this.setMeta(k, JSON.stringify(hs)); }
    return hs;
  }
  async rozcestiSeznam(): Promise<string[]> {
    this.tabRozcesti();
    return this.sql.exec<{ cesta: string }>(`SELECT cesta FROM rozcesti ORDER BY cas`).toArray().map((r) => r.cesta);
  }

  /** Nové vzkazy v Celé rodině od chvíle, kdy tenhle člověk vlákno naposledy otevřel (ne jen stránku). */
  async noveZed(klic: string): Promise<{ n: number; od: string }> {
    // Poprvé (před 13. 12. se vlákno počítalo od otevření stránky): převzít ten čas jednou
    if (this.meta("zedvideno_" + klic) === null) this.setMeta("zedvideno_" + klic, this.meta("otevreno_" + klic) ?? "0");
    const kdy = Number(this.meta("zedvideno_" + klic) ?? "0") || 0;
    const r = this.sql.exec<{ od: string }>(`SELECT od FROM zed WHERE cas > ? AND druh = 'text' AND klic != ? ORDER BY seq DESC`, kdy, klic).toArray();
    return { n: r.length, od: r.length ? r[0].od : "" };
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

  /** Člověk z rodiny má vlákno Celá rodina otevřené: jeho nové vzkazy už viděl. */
  async zedVideno(klic: string): Promise<void> {
    this.setMeta("zedvideno_" + klic, String(Date.now()));
  }

  /** Úvodní kartu „X si dala ochranu… Co teď“ si člověk z rodiny schoval: pamatovat na serveru,
   *  ať se nevrací v jiném prohlížeči ani z ikony na ploše (Staňa 10. 12.: „ať to potvrdím jen jednou“). */
  /** Fotka blízkého na dlaždici v Jsme tu (Staňa 13. 12.: místo nápisu děda jeho fotka). Každý z rodiny si dává svou. */
  async foto(klic: string): Promise<string> { return this.meta("foto_" + klic) ?? ""; }
  async fotoNastavit(klic: string, foto: string): Promise<void> {
    if (foto) this.setMeta("foto_" + klic, foto); else this.sql.exec(`DELETE FROM meta WHERE k = ?`, "foto_" + klic);
  }

  async uvodSchovano(klic: string): Promise<boolean> {
    return this.meta("uvod_" + klic) === "1";
  }

  async uvodNastavit(klic: string, schovano: boolean): Promise<void> {
    if (schovano) this.setMeta("uvod_" + klic, "1");
    else this.sql.exec(`DELETE FROM meta WHERE k = ?`, "uvod_" + klic);
  }

  /** Nová srdíčka jen na vlastní věci (cizí srdíčka člověku nepatří). */
  async noveSrdce(klic: string): Promise<number> {
    const od = Number(this.meta("otevreno_" + klic) ?? "0") || 0;
    return this.sql.exec<{ n: number }>(
      `SELECT COUNT(*) AS n FROM polozka WHERE srdce > ? AND (klic = ? OR (COALESCE(klic, '') = '' AND od = ?))`,
      od, klic, this.jmenoClena(klic)).one().n;
  }

  /** Cinknout rodině. bez = klíč člověka, který to sám napsal (tomu se necinká). */
  private async rozeslat(bez = "", jen: string[] = []): Promise<void> {
    const adresy = this.sql.exec<{ endpoint: string; klic: string }>(`SELECT endpoint, klic FROM push WHERE klic != ?`, bez).toArray()
      .filter((a) => !jen.length || jen.includes(a.klic));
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
    // Společné vlákno rodiny (Mezi námi) i v aplikaci seniora
    if (cesta === "/rodina/zed" && req.method === "GET") {
      const po = Number(url.searchParams.get("po") ?? "0") || 0;
      return json({ ok: true, ...(await box.zedSenior(po)) });
    }
    if (cesta === "/rodina/zedposlat" && req.method === "POST") {
      const v = (await req.json().catch(() => ({}))) as { sifra?: unknown };
      const sifra = typeof v.sifra === "string" ? v.sifra : "";
      if (sifra.length > MAX_SIFRA || !SIFRA.test(sifra)) return json({ ok: false, chyba: "velke" }, 400);
      const id = await box.zedSeniorPoslat(sifra);
      return id ? json({ ok: true, id }) : json({ ok: false, chyba: "moc" }, 429);
    }
    if (cesta === "/rodina/smazat" && req.method === "POST") {
      const v = (await req.json().catch(() => ({}))) as { id?: unknown };
      if (typeof v.id === "string") await box.smazat(v.id);
      return json({ ok: true });
    }
    if (cesta === "/rodina/videno" && req.method === "POST") {
      const v = (await req.json().catch(() => ({}))) as { id?: unknown; srdce?: unknown };
      if (typeof v.id === "string") await box.videno(v.id, v.srdce === true);
      return json({ ok: true });
    }
    return json({ ok: false, chyba: "neznama-adresa" }, 404);
  }

  // ---------- Knihovna pro převod videa (načte se jen při posílání videa) ----------
  if (cesta === "/knihovna/mediabunny-1.66.7.mjs" && req.method === "GET") {
    return new Response(MEDIABUNNY, { headers: {
      "content-type": "text/javascript; charset=utf-8", "cache-control": "public, max-age=31536000, immutable",
    } });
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

  // ---------- Jedna ikona Jsme tu pro všechny blízké: dlaždice Babička, Děda… ----------
  if (cesta === "/jsme-tu" && req.method === "GET") {
    const hh = url.searchParams.get("h") ?? "";
    return new Response(ROZCESTI.replace('href="/jsme-tu/manifest"', `href="/jsme-tu/manifest${ID.test(hh) ? "?h=" + hh : ""}"`), { headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store", "referrer-policy": "no-referrer" } });
  }
  // Pozvat do rodiny: kdo má platný odkaz (člověk z rodiny v aplikaci seniora), může pozvat dalšího
  // (třeba manželku). Pozvaný dostane vlastní odkaz u každého vybraného blízkého a jednu ikonu Jsme tu.
  if (cesta === "/jsme-tu/pozvat" && req.method === "POST") {
    if (Number(req.headers.get("content-length") ?? "0") > 5000) return json({ ok: false }, 413);
    const v = (await req.json().catch(() => ({}))) as { cesty?: unknown; jmeno?: unknown };
    const jmeno = typeof v.jmeno === "string" ? v.jmeno.trim().slice(0, 40) : "";
    const cesty = Array.isArray(v.cesty) ? v.cesty.filter((c): c is string => typeof c === "string").slice(0, 12) : [];
    if (!jmeno || !cesty.length) return json({ ok: false, chyba: "prazdne" }, 400);
    const klicHosta = nahodne() + nahodne();
    const h = nahodne() + nahodne();
    const r = schranka(env, "rozcesti:" + h);
    let pocet = 0;
    for (const c of cesty) {
      const m = CESTA_RODINY.exec(c);
      if (!m) continue;
      const box = schranka(env, m[1]);
      const kdo = await box.clen(m[2]);
      // Zvát smí jen člověk zapsaný v aplikaci seniora, pozvaný už dál nezve
      if (!kdo || kdo.host) continue;
      if (!(await box.pozvat(klicHosta, jmeno, kdo.jmeno))) continue;
      const cesta2 = `/r/${m[1]}/${klicHosta}`;
      await r.rozcestiPridat(cesta2);
      await box.rozcestiClena(klicHosta, h);
      pocet++;
    }
    if (!pocet) return json({ ok: false, chyba: "nikdo" }, 403);
    return json({ ok: true, odkaz: `/jsme-tu?h=${h}`, pocet });
  }

  if (cesta === "/jsme-tu/seznam" && req.method === "GET") {
    const h = url.searchParams.get("h") ?? "";
    if (!ID.test(h)) return json({ ok: false, chyba: "h" }, 400);
    return json({ ok: true, cesty: await schranka(env, "rozcesti:" + h).rozcestiSeznam() });
  }
  if ((cesta === "/jsme-tu/pridat" || cesta === "/jsme-tu/odebrat") && req.method === "POST") {
    if (Number(req.headers.get("content-length") ?? "0") > 2000) return json({ ok: false }, 413);
    const v = (await req.json().catch(() => ({}))) as { h?: unknown; cesta?: unknown };
    const h = typeof v.h === "string" ? v.h : "";
    const c = typeof v.cesta === "string" ? CESTA_RODINY.exec(v.cesta) : null;
    if (!ID.test(h) || !c) return json({ ok: false }, 400);
    const r = schranka(env, "rozcesti:" + h);
    if (cesta === "/jsme-tu/odebrat") { await r.rozcestiOdebrat(c[0]); return json({ ok: true }); }
    // Přidat jde jen platný odkaz (člověk z rodiny v té schránce opravdu je)
    if (!(await schranka(env, c[1]).clen(c[2]))) return json({ ok: false, chyba: "neplatny" }, 404);
    await r.rozcestiPridat(c[0]);
    await schranka(env, c[1]).rozcestiClena(c[2], h);
    return json({ ok: true });
  }
  if (cesta === "/jsme-tu/manifest" && req.method === "GET") {
    return new Response(JSON.stringify({
      id: "/jsme-tu", name: "Jsme tu", short_name: "Jsme tu", lang: "cs",
      start_url: "/jsme-tu" + (ID.test(url.searchParams.get("h") ?? "") ? `?h=${url.searchParams.get("h")}` : ""), scope: "/", display: "standalone",
      background_color: "#EEF2FA", theme_color: "#0136AE",
      icons: [
        { src: "/ikona/jsme-tu-192.png?v=4", sizes: "192x192", type: "image/png", purpose: "any maskable" },
        { src: "/ikona/jsme-tu-512.png?v=4", sizes: "512x512", type: "image/png", purpose: "any maskable" },
      ],
    }), { headers: { "content-type": "application/manifest+json", "cache-control": "no-store" } });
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
    const coSeDeje = kdo.host ? `<p><b>Jste v rodinné skupině ${esc(gen ?? "vašeho blízkého")}.</b> Co tu jde:</p><ol>` +
      `<li class="krok-ulozit">Uložte si tuhle stránku na plochu: ťukněte na dlaždici <b>📌 Uložit na plochu</b>.</li>` +
      `<li>Tady ${zajmeno} můžete posílat fotky, videa a vzkazy.</li>` +
      `<li>Nahoře vyberte dlaždici: <b>👪 Rodina</b> (uvidí to všichni), nebo <b>${esc(kdoJe)}</b> (uvidí jen ${muz ? "on" : "ona"}).</li></ol>` +
      `<button class="sec maly" id="uvodSchovat">Rozumím, schovat</button>` :
      `<p><b>${esc(kdoJe)} si do telefonu ${muz ? "dal" : "dala"} ochranu před podvody „Nebojím se“.</b> ` +
      `Nejvíc pomůže, když jste v tom spolu. Co teď:</p><ol>` +
      `<li class="krok-ulozit">Uložte si tuhle stránku na plochu: ťukněte na dlaždici <b>📌 Uložit na plochu</b>.</li>` +
      `<li>Když ${zajmeno} přijde něco podezřelého, dostanete SMS. Odpovězte <b>ANO</b> (v pořádku), nebo <b>NE</b> (podvod) a číslo, které v SMS je.</li>` +
      `<li>Tady ${zajmeno} můžete posílat fotky, videa a vzkazy.</li>` +
      `<li>Nahoře vyberte dlaždici: <b>👪 Rodina</b> (uvidí to všichni), nebo <b>${esc(kdoJe)}</b> (uvidí jen ${muz ? "on" : "ona"}).</li></ol>` +
      `<button class="sec maly" id="uvodSchovat">Rozumím, schovat</button>`;
    // Srdíčko od seniora musí být na stránce hned vidět (Staňa 6. 12.: „kam ta srdíčka mají dojít?“)
    const srdceText = `${kdoJe} vám ${muz ? "poslal" : "poslala"} srdíčko`;
    const html = STRANKA.replaceAll("{{SRDCE_JSON}}", JSON.stringify(srdceText).replace(/</g, "\\u003c")).replaceAll("{{NADPIS}}", esc(nadpis)).replaceAll("{{CO_SE_DEJE}}", coSeDeje).replaceAll("{{UVOD}}", esc(uvod)).replaceAll("{{ZAKLAD}}", `/r/${s}/${klic}`).replaceAll("{{IKONA}}", esc(nazevIkony(kdo.senior))).replaceAll("{{KDO_JE}}", esc(Object.hasOwn(DATIV, kdo.senior) ? kdo.senior.toLowerCase() : "váš blízký")).replaceAll("{{GEN_TEL}}", esc(gen ?? "vašeho blízkého")).replaceAll("{{KDO_JE_VELKE}}", esc(kdoJe)).replaceAll("{{IKONA_SENIORA}}", IKONA_SENIORA[kdo.senior] ?? "🧡").replaceAll("{{KOMU}}", esc(komu)).replaceAll("{{KDO_JE_VELKE_JSON}}", JSON.stringify(kdoJe)).replaceAll("{{KOMU_JSON}}", JSON.stringify(komu).replace(/</g, "\\u003c"))
      .replaceAll("{{UVOD_SCHOVANO}}", (await box.uvodSchovano(klic)) ? "true" : "false");
    return new Response(html, {
      headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store", "referrer-policy": "no-referrer" },
    });
  }
  if (akce === "/manifest" && req.method === "GET") {
    // Jedna ikona Jsme tu pro všechny blízké (Staňa 11. 12.): po „Přidat na plochu“ vznikne společná
    // ikona s dlaždicemi Babička, Děda… Odkaz na tuhle stránku si ikona při prvním spuštění sama přidá.
    return new Response(JSON.stringify({
      id: "/jsme-tu", name: "Jsme tu", short_name: "Jsme tu", lang: "cs",
      start_url: `/jsme-tu?pridat=${encodeURIComponent(`/r/${s}/${klic}`)}` + (ID.test(url.searchParams.get("h") ?? "") ? `&h=${url.searchParams.get("h")}` : ""),
      scope: "/", display: "standalone",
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
  if (akce === "/foto" && req.method === "GET") return json({ ok: true, foto: await box.foto(klic) });
  if (akce === "/foto" && req.method === "POST") {
    const v = (await req.json().catch(() => ({}))) as { foto?: unknown };
    const f = typeof v.foto === "string" ? v.foto : "";
    if (f && (f.length > 120_000 || !/^data:image\/jpeg;base64,[A-Za-z0-9+/=]+$/.test(f))) return json({ ok: false, chyba: "velke" }, 400);
    await box.fotoNastavit(klic, f);
    return json({ ok: true });
  }
  if (akce === "/uvod" && req.method === "POST") {
    const v = (await req.json().catch(() => ({}))) as { schovano?: unknown };
    await box.uvodNastavit(klic, v.schovano === true);
    return json({ ok: true });
  }
  if (akce === "/push" && req.method === "POST") {
    const v = (await req.json().catch(() => ({}))) as { endpoint?: unknown };
    const ok = typeof v.endpoint === "string" && (await box.prihlasit(klic, v.endpoint));
    return json({ ok }, ok ? 200 : 400);
  }
  // Pod jakým číslem ikony (h) je tenhle odkaz zapsaný: ikona na ploše si tak najde seznam ze Safari,
  // i když jí iPhone při přidání na plochu nedal stejné číslo (Staňa 11. 12.: děda se v ikoně neobjevil)
  if (akce === "/hoste" && req.method === "GET") return json({ ok: true, hoste: await box.hoste(), jaHost: kdo.host });
  if (akce === "/hosteodebrat" && req.method === "POST") {
    if (kdo.host) return json({ ok: false }, 403);
    const v = (await req.json().catch(() => ({}))) as { id?: unknown };
    if (typeof v.id === "string" && /^[0-9a-f]{16}$/.test(v.id)) await box.odebratHosta(v.id);
    return json({ ok: true });
  }
  if (akce === "/rozcesti" && req.method === "GET") return json({ ok: true, hs: await box.rozcestiClena(klic) });
  if (akce === "/stav" && req.method === "GET") {
    const zed = await box.noveZed(klic);
    const noveSrdce = await box.noveSrdce(klic);
    if (url.searchParams.get("otevreno") === "1") await box.otevreno(klic);
    const p = await box.posledni(klic);
    return json({ ok: true, kdo: Object.hasOwn(DATIV, kdo.senior) ? kdo.senior : "Váš blízký",
      telefon: await box.telefonNaposledy(), nove: noveSrdce, zed: zed.n, zedOd: zed.od,
      polozky: p.map(({ id, od, druh, popis, cas, videno, srdce, moje }) => ({ id, od, druh, popis, cas, videno, srdce, moje })) });
  }
  if (akce === "/zed" && req.method === "GET") {
    const z = url.searchParams.get("z") ?? "";
    if (url.searchParams.get("videno") === "1") await box.zedVideno(klic);
    return json({ ok: true, ...(await box.zed(klic, Number(url.searchParams.get("po") ?? "0") || 0, ID.test(z) ? z : "")) });
  }
  if (akce?.startsWith("/zed") && req.method === "POST") {
    if (Number(req.headers.get("content-length") ?? "0") > 80_000) return json({ ok: false, chyba: "velke" }, 413);
    const v = (await req.json().catch(() => ({}))) as Record<string, unknown>;
    const txt = (k: string) => (typeof v[k] === "string" ? (v[k] as string) : "");
    if (akce === "/zedzarizeni") {
      if (!VEREJNY.test(txt("verejny"))) return json({ ok: false, chyba: "klic" }, 400);
      return json({ ok: true, id: await box.zedZarizeni(klic, kdo.jmeno, txt("popis").slice(0, 40), txt("verejny")) });
    }
    if (akce === "/zedzalozit") {
      if (!OTISK.test(txt("otisk")) || !ID.test(txt("zarizeni"))) return json({ ok: false, chyba: "otisk" }, 400);
      const ok = await box.zedZalozit(klic, kdo.jmeno, txt("otisk"), txt("zarizeni"), v.znovu === true, KLIC_ZED.test(txt("klic")) ? txt("klic") : "");
      return json({ ok }, ok ? 200 : 409);
    }
    if (akce === "/zedklic") {
      if (!KLIC_ZED.test(txt("klic"))) return json({ ok: false }, 400);
      return json({ ok: await box.zedUlozitKlic(txt("klic")) });
    }
    if (akce === "/zedodemknout") {
      if (!ID.test(txt("id")) || !ZABALENY.test(txt("zabaleny"))) return json({ ok: false, chyba: "klic" }, 400);
      const ok = await box.zedOdemknout(klic, kdo.jmeno, txt("id"), txt("zabaleny"));
      return json({ ok }, ok ? 200 : 409);
    }
    if (akce === "/zedposlat") {
      const sifra = txt("sifra");
      if (sifra.length > MAX_SIFRA || !SIFRA.test(sifra)) return json({ ok: false, chyba: "velke" }, 400);
      const id = await box.zedPoslat(klic, kdo.jmeno, sifra);
      return id ? json({ ok: true, id }) : json({ ok: false, chyba: "moc" }, 429);
    }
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
      if (f.size > (druh === "video" ? MAX_VIDEO : druh === "hlas" ? MAX_HLAS : MAX_SOUBOR)) return json({ ok: false, chyba: "velke" }, 413);
      data = await f.arrayBuffer();
    } else if (druh === "text") {
      if (!popis) return json({ ok: false, chyba: "prazdne" }, 400);
    } else return json({ ok: false, chyba: "druh" }, 400);
    const id = await box.pridat(kdo.jmeno, druh, popis, mime, data, klic);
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
const IKONA_SENIORA: Record<string, string> = { "Babička": "👵", "Děda": "👴", "Mamka": "👩", "Taťka": "👨" };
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

/** Číslo na ikoně Jsme tu = součet nového u VŠECH blízkých (Staňa 13. 12.).
 *  Každý blízký má svůj service worker; počty si proto ukládají do společné paměti (Cache) a sčítají. */
const POCTY_JS = `async function pocetNaIkone(cesta, n) {
  try {
    const c = await caches.open("jsmetu-pocty");
    if (cesta) await c.put(new Request(location.origin + "/_pocet" + cesta), new Response(String(n || 0)));
    let k = 0;
    for (const r of await c.keys()) k += parseInt(await (await c.match(r)).text(), 10) || 0;
    if (k && navigator.setAppBadge) await navigator.setAppBadge(k); else if (navigator.clearAppBadge) await navigator.clearAppBadge();
  } catch (x) {}
}
async function pocetZapomenout(cesty) {
  try { const c = await caches.open("jsmetu-pocty"); for (const r of await c.keys()) if (!cesty.has(new URL(r.url).pathname.slice(7))) await c.delete(r); } catch (x) {}
}
`;

/** Service worker stránky Jsme tu: upozornění na srdíčko a červené číslo na ikonce. */
const SW = `const ZAKLAD = {{ZAKLAD}}, TEXT = {{TEXT}}, NAZEV = {{NAZEV}};
${POCTY_JS}
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (e) => e.waitUntil(self.clients.claim()));
self.addEventListener("push", (e) => e.waitUntil((async () => {
  let n = 0, zed = 0, od = "", srdce = 0;
  try {
    const j = await (await fetch(ZAKLAD + "/stav", { cache: "no-store" })).json();
    srdce = j.nove || 0; zed = j.zed || 0; od = j.zedOd || ""; n = srdce + zed;
  } catch (x) {}
  // Číslo na ikoně jen podle skutečně nových věcí (Staňa 13. 12.: svítila 1 a uvnitř nic nebylo)
  // Na ikoně součet za všechny blízké, ne jen za tohohle (jinak by se čísla přepisovala)
  await pocetNaIkone(ZAKLAD, n);
  // Text vzkazu se do upozornění nedává: je zašifrovaný a server ho nezná
  const radky = [];
  if (zed) radky.push("💬 " + (zed === 1 ? od + " napsal(a) celé rodině" : zed + " nové vzkazy pro celou rodinu"));
  if (srdce || !zed) radky.push(TEXT);
  await self.registration.showNotification(NAZEV, { body: radky.join("\\n"), icon: "/ikona/jsme-tu-192.png?v=4", tag: "jsmetu-srdce", data: { zed: zed > 0 } });
})()));
self.addEventListener("notificationclick", (e) => {
  e.notification.close();
  e.waitUntil((async () => {
    const okna = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    const cil = ZAKLAD + (e.notification.data && e.notification.data.zed ? "#zed" : "");
    // Stránka už je otevřená (třeba na obrazovce Fotka): přepnout ji rovnou tam, kam upozornění patří.
    // Srdíčko = úvod (srdíčka jsou nahoře), Mezi námi = #zed. Stránka to udělá sama podle zprávy.
    for (const o of okna) if (o.url.includes(ZAKLAD)) {
      try { o.postMessage({ jdi: cil.slice(ZAKLAD.length) }); } catch (x) {}
      return o.focus();
    }
    return self.clients.openWindow(cil);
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
button.sec,a.btn.sec{background:transparent;color:var(--accent);border:2px solid var(--accent)}a.btn{text-decoration:none;box-sizing:border-box}button.rec{background:var(--bad)}
button:disabled{opacity:.5}textarea,input[type=text],input[type=tel]{width:100%;font:18px system-ui,sans-serif;padding:12px;border-radius:12px;border:1px solid var(--line);background:var(--bg);color:var(--ink)}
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
button.odkaz{background:transparent;color:var(--accent);font:600 17px system-ui,sans-serif;padding:6px 0;margin:0 0 4px;text-align:left;width:auto;text-decoration:underline}input[type=file]{display:none}
#zedSeznam{max-height:60vh;overflow-y:auto;margin:10px 0}#zedSeznam li.zm{background:var(--bg);border-radius:14px;padding:8px 12px;margin:8px 40px 8px 0}
#zedSeznam li.moje{margin:8px 0 8px 40px;background:color-mix(in srgb,var(--accent) 12%,var(--card))}#zedSeznam li small{display:block;color:var(--muted);font-size:14px}
#zedSeznam li.zs{font-size:14px;text-align:center}#zedSeznam li div{white-space:pre-wrap;overflow-wrap:anywhere}
.dlazdice{display:grid;grid-template-columns:1fr 1fr;gap:14px;margin:14px 0}
a.dl,button.dl{position:relative;display:flex;flex-direction:column;align-items:center;justify-content:flex-start;gap:4px;min-height:clamp(110px,17vh,175px);padding:16px 6px 10px;background:var(--card);border:1px solid var(--line);border-radius:22px;color:var(--ink);text-decoration:none;text-align:center;-webkit-tap-highlight-color:transparent}
a.dl:active,button.dl:active{background:var(--line)}.dl .ik{font-size:40px;line-height:1.15}.dl b{font-size:22px;line-height:1.2}.dl small{font-size:15px;color:var(--muted);font-weight:400}
.dl .pocet{position:absolute;top:6px;right:6px;min-width:44px;height:44px;padding:0 10px;border-radius:22px;background:var(--bad);color:#fff;font:700 22px/38px system-ui,sans-serif;border:3px solid #fff;box-shadow:0 2px 6px rgba(0,0,0,.25)}
button.zpet{background:var(--card);color:var(--ink);border:2px solid var(--line);font-size:22px;text-align:left;padding:14px 18px;margin:0 0 6px}.zedInfo{margin-top:12px}li.host{display:flex;align-items:center;gap:10px;justify-content:space-between}li.host button{width:auto;margin:0;padding:8px 14px}a.dl small.odebrat{color:var(--bad);font-weight:700}a.vsichni{display:block;background:var(--card);color:var(--ink);border:2px solid var(--line);border-radius:14px;font:700 22px system-ui,sans-serif;padding:14px 18px;margin:0 0 10px;text-decoration:none}.komu{display:grid;gap:8px;margin-top:12px}.komu label{display:flex;align-items:center;gap:10px;padding:12px 14px;border:2px solid var(--line);border-radius:14px;font-weight:700;cursor:pointer}.komu label:has(input:checked){border-color:var(--accent);background:color-mix(in srgb,var(--accent) 10%,var(--card))}.komu input{width:24px;height:24px;flex:none;accent-color:var(--accent)}.komu span::first-letter{text-transform:uppercase}.komu small{display:block;font-weight:400;color:var(--muted);font-size:15px}#zedSeznam img{max-width:100%;border-radius:10px;margin-top:6px;display:block}.obr .card h2{margin:0 0 8px}button.dl{font:inherit;width:auto;margin:0;cursor:pointer;box-shadow:none}button.dl.vol{border:3px solid var(--accent);min-height:clamp(130px,20vh,190px)}.otazka{font:700 24px system-ui,sans-serif;margin:10px 0 0}p.rezim{font:700 22px system-ui,sans-serif;margin:12px 0 0;display:flex;align-items:center;gap:12px;flex-wrap:wrap}p.rezim .odkaz{width:auto;margin:0}.dl{-webkit-touch-callout:none;-webkit-user-select:none;user-select:none}a.dl.sfotkou{padding:6px 6px 4px;gap:2px}a.dl.sfotkou b{font-size:17px}.dl img.fotka{height:clamp(84px,14vh,146px);width:auto;max-width:100%;aspect-ratio:1;object-fit:cover;border-radius:16px;display:block;pointer-events:none;-webkit-user-drag:none}.menu{position:fixed;inset:0;background:rgba(0,0,0,.45);display:flex;align-items:flex-end;justify-content:center;z-index:50;padding:12px}.menu[hidden]{display:none}.menu .card{width:100%;max-width:520px;margin:0}.okno{width:min(78vw,320px);aspect-ratio:1;margin:8px auto;border-radius:18px;overflow:hidden;touch-action:none;background:#000;position:relative}.okno canvas{width:100%;height:100%;display:block}.zoom{display:grid;grid-template-columns:1fr 1fr;gap:10px}.zoom button{margin-top:8px}a.card.nove{display:flex;align-items:center;justify-content:space-between;gap:10px;text-decoration:none;color:var(--ink);border:3px solid var(--bad);font-size:20px}a.card.nove .jdi{color:var(--accent);font-weight:700;white-space:nowrap}.dl .co{font-size:15px;color:var(--bad);font-weight:700}.vol .ik img{width:64px;height:64px;border-radius:50%;object-fit:cover;display:block;margin:0 auto}`;

const STRANKA_NEPLATNA = `<!doctype html><html lang="cs"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="apple-mobile-web-app-title" content="Jsme tu"><meta name="application-name" content="Jsme tu"><meta name="theme-color" content="#0136AE">
<link rel="icon" type="image/png" href="/ikona/jsme-tu-192.png?v=4"><link rel="apple-touch-icon" href="/ikona/jsme-tu-180.png?v=4">
<title>Jsme tu</title><style>${STYL}</style></head><body><main><button class="zpet" id="zpet" hidden>⬅ Zpět</button><h1>Odkaz už neplatí</h1>
<p>Tento odkaz nefunguje. Na telefonu seniora otevřete „Nebojím se“, Nastavení, a v části Od rodiny ťukněte na Poslat odkaz znovu.</p></main>
<script>
// Zpět jen tam, odkud se dá vrátit (z Jsme tu nebo z jiné stránky)
const z = document.getElementById("zpet");
let seznam = false; try { seznam = sessionStorage.getItem("jsmetu-rozcesti") === "1" || JSON.parse(localStorage.getItem("jsmetu-seznam") || "[]").length > 0; } catch (e) { }
if (seznam || history.length > 1) z.hidden = false;
z.addEventListener("click", () => { if (history.length > 1) history.back(); else location.replace("/jsme-tu"); });
</script></body></html>`;

const STRANKA = `<!doctype html><html lang="cs"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex"><meta name="apple-mobile-web-app-title" content="Jsme tu"><meta name="application-name" content="Jsme tu"><meta name="theme-color" content="#0136AE">
<link rel="icon" type="image/png" href="/ikona/jsme-tu-192.png?v=4"><link rel="apple-touch-icon" href="/ikona/jsme-tu-180.png?v=4">
<link rel="manifest" href="{{ZAKLAD}}/manifest"><title>Jsme tu</title><style>${STYL}</style></head><body><main>
<div id="domu">
<!-- Staňa 16. 12.: všude velké Zpět. Z dlaždic Rodina/Děda zpět na volbu, z volby zpět do Jsme tu (všichni blízcí). -->
<button class="zpet" id="horniZpet" hidden>⬅ Zpět</button>
<h1>{{NADPIS}}</h1>
<div class="card srdce" id="ticho" hidden><b>⚠️ Telefon {{GEN_TEL}} se už <span id="tichoDny"></span> nepřipojil.</b>
<p>Co sem pošlete, tam teď nedojde. Nejspíš byla „Nebojím se“ na tom telefonu znovu nainstalovaná a tenhle odkaz už neplatí.</p>
<p>Na tom telefonu otevřete <b>Nastavení</b>, sjeďte k části <b>Od rodiny</b> a ťukněte na <b>Poslat odkaz znovu v SMS</b>. Pak otevřete nový odkaz z SMS.</p></div>
<div class="card srdce" id="srdce" hidden></div>
<!-- Staňa 13. 12.: po ťuknutí na dědu se nejdřív zeptat, komu: celé rodině, nebo jen dědovi. Pokaždé znovu. -->
<div id="volba"><!-- Bez nadpisu (Staňa 13. 12.: každému je jasné, že ťukne na dlaždici) -->
  <div class="dlazdice">
    <button class="dl vol" data-rezim="rodina"><span class="ik">👪</span><b>Rodina</b><small>uvidí všichni, i {{KDO_JE}}</small><span class="pocet" id="zedPocet" hidden></span></button>
    <button class="dl vol" data-rezim="senior"><span class="ik">{{IKONA_SENIORA}}</span><b class="komuVelke">{{KDO_JE_VELKE}}</b><small>uvidí jen {{KDO_JE}}</small><span class="pocet" id="srdcePocet" hidden></span></button>
  </div>
</div>
<div id="rezimHlava" hidden><p class="rezim"><span id="rezimText"></span> <button class="odkaz" id="rezimZmenit">Změnit</button></p></div>
<div class="dlazdice" id="rezimDlazdice" hidden>
  <a class="dl" href="#zed" data-jen="rodina"><span class="ik">✍️</span><b>Napsat</b><small>do společného vlákna</small><span class="pocet" id="zedPocetNapsat" hidden></span></a>
  <a class="dl" href="#text" data-jen="senior"><span class="ik">✍️</span><b>Napsat vzkaz</b></a>
  <a class="dl" href="#foto"><span class="ik">📷</span><b>Fotka</b></a>
  <a class="dl" href="#video"><span class="ik">🎬</span><b>Video</b></a>
  <a class="dl" href="#hlas"><span class="ik">🎤</span><b>Hlasový vzkaz</b></a>
  <a class="dl" href="#seznam"><span class="ik">📋</span><b>Co odešlo</b><span class="pocet" id="srdcePocet2" hidden></span></a>
</div>
<div class="dlazdice">
  <a class="dl" href="#ulozit" id="dlUlozit"><span class="ik">📌</span><b>Uložit na plochu</b></a>
  <a class="dl" href="#zvonek" id="dlZvonek" hidden><span class="ik">🔔</span><b>Upozornění</b></a>
</div>
<button class="odkaz" id="uvodZpet" hidden>ⓘ Jak to funguje</button>
<div class="card" id="uvodBox">{{CO_SE_DEJE}}</div>
<p class="muted">Fotky a vzkazy se samy smažou po 30 dnech. Odkaz je jen pro vás, nikomu ho neposílejte.</p>
</div>
<section class="obr" id="o-foto" hidden>
<button class="zpet">⬅ Zpět</button>
<p class="muted">{{UVOD}}</p>
<div class="card">
  <h2>📷 Fotka</h2>
  <label class="btn" for="foto">Vyfotit nebo vybrat fotku</label>
  <input type="file" id="foto" accept="image/*">
  <img id="nahled" class="nahled" alt="" hidden>
  <p class="muted">Můžete připsat pár slov, přečtou se nahlas:</p>
  <input type="text" id="fotoPopis" maxlength="300" placeholder="Třeba: Tady je Anička na výletě">
  <div class="komu" hidden data-druh="foto">
    <label><input type="radio" name="komu-foto" value="senior" checked><span>Jen {{KOMU}}</span></label>
    <label><input type="radio" name="komu-foto" value="rodina"><span>{{KOMU}} i celé rodině<small>kopie do 💬 Mezi námi</small></span></label>
  </div>
  <button id="fotoPoslat" disabled>Poslat fotku</button>
  <p id="fotoStav" class="stav"></p>
</div>
</section>
<section class="obr" id="o-video" hidden>
<button class="zpet">⬅ Zpět</button>
<p class="muted">{{UVOD}}</p>
<div class="card">
  <h2>🎬 Video</h2>
  <p class="muted">Krátké video, nejvýš 1 minuta. Delší video se pošle jen jeho první minuta.</p>
  <label class="btn" for="video">Natočit nebo vybrat video</label>
  <input type="file" id="video" accept="video/*">
  <video id="videoNahled" class="nahled" controls playsinline hidden></video>
  <input type="text" id="videoPopis" maxlength="300" placeholder="Můžete připsat pár slov">
  <div class="komu" hidden data-druh="video">
    <label><input type="radio" name="komu-video" value="senior" checked><span>Jen {{KOMU}}</span></label>
    <label><input type="radio" name="komu-video" value="rodina"><span>{{KOMU}} i celé rodině<small>kopie do 💬 Mezi námi</small></span></label>
  </div>
  <button id="videoPoslat" disabled>Poslat video</button>
  <p id="videoStav" class="stav"></p>
</div>
</section>
<section class="obr" id="o-hlas" hidden>
<button class="zpet">⬅ Zpět</button>
<p class="muted">{{UVOD}}</p>
<div class="card">
  <h2>🎤 Hlasový vzkaz</h2>
  <p class="muted">Nejvýš 1 minuta.</p>
  <button id="nahrat" class="rec">● Začít nahrávat</button>
  <div class="meric" id="meric" hidden><span class="tecka"></span><canvas id="vlny" height="56"></canvas><b id="cas">0:00</b></div>
  <audio id="poslech" controls hidden></audio>
  <div class="komu" hidden data-druh="hlas">
    <label><input type="radio" name="komu-hlas" value="senior" checked><span>Jen {{KOMU}}</span></label>
    <label><input type="radio" name="komu-hlas" value="rodina"><span>{{KOMU}} i celé rodině<small>kopie do 💬 Mezi námi</small></span></label>
  </div>
  <button id="hlasPoslat" disabled>Poslat vzkaz</button>
  <p id="hlasStav" class="stav"></p>
</div>
</section>
<section class="obr" id="o-text" hidden>
<button class="zpet">⬅ Zpět</button>
<p class="muted">{{UVOD}}</p>
<div class="card">
  <h2>✍️ Napsat vzkaz</h2>
  <textarea id="text" rows="3" maxlength="300" placeholder="Třeba: Ahoj, v neděli přijedeme na oběd."></textarea>
  <div class="komu" hidden data-druh="text">
    <label><input type="radio" name="komu-text" value="senior" checked><span>Jen {{KOMU}}</span></label>
    <label><input type="radio" name="komu-text" value="rodina"><span>{{KOMU}} i celé rodině<small>kopie do 💬 Mezi námi</small></span></label>
  </div>
  <button id="textPoslat">Poslat vzkaz</button>
  <p id="textStav" class="stav"></p>
</div>
</section>
<section class="obr" id="o-zed" hidden>
<button class="zpet">⬅ Zpět</button>
<div class="card zed">
  <h2>👪 Celá rodina</h2>
  <p class="muted">Celá rodina v jednom vlákně. {{KDO_JE_VELKE}} to vidí ve svém telefonu v Od rodiny a může odpovědět.</p>
  <div id="zedZamceno" hidden>
    <p class="stav" id="zedZamcenoText"></p>
    <button class="sec" id="zedTady" hidden>Chci nástěnku tady v prohlížeči</button>
  </div>
  <ul id="zedSeznam"></ul>
  <div id="zedPsat" hidden>
    <textarea id="zedText" rows="2" maxlength="2000" placeholder="Napište vzkaz celé rodině"></textarea>
    <button id="zedPoslat">Poslat celé rodině</button>
    <p id="zedStav" class="stav"></p>
  </div>
  <details class="zedInfo"><summary class="muted">ⓘ Nápověda</summary>
    <p class="muted">Vzkazy vidí lidé z rodiny, kteří mají svůj odkaz, a {{KDO_JE}} v aplikaci Nebojím se. Jsou uložené zašifrovaně na našem serveru, stejně chráněné jako fotky a vzkazy pro {{KOMU}}.</p>
    <p class="muted">Vzkazy se samy smažou po 30 dnech.</p>
    <button class="sec maly" id="zedZnovu">Založit nástěnku znovu (staré vzkazy zmizí)</button>
  </details>
</div>
</section>
<section class="obr" id="o-seznam" hidden>
<button class="zpet">⬅ Zpět</button>
<div class="card">
  <h2>Co jste poslali {{KOMU}}</h2>
  <ul id="seznam"><li class="muted">Načítám…</li></ul>
</div>
</section>
<section class="obr" id="o-ulozit" hidden>
<button class="zpet">⬅ Zpět</button>
<div class="card" id="pridatDoIkony" hidden>
  <h2>📲 Už máte ikonu Jsme tu?</h2>
  <p>Pak už nic nedělejte a zavřete to. Až otevřete ikonu Jsme tu, bude tam {{KDO_JE}} jako nová dlaždice.</p>
  <details><summary class="muted">Neobjevil se tam?</summary>
  <ol><li>Ťukněte na <b>Kopírovat odkaz</b>.</li><li>Otevřete ikonu <b>Jsme tu</b>, ťukněte na <b>➕ Přidat blízkého</b> a pak na <b>Vložit odkaz</b>.</li></ol>
  <button class="sec" id="kopirovat">Kopírovat odkaz</button><p class="stav" id="kopirovatStav"></p></details>
</div>
<div class="card" id="ulozit">
  <h2>📌 Uložit na plochu</h2>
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
</div>
</section>
<section class="obr" id="o-zvonek" hidden>
<button class="zpet">⬅ Zpět</button>
<div class="card" id="zvonek"><h2>🔔 Upozornění</h2><p>Chcete vědět, když vám {{KDO_JE}} pošle srdíčko nebo někdo napíše celé rodině?</p>
<p class="muted">Na ikonce na ploše se pak ukáže červené číslo a telefon vám to krátce oznámí.</p>
<button id="zvonekZapnout">Zapnout upozornění</button><p class="stav" id="zvonekStav"></p></div>
</section>
</main>
<script>
${POCTY_JS}
const zaklad = location.pathname.replace(/\\/$/, "");
const $ = (id) => document.getElementById(id);
// Obrazovky jako v aplikaci u babičky: úvod s dlaždicemi, každá dlaždice otevře svou obrazovku s velkým Zpět.
// Adresa #foto, #zed… ať funguje i tlačítko Zpět v telefonu.
let zDomu = false;
// Horní Zpět: vede do Jsme tu (všichni blízcí), jen když jich je víc nebo sem člověk přišel z Jsme tu
var maRozcesti = false;
const zRozcesti = new URLSearchParams(location.search).get("z") === "rozcesti";
function horniZpet() { const b = document.getElementById("horniZpet"); if (b) b.hidden = !(rezim || maRozcesti); }
function ukazat() {
  const id = location.hash.slice(1);
  const o = id && document.getElementById("o-" + id);
  document.querySelectorAll(".obr").forEach((x) => { x.hidden = x !== o; });
  $("domu").hidden = !!o;
  if (o) { window.scrollTo(0, 0); if (id === "zed") { if (!rezim && typeof nastavRezim === "function") nastavRezim("rodina"); $("zedPocet").hidden = true; $("zedPocetNapsat").hidden = true; if (typeof zedNacist === "function") zedNacist(); } }
  if (!o) { zDomu = false; if (typeof nacist === "function") nacist(); }
}
function zpet() { if (zDomu) history.back(); else { history.replaceState(null, "", location.pathname); ukazat(); } }
window.addEventListener("hashchange", ukazat);
// Ťuknutí na upozornění, když už je stránka otevřená: rovnou na správnou obrazovku (#zed, nebo úvod se srdíčky)
if (navigator.serviceWorker) navigator.serviceWorker.addEventListener("message", (e) => {
  const jdi = e.data && typeof e.data.jdi === "string" ? e.data.jdi : null;
  if (jdi === null) return;
  if (jdi.startsWith("#")) { if (location.hash !== jdi) { zDomu = false; history.replaceState(null, "", location.pathname + jdi); } }
  else history.replaceState(null, "", location.pathname);
  ukazat();
  if (!jdi && typeof nacist === "function") nacist();
});
document.addEventListener("click", (e) => {
  const a = e.target.closest && e.target.closest("a.dl"); if (a) zDomu = true;
  if (e.target.closest && e.target.closest("#horniZpet")) {
    if (rezim) { nastavRezim(null); window.scrollTo(0, 0); return; }
    // Přišel z Jsme tu: obyčejně zpátky. Jinak otevřít Jsme tu a tam nabídnout Zpět sem (bez hromadění historie).
    if (zRozcesti && history.length > 1) { history.back(); return; }
    try { sessionStorage.setItem("jsmetu-zpet", zaklad); } catch (e) { }
    location.replace("/jsme-tu");
    return;
  }
  if (e.target.closest && e.target.closest("button.zpet")) zpet();
});
function stav(el, text, ok) { el.textContent = text; el.className = "stav " + (ok ? "ok" : "chyba"); }
// Komu: jen seniorovi, nebo celé rodině (kopie do společného vlákna). Volí se po otevření stránky (Staňa 13. 12.).
const KOMU = {{KOMU_JSON}};
// Komu se píše, rozhoduje volba po otevření (Celé rodině / Jen seniorovi). Nepamatuje se, ptá se pokaždé.
let rezim = null;
function nastavRezim(r) {
  rezim = r;
  $("volba").hidden = !!r; $("rezimHlava").hidden = !r; $("rezimDlazdice").hidden = !r;
  if (r) $("rezimText").textContent = r === "rodina" ? "👪 Rodina" : {{KDO_JE_VELKE_JSON}};
  document.querySelectorAll("[data-jen]").forEach((x) => { x.hidden = x.dataset.jen !== r; });
  document.querySelectorAll('.komu input[value="' + (r || "senior") + '"]').forEach((x) => { x.checked = true; });
  horniZpet();
}
document.querySelectorAll("button.vol").forEach((b) => b.addEventListener("click", () => nastavRezim(b.dataset.rezim)));
// Fotka blízkého (z dlaždice v Jsme tu) i na volbě Jen …
fetch(zaklad + "/foto", { cache: "no-store" }).then((r) => r.json()).then((j) => {
  if (!j.foto) return; const ik = document.querySelector('button.vol[data-rezim="senior"] .ik'); if (!ik) return;
  const im = document.createElement("img"); im.src = j.foto; im.alt = ""; ik.textContent = ""; ik.appendChild(im);
}).catch(() => {});
$("rezimZmenit").addEventListener("click", () => nastavRezim(null));
function komuVolba(druh) { return rezim === "rodina" ? "rodina" : "senior"; }
nastavRezim(null);
async function nahledFotky(blob) {
  const bmp = await createImageBitmap(blob);
  const k = Math.min(1, 480 / Math.max(bmp.width, bmp.height));
  const c = document.createElement("canvas"); c.width = Math.round(bmp.width * k); c.height = Math.round(bmp.height * k);
  c.getContext("2d").drawImage(bmp, 0, 0, c.width, c.height);
  for (const q of [0.7, 0.5, 0.35]) { const u = c.toDataURL("image/jpeg", q); if (u.length < 40000) return u; }
  return "";
}
async function sdiletRodine(druh, popis, soubor) {
  try {
    if (!rodKlic) await zedNacist();
    if (!rodKlic) return false;
    const zprava = { t: popis, k: druh };
    if (soubor) { try { zprava.n = await nahledFotky(soubor); } catch (e) { } }
    const { j } = await zedPost("zedposlat", { sifra: await zasifrovatZpravu(zprava) });
    if (j.ok) { zedNacist(); return true; }
  } catch (e) { }
  return false;
}
async function poslat(fd, el, tlacitko, zprava) {
  tlacitko.disabled = true; stav(el, zprava || "Posílám…", true);
  try {
    const r = await fetch(zaklad + "/poslat", { method: "POST", body: fd });
    const j = await r.json().catch(() => ({}));
    if (r.ok && j.ok) {
      stav(el, "✓ Odesláno " + (rezim === "rodina" ? "" : "jen ") + KOMU + ". Na telefonu se to ukáže do 15 minut.", true); nacist();
      const druh = String(fd.get("druh") || "");
      if (komuVolba(druh) === "rodina") {
        const ok = await sdiletRodine(druh, String(fd.get("popis") || ""), druh === "foto" ? fd.get("soubor") : null);
        if (ok) stav(el, "✓ Odesláno celé rodině.", true);
        else stav(el, "✓ " + KOMU.charAt(0).toUpperCase() + KOMU.slice(1) + " odesláno. Ostatním z rodiny se to teď poslat nepodařilo, zkuste to znovu za chvíli.", false);
      }
      return true;
    }
    const proc = { velke: "Soubor je moc velký.", typ: "Tento druh souboru neumím poslat.", moc: "Dnes už odešlo moc věcí, zkuste to zítra." }[j.chyba];
    stav(el, proc || "Nepodařilo se odeslat, zkuste to znovu.", false);
  } catch (e) { stav(el, "Není připojení k internetu, zkuste to znovu.", false); }
  tlacitko.disabled = false; return false;
}

// Jedna ikona pro všechny blízké: stránka se zapíše do seznamu v telefonu (rozcestí /jsme-tu ho ukáže jako dlaždice)
// a na server pod tajné číslo ikony (h). Ikona na ploše iPhonu má jinou paměť než Safari, ale číslo h si nese
// v adrese, takže nového blízkého otevřeného v Safari uvidí sama, bez kopírování.
function rozcestiH() {
  let h = null;
  try { h = localStorage.getItem("jsmetu-h"); } catch (e) { }
  if (!h || !/^[A-Za-z0-9_-]{16,64}$/.test(h)) {
    h = btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(16)))).replace(/\\+/g, "-").replace(/\\//g, "_").replace(/=+$/, "");
    try { localStorage.setItem("jsmetu-h", h); } catch (e) { }
  }
  return h;
}
try {
  const h = rozcestiH();
  document.querySelector('link[rel="manifest"]').href = zaklad + "/manifest?h=" + h;
  fetch("/jsme-tu/pridat", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ h, cesta: zaklad }) }).catch(() => {});
} catch (e) { }
try {
  const sez = JSON.parse(localStorage.getItem("jsmetu-seznam") || "[]").filter((x) => x && x.cesta !== zaklad);
  sez.push({ cesta: zaklad, jmeno: {{KDO_JE_VELKE_JSON}}, cas: Date.now() });
  localStorage.setItem("jsmetu-seznam", JSON.stringify(sez.slice(-12)));
  if (sez.length > 1 || new URLSearchParams(location.search).get("z") === "rozcesti") sessionStorage.setItem("jsmetu-rozcesti", "1");
  if (sessionStorage.getItem("jsmetu-rozcesti") === "1") { maRozcesti = true; horniZpet(); }
} catch (e) { }
// Návod k uložení: na začátku otevřený. Když je stránka už spuštěná z plochy, jen zavřený nadpis.
// Spuštěná z plochy: krok a návod „uložte na plochu“ vůbec neukazovat (Staňa 7. 12.: už to na ploše mám).
const zPlochy = !!(window.navigator.standalone || (window.matchMedia && matchMedia("(display-mode: standalone)").matches));
if (!zPlochy && /iPhone|iPad|iPod/.test(navigator.userAgent)) $("pridatDoIkony").hidden = false;
$("kopirovat").addEventListener("click", async () => {
  try { await navigator.clipboard.writeText(location.origin + zaklad); stav($("kopirovatStav"), "✓ Zkopírováno. Teď otevřete ikonu Jsme tu.", true); }
  catch (e) { stav($("kopirovatStav"), "Nepodařilo se. Podržte prst na odkazu v SMS a dejte Kopírovat.", false); }
});
if (zPlochy) { $("dlUlozit").hidden = true; document.querySelectorAll(".krok-ulozit").forEach((li) => { li.hidden = true; }); }
// Úvodní kartu jde schovat; zůstane jen malý odkaz „Jak to funguje“, kterým se zase ukáže.
const KLIC_UVOD = "jsmetu-uvod-schovano";
// Schování se pamatuje v telefonu i na serveru (Staňa 10. 12.: pořád to musel potvrzovat znovu,
// protože ikona na ploše a prohlížeč mají každý svoji paměť). Stačí jedno z toho a karta zůstane schovaná.
function uvodSchovany(ano, ulozit) {
  $("uvodBox").hidden = ano; $("uvodZpet").hidden = !ano;
  try { ano ? localStorage.setItem(KLIC_UVOD, "1") : localStorage.removeItem(KLIC_UVOD); } catch (e) {}
  if (ulozit) fetch(zaklad + "/uvod", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ schovano: ano }) }).catch(() => {});
}
$("uvodSchovat").onclick = () => uvodSchovany(true, true);
$("uvodZpet").onclick = () => { uvodSchovany(false, true); window.scrollTo(0, 0); };
(function () {
  const naServeru = {{UVOD_SCHOVANO}};
  let vTelefonu = false;
  try { vTelefonu = localStorage.getItem(KLIC_UVOD) === "1"; } catch (e) {}
  if (naServeru || vTelefonu) uvodSchovany(true, !naServeru);
})();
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
  return umiWebCodecs() || !!(window.MediaRecorder && HTMLCanvasElement.prototype.captureStream && (window.AudioContext || window.webkitAudioContext));
}
// Převod přes WebCodecs (Mediabunny): video se čte snímek po snímku, ne přehráváním na obrazovce,
// takže výsledek má pravidelných 30 snímků za vteřinu a nic se nevynechá ani nezdvojí.
// Výstup MP4 / H.264 nejvýš 960 bodů, otočení zapečené do obrazu: to přehraje plynule i starý Android.
// Staré kreslení přes plátno (zmensitPrehranim) zůstává jen pro prohlížeče bez WebCodecs.
function umiWebCodecs() { return !!(window.VideoEncoder && window.VideoDecoder && window.VideoFrame); }
async function zmensit(soubor, el) {
  if (umiWebCodecs()) {
    try { return await zmensitWebCodecs(soubor, el); }
    catch (e) { console.warn("WebCodecs převod nevyšel, zkouším přehráváním", e); }
  }
  return zmensitPrehranim(soubor, el);
}
async function zmensitWebCodecs(soubor, el) {
  const MB = await import(location.origin + "/knihovna/mediabunny-1.66.7.mjs");
  const input = new MB.Input({ source: new MB.BlobSource(soubor), formats: MB.ALL_FORMATS });
  const target = new MB.BufferTarget();
  const output = new MB.Output({ format: new MB.Mp4OutputFormat({ fastStart: "in-memory" }), target });
  const mamZvuk = (await input.getAudioTracks()).length > 0;
  const delka = await input.computeDuration().catch(() => VIDEO_DELKA);
  const conv = await MB.Conversion.init({
    input, output, tracks: "primary", showWarnings: false,
    trim: { start: 0, end: Math.min(delka || VIDEO_DELKA, VIDEO_DELKA) },
    video: async (t) => {
      const w = await t.getDisplayWidth(), h = await t.getDisplayHeight();
      const k = Math.min(1, 960 / Math.max(w || 960, h || 540));
      return { width: Math.round(w * k / 2) * 2, height: Math.round(h * k / 2) * 2, fit: "contain",
        codec: "avc", bitrate: 1500000, frameRate: 30, keyFrameInterval: 2,
        forceTranscode: true, allowTransformationMetadata: false };
    },
    audio: { codec: "aac" }, // zvuk z iPhonu (AAC) se jen zkopíruje, jiný se převede
  });
  if (!conv.isValid) throw new Error("nelze: " + conv.discardedTracks.map((d) => d.reason).join(","));
  // Bez zvuku video neposílat, radši zkusit starou cestu
  if (mamZvuk && conv.discardedTracks.some((d) => d.track.type === "audio")) throw new Error("zvuk nejde převést");
  conv.onProgress = (p) => stav(el, "Zmenšuji video… " + Math.min(100, Math.round(100 * p)) + " %", true);
  await conv.execute();
  return new Blob([target.buffer], { type: "video/mp4" });
}
async function zmensitPrehranim(soubor, el) {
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
  const potrebaZmensit = f.size > VIDEO_RYCHLE || videoDelka > VIDEO_DELKA + 2 || !typOk || ((zIphonu || umiWebCodecs()) && umiZmensit());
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
  // S WebCodecs převést vždycky: babiččin telefon pak dostane jednotné, plynulé MP4
  if ((video.size > VIDEO_RYCHLE || videoDelka > VIDEO_DELKA + 2 || !typOk || zIphonu || umiWebCodecs()) && umiZmensit()) {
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
// Nahrávku převést na WAV: jeden kanál, 16 000 Hz, 16 bitů (minuta asi 1,9 MB; na řeč stačí)
async function naWav(blob) {
  const OAC = window.OfflineAudioContext || window.webkitOfflineAudioContext;
  if (!OAC) throw new Error("neumi");
  const data = await blob.arrayBuffer();
  const ctx = new OAC(1, 1, 16000);
  const buf = await new Promise((ok, chyba) => { const p = ctx.decodeAudioData(data, ok, chyba); if (p && p.catch) p.catch(chyba); });
  const n = buf.length, kan = buf.numberOfChannels, sr = buf.sampleRate;
  if (!n || buf.duration < 0.3) throw new Error("kratke");
  const mono = new Float32Array(n);
  for (let c = 0; c < kan; c++) { const d = buf.getChannelData(c); for (let i = 0; i < n; i++) mono[i] += d[i] / kan; }
  // Zesílit (Staňa 13. 12.: u dědy to hrálo strašně potichu). Nejhlasitější místa (bez ojedinělých špiček)
  // na 90 %, nejvýš 30×, a co by přeteklo, jemně zaoblit, ať to nechrčí.
  const abs = new Float32Array(n); for (let i = 0; i < n; i++) abs[i] = Math.abs(mono[i]);
  const vzorek = Array.from(abs.filter((_, i) => i % 8 === 0)).sort((x, y) => x - y);
  const spicka = vzorek[Math.floor(vzorek.length * 0.999)] || 0;
  const zisk = spicka > 0.0005 ? Math.min(30, 0.9 / spicka) : 1;
  for (let i = 0; i < n; i++) { const v = mono[i] * zisk; mono[i] = Math.abs(v) <= 0.9 ? v : Math.sign(v) * (0.9 + 0.1 * Math.tanh((Math.abs(v) - 0.9) / 0.1)); }
  const out = new DataView(new ArrayBuffer(44 + n * 2));
  const txt = (o, t) => { for (let i = 0; i < t.length; i++) out.setUint8(o + i, t.charCodeAt(i)); };
  txt(0, "RIFF"); out.setUint32(4, 36 + n * 2, true); txt(8, "WAVE"); txt(12, "fmt "); out.setUint32(16, 16, true);
  out.setUint16(20, 1, true); out.setUint16(22, 1, true); out.setUint32(24, sr, true); out.setUint32(28, sr * 2, true);
  out.setUint16(32, 2, true); out.setUint16(34, 16, true); txt(36, "data"); out.setUint32(40, n * 2, true);
  for (let i = 0; i < n; i++) { const v = Math.max(-1, Math.min(1, mono[i])); out.setInt16(44 + i * 2, v < 0 ? v * 0x8000 : v * 0x7fff, true); }
  return new Blob([out.buffer], { type: "audio/wav" });
}
$("nahrat").addEventListener("click", async () => {
  if (rec && rec.state === "recording") { rec.stop(); return; }
  // AudioContext vytvořit hned po ťuknutí, jinak ho iPhone nechá zamčený
  try { const AC = window.AudioContext || window.webkitAudioContext; ac = AC ? new AC() : null; if (ac && ac.state === "suspended") ac.resume(); } catch (e) { ac = null; }
  try {
    // Bez potlačení ozvěny a šumu: to je pro hovory a u nahrávky umí „vystřihnout“ slova (Staňa 13. 12.: chyběla slova)
    let proud;
    try { proud = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: true, channelCount: 1 } }); }
    catch (e) { proud = await navigator.mediaDevices.getUserMedia({ audio: true }); }
    const typ = ["audio/webm;codecs=opus", "audio/mp4", "audio/webm", "audio/ogg;codecs=opus"].find((t) => window.MediaRecorder && MediaRecorder.isTypeSupported(t)) || "";
    rec = new MediaRecorder(proud, typ ? { mimeType: typ } : undefined);
    kusy = [];
    rec.ondataavailable = (e) => { if (e.data.size) kusy.push(e.data); };
    rec.onstop = () => {
      clearTimeout(casovac); zastavitMeric(); proud.getTracks().forEach((t) => t.stop());
      const puvodni = new Blob(kusy, { type: (rec.mimeType || "audio/webm").split(";")[0] });
      stav($("hlasStav"), "Chystám nahrávku…", true);
      // Staňa 13. 12.: vzkaz z iPhonu se u dědy sekal (každé 2.–3. slovo chybělo). Nahrávka z prohlížeče
      // (WebM/MP4 z iPhonu) se proto převede na obyčejný zvuk WAV, který každý telefon přehraje plynule.
      naWav(puvodni).catch(() => puvodni).then((z) => {
        zvuk = z;
        $("poslech").src = URL.createObjectURL(zvuk); $("poslech").hidden = false;
        $("hlasPoslat").disabled = false; $("nahrat").textContent = "● Nahrát znovu";
        stav($("hlasStav"), "Nahráno. Můžete si to pustit, pak ťukněte na Poslat vzkaz.", true);
      });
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
    // Srdíčka jsou přečtená, až když člověk otevře Co odešlo (do té doby červené číslo na dlaždici)
    const j = await (await fetch(zaklad + "/stav" + (location.hash === "#seznam" && !document.hidden ? "?otevreno=1" : ""), { cache: "no-store" })).json();
    const ul = $("seznam"); ul.innerHTML = "";
    // Srdíčka za posledních 7 dní ukázat hned pod nadpisem
    const tyden = Date.now() - 7 * 864e5;
    const srdce = j.polozky.filter((p) => p.moje && p.srdce && p.srdce > tyden);
    const box = $("srdce"); box.innerHTML = "";
    if (srdce.length) {
      const h = document.createElement("b"); h.textContent = "❤️ " + srdceText; box.appendChild(h);
      for (const p of srdce) {
        const r = document.createElement("p");
        r.textContent = "na " + (CO[p.druh] || p.druh) + (p.popis ? " „" + p.popis.slice(0, 40) + "“" : "") + " · " + kdy(p.srdce);
        box.appendChild(r);
      }
    }
    // Staňa 13. 12.: žádné rámečky nahoře, jen červená čísla na dlaždicích (srdíčka jsou v Co odešlo)
    box.hidden = true;
    $("zedPocet").hidden = !j.zed || location.hash === "#zed";
    // Červená čísla přímo na dlaždicích, kam něco přišlo (Staňa 13. 12.: žádný rámeček nahoře)
    const cislo = (id, n) => { const el = $(id); if (!el) return; el.hidden = !n; el.textContent = n > 9 ? "9+" : String(n || ""); };
    cislo("zedPocetNapsat", location.hash === "#zed" ? 0 : j.zed);
    cislo("srdcePocet", j.nove); cislo("srdcePocet2", j.nove);
    $("zedPocet").textContent = j.zed > 9 ? "9+" : String(j.zed || "");
    // Číslo na ikoně na ploše: co tu ještě zbývá otevřít (+ ostatní blízcí)
    pocetNaIkone(zaklad, (location.hash === "#seznam" ? 0 : j.nove || 0) + (location.hash === "#zed" ? 0 : j.zed || 0));
    // Telefon seniora se dlouho neozval (víc než 2 dny): nejspíš přeinstalace, tahle schránka je opuštěná
    const ticho = j.telefon ? Date.now() - j.telefon : 0;
    if (ticho > 2 * 864e5) { const d = Math.floor(ticho / 864e5); $("tichoDny").textContent = d + (d < 5 ? " dny" : " dní"); }
    $("ticho").hidden = !(ticho > 2 * 864e5);
    if (!j.polozky.length) { ul.innerHTML = '<li class="muted">Zatím nic.</li>'; return; }
    for (const p of j.polozky) {
      const li = document.createElement("li");
      // Vždy vidět, komu to šlo (Staňa 11. 12.: má babičku i dědu a v historii to nepoznal)
      const co = document.createElement("b"); co.textContent = (CO[p.druh] || p.druh) + " → " + KOMU; li.appendChild(co);
      li.appendChild(document.createElement("br"));
      li.appendChild(document.createTextNode(kdy(p.cas) + " · " + (p.videno ? "viděno ✓" : "zatím neviděno")));
      if (p.srdce) { const sp = document.createElement("span"); sp.className = "srd"; sp.textContent = " · ❤️ srdíčko"; li.appendChild(sp); }
      ul.appendChild(li);
    }
  } catch (e) { }
}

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
    else if (Notification.permission === "default") $("dlZvonek").hidden = false;
  }).catch(() => {});
  $("zvonekZapnout").addEventListener("click", async () => {
    $("zvonekZapnout").disabled = true;
    try {
      const p = await Notification.requestPermission();
      if (p !== "granted") { stav($("zvonekStav"), "Upozornění nejsou povolená. Zapnout je jde v Nastavení telefonu.", false); return; }
      if (await prihlasit()) { stav($("zvonekStav"), "✓ Upozornění zapnutá.", true); $("dlZvonek").hidden = true; setTimeout(() => { if (location.hash === "#zvonek") zpet(); }, 2500); }
      else stav($("zvonekStav"), "Nepodařilo se, zkuste to znovu.", false);
    } catch (e) { stav($("zvonekStav"), "Nepodařilo se, zkuste to znovu.", false); }
    $("zvonekZapnout").disabled = false;
  });
}
nacist();
// Když je stránka otevřená, každou minutu se podívat, jestli nepřišlo srdíčko.
// Na obrazovce Co odešlo každých 15 s a hned po otevření (Staňa 13. 12.: tlačítko Obnovit bylo zbytečné).
setInterval(() => { if (!document.hidden) nacist(); }, 60000);
setInterval(() => { if (!document.hidden && location.hash === "#seznam") nacist(); }, 15000);
// Při každém přepnutí obrazovky přepočítat čísla (i na ikoně na ploše), třeba po otevření vlákna
window.addEventListener("hashchange", () => nacist());
document.addEventListener("visibilitychange", () => { if (!document.hidden) nacist(); });

// ---------- Mezi námi: rodinná nástěnka se šifrováním jen v telefonech rodiny ----------
// Každé zařízení má pár klíčů ECDH P-256 (soukromý nejde z prohlížeče vytáhnout). Společný klíč nástěnky (AES-GCM)
// vymyslí první zařízení a ostatním ho předává zabalený jejich veřejným klíčem. Server vidí jen zašifrované vzkazy.
const SCHRANKA = zaklad.split("/")[2] || "";
const TE = new TextEncoder(), TD = new TextDecoder();
const b64 = (b) => { let s = ""; new Uint8Array(b).forEach((x) => { s += String.fromCharCode(x); }); return btoa(s).replace(/\\+/g, "-").replace(/\\//g, "_").replace(/=+$/, ""); };
const zb64 = (s) => klicZ(s);
function idb(co, klic, hodnota) {
  return new Promise((ok, chyba) => {
    const o = indexedDB.open("jsmetu", 1);
    o.onupgradeneeded = () => o.result.createObjectStore("klice");
    o.onerror = () => chyba(o.error);
    o.onsuccess = () => {
      const t = o.result.transaction("klice", co === "get" ? "readonly" : "readwrite"), st = t.objectStore("klice");
      const r = co === "get" ? st.get(klic) : co === "del" ? st.delete(klic) : st.put(hodnota, klic);
      r.onsuccess = () => ok(r.result); r.onerror = () => chyba(r.error);
    };
  });
}
const K_ZAR = zaklad + ":zarizeni", K_ROD = zaklad + ":rodina";
let zarizeni = null, rodKlic = null, zedPo = 0, zedBezi = false, zedOtisk = null;
async function otisk(k) {
  const raw = await crypto.subtle.exportKey("raw", k);
  const h = await crypto.subtle.digest("SHA-256", new Uint8Array([...TE.encode("jsmetu-otisk-v1:"), ...new Uint8Array(raw)]));
  return [...new Uint8Array(h)].slice(0, 16).map((x) => x.toString(16).padStart(2, "0")).join("");
}
async function sdilenyKlic(soukromy, verejnyRaw, pouziti) {
  const ver = await crypto.subtle.importKey("raw", verejnyRaw, { name: "ECDH", namedCurve: "P-256" }, false, []);
  const bity = await crypto.subtle.deriveBits({ name: "ECDH", public: ver }, soukromy, 256);
  const hk = await crypto.subtle.importKey("raw", bity, "HKDF", false, ["deriveKey"]);
  return crypto.subtle.deriveKey({ name: "HKDF", hash: "SHA-256", salt: TE.encode(SCHRANKA), info: TE.encode("jsmetu-zabaleni-v1") },
    hk, { name: "AES-GCM", length: 256 }, false, [pouziti]);
}
async function zabalit(verejny) {
  const eph = await crypto.subtle.generateKey({ name: "ECDH", namedCurve: "P-256" }, true, ["deriveBits"]);
  const k = await sdilenyKlic(eph.privateKey, zb64(verejny), "encrypt");
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const c = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, k, await crypto.subtle.exportKey("raw", rodKlic));
  return b64(await crypto.subtle.exportKey("raw", eph.publicKey)) + "." + b64(iv) + "." + b64(c);
}
async function rozbalit(zabaleny) {
  const [e, iv, c] = zabaleny.split(".");
  const k = await sdilenyKlic(zarizeni.soukromy, zb64(e), "decrypt");
  const raw = await crypto.subtle.decrypt({ name: "AES-GCM", iv: zb64(iv) }, k, zb64(c));
  return crypto.subtle.importKey("raw", raw, { name: "AES-GCM" }, true, ["encrypt", "decrypt"]);
}
async function zasifrovat(text) { return zasifrovatZpravu({ t: text }); }
async function zasifrovatZpravu(o) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const c = await crypto.subtle.encrypt({ name: "AES-GCM", iv, additionalData: TE.encode(SCHRANKA) }, rodKlic, TE.encode(JSON.stringify(o)));
  return b64(iv) + "." + b64(c);
}
async function desifrovat(sifra) {
  const [iv, c] = sifra.split(".");
  const p = await crypto.subtle.decrypt({ name: "AES-GCM", iv: zb64(iv), additionalData: TE.encode(SCHRANKA) }, rodKlic, zb64(c));
  return JSON.parse(TD.decode(p));
}
function popisZarizeni() {
  const ua = navigator.userAgent;
  const co = /iPhone/.test(ua) ? "iPhone" : /iPad/.test(ua) ? "iPad" : /Android/.test(ua) ? "Android" : "počítač";
  return co + (zPlochy ? ", ikona na ploše" : ", prohlížeč");
}
async function zedPost(akce, data) {
  const r = await fetch(zaklad + "/" + akce, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(data) });
  return { status: r.status, j: await r.json().catch(() => ({})) };
}
async function noveZarizeni() {
  const par = await crypto.subtle.generateKey({ name: "ECDH", namedCurve: "P-256" }, false, ["deriveBits"]);
  const verejny = b64(await crypto.subtle.exportKey("raw", par.publicKey));
  const { j } = await zedPost("zedzarizeni", { verejny, popis: popisZarizeni() });
  if (!j.ok) throw new Error("zarizeni");
  zarizeni = { id: j.id, soukromy: par.privateKey };
  await idb("put", K_ZAR, zarizeni); await idb("del", K_ROD);
  rodKlic = null; zedPo = 0; $("zedSeznam").innerHTML = "";
}
async function zalozit(znovu) {
  const k = await crypto.subtle.generateKey({ name: "AES-GCM", length: 256 }, true, ["encrypt", "decrypt"]);
  const { status } = await zedPost("zedzalozit", { otisk: await otisk(k), zarizeni: zarizeni.id, znovu: !!znovu, klic: b64(await crypto.subtle.exportKey("raw", k)) });
  if (status === 200) { rodKlic = k; await idb("put", K_ROD, k); zedPo = 0; $("zedSeznam").innerHTML = ""; return true; }
  return false;
}
function zamceno(text, tady) {
  $("zedZamceno").hidden = !text; $("zedZamcenoText").textContent = text || ""; $("zedZamcenoText").className = "stav";
  $("zedTady").hidden = !tady; $("zedPsat").hidden = !!text;
}
// iPhone: stránka v Safari a ikona na ploše mají každá své úložiště, takže každá je pro nástěnku jiné zařízení.
// Ať v Safari zbytečně nevzniká druhé zařízení, nástěnka se tam otevře jen na přání.
const iosProhlizec = !zPlochy && (/iPhone|iPad|iPod/.test(navigator.userAgent) || (/Macintosh/.test(navigator.userAgent) && navigator.maxTouchPoints > 1));
async function zedNacist(hloubka) {
  hloubka = hloubka || 0;
  if (zedBezi) return;
  if (hloubka > 3) { if (!rodKlic) zamceno("Nástěnku se nepodařilo načíst. Zkontrolujte internet a zkuste to za chvíli znovu.", false); return; }
  zedBezi = true;
  try {
    if (!window.crypto || !crypto.subtle || !window.indexedDB) { zamceno("Tento prohlížeč šifrování neumí. Otevřete stránku v Chrome nebo Safari.", false); return; }
    if (!zarizeni) zarizeni = await idb("get", K_ZAR).catch(() => null);
    if (!zarizeni) {
      await noveZarizeni();
    }
    if (!rodKlic) rodKlic = await idb("get", K_ROD).catch(() => null);
    const r = await (await fetch(zaklad + "/zed?z=" + encodeURIComponent(zarizeni.id) + "&po=" + (rodKlic ? zedPo : 0) + (location.hash === "#zed" && !document.hidden ? "&videno=1" : ""), { cache: "no-store" })).json();
    if (r.muj === null) { await noveZarizeni(); zedBezi = false; return zedNacist(hloubka + 1); }
    if (!r.otisk) {
      // Nástěnku ještě nikdo nezaložil: založí ji tohle zařízení
      if (await zalozit(false)) { zedBezi = false; return zedNacist(hloubka + 1); }
      zedBezi = false; return zedNacist(hloubka + 1);
    }
    if (!rodKlic && r.muj === "vlastni") { await noveZarizeni(); zedBezi = false; return zedNacist(hloubka + 1); }
    if (rodKlic && (await otisk(rodKlic)) !== r.otisk) { rodKlic = null; await idb("del", K_ROD); zedPo = 0; $("zedSeznam").innerHTML = ""; }
    // Klíč je na serveru: otevřít hned, bez čekání na ostatní
    if (!rodKlic && r.klic) {
      try {
        const k = await crypto.subtle.importKey("raw", zb64(r.klic), { name: "AES-GCM" }, true, ["encrypt", "decrypt"]);
        if ((await otisk(k)) === r.otisk) { rodKlic = k; await idb("put", K_ROD, k); zedBezi = false; return zedNacist(hloubka + 1); }
      } catch (e) { }
    }
    if (!rodKlic && r.muj && r.muj !== "vlastni") {
      try {
        const k = await rozbalit(r.muj);
        if ((await otisk(k)) === r.otisk) { rodKlic = k; await idb("put", K_ROD, k); zedBezi = false; return zedNacist(hloubka + 1); }
      } catch (e) { }
    }
    // Starší nástěnka bez klíče na serveru a tenhle telefon klíč nemá: nikdy nečekat (Staňa 12. 12. viděl jen „Načítám“).
    // Založí se znovu s klíčem na serveru; ostatní telefony si nový klíč vezmou samy.
    if (!rodKlic && !r.klic && hloubka < 3) { if (await zalozit(true)) { zedBezi = false; return zedNacist(hloubka + 1); } }
    if (!rodKlic) { zamceno("Nástěnku se nepodařilo načíst. Zkontrolujte internet a zkuste to za chvíli znovu.", false); return; }
    zamceno("", false);
    zedOtisk = r.otisk;
    // Starší nástěnka: klíč na server ještě nikdo nenahrál, ať se další telefony otevřou hned
    if (!r.klic) zedPost("zedklic", { klic: b64(await crypto.subtle.exportKey("raw", rodKlic)) }).catch(() => {});
    // Předat klíč čekajícím zařízením rodiny
    for (const c of r.cekaji) { if (c.id !== zarizeni.id) await zedPost("zedodemknout", { id: c.id, zabaleny: await zabalit(c.verejny) }).catch(() => {}); }
    if (r.cekaji.some((c) => c.id !== zarizeni.id)) { zedBezi = false; return zedNacist(hloubka + 1); }
    const ul = $("zedSeznam");
    for (const z of r.zpravy) {
      zedPo = Math.max(zedPo, z.seq);
      const li = document.createElement("li"); li.className = z.druh === "text" ? (z.moje ? "zm moje" : "zm") : "zs muted";
      const hlava = document.createElement("small");
      if (z.druh === "text") {
        hlava.textContent = (z.moje ? "Vy" : z.od) + " · " + kdy(z.cas);
        const t = document.createElement("div");
        li.appendChild(hlava);
        try {
          const o = await desifrovat(z.sifra);
          // Kopie toho, co šlo seniorovi: nadpis, popisek, u fotky malý náhled
          const CO_KOPIE = { foto: "📷 fotku", video: "🎬 video", hlas: "🎤 hlasový vzkaz", text: "✍️ vzkaz" };
          if (o.k && CO_KOPIE[o.k]) {
            const h = document.createElement("b"); h.textContent = "Poslal(a) " + KOMU + " " + CO_KOPIE[o.k] + (o.t ? ":" : ""); li.appendChild(h);
          }
          t.textContent = o.t || "";
          li.appendChild(t);
          if (typeof o.n === "string" && o.n.startsWith("data:image/jpeg;base64,")) { const im = document.createElement("img"); im.src = o.n; im.alt = ""; li.appendChild(im); }
        } catch (e) { t.textContent = "(tento vzkaz nejde přečíst)"; t.className = "muted"; li.appendChild(t); }
      } else {
        // Záznamy o založení a nových zařízeních se neukazují (Staňa 12. 12.: moc složité)
        continue;
      }
      ul.appendChild(li);
    }
    if (!ul.children.length) ul.innerHTML = '<li class="muted prazdne">Zatím tu nic není. Napište první vzkaz.</li>';
    else if (r.zpravy.length) ul.querySelectorAll(".prazdne").forEach((x) => x.remove());
  } catch (e) {
    if (!rodKlic) zamceno("Nástěnku se nepodařilo načíst. Zkontrolujte internet a zkuste to za chvíli znovu.", false);
  } finally { zedBezi = false; }
}
$("zedTady").addEventListener("click", () => { try { localStorage.setItem("jsmetu-zed-tady", "1"); } catch (e) { } zedNacist(); });
$("zedPoslat").addEventListener("click", async () => {
  const t = $("zedText").value.trim(); if (!t || !rodKlic) return;
  $("zedPoslat").disabled = true; stav($("zedStav"), "Posílám…", true);
  try {
    const { j } = await zedPost("zedposlat", { sifra: await zasifrovat(t) });
    if (j.ok) { $("zedText").value = ""; stav($("zedStav"), "", true); await zedNacist(); }
    else stav($("zedStav"), j.chyba === "moc" ? "Dnes už odešlo moc vzkazů, zkuste to zítra." : "Nepodařilo se odeslat, zkuste to znovu.", false);
  } catch (e) { stav($("zedStav"), "Není připojení k internetu, zkuste to znovu.", false); }
  $("zedPoslat").disabled = false;
});
$("zedZnovu").addEventListener("click", async () => {
  if (!zarizeni) return;
  if (!confirm("Opravdu založit nástěnku znovu? Všechny vzkazy zmizí a ostatní z rodiny dostanou nový klíč, až si stránku otevřete.")) return;
  try { if (await zalozit(true)) { zedPo = 0; await zedNacist(); } } catch (e) { }
});
zedNacist();
ukazat();
setInterval(() => { if (!document.hidden) zedNacist(); }, 30000);
document.addEventListener("visibilitychange", () => { if (!document.hidden) zedNacist(); });
</script></body></html>`;


/** Rozcestí: jedna ikona Jsme tu pro všechny blízké. Seznam odkazů je jen v tomhle telefonu (localStorage). */
const ROZCESTI = `<!doctype html><html lang="cs"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex"><meta name="apple-mobile-web-app-title" content="Jsme tu"><meta name="application-name" content="Jsme tu"><meta name="theme-color" content="#0136AE">
<link rel="icon" type="image/png" href="/ikona/jsme-tu-192.png?v=4"><link rel="apple-touch-icon" href="/ikona/jsme-tu-180.png?v=4">
<link rel="manifest" href="/jsme-tu/manifest"><title>Jsme tu</title><style>${STYL}</style></head><body><main>
<div id="domu">
<!-- Staňa 16. 12.: když sem přišel ze stránky blízkého, velké Zpět vede zpátky k němu -->
<button class="zpet" id="zpetBlizky" hidden>⬅ Zpět</button>
<h1>Jsme tu</h1>
<div class="dlazdice" id="lide"></div>
<p class="muted" id="fotoTip" hidden>Tip: podržte prst na dlaždici a můžete na ni dát fotku.</p>
<div id="fotoMenu" class="menu" hidden><div class="card">
  <h2 id="fotoMenuNadpis"></h2>
  <div id="fotoVolby">
  <label class="btn" for="fotoVyber">📷 Vložit fotku</label>
  <input type="file" id="fotoVyber" accept="image/*" hidden>
  <button class="sec" id="fotoOdebrat" hidden>Odebrat fotku</button>
  </div>
  <!-- Staňa 13. 12.: po výběru fotky přiblížit tvář prsty a potvrdit -->
  <div id="orez" hidden>
    <p class="muted">Posuňte fotku prstem. Dvěma prsty (nebo tlačítky) přibližte tvář.</p>
    <div class="okno" id="orezOkno"><canvas id="orezPlatno"></canvas></div>
    <div class="zoom"><button class="sec" id="orezMinus">➖ Oddálit</button><button class="sec" id="orezPlus">➕ Přiblížit</button></div>
    <button id="orezOk">✓ Potvrdit</button>
  </div>
  <button class="sec" id="fotoZrusit">Zrušit</button>
  <p class="stav" id="fotoStav"></p>
</div></div>
<div id="zvonekBox" hidden><button id="zvonekZapnout">🔔 Zapnout upozornění</button>
<p class="muted">Pak uvidíte červené číslo i na ikoně Jsme tu na ploše, když vám něco přijde.</p><p class="stav" id="zvonekStav"></p></div>
<a class="btn sec" id="pozvatBtn" href="#pozvat" hidden>👪 Pozvat do rodiny</a>
<button class="odkaz" id="upravit" hidden>Upravit seznam</button>
<div class="card" id="naPlochu" hidden><b>📌 Uložte si to na plochu</b>
<p class="muted">iPhone: dole <b>Sdílet</b> (čtvereček se šipkou) → <b>Přidat na plochu</b> → <b>Přidat</b>. Android: vpravo nahoře <b>⋮</b> → <b>Přidat na plochu</b>.</p></div>
<button class="odkaz" id="chybi">ⓘ Někdo tu chybí?</button>
</div>
<section class="obr" id="o-pozvat" hidden>
<button class="zpet">⬅ Zpět</button>
<div class="card"><h2>👪 Pozvat do rodiny</h2>
<p>Třeba manželka: bude s vámi ve společném vlákně <b>👪 Celá rodina</b> a může posílat fotky a vzkazy babičce a dědovi.</p>
<p class="muted">Jméno, jak ho uvidí ostatní:</p>
<input type="text" id="pJmeno" maxlength="40" placeholder="Třeba: Jana">
<p class="muted">Telefon (pozvánka mu odejde v SMS z vašeho telefonu):</p>
<input type="tel" id="pTelefon" placeholder="+420 …" autocomplete="tel">
<p class="muted">Do skupiny u koho:</p>
<div id="pKomu" class="komu"></div>
<button id="pPoslat">Vytvořit pozvánku</button>
<p class="stav" id="pStav"></p>
<a class="btn" id="pSms" hidden>📩 Poslat pozvánku v SMS</a></div>
<div class="card" id="pozvaniBox" hidden><h2>Pozvaní</h2><ul id="pozvani"></ul></div>
</section>
<section class="obr" id="o-pridat" hidden>
<button class="zpet">⬅ Zpět</button>
<div class="card"><h2>Někdo tu chybí?</h2>
<p>Babička, děda a další se tu objeví sami, když v SMS ťuknete na odkaz z jejich aplikace Nebojím se.</p>
<p class="muted">Když se přesto neobjeví:</p>
<p>Odkaz vám přišel v SMS od aplikace Nebojím se (z telefonu babičky, dědy…).</p>
<ol><li>V SMS podržte prst na odkazu a dejte <b>Kopírovat</b>.</li><li>Vraťte se sem a ťukněte na <b>Vložit odkaz</b>.</li></ol>
<button id="vlozit">Vložit odkaz</button>
<p class="muted">Nebo ho sem vložte ručně:</p>
<input type="text" id="odkaz" placeholder="https://…/r/…" autocomplete="off">
<button class="sec" id="pridatRucne">Přidat</button>
<p class="stav" id="pridatStav"></p></div>
</section>
</main>
<script>
${POCTY_JS}
const $ = (id) => document.getElementById(id);
function stav(el, text, ok) { el.textContent = text; el.className = "stav " + (ok ? "ok" : "chyba"); }
const CESTA = /\\/r\\/[A-Za-z0-9_-]{16,64}\\/[A-Za-z0-9_-]{16,64}/;
const IKONA = { "Babička": "👵", "Děda": "👴", "Mamka": "👩", "Taťka": "👨" };
function seznam() { try { return JSON.parse(localStorage.getItem("jsmetu-seznam") || "[]").filter((x) => x && CESTA.test(x.cesta)); } catch (e) { return []; } }
function ulozit(sez) { try { localStorage.setItem("jsmetu-seznam", JSON.stringify(sez)); } catch (e) { } }
// Tajné číslo téhle ikony (h): přijde v adrese ikony, jinak z paměti, jinak nové
const H = (() => {
  const ok = (x) => x && /^[A-Za-z0-9_-]{16,64}$/.test(x);
  let h = new URLSearchParams(location.search).get("h");
  if (!ok(h)) { try { h = localStorage.getItem("jsmetu-h"); } catch (e) { } }
  if (!ok(h)) h = btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(16)))).replace(/\\+/g, "-").replace(/\\//g, "_").replace(/=+$/, "");
  try { localStorage.setItem("jsmetu-h", h); } catch (e) { }
  return h;
})();
document.querySelector('link[rel="manifest"]').href = "/jsme-tu/manifest?h=" + H;
const serverPost = (co, cesta) => fetch("/jsme-tu/" + co, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ h: H, cesta }) }).catch(() => {});
// Sloučit seznam ze serveru (blízcí otevření třeba v Safari) se seznamem v téhle ikoně
// Čísla ikony (h) se můžou lišit (Safari a ikona na ploše iPhonu mají každá svou paměť a iPhone nemusí
// při přidání na plochu převzít číslo ze Safari). Proto se u každého známého odkazu zeptat, pod jakým
// číslem je zapsaný, a sloučit seznamy ze všech těch čísel.
async function sloucit() {
  try {
    const hs = new Set([H]), hotova = new Set();
    for (let kolo = 0; kolo < 3; kolo++) {
      const sez = seznam(), mam = new Set(sez.map((x) => x.cesta));
      await Promise.all(sez.map((x) => fetch(x.cesta + "/rozcesti", { cache: "no-store" }).then((r) => r.json()).then((j) => { for (const h of j.hs || []) hs.add(h); }).catch(() => {})));
      let nove = false;
      for (const h of hs) {
        if (hotova.has(h)) continue; hotova.add(h);
        const j = await (await fetch("/jsme-tu/seznam?h=" + encodeURIComponent(h), { cache: "no-store" })).json();
        if (!j.ok) continue;
        for (const c of j.cesty) if (!mam.has(c)) { sez.push({ cesta: c, jmeno: "…", cas: Date.now() }); mam.add(c); nove = true; }
        // Vlastní číslo: zapsat všechny známé odkazy (tím se i u každého odkazu uloží číslo téhle ikony)
        if (h === H) for (const x of sez) serverPost("pridat", x.cesta);
      }
      ulozit(sez);
      if (!nove) break;
    }
  } catch (e) { }
}
let upravy = false;
async function pridat(text) {
  const m = CESTA.exec(text || ""); if (!m) return "Tohle není odkaz Jsme tu. Zkopírujte celý odkaz z SMS.";
  try {
    const j = await (await fetch(m[0] + "/stav", { cache: "no-store" })).json();
    if (!j.ok) throw 0;
    // Kdo už v seznamu je, zůstane na svém místě (dlaždice se nepřehazují)
    const sez = seznam(), i = sez.findIndex((x) => x.cesta === m[0]), novy = { cesta: m[0], jmeno: j.kdo || "Váš blízký", cas: Date.now() };
    if (i >= 0) sez[i] = Object.assign(sez[i], { jmeno: novy.jmeno }); else sez.push(novy); ulozit(sez);
    serverPost("pridat", m[0]);
    return "";
  } catch (e) { return "Tento odkaz už neplatí, nebo není internet. Požádejte o nový odkaz (na telefonu blízkého: Nastavení, Od rodiny, Poslat odkaz znovu)."; }
}
// Číslo na ikoně = součet nového u všech blízkých (stejné jako červená čísla na dlaždicích)
const pocty = new Map();
function cisloNaIkone() { }
async function vykreslit() {
  const sez = seznam(), box = $("lide"); box.innerHTML = ""; pocty.clear();
  pocetZapomenout(new Set(sez.map((x) => x.cesta)));
  for (const x of sez) {
    const a = document.createElement("a"); a.className = "dl"; a.href = x.cesta + "?z=rozcesti";
    const ik = document.createElement("span"); ik.className = "ik"; ik.textContent = IKONA[x.jmeno] || "🧡";
    const b = document.createElement("b"); b.textContent = x.jmeno;
    const n = document.createElement("span"); n.className = "pocet"; n.hidden = true;
    // Pod jménem, co nového přišlo (Staňa 13. 12.: svítila 1 a nevěděl, kam ťuknout)
    const co = document.createElement("small"); co.className = "co"; co.hidden = true;
    a.append(ik, b, co, n);
    // Fotka místo nápisu (Staňa 13. 12.). Nejdřív z paměti telefonu, ať je hned vidět, pak ze serveru.
    const dejFotku = (f) => { a.querySelectorAll("img.fotka").forEach((i) => i.remove()); a.classList.toggle("sfotkou", !!f); ik.hidden = !!f;
      // Pod fotkou malé jméno (Staňa 13. 12.)
      if (f) { const im = document.createElement("img"); im.className = "fotka"; im.src = f; im.alt = ""; a.insertBefore(im, b); } a.dataset.foto = f ? "1" : ""; ukazTip(); };
    let pf = ""; try { pf = localStorage.getItem("jsmetu-foto:" + x.cesta) || ""; } catch (e) { }
    dejFotku(pf);
    fetch(x.cesta + "/foto", { cache: "no-store" }).then((r) => r.json()).then((j) => {
      if (!j.ok) return; const f = j.foto || "";
      try { if (f) localStorage.setItem("jsmetu-foto:" + x.cesta, f); else localStorage.removeItem("jsmetu-foto:" + x.cesta); } catch (e) { }
      if (f !== pf) dejFotku(f);
    }).catch(() => {});
    if (!upravy) podrzet(a, () => otevritMenu(x, dejFotku));
    if (upravy) {
      const del = document.createElement("small"); del.textContent = "✕ Odebrat z ikony"; del.className = "odebrat"; a.appendChild(del);
      a.addEventListener("click", (e) => { e.preventDefault(); ulozit(seznam().filter((y) => y.cesta !== x.cesta)); serverPost("odebrat", x.cesta); vykreslit(); });
    } else {
      a.addEventListener("click", () => { try { sessionStorage.setItem("jsmetu-rozcesti", "1"); sessionStorage.removeItem("jsmetu-zpet"); } catch (e) { } });
    }
    box.appendChild(a);
    fetch(x.cesta + "/stav", { cache: "no-store" }).then((r) => r.json()).then((j) => {
      const k = (j.nove || 0) + (j.zed || 0); if (k) { n.textContent = k > 9 ? "9+" : String(k); n.hidden = false; }
      const radky = []; if (j.nove) radky.push("❤️ srdíčko"); if (j.zed) radky.push("💬 " + (j.zed === 1 ? "nová zpráva" : j.zed + " zprávy"));
      co.textContent = radky.join(" · "); co.hidden = !radky.length;
      pocty.set(x.cesta, k); pocetNaIkone(x.cesta, k);
      if (j.kdo && j.kdo !== x.jmeno) { b.textContent = j.kdo; ik.textContent = IKONA[j.kdo] || "🧡"; ulozit(seznam().map((y) => y.cesta === x.cesta ? Object.assign(y, { jmeno: j.kdo }) : y)); }
    }).catch(() => {});
  }
  // Pozvat jde jen tam, kde je člověk zapsaný v aplikaci seniora (pozvaný už dál nezve)
  // Dlaždice jsou jen lidé (Staňa 13. 12.). Pozvat do rodiny je tlačítko pod nimi.
  $("pozvatBtn").hidden = !sez.length;
  $("upravit").hidden = !sez.length; $("upravit").textContent = upravy ? "Hotovo" : "Upravit seznam";
  $("zpetBlizky").hidden = upravy || !zpetKam();
  zvonek();
}
// ---------- Upozornění a číslo na ikoně na ploše (Staňa 13. 12.) ----------
// Každý blízký má svůj service worker a své přihlášení k upozorněním. Z jedné ikony se proto
// přihlásí všichni blízcí najednou, ne jen ten, jehož stránku člověk zrovna otevřel.
function klicZ(b64) {
  const t = atob(b64.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((b64.length + 3) % 4));
  return Uint8Array.from(t, (c) => c.charCodeAt(0));
}
const umiUpozorneni = "serviceWorker" in navigator && "PushManager" in window && "Notification" in window;
async function aktivni(reg) {
  if (reg.active) return reg;
  const sw = reg.installing || reg.waiting;
  await new Promise((ok) => { const t = setTimeout(ok, 8000); sw.addEventListener("statechange", () => { if (sw.state === "activated") { clearTimeout(t); ok(); } }); });
  return reg;
}
async function prihlasitJednoho(cesta) {
  const reg = await aktivni(await navigator.serviceWorker.register(cesta + "/sw", { scope: cesta }));
  let sub = await reg.pushManager.getSubscription();
  if (!sub) {
    const k = await (await fetch(cesta + "/push", { cache: "no-store" })).json();
    sub = await reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: klicZ(k.klic) });
  }
  const r = await fetch(cesta + "/push", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ endpoint: sub.endpoint }) });
  return r.ok;
}
async function prihlasitVse() {
  const v = await Promise.all(seznam().map((x) => prihlasitJednoho(x.cesta).catch(() => false)));
  return v.length > 0 && v.every(Boolean);
}
function zvonek() {
  // iPhone umí upozornění jen v ikoně na ploše, v Safari tlačítko nemá smysl
  const ios = /iPhone|iPad|iPod/.test(navigator.userAgent), plocha = navigator.standalone || matchMedia("(display-mode: standalone)").matches;
  const p = umiUpozorneni ? Notification.permission : "";
  $("zvonekBox").hidden = !(seznam().length && umiUpozorneni && (p === "default" || p === "denied") && (plocha || !ios));
  // Kdysi zakázané: tlačítko nic neudělá, poradit, kde to zapnout
  $("zvonekZapnout").hidden = p === "denied";
  if (p === "denied") stav($("zvonekStav"), "Upozornění jsou vypnutá. Zapnete je v Nastavení telefonu → Oznámení → Jsme tu.", false);
  // Už povoleno: potichu přihlásit i blízké, kteří přibyli (jednou za otevření)
  if (p === "granted" && seznam().length && !zvonekHotovo) { zvonekHotovo = true; prihlasitVse().catch(() => {}); }
}
let zvonekHotovo = false;
$("zvonekZapnout").addEventListener("click", async () => {
  $("zvonekZapnout").disabled = true;
  try {
    const p = await Notification.requestPermission();
    if (p !== "granted") stav($("zvonekStav"), "Upozornění nejsou povolená. Zapnete je v Nastavení telefonu → Oznámení → Jsme tu.", false);
    else if (await prihlasitVse()) { stav($("zvonekStav"), "✓ Zapnuto. Číslo uvidíte i na ikoně.", true); setTimeout(() => { $("zvonekBox").hidden = true; }, 3000); }
    else stav($("zvonekStav"), "Nepodařilo se, zkuste to znovu.", false);
  } catch (e) { stav($("zvonekStav"), "Nepodařilo se, zkuste to znovu.", false); }
  $("zvonekZapnout").disabled = false;
});

// ---------- Fotka na dlaždici: podržet prst ----------
function ukazTip() { $("fotoTip").hidden = !document.querySelector("#lide a.dl[data-foto='']"); }
let podrzeno = false;
function podrzet(el, akce) {
  let t = null, x0 = 0, y0 = 0;
  const pryc = () => { clearTimeout(t); t = null; };
  el.addEventListener("pointerdown", (e) => { x0 = e.clientX; y0 = e.clientY; podrzeno = false; pryc(); t = setTimeout(() => { podrzeno = true; t = null; if (navigator.vibrate) navigator.vibrate(30); akce(); }, 600); });
  el.addEventListener("pointermove", (e) => { if (t && Math.hypot(e.clientX - x0, e.clientY - y0) > 12) pryc(); });
  ["pointerup", "pointercancel", "pointerleave"].forEach((k) => el.addEventListener(k, pryc));
  el.addEventListener("contextmenu", (e) => e.preventDefault());
  el.addEventListener("click", (e) => { if (podrzeno) { e.preventDefault(); e.stopImmediatePropagation(); podrzeno = false; } }, true);
}
let menuPro = null;
function otevritMenu(x, dejFotku) {
  menuPro = { x, dejFotku };
  $("fotoMenuNadpis").textContent = (IKONA[x.jmeno] || "🧡") + " " + x.jmeno;
  $("fotoOdebrat").hidden = !document.querySelector('#lide a.dl[href^="' + x.cesta + '"][data-foto="1"]');
  stav($("fotoStav"), "", true); $("fotoVyber").value = ""; $("orez").hidden = true; $("fotoVolby").hidden = false; $("fotoMenu").hidden = false;
}
function zavritMenu() { $("fotoMenu").hidden = true; menuPro = null; $("orez").hidden = true; $("fotoVolby").hidden = false; orez = null; }
$("fotoZrusit").addEventListener("click", zavritMenu);
$("fotoMenu").addEventListener("click", (e) => { if (e.target === $("fotoMenu")) zavritMenu(); });
async function ulozitFotku(f) {
  const { x, dejFotku } = menuPro;
  const r = await fetch(x.cesta + "/foto", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ foto: f }) });
  if (!r.ok) throw 0;
  try { if (f) localStorage.setItem("jsmetu-foto:" + x.cesta, f); else localStorage.removeItem("jsmetu-foto:" + x.cesta); } catch (e) { }
  dejFotku(f); zavritMenu();
}
// Výřez: fotka ve čtverci, posun prstem, přiblížení dvěma prsty nebo tlačítky. tx, ty = posun v px okna, s = zvětšení.
let orez = null;
function orezKreslit() {
  if (!orez) return;
  const { bmp, V, s } = orez; const c = $("orezPlatno"), d = window.devicePixelRatio || 1;
  orez.tx = Math.min(0, Math.max(V - bmp.width * s, orez.tx)); orez.ty = Math.min(0, Math.max(V - bmp.height * s, orez.ty));
  if (c.width !== Math.round(V * d)) { c.width = c.height = Math.round(V * d); }
  const g = c.getContext("2d"); g.setTransform(d, 0, 0, d, 0, 0); g.clearRect(0, 0, V, V);
  g.drawImage(bmp, orez.tx, orez.ty, bmp.width * s, bmp.height * s);
}
function orezZoom(k, cx, cy) {
  if (!orez) return;
  const s2 = Math.min(orez.min * 8, Math.max(orez.min, orez.s * k)); if (cx === undefined) { cx = cy = orez.V / 2; }
  orez.tx = cx - (cx - orez.tx) * s2 / orez.s; orez.ty = cy - (cy - orez.ty) * s2 / orez.s; orez.s = s2; orezKreslit();
}
$("fotoVyber").addEventListener("change", async () => {
  const soubor = $("fotoVyber").files[0]; if (!soubor || !menuPro) return;
  try {
    const bmp = await createImageBitmap(soubor);
    $("fotoVolby").hidden = true; $("orez").hidden = false; stav($("fotoStav"), "", true);
    const V = $("orezOkno").clientWidth || 300, min = Math.max(V / bmp.width, V / bmp.height);
    orez = { bmp, V, min, s: min, tx: (V - bmp.width * min) / 2, ty: (V - bmp.height * min) / 2 };
    orezKreslit();
  } catch (e) { stav($("fotoStav"), "Tuhle fotku se nepodařilo otevřít. Zkuste jinou.", false); }
});
{
  const prsty = new Map(); let pred = null;
  const okno = $("orezOkno");
  const bod = (e) => { const b = okno.getBoundingClientRect(); return { x: e.clientX - b.left, y: e.clientY - b.top }; };
  const stavPrstu = () => { const p = [...prsty.values()]; if (p.length >= 2) return { x: (p[0].x + p[1].x) / 2, y: (p[0].y + p[1].y) / 2, d: Math.hypot(p[0].x - p[1].x, p[0].y - p[1].y) }; return p.length ? { x: p[0].x, y: p[0].y, d: 0 } : null; };
  okno.addEventListener("pointerdown", (e) => { try { okno.setPointerCapture(e.pointerId); } catch (x) { } prsty.set(e.pointerId, bod(e)); pred = stavPrstu(); e.preventDefault(); });
  okno.addEventListener("pointermove", (e) => {
    if (!orez || !prsty.has(e.pointerId)) return;
    prsty.set(e.pointerId, bod(e)); const t = stavPrstu(); if (!t || !pred) { pred = t; return; }
    orez.tx += t.x - pred.x; orez.ty += t.y - pred.y;
    if (t.d && pred.d) orezZoom(t.d / pred.d, t.x, t.y); else orezKreslit();
    pred = t;
  });
  const konec = (e) => { prsty.delete(e.pointerId); pred = stavPrstu(); };
  ["pointerup", "pointercancel"].forEach((k) => okno.addEventListener(k, konec));
  okno.addEventListener("wheel", (e) => { e.preventDefault(); const b = bod(e); orezZoom(e.deltaY < 0 ? 1.1 : 1 / 1.1, b.x, b.y); }, { passive: false });
}
$("orezPlus").addEventListener("click", () => orezZoom(1.25));
$("orezMinus").addEventListener("click", () => orezZoom(0.8));
$("orezOk").addEventListener("click", async () => {
  if (!orez || !menuPro) return;
  stav($("fotoStav"), "Ukládám fotku…", true); $("orezOk").disabled = true;
  try {
    // Co je vidět v okně, jako čtverec 360 px: na dlaždici stačí a rychle se načte
    const { bmp, V, s, tx, ty } = orez, c = document.createElement("canvas"); c.width = c.height = 360;
    c.getContext("2d").drawImage(bmp, -tx / s, -ty / s, V / s, V / s, 0, 0, 360, 360);
    let f = ""; for (const q of [0.8, 0.6, 0.4]) { f = c.toDataURL("image/jpeg", q); if (f.length < 100000) break; }
    await ulozitFotku(f);
  } catch (e) { stav($("fotoStav"), "Fotku se nepodařilo uložit. Zkuste to znovu.", false); }
  $("orezOk").disabled = false;
});
$("fotoOdebrat").addEventListener("click", async () => {
  try { await ulozitFotku(""); } catch (e) { stav($("fotoStav"), "Nepodařilo se, zkuste to znovu.", false); }
});
function ukazat() {
  const pr = location.hash === "#pridat", po = location.hash === "#pozvat";
  $("o-pridat").hidden = !pr; $("o-pozvat").hidden = !po; $("domu").hidden = pr || po;
  if (po) { $("pSms").hidden = true; stav($("pStav"), "", true); pripravitPozvani(); }
  if (!pr && !po) vykreslit();
}
window.addEventListener("hashchange", ukazat);
document.querySelectorAll("button.zpet:not(#zpetBlizky)").forEach((b) => b.addEventListener("click", () => { history.replaceState(null, "", location.pathname + location.search); ukazat(); }));
// Zpět k blízkému, od kterého člověk přišel (jeho stránka ho sem poslala přes Zpět)
function zpetKam() { let c = ""; try { c = sessionStorage.getItem("jsmetu-zpet") || ""; } catch (e) { } return c && seznam().some((x) => x.cesta === c) ? c : ""; }
$("zpetBlizky").addEventListener("click", () => { const c = zpetKam(); if (c) location.replace(c); });
$("chybi").addEventListener("click", () => { location.hash = "pridat"; });
const zPlochy = !!(window.navigator.standalone || (window.matchMedia && matchMedia("(display-mode: standalone)").matches));
$("naPlochu").hidden = zPlochy;
// ---------- Pozvat do rodiny ----------
async function pripravitPozvani() {
  const box = $("pKomu"); box.innerHTML = "";
  const ul = $("pozvani"); ul.innerHTML = ""; const jmena = new Map();
  for (const x of seznam()) {
    let j = {};
    try { j = await (await fetch(x.cesta + "/hoste", { cache: "no-store" })).json(); } catch (e) { }
    if (!j.ok || j.jaHost) continue;
    const l = document.createElement("label");
    const i = document.createElement("input"); i.type = "checkbox"; i.checked = true; i.value = x.cesta;
    const sp = document.createElement("span"); sp.textContent = (IKONA[x.jmeno] || "🧡") + " " + x.jmeno;
    l.append(i, sp); box.appendChild(l);
    for (const g of j.hoste) { const a = jmena.get(g.jmeno) || []; a.push({ cesta: x.cesta, id: g.id, u: x.jmeno }); jmena.set(g.jmeno, a); }
  }
  if (!box.children.length) { box.innerHTML = '<p class="muted">Pozvat může jen ten, koho zapsal do rodiny babiččin nebo dědův telefon.</p>'; $("pPoslat").disabled = true; }
  else $("pPoslat").disabled = false;
  for (const [jm, kde] of jmena) {
    const li = document.createElement("li"); li.className = "host";
    const t = document.createElement("span"); t.textContent = jm + " (" + kde.map((k) => k.u).join(", ") + ")";
    const b = document.createElement("button"); b.className = "sec maly"; b.textContent = "Odebrat";
    b.addEventListener("click", async () => {
      if (!confirm("Odebrat " + jm + " z rodiny? Jeho odkaz přestane fungovat.")) return;
      for (const k of kde) await fetch(k.cesta + "/hosteodebrat", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ id: k.id }) }).catch(() => {});
      pripravitPozvani();
    });
    li.append(t, b); ul.appendChild(li);
  }
  $("pozvaniBox").hidden = !jmena.size;
}
$("pPoslat").addEventListener("click", async () => {
  const jmeno = $("pJmeno").value.trim(), tel = $("pTelefon").value.replace(/[^0-9+]/g, "");
  const cesty = [...document.querySelectorAll("#pKomu input:checked")].map((i) => i.value);
  if (!jmeno) { stav($("pStav"), "Napište jméno.", false); return; }
  if (!cesty.length) { stav($("pStav"), "Vyberte aspoň jednoho blízkého.", false); return; }
  $("pPoslat").disabled = true; stav($("pStav"), "Vytvářím pozvánku…", true);
  try {
    const r = await fetch("/jsme-tu/pozvat", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ jmeno, cesty }) });
    const j = await r.json();
    if (!j.ok) throw 0;
    const text = "Pridej se k nasi rodine v Jsme tu. Otevri odkaz a uloz si ho na plochu: " + location.origin + j.odkaz;
    const ios = /iPhone|iPad|iPod/.test(navigator.userAgent);
    stav($("pStav"), "✓ Pozvánka pro " + jmeno + " je hotová. Ťukněte na modré tlačítko a ve zprávách na Odeslat.", true);
    $("pSms").href = "sms:" + tel + (ios ? "&" : "?") + "body=" + encodeURIComponent(text); $("pSms").hidden = false;
    $("pJmeno").value = ""; $("pTelefon").value = "";
    pripravitPozvani();
  } catch (e) { stav($("pStav"), "Pozvánku se nepodařilo vytvořit, zkuste to znovu.", false); }
  $("pPoslat").disabled = false;
});
$("upravit").addEventListener("click", () => { upravy = !upravy; vykreslit(); });
async function hotovo(chyba) {
  if (chyba) { stav($("pridatStav"), chyba, false); return; }
  $("odkaz").value = ""; stav($("pridatStav"), "", true); history.replaceState(null, "", location.pathname); ukazat();
}
$("vlozit").addEventListener("click", async () => {
  try { hotovo(await pridat(await navigator.clipboard.readText())); }
  catch (e) { stav($("pridatStav"), "Vložit to nejde. Podržte prst v políčku níž a dejte Vložit.", false); }
});
$("pridatRucne").addEventListener("click", async () => hotovo(await pridat($("odkaz").value)));
document.addEventListener("visibilitychange", async () => { if (!document.hidden && !upravy && location.hash !== "#pridat") { await sloucit(); vykreslit(); } });
(async () => {
  // Ikona přidaná ze stránky blízkého si jeho odkaz přinese v adrese (?pridat=…)
  const novy = new URLSearchParams(location.search).get("pridat");
  if (novy) await pridat(novy);
  history.replaceState(null, "", "/jsme-tu?h=" + H + location.hash);
  await sloucit();
  ukazat();
})();
</script></body></html>`;

/** Upozornění se posílají jen skutečným push službám prohlížečů (Chrome, Firefox, Safari, Edge), nikam jinam. */
export function pushSluzba(host: string): boolean {
  const h = host.toLowerCase();
  return h === "fcm.googleapis.com" || h === "updates.push.services.mozilla.com" || h === "web.push.apple.com" ||
    h.endsWith(".push.apple.com") || h.endsWith(".notify.windows.com");
}
