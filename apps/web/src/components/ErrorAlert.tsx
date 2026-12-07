import { AlertCircle } from 'lucide-react';
import { ApiError } from '../api/client';

interface ErrorAlertProps {
  error: unknown;
  className?: string;
}

export function ErrorAlert({ error, className = '' }: ErrorAlertProps) {
  if (!error) {
    return null;
  }

  const message =
    error instanceof Error ? error.message : typeof error === 'string' ? error : 'An unexpected error occurred.';
  const violations = error instanceof ApiError ? error.violations : [];

  return (
    <div
      role="alert"
      className={`rounded-lg border border-rose-200 bg-rose-50 p-3.5 text-sm text-rose-900 ${className}`}
    >
      <div className="flex items-start gap-2.5">
        <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" aria-hidden="true" />
        <div className="space-y-1">
          <p className="font-medium">{message}</p>
          {violations.length > 0 && (
            <ul className="list-inside list-disc text-xs text-rose-800">
              {violations.map((v) => (
                <li key={`${v.field}-${v.message}`}>
                  <span className="font-semibold">{v.field}:</span> {v.message}
                </li>
              ))}
            </ul>
          )}
        </div>
      </div>
    </div>
  );
}
