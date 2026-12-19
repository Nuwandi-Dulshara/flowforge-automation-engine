import { useTheme, type Theme } from '../../stores/theme'

export function ThemeToggle() {
  const { theme, setTheme } = useTheme()
  return (
    <label className="theme-control">
      <span className="sr-only">Colour theme</span>
      <select value={theme} onChange={(event) => setTheme(event.currentTarget.value as Theme)}>
        <option value="system">System</option>
        <option value="light">Light</option>
        <option value="dark">Dark</option>
      </select>
    </label>
  )
}
