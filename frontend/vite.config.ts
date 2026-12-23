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
    // Not Vietnam, so a test fails if a time is shown in the device's own time zone.
    env: { TZ: 'America/New_York' },
    restoreMocks: true,
    unstubGlobals: true,
  },
})
