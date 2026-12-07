import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Check, LocateFixed, Plus, Power, Radio, Trash2, X } from 'lucide-react';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { bookingsApi } from '../api/bookings';
import { ApiError } from '../api/client';
import { providersApi } from '../api/providers';
import { BookingTimelineModal } from '../components/BookingTimelineModal';
import { ErrorAlert } from '../components/ErrorAlert';
import { StatusBadge } from '../components/StatusBadge';
import type {
  AvailabilityStatus,
  BookingResponse,
  LocationUpdateResponse,
  ProviderServiceOfferInput,
} from '../types/api';

export function ProviderDashboardPage() {
  const queryClient = useQueryClient();

  const [displayName, setDisplayName] = useState('');
  const [bio, setBio] = useState('');
  const [serviceRadiusKm, setServiceRadiusKm] = useState(10);
  const [offers, setOffers] = useState<ProviderServiceOfferInput[]>([]);
  const [profileFormError, setProfileFormError] = useState<string | null>(null);

  const [locLat, setLocLat] = useState(12.9716);
  const [locLng, setLocLng] = useState(77.5946);
  const [locAccuracy, setLocAccuracy] = useState<string>('10');
  const [autoShareGps, setAutoShareGps] = useState(false);
  const [lastLocResult, setLastLocResult] = useState<LocationUpdateResponse | null>(null);
  const [gpsError, setGpsError] = useState<string | null>(null);

  const [rejectingId, setRejectingId] = useState<string | null>(null);
  const [rejectReason, setRejectReason] = useState('');
  const [timelineBooking, setTimelineBooking] = useState<BookingResponse | null>(null);

  const watchIdRef = useRef<number | null>(null);

  const categoriesQuery = useQuery({
    queryKey: ['categories'],
    queryFn: () => providersApi.listCategories(),
  });

  const profileQuery = useQuery({
    queryKey: ['provider-me-profile'],
    queryFn: () => providersApi.getMyProfile(),
    retry: (failureCount, err) => {
      if (err instanceof ApiError && err.status === 404) {
        return false;
      }
      return failureCount < 2;
    },
  });

  const isMissingProfile =
    profileQuery.error instanceof ApiError && profileQuery.error.status === 404;
  const profile = profileQuery.data;

  useEffect(() => {
    if (profile) {
      setDisplayName(profile.displayName);
      setBio(profile.bio || '');
      setServiceRadiusKm(profile.serviceRadiusKm);
      setOffers(
        profile.services.map((s) => ({
          categoryId: s.categoryId,
          baseRate: s.baseRate,
          currency: s.currency,
        }))
      );
      if (profile.activeLatitude !== null && profile.activeLongitude !== null) {
        setLocLat(profile.activeLatitude);
        setLocLng(profile.activeLongitude);
      }
    } else if (isMissingProfile && offers.length === 0 && categoriesQuery.data?.length) {
      setOffers([
        {
          categoryId: categoriesQuery.data[0].id,
          baseRate: categoriesQuery.data[0].basePriceHint ?? 300,
          currency: categoriesQuery.data[0].currency || 'INR',
        },
      ]);
    }
  }, [profile, isMissingProfile, categoriesQuery.data, offers.length]);

  const incomingQuery = useQuery({
    queryKey: ['bookings', 'incoming'],
    queryFn: () => bookingsApi.listIncoming(0, 20),
    enabled: Boolean(profile),
  });

  const historyQuery = useQuery({
    queryKey: ['bookings', 'provider'],
    queryFn: () => bookingsApi.list({ page: 0, size: 25 }),
    enabled: Boolean(profile),
  });

  const upsertProfileMutation = useMutation({
    mutationFn: () => {
      const payload = {
        displayName: displayName.trim(),
        bio: bio.trim() || undefined,
        serviceRadiusKm,
        services: offers,
      };
      return profile ? providersApi.updateMyProfile(payload) : providersApi.createProfile(payload);
    },
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['provider-me-profile'] });
    },
  });

  const availabilityMutation = useMutation({
    mutationFn: (nextStatus: AvailabilityStatus) =>
      providersApi.updateAvailability({
        availabilityStatus: nextStatus,
        latitude: locLat,
        longitude: locLng,
      }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['provider-me-profile'] });
    },
  });

  const locationMutation = useMutation({
    mutationFn: (coords: { lat: number; lng: number; accuracy?: number }) =>
      providersApi.updateLocation({
        latitude: coords.lat,
        longitude: coords.lng,
        accuracy: coords.accuracy,
        recordedAt: new Date().toISOString(),
      }),
    onSuccess: (res) => {
      setLastLocResult(res);
      setGpsError(null);
    },
  });

  const acceptMutation = useMutation({
    mutationFn: (bookingId: string) => bookingsApi.accept(bookingId),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['bookings'] });
    },
  });

  const rejectMutation = useMutation({
    mutationFn: ({ bookingId, reason }: { bookingId: string; reason?: string }) =>
      bookingsApi.reject(bookingId, reason),
    onSuccess: () => {
      setRejectingId(null);
      setRejectReason('');
      void queryClient.invalidateQueries({ queryKey: ['bookings'] });
    },
  });

  const statusMutation = useMutation({
    mutationFn: ({
      bookingId,
      status,
    }: {
      bookingId: string;
      status: 'PROVIDER_EN_ROUTE' | 'IN_PROGRESS' | 'COMPLETED';
    }) => bookingsApi.updateStatus(bookingId, status),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['bookings'] });
    },
  });

  useEffect(() => {
    if (!autoShareGps) {
      if (watchIdRef.current !== null && navigator.geolocation) {
        navigator.geolocation.clearWatch(watchIdRef.current);
        watchIdRef.current = null;
      }
      return;
    }

    if (!navigator.geolocation) {
      setGpsError('Browser geolocation is unavailable.');
      setAutoShareGps(false);
      return;
    }

    watchIdRef.current = navigator.geolocation.watchPosition(
      (pos) => {
        const nextLat = Number(pos.coords.latitude.toFixed(6));
        const nextLng = Number(pos.coords.longitude.toFixed(6));
        setLocLat(nextLat);
        setLocLng(nextLng);
        locationMutation.mutate({
          lat: nextLat,
          lng: nextLng,
          accuracy: pos.coords.accuracy ? Number(pos.coords.accuracy.toFixed(1)) : undefined,
        });
      },
      () => {
        setGpsError('GPS watch permission denied or unavailable.');
        setAutoShareGps(false);
      },
      { enableHighAccuracy: true, maximumAge: 5000 }
    );

    return () => {
      if (watchIdRef.current !== null && navigator.geolocation) {
        navigator.geolocation.clearWatch(watchIdRef.current);
        watchIdRef.current = null;
      }
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [autoShareGps]);

  const handleProfileSubmit = (e: FormEvent) => {
    e.preventDefault();
    setProfileFormError(null);
    if (displayName.trim().length < 2) {
      setProfileFormError('Display name must be at least 2 characters.');
      return;
    }
    if (serviceRadiusKm < 1 || serviceRadiusKm > 100) {
      setProfileFormError('Service radius must be between 1 and 100 km.');
      return;
    }
    if (offers.length === 0) {
      setProfileFormError('Select at least one service category.');
      return;
    }
    upsertProfileMutation.mutate();
  };

  const handleManualLocationSubmit = (e: FormEvent) => {
    e.preventDefault();
    setGpsError(null);
    const parsedAccuracy = locAccuracy.trim() ? Number(locAccuracy) : undefined;
    locationMutation.mutate({
      lat: locLat,
      lng: locLng,
      accuracy: parsedAccuracy,
    });
  };

  const addServiceRow = () => {
    const categories = categoriesQuery.data || [];
    if (categories.length === 0) {
      return;
    }
    const unused = categories.find((c) => !offers.some((o) => o.categoryId === c.id)) || categories[0];
    setOffers((prev) => [
      ...prev,
      {
        categoryId: unused.id,
        baseRate: unused.basePriceHint ?? 300,
        currency: unused.currency || 'INR',
      },
    ]);
  };

  return (
    <main className="mx-auto max-w-7xl space-y-8 px-4 py-6 sm:px-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Provider Dispatch Console</h1>
          <p className="text-sm text-slate-600">
            Manage your service profile, availability, live GPS sharing, and active customer bookings.
          </p>
        </div>

        {profile && (
          <div className="flex flex-wrap items-center gap-2">
            <StatusBadge status={profile.verificationStatus} />
            <StatusBadge status={profile.availabilityStatus} />
          </div>
        )}
      </div>

      {profileQuery.isLoading && (
        <div className="rounded-xl border border-slate-200 bg-white p-6 text-sm text-slate-500">
          Loading provider profile...
        </div>
      )}

      {profileQuery.error && !isMissingProfile && <ErrorAlert error={profileQuery.error} />}

      {/* Availability & Location Controls */}
      {profile && (
        <div className="grid gap-6 lg:grid-cols-2">
          <section aria-labelledby="availability-heading" className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm">
            <h2 id="availability-heading" className="flex items-center gap-2 text-lg font-bold text-slate-900">
              <Power className="h-5 w-5 text-brand-600" aria-hidden="true" />
              <span>Availability Controls</span>
            </h2>
            <p className="mt-1 text-xs text-slate-600">
              {profile.verificationStatus === 'VERIFIED'
                ? 'Switch ONLINE to appear in nearby customer search.'
                : 'Your profile is pending admin verification before you can go ONLINE.'}
            </p>

            <ErrorAlert error={availabilityMutation.error} className="mt-3" />

            <div className="mt-4 flex flex-wrap gap-2">
              {(['ONLINE', 'BUSY', 'OFFLINE'] as const).map((statusOption) => (
                <button
                  key={statusOption}
                  type="button"
                  disabled={availabilityMutation.isPending}
                  onClick={() => availabilityMutation.mutate(statusOption)}
                  className={`rounded-lg border px-4 py-2 text-sm font-semibold transition ${
                    profile.availabilityStatus === statusOption
                      ? 'border-brand-600 bg-brand-600 text-white'
                      : 'border-slate-300 bg-white text-slate-700 hover:bg-slate-50'
                  }`}
                >
                  Go {statusOption}
                </button>
              ))}
            </div>
          </section>

          <section aria-labelledby="location-sharing-heading" className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm">
            <div className="flex items-center justify-between gap-2">
              <h2 id="location-sharing-heading" className="flex items-center gap-2 text-lg font-bold text-slate-900">
                <LocateFixed className="h-5 w-5 text-brand-600" aria-hidden="true" />
                <span>Live GPS Location Sharing</span>
              </h2>

              <button
                type="button"
                aria-pressed={autoShareGps}
                onClick={() => setAutoShareGps((v) => !v)}
                className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                  autoShareGps
                    ? 'bg-emerald-600 text-white hover:bg-emerald-700'
                    : 'border border-slate-300 text-slate-700 hover:bg-slate-50'
                }`}
              >
                <Radio className="h-3.5 w-3.5" aria-hidden="true" />
                <span>{autoShareGps ? 'Auto-GPS Active' : 'Start Auto-GPS'}</span>
              </button>
            </div>

            <ErrorAlert error={gpsError || locationMutation.error} className="mt-3" />

            <form onSubmit={handleManualLocationSubmit} className="mt-4 grid gap-3 sm:grid-cols-4">
              <div>
                <label htmlFor="prov-lat" className="block text-xs font-semibold text-slate-600">
                  Latitude
                </label>
                <input
                  id="prov-lat"
                  type="number"
                  step="0.0001"
                  min={-90}
                  max={90}
                  value={locLat}
                  onChange={(e) => setLocLat(Number(e.target.value))}
                  className="mt-1 block w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-sm"
                />
              </div>

              <div>
                <label htmlFor="prov-lng" className="block text-xs font-semibold text-slate-600">
                  Longitude
                </label>
                <input
                  id="prov-lng"
                  type="number"
                  step="0.0001"
                  min={-180}
                  max={180}
                  value={locLng}
                  onChange={(e) => setLocLng(Number(e.target.value))}
                  className="mt-1 block w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-sm"
                />
              </div>

              <div>
                <label htmlFor="prov-acc" className="block text-xs font-semibold text-slate-600">
                  Accuracy (m)
                </label>
                <input
                  id="prov-acc"
                  type="number"
                  min={0}
                  max={5000}
                  value={locAccuracy}
                  onChange={(e) => setLocAccuracy(e.target.value)}
                  className="mt-1 block w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-sm"
                />
              </div>

              <div className="flex items-end">
                <button
                  type="submit"
                  disabled={locationMutation.isPending}
                  className="w-full rounded-lg bg-brand-600 px-3 py-2 text-xs font-semibold text-white hover:bg-brand-700 disabled:opacity-60"
                >
                  {locationMutation.isPending ? 'Sending...' : 'Send Ping'}
                </button>
              </div>
            </form>

            {lastLocResult && (
              <p className="mt-3 text-xs text-emerald-700">
                Location updated ({lastLocResult.geohash}) at{' '}
                {new Date(lastLocResult.recordedAt).toLocaleTimeString()} · Active tracking broadcasts:{' '}
                {lastLocResult.broadcastBookingIds.length}
              </p>
            )}
          </section>
        </div>
      )}

      {/* Incoming Requests & Active Bookings */}
      {profile && (
        <div className="grid gap-6 lg:grid-cols-2">
          <section aria-labelledby="incoming-bookings-heading" className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm">
            <h2 id="incoming-bookings-heading" className="text-lg font-bold text-slate-900">
              Incoming Requests
            </h2>

            <ErrorAlert error={incomingQuery.error || acceptMutation.error || rejectMutation.error} className="mt-3" />

            {incomingQuery.isLoading && <p className="mt-4 text-sm text-slate-500">Loading incoming requests...</p>}
            {incomingQuery.data && incomingQuery.data.items.length === 0 && (
              <div className="mt-4 rounded-xl border border-dashed border-slate-300 p-6 text-center text-sm text-slate-500">
                No pending booking requests right now.
              </div>
            )}

            <div className="mt-4 space-y-3">
              {incomingQuery.data?.items.map((booking) => (
                <div key={booking.id} className="rounded-xl border border-slate-200 p-4">
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-xs font-semibold text-slate-500">{booking.referenceCode}</span>
                    <StatusBadge status={booking.status} />
                  </div>
                  <p className="mt-1 font-semibold text-slate-900">
                    {booking.categoryName} · {booking.currency} {booking.quotedAmount.toFixed(2)}
                  </p>
                  <p className="mt-0.5 text-xs text-slate-600">{booking.serviceAddress}</p>
                  {booking.customerNotes && (
                    <p className="mt-1 text-xs text-slate-500">Notes: {booking.customerNotes}</p>
                  )}

                  <div className="mt-3 flex flex-wrap gap-2">
                    <button
                      type="button"
                      disabled={acceptMutation.isPending}
                      onClick={() => acceptMutation.mutate(booking.id)}
                      className="inline-flex items-center gap-1 rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-emerald-700"
                    >
                      <Check className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>Accept</span>
                    </button>
                    <button
                      type="button"
                      onClick={() => setRejectingId(booking.id)}
                      className="inline-flex items-center gap-1 rounded-lg border border-rose-200 bg-rose-50 px-3 py-1.5 text-xs font-semibold text-rose-700 hover:bg-rose-100"
                    >
                      <X className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>Reject</span>
                    </button>
                  </div>
                </div>
              ))}
            </div>
          </section>

          <section aria-labelledby="provider-history-heading" className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm">
            <h2 id="provider-history-heading" className="text-lg font-bold text-slate-900">
              All Assigned Bookings
            </h2>

            <ErrorAlert error={historyQuery.error || statusMutation.error} className="mt-3" />

            {historyQuery.isLoading && <p className="mt-4 text-sm text-slate-500">Loading assigned bookings...</p>}
            {historyQuery.data && historyQuery.data.items.length === 0 && (
              <div className="mt-4 rounded-xl border border-dashed border-slate-300 p-6 text-center text-sm text-slate-500">
                No bookings assigned yet.
              </div>
            )}

            <div className="mt-4 space-y-3">
              {historyQuery.data?.items.map((booking) => (
                <div key={booking.id} className="rounded-xl border border-slate-200 p-4">
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-xs font-semibold text-slate-500">{booking.referenceCode}</span>
                    <StatusBadge status={booking.status} />
                  </div>
                  <p className="mt-1 font-semibold text-slate-900">
                    {booking.categoryName} · {booking.currency} {booking.quotedAmount.toFixed(2)}
                  </p>
                  <p className="mt-0.5 text-xs text-slate-600">{booking.serviceAddress}</p>

                  <div className="mt-3 flex flex-wrap gap-2">
                    <button
                      type="button"
                      onClick={() => setTimelineBooking(booking)}
                      className="rounded-lg border border-slate-300 px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
                    >
                      Timeline
                    </button>

                    {booking.status === 'ACCEPTED' && (
                      <>
                        <button
                          type="button"
                          onClick={() => statusMutation.mutate({ bookingId: booking.id, status: 'PROVIDER_EN_ROUTE' })}
                          className="rounded-lg bg-indigo-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-indigo-700"
                        >
                          Mark En Route
                        </button>
                        <button
                          type="button"
                          onClick={() => statusMutation.mutate({ bookingId: booking.id, status: 'IN_PROGRESS' })}
                          className="rounded-lg bg-brand-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-brand-700"
                        >
                          Start Job
                        </button>
                      </>
                    )}

                    {booking.status === 'PROVIDER_EN_ROUTE' && (
                      <button
                        type="button"
                        onClick={() => statusMutation.mutate({ bookingId: booking.id, status: 'IN_PROGRESS' })}
                        className="rounded-lg bg-brand-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-brand-700"
                      >
                        Start Job
                      </button>
                    )}

                    {booking.status === 'IN_PROGRESS' && (
                      <button
                        type="button"
                        onClick={() => statusMutation.mutate({ bookingId: booking.id, status: 'COMPLETED' })}
                        className="rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-emerald-700"
                      >
                        Complete Job
                      </button>
                    )}
                  </div>
                </div>
              ))}
            </div>
          </section>
        </div>
      )}

      {/* Provider Profile Form */}
      <section aria-labelledby="provider-profile-heading" className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm">
        <h2 id="provider-profile-heading" className="text-lg font-bold text-slate-900">
          {profile ? 'Provider Profile & Offered Services' : 'Complete Provider Onboarding'}
        </h2>

        <ErrorAlert error={profileFormError || upsertProfileMutation.error} className="mt-3" />

        <form onSubmit={handleProfileSubmit} className="mt-4 space-y-4">
          <div className="grid gap-4 sm:grid-cols-2">
            <div>
              <label htmlFor="provider-display-name" className="block text-sm font-medium text-slate-700">
                Business / Display Name
              </label>
              <input
                id="provider-display-name"
                type="text"
                required
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                placeholder="QuickFix Electricals"
                className="mt-1 block w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </div>

            <div>
              <label htmlFor="provider-radius" className="block text-sm font-medium text-slate-700">
                Service Radius (km)
              </label>
              <input
                id="provider-radius"
                type="number"
                min={1}
                max={100}
                step={0.5}
                value={serviceRadiusKm}
                onChange={(e) => setServiceRadiusKm(Number(e.target.value))}
                className="mt-1 block w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </div>
          </div>

          <div>
            <label htmlFor="provider-bio" className="block text-sm font-medium text-slate-700">
              Bio
            </label>
            <textarea
              id="provider-bio"
              rows={2}
              value={bio}
              onChange={(e) => setBio(e.target.value)}
              placeholder="Licensed residential electrician with 8 years of experience."
              className="mt-1 block w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
            />
          </div>

          <div className="space-y-2">
            <div className="flex items-center justify-between">
              <span className="text-sm font-medium text-slate-700">Offered Categories & Rates</span>
              <button
                type="button"
                onClick={addServiceRow}
                className="inline-flex items-center gap-1 rounded-lg border border-slate-300 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50"
              >
                <Plus className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Add Service</span>
              </button>
            </div>

            {offers.map((offer, idx) => (
              <div key={`${offer.categoryId}-${idx}`} className="grid gap-2 rounded-xl border border-slate-200 p-3 sm:grid-cols-4">
                <select
                  aria-label={`Service category ${idx + 1}`}
                  value={offer.categoryId}
                  onChange={(e) =>
                    setOffers((prev) =>
                      prev.map((item, i) => (i === idx ? { ...item, categoryId: e.target.value } : item))
                    )
                  }
                  className="rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-sm sm:col-span-2"
                >
                  {categoriesQuery.data?.map((cat) => (
                    <option key={cat.id} value={cat.id}>
                      {cat.name}
                    </option>
                  ))}
                </select>

                <input
                  type="number"
                  min={0}
                  step="0.01"
                  aria-label={`Base rate ${idx + 1}`}
                  value={offer.baseRate}
                  onChange={(e) =>
                    setOffers((prev) =>
                      prev.map((item, i) => (i === idx ? { ...item, baseRate: Number(e.target.value) } : item))
                    )
                  }
                  className="rounded-lg border border-slate-300 px-2.5 py-1.5 text-sm"
                />

                <div className="flex items-center gap-2">
                  <input
                    type="text"
                    maxLength={3}
                    aria-label={`Currency ${idx + 1}`}
                    value={offer.currency}
                    onChange={(e) =>
                      setOffers((prev) =>
                        prev.map((item, i) =>
                          i === idx ? { ...item, currency: e.target.value.toUpperCase() } : item
                        )
                      )
                    }
                    className="w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-sm uppercase"
                  />
                  {offers.length > 1 && (
                    <button
                      type="button"
                      aria-label={`Remove service ${idx + 1}`}
                      onClick={() => setOffers((prev) => prev.filter((_, i) => i !== idx))}
                      className="rounded-lg p-1.5 text-rose-600 hover:bg-rose-50"
                    >
                      <Trash2 className="h-4 w-4" />
                    </button>
                  )}
                </div>
              </div>
            ))}
          </div>

          <button
            type="submit"
            disabled={upsertProfileMutation.isPending}
            className="rounded-lg bg-brand-600 px-5 py-2 text-sm font-semibold text-white hover:bg-brand-700 disabled:opacity-60"
          >
            {upsertProfileMutation.isPending
              ? 'Saving...'
              : profile
                ? 'Save Profile Changes'
                : 'Create Provider Profile'}
          </button>
        </form>
      </section>

      {/* Reject Booking Modal */}
      {rejectingId && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4"
          role="dialog"
          aria-modal="true"
          aria-labelledby="reject-booking-title"
        >
          <div className="w-full max-w-sm rounded-2xl bg-white p-6 shadow-xl">
            <h2 id="reject-booking-title" className="text-lg font-bold text-slate-900">
              Reject Booking Request
            </h2>
            <div className="mt-4">
              <label htmlFor="reject-reason" className="block text-sm font-medium text-slate-700">
                Reason (optional)
              </label>
              <input
                id="reject-reason"
                type="text"
                value={rejectReason}
                onChange={(e) => setRejectReason(e.target.value)}
                placeholder="Currently unavailable in that area"
                className="mt-1 block w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </div>

            <div className="mt-5 flex justify-end gap-2">
              <button
                type="button"
                onClick={() => {
                  setRejectingId(null);
                  setRejectReason('');
                }}
                className="rounded-lg border border-slate-300 px-3 py-1.5 text-sm font-medium text-slate-700"
              >
                Back
              </button>
              <button
                type="button"
                disabled={rejectMutation.isPending}
                onClick={() =>
                  rejectMutation.mutate({
                    bookingId: rejectingId,
                    reason: rejectReason.trim() || undefined,
                  })
                }
                className="rounded-lg bg-rose-600 px-3 py-1.5 text-sm font-semibold text-white hover:bg-rose-700"
              >
                Confirm Reject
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
