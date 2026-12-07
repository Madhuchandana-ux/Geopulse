import '@testing-library/jest-dom/vitest';
import { vi } from 'vitest';

vi.mock('leaflet', () => {
  const createMockLayer = () => ({
    addTo: vi.fn().mockReturnThis(),
    bindPopup: vi.fn().mockReturnThis(),
    on: vi.fn().mockReturnThis(),
  });

  const createMockGroup = () => ({
    addTo: vi.fn().mockReturnThis(),
    clearLayers: vi.fn(),
  });

  const createMockMap = () => ({
    setView: vi.fn().mockReturnThis(),
    getZoom: vi.fn().mockReturnValue(13),
    on: vi.fn().mockReturnThis(),
    remove: vi.fn(),
  });

  const leaflet = {
    map: vi.fn(() => createMockMap()),
    tileLayer: vi.fn(() => ({ addTo: vi.fn() })),
    layerGroup: vi.fn(() => createMockGroup()),
    circle: vi.fn(() => createMockLayer()),
    circleMarker: vi.fn(() => createMockLayer()),
  };

  return {
    default: leaflet,
    ...leaflet,
  };
});
