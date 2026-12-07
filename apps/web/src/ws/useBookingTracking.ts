import { Client, type StompSubscription } from '@stomp/stompjs';
import { useEffect, useRef, useState } from 'react';
import { getAccessToken, refreshAccessToken } from '../api/client';
import {
  TRACKABLE_BOOKING_STATUSES,
  type BookingStatus,
  type TrackingLocationEvent,
} from '../types/api';
import { resolveWebSocketBrokerUrl } from './stompUrl';

export type TrackingConnectionState =
  | 'idle'
  | 'connecting'
  | 'connected'
  | 'reconnecting'
  | 'disconnected'
  | 'error';

export interface UseBookingTrackingOptions {
  bookingId: string | null;
  bookingStatus: BookingStatus | null;
  enabled?: boolean;
  onReconnectResync?: () => void;
}

export interface UseBookingTrackingResult {
  connectionState: TrackingConnectionState;
  latestLocation: TrackingLocationEvent | null;
  isStale: boolean;
  lastError: string | null;
}

const STALE_SECONDS = Number(import.meta.env.VITE_STALE_LOCATION_SECONDS || 120);

export function isLocationTimestampStale(recordedAt: string, nowMs = Date.now()): boolean {
  const ts = Date.parse(recordedAt);
  if (Number.isNaN(ts)) {
    return true;
  }
  return nowMs - ts > STALE_SECONDS * 1000;
}

export function useBookingTracking({
  bookingId,
  bookingStatus,
  enabled = true,
  onReconnectResync,
}: UseBookingTrackingOptions): UseBookingTrackingResult {
  const [connectionState, setConnectionState] = useState<TrackingConnectionState>('idle');
  const [latestLocation, setLatestLocation] = useState<TrackingLocationEvent | null>(null);
  const [isStale, setIsStale] = useState(false);
  const [lastError, setLastError] = useState<string | null>(null);

  const onResyncRef = useRef(onReconnectResync);
  onResyncRef.current = onReconnectResync;

  const isTrackable =
    Boolean(enabled) &&
    Boolean(bookingId) &&
    bookingStatus !== null &&
    TRACKABLE_BOOKING_STATUSES.has(bookingStatus);

  useEffect(() => {
    if (!isTrackable || !bookingId) {
      setConnectionState('idle');
      return;
    }

    let disposed = false;
    let hasConnectedOnce = false;
    let subscription: StompSubscription | null = null;
    const topic = `/topic/bookings/${bookingId}/tracking`;

    setConnectionState('connecting');
    setLastError(null);

    const client = new Client({
      brokerURL: resolveWebSocketBrokerUrl(),
      reconnectDelay: 3000,
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000,
      beforeConnect: async () => {
        let token = getAccessToken();
        if (!token) {
          const refreshed = await refreshAccessToken();
          token = refreshed?.accessToken ?? null;
        }
        client.connectHeaders = token ? { Authorization: `Bearer ${token}` } : {};
      },
      onConnect: () => {
        if (disposed) {
          return;
        }
        setConnectionState('connected');
        setLastError(null);

        if (hasConnectedOnce) {
          onResyncRef.current?.();
        }
        hasConnectedOnce = true;

        subscription = client.subscribe(topic, (frame) => {
          if (disposed) {
            return;
          }
          try {
            const payload = JSON.parse(frame.body) as TrackingLocationEvent;
            if (payload.bookingId !== bookingId) {
              return;
            }
            setLatestLocation(payload);
            setIsStale(isLocationTimestampStale(payload.recordedAt));
          } catch {
            setLastError('Received malformed location payload.');
          }
        });
      },
      onStompError: (frame) => {
        if (disposed) {
          return;
        }
        setConnectionState('error');
        setLastError(frame.headers['message'] || 'WebSocket tracking authorization or protocol error.');
      },
      onWebSocketClose: () => {
        if (disposed) {
          return;
        }
        setConnectionState((prev) => (prev === 'error' ? 'error' : 'reconnecting'));
      },
      onWebSocketError: () => {
        if (disposed) {
          return;
        }
        setConnectionState('reconnecting');
      },
    });

    client.activate();

    const staleTimer = window.setInterval(() => {
      setLatestLocation((current) => {
        if (current) {
          setIsStale(isLocationTimestampStale(current.recordedAt));
        }
        return current;
      });
    }, 5000);

    return () => {
      disposed = true;
      window.clearInterval(staleTimer);
      try {
        subscription?.unsubscribe();
      } catch {
        // Ignore cleanup errors if socket already closed
      }
      void client.deactivate();
      setConnectionState('disconnected');
    };
  }, [bookingId, isTrackable]);

  return {
    connectionState,
    latestLocation,
    isStale,
    lastError,
  };
}
