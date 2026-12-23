import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'

export default defineConfig({
  plugins: [react()],
  server: {
    // The backend only accepts this origin (app.cors.allowed-origins), so do not pick another port.
    port: 5173,
    strictPort: true,
    // The app always calls /api on its own origin. In development Vite passes it on to the backend.
    proxy: { '/api': 'http://localhost:8080' },
  },
  test: {
    environment: 'jsdom',
    restoreMocks: true,
    unstubGlobals: true,
  },
})
