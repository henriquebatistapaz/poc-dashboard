declare module '*.mjs' {
  export function gerarIcones(destino?: string): string[]
  export function tela(w: number, h: number, cor: string): { w: number; h: number; px: Uint8Array }
  export function texto(t: unknown, str: string, x: number, y: number, escala: number, cor: string): number
  export function mockHandler(distDir: string): (req: unknown, res: unknown) => void
  export function startMockServer(distDir: string): Promise<{ baseUrl: string; close: () => Promise<void> }>
  export const SYNTHETIC_ITEMS: Array<{ id: number }>
  export const SYNTHETIC_RUNS: Array<{ id: number }>
}
