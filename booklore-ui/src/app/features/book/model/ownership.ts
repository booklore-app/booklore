import {TagColor} from '../../../shared/components/tag/tag.component';

/** Where a physical book is. One status per physical copy, shared by every user. */
export const OWNERSHIP_STATUSES = ['OWNED', 'LENT_OUT', 'BORROWED', 'WISHLIST', 'GIVEN_AWAY', 'SOLD', 'LOST'] as const;
export type OwnershipStatus = (typeof OWNERSHIP_STATUSES)[number];

/** English names, used where the app shows raw names (the filter list). Screens use the translated labels. */
export const OWNERSHIP_LABELS: Record<OwnershipStatus, string> = {
  OWNED: 'Owned',
  LENT_OUT: 'Lent out',
  BORROWED: 'Borrowed',
  WISHLIST: 'Wishlist',
  GIVEN_AWAY: 'Given away',
  SOLD: 'Sold',
  LOST: 'Lost'
};

export const OWNERSHIP_COLORS: Record<OwnershipStatus, TagColor> = {
  OWNED: 'green',
  LENT_OUT: 'amber',
  BORROWED: 'sky',
  WISHLIST: 'purple',
  GIVEN_AWAY: 'gray',
  SOLD: 'slate',
  LOST: 'red'
};

export const OWNERSHIP_ICONS: Record<OwnershipStatus, string> = {
  OWNED: 'pi pi-check',
  LENT_OUT: 'pi pi-arrow-up-right',
  BORROWED: 'pi pi-arrow-down-left',
  WISHLIST: 'pi pi-heart',
  GIVEN_AWAY: 'pi pi-gift',
  SOLD: 'pi pi-dollar',
  LOST: 'pi pi-question-circle'
};

/** What a change to one or more books looks like. Person and dates only apply to lent and borrowed books. */
export interface OwnershipChange {
  status: OwnershipStatus;
  person?: string | null;
  since?: string | null;
  dueBack?: string | null;
}

/** What the server sends back for each book it updated. */
export interface OwnershipUpdate {
  bookId: number;
  ownershipStatus?: OwnershipStatus | null;
  ownershipPerson?: string | null;
  ownershipSince?: string | null;
  ownershipDueBack?: string | null;
}

export interface OwnershipFields {
  ownershipStatus?: OwnershipStatus | null;
  ownershipPerson?: string | null;
  ownershipSince?: string | null;
  ownershipDueBack?: string | null;
}

export function isOwnershipStatus(value: unknown): value is OwnershipStatus {
  return typeof value === 'string' && (OWNERSHIP_STATUSES as readonly string[]).includes(value);
}

/** Lent and borrowed books also record who it is with, since when, and when it is due back. */
export function hasLoanDetails(status: OwnershipStatus | null | undefined): boolean {
  return status === 'LENT_OUT' || status === 'BORROWED';
}

/** Reads "2026-11-17" as that calendar day. Going through `new Date(text)` would shift it in some time zones. */
export function parseIsoDate(value: string | null | undefined): Date | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})/.exec(value ?? '');
  if (!match) return null;
  const [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])];
  const date = new Date(year, month - 1, day);
  const valid = date.getFullYear() === year && date.getMonth() === month - 1 && date.getDate() === day;
  return valid ? date : null;
}

/** The calendar day of a date as "2026-11-17", in local time. */
export function toIsoDate(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

/** True for a lent or borrowed book that was due back before today. */
export function isOverdue(fields: OwnershipFields, today: Date = new Date()): boolean {
  if (!hasLoanDetails(fields.ownershipStatus)) return false;
  const due = parseIsoDate(fields.ownershipDueBack);
  if (!due) return false;
  const startOfToday = new Date(today.getFullYear(), today.getMonth(), today.getDate());
  return due < startOfToday;
}

/** Applies what the server reports to the matching books, leaving every other book as it is. */
export function applyOwnershipUpdates<T extends OwnershipFields & { id: number }>(books: T[], updates: OwnershipUpdate[]): T[] {
  const byId = new Map(updates.map(update => [update.bookId, update]));
  return books.map(book => {
    const update = byId.get(book.id);
    if (!update) return book;
    // Missing values mean "cleared", because the server leaves out empty fields
    return {
      ...book,
      ownershipStatus: update.ownershipStatus ?? null,
      ownershipPerson: update.ownershipPerson ?? null,
      ownershipSince: update.ownershipSince ?? null,
      ownershipDueBack: update.ownershipDueBack ?? null
    };
  });
}
