export type OrderPriority = 'BAJA' | 'MEDIA' | 'ALTA' | 'URGENTE';
export type OrderStatus = 'PENDIENTE' | 'ASIGNADA' | 'EN_ATENCION' | 'FINALIZADA' | 'CERRADA' | 'CANCELADA';

export interface ServiceOrder {
  id: string;
  code: string;
  orderNumber: number;
  receivedDate: string;
  createdAt: string;
  status: OrderStatus;
  priority: OrderPriority;
  reportedProblem: string;
  initialObservations: string;
  clientId: string;
  clientName: string;
  clientDocument: string;
  clientPhone: string;
  equipmentId: string;
  equipmentType: string;
  brand: string;
  model: string;
  serialNumber: string;
  equipmentCharacteristics: string;
  technicianId: string | null;
  technicianName: string | null;
  history?: OrderStatusEntry[];
}

export interface OrderStatusEntry {
  fromStatus: OrderStatus | null;
  toStatus: OrderStatus;
  reason: string;
  changedAt: string;
  changedBy: string;
}

export interface ServiceOrderDraft {
  clientId: string;
  equipmentId: string;
  receivedDate: string;
  reportedProblem: string;
  initialObservations: string;
  priority: OrderPriority;
}

export interface OrderTechnician {
  id: string;
  firstName: string;
  lastName: string;
  username: string;
}

export interface TechnicalAttention {
  id: string;
  orderId: string;
  technicianId: string;
  technicianName: string;
  attendedAt: string;
  diagnosis: string;
  actionsPerformed: string;
  performedTests: string;
  partsUsed: string;
  observations: string;
  resultSummary: string;
  finishedAt: string | null;
}

export interface TechnicalAttentionDraft {
  attendedAt: string;
  diagnosis: string;
  actionsPerformed: string;
  performedTests: string;
  partsUsed: string;
  observations: string;
  resultSummary: string;
}

export interface PrediagnosisResult {
  classification: string;
  description: string;
  suggestedPriority: 'BAJA' | 'MEDIA' | 'ALTA';
  possibleCauses: string[];
  affectedComponents: string[];
  recommendedTests: string[];
  possibleSolutions: string[];
  requiredTools: string[];
  recommendations: string[];
  precautions: string[];
  warnings: string[];
}

export type PrediagnosisValidationStatus =
  | 'ACEPTADO'
  | 'MODIFICADO'
  | 'DESCARTADO'
  | 'PENDIENTE';

export interface Prediagnosis {
  id: string;
  status: 'GENERADO' | 'ERROR';
  provider: string;
  model: string;
  reused?: boolean;
  originalResponse: string | null;
  result: PrediagnosisResult | null;
  errorMessage: string | null;
  requestedAt: string;
  completedAt: string | null;
  validationStatus: PrediagnosisValidationStatus | null;
  modifiedResult: PrediagnosisResult | null;
  validationObservations: string | null;
  validatedAt: string | null;
  validatedBy: string | null;
}

export interface PrediagnosisValidationResponse {
  id: string;
  decision: Exclude<PrediagnosisValidationStatus, 'PENDIENTE'>;
  modifiedResult: PrediagnosisResult | null;
  observations: string;
  validatedAt: string;
}
