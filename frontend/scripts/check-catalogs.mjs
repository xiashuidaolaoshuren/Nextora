#!/usr/bin/env node
import { readFileSync, readdirSync } from 'node:fs'
import path from 'node:path'
import { parse } from '@formatjs/icu-messageformat-parser'

function flag(name, fallback) {
  const index = process.argv.indexOf(name)
  return index >= 0 && process.argv[index + 1] ? process.argv[index + 1] : fallback
}

const catalogsDir = path.resolve(flag('--catalogs', 'src/i18n/catalogs'))
const sourceDir = path.resolve(flag('--source', 'src'))

function loadCatalogs(dir) {
  return readdirSync(dir)
    .filter((file) => file.endsWith('.json'))
    .sort()
    .map((file) => ({
      locale: path.basename(file, '.json'),
      messages: JSON.parse(readFileSync(path.join(dir, file), 'utf8')),
    }))
}

const ID_PATTERN = /^[a-z][A-Za-z0-9]*(\.[A-Za-z0-9_]+)+$/

function sourceText(dir) {
  return readdirSync(dir, { recursive: true, withFileTypes: true })
    .filter((entry) => entry.isFile() && /\.(ts|tsx)$/.test(entry.name))
    .map((entry) => readFileSync(path.join(entry.parentPath ?? entry.path, entry.name), 'utf8'))
    .join('\n')
}

const catalogs = loadCatalogs(catalogsDir)
const source = catalogs.find((catalog) => catalog.locale === 'en')
if (!source) {
  console.error(`No en catalog in ${catalogsDir}`)
  process.exit(1)
}

const errors = []
const sourceContents = sourceText(sourceDir)
for (const key of Object.keys(source.messages)) {
  if (!sourceContents.includes(`'${key}'`) && !sourceContents.includes(`"${key}"`)) {
    errors.push(`en: unused key ${key}`)
  }
}

function argumentSignature(message) {
  const args = new Map()
  const walk = (nodes) => {
    for (const node of nodes) {
      switch (node.type) {
        case 1:
          args.set(node.value, 'argument')
          break
        case 2:
          args.set(node.value, 'number')
          break
        case 3:
          args.set(node.value, 'date')
          break
        case 4:
          args.set(node.value, 'time')
          break
        case 5:
        case 6:
          args.set(node.value, node.type === 5 ? 'select' : 'plural')
          walk(Object.values(node.options).flatMap((option) => option.value))
          break
      }
    }
  }
  walk(parse(message))
  return args
}

for (const catalog of catalogs) {
  catalog.signatures = new Map()
  for (const [key, message] of Object.entries(catalog.messages)) {
    if (!ID_PATTERN.test(key)) {
      errors.push(`${catalog.locale}: invalid id ${key}`)
    }
    if (!String(message).trim()) {
      errors.push(`${catalog.locale}: empty message ${key}`)
    }
    try {
      catalog.signatures.set(key, argumentSignature(message))
    } catch (error) {
      errors.push(`${catalog.locale}: invalid ICU in ${key}: ${error.message}`)
    }
  }
}

for (const catalog of catalogs) {
  if (catalog.locale === 'en') continue
  for (const key of Object.keys(source.messages)) {
    if (!(key in catalog.messages)) {
      errors.push(`${catalog.locale}: missing key ${key}`)
    }
  }
  for (const key of Object.keys(catalog.messages)) {
    if (!(key in source.messages)) {
      errors.push(`${catalog.locale}: extra key ${key}`)
    }
  }
  for (const [key, expected] of source.signatures) {
    const actual = catalog.signatures.get(key)
    if (!actual) continue
    for (const [name, kind] of expected) {
      if (!actual.has(name)) {
        errors.push(`${catalog.locale}: ${key} is missing placeholder {${name}}`)
      } else if (actual.get(name) !== kind) {
        errors.push(
          `${catalog.locale}: ${key} uses {${name}} as ${actual.get(name)}, expected ${kind}`,
        )
      }
    }
    for (const name of actual.keys()) {
      if (!expected.has(name)) {
        errors.push(`${catalog.locale}: ${key} has extra placeholder {${name}}`)
      }
    }
  }
}

if (errors.length) {
  console.error(errors.join('\n'))
  process.exit(1)
}
