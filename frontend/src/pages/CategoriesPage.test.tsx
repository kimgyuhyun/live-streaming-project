import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchCategories } from '../api/categories.ts'
import CategoriesPage from './CategoriesPage.tsx'

vi.mock('../api/categories.ts', () => ({ fetchCategories: vi.fn() }))

const fetchCategoriesMock = vi.mocked(fetchCategories)

function renderPage() {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter>
        <CategoriesPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  fetchCategoriesMock.mockReset().mockResolvedValue([
    { id: 27, name: 'VRChat' },
    { id: 1, name: '리그 오브 레전드' },
  ])
})

afterEach(cleanup)

describe('CategoriesPage', () => {
  it('should list the categories in server order, each linking to the lives of that category', async () => {
    renderPage()
    await screen.findByText('VRChat')

    const links = screen.getAllByRole('link').map((link) => [link.textContent, link.getAttribute('href')])
    expect(links).toEqual([
      ['VRChat', '/lives?categoryId=27'],
      ['리그 오브 레전드', '/lives?categoryId=1'],
    ])
  })

  it('should show an error and load the list again when 다시 시도 is clicked after a failure', async () => {
    fetchCategoriesMock.mockRejectedValueOnce(new Error('실패'))
    renderPage()

    expect((await screen.findByRole('alert')).textContent).toBe('카테고리를 불러오지 못했습니다.')
    fireEvent.click(screen.getByRole('button', { name: '다시 시도' }))

    expect(await screen.findByRole('link', { name: 'VRChat' })).not.toBeNull()
    expect(screen.queryByRole('alert')).toBeNull()
    expect(fetchCategoriesMock).toHaveBeenCalledTimes(2)
  })
})
