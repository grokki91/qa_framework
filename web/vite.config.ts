import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    // Данные берутся у запущенного стенда
    proxy: { '/api': 'http://localhost:3000' },
  },
})
