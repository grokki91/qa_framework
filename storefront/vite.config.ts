import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

const shop = 'http://localhost:8080'
const delivery = 'http://localhost:8082'

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5174,
    // Те же правила, что в nginx: сервисы берутся у запущенного стенда
    proxy: {
      '^/api/v1/(deliveries|notifications|courier)(/|\\?|$)': delivery,
      '/api': shop,
      '/chat': { target: shop, ws: true },
      '/config.json': 'http://localhost:3001',
    },
  },
})
