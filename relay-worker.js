// d2browser-relay — relay remote d2browser, MULTI-USER (Cloudflare Worker + D1)
//
// Sistem:
// - Halaman utama "/" = pendaftaran: siapa pun yang membuka bisa membuat
//   kunci relay sendiri (nama -> kunci acak). Setelah daftar, halaman
//   menampilkan alamat relay pribadi + teks perintah lengkap siap salin
//   untuk Muse (atau AI agent lain) milik user tersebut.
// - Kotak surat per user: /wm/<kunci>/cmd dan /wm/<kunci>/res
//   Kunci harus terdaftar (atau kunci OWNER) — selain itu 404.
// - OWNER_KEY: kunci pemilik server, selalu valid tanpa daftar
//   (dipakai untuk alamat relay lama pemilik agar tetap jalan).
//
// Binding yang dibutuhkan: D1 dengan nama MAILBOX_DB
// Tabel dibuat otomatis saat request pertama.

const OWNER_KEY = "__OWNER_KEY__";

let dbReady = false;
async function ensureDb(env) {
  if (dbReady) return;
  await env.MAILBOX_DB.prepare("CREATE TABLE IF NOT EXISTS mb (k TEXT PRIMARY KEY, v TEXT)").run();
  await env.MAILBOX_DB.prepare("CREATE TABLE IF NOT EXISTS users (k TEXT PRIMARY KEY, name TEXT, created INTEGER)").run();
  dbReady = true;
}

function genKey() {
  const a = new Uint8Array(24);
  crypto.getRandomValues(a);
  return Array.from(a, (b) => b.toString(16).padStart(2, "0")).join("");
}

async function keyOwner(env, key) {
  if (key === OWNER_KEY) return "owner";
  const row = await env.MAILBOX_DB.prepare("SELECT name FROM users WHERE k = ?").bind(key).first();
  return row ? (row.name || "user") : null;
}

function esc(s) {
  return String(s).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
}

function claudePrompt(origin, key) {
  const base = origin + "/wm/" + key;
  return [
    "PETUNJUK REMOTE BROWSER d2browser",
    "",
    "Kamu akan mengendalikan browser Android bernama \"d2browser\" milik user dari jauh, lewat relay (pola kotak surat: kamu menitipkan perintah, aplikasi di HP user mengambilnya, menjalankannya, dan menitipkan hasilnya kembali).",
    "",
    "ALAMAT RELAY (rahasia - ini sekaligus kuncinya):",
    base,
    "",
    "CARA PAKAI:",
    "1. Kirim perintah: HTTP POST ke " + base + "/cmd",
    "   Body teks polos:  CMD <id> <perintah>",
    "   <id> = angka unik, pakai epoch milidetik saat ini.",
    "   Contoh body:  CMD 1796542000000 open https://example.com",
    "2. Ambil hasil: HTTP GET ke " + base + "/res",
    "   Mengembalikan JSON array berisi string hasil. Membaca hasil akan MENGOSONGKAN antrean hasil, jadi simpan yang kamu terima.",
    "   Hasil panjang dipecah jadi beberapa string \"RES <id> <bagian>/<total> ...\" - gabungkan semua bagiannya berurutan.",
    "3. Setelah mengirim perintah, tunggu 10-30 detik (HP memeriksa kotak surat tiap +/-2 detik), lalu GET /res beberapa kali sampai hasil dengan <id> perintahmu muncul.",
    "4. Pakai header User-Agent seperti browser asli (mis. Chrome Android) pada semua request - Cloudflare menolak User-Agent bawaan script (mis. Python-urllib) dengan 403.",
    "",
    "PERINTAH YANG DIDUKUNG:",
    "- open <url>        buka URL di tab aktif",
    "- opennew <url>     buka URL di tab baru",
    "- text              ambil teks halaman aktif (maks +/-12.000 karakter)",
    "- info              info tab aktif + daftar semua tab (nomor, judul, URL)",
    "- taplist           daftar teks elemen yang bisa diklik di halaman (maks 50)",
    "- tap <teks>        klik elemen yang teksnya mengandung <teks>",
    "- input <n> <nilai> isi kolom input ke-<n> yang terlihat di halaman (mulai dari 0)",
    "- enter             tekan Enter / submit form",
    "- back              kembali ke halaman sebelumnya",
    "- reload            muat ulang halaman",
    "- switch <n>        pindah ke tab nomor <n> (sesuai daftar dari perintah info)",
    "",
    "ATURAN PENTING:",
    "- Situs yang dibuka melihat HP asli user (IP dan perangkat user sendiri), jadi tidak kena blokir bot / Turnstile. CAPTCHA berbentuk puzzle tetap user yang tap sendiri di HP.",
    "- JANGAN PERNAH meminta, menerima, atau mengisi password user lewat remote. Password selalu user ketik sendiri di HP-nya.",
    "- Alamat relay adalah RAHASIA: jangan ditampilkan di chat, jangan disimpan sembarangan, jangan diberikan ke pihak lain.",
    "- Mode Remote bisa user matikan kapan saja dari aplikasi (menu titik tiga -> \"Remote Muse: OFF\"). Kalau perintahmu tidak dijawab, kemungkinan mode Remote sedang OFF atau aplikasi sedang tertutup.",
  ].join("\n");
}

