import { useEffect, type PropsWithChildren } from 'react'
import { useTheme } from '../stores/theme'

export function ThemeProvider({ children }: PropsWithChildren) {
  const theme = useTheme((state) => state.theme)
  useEffect(() => {
    const preference = matchMedia('(prefers-color-scheme: dark)')
    const apply = () => {
      document.documentElement.dataset.theme =
        theme === 'system' ? (preference.matches ? 'dark' : 'light') : theme
    }
    apply()
    preference.addEventListener('change', apply)
    return () => preference.removeEventListener('change', apply)
  }, [theme])
  return children
}
