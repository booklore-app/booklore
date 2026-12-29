import {HttpEventType} from '@angular/common/http';
import {provideHttpClient} from '@angular/common/http';
import {HttpTestingController, provideHttpClientTesting} from '@angular/common/http/testing';
import {TestBed} from '@angular/core/testing';
import {beforeEach, describe, expect, it} from 'vitest';
import {API_CONFIG} from '../../../core/config/api-config';
import {BackupImportEvent, BackupImportResult, BackupService, fileNameFromDisposition} from './backup.service';

describe('fileNameFromDisposition', () => {
  it('reads the UTF-8 file name the server sends', () => {
    expect(fileNameFromDisposition("attachment; filename*=UTF-8''booklore-backup-2026-11-20-1405.zip"))
      .toBe('booklore-backup-2026-11-20-1405.zip');
  });

  it('decodes escaped characters', () => {
    expect(fileNameFromDisposition("attachment; filename*=UTF-8''my%20backup.zip")).toBe('my backup.zip');
  });

  it('understands the plain form', () => {
    expect(fileNameFromDisposition('attachment; filename="plain.zip"')).toBe('plain.zip');
    expect(fileNameFromDisposition('attachment; filename=plain.zip')).toBe('plain.zip');
  });

  it('falls back to a sensible name', () => {
    expect(fileNameFromDisposition(null)).toBe('booklore-backup.zip');
    expect(fileNameFromDisposition('attachment')).toBe('booklore-backup.zip');
    expect(fileNameFromDisposition("attachment; filename*=UTF-8''%E0%A4%A")).toBe('booklore-backup.zip');
  });
});

describe('BackupService', () => {
  const base = `${API_CONFIG.BASE_URL}/api/v1/backup`;
  let service: BackupService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({providers: [provideHttpClient(), provideHttpClientTesting()]});
    service = TestBed.inject(BackupService);
    http = TestBed.inject(HttpTestingController);
  });

  it('downloads the backup as a file with the name the server chose', () => {
    let received: { blob: Blob; fileName: string } | undefined;
    service.exportBackup().subscribe(r => received = r);

    const req = http.expectOne(`${base}/export`);
    expect(req.request.method).toBe('GET');
    expect(req.request.responseType).toBe('blob');
    req.flush(new Blob(['zip']), {headers: {'Content-Disposition': "attachment; filename*=UTF-8''b.zip"}});

    expect(received?.fileName).toBe('b.zip');
    expect(received?.blob.size).toBe(3);
  });

  it('uploads the file with the confirmation, and reports progress, then the result', () => {
    const events: BackupImportEvent[] = [];
    const file = new File(['data'], 'backup.zip', {type: 'application/zip'});
    service.importBackup(file).subscribe(e => events.push(e));

    const req = http.expectOne(`${base}/import`);
    expect(req.request.method).toBe('POST');
    const form = req.request.body as FormData;
    expect((form.get('file') as File).name).toBe('backup.zip');
    expect(form.get('confirm')).toBe('true');

    req.event({type: HttpEventType.Sent});
    req.event({type: HttpEventType.UploadProgress, loaded: 25, total: 100});
    req.event({type: HttpEventType.UploadProgress, loaded: 100, total: 100});
    const result: BackupImportResult = {tables: 3, rows: 10, files: 2, backupAppVersion: '2.3.1', backupCreatedAt: 'now', warnings: ['w']};
    req.flush(result);

    expect(events).toEqual([
      {state: 'uploading', percent: 25},
      {state: 'restoring'},
      {state: 'done', result}
    ]);
  });

  it('passes a refusal from the server on as an error', () => {
    let error: { status: number; error: { message: string } } | undefined;
    service.importBackup(new File(['x'], 'b.zip')).subscribe({error: e => error = e});

    http.expectOne(`${base}/import`).flush({status: 409, message: 'not empty'}, {status: 409, statusText: 'Conflict'});

    expect(error?.status).toBe(409);
    expect(error?.error.message).toBe('not empty');
  });
});
