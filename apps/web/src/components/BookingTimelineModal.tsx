import { useQuery } from '@tanstack/react-query';
import { Clock, X } from 'lucide-react';
import { bookingsApi } from '../api/bookings';
import type { BookingResponse } from '../types/api';
import { ErrorAlert } from './ErrorAlert';
import { StatusBadge } from './StatusBadge';

interface BookingTimelineModalProps {
  booking: BookingResponse;
  onClose: () => void;
}

export function BookingTimelineModal({ booking, onClose }: BookingTimelineModalProps) {
  const historyQuery = useQuery({
    queryKey: ['booking-history', booking.id],
    queryFn: () => bookingsApi.getHistory(booking.id),
  });

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4"
      role="dialog"
      aria-modal="true"
      aria-labelledby="booking-timeline-title"
    >
      <div className="max-h-[90vh] w-full max-w-lg overflow-y-auto rounded-2xl bg-white p-6 shadow-xl">
        <div className="flex items-start justify-between gap-4 border-b border-slate-100 pb-4">
          <div>
            <p className="text-xs font-semibold uppercase tracking-wider text-slate-500">
              {booking.referenceCode}
            </p>
            <h2 id="booking-timeline-title" className="text-lg font-bold text-slate-900">
              {booking.categoryName} — {booking.providerDisplayName}
            </h2>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close booking details"
            className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        <div className="mt-4 space-y-2 rounded-xl bg-slate-50 p-4 text-sm">
          <div className="flex items-center justify-between">
            <span className="text-slate-500">Current Status</span>
            <StatusBadge status={booking.status} />
          </div>
          <div className="flex items-center justify-between">
            <span className="text-slate-500">Quoted Rate</span>
            <span className="font-semibold text-slate-900">
              {booking.currency} {booking.quotedAmount.toFixed(2)}
            </span>
          </div>
          <div>
            <span className="text-slate-500">Service Address: </span>
            <span className="font-medium text-slate-800">{booking.serviceAddress}</span>
          </div>
          {booking.customerNotes && (
            <div>
              <span className="text-slate-500">Notes: </span>
              <span className="text-slate-700">{booking.customerNotes}</span>
            </div>
          )}
          {booking.cancellationReason && (
            <div>
              <span className="text-slate-500">Reason: </span>
              <span className="text-rose-700">{booking.cancellationReason}</span>
            </div>
          )}
        </div>

        <h3 className="mt-6 text-sm font-semibold text-slate-900">Status History</h3>

        {historyQuery.isLoading && (
          <p className="mt-3 text-sm text-slate-500">Loading timeline...</p>
        )}
        {historyQuery.error && <ErrorAlert error={historyQuery.error} className="mt-3" />}
        {historyQuery.data && historyQuery.data.length === 0 && (
          <p className="mt-3 text-sm text-slate-500">No history entries recorded yet.</p>
        )}
        {historyQuery.data && historyQuery.data.length > 0 && (
          <ol className="mt-3 space-y-3 border-l-2 border-slate-200 pl-4">
            {historyQuery.data.map((entry) => (
              <li key={entry.id} className="relative text-sm">
                <span className="absolute -left-[21px] top-1.5 h-2.5 w-2.5 rounded-full bg-brand-600" />
                <div className="flex flex-wrap items-center gap-2">
                  <StatusBadge status={entry.toStatus} />
                  <span className="flex items-center gap-1 text-xs text-slate-500">
                    <Clock className="h-3 w-3" aria-hidden="true" />
                    {new Date(entry.createdAt).toLocaleString()}
                  </span>
                </div>
                {entry.reason && <p className="mt-1 text-xs text-slate-600">{entry.reason}</p>}
              </li>
            ))}
          </ol>
        )}
      </div>
    </div>
  );
}
