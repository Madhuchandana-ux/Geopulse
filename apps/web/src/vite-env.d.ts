/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_API_BASE_URL?: string;
  readonly VITE_API_PROXY_TARGET?: string;
  readonly VITE_WS_URL?: string;
  readonly VITE_STALE_LOCATION_SECONDS?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
