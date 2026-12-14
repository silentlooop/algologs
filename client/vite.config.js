import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  // When VITE_API_BASE_URL is empty the app calls same-origin /api and /ws; in dev those are
  // proxied to the local Spring Boot backend.
  const devBackend = env.DEV_BACKEND_URL || 'http://localhost:8080';

  return {
    plugins: [react()],
    server: {
      proxy: {
        '/api': { target: devBackend, changeOrigin: true },
        '/ws': { target: devBackend, changeOrigin: true, ws: true },
      },
    },
  };
});
