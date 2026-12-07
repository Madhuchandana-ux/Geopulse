import { act, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { setAccessToken } from '../api/client';
import type { BookingStatus } from '../types/api';
import { resolveWebSocketBrokerUrl } from '../ws/stompUrl';
import { useBookingTracking } from '../ws/useBookingTracking';

const mockInstances: Array<{
  config: Record<string, unknown>;
  subscribe: ReturnType<typeof vi.fn>;
  unsubscribe: ReturnType<typeof vi.fn>;
  deactivate: ReturnType<typeof vi.fn>;
  activate: ReturnType<typeof vi.fn>;
}> = [];

vi.mock('@stomp/stompjs', () => {
  return {
    Client: vi.fn().mockImplementation((config: Record<string, unknown>) => {
      const unsubscribe = vi.fn();
      const subscribe = vi.fn().mockReturnValue({ unsubscribe });
      const deactivate = vi.fn().mockResolvedValue(undefined);
      const instance = {
        config,
        connectHeaders: {},
        subscribe,
        unsubscribe,
        deactivate,
        activate: vi.fn(),
      };
      mockInstances.push(instance);
      return instance;
    }),
  };
});

function TrackingProbe({
  bookingId,
  status,
  onReconnectResync,
}: {
  bookingId: string;
  status: BookingStatus;
  onReconnectResync?: () => void;
}) {
  const { connectionState, latestLocation, isStale } = useBookingTracking({
    bookingId,
    bookingStatus: status,
    onReconnectResync,
  });

  return (
    <div>
      <span data-testid="state">{connectionState}</span>
      <span data-testid="stale">{String(isStale)}</span>
      <span data-testid="coords">
        {latestLocation ? `${latestLocation.latitude},${latestLocation.longitude}` : 'none'}
      </span>
    </div>
  );
}

describe('useBookingTracking STOMP hook', () => {
  afterEach(() => {
    mockInstances.length = 0;
    setAccessToken(null);
    vi.clearAllMocks();
  });

  it('connects with JWT, subscribes to booking topic, detects stale timestamps, and unsubscribes on unmount', async () => {
    setAccessToken('jwt-live-token');
    const onResync = vi.fn();

    const { unmount } = render(
      <TrackingProbe bookingId="b-123" status="IN_PROGRESS" onReconnectResync={onResync} />
    );

    expect(mockInstances).toHaveLength(1);
    const client = mockInstances[0];
    expect(client.activate).toHaveBeenCalledTimes(1);

    await act(async () => {
      await (client.config.beforeConnect as () => Promise<void>)();
      (client.config.onConnect as () => void)();
    });

    expect((client as unknown as { connectHeaders: Record<string, string> }).connectHeaders.Authorization).toBe(
      'Bearer jwt-live-token'
    );
    expect(client.subscribe).toHaveBeenCalledWith('/topic/bookings/b-123/tracking', expect.any(Function));
    expect(screen.getByTestId('state')).toHaveTextContent('connected');

    const callback = client.subscribe.mock.calls[0][1] as (frame: { body: string }) => void;

    // Fresh update
    act(() => {
      callback({
        body: JSON.stringify({
          bookingId: 'b-123',
          providerId: 'p-1',
          latitude: 12.9716,
          longitude: 77.5946,
          accuracy: 8,
          heading: 90,
          speedKmh: 20,
          recordedAt: new Date().toISOString(),
        }),
      });
    });

    expect(screen.getByTestId('coords')).toHaveTextContent('12.9716,77.5946');
    expect(screen.getByTestId('stale')).toHaveTextContent('false');

    // Stale update (10 minutes old)
    act(() => {
      callback({
        body: JSON.stringify({
          bookingId: 'b-123',
          providerId: 'p-1',
          latitude: 12.972,
          longitude: 77.595,
          accuracy: 8,
          heading: 90,
          speedKmh: 20,
          recordedAt: new Date(Date.now() - 600_000).toISOString(),
        }),
      });
    });

    expect(screen.getByTestId('stale')).toHaveTextContent('true');

    // Reconnect triggers REST resync callback
    act(() => {
      (client.config.onConnect as () => void)();
    });
    expect(onResync).toHaveBeenCalledTimes(1);

    unmount();
    expect(client.unsubscribe).toHaveBeenCalledTimes(1);
    expect(client.deactivate).toHaveBeenCalledTimes(1);
  });

  it('does not subscribe when booking status is COMPLETED or CANCELLED', () => {
    const { rerender } = render(<TrackingProbe bookingId="b-999" status="COMPLETED" />);
    expect(mockInstances).toHaveLength(0);
    expect(screen.getByTestId('state')).toHaveTextContent('idle');

    rerender(<TrackingProbe bookingId="b-999" status="CANCELLED" />);
    expect(mockInstances).toHaveLength(0);
  });

  it('resolves relative proxy WebSocket URL against window host', () => {
    vi.stubEnv('VITE_WS_URL', '/ws');
    const url = resolveWebSocketBrokerUrl();
    expect(url).toMatch(/^ws:\/\/.+:\d+\/ws$/);
    vi.unstubAllEnvs();
  });
});
