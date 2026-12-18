import { describe, expect, it } from 'vitest'
import index from '../index.html?raw'

describe('SEO e segurança (pacote OG/favicon/robots)', () => {
  it('tem description curta, noindex, canonical, theme-color e OG/Twitter 1200x630', () => {
    const desc = index.match(/name="description" content="([^"]+)"/)?.[1] ?? ''
    expect(desc.length).toBeGreaterThan(0)
    expect(desc.length).toBeLessThanOrEqual(160)
    expect(index).toContain('name="robots" content="noindex, nofollow"')
    expect(index).toContain('rel="canonical"')
    expect(index).toContain('name="theme-color"')
    expect(index).toContain('property="og:image:width" content="1200"')
    expect(index).toContain('property="og:image:height" content="630"')
    expect(index).toContain('name="twitter:card" content="summary_large_image"')
  })

  it('referencia favicon completo e manifest', () => {
    for (const trecho of ['icon.svg', 'icon-32.png', 'favicon.ico', 'apple-touch-icon.png', 'site.webmanifest', 'og.png']) {
      expect(index).toContain(trecho)
    }
  })
})
