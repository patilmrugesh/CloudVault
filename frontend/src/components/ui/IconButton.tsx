import { forwardRef } from 'react';
import type { ButtonHTMLAttributes, ReactNode } from 'react';
import { Loader2 } from 'lucide-react';

export interface IconButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  'aria-label': string;
  icon: ReactNode;
  variant?: 'ghost' | 'secondary' | 'outline' | 'destructive' | 'primary';
  size?: 'xs' | 'sm' | 'md' | 'lg';
  isLoading?: boolean;
}

export const IconButton = forwardRef<HTMLButtonElement, IconButtonProps>(
  (
    {
      icon,
      variant = 'ghost',
      size = 'md',
      isLoading = false,
      className = '',
      disabled,
      title,
      'aria-label': ariaLabel,
      ...props
    },
    ref
  ) => {
    const baseStyles =
      'inline-flex items-center justify-center rounded-lg transition-colors select-none focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--cv-accent)] focus-visible:ring-offset-2 focus-visible:ring-offset-[var(--cv-bg)] disabled:opacity-50 disabled:cursor-not-allowed active:scale-95';

    const sizeStyles = {
      xs: 'w-7 h-7 text-xs',
      sm: 'w-8 h-8 text-sm',
      md: 'w-9 h-9 text-base',
      lg: 'w-10 h-10 text-lg',
    }[size];

    const variantStyles = {
      ghost:
        'bg-transparent text-[var(--cv-text-secondary)] hover:text-[var(--cv-text)] hover:bg-[var(--cv-surface-hover)]',
      secondary:
        'bg-[var(--cv-surface)] text-[var(--cv-text-secondary)] hover:text-[var(--cv-text)] border border-[var(--cv-border)] hover:bg-[var(--cv-surface-subtle)]',
      outline:
        'bg-transparent text-[var(--cv-text-secondary)] hover:text-[var(--cv-text)] border border-[var(--cv-border)] hover:border-[var(--cv-border-strong)]',
      primary:
        'bg-[var(--cv-accent)] text-white hover:bg-[var(--cv-accent-hover)]',
      destructive:
        'bg-transparent text-rose-500 hover:text-rose-600 hover:bg-rose-500/10 focus-visible:ring-rose-500',
    }[variant];

    return (
      <button
        ref={ref}
        aria-label={ariaLabel}
        title={title || ariaLabel}
        disabled={disabled || isLoading}
        className={`${baseStyles} ${sizeStyles} ${variantStyles} ${className}`}
        {...props}
      >
        {isLoading ? (
          <Loader2 className="w-4 h-4 animate-spin text-current" aria-hidden="true" />
        ) : (
          icon
        )}
      </button>
    );
  }
);

IconButton.displayName = 'IconButton';
