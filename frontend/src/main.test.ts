import { afterEach, describe, expect, it, vi } from 'vitest'

describe('main entry', () => {
  afterEach(() => {
    document.body.innerHTML = ''
    vi.resetModules()
    vi.unstubAllEnvs()
    Reflect.deleteProperty(navigator, 'serviceWorker')
  })

  it('creates the Vue app without mounting when #app is absent and mounts when present', async () => {
    vi.resetModules()
    const modWithoutTarget = await import('./main')
    const app = modWithoutTarget.createDashboardApp()
    expect(app).toBeDefined()

    const root = document.createElement('div')
    root.id = 'app'
    document.body.appendChild(root)
    vi.resetModules()
    await import('./main')
    expect(root.innerHTML).toContain('login-shell')
  })

  it('registers the service worker only in production and ignores registration failures', async () => {
    const register = vi.fn().mockRejectedValue(new Error('offline'))
    vi.stubEnv('PROD', true)
    await import('./main')

    Object.defineProperty(navigator, 'serviceWorker', { value: { register }, configurable: true })
    vi.resetModules()
    await import('./main')
    window.dispatchEvent(new Event('load'))
    await Promise.resolve()
    expect(register).toHaveBeenCalledWith('/sw.js')
  })
})
