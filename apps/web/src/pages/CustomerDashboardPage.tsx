import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Calendar,
  Compass,
  History,
  MapPin,
  Navigation,
  Search,
  Star,
  X,
} from 'lucide-react';
import { useEffect, useState, type FormEvent } from 'react';
import { bookingsApi } from '../api/bookings';
import { providersApi } from '../api/providers';
import { BookingTimelineModal } from '../components/BookingTimelineModal';
import { ErrorAlert } from '../components/ErrorAlert';
import { LeafletMap, type MapMarkerItem } from '../components/LeafletMap';
import { LiveTrackingPanel } from '../components/LiveTrackingPanel';
import { StatusBadge } from '../components/StatusBadge';
import {
  TRACKABLE_BOOKING_STATUSES,
  type BookingResponse,
  type BookingStatus,
  type NearbyProvider,
} from '../types/api';

const CANCELLABLE_STATUSES: ReadonlySet<BookingStatus> = new Set([
  'REQUESTED',
  'ACCEPTED',
  'PROVIDER_EN_ROUTE',
]);

function generateUuid(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `gp-${Date.now()}-${Math.random().toString(16).slice(2, 10)}`;
}

export function CustomerDashboardPage() {
  const queryClient = useQueryClient();

  const [lat, setLat] = useState(12.9716);
  const [lng, setLng] = useState(77.5946);
  const [radiusKm, setRadiusKm] = useState(5);
  const [selectedCategoryId, setSelectedCategoryId] = useState('');
  const [searchTriggered, setSearchTriggered] = useState(false);

  const [statusFilter, setStatusFilter] = useState<BookingStatus | 'ALL'>('ALL');
  const [detailProviderId, setDetailProviderId] = useState<string | null>(null);
  const [bookingTarget, setBookingTarget] = useState<NearbyProvider | null>(null);
  const [timelineBooking, setTimelineBooking] = useState<BookingResponse | null>(null);
  const [trackingBooking, setTrackingBooking] = useState<BookingResponse | null>(null);

  const [serviceAddress, setServiceAddress] = useState('');
  const [customerNotes, setCustomerNotes] = useState('');
  const [scheduledLocal, setScheduledLocal] = useState('');
  const [bookingFormError, setBookingFormError] = useState<string | null>(null);
  const [idempotencyKey, setIdempotencyKey] = useState<string>(() => generateUuid());
  const [cancelReason, setCancelReason] = useState('');
  const [cancellingId, setCancellingId] = useState<string | null>(null);
  const [geoNotice, setGeoNotice] = useState<string | null>(null);

  const categoriesQuery = useQuery({
    queryKey: ['categories'],
    queryFn: () => providersApi.listCategories(),
  });

  useEffect(() => {
    if (!selectedCategoryId && categoriesQuery.data && categoriesQuery.data.length > 0) {
      setSelectedCategoryId(categoriesQuery.data[0].id);
    }
  }, [categoriesQuery.data, selectedCategoryId]);

  const nearbyQuery = useQuery({
    queryKey: ['nearby-providers', lat, lng, radiusKm, selectedCategoryId],
    queryFn: () =>
      providersApi.findNearby({
        lat,
        lng,
        radiusKm,
        categoryId: selectedCategoryId,
        limit: 20,
      }),
    enabled: Boolean(selectedCategoryId) && searchTriggered,
  });

  const providerDetailQuery = useQuery({
    queryKey: ['provider-public', detailProviderId],
    queryFn: () => providersApi.getPublicProfile(detailProviderId!),
    enabled: Boolean(detailProviderId),
  });

  const bookingsQuery = useQuery({
    queryKey: ['bookings', 'customer', statusFilter],
    queryFn: () =>
      bookingsApi.list({
        status: statusFilter === 'ALL' ? undefined : statusFilter,
        page: 0,
        size: 25,
      }),
  });

  const createBookingMutation = useMutation({
    mutationFn: () => {
      if (!bookingTarget) {
        throw new Error('No provider selected.');
      }
      return bookingsApi.create(
        {
          providerId: bookingTarget.providerId,
          categoryId: bookingTarget.service.categoryId,
          serviceAddress: serviceAddress.trim(),
          serviceLatitude: lat,
          serviceLongitude: lng,
          customerNotes: customerNotes.trim() || undefined,
          scheduledAt: scheduledLocal ? new Date(scheduledLocal).toISOString() : null,
        },
        idempotencyKey
      );
    },
    onSuccess: (created) => {
      setBookingTarget(null);
      setServiceAddress('');
      setCustomerNotes('');
      setScheduledLocal('');
      setIdempotencyKey(generateUuid());
      void queryClient.invalidateQueries({ queryKey: ['bookings'] });
      setTimelineBooking(created);
    },
  });

  const cancelBookingMutation = useMutation({
    mutationFn: ({ bookingId, reason }: { bookingId: string; reason?: string }) =>
      bookingsApi.cancel(bookingId, reason),
    onSuccess: (updated) => {
      setCancellingId(null);
      setCancelReason('');
      if (trackingBooking?.id === updated.id) {
        setTrackingBooking(null);
      }
      void queryClient.invalidateQueries({ queryKey: ['bookings'] });
    },
  });

  const handleUseMyLocation = () => {
    setGeoNotice(null);
    if (!navigator.geolocation) {
      setGeoNotice('Browser geolocation is unavailable in this environment.');
      return;
    }
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        setLat(Number(pos.coords.latitude.toFixed(6)));
        setLng(Number(pos.coords.longitude.toFixed(6)));
        setSearchTriggered(true);
      },
      () => {
        setGeoNotice('Unable to retrieve your current location. You can enter coordinates or click the map.');
      }
    );
  };

  const handleSearchSubmit = (e: FormEvent) => {
    e.preventDefault();
    if (!selectedCategoryId) {
      return;
    }
    setSearchTriggered(true);
    void nearbyQuery.refetch();
  };

  const handleCreateBookingSubmit = (e: FormEvent) => {
    e.preventDefault();
    setBookingFormError(null);
    if (serviceAddress.trim().length < 3) {
      setBookingFormError('Service address must be at least 3 characters.');
      return;
    }
    if (scheduledLocal && Number.isNaN(Date.parse(scheduledLocal))) {
      setBookingFormError('Please provide a valid scheduled date/time.');
      return;
    }
    createBookingMutation.mutate();
  };

  const nearbyProviders = nearbyQuery.data?.providers ?? [];
  const mapMarkers: MapMarkerItem[] = [
    {
      id: 'search-center',
      lat,
      lng,
      label: 'Your Search Center',
      sublabel: `${lat.toFixed(4)}, ${lng.toFixed(4)}`,
      tone: 'center',
    },
    ...nearbyProviders.map((provider) => ({
      id: provider.providerId,
      lat: provider.latitude,
      lng: provider.longitude,
      label: provider.displayName,
      sublabel: `${provider.distanceKm.toFixed(2)} km · ${provider.service.currency} ${provider.service.baseRate}`,
      tone: 'provider' as const,
      onClick: () => setDetailProviderId(provider.providerId),
    })),
  ];

  return (
    <main className="mx-auto max-w-7xl space-y-8 px-4 py-6 sm:px-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Customer Dispatch & Live Tracking</h1>
          <p className="text-sm text-slate-600">
            Find verified online providers near your location, create bookings, and track active dispatches.
          </p>
        </div>
      </div>

      {trackingBooking && (
        <LiveTrackingPanel booking={trackingBooking} onClose={() => setTrackingBooking(null)} />
      )}

      {/* Search & Map Discovery */}
      <section aria-labelledby="discovery-heading" className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm">
        <h2 id="discovery-heading" className="flex items-center gap-2 text-lg font-bold text-slate-900">
          <Compass className="h-5 w-5 text-brand-600" aria-hidden="true" />
          <span>Nearby Service Discovery</span>
        </h2>

        <form onSubmit={handleSearchSubmit} className="mt-4 grid gap-4 sm:grid-cols-2 lg:grid-cols-5">
          <div>
            <label htmlFor="category-select" className="block text-xs font-semibold uppercase tracking-wide text-slate-600">
              Service Category
            </label>
            <select
              id="category-select"
              value={selectedCategoryId}
              onChange={(e) => setSelectedCategoryId(e.target.value)}
              className="mt-1 block w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm focus:border-brand-600 focus:outline-none"
            >
              {categoriesQuery.isLoading && <option value="">Loading categories...</option>}
              {categoriesQuery.data?.map((cat) => (
                <option key={cat.id} value={cat.id}>
                  {cat.name}
                </option>
              ))}
            </select>
          </div>

          <div>
            <label htmlFor="search-lat" className="block text-xs font-semibold uppercase tracking-wide text-slate-600">
              Latitude
            </label>
            <input
              id="search-lat"
              type="number"
              step="0.0001"
              min={-90}
              max={90}
              value={lat}
              onChange={(e) => setLat(Number(e.target.value))}
              className="mt-1 block w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-brand-600 focus:outline-none"
            />
          </div>

          <div>
            <label htmlFor="search-lng" className="block text-xs font-semibold uppercase tracking-wide text-slate-600">
              Longitude
            </label>
            <input
              id="search-lng"
              type="number"
              step="0.0001"
              min={-180}
              max={180}
              value={lng}
              onChange={(e) => setLng(Number(e.target.value))}
              className="mt-1 block w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-brand-600 focus:outline-none"
            />
          </div>

          <div>
            <label htmlFor="search-radius" className="block text-xs font-semibold uppercase tracking-wide text-slate-600">
              Radius ({radiusKm} km)
            </label>
            <input
              id="search-radius"
              type="range"
              min={1}
              max={25}
              step={1}
              value={radiusKm}
              onChange={(e) => setRadiusKm(Number(e.target.value))}
              className="mt-3 w-full accent-brand-600"
            />
          </div>

          <div className="flex items-end gap-2">
            <button
              type="button"
              onClick={handleUseMyLocation}
              className="inline-flex items-center justify-center gap-1.5 rounded-lg border border-slate-300 px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
            >
              <Navigation className="h-4 w-4" aria-hidden="true" />
              <span>GPS</span>
            </button>
            <button
              type="submit"
              disabled={!selectedCategoryId || nearbyQuery.isFetching}
              className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-lg bg-brand-600 px-4 py-2 text-sm font-semibold text-white hover:bg-brand-700 disabled:opacity-60"
            >
              <Search className="h-4 w-4" aria-hidden="true" />
              <span>{nearbyQuery.isFetching ? 'Searching...' : 'Search'}</span>
            </button>
          </div>
        </form>

        {geoNotice && <p className="mt-2 text-xs text-amber-700">{geoNotice}</p>}
        <ErrorAlert error={categoriesQuery.error || nearbyQuery.error} className="mt-4" />

        <div className="mt-5 grid gap-5 lg:grid-cols-12">
          <div className="lg:col-span-7">
            <LeafletMap
              center={[lat, lng]}
              radiusKm={radiusKm}
              markers={mapMarkers}
              onMapClick={(clickedLat, clickedLng) => {
                setLat(clickedLat);
                setLng(clickedLng);
              }}
              ariaLabel="Nearby providers map"
            />
            <p className="mt-1.5 text-xs text-slate-500">
              Tip: Click anywhere on the map to reposition your search center, then press Search.
            </p>
          </div>

          <div className="space-y-3 lg:col-span-5">
            <h3 className="text-sm font-semibold text-slate-700">
              {searchTriggered
                ? `Available Providers (${nearbyProviders.length})`
                : 'Select a category and click Search to find nearby providers'}
            </h3>

            {nearbyQuery.isFetching && (
              <div className="rounded-xl border border-slate-200 p-4 text-sm text-slate-500">
                Searching nearby online providers...
              </div>
            )}

            {searchTriggered && !nearbyQuery.isFetching && nearbyProviders.length === 0 && (
              <div className="rounded-xl border border-dashed border-slate-300 p-6 text-center text-sm text-slate-500">
                No verified online providers found within {radiusKm} km for this category.
              </div>
            )}

            <div className="max-h-80 space-y-3 overflow-y-auto pr-1">
              {nearbyProviders.map((provider) => (
                <article
                  key={provider.providerId}
                  className="rounded-xl border border-slate-200 p-4 transition hover:border-brand-300"
                >
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <h4 className="font-semibold text-slate-900">{provider.displayName}</h4>
                      <p className="mt-0.5 flex items-center gap-2 text-xs text-slate-600">
                        <span className="inline-flex items-center gap-0.5 font-medium text-amber-600">
                          <Star className="h-3.5 w-3.5 fill-current" aria-hidden="true" />
                          {provider.ratingAvg.toFixed(2)} ({provider.ratingCount})
                        </span>
                        <span>·</span>
                        <span>{provider.distanceKm.toFixed(2)} km away</span>
                      </p>
                    </div>
                    <span className="rounded-md bg-slate-100 px-2 py-1 text-xs font-bold text-slate-800">
                      {provider.service.currency} {provider.service.baseRate.toFixed(2)}
                    </span>
                  </div>

                  {provider.bio && (
                    <p className="mt-2 line-clamp-2 text-xs text-slate-600">{provider.bio}</p>
                  )}

                  <div className="mt-3 flex flex-wrap gap-2">
                    <button
                      type="button"
                      onClick={() => setDetailProviderId(provider.providerId)}
                      className="rounded-lg border border-slate-300 px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
                    >
                      View Details
                    </button>
                    <button
                      type="button"
                      onClick={() => {
                        setBookingTarget(provider);
                        setBookingFormError(null);
                        setIdempotencyKey(generateUuid());
                      }}
                      className="rounded-lg bg-brand-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-brand-700"
                    >
                      Book Provider
                    </button>
                  </div>
                </article>
              ))}
            </div>
          </div>
        </div>
      </section>

      {/* Customer Booking History */}
      <section aria-labelledby="customer-bookings-heading" className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h2 id="customer-bookings-heading" className="flex items-center gap-2 text-lg font-bold text-slate-900">
            <History className="h-5 w-5 text-brand-600" aria-hidden="true" />
            <span>My Bookings</span>
          </h2>

          <div className="flex items-center gap-2">
            <label htmlFor="customer-booking-filter" className="text-xs font-semibold text-slate-600">
              Filter:
            </label>
            <select
              id="customer-booking-filter"
              value={statusFilter}
              onChange={(e) => setStatusFilter(e.target.value as BookingStatus | 'ALL')}
              className="rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs font-medium text-slate-700"
            >
              <option value="ALL">All statuses</option>
              <option value="REQUESTED">Requested</option>
              <option value="ACCEPTED">Accepted</option>
              <option value="PROVIDER_EN_ROUTE">En Route</option>
              <option value="IN_PROGRESS">In Progress</option>
              <option value="COMPLETED">Completed</option>
              <option value="CANCELLED">Cancelled</option>
              <option value="REJECTED">Rejected</option>
            </select>
          </div>
        </div>

        <ErrorAlert error={bookingsQuery.error || cancelBookingMutation.error} className="mt-4" />

        {bookingsQuery.isLoading && (
          <p className="mt-4 text-sm text-slate-500">Loading your bookings...</p>
        )}

        {bookingsQuery.data && bookingsQuery.data.items.length === 0 && (
          <div className="mt-4 rounded-xl border border-dashed border-slate-300 p-6 text-center text-sm text-slate-500">
            No bookings found. Search for a nearby provider above to create your first booking.
          </div>
        )}

        {bookingsQuery.data && bookingsQuery.data.items.length > 0 && (
          <div className="mt-4 space-y-3">
            {bookingsQuery.data.items.map((booking) => (
              <div
                key={booking.id}
                className="flex flex-col justify-between gap-4 rounded-xl border border-slate-200 p-4 sm:flex-row sm:items-center"
              >
                <div className="space-y-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="text-xs font-semibold text-slate-500">{booking.referenceCode}</span>
                    <StatusBadge status={booking.status} />
                  </div>
                  <h3 className="font-semibold text-slate-900">
                    {booking.categoryName} · {booking.providerDisplayName}
                  </h3>
                  <p className="flex items-center gap-1 text-xs text-slate-600">
                    <MapPin className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                    <span>{booking.serviceAddress}</span>
                    <span>·</span>
                    <span className="font-semibold">
                      {booking.currency} {booking.quotedAmount.toFixed(2)}
                    </span>
                  </p>
                  {booking.scheduledAt && (
                    <p className="flex items-center gap-1 text-xs text-slate-500">
                      <Calendar className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>Scheduled: {new Date(booking.scheduledAt).toLocaleString()}</span>
                    </p>
                  )}
                </div>

                <div className="flex flex-wrap items-center gap-2">
                  <button
                    type="button"
                    onClick={() => setTimelineBooking(booking)}
                    className="rounded-lg border border-slate-300 px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
                  >
                    Timeline
                  </button>

                  {TRACKABLE_BOOKING_STATUSES.has(booking.status) && (
                    <button
                      type="button"
                      onClick={() => setTrackingBooking(booking)}
                      className="rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-emerald-700"
                    >
                      Live Track
                    </button>
                  )}

                  {CANCELLABLE_STATUSES.has(booking.status) && (
                    <button
                      type="button"
                      onClick={() => setCancellingId(booking.id)}
                      className="rounded-lg border border-rose-200 bg-rose-50 px-3 py-1.5 text-xs font-semibold text-rose-700 hover:bg-rose-100"
                    >
                      Cancel
                    </button>
                  )}
                </div>
              </div>
            ))}
          </div>
        )}
      </section>

      {/* Provider Public Profile Modal */}
      {detailProviderId && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4"
          role="dialog"
          aria-modal="true"
          aria-labelledby="provider-detail-title"
        >
          <div className="w-full max-w-md rounded-2xl bg-white p-6 shadow-xl">
            <div className="flex items-start justify-between border-b border-slate-100 pb-3">
              <h2 id="provider-detail-title" className="text-lg font-bold text-slate-900">
                Provider Details
              </h2>
              <button
                type="button"
                onClick={() => setDetailProviderId(null)}
                aria-label="Close provider details"
                className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            {providerDetailQuery.isLoading && <p className="mt-4 text-sm text-slate-500">Loading profile...</p>}
            {providerDetailQuery.error && <ErrorAlert error={providerDetailQuery.error} className="mt-4" />}
            {providerDetailQuery.data && (
              <div className="mt-4 space-y-3 text-sm">
                <div className="flex items-center justify-between">
                  <span className="text-base font-bold text-slate-900">{providerDetailQuery.data.displayName}</span>
                  <StatusBadge status={providerDetailQuery.data.availabilityStatus} />
                </div>
                <p className="text-slate-600">{providerDetailQuery.data.bio || 'No bio provided.'}</p>
                <p className="text-xs text-slate-500">
                  Service radius: {providerDetailQuery.data.serviceRadiusKm} km · Rating:{' '}
                  {providerDetailQuery.data.ratingAvg.toFixed(2)} ({providerDetailQuery.data.ratingCount} reviews)
                </p>
                <div>
                  <h3 className="text-xs font-semibold uppercase tracking-wide text-slate-500">Offered Services</h3>
                  <ul className="mt-2 space-y-1.5">
                    {providerDetailQuery.data.services.map((svc) => (
                      <li key={svc.id} className="flex items-center justify-between rounded-lg bg-slate-50 px-3 py-2">
                        <span className="font-medium text-slate-800">{svc.categoryName}</span>
                        <span className="font-semibold text-slate-900">
                          {svc.currency} {svc.baseRate.toFixed(2)}
                        </span>
                      </li>
                    ))}
                  </ul>
                </div>
              </div>
            )}
          </div>
        </div>
      )}

      {/* Create Booking Modal */}
      {bookingTarget && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4"
          role="dialog"
          aria-modal="true"
          aria-labelledby="create-booking-title"
        >
          <div className="w-full max-w-md rounded-2xl bg-white p-6 shadow-xl">
            <div className="flex items-start justify-between border-b border-slate-100 pb-3">
              <div>
                <h2 id="create-booking-title" className="text-lg font-bold text-slate-900">
                  Book {bookingTarget.displayName}
                </h2>
                <p className="text-xs text-slate-600">
                  {bookingTarget.service.categoryName} · {bookingTarget.service.currency}{' '}
                  {bookingTarget.service.baseRate.toFixed(2)}
                </p>
              </div>
              <button
                type="button"
                onClick={() => setBookingTarget(null)}
                aria-label="Close booking form"
                className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            <ErrorAlert error={bookingFormError || createBookingMutation.error} className="mt-4" />

            <form onSubmit={handleCreateBookingSubmit} className="mt-4 space-y-4">
              <div>
                <label htmlFor="booking-address" className="block text-sm font-medium text-slate-700">
                  Service Address
                </label>
                <input
                  id="booking-address"
                  type="text"
                  required
                  value={serviceAddress}
                  onChange={(e) => setServiceAddress(e.target.value)}
                  placeholder="12 MG Road, Bengaluru"
                  className="mt-1 block w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-brand-600 focus:outline-none"
                />
              </div>

              <div>
                <label htmlFor="booking-scheduled" className="block text-sm font-medium text-slate-700">
                  Scheduled Time (optional — leave blank for immediate)
                </label>
                <input
                  id="booking-scheduled"
                  type="datetime-local"
                  value={scheduledLocal}
                  onChange={(e) => setScheduledLocal(e.target.value)}
                  className="mt-1 block w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-brand-600 focus:outline-none"
                />
              </div>

              <div>
                <label htmlFor="booking-notes" className="block text-sm font-medium text-slate-700">
                  Notes (optional)
                </label>
                <textarea
                  id="booking-notes"
                  rows={3}
                  value={customerNotes}
                  onChange={(e) => setCustomerNotes(e.target.value)}
                  placeholder="Describe the issue or entry instructions"
                  className="mt-1 block w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-brand-600 focus:outline-none"
                />
              </div>

              <div className="flex justify-end gap-2 pt-2">
                <button
                  type="button"
                  onClick={() => setBookingTarget(null)}
                  className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={createBookingMutation.isPending}
                  className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-semibold text-white hover:bg-brand-700 disabled:opacity-60"
                >
                  {createBookingMutation.isPending ? 'Submitting...' : 'Confirm Booking'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Cancel Booking Confirmation Modal */}
      {cancellingId && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4"
          role="dialog"
          aria-modal="true"
          aria-labelledby="cancel-booking-title"
        >
          <div className="w-full max-w-sm rounded-2xl bg-white p-6 shadow-xl">
            <h2 id="cancel-booking-title" className="text-lg font-bold text-slate-900">
              Cancel Booking
            </h2>
            <p className="mt-1 text-sm text-slate-600">Optionally provide a reason for cancelling this booking.</p>

            <div className="mt-4">
              <label htmlFor="cancel-reason" className="block text-sm font-medium text-slate-700">
                Reason
              </label>
              <input
                id="cancel-reason"
                type="text"
                value={cancelReason}
                onChange={(e) => setCancelReason(e.target.value)}
                placeholder="Changed plans"
                className="mt-1 block w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-brand-600 focus:outline-none"
              />
            </div>

            <div className="mt-5 flex justify-end gap-2">
              <button
                type="button"
                onClick={() => {
                  setCancellingId(null);
                  setCancelReason('');
                }}
                className="rounded-lg border border-slate-300 px-3 py-1.5 text-sm font-medium text-slate-700"
              >
                Keep Booking
              </button>
              <button
                type="button"
                disabled={cancelBookingMutation.isPending}
                onClick={() =>
                  cancelBookingMutation.mutate({
                    bookingId: cancellingId,
                    reason: cancelReason.trim() || undefined,
                  })
                }
                className="rounded-lg bg-rose-600 px-3 py-1.5 text-sm font-semibold text-white hover:bg-rose-700 disabled:opacity-60"
              >
                {cancelBookingMutation.isPending ? 'Cancelling...' : 'Confirm Cancel'}
              </button>
            </div>
          </div>
        </div>
      )}

      {timelineBooking && (
        <BookingTimelineModal booking={timelineBooking} onClose={() => setTimelineBooking(null)} />
      )}
    </main>
  );
}
