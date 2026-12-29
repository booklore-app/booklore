import {ComponentFixture, TestBed} from '@angular/core/testing';
import {ConfirmationService, MessageService} from 'primeng/api';
import {of, Subject, throwError} from 'rxjs';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {getTranslocoModule} from '../../../core/testing/transloco-testing';
import {AuthService} from '../../../shared/service/auth.service';
import {BackupSettingsComponent} from './backup-settings.component';
import {BackupImportEvent, BackupImportResult, BackupService} from './backup.service';

describe('BackupSettingsComponent', () => {
  const backupService = {exportBackup: vi.fn(), importBackup: vi.fn(), saveBlob: vi.fn()};
  const confirmationService = {confirm: vi.fn()};
  const messageService = {add: vi.fn()};
  const authService = {logout: vi.fn()};

  let fixture: ComponentFixture<BackupSettingsComponent>;
  let component: BackupSettingsComponent;

  const text = () => fixture.nativeElement.textContent as string;
  const result: BackupImportResult = {
    tables: 61, rows: 1234, files: 56, backupAppVersion: '2.3.1', backupCreatedAt: '2026-11-20T10:00:00Z',
    warnings: ['Skipped old_table: this version no longer has that table.']
  };

  function chooseFileAndConfirm(): void {
    component.selectedFile = new File(['x'], 'my-backup.zip');
    component.confirmed = true;
    fixture.detectChanges();
  }

  beforeEach(async () => {
    vi.clearAllMocks();
    await TestBed.configureTestingModule({
      imports: [BackupSettingsComponent, getTranslocoModule()],
      providers: [
        {provide: BackupService, useValue: backupService},
        {provide: ConfirmationService, useValue: confirmationService},
        {provide: MessageService, useValue: messageService},
        {provide: AuthService, useValue: authService}
      ]
    }).compileComponents();
    fixture = TestBed.createComponent(BackupSettingsComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('warns clearly, before any control, that a restore replaces everything', () => {
    const warning = fixture.nativeElement.querySelector('.import-warning') as HTMLElement;
    expect(warning).not.toBeNull();
    expect(warning.textContent).toContain('replaces everything on this instance');
    expect(warning.textContent).toContain('fresh, empty instance');
    expect(warning.textContent).toContain('You will be logged out');
    expect(warning.textContent).toContain('Book files are not in the backup');
    expect(warning.textContent).toContain('restart Booklore');
    const controls = fixture.nativeElement.querySelector('.file-row') as HTMLElement;
    expect(warning.compareDocumentPosition(controls) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('keeps the restore locked until a file is chosen and the warning is acknowledged', () => {
    expect(component.canRestore()).toBe(false);

    component.selectedFile = new File(['x'], 'b.zip');
    expect(component.canRestore()).toBe(false);

    component.confirmed = true;
    expect(component.canRestore()).toBe(true);

    component.selectedFile = null;
    expect(component.canRestore()).toBe(false);
  });

  it('does nothing when the restore is asked for while still locked', () => {
    component.restoreBackup();
    expect(confirmationService.confirm).not.toHaveBeenCalled();
    expect(backupService.importBackup).not.toHaveBeenCalled();
  });

  it('asks once more by name, and only restores after that is accepted', () => {
    chooseFileAndConfirm();
    backupService.importBackup.mockReturnValue(new Subject<BackupImportEvent>());

    component.restoreBackup();

    expect(confirmationService.confirm).toHaveBeenCalledTimes(1);
    const options = confirmationService.confirm.mock.calls[0][0];
    expect(options.message).toContain('my-backup.zip');
    expect(options.message).toContain('cannot be undone');
    expect(options.acceptButtonStyleClass).toContain('danger');
    expect(backupService.importBackup).not.toHaveBeenCalled();

    options.accept();

    expect(backupService.importBackup).toHaveBeenCalledWith(component.selectedFile);
    expect(component.importing).toBe(true);
  });

  it('shows the upload, then the wait, then the result with its warnings', () => {
    chooseFileAndConfirm();
    const events = new Subject<BackupImportEvent>();
    backupService.importBackup.mockReturnValue(events);
    component.restoreBackup();
    confirmationService.confirm.mock.calls[0][0].accept();

    events.next({state: 'uploading', percent: 40});
    fixture.detectChanges();
    expect(text()).toContain('Uploading… 40%');

    events.next({state: 'restoring'});
    fixture.detectChanges();
    expect(text()).toContain('Restoring…');

    events.next({state: 'done', result});
    events.complete();
    fixture.detectChanges();
    expect(component.importing).toBe(false);
    expect(text()).toContain('Backup restored.');
    expect(text()).toContain('1234 records from 61 tables, and 56 image files');
    expect(text()).toContain('Restart Booklore now');
    expect(text()).toContain('Skipped old_table');
    expect(fixture.nativeElement.querySelector('.file-row')).toBeNull();   // nothing left to restore twice
  });

  it('shows the reason a restore was refused and says nothing was changed', () => {
    chooseFileAndConfirm();
    backupService.importBackup.mockReturnValue(throwError(() => ({status: 409, error: {message: 'This Booklore instance is not empty.'}})));
    component.restoreBackup();
    confirmationService.confirm.mock.calls[0][0].accept();
    fixture.detectChanges();

    expect(component.importing).toBe(false);
    expect(text()).toContain('This Booklore instance is not empty.');
    expect(text()).toContain('Nothing was changed on this instance.');
    expect(component.canRestore()).toBe(true);   // the person can fix the problem and try again
  });

  it('does not claim nothing changed when the connection was lost', () => {
    chooseFileAndConfirm();
    backupService.importBackup.mockReturnValue(throwError(() => ({status: 0})));
    component.restoreBackup();
    confirmationService.confirm.mock.calls[0][0].accept();
    fixture.detectChanges();

    expect(text()).toContain('not known whether the restore finished');
    expect(text()).not.toContain('Nothing was changed');
  });

  it('downloads the backup and confirms with the file name', () => {
    const blob = new Blob(['zip']);
    backupService.exportBackup.mockReturnValue(of({blob, fileName: 'booklore-backup-1.zip'}));

    component.exportBackup();

    expect(backupService.saveBlob).toHaveBeenCalledWith(blob, 'booklore-backup-1.zip');
    expect(messageService.add).toHaveBeenCalledWith(expect.objectContaining({severity: 'success', detail: 'Saved as booklore-backup-1.zip.'}));
    expect(component.exporting).toBe(false);
  });

  it('reports a failed export', () => {
    backupService.exportBackup.mockReturnValue(throwError(() => ({status: 500})));

    component.exportBackup();

    expect(backupService.saveBlob).not.toHaveBeenCalled();
    expect(messageService.add).toHaveBeenCalledWith(expect.objectContaining({severity: 'error'}));
    expect(component.exporting).toBe(false);
  });

  it('warns that the backup holds secrets', () => {
    expect(text()).toContain('password hashes and access tokens');
  });

  it('logs out from the result panel', () => {
    component.result = result;
    fixture.detectChanges();
    const buttons = Array.from(fixture.nativeElement.querySelectorAll('.result button')) as HTMLButtonElement[];
    buttons.find(b => b.textContent?.includes('Log out now'))!.click();
    expect(authService.logout).toHaveBeenCalled();
  });
});
