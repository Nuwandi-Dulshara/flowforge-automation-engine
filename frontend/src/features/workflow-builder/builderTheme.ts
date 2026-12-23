import { useSyncExternalStore } from 'react'
import { useTheme } from '../../stores/theme'

const query = '(prefers-color-scheme: dark)'
function subscribe(change: () => void) {
  const media = window.matchMedia(query)
  media.addEventListener('change', change)
  return () => media.removeEventListener('change', change)
}

export function useBuilderDark() {
  const theme = useTheme((state) => state.theme)
  const systemDark = useSyncExternalStore(
    subscribe,
    () => window.matchMedia(query).matches,
    () => false,
  )
  return theme === 'dark' || (theme === 'system' && systemDark)
}
