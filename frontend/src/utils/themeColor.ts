export const APP_DARK_THEME_COLOR = '#0f1115'
export const APP_LIGHT_THEME_COLOR = '#ffffff'

export function getAppThemeColor(): string {
  if (typeof document === 'undefined') return APP_DARK_THEME_COLOR
  return document.documentElement.dataset.theme === 'light'
    ? APP_LIGHT_THEME_COLOR
    : APP_DARK_THEME_COLOR
}

export function setThemeColorMeta(color: string): void {
  if (typeof document === 'undefined') return
  let meta = document.querySelector<HTMLMetaElement>('meta[name="theme-color"]')
  if (!meta) {
    meta = document.createElement('meta')
    meta.setAttribute('name', 'theme-color')
    document.head.appendChild(meta)
  }
  meta.setAttribute('content', color)
}
