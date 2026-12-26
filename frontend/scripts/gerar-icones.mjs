// Gera favicon/ícones PNG+ICO e og.png (1200x630) sem dependências (só node:zlib).
// Binários não vão por push_files: o prebuild roda isto antes do vite build,
// e `npm run gerar-icones` gera os mesmos arquivos em public/ para commitar se quiser.
import { deflateSync } from 'node:zlib'
import { mkdirSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const CFG = {"bg": "#0f172a", "fg": "#f4f7fb", "accent": "#2463eb", "initials": "POC", "title": "Coleta — POC Dashboard", "ogSub": "Seu espaço privado para coletar e explorar c"}
const publicDir = join(dirname(fileURLToPath(import.meta.url)), '..', 'public')

const FONT = {
  A: ['01110','10001','10001','11111','10001','10001','10001'],
  B: ['11110','10001','10001','11110','10001','10001','11110'],
  C: ['01110','10001','10000','10000','10000','10001','01110'],
  D: ['11100','10010','10001','10001','10001','10010','11100'],
  E: ['11111','10000','10000','11110','10000','10000','11111'],
  F: ['11111','10000','10000','11110','10000','10000','10000'],
  G: ['01110','10001','10000','10111','10001','10001','01111'],
  H: ['10001','10001','10001','11111','10001','10001','10001'],
  I: ['01110','00100','00100','00100','00100','00100','01110'],
  J: ['00111','00010','00010','00010','00010','10010','01100'],
  K: ['10001','10010','10100','11000','10100','10010','10001'],
  L: ['10000','10000','10000','10000','10000','10000','11111'],
  M: ['10001','11011','10101','10101','10001','10001','10001'],
  N: ['10001','11001','10101','10011','10001','10001','10001'],
  O: ['01110','10001','10001','10001','10001','10001','01110'],
  P: ['11110','10001','10001','11110','10000','10000','10000'],
  Q: ['01110','10001','10001','10001','10101','10010','01101'],
  R: ['11110','10001','10001','11110','10100','10010','10001'],
  S: ['01111','10000','10000','01110','00001','00001','11110'],
  T: ['11111','00100','00100','00100','00100','00100','00100'],
  U: ['10001','10001','10001','10001','10001','10001','01110'],
  V: ['10001','10001','10001','10001','10001','01010','00100'],
  W: ['10001','10001','10001','10101','10101','11011','10001'],
  X: ['10001','01010','00100','00100','00100','01010','10001'],
  Y: ['10001','01010','00100','00100','00100','00100','00100'],
  Z: ['11111','00001','00010','00100','01000','10000','11111'],
  '0': ['01110','10001','10011','10101','11001','10001','01110'],
  '1': ['00100','01100','00100','00100','00100','00100','01110'],
  '2': ['01110','10001','00001','00010','00100','01000','11111'],
  '3': ['11110','00001','00001','01110','00001','00001','11110'],
  '4': ['00010','00110','01010','10010','11111','00010','00010'],
  '5': ['11111','10000','11110','00001','00001','10001','01110'],
  '6': ['01110','10000','10000','11110','10001','10001','01110'],
  '7': ['11111','00001','00010','00100','01000','01000','01000'],
  '8': ['01110','10001','10001','01110','10001','10001','01110'],
  '9': ['01110','10001','10001','01111','00001','00001','01110'],
  '-': ['00000','00000','00000','01110','00000','00000','00000'],
  ' ': ['00000','00000','00000','00000','00000','00000','00000'],
}

function hex(cor) {
  return [1, 3, 5].map((i) => parseInt(cor.slice(i, i + 2), 16))
}
function tela(w, h, cor) {
  const px = new Uint8Array(w * h * 4)
  const [r, g, b] = hex(cor)
  for (let i = 0; i < w * h; i++) { px[i * 4] = r; px[i * 4 + 1] = g; px[i * 4 + 2] = b; px[i * 4 + 3] = 255 }
  return { w, h, px }
}
function retangulo(t, x, y, w, h, cor) {
  const [r, g, b] = hex(cor)
  for (let yy = Math.max(0, y); yy < Math.min(t.h, y + h); yy++)
    for (let xx = Math.max(0, x); xx < Math.min(t.w, x + w); xx++) {
      const i = (yy * t.w + xx) * 4
      t.px[i] = r; t.px[i + 1] = g; t.px[i + 2] = b; t.px[i + 3] = 255
    }
}
function texto(t, str, x, y, escala, cor) {
  const limpo = str.normalize('NFD').replace(/[̀-ͯ]/g, '').toUpperCase()
  let cx = x
  for (const ch of limpo) {
    const glifo = FONT[ch] || FONT[' ']
    glifo.forEach((linha, ly) => {
      ;[...linha].forEach((bit, lx) => {
        if (bit === '1') retangulo(t, cx + lx * escala, y + ly * escala, escala, escala, cor)
      })
    })
    cx += 6 * escala
  }
  return cx - x
}
const CRC = (() => {
  const tabela = []
  for (let n = 0; n < 256; n++) {
    let c = n
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1
    tabela[n] = c >>> 0
  }
  return tabela
})()
function crc32(buf) {
  let c = 0xffffffff
  for (const byte of buf) c = CRC[(c ^ byte) & 0xff] ^ (c >>> 8)
  return (c ^ 0xffffffff) >>> 0
}
function chunk(tipo, dados) {
  const cab = Buffer.alloc(8)
  cab.writeUInt32BE(dados.length, 0)
  cab.write(tipo, 4, 'ascii')
  const fim = Buffer.alloc(4)
  fim.writeUInt32BE(crc32(Buffer.concat([cab.subarray(4), dados])), 0)
  return Buffer.concat([cab, dados, fim])
}
function png(t) {
  const ihdr = Buffer.alloc(13)
  ihdr.writeUInt32BE(t.w, 0); ihdr.writeUInt32BE(t.h, 4)
  ihdr[8] = 8; ihdr[9] = 6
  const linhas = Buffer.alloc(t.h * (1 + t.w * 4))
  for (let y = 0; y < t.h; y++) Buffer.from(t.px.buffer, y * t.w * 4, t.w * 4).copy(linhas, y * (1 + t.w * 4) + 1)
  return Buffer.concat([
    Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
    chunk('IHDR', ihdr), chunk('IDAT', deflateSync(linhas, { level: 9 })), chunk('IEND', Buffer.alloc(0)),
  ])
}
function icone(tamanho) {
  const t = tela(tamanho, tamanho, CFG.bg)
  retangulo(t, 0, tamanho - Math.max(2, tamanho >> 4), tamanho, Math.max(2, tamanho >> 4), CFG.accent)
  const escala = Math.max(1, Math.floor(tamanho / (CFG.initials.length * 6 + 2)))
  const largura = CFG.initials.length * 6 * escala - escala
  texto(t, CFG.initials, Math.floor((tamanho - largura) / 2), Math.floor((tamanho - 7 * escala) / 2), escala, CFG.fg)
  return png(t)
}
function og() {
  const t = tela(1200, 630, CFG.bg)
  retangulo(t, 0, 0, 28, 630, CFG.accent)
  retangulo(t, 96, 452, 240, 14, CFG.accent)
  const palavras = CFG.title.normalize('NFD').replace(/[̀-ͯ]/g, '').toUpperCase().split(' ')
  const linhas = ['']
  for (const p of palavras) {
    if ((linhas[linhas.length - 1] + ' ' + p).trim().length > 16) linhas.push(p)
    else linhas[linhas.length - 1] = (linhas[linhas.length - 1] + ' ' + p).trim()
  }
  linhas.slice(0, 2).forEach((linha, i) => texto(t, linha, 96, 150 + i * 130, 15, CFG.fg))
  texto(t, CFG.ogSub, 96, 500, 5, CFG.accent)
  return png(t)
}
export function gerarIcones(destino = publicDir) {
  mkdirSync(destino, { recursive: true })
  const saidas = [
    ['icon-32.png', icone(32)], ['apple-touch-icon.png', icone(180)],
    ['icon-192.png', icone(192)], ['icon-512.png', icone(512)], ['og.png', og()],
  ]
  for (const [nome, dados] of saidas) writeFileSync(join(destino, nome), dados)
  const icoPng = icone(32)
  const cab = Buffer.alloc(22)
  cab.writeUInt16LE(1, 2); cab.writeUInt16LE(1, 4)
  cab[6] = 32; cab[7] = 32; cab.writeUInt16LE(1, 10); cab.writeUInt16LE(32, 12)
  cab.writeUInt32LE(icoPng.length, 14); cab.writeUInt32LE(22, 18)
  writeFileSync(join(destino, 'favicon.ico'), Buffer.concat([cab, icoPng]))
  return saidas.map(([nome]) => nome).concat('favicon.ico')
}

export { tela, texto }

/* v8 ignore next 4 -- entrypoint CLI; gerarIcones() é testado direto */
if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  gerarIcones()
  console.log('ícones e og.png gerados em public/')
}
