// Server perantara (relay) buat Remote Muse-nya WebMini.
//
// Cara jalanin:
//   WM_SECRET=kode-rahasia-panjang WM_PORT=8080 node relay-server.js
//
// - WM_SECRET: kode rahasia bebas (huruf+angka). Alamat lengkap buat
//   WebMini jadi:  http://IP-SERVER:8080/wm/<WM_SECRET>
// - WM_PORT: port server (bawaan 8080).
//
// Isi alamat lengkap itu di WebMini: menu ⋮ -> "Ganti Server Remote…",
// lalu nyalakan "Remote Muse".
// Yang nyetir (Muse / orang) mengirim perintah ke  POST /wm/<secret>/cmd
// dan membaca hasil dari                         GET  /wm/<secret>/res
// WebMini mengambil perintah dari                 GET  /wm/<secret>/cmd
// dan mengirim hasil ke                           POST /wm/<secret>/res

const http = require('http');
const SECRET = process.env.WM_SECRET || '';
const PORT = parseInt(process.env.WM_PORT || '8080', 10);
if (!SECRET) {
  console.error('WM_SECRET wajib diisi. Contoh: WM_SECRET=abc123 node relay-server.js');
  process.exit(1);
}
const cmds = [];
const results = [];
const server = http.createServer((req, res) => {
  const parts = (req.url || '').split('/').filter(Boolean);
  if (parts.length !== 3 || parts[0] !== 'wm' || parts[1] !== SECRET) {
    res.writeHead(404); return res.end();
  }
  const kind = parts[2];
  let body = '';
  req.on('data', c => { body += c; if (body.length > 300000) req.destroy(); });
  req.on('end', () => {
    if (req.method === 'POST' && kind === 'cmd') {
      if (body.trim()) cmds.push(body.trim());
      res.writeHead(200, { 'Content-Type': 'application/json' });
      return res.end('{"ok":true}');
    }
    if (req.method === 'GET' && kind === 'cmd') {
      const c = cmds.shift() || '';
      res.writeHead(200, { 'Content-Type': 'application/json' });
      return res.end(JSON.stringify({ cmd: c }));
    }
    if (req.method === 'POST' && kind === 'res') {
      if (body) results.push(body);
      res.writeHead(200, { 'Content-Type': 'application/json' });
      return res.end('{"ok":true}');
    }
    if (req.method === 'GET' && kind === 'res') {
      const out = results.splice(0, results.length);
      res.writeHead(200, { 'Content-Type': 'application/json' });
      return res.end(JSON.stringify(out));
    }
    res.writeHead(405); res.end();
  });
});
server.listen(PORT, '0.0.0.0', () => console.log('webmini-relay jalan di port ' + PORT));
