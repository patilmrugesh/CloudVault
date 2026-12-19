import React, { useState, useRef, useEffect, useMemo, useCallback } from 'react';
import { Link } from 'react-router-dom';
import api from '../services/api';
import type { FileMetadata } from '../types';
import { useToast } from '../context/useToast';
import {
  UploadCloud,
  Download,
  Share2,
  Trash2,
  Sparkles,
  Search,
  ArrowUpDown,
  Pause,
  Play,
  RotateCcw,
  X,
  LayoutList,
  LayoutGrid,
  HardDrive,
  Clock,
  Lock,
  Eye,
} from 'lucide-react';
import { Button } from '../components/ui/Button';
import { IconButton } from '../components/ui/IconButton';
import { Checkbox } from '../components/ui/Checkbox';
import { ConfirmDialog } from '../components/ui/ConfirmDialog';
import { EmptyState } from '../components/ui/EmptyState';
import { Skeleton } from '../components/ui/Skeleton';
import { Badge } from '../components/ui/Badge';
import { FileIcon } from '../components/FileIcon';
import { ShareModal } from '../components/ShareModal';
import { DocumentAiModal } from '../components/DocumentAiModal';
import { FilePreviewModal } from '../components/FilePreviewModal';
import { formatBytes, formatDate, truncateFileName } from '../utils/formatters';
import { isFileAiSupported } from '../utils/fileCapabilities';

type SortField = 'name' | 'size' | 'date';
type SortOrder = 'asc' | 'desc';
type ViewMode = 'list' | 'grid';

const CHUNK_SIZE = 2 * 1024 * 1024;
const delay = (ms: number) => new Promise((res) => setTimeout(res, ms));

