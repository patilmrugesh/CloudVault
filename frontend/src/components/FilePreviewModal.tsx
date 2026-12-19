import React, { useEffect, useId, useRef, useState } from 'react';
import {
  X,
  Download,
  Share2,
  Sparkles,
  ChevronLeft,
  ChevronRight,
  ZoomIn,
  ZoomOut,
  RotateCcw,
  Maximize2,
  FileWarning,
  Loader2,
  Music,
} from 'lucide-react';
import { Button } from './ui/Button';
import { IconButton } from './ui/IconButton';
import { FileIcon } from './FileIcon';
import type { FileMetadata } from '../types';
import { formatBytes, truncateFileName } from '../utils/formatters';
import { getPreviewCategory, isFileAiSupported } from '../utils/fileCapabilities';

interface FilePreviewModalProps {
  isOpen: boolean;
  onClose: () => void;
  file: FileMetadata | null;
  files: FileMetadata[];
  onSelectFile: (file: FileMetadata) => void;
  onDownload: (file: FileMetadata) => void;
  onShare: (file: FileMetadata) => void;
  onAnalyze: (file: FileMetadata) => void;
}

const API_ORIGIN = (import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');
const MAX_PREVIEW_BYTES = 25 * 1024 * 1024; // 25 MiB safe browser blob limit

export const FilePreviewModal: React.FC<FilePreviewModalProps> = ({
  isOpen,
  onClose,
  file,
  files,
  onSelectFile,
  onDownload,
  onShare,
  onAnalyze,
}) => {
  const titleId = useId();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const mediaContainerRef = useRef<HTMLDivElement>(null);

  const [blobUrl, setBlobUrl] = useState<string | null>(null);
  const [textContent, setTextContent] = useState<string | null>(null);
  const [isLoading, setIsLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [zoom, setZoom] = useState(1);

  const currentIndex = file ? files.findIndex((f) => f.id === file.id) : -1;
  const hasPrev = currentIndex > 0;
  const hasNext = currentIndex >= 0 && currentIndex < files.length - 1;

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (isOpen && file) {
      if (!dialog.open) dialog.showModal();
    } else if (dialog.open) {
      dialog.close();
    }
  }, [isOpen, file]);

  // Keyboard navigation (Left/Right arrows)
  useEffect(() => {
    if (!isOpen || !file) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'ArrowLeft' && hasPrev) {
        onSelectFile(files[currentIndex - 1]);
      } else if (e.key === 'ArrowRight' && hasNext) {
        onSelectFile(files[currentIndex + 1]);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [isOpen, file, files, currentIndex, hasPrev, hasNext, onSelectFile]);

  // Fetch authenticated preview payload and revoke object URLs on cleanup
  useEffect(() => {
    if (!isOpen || !file) return;

    const category = getPreviewCategory(file);
    let activeUrl: string | null = null;
    const controller = new AbortController();

    const timer = window.setTimeout(() => {
      setZoom(1);
      setBlobUrl(null);
      setTextContent(null);
      setError(null);

      if (category === 'UNSUPPORTED') {
        setIsLoading(false);
        return;
      }

      if (file.fileSize > MAX_PREVIEW_BYTES) {
        setError('This file exceeds the 25 MiB inline preview limit. Download the file to view it locally.');
        setIsLoading(false);
        return;
      }

      setIsLoading(true);
      const token = localStorage.getItem('token');
      const headers: Record<string, string> = {};
      if (token) headers.Authorization = `Bearer ${token}`;

      fetch(`${API_ORIGIN}/api/files/preview/${file.id}`, {
        headers,
        signal: controller.signal,
      })
        .then(async (res) => {
          if (!res.ok) {
            if (res.status === 415) {
              throw new Error('Preview is not supported for this file format.');
            }
            if (res.status === 403) {
              throw new Error('You do not have permission to preview this file.');
            }
            throw new Error(`Unable to load preview (HTTP ${res.status}).`);
          }
          if (category === 'TEXT') {
            const raw = await res.text();
            if (file.fileName.toLowerCase().endsWith('.json')) {
              try {
                return { kind: 'text' as const, value: JSON.stringify(JSON.parse(raw), null, 2) };
              } catch {
                return { kind: 'text' as const, value: raw };
              }
            }
            return { kind: 'text' as const, value: raw };
          }
          const blob = await res.blob();
          const url = URL.createObjectURL(blob);
          return { kind: 'blob' as const, value: url };
        })
        .then((res) => {
          if (controller.signal.aborted) {
            if (res.kind === 'blob') URL.revokeObjectURL(res.value);
            return;
          }
          if (res.kind === 'text') {
            setTextContent(res.value);
          } else {
            activeUrl = res.value;
            setBlobUrl(res.value);
          }
        })
        .catch((err: unknown) => {
          if (err instanceof DOMException && err.name === 'AbortError') return;
          setError(err instanceof Error ? err.message : 'Preview could not be loaded.');
        })
        .finally(() => {
          if (!controller.signal.aborted) setIsLoading(false);
        });
    }, 0);

    return () => {
      window.clearTimeout(timer);
      controller.abort();
      if (activeUrl) {
        URL.revokeObjectURL(activeUrl);
      }
    };
  }, [isOpen, file]);

  if (!file) return null;

  const category = getPreviewCategory(file);
  const aiSupported = isFileAiSupported(file);

  const handleFullscreen = () => {
    const el = mediaContainerRef.current;
    if (!el) return;
    if (document.fullscreenElement) {
      document.exitFullscreen().catch(() => {});
    } else if (el.requestFullscreen) {
      el.requestFullscreen().catch(() => {});
    }
  };

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={titleId}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
      onClick={(e) => {
        if (e.target === dialogRef.current) onClose();
      }}
      className="m-auto w-screen h-[100dvh] max-w-none max-h-none md:w-[94vw] md:max-w-6xl md:h-[90vh] md:rounded-2xl bg-[var(--cv-surface)] text-[var(--cv-text)] border-0 md:border md:border-[var(--cv-border)] p-0 overflow-hidden open:flex flex-col"
      style={{ boxShadow: 'var(--cv-shadow-lg)' }}
    >
      {/* Top Workspace Header */}
      <header className="px-4 sm:px-6 py-3 border-b border-[var(--cv-border)] bg-[var(--cv-surface)] flex items-center justify-between gap-3 shrink-0">
        <div className="flex items-center gap-3 min-w-0">
          <FileIcon fileName={file.fileName} size={20} />
          <div className="min-w-0">
            <h1 id={titleId} className="text-sm sm:text-base font-semibold text-[var(--cv-text)] truncate">
              {truncateFileName(file.fileName, 48)}
            </h1>
            <p className="text-xs text-[var(--cv-text-secondary)]">
              {category === 'UNSUPPORTED' ? 'File Info' : category} • {formatBytes(file.fileSize)}
            </p>
          </div>
        </div>

        <div className="flex items-center gap-1.5 sm:gap-2 shrink-0">
          {/* Prev / Next navigation */}
          <div className="hidden sm:flex items-center gap-1 mr-1">
            <IconButton
              variant="secondary"
              size="sm"
              aria-label="Previous file"
              disabled={!hasPrev}
              onClick={() => hasPrev && onSelectFile(files[currentIndex - 1])}
              icon={<ChevronLeft className="w-4 h-4" />}
            />
            <IconButton
              variant="secondary"
              size="sm"
              aria-label="Next file"
              disabled={!hasNext}
              onClick={() => hasNext && onSelectFile(files[currentIndex + 1])}
              icon={<ChevronRight className="w-4 h-4" />}
            />
          </div>

          {aiSupported && (
            <Button
              variant="secondary"
              size="sm"
              onClick={() => {
                onClose();
                onAnalyze(file);
              }}
              leftIcon={<Sparkles className="w-3.5 h-3.5 text-[var(--cv-accent-text)]" />}
            >
              <span className="hidden sm:inline">Analyze</span>
            </Button>
          )}

          <IconButton
            variant="secondary"
            size="sm"
            aria-label="Share file"
            onClick={() => onShare(file)}
            icon={<Share2 className="w-4 h-4" />}
          />

          <Button
            variant="primary"
            size="sm"
            onClick={() => onDownload(file)}
            leftIcon={<Download className="w-3.5 h-3.5" />}
          >
            <span className="hidden sm:inline">Download</span>
          </Button>

          <button
            type="button"
            onClick={onClose}
            className="p-2 rounded-lg text-[var(--cv-text-muted)] hover:text-[var(--cv-text)] hover:bg-[var(--cv-surface-hover)] transition-colors"
            aria-label="Close preview"
          >
            <X className="w-5 h-5" />
          </button>
        </div>
      </header>

      {/* Central Preview Canvas */}
      <div
        ref={mediaContainerRef}
        className="flex-1 min-h-0 bg-[var(--cv-surface-subtle)] relative flex flex-col overflow-hidden"
      >
        {isLoading ? (
          <div className="flex-1 flex flex-col items-center justify-center gap-3 text-sm text-[var(--cv-text-secondary)] p-6">
            <Loader2 className="w-6 h-6 animate-spin text-[var(--cv-accent-text)]" />
            <span>Decrypting and loading preview...</span>
          </div>
        ) : error || category === 'UNSUPPORTED' ? (
          <div className="flex-1 flex flex-col items-center justify-center text-center p-8 max-w-md mx-auto space-y-4">
            <div className="w-12 h-12 rounded-2xl bg-[var(--cv-surface)] border border-[var(--cv-border)] flex items-center justify-center text-[var(--cv-text-muted)]">
              <FileWarning className="w-6 h-6" />
            </div>
            <div className="space-y-1">
              <h2 className="text-base font-semibold text-[var(--cv-text)]">
                {error ? 'Preview unavailable' : 'No inline preview for this file type'}
              </h2>
              <p className="text-xs sm:text-sm text-[var(--cv-text-secondary)] leading-relaxed">
                {error ||
                  `${file.fileName} (${file.contentType || 'binary file'}) cannot be previewed directly in the browser.`}
              </p>
            </div>
            <Button
              variant="primary"
              size="md"
              onClick={() => onDownload(file)}
              leftIcon={<Download className="w-4 h-4" />}
            >
              Download {formatBytes(file.fileSize)}
            </Button>
          </div>
        ) : category === 'IMAGE' && blobUrl ? (
          <>
            <div className="flex-1 overflow-auto flex items-center justify-center p-4 sm:p-8 custom-scrollbar">
              <img
                src={blobUrl}
                alt={file.fileName}
                style={{ transform: `scale(${zoom})`, transformOrigin: 'center center' }}
                className="max-w-full max-h-full object-contain rounded-lg transition-transform duration-150 select-none"
              />
            </div>
            <div className="px-4 py-2.5 border-t border-[var(--cv-border)] bg-[var(--cv-surface)] flex items-center justify-center gap-2 shrink-0">
              <IconButton
                variant="secondary"
                size="sm"
                aria-label="Zoom out"
                onClick={() => setZoom((z) => Math.max(0.5, Number((z - 0.25).toFixed(2))))}
                icon={<ZoomOut className="w-4 h-4" />}
              />
              <span className="text-xs font-mono text-[var(--cv-text-secondary)] w-12 text-center">
                {Math.round(zoom * 100)}%
              </span>
              <IconButton
                variant="secondary"
                size="sm"
                aria-label="Zoom in"
                onClick={() => setZoom((z) => Math.min(2.5, Number((z + 0.25).toFixed(2))))}
                icon={<ZoomIn className="w-4 h-4" />}
              />
              <IconButton
                variant="secondary"
                size="sm"
                aria-label="Reset zoom"
                onClick={() => setZoom(1)}
                icon={<RotateCcw className="w-4 h-4" />}
              />
              <IconButton
                variant="secondary"
                size="sm"
                aria-label="Toggle fullscreen"
                onClick={handleFullscreen}
                icon={<Maximize2 className="w-4 h-4" />}
              />
            </div>
          </>
        ) : category === 'PDF' && blobUrl ? (
          <iframe
            src={blobUrl}
            title={file.fileName}
            className="w-full h-full border-0 bg-white"
          />
        ) : category === 'TEXT' && textContent !== null ? (
          <div className="flex-1 overflow-auto p-4 sm:p-6 custom-scrollbar">
            <pre className="max-w-4xl mx-auto p-5 rounded-xl bg-[var(--cv-surface)] border border-[var(--cv-border)] text-xs sm:text-sm font-mono text-[var(--cv-text)] whitespace-pre-wrap break-words leading-relaxed">
              <code>{textContent}</code>
            </pre>
          </div>
        ) : category === 'VIDEO' && blobUrl ? (
          <div className="flex-1 flex items-center justify-center p-4 sm:p-8 bg-black/90">
            <video
              controls
              playsInline
              src={blobUrl}
              className="max-w-full max-h-full rounded-lg outline-none"
            />
          </div>
        ) : category === 'AUDIO' && blobUrl ? (
          <div className="flex-1 flex flex-col items-center justify-center p-8 gap-5">
            <div className="w-16 h-16 rounded-2xl bg-[var(--cv-surface)] border border-[var(--cv-border)] flex items-center justify-center text-[var(--cv-accent-text)]">
              <Music className="w-8 h-8" />
            </div>
            <p className="text-sm font-medium text-[var(--cv-text)]">{file.fileName}</p>
            <audio controls src={blobUrl} className="w-full max-w-md" />
          </div>
        ) : null}
      </div>

      {/* Mobile Bottom Prev/Next Bar */}
      {files.length > 1 && (
        <footer className="sm:hidden px-4 py-2.5 border-t border-[var(--cv-border)] bg-[var(--cv-surface)] flex items-center justify-between text-xs shrink-0">
          <Button
            variant="secondary"
            size="sm"
            disabled={!hasPrev}
            onClick={() => hasPrev && onSelectFile(files[currentIndex - 1])}
            leftIcon={<ChevronLeft className="w-4 h-4" />}
          >
            Previous
          </Button>
          <span className="text-[var(--cv-text-muted)]">
            {currentIndex + 1} of {files.length}
          </span>
          <Button
            variant="secondary"
            size="sm"
            disabled={!hasNext}
            onClick={() => hasNext && onSelectFile(files[currentIndex + 1])}
            rightIcon={<ChevronRight className="w-4 h-4" />}
          >
            Next
          </Button>
        </footer>
      )}
    </dialog>
  );
};
