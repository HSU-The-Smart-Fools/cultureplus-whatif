/* Vite 설정 — 개발 프록시(선택)
   .env 에 VITE_API_BASE 를 비우고 VITE_DEV_PROXY_TARGET=<백엔드 주소> 를 넣으면
   개발 서버가 /api 요청을 백엔드로 전달합니다 → 브라우저 입장에서는 같은 출처라 CORS 설정 불필요.
   (배포 빌드에는 영향 없음. 배포에서는 VITE_API_BASE 를 씁니다.) */
import { defineConfig, loadEnv } from 'vite';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  const target = (env.VITE_DEV_PROXY_TARGET || '').trim();
  /* 원격 시연(Tailscale 등)용 선택 설정: VITE_ALLOWED_HOSTS=.ts.net 처럼 쉼표로. 비우면 기존과 같음(로컬만) */
  const allowedHosts = (env.VITE_ALLOWED_HOSTS || '').split(',').map(s => s.trim()).filter(Boolean);
  return {
    server: target ? { ...(allowedHosts.length ? { allowedHosts } : {}), proxy: { '/api': {
      target, changeOrigin: true,
      /* 브라우저는 같은 출처 POST에도 Origin 헤더를 붙입니다. 그대로 넘기면 Spring CORS가 교차 출처로 보고 403을 주므로 뺍니다. */
      configure: proxy => proxy.on('proxyReq', req => req.removeHeader('origin'))
    } } } : {}
  };
});
