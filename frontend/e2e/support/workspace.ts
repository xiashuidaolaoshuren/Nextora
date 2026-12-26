import { inflateRawSync } from 'node:zlib'
import { expect, type BrowserContext, type Page } from '@playwright/test'

// Shared by the release scenarios. Synthetic data only.

// The disclosure is dismissed in this browser's storage before a page loads, so it cannot cover an open sheet.
export async function skipDisclosure(page: Page) {
  const res = await page.request.get('/api/v1/workspace')
  const { disclosureVersion } = (await res.json()) as { disclosureVersion: number }
  await page.context().addInitScript(
    ([key, version]) => {
      try {
        globalThis.localStorage.setItem(key, version)
      } catch {
        // Storage can be blocked; the banner then shows as before.
      }
    },
    ['nextora.disclosure.dismissedVersion', String(disclosureVersion)] as const,
  )
}

// Records every browser request that leaves the workspace's own origin. The list must stay empty.
export function watchExternalRequests(context: BrowserContext, baseURL: string | undefined): string[] {
  const own = new URL(baseURL ?? '').origin
  const external: string[] = []
  context.on('request', (request) => {
    const url = new URL(request.url())
    if (/^(https?|wss?):$/.test(url.protocol) && url.origin !== own) {
      external.push(request.url())
    }
  })
  return external
}

// Counts entries into the fake provider. Only the fake-provider launcher serves this address.
export async function providerCalls(page: Page): Promise<number> {
  const res = await page.request.get('/test-only/provider-calls')
  expect(res.ok()).toBeTruthy()
  return ((await res.json()) as { count: number }).count
}

export async function activeModel(page: Page): Promise<{ provider: string; model: string }> {
  const res = await page.request.get('/api/v1/workspace')
  const { model } = (await res.json()) as { model: { available: boolean; provider: string; model: string } }
  expect(model.available).toBe(true)
  return model
}

// A one-page PDF with extractable text.
export function syntheticCv(): Buffer {
  const text =
    "BT /F1 12 Tf 50 780 Td 16 TL (Synthetic Candidate CV) ' (Data intern, Lantau Retail, 2023) ' " +
    "(Built weekly sales dashboards in SQL and Python for twelve stores.) ' (BSc Statistics, 2020 to 2024) ' ET"
  const objects = [
    '<< /Type /Catalog /Pages 2 0 R >>',
    '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
    '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>',
    `<< /Length ${text.length} >>\nstream\n${text}\nendstream`,
    '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
  ]
  let out = '%PDF-1.4\n'
  const offsets: number[] = []
  objects.forEach((body, index) => {
    offsets.push(out.length)
    out += `${index + 1} 0 obj\n${body}\nendobj\n`
  })
  const xref = out.length
  out += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n`
  out += offsets.map((offset) => `${String(offset).padStart(10, '0')} 00000 n \n`).join('')
  out += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`
  return Buffer.from(out, 'latin1')
}

// Reads a ZIP from its central directory, independently of the application's own ZIP code.
export function readZip(archive: Buffer): Map<string, Buffer> {
  const end = archive.lastIndexOf(Buffer.from([0x50, 0x4b, 0x05, 0x06]))
  expect(end, 'the archive has an end record, so it is complete').toBeGreaterThanOrEqual(0)
  const entries = new Map<string, Buffer>()
  let at = archive.readUInt32LE(end + 16)
  for (let left = archive.readUInt16LE(end + 10); left > 0; left -= 1) {
    const method = archive.readUInt16LE(at + 10)
    const size = archive.readUInt32LE(at + 20)
    const nameLength = archive.readUInt16LE(at + 28)
    const local = archive.readUInt32LE(at + 42)
    const name = archive.toString('utf8', at + 46, at + 46 + nameLength)
    const start = local + 30 + archive.readUInt16LE(local + 26) + archive.readUInt16LE(local + 28)
    const data = archive.subarray(start, start + size)
    entries.set(name, method === 0 ? data : inflateRawSync(data))
    at += 46 + nameLength + archive.readUInt16LE(at + 30) + archive.readUInt16LE(at + 32)
  }
  return entries
}
