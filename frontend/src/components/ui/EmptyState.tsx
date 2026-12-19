import React from 'react';

export interface EmptyStateProps {
  icon: React.ReactNode;
  title: string;
  description: string;
  action?: React.ReactNode;
  className?: string;
}

export const EmptyState: React.FC<EmptyStateProps> = ({
  icon,
  title,
  description,
  action,
  className = '',
}) => {
  return (
    <div
      className={`flex flex-col items-center justify-center text-center p-10 sm:p-14 ${className}`}
    >
      <div className="w-12 h-12 rounded-xl bg-[var(--cv-surface-subtle)] border border-[var(--cv-border)] flex items-center justify-center text-[var(--cv-text-muted)] mb-4 shrink-0">
        {icon}
      </div>
      <h3 className="text-base font-semibold text-[var(--cv-text)] mb-1">{title}</h3>
      <p className="text-sm text-[var(--cv-text-secondary)] max-w-sm mb-5 leading-relaxed">
        {description}
      </p>
      {action && <div>{action}</div>}
    </div>
  );
};
