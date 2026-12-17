export type CloudProvider = 'onedrive' | 'google-drive' | 'dropbox';

export interface JournalAttachment {
  name: string;
  type: string;
  size: number;
  dataUrl: string;
}

export interface JournalEntry {
  id: string;
  occurredOn: string;
  dateEntered: string;
  subject: string;
  journal: string;
  attachments: JournalAttachment[];
}

export interface JournalProfile {
  displayName: string;
  provider: CloudProvider;
  registeredAt: string;
}

export interface JournalSession {
  expiresAt: number;
}

export const SESSION_LENGTH_MS = 9 * 24 * 60 * 60 * 1000;
