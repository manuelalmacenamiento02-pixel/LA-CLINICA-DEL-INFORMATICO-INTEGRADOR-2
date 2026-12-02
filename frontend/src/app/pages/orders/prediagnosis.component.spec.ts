import { provideHttpClient } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { ApiStore } from '../../core/api.store';
import {
  Prediagnosis,
  PrediagnosisResult,
  PrediagnosisValidationResponse,
  ServiceOrder,
} from '../../core/service-order.models';
import { ServiceOrderService } from '../../core/service-order.service';
import { PrediagnosisComponent } from './prediagnosis.component';

describe('PrediagnosisComponent', () => {
  let fixture: ComponentFixture<PrediagnosisComponent>;
  let service: jasmine.SpyObj<ServiceOrderService>;
  let store: ApiStore;
  let predictions: Prediagnosis[];

  const order: ServiceOrder = {
    id: 'order-1',
    code: 'OS-1',
    orderNumber: 1,
    receivedDate: '2026-12-01',
    createdAt: '2026-12-01T10:00:00Z',
    status: 'EN_ATENCION',
    priority: 'MEDIA',
    reportedProblem: 'El equipo no enciende.',
    initialObservations: '',
    clientId: 'client-1',
    clientName: 'Cliente',
    clientDocument: '12345678',
    clientPhone: '555123456',
    equipmentId: 'equipment-1',
    equipmentType: 'Laptop',
    brand: 'Marca',
    model: 'Modelo',
    serialNumber: 'SN-1',
    equipmentCharacteristics: '',
    technicianId: 'technician-1',
    technicianName: 'Técnico',
  };

  const result: PrediagnosisResult = {
    classification: 'Falla de encendido',
    description: 'El equipo no enciende.',
    suggestedPriority: 'MEDIA',
    possibleCauses: ['Adaptador defectuoso'],
    affectedComponents: ['Adaptador'],
    recommendedTests: ['Medir voltaje de salida'],
    possibleSolutions: ['Probar un adaptador compatible'],
    requiredTools: ['Multímetro'],
    recommendations: ['Verificar la conexión'],
    precautions: ['Desconectar antes de revisar'],
    warnings: ['Requiere revisión física'],
  };

  function prediction(id: string, classification: string): Prediagnosis {
    return {
      id,
      status: 'GENERADO',
      provider: 'groq',
      model: 'test-model',
      originalResponse: null,
      result: { ...result, classification },
      errorMessage: null,
      requestedAt: '2026-12-01T10:00:00Z',
      completedAt: '2026-12-01T10:00:01Z',
      validationStatus: null,
      modifiedResult: null,
      validationObservations: null,
      validatedAt: null,
      validatedBy: null,
    };
  }

  beforeEach(async () => {
    const newest = prediction('pred-newest', 'Diagnóstico reciente');
    const older = prediction('pred-older', 'Diagnóstico anterior');
    predictions = [newest, older];
    service = jasmine.createSpyObj<ServiceOrderService>('ServiceOrderService', [
      'load',
      'orders',
      'loadAssigned',
      'assignedOrders',
      'getPrediagnoses',
      'validatePrediagnosis',
    ]);
    service.load.and.resolveTo();
    service.orders.and.returnValue([order]);
    service.getPrediagnoses.and.callFake(async () => predictions);

    await TestBed.configureTestingModule({
      imports: [PrediagnosisComponent],
      providers: [
        provideHttpClient(),
        provideRouter([]),
        {
          provide: ActivatedRoute,
          useValue: { queryParamMap: of(convertToParamMap({ orderId: order.id })) },
        },
        { provide: ServiceOrderService, useValue: service },
      ],
    }).compileComponents();

    store = TestBed.inject(ApiStore);
    store.user.set({
      id: 'staff-1',
      firstName: 'Personal',
      lastName: 'Atención',
      username: 'staff',
      role: 'PERSONAL DE ATENCIÓN',
      active: true,
    });
    fixture = TestBed.createComponent(PrediagnosisComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  });

  it('keeps the validated prediagnosis selected after refreshing history', async () => {
    const validated: Prediagnosis = {
      ...predictions[1],
      validationStatus: 'ACEPTADO',
      validatedAt: '2026-12-02T12:00:00Z',
    };
    const response: PrediagnosisValidationResponse = {
      id: validated.id,
      decision: 'ACEPTADO',
      modifiedResult: null,
      observations: '',
      validatedAt: validated.validatedAt!,
    };
    service.validatePrediagnosis.and.resolveTo(response);
    predictions = [predictions[0], validated];

    const element = fixture.nativeElement as HTMLElement;
    const historyButtons = element.querySelectorAll<HTMLButtonElement>(
      '.prediagnosis-history-item',
    );
    historyButtons[1].click();
    fixture.detectChanges();
    element.querySelector<HTMLButtonElement>('.ai-accept-button')!.click();
    await fixture.whenStable();
    fixture.detectChanges();

    const selectedButton = element.querySelector<HTMLButtonElement>(
      '.prediagnosis-history-item.selected',
    );
    const statusBadge = element.querySelector<HTMLElement>(
      '.prediagnosis-result-card .ai-validation-badge',
    );
    expect(selectedButton?.textContent).toContain('Diagnóstico anterior');
    expect(statusBadge?.textContent).toContain('Aceptado');
  });

  it('keeps the saved validation visible if reloading history fails', async () => {
    const response: PrediagnosisValidationResponse = {
      id: predictions[1].id,
      decision: 'ACEPTADO',
      modifiedResult: null,
      observations: '',
      validatedAt: '2026-12-02T12:00:00Z',
    };
    service.validatePrediagnosis.and.resolveTo(response);
    service.getPrediagnoses.and.callFake(async () => {
      throw new Error('History refresh failed.');
    });

    const element = fixture.nativeElement as HTMLElement;
    element.querySelectorAll<HTMLButtonElement>('.prediagnosis-history-item')[1].click();
    fixture.detectChanges();
    element.querySelector<HTMLButtonElement>('.ai-accept-button')!.click();
    await fixture.whenStable();
    fixture.detectChanges();

    const statusBadge = element.querySelector<HTMLElement>(
      '.prediagnosis-result-card .ai-validation-badge',
    );
    expect(statusBadge?.textContent).toContain('Aceptado');
    expect(element.querySelector('[role="alert"]')?.textContent)
      .toContain('No se pudo consultar el historial');
    expect(element.querySelector('[role="status"]')?.textContent).toContain('guardado');
  });

  it('lets the user dismiss validation errors and clears the shared server alert', () => {
    store.error.set('Error del servidor');
    const element = fixture.nativeElement as HTMLElement;
    element.querySelector<HTMLButtonElement>('.ai-discard-button')!.click();
    fixture.detectChanges();
    expect(element.querySelector('[role="alert"]')).not.toBeNull();

    element.querySelector<HTMLButtonElement>('.feedback-dismiss-button')!.click();
    fixture.detectChanges();

    expect(element.querySelector('[role="alert"]')).toBeNull();
    expect(store.error()).toBe('');
  });
});
