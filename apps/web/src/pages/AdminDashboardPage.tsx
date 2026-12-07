import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Activity,
  CheckCircle2,
  FolderPlus,
  RefreshCw,
  ShieldAlert,
  Users,
  XCircle,
} from 'lucide-react';
import { useState, type FormEvent } from 'react';
import { adminApi } from '../api/admin';
import { ErrorAlert } from '../components/ErrorAlert';
import { StatusBadge } from '../components/StatusBadge';
import type { UserStatus, VerificationStatus } from '../types/api';

type AdminTab = 'providers' | 'users' | 'categories' | 'bookings' | 'outbox' | 'audit';

export function AdminDashboardPage() {
  const queryClient = useQueryClient();
  const [activeTab, setActiveTab] = useState<AdminTab>('providers');
  const [verificationFilter, setVerificationFilter] = useState<VerificationStatus | 'ALL'>('PENDING');
  const [verifyReason, setVerifyReason] = useState('');

  const [newSlug, setNewSlug] = useState('');
  const [newName, setNewName] = useState('');
  const [newDescription, setNewDescription] = useState('');
  const [newPriceHint, setNewPriceHint] = useState('50');
  const [newCurrency, setNewCurrency] = useState('USD');
  const [categoryError, setCategoryError] = useState<string | null>(null);

  const overviewQuery = useQuery({
    queryKey: ['admin', 'overview'],
    queryFn: () => adminApi.getOverview(),
  });

  const providersQuery = useQuery({
    queryKey: ['admin', 'providers', verificationFilter],
    queryFn: () =>
      adminApi.listProviders({
        verificationStatus: verificationFilter === 'ALL' ? undefined : verificationFilter,
        page: 0,
        size: 30,
      }),
    enabled: activeTab === 'providers',
  });

  const usersQuery = useQuery({
    queryKey: ['admin', 'users'],
    queryFn: () => adminApi.listUsers({ page: 0, size: 30 }),
    enabled: activeTab === 'users',
  });

  const categoriesQuery = useQuery({
    queryKey: ['admin', 'categories'],
    queryFn: () => adminApi.listCategories(),
    enabled: activeTab === 'categories',
  });

  const bookingsQuery = useQuery({
    queryKey: ['admin', 'bookings'],
    queryFn: () => adminApi.listBookings({ page: 0, size: 30 }),
    enabled: activeTab === 'bookings',
  });

  const outboxQuery = useQuery({
    queryKey: ['admin', 'outbox-failed'],
    queryFn: () => adminApi.listFailedOutbox(0, 30),
    enabled: activeTab === 'outbox',
  });

  const auditQuery = useQuery({
    queryKey: ['admin', 'audit-logs'],
    queryFn: () => adminApi.listAuditLogs(0, 30),
    enabled: activeTab === 'audit',
  });

  const verifyMutation = useMutation({
    mutationFn: ({ providerId, status }: { providerId: string; status: VerificationStatus }) =>
      adminApi.updateProviderVerification(providerId, status, verifyReason.trim() || undefined),
    onSuccess: () => {
      setVerifyReason('');
      void queryClient.invalidateQueries({ queryKey: ['admin'] });
    },
  });

  const userStatusMutation = useMutation({
    mutationFn: ({ userId, status }: { userId: string; status: UserStatus }) =>
      adminApi.updateUserStatus(userId, status),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['admin'] });
    },
  });

  const createCategoryMutation = useMutation({
    mutationFn: () =>
      adminApi.createCategory({
        slug: newSlug.trim().toLowerCase(),
        name: newName.trim(),
        description: newDescription.trim() || undefined,
        basePriceHint: newPriceHint.trim() ? Number(newPriceHint) : undefined,
        currency: newCurrency.trim().toUpperCase() || 'USD',
        active: true,
      }),
    onSuccess: () => {
      setNewSlug('');
      setNewName('');
      setNewDescription('');
      setCategoryError(null);
      void queryClient.invalidateQueries({ queryKey: ['admin', 'categories'] });
      void queryClient.invalidateQueries({ queryKey: ['categories'] });
    },
  });

  const toggleCategoryMutation = useMutation({
    mutationFn: ({ categoryId, active }: { categoryId: string; active: boolean }) =>
      adminApi.updateCategory(categoryId, { active }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['admin', 'categories'] });
      void queryClient.invalidateQueries({ queryKey: ['categories'] });
    },
  });

  const retryOutboxMutation = useMutation({
    mutationFn: (eventId: string) => adminApi.retryOutboxEvent(eventId),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['admin'] });
    },
  });

  const handleCreateCategory = (e: FormEvent) => {
    e.preventDefault();
    setCategoryError(null);
    if (!/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(newSlug.trim())) {
      setCategoryError('Slug must be lowercase alphanumeric with hyphens (e.g., home-cleaning).');
      return;
    }
    if (newName.trim().length < 2) {
      setCategoryError('Category name must be at least 2 characters.');
      return;
    }
    createCategoryMutation.mutate();
  };

  const overview = overviewQuery.data;

  return (
    <main className="mx-auto max-w-7xl space-y-6 px-4 py-6 sm:px-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Admin Operations Console</h1>
          <p className="text-sm text-slate-600">
            Verify service providers, govern users and categories, monitor bookings, and inspect outbox health.
          </p>
        </div>
        <button
          type="button"
          onClick={() => void queryClient.invalidateQueries({ queryKey: ['admin'] })}
          className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-50"
        >
          <RefreshCw className="h-4 w-4" aria-hidden="true" />
          <span>Refresh</span>
        </button>
      </div>

      <ErrorAlert error={overviewQuery.error} />

      {overview && (
        <section aria-label="Platform operational KPIs" className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
          <div className="rounded-2xl border border-slate-200 bg-white p-4 shadow-sm">
            <div className="flex items-center justify-between text-xs font-semibold uppercase text-slate-500">
              <span>Total Users</span>
              <Users className="h-4 w-4 text-brand-600" aria-hidden="true" />
            </div>
            <p className="mt-2 text-2xl font-bold text-slate-900">{overview.totalUsers}</p>
            <p className="mt-1 text-xs text-slate-500">
              {overview.customerCount} customers · {overview.providerCount} providers
            </p>
          </div>

          <div className="rounded-2xl border border-slate-200 bg-white p-4 shadow-sm">
            <div className="flex items-center justify-between text-xs font-semibold uppercase text-slate-500">
              <span>Provider Readiness</span>
              <CheckCircle2 className="h-4 w-4 text-emerald-600" aria-hidden="true" />
            </div>
            <p className="mt-2 text-2xl font-bold text-slate-900">
              {overview.verifiedProviders} verified
            </p>
            <p className="mt-1 text-xs text-slate-500">
              {overview.pendingProviders} pending · {overview.onlineVerifiedProviders} online now
            </p>
          </div>

          <div className="rounded-2xl border border-slate-200 bg-white p-4 shadow-sm">
            <div className="flex items-center justify-between text-xs font-semibold uppercase text-slate-500">
              <span>Bookings & Completion</span>
              <Activity className="h-4 w-4 text-indigo-600" aria-hidden="true" />
            </div>
            <p className="mt-2 text-2xl font-bold text-slate-900">{overview.totalBookings}</p>
            <p className="mt-1 text-xs text-slate-500">
              {overview.completionRatePercent}% completed · {overview.cancellationRatePercent}% cancelled
            </p>
          </div>

          <div className="rounded-2xl border border-slate-200 bg-white p-4 shadow-sm">
            <div className="flex items-center justify-between text-xs font-semibold uppercase text-slate-500">
              <span>Kafka Outbox</span>
              <ShieldAlert className="h-4 w-4 text-amber-600" aria-hidden="true" />
            </div>
            <p className="mt-2 text-2xl font-bold text-slate-900">
              {overview.failedOutboxEvents} failed
            </p>
            <p className="mt-1 text-xs text-slate-500">{overview.pendingOutboxEvents} pending/retrying</p>
          </div>
        </section>
      )}

      {/* Navigation Tabs */}
      <div className="flex flex-wrap gap-2 border-b border-slate-200 pb-3" role="tablist">
        {(
          [
            ['providers', 'Providers'],
            ['users', 'Users'],
            ['categories', 'Categories'],
            ['bookings', 'Bookings'],
            ['outbox', 'Failed Outbox'],
            ['audit', 'Audit Logs'],
          ] as const
        ).map(([key, label]) => (
          <button
            key={key}
            type="button"
            role="tab"
            aria-selected={activeTab === key}
            onClick={() => setActiveTab(key)}
            className={`rounded-lg px-3.5 py-2 text-sm font-semibold transition ${
              activeTab === key
                ? 'bg-brand-600 text-white'
                : 'bg-white text-slate-700 hover:bg-slate-100'
            }`}
          >
            {label}
          </button>
        ))}
      </div>

      {/* Providers Tab */}
      {activeTab === 'providers' && (
        <section className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <h2 className="text-lg font-bold text-slate-900">Provider Verification Queue</h2>
            <div className="flex items-center gap-3">
              <input
                type="text"
                value={verifyReason}
                onChange={(e) => setVerifyReason(e.target.value)}
                placeholder="Optional verification/rejection note"
                className="rounded-lg border border-slate-300 px-3 py-1.5 text-xs"
              />
              <select
                aria-label="Filter providers by verification status"
                value={verificationFilter}
                onChange={(e) => setVerificationFilter(e.target.value as VerificationStatus | 'ALL')}
                className="rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs font-medium"
              >
                <option value="PENDING">Pending</option>
                <option value="VERIFIED">Verified</option>
                <option value="REJECTED">Rejected</option>
                <option value="SUSPENDED">Suspended</option>
                <option value="ALL">All</option>
              </select>
            </div>
          </div>

          <ErrorAlert error={providersQuery.error || verifyMutation.error} className="mt-3" />

          {providersQuery.isLoading && (
            <p className="mt-4 text-sm text-slate-500">Loading providers...</p>
          )}
          {providersQuery.data && providersQuery.data.items.length === 0 && (
            <p className="mt-4 text-sm text-slate-500">No providers match this verification filter.</p>
          )}

          <div className="mt-4 space-y-3">
            {providersQuery.data?.items.map((provider) => (
              <div
                key={provider.id}
                className="flex flex-col justify-between gap-3 rounded-xl border border-slate-200 p-4 sm:flex-row sm:items-center"
              >
                <div>
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="font-semibold text-slate-900">{provider.displayName}</span>
                    <StatusBadge status={provider.verificationStatus} />
                    <StatusBadge status={provider.availabilityStatus} />
                  </div>
                  <p className="mt-1 text-xs text-slate-600">
                    Radius: {provider.serviceRadiusKm} km · Services:{' '}
                    {provider.services.map((s) => s.categoryName).join(', ') || 'None'}
                  </p>
                </div>

                <div className="flex flex-wrap gap-2">
                  {provider.verificationStatus !== 'VERIFIED' && (
                    <button
                      type="button"
                      disabled={verifyMutation.isPending}
                      onClick={() =>
                        verifyMutation.mutate({ providerId: provider.id, status: 'VERIFIED' })
                      }
                      className="inline-flex items-center gap-1 rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-emerald-700"
                    >
                      <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>Verify</span>
                    </button>
                  )}
                  {provider.verificationStatus !== 'REJECTED' && (
                    <button
                      type="button"
                      disabled={verifyMutation.isPending}
                      onClick={() =>
                        verifyMutation.mutate({ providerId: provider.id, status: 'REJECTED' })
                      }
                      className="inline-flex items-center gap-1 rounded-lg border border-rose-200 bg-rose-50 px-3 py-1.5 text-xs font-semibold text-rose-700 hover:bg-rose-100"
                    >
                      <XCircle className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>Reject</span>
                    </button>
                  )}
                </div>
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Users Tab */}
      {activeTab === 'users' && (
        <section className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm">
          <h2 className="text-lg font-bold text-slate-900">User Accounts</h2>
          <ErrorAlert error={usersQuery.error || userStatusMutation.error} className="mt-3" />
          {usersQuery.isLoading && (
            <p className="mt-4 text-sm text-slate-500">Loading user accounts...</p>
          )}
          {usersQuery.data && usersQuery.data.items.length === 0 && (
            <p className="mt-4 text-sm text-slate-500">No user accounts found.</p>
          )}
          <div className="mt-4 space-y-2.5">
            {usersQuery.data?.items.map((u) => (
              <div
                key={u.id}
                className="flex flex-col justify-between gap-3 rounded-xl border border-slate-200 p-3.5 sm:flex-row sm:items-center"
              >
                <div>
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="font-semibold text-slate-900">{u.fullName}</span>
                    <StatusBadge status={u.role} />
                    <StatusBadge status={u.status} />
                  </div>
                  <p className="mt-0.5 text-xs text-slate-600">{u.email}</p>
                </div>

                {u.role !== 'ADMIN' && (
                  <div className="flex flex-wrap gap-2">
                    {u.status !== 'ACTIVE' && (
                      <button
                        type="button"
                        onClick={() => userStatusMutation.mutate({ userId: u.id, status: 'ACTIVE' })}
                        className="rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-emerald-700"
                      >
                        Activate
                      </button>
                    )}
                    {u.status !== 'SUSPENDED' && (
                      <button
                        type="button"
                        onClick={() =>
                          userStatusMutation.mutate({ userId: u.id, status: 'SUSPENDED' })
                        }
                        className="rounded-lg border border-rose-200 bg-rose-50 px-3 py-1.5 text-xs font-semibold text-rose-700 hover:bg-rose-100"
                      >
                        Suspend
                      </button>
                    )}
                  </div>
                )}
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Categories Tab */}
      {activeTab === 'categories' && (
        <section className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm space-y-6">
          <div>
            <h2 className="flex items-center gap-2 text-lg font-bold text-slate-900">
              <FolderPlus className="h-5 w-5 text-brand-600" aria-hidden="true" />
              <span>Service Categories</span>
            </h2>
            <ErrorAlert
              error={categoryError || createCategoryMutation.error || toggleCategoryMutation.error}
              className="mt-3"
            />
            <form onSubmit={handleCreateCategory} className="mt-4 grid gap-3 sm:grid-cols-5">
              <input
                type="text"
                placeholder="Slug (e.g. carpentry)"
                value={newSlug}
                onChange={(e) => setNewSlug(e.target.value)}
                className="rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
              <input
                type="text"
                placeholder="Category name"
                value={newName}
                onChange={(e) => setNewName(e.target.value)}
                className="rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
              <input
                type="number"
                min={0}
                step="0.01"
                placeholder="Base price hint"
                value={newPriceHint}
                onChange={(e) => setNewPriceHint(e.target.value)}
                className="rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
              <input
                type="text"
                maxLength={3}
                placeholder="Currency"
                value={newCurrency}
                onChange={(e) => setNewCurrency(e.target.value.toUpperCase())}
                className="rounded-lg border border-slate-300 px-3 py-2 text-sm uppercase"
              />
              <button
                type="submit"
                disabled={createCategoryMutation.isPending}
                className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-semibold text-white hover:bg-brand-700"
              >
                Add Category
              </button>
              <input
                type="text"
                placeholder="Optional description"
                value={newDescription}
                onChange={(e) => setNewDescription(e.target.value)}
                className="rounded-lg border border-slate-300 px-3 py-2 text-sm sm:col-span-5"
              />
            </form>
          </div>

          <div className="space-y-2">
            {categoriesQuery.data?.map((cat) => (
              <div
                key={cat.id}
                className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-200 p-3.5"
              >
                <div>
                  <p className="font-semibold text-slate-900">
                    {cat.name} <span className="text-xs font-normal text-slate-500">({cat.slug})</span>
                  </p>
                  <p className="text-xs text-slate-600">
                    {cat.currency} {cat.basePriceHint ?? 0} · {cat.active ? 'Active' : 'Inactive'}
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() =>
                    toggleCategoryMutation.mutate({ categoryId: cat.id, active: !cat.active })
                  }
                  className="rounded-lg border border-slate-300 px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
                >
                  {cat.active ? 'Deactivate' : 'Activate'}
                </button>
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Bookings Tab */}
      {activeTab === 'bookings' && (
        <section className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm">
          <h2 className="text-lg font-bold text-slate-900">All Bookings</h2>
          <ErrorAlert error={bookingsQuery.error} className="mt-3" />
          {bookingsQuery.isLoading && (
            <p className="mt-4 text-sm text-slate-500">Loading bookings...</p>
          )}
          {bookingsQuery.data && bookingsQuery.data.items.length === 0 && (
            <p className="mt-4 text-sm text-slate-500">No bookings recorded yet.</p>
          )}
          <div className="mt-4 space-y-2.5">
            {bookingsQuery.data?.items.map((b) => (
              <div key={b.id} className="rounded-xl border border-slate-200 p-3.5 text-sm">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="font-semibold text-slate-900">
                    {b.referenceCode} · {b.categoryName} ({b.providerDisplayName})
                  </span>
                  <StatusBadge status={b.status} />
                </div>
                <p className="mt-1 text-xs text-slate-600">
                  {b.serviceAddress} · {b.currency} {b.quotedAmount.toFixed(2)}
                </p>
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Failed Outbox Tab */}
      {activeTab === 'outbox' && (
        <section className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm">
          <h2 className="text-lg font-bold text-slate-900">Failed Outbox Events</h2>
          <ErrorAlert error={outboxQuery.error || retryOutboxMutation.error} className="mt-3" />
          {outboxQuery.isLoading && (
            <p className="mt-4 text-sm text-slate-500">Checking failed outbox events...</p>
          )}
          {outboxQuery.data && outboxQuery.data.items.length === 0 && (
            <p className="mt-4 text-sm text-slate-500">No failed outbox events.</p>
          )}
          <div className="mt-4 space-y-2.5">
            {outboxQuery.data?.items.map((evt) => (
              <div
                key={evt.id}
                className="flex flex-col justify-between gap-3 rounded-xl border border-slate-200 p-3.5 sm:flex-row sm:items-center"
              >
                <div>
                  <p className="text-sm font-semibold text-slate-900">
                    {evt.eventType} · {evt.topic}
                  </p>
                  <p className="text-xs text-rose-700">{evt.lastError || 'Unknown publish error'}</p>
                </div>
                <button
                  type="button"
                  onClick={() => retryOutboxMutation.mutate(evt.id)}
                  className="rounded-lg bg-brand-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-brand-700"
                >
                  Retry Event
                </button>
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Audit Logs Tab */}
      {activeTab === 'audit' && (
        <section className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm">
          <h2 className="text-lg font-bold text-slate-900">Immutable Admin Audit Logs</h2>
          <ErrorAlert error={auditQuery.error} className="mt-3" />
          {auditQuery.isLoading && (
            <p className="mt-4 text-sm text-slate-500">Loading admin audit logs...</p>
          )}
          {auditQuery.data && auditQuery.data.items.length === 0 && (
            <p className="mt-4 text-sm text-slate-500">No admin audit logs recorded yet.</p>
          )}
          <div className="mt-4 space-y-2.5">
            {auditQuery.data?.items.map((entry) => (
              <div key={entry.id} className="rounded-xl border border-slate-200 p-3.5 text-xs">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="font-semibold text-slate-900">
                    {entry.action} ({entry.targetType})
                  </span>
                  <span className="text-slate-500">{new Date(entry.createdAt).toLocaleString()}</span>
                </div>
                {entry.details && <p className="mt-1 font-mono text-[11px] text-slate-600">{entry.details}</p>}
              </div>
            ))}
          </div>
        </section>
      )}
    </main>
  );
}
