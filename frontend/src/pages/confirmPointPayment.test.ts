import { afterEach, describe, expect, it, vi } from 'vitest'
import { confirmPointPayment } from './confirmPointPayment.ts'

const { completePayment } = vi.hoisted(() => ({ completePayment: vi.fn() }))
vi.mock('../api/points.ts', () => ({ completePayment }))

const paymentId = '5077e64341b842e893afb00441551066'
const ready = { paymentId, status: 'READY', amount: 5_000, balance: 12_000 }
const credited = { ...ready, status: 'CREDITED', balance: 17_000 }

afterEach(() => {
  vi.useRealTimers()
  vi.resetAllMocks()
})

describe('confirmPointPayment', () => {
  it('should show pending and retry at three-second intervals up to five more times when confirmation stays READY', async () => {
    vi.useFakeTimers()
    completePayment.mockResolvedValue(ready)
    const onPending = vi.fn()
    const result = confirmPointPayment(paymentId, false, onPending)
    void result.catch(() => {})

    await vi.advanceTimersByTimeAsync(0)
    expect.soft(completePayment).toHaveBeenCalledTimes(1)
    expect.soft(onPending).toHaveBeenCalledTimes(1)
    for (let retry = 1; retry <= 5; retry++) {
      await vi.advanceTimersByTimeAsync(2_999)
      expect.soft(completePayment).toHaveBeenCalledTimes(retry)
      await vi.advanceTimersByTimeAsync(1)
      expect.soft(completePayment).toHaveBeenCalledTimes(retry + 1)
    }
    await vi.advanceTimersByTimeAsync(3_000)
    await expect(result).resolves.toEqual(ready)
    expect(completePayment).toHaveBeenCalledTimes(6)
    expect(completePayment.mock.calls).toEqual(Array.from({ length: 6 }, () => [paymentId]))
  })

  it('should finish without further requests when the fifth retry credits the payment', async () => {
    vi.useFakeTimers()
    completePayment.mockResolvedValue(credited)
    for (let i = 0; i < 5; i++) completePayment.mockResolvedValueOnce(ready)
    const result = confirmPointPayment(paymentId, false, vi.fn())
    void result.catch(() => {})

    await vi.advanceTimersByTimeAsync(15_000)
    await expect(result).resolves.toEqual(credited)
    await vi.advanceTimersByTimeAsync(6_000)
    expect(completePayment).toHaveBeenCalledTimes(6)
  })
})
