import {inject, Injectable} from '@angular/core';
import {HttpClient, HttpEvent, HttpEventType, HttpResponse} from '@angular/common/http';
import {Observable} from 'rxjs';
import {filter, map} from 'rxjs/operators';
import {API_CONFIG} from '../../../core/config/api-config';

export interface BackupImportResult {
  tables: number;
  rows: number;
  files: number;
  backupAppVersion: string;
  backupCreatedAt: string;
  warnings: string[];
}

/** What a restore is doing: sending the file, then waiting while the server loads it. */
export type BackupImportEvent =
  | { state: 'uploading'; percent: number }
  | { state: 'restoring' }
  | { state: 'done'; result: BackupImportResult };

const DEFAULT_FILE_NAME = 'booklore-backup.zip';

/** The file name the server suggested in its Content-Disposition header. */
export function fileNameFromDisposition(header: string | null): string {
  if (!header) return DEFAULT_FILE_NAME;
  const encoded = /filename\*=UTF-8''([^;]+)/i.exec(header);
  if (encoded) {
    try {
      return decodeURIComponent(encoded[1].trim());
    } catch {
      // fall through to the plain form
    }
  }
  const plain = /filename="?([^";]+)"?/i.exec(header);
  return plain ? plain[1].trim() : DEFAULT_FILE_NAME;
}

@Injectable({providedIn: 'root'})
export class BackupService {
  private readonly http = inject(HttpClient);
  private readonly url = `${API_CONFIG.BASE_URL}/api/v1/backup`;

  exportBackup(): Observable<{ blob: Blob; fileName: string }> {
    return this.http.get(`${this.url}/export`, {observe: 'response', responseType: 'blob'}).pipe(
      map(response => ({
        blob: response.body as Blob,
        fileName: fileNameFromDisposition(response.headers.get('Content-Disposition'))
      }))
    );
  }

  importBackup(file: File): Observable<BackupImportEvent> {
    const form = new FormData();
    form.append('file', file, file.name);
    form.append('confirm', 'true');
    return this.http.post<BackupImportResult>(`${this.url}/import`, form, {reportProgress: true, observe: 'events'}).pipe(
      map((event: HttpEvent<BackupImportResult>): BackupImportEvent | null => {
        if (event.type === HttpEventType.UploadProgress) {
          const percent = event.total ? Math.round((100 * event.loaded) / event.total) : 0;
          return percent >= 100 ? {state: 'restoring'} : {state: 'uploading', percent};
        }
        if (event.type === HttpEventType.Response) {
          return {state: 'done', result: (event as HttpResponse<BackupImportResult>).body as BackupImportResult};
        }
        return null;
      }),
      filter((event): event is BackupImportEvent => event !== null)
    );
  }

  saveBlob(blob: Blob, fileName: string): void {
    const url = window.URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = fileName;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    window.URL.revokeObjectURL(url);
  }
}
