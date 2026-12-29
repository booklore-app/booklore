import {ComponentFixture, TestBed} from '@angular/core/testing';
import {DynamicDialogConfig, DynamicDialogRef} from 'primeng/dynamicdialog';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {getTranslocoModule} from '../../../../core/testing/transloco-testing';
import {OwnershipDetailsDialogComponent, OwnershipDetailsDialogData} from './ownership-details-dialog.component';

describe('OwnershipDetailsDialogComponent', () => {
  const close = vi.fn();
  let fixture: ComponentFixture<OwnershipDetailsDialogComponent>;
  let component: OwnershipDetailsDialogComponent;

  async function open(data: OwnershipDetailsDialogData): Promise<void> {
    TestBed.resetTestingModule();
    await TestBed.configureTestingModule({
      imports: [OwnershipDetailsDialogComponent, getTranslocoModule()],
      providers: [
        {provide: DynamicDialogRef, useValue: {close}},
        {provide: DynamicDialogConfig, useValue: {data}}
      ]
    }).compileComponents();
    fixture = TestBed.createComponent(OwnershipDetailsDialogComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  }

  const text = () => fixture.nativeElement.textContent as string;

  beforeEach(() => close.mockClear());

  it('asks who a lent book went to', async () => {
    await open({status: 'LENT_OUT'});
    expect(text()).toContain('Lent to');
    expect(text()).toContain('Lent on');
    expect(text()).toContain('Due back by');
  });

  it('asks who a borrowed book came from', async () => {
    await open({status: 'BORROWED'});
    expect(text()).toContain('Borrowed from');
    expect(text()).toContain('Borrowed on');
  });

  it('starts with today as the date for a new loan', async () => {
    await open({status: 'LENT_OUT'});
    const today = new Date();
    expect(component.since!.toDateString()).toBe(today.toDateString());
    expect(component.dueBack).toBeNull();
  });

  it('shows the earlier details when editing', async () => {
    await open({status: 'LENT_OUT', person: 'Anna', since: '2026-11-03', dueBack: '2026-11-17'});
    expect(component.person).toBe('Anna');
    expect(component.since!.getDate()).toBe(3);
    expect(component.dueBack!.getDate()).toBe(17);
  });

  it('gives back a tidy result, with dates as calendar days', async () => {
    await open({status: 'LENT_OUT', person: '  Anna Lee ', since: '2026-11-03', dueBack: '2026-11-17'});
    component.save();
    expect(close).toHaveBeenCalledWith({person: 'Anna Lee', since: '2026-11-03', dueBack: '2026-11-17'});
  });

  it('treats a blank name as no name', async () => {
    await open({status: 'LENT_OUT', person: '   ', since: '2026-11-03'});
    component.save();
    expect(close).toHaveBeenCalledWith({person: null, since: '2026-11-03', dueBack: null});
  });

  it('refuses a due date before the start date and says why', async () => {
    await open({status: 'LENT_OUT', since: '2026-11-17', dueBack: '2026-11-03'});
    expect(component.dateError).toBe(true);
    fixture.detectChanges();
    expect(text()).toContain('cannot be before the start date');
    component.save();
    expect(close).not.toHaveBeenCalled();
  });

  it('accepts the same day for both dates', async () => {
    await open({status: 'LENT_OUT', since: '2026-11-17', dueBack: '2026-11-17'});
    expect(component.dateError).toBe(false);
  });

  it('closes without a result when cancelled', async () => {
    await open({status: 'LENT_OUT'});
    component.cancel();
    expect(close).toHaveBeenCalledWith();
  });

  it('explains when the details apply to several selected books', async () => {
    await open({status: 'LENT_OUT', bookCount: 4});
    expect(text()).toContain('apply to all 4 selected physical books');
    await open({status: 'LENT_OUT', bookCount: 1});
    expect(text()).not.toContain('apply to all');
  });
});
