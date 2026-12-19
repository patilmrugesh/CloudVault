import React, { useState, useRef, useEffect, useId, useCallback } from 'react';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import {
  Sparkles,
  FileText,
  ListChecks,
  MessageSquare,
  History,
  Send,
  Copy,
  Check,
  AlertCircle,
  RefreshCw,
  Square,
  X,
  ShieldCheck,
  BookOpen,
  Clock,
  ChevronRight,
  Lock,
  ShieldAlert,
} from 'lucide-react';
import { Button } from './ui/Button';
import { useToast } from '../context/useToast';
import type { FileMetadata } from '../types';
import type { AiAction } from '../services/ai';
import { formatBytes, formatDate, truncateFileName } from '../utils/formatters';
import { isFileAiSupported } from '../utils/fileCapabilities';

interface DocumentAiModalProps {
  isOpen: boolean;
  onClose: () => void;
  file: FileMetadata | null;
}

interface AiHistoryItem {
  id: number;
  fileId: number;
  username: string;
  action: string;
  question: string | null;
  response: string;
  createdAt: string;
}

interface PrivacyStatus {
  fileId: number;
  aiPrivateMode: boolean;
  piiRedactionEnabled: boolean;
  consentGranted: boolean;
  provider: string;
  model: string;
  purpose: string;
  providerRetentionSummary: string;
}

interface QaTurn {
  id: string;
  question: string;
  answer: string;
  createdAt: string;
  isStreaming?: boolean;
  isStopped?: boolean;
  isError?: boolean;
}

type ActiveView = AiAction | 'HISTORY';

