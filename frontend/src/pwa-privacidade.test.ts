import { describe, expect, it } from 'vitest'
import sw from '../public/sw.js?raw'
import privacidade from '../public/privacidade.html?raw'
import sitemap from '../public/sitemap.xml?raw'
import headers from '../public/_headers?raw'
import robots from '../public/robots.txt?raw'
import manifestRaw from '../public/site.webmanifest?raw'
import main from './main.ts?raw'
import ptBR from './locales/pt-BR.json'
import en from './locales/en.json'
import es from './locales/es.json'

describe('PWA, privacidade e coerencia noindex', () => {
  it('service worker so cacheia estatico, nunca /v1, /v3 ou swagger', () => {
    expect(sw).toContain("startsWith('/v1/')")
    expect(sw).toContain("startsWith('/v3/')")
    expect(sw).toContain("startsWith('/swagger-ui')")
    expect(sw).toContain("startsWith('/assets/')")
    expect(main).toContain("serviceWorker.register('/sw.js')")
    expect(main).toContain('import.meta.env.PROD')
  })

  it('privacidade/LGPD existe, noindex, coleta minima declarada', () => {
    expect(privacidade).toContain('noindex, nofollow')
    expect(privacidade).toContain('LGPD')
    expect(privacidade).toContain('Sem analytics de terceiros')
  })

  it('sitemap vazio coerente com robots fechado; _headers completo com cache', () => {
    expect(robots).toContain('Disallow: /')
    expect(sitemap).not.toContain('<loc>')
    for (const h of ['Content-Security-Policy', 'X-Frame-Options', 'Permissions-Policy',
      'Cross-Origin-Opener-Policy', 'Cross-Origin-Resource-Policy', 'X-Robots-Tag', 'immutable'])
      expect(headers).toContain(h)
  })

  it('manifest instalavel e aviso sem token nos 3 idiomas', () => {
    const manifest = JSON.parse(manifestRaw)
    expect(manifest.display).toBe('standalone')
    expect(manifest.icons.some((i: { sizes: string }) => i.sizes === '512x512')).toBe(true)
    for (const locale of [ptBR, en, es]) {
      expect(locale.reset.missingToken.length).toBeGreaterThan(10)
      expect(locale.dashboard.privacy.length).toBeGreaterThan(3)
    }
  })
})
