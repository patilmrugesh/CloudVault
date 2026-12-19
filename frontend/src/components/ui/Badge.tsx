import React from 'react';

export interface BadgeProps {
  children: React.ReactNode;
  variant?: 'neutral' | 'primary' | 'success' | 'warning' | 'danger' | 'purple';
  size?: 'sm' | 'md';
  className?: string;
  icon?: React.ReactNode;
}

export const Badge: React.FC<BadgeProps> = ({
  children,
  variant = 'neutral',
  size = 'md',
  className = '',
  icon,
}) => {
  const sizeStyles = {
    sm: 'text-[11px] px-2 py-0.5 gap-1 font-medium',
    md: 'text-xs px-2.5 py-1 gap-1.5 font-medium',
  }[size];

  const variantStyles = {
    neutral:
      'bg-[var(--cv-surface-subtle)] text-[var(--cv-text-secondary)] border border-[var(--cv-border)]',
    primary:
      'bg-[var(--cv-accent-soft)] text-[var(--cv-accent-text)] border border-[var(--cv-accent)]/20',
    success:
      'bg-emerald-500/10 text-emerald-700 dark:text-emerald-300 border border-emerald-500/20',
    warning:
      'bg-amber-500/10 text-amber-700 dark:text-amber-300 border border-amber-500/20',
    danger:
      'bg-rose-500/10 text-rose-700 dark:text-rose-300 border border-rose-500/20',
    purple:
      'bg-violet-500/10 text-violet-700 dark:text-violet-300 border border-violet-500/20',
  }[variant];

  return (
    <span
      className={`inline-flex items-center rounded-md select-none ${sizeStyles} ${variantStyles} ${className}`}
    >
      {icon && <span className="shrink-0">{icon}</span>}
      <span>{children}</span>
    </span>
  );
};
