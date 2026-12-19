import React, { useState } from 'react';
import { useNavigate, Link } from 'react-router-dom';
import { useAuth } from '../context/useAuth';
import { useTheme } from '../context/useTheme';
import api from '../services/api';
import { Lock, User as UserIcon, ArrowRight, Eye, EyeOff, AlertCircle, Sun, Moon } from 'lucide-react';
import { Button } from '../components/ui/Button';
import { Input } from '../components/ui/Input';
import { BrandLogo } from '../components/BrandLogo';

export const Login: React.FC = () => {
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [error, setError] = useState('');
  const [isLoading, setIsLoading] = useState(false);
  const { login } = useAuth();
  const { theme, toggleTheme } = useTheme();
  const navigate = useNavigate();

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!username.trim() || !password.trim()) {
      setError('Please enter your username and password.');
      return;
    }

    setError('');
    setIsLoading(true);

    try {
      const response = await api.post('/auth/login', {
        username: username.trim(),
        password,
      });
      login(response.data);
      navigate('/');
    } catch (err: unknown) {
      let message = 'Unable to sign in. Please check your credentials.';
      const errObj = err as { response?: { data?: unknown } };
      if (typeof errObj.response?.data === 'string' && errObj.response.data.trim()) {
        message = errObj.response.data;
      } else if (
        errObj.response?.data &&
        typeof (errObj.response.data as { message?: string }).message === 'string'
      ) {
        message = (errObj.response.data as { message: string }).message;
      }
      setError(message);
    } finally {
      setIsLoading(false);
    }
  };

  return (
    <div className="min-h-screen bg-[var(--cv-bg)] text-[var(--cv-text)] flex flex-col justify-between px-4 py-8">
      <div className="w-full max-w-5xl mx-auto flex items-center justify-between">
        <BrandLogo size="md" />
        <button
          type="button"
          onClick={toggleTheme}
          aria-label={theme === 'light' ? 'Switch to dark theme' : 'Switch to light theme'}
          className="p-2 rounded-lg text-[var(--cv-text-secondary)] hover:text-[var(--cv-text)] hover:bg-[var(--cv-surface-hover)] border border-[var(--cv-border)] bg-[var(--cv-surface)] transition-colors"
        >
          {theme === 'light' ? <Moon className="w-4 h-4" /> : <Sun className="w-4 h-4" />}
        </button>
      </div>

      <main className="w-full max-w-sm mx-auto my-8">
        <div className="mb-6">
          <h1 className="text-2xl font-semibold tracking-tight text-[var(--cv-text)]">
            Welcome back
          </h1>
          <p className="text-sm text-[var(--cv-text-secondary)] mt-1">
            Sign in to access your files and document intelligence.
          </p>
        </div>

        <div
          className="rounded-2xl bg-[var(--cv-surface)] border border-[var(--cv-border)] p-6 sm:p-7"
          style={{ boxShadow: 'var(--cv-shadow-md)' }}
        >
          {error && (
            <div
              role="alert"
              className="mb-5 p-3 rounded-lg bg-rose-500/10 border border-rose-500/25 text-rose-600 dark:text-rose-300 flex items-start gap-2.5 text-xs"
            >
              <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
              <span className="leading-snug">{error}</span>
            </div>
          )}

          <form onSubmit={handleSubmit} className="space-y-4">
            <Input
              label="Username"
              id="login-username"
              type="text"
              required
              autoComplete="username"
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              placeholder="Enter your username"
              leftIcon={<UserIcon className="w-4 h-4" />}
            />

            <Input
              label="Password"
              id="login-password"
              type={showPassword ? 'text' : 'password'}
              required
              autoComplete="current-password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="Enter your password"
              leftIcon={<Lock className="w-4 h-4" />}
              rightIcon={
                <button
                  type="button"
                  onClick={() => setShowPassword(!showPassword)}
                  className="p-1 text-[var(--cv-text-muted)] hover:text-[var(--cv-text)] transition-colors focus:outline-none"
                  aria-label={showPassword ? 'Hide password' : 'Show password'}
                >
                  {showPassword ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
                </button>
              }
            />

            <Button
              type="submit"
              variant="primary"
              size="lg"
              isLoading={isLoading}
              className="w-full mt-2"
              rightIcon={<ArrowRight className="w-4 h-4" />}
            >
              Sign in
            </Button>
          </form>

          <div className="mt-6 pt-5 border-t border-[var(--cv-border)] text-center text-xs text-[var(--cv-text-secondary)]">
            Don&apos;t have an account?{' '}
            <Link
              to="/register"
              className="font-medium text-[var(--cv-accent-text)] hover:underline focus:outline-none focus:underline"
            >
              Create one
            </Link>
          </div>
        </div>
      </main>

      <footer className="text-center text-xs text-[var(--cv-text-muted)]">
        Protected by HTTPS transport and server-side AES-256-GCM encryption
      </footer>
    </div>
  );
};
