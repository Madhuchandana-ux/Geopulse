export function resolveWebSocketBrokerUrl(): string {
  const configured = import.meta.env.VITE_WS_URL?.trim();
  if (configured) {
    if (configured.startsWith('ws://') || configured.startsWith('wss://')) {
      return configured;
    }
    if (configured.startsWith('http://')) {
      return `ws://${configured.slice('http://'.length)}`;
    }
    if (configured.startsWith('https://')) {
      return `wss://${configured.slice('https://'.length)}`;
    }
  }

  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  return `${protocol}//${window.location.host}/ws`;
}
