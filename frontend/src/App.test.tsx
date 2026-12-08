import { render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import App from './App'

vi.mock('./services/api', () => ({
  api: {
    listProjects: vi.fn().mockResolvedValue([]),
    listPresets: vi.fn().mockResolvedValue([
      {
        id: 'multi-language-shorts',
        name: 'Multi-language Shorts',
        description: 'EN + PT',
        durationSeconds: 30,
        languages: ['en-US', 'pt-BR'],
      },
    ]),
    listProfiles: vi.fn().mockResolvedValue([
      { id: 'pixel-reveal-en', name: 'Pixel Reveal', defaultLanguage: 'en-US' },
    ]),
  },
}))

describe('Dashboard', () => {
  it('renders studio branding and create controls', async () => {
    render(<App />)
    expect(await screen.findByText(/Color-by-number video studio/i)).toBeInTheDocument()
    expect(screen.getByText(/Create project/i)).toBeInTheDocument()
  })
})
