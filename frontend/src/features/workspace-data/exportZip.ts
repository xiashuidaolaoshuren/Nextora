const END_RECORD = 22
const MAX_TAIL = END_RECORD + 0xffff
const END_SIGNATURE = 0x06054b50
const CENTRAL_SIGNATURE = 0x02014b50
const LOCAL_SIGNATURE = 0x04034b50
const ZIP64_END_SIGNATURE = 0x06064b50
const ZIP64_LOCATOR_SIGNATURE = 0x07064b50
const ZIP64_LOCATOR_SIZE = 20

function view(bytes: Uint8Array): DataView {
  return new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength)
}

async function read(blob: Blob, start: number, end: number): Promise<Uint8Array> {
  if (!Number.isSafeInteger(start) || !Number.isSafeInteger(end) || start < 0 || end < start || end > blob.size) {
    throw new Error('Invalid archive slice')
  }
  return new Uint8Array(await blob.slice(start, end).arrayBuffer())
}

function safeNumber(value: bigint): number | null {
  return value > BigInt(Number.MAX_SAFE_INTEGER) ? null : Number(value)
}

function findEndRecord(tail: Uint8Array): number {
  const bytes = view(tail)
  for (let at = tail.length - END_RECORD; at >= 0; at -= 1) {
    if (bytes.getUint32(at, true) !== END_SIGNATURE) continue
    if (at + END_RECORD + bytes.getUint16(at + 20, true) === tail.length) return at
  }
  return -1
}

function sameBytes(left: Uint8Array, right: Uint8Array): boolean {
  if (left.length !== right.length) return false
  for (let index = 0; index < left.length; index += 1) {
    if (left[index] !== right[index]) return false
  }
  return true
}

interface Zip64Values {
  uncompressed: number | null
  compressed: number | null
  offset: number | null
  disk: number | null
}

function readZip64Extra(
  extra: Uint8Array,
  needed: { uncompressed: boolean; compressed: boolean; offset: boolean; disk: boolean },
): Zip64Values | null {
  if (!needed.uncompressed && !needed.compressed && !needed.offset && !needed.disk) {
    return { uncompressed: null, compressed: null, offset: null, disk: null }
  }
  const bytes = view(extra)
  let cursor = 0
  while (cursor + 4 <= extra.length) {
    const id = bytes.getUint16(cursor, true)
    const size = bytes.getUint16(cursor + 2, true)
    cursor += 4
    if (cursor + size > extra.length) return null
    if (id !== 0x0001) {
      cursor += size
      continue
    }
    const end = cursor + size
    let at = cursor
    const take64 = (): number | null => {
      if (at + 8 > end) return null
      const value = safeNumber(bytes.getBigUint64(at, true))
      at += 8
      return value
    }
    const take32 = (): number | null => {
      if (at + 4 > end) return null
      const value = bytes.getUint32(at, true)
      at += 4
      return value
    }
    const uncompressed = needed.uncompressed ? take64() : null
    if (needed.uncompressed && uncompressed === null) return null
    const compressed = needed.compressed ? take64() : null
    if (needed.compressed && compressed === null) return null
    const offset = needed.offset ? take64() : null
    if (needed.offset && offset === null) return null
    const disk = needed.disk ? take32() : null
    if (needed.disk && disk === null) return null
    return { uncompressed, compressed, offset, disk }
  }
  return null
}