const AI_TIMEOUT_MS = 90 * 1000;
const API_ORIGIN = (import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');
const AI_ENDPOINT = `${API_ORIGIN}/api/ai/documents`;

const SUGGESTED_QUESTIONS = [
  'What are the main conclusions and key takeaways?',
  'What specific requirements, metrics, or deadlines are mentioned?',
  'What security, compliance, or risk details are covered?',
];

function cleanAiDisplayText(raw: string): string {
  if (!raw) return '';
  return raw
    .replace(/<think>[\s\S]*?<\/think>/gi, '')
    .replace(/<think>[\s\S]*$/gi, '')
    .trimStart();
}

function isServiceFallback(text: string): boolean {
  const lower = text.toLowerCase();
  return (
    lower.includes('ai service is temporarily unavailable') ||
    lower.includes('ai rate limit reached') ||
    lower.includes('ai features are currently disabled')
  );
}

const MarkdownView: React.FC<{ content: string }> = ({ content }) => {
  const sanitized = cleanAiDisplayText(content);
  return (
    <div className="max-w-none text-[var(--cv-text)] text-sm leading-7 space-y-3">
      <ReactMarkdown
        remarkPlugins={[remarkGfm]}
        components={{
          h1: ({ children }) => (
            <h2 className="text-lg font-semibold text-[var(--cv-text)] tracking-tight mt-5 mb-2 pb-1.5 border-b border-[var(--cv-border)] first:mt-0">
              {children}
            </h2>
          ),
          h2: ({ children }) => (
            <h3 className="text-base font-semibold text-[var(--cv-text)] tracking-tight mt-5 mb-2 first:mt-0">
              {children}
            </h3>
          ),
          h3: ({ children }) => (
            <h4 className="text-sm font-semibold text-[var(--cv-accent-text)] mt-4 mb-1.5 first:mt-0">
              {children}
            </h4>
          ),
          p: ({ children }) => (
            <p className="text-[var(--cv-text)] leading-relaxed my-2.5">{children}</p>
          ),
          ul: ({ children }) => (
            <ul className="list-disc pl-5 space-y-1.5 my-2.5 text-[var(--cv-text)]">{children}</ul>
          ),
          ol: ({ children }) => (
            <ol className="list-decimal pl-5 space-y-1.5 my-2.5 text-[var(--cv-text)]">{children}</ol>
          ),
          li: ({ children }) => <li className="leading-relaxed">{children}</li>,
          strong: ({ children }) => (
            <strong className="font-semibold text-[var(--cv-text)]">{children}</strong>
          ),
          blockquote: ({ children }) => (
            <blockquote className="border-l-2 border-[var(--cv-accent)] bg-[var(--cv-accent-soft)] pl-4 pr-3 py-2 my-3 rounded-r-lg text-[var(--cv-text-secondary)] text-xs sm:text-sm">
              {children}
            </blockquote>
          ),
          code: ({ className, children }) => {
            const isBlock = Boolean(className && className.startsWith('language-'));
            if (isBlock) {
              return (
                <code className="block font-mono text-xs text-[var(--cv-text)] whitespace-pre-wrap break-words">
                  {children}
                </code>
              );
            }
            return (
              <code className="px-1.5 py-0.5 rounded bg-[var(--cv-surface-subtle)] text-[var(--cv-accent-text)] font-mono text-xs">
                {children}
              </code>
            );
          },
          pre: ({ children }) => (
            <pre className="p-3.5 rounded-xl bg-[var(--cv-surface-subtle)] border border-[var(--cv-border)] overflow-x-auto my-3">
              {children}
            </pre>
          ),
          table: ({ children }) => (
            <div className="my-3 overflow-x-auto rounded-xl border border-[var(--cv-border)]">
              <table className="w-full text-left border-collapse text-xs sm:text-sm">{children}</table>
            </div>
          ),
          thead: ({ children }) => (
            <thead className="bg-[var(--cv-surface-subtle)] text-[var(--cv-text-secondary)]">
              {children}
            </thead>
          ),
          th: ({ children }) => (
            <th className="py-2 px-3 font-semibold border-b border-[var(--cv-border)] whitespace-nowrap">
              {children}
            </th>
          ),
          td: ({ children }) => (
            <td className="py-2 px-3 border-b border-[var(--cv-border)] text-[var(--cv-text)] align-top">
              {children}
            </td>
          ),
          a: ({ href, children }) => {
            const safeHref = href && /^https?:\/\//i.test(href) ? href : undefined;
            if (!safeHref) {
              return <span className="underline">{children}</span>;
            }
            return (
              <a
                href={safeHref}
                target="_blank"
                rel="noopener noreferrer"
                className="text-[var(--cv-accent-text)] hover:underline underline-offset-2"
              >
                {children}
              </a>
            );
          },
          hr: () => <hr className="border-[var(--cv-border)] my-4" />,
        }}
      >
        {sanitized}
      </ReactMarkdown>
    </div>
  );
};

export const DocumentAiModal: React.FC<DocumentAiModalProps> = ({ isOpen, onClose, file }) => {
  const { toast } = useToast();
  const titleId = useId();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const scrollRef = useRef<HTMLDivElement>(null);
  const abortControllerRef = useRef<AbortController | null>(null);
  const requestIdRef = useRef(0);

  const [activeView, setActiveView] = useState<ActiveView>('SUMMARY');
  const [questionInput, setQuestionInput] = useState('');
  const [cachedDocs, setCachedDocs] = useState<Partial<Record<'SUMMARY' | 'DETAILED_NOTES', string>>>({});
  const [stoppedViews, setStoppedViews] = useState<Partial<Record<'SUMMARY' | 'DETAILED_NOTES', boolean>>>({});
  const [qaTurns, setQaTurns] = useState<QaTurn[]>([]);
  const [history, setHistory] = useState<AiHistoryItem[]>([]);
  const [isHistoryLoading, setIsHistoryLoading] = useState(false);
  const [isLoading, setIsLoading] = useState(false);
  const [streamingAction, setStreamingAction] = useState<AiAction | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [copiedKey, setCopiedKey] = useState<string | null>(null);

  const [privacyStatus, setPrivacyStatus] = useState<PrivacyStatus | null>(null);
  const [isPrivacyLoading, setIsPrivacyLoading] = useState(true);
  const [isUpdatingPrivacy, setIsUpdatingPrivacy] = useState(false);
  const [redactionDraft, setRedactionDraft] = useState(true);

  const cancelActiveStream = useCallback(() => {
    requestIdRef.current += 1;
    if (abortControllerRef.current) {
      abortControllerRef.current.abort();
      abortControllerRef.current = null;
    }
    setIsLoading(false);
    setStreamingAction(null);
  }, []);

  const handleClose = useCallback(() => {
    cancelActiveStream();
    onClose();
  }, [cancelActiveStream, onClose]);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;

    if (isOpen && file) {
      if (!dialog.open) dialog.showModal();
    } else if (dialog.open) {
      dialog.close();
    }
  }, [isOpen, file]);

  const loadPrivacy = useCallback(async (fileId: number): Promise<PrivacyStatus | null> => {
    setIsPrivacyLoading(true);
    try {
      const token = localStorage.getItem('token');
      const headers: Record<string, string> = {};
      if (token) headers.Authorization = `Bearer ${token}`;
      const res = await fetch(`${AI_ENDPOINT}/${fileId}/privacy`, { headers });
      if (!res.ok) return null;
      const data = (await res.json()) as PrivacyStatus;
      setPrivacyStatus(data);
      setRedactionDraft(data.piiRedactionEnabled);
      return data;
    } catch {
      return null;
    } finally {
      setIsPrivacyLoading(false);
    }
  }, []);

  const loadHistory = useCallback(async (fileId: number): Promise<AiHistoryItem[]> => {
    setIsHistoryLoading(true);
    try {
      const token = localStorage.getItem('token');
      const headers: Record<string, string> = {};
      if (token) headers.Authorization = `Bearer ${token}`;

      const res = await fetch(`${AI_ENDPOINT}/${fileId}/history`, { headers });
      if (!res.ok) return [];
      const data = (await res.json()) as AiHistoryItem[];
      const items = Array.isArray(data) ? data : [];
      setHistory(items);

      const nextCache: Partial<Record<'SUMMARY' | 'DETAILED_NOTES', string>> = {};
      const latestSummary = items.find((h) => h.action === 'SUMMARY');
      if (latestSummary?.response) nextCache.SUMMARY = latestSummary.response;
      const latestNotes = items.find((h) => h.action === 'DETAILED_NOTES');
      if (latestNotes?.response) nextCache.DETAILED_NOTES = latestNotes.response;
      setCachedDocs(nextCache);

      const pastQa: QaTurn[] = items
        .filter((h) => h.action === 'QUESTION' && h.question)
        .slice(0, 12)
        .reverse()
        .map((h) => ({
          id: `hist-${h.id}`,
          question: h.question || '',
          answer: h.response,
          createdAt: h.createdAt,
        }));
      setQaTurns(pastQa);
      return items;
    } catch {
      return [];
    } finally {
      setIsHistoryLoading(false);
    }
  }, []);

  const executeAi = useCallback(
    async (action: AiAction, opts?: { question?: string; regenerate?: boolean }) => {
      if (!file) return;
      const trimmedQuestion = opts?.question?.trim() || '';
      if (action === 'QUESTION' && !trimmedQuestion) {
        setError('Please enter a question about this document.');
        return;
      }

      cancelActiveStream();
      const currentRequestId = requestIdRef.current;
      const controller = new AbortController();
      abortControllerRef.current = controller;
      const timeoutId = window.setTimeout(() => controller.abort(), AI_TIMEOUT_MS);

      setError(null);
      setIsLoading(true);
      setStreamingAction(action);

      const turnId = `qa-${Date.now()}`;
      if (action === 'QUESTION') {
        setQuestionInput('');
        setQaTurns((prev) => [
          ...prev,
          {
            id: turnId,
            question: trimmedQuestion,
            answer: '',
            createdAt: new Date().toISOString(),
            isStreaming: true,
          },
        ]);
      } else {
        setStoppedViews((prev) => ({ ...prev, [action]: false }));
        if (opts?.regenerate) {
          setCachedDocs((prev) => ({ ...prev, [action]: '' }));
        }
      }

      let accumulated = '';
      const appendChunk = (chunk: string) => {
        if (!chunk) return;
        accumulated += chunk;
        if (action === 'QUESTION') {
          setQaTurns((prev) =>
            prev.map((t) => (t.id === turnId ? { ...t, answer: accumulated } : t))
          );
        } else {
          setCachedDocs((prev) => ({ ...prev, [action]: accumulated }));
        }
      };

      try {
        const token = localStorage.getItem('token');
        const headers: Record<string, string> = {
          'Content-Type': 'application/json',
          Accept: 'text/event-stream, text/plain, application/json',
        };
        if (token) headers.Authorization = `Bearer ${token}`;

        const payload =
          action === 'QUESTION'
            ? { action: 'QUESTION', question: trimmedQuestion }
            : { action, regenerate: Boolean(opts?.regenerate) };

        const res = await fetch(`${AI_ENDPOINT}/${file.id}`, {
          method: 'POST',
          headers,
          body: JSON.stringify(payload),
          signal: controller.signal,
        });

        if (currentRequestId !== requestIdRef.current) return;

        if (!res.ok) {
          const errText = await res.text().catch(() => '');
          if (res.status === 403) {
            await loadPrivacy(file.id);
          }
          throw new Error(errText || `AI request failed (${res.status}).`);
        }

        if (!res.body) {
          const text = await res.text();
          appendChunk(text);
        } else {
          const reader = res.body.getReader();
          const decoder = new TextDecoder('utf-8');
          let buffer = '';

          const processEvent = (eventText: string) => {
            const lines = eventText.split(/\r?\n/);
            const dataLines = lines
              .filter((line) => line.startsWith('data:'))
              .map((line) => line.substring(5));
            if (dataLines.length > 0) {
              appendChunk(dataLines.join('\n'));
            }
          };

          while (true) {
            const { done, value } = await reader.read();
            if (currentRequestId !== requestIdRef.current) {
              reader.cancel().catch(() => {});
              return;
            }
            if (done) break;
            buffer += decoder.decode(value, { stream: true });
            const events = buffer.split(/\r?\n\r?\n/);
            buffer = events.pop() || '';
            for (const ev of events) {
              processEvent(ev);
            }
          }
          buffer += decoder.decode();
          if (buffer.trim()) {
            processEvent(buffer);
          }
        }

        if (currentRequestId !== requestIdRef.current) return;

        if (!accumulated.trim()) {
          throw new Error('The AI model returned an empty response. Please try again.');
        }

        if (action === 'QUESTION') {
          const fallback = isServiceFallback(accumulated);
          setQaTurns((prev) =>
            prev.map((t) =>
              t.id === turnId ? { ...t, isStreaming: false, isError: fallback } : t
            )
          );
        }

        loadHistory(file.id).catch(() => {});
      } catch (err: unknown) {
        if (currentRequestId !== requestIdRef.current) return;
        const isAbort = err instanceof DOMException && err.name === 'AbortError';
        if (isAbort) {
          if (action === 'QUESTION') {
            setQaTurns((prev) =>
              prev.map((t) =>
                t.id === turnId ? { ...t, isStreaming: false, isStopped: true } : t
              )
            );
          } else if (accumulated.trim()) {
            setStoppedViews((prev) => ({ ...prev, [action]: true }));
          }
        } else {
          const message =
            err instanceof Error ? err.message : 'Unable to complete AI analysis.';
          setError(message);
          if (action === 'QUESTION') {
            setQaTurns((prev) =>
              prev.map((t) =>
                t.id === turnId
                  ? {
                      ...t,
                      answer: t.answer || message,
                      isStreaming: false,
                      isError: true,
                    }
                  : t
              )
            );
          }
        }
      } finally {
        window.clearTimeout(timeoutId);
        if (currentRequestId === requestIdRef.current) {
          abortControllerRef.current = null;
          setIsLoading(false);
          setStreamingAction(null);
        }
      }
    },
    [file, cancelActiveStream, loadHistory, loadPrivacy]
  );

  useEffect(() => {
    if (!isOpen || !file) return;
    if (!isFileAiSupported(file)) return;

    let cancelled = false;
    const timer = window.setTimeout(() => {
      if (cancelled) return;
      Promise.all([loadPrivacy(file.id), loadHistory(file.id)]).then(([privacy, items]) => {
        if (cancelled) return;
        const authorized = Boolean(privacy && !privacy.aiPrivateMode && privacy.consentGranted);
        if (authorized) {
          const hasSummary = items.some((h) => h.action === 'SUMMARY' && h.response);
          if (!hasSummary) {
            executeAi('SUMMARY', { regenerate: false });
          }
        }
      });
    }, 0);

    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [isOpen, file, loadPrivacy, loadHistory, executeAi]);

  useEffect(() => {
    if (isLoading && scrollRef.current) {
      scrollRef.current.scrollTop = scrollRef.current.scrollHeight;
    }
  }, [isLoading, cachedDocs, qaTurns]);

  const updatePrivacy = async (payload: {
    aiPrivateMode?: boolean;
    piiRedactionEnabled?: boolean;
    grantConsent?: boolean;
  }, runSummaryAfter = false) => {
    if (!file) return;
    setIsUpdatingPrivacy(true);
    try {
      const token = localStorage.getItem('token');
      const headers: Record<string, string> = { 'Content-Type': 'application/json' };
      if (token) headers.Authorization = `Bearer ${token}`;

      const res = await fetch(`${AI_ENDPOINT}/${file.id}/privacy`, {
        method: 'PUT',
        headers,
        body: JSON.stringify(payload),
      });
      if (!res.ok) throw new Error('Failed to update privacy settings.');
      const updated = (await res.json()) as PrivacyStatus;
      setPrivacyStatus(updated);
      setRedactionDraft(updated.piiRedactionEnabled);
      if (updated.aiPrivateMode || !updated.consentGranted) {
        toast.info('File set to Private Mode (external AI disabled)');
      } else if (runSummaryAfter) {
        toast.success('AI enabled with your consent');
        if (!cachedDocs.SUMMARY) {
          executeAi('SUMMARY', { regenerate: false });
        }
      } else {
        toast.success('Privacy settings updated');
      }
    } catch {
      toast.error('Could not update privacy settings');
    } finally {
      setIsUpdatingPrivacy(false);
    }
  };

  const isAiAuthorized = Boolean(
    privacyStatus && !privacyStatus.aiPrivateMode && privacyStatus.consentGranted
  );

  const handleSelectTab = (view: ActiveView) => {
    if (isLoading) return;
    setError(null);
    setActiveView(view);
    if (isAiAuthorized && (view === 'SUMMARY' || view === 'DETAILED_NOTES')) {
      if (!cachedDocs[view]) {
        executeAi(view, { regenerate: false });
      }
    }
  };

  const handleStopGeneration = () => {
    if (abortControllerRef.current) {
      abortControllerRef.current.abort();
      toast.info('Generation stopped');
    }
  };

  const handleCopy = async (text: string, key: string) => {
    if (!text) return;
    try {
      await navigator.clipboard.writeText(cleanAiDisplayText(text));
      setCopiedKey(key);
      toast.success('Copied to clipboard');
      window.setTimeout(() => setCopiedKey(null), 1800);
    } catch {
      toast.error('Unable to copy');
    }
  };

  const formatHistoryTime = (iso: string) => {
    try {
      return new Date(iso).toLocaleString(undefined, {
        dateStyle: 'medium',
        timeStyle: 'short',
      });
    } catch {
      return iso;
    }
  };

  if (!file) return null;

  const activeDocText =
    activeView === 'SUMMARY' || activeView === 'DETAILED_NOTES'
      ? cachedDocs[activeView] || ''
      : '';
  const activeIsStopped =
    (activeView === 'SUMMARY' || activeView === 'DETAILED_NOTES') &&
    Boolean(stoppedViews[activeView]);
  const activeIsFallback = Boolean(activeDocText && isServiceFallback(activeDocText));

  const navItems: Array<{
    id: ActiveView;
    label: string;
    shortLabel: string;
    icon: React.FC<{ className?: string }>;
  }> = [
    { id: 'SUMMARY', label: 'Executive Overview', shortLabel: 'Overview', icon: FileText },
    { id: 'DETAILED_NOTES', label: 'Detailed Notes', shortLabel: 'Notes', icon: ListChecks },
    { id: 'QUESTION', label: 'Ask Document', shortLabel: 'Q&A', icon: MessageSquare },
    { id: 'HISTORY', label: 'Analysis History', shortLabel: 'History', icon: History },
  ];

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={titleId}
      onCancel={(e) => {
        e.preventDefault();
        handleClose();
      }}
      onClick={(e) => {
        if (e.target === dialogRef.current) handleClose();
      }}
      className="m-auto w-screen h-[100dvh] max-w-none max-h-none md:w-[94vw] md:max-w-5xl md:h-[86vh] md:rounded-2xl bg-[var(--cv-surface)] text-[var(--cv-text)] border-0 md:border md:border-[var(--cv-border)] p-0 overflow-hidden open:flex flex-col"
      style={{ boxShadow: 'var(--cv-shadow-lg)' }}
    >
      {/* Top Header */}
      <header className="px-4 sm:px-6 py-3.5 border-b border-[var(--cv-border)] bg-[var(--cv-surface)] flex items-center justify-between gap-3 shrink-0">
        <div className="flex items-center gap-3 min-w-0">
          <div className="w-9 h-9 rounded-xl bg-[var(--cv-accent-soft)] text-[var(--cv-accent-text)] flex items-center justify-center shrink-0">
            <Sparkles className="w-4 h-4" />
          </div>
          <div className="min-w-0">
            <h1 id={titleId} className="text-sm sm:text-base font-semibold text-[var(--cv-text)] truncate">
              Document Intelligence
            </h1>
            <div className="flex items-center gap-2 text-xs text-[var(--cv-text-secondary)]">
              <span className="truncate max-w-[180px] sm:max-w-md" title={file.fileName}>
                {truncateFileName(file.fileName, 44)}
              </span>
              <span aria-hidden="true">•</span>
              <span className="shrink-0 font-mono">{formatBytes(file.fileSize)}</span>
            </div>
          </div>
        </div>

        <div className="flex items-center gap-2 shrink-0">
          {isAiAuthorized && (
            <button
              type="button"
              disabled={isUpdatingPrivacy || isLoading}
              onClick={() => updatePrivacy({ aiPrivateMode: true, grantConsent: false })}
              className="hidden sm:inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg text-xs font-medium text-[var(--cv-text-secondary)] hover:text-[var(--cv-text)] border border-[var(--cv-border)] hover:bg-[var(--cv-surface-hover)] transition-colors"
              title="Revoke AI consent and return file to Private Mode"
            >
              <Lock className="w-3.5 h-3.5" />
              <span>Set Private</span>
            </button>
          )}
          {isLoading && (
            <Button
              variant="secondary"
              size="sm"
              onClick={handleStopGeneration}
              leftIcon={<Square className="w-3 h-3 fill-current" />}
            >
              Stop
            </Button>
          )}
          <button
            type="button"
            onClick={handleClose}
            className="p-2 rounded-lg text-[var(--cv-text-muted)] hover:text-[var(--cv-text)] hover:bg-[var(--cv-surface-hover)] transition-colors focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--cv-accent)]"
            aria-label="Close Document Intelligence"
          >
            <X className="w-5 h-5" />
          </button>
        </div>
      </header>

      {/* Mobile Horizontal Tabs */}
      {isAiAuthorized && (
        <nav
          aria-label="Analysis modes"
          className="md:hidden flex items-center gap-1.5 px-3 py-2 border-b border-[var(--cv-border)] bg-[var(--cv-surface-subtle)] overflow-x-auto shrink-0"
        >
          {navItems.map((item) => {
            const Icon = item.icon;
            const active = activeView === item.id;
            return (
              <button
                key={item.id}
                type="button"
                disabled={isLoading}
                onClick={() => handleSelectTab(item.id)}
                className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-medium whitespace-nowrap transition-colors shrink-0 ${
                  active
                    ? 'bg-[var(--cv-surface)] text-[var(--cv-accent-text)] border border-[var(--cv-border)] shadow-xs'
                    : 'text-[var(--cv-text-secondary)] hover:text-[var(--cv-text)]'
                } disabled:opacity-50`}
              >
                <Icon className="w-3.5 h-3.5" />
                <span>{item.shortLabel}</span>
              </button>
            );
          })}
        </nav>
      )}

      {/* Split Workspace */}
      <div className="flex-1 flex min-h-0 overflow-hidden">
        {/* Desktop Left Rail */}
        <aside className="hidden md:flex w-64 lg:w-72 border-r border-[var(--cv-border)] bg-[var(--cv-surface-subtle)] flex-col justify-between p-4 shrink-0 overflow-y-auto">
          <div className="space-y-5">
            <div className="p-3.5 rounded-xl bg-[var(--cv-surface)] border border-[var(--cv-border)] space-y-2.5">
              <div className="flex items-center gap-2 text-xs font-medium text-[var(--cv-text)]">
                <BookOpen className="w-3.5 h-3.5 text-[var(--cv-accent-text)] shrink-0" />
                <span className="truncate" title={file.fileName}>
                  {file.fileName}
                </span>
              </div>
              <div className="grid grid-cols-2 gap-2 text-[11px] text-[var(--cv-text-secondary)] pt-2 border-t border-[var(--cv-border)]">
                <div>
                  <span className="block text-[var(--cv-text-muted)]">Size</span>
                  <span className="font-mono text-[var(--cv-text)]">{formatBytes(file.fileSize)}</span>
                </div>
                <div>
                  <span className="block text-[var(--cv-text-muted)]">Uploaded</span>
                  <span className="text-[var(--cv-text)]">{formatDate(file.uploadDate)}</span>
                </div>
              </div>
              <div className="flex items-center gap-1.5 text-[11px] text-[var(--cv-text-secondary)] pt-0.5">
                {isAiAuthorized ? (
                  <>
                    <ShieldCheck className="w-3.5 h-3.5 text-emerald-500 shrink-0" />
                    <span>Groq AI consented</span>
                  </>
                ) : (
                  <>
                    <Lock className="w-3.5 h-3.5 text-[var(--cv-text-muted)] shrink-0" />
                    <span>Private Mode active</span>
                  </>
                )}
              </div>
            </div>

            {isAiAuthorized && (
              <div className="space-y-1">
                {navItems.map((item) => {
                  const Icon = item.icon;
                  const active = activeView === item.id;
                  return (
                    <button
                      key={item.id}
                      type="button"
                      disabled={isLoading}
                      onClick={() => handleSelectTab(item.id)}
                      className={`w-full flex items-center justify-between px-3 py-2.5 rounded-xl text-xs font-medium transition-colors text-left ${
                        active
                          ? 'bg-[var(--cv-surface)] text-[var(--cv-text)] border border-[var(--cv-border)] shadow-xs'
                          : 'text-[var(--cv-text-secondary)] hover:text-[var(--cv-text)] hover:bg-[var(--cv-surface-hover)] border border-transparent'
                      } disabled:opacity-50`}
                    >
                      <span className="flex items-center gap-2.5">
                        <Icon
                          className={`w-4 h-4 ${
                            active ? 'text-[var(--cv-accent-text)]' : 'text-[var(--cv-text-muted)]'
                          }`}
                        />
                        <span>{item.label}</span>
                      </span>
                      {item.id === 'HISTORY' && history.length > 0 && (
                        <span className="px-1.5 py-0.5 rounded-md bg-[var(--cv-surface-subtle)] text-[10px] text-[var(--cv-text-secondary)] font-mono border border-[var(--cv-border)]">
                          {history.length}
                        </span>
                      )}
                    </button>
                  );
                })}
              </div>
            )}
          </div>

          {/* Privacy & Redaction Controls */}
          <div className="p-3.5 rounded-xl bg-[var(--cv-surface)] border border-[var(--cv-border)] space-y-2.5 text-[11px] text-[var(--cv-text-secondary)]">
            <div className="flex items-center justify-between">
              <span className="font-medium text-[var(--cv-text)]">PII Redaction</span>
              <input
                type="checkbox"
                checked={redactionDraft}
                disabled={isUpdatingPrivacy || isLoading}
                onChange={(e) => {
                  const next = e.target.checked;
                  setRedactionDraft(next);
                  if (isAiAuthorized) {
                    updatePrivacy({ piiRedactionEnabled: next });
                  }
                }}
                aria-label="Toggle PII redaction before external AI"
                className="accent-[var(--cv-accent)] w-4 h-4 cursor-pointer"
              />
            </div>
            <p className="leading-relaxed">
              Masks emails, phones, IDs, and cards before sending excerpts to Groq. Cannot guarantee complete anonymization.
            </p>
          </div>
        </aside>

        {/* Right Content Area */}
        <section className="flex-1 flex flex-col min-w-0 min-h-0 bg-[var(--cv-surface)]">
          {!isFileAiSupported(file) ? (
            <div className="flex-1 flex flex-col items-center justify-center p-8 text-center max-w-md mx-auto space-y-3">
              <div className="w-11 h-11 rounded-xl bg-[var(--cv-surface-subtle)] border border-[var(--cv-border)] flex items-center justify-center text-[var(--cv-text-muted)]">
                <FileText className="w-5 h-5" />
              </div>
              <h2 className="text-base font-semibold text-[var(--cv-text)]">
                AI analysis not available
              </h2>
              <p className="text-sm text-[var(--cv-text-secondary)] leading-relaxed">
                AI analysis is not currently available for this file type. You can still preview, download and share this file.
              </p>
              <Button variant="secondary" size="sm" onClick={handleClose}>
                Close
              </Button>
            </div>
          ) : isPrivacyLoading ? (
            <div className="flex-1 flex items-center justify-center p-8 text-sm text-[var(--cv-text-secondary)]">
              Checking document privacy settings...
            </div>
          ) : !isAiAuthorized ? (
            /* Consent & Private Mode Gate */
            <div className="flex-1 overflow-y-auto px-5 sm:px-10 py-8 flex items-center justify-center">
              <div className="max-w-lg w-full space-y-5">
                <div className="w-11 h-11 rounded-xl bg-[var(--cv-accent-soft)] text-[var(--cv-accent-text)] flex items-center justify-center">
                  <ShieldAlert className="w-5 h-5" />
                </div>

                <div className="space-y-1.5">
                  <h2 className="text-lg font-semibold text-[var(--cv-text)]">
                    Enable Document Intelligence for this file?
                  </h2>
                  <p className="text-sm text-[var(--cv-text-secondary)] leading-relaxed">
                    New files start in <strong>Private Mode</strong> so no document content leaves CloudVault without your permission.
                  </p>
                </div>

                <div className="rounded-xl bg-[var(--cv-surface-subtle)] border border-[var(--cv-border)] p-4 space-y-2.5 text-xs text-[var(--cv-text-secondary)] leading-relaxed">
                  <p>
                    <strong className="text-[var(--cv-text)]">What is shared:</strong>{' '}
                    Only relevant retrieved excerpts (not the raw file or your account details) are sent over HTTPS to{' '}
                    <strong className="text-[var(--cv-text)]">
                      Groq ({privacyStatus?.model || 'openai/gpt-oss-20b'})
                    </strong>{' '}
                    to generate summaries, notes, or Q&amp;A answers.
                  </p>
                  <p>
                    <strong className="text-[var(--cv-text)]">Provider retention:</strong>{' '}
                    {privacyStatus?.providerRetentionSummary ||
                      'Free-tier API requests may be subject to Groq retention policies unless Zero Data Retention is configured on the provider account.'}
                  </p>
                  <label className="flex items-start gap-2.5 pt-1.5 border-t border-[var(--cv-border)] cursor-pointer text-[var(--cv-text)]">
                    <input
                      type="checkbox"
                      checked={redactionDraft}
                      onChange={(e) => setRedactionDraft(e.target.checked)}
                      className="mt-0.5 accent-[var(--cv-accent)] w-4 h-4 shrink-0"
                    />
                    <span>
                      <strong>Redact PII before sending</strong> — masks emails, phone numbers, government IDs, and payment cards (reduces risk, does not guarantee complete anonymization).
                    </span>
                  </label>
                </div>

                <div className="flex flex-col sm:flex-row items-stretch sm:items-center gap-2.5 pt-1">
                  <Button
                    variant="primary"
                    size="md"
                    isLoading={isUpdatingPrivacy}
                    onClick={() =>
                      updatePrivacy(
                        {
                          aiPrivateMode: false,
                          piiRedactionEnabled: redactionDraft,
                          grantConsent: true,
                        },
                        true
                      )
                    }
                    leftIcon={<Sparkles className="w-4 h-4" />}
                  >
                    Allow AI for this file
                  </Button>
                  <Button variant="secondary" size="md" onClick={handleClose}>
                    Keep Private
                  </Button>
                </div>
              </div>
            </div>
          ) : (
            <>
              {(activeView === 'SUMMARY' || activeView === 'DETAILED_NOTES') && (
                <div className="px-4 sm:px-7 py-3 border-b border-[var(--cv-border)] flex items-center justify-between gap-3 shrink-0">
                  <div className="flex items-center gap-2 min-w-0">
                    <h2 className="text-sm font-semibold text-[var(--cv-text)]">
                      {activeView === 'SUMMARY' ? 'Executive Overview' : 'Detailed Notes'}
                    </h2>
                    {isLoading && streamingAction === activeView && (
                      <span className="inline-flex items-center gap-1.5 px-2 py-0.5 rounded-full text-[11px] bg-[var(--cv-accent-soft)] text-[var(--cv-accent-text)]">
                        <span className="w-1.5 h-1.5 rounded-full bg-[var(--cv-accent)] animate-pulse" />
                        Streaming
                      </span>
                    )}
                    {activeIsStopped && (
                      <span className="px-2 py-0.5 rounded-full text-[11px] bg-amber-500/15 text-amber-700 dark:text-amber-300">
                        Stopped early
                      </span>
                    )}
                  </div>

                  <div className="flex items-center gap-2 shrink-0">
                    {activeDocText && !isLoading && (
                      <Button
                        variant="ghost"
                        size="sm"
                        onClick={() => handleCopy(activeDocText, activeView)}
                        leftIcon={
                          copiedKey === activeView ? (
                            <Check className="w-3.5 h-3.5 text-emerald-500" />
                          ) : (
                            <Copy className="w-3.5 h-3.5" />
                          )
                        }
                      >
                        {copiedKey === activeView ? 'Copied' : 'Copy'}
                      </Button>
                    )}
                    <Button
                      variant="secondary"
                      size="sm"
                      disabled={isLoading}
                      onClick={() => executeAi(activeView, { regenerate: true })}
                      leftIcon={<RefreshCw className={`w-3.5 h-3.5 ${isLoading ? 'animate-spin' : ''}`} />}
                    >
                      Regenerate
                    </Button>
                  </div>
                </div>
              )}

              <div ref={scrollRef} className="flex-1 overflow-y-auto px-4 sm:px-7 py-6 custom-scrollbar">
                {error && (
                  <div
                    role="alert"
                    className="mb-4 p-3.5 rounded-xl bg-rose-500/10 border border-rose-500/25 text-rose-700 dark:text-rose-200 flex items-start justify-between gap-3 text-xs sm:text-sm"
                  >
                    <div className="flex items-start gap-2.5">
                      <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
                      <span>{error}</span>
                    </div>
                    {(activeView === 'SUMMARY' || activeView === 'DETAILED_NOTES') && !isLoading && (
                      <button
                        type="button"
                        onClick={() => executeAi(activeView, { regenerate: true })}
                        className="text-xs font-medium underline shrink-0"
                      >
                        Retry
                      </button>
                    )}
                  </div>
                )}

                {(activeView === 'SUMMARY' || activeView === 'DETAILED_NOTES') && (
                  <>
                    {isLoading && !activeDocText ? (
                      <div className="space-y-4 py-6">
                        <div className="flex items-center gap-2.5 text-sm text-[var(--cv-accent-text)]">
                          <Sparkles className="w-4 h-4 animate-pulse" />
                          <span>
                            {activeView === 'SUMMARY'
                              ? 'Synthesizing executive overview...'
                              : 'Structuring detailed notes...'}
                          </span>
                        </div>
                        <div className="space-y-2.5">
                          <div className="h-4 w-2/3 rounded bg-[var(--cv-surface-subtle)] animate-pulse" />
                          <div className="h-4 w-full rounded bg-[var(--cv-surface-subtle)] animate-pulse" />
                          <div className="h-4 w-5/6 rounded bg-[var(--cv-surface-subtle)] animate-pulse" />
                          <div className="h-4 w-3/4 rounded bg-[var(--cv-surface-subtle)] animate-pulse" />
                        </div>
                      </div>
                    ) : activeDocText ? (
                      <div className="space-y-4 max-w-3xl">
                        {activeIsFallback && (
                          <div className="p-3 rounded-xl bg-amber-500/10 border border-amber-500/25 text-amber-800 dark:text-amber-200 text-xs flex items-center justify-between gap-2">
                            <span>AI provider is temporarily unavailable or rate-limited.</span>
                            <button
                              type="button"
                              onClick={() => executeAi(activeView, { regenerate: true })}
                              className="underline font-medium shrink-0"
                            >
                              Try again
                            </button>
                          </div>
                        )}
                        <MarkdownView content={activeDocText} />
                      </div>
                    ) : (
                      <div className="py-12 text-center space-y-3">
                        <p className="text-sm text-[var(--cv-text-secondary)]">
                          No analysis generated yet for this view.
                        </p>
                        <Button
                          variant="primary"
                          size="sm"
                          onClick={() => executeAi(activeView, { regenerate: false })}
                          leftIcon={<Sparkles className="w-4 h-4" />}
                        >
                          Generate {activeView === 'SUMMARY' ? 'Overview' : 'Detailed Notes'}
                        </Button>
                      </div>
                    )}
                  </>
                )}

                {activeView === 'QUESTION' && (
                  <div className="space-y-5 max-w-3xl">
                    {qaTurns.length === 0 ? (
                      <div className="py-8 space-y-5">
                        <div className="space-y-1.5">
                          <h2 className="text-base font-semibold text-[var(--cv-text)]">Ask this document</h2>
                          <p className="text-xs sm:text-sm text-[var(--cv-text-secondary)]">
                            Ask specific questions and receive answers grounded in ranked document sections.
                          </p>
                        </div>
                        <div className="space-y-2">
                          <p className="text-xs font-medium text-[var(--cv-text-muted)]">
                            Suggested questions
                          </p>
                          <div className="flex flex-col gap-2">
                            {SUGGESTED_QUESTIONS.map((q) => (
                              <button
                                key={q}
                                type="button"
                                disabled={isLoading}
                                onClick={() => executeAi('QUESTION', { question: q })}
                                className="flex items-center justify-between gap-2 p-3 rounded-xl bg-[var(--cv-surface-subtle)] hover:bg-[var(--cv-surface-hover)] border border-[var(--cv-border)] text-left text-xs sm:text-sm text-[var(--cv-text)] transition-colors"
                              >
                                <span>{q}</span>
                                <ChevronRight className="w-4 h-4 text-[var(--cv-text-muted)] shrink-0" />
                              </button>
                            ))}
                          </div>
                        </div>
                      </div>
                    ) : (
                      <div className="space-y-5">
                        {qaTurns.map((turn) => (
                          <div key={turn.id} className="space-y-2.5">
                            <div className="flex justify-end">
                              <div className="max-w-[85%] rounded-2xl rounded-tr-sm bg-[var(--cv-accent)] text-white px-4 py-2.5 text-xs sm:text-sm">
                                {turn.question}
                              </div>
                            </div>
                            <div className="rounded-2xl rounded-tl-sm bg-[var(--cv-surface-subtle)] border border-[var(--cv-border)] p-4 space-y-2">
                              <div className="flex items-center justify-between gap-2 text-[11px] text-[var(--cv-text-secondary)]">
                                <span className="inline-flex items-center gap-1.5 font-medium text-[var(--cv-accent-text)]">
                                  <Sparkles className="w-3.5 h-3.5" />
                                  CloudVault AI
                                  {turn.isStreaming && (
                                    <span className="animate-pulse">• Answering...</span>
                                  )}
                                  {turn.isStopped && (
                                    <span className="text-amber-600 dark:text-amber-300">• Stopped</span>
                                  )}
                                </span>
                                {turn.answer && !turn.isStreaming && (
                                  <button
                                    type="button"
                                    onClick={() => handleCopy(turn.answer, turn.id)}
                                    className="inline-flex items-center gap-1 text-[var(--cv-text-muted)] hover:text-[var(--cv-text)] transition-colors"
                                  >
                                    {copiedKey === turn.id ? (
                                      <>
                                        <Check className="w-3 h-3 text-emerald-500" />
                                        <span>Copied</span>
                                      </>
                                    ) : (
                                      <>
                                        <Copy className="w-3 h-3" />
                                        <span>Copy</span>
                                      </>
                                    )}
                                  </button>
                                )}
                              </div>
                              {turn.answer ? (
                                <MarkdownView content={turn.answer} />
                              ) : (
                                <div className="flex items-center gap-2 text-xs text-[var(--cv-text-secondary)] py-1">
                                  <span className="w-2 h-2 rounded-full bg-[var(--cv-accent)] animate-pulse" />
                                  <span>Searching relevant sections...</span>
                                </div>
                              )}
                            </div>
                          </div>
                        ))}
                      </div>
                    )}
                  </div>
                )}

                {activeView === 'HISTORY' && (
                  <div className="space-y-4 max-w-3xl">
                    <div className="flex items-center justify-between">
                      <h2 className="text-sm font-semibold text-[var(--cv-text)]">Saved Analysis History</h2>
                      <Button
                        variant="ghost"
                        size="sm"
                        onClick={() => loadHistory(file.id)}
                        disabled={isHistoryLoading}
                        leftIcon={<RefreshCw className={`w-3.5 h-3.5 ${isHistoryLoading ? 'animate-spin' : ''}`} />}
                      >
                        Refresh
                      </Button>
                    </div>

                    {isHistoryLoading && history.length === 0 ? (
                      <div className="py-10 text-center text-xs text-[var(--cv-text-secondary)]">
                        Loading history...
                      </div>
                    ) : history.length === 0 ? (
                      <div className="py-12 text-center text-sm text-[var(--cv-text-secondary)]">
                        No saved analyses for this document yet.
                      </div>
                    ) : (
                      <div className="space-y-3">
                        {history.map((item) => (
                          <div
                            key={item.id}
                            className="rounded-xl bg-[var(--cv-surface-subtle)] border border-[var(--cv-border)] p-4 space-y-2.5"
                          >
                            <div className="flex items-center justify-between gap-2 text-xs">
                              <span className="px-2 py-0.5 rounded-md bg-[var(--cv-accent-soft)] text-[var(--cv-accent-text)] font-medium">
                                {item.action}
                              </span>
                              <span className="inline-flex items-center gap-1 text-[var(--cv-text-muted)]">
                                <Clock className="w-3 h-3" />
                                {formatHistoryTime(item.createdAt)}
                              </span>
                            </div>
                            {item.question && (
                              <p className="text-xs font-medium text-[var(--cv-text)] bg-[var(--cv-surface)] px-3 py-2 rounded-lg border border-[var(--cv-border)]">
                                Q: {item.question}
                              </p>
                            )}
                            <div className="max-h-60 overflow-y-auto pr-1 custom-scrollbar">
                              <MarkdownView content={item.response} />
                            </div>
                          </div>
                        ))}
                      </div>
                    )}
                  </div>
                )}
              </div>

              {activeView === 'QUESTION' && (
                <form
                  onSubmit={(e) => {
                    e.preventDefault();
                    executeAi('QUESTION', { question: questionInput });
                  }}
                  className="p-3 sm:p-4 border-t border-[var(--cv-border)] bg-[var(--cv-surface)] shrink-0"
                >
                  <div className="flex items-center gap-2 max-w-3xl">
                    <input
                      type="text"
                      value={questionInput}
                      onChange={(e) => setQuestionInput(e.target.value)}
                      disabled={isLoading}
                      placeholder="Ask a specific question about this document..."
                      className="flex-1 min-w-0 rounded-xl bg-[var(--cv-surface-subtle)] text-[var(--cv-text)] placeholder:text-[var(--cv-text-muted)] text-xs sm:text-sm px-3.5 py-2.5 border border-[var(--cv-border)] focus:border-[var(--cv-accent)] focus:ring-2 focus:ring-[var(--cv-accent)]/20 focus:outline-none"
                    />
                    <Button
                      type="submit"
                      variant="primary"
                      size="md"
                      disabled={isLoading || !questionInput.trim()}
                      leftIcon={<Send className="w-3.5 h-3.5" />}
                    >
                      Ask
                    </Button>
                  </div>
                </form>
              )}
            </>
          )}
        </section>
      </div>
    </dialog>
  );
};