function style() {
  return "<style>body{font-family:system-ui,sans-serif;max-width:640px;margin:24px auto;padding:0 16px;background:#0b1220;color:#e8eef7}h1{font-size:22px}h2{font-size:17px;margin-top:28px}.card{background:#131c2e;border:1px solid #263650;border-radius:12px;padding:16px;margin:14px 0}input[type=text]{width:100%;box-sizing:border-box;padding:10px;border-radius:8px;border:1px solid #35507a;background:#0b1220;color:#e8eef7}button{background:#2f7cf6;color:#fff;border:0;padding:10px 16px;border-radius:8px;font-size:15px;cursor:pointer}textarea{width:100%;box-sizing:border-box;height:260px;padding:10px;border-radius:8px;border:1px solid #35507a;background:#0b1220;color:#e8eef7;font-family:monospace;font-size:12px}code{background:#1d2c47;padding:2px 6px;border-radius:6px;word-break:break-all}.muted{color:#9db2cc;font-size:14px;line-height:1.5}ol{line-height:1.6}</style>";
}

function formPage() {
  return "<!DOCTYPE html><html lang=\"id\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>d2browser Relay - Buat Kunci</title>" + style() + "</head><body>"
    + "<h1>🔑 d2browser Relay</h1>"
    + "<p class=\"muted\">Server perantara untuk mengendalikan browser <b>d2browser</b> dari jauh (oleh Muse / AI agent / CLI). Buat kunci relay pribadimu di sini — gratis, langsung jadi.</p>"
    + "<div class=\"card\"><form method=\"POST\" action=\"/\">"
    + "<p><label>Nama kamu (bebas, buat label saja):</label></p>"
    + "<p><input type=\"text\" name=\"name\" maxlength=\"40\" placeholder=\"mis. Budi\" required></p>"
    + "<p><button type=\"submit\">Buat Kunci Relay Saya</button></p>"
    + "</form></div>"
    + "<p class=\"muted\">Setelah kunci dibuat kamu akan menerima: (1) alamat relay pribadi untuk ditempel di aplikasi d2browser, dan (2) teks perintah lengkap untuk diberikan ke Muse kamu. Jaga alamat itu seperti password — siapa pun yang memegangnya bisa menyetir browsermu selama mode Remote menyala.</p>"
    + "</body></html>";
}

