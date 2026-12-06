#!/data/data/com.termux/files/usr/bin/env bash
# remote.sh — ngendaliin d2browser dari Termux (atau terminal mana aja)
#
# 1) Isi RELAY di bawah dengan alamat relay lengkap lu
#    (di d2browser: menu titik tiga -> Status Remote)
# 2) Kasih izin jalan:  chmod +x remote.sh
# 3) Pakai:
#      ./remote.sh info
#      ./remote.sh open https://contoh.com
#      ./remote.sh opennew https://contoh.com
#      ./remote.sh text
#      ./remote.sh taplist
#      ./remote.sh tap Masuk
#      ./remote.sh input 0 halo
#      ./remote.sh enter
#      ./remote.sh back
#      ./remote.sh reload
#      ./remote.sh switch 2

RELAY="GANTI_DENGAN_ALAMAT_RELAY"
UA="Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Mobile Safari/537.36"

if [ -z "$1" ]; then
  echo "Pakai: ./remote.sh <perintah> [isi...]"
  exit 1
fi

# buang hasil lama biar nggak kecampur sama jawaban baru
curl -s -A "$UA" "$RELAY/res" >/dev/null

ID=$(date +%s%3N)
curl -s -A "$UA" -X POST "$RELAY/cmd" --data-binary "CMD $ID $*" >/dev/null
echo ">> terkirim: $* (nunggu jawaban HP...)"

for i in $(seq 1 30); do
  sleep 2
  OUT=$(curl -s -A "$UA" "$RELAY/res")
  if [ -n "$OUT" ] && [ "$OUT" != "[]" ]; then
    echo "$OUT" | sed 's/\\n/\n/g; s/^\["//; s/"\]$//; s/","/\n/g'
    exit 0
  fi
done
echo "!! nggak ada jawaban dalam 60 detik — Remote di app mungkin OFF atau app-nya ketutup"
