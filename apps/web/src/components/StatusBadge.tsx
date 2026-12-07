interface StatusBadgeProps {
  status: string;
}

const STATUS_STYLES: Record<string, string> = {
  REQUESTED: 'bg-amber-50 text-amber-800 border-amber-200',
  PENDING: 'bg-amber-50 text-amber-800 border-amber-200',
  ACCEPTED: 'bg-sky-50 text-sky-800 border-sky-200',
  PROVIDER_EN_ROUTE: 'bg-indigo-50 text-indigo-800 border-indigo-200',
  IN_PROGRESS: 'bg-brand-50 text-brand-700 border-brand-200',
  COMPLETED: 'bg-emerald-50 text-emerald-800 border-emerald-200',
  REJECTED: 'bg-rose-50 text-rose-800 border-rose-200',
  CANCELLED: 'bg-slate-100 text-slate-700 border-slate-200',
  EXPIRED: 'bg-slate-100 text-slate-600 border-slate-200',
  VERIFIED: 'bg-emerald-50 text-emerald-800 border-emerald-200',
  ONLINE: 'bg-emerald-50 text-emerald-800 border-emerald-200',
  BUSY: 'bg-amber-50 text-amber-800 border-amber-200',
  OFFLINE: 'bg-slate-100 text-slate-600 border-slate-200',
  SUSPENDED: 'bg-rose-50 text-rose-800 border-rose-200',
};

export function StatusBadge({ status }: StatusBadgeProps) {
  const classes = STATUS_STYLES[status] || 'bg-slate-100 text-slate-700 border-slate-200';
  return (
    <span
      className={`inline-flex items-center rounded-full border px-2.5 py-0.5 text-xs font-semibold tracking-wide ${classes}`}
    >
      {status.replace(/_/g, ' ')}
    </span>
  );
}
