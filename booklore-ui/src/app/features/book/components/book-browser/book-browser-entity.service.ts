import {Injectable, inject} from '@angular/core';
import {HttpClient} from '@angular/common/http';
import {API_CONFIG} from '../../../../core/config/api-config';
import {ActivatedRoute} from '@angular/router';
import {Observable, of, BehaviorSubject} from 'rxjs';
import {map, switchMap, take, catchError, finalize} from 'rxjs/operators';
import {Library} from '../../model/library.model';
import {Shelf} from '../../model/shelf.model';
import {Book} from '../../model/book.model';
import {BookState} from '../../model/state/book-state.model';
import {SortOption} from '../../model/sort.model';
import {LibraryService} from '../../service/library.service';
import {BookService} from '../../service/book.service';
import {ShelfService} from '../../service/shelf.service';
import {SortService} from '../../service/sort.service';
import {MagicShelf, MagicShelfService} from '../../../magic-shelf/service/magic-shelf.service';
import {EntityType} from './book-browser.component';

export interface EntityInfo {
  entityId: number;
  entityType: EntityType;
}

@Injectable({providedIn: 'root'})
export class BookBrowserEntityService {
  private libraryService = inject(LibraryService);
  private bookService = inject(BookService);
  private shelfService = inject(ShelfService);
  private sortService = inject(SortService);
  private magicShelfService = inject(MagicShelfService);
  private http = inject(HttpClient);

  /** Server-paged browser state: page 0 on entity change, appended pages on loadMore(). */
  private browserState$ = new BehaviorSubject<BookState | null>(null);
  private page = 0;
  private total = 0;
  private acc: Book[] = [];
  private loadingMore = false;
  private currentKind: EntityType | null = null;
  private currentId: number | null = null;
  private lastSortField = 'addedOn';
  private lastSortDir = 'desc';

  getEntityInfoFromRoute(activatedRoute: ActivatedRoute): Observable<EntityInfo> {
    return activatedRoute.paramMap.pipe(
      map(params => {
        const path = activatedRoute.snapshot.routeConfig?.path;
        const libraryId = Number(params.get('libraryId') || NaN);
        const shelfId = Number(params.get('shelfId') || NaN);
        const magicShelfId = Number(params.get('magicShelfId') || NaN);

        if (path === 'unshelved-books') {
          return {entityId: NaN, entityType: EntityType.UNSHELVED};
        } else if (!isNaN(libraryId)) {
          return {entityId: libraryId, entityType: EntityType.LIBRARY};
        } else if (!isNaN(shelfId)) {
          return {entityId: shelfId, entityType: EntityType.SHELF};
        } else if (!isNaN(magicShelfId)) {
          return {entityId: magicShelfId, entityType: EntityType.MAGIC_SHELF};
        } else {
          return {entityId: NaN, entityType: EntityType.ALL_BOOKS};
        }
      })
    );
  }

  fetchEntity(entityId: number, entityType: EntityType): Observable<Library | Shelf | MagicShelf | null> {
    switch (entityType) {
      case EntityType.LIBRARY:
        return this.fetchLibrary(entityId);
      case EntityType.SHELF:
        return this.fetchShelf(entityId);
      case EntityType.MAGIC_SHELF:
        return this.fetchMagicShelf(entityId);
      default:
        return of(null);
    }
  }

  fetchBooksByEntity(
    entityId: number,
    entityType: EntityType,
    sortOption: SortOption
  ): Observable<BookState> {
    this.currentKind = entityType;
    this.currentId = isNaN(entityId) ? null : entityId;
    this.page = 0;
    this.total = 0;
    this.acc = [];
    this.loadingMore = false;
    this.lastSortField = this.normalizeSortField(sortOption?.field);
    this.lastSortDir = sortOption?.direction === 'ASCENDING' ? 'asc' : 'desc';
    this.fetchPage(0);
    return this.browserState$.pipe(
      map(state => {
        if (!state) {
          return {books: [], loaded: false, error: null} as BookState;
        }
        const sorted = this.sortService.applySort(state.books || [], sortOption);
        return {...state, books: sorted};
      })
    );
  }

  /** Fetch the next server-side page for the current entity and append it. */
  loadMore(): void {
    if (this.loadingMore || !this.currentKind) {
      return;
    }
    if (this.total > 0 && this.acc.length >= this.total) {
      return;
    }
    this.fetchPage(this.page + 1);
  }

  private normalizeSortField(field: string | undefined): string {
    switch (field) {
      case 'title':
        return 'title';
      case 'author':
        return 'author';
      default:
        return 'addedOn';
    }
  }

  private fetchPage(p: number): void {
    this.loadingMore = true;
    let obs: Observable<{items: Book[]; total: number}>;
    if (this.currentKind === EntityType.MAGIC_SHELF && this.currentId != null) {
      obs = this.http.get<{items: Book[]; total: number}>(
        `${API_CONFIG.BASE_URL}/api/magic-shelves/${this.currentId}/books?page=${p}&size=200`
      );
    } else {
      const params: Record<string, string> = {
        page: String(p),
        size: '200',
        sort: this.lastSortField,
        dir: this.lastSortDir
      };
      if (this.currentKind === EntityType.LIBRARY && this.currentId != null) {
        params['libraryId'] = String(this.currentId);
      }
      if (this.currentKind === EntityType.SHELF && this.currentId != null) {
        params['shelfId'] = String(this.currentId);
      }
      if (this.currentKind === EntityType.UNSHELVED) {
        params['unshelved'] = 'true';
      }
      const q = this.bookService.getQuery();
      if (q) {
        params['q'] = q;
      }
      obs = this.http.get<{items: Book[]; total: number}>(`${API_CONFIG.BASE_URL}/api/v1/books/paged`, {params});
    }
    obs.pipe(
      catchError(() => of({items: [] as Book[], total: 0})),
      finalize(() => (this.loadingMore = false))
    ).subscribe(resp => {
      this.total = resp.total;
      const items = resp.items || [];
      this.acc = p === 0 ? items : [...this.acc, ...items];
      this.page = p;
      this.browserState$.next({books: [...this.acc], loaded: true, error: null, total: this.total});
    });
  }

  isLibrary(entity: Library | Shelf | MagicShelf): entity is Library {
    return (entity as Library).paths !== undefined;
  }

  isMagicShelf(entity: Library | Shelf | MagicShelf | null): entity is MagicShelf {
    return !!entity && 'filterJson' in entity;
  }

  private fetchLibrary(libraryId: number): Observable<Library | null> {
    return this.libraryService.libraryState$.pipe(
      map(libraryState => {
        if (libraryState.libraries) {
          return libraryState.libraries.find(lib => lib.id === libraryId) || null;
        }
        return null;
      })
    );
  }

  private fetchShelf(shelfId: number): Observable<Shelf | null> {
    return this.shelfService.shelfState$.pipe(
      map(shelfState => {
        if (shelfState.shelves) {
          return shelfState.shelves.find(shelf => shelf.id === shelfId) || null;
        }
        return null;
      })
    );
  }

  private fetchMagicShelf(magicShelfId: number): Observable<MagicShelf | null> {
    return this.magicShelfService.shelvesState$.pipe(
      take(1),
      switchMap((state) => {
        const cached = state.shelves?.find(s => s.id === magicShelfId) ?? null;
        if (cached) {
          return of(cached);
        }
        return this.magicShelfService.getShelf(magicShelfId).pipe(
          map(shelf => shelf ?? null),
          catchError(() => of(null))
        );
      })
    );
  }
}