export const Dashboard: React.FC = () => {
  const { toast } = useToast();

  const [files, setFiles] = useState<FileMetadata[]>([]);
  const [isLoadingFiles, setIsLoadingFiles] = useState(true);

  const [searchQuery, setSearchQuery] = useState('');
  const [sortField, setSortField] = useState<SortField>('date');
  const [sortOrder, setSortOrder] = useState<SortOrder>('desc');
  const [viewMode, setViewMode] = useState<ViewMode>('list');
  const [isDragging, setIsDragging] = useState(false);

  // Upload state
  const [selectedUploadFile, setSelectedUploadFile] = useState<File | null>(null);
  const [uploadStatus, setUploadStatus] = useState<'idle' | 'uploading' | 'paused' | 'error'>('idle');
  const [uploadProgress, setUploadProgress] = useState(0);
  const [uploadSessionId, setUploadSessionId] = useState<string | null>(null);
  const [uploadErrorMessage, setUploadErrorMessage] = useState<string | null>(null);
  const uploadStatusRef = useRef(uploadStatus);
  const fileInputRef = useRef<HTMLInputElement>(null);

  // Selection
  const [selectedIds, setSelectedIds] = useState<Set<number>>(new Set());

  // Modals
  const [shareTargetFile, setShareTargetFile] = useState<FileMetadata | null>(null);
  const [isShareModalOpen, setIsShareModalOpen] = useState(false);
  const [aiTargetFile, setAiTargetFile] = useState<FileMetadata | null>(null);
  const [isAiModalOpen, setIsAiModalOpen] = useState(false);
  const [previewTargetFile, setPreviewTargetFile] = useState<FileMetadata | null>(null);
  const [isPreviewOpen, setIsPreviewOpen] = useState(false);

  // Delete dialogs
  const [singleDeleteTarget, setSingleDeleteTarget] = useState<FileMetadata | null>(null);
  const [isSingleDeleteLoading, setIsSingleDeleteLoading] = useState(false);
  const [isBulkDeleteModalOpen, setIsBulkDeleteModalOpen] = useState(false);
  const [isBulkDeleteLoading, setIsBulkDeleteLoading] = useState(false);

  useEffect(() => {
    uploadStatusRef.current = uploadStatus;
  }, [uploadStatus]);

  const refreshFiles = useCallback(async () => {
    try {
      const res = await api.get('/files/list');
      setFiles(Array.isArray(res.data) ? res.data : []);
    } catch (err: unknown) {
      const errObj = err as { response?: { data?: unknown } };
      const msg =
        typeof errObj.response?.data === 'string'
          ? errObj.response.data
          : 'Failed to refresh files';
      toast.error(msg);
    }
  }, [toast]);

  useEffect(() => {
    let ignore = false;
    api
      .get('/files/list')
      .then((res) => {
        if (!ignore) setFiles(Array.isArray(res.data) ? res.data : []);
      })
      .catch(() => {
        if (!ignore) setFiles([]);
      })
      .finally(() => {
        if (!ignore) setIsLoadingFiles(false);
      });
    return () => {
      ignore = true;
    };
  }, []);

  const totalUsedBytes = useMemo(
    () => files.reduce((acc, f) => acc + (f.fileSize || 0), 0),
    [files]
  );

  const recentFiles = useMemo(() => {
    return [...files]
      .sort((a, b) => (new Date(b.uploadDate).getTime() || 0) - (new Date(a.uploadDate).getTime() || 0))
      .slice(0, 4);
  }, [files]);

  const filteredFiles = useMemo(() => {
    let result = files;
    if (searchQuery.trim()) {
      const q = searchQuery.toLowerCase().trim();
      result = result.filter((f) => f.fileName.toLowerCase().includes(q));
    }

    return [...result].sort((a, b) => {
      if (sortField === 'name') {
        const cmp = a.fileName.localeCompare(b.fileName);
        return sortOrder === 'asc' ? cmp : -cmp;
      }
      if (sortField === 'size') {
        const diff = a.fileSize - b.fileSize;
        return sortOrder === 'asc' ? diff : -diff;
      }
      const dateA = new Date(a.uploadDate).getTime() || 0;
      const dateB = new Date(b.uploadDate).getTime() || 0;
      return sortOrder === 'asc' ? dateA - dateB : dateB - dateA;
    });
  }, [files, searchQuery, sortField, sortOrder]);

  const handleToggleSelect = (id: number) => {
    setSelectedIds((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  };

  const handleSelectAllFiltered = () => {
    if (selectedIds.size === filteredFiles.length && filteredFiles.length > 0) {
      setSelectedIds(new Set());
    } else {
      setSelectedIds(new Set(filteredFiles.map((f) => f.id)));
    }
  };

  const isAllSelected = filteredFiles.length > 0 && selectedIds.size === filteredFiles.length;
  const isPartiallySelected = selectedIds.size > 0 && selectedIds.size < filteredFiles.length;

  const startOrResumeUpload = async (sessionId?: string, overrideFile?: File) => {
    const fileToUpload = overrideFile || selectedUploadFile;
    if (!fileToUpload) return;

    setSelectedUploadFile(fileToUpload);
    setUploadStatus('uploading');
    uploadStatusRef.current = 'uploading';
    setUploadErrorMessage(null);

    let currentSessionId = sessionId || uploadSessionId;

    try {
      let missingChunks: number[] = [];
      let totalChunks = 0;
      let uploadedCount = 0;

      if (!currentSessionId) {
        setUploadProgress(0);
        const initRes = await api.post('/files/upload/init', {
          filename: fileToUpload.name,
          contentType: fileToUpload.type || 'application/octet-stream',
          totalSize: fileToUpload.size,
        });
        currentSessionId = initRes.data.sessionId;
        totalChunks = initRes.data.totalChunks;
        setUploadSessionId(currentSessionId);
        missingChunks = Array.from({ length: totalChunks }, (_, i) => i);
      } else {
        const statusRes = await api.get(`/files/upload/${currentSessionId}/status`);
        totalChunks = statusRes.data.totalChunks;
        const uploaded = statusRes.data.uploadedChunks as number[];
        missingChunks = Array.from({ length: totalChunks }, (_, i) => i).filter(
          (i) => !uploaded.includes(i)
        );
        uploadedCount = uploaded.length;
        setUploadProgress(Math.round((uploadedCount / totalChunks) * 100));
      }

      for (const i of missingChunks) {
        if ((uploadStatusRef.current as string) === 'paused') return;

        const start = i * CHUNK_SIZE;
        const end = Math.min(start + CHUNK_SIZE, fileToUpload.size);
        const chunk = fileToUpload.slice(start, end);
        const formData = new FormData();
        formData.append('chunk', chunk);

        let success = false;
        let retries = 0;
        const backoff = [1000, 2000, 4000];
        while (!success && retries <= 3) {
          try {
            await api.put(
              `/files/upload/chunk?sessionId=${currentSessionId}&chunkIndex=${i}`,
              formData,
              { headers: { 'Content-Type': 'multipart/form-data' } }
            );
            success = true;
          } catch (err) {
            if (retries === 3) throw err;
            await delay(backoff[retries]);
            retries++;
          }
        }

        uploadedCount++;
        setUploadProgress(Math.round((uploadedCount / totalChunks) * 100));
      }

      if (uploadStatusRef.current === 'uploading') {
        await api.post(`/files/upload/${currentSessionId}/commit`);
        setUploadStatus('idle');
        setUploadSessionId(null);
        setUploadProgress(0);
        setSelectedUploadFile(null);
        if (fileInputRef.current) fileInputRef.current.value = '';
        toast.success(`Uploaded "${truncateFileName(fileToUpload.name, 28)}"`);
        await refreshFiles();
      }
    } catch (err: unknown) {
      setUploadStatus('error');
      const errObj = err as { response?: { data?: unknown } };
      const msg =
        typeof errObj.response?.data === 'string'
          ? errObj.response.data
          : 'Upload interrupted. You can retry or resume.';
      setUploadErrorMessage(msg);
      toast.error(msg);
    }
  };

  const handleFileSelect = (e: React.ChangeEvent<HTMLInputElement>) => {
    const picked = e.target.files?.[0];
    if (picked) {
      setUploadSessionId(null);
      startOrResumeUpload(undefined, picked);
    }
  };

  const handleDrop = (e: React.DragEvent<HTMLDivElement>) => {
    e.preventDefault();
    setIsDragging(false);
    const dropped = e.dataTransfer.files?.[0];
    if (dropped) {
      setUploadSessionId(null);
      startOrResumeUpload(undefined, dropped);
    }
  };

  const handleDismissUpload = () => {
    setUploadStatus('idle');
    setUploadSessionId(null);
    setUploadProgress(0);
    setSelectedUploadFile(null);
    setUploadErrorMessage(null);
    if (fileInputRef.current) fileInputRef.current.value = '';
  };

  const handleDownload = async (file: FileMetadata) => {
    try {
      const response = await api.get(`/files/download/${file.id}`, { responseType: 'blob' });
      const url = window.URL.createObjectURL(new Blob([response.data]));
      const link = document.createElement('a');
      link.href = url;
      link.setAttribute('download', file.fileName);
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.URL.revokeObjectURL(url);
      toast.success(`Downloading "${truncateFileName(file.fileName, 24)}"`);
    } catch {
      toast.error('Download failed. Please try again.');
    }
  };

  const confirmSingleDelete = async () => {
    if (!singleDeleteTarget) return;
    setIsSingleDeleteLoading(true);
    try {
      await api.delete(`/files/${singleDeleteTarget.id}`);
      toast.success(`"${singleDeleteTarget.fileName}" deleted.`);
      setSelectedIds((prev) => {
        const next = new Set(prev);
        next.delete(singleDeleteTarget.id);
        return next;
      });
      setSingleDeleteTarget(null);
      await refreshFiles();
    } catch (err: unknown) {
      const errObj = err as { response?: { data?: unknown } };
      const msg =
        typeof errObj.response?.data === 'string'
          ? errObj.response.data
          : 'Failed to delete file';
      toast.error(msg);
    } finally {
      setIsSingleDeleteLoading(false);
    }
  };

  const confirmBulkDelete = async () => {
    if (selectedIds.size === 0) return;
    setIsBulkDeleteLoading(true);
    const idsToDelete = Array.from(selectedIds);
    const results = await Promise.allSettled(idsToDelete.map((id) => api.delete(`/files/${id}`)));
    const failedIds: number[] = [];
    let successCount = 0;
    results.forEach((res, idx) => {
      if (res.status === 'fulfilled') successCount++;
      else failedIds.push(idsToDelete[idx]);
    });

    if (failedIds.length === 0) {
      toast.success(`Deleted ${successCount} ${successCount === 1 ? 'file' : 'files'}.`);
      setSelectedIds(new Set());
    } else if (successCount > 0) {
      toast.warning(`Deleted ${successCount} files; ${failedIds.length} failed.`);
      setSelectedIds(new Set(failedIds));
    } else {
      toast.error('Failed to delete selected files.');
    }

    setIsBulkDeleteLoading(false);
    setIsBulkDeleteModalOpen(false);
    await refreshFiles();
  };

  const openAiWorkspace = (file: FileMetadata) => {
    setAiTargetFile(file);
    setIsAiModalOpen(true);
  };

  const openPreview = (file: FileMetadata) => {
    setPreviewTargetFile(file);
    setIsPreviewOpen(true);
  };

  return (
    <div
      className="space-y-6 relative"
      onDragOver={(e) => {
        e.preventDefault();
        setIsDragging(true);
      }}
      onDragLeave={(e) => {
        if (e.currentTarget === e.target) setIsDragging(false);
      }}
      onDrop={handleDrop}
    >
      {/* Hidden File Input */}
      <input
        ref={fileInputRef}
        type="file"
        onChange={handleFileSelect}
        className="sr-only"
        aria-label="Select file to upload"
      />

      {/* Drag-and-drop overlay */}
      {isDragging && (
        <div className="fixed inset-0 z-40 bg-[var(--cv-accent)]/10 backdrop-blur-xs border-2 border-dashed border-[var(--cv-accent)] flex items-center justify-center pointer-events-none">
          <div className="px-6 py-4 rounded-2xl bg-[var(--cv-surface)] border border-[var(--cv-border)] text-center shadow-lg">
            <UploadCloud className="w-8 h-8 text-[var(--cv-accent-text)] mx-auto mb-2" />
            <p className="text-sm font-semibold text-[var(--cv-text)]">Drop file to upload</p>
            <p className="text-xs text-[var(--cv-text-secondary)]">
              Encrypted &amp; chunked automatically
            </p>
          </div>
        </div>
      )}

      {/* Top Action & Search Bar */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        <div className="flex items-center gap-2.5 flex-wrap">
          <Button
            variant="primary"
            size="md"
            onClick={() => fileInputRef.current?.click()}
            disabled={uploadStatus === 'uploading'}
            leftIcon={<UploadCloud className="w-4 h-4" />}
          >
            Upload file
          </Button>

          <Link
            to="/insights"
            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-medium text-[var(--cv-text-secondary)] hover:text-[var(--cv-text)] bg-[var(--cv-surface)] border border-[var(--cv-border)] transition-colors"
          >
            <HardDrive className="w-3.5 h-3.5" />
            <span>{formatBytes(totalUsedBytes)} used</span>
          </Link>
        </div>

        <div className="flex items-center gap-2 flex-wrap sm:flex-nowrap">
          <div className="relative flex-1 sm:w-64 min-w-0">
            <Search className="w-4 h-4 text-[var(--cv-text-muted)] absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
            <input
              type="search"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Search files..."
              aria-label="Search files"
              className="w-full rounded-lg bg-[var(--cv-surface)] text-[var(--cv-text)] placeholder:text-[var(--cv-text-muted)] text-sm py-1.5 pl-9 pr-8 border border-[var(--cv-border)] hover:border-[var(--cv-border-strong)] focus:border-[var(--cv-accent)] focus:ring-2 focus:ring-[var(--cv-accent)]/20 focus:outline-none transition-colors"
            />
            {searchQuery && (
              <button
                type="button"
                onClick={() => setSearchQuery('')}
                className="absolute right-2.5 top-1/2 -translate-y-1/2 text-[var(--cv-text-muted)] hover:text-[var(--cv-text)]"
                aria-label="Clear search"
              >
                <X className="w-3.5 h-3.5" />
              </button>
            )}
          </div>

          <div className="relative shrink-0">
            <select
              aria-label="Sort files"
              value={`${sortField}-${sortOrder}`}
              onChange={(e) => {
                const [field, order] = e.target.value.split('-') as [SortField, SortOrder];
                setSortField(field);
                setSortOrder(order);
              }}
              className="rounded-lg bg-[var(--cv-surface)] text-[var(--cv-text)] text-xs font-medium py-2 pl-3 pr-7 border border-[var(--cv-border)] hover:border-[var(--cv-border-strong)] focus:outline-none focus:border-[var(--cv-accent)] appearance-none cursor-pointer"
            >
              <option value="date-desc">Newest</option>
              <option value="date-asc">Oldest</option>
              <option value="name-asc">Name A–Z</option>
              <option value="name-desc">Name Z–A</option>
              <option value="size-desc">Largest</option>
              <option value="size-asc">Smallest</option>
            </select>
            <ArrowUpDown className="w-3.5 h-3.5 text-[var(--cv-text-muted)] absolute right-2 top-1/2 -translate-y-1/2 pointer-events-none" />
          </div>

          <div
            className="inline-flex rounded-lg border border-[var(--cv-border)] bg-[var(--cv-surface)] p-0.5 shrink-0"
            role="group"
            aria-label="File view mode"
          >
            <button
              type="button"
              onClick={() => setViewMode('list')}
              aria-label="List view"
              aria-pressed={viewMode === 'list'}
              className={`p-1.5 rounded-md transition-colors ${
                viewMode === 'list'
                  ? 'bg-[var(--cv-surface-subtle)] text-[var(--cv-text)]'
                  : 'text-[var(--cv-text-muted)] hover:text-[var(--cv-text)]'
              }`}
            >
              <LayoutList className="w-4 h-4" />
            </button>
            <button
              type="button"
              onClick={() => setViewMode('grid')}
              aria-label="Grid view"
              aria-pressed={viewMode === 'grid'}
              className={`p-1.5 rounded-md transition-colors ${
                viewMode === 'grid'
                  ? 'bg-[var(--cv-surface-subtle)] text-[var(--cv-text)]'
                  : 'text-[var(--cv-text-muted)] hover:text-[var(--cv-text)]'
              }`}
            >
              <LayoutGrid className="w-4 h-4" />
            </button>
          </div>
        </div>
      </div>

      {/* Compact Transfer Bar (only visible during active/paused/failed upload) */}
      {selectedUploadFile && uploadStatus !== 'idle' && (
        <div
          className="rounded-xl bg-[var(--cv-surface)] border border-[var(--cv-border)] p-3.5 flex flex-col sm:flex-row sm:items-center justify-between gap-3"
          style={{ boxShadow: 'var(--cv-shadow-sm)' }}
        >
          <div className="min-w-0 flex-1 space-y-1.5">
            <div className="flex items-center justify-between gap-2 text-xs">
              <span className="font-medium text-[var(--cv-text)] truncate">
                {selectedUploadFile.name}
              </span>
              <span className="font-mono text-[var(--cv-text-secondary)] shrink-0">
                {uploadStatus === 'error'
                  ? 'Failed'
                  : uploadStatus === 'paused'
                  ? `Paused (${uploadProgress}%)`
                  : `${uploadProgress}%`}
              </span>
            </div>
            <div className="w-full h-1.5 rounded-full bg-[var(--cv-surface-subtle)] overflow-hidden">
              <div
                className={`h-full transition-all duration-200 ${
                  uploadStatus === 'error'
                    ? 'bg-rose-500'
                    : uploadStatus === 'paused'
                    ? 'bg-amber-500'
                    : 'bg-[var(--cv-accent)]'
                }`}
                style={{ width: `${uploadProgress}%` }}
              />
            </div>
            {uploadErrorMessage && (
              <p className="text-xs text-rose-600 dark:text-rose-400">{uploadErrorMessage}</p>
            )}
          </div>

          <div className="flex items-center gap-2 shrink-0">
            {uploadStatus === 'uploading' && (
              <Button
                variant="secondary"
                size="sm"
                onClick={() => setUploadStatus('paused')}
                leftIcon={<Pause className="w-3.5 h-3.5" />}
              >
                Pause
              </Button>
            )}
            {uploadStatus === 'paused' && (
              <Button
                variant="primary"
                size="sm"
                onClick={() => uploadSessionId && startOrResumeUpload(uploadSessionId)}
                leftIcon={<Play className="w-3.5 h-3.5" />}
              >
                Resume
              </Button>
            )}
            {uploadStatus === 'error' && (
              <Button
                variant="primary"
                size="sm"
                onClick={() => startOrResumeUpload(uploadSessionId || undefined)}
                leftIcon={<RotateCcw className="w-3.5 h-3.5" />}
              >
                Retry
              </Button>
            )}
            {uploadStatus !== 'uploading' && (
              <IconButton
                variant="ghost"
                size="sm"
                aria-label="Dismiss transfer"
                icon={<X className="w-4 h-4" />}
                onClick={handleDismissUpload}
              />
            )}
          </div>
        </div>
      )}

      {/* Recent Files Strip (hidden when searching or loading) */}
      {!isLoadingFiles && !searchQuery.trim() && recentFiles.length > 0 && (
        <section aria-label="Recent files" className="space-y-2.5">
          <div className="flex items-center gap-1.5 text-xs font-medium text-[var(--cv-text-secondary)]">
            <Clock className="w-3.5 h-3.5" />
            <span>Recent</span>
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3">
            {recentFiles.map((file) => (
              <div
                key={`recent-${file.id}`}
                className="rounded-xl bg-[var(--cv-surface)] border border-[var(--cv-border)] p-3.5 flex items-center justify-between gap-2.5 hover:border-[var(--cv-border-strong)] transition-colors"
              >
                <div className="flex items-center gap-2.5 min-w-0">
                  <FileIcon fileName={file.fileName} size={18} />
                  <div className="min-w-0">
                    <button
                      type="button"
                      onClick={() => openPreview(file)}
                      className="text-xs font-medium text-[var(--cv-text)] hover:text-[var(--cv-accent-text)] truncate block text-left max-w-full"
                      title={file.fileName}
                    >
                      {file.fileName}
                    </button>
                    <p className="text-[11px] text-[var(--cv-text-muted)]">
                      {formatBytes(file.fileSize)}
                    </p>
                  </div>
                </div>
                <div className="flex items-center gap-0.5 shrink-0">
                  <IconButton
                    variant="ghost"
                    size="sm"
                    aria-label={`Preview ${file.fileName}`}
                    title="Preview file"
                    icon={<Eye className="w-3.5 h-3.5" />}
                    onClick={() => openPreview(file)}
                  />
                  {isFileAiSupported(file) && (
                    <IconButton
                      variant="ghost"
                      size="sm"
                      aria-label={`Analyze ${file.fileName}`}
                      title="Open Document Intelligence"
                      icon={<Sparkles className="w-3.5 h-3.5 text-[var(--cv-accent-text)]" />}
                      onClick={() => openAiWorkspace(file)}
                    />
                  )}
                </div>
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Bulk Action Bar */}
      {selectedIds.size > 0 && (
        <div className="px-4 py-2.5 rounded-xl bg-[var(--cv-accent-soft)] border border-[var(--cv-accent)]/20 flex items-center justify-between gap-3 text-xs">
          <div className="flex items-center gap-2.5">
            <Badge variant="primary" size="md">
              {selectedIds.size} selected
            </Badge>
            <button
              type="button"
              onClick={() => setSelectedIds(new Set())}
              className="text-[var(--cv-text-secondary)] hover:text-[var(--cv-text)] underline"
            >
              Clear
            </button>
          </div>
          <Button
            variant="destructive"
            size="sm"
            onClick={() => setIsBulkDeleteModalOpen(true)}
            leftIcon={<Trash2 className="w-3.5 h-3.5" />}
          >
            Delete
          </Button>
        </div>
      )}

      {/* Files Workspace */}
      <section aria-label="Files">
        {isLoadingFiles ? (
          <div className="rounded-xl bg-[var(--cv-surface)] border border-[var(--cv-border)] p-5 space-y-4">
            {Array.from({ length: 4 }).map((_, i) => (
              <div key={i} className="flex items-center gap-4">
                <Skeleton className="w-5 h-5" />
                <Skeleton className="w-8 h-8 rounded-lg" />
                <Skeleton className="flex-1 h-4" />
                <Skeleton className="w-20 h-4 hidden sm:block" />
                <Skeleton className="w-24 h-7" />
              </div>
            ))}
          </div>
        ) : filteredFiles.length === 0 ? (
          <div className="rounded-xl bg-[var(--cv-surface)] border border-[var(--cv-border)]">
            {files.length === 0 ? (
              <EmptyState
                icon={<UploadCloud className="w-6 h-6 text-[var(--cv-accent-text)]" />}
                title="No files yet"
                description="Drag and drop a file anywhere here, or upload a document to store it securely and analyze it with AI."
                action={
                  <Button
                    variant="primary"
                    size="md"
                    onClick={() => fileInputRef.current?.click()}
                    leftIcon={<UploadCloud className="w-4 h-4" />}
                  >
                    Upload your first file
                  </Button>
                }
              />
            ) : (
              <EmptyState
                icon={<Search className="w-6 h-6" />}
                title="No matching files"
                description={`No files match "${searchQuery}".`}
                action={
                  <Button variant="secondary" size="sm" onClick={() => setSearchQuery('')}>
                    Clear search
                  </Button>
                }
              />
            )}
          </div>
        ) : viewMode === 'grid' ? (
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-3.5">
            {filteredFiles.map((file) => {
              const isSelected = selectedIds.has(file.id);
              return (
                <div
                  key={file.id}
                  onDoubleClick={() => openPreview(file)}
                  className={`rounded-xl bg-[var(--cv-surface)] border p-4 flex flex-col justify-between gap-4 transition-colors ${
                    isSelected
                      ? 'border-[var(--cv-accent)] bg-[var(--cv-accent-soft)]'
                      : 'border-[var(--cv-border)] hover:border-[var(--cv-border-strong)]'
                  }`}
                >
                  <div className="flex items-start justify-between gap-3">
                    <div className="flex items-center gap-3 min-w-0">
                      <FileIcon fileName={file.fileName} size={22} />
                      <div className="min-w-0">
                        <button
                          type="button"
                          onClick={() => openPreview(file)}
                          className="text-sm font-medium text-[var(--cv-text)] hover:text-[var(--cv-accent-text)] truncate block text-left max-w-full"
                          title={file.fileName}
                        >
                          {file.fileName}
                        </button>
                        <p className="text-xs text-[var(--cv-text-muted)] mt-0.5">
                          {formatBytes(file.fileSize)} • {formatDate(file.uploadDate)}
                        </p>
                      </div>
                    </div>
                    <Checkbox
                      checked={isSelected}
                      onChange={() => handleToggleSelect(file.id)}
                      aria-label={`Select ${file.fileName}`}
                    />
                  </div>

                  <div className="flex items-center justify-between pt-3 border-t border-[var(--cv-border)]">
                    <div className="flex items-center gap-1.5">
                      <button
                        type="button"
                        onClick={() => openPreview(file)}
                        className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-xs font-medium text-[var(--cv-text-secondary)] hover:text-[var(--cv-text)] bg-[var(--cv-surface-subtle)] transition-colors"
                      >
                        <Eye className="w-3.5 h-3.5" />
                        <span>Preview</span>
                      </button>
                      {isFileAiSupported(file) && (
                        <button
                          type="button"
                          onClick={() => openAiWorkspace(file)}
                          className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-xs font-medium text-[var(--cv-accent-text)] bg-[var(--cv-accent-soft)] hover:opacity-85 transition-opacity"
                        >
                          <Sparkles className="w-3.5 h-3.5" />
                          <span>Analyze</span>
                        </button>
                      )}
                    </div>

                    <div className="flex items-center gap-1">
                      <IconButton
                        variant="ghost"
                        size="sm"
                        aria-label={`Share ${file.fileName}`}
                        icon={<Share2 className="w-4 h-4" />}
                        onClick={() => {
                          setShareTargetFile(file);
                          setIsShareModalOpen(true);
                        }}
                      />
                      <IconButton
                        variant="ghost"
                        size="sm"
                        aria-label={`Download ${file.fileName}`}
                        icon={<Download className="w-4 h-4" />}
                        onClick={() => handleDownload(file)}
                      />
                      <IconButton
                        variant="destructive"
                        size="sm"
                        aria-label={`Delete ${file.fileName}`}
                        icon={<Trash2 className="w-4 h-4" />}
                        onClick={() => setSingleDeleteTarget(file)}
                      />
                    </div>
                  </div>
                </div>
              );
            })}
          </div>
        ) : (
          <div className="rounded-xl bg-[var(--cv-surface)] border border-[var(--cv-border)] overflow-hidden">
            <div className="overflow-x-auto">
              <table className="w-full text-left border-collapse text-sm">
                <thead>
                  <tr className="border-b border-[var(--cv-border)] bg-[var(--cv-surface-subtle)] text-xs font-medium text-[var(--cv-text-secondary)]">
                    <th className="py-2.5 px-4 w-10 text-center">
                      <Checkbox
                        checked={isAllSelected}
                        indeterminate={isPartiallySelected}
                        onChange={handleSelectAllFiltered}
                        aria-label="Select all files"
                      />
                    </th>
                    <th className="py-2.5 px-3">Name</th>
                    <th className="py-2.5 px-3 hidden sm:table-cell w-28">Size</th>
                    <th className="py-2.5 px-3 hidden md:table-cell w-36">Uploaded</th>
                    <th className="py-2.5 px-4 text-right w-44">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-[var(--cv-border)]">
                  {filteredFiles.map((file) => {
                    const isSelected = selectedIds.has(file.id);
                    return (
                      <tr
                        key={file.id}
                        onDoubleClick={() => openPreview(file)}
                        className={`transition-colors ${
                          isSelected
                            ? 'bg-[var(--cv-accent-soft)]'
                            : 'hover:bg-[var(--cv-surface-hover)]'
                        }`}
                      >
                        <td className="py-3 px-4 text-center">
                          <Checkbox
                            checked={isSelected}
                            onChange={() => handleToggleSelect(file.id)}
                            aria-label={`Select ${file.fileName}`}
                          />
                        </td>

                        <td className="py-3 px-3 min-w-0">
                          <div className="flex items-center gap-3 min-w-0">
                            <FileIcon fileName={file.fileName} size={18} />
                            <div className="min-w-0">
                              <div className="flex items-center gap-1.5 min-w-0">
                                <button
                                  type="button"
                                  onClick={() => openPreview(file)}
                                  className="font-medium text-[var(--cv-text)] hover:text-[var(--cv-accent-text)] block truncate text-left max-w-[150px] sm:max-w-xs md:max-w-md transition-colors"
                                  title={file.fileName}
                                >
                                  {file.fileName}
                                </button>
                                {file.aiPrivateMode !== false && (
                                  <span title="Private Mode (external AI disabled)" className="text-[var(--cv-text-muted)] shrink-0">
                                    <Lock className="w-3 h-3" aria-label="Private mode" />
                                  </span>
                                )}
                              </div>
                              <span className="text-xs text-[var(--cv-text-muted)] sm:hidden">
                                {formatBytes(file.fileSize)}
                              </span>
                            </div>
                          </div>
                        </td>

                        <td className="py-3 px-3 text-xs text-[var(--cv-text-secondary)] hidden sm:table-cell whitespace-nowrap">
                          {formatBytes(file.fileSize)}
                        </td>

                        <td className="py-3 px-3 text-xs text-[var(--cv-text-secondary)] hidden md:table-cell whitespace-nowrap">
                          {formatDate(file.uploadDate)}
                        </td>

                        <td className="py-3 px-4 text-right whitespace-nowrap">
                          <div className="inline-flex items-center gap-1 justify-end">
                            <IconButton
                              variant="ghost"
                              size="sm"
                              aria-label={`Preview ${file.fileName}`}
                              title="Preview file"
                              icon={<Eye className="w-4 h-4" />}
                              onClick={() => openPreview(file)}
                            />
                            {isFileAiSupported(file) && (
                              <button
                                type="button"
                                onClick={() => openAiWorkspace(file)}
                                aria-label={`Open Document Intelligence for ${file.fileName}`}
                                title="Open Document Intelligence"
                                className="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg text-xs font-medium text-[var(--cv-accent-text)] bg-[var(--cv-accent-soft)] hover:opacity-85 transition-opacity"
                              >
                                <Sparkles className="w-3.5 h-3.5" />
                                <span className="hidden lg:inline">Analyze</span>
                              </button>
                            )}

                            <IconButton
                              variant="ghost"
                              size="sm"
                              aria-label={`Share ${file.fileName}`}
                              icon={<Share2 className="w-4 h-4" />}
                              onClick={() => {
                                setShareTargetFile(file);
                                setIsShareModalOpen(true);
                              }}
                            />
                            <IconButton
                              variant="ghost"
                              size="sm"
                              aria-label={`Download ${file.fileName}`}
                              icon={<Download className="w-4 h-4" />}
                              onClick={() => handleDownload(file)}
                            />
                            <IconButton
                              variant="destructive"
                              size="sm"
                              aria-label={`Delete ${file.fileName}`}
                              icon={<Trash2 className="w-4 h-4" />}
                              onClick={() => setSingleDeleteTarget(file)}
                            />
                          </div>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          </div>
        )}
      </section>

      <ShareModal
        isOpen={isShareModalOpen}
        onClose={() => setIsShareModalOpen(false)}
        file={shareTargetFile}
      />

      <DocumentAiModal
        key={aiTargetFile?.id ?? 'none'}
        isOpen={isAiModalOpen}
        onClose={() => setIsAiModalOpen(false)}
        file={aiTargetFile}
      />

      <FilePreviewModal
        isOpen={isPreviewOpen}
        onClose={() => setIsPreviewOpen(false)}
        file={previewTargetFile}
        files={filteredFiles}
        onSelectFile={(f) => setPreviewTargetFile(f)}
        onDownload={handleDownload}
        onShare={(f) => {
          setShareTargetFile(f);
          setIsShareModalOpen(true);
        }}
        onAnalyze={openAiWorkspace}
      />

      <ConfirmDialog
        isOpen={Boolean(singleDeleteTarget)}
        onClose={() => !isSingleDeleteLoading && setSingleDeleteTarget(null)}
        onConfirm={confirmSingleDelete}
        title="Delete file"
        confirmText="Delete"
        isDestructive={true}
        isLoading={isSingleDeleteLoading}
        description={
          <p>
            Permanently delete{' '}
            <strong className="text-[var(--cv-text)] break-all">
              &ldquo;{singleDeleteTarget?.fileName}&rdquo;
            </strong>
            ? This removes the file and cannot be undone.
          </p>
        }
      />

      <ConfirmDialog
        isOpen={isBulkDeleteModalOpen}
        onClose={() => !isBulkDeleteLoading && setIsBulkDeleteModalOpen(false)}
        onConfirm={confirmBulkDelete}
        title={`Delete ${selectedIds.size} ${selectedIds.size === 1 ? 'file' : 'files'}`}
        confirmText="Delete all"
        isDestructive={true}
        isLoading={isBulkDeleteLoading}
        description={
          <p>
            Permanently delete{' '}
            <strong className="text-[var(--cv-text)]">{selectedIds.size} selected</strong>{' '}
            {selectedIds.size === 1 ? 'file' : 'files'}? This cannot be undone.
          </p>
        }
      />
    </div>
  );
};
