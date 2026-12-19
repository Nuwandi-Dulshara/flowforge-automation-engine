import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider } from 'react-router-dom'
import { Toast } from './components/ui'
import { router } from './app/router'
import { ThemeProvider } from './app/ThemeProvider'
import './styles/theme.css'

const query = new QueryClient({ defaultOptions: { queries: { retry: false } } })

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <ThemeProvider>
      <QueryClientProvider client={query}>
        <RouterProvider router={router} />
        <Toast />
      </QueryClientProvider>
    </ThemeProvider>
  </StrictMode>,
)
