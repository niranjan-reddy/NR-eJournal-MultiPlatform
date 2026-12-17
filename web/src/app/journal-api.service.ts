import { Injectable } from '@angular/core';
import { CloudProvider, JournalEntry } from './journal.types';

export interface ApiUser {
  id: string;
  email: string;
}

export interface DriveStatus {
  connected: boolean;
  provider: CloudProvider | null;
  sync_error: string | null;
}

@Injectable({ providedIn: 'root' })
export class JournalApiService {
  private readonly baseUrl =
    document.querySelector<HTMLMetaElement>('meta[name="api-base"]')?.content.replace(/\/$/, '') ??
    'http://localhost:8000';

  async currentUser(): Promise<ApiUser> {
    return this.request<ApiUser>('/auth/me');
  }

  register(email: string, password: string): Promise<{ user: ApiUser }> {
    return this.request('/auth/register', {
      method: 'POST',
      body: JSON.stringify({ email, password, platform: 'web' })
    });
  }

  login(email: string, password: string): Promise<{ user: ApiUser }> {
    return this.request('/auth/login', {
      method: 'POST',
      body: JSON.stringify({ email, password, platform: 'web' })
    });
  }

  async logout(): Promise<void> {
    await this.request<void>('/auth/logout', { method: 'POST' });
  }

  entries(): Promise<JournalEntry[]> {
    return this.request('/entries');
  }

  saveEntry(entry: JournalEntry): Promise<JournalEntry> {
    return this.request(`/entries/${encodeURIComponent(entry.id)}`, {
      method: 'PUT',
      body: JSON.stringify({
        ...entry,
        occurredOn: entry.occurredOn,
        dateEntered: entry.dateEntered
      })
    });
  }

  async deleteEntry(id: string): Promise<void> {
    await this.request<void>(`/entries/${encodeURIComponent(id)}`, { method: 'DELETE' });
  }

  driveStatus(): Promise<DriveStatus> {
    return this.request('/drive/status');
  }

  authorizeDrive(provider: CloudProvider): Promise<{ authorization_url: string }> {
    return this.request(`/oauth/${provider}/authorize`, {
      method: 'POST',
      body: JSON.stringify({ platform: 'web' })
    });
  }

  private async request<T>(path: string, init: RequestInit = {}): Promise<T> {
    const headers = new Headers(init.headers);
    if (init.body !== undefined) {
      headers.set('Content-Type', 'application/json');
    }
    let response: Response;
    try {
      response = await fetch(`${this.baseUrl}${path}`, {
        ...init,
        headers,
        credentials: 'include'
      });
    } catch (error) {
      console.error(`API request failed for ${path}.`, error);
      throw new Error('The journal service is unavailable. Check your connection and try again.');
    }
    if (!response.ok) {
      let detail = `Request failed (${response.status}).`;
      try {
        const body = await response.json() as { detail?: string };
        if (body.detail) detail = body.detail;
      } catch {
        // Keep the HTTP status when the server does not return JSON.
      }
      if (response.status === 401) {
        if (detail !== 'Authentication required.') {
          detail = 'Your session expired. Log in again to continue.';
        }
      }
      throw new Error(detail);
    }
    if (response.status === 204) {
      return undefined as T;
    }
    return await response.json() as T;
  }
}
