import {Component, inject} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {TranslocoDirective, TranslocoService} from '@jsverse/transloco';
import {ConfirmationService, MessageService} from 'primeng/api';
import {Button} from 'primeng/button';
import {Checkbox} from 'primeng/checkbox';
import {Message} from 'primeng/message';
import {ProgressBar} from 'primeng/progressbar';
import {AuthService} from '../../../shared/service/auth.service';
import {BackupImportResult, BackupService} from './backup.service';

@Component({
  selector: 'app-backup-settings',
  imports: [TranslocoDirective, FormsModule, Button, Checkbox, Message, ProgressBar],
  templateUrl: './backup-settings.component.html',
  styleUrl: './backup-settings.component.scss'
})
export class BackupSettingsComponent {
  private readonly backupService = inject(BackupService);
  private readonly confirmationService = inject(ConfirmationService);
  private readonly messageService = inject(MessageService);
  private readonly transloco = inject(TranslocoService);
  private readonly authService = inject(AuthService);

  exporting = false;

  selectedFile: File | null = null;
  confirmed = false;
  importing = false;
  phase: 'idle' | 'uploading' | 'restoring' = 'idle';
  uploadPercent = 0;
  errorMessage = '';
  errorNothingChanged = true;
  result: BackupImportResult | null = null;

  exportBackup(): void {
    this.exporting = true;
    this.backupService.exportBackup().subscribe({
      next: ({blob, fileName}) => {
        this.backupService.saveBlob(blob, fileName);
        this.exporting = false;
        this.messageService.add({
          severity: 'success',
          summary: this.t('export.successTitle'),
          detail: this.t('export.successDetail', {fileName})
        });
      },
      error: () => {
        this.exporting = false;
        this.messageService.add({severity: 'error', summary: this.t('export.failedTitle'), detail: this.t('export.failedDetail')});
      }
    });
  }

  onFileSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    this.selectedFile = input.files?.[0] ?? null;
    this.errorMessage = '';
    this.result = null;
  }

  canRestore(): boolean {
    return !!this.selectedFile && this.confirmed && !this.importing && !this.result;
  }

  restoreBackup(): void {
    if (!this.canRestore()) return;
    this.confirmationService.confirm({
      header: this.t('import.confirmHeader'),
      message: this.t('import.confirmMessage', {fileName: this.selectedFile!.name}),
      icon: 'pi pi-exclamation-triangle',
      acceptLabel: this.t('import.confirmAccept'),
      rejectLabel: this.t('import.confirmReject'),
      acceptButtonStyleClass: 'p-button-danger',
      rejectButtonStyleClass: 'p-button-secondary p-button-outlined',
      accept: () => this.runRestore()
    });
  }

  logOut(): void {
    this.authService.logout();
  }

  /** Server error text if there is one, otherwise a generic message. */
  errorTextOf(error: unknown): string {
    const e = error as { error?: { message?: string }; status?: number };
    return e?.error?.message || (e?.status === 0 ? this.t('import.connectionLost') : this.t('import.failedGeneric'));
  }

  private runRestore(): void {
    this.importing = true;
    this.errorMessage = '';
    this.phase = 'uploading';
    this.uploadPercent = 0;
    this.backupService.importBackup(this.selectedFile!).subscribe({
      next: event => {
        if (event.state === 'uploading') {
          this.phase = 'uploading';
          this.uploadPercent = event.percent;
        } else if (event.state === 'restoring') {
          this.phase = 'restoring';
        } else {
          this.result = event.result;
          this.importing = false;
          this.phase = 'idle';
        }
      },
      error: error => {
        this.importing = false;
        this.phase = 'idle';
        this.errorMessage = this.errorTextOf(error);
        // only when the server answered is it certain the restore was refused or undone
        this.errorNothingChanged = (error as { status?: number })?.status !== 0;
      }
    });
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.transloco.translate('settingsBackup.' + key, params);
  }
}
