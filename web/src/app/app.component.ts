import { CommonModule, DatePipe } from '@angular/common';
import { Component, OnInit } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ApiUser, DriveStatus, JournalApiService } from './journal-api.service';
import {
  CloudProvider,
  JournalAttachment,
  JournalEntry
} from './journal.types';

type Screen = 'auth' | 'journal' | 'editor';

@Component({
  selector: 'nr-root',
  standalone: true,
  imports: [CommonModule, FormsModule, DatePipe],
  template: `
    <main class="shell">
      <header class="topbar">
        <a class="brand" href="#" (click)="goHome($event)" aria-label="NR eJournal home">
          <span class="brand-mark">n</span><span>eJournal</span>
        </a>
        <div class="top-actions" *ngIf="isLoggedIn">
          <span class="user-label">{{ profile?.email }}</span>
          <button class="button button-quiet" type="button" (click)="logout()">Log out</button>
        </div>
      </header>

      <section class="auth-panel" *ngIf="!isLoggedIn">
        <div class="intro">
          <p class="eyebrow">A quieter place to keep things</p>
          <h1>Your days,<br>in your words.</h1>
          <p class="intro-copy">A private journal for the moments worth remembering.</p>
          <div class="privacy-note"><span class="lock-icon">⌑</span> Private journal, synced across your devices</div>
        </div>
        <div class="auth-card">
          <div class="auth-tabs" role="tablist" aria-label="Account options">
            <button type="button" role="tab" [attr.aria-selected]="authMode === 'login'" [class.active]="authMode === 'login'" (click)="authMode = 'login'">Log in</button>
            <button type="button" role="tab" [attr.aria-selected]="authMode === 'register'" [class.active]="authMode === 'register'" (click)="authMode = 'register'">Create account</button>
          </div>
          <h2>{{ authMode === 'register' ? 'Start your journal' : 'Welcome back' }}</h2>
          <p class="muted">{{ authMode === 'register' ? 'Create an account to start your private journal.' : 'Log in to continue to your journal.' }}</p>
          <form (ngSubmit)="authenticate()" #authForm="ngForm">
            <label for="email">Email address</label>
            <input id="email" name="email" type="email" [(ngModel)]="email" required autocomplete="email" placeholder="you@example.com">
            <label for="password">Password</label>
            <input id="password" name="password" type="password" [(ngModel)]="password" required minlength="12" autocomplete="{{ authMode === 'register' ? 'new-password' : 'current-password' }}" placeholder="At least 12 characters">
            <ng-container *ngIf="authMode === 'register'">
              <label for="provider">Cloud drive</label>
              <select id="provider" name="provider" [(ngModel)]="provider">
                <option value="onedrive">Microsoft OneDrive</option>
                <option value="google-drive">Google Drive</option>
                <option value="dropbox">Dropbox</option>
              </select>
              <p class="field-note">You’ll authorize this drive with its provider after account creation.</p>
            </ng-container>
            <button class="button button-primary full-width" type="submit" [disabled]="authForm.invalid">
              {{ authMode === 'register' ? 'Create account & connect drive' : 'Log in' }} <span aria-hidden="true">→</span>
            </button>
          </form>
          <p class="error-message" role="alert" *ngIf="errorMessage">{{ errorMessage }}</p>
          <p class="legal-note">Passwords are protected by the journal service. Do not reuse passwords from other accounts.</p>
        </div>
      </section>

      <section class="journal-view" *ngIf="isLoggedIn && screen === 'journal'">
        <div class="welcome-row">
          <div>
            <p class="eyebrow">{{ todayLabel }}</p>
            <h1>Your journal</h1>
            <p class="muted">A little space to remember what matters. Your entries are private to your account.</p>
          </div>
          <button class="button button-primary" type="button" (click)="startNewEntry()">＋ New journal entry</button>
        </div>
        <div class="drive-notice" *ngIf="!driveStatus?.connected">
          <span>No cloud drive connected.</span>
          <select aria-label="Cloud drive provider" [(ngModel)]="provider">
            <option value="onedrive">OneDrive</option>
            <option value="google-drive">Google Drive</option>
            <option value="dropbox">Dropbox</option>
          </select>
          <button class="text-button" type="button" (click)="connectDrive()">Connect drive →</button>
        </div>
        <p class="sync-warning" *ngIf="driveStatus?.sync_error" role="alert">Cloud backup needs attention: {{ driveStatus?.sync_error }}</p>
        <p class="sync-warning" *ngIf="errorMessage && !driveStatus?.sync_error" role="alert">{{ errorMessage }}</p>

        <div class="dashboard">
          <section class="calendar-card" aria-label="Journal calendar">
            <div class="calendar-heading">
              <div>
                <p class="eyebrow">YOUR MONTH</p>
                <h2>{{ monthName }} <span>{{ year }}</span></h2>
              </div>
              <div class="calendar-controls">
                <button class="icon-button" type="button" (click)="moveMonth(-1)" aria-label="Previous month">‹</button>
                <button class="icon-button" type="button" (click)="moveMonth(1)" aria-label="Next month">›</button>
              </div>
            </div>
            <div class="month-selectors">
              <label class="sr-only" for="month-select">Month</label>
              <select id="month-select" [ngModel]="month" (ngModelChange)="changeMonth($event)">
                <option *ngFor="let name of monthNames; let i = index" [ngValue]="i">{{ name }}</option>
              </select>
              <label class="sr-only" for="year-select">Year</label>
              <select id="year-select" [ngModel]="year" (ngModelChange)="changeYear($event)">
                <option *ngFor="let value of yearOptions" [ngValue]="value">{{ value }}</option>
              </select>
            </div>
            <div class="calendar-grid calendar-weekdays" aria-hidden="true">
              <span *ngFor="let day of weekdays">{{ day }}</span>
            </div>
            <div class="calendar-grid days-grid">
              <button *ngFor="let day of calendarDays"
                class="day-cell" type="button"
                [class.outside]="!day.inMonth" [class.selected]="day.date === selectedDate"
                [attr.aria-label]="day.ariaLabel"
                [attr.aria-pressed]="day.date === selectedDate"
                (click)="selectDate(day.date)">
                <span>{{ day.dayNumber }}</span>
                <span class="entry-dot" *ngIf="day.count > 0" aria-hidden="true"></span>
                <span class="day-count" *ngIf="day.count > 0">{{ day.count }}</span>
              </button>
            </div>
            <div class="calendar-legend"><span class="legend-dot"></span> Journal entry</div>
          </section>

          <section class="entries-card">
            <div class="entries-heading">
              <div>
                <p class="eyebrow">ON THIS DAY</p>
                <h2>{{ selectedDate | date:'MMMM d, y' }}</h2>
              </div>
              <span class="entry-total">{{ selectedEntries.length }} {{ selectedEntries.length === 1 ? 'entry' : 'entries' }}</span>
            </div>
            <div class="empty-state" *ngIf="selectedEntries.length === 0">
              <div class="empty-illustration">✳</div>
              <h3>A page waiting for you</h3>
              <p>Capture a thought, a moment, or anything you want to remember.</p>
              <button class="text-button" type="button" (click)="startNewEntry(selectedDate)">Write an entry <span>→</span></button>
            </div>
            <article class="entry-preview" *ngFor="let entry of selectedEntries">
              <button type="button" class="entry-open" (click)="editEntry(entry)">
                <span class="entry-subject">{{ entry.subject || 'Untitled entry' }}</span>
                <span class="entry-snippet">{{ entry.journal }}</span>
                <span class="entry-meta">{{ entry.dateEntered | date:'shortTime' }}<span *ngIf="entry.attachments.length"> · {{ entry.attachments.length }} attachment(s)</span></span>
              </button>
              <button class="icon-button delete-button" type="button" (click)="deleteEntry(entry)" aria-label="Delete entry">×</button>
            </article>
          </section>
        </div>
        <p class="storage-warning">{{ driveStatus?.connected ? 'Your account is synced across your devices.' : 'Entries are stored in your account. Connect a cloud drive to enable drive backups.' }}</p>
      </section>

      <section class="editor-wrap" *ngIf="isLoggedIn && screen === 'editor'">
        <button class="back-link" type="button" (click)="cancelEditor()">← Back to calendar</button>
        <form class="editor-card" (ngSubmit)="saveEntry()" #entryForm="ngForm">
          <div class="editor-heading">
            <div><p class="eyebrow">{{ editingId ? 'EDIT ENTRY' : 'A NEW PAGE' }}</p><h1>{{ editingId ? 'Your journal entry' : 'What’s on your mind?' }}</h1></div>
          </div>
          <div class="form-grid">
            <div>
              <label for="occurredOn">When Occurred</label>
              <input id="occurredOn" name="occurredOn" type="date" [(ngModel)]="draft.occurredOn" required>
            </div>
            <input type="hidden" name="dateEntered" [ngModel]="draft.dateEntered">
          </div>
          <label for="subject">Subject</label>
          <input id="subject" name="subject" [(ngModel)]="draft.subject" maxlength="160" placeholder="Give this entry a title">
          <label for="journal">Journal</label>
          <textarea id="journal" name="journal" [(ngModel)]="draft.journal" rows="12" required placeholder="Let your thoughts find their way onto the page..."></textarea>
          <label for="attachments">Attachments <span class="optional">(optional · images or documents, up to 5 MB each)</span></label>
          <input id="attachments" name="attachments" type="file" multiple accept="image/*,.pdf,.txt,.doc,.docx,.xls,.xlsx" (change)="addAttachments($event)">
          <ul class="attachment-list" *ngIf="draft.attachments.length">
            <li *ngFor="let file of draft.attachments; let i = index"><span>{{ file.name }} <small>({{ formatBytes(file.size) }})</small></span><button type="button" class="text-button remove-file" (click)="removeAttachment(i)">Remove</button></li>
          </ul>
          <p class="error-message" role="alert" *ngIf="errorMessage">{{ errorMessage }}</p>
          <div class="editor-actions">
            <button class="button button-quiet" type="button" (click)="discardEntry()">Discard</button>
            <button class="button button-primary" type="submit" [disabled]="entryForm.invalid">Save entry <span>→</span></button>
          </div>
        </form>
      </section>
    </main>
  `
})
export class AppComponent implements OnInit {
  profile: ApiUser | null = null;
  isLoggedIn = false;
  authMode: 'login' | 'register' = 'register';
  screen: Screen = 'auth';
  email = '';
  password = '';
  provider: CloudProvider = 'onedrive';
  driveStatus: DriveStatus | null = null;
  errorMessage = '';
  entries: JournalEntry[] = [];
  readonly weekdays = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];
  readonly monthNames = Array.from({ length: 12 }, (_, i) =>
    new Intl.DateTimeFormat('en', { month: 'long' }).format(new Date(2020, i, 1)));
  month = new Date().getMonth();
  year = new Date().getFullYear();
  selectedDate = this.toDateKey(new Date());
  editingId: string | null = null;
  draft: Omit<JournalEntry, 'id'> = this.emptyDraft(this.selectedDate);

  constructor(private readonly api: JournalApiService) {}

  async ngOnInit(): Promise<void> {
    try {
      this.profile = await this.api.currentUser();
      this.isLoggedIn = true;
      this.screen = 'journal';
      await this.loadJournal();
    } catch (error) {
      this.authMode = error instanceof Error && error.message.includes('session expired') ? 'login' : 'register';
      if (error instanceof Error && !error.message.includes('session expired') &&
          !error.message.includes('Authentication required') && !error.message.includes('invalid')) {
        this.errorMessage = error.message;
      }
    }
  }

  get monthName(): string { return this.monthNames[this.month]; }
  get todayLabel(): string { return new Intl.DateTimeFormat('en', { weekday: 'long', month: 'long', day: 'numeric' }).format(new Date()); }
  get yearOptions(): number[] {
    return Array.from({ length: 201 }, (_, i) => 1900 + i);
  }
  get calendarDays(): { date: string; dayNumber: number; inMonth: boolean; count: number; ariaLabel: string }[] {
    const first = new Date(this.year, this.month, 1);
    const offset = (first.getDay() + 6) % 7;
    const countDays = new Date(this.year, this.month + 1, 0).getDate();
    const cells = Math.ceil((offset + countDays) / 7) * 7;
    return Array.from({ length: cells }, (_, index) => {
      const date = new Date(this.year, this.month, index - offset + 1);
      const key = this.toDateKey(date);
      const count = this.entries.filter(entry => entry.occurredOn === key).length;
      return {
        date: key,
        dayNumber: date.getDate(),
        inMonth: date.getMonth() === this.month,
        count,
        ariaLabel: `${new Intl.DateTimeFormat('en', { month: 'long', day: 'numeric', year: 'numeric' }).format(date)}${count ? `, ${count} ${count === 1 ? 'entry' : 'entries'}` : ''}`
      };
    });
  }
  get selectedEntries(): JournalEntry[] {
    return this.entries
      .filter(entry => entry.occurredOn === this.selectedDate)
      .sort((a, b) => b.dateEntered.localeCompare(a.dateEntered));
  }

  async authenticate(): Promise<void> {
    this.errorMessage = '';
    try {
      if (this.authMode === 'register') {
        const result = await this.api.register(this.email, this.password);
        this.profile = result.user;
      } else {
        const result = await this.api.login(this.email, this.password);
        this.profile = result.user;
      }
      this.isLoggedIn = true;
      this.screen = 'journal';
      this.password = '';
      await this.loadJournal();
      if (this.authMode === 'register') {
        await this.connectDrive();
      }
    } catch (error) {
      this.showApiError(error);
    }
  }

  async logout(): Promise<void> {
    try {
      await this.api.logout();
    } catch (error) {
      console.error('Unable to revoke the current session on the server.', error);
    } finally {
      this.isLoggedIn = false;
      this.profile = null;
      this.entries = [];
      this.driveStatus = null;
      this.screen = 'auth';
      this.authMode = 'login';
      this.errorMessage = '';
    }
  }

  async connectDrive(): Promise<void> {
    this.errorMessage = '';
    try {
      const { authorization_url } = await this.api.authorizeDrive(this.provider);
      window.location.assign(authorization_url);
    } catch (error) {
      this.showApiError(error);
    }
  }

  private async loadJournal(): Promise<void> {
    try {
      const [entries, driveStatus] = await Promise.all([this.api.entries(), this.api.driveStatus()]);
      this.entries = entries;
      this.driveStatus = driveStatus;
      if (driveStatus.provider) this.provider = driveStatus.provider;
      const callbackUrl = new URL(window.location.href);
      if (callbackUrl.searchParams.has('drive')) {
        if (callbackUrl.searchParams.get('drive') === 'error') {
          this.errorMessage = 'Cloud-drive authorization was not completed. You can try connecting again.';
        }
        callbackUrl.searchParams.delete('drive');
        window.history.replaceState({}, '', callbackUrl);
      }
    } catch (error) {
      this.showApiError(error);
      throw error;
    }
  }

  private showApiError(error: unknown): void {
    this.errorMessage = error instanceof Error ? error.message : 'The request could not be completed.';
    if (this.errorMessage.includes('session expired') || this.errorMessage.includes('Authentication required')) {
      this.isLoggedIn = false;
      this.screen = 'auth';
      this.authMode = 'login';
      this.profile = null;
      this.entries = [];
      this.driveStatus = null;
    }
  }

  goHome(event: Event): void {
    event.preventDefault();
    if (this.isLoggedIn) {
      this.screen = 'journal';
    }
  }

  moveMonth(offset: number): void {
    const next = new Date(this.year, this.month + offset, 1);
    this.month = next.getMonth();
    this.year = next.getFullYear();
  }

  changeMonth(month: number): void {
    this.month = Number(month);
    this.selectedDate = this.toDateKey(new Date(this.year, this.month, 1));
  }

  changeYear(year: number): void {
    this.year = Number(year);
    this.selectedDate = this.toDateKey(new Date(this.year, this.month, 1));
  }

  selectDate(date: string): void {
    const selected = new Date(`${date}T00:00:00`);
    this.selectedDate = date;
    this.month = selected.getMonth();
    this.year = selected.getFullYear();
  }

  startNewEntry(date = this.selectedDate): void {
    this.editingId = null;
    this.draft = this.emptyDraft(date);
    this.errorMessage = '';
    this.screen = 'editor';
  }

  editEntry(entry: JournalEntry): void {
    this.editingId = entry.id;
    this.draft = { ...entry, attachments: [...entry.attachments] };
    this.errorMessage = '';
    this.screen = 'editor';
  }

  async saveEntry(): Promise<void> {
    this.errorMessage = '';
    try {
      const entry: JournalEntry = {
        ...this.draft,
        id: this.editingId ?? crypto.randomUUID(),
        dateEntered: this.editingId
          ? this.draft.dateEntered
          : new Date().toISOString()
      };
      const saved = await this.api.saveEntry(entry);
      const index = this.entries.findIndex(item => item.id === saved.id);
      if (index >= 0) this.entries[index] = saved;
      else this.entries.push(saved);
      this.driveStatus = await this.api.driveStatus();
      this.selectDate(entry.occurredOn);
      this.screen = 'journal';
    } catch (error) {
      this.showApiError(error);
    }
  }

  discardEntry(): void {
    if (window.confirm('Discard this entry? Any unsaved changes will be lost.')) {
      this.screen = 'journal';
      this.errorMessage = '';
    }
  }

  cancelEditor(): void {
    if (window.confirm('Leave this entry without saving your changes?')) {
      this.screen = 'journal';
      this.errorMessage = '';
    }
  }

  async deleteEntry(entry: JournalEntry): Promise<void> {
    if (!window.confirm(`Delete “${entry.subject || 'Untitled entry'}”? This cannot be undone.`)) {
      return;
    }
    try {
      await this.api.deleteEntry(entry.id);
      this.entries = this.entries.filter(item => item.id !== entry.id);
      this.driveStatus = await this.api.driveStatus();
    } catch (error) {
      this.showApiError(error);
    }
  }

  async addAttachments(event: Event): Promise<void> {
    const input = event.target as HTMLInputElement;
    const files = Array.from(input.files ?? []);
    this.errorMessage = '';
    try {
      for (const file of files) {
        if (file.size > 5 * 1024 * 1024) {
          throw new Error(`${file.name} is larger than the 5 MB per-file limit.`);
        }
        if (!file.type.startsWith('image/') && !this.isAllowedDocument(file)) {
          throw new Error(`${file.name} is not a supported image or document.`);
        }
        const dataUrl = await this.readFile(file);
        this.draft.attachments.push({ name: file.name, type: file.type || 'application/octet-stream', size: file.size, dataUrl });
      }
    } catch (error) {
      this.errorMessage = error instanceof Error ? error.message : 'Unable to read the selected attachment.';
    } finally {
      input.value = '';
    }
  }

  removeAttachment(index: number): void {
    this.draft.attachments.splice(index, 1);
  }

  formatBytes(size: number): string {
    return size < 1024 * 1024 ? `${Math.max(1, Math.round(size / 1024))} KB` : `${(size / (1024 * 1024)).toFixed(1)} MB`;
  }

  private emptyDraft(occurredOn: string): Omit<JournalEntry, 'id'> {
    return { occurredOn, dateEntered: new Date().toISOString(), subject: '', journal: '', attachments: [] };
  }

  private readFile(file: File): Promise<string> {
    return new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onerror = () => reject(new Error(`Unable to read ${file.name}.`));
      reader.onload = () => typeof reader.result === 'string'
        ? resolve(reader.result)
        : reject(new Error(`Unable to read ${file.name}.`));
      reader.readAsDataURL(file);
    });
  }

  private isAllowedDocument(file: File): boolean {
    const allowed = /\.(pdf|txt|doc|docx|xls|xlsx)$/i;
    return allowed.test(file.name);
  }

  private toDateKey(date: Date): string {
    const year = date.getFullYear();
    const month = String(date.getMonth() + 1).padStart(2, '0');
    const day = String(date.getDate()).padStart(2, '0');
    return `${year}-${month}-${day}`;
  }
}
