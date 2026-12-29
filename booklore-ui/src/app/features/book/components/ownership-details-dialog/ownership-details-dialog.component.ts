import {Component, inject} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {TranslocoDirective} from '@jsverse/transloco';
import {Button} from 'primeng/button';
import {DatePicker} from 'primeng/datepicker';
import {DynamicDialogConfig, DynamicDialogRef} from 'primeng/dynamicdialog';
import {InputText} from 'primeng/inputtext';
import {OwnershipStatus, parseIsoDate, toIsoDate} from '../../model/ownership';

export interface OwnershipDetailsDialogData {
  status: OwnershipStatus;
  bookCount?: number;
  person?: string | null;
  since?: string | null;
  dueBack?: string | null;
}

/** What the dialog gives back when the person saves. Dates are calendar days like "2026-11-17". */
export interface OwnershipDetailsResult {
  person: string | null;
  since: string | null;
  dueBack: string | null;
}

/** Asks who a book is lent to (or borrowed from) and the dates. Used from the book page and the bulk menu. */
@Component({
  selector: 'app-ownership-details-dialog',
  imports: [FormsModule, TranslocoDirective, Button, InputText, DatePicker],
  templateUrl: './ownership-details-dialog.component.html',
  styleUrl: './ownership-details-dialog.component.scss'
})
export class OwnershipDetailsDialogComponent {
  private readonly ref = inject(DynamicDialogRef);
  private readonly data = (inject(DynamicDialogConfig).data ?? {}) as OwnershipDetailsDialogData;

  readonly maxPersonLength = 255;
  readonly isBorrowed = this.data.status === 'BORROWED';
  readonly bookCount = this.data.bookCount ?? 1;

  person = this.data.person ?? '';
  since: Date | null = parseIsoDate(this.data.since) ?? new Date();
  dueBack: Date | null = parseIsoDate(this.data.dueBack);

  get dateError(): boolean {
    return !!this.since && !!this.dueBack && this.dueBack < this.since;
  }

  save(): void {
    if (this.dateError) return;
    const person = this.person.trim();
    const result: OwnershipDetailsResult = {
      person: person ? person : null,
      since: this.since ? toIsoDate(this.since) : null,
      dueBack: this.dueBack ? toIsoDate(this.dueBack) : null
    };
    this.ref.close(result);
  }

  cancel(): void {
    this.ref.close();
  }
}
