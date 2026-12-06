// Kotak surat (relay) buat Remote-nya d2browser — versi Cloudflare Worker.
// Pengganti relay-server.js (yang jalan di VPS) biar nggak tergantung VPS.
// Antrian disimpan di D1 (binding MAILBOX_DB, tabel mb) — konsisten dan
// cukup buat polling 2 detik di paket gratis.
//
// Cara pasang lewat dashboard cfdeploy (cf.dfat.eu.cc):
//   1. Tab D1 Database: buat database "d2browser-mailbox"
//   2. Buat Worker "d2browser-relay" dengan isi file ini
//      (WM_SECRET di bawah sudah diganti kode rahasia aslinya)
//   3. Ikatkan D1 itu ke worker ini: type d1, nama MAILBOX_DB
// Alamat lengkap buat d2browser jadi:
//   https://d2browser-relay.<subdomain>.workers.dev/wm/<WM_SECRET>
// Protokol sama persis dengan relay-server.js:
//   Yang nyetir kirim perintah ke  POST /wm/<secret>/cmd
//   Yang nyetir baca hasil dari    GET  /wm/<secret>/res
//   d2browser ambil perintah dari  GET  /wm/<secret>/cmd
//   d2browser kirim hasil ke       POST /wm/<secret>/res

const WM_SECRET = '__WM_SECRET__';

function json(x) {
  return new Response(JSON.stringify(x), {
    headers: { 'Content-Type': 'application/json' },
  });
}

let inited = false;
async function ensureTable(db) {
  if (inited) return;
  await db.exec('CREATE TABLE IF NOT EXISTS mb (k TEXT PRIMARY KEY, v TEXT)');
  inited = true;
}

export default {
  async fetch(req, env) {
    const parts = new URL(req.url).pathname.split('/').filter(Boolean);
    if (parts.length !== 3 || parts[0] !== 'wm' || parts[1] !== WM_SECRET) {
      return new Response(null, { status: 404 });
    }
    const kind = parts[2];
    const db = env.MAILBOX_DB;
    await ensureTable(db);

    if (req.method === 'POST' && kind === 'cmd') {
      const body = (await req.text()).trim();
      if (body) {
        await db.prepare('INSERT OR REPLACE INTO mb (k, v) VALUES (?, ?)')
          .bind('cmd', body).run();
      }
      return json({ ok: true });
    }
    if (req.method === 'GET' && kind === 'cmd') {
      const row = await db.prepare('SELECT v FROM mb WHERE k = ?')
        .bind('cmd').first();
      return json({ cmd: row && row.v ? row.v : '' });
    }
    if (req.method === 'POST' && kind === 'res') {
      const body = await req.text();
      if (body) {
        const key = 'res:' + String(Date.now()).padStart(13, '0') + ':' +
          String(Math.floor(Math.random() * 1000000)).padStart(6, '0');
        await db.prepare('INSERT OR REPLACE INTO mb (k, v) VALUES (?, ?)')
          .bind(key, body).run();
      }
      return json({ ok: true });
    }
    if (req.method === 'GET' && kind === 'res') {
      const rows = await db.prepare(
        "SELECT k, v FROM mb WHERE k LIKE 'res:%' ORDER BY k"
      ).all();
      const list = (rows.results || []);
      if (list.length > 0) {
        const ph = list.map(() => '?').join(',');
        await db.prepare('DELETE FROM mb WHERE k IN (' + ph + ')')
          .bind(...list.map(r => r.k)).run();
      }
      return json(list.map(r => r.v));
    }
    return new Response(null, { status: 405 });
  },
};
