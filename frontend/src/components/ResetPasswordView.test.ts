import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ResetPasswordView from './ResetPasswordView.vue'
import { i18n } from '../i18n'

describe('ResetPasswordView', () => {
  beforeEach(() => {
    i18n.global.locale.value = 'pt-BR'
    window.history.replaceState(null, '', '/definir-senha#token=token-de-teste')
  })
  afterEach(() => {
    vi.unstubAllGlobals()
    window.history.replaceState(null, '', '/')
  })

  it('reads token from fragment, clears URL, validates and defines password', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(JSON.stringify({ status: 'password-updated' }), { status: 200 }))
    vi.stubGlobal('fetch', fetchMock)
    const wrapper = mount(ResetPasswordView, { global: { plugins: [i18n] } })
    await flushPromises()
    expect(window.location.hash).toBe('')
    expect(wrapper.text()).toContain('Defina sua senha')

    await wrapper.get('#reset-password').setValue('curta')
    await wrapper.get('#reset-confirmation').setValue('curta')
    await wrapper.get('form').trigger('submit')
    expect(wrapper.get('[role="alert"]').text()).toContain('Senha fraca')
    expect(fetchMock).not.toHaveBeenCalled()

    await wrapper.get('#reset-password').setValue('Nova-Senha-Forte-1')
    await wrapper.get('#reset-confirmation').setValue('Outra-Senha-Forte-2')
    await wrapper.get('form').trigger('submit')
    expect(wrapper.get('[role="alert"]').text()).toContain('não são iguais')
    expect(fetchMock).not.toHaveBeenCalled()

    await wrapper.get('#reset-confirmation').setValue('Nova-Senha-Forte-1')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(fetchMock).toHaveBeenCalledTimes(1)
    const [path, init] = fetchMock.mock.calls[0]
    expect(path).toBe('/v1/auth/password-reset/confirm')
    expect(JSON.parse(init.body)).toEqual({ token: 'token-de-teste', newPassword: 'Nova-Senha-Forte-1' })
    expect(wrapper.get('[role="status"]').text()).toContain('Senha definida')
    expect(wrapper.find('#reset-password').exists()).toBe(false)
  })

  it('shows invalid link error and missing token error', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(
      new Response(JSON.stringify({ error: 'invalid-or-expired-token' }), { status: 400 })))
    const wrapper = mount(ResetPasswordView, { global: { plugins: [i18n] } })
    await flushPromises()
    await wrapper.get('#reset-password').setValue('Nova-Senha-Forte-1')
    await wrapper.get('#reset-confirmation').setValue('Nova-Senha-Forte-1')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('expirou ou já foi usado')

    window.history.replaceState(null, '', '/definir-senha')
    const noToken = mount(ResetPasswordView, { global: { plugins: [i18n] } })
    await flushPromises()
    // Aviso imediato e acessivel, sem precisar enviar; envio desabilitado.
    expect(noToken.get('[role="alert"]').text()).toContain('link está incompleto')
    expect((noToken.get('button[type="submit"]').element as HTMLButtonElement).disabled).toBe(true)
    expect((noToken.get('#reset-password').element as HTMLInputElement).disabled).toBe(true)
    await noToken.get('form').trigger('submit')
    expect(noToken.get('[role="alert"]').text()).toContain('link está incompleto')
  })
})

describe('ResetPasswordView guard', () => {
  it('ignores double submit while busy and after done', async () => {
    i18n.global.locale.value = 'pt-BR'
    window.history.replaceState(null, '', '/definir-senha#token=token-guard')
    let resolveFetch!: (res: Response) => void
    const fetchMock = vi.fn().mockImplementationOnce(
      () => new Promise<Response>((resolve) => { resolveFetch = resolve }))
    vi.stubGlobal('fetch', fetchMock)
    const wrapper = mount(ResetPasswordView, { global: { plugins: [i18n] } })
    await flushPromises()
    await wrapper.get('#reset-password').setValue('Nova-Senha-Forte-1')
    await wrapper.get('#reset-confirmation').setValue('Nova-Senha-Forte-1')
    await wrapper.get('form').trigger('submit')
    await wrapper.get('form').trigger('submit')
    expect(fetchMock).toHaveBeenCalledTimes(1)
    resolveFetch(new Response(JSON.stringify({ status: 'password-updated' }), { status: 200 }))
    await flushPromises()
    await wrapper.get('form').trigger('submit')
    expect(fetchMock).toHaveBeenCalledTimes(1)
    vi.unstubAllGlobals()
    window.history.replaceState(null, '', '/')
  })
})
