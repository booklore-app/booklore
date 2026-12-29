import {TestBed} from '@angular/core/testing';
import {firstValueFrom, of} from 'rxjs';
import {beforeEach, describe, expect, it} from 'vitest';
import {BookRuleEvaluatorService} from '../../../../magic-shelf/service/book-rule-evaluator.service';
import {Book} from '../../../model/book.model';
import {BookService} from '../../../service/book.service';
import {LibraryService} from '../../../service/library.service';
import {EntityType} from '../book-browser.component';
import {FILTER_CONFIGS, FILTER_EXTRACTORS, isValueMissing, NO_VALUE_ID} from '../book-filter/book-filter.config';
import {BookFilterService} from '../book-filter/book-filter.service';
import {filterBooksByFilters} from './sidebar-filter';

const physical = (id: number, ownershipStatus?: string) =>
  ({id, libraryId: 1, isPhysical: true, ownershipStatus} as unknown as Book);
const digital = (id: number, ownershipStatus?: string) =>
  ({id, libraryId: 1, isPhysical: false, ownershipStatus, primaryFile: {bookType: 'EPUB'}} as unknown as Book);

const books = [
  physical(1, 'OWNED'),
  physical(2, 'OWNED'),
  physical(3, 'LENT_OUT'),
  physical(4, 'WISHLIST'),
  physical(5, 'LOST'),
  physical(6),                 // physical, status never set
  digital(7),
  digital(8, 'OWNED')          // stale value on a digital book must be ignored
];

const ids = (list: Book[]) => list.map(b => b.id);
const pick = (values: unknown[], mode: 'and' | 'or' | 'not' | 'single' = 'and') =>
  ids(filterBooksByFilters(books, {ownership: values}, mode as never));

describe('Ownership filter: matching', () => {
  it('finds books by status, physical books only', () => {
    expect(pick(['OWNED'])).toEqual([1, 2]);
    expect(pick(['LENT_OUT'])).toEqual([3]);
    expect(pick(['SOLD'])).toEqual([]);
  });

  it('combines several statuses as a union in OR mode', () => {
    expect(pick(['LENT_OUT', 'LOST'], 'or')).toEqual([3, 5]);
  });

  it('leaves the lent books out in NOT mode, keeping every other book', () => {
    expect(pick(['LENT_OUT'], 'not')).toEqual([1, 2, 4, 5, 6, 7, 8]);
  });

  it('finds physical books that have no status, but never digital ones', () => {
    expect(pick([NO_VALUE_ID])).toEqual([6]);
    expect(isValueMissing(digital(9), 'ownership')).toBe(false);
    expect(isValueMissing(physical(9), 'ownership')).toBe(true);
  });

  it('combines "no status" with a real status in OR mode', () => {
    expect(pick([NO_VALUE_ID, 'LOST'], 'or')).toEqual([5, 6]);
  });
});

describe('Ownership filter: the list', () => {
  let service: BookFilterService;

  const listOf = async () => {
    const streams = service.createFilterStreams(of(null), of(EntityType.LIBRARY)) as Record<string, any>;
    return await firstValueFrom(streams['ownership']) as { value: { id: unknown; name: string }; bookCount: number }[];
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        {provide: BookService, useValue: {bookState$: of({books, loaded: true, error: null})}},
        {provide: LibraryService, useValue: {libraryState$: of({libraries: []})}},
        {provide: BookRuleEvaluatorService, useValue: {evaluateGroup: () => true}}
      ]
    });
    service = TestBed.inject(BookFilterService);
  });

  it('lists only physical books, "no status" first, then the statuses in their natural order', async () => {
    const list = await listOf();
    expect(list.map(f => [f.value.name, f.bookCount])).toEqual([
      ['No Ownership Status', 1],
      ['Owned', 2],
      ['Lent out', 1],
      ['Wishlist', 1],
      ['Lost', 1]
    ]);
  });

  it('is sorted by the natural order of the statuses, not by how many books each has', () => {
    expect(FILTER_CONFIGS.ownership.sortMode).toBe('sortIndex');
    const order = ['OWNED', 'LENT_OUT', 'BORROWED', 'WISHLIST', 'GIVEN_AWAY', 'SOLD', 'LOST'];
    const entries = order.map((status, i) => FILTER_EXTRACTORS.ownership(physical(i, status))[0]);
    expect(entries.map(e => e.sortIndex)).toEqual([0, 1, 2, 3, 4, 5, 6]);
  });

  it('extracts nothing from digital books', () => {
    expect(FILTER_EXTRACTORS.ownership(digital(1, 'OWNED'))).toEqual([]);
    expect(FILTER_EXTRACTORS.ownership(physical(1))).toEqual([]);
  });
});