async function inspect(blob: Blob): Promise<boolean> {
  if (blob.size < END_RECORD) return false
  const tailStart = Math.max(0, blob.size - MAX_TAIL)
  const tail = await read(blob, tailStart, blob.size)
  const inTail = findEndRecord(tail)
  if (inTail < 0) return false
  const endOffset = tailStart + inTail
  const end = view(tail.subarray(inTail, inTail + END_RECORD))
  if (end.getUint16(4, true) !== 0 || end.getUint16(6, true) !== 0) return false
  const entriesOnDisk = end.getUint16(8, true)
  const totalEntries = end.getUint16(10, true)
  const centralSize32 = end.getUint32(12, true)
  const centralOffset32 = end.getUint32(16, true)
  const needsZip64 = entriesOnDisk === 0xffff || totalEntries === 0xffff
    || centralSize32 === 0xffffffff || centralOffset32 === 0xffffffff
  let entries = totalEntries
  let centralSize = centralSize32
  let centralOffset = centralOffset32
  let centralEnd = endOffset
  let entriesOnDisk64: number | null = null
  let totalEntries64: number | null = null
  if (needsZip64) {
    if (endOffset < ZIP64_LOCATOR_SIZE) return false
    const locatorOffset = endOffset - ZIP64_LOCATOR_SIZE
    const locator = view(await read(blob, locatorOffset, endOffset))
    if (locator.getUint32(0, true) !== ZIP64_LOCATOR_SIGNATURE) return false
    if (locator.getUint32(4, true) !== 0 || locator.getUint32(16, true) !== 1) return false
    const zip64Offset = safeNumber(locator.getBigUint64(8, true))
    if (zip64Offset === null || zip64Offset < 0 || zip64Offset + 56 > locatorOffset) return false
    const fixed = view(await read(blob, zip64Offset, zip64Offset + 56))
    if (fixed.getUint32(0, true) !== ZIP64_END_SIGNATURE) return false
    const recordSize = safeNumber(fixed.getBigUint64(4, true))
    if (recordSize === null || recordSize < 44 || zip64Offset + 12 + recordSize !== locatorOffset) return false
    if (fixed.getUint32(16, true) !== 0 || fixed.getUint32(20, true) !== 0) return false
    entriesOnDisk64 = safeNumber(fixed.getBigUint64(24, true))
    totalEntries64 = safeNumber(fixed.getBigUint64(32, true))
    const size = safeNumber(fixed.getBigUint64(40, true))
    const offset = safeNumber(fixed.getBigUint64(48, true))
    if (entriesOnDisk64 === null || totalEntries64 === null || size === null || offset === null) return false
    entries = totalEntries64
    centralSize = size
    centralOffset = offset
    centralEnd = zip64Offset
  }
  if (needsZip64) {
    if (entriesOnDisk64 !== totalEntries64) return false
  } else if (entriesOnDisk !== totalEntries) {
    return false
  }
  if (entries <= 0 || centralSize <= 0) return false
  if (centralOffset < 0 || centralOffset + centralSize !== centralEnd) return false
  const centralLimit = centralOffset + centralSize
  let cursor = centralOffset
  let seen = 0
  while (cursor < centralLimit) {
    if (centralLimit - cursor < 46) return false
    const header = await read(blob, cursor, cursor + 46)
    const bytes = view(header)
    if (bytes.getUint32(0, true) !== CENTRAL_SIGNATURE) return false
    const method = bytes.getUint16(10, true)
    const compressed32 = bytes.getUint32(20, true)
    const uncompressed32 = bytes.getUint32(24, true)
    const nameLength = bytes.getUint16(28, true)
    const extraLength = bytes.getUint16(30, true)
    const commentLength = bytes.getUint16(32, true)
    const diskStart = bytes.getUint16(34, true)
    const localOffset32 = bytes.getUint32(42, true)
    if (nameLength === 0) return false
    const next = cursor + 46 + nameLength + extraLength + commentLength
    if (next > centralLimit) return false
    const name = await read(blob, cursor + 46, cursor + 46 + nameLength)
    const extra = extraLength > 0
      ? await read(blob, cursor + 46 + nameLength, cursor + 46 + nameLength + extraLength)
      : new Uint8Array()
    const zip64 = readZip64Extra(extra, {
      uncompressed: uncompressed32 === 0xffffffff,
      compressed: compressed32 === 0xffffffff,
      offset: localOffset32 === 0xffffffff,
      disk: diskStart === 0xffff,
    })
    if (!zip64) return false
    const compressed = zip64.compressed ?? compressed32
    const localOffset = zip64.offset ?? localOffset32
    const disk = zip64.disk ?? diskStart
    if (zip64.compressed === null && compressed32 === 0xffffffff) return false
    if (zip64.offset === null && localOffset32 === 0xffffffff) return false
    if (disk !== 0) return false
    if (localOffset < 0 || localOffset + 30 > centralOffset) return false
    const localHeader = await read(blob, localOffset, localOffset + 30)
    const local = view(localHeader)
    if (local.getUint32(0, true) !== LOCAL_SIGNATURE) return false
    if (local.getUint16(8, true) !== method) return false
    const localNameLength = local.getUint16(26, true)
    const localExtraLength = local.getUint16(28, true)
    if (localNameLength !== nameLength) return false
    const dataStart = localOffset + 30 + localNameLength + localExtraLength
    if (dataStart > centralOffset || compressed > centralOffset - dataStart) return false
    const localName = await read(blob, localOffset + 30, localOffset + 30 + localNameLength)
    if (!sameBytes(localName, name)) return false
    cursor = next
    seen += 1
    if (seen > entries) return false
  }
  return cursor === centralLimit && seen === entries
}

export async function isCompleteExportZip(blob: Blob): Promise<boolean> {
  try {
    return await inspect(blob)
  } catch {
    return false
  }
}
