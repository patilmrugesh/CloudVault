import type { FileMetadata } from '../types';

export type PreviewCategory = 'IMAGE' | 'PDF' | 'TEXT' | 'VIDEO' | 'AUDIO' | 'UNSUPPORTED';

const IMAGE_EXTS = new Set(['png', 'jpg', 'jpeg', 'webp', 'gif']);
const VIDEO_EXTS = new Set(['mp4', 'webm']);
const AUDIO_EXTS = new Set(['mp3', 'wav', 'ogg']);
const TEXT_EXTS = new Set([
  'txt', 'md', 'markdown', 'csv', 'tsv', 'json', 'xml', 'yaml', 'yml',
  'log', 'ini', 'conf', 'env', 'properties',
  'java', 'kt', 'py', 'js', 'jsx', 'ts', 'tsx', 'css', 'scss',
  'html', 'htm', 'svg', 'sql', 'sh', 'bash', 'zsh', 'c', 'cpp', 'h', 'go', 'rs',
]);
const NON_AI_TEXT_EXTS = new Set(['html', 'htm', 'svg']);

function getExt(fileName?: string): string {
  if (!fileName) return '';
  const idx = fileName.lastIndexOf('.');
  if (idx < 0 || idx === fileName.length - 1) return '';
  return fileName.slice(idx + 1).toLowerCase();
}

export function isFileAiSupported(file: FileMetadata | null): boolean {
  if (!file) return false;
  if (typeof file.aiSupported === 'boolean') return file.aiSupported;

  const mime = (file.contentType || '').split(';')[0].trim().toLowerCase();
  const ext = getExt(file.fileName);

  if (mime === 'application/pdf' || ext === 'pdf') return true;
  if (mime.startsWith('image/') || mime.startsWith('video/') || mime.startsWith('audio/')) return false;
  if (mime === 'text/html' || mime === 'image/svg+xml' || NON_AI_TEXT_EXTS.has(ext)) return false;
  if (mime.startsWith('text/') || mime === 'application/json' || mime === 'application/xml') return true;
  return TEXT_EXTS.has(ext) && !NON_AI_TEXT_EXTS.has(ext);
}

export function getPreviewCategory(file: FileMetadata | null): PreviewCategory {
  if (!file) return 'UNSUPPORTED';
  if (file.previewCategory) return file.previewCategory;

  const mime = (file.contentType || '').split(';')[0].trim().toLowerCase();
  const ext = getExt(file.fileName);

  if (mime === 'application/pdf' || ext === 'pdf') return 'PDF';
  if (['image/png', 'image/jpeg', 'image/jpg', 'image/webp', 'image/gif'].includes(mime) || IMAGE_EXTS.has(ext)) {
    return 'IMAGE';
  }
  if (['video/mp4', 'video/webm'].includes(mime) || VIDEO_EXTS.has(ext)) return 'VIDEO';
  if (['audio/mpeg', 'audio/mp3', 'audio/wav', 'audio/x-wav', 'audio/wave', 'audio/ogg'].includes(mime) || AUDIO_EXTS.has(ext)) {
    return 'AUDIO';
  }
  if (mime.startsWith('text/') || ['application/json', 'application/xml', 'image/svg+xml'].includes(mime) || TEXT_EXTS.has(ext)) {
    return 'TEXT';
  }
  return 'UNSUPPORTED';
}
