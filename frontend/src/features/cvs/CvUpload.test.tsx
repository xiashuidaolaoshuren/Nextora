import { fireEvent, screen, waitFor } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { CvUpload } from './CvUpload'
import { useCvVersions } from './useCvVersions'

// The page keeps the list mounted beside the upload; the refresh after an upload is only visible to a mounted query.
function Page() {
  useCvVersions()
  return <CvUpload />
}

describe('CvUpload', () => {
  it('sends the chosen file as multipart and refreshes the CV list', async () => {
    const api = installMockApi()
    let listCalls = 0
    api.on('GET', '/cv-versions', () => {
      listCalls += 1
      return { body: [] }
    })
    api.on('POST', '/cv-versions', () => ({
      status: 201,
      body: {
        id: 'cv-1',
        lifecycle: 'active',
        fileName: 'resume.pdf',
        contentType: 'application/pdf',
        label: null,
        parentVersionId: null,
        extractionState: 'ready',
        isDefault: false,
        createdAt: '2026-12-01T00:00:00Z',
        updatedAt: '2026-12-01T00:00:00Z',
      },
    }))

    renderAt(<Page />, { path: '/cvs' })
    const input = await screen.findByLabelText(/choose a file/i)
    const file = new File(['%PDF-1.4 test'], 'resume.pdf', { type: 'application/pdf' })
    fireEvent.change(input, { target: { files: [file] } })

    await waitFor(() => {
      expect(api.requests.some((r) => r.method === 'POST' && r.path === '/cv-versions')).toBe(true)
    })
    const post = api.requests.find((r) => r.method === 'POST' && r.path === '/cv-versions')
    expect(post?.headers.get('content-type')).toMatch(/^multipart\/form-data/)
    expect(String(post?.body)).toContain('name="file"')
    // jsdom drops the File name inside FormData (it reports filename="blob"); the bytes are what the test checks.
    expect(String(post?.body)).toContain('%PDF-1.4 test')
    await waitFor(() => expect(listCalls).toBeGreaterThanOrEqual(2))
  })

  it('shows the coded message when the file type is refused', async () => {
    const api = installMockApi()
    api.on('GET', '/cv-versions', () => ({ body: [] }))
    api.on('POST', '/cv-versions', () => ({
      status: 415,
      body: { code: 'CV_UNSUPPORTED_FORMAT', title: 'Unsupported', status: 415 },
    }))

    renderAt(<Page />, { path: '/cvs' })
    const input = await screen.findByLabelText(/choose a file/i)
    fireEvent.change(input, {
      target: { files: [new File(['MZ'], 'setup.exe', { type: 'application/octet-stream' })] },
    })

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'This file type is not supported. Use a PDF, DOC or DOCX file.',
    )
  })
})
