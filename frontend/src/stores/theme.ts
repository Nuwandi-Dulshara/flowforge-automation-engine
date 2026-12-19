import { create } from 'zustand'

export type Theme = 'system' | 'light' | 'dark'

export function readTheme(value: string | null): Theme {
  return value === 'light' || value === 'dark' ? value : 'system'
}

export const useTheme = create<{ theme: Theme; setTheme: (theme: Theme) => void }>((set) => ({
  theme: readTheme(
    typeof localStorage === 'undefined' ? null : localStorage.getItem('flowforge-theme'),
  ),
  setTheme: (theme) => {
    localStorage.setItem('flowforge-theme', theme)
    set({ theme })
  },
}))
