import React, { useEffect, useMemo, useState } from 'react';
import api from '../services/api';
import type { FileMetadata } from '../types';
import { formatBytes } from '../utils/formatters';
import { ShieldCheck, Lock, Layers, FileSearch, HardDrive } from 'lucide-react';
import { Skeleton } from '../components/ui/Skeleton';

const ACCOUNT_QUOTA_BYTES = 250 * 1024 * 1024; // 250 MiB free-tier default

export const StorageInsights: React.FC = () => {
  const [files, setFiles] = useState<FileMetadata[]>([]);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    let ignore = false;
    api
      .get('/files/list')
      .then((res) => {
        if (!ignore && Array.isArray(res.data)) {
          setFiles(res.data);
        }
      })
      .catch(() => {
        if (!ignore) setFiles([]);
      })
      .finally(() => {
        if (!ignore) setLoading(false);
      });
    return () => {
      ignore = true;
    };
  }, []);

  const totalLogicalBytes = useMemo(
    () => files.reduce((acc, f) => acc + (f.fileSize || 0), 0),
    [files]
  );
  const totalSavedBytes = useMemo(
    () => files.reduce((acc, f) => acc + (f.savedBytes || 0), 0),
    [files]
  );
  const quotaPct = Math.min(100, Math.round((totalLogicalBytes / ACCOUNT_QUOTA_BYTES) * 100));

  return (
    <div className="space-y-8 max-w-4xl">
      <div>
        <h2 className="text-lg font-semibold text-[var(--cv-text)]">Storage &amp; Security</h2>
        <p className="text-sm text-[var(--cv-text-secondary)] mt-1">
          Real-time account storage metrics and how CloudVault protects your files.
        </p>
      </div>

      {/* Storage Quota Summary */}
      <section className="rounded-xl bg-[var(--cv-surface)] border border-[var(--cv-border)] p-6 space-y-4">
        <div className="flex items-center justify-between gap-4">
          <div className="flex items-center gap-3">
            <div className="w-9 h-9 rounded-lg bg-[var(--cv-accent-soft)] text-[var(--cv-accent-text)] flex items-center justify-center">
              <HardDrive className="w-4 h-4" />
            </div>
            <div>
              <h3 className="text-sm font-semibold text-[var(--cv-text)]">Account Storage</h3>
              <p className="text-xs text-[var(--cv-text-secondary)]">
                {loading ? 'Calculating...' : `${files.length} stored ${files.length === 1 ? 'file' : 'files'}`}
              </p>
            </div>
          </div>
          {loading ? (
            <Skeleton className="w-28 h-5" />
          ) : (
            <div className="text-right">
              <span className="text-sm font-semibold text-[var(--cv-text)]">
                {formatBytes(totalLogicalBytes)}
              </span>
              <span className="text-xs text-[var(--cv-text-muted)]">
                {' '}of {formatBytes(ACCOUNT_QUOTA_BYTES)}
              </span>
            </div>
          )}
        </div>

        <div className="w-full h-2 rounded-full bg-[var(--cv-surface-subtle)] overflow-hidden">
          <div
            className="h-full bg-[var(--cv-accent)] transition-all duration-300"
            style={{ width: `${quotaPct}%` }}
          />
        </div>

        {!loading && totalSavedBytes > 0 && (
          <p className="text-xs text-emerald-600 dark:text-emerald-400">
            Chunk deduplication has saved {formatBytes(totalSavedBytes)} across your stored files.
          </p>
        )}
      </section>

      {/* Accurate Security & Architecture Details */}
      <section className="space-y-3">
        <h3 className="text-sm font-semibold text-[var(--cv-text)]">Security &amp; Retrieval Architecture</h3>
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <div className="rounded-xl bg-[var(--cv-surface)] border border-[var(--cv-border)] p-5 space-y-2">
            <div className="flex items-center gap-2 text-sm font-medium text-[var(--cv-text)]">
              <Lock className="w-4 h-4 text-[var(--cv-accent-text)]" />
              <span>Server-Side Chunk Encryption</span>
            </div>
            <p className="text-xs text-[var(--cv-text-secondary)] leading-relaxed">
              Uploads are transferred over HTTPS and encrypted on the server using AES-256-GCM with per-chunk 96-bit IVs before storage.
            </p>
          </div>

          <div className="rounded-xl bg-[var(--cv-surface)] border border-[var(--cv-border)] p-5 space-y-2">
            <div className="flex items-center gap-2 text-sm font-medium text-[var(--cv-text)]">
              <Layers className="w-4 h-4 text-[var(--cv-accent-text)]" />
              <span>SHA-256 Chunk Deduplication</span>
            </div>
            <p className="text-xs text-[var(--cv-text-secondary)] leading-relaxed">
              Files are split into 2 MiB chunks and hashed with SHA-256 so identical chunks are stored once in object storage with atomic reference counting.
            </p>
          </div>

          <div className="rounded-xl bg-[var(--cv-surface)] border border-[var(--cv-border)] p-5 space-y-2">
            <div className="flex items-center gap-2 text-sm font-medium text-[var(--cv-text)]">
              <FileSearch className="w-4 h-4 text-[var(--cv-accent-text)]" />
              <span>PostgreSQL Full-Text Retrieval</span>
            </div>
            <p className="text-xs text-[var(--cv-text-secondary)] leading-relaxed">
              Document Intelligence indexes extracted text with PostgreSQL TSVECTOR and GIN indexes for ranked lexical retrieval, grounded in page citations.
            </p>
          </div>

          <div className="rounded-xl bg-[var(--cv-surface)] border border-[var(--cv-border)] p-5 space-y-2">
            <div className="flex items-center gap-2 text-sm font-medium text-[var(--cv-text)]">
              <ShieldCheck className="w-4 h-4 text-[var(--cv-accent-text)]" />
              <span>Access Control &amp; Share Links</span>
            </div>
            <p className="text-xs text-[var(--cv-text-secondary)] leading-relaxed">
              Every file, upload session, and AI query enforces authenticated ownership checks. Share links support TTL expiration, optional passwords, and instant revocation.
            </p>
          </div>
        </div>
      </section>
    </div>
  );
};
