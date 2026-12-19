import React, { useEffect, useId, useRef } from 'react';
import { X } from 'lucide-react';

export interface ModalProps {
  isOpen: boolean;
  onClose: () => void;
  title?: React.ReactNode;
  description?: React.ReactNode;
  children: React.ReactNode;
  footer?: React.ReactNode;
  maxWidth?: 'sm' | 'md' | 'lg' | 'xl' | '2xl';
  showCloseButton?: boolean;
}

export const Modal: React.FC<ModalProps> = ({
  isOpen,
  onClose,
  title,
  description,
  children,
  footer,
  maxWidth = 'md',
  showCloseButton = true,
}) => {
  const titleId = useId();
  const descId = useId();
  const dialogRef = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (isOpen) {
      if (!dialog.open) dialog.showModal();
    } else if (dialog.open) {
      dialog.close();
    }
  }, [isOpen]);

  const maxWidthClass = {
    sm: 'max-w-sm',
    md: 'max-w-md',
    lg: 'max-w-lg',
    xl: 'max-w-xl',
    '2xl': 'max-w-2xl',
  }[maxWidth];

  if (!isOpen) return null;

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={title ? titleId : undefined}
      aria-describedby={description ? descId : undefined}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
      onClick={(e) => {
        if (e.target === dialogRef.current) onClose();
      }}
      className={`m-auto w-[calc(100vw-2rem)] ${maxWidthClass} rounded-2xl bg-[var(--cv-surface)] text-[var(--cv-text)] border border-[var(--cv-border)] p-0 overflow-hidden open:flex flex-col`}
      style={{ boxShadow: 'var(--cv-shadow-lg)' }}
    >
      {(title || showCloseButton) && (
        <div className="px-6 pt-5 pb-4 border-b border-[var(--cv-border)] flex items-start justify-between gap-4">
          <div className="min-w-0 flex-1">
            {title && (
              <h1 id={titleId} className="text-base font-semibold text-[var(--cv-text)] leading-tight">
                {title}
              </h1>
            )}
            {description && (
              <p id={descId} className="text-xs text-[var(--cv-text-secondary)] mt-1 leading-relaxed">
                {description}
              </p>
            )}
          </div>
          {showCloseButton && (
            <button
              type="button"
              onClick={onClose}
              className="p-1.5 rounded-lg text-[var(--cv-text-muted)] hover:text-[var(--cv-text)] hover:bg-[var(--cv-surface-hover)] transition-colors focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--cv-accent)]"
              aria-label="Close dialog"
            >
              <X className="w-4 h-4" />
            </button>
          )}
        </div>
      )}

      <div className="px-6 py-5 overflow-y-auto max-h-[75vh] custom-scrollbar">{children}</div>

      {footer && (
        <div className="px-6 py-4 bg-[var(--cv-surface-subtle)] border-t border-[var(--cv-border)] flex items-center justify-end gap-2.5">
          {footer}
        </div>
      )}
    </dialog>
  );
};
