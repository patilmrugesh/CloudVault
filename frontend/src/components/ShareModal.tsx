import React, { useState } from 'react';
import { Modal } from './ui/Modal';
import { Button } from './ui/Button';
import { Input } from './ui/Input';
import { useToast } from '../context/useToast';
import api from '../services/api';
import type { FileMetadata } from '../types';
import {
  Share2,
  Clock,
  Key,
  Copy,
  Trash2,
  Check,
  Eye,
  EyeOff,
  Link as LinkIcon,
  ShieldCheck,
} from 'lucide-react';
import { truncateFileName } from '../utils/formatters';

interface ShareModalProps {
  isOpen: boolean;
  onClose: () => void;
  file: FileMetadata | null;
}

export const ShareModal: React.FC<ShareModalProps> = ({ isOpen, onClose, file }) => {
  const { toast } = useToast();
  const [ttlMinutes, setTtlMinutes] = useState(60);
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [shareLink, setShareLink] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [isRevoking, setIsRevoking] = useState(false);
  const [copied, setCopied] = useState(false);

  const handleClose = () => {
    setShareLink('');
    setPassword('');
    setTtlMinutes(60);
    setCopied(false);
    onClose();
  };

  const handleGenerateLink = async () => {
    if (!file) return;
    setIsSubmitting(true);
    try {
      const payload: { fileId: number; ttlMinutes: number; password?: string } = {
        fileId: file.id,
        ttlMinutes,
      };
      if (password.trim()) {
        payload.password = password.trim();
      }
      const res = await api.post('/share/create', payload);
      setShareLink(res.data.shareUrl);
      toast.success('Share link created');
    } catch (err: unknown) {
      const errorMsg =
        err && typeof err === 'object' && 'response' in err && (err as { response?: { data?: string } }).response?.data
          ? String((err as { response?: { data?: string } }).response?.data)
          : 'Failed to generate share link';
      toast.error(errorMsg);
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleCopy = async () => {
    if (!shareLink) return;
    try {
      await navigator.clipboard.writeText(shareLink);
      setCopied(true);
      toast.success('Link copied');
      setTimeout(() => setCopied(false), 2000);
    } catch {
      toast.error('Could not copy link');
    }
  };

  const handleRevoke = async () => {
    if (!shareLink) return;
    setIsRevoking(true);
    try {
      const token = shareLink.split('/').pop();
      if (!token) throw new Error('Invalid token');
      await api.delete(`/share/${token}`);
      toast.success('Share link revoked');
      setShareLink('');
      handleClose();
    } catch (err: unknown) {
      const errorMsg =
        err && typeof err === 'object' && 'response' in err && (err as { response?: { data?: string } }).response?.data
          ? String((err as { response?: { data?: string } }).response?.data)
          : 'Failed to revoke link';
      toast.error(errorMsg);
    } finally {
      setIsRevoking(false);
    }
  };

  if (!file) return null;

  return (
    <Modal
      isOpen={isOpen}
      onClose={isSubmitting || isRevoking ? () => {} : handleClose}
      title={
        <div className="flex items-center gap-2.5">
          <div className="w-8 h-8 rounded-lg bg-[var(--cv-accent-soft)] text-[var(--cv-accent-text)] flex items-center justify-center shrink-0">
            <Share2 className="w-4 h-4" aria-hidden="true" />
          </div>
          <span className="truncate">Share &ldquo;{truncateFileName(file.fileName, 28)}&rdquo;</span>
        </div>
      }
      description="Create a time-limited download link with optional password protection."
      maxWidth="md"
    >
      {!shareLink ? (
        <div className="space-y-4">
          <div>
            <label
              htmlFor="share-ttl-select"
              className="text-xs font-medium text-[var(--cv-text-secondary)] block mb-1.5"
            >
              Expiration
            </label>
            <div className="relative">
              <Clock className="w-4 h-4 text-[var(--cv-text-muted)] absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
              <select
                id="share-ttl-select"
                value={ttlMinutes}
                onChange={(e) => setTtlMinutes(Number(e.target.value))}
                className="w-full rounded-lg bg-[var(--cv-surface)] text-[var(--cv-text)] text-sm py-2.5 pl-9 pr-8 border border-[var(--cv-border)] hover:border-[var(--cv-border-strong)] focus:border-[var(--cv-accent)] focus:ring-2 focus:ring-[var(--cv-accent)]/20 focus:outline-none transition-colors appearance-none cursor-pointer"
              >
                <option value={10}>10 minutes</option>
                <option value={60}>1 hour (Recommended)</option>
                <option value={1440}>24 hours</option>
                <option value={10080}>7 days</option>
              </select>
            </div>
          </div>

          <Input
            label="Password protection (optional)"
            id="share-password-input"
            type={showPassword ? 'text' : 'password'}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            placeholder="Leave blank for open link"
            helperText="Recipients must enter this password to download."
            leftIcon={<Key className="w-4 h-4" />}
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

          <div className="p-3 rounded-lg bg-[var(--cv-surface-subtle)] border border-[var(--cv-border)] flex items-start gap-2.5 text-xs text-[var(--cv-text-secondary)] leading-relaxed">
            <ShieldCheck className="w-4 h-4 text-[var(--cv-accent-text)] shrink-0 mt-0.5" />
            <span>Files are stored encrypted at rest and served via time-bounded tokens over HTTPS.</span>
          </div>

          <div className="pt-2 flex items-center justify-end gap-2.5">
            <Button variant="secondary" onClick={handleClose} disabled={isSubmitting}>
              Cancel
            </Button>
            <Button
              variant="primary"
              onClick={handleGenerateLink}
              isLoading={isSubmitting}
              leftIcon={<LinkIcon className="w-4 h-4" />}
            >
              Generate link
            </Button>
          </div>
        </div>
      ) : (
        <div className="space-y-4">
          <div>
            <span className="text-xs font-medium text-[var(--cv-text-secondary)] block mb-1.5">
              Shareable download link
            </span>
            <div className="p-3 rounded-lg bg-[var(--cv-surface-subtle)] border border-[var(--cv-border)] text-xs text-[var(--cv-text)] font-mono break-all select-all leading-relaxed">
              {shareLink}
            </div>
          </div>

          <div className="flex flex-col sm:flex-row gap-2 pt-2">
            <Button
              variant="primary"
              className="flex-1"
              onClick={handleCopy}
              leftIcon={copied ? <Check className="w-4 h-4" /> : <Copy className="w-4 h-4" />}
            >
              {copied ? 'Copied' : 'Copy link'}
            </Button>
            <Button
              variant="destructive"
              onClick={handleRevoke}
              isLoading={isRevoking}
              leftIcon={<Trash2 className="w-4 h-4" />}
            >
              Revoke
            </Button>
          </div>
        </div>
      )}
    </Modal>
  );
};
