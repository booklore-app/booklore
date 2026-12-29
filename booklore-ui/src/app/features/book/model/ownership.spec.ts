import {describe, expect, it} from 'vitest';
import {
  applyOwnershipUpdates,
  hasLoanDetails,
  isOverdue,
  isOwnershipStatus,
  OWNERSHIP_COLORS,
  OWNERSHIP_ICONS,
  OWNERSHIP_LABELS,
  OWNERSHIP_STATUSES,
  parseIsoDate,
  toIsoDate
} from './ownership';

describe('ownership statuses', () => {
  it('defines a label, colour and icon for every status', () => {
    for (const status of OWNERSHIP_STATUSES) {
      expect(OWNERSHIP_LABELS[status], status).toBeTruthy();
      expect(OWNERSHIP_COLORS[status], status).toBeTruthy();
      expect(OWNERSHIP_ICONS[status], status).toMatch(/^pi pi-/);
    }
  });

  it('recognises valid statuses only', () => {
    expect(isOwnershipStatus('LENT_OUT')).toBe(true);
    expect(isOwnershipStatus('lent_out')).toBe(false);
    expect(isOwnershipStatus('READ')).toBe(false);
    expect(isOwnershipStatus(null)).toBe(false);
  });

  it('gives loan details to lent and borrowed books only', () => {
    expect(OWNERSHIP_STATUSES.filter(s => hasLoanDetails(s))).toEqual(['LENT_OUT', 'BORROWED']);
    expect(hasLoanDetails(null)).toBe(false);
    expect(hasLoanDetails(undefined)).toBe(false);
  });
});

describe('dates', () => {
  it('reads a calendar day as that day, in any time zone', () => {
    const date = parseIsoDate('2026-01-01')!;
    expect([date.getFullYear(), date.getMonth(), date.getDate()]).toEqual([2026, 0, 1]);
  });

  it('rejects text that is not a real date', () => {
    expect(parseIsoDate(null)).toBeNull();
    expect(parseIsoDate('')).toBeNull();
    expect(parseIsoDate('soon')).toBeNull();
    expect(parseIsoDate('2026-02-30')).toBeNull();
    expect(parseIsoDate('2026-13-01')).toBeNull();
  });

  it('writes and reads back the same day', () => {
    for (const text of ['2026-01-01', '2026-12-31', '2028-02-29']) {
      expect(toIsoDate(parseIsoDate(text)!)).toBe(text);
    }
  });
});

describe('isOverdue', () => {
  const today = new Date(2026, 10, 20, 15, 30);   // 20 November 2026, mid-afternoon

  it('is overdue only after the due day has passed', () => {
    expect(isOverdue({ownershipStatus: 'LENT_OUT', ownershipDueBack: '2026-11-19'}, today)).toBe(true);
    expect(isOverdue({ownershipStatus: 'LENT_OUT', ownershipDueBack: '2026-11-20'}, today)).toBe(false);
    expect(isOverdue({ownershipStatus: 'LENT_OUT', ownershipDueBack: '2026-11-21'}, today)).toBe(false);
  });

  it('applies to borrowed books too', () => {
    expect(isOverdue({ownershipStatus: 'BORROWED', ownershipDueBack: '2026-01-01'}, today)).toBe(true);
  });

  it('never applies without a due date or to other statuses', () => {
    expect(isOverdue({ownershipStatus: 'LENT_OUT'}, today)).toBe(false);
    expect(isOverdue({ownershipStatus: 'LENT_OUT', ownershipDueBack: null}, today)).toBe(false);
    expect(isOverdue({ownershipStatus: 'OWNED', ownershipDueBack: '2020-01-01'}, today)).toBe(false);
    expect(isOverdue({ownershipStatus: null, ownershipDueBack: '2020-01-01'}, today)).toBe(false);
  });
});

describe('applyOwnershipUpdates', () => {
  const books = [
    {id: 1, ownershipStatus: 'OWNED' as const},
    {id: 2, ownershipStatus: 'LENT_OUT' as const, ownershipPerson: 'Anna', ownershipSince: '2026-11-03', ownershipDueBack: '2026-11-17'},
    {id: 3}
  ];

  it('updates only the books the server reports', () => {
    const result = applyOwnershipUpdates(books, [{bookId: 1, ownershipStatus: 'WISHLIST'}]);
    expect(result[0].ownershipStatus).toBe('WISHLIST');
    expect(result[1]).toBe(books[1]);
    expect(result[2]).toBe(books[2]);
  });

  it('clears details the server leaves out, so a returned book loses its loan note', () => {
    const result = applyOwnershipUpdates(books, [{bookId: 2, ownershipStatus: 'OWNED'}]);
    expect(result[1]).toEqual({id: 2, ownershipStatus: 'OWNED', ownershipPerson: null, ownershipSince: null, ownershipDueBack: null});
  });

  it('sets the details of a newly lent book', () => {
    const result = applyOwnershipUpdates(books, [
      {bookId: 1, ownershipStatus: 'LENT_OUT', ownershipPerson: 'Ben', ownershipSince: '2026-11-20', ownershipDueBack: null}
    ]);
    expect(result[0]).toEqual({id: 1, ownershipStatus: 'LENT_OUT', ownershipPerson: 'Ben', ownershipSince: '2026-11-20', ownershipDueBack: null});
  });

  it('does not change the original list', () => {
    const before = JSON.stringify(books);
    applyOwnershipUpdates(books, [{bookId: 1, ownershipStatus: 'LOST'}]);
    expect(JSON.stringify(books)).toBe(before);
  });
});
