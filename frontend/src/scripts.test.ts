import { mkdtempSync, readFileSync, writeFileSync, mkdirSync, existsSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { PassThrough } from 'node:stream'
import { describe, expect, it } from 'vitest'
import { gerarIcones, tela, texto } from '../scripts/gerar-icones.mjs'
import { mockHandler, startMockServer, SYNTHETIC_ITEMS, SYNTHETIC_RUNS } from '../scripts/mock-server.mjs'

describe('gerar-icones', () => {
  it('gera PNGs, og e favicon válidos num diretório', () => {
    const dir = mkdtempSync(join(tmpdir(), 'icones-'))
    const nomes = gerarIcones(dir) as string[]
    expect(nomes).toEqual(['icon-32.png', 'apple-touch-icon.png', 'icon-192.png', 'icon-512.png', 'og.png', 'favicon.ico'])
    for (const nome of nomes.slice(0, 5)) {
      const dados = readFileSync(join(dir, nome))
      expect([...dados.subarray(0, 4)]).toEqual([137, 80, 78, 71])
    }
    const ico = readFileSync(join(dir, 'favicon.ico'))
    expect(ico.readUInt16LE(2)).toBe(1)
    expect(ico[6]).toBe(32)
  })

  it('sem argumento gera em public/ (caminho do prebuild)', () => {
    const nomes = gerarIcones() as string[]
    expect(nomes).toContain('og.png')
    expect(existsSync(join(process.cwd(), 'public', 'og.png'))).toBe(true)
  })

  it('texto usa glifo reserva para caractere desconhecido', () => {
    const t = tela(60, 10, '#000000')
    expect(texto(t, 'A~', 0, 0, 1, '#ffffff')).toBe(12)
  })
})

describe('mock-server', () => {
  function distFixture() {
    const dir = mkdtempSync(join(tmpdir(), 'mock-dist-'))
    writeFileSync(join(dir, 'index.html'), '<h1>app</h1>')
    writeFileSync(join(dir, 'app.js'), 'console.log(1)')
    writeFileSync(join(dir, 'data.bin'), 'bin')
    mkdirSync(join(dir, 'sub'))
    return dir
  }

  it('serve API sintética e estáticos com fallback SPA', async () => {
    const server = await startMockServer(distFixture())
    try {
      const login = await fetch(`${server.baseUrl}/v1/auth/login`, { method: 'POST' })
      expect((await login.json()).accessToken).toBe('synthetic-audit-token')

      const runs = await fetch(`${server.baseUrl}/v1/collections`)
      expect(await runs.json()).toEqual(SYNTHETIC_RUNS)

      const items = await fetch(`${server.baseUrl}/v1/items`)
      const page = await items.json()
      expect(page.total).toBe(SYNTHETIC_ITEMS.length)
      expect(page.items).toEqual(SYNTHETIC_ITEMS)

      const one = await fetch(`${server.baseUrl}/v1/items/1`)
      expect((await one.json()).id).toBe(1)

      const missing = await fetch(`${server.baseUrl}/v1/items/999`)
      expect(missing.status).toBe(404)

      const unhandled = await fetch(`${server.baseUrl}/v1/outra-coisa`)
      expect(unhandled.status).toBe(404)

      const wrongMethod = await fetch(`${server.baseUrl}/v1/items`, { method: 'POST' })
      expect(wrongMethod.status).toBe(404)

      const home = await fetch(`${server.baseUrl}/`)
      expect(home.headers.get('content-type')).toContain('text/html')
      expect(await home.text()).toContain('<h1>app</h1>')

      const js = await fetch(`${server.baseUrl}/app.js`)
      expect(js.headers.get('content-type')).toContain('javascript')

      const bin = await fetch(`${server.baseUrl}/data.bin`)
      expect(bin.headers.get('content-type')).toBe('application/octet-stream')

      const spa = await fetch(`${server.baseUrl}/rota/inexistente`)
      expect(await spa.text()).toContain('<h1>app</h1>')

      const dir = await fetch(`${server.baseUrl}/sub`)
      expect(await dir.text()).toContain('<h1>app</h1>')
    } finally {
      await server.close()
    }
  })

  it('handler sem url cai na raiz', async () => {
    const handler = mockHandler(distFixture()) as (req: unknown, res: unknown) => void
    const res = new PassThrough()
    const headers: Record<string, string> = {}
    ;(res as unknown as { setHeader: (n: string, v: string) => void }).setHeader = (n, v) => { headers[n] = v }
    const chunks: Buffer[] = []
    res.on('data', (c: Buffer) => chunks.push(c))
    handler({ method: 'GET' }, res)
    await new Promise((resolve) => res.on('end', resolve))
    expect(headers['Content-Type']).toContain('text/html')
    expect(Buffer.concat(chunks).toString()).toContain('<h1>app</h1>')
  })
})
