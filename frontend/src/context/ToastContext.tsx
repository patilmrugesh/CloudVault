import React, { useState, useCallback, useId, useMemo } from 'react';
import { CheckCircle2, AlertCircle, AlertTriangle, Info, X } from 'lucide-react';
import { ToastContext } from './toast-context';
import type { ToastType, ToastItem } from './toast-context';

export const ToastProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [toasts, setToasts] = useState<ToastItem[]>([]);

  const dismissToast = useCallback((id: string) => {
    setToasts((prev) => prev.filter((t) => t.id !== id));
  }, []);

  const addToast = useCallback(
    (type: ToastType, message: string, title?: string, durationMs = 4500) => {
      const id = `${Date.now()}-${Math.random().toString(36).substring(2, 9)}`;
      const newToast: ToastItem = { id, type, title, message, durationMs };
      setToasts((prev) => [...prev, newToast]);
      if (durationMs > 0) {
        setTimeout(() => dismissToast(id), durationMs);
      }
    },
    [dismissToast]
  );

  const toastMethods = useMemo(
    () => ({
      success: (message: string, title?: string) => addToast('success', message, title),
      error: (message: string, title?: string) => addToast('error', message, title),
      warning: (message: string, title?: string) => addToast('warning', message, title),
      info: (message: string, title?: string) => addToast('info', message, title),
    }),
    [addToast]
  );

  return (
    <ToastContext.Provider value={{ toast: toastMethods, dismissToast }}>
      {children}
      <ToastContainer toasts={toasts} onDismiss={dismissToast} />
    </ToastContext.Provider>
  );
};

const ToastContainer: React.FC<{ toasts: ToastItem[]; onDismiss: (id: string) => void }> = ({
  toasts,
  onDismiss,
}) => {
  return (
    <div
      aria-live="polite"
      aria-atomic="false"
      className="fixed bottom-4 right-4 sm:bottom-6 sm:right-6 z-50 flex flex-col gap-2 max-w-sm w-[calc(100vw-2rem)] pointer-events-none"
    >
      {toasts.map((toast) => (
        <ToastCard key={toast.id} toast={toast} onDismiss={() => onDismiss(toast.id)} />
      ))}
    </div>
  );
};

const ToastCard: React.FC<{ toast: ToastItem; onDismiss: () => void }> = ({ toast, onDismiss }) => {
  const titleId = useId();

  const icon = {
    success: <CheckCircle2 className="w-4 h-4 text-emerald-500 shrink-0 mt-0.5" aria-hidden="true" />,
    error: <AlertCircle className="w-4 h-4 text-rose-500 shrink-0 mt-0.5" aria-hidden="true" />,
    warning: <AlertTriangle className="w-4 h-4 text-amber-500 shrink-0 mt-0.5" aria-hidden="true" />,
    info: <Info className="w-4 h-4 text-indigo-500 shrink-0 mt-0.5" aria-hidden="true" />,
  }[toast.type];

  return (
    <div
      role="status"
      aria-labelledby={toast.title ? titleId : undefined}
      className="pointer-events-auto w-full px-4 py-3 rounded-xl bg-[var(--cv-surface)] border border-[var(--cv-border)] flex items-start gap-3"
      style={{ boxShadow: 'var(--cv-shadow-md)' }}
    >
      {icon}
      <div className="flex-1 min-w-0">
        {toast.title && (
          <p id={titleId} className="text-sm font-semibold text-[var(--cv-text)]">
            {toast.title}
          </p>
        )}
        <p className="text-xs text-[var(--cv-text-secondary)] leading-relaxed break-words">
          {toast.message}
        </p>
      </div>
      <button
        type="button"
        onClick={onDismiss}
        className="p-1 rounded-md text-[var(--cv-text-muted)] hover:text-[var(--cv-text)] hover:bg-[var(--cv-surface-hover)] transition-colors"
        aria-label="Dismiss notification"
      >
        <X className="w-3.5 h-3.5" />
      </button>
    </div>
  );
};
