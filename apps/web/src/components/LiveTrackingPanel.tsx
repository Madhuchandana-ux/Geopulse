import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Radio, RefreshCw, TriangleAlert, X } from 'lucide-react';
import { useCallback } from 'react';
import { bookingsApi } from '../api/bookings';
import { TRACKABLE_BOOKING_STATUSES, type BookingResponse } from '../types/api';
import { useBookingTracking } from '../ws/useBookingTracking';
import { LeafletMap, type MapMarkerItem } from './LeafletMap';
import { StatusBadge } from './StatusBadge';

interface LiveTrackingPanelProps {
  booking: BookingResponse;
  onClose: () => void;
}

export function LiveTrackingPanel({ booking, onClose }: LiveTrackingPanelProps) {
  const queryClient = useQueryClient();

  const bookingQuery = useQuery({
    queryKey: ['booking', booking.id],
    queryFn: () => bookingsApi.getById(booking.id),
    initialData: booking,
    refetchInterval: 15000,
  });

  const activeBooking = bookingQuery.data;
  const isTrackable = TRACKABLE_BOOKING_STATUSES.has(activeBooking.status);

  const handleReconnectResync = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: ['booking', booking.id] });
    void queryClient.invalidateQueries({ queryKey: ['bookings'] });
  }, [booking.id, queryClient]);

  const { connectionState, latestLocation, isStale, lastError } = useBookingTracking({
    bookingId: activeBooking.id,
    bookingStatus: activeBooking.status,
    enabled: isTrackable,
    onReconnectResync: handleReconnectResync,
  });

  const markers: MapMarkerItem[] = [
    {
      id: `job-${activeBooking.id}`,
      lat: activeBooking.serviceLatitude,
      lng: activeBooking.serviceLongitude,
      label: 'Service Location',
      sublabel: activeBooking.serviceAddress,
      tone: 'customer',
    },
  ];

  if (latestLocation) {
    markers.push({
      id: `provider-${latestLocation.providerId}`,
      lat: latestLocation.latitude,
      lng: latestLocation.longitude,
      label: activeBooking.providerDisplayName,
      sublabel: `Updated ${new Date(latestLocation.recordedAt).toLocaleTimeString()}`,
      tone: 'live',
    });
  }

  const center: [number, number] = latestLocation
    ? [latestLocation.latitude, latestLocation.longitude]
    : [activeBooking.serviceLatitude, activeBooking.serviceLongitude];

  return (
    <section
      aria-label="Live provider tracking"
      className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm"
    >
      <div className="flex flex-wrap items-start justify-between gap-3 border-b border-slate-100 pb-4">
        <div>
          <div className="flex flex-wrap items-center gap-2">
            <span className="text-xs font-semibold uppercase tracking-wider text-slate-500">
              Live Tracking · {activeBooking.referenceCode}
            </span>
            <StatusBadge status={activeBooking.status} />
          </div>
          <h3 className="mt-1 text-base font-bold text-slate-900">
            {activeBooking.providerDisplayName} ({activeBooking.categoryName})
          </h3>
        </div>

        <div className="flex items-center gap-2">
          <span
            className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-medium ${
              connectionState === 'connected'
                ? 'bg-emerald-50 text-emerald-700'
                : connectionState === 'reconnecting' || connectionState === 'connecting'
                  ? 'bg-amber-50 text-amber-800'
                  : 'bg-slate-100 text-slate-600'
            }`}
          >
            <Radio className="h-3.5 w-3.5" aria-hidden="true" />
            <span>WS: {connectionState}</span>
          </span>
          <button
            type="button"
            onClick={() => void bookingQuery.refetch()}
            className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50"
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            <span>Sync</span>
          </button>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close live tracking"
            className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
          >
            <X className="h-4 w-4" />
          </button>
        </div>
      </div>

      {!isTrackable && (
        <div className="mt-4 rounded-lg border border-slate-200 bg-slate-50 p-3 text-sm text-slate-700">
          Live tracking is inactive because this booking is currently <strong>{activeBooking.status}</strong>.
        </div>
      )}

      {lastError && (
        <div role="alert" className="mt-4 rounded-lg border border-rose-200 bg-rose-50 p-3 text-sm text-rose-800">
          {lastError}
        </div>
      )}

      {isTrackable && (connectionState === 'reconnecting' || connectionState === 'disconnected') && (
        <div
          role="status"
          className="mt-4 rounded-lg border border-amber-200 bg-amber-50 p-3 text-sm text-amber-900"
        >
          {connectionState === 'reconnecting'
            ? 'Live tracking connection interrupted — attempting automatic STOMP reconnect...'
            : 'WebSocket live tracking is currently disconnected. Use Sync to refresh the latest booking status.'}
        </div>
      )}

      {isTrackable && isStale && (
        <div
          role="status"
          className="mt-4 flex items-center gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-sm text-amber-900"
        >
          <TriangleAlert className="h-4 w-4 shrink-0 text-amber-600" aria-hidden="true" />
          <span>Provider location signal is stale. Waiting for a fresh GPS update...</span>
        </div>
      )}

      <div className="mt-4">
        <LeafletMap
          center={center}
          zoom={14}
          markers={markers}
          className="h-72 w-full rounded-xl border border-slate-200"
          ariaLabel="Live booking tracking map"
        />
      </div>

      <div className="mt-3 flex flex-wrap items-center justify-between gap-2 text-xs text-slate-600">
        {latestLocation ? (
          <>
            <span>
              Provider coordinates: {latestLocation.latitude.toFixed(5)}, {latestLocation.longitude.toFixed(5)}
              {latestLocation.speedKmh !== null ? ` · ${latestLocation.speedKmh.toFixed(1)} km/h` : ''}
            </span>
            <span>Last ping: {new Date(latestLocation.recordedAt).toLocaleTimeString()}</span>
          </>
        ) : (
          <span>
            {isTrackable
              ? 'Connected to tracking channel. Waiting for provider GPS ping...'
              : 'No active tracking stream.'}
          </span>
        )}
      </div>
    </section>
  );
}
