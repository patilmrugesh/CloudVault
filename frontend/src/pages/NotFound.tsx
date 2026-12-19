import React from 'react';
import { Link } from 'react-router-dom';
import { Button } from '../components/ui/Button';
import { BrandLogo } from '../components/BrandLogo';
import { ArrowLeft } from 'lucide-react';

export const NotFound: React.FC = () => {
  return (
    <div className="min-h-screen bg-[var(--cv-bg)] text-[var(--cv-text)] flex flex-col items-center justify-center px-4 text-center">
      <div className="mb-8">
        <BrandLogo size="md" />
      </div>
      <p className="text-xs font-semibold text-[var(--cv-accent-text)] mb-2">404</p>
      <h1 className="text-2xl font-semibold tracking-tight text-[var(--cv-text)] mb-2">
        Page not found
      </h1>
      <p className="text-sm text-[var(--cv-text-secondary)] max-w-sm mb-6">
        The page you requested does not exist or has been moved.
      </p>
      <Link to="/">
        <Button variant="primary" size="md" leftIcon={<ArrowLeft className="w-4 h-4" />}>
          Back to My Files
        </Button>
      </Link>
    </div>
  );
};