function resultPage(origin, name, key) {
  const base = origin + "/wm/" + key;
  const prompt = claudePrompt(origin, key);
  return "<!DOCTYPE html><html lang=\"id\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Kunci Relay Kamu</title>" + style() + "</head><body>"
    + "<h1>✅ Kunci relay untuk " + esc(name) + " sudah jadi!</h1>"
    + "<h2>Langkah 1 — tempel alamat ini di aplikasi d2browser</h2>"
    + "<div class=\"card\"><p><input type=\"text\" id=\"addr\" readonly value=\"" + esc(base) + "\"></p>"
    + "<p><button onclick=\"salin('addr')\">📋 Salin Alamat Relay</button></p>"
    + "<ol><li>Buka aplikasi <b>d2browser</b> di HP kamu</li><li>Menu <b>⋮</b> → <b>Ganti Server Remote…</b> → tempel alamat di atas → <b>Simpan</b></li><li>Menu <b>⋮</b> → <b>Remote Muse: ON</b></li></ol></div>"
    + "<h2>Langkah 2 — berikan teks ini ke Muse kamu</h2>"
    + "<div class=\"card\"><p><textarea id=\"prompt\" readonly>" + esc(prompt) + "</textarea></p>"
    + "<p><button onclick=\"salin('prompt')\">📋 Salin Teks untuk Muse</button></p>"
    + "<p class=\"muted\">Tempel teks itu ke Muse (atau AI agent lain yang bisa menjalankan request HTTP) — setelah itu dia bisa menyetir browser di HP kamu dari jauh.</p></div>"
    + "<p class=\"muted\">⚠️ Alamat relay = kunci rahasiamu. Jangan dibagikan ke siapa pun dan jangan diposting di tempat umum.</p>"
    + "<script>function salin(id){var e=document.getElementById(id);e.select();e.setSelectionRange(0,99999);if(navigator.clipboard){navigator.clipboard.writeText(e.value);}else{document.execCommand('copy');}}</script>"
    + "</body></html>";
}

export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    await ensureDb(env);

    if (url.pathname === "/" || url.pathname === "/daftar") {
      if (req.method === "POST") {
        const form = await req.formData();
        const name = (form.get("name") || "user").toString().trim().slice(0, 40) || "user";
        const key = genKey();
        await env.MAILBOX_DB.prepare("INSERT INTO users (k, name, created) VALUES (?, ?, ?)").bind(key, name, Date.now()).run();
        return new Response(resultPage(url.origin, name, key), { headers: { "content-type": "text/html; charset=utf-8" } });
      }
      return new Response(formPage(), { headers: { "content-type": "text/html; charset=utf-8" } });
    }

    const m = url.pathname.match(/^\/wm\/([0-9a-f]{16,})\/([a-z]+)$/);
    if (m) {
      const who = await keyOwner(env, m[1]);
      if (!who) return new Response("not found", { status: 404 });
      const box = m[1] + ":";
      if (m[2] === "cmd") {
        if (req.method === "POST") {
          const body = await req.text();
          await env.MAILBOX_DB.prepare("INSERT OR REPLACE INTO mb (k, v) VALUES (?, ?)").bind(box + "cmd", body.slice(0, 2000)).run();
          return Response.json({ ok: true });
        }
        const row = await env.MAILBOX_DB.prepare("SELECT v FROM mb WHERE k = ?").bind(box + "cmd").first();
        return Response.json({ cmd: row ? row.v : "" });
      }
      if (m[2] === "res") {
        if (req.method === "POST") {
          const body = await req.text();
          const k = box + "res:" + Date.now() + ":" + Math.floor(Math.random() * 1000000);
          await env.MAILBOX_DB.prepare("INSERT INTO mb (k, v) VALUES (?, ?)").bind(k, body.slice(0, 4000)).run();
          return Response.json({ ok: true });
        }
        const lo = box + "res:";
        const hi = box + "res:~";
        const rows = await env.MAILBOX_DB.prepare("SELECT k, v FROM mb WHERE k >= ? AND k < ? ORDER BY k").bind(lo, hi).all();
        const list = rows.results || [];
        if (list.length) {
          for (let i = 0; i < list.length; i += 50) {
            const chunk = list.slice(i, i + 50);
            const ph = chunk.map(() => "?").join(",");
            await env.MAILBOX_DB.prepare("DELETE FROM mb WHERE k IN (" + ph + ")").bind(...chunk.map((r) => r.k)).run();
          }
        }
        return Response.json(list.map((r) => r.v));
      }
    }
    return new Response("not found", { status: 404 });
  },
};
