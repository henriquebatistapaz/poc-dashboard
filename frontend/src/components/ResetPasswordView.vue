<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ArrowRight, Layers, LockKeyhole, ShieldCheck } from '@lucide/vue'
import LanguagePicker from './LanguagePicker.vue'
import ThemePicker from './ThemePicker.vue'
import { request } from '../lib/api'

const { t } = useI18n()
const token = ref('')
const password = ref('')
const confirmation = ref('')
const busy = ref(false)
const errorKey = ref('')
const done = ref(false)
const checked = ref(false)

onMounted(() => {
  // Token vem no fragmento (#token=): nunca chega ao servidor nem ao referrer.
  // Le e limpa da barra de endereco na hora.
  const hash = new URLSearchParams(window.location.hash.replace(/^#/, ''))
  const query = new URLSearchParams(window.location.search)
  token.value = hash.get('token') || query.get('token') || ''
  if (token.value) window.history.replaceState(null, '', window.location.pathname)
  else errorKey.value = 'reset.missingToken'
  checked.value = true
})

function strongEnough(value: string) {
  const bytes = new TextEncoder().encode(value).length
  if (bytes < 12 || bytes > 72) return false
  const classes = [/[a-z]/, /[A-Z]/, /\d/, /[^A-Za-z0-9]/].filter((r) => r.test(value)).length
  return classes >= 2
}

async function submit() {
  if (busy.value || done.value) return
  errorKey.value = ''
  if (!token.value) {
    errorKey.value = 'reset.missingToken'
    return
  }
  if (!strongEnough(password.value)) {
    errorKey.value = 'reset.weak'
    return
  }
  if (password.value !== confirmation.value) {
    errorKey.value = 'reset.mismatch'
    return
  }
  busy.value = true
  try {
    await request('/v1/auth/password-reset/confirm', undefined, {
      token: token.value,
      newPassword: password.value,
    })
    done.value = true
    token.value = ''
    password.value = ''
    confirmation.value = ''
  } catch {
    errorKey.value = 'reset.invalid'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <main class="login-shell">
    <section class="login-story">
      <a class="brand" href="/" :aria-label="t('reset.backToLogin')">
        <span class="brand-icon"><Layers :size="21" aria-hidden="true" /></span>coleta<span class="brand-dot">.</span>
      </a>
      <div class="story-content">
        <span class="eyebrow"><span class="live-dot" aria-hidden="true"></span> {{ t('login.eyebrow') }}</span>
        <p class="story-headline">{{ t('reset.headline') }}</p>
        <p>{{ t('reset.story') }}</p>
      </div>
      <span class="login-footnote"><LockKeyhole :size="14" aria-hidden="true" /> {{ t('login.privateNote') }}</span>
    </section>
    <section class="login-form-side">
      <div class="login-controls">
        <ThemePicker />
        <LanguagePicker />
      </div>
      <form class="login-form" novalidate @submit.prevent="submit">
        <span class="section-kicker">{{ t('reset.kicker') }}</span>
        <h1>{{ t('reset.title') }}</h1>
        <p class="muted">{{ t('reset.subtitle') }}</p>
        <div v-if="done" class="notice" role="status">{{ t('reset.done') }}</div>
        <div v-else-if="errorKey" id="reset-error" class="notice error" role="alert">{{ t(errorKey) }}</div>
        <template v-if="!done">
          <label for="reset-password">{{ t('reset.newPassword') }}</label>
          <input
            id="reset-password"
            v-model="password"
            type="password"
            autocomplete="new-password"
            :placeholder="t('login.passwordPlaceholder')"
            maxlength="72"
            required
            :disabled="busy || (checked && !token)"
            :aria-invalid="Boolean(errorKey)"
            :aria-describedby="errorKey ? 'reset-error reset-hint' : 'reset-hint'"
          />
          <p id="reset-hint" class="muted">{{ t('reset.hint') }}</p>
          <label for="reset-confirmation">{{ t('reset.confirmPassword') }}</label>
          <input
            id="reset-confirmation"
            v-model="confirmation"
            type="password"
            autocomplete="new-password"
            :placeholder="t('login.passwordPlaceholder')"
            maxlength="72"
            required
            :disabled="busy || (checked && !token)"
            :aria-invalid="Boolean(errorKey)"
            :aria-describedby="errorKey ? 'reset-error' : undefined"
          />
          <button class="button primary login-submit" type="submit" :disabled="busy || (checked && !token)">
            <span v-if="busy" class="spinner" aria-hidden="true"></span>
            {{ busy ? t('reset.busy') : t('reset.submit') }}
            <ArrowRight v-if="!busy" :size="17" aria-hidden="true" />
          </button>
        </template>
        <p class="login-note">
          <ShieldCheck :size="16" aria-hidden="true" />
          <a href="/">{{ t('reset.backToLogin') }}</a>
        </p>
      </form>
    </section>
  </main>
</template>
