export type PaymentStatus = 'READY' | 'FAILED' | 'EXPIRED' | 'CREDITED' | 'CANCELLING' | 'CANCELLED' | 'REJECTING' | 'REJECTED'

export interface PaymentCompletionResponse {
  paymentId: string
  status: PaymentStatus
  amount: number
  balance: number
}

export async function confirmPointPayment(
  _paymentId: string, _hadSdkError: boolean, _onPending: () => void, _signal?: AbortSignal,
): Promise<PaymentCompletionResponse> {
  throw new Error('not implemented')
}
