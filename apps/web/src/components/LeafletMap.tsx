import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import { useEffect, useRef } from 'react';

export interface MapMarkerItem {
  id: string;
  lat: number;
  lng: number;
  label: string;
  sublabel?: string;
  tone?: 'center' | 'provider' | 'customer' | 'live';
  onClick?: () => void;
}

interface LeafletMapProps {
  center: [number, number];
  zoom?: number;
  radiusKm?: number;
  markers: MapMarkerItem[];
  onMapClick?: (lat: number, lng: number) => void;
  className?: string;
  ariaLabel?: string;
}

const MARKER_COLORS: Record<NonNullable<MapMarkerItem['tone']>, string> = {
  center: '#0f172a',
  provider: '#0891b2',
  customer: '#2563eb',
  live: '#059669',
};

export function LeafletMap({
  center,
  zoom = 13,
  radiusKm,
  markers,
  onMapClick,
  className = 'h-80 w-full rounded-xl border border-slate-200',
  ariaLabel = 'Interactive location map',
}: LeafletMapProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const mapRef = useRef<L.Map | null>(null);
  const layerGroupRef = useRef<L.LayerGroup | null>(null);
  const onMapClickRef = useRef(onMapClick);
  onMapClickRef.current = onMapClick;

  useEffect(() => {
    const el = containerRef.current;
    if (!el) {
      return;
    }

    const map = L.map(el).setView(center, zoom);
    L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
      attribution: '&copy; OpenStreetMap contributors',
      maxZoom: 19,
    }).addTo(map);

    const group = L.layerGroup().addTo(map);
    map.on('click', (event: L.LeafletMouseEvent) => {
      onMapClickRef.current?.(
        Number(event.latlng.lat.toFixed(6)),
        Number(event.latlng.lng.toFixed(6))
      );
    });

    mapRef.current = map;
    layerGroupRef.current = group;

    return () => {
      map.remove();
      mapRef.current = null;
      layerGroupRef.current = null;
    };
    // Initialize map once; view & overlays update in separate effect
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    const map = mapRef.current;
    const group = layerGroupRef.current;
    if (!map || !group) {
      return;
    }

    map.setView(center, map.getZoom());
    group.clearLayers();

    if (radiusKm && radiusKm > 0) {
      L.circle(center, {
        radius: radiusKm * 1000,
        color: '#0891b2',
        fillColor: '#06b6d4',
        fillOpacity: 0.08,
        weight: 1.5,
      }).addTo(group);
    }

    for (const item of markers) {
      const color = MARKER_COLORS[item.tone || 'provider'];
      const marker = L.circleMarker([item.lat, item.lng], {
        radius: item.tone === 'live' ? 10 : 8,
        color: '#ffffff',
        weight: 2,
        fillColor: color,
        fillOpacity: 0.95,
      }).addTo(group);

      const safeSublabel = item.sublabel ? `<br/><span>${escapeHtml(item.sublabel)}</span>` : '';
      marker.bindPopup(`<strong>${escapeHtml(item.label)}</strong>${safeSublabel}`);
      if (item.onClick) {
        marker.on('click', item.onClick);
      }
    }
  }, [center, radiusKm, markers]);

  return <div ref={containerRef} className={className} role="region" aria-label={ariaLabel} />;
}

function escapeHtml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}
